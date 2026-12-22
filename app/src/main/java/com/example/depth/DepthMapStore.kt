package com.example.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.example.model.WallpaperPreset
import com.example.model.WallpaperScreenConfig
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Persists generated grayscale depth maps in app-private storage (`filesDir/depth_maps`)
 * keyed strictly to the underlying wallpaper identity (built-in ColorOS preset OR
 * custom imported photo path + timestamp). Both the editor preview and the live
 * wallpaper read the exact cached PNG with zero AI inference.
 */
class DepthMapStore(private val context: Context) {

    private val depthDir: File
        get() = File(context.filesDir, DEPTH_DIR_NAME).apply { mkdirs() }

    /**
     * Returns a deterministic wallpaper key suitable for caching depth maps alongside
     * the corresponding wallpaper, or null for solid Studio gradients.
     */
    fun resolveWallpaperKey(config: WallpaperScreenConfig): String? = when {
        config.preset == WallpaperPreset.SOLID -> null
        config.preset == WallpaperPreset.CUSTOM -> {
            val path = config.customImagePath ?: return null
            val f = File(path)
            if (!f.exists()) null else sha256Short("custom:${f.canonicalPath}:${f.lastModified()}")
        }
        config.preset.drawableRes != null -> "preset_${config.preset.id}"
        else -> null
    }

    fun getDepthMapFile(wallpaperKey: String): File {
        val safeKey = wallpaperKey.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val file = File(depthDir, "depth_${safeKey}.png")
        return confineToDepthDir(file)
    }

    fun hasDepthMap(config: WallpaperScreenConfig): Boolean {
        val key = resolveWallpaperKey(config) ?: return false
        val file = getDepthMapFile(key)
        return file.exists() && file.isFile && file.length() > 0L
    }

    fun getDepthMapPath(config: WallpaperScreenConfig): String? {
        val key = resolveWallpaperKey(config) ?: return null
        val file = getDepthMapFile(key)
        return if (file.exists() && file.isFile && file.length() > 0L) file.absolutePath else null
    }

    fun saveDepthMap(config: WallpaperScreenConfig, depthBitmap: Bitmap): File? {
        val key = resolveWallpaperKey(config) ?: return null
        val target = getDepthMapFile(key)
        val tmp = confineToDepthDir(File(depthDir, "${target.name}.tmp"))
        return try {
            FileOutputStream(tmp).use { out ->
                depthBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                out.fd.sync()
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            target
        } catch (_: Exception) {
            tmp.delete()
            null
        }
    }

    fun loadDepthMapBitmap(config: WallpaperScreenConfig): Bitmap? {
        val path = getDepthMapPath(config) ?: return null
        return try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(path, opts)
        } catch (_: Exception) {
            null
        }
    }

    fun deleteDepthMap(config: WallpaperScreenConfig): Boolean {
        val key = resolveWallpaperKey(config) ?: return false
        val file = getDepthMapFile(key)
        return !file.exists() || file.delete()
    }

    private fun confineToDepthDir(file: File): File {
        val base = depthDir.canonicalPath + File.separator
        val target = file.canonicalPath
        if (!target.startsWith(base)) {
            throw SecurityException("Invalid depth map cache path")
        }
        return file
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(10).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val DEPTH_DIR_NAME = "depth_maps"
    }
}
