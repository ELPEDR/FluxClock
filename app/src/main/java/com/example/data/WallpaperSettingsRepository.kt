package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.ClockLayout
import com.example.model.ClockScreenTransform
import com.example.model.DepthConfig
import com.example.model.EffectsConfig
import com.example.model.ScreenTarget
import com.example.model.TimeFormatMode
import com.example.model.TypographyConfig
import com.example.model.WallpaperEffectType
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import com.example.model.WallpaperSettingsState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.fluxClockDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "flux_clock_wallpaper_settings",
)

class WallpaperSettingsRepository(private val context: Context) {

    val settingsFlow: Flow<WallpaperSettingsState> = context.fluxClockDataStore.data.map { prefs ->
        decodeState(prefs)
    }

    suspend fun saveSettings(state: WallpaperSettingsState) {
        context.fluxClockDataStore.edit { prefs ->
            encodeState(prefs, state)
        }
    }

    private fun encodeState(prefs: MutablePreferences, state: WallpaperSettingsState) {
        prefs[KEY_MATCH_LOCK] = state.matchLockScreen
        prefs[KEY_SYSTEM_DYNAMIC] = state.useSystemDynamicColor
        prefs[KEY_PALETTE_ID] = state.activePaletteId

        encodeScreenConfig(prefs, "lock", state.lockScreen)
        encodeScreenConfig(prefs, "home", state.homeScreen)

        val t = state.typography
        encodeClockTransform(prefs, "lock_clock", t.lockClock)
        encodeClockTransform(prefs, "home_clock", t.homeClock)

        prefs[KEY_TYPE_SHOW_DATE] = t.showDate
        prefs[KEY_TYPE_SHOW_SECONDS] = t.showSeconds
        prefs[KEY_TYPE_TIME_FORMAT] = t.timeFormat.id
        prefs[KEY_TYPE_CLOCK_COLOR] = t.clockColorHex
        prefs[KEY_TYPE_AUTO_CONTRAST] = t.autoContrastClock
        prefs[KEY_TYPE_BACKDROP_BLUR_ENABLED] = t.clockBackdropBlurEnabled
        prefs[KEY_TYPE_BACKDROP_BLUR_INTENSITY] = t.clockBackdropBlurIntensity
        prefs[KEY_TYPE_CLOCK_GLASS_OPACITY] = t.clockGlassOpacity
        prefs[KEY_TYPE_CLOCK_EDGE_LIGHT_ENABLED] = t.clockEdgeLightEnabled
        prefs[KEY_TYPE_CLOCK_EDGE_LIGHT_INTENSITY] = t.clockEdgeLightIntensity
        prefs[KEY_TYPE_ONEPLUS_RED] = t.onePlusRedEnabled

        if (t.importedFontPath != null) {
            prefs[KEY_TYPE_FONT_PATH] = t.importedFontPath
        } else {
            prefs.remove(KEY_TYPE_FONT_PATH)
        }
        if (t.importedFontFileName != null) {
            prefs[KEY_TYPE_FONT_NAME] = t.importedFontFileName
        } else {
            prefs.remove(KEY_TYPE_FONT_NAME)
        }
    }

    private fun encodeClockTransform(
        prefs: MutablePreferences,
        prefix: String,
        clock: ClockScreenTransform,
    ) {
        prefs[floatPreferencesKey("${prefix}_size")] = clock.fontSizeSp
        prefs[floatPreferencesKey("${prefix}_x")] = clock.positionX
        prefs[floatPreferencesKey("${prefix}_y")] = clock.positionY
        prefs[stringPreferencesKey("${prefix}_axes")] = encodeAxes(clock.axisValues)
        prefs[stringPreferencesKey("${prefix}_layout")] = clock.layout.id
        prefs[floatPreferencesKey("${prefix}_spacing")] = clock.letterSpacingEm
        prefs[floatPreferencesKey("${prefix}_line_height")] = clock.lineHeightFactor
    }

