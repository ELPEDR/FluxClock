package com.example.model

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.example.R

enum class ScreenTarget(@StringRes val labelRes: Int) {
    LOCK_SCREEN(R.string.tab_lock_screen),
    HOME_SCREEN(R.string.tab_home_screen),
}

enum class EditorCategory(@StringRes val labelRes: Int) {
    MATCH(R.string.category_match),
    WALLPAPER(R.string.category_wallpaper),
    DEPTH(R.string.category_depth),
    EFFECTS(R.string.category_effects),
    COLOURS(R.string.category_colours),
    TYPOGRAPHY(R.string.category_typography),
}

enum class WallpaperPreset(
    val id: String,
    @StringRes val labelRes: Int,
    @DrawableRes val drawableRes: Int?,
    val baseColorHex: Long,
    val secondaryColorHex: Long,
    val defaultClockHex: Long,
    val isLightBackdrop: Boolean,
) {
    CRIMSON_PEAK(
        id = "crimson_peak",
        labelRes = R.string.wallpaper_preset_crimson_peak,
        drawableRes = R.drawable.img_coloros_matterhorn,
        baseColorHex = 0xFF0A1434,
        secondaryColorHex = 0xFF5D3A46,
        defaultClockHex = 0xFFF4F6FA,
        isLightBackdrop = false,
    ),
    GOLDEN_RIDGE(
        id = "golden_ridge",
        labelRes = R.string.wallpaper_preset_golden_ridge,
        drawableRes = R.drawable.img_coloros_fitz_roy,
        baseColorHex = 0xFF103F6E,
        secondaryColorHex = 0xFFB07A56,
        defaultClockHex = 0xFFF6F7FA,
        isLightBackdrop = false,
    ),
    ALPINE_JUMP(
        id = "alpine_jump",
        labelRes = R.string.wallpaper_preset_alpine_jump,
        drawableRes = R.drawable.img_coloros_snowboarder,
        baseColorHex = 0xFF7CB0E4,
        secondaryColorHex = 0xFFE6EDF5,
        defaultClockHex = 0xFFF8FAFC,
        isLightBackdrop = true,
    ),
    SUNSET_WAVE(
        id = "sunset_wave",
        labelRes = R.string.wallpaper_preset_sunset_wave,
        drawableRes = R.drawable.img_coloros_surfer,
        baseColorHex = 0xFF122334,
        secondaryColorHex = 0xFFB85C2A,
        defaultClockHex = 0xFFF6F2EC,
        isLightBackdrop = false,
    ),
    DEEP_BLUE(
        id = "deep_blue",
        labelRes = R.string.wallpaper_preset_deep_blue,
        drawableRes = R.drawable.img_coloros_freediver,
        baseColorHex = 0xFF1E7196,
        secondaryColorHex = 0xFF6FA8A5,
        defaultClockHex = 0xFFF4F8FA,
        isLightBackdrop = false,
    ),
    HIGHLAND_TRAIL(
        id = "highland_trail",
        labelRes = R.string.wallpaper_preset_highland_trail,
        drawableRes = R.drawable.img_coloros_hiker,
        baseColorHex = 0xFF6F8467,
        secondaryColorHex = 0xFF283728,
        defaultClockHex = 0xFFF3F6F1,
        isLightBackdrop = false,
    ),
    TRAIL_CAT(
        id = "trail_cat",
        labelRes = R.string.wallpaper_preset_trail_cat,
        drawableRes = R.drawable.img_coloros_trail_cat,
        baseColorHex = 0xFF568DC4,
        secondaryColorHex = 0xFF6E8242,
        defaultClockHex = 0xFFF7F8FA,
        isLightBackdrop = false,
    ),
    SOLID(
        id = "solid",
        labelRes = R.string.wallpaper_preset_solid,
        drawableRes = null,
        baseColorHex = 0xFF19202C,
        secondaryColorHex = 0xFF2C384D,
        defaultClockHex = 0xFFE8EEF8,
        isLightBackdrop = false,
    ),
    CUSTOM(
        id = "custom",
        labelRes = R.string.wallpaper_custom_badge,
        drawableRes = null,
        baseColorHex = 0xFF14171C,
        secondaryColorHex = 0xFF242A33,
        defaultClockHex = 0xFFF4F5F7,
        isLightBackdrop = false,
    );

    companion object {
        val builtInGallery: List<WallpaperPreset> = listOf(
            CRIMSON_PEAK,
            GOLDEN_RIDGE,
            ALPINE_JUMP,
            SUNSET_WAVE,
            DEEP_BLUE,
            HIGHLAND_TRAIL,
            TRAIL_CAT,
            SOLID,
        )

        fun fromId(id: String?): WallpaperPreset = entries.firstOrNull { it.id == id } ?: CRIMSON_PEAK
    }
}

