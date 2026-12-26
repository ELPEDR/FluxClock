package com.example.wallpaper

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.wallpaper.WallpaperService
import android.util.Log
import android.view.Choreographer
import android.view.SurfaceHolder
import com.example.animation.AnimationController
import com.example.data.WallpaperSettingsRepository
import com.example.depth.DepthMapStore
import com.example.depth.ParallaxSensorController
import com.example.model.ScreenTarget
import com.example.model.WallpaperSettingsState
import com.example.typography.TypographyEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Self-contained Android Live WallpaperService backed by [WallpaperRenderer],
 * [TypographyEngine], interruptible spring [AnimationController], and DataStore.
 *
 * Smooth transition guarantees:
 * - Screen-off (`ACTION_SCREEN_OFF`): stops sensors immediately, smoothly springs
 *   the clock back toward LOCK_SCREEN (NEVER teleports/snaps), and keeps the
 *   Choreographer loop running until the transition completes or the surface
 *   becomes invisible.
 * - Unlock (`ACTION_USER_PRESENT` / wake without keyguard): smoothly springs
 *   toward HOME_SCREEN with subtle ColorOS 17 overshoot & rebound, preserving
 *   exact live position and velocity if a previous transition was interrupted.
 * - Screen-off -> Screen-on recovery: never relies on the editor staying open,
 *   uses `RECEIVER_EXPORTED` on API 33+, checks `KeyguardManager`/`PowerManager`
 *   directly on visibility/surface callbacks, and reschedules safely in `finally`.
 */
class DynamicClockWallpaperService : WallpaperService() {

    override fun onCreateEngine(): Engine = ClockEngine()

