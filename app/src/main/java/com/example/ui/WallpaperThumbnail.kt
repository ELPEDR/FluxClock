package com.example.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import com.example.util.ImageOrientation
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Small in-memory LRU cache for downsampled gallery/carousel thumbnails.
 * Keeps original 1440×3168 ColorOS wallpapers untouched on disk while preventing
 * unnecessary RAM usage when displaying multiple thumbnails simultaneously.
 */
private object ThumbnailCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun get(key: String): Bitmap? = cache.get(key)?.takeIf { !it.isRecycled }

    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

internal suspend fun decodeSampledThumbnail(
    context: Context,
    @DrawableRes drawableRes: Int?,
    filePath: String?,
    maxDimPx: Int,
): Bitmap? {
    val key = when {
        drawableRes != null -> "res:$drawableRes:$maxDimPx"
        !filePath.isNullOrBlank() -> {
            val lm = try { File(filePath).lastModified() } catch (_: Exception) { 0L }
            "file:$filePath:$lm:$maxDimPx"
        }
        else -> return null
    }
    ThumbnailCache.get(key)?.let { return it }

    return withContext(Dispatchers.IO) {
        try {
            val bmp = if (drawableRes != null) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeResource(context.resources, drawableRes, bounds)
                var sample = 1
                while ((bounds.outHeight / sample) > maxDimPx * 2 || (bounds.outWidth / sample) > maxDimPx * 2) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeResource(context.resources, drawableRes, opts)
            } else {
                ImageOrientation.decodeSampledFileWithExif(
                    path = filePath!!,
                    reqW = maxDimPx,
                    reqH = maxDimPx,
                    config = Bitmap.Config.ARGB_8888,
                )
            }
            if (bmp != null) {
                ThumbnailCache.put(key, bmp)
            }
            bmp
        } catch (_: Exception) {
            null
        }
    }
}

@Composable
fun SampledWallpaperImage(
    @DrawableRes drawableRes: Int? = null,
    filePath: String? = null,
    contentDescription: String?,
    maxDimPx: Int = 260,
    contentScale: ContentScale = ContentScale.Crop,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bitmapState = produceState<Bitmap?>(initialValue = null, drawableRes, filePath, maxDimPx) {
        value = decodeSampledThumbnail(context.applicationContext, drawableRes, filePath, maxDimPx)
    }

    val bmp = bitmapState.value
    if (bmp != null) {
        Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier,
        )
    } else {
        Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}