enum class ClockLayout(val id: String) {
    BIG("big"),
    INLINE("inline"),
    STACKED("stacked");

    companion object {
        fun fromId(id: String?): ClockLayout = entries.firstOrNull { it.id == id } ?: BIG
    }
}

data class SystemPalettePreset(
    val id: String,
    val label: String,
    val accentColor: Long,
    val clockColor: Long,
    val backdropBase: Long,
    val backdropSecondary: Long,
)

val BuiltInPalettePresets = listOf(
    SystemPalettePreset("glacier", "Glacier", 0xFFB8CEEE, 0xFFF2F5FA, 0xFF131922, 0xFF28374A),
    SystemPalettePreset("ivory", "Ivory", 0xFFEAE5D8, 0xFFF7F5EF, 0xFF1E1C19, 0xFF3E3830),
    SystemPalettePreset("sage", "Sage", 0xFFBCD4C2, 0xFFECF4EE, 0xFF151E19, 0xFF2E4337),
    SystemPalettePreset("terracotta", "Clay", 0xFFEDC6A9, 0xFFFFF2E8, 0xFF211714, 0xFF472F27),
    SystemPalettePreset("slate", "Slate", 0xFFCBD2DC, 0xFF1B2027, 0xFFEDF0F4, 0xFFD2DAE4),
    SystemPalettePreset("iris", "Iris", 0xFFCFC4EB, 0xFFF5F2FB, 0xFF191624, 0xFF383052),
)

val ClockTintSwatches = listOf(
    0xFFF4F5F7,
    0xFFB8CEEE,
    0xFFC3D8C8,
    0xFFF2CFB4,
    0xFFCFC6E8,
    0xFFAED3D6,
    0xFFE7DEC8,
    0xFF1B1F26,
)

enum class FontSourceKind {
    BUNDLED_OPPO_BIG_CLOCK,
    IMPORTED_CUSTOM,
    BUNDLED_FALLBACK,
}

data class FontAxisSpec(
    val tag: String,
    val displayName: String,
    val minValue: Float,
    val defaultValue: Float,
    val maxValue: Float,
    val hidden: Boolean = false,
)

data class FontMetadata(
    val familyName: String,
    val subfamilyName: String,
    val fileName: String,
    val sourceKind: FontSourceKind,
    val filePath: String? = null,
    val hasFvarTable: Boolean = false,
    val axes: List<FontAxisSpec> = emptyList(),
) {
    val isVariable: Boolean get() = hasFvarTable && axes.isNotEmpty()
    val hasHeightAxis: Boolean get() = axes.any { it.tag.equals("HGHT", ignoreCase = true) }
    val hasWeightAxis: Boolean get() = axes.any { it.tag.equals("wght", ignoreCase = true) }
}