    private fun encodeScreenConfig(
        prefs: MutablePreferences,
        prefix: String,
        cfg: WallpaperScreenConfig,
    ) {
        prefs[stringPreferencesKey("${prefix}_preset")] = cfg.preset.id
        if (cfg.customImagePath != null) {
            prefs[stringPreferencesKey("${prefix}_custom_path")] = cfg.customImagePath
        } else {
            prefs.remove(stringPreferencesKey("${prefix}_custom_path"))
        }
        prefs[longPreferencesKey("${prefix}_solid_base")] = cfg.solidBaseColor
        prefs[longPreferencesKey("${prefix}_solid_secondary")] = cfg.solidSecondaryColor
        prefs[floatPreferencesKey("${prefix}_scale")] = cfg.imageScale
        prefs[stringPreferencesKey("${prefix}_active_effect")] = cfg.effects.activeEffect.id
        prefs[floatPreferencesKey("${prefix}_effect_intensity")] = cfg.effects.effectIntensity
        prefs[floatPreferencesKey("${prefix}_blur")] = cfg.effects.blurRadius
        prefs[floatPreferencesKey("${prefix}_brightness")] = cfg.effects.brightness
        prefs[floatPreferencesKey("${prefix}_contrast")] = cfg.effects.contrast
        prefs[floatPreferencesKey("${prefix}_vignette")] = cfg.effects.vignette
        prefs[floatPreferencesKey("${prefix}_dim")] = cfg.effects.dimAmount
        prefs[floatPreferencesKey("${prefix}_grain")] = cfg.effects.filmGrain
        prefs[booleanPreferencesKey("${prefix}_depth_enabled")] = cfg.depth.enabled
        prefs[booleanPreferencesKey("${prefix}_depth_overlap")] = cfg.depth.clockOverlapEnabled
        prefs[floatPreferencesKey("${prefix}_depth_threshold")] = cfg.depth.foregroundThreshold
        prefs[floatPreferencesKey("${prefix}_depth_softness")] = cfg.depth.edgeSoftness
        prefs[floatPreferencesKey("${prefix}_depth_blur")] = cfg.depth.depthBlurAmount
        prefs[booleanPreferencesKey("${prefix}_depth_parallax")] = cfg.depth.parallaxEnabled
        prefs[floatPreferencesKey("${prefix}_depth_parallax_strength")] = cfg.depth.parallaxStrength
        prefs[stringPreferencesKey("${prefix}_depth_model")] = cfg.depth.selectedModelId
    }

    private fun decodeState(prefs: Preferences): WallpaperSettingsState {
        val defaultState = WallpaperSettingsState()
        val defaultType = defaultState.typography

        return WallpaperSettingsState(
            activeScreen = ScreenTarget.LOCK_SCREEN,
            matchLockScreen = prefs[KEY_MATCH_LOCK] ?: defaultState.matchLockScreen,
            useSystemDynamicColor = prefs[KEY_SYSTEM_DYNAMIC] ?: defaultState.useSystemDynamicColor,
            activePaletteId = prefs[KEY_PALETTE_ID] ?: defaultState.activePaletteId,
            lockScreen = decodeScreenConfig(prefs, "lock", defaultState.lockScreen),
            homeScreen = decodeScreenConfig(prefs, "home", defaultState.homeScreen),
            typography = TypographyConfig(
                lockClock = decodeClockTransform(prefs, "lock_clock", defaultType.lockClock),
                homeClock = decodeClockTransform(prefs, "home_clock", defaultType.homeClock),
                showDate = prefs[KEY_TYPE_SHOW_DATE] ?: defaultType.showDate,
                showSeconds = prefs[KEY_TYPE_SHOW_SECONDS] ?: defaultType.showSeconds,
                timeFormat = TimeFormatMode.fromId(prefs[KEY_TYPE_TIME_FORMAT] ?: defaultType.timeFormat.id),
                clockColorHex = prefs[KEY_TYPE_CLOCK_COLOR] ?: defaultType.clockColorHex,
                autoContrastClock = prefs[KEY_TYPE_AUTO_CONTRAST] ?: defaultType.autoContrastClock,
                clockBackdropBlurEnabled = prefs[KEY_TYPE_BACKDROP_BLUR_ENABLED] ?: defaultType.clockBackdropBlurEnabled,
                clockBackdropBlurIntensity = prefs[KEY_TYPE_BACKDROP_BLUR_INTENSITY] ?: defaultType.clockBackdropBlurIntensity,
                clockGlassOpacity = prefs[KEY_TYPE_CLOCK_GLASS_OPACITY] ?: defaultType.clockGlassOpacity,
                clockEdgeLightEnabled = prefs[KEY_TYPE_CLOCK_EDGE_LIGHT_ENABLED] ?: defaultType.clockEdgeLightEnabled,
                clockEdgeLightIntensity = prefs[KEY_TYPE_CLOCK_EDGE_LIGHT_INTENSITY] ?: defaultType.clockEdgeLightIntensity,
                onePlusRedEnabled = prefs[KEY_TYPE_ONEPLUS_RED] ?: defaultType.onePlusRedEnabled,
                importedFontPath = prefs[KEY_TYPE_FONT_PATH],
                importedFontFileName = prefs[KEY_TYPE_FONT_NAME],
            ),
        )
    }

