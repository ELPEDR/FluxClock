package com.example.depth

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * On-device ONNX Runtime implementation for monocular depth models such as
 * Depth Anything V2 Small (quantized or full precision).
 *
 * Runs once on demand off the UI thread and closes the ONNX session immediately
 * afterwards so the live wallpaper consumes zero AI runtime memory.
 */
class OnnxDepthEstimator(
    override val spec: DepthModelSpec,
) : DepthEstimator {

    override suspend fun estimateDepth(
        sourceBitmap: Bitmap,
        modelFile: File,
        onStageChanged: (String) -> Unit,
    ): Bitmap = withContext(Dispatchers.Default) {
        if (!modelFile.exists() || modelFile.length() < spec.expectedMinBytes) {
            throw IllegalStateException("Depth model is missing or incomplete")
        }

        onStageChanged("Loading ONNX Runtime model…")
        val env = OrtEnvironment.getEnvironment()
        val sessionOptions = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
            setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(2, 4))
        }

        var session: OrtSession? = null
        var inputTensor: OnnxTensor? = null
        var resizedBitmap: Bitmap? = null
        var result: OrtSession.Result? = null

        try {
            session = env.createSession(modelFile.absolutePath, sessionOptions)

            val inputName = if (session.inputNames.contains(spec.inputTensorName)) {
                spec.inputTensorName
            } else {
                session.inputNames.firstOrNull()
                    ?: throw IllegalStateException("ONNX model exposes no input tensors")
            }

            val outputName = if (session.outputNames.contains(spec.outputTensorName)) {
                spec.outputTensorName
            } else {
                session.outputNames.firstOrNull()
                    ?: throw IllegalStateException("ONNX model exposes no output tensors")
            }

            val (targetW, targetH) = resolveTargetDimensions(
                sourceW = sourceBitmap.width,
                sourceH = sourceBitmap.height,
                inputInfo = session.inputInfo[inputName]?.info as? TensorInfo,
            )

            onStageChanged("Preparing image (${targetW}×${targetH})…")
            resizedBitmap = if (sourceBitmap.width == targetW && sourceBitmap.height == targetH) {
                sourceBitmap
            } else {
                Bitmap.createScaledBitmap(sourceBitmap, targetW, targetH, true)
            }

            val chwBuffer = preprocessToNchw(resizedBitmap, targetW, targetH, spec.mean, spec.std)
            inputTensor = OnnxTensor.createTensor(
                env,
                chwBuffer,
                longArrayOf(1L, 3L, targetH.toLong(), targetW.toLong()),
            )

            onStageChanged("Estimating scene depth…")
            result = session.run(mapOf(inputName to inputTensor))
            val outputValue = result.get(outputName).orElse(null)
                ?: result[0]
            val depthTensor = outputValue as? OnnxTensor
                ?: throw IllegalStateException("Unexpected depth output tensor type")

            val (outW, outH, rawValues) = extractDepthFloats(depthTensor)

            onStageChanged("Building grayscale depth map…")
            normalizeToGrayscaleBitmap(rawValues, outW, outH)
        } finally {
            try {
                result?.close()
            } catch (_: Exception) {
            }
            try {
                inputTensor?.close()
            } catch (_: Exception) {
            }
            try {
                if (resizedBitmap != null && resizedBitmap !== sourceBitmap && !resizedBitmap.isRecycled) {
                    resizedBitmap.recycle()
                }
            } catch (_: Exception) {
            }
            try {
                session?.close()
            } catch (_: Exception) {
            }
            try {
                sessionOptions.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveTargetDimensions(
        sourceW: Int,
        sourceH: Int,
        inputInfo: TensorInfo?,
    ): Pair<Int, Int> {
        val shape = inputInfo?.shape
        if (shape != null && shape.size == 4) {
            val fixedH = shape[2]
            val fixedW = shape[3]
            if (fixedH > 0L && fixedW > 0L) {
                return fixedW.toInt() to fixedH.toInt()
            }
        }

        val mult = spec.patchMultiple.coerceAtLeast(1)
        val longEdge = spec.targetLongEdge.coerceAtLeast(mult * 16)
        val safeW = sourceW.coerceAtLeast(1)
        val safeH = sourceH.coerceAtLeast(1)
        val aspect = safeW.toFloat() / safeH.toFloat()

        val (rawW, rawH) = if (safeH >= safeW) {
            val h = longEdge.toFloat()
            val w = h * aspect
            w to h
        } else {
            val w = longEdge.toFloat()
            val h = w / aspect
            w to h
        }

        val alignedW = (max(mult * 16, (rawW / mult).roundToInt() * mult))
        val alignedH = (max(mult * 16, (rawH / mult).roundToInt() * mult))
        return alignedW to alignedH
    }

    private fun preprocessToNchw(
        bitmap: Bitmap,
        width: Int,
        height: Int,
        mean: FloatArray,
        std: FloatArray,
    ): FloatBuffer {
        val pixelCount = width * height
        val argb = IntArray(pixelCount)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)

        val buffer = FloatBuffer.allocate(3 * pixelCount)
        val arr = buffer.array()
        val gOffset = pixelCount
        val bOffset = pixelCount * 2
        val inv255 = 1f / 255f

        val mR = mean[0]
        val mG = mean[1]
        val mB = mean[2]
        val sR = std[0]
        val sG = std[1]
        val sB = std[2]

        for (i in 0 until pixelCount) {
            val px = argb[i]
            val r = ((px shr 16) and 0xFF) * inv255
            val g = ((px shr 8) and 0xFF) * inv255
            val b = (px and 0xFF) * inv255
            arr[i] = (r - mR) / sR
            arr[gOffset + i] = (g - mG) / sG
            arr[bOffset + i] = (b - mB) / sB
        }
        buffer.rewind()
        return buffer
    }

    private fun extractDepthFloats(tensor: OnnxTensor): Triple<Int, Int, FloatArray> {
        val shape = tensor.info.shape
        val floatBuf = tensor.floatBuffer
            ?: throw IllegalStateException("Depth output tensor does not contain float data")
        val remaining = floatBuf.remaining()
        val flat = FloatArray(remaining)
        floatBuf.get(flat)

        val (outH, outW) = when (shape.size) {
            2 -> shape[0].toInt() to shape[1].toInt()
            3 -> shape[1].toInt() to shape[2].toInt()
            4 -> shape[2].toInt() to shape[3].toInt()
            else -> throw IllegalStateException("Unsupported depth output shape: ${shape.contentToString()}")
        }
        if (outW <= 0 || outH <= 0 || flat.size < outW * outH) {
            throw IllegalStateException("Invalid depth output dimensions: ${outW}x${outH}")
        }
        return Triple(outW, outH, flat)
    }

    /**
     * Converts raw relative inverse depth floats into a smooth grayscale ARGB_8888 bitmap.
     * Uses p1..p99 percentile clamping so single outlier pixels never crush dynamic range.
     */
    private fun normalizeToGrayscaleBitmap(raw: FloatArray, width: Int, height: Int): Bitmap {
        val count = width * height
        // Subsample up to ~4096 pixels for fast percentile estimation
        val step = max(1, count / 4096)
        val sampleSize = (count + step - 1) / step
        val samples = FloatArray(sampleSize)
        var si = 0
        var i = 0
        while (i < count && si < sampleSize) {
            val v = raw[i]
            samples[si++] = if (v.isFinite()) v else 0f
            i += step
        }
        val sorted = samples.copyOf(si)
        sorted.sort()
        val low = if (sorted.isNotEmpty()) sorted[(sorted.size * 0.01f).toInt().coerceIn(0, sorted.lastIndex)] else 0f
        val high = if (sorted.isNotEmpty()) sorted[(sorted.size * 0.99f).toInt().coerceIn(0, sorted.lastIndex)] else 1f
        val range = (high - low).takeIf { it > 1e-6f } ?: 1f

        val pixels = IntArray(count)
        for (p in 0 until count) {
            val v = if (raw[p].isFinite()) raw[p] else low
            val norm = ((v - low) / range).coerceIn(0f, 1f)
            val gray = (norm * 255f).roundToInt().coerceIn(0, 255)
            pixels[p] = Color.argb(255, gray, gray, gray)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}