enum class WallpaperEffectType(
    val id: String,
    @StringRes val labelRes: Int,
    val defaultIntensity: Float,
) {
    NONE("none", R.string.effect_type_none, 0.0f),
    BLUR("blur", R.string.effect_type_blur, 0.45f),
    VIGNETTE("vignette", R.string.effect_type_vignette, 0.58f),
    BRIGHTNESS("brightness", R.string.effect_type_brightness, 0.78f),
    CONTRAST("contrast", R.string.effect_type_contrast, 0.76f),
    GRAIN("grain", R.string.effect_type_grain, 0.58f);

    companion object {
        fun fromId(id: String?): WallpaperEffectType = entries.firstOrNull { it.id == id } ?: NONE
    }
}

enum class TimeFormatMode(
    val id: String,
    @StringRes val labelRes: Int,
) {
    SYSTEM("system", R.string.time_format_system),
    HOUR_12("12h", R.string.time_format_12h),
    HOUR_24("24h", R.string.time_format_24h);

    fun resolveIs24Hour(systemIs24Hour: Boolean): Boolean = when (this) {
        SYSTEM -> systemIs24Hour
        HOUR_12 -> false
        HOUR_24 -> true
    }

    companion object {
        fun fromId(id: String?): TimeFormatMode = entries.firstOrNull { it.id == id } ?: SYSTEM
    }
}

data class ResolvedEffects(
    val blurRadius: Float,
    val foregroundBlurRadius: Float = 0f,
    val brightness: Float,
    val contrast: Float,
    val vignette: Float,
    val dimAmount: Float,
    val filmGrain: Float,
)

data class EffectsConfig(
    val activeEffect: WallpaperEffectType = WallpaperEffectType.NONE,
    val effectIntensity: Float = 0.50f, // 0f..1f for the currently active effect
    val blurRadius: Float = 0f,         // 0f..28f independent per-screen Background Blur (wallpaper only)
    val brightness: Float = 1.0f,       // 0.45f..1.40f (legacy / resolved mirror)
    val contrast: Float = 1.0f,         // 0.65f..1.55f (legacy / resolved mirror)
    val vignette: Float = 0.16f,        // 0f..0.72f (legacy / resolved mirror)
    val dimAmount: Float = 0.08f,       // 0f..0.65f
    val filmGrain: Float = 0.0f,        // 0f..0.32f (legacy / resolved mirror)
) {
    fun resolveRenderedEffects(): ResolvedEffects {
        val t = effectIntensity.coerceIn(0f, 1f)
        val isBlurEffect = activeEffect == WallpaperEffectType.BLUR
        val globalBlur = if (isBlurEffect) t * MAX_BLUR_RADIUS else 0f
        val resolvedBlur = if (isBlurEffect) {
            globalBlur
        } else {
            blurRadius.coerceIn(0f, MAX_BLUR_RADIUS)
        }
        val resolvedBrightness = if (activeEffect == WallpaperEffectType.BRIGHTNESS) {
            MIN_BRIGHTNESS + (MAX_BRIGHTNESS - MIN_BRIGHTNESS) * t
        } else {
            1.0f
        }
        val resolvedContrast = if (activeEffect == WallpaperEffectType.CONTRAST) {
            MIN_CONTRAST + (MAX_CONTRAST - MIN_CONTRAST) * t
        } else {
            1.0f
        }
        val resolvedVignette = if (activeEffect == WallpaperEffectType.VIGNETTE) {
            t * MAX_VIGNETTE
        } else {
            0.0f
        }
        val resolvedGrain = if (activeEffect == WallpaperEffectType.GRAIN) {
            t * MAX_GRAIN
        } else {
            0.0f
        }
        return ResolvedEffects(
            blurRadius = resolvedBlur,
            foregroundBlurRadius = globalBlur,
            brightness = resolvedBrightness,
            contrast = resolvedContrast,
            vignette = resolvedVignette,
            dimAmount = dimAmount.coerceIn(0f, MAX_DIM),
            filmGrain = resolvedGrain,
        )
    }

    fun withSelectedEffect(effect: WallpaperEffectType): EffectsConfig {
        val nextIntensity = when (effect) {
            WallpaperEffectType.NONE -> 0f
            else -> if (activeEffect == effect) effectIntensity else effect.defaultIntensity
        }
        return withEffectIntensity(effect, nextIntensity)
    }

    fun withEffectIntensity(effect: WallpaperEffectType, rawIntensity: Float): EffectsConfig {
        val t = rawIntensity.coerceIn(0f, 1f)
        return when (effect) {
            WallpaperEffectType.NONE -> copy(
                activeEffect = WallpaperEffectType.NONE,
                effectIntensity = 0f,
                brightness = 1.0f,
                contrast = 1.0f,
                vignette = 0f,
                filmGrain = 0f,
            )
            WallpaperEffectType.BLUR -> copy(
                activeEffect = WallpaperEffectType.BLUR,
                effectIntensity = t,
                brightness = 1.0f,
                contrast = 1.0f,
                vignette = 0f,
                filmGrain = 0f,
            )
            WallpaperEffectType.VIGNETTE -> copy(
                activeEffect = WallpaperEffectType.VIGNETTE,
                effectIntensity = t,
                brightness = 1.0f,
                contrast = 1.0f,
                vignette = t * MAX_VIGNETTE,
                filmGrain = 0f,
            )
            WallpaperEffectType.BRIGHTNESS -> copy(
                activeEffect = WallpaperEffectType.BRIGHTNESS,
                effectIntensity = t,
                brightness = MIN_BRIGHTNESS + (MAX_BRIGHTNESS - MIN_BRIGHTNESS) * t,
                contrast = 1.0f,
                vignette = 0f,
                filmGrain = 0f,
            )
            WallpaperEffectType.CONTRAST -> copy(
                activeEffect = WallpaperEffectType.CONTRAST,
                effectIntensity = t,
                brightness = 1.0f,
                contrast = MIN_CONTRAST + (MAX_CONTRAST - MIN_CONTRAST) * t,
                vignette = 0f,
                filmGrain = 0f,
            )
            WallpaperEffectType.GRAIN -> copy(
                activeEffect = WallpaperEffectType.GRAIN,
                effectIntensity = t,
                brightness = 1.0f,
                contrast = 1.0f,
                vignette = 0f,
                filmGrain = t * MAX_GRAIN,
            )
        }
    }

    companion object {
        const val MAX_BLUR_RADIUS = 28f
        const val MIN_BRIGHTNESS = 0.45f
        const val MAX_BRIGHTNESS = 1.40f
        const val MIN_CONTRAST = 0.65f
        const val MAX_CONTRAST = 1.55f
        const val MAX_VIGNETTE = 0.72f
        const val MAX_DIM = 0.65f
        const val MAX_GRAIN = 0.32f
    }
}

