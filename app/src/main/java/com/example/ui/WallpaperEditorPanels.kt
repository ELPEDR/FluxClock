package com.example.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.FontDownload
import androidx.compose.material.icons.rounded.AutoAwesomeMotion
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.BuiltInPalettePresets
import com.example.model.ClockLayout
import com.example.model.ClockTintSwatches
import com.example.model.EffectsConfig
import com.example.model.FontMetadata
import com.example.model.FontSourceKind
import com.example.model.ScreenTarget
import com.example.model.SystemPalettePreset
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import com.example.model.WallpaperSettingsState
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun MatchLockScreenPanel(
    state: WallpaperSettingsState,
    onToggleMatch: (Boolean) -> Unit,
    onCopyNow: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = stringResource(R.string.match_lock_screen_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.match_lock_screen_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.matchLockScreen,
                onCheckedChange = onToggleMatch,
                modifier = Modifier.testTag("match_lock_switch"),
            )
        }

        if (!state.matchLockScreen) {
            FilledTonalButton(
                onClick = onCopyNow,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("copy_lock_to_home_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.sync_now_button))
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp).padding(top = 1.dp),
            )
            Text(
                text = stringResource(R.string.match_depth_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun WallpaperPickerPanel(
    screenConfig: WallpaperScreenConfig,
    onSelectPreset: (WallpaperPreset) -> Unit,
    onImportPhoto: () -> Unit,
    onUpdateScale: (Float) -> Unit,
    onUpdateDim: (Float) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Import Photo tile (zero-permission Photo Picker)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    onClick = onImportPhoto,
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier
                        .width(64.dp)
                        .height(84.dp)
                        .testTag("import_photo_button"),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.AddPhotoAlternate,
                            contentDescription = stringResource(R.string.wallpaper_import),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.wallpaper_import),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            // Official ColorOS wallpaper collection (+ Studio gradient)
            WallpaperPreset.builtInGallery.forEach { preset ->
                val selected = screenConfig.preset == preset
                WallpaperPresetThumbnail(
                    preset = preset,
                    selected = selected,
                    onClick = { onSelectPreset(preset) },
                )
            }
        }

        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            EditorSliderRow(
                label = stringResource(R.string.wallpaper_scale_label),
                valueText = "${(screenConfig.imageScale * 100f).roundToInt()}%",
                value = screenConfig.imageScale,
                valueRange = 1.0f..1.40f,
                onValueChange = onUpdateScale,
                testTag = "wallpaper_scale_slider",
            )
            EditorSliderRow(
                label = stringResource(R.string.wallpaper_dim_label),
                valueText = "${(screenConfig.effects.dimAmount * 100f).roundToInt()}%",
                value = screenConfig.effects.dimAmount,
                valueRange = 0f..0.60f,
                onValueChange = onUpdateDim,
                testTag = "wallpaper_dim_slider",
            )
        }
    }
}