    private inner class ClockEngine : Engine() {
        private val handler = Handler(Looper.getMainLooper())
        private val choreographer: Choreographer = Choreographer.getInstance()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private val repository = WallpaperSettingsRepository(applicationContext)
        private val typographyEngine = TypographyEngine(applicationContext)
        private val depthMapStore = DepthMapStore(applicationContext)
        private val renderer = WallpaperRenderer(applicationContext, typographyEngine)
        private val animationController = AnimationController(ScreenTarget.HOME_SCREEN)

        private var latestState = WallpaperSettingsState()
        private var currentTarget = ScreenTarget.HOME_SCREEN
        private var pendingUnlockTransition = false

        private var visible = false
        private var surfaceValid = false
        private var destroyed = false
        private var screenInteractive = true
        private var screenOffAnimating = false
        private var surfaceWidth = 0
        private var surfaceHeight = 0
        private var receiverRegistered = false
        private var choreographerScheduled = false
        private var hwCanvasFailedCount = 0

        private var frameTimeNanos = 0L

        // Detecta o desbloqueio antes do broadcast USER_PRESENT, que pode atrasar.
        private val keyguardWatch: Runnable = object : Runnable {
            override fun run() {
                if (!canRender() || currentTarget != ScreenTarget.LOCK_SCREEN) return
                if (!isLockedNow()) queueOrStartUnlock(SystemClock.elapsedRealtime())
                else handler.postDelayed(this, 32L)
            }
        }

        private var tiltX = 0f
        private var tiltY = 0f
        private var homeClockScrollPx = 0f
        private var homeAnchorOffset: Float? = null
        private var lastObservedOffsetStep = 0f
        private var seenTwoPageOffsetMove = false

        private val parallaxController = ParallaxSensorController(applicationContext) { tx, ty ->
            if (!visible || !screenInteractive || !surfaceValid || destroyed) return@ParallaxSensorController
            tiltX = tx
            tiltY = ty
            requestDrawNow()
        }

        private val blurReadyListener: () -> Unit = {
            if (canRender()) {
                requestDrawNow()
            }
        }

        private val keyguardManager by lazy {
            applicationContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        }

        private val powerManager by lazy {
            applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }

        private val choreoCallback = Choreographer.FrameCallback { time ->
            frameTimeNanos = time
            choreographerScheduled = false
            if (canRender()) {
                drawNextFrame(fromChoreographer = true)
            }
        }

        private val idleTickRunnable = object : Runnable {
            override fun run() {
                if (canRender()) {
                    drawNextFrame(fromChoreographer = false)
                }
            }
        }

        private val screenStateReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (destroyed) return
                val action = intent?.action ?: return
                val elapsedNow = SystemClock.elapsedRealtime()

                when (action) {
                    Intent.ACTION_SCREEN_OFF -> {
                        // Stop tilt sensors immediately, but let the clock spring smoothly
                        // back to Lock Screen instead of teleporting instantaneously.
                        parallaxController.stop()
                        tiltX = 0f
                        tiltY = 0f
                        pendingUnlockTransition = false
                        screenInteractive = false
                        currentTarget = ScreenTarget.LOCK_SCREEN
                        animationController.transitionTo(ScreenTarget.LOCK_SCREEN, elapsedNow)

                        if (visible && surfaceValid) {
                            screenOffAnimating = true
                            requestDrawNow()
                        } else {
                            screenOffAnimating = false
                            cancelScheduledCallbacks()
                        }
                    }

                    Intent.ACTION_SCREEN_ON -> {
                        screenInteractive = true
                        screenOffAnimating = false
                        val locked = isLockedNow()
                        if (locked) {
                            // Keep returning smoothly to Lock Screen if interrupted mid-flight
                            pendingUnlockTransition = false
                            currentTarget = ScreenTarget.LOCK_SCREEN
                            animationController.transitionTo(ScreenTarget.LOCK_SCREEN, elapsedNow)
                            if (canRender()) {
                                updateParallaxRegistration()
                                requestDrawNow()
                            }
                        } else {
                            // Screen woke directly unlocked (e.g. instant biometric / no keyguard)
                            queueOrStartUnlock(elapsedNow)
                        }
                    }

                    Intent.ACTION_USER_PRESENT,
                    Intent.ACTION_USER_UNLOCKED -> {
                        screenInteractive = powerManager?.isInteractive != false
                        screenOffAnimating = false
                        queueOrStartUnlock(elapsedNow)
                    }
                }
            }
        }

        override fun onCreate(surfaceHolder: SurfaceHolder?) {
            super.onCreate(surfaceHolder)
            destroyed = false
            screenInteractive = powerManager?.isInteractive != false
            val initialLocked = isLockedNow()
            currentTarget = if (initialLocked) ScreenTarget.LOCK_SCREEN else ScreenTarget.HOME_SCREEN
            animationController.snapTo(currentTarget)

            registerScreenReceiver()
            WallpaperBlurCache.addListener(blurReadyListener)

            scope.launch {
                repository.settingsFlow.collectLatest { state ->
                    if (destroyed) return@collectLatest
                    latestState = state
                    typographyEngine.ensureFontLoaded(
                        importedFontPath = state.typography.importedFontPath,
                        importedFontFileName = state.typography.importedFontFileName,
                    )
                    if (canRender()) {
                        updateParallaxRegistration()
                        requestDrawNow()
                    }
                }
            }
        }

        override fun onSurfaceCreated(holder: SurfaceHolder?) {
            super.onSurfaceCreated(holder)
            surfaceValid = holder != null
            hwCanvasFailedCount = 0
            registerScreenReceiver()
            if (visible && surfaceValid) {
                screenInteractive = powerManager?.isInteractive != false
                screenOffAnimating = false
                syncTargetWithKeyguard(SystemClock.elapsedRealtime())
                updateParallaxRegistration()
                requestDrawNow()
            }
        }

        override fun onSurfaceChanged(holder: SurfaceHolder?, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceValid = holder != null
            surfaceWidth = width
            surfaceHeight = height
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && holder?.surface?.isValid == true) {
                holder.surface.setFrameRate(120f, android.view.Surface.FRAME_RATE_COMPATIBILITY_DEFAULT)
            }
            hwCanvasFailedCount = 0
            if (canRender()) {
                syncTargetWithKeyguard(SystemClock.elapsedRealtime())
                updateParallaxRegistration()
                requestDrawNow()
            }
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder?) {
            super.onSurfaceRedrawNeeded(holder)
            surfaceValid = holder != null
            if (canRender()) {
                syncTargetWithKeyguard(SystemClock.elapsedRealtime())
                updateParallaxRegistration()
                requestDrawNow()
            }
        }

        override fun onOffsetsChanged(
            xOffset: Float,
            yOffset: Float,
            xOffsetStep: Float,
            yOffsetStep: Float,
            xPixelOffset: Int,
            yPixelOffset: Int,
        ) {
            super.onOffsetsChanged(xOffset, yOffset, xOffsetStep, yOffsetStep, xPixelOffset, yPixelOffset)
            val validMultiStep = xOffsetStep.isFinite() && xOffsetStep in MIN_PAGE_STEP..0.99f
            val isUnitStep = xOffsetStep.isFinite() && xOffsetStep in 0.99f..1.01f

            if (isUnitStep) {
                val existingAnchor = homeAnchorOffset
                if (existingAnchor != null && abs(xOffset - existingAnchor) > 0.005f) {
                    seenTwoPageOffsetMove = true
                }
            }

            // Capture the launcher's resting Home Screen page offset once unlocked so
            // launchers whose main page isn't xOffset=0 (e.g. Samsung One UI with Discover
            // or centered home page) keep the clock centered inside the screen bounds.
            if (!isLockedNow() && xOffset.isFinite() && (validMultiStep || isUnitStep)) {
                val stepChanged = abs(xOffsetStep - lastObservedOffsetStep) > 0.005f
                if (homeAnchorOffset == null || stepChanged) {
                    homeAnchorOffset = snapOffsetToNearestPage(xOffset, xOffsetStep)
                    lastObservedOffsetStep = xOffsetStep
                    if (stepChanged) seenTwoPageOffsetMove = false
                }
            }

            val newScrollPx = computeHomeClockScrollPx(
                surfaceWidth = surfaceWidth,
                xOffset = xOffset,
                xOffsetStep = xOffsetStep,
                anchorOffset = homeAnchorOffset,
                allowUnitStep = seenTwoPageOffsetMove,
            )
            if (abs(newScrollPx - homeClockScrollPx) > 0.5f) {
                homeClockScrollPx = newScrollPx
                if (canRender() && (currentTarget == ScreenTarget.HOME_SCREEN || animationController.isAnimating(SystemClock.elapsedRealtime()))) {
                    requestDrawNow()
                }
            }
        }

        override fun onVisibilityChanged(visible: Boolean) {
            this.visible = visible
            if (visible) {
                screenInteractive = powerManager?.isInteractive != false
                if (screenInteractive) {
                    screenOffAnimating = false
                }
                registerScreenReceiver()
                syncTargetWithKeyguard(SystemClock.elapsedRealtime())
                updateParallaxRegistration()
                if (surfaceValid) {
                    requestDrawNow()
                }
            } else {
                // Keep the spring state intact (no snap!) so returning quickly feels seamless
                screenOffAnimating = false
                pauseRenderingAndSensors()
            }
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder?) {
            surfaceValid = false
            screenOffAnimating = false
            pauseRenderingAndSensors()
            super.onSurfaceDestroyed(holder)
        }

        override fun onDestroy() {
            destroyed = true
            visible = false
            surfaceValid = false
            screenOffAnimating = false
            pauseRenderingAndSensors()
            WallpaperBlurCache.removeListener(blurReadyListener)
            unregisterScreenReceiver()
            scope.cancel()
            renderer.release()
            super.onDestroy()
        }

        private fun canRender(): Boolean =
            !destroyed && visible && surfaceValid && (screenInteractive || screenOffAnimating)

        private fun isLockedNow(): Boolean = try {
            keyguardManager?.isKeyguardLocked == true
        } catch (_: Exception) {
            false
        }

        private fun queueOrStartUnlock(elapsedNow: Long) {
            if (canRender()) {
                pendingUnlockTransition = false
                currentTarget = ScreenTarget.HOME_SCREEN
                animationController.transitionTo(ScreenTarget.HOME_SCREEN, elapsedNow)
                updateParallaxRegistration()
                requestDrawNow()
            } else {
                // Defer until the wallpaper surface becomes visible so the full spring
                // bounce plays cleanly instead of finishing off-screen.
                pendingUnlockTransition = true
            }
        }

        private fun syncTargetWithKeyguard(elapsedNow: Long) {
            if (pendingUnlockTransition) {
                pendingUnlockTransition = false
                currentTarget = ScreenTarget.HOME_SCREEN
                animationController.transitionTo(ScreenTarget.HOME_SCREEN, elapsedNow)
                return
            }

            val locked = isLockedNow()
            val actualTarget = if (locked) ScreenTarget.LOCK_SCREEN else ScreenTarget.HOME_SCREEN
            if (actualTarget != currentTarget) {
                currentTarget = actualTarget
                animationController.transitionTo(actualTarget, elapsedNow)
            }
        }

        private fun pauseRenderingAndSensors() {
            cancelScheduledCallbacks()
            parallaxController.stop()
            tiltX = 0f
            tiltY = 0f
        }

        private fun cancelScheduledCallbacks() {
            handler.removeCallbacks(idleTickRunnable)
            handler.removeCallbacks(keyguardWatch)
            if (choreographerScheduled) {
                choreographer.removeFrameCallback(choreoCallback)
                choreographerScheduled = false
            }
        }

        private fun updateParallaxRegistration() {
            // BUG-03: Tilt parallax sensor runs exclusively on the Lock Screen.
            val lockCfg = latestState.configFor(ScreenTarget.LOCK_SCREEN)
            val depth = lockCfg.depth
            val shouldTrack = !destroyed &&
                visible &&
                surfaceValid &&
                screenInteractive &&
                currentTarget == ScreenTarget.LOCK_SCREEN &&
                depth.enabled &&
                depth.parallaxEnabled &&
                depth.parallaxStrength > 0.01f &&
                depthMapStore.hasDepthMap(lockCfg)

            if (shouldTrack) {
                parallaxController.start()
            } else {
                parallaxController.stop()
                // Reset tilt immediately only if settled/hidden; otherwise let it relax smoothly
                // along with depthFadeAlpha during the Unlock Fade Out.
                if (!canRender() || !animationController.isAnimating(SystemClock.elapsedRealtime())) {
                    tiltX = 0f
                    tiltY = 0f
                }
            }
        }

        private fun registerScreenReceiver() {
            if (receiverRegistered || destroyed) return
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_UNLOCKED)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    applicationContext.registerReceiver(
                        screenStateReceiver,
                        filter,
                        Context.RECEIVER_EXPORTED,
                    )
                } else {
                    applicationContext.registerReceiver(screenStateReceiver, filter)
                }
                receiverRegistered = true
            } catch (e: Exception) {
                Log.w(TAG, "Failed registering screen state receiver", e)
            }
        }

        private fun unregisterScreenReceiver() {
            if (!receiverRegistered) return
            try {
                applicationContext.unregisterReceiver(screenStateReceiver)
            } catch (_: Exception) {
                // Already unregistered
            }
            receiverRegistered = false
        }

        private fun requestDrawNow() {
            if (!canRender()) return
            handler.removeCallbacks(idleTickRunnable)
            if (!choreographerScheduled) {
                choreographerScheduled = true
                choreographer.postFrameCallback(choreoCallback)
            }
        }

        private fun drawNextFrame(fromChoreographer: Boolean) {
            if (!canRender()) return
            val holder = surfaceHolder ?: return
            // usa o instante do vsync para o movimento não tremer
            val lagMs = if (fromChoreographer) (System.nanoTime() - frameTimeNanos) / 1_000_000L else 0L
            val elapsedNow = SystemClock.elapsedRealtime() - lagMs
            val wallNow = System.currentTimeMillis()
            var stillAnimating = false

            try {
                val metadata = typographyEngine.getCurrentMetadata()

                val animFrame = animationController.computeFrame(
                    nowMs = elapsedNow,
                    lockClock = latestState.typography.lockClock,
                    homeClock = latestState.typography.homeClock,
                    metadata = metadata,
                )
                stillAnimating = animFrame.transitionActive

                val canvas = lockSafeCanvas(holder)
                if (canvas != null) {
                    try {
                        val w = if (surfaceWidth > 0) surfaceWidth else canvas.width
                        val h = if (surfaceHeight > 0) surfaceHeight else canvas.height
                        val targetConfig = latestState.configFor(currentTarget)
                        renderer.drawFrame(
                            canvas = canvas,
                            width = w,
                            height = h,
                            state = latestState,
                            screenConfig = targetConfig,
                            animationFrame = animFrame,
                            nowMillis = wallNow,
                            drawClockOverlay = true,
                            parallaxTiltX = tiltX,
                            parallaxTiltY = tiltY,
                            homeClockScrollX = homeClockScrollPx,
                        )
                    } finally {
                        try {
                            holder.unlockCanvasAndPost(canvas)
                        } catch (_: Exception) {
                            // Surface may have been torn down mid-frame
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Recovered from wallpaper draw error", e)
            } finally {
                if (!stillAnimating && currentTarget == ScreenTarget.HOME_SCREEN) {
                    tiltX = 0f
                    tiltY = 0f
                }
                handler.removeCallbacks(keyguardWatch)
                if (currentTarget == ScreenTarget.LOCK_SCREEN && screenInteractive && isLockedNow()) {
                    handler.postDelayed(keyguardWatch, 32L)
                }
                if (screenOffAnimating && !stillAnimating) {
                    // Screen-off spring finished cleanly — now stop rendering until wake
                    screenOffAnimating = false
                    cancelScheduledCallbacks()
                } else if (canRender()) {
                    if (stillAnimating) {
                        if (!choreographerScheduled) {
                            choreographerScheduled = true
                            choreographer.postFrameCallback(choreoCallback)
                        }
                    } else if (screenInteractive) {
                        val delayMs = if (latestState.typography.showSeconds) {
                            1000L - (wallNow % 1000L)
                        } else {
                            60_000L - (wallNow % 60_000L)
                        }.coerceIn(50L, 60_000L)
                        handler.removeCallbacks(idleTickRunnable)
                        handler.postDelayed(idleTickRunnable, delayMs)
                    }
                } else if (fromChoreographer && !destroyed) {
                    cancelScheduledCallbacks()
                }
            }
        }

        private fun lockSafeCanvas(holder: SurfaceHolder): android.graphics.Canvas? {
            if (!surfaceValid || !holder.surface.isValid) return null
            if (hwCanvasFailedCount < 3) {
                try {
                    val hwCanvas = holder.lockHardwareCanvas()
                    if (hwCanvas != null) {
                        hwCanvasFailedCount = 0
                        return hwCanvas
                    }
                } catch (_: Exception) {
                    hwCanvasFailedCount++
                }
            }
            return try {
                holder.lockCanvas()
            } catch (_: Exception) {
                null
            }
        }
    }

    companion object {
        private const val TAG = "DynamicClockWallpaper"
        private const val MIN_PAGE_STEP = 0.04f

        internal fun snapOffsetToNearestPage(xOffset: Float, xOffsetStep: Float): Float {
            val clamped = xOffset.coerceIn(0f, 1f)
            if (!xOffsetStep.isFinite() || xOffsetStep < MIN_PAGE_STEP) return clamped
            val nearest = kotlin.math.round(clamped / xOffsetStep) * xOffsetStep
            return nearest.coerceIn(0f, 1f)
        }

        /**
         * Translates Android launcher wallpaper scroll offsets into the Home Screen clock's
         * horizontal pixel offset relative to [anchorOffset] (the user's main Home Screen page).
         *
         * - Ignores `xPixelOffset` completely because OEM launchers (e.g. Samsung One UI) use it
         *   for wide-wallpaper parallax and report negative values even on the primary home page,
         *   which previously clipped the clock off the left side of the screen.
         * - When resting on the anchored Home Screen page (`xOffset == anchorOffset`), returns `0f`.
         * - Swiping right/left to adjacent pages translates the clock 1:1 with the app icons.
         */
        internal fun computeHomeClockScrollPx(
            surfaceWidth: Int,
            xOffset: Float,
            xOffsetStep: Float,
            anchorOffset: Float?,
            allowUnitStep: Boolean = false,
        ): Float {
            if (surfaceWidth <= 0 || !xOffset.isFinite() || anchorOffset == null || !anchorOffset.isFinite()) {
                return 0f
            }
            val clampedOffset = xOffset.coerceIn(0f, 1f)
            val clampedAnchor = anchorOffset.coerceIn(0f, 1f)
            val delta = clampedOffset - clampedAnchor
            return when {
                xOffsetStep.isFinite() && xOffsetStep in MIN_PAGE_STEP..0.99f -> {
                    -(delta / xOffsetStep) * surfaceWidth.toFloat()
                }
                xOffsetStep.isFinite() && xOffsetStep in 0.99f..1.01f && allowUnitStep -> {
                    -delta * surfaceWidth.toFloat()
                }
                else -> 0f
            }
        }
    }
}
