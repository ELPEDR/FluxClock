package com.example.depth

import android.graphics.Bitmap
import java.io.File

/**
 * Specification for a downloadable on-device monocular depth estimation model.
 * Adding another model later only requires appending a spec here and registering
 * an estimator implementation in [DepthEstimatorFactory].
 */
data class DepthModelSpec(
    val id: String,
    val displayName: String,
    val description: String,
    val downloadUrl: String,
    val fileName: String,
    val approximateSizeMb: Int,
    val expectedMinBytes: Long,
    val maxBytes: Long,
    val inputTensorName: String,
    val outputTensorName: String,
    val targetLongEdge: Int = 518,
    val patchMultiple: Int = 14,
    val mean: FloatArray = floatArrayOf(0.485f, 0.456f, 0.406f),
    val std: FloatArray = floatArrayOf(0.229f, 0.224f, 0.225f),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DepthModelSpec) return false
        return id == other.id
    }

    override fun hashCode(): Int = id.hashCode()
}

val DepthAnythingV2SmallSpec = DepthModelSpec(
    id = "depth_anything_v2_small_q",
    displayName = "Depth Anything V2 Small",
    description = "Quantized ONNX (~27 MB) · Fast on-device monocular depth",
    downloadUrl = "https://huggingface.co/onnx-community/depth-anything-v2-small/resolve/main/onnx/model_quantized.onnx",
    fileName = "depth_anything_v2_small_quantized.onnx",
    approximateSizeMb = 27,
    expectedMinBytes = 15_000_000L,
    maxBytes = 120_000_000L,
    inputTensorName = "pixel_values",
    outputTensorName = "predicted_depth",
    targetLongEdge = 518,
    patchMultiple = 14,
)

val AvailableDepthModels: List<DepthModelSpec> = listOf(
    DepthAnythingV2SmallSpec,
)

fun findDepthModelSpec(id: String?): DepthModelSpec =
    AvailableDepthModels.firstOrNull { it.id == id } ?: DepthAnythingV2SmallSpec

/**
 * Modular interface for on-device depth estimators so alternative runtimes
 * or model architectures can be plugged in without changing UI or renderer code.
 */
interface DepthEstimator {
    val spec: DepthModelSpec

    /**
     * Generates a grayscale depth map bitmap from [sourceBitmap] using [modelFile].
     * Convention: brighter pixels (255) are closer foreground, darker pixels (0) are farther background.
     */
    suspend fun estimateDepth(
        sourceBitmap: Bitmap,
        modelFile: File,
        onStageChanged: (String) -> Unit = {},
    ): Bitmap
}

object DepthEstimatorFactory {
    fun create(spec: DepthModelSpec): DepthEstimator = OnnxDepthEstimator(spec)
}