@Composable
private fun WallpaperPresetThumbnail(
    preset: WallpaperPreset,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(84.dp)
                .clip(RoundedCornerShape(14.dp))
                .then(
                    if (selected) {
                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
                    } else {
                        Modifier
                    },
                )
                .clickable(onClick = onClick)
                .testTag("wallpaper_preset_${preset.id}"),
        ) {
            if (preset.drawableRes != null) {
                SampledWallpaperImage(
                    drawableRes = preset.drawableRes,
                    contentDescription = stringResource(preset.labelRes),
                    maxDimPx = 180,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(preset.baseColorHex), Color(preset.secondaryColorHex)),
                            ),
                        ),
                )
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(5.dp)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(preset.labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

@Composable
fun EffectsPanel(
    effects: EffectsConfig,
    onUpdateEffects: ((EffectsConfig) -> EffectsConfig) -> Unit,
    onResetEffects: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.category_effects),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = onResetEffects,
                modifier = Modifier.testTag("reset_effects_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(R.string.effect_reset))
            }
        }

        EditorSliderRow(
            label = stringResource(R.string.effect_blur),
            valueText = "${effects.blurRadius.roundToInt()}",
            value = effects.blurRadius,
            valueRange = 0f..28f,
            onValueChange = { v -> onUpdateEffects { it.copy(blurRadius = v) } },
            testTag = "effect_blur_slider",
        )
        EditorSliderRow(
            label = stringResource(R.string.effect_brightness),
            valueText = "${(effects.brightness * 100f).roundToInt()}%",
            value = effects.brightness,
            valueRange = 0.45f..1.40f,
            onValueChange = { v -> onUpdateEffects { it.copy(brightness = v) } },
            testTag = "effect_brightness_slider",
        )
        EditorSliderRow(
            label = stringResource(R.string.effect_contrast),
            valueText = "${(effects.contrast * 100f).roundToInt()}%",
            value = effects.contrast,
            valueRange = 0.65f..1.55f,
            onValueChange = { v -> onUpdateEffects { it.copy(contrast = v) } },
            testTag = "effect_contrast_slider",
        )
        EditorSliderRow(
            label = stringResource(R.string.effect_vignette),
            valueText = "${(effects.vignette * 100f).roundToInt()}%",
            value = effects.vignette,
            valueRange = 0f..0.72f,
            onValueChange = { v -> onUpdateEffects { it.copy(vignette = v) } },
            testTag = "effect_vignette_slider",
        )
        EditorSliderRow(
            label = stringResource(R.string.effect_grain),
            valueText = "${(effects.filmGrain * 100f).roundToInt()}%",
            value = effects.filmGrain,
            valueRange = 0f..0.32f,
            onValueChange = { v -> onUpdateEffects { it.copy(filmGrain = v) } },
            testTag = "effect_grain_slider",
        )
    }
}

@Composable
fun SystemColoursPanel(
    state: WallpaperSettingsState,
    onToggleSystemDynamic: (Boolean) -> Unit,
    onSelectPalette: (SystemPalettePreset) -> Unit,
    onSelectClockColor: (Long) -> Unit,
    onToggleAutoContrast: (Boolean) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.colours_system_dynamic),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Switch(
                checked = state.useSystemDynamicColor,
                onCheckedChange = onToggleSystemDynamic,
                modifier = Modifier.testTag("system_dynamic_switch"),
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.colours_accent_palette),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BuiltInPalettePresets.forEach { preset ->
                    val selected = state.activePaletteId == preset.id
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(preset.accentColor), Color(preset.backdropSecondary)),
                                    ),
                                )
                                .then(
                                    if (selected) {
                                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { onSelectPalette(preset) }
                                .testTag("palette_${preset.id}"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = preset.label,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = preset.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.colours_clock_tint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilterChip(
                    selected = state.typography.autoContrastClock,
                    onClick = { onToggleAutoContrast(!state.typography.autoContrastClock) },
                    label = { Text(stringResource(R.string.colours_adaptive_clock)) },
                    colors = FilterChipDefaults.filterChipColors(),
                    modifier = Modifier.testTag("auto_contrast_chip"),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ClockTintSwatches.forEach { hex ->
                    val selected = !state.typography.autoContrastClock && state.typography.clockColorHex == hex
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(hex))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.2f),
                                shape = CircleShape,
                            )
                            .clickable { onSelectClockColor(hex) }
                            .testTag("tint_${hex.toString(16)}"),
                    )
                }
            }
        }
    }
}

