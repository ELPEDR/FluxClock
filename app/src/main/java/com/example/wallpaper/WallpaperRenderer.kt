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
import com.example.model.ScreenTarget
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import com.example.model.WallpaperSettingsState
import com.example.typography.TypographyEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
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

    private var cachedSourceKey: String? = null
    private var cachedBitmap: Bitmap? = null
    private var cachedSampledLuminance: Float = 0.25f
    private var cachedSampledAccentColor: Int = Color.rgb(225, 198, 178)

    private var cachedBlurKey: String? = null
    private var cachedBlurredBitmap: Bitmap? = null

    private var cachedClockBlurKey: String? = null
    private var cachedClockBlurredBitmap: Bitmap? = null

    private val depthMapStore = DepthMapStore(context.applicationContext)
    private var cachedDepthKey: String? = null
    private var cachedDepthBitmap: Bitmap? = null
    private var cachedForegroundKey: String? = null
    private var cachedForegroundBitmap: Bitmap? = null
    private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private var grainShader: BitmapShader? = null

    private val hour24Format = SimpleDateFormat("HH", Locale.getDefault())
    private val hour12Format = SimpleDateFormat("h", Locale.getDefault())
    private val minuteFormat = SimpleDateFormat("mm", Locale.getDefault())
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
        outClockBounds: RectF? = null,
    ) {
        if (width <= 0 || height <= 0) return

        boundsRect.set(0f, 0f, width.toFloat(), height.toFloat())
        val effects = screenConfig.effects
        val depth = screenConfig.depth

        // 1. Background image or studio gradient (decoded at original ColorOS resolution)
        val sourceBitmap = resolveBackdropBitmap(screenConfig)
        val depthBitmap = if (sourceBitmap != null) {
            resolveDepthBitmap(screenConfig, depthRevision)
        } else {
            null
        }
        val depthActive = depth.enabled && depthBitmap != null

        // Optional editor-only grayscale depth map inspection mode
        if (showDepthPreview && depthBitmap != null) {
            imagePaint.colorFilter = null
            drawCenterCrop(canvas, depthBitmap, width.toFloat(), height.toFloat(), screenConfig.imageScale)
            outClockBounds?.setEmpty()
            return
        }

        // Coordinated Lock <-> Home transition parameters (background, clock glass, and foreground share exact scale)
        val visualMix = animationFrame.screenMix.coerceIn(0f, 1f)
        val lockCfg = state.configFor(ScreenTarget.LOCK_SCREEN)
        val homeCfg = state.configFor(ScreenTarget.HOME_SCREEN)
        val crossfadeDiffBg = animationFrame.transitionActive && !state.matchLockScreen && lockCfg.preset == homeCfg.preset
        val baseWallpaperScale = if (crossfadeDiffBg) {
            lerp(lockCfg.imageScale, homeCfg.imageScale, visualMix)
        } else {
            screenConfig.imageScale
        }
        val coordinatedDepthScale = if (state.matchLockScreen) {
            lerp(1.0f, 1.030f, visualMix)
        } else {
            1.0f
        }

        // Subtle, physically natural spatial depth shift (calm and grounded, never shaky)
        val parallaxActive = depthActive && depth.parallaxEnabled && depth.parallaxStrength > 0.01f
        val maxShiftPx = if (parallaxActive) width * 0.014f * depth.parallaxStrength.coerceIn(0f, 1f) else 0f
        val bgShiftX = -parallaxTiltX * maxShiftPx * 0.55f
        val bgShiftY = -parallaxTiltY * maxShiftPx * 0.55f
        val clockShiftX = parallaxTiltX * maxShiftPx * 0.12f
        val clockShiftY = parallaxTiltY * maxShiftPx * 0.12f
        val fgShiftX = parallaxTiltX * maxShiftPx * 0.85f
        val fgShiftY = parallaxTiltY * maxShiftPx * 0.85f
        val parallaxOverscale = if (parallaxActive) 1.032f else 1.0f
        val effectiveScale = (baseWallpaperScale * coordinatedDepthScale * parallaxOverscale).coerceIn(1.0f, 1.55f)

        val effectiveBgBlur = if (depthActive && depth.depthBlurAmount > 0.5f) {
            max(effects.blurRadius, depth.depthBlurAmount).roundToInt().coerceIn(0, 28)
        } else {
            effects.blurRadius.roundToInt().coerceIn(0, 28)
        }

        val effectiveDimAmount = if (crossfadeDiffBg) {
            lerp(lockCfg.effects.dimAmount, homeCfg.effects.dimAmount, visualMix)
        } else {
            effects.dimAmount
        }

        if (sourceBitmap != null) {
            applyBrightnessContrast(effects.brightness, effects.contrast)
            if (crossfadeDiffBg && lockCfg.effects.blurRadius.roundToInt() != homeCfg.effects.blurRadius.roundToInt()) {
                val lockBlur = lockCfg.effects.blurRadius.roundToInt().coerceIn(0, 28)
                val homeBlur = homeCfg.effects.blurRadius.roundToInt().coerceIn(0, 28)
                val lockBmp = if (lockBlur > 0) resolveBlurredBitmap(sourceBitmap, lockBlur) else sourceBitmap
                val homeBmp = if (homeBlur > 0) resolveBlurredBitmap(sourceBitmap, homeBlur) else sourceBitmap
                imagePaint.alpha = 255
                drawCenterCrop(
                    canvas = canvas,
                    bitmap = lockBmp,
                    dstWidth = width.toFloat(),
                    dstHeight = height.toFloat(),
                    userScale = effectiveScale,
                    offsetX = bgShiftX,
                    offsetY = bgShiftY,
                )
                val blendAlpha = (visualMix * 255f).roundToInt().coerceIn(0, 255)
                if (blendAlpha > 0) {
                    imagePaint.alpha = blendAlpha
                    drawCenterCrop(
                        canvas = canvas,
                        bitmap = homeBmp,
                        dstWidth = width.toFloat(),
                        dstHeight = height.toFloat(),
                        userScale = effectiveScale,
                        offsetX = bgShiftX,
                        offsetY = bgShiftY,
                    )
                    imagePaint.alpha = 255
                }
            } else {
                val bitmapToDraw = if (effectiveBgBlur > 0) {
                    resolveBlurredBitmap(sourceBitmap, effectiveBgBlur)
                } else {
                    sourceBitmap
                }
                imagePaint.alpha = 255
                drawCenterCrop(
                    canvas = canvas,
                    bitmap = bitmapToDraw,
                    dstWidth = width.toFloat(),
                    dstHeight = height.toFloat(),
                    userScale = effectiveScale,
                    offsetX = bgShiftX,
                    offsetY = bgShiftY,
                )
            }
        } else {
            drawStudioBackdrop(canvas, width.toFloat(), height.toFloat(), screenConfig)
        }

        // Pre-compute unified clock layout plan for rendering and bounds reporting
        val clockPlan = if (drawClockOverlay) {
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

        // 2. If depth-based background blur is active WITHOUT clock overlap, draw sharp foreground here
        val foregroundBitmap = if (depthActive && sourceBitmap != null && depthBitmap != null) {
            resolveForegroundCutout(
                source = sourceBitmap,
                depthMap = depthBitmap,
                threshold = depth.foregroundThreshold,
                softness = depth.edgeSoftness,
                revision = depthRevision,
            )
        } else {
            null
        }
        val drawFgUnderClock = foregroundBitmap != null && !depth.clockOverlapEnabled && depth.depthBlurAmount > 0.5f
        val drawFgOverClock = foregroundBitmap != null && depth.clockOverlapEnabled

        if (drawFgUnderClock && foregroundBitmap != null) {
            applyBrightnessContrast(effects.brightness, effects.contrast)
            drawCenterCrop(
                canvas = canvas,
                bitmap = foregroundBitmap,
                dstWidth = width.toFloat(),
                dstHeight = height.toFloat(),
                userScale = effectiveScale,
                offsetX = fgShiftX,
                offsetY = fgShiftY,
            )
        }

        // 3. Dim overlay (applied uniformly over both sharp & masked blurred wallpaper)
        if (effectiveDimAmount > 0.005f) {
            overlayPaint.shader = null
            overlayPaint.colorFilter = null
            overlayPaint.color = Color.argb((effectiveDimAmount.coerceIn(0f, 0.85f) * 255f).roundToInt(), 8, 10, 14)
            canvas.drawRect(boundsRect, overlayPaint)
        }

        // 4. Soft edge vignette (applied uniformly over both sharp & masked blurred wallpaper)
        if (effects.vignette > 0.005f) {
            val radius = max(width, height) * 0.78f
            val alpha = (effects.vignette.coerceIn(0f, 0.85f) * 190f).roundToInt()
            overlayPaint.colorFilter = null
            overlayPaint.color = Color.WHITE
            overlayPaint.shader = RadialGradient(
                width * 0.5f,
                height * 0.45f,
                radius,
                intArrayOf(Color.TRANSPARENT, Color.argb(alpha, 6, 8, 12)),
                floatArrayOf(0.45f, 1.0f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(boundsRect, overlayPaint)
            overlayPaint.shader = null
        }

        // 5. Optional subtle monochrome film grain (applied uniformly over the entire frame)
        if (effects.filmGrain > 0.005f) {
            ensureGrainShader()
            grainPaint.shader = grainShader
            grainPaint.alpha = (effects.filmGrain.coerceIn(0f, 0.4f) * 170f).roundToInt()
            canvas.drawRect(boundsRect, grainPaint)
        }

        // 6. Crisp Dynamic Variable Typography Clock (normal opaque or true frosted-glass glyphs)
        if (clockPlan != null) {
            val activeClockShiftX = if (parallaxActive) clockShiftX else 0f
            val activeClockShiftY = if (parallaxActive) clockShiftY else 0f
            if (parallaxActive) {
                canvas.save()
                canvas.translate(activeClockShiftX, activeClockShiftY)
            }
            drawClockFromPlan(
                canvas = canvas,
                width = width.toFloat(),
                height = height.toFloat(),
                plan = clockPlan,
                sourceBitmap = sourceBitmap,
                screenConfig = screenConfig,
                effectiveScale = effectiveScale,
                effectiveBgBlur = effectiveBgBlur,
                effectiveDimAmount = effectiveDimAmount,
                blurOffsetX = bgShiftX - activeClockShiftX,
                blurOffsetY = bgShiftY - activeClockShiftY,
                frostedGlassEnabled = state.typography.clockBackdropBlurEnabled,
                blurLevel = clockBlurLevel,
                glassOpacity = state.typography.clockGlassOpacity.coerceIn(0.15f, 0.95f),
                edgeLightEnabled = state.typography.clockEdgeLightEnabled,
                edgeLightIntensity = state.typography.clockEdgeLightIntensity.coerceIn(0f, 1f),
                outClockBounds = outClockBounds,
            )
            if (parallaxActive) {
                canvas.restore()
            }
        } else {
            outClockBounds?.setEmpty()
        }

        // 7. Real depth foreground layer overlapping the clock!
        if (drawFgOverClock && foregroundBitmap != null) {
            applyBrightnessContrast(effects.brightness, effects.contrast)
            drawCenterCrop(
                canvas = canvas,
                bitmap = foregroundBitmap,
                dstWidth = width.toFloat(),
                dstHeight = height.toFloat(),
                userScale = effectiveScale,
                offsetX = fgShiftX,
                offsetY = fgShiftY,
            )
        }
    }

    private fun drawStudioBackdrop(
        canvas: Canvas,
        width: Float,
        height: Float,
        screenConfig: WallpaperScreenConfig,
    ) {
        val base = applyColorTransformToColor(
            screenConfig.solidBaseColor.toInt(),
            screenConfig.effects.brightness,
            screenConfig.effects.contrast,
        )
        val secondary = applyColorTransformToColor(
            screenConfig.solidSecondaryColor.toInt(),
            screenConfig.effects.brightness,
            screenConfig.effects.contrast,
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
        val is24Hour = DateFormat.is24HourFormat(context)
        val hours = if (is24Hour) hour24Format.format(date) else hour12Format.format(date)
        val minutes = minuteFormat.format(date)
        val dateText = dateFormat.format(date)
        val secRaw = secondsFormat.format(date)
        val sideMargin = width * 0.05f

        val lockGeom = computeLayoutGeometry(
            cfg = type.lockClock,
            isHome = false,
            width = width,
            height = height,
            refScale = refScale,
            sideMargin = sideMargin,
            hours = hours,
            minutes = minutes,
            dateText = dateText,
            secondsText = if (type.lockClock.layout == ClockLayout.BIG) "${secRaw}s" else ":$secRaw",
            showDate = type.showDate,
            showSeconds = type.showSeconds,
            animating = animationFrame.transitionActive,
        )
        val homeGeom = computeLayoutGeometry(
            cfg = type.homeClock,
            isHome = true,
            width = width,
            height = height,
            refScale = refScale,
            sideMargin = sideMargin,
            hours = hours,
            minutes = minutes,
            dateText = dateText,
            secondsText = if (type.homeClock.layout == ClockLayout.BIG) "${secRaw}s" else ":$secRaw",
            showDate = type.showDate,
            showSeconds = type.showSeconds,
            animating = animationFrame.transitionActive,
        )

        // Resolve live morphed font variation settings & typeface from the continuous spring state
        val resolvedTypeface = typographyEngine.resolveTypeface(
            axisValues = animationFrame.axisValues,
            animating = animationFrame.transitionActive,
        )
        val variationSettings = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            typographyEngine.buildPaintVariationSettings(
                axisValues = animationFrame.axisValues,
                animating = animationFrame.transitionActive,
            )
        } else {
            null
        }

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
        clockPaint.typeface = resolvedTypeface
        clockPaint.textSize = morphedFontSizePx
        clockPaint.letterSpacing = morphedLetterSpacing
        clockPaint.textAlign = Paint.Align.CENTER
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            clockPaint.setFontVariationSettings(variationSettings)
        }

        clockPaint.getTextBounds(hours, 0, hours.length, inkRect)
        clockPaint.getTextBounds(minutes, 0, minutes.length, lineRect)
        val hoursLeft = morphedHoursCx - inkRect.width() * 0.5f
        val hoursRight = morphedHoursCx + inkRect.width() * 0.5f
        val hoursTop = morphedHoursBaseline + inkRect.top
        val hoursBottom = morphedHoursBaseline + inkRect.bottom

        val minLeft = morphedMinutesCx - lineRect.width() * 0.5f
        val minRight = morphedMinutesCx + lineRect.width() * 0.5f
        val minTop = morphedMinutesBaseline + lineRect.top
        val minBottom = morphedMinutesBaseline + lineRect.bottom

        val digitsLeft = minOf(hoursLeft, minLeft)
        val digitsRight = maxOf(hoursRight, minRight)
        val digitsTop = minOf(hoursTop, minTop)
        val digitsBottom = maxOf(hoursBottom, minBottom)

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
            variationSettings = variationSettings,
            clockBaseColor = clockBaseColor,
            shadowAlpha = shadowAlpha,
            onePlusRed = type.onePlusRedEnabled,
            showDate = type.showDate,
            showSeconds = type.showSeconds,
            dateText = dateText,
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
            resolvedTypeface = resolvedTypeface,
            isAnimating = animationFrame.transitionActive,
        )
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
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
        sourceBitmap: Bitmap?,
        screenConfig: WallpaperScreenConfig,
        effectiveScale: Float,
        effectiveBgBlur: Int,
        effectiveDimAmount: Float,
        blurOffsetX: Float,
        blurOffsetY: Float,
        frostedGlassEnabled: Boolean,
        blurLevel: Int,
        glassOpacity: Float,
        edgeLightEnabled: Boolean,
        edgeLightIntensity: Float,
        outClockBounds: RectF?,
    ) {
        clockPaint.typeface = plan.resolvedTypeface
        clockPaint.textSize = plan.fontSizePx
        clockPaint.letterSpacing = plan.letterSpacing
        clockPaint.textAlign = Paint.Align.CENTER
        clockPaint.xfermode = null
        clockPaint.shader = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            clockPaint.setFontVariationSettings(plan.variationSettings)
        }

        if (frostedGlassEnabled) {
            drawFrostedGlassDigits(
                canvas = canvas,
                width = width,
                height = height,
                plan = plan,
                sourceBitmap = sourceBitmap,
                screenConfig = screenConfig,
                effectiveScale = effectiveScale,
                effectiveBgBlur = effectiveBgBlur,
                effectiveDimAmount = effectiveDimAmount,
                blurOffsetX = blurOffsetX,
                blurOffsetY = blurOffsetY,
                blurLevel = blurLevel,
                glassOpacity = glassOpacity,
                edgeLightEnabled = edgeLightEnabled,
                edgeLightIntensity = edgeLightIntensity,
            )
        } else {
            clockPaint.setShadowLayer(
                plan.fontSizePx * 0.05f,
                0f,
                plan.fontSizePx * 0.016f,
                Color.argb(plan.shadowAlpha, 0, 0, 0),
            )
            drawClockDigits(
                canvas = canvas,
                plan = plan,
                baseColor = plan.clockBaseColor,
                onePlusRedColor = ONEPLUS_RED,
                applyColonAlpha = true,
                paint = clockPaint,
            )
        }

        // Date and seconds remain crisp, sharp metadata text gliding smoothly between screen layouts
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
    private fun drawFrostedGlassDigits(
        canvas: Canvas,
        width: Float,
        height: Float,
        plan: ClockLayoutPlan,
        sourceBitmap: Bitmap?,
        screenConfig: WallpaperScreenConfig,
        effectiveScale: Float,
        effectiveBgBlur: Int,
        effectiveDimAmount: Float,
        blurOffsetX: Float,
        blurOffsetY: Float,
        blurLevel: Int,
        glassOpacity: Float,
        edgeLightEnabled: Boolean,
        edgeLightIntensity: Float,
    ) {
        val wallpaperHarmonizedFill = blendColors(plan.clockBaseColor, cachedSampledAccentColor, 0.36f)
        val glassTopColor = withAlpha(blendColors(wallpaperHarmonizedFill, WARM_SPECULAR_WHITE, 0.28f), (glassOpacity * 1.10f).coerceIn(0.15f, 0.96f))
        val glassBottomColor = withAlpha(wallpaperHarmonizedFill, (glassOpacity * 0.88f).coerceIn(0.12f, 0.92f))
        val tintedRedColor = withAlpha(ONEPLUS_RED, glassOpacity)

        val rimBase = liftColorForRimLight(cachedSampledAccentColor)
        val rimTopColor = blendColors(rimBase, WARM_RIM_PEACH, 0.30f)
        val rimBottomColor = blendColors(rimBase, wallpaperHarmonizedFill, 0.38f)

        val gradTop = plan.digitsTop
        val gradBottom = (plan.digitsBottom).coerceAtLeast(gradTop + 1f)
        val glassShader = LinearGradient(
            0f, gradTop, 0f, gradBottom,
            intArrayOf(glassTopColor, glassBottomColor),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )

        clockPaint.clearShadowLayer()
        clockPaint.xfermode = null
        clockPaint.shader = null

        val useRimLight = edgeLightEnabled && edgeLightIntensity > 0.01f
        val rimShader = if (useRimLight) {
            LinearGradient(
                0f, gradTop, 0f, gradBottom,
                intArrayOf(rimTopColor, rimBottomColor),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP,
            )
        } else {
            null
        }

        if (sourceBitmap == null) {
            clockPaint.shader = glassShader
            try {
                drawClockDigits(
                    canvas = canvas,
                    plan = plan,
                    baseColor = Color.WHITE,
                    onePlusRedColor = tintedRedColor,
                    applyColonAlpha = true,
                    paint = clockPaint,
                )
            } finally {
                clockPaint.shader = null
            }
            if (useRimLight && rimShader != null) {
                drawLuminousContour(canvas, plan, rimShader, edgeLightIntensity, innerPass = false)
            }
            return
        }

        // Tiny anti-aliasing overhang guard for offscreen buffer bounds only (never expands visible blur)
        val aaGuard = max(10f, plan.fontSizePx * 0.09f)
        glassLayerBounds.set(
            (plan.digitsLeft - aaGuard).coerceAtLeast(0f),
            (plan.digitsTop - aaGuard).coerceAtLeast(0f),
            (plan.digitsRight + aaGuard).coerceAtMost(width),
            (plan.digitsBottom + aaGuard).coerceAtMost(height),
        )
        if (glassLayerBounds.width() <= 1f || glassLayerBounds.height() <= 1f) return

        val effectiveClockBlur = max(effectiveBgBlur, blurLevel).coerceIn(2, 28)
        val blurredClockBg = resolveClockBlurredBitmap(sourceBitmap, effectiveClockBlur)

        val layerCount = canvas.saveLayer(glassLayerBounds, null)
        try {
            // Step A: Razor-sharp native anti-aliased glyph mask (colon scales alpha smoothly)
            drawClockDigits(
                canvas = canvas,
                plan = plan,
                baseColor = Color.WHITE,
                onePlusRedColor = Color.WHITE,
                applyColonAlpha = true,
                paint = clockPaint,
            )

            // Step B: Clip real blurred wallpaper strictly inside the exact glyph silhouettes
            imagePaint.alpha = 255
            applyBrightnessContrast(screenConfig.effects.brightness, screenConfig.effects.contrast)
            imagePaint.xfermode = srcInXfermode
            try {
                drawCenterCrop(
                    canvas = canvas,
                    bitmap = blurredClockBg,
                    dstWidth = width,
                    dstHeight = height,
                    userScale = effectiveScale,
                    offsetX = blurOffsetX,
                    offsetY = blurOffsetY,
                )
            } finally {
                imagePaint.xfermode = null
            }

            // Step B2: Match wallpaper dim inside the glass so brightness stays natural
            if (effectiveDimAmount > 0.005f) {
                overlayPaint.shader = null
                overlayPaint.colorFilter = null
                overlayPaint.color = Color.argb(
                    (effectiveDimAmount.coerceIn(0f, 0.85f) * 255f).roundToInt(),
                    8,
                    10,
                    14,
                )
                overlayPaint.xfermode = srcAtopXfermode
                try {
                    canvas.drawRect(glassLayerBounds, overlayPaint)
                } finally {
                    overlayPaint.xfermode = null
                }
            }

            // Step C: Subtle wallpaper-harmonized translucent glass fill (preserves exact glyph edges)
            clockPaint.xfermode = srcAtopXfermode
            clockPaint.shader = glassShader
            try {
                drawClockDigits(
                    canvas = canvas,
                    plan = plan,
                    baseColor = Color.WHITE,
                    onePlusRedColor = tintedRedColor,
                    applyColonAlpha = false,
                    paint = clockPaint,
                )
            } finally {
                clockPaint.shader = null
                clockPaint.xfermode = null
            }

            // Step D: Razor-thin warm luminous inner contour clipped cleanly by the exact glyph alpha
            if (useRimLight && rimShader != null) {
                drawLuminousContour(canvas, plan, rimShader, edgeLightIntensity, innerPass = true)
            }
        } finally {
            canvas.restoreToCount(layerCount)
        }

        // Step E: Whisper-subtle outer specular edge so luminous contours catch light in deep shadows
        if (useRimLight && rimShader != null) {
            drawLuminousContour(canvas, plan, rimShader, edgeLightIntensity, innerPass = false)
        }
    }

    private fun drawLuminousContour(
        canvas: Canvas,
        plan: ClockLayoutPlan,
        rimShader: LinearGradient,
        intensity: Float,
        innerPass: Boolean,
    ) {
        rimPaint.typeface = plan.resolvedTypeface
        rimPaint.textSize = plan.fontSizePx
        rimPaint.letterSpacing = plan.letterSpacing
        rimPaint.textAlign = Paint.Align.CENTER
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            rimPaint.setFontVariationSettings(plan.variationSettings)
        }
        rimPaint.shader = rimShader
        // Consistent refined contour thickness across clock sizes (never thick stroke or neon glow)
        val visualEdgePx = (plan.fontSizePx * 0.0115f).coerceIn(1.0f, 3.0f)
        if (innerPass) {
            // Outer half is clipped off by SRC_ATOP, leaving exactly visualEdgePx strictly inside the glyph
            rimPaint.strokeWidth = visualEdgePx * 2.0f
            rimPaint.xfermode = srcAtopXfermode
            rimPaint.alpha = (210f * intensity).roundToInt().coerceIn(0, 220)
        } else {
            rimPaint.strokeWidth = (visualEdgePx * 0.72f).coerceIn(0.75f, 1.6f)
            rimPaint.xfermode = null
            rimPaint.alpha = (76f * intensity).roundToInt().coerceIn(0, 92)
        }

        try {
            val baseColor = Color.argb(rimPaint.alpha, 255, 255, 255)
            val redRimColor = if (plan.onePlusRed) {
                Color.argb(rimPaint.alpha, 255, 110, 120)
            } else {
                baseColor
            }
            drawClockDigits(
                canvas = canvas,
                plan = plan,
                baseColor = baseColor,
                onePlusRedColor = redRimColor,
                applyColonAlpha = !innerPass,
                paint = rimPaint,
            )
        } finally {
            rimPaint.shader = null
            rimPaint.xfermode = null
            rimPaint.alpha = 255
        }
    }

    private fun drawClockDigits(
        canvas: Canvas,
        plan: ClockLayoutPlan,
        baseColor: Int,
        onePlusRedColor: Int,
        applyColonAlpha: Boolean,
        paint: Paint,
    ) {
        drawClockTextCentered(
            canvas = canvas,
            text = plan.hoursText,
            centerX = plan.hoursCenterX,
            baseline = plan.hoursBaseline,
            baseColor = baseColor,
            onePlusRed = plan.onePlusRed,
            onePlusRedColor = onePlusRedColor,
            paint = paint,
        )
        if (plan.colonAlpha > 0.01f) {
            drawMorphingColon(
                canvas = canvas,
                centerX = plan.colonCenterX,
                baseline = plan.colonBaseline,
                scaleX = plan.colonScaleX,
                scaleY = plan.colonScaleY,
                alphaFactor = if (applyColonAlpha) plan.colonAlpha else 1f,
                baseColor = baseColor,
                paint = paint,
            )
        }
        drawClockTextCentered(
            canvas = canvas,
            text = plan.minutesText,
            centerX = plan.minutesCenterX,
            baseline = plan.minutesBaseline,
            baseColor = baseColor,
            onePlusRed = false,
            onePlusRedColor = onePlusRedColor,
            paint = paint,
        )
    }

    /**
     * Draws clock text centered around [centerX] with optional OnePlus Red accent on leading '1'.
     */
    private fun drawClockTextCentered(
        canvas: Canvas,
        text: String,
        centerX: Float,
        baseline: Float,
        baseColor: Int,
        onePlusRed: Boolean,
        onePlusRedColor: Int = ONEPLUS_RED,
        paint: Paint,
    ) {
        val savedShader = paint.shader
        if (!onePlusRed || text.isEmpty() || text[0] != '1') {
            paint.textAlign = Paint.Align.CENTER
            paint.color = baseColor
            canvas.drawText(text, centerX, baseline, paint)
            return
        }

        val widths = FloatArray(text.length)
        paint.getTextWidths(text, widths)
        val totalWidth = widths.sum()
        val startX = centerX - totalWidth * 0.5f

        val savedAlign = paint.textAlign
        paint.textAlign = Paint.Align.LEFT

        // Leading '1' in iconic OnePlus Red (flat color so red accent stays faithful even with glass shader)
        paint.shader = null
        paint.color = onePlusRedColor
        canvas.drawText(text, 0, 1, startX, baseline, paint)

        // Remaining digits restore the normal/glass shader & color
        if (text.length > 1) {
            paint.shader = savedShader
            paint.color = baseColor
            canvas.drawText(text, 1, text.length, startX + widths[0], baseline, paint)
        }

        paint.shader = savedShader
        paint.textAlign = savedAlign
        paint.color = baseColor
    }

    private fun drawMorphingColon(
        canvas: Canvas,
        centerX: Float,
        baseline: Float,
        scaleX: Float,
        scaleY: Float,
        alphaFactor: Float,
        baseColor: Int,
        paint: Paint,
    ) {
        paint.getTextBounds(":", 0, 1, colonRect)
        val pivotY = baseline + (colonRect.top + colonRect.bottom) * 0.5f
        val targetAlpha = (Color.alpha(baseColor) * alphaFactor.coerceIn(0f, 1f)).roundToInt()

        val savedAlign = paint.textAlign
        val savedColor = paint.color
        val savedAlpha = paint.alpha
        paint.textAlign = Paint.Align.CENTER
        paint.color = Color.argb(
            targetAlpha,
            Color.red(baseColor),
            Color.green(baseColor),
            Color.blue(baseColor),
        )
        if (paint.shader != null) {
            paint.alpha = targetAlpha
        }

        canvas.save()
        canvas.translate(centerX, pivotY)
        canvas.scale(scaleX, scaleY)
        canvas.drawText(":", 0f, baseline - pivotY, paint)
        canvas.restore()

        paint.textAlign = savedAlign
        paint.color = savedColor
        paint.alpha = savedAlpha
    }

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
        val hsv = FloatArray(3)
        Color.colorToHSV(sampleColor, hsv)
        hsv[1] = hsv[1].coerceIn(0.18f, 0.58f)
        hsv[2] = hsv[2].coerceAtLeast(0.95f)
        return Color.HSVToColor(hsv)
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
        val effectiveLuminance = (cachedSampledLuminance * screenConfig.effects.brightness) *
            (1f - screenConfig.effects.dimAmount * 0.85f)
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
        imagePaint.colorFilter = ColorMatrixColorFilter(colorMatrix)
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
        val finalScale = baseScale * userScale.coerceIn(1.0f, 1.55f)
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

        cachedBlurKey = null
        cachedBlurredBitmap = null
        cachedClockBlurKey = null
        cachedClockBlurredBitmap = null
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
        val wpKey = depthMapStore.resolveWallpaperKey(config) ?: return null
        val cacheKey = "$wpKey|rev:$revision"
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
        return loaded
    }

    /**
     * Composites a sharp foreground cutout bitmap using the real grayscale depth map
     * produced by Depth Anything V2. Brighter pixels (>= threshold) become opaque
     * foreground with smooth antialiased edges driven by [softness].
     */
    private fun resolveForegroundCutout(
        source: Bitmap,
        depthMap: Bitmap,
        threshold: Float,
        softness: Float,
        revision: Int,
    ): Bitmap? {
        val qThresh = (threshold * 100f).roundToInt()
        val qSoft = (softness * 100f).roundToInt()
        val key = "$cachedSourceKey|$cachedDepthKey|rev:$revision|t:$qThresh|s:$qSoft"
        if (key == cachedForegroundKey && cachedForegroundBitmap != null && cachedForegroundBitmap?.isRecycled == false) {
            return cachedForegroundBitmap
        }

        return try {
            // Match mask size cleanly to the source aspect ratio up to 1080px wide for crisp edges & low RAM
            val maskW = source.width.coerceAtMost(1080)
            val maskH = ((source.height.toFloat() / source.width.toFloat()) * maskW).roundToInt().coerceAtLeast(1)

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

    private fun resolveBlurredBitmap(source: Bitmap, radius: Int): Bitmap {
        val key = "$cachedSourceKey|blur:$radius"
        if (key == cachedBlurKey && cachedBlurredBitmap != null && cachedBlurredBitmap?.isRecycled == false) {
            return cachedBlurredBitmap!!
        }

        val targetW = (source.width / 4).coerceIn(96, 280)
        val targetH = ((source.height.toFloat() / source.width.toFloat()) * targetW).roundToInt().coerceIn(120, 560)
        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        val blurred = fastBoxBlur(scaled, (radius / 2).coerceIn(1, 14), passes = 3)
        if (scaled != blurred) scaled.recycle()

        cachedBlurKey = key
        cachedBlurredBitmap = blurred
        return blurred
    }

    private fun fastBoxBlur(src: Bitmap, radius: Int, passes: Int): Bitmap {
        val w = src.width
        val h = src.height
        val pix = IntArray(w * h)
        src.getPixels(pix, 0, w, 0, 0, w, h)
        val tmp = IntArray(w * h)

        repeat(passes) {
            for (y in 0 until h) {
                val row = y * w
                var rSum = 0
                var gSum = 0
                var bSum = 0
                var count = 0
                for (i in -radius..radius) {
                    val x = i.coerceIn(0, w - 1)
                    val c = pix[row + x]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                    count++
                }
                for (x in 0 until w) {
                    tmp[row + x] = Color.rgb(rSum / count, gSum / count, bSum / count)
                    val removeX = (x - radius).coerceIn(0, w - 1)
                    val addX = (x + radius + 1).coerceIn(0, w - 1)
                    val cRem = pix[row + removeX]
                    val cAdd = pix[row + addX]
                    rSum += ((cAdd shr 16) and 0xFF) - ((cRem shr 16) and 0xFF)
                    gSum += ((cAdd shr 8) and 0xFF) - ((cRem shr 8) and 0xFF)
                    bSum += (cAdd and 0xFF) - (cRem and 0xFF)
                }
            }
            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                var count = 0
                for (i in -radius..radius) {
                    val y = i.coerceIn(0, h - 1)
                    val c = tmp[y * w + x]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                    count++
                }
                for (y in 0 until h) {
                    pix[y * w + x] = Color.rgb(rSum / count, gSum / count, bSum / count)
                    val removeY = (y - radius).coerceIn(0, h - 1)
                    val addY = (y + radius + 1).coerceIn(0, h - 1)
                    val cRem = tmp[removeY * w + x]
                    val cAdd = tmp[addY * w + x]
                    rSum += ((cAdd shr 16) and 0xFF) - ((cRem shr 16) and 0xFF)
                    gSum += ((cAdd shr 8) and 0xFF) - ((cRem shr 8) and 0xFF)
                    bSum += (cAdd and 0xFF) - (cRem and 0xFF)
                }
            }
        }

        return Bitmap.createBitmap(pix, w, h, Bitmap.Config.ARGB_8888)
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

    private fun decodeSampledFile(path: String, reqW: Int, reqH: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        opts.inSampleSize = calculateInSampleSize(opts, reqW, reqH)
        opts.inJustDecodeBounds = false
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        return BitmapFactory.decodeFile(path, opts)
    }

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

    private fun resolveClockBlurredBitmap(source: Bitmap, radius: Int): Bitmap {
        val key = "$cachedSourceKey|clockBlur:$radius"
        if (key == cachedClockBlurKey && cachedClockBlurredBitmap != null && cachedClockBlurredBitmap?.isRecycled == false) {
            return cachedClockBlurredBitmap!!
        }

        // True wallpaper blur scaling clearly across the slider range (2 = gentle focus, 28 = rich bokeh)
        val maxTargetW = when {
            radius <= 4 -> 480
            radius <= 10 -> 360
            radius <= 18 -> 300
            else -> 220
        }
        val targetW = (source.width / 3).coerceIn(140, maxTargetW)
        val targetH = ((source.height.toFloat() / source.width.toFloat()) * targetW).roundToInt().coerceIn(160, 960)
        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        val kernelRadius = ((radius / 28f) * 14f + 2f).roundToInt().coerceIn(2, 16)
        val blurred = fastBoxBlur(scaled, kernelRadius, passes = 3)
        if (scaled != blurred) scaled.recycle()

        val previous = cachedClockBlurredBitmap
        cachedClockBlurKey = key
        cachedClockBlurredBitmap = blurred
        if (previous != null && previous !== blurred) {
            previous.recycle()
        }
        return blurred
    }

    fun release() {
        cachedBlurredBitmap?.recycle()
        cachedBlurredBitmap = null
        cachedClockBlurredBitmap?.recycle()
        cachedClockBlurredBitmap = null
        cachedForegroundBitmap?.recycle()
        cachedForegroundBitmap = null
        cachedDepthBitmap?.recycle()
        cachedDepthBitmap = null
        cachedBitmap = null
        grainShader = null
    }

    companion object {
        private const val TAG = "WallpaperRenderer"
        private val ONEPLUS_RED = Color.rgb(235, 0, 40) // #EB0028 iconic OnePlus Red
        private val WARM_SPECULAR_WHITE = Color.rgb(255, 246, 236)
        private val WARM_RIM_PEACH = Color.rgb(255, 214, 176)
    }
}
