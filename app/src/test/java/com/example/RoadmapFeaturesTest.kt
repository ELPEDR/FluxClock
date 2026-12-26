package com.example

import com.example.model.EffectsConfig
import com.example.model.ScreenTarget
import com.example.model.TimeFormatMode
import com.example.model.WallpaperEffectType
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import com.example.model.WallpaperSettingsState
import com.example.wallpaper.WallpaperRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoadmapFeaturesTest {

    // --- IMP-02: Independent Lock Screen and Home Screen Settings ---

    @Test
    fun imp02_configFor_keepsEffectsIndependentEvenWhenMatchLockScreenEnabled() {
        val lockEffects = EffectsConfig().withSelectedEffect(WallpaperEffectType.VIGNETTE)
            .withEffectIntensity(WallpaperEffectType.VIGNETTE, 0.8f)
            .copy(blurRadius = 0f, dimAmount = 0.05f)
        val homeEffects = EffectsConfig().withSelectedEffect(WallpaperEffectType.GRAIN)
            .withEffectIntensity(WallpaperEffectType.GRAIN, 0.6f)
            .copy(blurRadius = 14f, dimAmount = 0.22f)

        val state = WallpaperSettingsState(
            matchLockScreen = true,
            lockScreen = WallpaperScreenConfig(
                preset = WallpaperPreset.GOLDEN_RIDGE,
                effects = lockEffects,
            ),
            homeScreen = WallpaperScreenConfig(
                preset = WallpaperPreset.CRIMSON_PEAK,
                effects = homeEffects,
            ),
        )

        val resolvedLock = state.configFor(ScreenTarget.LOCK_SCREEN)
        val resolvedHome = state.configFor(ScreenTarget.HOME_SCREEN)

        // Backdrop syncs when matchLockScreen == true
        assertEquals(WallpaperPreset.GOLDEN_RIDGE, resolvedLock.preset)
        assertEquals(WallpaperPreset.GOLDEN_RIDGE, resolvedHome.preset)

        // Effects and blur remain strictly independent per screen
        assertEquals(WallpaperEffectType.VIGNETTE, resolvedLock.effects.activeEffect)
        assertEquals(0f, resolvedLock.effects.blurRadius, 0.001f)
        assertEquals(0.05f, resolvedLock.effects.dimAmount, 0.001f)

        assertEquals(WallpaperEffectType.GRAIN, resolvedHome.effects.activeEffect)
        assertEquals(14f, resolvedHome.effects.blurRadius, 0.001f)
        assertEquals(0.22f, resolvedHome.effects.dimAmount, 0.001f)
        assertNotEquals(resolvedLock.effects, resolvedHome.effects)
    }

    @Test
    fun imp02_configFor_keepsBackdropAndEffectsIndependentWhenMatchDisabled() {
        val state = WallpaperSettingsState(
            matchLockScreen = false,
            lockScreen = WallpaperScreenConfig(
                preset = WallpaperPreset.ALPINE_JUMP,
                effects = EffectsConfig().withSelectedEffect(WallpaperEffectType.BLUR),
            ),
            homeScreen = WallpaperScreenConfig(
                preset = WallpaperPreset.DEEP_BLUE,
                effects = EffectsConfig().withSelectedEffect(WallpaperEffectType.CONTRAST),
            ),
        )

        assertEquals(WallpaperPreset.ALPINE_JUMP, state.configFor(ScreenTarget.LOCK_SCREEN).preset)
        assertEquals(WallpaperPreset.DEEP_BLUE, state.configFor(ScreenTarget.HOME_SCREEN).preset)
        assertEquals(WallpaperEffectType.BLUR, state.configFor(ScreenTarget.LOCK_SCREEN).effects.activeEffect)
        assertEquals(WallpaperEffectType.CONTRAST, state.configFor(ScreenTarget.HOME_SCREEN).effects.activeEffect)
    }

    // --- IMP-04 / IMP-05: Visual Effects Selector & Real Effect Resolution ---

    @Test
    fun imp04_effectsConfig_activatesSingleEffectAndResolvesExpectedParameters() {
        val base = EffectsConfig(blurRadius = 8f, dimAmount = 0.12f)

        // Selecting VIGNETTE keeps independent blurRadius intact while activating only vignette
        val vig = base.withSelectedEffect(WallpaperEffectType.VIGNETTE)
            .withEffectIntensity(WallpaperEffectType.VIGNETTE, 0.5f)
            .resolveRenderedEffects()
        assertEquals(8f, vig.blurRadius, 0.01f)
        assertEquals(0.5f * EffectsConfig.MAX_VIGNETTE, vig.vignette, 0.01f)
        assertEquals(1.0f, vig.brightness, 0.01f)
        assertEquals(1.0f, vig.contrast, 0.01f)
        assertEquals(0f, vig.filmGrain, 0.01f)
        assertEquals(0.12f, vig.dimAmount, 0.01f)

        // Selecting BLUR drives blurRadius from intensity and clears vignette
        val blurCfg = base.withSelectedEffect(WallpaperEffectType.BLUR)
            .withEffectIntensity(WallpaperEffectType.BLUR, 0.75f)
        val blurResolved = blurCfg.resolveRenderedEffects()
        assertEquals(0.75f * EffectsConfig.MAX_BLUR_RADIUS, blurResolved.blurRadius, 0.01f)
        assertEquals(0f, blurResolved.vignette, 0.01f)
        assertEquals(0f, blurResolved.filmGrain, 0.01f)

        // Selecting BRIGHTNESS clamps intensity to [0..1]
        val bright = base.withSelectedEffect(WallpaperEffectType.BRIGHTNESS)
            .withEffectIntensity(WallpaperEffectType.BRIGHTNESS, 1.5f)
            .resolveRenderedEffects()
        assertEquals(EffectsConfig.MAX_BRIGHTNESS, bright.brightness, 0.01f)

        // Selecting CONTRAST at 0 maps to MIN_CONTRAST
        val contrast = base.withSelectedEffect(WallpaperEffectType.CONTRAST)
            .withEffectIntensity(WallpaperEffectType.CONTRAST, -0.3f)
            .resolveRenderedEffects()
        assertEquals(EffectsConfig.MIN_CONTRAST, contrast.contrast, 0.01f)

        // Selecting GRAIN activates grain only
        val grain = base.withSelectedEffect(WallpaperEffectType.GRAIN)
            .withEffectIntensity(WallpaperEffectType.GRAIN, 1.0f)
            .resolveRenderedEffects()
        assertEquals(EffectsConfig.MAX_GRAIN, grain.filmGrain, 0.01f)
        assertEquals(0f, grain.vignette, 0.01f)

        // Selecting NONE clears stylized effects while preserving independent blur & dim
        val none = base.withSelectedEffect(WallpaperEffectType.VIGNETTE)
            .withSelectedEffect(WallpaperEffectType.NONE)
            .resolveRenderedEffects()
        assertEquals(8f, none.blurRadius, 0.01f)
        assertEquals(0.12f, none.dimAmount, 0.01f)
        assertEquals(1.0f, none.brightness, 0.01f)
        assertEquals(1.0f, none.contrast, 0.01f)
        assertEquals(0f, none.vignette, 0.01f)
        assertEquals(0f, none.filmGrain, 0.01f)
    }

    @Test
    fun imp04_effectsEnum_roundTripsById() {
        WallpaperEffectType.entries.forEach { effect ->
            assertEquals(effect, WallpaperEffectType.fromId(effect.id))
        }
        assertEquals(WallpaperEffectType.NONE, WallpaperEffectType.fromId("unknown_id"))
        assertEquals(WallpaperEffectType.NONE, WallpaperEffectType.fromId(null))
    }

    // --- IMP-01: 12/24-Hour Time Format ---

    @Test
    fun imp01_timeFormatMode_resolvesSystem12hAnd24h() {
        assertTrue(TimeFormatMode.SYSTEM.resolveIs24Hour(systemIs24Hour = true))
        assertFalse(TimeFormatMode.SYSTEM.resolveIs24Hour(systemIs24Hour = false))
        assertFalse(TimeFormatMode.HOUR_12.resolveIs24Hour(systemIs24Hour = true))
        assertTrue(TimeFormatMode.HOUR_24.resolveIs24Hour(systemIs24Hour = false))

        TimeFormatMode.entries.forEach { mode ->
            assertEquals(mode, TimeFormatMode.fromId(mode.id))
        }
        assertEquals(TimeFormatMode.SYSTEM, TimeFormatMode.fromId("invalid"))
    }

    @Test
    fun imp01_formatTimeParts_formatsMidnightAfternoonAndLateNightProperly() {
        val tz = TimeZone.getDefault()
        val cal = Calendar.getInstance(tz).apply {
            set(2026, Calendar.DECEMBER, 26, 0, 5, 0)
        }
        val midnight24 = WallpaperRenderer.formatTimeParts(cal.timeInMillis, is24Hour = true, locale = Locale.US)
        val midnight12 = WallpaperRenderer.formatTimeParts(cal.timeInMillis, is24Hour = false, locale = Locale.US)
        assertEquals("00", midnight24.hours)
        assertEquals("05", midnight24.minutes)
        assertEquals("", midnight24.amPm)
        assertEquals("12", midnight12.hours)
        assertEquals("05", midnight12.minutes)
        assertEquals("AM", midnight12.amPm)

        cal.set(Calendar.HOUR_OF_DAY, 18)
        cal.set(Calendar.MINUTE, 47)
        val evening24 = WallpaperRenderer.formatTimeParts(cal.timeInMillis, is24Hour = true, locale = Locale.US)
        val evening12 = WallpaperRenderer.formatTimeParts(cal.timeInMillis, is24Hour = false, locale = Locale.US)
        assertEquals("18", evening24.hours)
        assertEquals("47", evening24.minutes)
        assertEquals("", evening24.amPm)
        assertEquals("6", evening12.hours)
        assertEquals("47", evening12.minutes)
        assertEquals("PM", evening12.amPm)

        cal.set(Calendar.HOUR_OF_DAY, 23)
        cal.set(Calendar.MINUTE, 59)
        val late24 = WallpaperRenderer.formatTimeParts(cal.timeInMillis, is24Hour = true, locale = Locale.US)
        assertEquals("23", late24.hours)
        assertEquals("59", late24.minutes)
    }
}