    private fun decodeClockTransform(
        prefs: Preferences,
        prefix: String,
        fallback: ClockScreenTransform,
    ): ClockScreenTransform {
        val decodedAxes = decodeAxes(prefs[stringPreferencesKey("${prefix}_axes")])
        val layoutRaw = prefs[stringPreferencesKey("${prefix}_layout")] ?: prefs[KEY_TYPE_LAYOUT]
        val spacing = prefs[floatPreferencesKey("${prefix}_spacing")]
            ?: prefs[KEY_TYPE_LETTER_SPACING]
            ?: fallback.letterSpacingEm
        val lineHeight = prefs[floatPreferencesKey("${prefix}_line_height")]
            ?: prefs[KEY_TYPE_LINE_HEIGHT]
            ?: fallback.lineHeightFactor
        return ClockScreenTransform(
            fontSizeSp = prefs[floatPreferencesKey("${prefix}_size")] ?: fallback.fontSizeSp,
            positionX = prefs[floatPreferencesKey("${prefix}_x")] ?: fallback.positionX,
            positionY = prefs[floatPreferencesKey("${prefix}_y")] ?: fallback.positionY,
            axisValues = if (decodedAxes.isNotEmpty()) decodedAxes else fallback.axisValues,
            layout = if (layoutRaw != null) ClockLayout.fromId(layoutRaw) else fallback.layout,
            letterSpacingEm = spacing,
            lineHeightFactor = lineHeight,
        )
    }

    private fun decodeScreenConfig(
        prefs: Preferences,
        prefix: String,
        fallback: WallpaperScreenConfig,
    ): WallpaperScreenConfig {
        return WallpaperScreenConfig(
            preset = WallpaperPreset.fromId(prefs[stringPreferencesKey("${prefix}_preset")] ?: fallback.preset.id),
            customImagePath = prefs[stringPreferencesKey("${prefix}_custom_path")],
            solidBaseColor = prefs[longPreferencesKey("${prefix}_solid_base")] ?: fallback.solidBaseColor,
            solidSecondaryColor = prefs[longPreferencesKey("${prefix}_solid_secondary")] ?: fallback.solidSecondaryColor,
            imageScale = prefs[floatPreferencesKey("${prefix}_scale")] ?: fallback.imageScale,
            effects = EffectsConfig(
                activeEffect = WallpaperEffectType.fromId(
                    prefs[stringPreferencesKey("${prefix}_active_effect")] ?: fallback.effects.activeEffect.id,
                ),
                effectIntensity = prefs[floatPreferencesKey("${prefix}_effect_intensity")] ?: fallback.effects.effectIntensity,
                blurRadius = prefs[floatPreferencesKey("${prefix}_blur")] ?: fallback.effects.blurRadius,
                brightness = prefs[floatPreferencesKey("${prefix}_brightness")] ?: fallback.effects.brightness,
                contrast = prefs[floatPreferencesKey("${prefix}_contrast")] ?: fallback.effects.contrast,
                vignette = prefs[floatPreferencesKey("${prefix}_vignette")] ?: fallback.effects.vignette,
                dimAmount = prefs[floatPreferencesKey("${prefix}_dim")] ?: fallback.effects.dimAmount,
                filmGrain = prefs[floatPreferencesKey("${prefix}_grain")] ?: fallback.effects.filmGrain,
            ),
            depth = DepthConfig(
                enabled = prefs[booleanPreferencesKey("${prefix}_depth_enabled")] ?: fallback.depth.enabled,
                clockOverlapEnabled = prefs[booleanPreferencesKey("${prefix}_depth_overlap")] ?: fallback.depth.clockOverlapEnabled,
                foregroundThreshold = prefs[floatPreferencesKey("${prefix}_depth_threshold")] ?: fallback.depth.foregroundThreshold,
                edgeSoftness = prefs[floatPreferencesKey("${prefix}_depth_softness")] ?: fallback.depth.edgeSoftness,
                depthBlurAmount = prefs[floatPreferencesKey("${prefix}_depth_blur")] ?: fallback.depth.depthBlurAmount,
                parallaxEnabled = prefs[booleanPreferencesKey("${prefix}_depth_parallax")] ?: fallback.depth.parallaxEnabled,
                parallaxStrength = prefs[floatPreferencesKey("${prefix}_depth_parallax_strength")] ?: fallback.depth.parallaxStrength,
                selectedModelId = prefs[stringPreferencesKey("${prefix}_depth_model")] ?: fallback.depth.selectedModelId,
            ),
        )
    }

