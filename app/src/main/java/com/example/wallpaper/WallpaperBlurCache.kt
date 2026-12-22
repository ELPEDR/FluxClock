package com.example.wallpaper

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Process-wide asynchronous blur cache shared between the in-app editor preview
 * and [DynamicClockWallpaperService].
 *
 * Performance guarantees:
 * - Zero CPU blur execution on the UI or wallpaper rendering thread.
 * - Quantizes continuous slider radii into perceptual buckets so dragging never
 *   spawns redundant full recalculations.
 * - Debounces rapid slider updates (coalescing to the latest requested level) and
 *   runs immediately on cold start so the initial frame fills in right away.
 * - Returns the exact cached bitmap when ready, or the nearest already-cached
 *   blur level while a new level computes in the background.
 * - Reuses scratch IntArrays on the dedicated single-threaded worker to eliminate
 *   repeated heap allocations and GC pressure.
 * - Never recycles a bitmap that the rendering thread might currently be drawing.
 */
object WallpaperBlurCache {

    private const val TAG = "WallpaperBlurCache"
    private const val MAX_CACHE_ENTRIES = 14
    private const val SLIDER_DEBOUNCE_MS = 55L

    private val quantizedBuckets = intArrayOf(0, 2, 4, 6, 8, 10, 12, 14, 17, 20, 24, 28)