@Composable
fun TypographyPanel(
    state: WallpaperSettingsState,
    fontMetadata: FontMetadata?,
    onImportFont: () -> Unit,
    onResetFont: () -> Unit,
    onUpdateAxis: (String, Float) -> Unit,
    onResetAxes: () -> Unit,
    onApplyAxisPreset: (weight: Float, height: Float) -> Unit,
    onUpdateSize: (Float) -> Unit,
    onUpdateLetterSpacing: (Float) -> Unit,
    onUpdateLineHeight: (Float) -> Unit,
    onUpdatePosition: (Float, Float) -> Unit,
    onAlignHorizontal: (Float) -> Unit,
    onUpdateLayout: (ClockLayout) -> Unit,
    onToggleDate: (Boolean) -> Unit,
    onToggleSeconds: (Boolean) -> Unit,
    onToggleClockBackdropBlur: (Boolean) -> Unit,
    onUpdateClockBackdropBlurIntensity: (Float) -> Unit,
    onUpdateClockGlassOpacity: (Float) -> Unit,
    onToggleClockEdgeLight: (Boolean) -> Unit,
    onUpdateClockEdgeLightIntensity: (Float) -> Unit,
    onToggleOnePlusRed: (Boolean) -> Unit,
    onPreviewTransition: () -> Unit,
) {
    val type = state.typography
    val activeScreen = state.activeScreen
    val activeClock = type.clockFor(activeScreen)
    val otherScreen = if (activeScreen == ScreenTarget.LOCK_SCREEN) ScreenTarget.HOME_SCREEN else ScreenTarget.LOCK_SCREEN
    val otherClock = type.clockFor(otherScreen)
    val screenLabel = if (activeScreen == ScreenTarget.LOCK_SCREEN) "Lock screen clock" else "Home screen clock"
    val otherStyleName = when (otherClock.layout) {
        ClockLayout.BIG -> stringResource(R.string.type_layout_big)
        ClockLayout.INLINE -> stringResource(R.string.type_layout_inline)
        ClockLayout.STACKED -> stringResource(R.string.type_layout_stacked)
    }
    val otherSummary = if (otherScreen == ScreenTarget.LOCK_SCREEN) {
        "Lock uses $otherStyleName"
    } else {
        "Home uses $otherStyleName"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Font source header + import action (displays verified OPPO Big-Clock 06 axes)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.62f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.FontDownload,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column {
                    Text(
                        text = fontMetadata?.familyName ?: "OPPO Big-Clock 06",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = when {
                        fontMetadata?.sourceKind == FontSourceKind.BUNDLED_OPPO_BIG_CLOCK -> {
                            val tags = fontMetadata.axes.joinToString(", ") { it.tag }
                            "Verified variable font · $tags"
                        }
                        fontMetadata?.sourceKind == FontSourceKind.IMPORTED_CUSTOM -> {
                            val tags = fontMetadata.axes.joinToString(", ") { it.tag }
                            "${fontMetadata.fileName} · ${tags.ifEmpty { "static" }}"
                        }
                        else -> stringResource(R.string.type_font_status_awaiting)
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (fontMetadata?.sourceKind == FontSourceKind.IMPORTED_CUSTOM) {
                    TextButton(
                        onClick = onResetFont,
                        modifier = Modifier.testTag("reset_font_button"),
                    ) {
                        Text("Reset")
                    }
                }
                FilledTonalButton(
                    onClick = onImportFont,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = ButtonDefaults.ContentPadding,
                    modifier = Modifier.testTag("import_font_button"),
                ) {
                    Text("Import", maxLines = 1)
                }
            }
        }

        // Clear indicator of which independent screen state is being edited + one-shot transition preview
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = screenLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = otherSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onPreviewTransition,
                shape = CircleShape,
                contentPadding = ButtonDefaults.TextButtonContentPadding,
                modifier = Modifier.testTag("preview_transition_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(R.string.cd_toggle_preview_motion),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Transition", maxLines = 1)
            }
        }

        // Dynamic OpenType Variation Axes (live wght & HGHT discovered from the TTF)
        if (fontMetadata?.isVariable == true) {
            if (fontMetadata.hasWeightAxis && fontMetadata.hasHeightAxis) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val w = activeClock.axisValues["wght"] ?: 1000f
                    val h = activeClock.axisValues["HGHT"] ?: 500f
                    FilterChip(
                        selected = kotlin.math.abs(w - 1000f) < 40f && kotlin.math.abs(h - 500f) < 40f,
                        onClick = { onApplyAxisPreset(1000f, 500f) },
                        label = { Text("W1000·H500") },
                        modifier = Modifier.testTag("preset_w1000_h500"),
                    )
                    FilterChip(
                        selected = h > 850f,
                        onClick = { onApplyAxisPreset(1000f, 960f) },
                        label = { Text("Tall") },
                        modifier = Modifier.testTag("preset_tall"),
                    )
                    FilterChip(
                        selected = h < 220f,
                        onClick = { onApplyAxisPreset(920f, 160f) },
                        label = { Text("Compact") },
                        modifier = Modifier.testTag("preset_compact"),
                    )
                    FilterChip(
                        selected = w < 380f,
                        onClick = { onApplyAxisPreset(260f, 680f) },
                        label = { Text("Thin Tall") },
                        modifier = Modifier.testTag("preset_thin_tall"),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.type_font_axes_header),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = onResetAxes) {
                    Text("Defaults")
                }
            }
            fontMetadata.axes.forEach { axis ->
                val currentValue = (activeClock.axisValues[axis.tag] ?: axis.defaultValue)
                    .coerceIn(axis.minValue, axis.maxValue)
                val formatted = if ((axis.maxValue - axis.minValue) >= 10f) {
                    currentValue.roundToInt().toString()
                } else {
                    String.format(Locale.US, "%.2f", currentValue)
                }
                EditorSliderRow(
                    label = "${axis.displayName} (${axis.tag})",
                    valueText = formatted,
                    value = currentValue,
                    valueRange = axis.minValue..axis.maxValue,
                    onValueChange = { onUpdateAxis(axis.tag, it) },
                    testTag = "axis_slider_${axis.tag}",
                )
            }
        } else {
            Text(
                text = stringResource(R.string.type_no_axes_detected),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        // Layout & toggles (Big HHmm, Inline HH:mm, Stacked HH/mm)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = activeClock.layout == ClockLayout.BIG,
                onClick = { onUpdateLayout(ClockLayout.BIG) },
                label = { Text(stringResource(R.string.type_layout_big)) },
                modifier = Modifier.testTag("layout_big_chip"),
            )
            FilterChip(
                selected = activeClock.layout == ClockLayout.INLINE,
                onClick = { onUpdateLayout(ClockLayout.INLINE) },
                label = { Text(stringResource(R.string.type_layout_inline)) },
                modifier = Modifier.testTag("layout_inline_chip"),
            )
            FilterChip(
                selected = activeClock.layout == ClockLayout.STACKED,
                onClick = { onUpdateLayout(ClockLayout.STACKED) },
                label = { Text(stringResource(R.string.type_layout_stacked)) },
                modifier = Modifier.testTag("layout_stacked_chip"),
            )
            FilterChip(
                selected = type.showDate,
                onClick = { onToggleDate(!type.showDate) },
                label = { Text("Date") },
                modifier = Modifier.testTag("toggle_date_chip"),
            )
            FilterChip(
                selected = type.showSeconds,
                onClick = { onToggleSeconds(!type.showSeconds) },
                label = { Text("Sec") },
                modifier = Modifier.testTag("toggle_seconds_chip"),
            )
        }

        // Independent per-screen size & coordinates
        EditorSliderRow(
            label = stringResource(R.string.type_font_size),
            valueText = "${activeClock.fontSizeSp.roundToInt()}",
            value = activeClock.fontSizeSp,
            valueRange = 44f..160f,
            onValueChange = onUpdateSize,
            testTag = "type_size_slider",
        )

        // Quick horizontal alignment presets (Left / Center / Right) + fine X slider
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterChip(
                selected = activeClock.positionX < 0.12f,
                onClick = { onAlignHorizontal(0.0f) },
                label = { Text("Left") },
                modifier = Modifier.testTag("align_left_chip"),
            )
            FilterChip(
                selected = kotlin.math.abs(activeClock.positionX - 0.5f) < 0.08f,
                onClick = { onAlignHorizontal(0.5f) },
                label = { Text("Center") },
                modifier = Modifier.testTag("align_center_chip"),
            )
            FilterChip(
                selected = activeClock.positionX > 0.88f,
                onClick = { onAlignHorizontal(1.0f) },
                label = { Text("Right") },
                modifier = Modifier.testTag("align_right_chip"),
            )
        }

        EditorSliderRow(
            label = stringResource(R.string.type_position_x),
            valueText = "${(activeClock.positionX * 100f).roundToInt()}%",
            value = activeClock.positionX,
            valueRange = 0f..1f,
            onValueChange = { onUpdatePosition(it, activeClock.positionY) },
            testTag = "type_position_x_slider",
        )
        EditorSliderRow(
            label = stringResource(R.string.type_position_y),
            valueText = "${(activeClock.positionY * 100f).roundToInt()}%",
            value = activeClock.positionY,
            valueRange = 0.06f..0.78f,
            onValueChange = { onUpdatePosition(activeClock.positionX, it) },
            testTag = "type_position_y_slider",
        )

        EditorSliderRow(
            label = stringResource(R.string.type_letter_spacing),
            valueText = String.format(Locale.US, "%.2f", activeClock.letterSpacingEm),
            value = activeClock.letterSpacingEm,
            valueRange = -0.10f..0.16f,
            onValueChange = onUpdateLetterSpacing,
            testTag = "type_spacing_slider",
        )
        if (activeClock.layout == ClockLayout.STACKED) {
            EditorSliderRow(
                label = stringResource(R.string.type_line_height),
                valueText = "${(activeClock.lineHeightFactor * 100f).roundToInt()}%",
                value = activeClock.lineHeightFactor,
                valueRange = 0.72f..1.12f,
                onValueChange = onUpdateLineHeight,
                testTag = "type_line_height_slider",
            )
        }

        // Optional Frosted Glass Clock (blurred wallpaper inside glyphs + warm luminous edge light)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.50f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.type_clock_backdrop_blur),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Switch(
                    checked = type.clockBackdropBlurEnabled,
                    onCheckedChange = onToggleClockBackdropBlur,
                    modifier = Modifier.testTag("clock_backdrop_blur_switch"),
                )
            }
            if (type.clockBackdropBlurEnabled) {
                EditorSliderRow(
                    label = stringResource(R.string.type_clock_backdrop_blur_intensity),
                    valueText = "${type.clockBackdropBlurIntensity.roundToInt()}",
                    value = type.clockBackdropBlurIntensity,
                    valueRange = 2f..28f,
                    onValueChange = onUpdateClockBackdropBlurIntensity,
                    testTag = "clock_backdrop_blur_slider",
                )
                EditorSliderRow(
                    label = stringResource(R.string.type_clock_glass_opacity),
                    valueText = "${(type.clockGlassOpacity * 100f).roundToInt()}%",
                    value = type.clockGlassOpacity,
                    valueRange = 0.15f..0.95f,
                    onValueChange = onUpdateClockGlassOpacity,
                    testTag = "clock_glass_opacity_slider",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.type_clock_edge_light),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Switch(
                        checked = type.clockEdgeLightEnabled,
                        onCheckedChange = onToggleClockEdgeLight,
                        modifier = Modifier.testTag("clock_edge_light_switch"),
                    )
                }
                if (type.clockEdgeLightEnabled) {
                    EditorSliderRow(
                        label = stringResource(R.string.type_clock_edge_light_intensity),
                        valueText = "${(type.clockEdgeLightIntensity * 100f).roundToInt()}%",
                        value = type.clockEdgeLightIntensity,
                        valueRange = 0f..1f,
                        onValueChange = onUpdateClockEdgeLightIntensity,
                        testTag = "clock_edge_light_slider",
                    )
                }
            }
        }

        // Optional OnePlus Red accent (leading "1" hour digit only, 12h & 24h)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.50f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFEB0028)),
                )
                Column {
                    Text(
                        text = stringResource(R.string.type_oneplus_red),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.type_oneplus_red_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Switch(
                checked = type.onePlusRedEnabled,
                onCheckedChange = onToggleOnePlusRed,
                modifier = Modifier.testTag("oneplus_red_switch"),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesomeMotion,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Lock and Home each store an independent style, size, X, Y, spacing, and font axes. Switching screens morphs smoothly between both states.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EditorSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    testTag: String,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Medium,
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .testTag(testTag),
        )
    }
}