data class DepthConfig(
    val enabled: Boolean = true,
    val clockOverlapEnabled: Boolean = true,
    val foregroundThreshold: Float = 0.50f,  // 0.15f..0.85f
    val edgeSoftness: Float = 0.08f,         // 0.02f..0.24f
    val depthBlurAmount: Float = 0f,         // 0f..28f (blurs background behind sharp foreground)
    val parallaxEnabled: Boolean = false,
    val parallaxStrength: Float = 0.50f,     // 0f..1f
    val selectedModelId: String = "depth_anything_v2_small_q",
)

data class WallpaperScreenConfig(
    val preset: WallpaperPreset = WallpaperPreset.CRIMSON_PEAK,
    val customImagePath: String? = null,
    val solidBaseColor: Long = 0xFF19202C,
    val solidSecondaryColor: Long = 0xFF2C384D,
    val imageScale: Float = 1.0f,
    val effects: EffectsConfig = EffectsConfig(),
    val depth: DepthConfig = DepthConfig(),
)

/**
 * Independent clock style, size, screen coordinates (X, Y), spacing, and verified
 * OpenType variation axis values for a single screen target (Lock Screen or Home Screen).
 */
data class ClockScreenTransform(
    val fontSizeSp: Float,
    val positionX: Float,   // 0f (left) .. 1f (right) horizontal screen anchor
    val positionY: Float,   // 0.06f (top) .. 0.78f (lower) vertical screen anchor
    val axisValues: Map<String, Float> = emptyMap(),
    val layout: ClockLayout = ClockLayout.BIG,
    val letterSpacingEm: Float = -0.01f,  // -0.10f..0.16f
    val lineHeightFactor: Float = 0.86f,  // 0.72f..1.12f (stacked clock gap)
)

