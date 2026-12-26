package com.example.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix as ComposeColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.EffectsConfig
import com.example.model.ScreenTarget
import com.example.model.WallpaperEffectType
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import com.example.wallpaper.WallpaperBlurCache
import java.io.File
import java.util.Random
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Integrated ColorOS 17-inspired Effects panel combining:
 * - IMP-02: Strict per-screen independent effect & blur state with live other-screen summary.
 * - IMP-03: Clean, elevated dark-glass FluxClock styling.
 * - IMP-04: Visual horizontal effect selector with real thumbnail previews (single selection per screen)
 *           and animated intensity slider for the active effect.
 * - IMP-05: Real-time live wallpaper preview powered by the exact same renderer math and
 *           asynchronous [WallpaperBlurCache] (API 24+ compatible, low memory).
 */
@Composable
fun EffectsPanel(
    activeScreen: ScreenTarget,
    screenConfig: WallpaperScreenConfig,
    otherScreenEffects: EffectsConfig,
    onSelectEffect: (WallpaperEffectType) -> Unit,
    onUpdateEffectIntensity: (Float) -> Unit,
    onUpdateBlurRadius: (Float) -> Unit,
    onResetEffects: () -> Unit,
) {
    val context = LocalContext.current
    val effects = screenConfig.effects
    val resolved = effects.resolveRenderedEffects()
    val otherScreen = if (activeScreen == ScreenTarget.LOCK_SCREEN) {
        ScreenTarget.HOME_SCREEN
    } else {
        ScreenTarget.LOCK_SCREEN
    }
    val activeScreenName = stringResource(activeScreen.labelRes)
    val otherScreenShort = if (otherScreen == ScreenTarget.LOCK_SCREEN) "Lock" else "Home"
    val otherEffectLabel = stringResource(otherScreenEffects.activeEffect.labelRes)
    val otherBlurValue = otherScreenEffects.resolveRenderedEffects().blurRadius.roundToInt()

    // Single shared downsampled wallpaper bitmap for ALL real-effect thumbnail previews (low RAM).
    val sourceFilePath = if (screenConfig.preset == WallpaperPreset.CUSTOM) screenConfig.customImagePath else null
    val sourceDrawableRes = screenConfig.preset.drawableRes
    val thumbnailKey = remember(screenConfig.preset, sourceFilePath) {
        when {
            sourceDrawableRes != null -> "fxthumb:res:${screenConfig.preset.id}"
            !sourceFilePath.isNullOrBlank() -> {
                val lm = try { File(sourceFilePath).lastModified() } catch (_: Exception) { 0L }
                "fxthumb:file:$sourceFilePath:$lm"
            }
            else -> "fxthumb:solid"
        }
    }
    val baseThumbnail by produceState<Bitmap?>(initialValue = null, sourceDrawableRes, sourceFilePath) {
        value = if (sourceDrawableRes != null || !sourceFilePath.isNullOrBlank()) {
            decodeSampledThumbnail(
                context = context.applicationContext,
                drawableRes = sourceDrawableRes,
                filePath = sourceFilePath,
                maxDimPx = 144,
            )
        } else {
            null
        }
    }

    var blurRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val listener: () -> Unit = { blurRevision++ }
        WallpaperBlurCache.addListener(listener)
        onDispose { WallpaperBlurCache.removeListener(listener) }
    }

    // Real blurred preview bitmap computed asynchronously via WallpaperBlurCache (API 24+ compatible).
    val blurredThumbnail = remember(baseThumbnail, thumbnailKey, blurRevision) {
        baseThumbnail?.let { bmp ->
            WallpaperBlurCache.getOrRequestBlur(
                sourceKey = thumbnailKey,
                source = bmp,
                requestedRadius = 16,
                forClockGlass = false,
            )
        }
    }

    // Tiny cached monochrome grain shader for the Grain thumbnail (allocated once).
    val grainPaint = remember {
        val size = 48
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val rng = Random(17L)
        val pixels = IntArray(size * size)
        for (i in pixels.indices) {
            val l = 95 + rng.nextInt(145)
            val a = rng.nextInt(70)
            pixels[i] = AndroidColor.argb(a, l, l, l)
        }
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ColorOS 17-style active screen header + independent other-screen summary + Reset pill
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.9f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Text(
                            text = activeScreenName,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
                Text(
                    text = stringResource(
                        R.string.effects_other_screen_summary,
                        otherScreenShort,
                        otherEffectLabel,
                        otherBlurValue,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Surface(
                onClick = onResetEffects,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("reset_effects_button"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = stringResource(R.string.effect_reset),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.effect_reset),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }

        // IMP-04: Horizontal visual effects selector with real wallpaper preview tiles
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            WallpaperEffectType.entries.forEach { effect ->
                val isSelected = effects.activeEffect == effect
                val previewIntensity = if (isSelected && effect != WallpaperEffectType.NONE) {
                    effects.effectIntensity
                } else {
                    effect.defaultIntensity
                }
                EffectThumbnailCard(
                    effect = effect,
                    selected = isSelected,
                    previewIntensity = previewIntensity,
                    screenConfig = screenConfig,
                    baseBitmap = baseThumbnail,
                    blurredBitmap = blurredThumbnail,
                    grainPaint = grainPaint,
                    onClick = { onSelectEffect(effect) },
                )
            }
        }

        // Integrated intensity + independent per-screen blur controls card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.52f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            AnimatedVisibility(
                visible = effects.activeEffect != WallpaperEffectType.NONE,
                enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                exit = shrinkVertically(tween(160)) + fadeOut(tween(120)),
            ) {
                val activeLabel = stringResource(effects.activeEffect.labelRes)
                val valueText = if (effects.activeEffect == WallpaperEffectType.BLUR) {
                    "${resolved.blurRadius.roundToInt()}"
                } else {
                    "${(effects.effectIntensity * 100f).roundToInt()}%"
                }
                CompactEffectSliderRow(
                    label = "$activeLabel · ${stringResource(R.string.effect_intensity)}",
                    valueText = valueText,
                    value = effects.effectIntensity,
                    valueRange = 0f..1f,
                    onValueChange = onUpdateEffectIntensity,
                    testTag = "effect_intensity_slider",
                )
            }

            // Always allow independent per-screen Background Blur when another effect is active.
            AnimatedVisibility(
                visible = effects.activeEffect != WallpaperEffectType.BLUR,
                enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(140)) + fadeOut(tween(100)),
            ) {
                CompactEffectSliderRow(
                    label = stringResource(R.string.effect_blur),
                    valueText = "${resolved.blurRadius.roundToInt()}",
                    value = resolved.blurRadius,
                    valueRange = 0f..EffectsConfig.MAX_BLUR_RADIUS,
                    onValueChange = onUpdateBlurRadius,
                    testTag = "effect_blur_slider",
                )
            }
        }
    }
}