    private fun encodeAxes(axes: Map<String, Float>): String =
        axes.entries.joinToString(separator = ";") { (k, v) -> "$k=$v" }

    private fun decodeAxes(raw: String?): Map<String, Float> {
        if (raw.isNullOrBlank()) return emptyMap()
        val map = LinkedHashMap<String, Float>()
        raw.split(';').forEach { pair ->
            val parts = pair.split('=')
            if (parts.size == 2) {
                val value = parts[1].toFloatOrNull()
                if (value != null && parts[0].isNotBlank()) {
                    map[parts[0]] = value
                }
            }
        }
        return map
    }

    companion object {
        private val KEY_MATCH_LOCK = booleanPreferencesKey("match_lock_screen")
        private val KEY_SYSTEM_DYNAMIC = booleanPreferencesKey("use_system_dynamic")
        private val KEY_PALETTE_ID = stringPreferencesKey("active_palette_id")

        private val KEY_TYPE_LETTER_SPACING = floatPreferencesKey("type_letter_spacing")
        private val KEY_TYPE_LINE_HEIGHT = floatPreferencesKey("type_line_height")
        private val KEY_TYPE_LAYOUT = stringPreferencesKey("type_layout")
        private val KEY_TYPE_SHOW_DATE = booleanPreferencesKey("type_show_date")
        private val KEY_TYPE_SHOW_SECONDS = booleanPreferencesKey("type_show_seconds")
        private val KEY_TYPE_TIME_FORMAT = stringPreferencesKey("type_time_format")
        private val KEY_TYPE_CLOCK_COLOR = longPreferencesKey("type_clock_color")
        private val KEY_TYPE_AUTO_CONTRAST = booleanPreferencesKey("type_auto_contrast")
        private val KEY_TYPE_BACKDROP_BLUR_ENABLED = booleanPreferencesKey("type_backdrop_blur_enabled")
        private val KEY_TYPE_BACKDROP_BLUR_INTENSITY = floatPreferencesKey("type_backdrop_blur_intensity")
        private val KEY_TYPE_CLOCK_GLASS_OPACITY = floatPreferencesKey("type_clock_glass_opacity")
        private val KEY_TYPE_CLOCK_EDGE_LIGHT_ENABLED = booleanPreferencesKey("type_clock_edge_light_enabled")
        private val KEY_TYPE_CLOCK_EDGE_LIGHT_INTENSITY = floatPreferencesKey("type_clock_edge_light_intensity")
        private val KEY_TYPE_ONEPLUS_RED = booleanPreferencesKey("type_oneplus_red")
        private val KEY_TYPE_FONT_PATH = stringPreferencesKey("type_font_path")
        private val KEY_TYPE_FONT_NAME = stringPreferencesKey("type_font_name")
    }
}
