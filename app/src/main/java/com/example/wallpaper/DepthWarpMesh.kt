package com.example.wallpaper

import android.graphics.Bitmap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Single-surface depth-displacement mesh for natural ColorOS 17-style 3D tilt deformation.
 *
 * Instead of translating a rigid foreground cutout copy separately over the background
 * (which produces a double-image/ghosting artifact), both the backdrop and any optional
 * clock-occluding foreground mask share the exact same continuous warped vertex grid.
 * Distant pixels subtly recede while closer pixels stretch organically forward as one
 * cohesive photograph.
 */
class DepthWarpMesh {
    private val rawDepth = FloatArray(VERTEX_COUNT)
    private val smoothDepth = FloatArray(VERTEX_COUNT)
    private val scratchDepth = FloatArray(VERTEX_COUNT)
    val vertices = FloatArray(VERTEX_COUNT * 2)
    private var hasDepth = false

    fun clear() {
        hasDepth = false
    }

    fun isReady(): Boolean = hasDepth

    /**
     * Samples [depthMap] (bright = near, dark = far) onto the vertex grid and applies
     * two gentle box-blur passes so tilt deformation stays smooth and elastic.
     */
    fun loadFromDepthMap(depthMap: Bitmap) {
        if (depthMap.isRecycled || depthMap.width <= 0 || depthMap.height <= 0) {
            hasDepth = false
            return
        }
        val w = depthMap.width
        val h = depthMap.height
        val gridW = MESH_COLS + 1
        val gridH = MESH_ROWS + 1

        // Downsample depth map once onto the exact vertex grid using bilinear filtering.
        val sampled = Bitmap.createScaledBitmap(depthMap, gridW, gridH, true)
        val pixels = IntArray(VERTEX_COUNT)
        sampled.getPixels(pixels, 0, gridW, 0, 0, gridW, gridH)
        if (sampled !== depthMap) sampled.recycle()

        for (i in 0 until VERTEX_COUNT) {
            rawDepth[i] = (pixels[i] and 0xFF) / 255f
        }
        smoothGrid(rawDepth, smoothDepth, scratchDepth, gridW, gridH, passes = 2)
        hasDepth = true
    }

    /**
     * Computes destination vertex coordinates for [Canvas.drawBitmapMesh] covering
     * `[0..dstWidth, 0..dstHeight]` without exposing edges during tilt.
     *
     * Pass [marginPx] scaled by `depthFadeAlpha` so transitioning between warped mesh
     * rendering and flat [WallpaperRenderer] center-crop is 100% continuous with zero zoom jump.
     */
    fun updateVertices(
        dstWidth: Float,
        dstHeight: Float,
        srcWidth: Float,
        srcHeight: Float,
        baseUserScale: Float,
        tiltX: Float,
        tiltY: Float,
        maxWarpPx: Float,
        marginPx: Float = maxWarpPx * 1.38f + 2f,
    ): FloatArray {
        val finalScale = computeFinalScale(
            dstWidth = dstWidth,
            dstHeight = dstHeight,
            srcWidth = srcWidth,
            srcHeight = srcHeight,
            baseUserScale = baseUserScale,
            marginPx = marginPx,
        )

        val drawnW = srcWidth * finalScale
        val drawnH = srcHeight * finalScale
        val baseDx = (dstWidth - drawnW) * 0.5f
        val baseDy = (dstHeight - drawnH) * 0.5f
        val centerX = dstWidth * 0.5f
        val centerY = dstHeight * 0.5f
        val tiltMag = hypot(tiltX, tiltY).coerceIn(0f, 1f)

        var idx = 0
        var vIdx = 0
        for (r in 0..MESH_ROWS) {
            val v = r.toFloat() / MESH_ROWS
            val baseY = baseDy + v * drawnH
            for (c in 0..MESH_COLS) {
                val u = c.toFloat() / MESH_COLS
                val baseX = baseDx + u * drawnW
                val d = if (hasDepth) smoothDepth[idx] else 0f

                // Anchor near midground (0.36): far sky leans slightly opposite, close foreground
                // leans forward while intermediate triangles stretch smoothly with zero tearing.
                val depthFactor = d - DEPTH_PIVOT
                val persp = 1f + d * PERSPECTIVE_STRETCH * tiltMag
                val px = centerX + (baseX - centerX) * persp + tiltX * maxWarpPx * depthFactor
                val py = centerY + (baseY - centerY) * persp + tiltY * maxWarpPx * depthFactor

                vertices[vIdx++] = px
                vertices[vIdx++] = py
                idx++
            }
        }
        return vertices
    }