    private val cacheLock = Any()
    private val lruCache = object : LinkedHashMap<String, Bitmap>(MAX_CACHE_ENTRIES + 4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    private data class SlotRequest(
        val key: String,
        val radius: Int,
        val generation: Int,
    )

    private val requestLock = Any()
    private val pendingBySlot = HashMap<String, SlotRequest>()
    private val pendingRunnables = HashMap<String, Runnable>()
    private val generationCounter = AtomicInteger(0)

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val blurExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            } catch (_: Exception) {
                // Ignore if restricted
            }
            runnable.run()
        }, "FluxClockBlurWorker").apply { isDaemon = true }
    }

    // Worker-only reusable scratch buffers (accessed strictly on blurExecutor)
    private var workerPix = IntArray(0)
    private var workerTmp = IntArray(0)

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun quantizeRadius(radius: Int): Int {
        val clamped = radius.coerceIn(0, 28)
        if (clamped == 0) return 0
        var best = quantizedBuckets[1]
        var bestDist = abs(clamped - best)
        for (i in 2 until quantizedBuckets.size) {
            val candidate = quantizedBuckets[i]
            val dist = abs(clamped - candidate)
            if (dist < bestDist) {
                best = candidate
                bestDist = dist
            }
        }
        return best
    }

    /**
     * Non-blocking O(1) lookup safe to call directly inside `drawFrame()`.
     * Returns the exact quantized blurred bitmap if cached; otherwise returns the
     * nearest already-cached blur level (or [source] on cold start) while queueing
     * a debounced background blur job.
     */
    fun getOrRequestBlur(
        sourceKey: String,
        source: Bitmap,
        requestedRadius: Int,
        forClockGlass: Boolean,
    ): Bitmap {
        val targetRadius = quantizeRadius(requestedRadius)
        if (targetRadius == 0 || source.isRecycled) return source

        val kind = if (forClockGlass) "cg" else "bg"
        val exactKey = "$sourceKey|$kind|$targetRadius"

        val nearest: Bitmap?
        val hasAnyCachedForSlot: Boolean
        synchronized(cacheLock) {
            val hit = lruCache[exactKey]
            if (hit != null && !hit.isRecycled) {
                return hit
            }
            val prefix = "$sourceKey|$kind|"
            var bestBmp: Bitmap? = null
            var bestDist = Int.MAX_VALUE
            var anyFound = false
            for ((k, bmp) in lruCache) {
                if (k.startsWith(prefix) && !bmp.isRecycled) {
                    anyFound = true
                    val r = k.substringAfterLast('|').toIntOrNull() ?: continue
                    val dist = abs(r - targetRadius)
                    if (dist < bestDist) {
                        bestDist = dist
                        bestBmp = bmp
                    }
                }
            }
            nearest = bestBmp
            hasAnyCachedForSlot = anyFound
        }

        scheduleAsyncBlur(
            slotKey = "$sourceKey|$kind",
            exactKey = exactKey,
            source = source,
            targetRadius = targetRadius,
            forClockGlass = forClockGlass,
            debounceMs = if (hasAnyCachedForSlot) SLIDER_DEBOUNCE_MS else 0L,
        )

        return nearest ?: source
    }

    private fun scheduleAsyncBlur(
        slotKey: String,
        exactKey: String,
        source: Bitmap,
        targetRadius: Int,
        forClockGlass: Boolean,
        debounceMs: Long,
    ) {
        val gen: Int
        val oldRunnable: Runnable?
        val runnable: Runnable
        synchronized(requestLock) {
            val existing = pendingBySlot[slotKey]
            // Already queued/running this exact quantized level
            if (existing != null && existing.key == exactKey) return

            gen = generationCounter.incrementAndGet()
            pendingBySlot[slotKey] = SlotRequest(exactKey, targetRadius, gen)
            oldRunnable = pendingRunnables.remove(slotKey)

            runnable = Runnable {
                synchronized(requestLock) {
                    pendingRunnables.remove(slotKey)
                    val latest = pendingBySlot[slotKey]
                    if (latest == null || latest.generation != gen) return@Runnable
                }
                blurExecutor.execute {
                    executeBlurJob(slotKey, exactKey, gen, source, targetRadius, forClockGlass)
                }
            }
            pendingRunnables[slotKey] = runnable
        }

        if (oldRunnable != null) {
            mainHandler.removeCallbacks(oldRunnable)
        }
        if (debounceMs <= 0L) {
            blurExecutor.execute {
                executeBlurJob(slotKey, exactKey, gen, source, targetRadius, forClockGlass)
            }
        } else {
            mainHandler.postDelayed(runnable, debounceMs)
        }
    }

    private fun executeBlurJob(
        slotKey: String,
        exactKey: String,
        gen: Int,
        source: Bitmap,
        targetRadius: Int,
        forClockGlass: Boolean,
    ) {
        // Bail early if superseded by a newer slider value
        synchronized(requestLock) {
            val latest = pendingBySlot[slotKey]
            if (latest == null || latest.generation != gen) return
        }
        synchronized(cacheLock) {
            if (lruCache[exactKey]?.isRecycled == false) {
                synchronized(requestLock) {
                    if (pendingBySlot[slotKey]?.generation == gen) pendingBySlot.remove(slotKey)
                }
                return
            }
        }

        if (source.isRecycled || source.width <= 0 || source.height <= 0) {
            synchronized(requestLock) {
                if (pendingBySlot[slotKey]?.generation == gen) pendingBySlot.remove(slotKey)
            }
            return
        }

        val blurred = try {
            computeFastBlurredBitmap(source, targetRadius, forClockGlass)
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "OOM generating blurred bitmap for $exactKey", e)
            null
        } catch (e: Exception) {
            Log.e(TAG, "Failed generating blurred bitmap for $exactKey", e)
            null
        }

        val shouldNotify: Boolean
        synchronized(requestLock) {
            shouldNotify = pendingBySlot[slotKey]?.generation == gen
            if (shouldNotify) {
                pendingBySlot.remove(slotKey)
            }
        }

        if (blurred != null) {
            synchronized(cacheLock) {
                lruCache[exactKey] = blurred
            }
            // Always notify active preview/live-wallpaper listeners when a new blurred level
            // lands in the cache so slow drags update progressively without polling.
            mainHandler.post {
                listeners.forEach { it.invoke() }
            }
        }
    }

    /**
     * Generates a creamy 3-pass separable box blur at an efficient lower intermediate
     * resolution (bilinearly upscaled during GPU draw for zero visible blockiness).
     * Reuses worker-local IntArrays so repeated updates generate zero array GC churn.
     */
    private fun computeFastBlurredBitmap(
        source: Bitmap,
        radius: Int,
        forClockGlass: Boolean,
    ): Bitmap {
        val targetW = if (forClockGlass) {
            when {
                radius <= 4 -> 260
                radius <= 10 -> 220
                radius <= 17 -> 188
                else -> 156
            }
        } else {
            when {
                radius <= 6 -> 200
                radius <= 14 -> 168
                else -> 136
            }
        }.coerceAtMost(source.width.coerceAtLeast(1))

        val aspect = source.height.toFloat() / source.width.toFloat()
        val targetH = (targetW * aspect).roundToInt().coerceIn(96, 560)
        val kernelRadius = if (forClockGlass) {
            ((radius / 28f) * 8f + 1.5f).roundToInt().coerceIn(1, 10)
        } else {
            ((radius / 28f) * 9f + 1.0f).roundToInt().coerceIn(1, 10)
        }

        val scaled = Bitmap.createScaledBitmap(source, targetW, targetH, true)
        val w = scaled.width
        val h = scaled.height
        val count = w * h

        if (workerPix.size < count) {
            workerPix = IntArray(count)
            workerTmp = IntArray(count)
        }
        val pix = workerPix
        val tmp = workerTmp

        scaled.getPixels(pix, 0, w, 0, 0, w, h)
        if (scaled !== source) {
            scaled.recycle()
        }

        val passes = 3
        val maxX = w - 1
        val maxY = h - 1
        val div = kernelRadius * 2 + 1

        repeat(passes) {
            // Horizontal pass
            for (y in 0 until h) {
                val row = y * w
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -kernelRadius..kernelRadius) {
                    val c = pix[row + i.coerceIn(0, maxX)]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    tmp[row + x] = Color.rgb(rSum / div, gSum / div, bSum / div)
                    val cRem = pix[row + (x - kernelRadius).coerceIn(0, maxX)]
                    val cAdd = pix[row + (x + kernelRadius + 1).coerceIn(0, maxX)]
                    rSum += ((cAdd shr 16) and 0xFF) - ((cRem shr 16) and 0xFF)
                    gSum += ((cAdd shr 8) and 0xFF) - ((cRem shr 8) and 0xFF)
                    bSum += (cAdd and 0xFF) - (cRem and 0xFF)
                }
            }
            // Vertical pass
            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -kernelRadius..kernelRadius) {
                    val c = tmp[i.coerceIn(0, maxY) * w + x]
                    rSum += (c shr 16) and 0xFF
                    gSum += (c shr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    pix[y * w + x] = Color.rgb(rSum / div, gSum / div, bSum / div)
                    val cRem = tmp[(y - kernelRadius).coerceIn(0, maxY) * w + x]
                    val cAdd = tmp[(y + kernelRadius + 1).coerceIn(0, maxY) * w + x]
                    rSum += ((cAdd shr 16) and 0xFF) - ((cRem shr 16) and 0xFF)
                    gSum += ((cAdd shr 8) and 0xFF) - ((cRem shr 8) and 0xFF)
                    bSum += (cAdd and 0xFF) - (cRem and 0xFF)
                }
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pix, 0, w, 0, 0, w, h)
        return out
    }
}
