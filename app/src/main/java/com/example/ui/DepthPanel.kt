package com.example.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.depth.DepthModelSpec
import com.example.model.DepthConfig
import com.example.model.WallpaperPreset
import java.util.Locale
import kotlin.math.roundToInt

data class DepthUiState(
    val selectedModel: DepthModelSpec,
    val isModelDownloaded: Boolean = false,
    val downloadedModelSizeMb: Float = 0f,
    val isDownloadingModel: Boolean = false,
    val downloadFraction: Float = -1f,
    val downloadedBytes: Long = 0L,
    val totalDownloadBytes: Long = -1L,
    val isGeneratingDepth: Boolean = false,
    val generationStage: String = "",
    val hasDepthMapForActiveScreen: Boolean = false,
    val depthPreviewThumbnail: Bitmap? = null,
    val showDepthMapPreview: Boolean = false,
    val depthRevision: Int = 0,
    val lastError: String? = null,
)

@Composable
fun DepthPanel(
    preset: WallpaperPreset,
    depthConfig: DepthConfig,
    depthUiState: DepthUiState,
    isLockScreen: Boolean = true,
    onDownloadModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onDeleteModel: () -> Unit,
    onGenerateDepthMap: () -> Unit,
    onRemoveDepthMap: () -> Unit,
    onTogglePreviewMap: (Boolean) -> Unit,
    onUpdateDepthConfig: ((DepthConfig) -> DepthConfig) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!isLockScreen) {
            Text(
                text = stringResource(R.string.depth_lock_screen_only_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@Column
        }

        // 1. On-device AI Model card (optional download, stored locally for offline use)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.62f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = if (depthUiState.isModelDownloaded) {
                            Icons.Rounded.CheckCircle
                        } else {
                            Icons.Rounded.Layers
                        },
                        contentDescription = null,
                        tint = if (depthUiState.isModelDownloaded) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = depthUiState.selectedModel.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val statusText = when {
                            depthUiState.isDownloadingModel -> {
                                val dlMb = depthUiState.downloadedBytes / (1024f * 1024f)
                                if (depthUiState.totalDownloadBytes > 0L) {
                                    val totMb = depthUiState.totalDownloadBytes / (1024f * 1024f)
                                    String.format(Locale.US, "Downloading %.1f / %.1f MB…", dlMb, totMb)
                                } else {
                                    String.format(Locale.US, "Downloading %.1f MB…", dlMb)
                                }
                            }
                            depthUiState.isModelDownloaded -> {
                                String.format(
                                    Locale.US,
                                    "%s (%.1f MB)",
                                    stringResource(R.string.depth_model_ready),
                                    depthUiState.downloadedModelSizeMb,
                                )
                            }
                            else -> depthUiState.selectedModel.description
                        }
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                when {
                    depthUiState.isDownloadingModel -> {
                        IconButton(
                            onClick = onCancelDownload,
                            modifier = Modifier.testTag("cancel_depth_download_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.depth_cancel_download),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    depthUiState.isModelDownloaded -> {
                        IconButton(
                            onClick = onDeleteModel,
                            modifier = Modifier.testTag("delete_depth_model_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = stringResource(R.string.depth_delete_model),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        FilledTonalButton(
                            onClick = onDownloadModel,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("download_depth_model_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Download", maxLines = 1)
                        }
                    }
                }
            }

            if (depthUiState.isDownloadingModel) {
                if (depthUiState.downloadFraction >= 0f) {
                    LinearProgressIndicator(
                        progress = { depthUiState.downloadFraction },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    )
                }
            }
        }

        if (!depthUiState.lastError.isNullOrBlank()) {
            Text(
                text = depthUiState.lastError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }

        // 2. Generate / Regenerate + preview thumbnail
        if (preset == WallpaperPreset.SOLID) {
            Text(
                text = stringResource(R.string.depth_solid_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val thumb = depthUiState.depthPreviewThumbnail
                if (thumb != null && depthUiState.hasDepthMapForActiveScreen) {
                    Image(
                        bitmap = thumb.asImageBitmap(),
                        contentDescription = stringResource(R.string.depth_preview_map),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(42.dp)
                            .height(64.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Button(
                        onClick = if (depthUiState.isModelDownloaded) onGenerateDepthMap else onDownloadModel,
                        enabled = !depthUiState.isGeneratingDepth && !depthUiState.isDownloadingModel,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("generate_depth_map_button"),
                    ) {
                        if (depthUiState.isGeneratingDepth) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = depthUiState.generationStage.ifBlank { "Generating…" },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Icon(
                                imageVector = if (depthUiState.isModelDownloaded) {
                                    Icons.Rounded.AutoFixHigh
                                } else {
                                    Icons.Rounded.Download
                                },
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = when {
                                    !depthUiState.isModelDownloaded -> stringResource(R.string.depth_download_model)
                                    depthUiState.hasDepthMapForActiveScreen -> stringResource(R.string.depth_regenerate)
                                    else -> stringResource(R.string.depth_generate)
                                },
                                maxLines = 1,
                            )
                        }
                    }

                    if (depthUiState.hasDepthMapForActiveScreen) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            FilterChip(
                                selected = depthUiState.showDepthMapPreview,
                                onClick = { onTogglePreviewMap(!depthUiState.showDepthMapPreview) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Rounded.Visibility,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                },
                                label = { Text(stringResource(R.string.depth_preview_map)) },
                                modifier = Modifier.testTag("preview_depth_map_chip"),
                            )
                            TextButton(
                                onClick = onRemoveDepthMap,
                                modifier = Modifier.testTag("remove_depth_map_button"),
                            ) {
                                Text("Remove", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // 3. Real Depth Controls (only meaningful once a real depth map exists)
        if (depthUiState.hasDepthMapForActiveScreen) {
            DepthSwitchRow(
                label = stringResource(R.string.depth_enable_effect),
                checked = depthConfig.enabled,
                onCheckedChange = { enabled -> onUpdateDepthConfig { it.copy(enabled = enabled) } },
                testTag = "depth_enabled_switch",
            )
            if (depthConfig.enabled) {
                DepthSwitchRow(
                    label = stringResource(R.string.depth_clock_overlap),
                    checked = depthConfig.clockOverlapEnabled,
                    onCheckedChange = { overlap ->
                        onUpdateDepthConfig { it.copy(clockOverlapEnabled = overlap) }
                    },
                    testTag = "depth_clock_overlap_switch",
                )
                DepthSliderRow(
                    label = stringResource(R.string.depth_threshold),
                    valueText = "${(depthConfig.foregroundThreshold * 100f).roundToInt()}%",
                    value = depthConfig.foregroundThreshold,
                    valueRange = 0.15f..0.85f,
                    onValueChange = { v -> onUpdateDepthConfig { it.copy(foregroundThreshold = v) } },
                    testTag = "depth_threshold_slider",
                )
                DepthSliderRow(
                    label = stringResource(R.string.depth_edge_softness),
                    valueText = "${(depthConfig.edgeSoftness * 100f).roundToInt()}%",
                    value = depthConfig.edgeSoftness,
                    valueRange = 0.02f..0.24f,
                    onValueChange = { v -> onUpdateDepthConfig { it.copy(edgeSoftness = v) } },
                    testTag = "depth_softness_slider",
                )
                DepthSliderRow(
                    label = stringResource(R.string.depth_background_blur),
                    valueText = "${depthConfig.depthBlurAmount.roundToInt()}",
                    value = depthConfig.depthBlurAmount,
                    valueRange = 0f..28f,
                    onValueChange = { v -> onUpdateDepthConfig { it.copy(depthBlurAmount = v) } },
                    testTag = "depth_blur_slider",
                )
                DepthSwitchRow(
                    label = stringResource(R.string.depth_parallax),
                    checked = depthConfig.parallaxEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateDepthConfig { it.copy(parallaxEnabled = enabled) }
                    },
                    testTag = "depth_parallax_switch",
                )
                if (depthConfig.parallaxEnabled) {
                    DepthSliderRow(
                        label = stringResource(R.string.depth_parallax_strength),
                        valueText = "${(depthConfig.parallaxStrength * 100f).roundToInt()}%",
                        value = depthConfig.parallaxStrength,
                        valueRange = 0f..1.0f,
                        onValueChange = { v -> onUpdateDepthConfig { it.copy(parallaxStrength = v) } },
                        testTag = "depth_parallax_strength_slider",
                    )
                }
            }
        } else if (preset != WallpaperPreset.SOLID) {
            Text(
                text = stringResource(R.string.depth_no_map_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DepthSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun DepthSliderRow(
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