@Composable
private fun EffectThumbnailCard(
    effect: WallpaperEffectType,
    selected: Boolean,
    previewIntensity: Float,
    screenConfig: WallpaperScreenConfig,
    baseBitmap: Bitmap?,
    blurredBitmap: Bitmap?,
    grainPaint: Paint,
    onClick: () -> Unit,
) {
    val label = stringResource(effect.labelRes)
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        animationSpec = spring(stiffness = 500f),
        label = "effectBorderColor",
    )
    val tileScale by animateFloatAsState(
        targetValue = if (selected) 1.03f else 1.0f,
        animationSpec = spring(stiffness = 520f),
        label = "effectTileScale",
    )

    val resolvedPreview = remember(effect, previewIntensity) {
        EffectsConfig().withEffectIntensity(effect, previewIntensity).resolveRenderedEffects()
    }
    val colorFilter = remember(effect, resolvedPreview) {
        when (effect) {
            WallpaperEffectType.BRIGHTNESS,
            WallpaperEffectType.CONTRAST,
            -> {
                val c = resolvedPreview.contrast.coerceIn(0.4f, 2.0f)
                val b = resolvedPreview.brightness.coerceIn(0.25f, 1.8f)
                val scale = c * b
                val translate = 128f * (1f - c)
                ColorFilter.colorMatrix(
                    ComposeColorMatrix(
                        floatArrayOf(
                            scale, 0f, 0f, 0f, translate,
                            0f, scale, 0f, 0f, translate,
                            0f, 0f, scale, 0f, translate,
                            0f, 0f, 0f, 1f, 0f,
                        ),
                    ),
                )
            }
            else -> null
        }
    }

    val shape = RoundedCornerShape(16.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(66.dp)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                contentDescription = label
            }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .testTag("effect_card_${effect.id}"),
    ) {
        Box(
            modifier = Modifier
                .size(width = 62.dp, height = 74.dp)
                .scale(tileScale)
                .clip(shape)
                .border(
                    width = if (selected) 2.dp else 1.dp,
                    color = borderColor,
                    shape = shape,
                ),
        ) {
            val bitmapToShow = if (effect == WallpaperEffectType.BLUR && blurredBitmap != null) {
                blurredBitmap
            } else {
                baseBitmap
            }

            if (bitmapToShow != null && !bitmapToShow.isRecycled) {
                Image(
                    bitmap = bitmapToShow.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    colorFilter = colorFilter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // Studio gradient fallback with real brightness/contrast transform applied.
                val baseColor = applyPreviewColorTransform(
                    Color(screenConfig.solidBaseColor),
                    resolvedPreview.brightness,
                    resolvedPreview.contrast,
                )
                val secColor = applyPreviewColorTransform(
                    Color(screenConfig.solidSecondaryColor),
                    resolvedPreview.brightness,
                    resolvedPreview.contrast,
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(baseColor, secColor))),
                )
            }

            // Real vignette overlay matching WallpaperRenderer radial gradient
            if (effect == WallpaperEffectType.VIGNETTE) {
                val vigAlpha = (resolvedPreview.vignette.coerceIn(0f, 0.85f) * 0.92f)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = vigAlpha)),
                            center = Offset(size.width * 0.5f, size.height * 0.45f),
                            radius = max(size.width, size.height) * 0.72f,
                        ),
                    )
                }
            }

            // Real monochrome film grain overlay matching WallpaperRenderer
            if (effect == WallpaperEffectType.GRAIN) {
                val alphaInt = (resolvedPreview.filmGrain.coerceIn(0f, 0.4f) * 240f).roundToInt().coerceIn(0, 255)
                Canvas(modifier = Modifier.fillMaxSize()) {
                    grainPaint.alpha = alphaInt
                    drawIntoCanvas { canvas ->
                        canvas.nativeCanvas.drawRect(0f, 0f, size.width, size.height, grainPaint)
                    }
                }
            }

            // Subtle mini clock glyph hint to evoke ColorOS 17 lock-screen cards
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .size(width = 24.dp, height = 3.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.72f)),
            )

            // Active selection check badge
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

        Spacer(modifier = Modifier.height(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CompactEffectSliderRow(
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
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.SemiBold,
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
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .testTag(testTag),
        )
    }
}

private fun applyPreviewColorTransform(color: Color, brightness: Float, contrast: Float): Color {
    val scale = brightness * contrast
    val translate = 0.5f * (1f - contrast)
    return Color(
        red = (color.red * scale + translate).coerceIn(0f, 1f),
        green = (color.green * scale + translate).coerceIn(0f, 1f),
        blue = (color.blue * scale + translate).coerceIn(0f, 1f),
        alpha = 1f,
    )
}