    /**
     * Exposed for deterministic JVM verification of vertex continuity and depth weighting.
     */
    internal fun setDepthGridForTest(values: FloatArray) {
        require(values.size == VERTEX_COUNT)
        System.arraycopy(values, 0, smoothDepth, 0, VERTEX_COUNT)
        hasDepth = true
    }

    internal fun getSmoothedDepth(col: Int, row: Int): Float =
        smoothDepth[row * (MESH_COLS + 1) + col]

    companion object {
        const val MESH_COLS = 20
        const val MESH_ROWS = 32
        const val VERTEX_COUNT = (MESH_COLS + 1) * (MESH_ROWS + 1)
        const val DEPTH_PIVOT = 0.36f
        const val MARGIN_FACTOR = 1.38f
        private const val PERSPECTIVE_STRETCH = 0.018f

        internal fun computeFinalScale(
            dstWidth: Float,
            dstHeight: Float,
            srcWidth: Float,
            srcHeight: Float,
            baseUserScale: Float,
            marginPx: Float,
        ): Float {
            val baseCropScale = max(dstWidth / srcWidth, dstHeight / srcHeight)
            val scaledBase = baseCropScale * baseUserScale.coerceIn(1.0f, 1.55f)
            if (marginPx <= 0.01f) return scaledBase
            val minScaleX = (dstWidth + marginPx * 2f) / srcWidth
            val minScaleY = (dstHeight + marginPx * 2f) / srcHeight
            return max(scaledBase, max(minScaleX, minScaleY))
        }

        internal fun computeWarpOverscaleMultiplier(
            dstWidth: Float,
            dstHeight: Float,
            srcWidth: Float,
            srcHeight: Float,
            baseUserScale: Float,
            marginPx: Float,
        ): Float {
            val baseCropScale = max(dstWidth / srcWidth, dstHeight / srcHeight)
            if (baseCropScale <= 0f) return baseUserScale
            val finalScale = computeFinalScale(dstWidth, dstHeight, srcWidth, srcHeight, baseUserScale, marginPx)
            return finalScale / baseCropScale
        }

        internal fun smoothGrid(
            src: FloatArray,
            dst: FloatArray,
            scratch: FloatArray,
            width: Int,
            height: Int,
            passes: Int,
        ) {
            System.arraycopy(src, 0, dst, 0, src.size)
            repeat(passes) {
                System.arraycopy(dst, 0, scratch, 0, dst.size)
                for (y in 0 until height) {
                    val y0 = (y - 1).coerceAtLeast(0)
                    val y1 = (y + 1).coerceAtMost(height - 1)
                    for (x in 0 until width) {
                        val x0 = (x - 1).coerceAtLeast(0)
                        val x1 = (x + 1).coerceAtMost(width - 1)
                        var sum = 0f
                        var count = 0
                        for (ny in y0..y1) {
                            val rowOff = ny * width
                            for (nx in x0..x1) {
                                // Emphasize center slightly (tent-like smoothing)
                                val weight = if (nx == x && ny == y) 2f else 1f
                                sum += scratch[rowOff + nx] * weight
                                count += if (nx == x && ny == y) 2 else 1
                            }
                        }
                        dst[y * width + x] = sum / count
                    }
                }
            }
        }
    }
}
