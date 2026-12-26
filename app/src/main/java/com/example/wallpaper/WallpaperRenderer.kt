package com.example.wallpaper

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.animation.ClockAnimationFrame
import com.example.depth.DepthMapStore
import com.example.model.ClockLayout
import com.example.model.ClockScreenTransform
import com.example.model.ScreenTarget
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import com.example.model.WallpaperSettingsState
import com.example.typography.TypographyEngine
import com.example.util.ImageOrientation
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure Android Canvas wallpaper renderer shared identically between the
 * in-app live preview and [DynamicClockWallpaperService].
 *
 * Importantly, measures real glyph ink bounds via [Paint.getTextBounds] so variable
 * fonts like OPPO Big-Clock 06 (whose OpenType descender is -3540 to accommodate
 * downward HGHT stretching) always anchor accurately from the top edge.
 */
class WallpaperRenderer(
    private val context: Context,
    val typographyEngine: TypographyEngine,
) {
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val grainPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clockPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        textAlign = Paint.Align.CENTER
    }
    private val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = ResourcesCompat.getFont(context, R.font.inter)
    }

    private val drawMatrix = Matrix()
    private val colorMatrix = ColorMatrix()
    private val boundsRect = RectF()
    private val glassLayerBounds = RectF()
    private val inkRect = Rect()
    private val lineRect = Rect()
    private val colonRect = Rect()
    private val srcInXfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
    private val srcAtopXfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    private val compositePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fgLayerPaint = Paint()
    private val hsvScratch = FloatArray(3)
    private var widthScratch = FloatArray(8)

    private var cachedSourceKey: String? = null
    private var cachedBitmap: Bitmap? = null
    private var cachedSampledLuminance: Float = 0.25f
    private var cachedSampledAccentColor: Int = Color.rgb(225, 198, 178)

    // Cached ColorMatrixColorFilter (avoids per-frame allocation when brightness/contrast are unchanged)
    private var cachedFilterBrightness: Float = Float.NaN
    private var cachedFilterContrast: Float = Float.NaN
    private var cachedColorFilter: ColorMatrixColorFilter? = null

    // Cached RadialGradient vignette shader
    private var cachedVignetteW: Int = -1
    private var cachedVignetteH: Int = -1
    private var cachedVignetteAlpha: Int = -1
    private var cachedVignetteShader: RadialGradient? = null

    // Cached frosted-glass & rim LinearGradient shaders
    private var cachedGlassGradTop: Int = Int.MIN_VALUE
    private var cachedGlassGradBottom: Int = Int.MIN_VALUE
    private var cachedGlassTopColor: Int = 0
    private var cachedGlassBottomColor: Int = 0
    private var cachedGlassShader: LinearGradient? = null

    private var cachedRimGradTop: Int = Int.MIN_VALUE
    private var cachedRimGradBottom: Int = Int.MIN_VALUE
    private var cachedRimTopColor: Int = 0
    private var cachedRimBottomColor: Int = 0
    private var cachedRimShader: LinearGradient? = null

    // Cached Lock & Home layout geometries (constant across transition frames)
    private var cachedLockGeomKey: GeomCacheKey? = null
    private var cachedLockGeom: ScreenClockGeometry? = null
    private var cachedHomeGeomKey: GeomCacheKey? = null
    private var cachedHomeGeom: ScreenClockGeometry? = null

    // Cached static frosted-glass composite bitmap (bypasses saveLayer & 5 draw passes when idle)
    private var cachedGlassCompositeKey: GlassCompositeKey? = null
    private var cachedGlassCompositeBitmap: Bitmap? = null
    private var cachedGlassCompositeLeft: Int = 0
    private var cachedGlassCompositeTop: Int = 0

    private val depthMapStore = DepthMapStore(context.applicationContext)
    private val depthWarpMesh = DepthWarpMesh()
    private var cachedDepthKey: String? = null
    private var cachedDepthBitmap: Bitmap? = null
    private var cachedForegroundKey: String? = null
    private var cachedForegroundBitmap: Bitmap? = null
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var grainShader: BitmapShader? = null

    private val hour24Format = SimpleDateFormat("HH", Locale.getDefault())
    private val hour12Format = SimpleDateFormat("h", Locale.getDefault())
    private val minuteFormat = SimpleDateFormat("mm", Locale.getDefault())
    private val amPmFormat = SimpleDateFormat("a", Locale.getDefault())
    private val full24TimeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val full12TimeFormat = SimpleDateFormat("h:mm", Locale.getDefault())
    private val secondsFormat = SimpleDateFormat("ss", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("EEE, d MMM", Locale.getDefault())

    fun drawFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        state: WallpaperSettingsState,
        screenConfig: WallpaperScreenConfig,
        animationFrame: ClockAnimationFrame,
        nowMillis: Long,
        drawClockOverlay: Boolean = true,
        showDepthPreview: Boolean = false,
        depthRevision: Int = 0,
        parallaxTiltX: Float = 0f,
        parallaxTiltY: Float = 0f,
        homeClockScrollX: Float = 0f,
        outClockBounds: RectF? = null,
    ) {
        if (width <= 0 || height <= 0) return

        boundsRect.set(0f, 0f, width.toFloat(), height.toFloat())

        // Coordinated Lock <-> Home transition parameters (background, clock glass, and foreground share exact scale)
        val visualMix = animationFrame.screenMix.coerceIn(0f, 1f)
        val lockCfg = state.configFor(ScreenTarget.LOCK_SCREEN)
        val homeCfg = state.configFor(ScreenTarget.HOME_SCREEN)
        val lockDepth = lockCfg.depth
        val lockResolved = lockCfg.effects.resolveRenderedEffects()
        val homeResolved = homeCfg.effects.resolveRenderedEffects()
        val activeResolved = screenConfig.effects.resolveRenderedEffects()

        // BUG-03: Depth Effect is exclusive to the Lock Screen and smoothly fades out/in
        // in lockstep with the Unlock <-> Lock spring transition.
        val depthFadeAlpha = computeDepthFadeAlpha(visualMix)
        val sameBackdropAsLock = screenConfig.preset == lockCfg.preset &&
            screenConfig.customImagePath == lockCfg.customImagePath

        // 1. Background image or studio gradient (decoded at original resolution with EXIF orientation)
        val sourceBitmap = resolveBackdropBitmap(screenConfig)
        val depthBitmap = if (
            sourceBitmap != null &&
            lockDepth.enabled &&
            (showDepthPreview || (sameBackdropAsLock && depthFadeAlpha > 0.005f))
        ) {
            resolveDepthBitmap(lockCfg, depthRevision)
        } else {
            null
        }
        val depthActive = lockDepth.enabled && sameBackdropAsLock && depthBitmap != null && depthFadeAlpha > 0.005f

        // Optional editor-only grayscale depth map inspection mode
        if (showDepthPreview && depthBitmap != null) {
            imagePaint.colorFilter = null
            imagePaint.alpha = 255
            drawCenterCrop(canvas, depthBitmap, width.toFloat(), height.toFloat(), screenConfig.imageScale)
            outClockBounds?.setEmpty()
            return
        }

        // IMP-02: Lock and Home always have independent effects, so crossfade smoothly whenever
        // both screens share the same backdrop (even when matchLockScreen == true).
        val samePresetBoth = lockCfg.preset == homeCfg.preset && lockCfg.customImagePath == homeCfg.customImagePath
        val crossfadeDiffBg = animationFrame.transitionActive && samePresetBoth
        val effBrightness = if (crossfadeDiffBg) lerp(lockResolved.brightness, homeResolved.brightness, visualMix) else activeResolved.brightness
        val effContrast = if (crossfadeDiffBg) lerp(lockResolved.contrast, homeResolved.contrast, visualMix) else activeResolved.contrast
        val effVignette = if (crossfadeDiffBg) lerp(lockResolved.vignette, homeResolved.vignette, visualMix) else activeResolved.vignette
        val effGrain = if (crossfadeDiffBg) lerp(lockResolved.filmGrain, homeResolved.filmGrain, visualMix) else activeResolved.filmGrain

        val baseWallpaperScale = if (crossfadeDiffBg && !state.matchLockScreen) {
            lerp(lockCfg.imageScale, homeCfg.imageScale, visualMix)
        } else {
            screenConfig.imageScale
        }
        val coordinatedDepthScale = if (state.matchLockScreen) {
            lerp(1.0f, 1.030f, visualMix)
        } else {
            1.0f
        }

        // BUG-05 + Regression Fix: Single-surface continuous 3D tilt deformation via DepthWarpMesh.
        // The overscale margin scales smoothly with depthFadeAlpha and is applied identically to
        // both the warped mesh and flat drawCenterCrop, completely eliminating any zoom/teleport
        // jump when tilt sensors start, settle, unlock, or lock.
        val parallaxConfigured = lockDepth.enabled &&
            lockDepth.parallaxEnabled &&
            lockDepth.parallaxStrength > 0.01f &&
            sameBackdropAsLock &&
            depthBitmap != null &&
            depthWarpMesh.isReady()
        val parallaxActive = depthActive && parallaxConfigured
        val maxWarpPx = if (parallaxConfigured) width * 0.042f * lockDepth.parallaxStrength.coerceIn(0f, 1f) else 0f
        val smoothWarpMarginPx = if (parallaxConfigured) {
            (maxWarpPx * DepthWarpMesh.MARGIN_FACTOR + 2f) * depthFadeAlpha
        } else {
            0f
        }
        val effectiveTiltX = if (parallaxActive) parallaxTiltX * depthFadeAlpha else 0f
        val effectiveTiltY = if (parallaxActive) parallaxTiltY * depthFadeAlpha else 0f
        val warpActive = parallaxActive && (abs(effectiveTiltX) > 0.001f || abs(effectiveTiltY) > 0.001f)

        val baseScale = (baseWallpaperScale * coordinatedDepthScale).coerceIn(1.0f, 1.55f)
        val effectiveScale = if (sourceBitmap != null && smoothWarpMarginPx > 0.01f) {
            DepthWarpMesh.computeWarpOverscaleMultiplier(
                dstWidth = width.toFloat(),
                dstHeight = height.toFloat(),
                srcWidth = sourceBitmap.width.toFloat(),
                srcHeight = sourceBitmap.height.toFloat(),
                baseUserScale = baseScale,
                marginPx = smoothWarpMarginPx,
            ).coerceIn(1.0f, 1.65f)
        } else {
            baseScale
        }
        val activeMeshVerts: FloatArray? = if (warpActive && sourceBitmap != null) {
            depthWarpMesh.updateVertices(
                dstWidth = width.toFloat(),
                dstHeight = height.toFloat(),
                srcWidth = sourceBitmap.width.toFloat(),
                srcHeight = sourceBitmap.height.toFloat(),
                baseUserScale = baseScale,
                tiltX = effectiveTiltX,
                tiltY = effectiveTiltY,
                maxWarpPx = maxWarpPx,
                marginPx = smoothWarpMarginPx,
            )
        } else {
            null
        }

        val clockShiftX = if (warpActive) effectiveTiltX * maxWarpPx * 0.14f else 0f
        val clockShiftY = if (warpActive) effectiveTiltY * maxWarpPx * 0.14f else 0f

        val baseBgBlur = activeResolved.blurRadius.roundToInt().coerceIn(0, 28)
        val depthBlurRadius = lockDepth.depthBlurAmount.roundToInt().coerceIn(0, 28)
        val hasDepthBlurLayer = depthActive && depthBlurRadius > baseBgBlur && depthFadeAlpha > 0.005f

        val effectiveDimAmount = if (crossfadeDiffBg) {
            lerp(lockResolved.dimAmount, homeResolved.dimAmount, visualMix)
        } else {
            activeResolved.dimAmount
        }

        val activeSourceKey = cachedSourceKey ?: "none"
        var fgSourceBitmap: Bitmap? = sourceBitmap
        var fgSourceBlurRadius = 0
        if (sourceBitmap != null) {
            applyBrightnessContrast(effBrightness, effContrast)
            val lockBlur = lockResolved.blurRadius.roundToInt().coerceIn(0, 28)
            val lockFgBlur = lockResolved.foregroundBlurRadius.roundToInt().coerceIn(0, 28)
            val homeBlur = homeResolved.blurRadius.roundToInt().coerceIn(0, 28)
            val lockBmp = if (lockBlur > 0 && (crossfadeDiffBg || baseBgBlur == lockBlur || (depthActive && lockFgBlur > 0))) {
                WallpaperBlurCache.getOrRequestBlur(activeSourceKey, sourceBitmap, lockBlur, forClockGlass = false)
            } else {
                sourceBitmap
            }
            if (depthActive) {
                if (lockFgBlur > 0) {
                    fgSourceBitmap = lockBmp
                    fgSourceBlurRadius = lockFgBlur
                } else {
                    fgSourceBitmap = sourceBitmap
                    fgSourceBlurRadius = 0
                }
            }
            if (crossfadeDiffBg && lockBlur != homeBlur) {
                val homeBmp = if (homeBlur > 0) {
                    WallpaperBlurCache.getOrRequestBlur(activeSourceKey, sourceBitmap, homeBlur, forClockGlass = false)
                } else {
                    sourceBitmap
                }
                imagePaint.alpha = 255
                drawBackdropBitmap(canvas, lockBmp, width.toFloat(), height.toFloat(), effectiveScale, activeMeshVerts)
                val blendAlpha = (visualMix * 255f).roundToInt().coerceIn(0, 255)
                if (blendAlpha > 0) {
                    imagePaint.alpha = blendAlpha
                    drawBackdropBitmap(canvas, homeBmp, width.toFloat(), height.toFloat(), effectiveScale, activeMeshVerts)
                    imagePaint.alpha = 255
                }
            } else {
                val bitmapToDraw = if (baseBgBlur > 0) {
                    if (baseBgBlur == lockBlur) {
                        lockBmp
                    } else {
                        WallpaperBlurCache.getOrRequestBlur(activeSourceKey, sourceBitmap, baseBgBlur, forClockGlass = false)
                    }
                } else {
                    sourceBitmap
                }
                imagePaint.alpha = 255
                drawBackdropBitmap(canvas, bitmapToDraw, width.toFloat(), height.toFloat(), effectiveScale, activeMeshVerts)
            }

            // Depth-based background blur smoothly fades out/in via alpha (avoids blur cache thrashing)
            if (hasDepthBlurLayer) {
                val depthBlurBmp = WallpaperBlurCache.getOrRequestBlur(
                    activeSourceKey,
                    sourceBitmap,
                    depthBlurRadius,
                    forClockGlass = false,
                )
                imagePaint.alpha = (depthFadeAlpha * 255f).roundToInt().coerceIn(0, 255)
                drawBackdropBitmap(canvas, depthBlurBmp, width.toFloat(), height.toFloat(), effectiveScale, activeMeshVerts)
                imagePaint.alpha = 255
            }
        } else {
            drawStudioBackdrop(canvas, width.toFloat(), height.toFloat(), screenConfig, effBrightness, effContrast)
        }

        // BUG-04: Home screen clock follows horizontal page navigation; stays anchored on Lock Screen.
        val effectiveHomeScrollX = homeClockScrollX * visualMix
        val clockOffScreen = abs(effectiveHomeScrollX) > width * 1.15f

        // Pre-compute unified clock layout plan for rendering and bounds reporting
        val clockPlan = if (drawClockOverlay && !clockOffScreen) {
            prepareClockLayoutPlan(
                width = width.toFloat(),
                height = height.toFloat(),
                state = state,
                screenConfig = screenConfig,
                animationFrame = animationFrame,
                nowMillis = nowMillis,
            )
        } else {
            null
        }
        val clockBlurLevel = state.typography.clockBackdropBlurIntensity.roundToInt().coerceIn(2, 28)

        // 2. Foreground cutout only needed when depth is actively visible on Lock Screen (or fading).
        // BUG-07: Cut from the exact same Lock Screen blur bitmap as the backdrop while keeping
        // the alpha mask sized from the original full-res sourceBitmap so edges stay razor-crisp.
        val foregroundBitmap = if (depthActive && sourceBitmap != null && fgSourceBitmap != null && depthBitmap != null) {
            resolveForegroundCutout(
                source = fgSourceBitmap,
                maskRefWidth = sourceBitmap.width,
                maskRefHeight = sourceBitmap.height,
                sourceBlurRadius = fgSourceBlurRadius,
                depthMap = depthBitmap,
                threshold = lockDepth.foregroundThreshold,
                softness = lockDepth.edgeSoftness,
                revision = depthRevision,
            )
        } else {
            null
        }
        val fgAlpha = (depthFadeAlpha * 255f).roundToInt().coerceIn(0, 255)
        val drawFgUnderClock = foregroundBitmap != null && fgAlpha > 0 && !lockDepth.clockOverlapEnabled && hasDepthBlurLayer
        val drawFgOverClock = foregroundBitmap != null && fgAlpha > 0 && lockDepth.clockOverlapEnabled

        if (drawFgUnderClock && foregroundBitmap != null) {
            applyBrightnessContrast(effBrightness, effContrast)
            imagePaint.alpha = fgAlpha
            drawBackdropBitmap(canvas, foregroundBitmap, width.toFloat(), height.toFloat(), effectiveScale, activeMeshVerts)
            imagePaint.alpha = 255
        }

        // 3. Dim overlay (applied uniformly over both sharp & masked blurred wallpaper)
        if (effectiveDimAmount > 0.005f) {
            overlayPaint.shader = null
            overlayPaint.colorFilter = null
            overlayPaint.color = Color.argb((effectiveDimAmount.coerceIn(0f, 0.85f) * 255f).roundToInt(), 8, 10, 14)
            canvas.drawRect(boundsRect, overlayPaint)
        }

        // 4. Soft edge vignette (cached shader to avoid per-frame allocation)
        if (effVignette > 0.005f) {
            val alpha = (effVignette.coerceIn(0f, 0.85f) * 190f).roundToInt()
            if (cachedVignetteShader == null || cachedVignetteW != width || cachedVignetteH != height || cachedVignetteAlpha != alpha) {
                val radius = max(width, height) * 0.78f
                cachedVignetteW = width
                cachedVignetteH = height
                cachedVignetteAlpha = alpha
                cachedVignetteShader = RadialGradient(
                    width * 0.5f,
                    height * 0.45f,
                    radius,
                    intArrayOf(Color.TRANSPARENT, Color.argb(alpha, 6, 8, 12)),
                    floatArrayOf(0.45f, 1.0f),
                    Shader.TileMode.CLAMP,
                )
            }
            overlayPaint.colorFilter = null
            overlayPaint.color = Color.WHITE
            overlayPaint.shader = cachedVignetteShader
            canvas.drawRect(boundsRect, overlayPaint)
            overlayPaint.shader = null
        }

        // 5. Optional subtle monochrome film grain (applied uniformly over the entire frame)
        if (effGrain > 0.005f) {
            ensureGrainShader()
            grainPaint.shader = grainShader
            grainPaint.alpha = (effGrain.coerceIn(0f, 0.4f) * 170f).roundToInt()
            canvas.drawRect(boundsRect, grainPaint)
        }

        // 6. Crisp Dynamic Variable Typography Clock (normal opaque or true frosted-glass glyphs)
        if (clockPlan != null) {
            val totalClockShiftX = clockShiftX + effectiveHomeScrollX
            val totalClockShiftY = clockShiftY
            val needsTranslate = abs(totalClockShiftX) > 0.01f || abs(totalClockShiftY) > 0.01f
            if (needsTranslate) {
                canvas.save()
                canvas.translate(totalClockShiftX, totalClockShiftY)
            }
            drawClockFromPlan(
                canvas = canvas,
                width = width.toFloat(),
                height = height.toFloat(),
                plan = clockPlan,
                sourceKey = activeSourceKey,
                sourceBitmap = sourceBitmap,
                effectiveScale = effectiveScale,
                effectiveBgBlur = if (hasDepthBlurLayer) depthBlurRadius else baseBgBlur,
                meshVerts = activeMeshVerts,
                clockOffsetX = totalClockShiftX,
                clockOffsetY = totalClockShiftY,
                frostedGlassEnabled = state.typography.clockBackdropBlurEnabled,
                blurLevel = clockBlurLevel,
                glassOpacity = state.typography.clockGlassOpacity.coerceIn(0.15f, 0.95f),
                edgeLightEnabled = state.typography.clockEdgeLightEnabled,
                edgeLightIntensity = state.typography.clockEdgeLightIntensity.coerceIn(0f, 1f),
                outClockBounds = outClockBounds,
            )
            if (needsTranslate) {
                canvas.restore()
            }
        } else {
            outClockBounds?.setEmpty()
        }

        // 7. Depth foreground overlap layer (Lock Screen only, smoothly fades out/in via fgAlpha)
        // Uses the EXACT same meshVerts as the backdrop so pixels lock 1:1 with zero ghosting.
        // BUG-07: When dim, vignette, or film grain are active, isolate the foreground cutout into
        // a single alpha-weighted saveLayer and composite those overlays via SRC_ATOP so they match
        // the backdrop pixel-for-pixel without double-applying to the background or clock.
        if (drawFgOverClock && foregroundBitmap != null) {
            val isolatePostEffects = shouldIsolateForegroundPostEffects(
                dimAmount = effectiveDimAmount,
                vignette = effVignette,
                filmGrain = effGrain,
            )
            if (isolatePostEffects) {
                fgLayerPaint.alpha = fgAlpha
                val fgSave = canvas.saveLayer(boundsRect, fgLayerPaint)
                try {
                    applyBrightnessContrast(effBrightness, effContrast)
                    imagePaint.alpha = 255
                    drawBackdropBitmap(canvas, foregroundBitmap, width.toFloat(), height.toFloat(), effectiveScale, activeMeshVerts)

                    if (effectiveDimAmount > 0.005f) {
                        overlayPaint.shader = null
                        overlayPaint.colorFilter = null
                        overlayPaint.xfermode = srcAtopXfermode
                        overlayPaint.color = Color.argb((effectiveDimAmount.coerceIn(0f, 0.85f) * 255f).roundToInt(), 8, 10, 14)
                        canvas.drawRect(boundsRect, overlayPaint)
                    }
                    if (effVignette > 0.005f && cachedVignetteShader != null) {
                        overlayPaint.colorFilter = null
                        overlayPaint.xfermode = srcAtopXfermode
                        overlayPaint.color = Color.WHITE
                        overlayPaint.shader = cachedVignetteShader
                        canvas.drawRect(boundsRect, overlayPaint)
                    }
                    if (effGrain > 0.005f && grainShader != null) {
                        grainPaint.shader = grainShader
                        grainPaint.xfermode = srcAtopXfermode
                        grainPaint.alpha = (effGrain.coerceIn(0f, 0.4f) * 170f).roundToInt()
                        canvas.drawRect(boundsRect, grainPaint)
                    }
                } finally {
                    overlayPaint.xfermode = null
                    overlayPaint.shader = null
                    overlayPaint.colorFilter = null
                    grainPaint.xfermode = null
                    imagePaint.alpha = 255
                    canvas.restoreToCount(fgSave)
                }
            } else {
                applyBrightnessContrast(effBrightness, effContrast)
                imagePaint.alpha = fgAlpha
                drawBackdropBitmap(canvas, foregroundBitmap, width.toFloat(), height.toFloat(), effectiveScale, activeMeshVerts)
                imagePaint.alpha = 255
            }
        }
    }

    private fun drawStudioBackdrop(
        canvas: Canvas,
        width: Float,
        height: Float,
        screenConfig: WallpaperScreenConfig,
        brightness: Float,
        contrast: Float,
    ) {
        val base = applyColorTransformToColor(
            screenConfig.solidBaseColor.toInt(),
            brightness,
            contrast,
        )
        val secondary = applyColorTransformToColor(
            screenConfig.solidSecondaryColor.toInt(),
            brightness,
            contrast,
        )
        overlayPaint.colorFilter = null
        overlayPaint.shader = LinearGradient(
            0f,
            0f,
            width * 0.4f,
            height,
            intArrayOf(base, secondary),
            floatArrayOf(0.1f, 1.0f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width, height, overlayPaint)
        overlayPaint.shader = null
        cachedSampledLuminance = computeLuminance(base)
        cachedSampledAccentColor = blendColors(base, secondary, 0.45f)
    }

    private data class GeomCacheKey(
        val isHome: Boolean,
        val layout: ClockLayout,
        val fontSizeSp: Float,
        val letterSpacingEm: Float,
        val lineHeightFactor: Float,
        val positionX: Float,
        val positionY: Float,
        val axisValues: Map<String, Float>,
        val width: Float,
        val height: Float,
        val hours: String,
        val minutes: String,
        val dateText: String,
        val secondsText: String,
        val showDate: Boolean,
        val showSeconds: Boolean,
        val fontId: String,
    )

    private data class GlassCompositeKey(
        val width: Int,
        val height: Int,
        val sourceKey: String,
        val blurBitmapId: Int,
        val fontId: String,
        val variationSettings: String?,
        val typefaceId: Int,
        val fontSizePxBits: Int,
        val letterSpacingBits: Int,
        val hoursText: String,
        val minutesText: String,
        val hoursCxBits: Int,
        val hoursBaseBits: Int,
        val minutesCxBits: Int,
        val minutesBaseBits: Int,
        val colonCxBits: Int,
        val colonBaseBits: Int,
        val colonAlphaBits: Int,
        val colonScaleXBits: Int,
        val colonScaleYBits: Int,
        val digitsLeftBits: Int,
        val digitsTopBits: Int,
        val digitsRightBits: Int,
        val digitsBottomBits: Int,
        val effectiveScaleBits: Int,
        val effectiveDimBits: Int,
        val brightnessBits: Int,
        val contrastBits: Int,
        val glassOpacityBits: Int,
        val edgeLightEnabled: Boolean,
        val edgeLightIntensityBits: Int,
        val onePlusRed: Boolean,
        val clockBaseColor: Int,
        val accentColor: Int,
    )

    private class ScreenClockGeometry(
        val fontSizePx: Float,
        val letterSpacing: Float,
        val hoursCenterX: Float,
        val hoursBaseline: Float,
        val minutesCenterX: Float,
        val minutesBaseline: Float,
        val colonCenterX: Float,
        val colonBaseline: Float,
        val colonAlpha: Float,
        val colonScaleX: Float,
        val colonScaleY: Float,
        val dateCenterX: Float,
        val dateBaseline: Float,
        val secondsCenterX: Float,
        val secondsBaseline: Float,
        val metaSizePx: Float,
        val metaLetterSpacing: Float,
        val inkTop: Float,
        val inkBottom: Float,
    )

    private class ClockLayoutPlan(
        val fontSizePx: Float,
        val letterSpacing: Float,
        val variationSettings: String?,
        val clockBaseColor: Int,
        val shadowAlpha: Int,
        val onePlusRed: Boolean,
        val showDate: Boolean,
        val showSeconds: Boolean,
        val dateText: String,
        val secondsText: String,
        val metaSizePx: Float,
        val metaLetterSpacing: Float,
        val dateCenterX: Float,
        val dateBaseline: Float,
        val secondsCenterX: Float,
        val secondsBaseline: Float,
        val sideMargin: Float,
        val hoursText: String,
        val minutesText: String,
        val hoursCenterX: Float,
        val hoursBaseline: Float,
        val minutesCenterX: Float,
        val minutesBaseline: Float,
        val colonCenterX: Float,
        val colonBaseline: Float,
        val colonAlpha: Float,
        val colonScaleX: Float,
        val colonScaleY: Float,
        val digitsLeft: Float,
        val digitsTop: Float,
        val digitsRight: Float,
        val digitsBottom: Float,
        val inkLeft: Float,
        val inkTop: Float,
        val inkRight: Float,
        val inkBottom: Float,
        val resolvedTypeface: android.graphics.Typeface,
        val isAnimating: Boolean,
    )

    private fun prepareClockLayoutPlan(
        width: Float,
        height: Float,
        state: WallpaperSettingsState,
        screenConfig: WallpaperScreenConfig,
        animationFrame: ClockAnimationFrame,
        nowMillis: Long,
    ): ClockLayoutPlan {
        val type = state.typography
        val refScale = width / 360f
        val safeMix = animationFrame.screenMix
        val clampedMix = safeMix.coerceIn(0f, 1f)

        val date = Date(nowMillis)
        val is24Hour = type.timeFormat.resolveIs24Hour(DateFormat.is24HourFormat(context))
        val hours = if (is24Hour) hour24Format.format(date) else hour12Format.format(date)
        val minutes = minuteFormat.format(date)
        val amPmText = if (!is24Hour) amPmFormat.format(date).uppercase(Locale.getDefault()) else ""
        val rawDateText = dateFormat.format(date)
        val effectiveDateText = when {
            type.showDate && amPmText.isNotEmpty() -> "$rawDateText · $amPmText"
            type.showDate -> rawDateText
            amPmText.isNotEmpty() -> amPmText
            else -> ""
        }
        val showMetaDate = effectiveDateText.isNotEmpty()
        val secRaw = secondsFormat.format(date)
        val sideMargin = width * 0.05f

        val fontMeta = typographyEngine.getCurrentMetadata()
        val activeFontId = "${fontMeta.familyName}|${fontMeta.fileName}|${fontMeta.filePath ?: "bundled"}"
        val lockSecondsText = if (type.lockClock.layout == ClockLayout.BIG) "${secRaw}s" else ":$secRaw"
        val homeSecondsText = if (type.homeClock.layout == ClockLayout.BIG) "${secRaw}s" else ":$secRaw"

        val lockGeom = resolveCachedGeometry(
            cfg = type.lockClock,
            isHome = false,
            width = width,
            height = height,
            refScale = refScale,
            sideMargin = sideMargin,
            hours = hours,
            minutes = minutes,
            dateText = effectiveDateText,
            secondsText = lockSecondsText,
            showDate = showMetaDate,
            showSeconds = type.showSeconds,
            fontId = activeFontId,
            animating = false,
        )
        val homeGeom = resolveCachedGeometry(
            cfg = type.homeClock,
            isHome = true,
            width = width,
            height = height,
            refScale = refScale,
            sideMargin = sideMargin,
            hours = hours,
            minutes = minutes,
            dateText = effectiveDateText,
            secondsText = homeSecondsText,
            showDate = showMetaDate,
            showSeconds = type.showSeconds,
            fontId = activeFontId,
            animating = animationFrame.transitionActive,
        )

        // Resolve live morphed font variation settings & typeface from the continuous spring state
        val morphedFontSizePx = lerp(lockGeom.fontSizePx, homeGeom.fontSizePx, safeMix).coerceAtLeast(24f)
        val morphedLetterSpacing = lerp(lockGeom.letterSpacing, homeGeom.letterSpacing, safeMix)
        val morphedHoursCx = lerp(lockGeom.hoursCenterX, homeGeom.hoursCenterX, safeMix)
        val morphedHoursBaseline = lerp(lockGeom.hoursBaseline, homeGeom.hoursBaseline, safeMix)
        val morphedMinutesCx = lerp(lockGeom.minutesCenterX, homeGeom.minutesCenterX, safeMix)
        val morphedMinutesBaseline = lerp(lockGeom.minutesBaseline, homeGeom.minutesBaseline, safeMix)
        val morphedColonCx = lerp(lockGeom.colonCenterX, homeGeom.colonCenterX, safeMix)
        val morphedColonBaseline = lerp(lockGeom.colonBaseline, homeGeom.colonBaseline, safeMix)
        val morphedColonAlpha = smoothStep(0.0f, 1.0f, lerp(lockGeom.colonAlpha, homeGeom.colonAlpha, clampedMix))
        val morphedColonScaleX = lerp(lockGeom.colonScaleX, homeGeom.colonScaleX, clampedMix).coerceAtLeast(0.1f)
        val morphedColonScaleY = lerp(lockGeom.colonScaleY, homeGeom.colonScaleY, clampedMix).coerceAtLeast(0.1f)

        val morphedMetaSizePx = lerp(lockGeom.metaSizePx, homeGeom.metaSizePx, clampedMix).coerceAtLeast(10f)
        val morphedMetaSpacing = lerp(lockGeom.metaLetterSpacing, homeGeom.metaLetterSpacing, clampedMix)
        val morphedDateCx = lerp(lockGeom.dateCenterX, homeGeom.dateCenterX, safeMix)
        val morphedDateBaseline = lerp(lockGeom.dateBaseline, homeGeom.dateBaseline, safeMix)
        val morphedSecCx = lerp(lockGeom.secondsCenterX, homeGeom.secondsCenterX, safeMix)
        val morphedSecBaseline = lerp(lockGeom.secondsBaseline, homeGeom.secondsBaseline, safeMix)

        // Measure tight real glyph bounds at the exact morphed typography so glass blur & rim stay locked
        updateMorph(lockGeom, homeGeom, type, hours, minutes, safeMix)
        val digitsLeft = digitsBounds.left
        val digitsTop = digitsBounds.top
        val digitsRight = digitsBounds.right
        val digitsBottom = digitsBounds.bottom

        val clockBaseColor = resolveEffectiveClockColor(screenConfig, type.clockColorHex, type.autoContrastClock)
        val isClockLight = computeLuminance(clockBaseColor) > 0.5f
        val shadowAlpha = if (isClockLight) 56 else 24

        val activeSecText = if (clampedMix < 0.5f) {
            if (type.lockClock.layout == ClockLayout.BIG) "${secRaw}s" else ":$secRaw"
        } else {
            if (type.homeClock.layout == ClockLayout.BIG) "${secRaw}s" else ":$secRaw"
        }

        val inkTop = minOf(digitsTop, lerp(lockGeom.inkTop, homeGeom.inkTop, clampedMix))
        val inkBottom = maxOf(digitsBottom, lerp(lockGeom.inkBottom, homeGeom.inkBottom, clampedMix))

        return ClockLayoutPlan(
            fontSizePx = morphedFontSizePx,
            letterSpacing = morphedLetterSpacing,
            variationSettings = null,
            clockBaseColor = clockBaseColor,
            shadowAlpha = shadowAlpha,
            onePlusRed = type.onePlusRedEnabled,
            showDate = showMetaDate,
            showSeconds = type.showSeconds,
            dateText = effectiveDateText,
            secondsText = activeSecText,
            metaSizePx = morphedMetaSizePx,
            metaLetterSpacing = morphedMetaSpacing,
            dateCenterX = morphedDateCx,
            dateBaseline = morphedDateBaseline,
            secondsCenterX = morphedSecCx,
            secondsBaseline = morphedSecBaseline,
            sideMargin = sideMargin,
            hoursText = hours,
            minutesText = minutes,
            hoursCenterX = morphedHoursCx,
            hoursBaseline = morphedHoursBaseline,
            minutesCenterX = morphedMinutesCx,
            minutesBaseline = morphedMinutesBaseline,
            colonCenterX = morphedColonCx,
            colonBaseline = morphedColonBaseline,
            colonAlpha = morphedColonAlpha,
            colonScaleX = morphedColonScaleX,
            colonScaleY = morphedColonScaleY,
            digitsLeft = digitsLeft,
            digitsTop = digitsTop,
            digitsRight = digitsRight,
            digitsBottom = digitsBottom,
            inkLeft = digitsLeft,
            inkTop = inkTop,
            inkRight = digitsRight,
            inkBottom = inkBottom,
            resolvedTypeface = android.graphics.Typeface.DEFAULT,
            isAnimating = animationFrame.transitionActive,
        )
    }

    private val morphPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var morphLock: ScreenClockGeometry? = null
    private var morphHome: ScreenClockGeometry? = null
    private var morphRed = false
    private var firstMorph: MorphPath? = null
    private var hoursMorph: MorphPath? = null
    private var minutesMorph: MorphPath? = null
    private val colonSource = Path()
    private val colonOut = Path()
    private val colonMatrix = android.graphics.Matrix()
    private var colonPivotY = 0f
    private var colonFontPx = 1f
    private val digitsBounds = RectF()
    private val partBounds = RectF()

    private class GlyphSet(val first: Path?, val hours: Path, val minutes: Path)

    private fun buildGlyphs(
        g: ScreenClockGeometry, cfg: com.example.model.ClockScreenTransform,
        hours: String, minutes: String, red: Boolean,
    ): GlyphSet {
        clockPaint.typeface = typographyEngine.resolveTypeface(cfg.axisValues, animating = false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            typographyEngine.buildPaintVariationSettings(cfg.axisValues, animating = false)
                ?.let { clockPaint.setFontVariationSettings(it) }
        }
        clockPaint.textSize = g.fontSizePx
        clockPaint.letterSpacing = g.letterSpacing
        clockPaint.textAlign = Paint.Align.LEFT
        fun path(text: String, from: Int, to: Int, x: Float, y: Float) =
            Path().also { clockPaint.getTextPath(text, from, to, x, y, it) }
        val hx = g.hoursCenterX - clockPaint.measureText(hours) * 0.5f
        val mx = g.minutesCenterX - clockPaint.measureText(minutes) * 0.5f
        val split = if (red && hours.startsWith("1")) 1 else 0
        val first = if (split == 1) path(hours, 0, 1, hx, g.hoursBaseline) else null
        val restX = hx + if (split == 1) clockPaint.measureText(hours, 0, 1) else 0f
        return GlyphSet(
            first,
            path(hours, split, hours.length, restX, g.hoursBaseline),
            path(minutes, 0, minutes.length, mx, g.minutesBaseline),
        )
    }

    private fun updateMorph(
        lock: ScreenClockGeometry, home: ScreenClockGeometry, type: com.example.model.TypographyConfig,
        hours: String, minutes: String, mix: Float,
    ) {
        if (lock !== morphLock || home !== morphHome || morphRed != type.onePlusRedEnabled) {
            val a = buildGlyphs(lock, type.lockClock, hours, minutes, type.onePlusRedEnabled)
            val b = buildGlyphs(home, type.homeClock, hours, minutes, type.onePlusRedEnabled)
            firstMorph = if (a.first != null && b.first != null) MorphPath(a.first, b.first) else null
            hoursMorph = MorphPath(a.hours, b.hours)
            minutesMorph = MorphPath(a.minutes, b.minutes)
            // clockPaint ainda está configurado com a fonte da Home
            colonSource.rewind()
            clockPaint.getTextPath(":", 0, 1, -clockPaint.measureText(":") * 0.5f, 0f, colonSource)
            colonSource.computeBounds(partBounds, true)
            colonPivotY = partBounds.centerY()
            colonFontPx = home.fontSizePx
            morphLock = lock
            morphHome = home
            morphRed = type.onePlusRedEnabled
        }
        digitsBounds.setEmpty()
        listOfNotNull(firstMorph, hoursMorph, minutesMorph).forEach {
            it.update(mix)
            it.out.computeBounds(partBounds, true)
            digitsBounds.union(partBounds)
        }
    }

    private fun resolveCachedGeometry(
        cfg: ClockScreenTransform,
        isHome: Boolean,
        width: Float,
        height: Float,
        refScale: Float,
        sideMargin: Float,
        hours: String,
        minutes: String,
        dateText: String,
        secondsText: String,
        showDate: Boolean,
        showSeconds: Boolean,
        fontId: String,
        animating: Boolean,
    ): ScreenClockGeometry {
        val key = GeomCacheKey(
            isHome = isHome,
            layout = cfg.layout,
            fontSizeSp = cfg.fontSizeSp,
            letterSpacingEm = cfg.letterSpacingEm,
            lineHeightFactor = cfg.lineHeightFactor,
            positionX = cfg.positionX,
            positionY = cfg.positionY,
            axisValues = cfg.axisValues,
            width = width,
            height = height,
            hours = hours,
            minutes = minutes,
            dateText = dateText,
            secondsText = secondsText,
            showDate = showDate,
            showSeconds = showSeconds,
            fontId = fontId,
        )
        if (isHome) {
            val cached = cachedHomeGeom
            if (cached != null && cachedHomeGeomKey == key) return cached
        } else {
            val cached = cachedLockGeom
            if (cached != null && cachedLockGeomKey == key) return cached
        }

        val computed = computeLayoutGeometry(
            cfg = cfg,
            isHome = isHome,
            width = width,
            height = height,
            refScale = refScale,
            sideMargin = sideMargin,
            hours = hours,
            minutes = minutes,
            dateText = dateText,
            secondsText = secondsText,
            showDate = showDate,
            showSeconds = showSeconds,
            animating = animating,
        )
        if (isHome) {
            cachedHomeGeomKey = key
            cachedHomeGeom = computed
        } else {
            cachedLockGeomKey = key
            cachedLockGeom = computed
        }
        return computed
    }

    private fun computeLayoutGeometry(
        cfg: com.example.model.ClockScreenTransform,
        isHome: Boolean,
        width: Float,
        height: Float,
        refScale: Float,
        sideMargin: Float,
        hours: String,
        minutes: String,
        dateText: String,
        secondsText: String,
        showDate: Boolean,
        showSeconds: Boolean,
        animating: Boolean,
    ): ScreenClockGeometry {
        val targetTypeface = typographyEngine.resolveTypeface(cfg.axisValues, animating = animating)
        val targetVar = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            typographyEngine.buildPaintVariationSettings(cfg.axisValues, animating = animating)
        } else {
            null
        }
        clockPaint.typeface = targetTypeface
        clockPaint.textSize = (cfg.fontSizeSp * refScale).coerceAtLeast(24f)
        clockPaint.letterSpacing = cfg.letterSpacingEm
        clockPaint.textAlign = Paint.Align.CENTER
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && targetVar != null) {
            clockPaint.setFontVariationSettings(targetVar)
        }

        val normalizedX = cfg.positionX.coerceIn(-0.05f, 1.05f)
        val topAnchorY = height * cfg.positionY.coerceIn(0.04f, 0.82f)
        val metaSizePx = ((if (isHome) 13.0f else 14.5f) * refScale).coerceAtLeast(10f)
        val metaLetterSpacing = if (isHome) 0.045f else 0.03f

        metaPaint.textSize = metaSizePx
        metaPaint.letterSpacing = metaLetterSpacing
        val dateHalfW = metaPaint.measureText(dateText) * 0.5f
        val secHalfW = metaPaint.measureText(secondsText) * 0.5f

        fun computeCenterX(contentWidth: Float): Float {
            val minCenter = sideMargin + contentWidth * 0.5f
            val maxCenter = width - sideMargin - contentWidth * 0.5f
            return if (maxCenter <= minCenter) width * 0.5f else minCenter + (maxCenter - minCenter) * normalizedX
        }

        val maxAllowedWidth = width - sideMargin * 2f

        return when (cfg.layout) {
            ClockLayout.BIG -> {
                var hW = clockPaint.measureText(hours)
                var mW = clockPaint.measureText(minutes)
                var totalW = hW + mW
                if (totalW > maxAllowedWidth && totalW > 0f) {
                    val shrink = maxAllowedWidth / totalW
                    clockPaint.textSize *= shrink
                    hW = clockPaint.measureText(hours)
                    mW = clockPaint.measureText(minutes)
                    totalW = hW + mW
                }
                clockPaint.getTextBounds(hours, 0, hours.length, inkRect)
                clockPaint.getTextBounds(minutes, 0, minutes.length, lineRect)
                val topOff = minOf(inkRect.top, lineRect.top)
                val botOff = maxOf(inkRect.bottom, lineRect.bottom)
                val cx = computeCenterX(totalW)
                val startX = cx - totalW * 0.5f
                val dateReserve = if (showDate || showSeconds) metaSizePx * (if (isHome) 1.38f else 1.58f) else 0f
                val baseline = topAnchorY + dateReserve - topOff
                val digitsBottom = baseline + botOff
                val dateBaseline = topAnchorY + metaSizePx * 0.85f
                val blockLeft = startX.coerceAtLeast(sideMargin)
                val blockRight = (startX + totalW).coerceAtMost(width - sideMargin)

                ScreenClockGeometry(
                    fontSizePx = clockPaint.textSize,
                    letterSpacing = cfg.letterSpacingEm,
                    hoursCenterX = startX + hW * 0.5f,
                    hoursBaseline = baseline,
                    minutesCenterX = startX + hW + mW * 0.5f,
                    minutesBaseline = baseline,
                    colonCenterX = startX + hW,
                    colonBaseline = baseline,
                    colonAlpha = 0f,
                    colonScaleX = 0.25f,
                    colonScaleY = 0.55f,
                    dateCenterX = (blockLeft + dateHalfW).coerceAtMost(width - sideMargin - dateHalfW),
                    dateBaseline = dateBaseline,
                    secondsCenterX = (blockRight - secHalfW).coerceAtLeast(sideMargin + secHalfW),
                    secondsBaseline = dateBaseline,
                    metaSizePx = metaSizePx,
                    metaLetterSpacing = metaLetterSpacing,
                    inkTop = if (showDate || showSeconds) topAnchorY else (baseline + topOff),
                    inkBottom = digitsBottom,
                )
            }

            ClockLayout.INLINE -> {
                var hW = clockPaint.measureText(hours)
                var cW = clockPaint.measureText(":")
                var mW = clockPaint.measureText(minutes)
                var totalW = hW + cW + mW
                if (totalW > maxAllowedWidth && totalW > 0f) {
                    val shrink = maxAllowedWidth / totalW
                    clockPaint.textSize *= shrink
                    hW = clockPaint.measureText(hours)
                    cW = clockPaint.measureText(":")
                    mW = clockPaint.measureText(minutes)
                    totalW = hW + cW + mW
                }
                clockPaint.getTextBounds(hours, 0, hours.length, inkRect)
                clockPaint.getTextBounds(minutes, 0, minutes.length, lineRect)
                val topOff = minOf(inkRect.top, lineRect.top)
                val botOff = maxOf(inkRect.bottom, lineRect.bottom)
                val cx = computeCenterX(totalW)
                val startX = cx - totalW * 0.5f
                val dateReserve = if (showDate || showSeconds) metaSizePx * (if (isHome) 1.35f else 1.50f) else 0f
                val baseline = topAnchorY + dateReserve - topOff
                val digitsBottom = baseline + botOff
                val dateBaseline = topAnchorY + metaSizePx * 0.80f
                val blockLeft = startX.coerceAtLeast(sideMargin)
                val blockRight = (startX + totalW).coerceAtMost(width - sideMargin)

                ScreenClockGeometry(
                    fontSizePx = clockPaint.textSize,
                    letterSpacing = cfg.letterSpacingEm,
                    hoursCenterX = startX + hW * 0.5f,
                    hoursBaseline = baseline,
                    minutesCenterX = startX + hW + cW + mW * 0.5f,
                    minutesBaseline = baseline,
                    colonCenterX = startX + hW + cW * 0.5f,
                    colonBaseline = baseline,
                    colonAlpha = 1f,
                    colonScaleX = 1f,
                    colonScaleY = 1f,
                    dateCenterX = (blockLeft + dateHalfW).coerceAtMost(width - sideMargin - dateHalfW),
                    dateBaseline = dateBaseline,
                    secondsCenterX = (blockRight - secHalfW).coerceAtLeast(sideMargin + secHalfW),
                    secondsBaseline = dateBaseline,
                    metaSizePx = metaSizePx,
                    metaLetterSpacing = metaLetterSpacing,
                    inkTop = if (showDate || showSeconds) topAnchorY else (baseline + topOff),
                    inkBottom = digitsBottom,
                )
            }

            ClockLayout.STACKED -> {
                clockPaint.getTextBounds(hours, 0, hours.length, inkRect)
                clockPaint.getTextBounds(minutes, 0, minutes.length, lineRect)
                var blockWidth = max(inkRect.width(), lineRect.width()).toFloat()
                if (blockWidth > maxAllowedWidth && blockWidth > 0f) {
                    val shrink = maxAllowedWidth / blockWidth
                    clockPaint.textSize *= shrink
                    clockPaint.getTextBounds(hours, 0, hours.length, inkRect)
                    clockPaint.getTextBounds(minutes, 0, minutes.length, lineRect)
                    blockWidth = max(inkRect.width(), lineRect.width()).toFloat()
                }
                val cx = computeCenterX(blockWidth)
                val gap = clockPaint.textSize * (cfg.lineHeightFactor - 0.72f).coerceIn(0.06f, 0.36f)
                val dateReserve = if (showDate) metaSizePx * (if (isHome) 1.38f else 1.55f) else 0f

                val firstBaseline = topAnchorY + dateReserve - inkRect.top
                val firstBottom = firstBaseline + inkRect.bottom
                val secondBaseline = firstBottom + gap - lineRect.top
                val secondBottom = secondBaseline + lineRect.bottom

                ScreenClockGeometry(
                    fontSizePx = clockPaint.textSize,
                    letterSpacing = cfg.letterSpacingEm,
                    hoursCenterX = cx,
                    hoursBaseline = firstBaseline,
                    minutesCenterX = cx,
                    minutesBaseline = secondBaseline,
                    colonCenterX = cx,
                    colonBaseline = (firstBaseline + secondBaseline) * 0.5f,
                    colonAlpha = 0f,
                    colonScaleX = 0.25f,
                    colonScaleY = 0.35f,
                    dateCenterX = cx,
                    dateBaseline = topAnchorY + metaSizePx * 0.80f,
                    secondsCenterX = cx,
                    secondsBaseline = secondBottom + metaSizePx * 1.35f,
                    metaSizePx = metaSizePx,
                    metaLetterSpacing = metaLetterSpacing,
                    inkTop = if (showDate) topAnchorY else (firstBaseline + inkRect.top),
                    inkBottom = if (showSeconds) secondBottom + metaSizePx * 1.5f else secondBottom,
                )
            }
        }
    }

    private fun drawClockFromPlan(
        canvas: Canvas,
        width: Float,
        height: Float,
        plan: ClockLayoutPlan,
        sourceKey: String,
        sourceBitmap: Bitmap?,
        effectiveScale: Float,
        effectiveBgBlur: Int,
        meshVerts: FloatArray?,
        clockOffsetX: Float,
        clockOffsetY: Float,
        frostedGlassEnabled: Boolean,
        blurLevel: Int,
        glassOpacity: Float,
        edgeLightEnabled: Boolean,
        edgeLightIntensity: Float,
        outClockBounds: RectF?,
    ) {
        val glassBg = if (frostedGlassEnabled && sourceBitmap != null) {
            WallpaperBlurCache.getOrRequestBlur(
                sourceKey, sourceBitmap, max(effectiveBgBlur, blurLevel).coerceIn(2, 28), forClockGlass = true,
            )
        } else null

        fun paintGlyph(path: Path, color: Int, alpha: Float) {
            if (alpha <= 0.01f) return
            morphPaint.shader = null
            morphPaint.style = Paint.Style.FILL
            // sombra barata (cópia deslocada)
            morphPaint.color = Color.argb((plan.shadowAlpha * alpha).roundToInt(), 0, 0, 0)
            canvas.save()
            canvas.translate(0f, plan.fontSizePx * 0.016f)
            canvas.drawPath(path, morphPaint)
            canvas.restore()

            if (!frostedGlassEnabled) {
                morphPaint.color = withAlpha(color, alpha)
                canvas.drawPath(path, morphPaint)
                return
            }
            if (glassBg != null) {
                canvas.save()
                canvas.clipPath(path)
                if (abs(clockOffsetX) > 0.01f || abs(clockOffsetY) > 0.01f) {
                    canvas.translate(-clockOffsetX, -clockOffsetY)
                }
                imagePaint.alpha = (255 * alpha).roundToInt()
                drawBackdropBitmap(canvas, glassBg, width, height, effectiveScale, meshVerts)
                imagePaint.alpha = 255
                canvas.restore()
            }
            val tint = blendColors(color, cachedSampledAccentColor, 0.30f)
            morphPaint.color = withAlpha(tint, glassOpacity * alpha)
            canvas.drawPath(path, morphPaint)
            // contorno: brilho da borda e suavização do recorte
            morphPaint.style = Paint.Style.STROKE
            morphPaint.strokeWidth = max(1.5f, plan.fontSizePx * 0.006f)
            val rim = if (edgeLightEnabled) edgeLightIntensity else 0.25f
            morphPaint.color = withAlpha(blendColors(tint, Color.WHITE, 0.7f), rim * alpha)
            canvas.drawPath(path, morphPaint)
        }

        firstMorph?.let { paintGlyph(it.out, ONEPLUS_RED, 1f) }
        hoursMorph?.let { paintGlyph(it.out, plan.clockBaseColor, 1f) }
        minutesMorph?.let { paintGlyph(it.out, plan.clockBaseColor, 1f) }
        if (plan.colonAlpha > 0.01f) {
            colonMatrix.setTranslate(0f, -colonPivotY)
            colonMatrix.postScale(plan.colonScaleX, plan.colonScaleY)
            colonMatrix.postTranslate(plan.colonCenterX, plan.colonBaseline + colonPivotY)
            colonSource.transform(colonMatrix, colonOut)
            // escala o ':' do tamanho da Home para o tamanho atual
            val k = plan.fontSizePx / colonFontPx
            colonMatrix.setScale(k, k, plan.colonCenterX, plan.colonBaseline)
            colonOut.transform(colonMatrix)
            paintGlyph(colonOut, plan.clockBaseColor, plan.colonAlpha)
        }

        metaPaint.textAlign = Paint.Align.CENTER
        metaPaint.textSize = plan.metaSizePx
        metaPaint.letterSpacing = plan.metaLetterSpacing
        metaPaint.color = Color.argb(
            222,
            Color.red(plan.clockBaseColor),
            Color.green(plan.clockBaseColor),
            Color.blue(plan.clockBaseColor),
        )
        metaPaint.setShadowLayer(
            plan.metaSizePx * 0.25f,
            0f,
            plan.metaSizePx * 0.08f,
            Color.argb(plan.shadowAlpha, 0, 0, 0),
        )
        if (plan.showDate) {
            canvas.drawText(plan.dateText, plan.dateCenterX, plan.dateBaseline, metaPaint)
        }
        if (plan.showSeconds) {
            canvas.drawText(plan.secondsText, plan.secondsCenterX, plan.secondsBaseline, metaPaint)
        }

        outClockBounds?.set(
            (plan.inkLeft - width * 0.03f).coerceAtLeast(width * 0.02f),
            (plan.inkTop - width * 0.025f).coerceAtLeast(height * 0.04f),
            (plan.inkRight + width * 0.03f).coerceAtMost(width * 0.98f),
            (plan.inkBottom + width * 0.03f).coerceAtMost(height * 0.86f),
        )
    }

    /**
     * Renders ColorOS 17 translucent glass clock digits at full native resolution:
     * 1. Sharp anti-aliased glyph silhouette mask (spaces and counters stay alpha = 0).
     * 2. Real blurred wallpaper clipped strictly inside the glyphs via SRC_IN, aligned
     *    pixel-for-pixel with the background (including coordinated scale & parallax).
     * 3. Wallpaper dimming match via SRC_ATOP so lighting feels physically embedded.
     * 4. Subtle vertical translucent tint influenced by the wallpaper's actual color palette.
     * 5. Razor-thin warm luminous contour along the exact glyph edges (clipped inside via
     *    SRC_ATOP + a whisper-subtle outer specular pass).
     */
    private fun withAlpha(color: Int, alpha: Float): Int = Color.argb(
        (alpha.coerceIn(0f, 1f) * 255f).roundToInt(),
        Color.red(color),
        Color.green(color),
        Color.blue(color),
    )

    private fun blendColors(c1: Int, c2: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        return Color.rgb(
            (Color.red(c1) * inv + Color.red(c2) * t).roundToInt().coerceIn(0, 255),
            (Color.green(c1) * inv + Color.green(c2) * t).roundToInt().coerceIn(0, 255),
            (Color.blue(c1) * inv + Color.blue(c2) * t).roundToInt().coerceIn(0, 255),
        )
    }

    private fun liftColorForRimLight(sampleColor: Int): Int {
        Color.colorToHSV(sampleColor, hsvScratch)
        hsvScratch[1] = hsvScratch[1].coerceIn(0.18f, 0.58f)
        hsvScratch[2] = hsvScratch[2].coerceAtLeast(0.95f)
        return Color.HSVToColor(hsvScratch)
    }

    private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun resolveEffectiveClockColor(
        screenConfig: WallpaperScreenConfig,
        requestedHex: Long,
        autoContrast: Boolean,
    ): Int {
        if (!autoContrast) return requestedHex.toInt()
        val resolved = screenConfig.effects.resolveRenderedEffects()
        val effectiveLuminance = (cachedSampledLuminance * resolved.brightness) *
            (1f - resolved.dimAmount * 0.85f)
        val requestedColor = requestedHex.toInt()
        val requestedLum = computeLuminance(requestedColor)

        return when {
            effectiveLuminance > 0.56f && requestedLum > 0.55f -> Color.rgb(28, 35, 42)
            effectiveLuminance < 0.34f && requestedLum < 0.25f -> Color.rgb(244, 246, 250)
            else -> requestedColor
        }
    }

    private fun applyBrightnessContrast(brightness: Float, contrast: Float) {
        val c = contrast.coerceIn(0.4f, 2.0f)
        val b = brightness.coerceIn(0.25f, 1.8f)
        if (cachedColorFilter != null && cachedFilterBrightness == b && cachedFilterContrast == c) {
            imagePaint.colorFilter = cachedColorFilter
            return
        }
        val scale = c * b
        val translate = 128f * (1f - c)
        colorMatrix.set(
            floatArrayOf(
                scale, 0f, 0f, 0f, translate,
                0f, scale, 0f, 0f, translate,
                0f, 0f, scale, 0f, translate,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val filter = ColorMatrixColorFilter(colorMatrix)
        cachedFilterBrightness = b
        cachedFilterContrast = c
        cachedColorFilter = filter
        imagePaint.colorFilter = filter
    }

    private fun drawBackdropBitmap(
        canvas: Canvas,
        bitmap: Bitmap,
        dstWidth: Float,
        dstHeight: Float,
        userScale: Float,
        meshVerts: FloatArray?,
    ) {
        if (bitmap.isRecycled) return
        if (meshVerts != null) {
            canvas.drawBitmapMesh(
                bitmap,
                DepthWarpMesh.MESH_COLS,
                DepthWarpMesh.MESH_ROWS,
                meshVerts,
                0,
                null,
                0,
                imagePaint,
            )
        } else {
            drawCenterCrop(canvas, bitmap, dstWidth, dstHeight, userScale)
        }
    }

    private fun drawCenterCrop(
        canvas: Canvas,
        bitmap: Bitmap,
        dstWidth: Float,
        dstHeight: Float,
        userScale: Float,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ) {
        if (bitmap.isRecycled) return
        val srcW = bitmap.width.toFloat()
        val srcH = bitmap.height.toFloat()
        if (srcW <= 0f || srcH <= 0f) return

        val baseScale = max(dstWidth / srcW, dstHeight / srcH)
        val finalScale = baseScale * userScale.coerceIn(1.0f, 1.65f)
        val dx = (dstWidth - srcW * finalScale) * 0.5f + offsetX
        val dy = (dstHeight - srcH * finalScale) * 0.5f + offsetY

        drawMatrix.reset()
        drawMatrix.setScale(finalScale, finalScale)
        drawMatrix.postTranslate(dx, dy)
        canvas.drawBitmap(bitmap, drawMatrix, imagePaint)
    }

    private fun resolveBackdropBitmap(config: WallpaperScreenConfig): Bitmap? {
        if (config.preset == WallpaperPreset.SOLID) return null

        val sourceKey = when {
            config.preset == WallpaperPreset.CUSTOM && !config.customImagePath.isNullOrBlank() -> {
                val f = File(config.customImagePath)
                if (f.exists()) "file:${f.absolutePath}:${f.lastModified()}" else "res:${WallpaperPreset.CRIMSON_PEAK.id}"
            }
            config.preset.drawableRes != null -> "res:${config.preset.id}"
            else -> return null
        }

        if (sourceKey == cachedSourceKey && cachedBitmap != null && cachedBitmap?.isRecycled == false) {
            return cachedBitmap
        }

        val decoded = try {
            when {
                sourceKey.startsWith("file:") -> decodeSampledFile(config.customImagePath!!, 1440, 3168)
                config.preset.drawableRes != null -> decodeOriginalResource(config.preset.drawableRes)
                else -> null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decode wallpaper bitmap", e)
            null
        }

        cachedGlassCompositeKey = null
        cachedGlassCompositeBitmap?.recycle()
        cachedGlassCompositeBitmap = null
        cachedForegroundKey = null
        cachedForegroundBitmap?.recycle()
        cachedForegroundBitmap = null
        cachedSourceKey = sourceKey
        cachedBitmap = decoded
        cachedSampledLuminance = decoded?.let { sampleUpperLuminance(it) } ?: 0.25f
        cachedSampledAccentColor = decoded?.let { sampleUpperAccentColor(it) } ?: Color.rgb(225, 198, 178)
        return decoded
    }

    private fun resolveDepthBitmap(config: WallpaperScreenConfig, revision: Int): Bitmap? {
        // cachedSourceKey já identifica a imagem (inclui lastModified).
        val cacheKey = "$cachedSourceKey|rev:$revision"
        if (cacheKey == cachedDepthKey) {
            val existing = cachedDepthBitmap
            if (existing == null || !existing.isRecycled) return existing
        }

        val loaded = depthMapStore.loadDepthMapBitmap(config)
        cachedDepthBitmap?.recycle()
        cachedDepthBitmap = loaded
        cachedDepthKey = cacheKey
        cachedForegroundKey = null
        cachedForegroundBitmap?.recycle()
        cachedForegroundBitmap = null
        if (loaded != null) {
            depthWarpMesh.loadFromDepthMap(loaded)
        } else {
            depthWarpMesh.clear()
        }
        return loaded
    }

    /**
     * Composites a sharp foreground cutout bitmap using the real grayscale depth map
     * produced by Depth Anything V2. Brighter pixels (>= threshold) become opaque
     * foreground with smooth antialiased edges driven by [softness].
     */
    private fun resolveForegroundCutout(
        source: Bitmap,
        maskRefWidth: Int,
        maskRefHeight: Int,
        sourceBlurRadius: Int,
        depthMap: Bitmap,
        threshold: Float,
        softness: Float,
        revision: Int,
    ): Bitmap? {
        val key = buildForegroundCutoutKey(
            sourceKey = cachedSourceKey.orEmpty(),
            depthKey = cachedDepthKey.orEmpty(),
            revision = revision,
            threshold = threshold,
            softness = softness,
            quantizedBlur = WallpaperBlurCache.quantizeRadius(sourceBlurRadius),
            sourceBitmapId = System.identityHashCode(source),
            sourceWidth = source.width,
            sourceHeight = source.height,
        )
        if (key == cachedForegroundKey && cachedForegroundBitmap != null && cachedForegroundBitmap?.isRecycled == false) {
            return cachedForegroundBitmap
        }

        return try {
            // Keep the cutout alpha mask sized to the original wallpaper aspect ratio (up to 1080px wide)
            // even when `source` is a downsampled blurred bitmap, so cutout edges stay razor-crisp.
            val maskW = maskRefWidth.coerceAtMost(1080).coerceAtLeast(1)
            val maskH = ((maskRefHeight.toFloat() / maskRefWidth.toFloat().coerceAtLeast(1f)) * maskW).roundToInt().coerceAtLeast(1)

            val scaledDepth = if (depthMap.width == maskW && depthMap.height == maskH) {
                depthMap
            } else {
                Bitmap.createScaledBitmap(depthMap, maskW, maskH, true)
            }

            val count = maskW * maskH
            val depthPixels = IntArray(count)
            scaledDepth.getPixels(depthPixels, 0, maskW, 0, 0, maskW, maskH)
            if (scaledDepth !== depthMap) scaledDepth.recycle()

            val tLow = (threshold - softness).coerceIn(0f, 1f)
            val tHigh = (threshold + softness).coerceIn(tLow + 0.005f, 1f)
            val span = (tHigh - tLow)

            for (i in 0 until count) {
                val gray = (depthPixels[i] and 0xFF) / 255f
                val u = ((gray - tLow) / span).coerceIn(0f, 1f)
                // Smoothstep falloff eliminates harsh binary edges around hair, trees, and snow ridges
                val smooth = u * u * (3f - 2f * u)
                val alpha = (smooth * 255f).roundToInt().coerceIn(0, 255)
                depthPixels[i] = (alpha shl 24) or 0x00FFFFFF
            }

            val alphaMask = Bitmap.createBitmap(depthPixels, maskW, maskH, Bitmap.Config.ARGB_8888)
            val cutout = Bitmap.createBitmap(maskW, maskH, Bitmap.Config.ARGB_8888)
            val cutoutCanvas = Canvas(cutout)

            val srcRect = Rect(0, 0, source.width, source.height)
            val dstRect = Rect(0, 0, maskW, maskH)
            maskPaint.xfermode = null
            cutoutCanvas.drawBitmap(source, srcRect, dstRect, maskPaint)

            maskPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            cutoutCanvas.drawBitmap(alphaMask, 0f, 0f, maskPaint)
            maskPaint.xfermode = null
            alphaMask.recycle()

            cachedForegroundBitmap?.recycle()
            cachedForegroundBitmap = cutout
            cachedForegroundKey = key
            cutout
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM building depth foreground cutout", e)
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed building depth foreground cutout", e)
            null
        }
    }

    /**
     * Decodes bundled ColorOS nodpi wallpapers at their true original resolution
     * (e.g. 1440×3168) without cropping or unnecessary compression.
     */
    private fun decodeOriginalResource(resId: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            BitmapFactory.decodeResource(context.resources, resId, opts)
        } catch (_: OutOfMemoryError) {
            decodeSampledResource(resId, 1080, 2376)
        }
    }

    private fun ensureGrainShader() {
        if (grainShader != null) return
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rng = Random(17L)
        val pixels = IntArray(size * size)
        for (i in pixels.indices) {
            val l = 90 + rng.nextInt(150)
            val a = rng.nextInt(55)
            pixels[i] = Color.argb(a, l, l, l)
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        grainShader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun sampleUpperLuminance(bitmap: Bitmap): Float {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return 0.25f
        val yEnd = (h * 0.48f).roundToInt().coerceAtLeast(1)
        var sum = 0f
        var count = 0
        val stepX = max(1, w / 16)
        val stepY = max(1, yEnd / 12)
        var y = stepY / 2
        while (y < yEnd) {
            var x = stepX / 2
            while (x < w) {
                sum += computeLuminance(bitmap.getPixel(x, y))
                count++
                x += stepX
            }
            y += stepY
        }
        return if (count > 0) sum / count else 0.25f
    }

    /**
     * Samples a harmonized accent color from the upper clock region of the wallpaper,
     * weighting moderately toward luminous/chromatic tones so warm sunsets, foliage,
     * or cool alpine skies naturally tint the frosted glass digits and rim highlights.
     */
    private fun sampleUpperAccentColor(bitmap: Bitmap): Int {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return Color.rgb(225, 198, 178)
        val xStart = (w * 0.08f).roundToInt().coerceIn(0, w - 1)
        val xEnd = (w * 0.92f).roundToInt().coerceIn(xStart + 1, w)
        val yStart = (h * 0.08f).roundToInt().coerceIn(0, h - 1)
        val yEnd = (h * 0.56f).roundToInt().coerceIn(yStart + 1, h)
        val stepX = max(1, (xEnd - xStart) / 14)
        val stepY = max(1, (yEnd - yStart) / 14)

        val hsv = FloatArray(3)
        var rAcc = 0f
        var gAcc = 0f
        var bAcc = 0f
        var weightAcc = 0f

        var y = yStart
        while (y < yEnd) {
            var x = xStart
            while (x < xEnd) {
                val pixel = bitmap.getPixel(x, y)
                Color.colorToHSV(pixel, hsv)
                val sat = hsv[1]
                val value = hsv[2]
                // Bias toward colorful mid/bright tones while avoiding black/white washout
                val weight = (0.18f + sat * 1.45f) * (0.25f + value * 0.95f)
                rAcc += Color.red(pixel) * weight
                gAcc += Color.green(pixel) * weight
                bAcc += Color.blue(pixel) * weight
                weightAcc += weight
                x += stepX
            }
            y += stepY
        }

        if (weightAcc <= 0.01f) return Color.rgb(225, 198, 178)
        val r = (rAcc / weightAcc).roundToInt().coerceIn(0, 255)
        val g = (gAcc / weightAcc).roundToInt().coerceIn(0, 255)
        val b = (bAcc / weightAcc).roundToInt().coerceIn(0, 255)
        Color.colorToHSV(Color.rgb(r, g, b), hsv)
        hsv[1] = hsv[1].coerceIn(0.14f, 0.56f)
        hsv[2] = hsv[2].coerceAtLeast(0.76f)
        return Color.HSVToColor(hsv)
    }

    private fun computeLuminance(color: Int): Float {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    private fun applyColorTransformToColor(color: Int, brightness: Float, contrast: Float): Int {
        val scale = brightness * contrast
        val translate = 128f * (1f - contrast)
        val r = (Color.red(color) * scale + translate).roundToInt().coerceIn(0, 255)
        val g = (Color.green(color) * scale + translate).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(color) * scale + translate).roundToInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun decodeSampledResource(resId: Int, reqW: Int, reqH: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeResource(context.resources, resId, opts)
        opts.inSampleSize = calculateInSampleSize(opts, reqW, reqH)
        opts.inJustDecodeBounds = false
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        return BitmapFactory.decodeResource(context.resources, resId, opts)
    }

    private fun decodeSampledFile(path: String, reqW: Int, reqH: Int): Bitmap? =
        ImageOrientation.decodeSampledFileWithExif(
            path = path,
            reqW = reqW,
            reqH = reqH,
            config = Bitmap.Config.ARGB_8888,
        )

    private fun calculateInSampleSize(opts: BitmapFactory.Options, reqW: Int, reqH: Int): Int {
        val height = opts.outHeight
        val width = opts.outWidth
        var inSampleSize = 1
        if (height > reqH || width > reqW) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    fun release() {
        cachedGlassCompositeKey = null
        cachedGlassCompositeBitmap?.recycle()
        cachedGlassCompositeBitmap = null
        cachedLockGeomKey = null
        cachedLockGeom = null
        cachedHomeGeomKey = null
        cachedHomeGeom = null
        cachedGlassShader = null
        cachedRimShader = null
        cachedVignetteShader = null
        cachedColorFilter = null
        cachedForegroundBitmap?.recycle()
        cachedForegroundBitmap = null
        cachedDepthBitmap?.recycle()
        cachedDepthBitmap = null
        depthWarpMesh.clear()
        cachedBitmap = null
        grainShader = null
    }

    companion object {
        private const val TAG = "WallpaperRenderer"
        private val ONEPLUS_RED = Color.rgb(235, 0, 40) // #EB0028 iconic OnePlus Red
        private val WARM_SPECULAR_WHITE = Color.rgb(255, 246, 236)
        private val WARM_RIM_PEACH = Color.rgb(255, 214, 176)

        /**
         * Returns the Lock Screen Depth Effect visibility multiplier in `[0..1]`.
         * Fades smoothly out during Unlock (`0f -> 0.78f`) and back in when locking.
         */
        internal fun computeDepthFadeAlpha(screenMix: Float): Float {
            val m = screenMix.coerceIn(0f, 1f)
            val t = (m / 0.78f).coerceIn(0f, 1f)
            return 1f - t * t * (3f - 2f * t)
        }

        internal data class FormattedTimeParts(
            val hours: String,
            val minutes: String,
            val amPm: String,
        )

        internal fun formatTimeParts(
            nowMillis: Long,
            is24Hour: Boolean,
            locale: Locale = Locale.getDefault(),
        ): FormattedTimeParts {
            val date = Date(nowMillis)
            val hFmt = SimpleDateFormat(if (is24Hour) "HH" else "h", locale)
            val mFmt = SimpleDateFormat("mm", locale)
            val aFmt = SimpleDateFormat("a", locale)
            return FormattedTimeParts(
                hours = hFmt.format(date),
                minutes = mFmt.format(date),
                amPm = if (is24Hour) "" else aFmt.format(date).uppercase(locale),
            )
        }

        /**
         * BUG-07: True when the foreground cutout drawn over the clock needs an isolated
         * SRC_ATOP post-effect pass so dim, vignette, and film grain match the backdrop
         * without double-applying onto the background or clock.
         */
        internal fun shouldIsolateForegroundPostEffects(
            dimAmount: Float,
            vignette: Float,
            filmGrain: Float,
        ): Boolean = dimAmount > 0.005f || vignette > 0.005f || filmGrain > 0.005f

        /**
         * BUG-07: Includes quantized blur radius and source bitmap identity/size so the cached
         * foreground cutout refreshes as soon as the Lock Screen blur changes or finishes async
         * computation, while staying O(1) cached when only color/dim/vignette/grain change.
         */
        internal fun buildForegroundCutoutKey(
            sourceKey: String,
            depthKey: String,
            revision: Int,
            threshold: Float,
            softness: Float,
            quantizedBlur: Int,
            sourceBitmapId: Int,
            sourceWidth: Int,
            sourceHeight: Int,
        ): String {
            val qThresh = (threshold * 100f).roundToInt()
            val qSoft = (softness * 100f).roundToInt()
            return "$sourceKey|$depthKey|rev:$revision|t:$qThresh|s:$qSoft|b:$quantizedBlur|src:$sourceBitmapId:${sourceWidth}x$sourceHeight"
        }
    }
}