data class TypographyConfig(
    val lockClock: ClockScreenTransform = ClockScreenTransform(
        fontSizeSp = 126f,
        positionX = 0.50f,
        positionY = 0.16f,
        axisValues = mapOf("wght" to 1000f, "HGHT" to 560f),
        layout = ClockLayout.BIG,
        letterSpacingEm = -0.025f,
        lineHeightFactor = 0.86f,
    ),
    val homeClock: ClockScreenTransform = ClockScreenTransform(
        fontSizeSp = 70f,
        positionX = 0.18f,
        positionY = 0.11f,
        axisValues = mapOf("wght" to 920f, "HGHT" to 180f),
        layout = ClockLayout.INLINE,
        letterSpacingEm = 0.015f,
        lineHeightFactor = 0.86f,
    ),
    val showDate: Boolean = true,
    val showSeconds: Boolean = false,
    val timeFormat: TimeFormatMode = TimeFormatMode.SYSTEM,
    val clockColorHex: Long = 0xFFF4F6FA,
    val autoContrastClock: Boolean = false,
    val clockBackdropBlurEnabled: Boolean = false,
    val clockBackdropBlurIntensity: Float = 14f, // 2f..28f
    val clockGlassOpacity: Float = 0.42f,        // 0.15f..0.95f (digit tint translucency when blur is active)
    val clockEdgeLightEnabled: Boolean = true,   // subtle warm luminous contour on frosted glass digits
    val clockEdgeLightIntensity: Float = 0.70f,  // 0f..1f
    val onePlusRedEnabled: Boolean = false,
    val importedFontPath: String? = null,
    val importedFontFileName: String? = null,
) {
    fun clockFor(target: ScreenTarget): ClockScreenTransform =
        if (target == ScreenTarget.LOCK_SCREEN) lockClock else homeClock

    fun updateClockFor(
        target: ScreenTarget,
        transform: (ClockScreenTransform) -> ClockScreenTransform,
    ): TypographyConfig = if (target == ScreenTarget.LOCK_SCREEN) {
        copy(lockClock = transform(lockClock))
    } else {
        copy(homeClock = transform(homeClock))
    }
}

data class WallpaperSettingsState(
    val activeScreen: ScreenTarget = ScreenTarget.LOCK_SCREEN,
    val matchLockScreen: Boolean = true,
    val useSystemDynamicColor: Boolean = true,
    val activePaletteId: String = "glacier",
    val lockScreen: WallpaperScreenConfig = WallpaperScreenConfig(
        effects = EffectsConfig(
            activeEffect = WallpaperEffectType.NONE,
            effectIntensity = 0f,
            blurRadius = 0f,
            dimAmount = 0.08f,
            vignette = 0f,
        ),
    ),
    val homeScreen: WallpaperScreenConfig = WallpaperScreenConfig(
        effects = EffectsConfig(
            activeEffect = WallpaperEffectType.NONE,
            effectIntensity = 0f,
            blurRadius = 10f,
            dimAmount = 0.18f,
            vignette = 0f,
        ),
    ),
    val typography: TypographyConfig = TypographyConfig(),
) {
    /**
     * IMP-02: Lock Screen and Home Screen effects & blur are ALWAYS independent,
     * even when `matchLockScreen` keeps their backdrop wallpaper synchronized.
     */
    fun configFor(target: ScreenTarget): WallpaperScreenConfig = when {
        target == ScreenTarget.LOCK_SCREEN -> lockScreen
        matchLockScreen -> lockScreen.copy(effects = homeScreen.effects)
        else -> homeScreen
    }
}
