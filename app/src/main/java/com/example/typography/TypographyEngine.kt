package com.example.typography

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.FontVariationAxis
import android.os.Build
import android.util.Log
import android.util.LruCache
import androidx.core.content.res.ResourcesCompat
import com.example.R
import com.example.model.FontAxisSpec
import com.example.model.FontMetadata
import com.example.model.FontSourceKind
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Dedicated variable typography engine independent from Compose UI.
 *
 * Resolution priority:
 * 1. User-imported `.ttf`/`.otf` stored in internal app storage (`filesDir/fonts/`).
 * 2. Bundled `assets/fonts/OPPOBigClock.ttf` (auto-detected when provided).
 * 3. Bundled `res/font/outfit.ttf` fallback (also inspected via OpenTypeInspector).
 */
class TypographyEngine(private val context: Context) {

    private var activeSourceKey: String? = null
    private var activeFile: File? = null
    private var activeAssetPath: String? = null
    private var activeMetadata: FontMetadata? = null
    private var baseTypeface: Typeface = Typeface.DEFAULT

    private val variationCache = LruCache<String, Typeface>(96)

    // AssetManager.list() é lento: consulta uma única vez.
    private val bundledOppoAsset: String? by lazy { findBundledOppoFontAsset() }

    fun ensureFontLoaded(
        importedFontPath: String?,
        importedFontFileName: String?,
    ): FontMetadata {
        val candidateFile = importedFontPath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
        val bundledOppoPath = bundledOppoAsset

        val desiredKey = when {
            candidateFile != null -> "file:${candidateFile.absolutePath}:${candidateFile.lastModified()}"
            bundledOppoPath != null -> "asset:$bundledOppoPath"
            else -> "res:outfit"
        }

        val current = activeMetadata
        if (current != null && desiredKey == activeSourceKey) {
            return current
        }

        variationCache.evictAll()
        activeSourceKey = desiredKey

        val loaded = when {
            candidateFile != null -> loadFromFile(candidateFile, importedFontFileName ?: candidateFile.name)
            bundledOppoPath != null -> loadFromAsset(bundledOppoPath)
            else -> loadBundledFallback()
        }
        activeMetadata = loaded
        return loaded
    }

    fun getCurrentMetadata(): FontMetadata =
        activeMetadata ?: ensureFontLoaded(null, null)

    /**
     * Returns the base variable [Typeface] instance for zero-allocation per-frame
     * animation via [android.graphics.Paint.setFontVariationSettings] on API 26+.
     */
    fun getBaseTypeface(): Typeface = baseTypeface

    /**
     * Resolves a real variable [Typeface] using OpenType `FontVariationAxis` settings on API 26+.
     * Never simulates variation axes with scale transforms.
     */
    fun resolveTypeface(
        axisValues: Map<String, Float>,
        animating: Boolean = false,
    ): Typeface {
        val metadata = getCurrentMetadata()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !metadata.isVariable) {
            return baseTypeface
        }

        val effectiveAxes = metadata.axes.map { spec ->
            val raw = axisValues[spec.tag] ?: spec.defaultValue
            val clamped = raw.coerceIn(spec.minValue, spec.maxValue)
            // Keep LRU cache hits high during 60/120fps animations; exact float values are
            // also applied on Paint.fontVariationSettings on API 26+.
            val range = spec.maxValue - spec.minValue
            val step = when {
                animating && range >= 500f -> 20f
                animating && range > 20f -> 8f
                range >= 500f -> 5f
                range > 20f -> 2f
                else -> 0.05f
            }
            val quantized = (clamped / step).roundToInt() * step
            spec.tag to quantized.coerceIn(spec.minValue, spec.maxValue)
        }

        val settingsString = buildVariationSettings(effectiveAxes, animating = false)
        val cacheKey = "${activeSourceKey}|$settingsString"
        variationCache.get(cacheKey)?.let { return it }

        val built = try {
            val builder = when {
                activeFile != null -> Typeface.Builder(activeFile!!)
                activeAssetPath != null -> Typeface.Builder(context.assets, activeAssetPath!!)
                else -> null
            }
            if (builder != null) {
                val axesArray = effectiveAxes.map { (tag, value) ->
                    FontVariationAxis(tag, value)
                }.toTypedArray()
                builder.setFontVariationSettings(axesArray).build() ?: baseTypeface
            } else {
                baseTypeface
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to build variable typeface for $settingsString", e)
            baseTypeface
        }

        variationCache.put(cacheKey, built)
        return built
    }

    /**
     * Builds an Android OpenType variation string like `'wght' 1000.0, 'HGHT' 500.0`
     * filtered strictly to verified axes present in the loaded font.
     */
    fun buildPaintVariationSettings(
        axisValues: Map<String, Float>,
        animating: Boolean = false,
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
        val metadata = getCurrentMetadata()
        if (!metadata.isVariable) return null
        // Fonte de arquivo/asset: resolveTypeface() já aplica os eixos.
        if (activeFile != null || activeAssetPath != null) return null
        val pairs = metadata.axes.map { spec ->
            val raw = (axisValues[spec.tag] ?: spec.defaultValue)
                .coerceIn(spec.minValue, spec.maxValue)
            // Keep smooth continuous interpolation while reducing excessive Skia glyph-cache churn
            val value = if (animating) {
                val range = spec.maxValue - spec.minValue
                val quant = if (range >= 100f) 1f else 0.05f
                ((raw / quant).roundToInt() * quant).coerceIn(spec.minValue, spec.maxValue)
            } else {
                raw
            }
            spec.tag to value
        }
        return buildVariationSettings(pairs, animating)
    }

    fun getDefaultAxisMap(metadata: FontMetadata): Map<String, Float> {
        if (metadata.sourceKind == FontSourceKind.BUNDLED_OPPO_BIG_CLOCK ||
            metadata.familyName.contains("OPPO Big-Clock", ignoreCase = true)
        ) {
            // Start on OPPO's official named instance W1000H500 for balanced ColorOS 17 look
            return metadata.axes.associate { spec ->
                val value = when {
                    spec.tag.equals("HGHT", ignoreCase = true) -> 500f.coerceIn(spec.minValue, spec.maxValue)
                    spec.tag.equals("wght", ignoreCase = true) -> 1000f.coerceIn(spec.minValue, spec.maxValue)
                    else -> spec.defaultValue
                }
                spec.tag to value
            }
        }
        return metadata.axes.associate { it.tag to it.defaultValue }
    }

    fun mergeAxisValues(metadata: FontMetadata, existing: Map<String, Float>): Map<String, Float> {
        if (!metadata.isVariable) return emptyMap()
        val defaults = getDefaultAxisMap(metadata)
        return metadata.axes.associate { spec ->
            val value = (existing[spec.tag] ?: defaults[spec.tag] ?: spec.defaultValue)
                .coerceIn(spec.minValue, spec.maxValue)
            spec.tag to value
        }
    }

    private fun buildVariationSettings(
        pairs: List<Pair<String, Float>>,
        animating: Boolean = false,
    ): String {
        val pattern = if (animating) "'%s' %.1f" else "'%s' %.2f"
        return pairs.joinToString(separator = ", ") { (tag, value) ->
            String.format(Locale.US, pattern, tag, value)
        }
    }

    private fun findBundledOppoFontAsset(): String? {
        return try {
            val entries = context.assets.list("fonts") ?: return null
            val match = entries.firstOrNull {
                it.equals("OPPOBigClock.ttf", ignoreCase = true) ||
                    it.equals("OPPOBigClock.otf", ignoreCase = true)
            }
            match?.let { "fonts/$it" }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadFromFile(file: File, displayFileName: String): FontMetadata {
        activeFile = file
        activeAssetPath = null
        return try {
            val bytes = file.readBytes()
            val metadata = OpenTypeInspector.inspect(
                bytes = bytes,
                fileName = displayFileName,
                sourceKind = FontSourceKind.IMPORTED_CUSTOM,
                filePath = file.absolutePath,
            )
            baseTypeface = Typeface.createFromFile(file)
            metadata
        } catch (e: Exception) {
            Log.e(TAG, "Unable to load custom font file", e)
            loadBundledFallback()
        }
    }

    private fun loadFromAsset(assetPath: String): FontMetadata {
        activeFile = null
        activeAssetPath = assetPath
        return try {
            val bytes = context.assets.open(assetPath).use { it.readBytes() }
            val fileName = assetPath.substringAfterLast('/')
            val metadata = OpenTypeInspector.inspect(
                bytes = bytes,
                fileName = fileName,
                sourceKind = FontSourceKind.BUNDLED_OPPO_BIG_CLOCK,
                filePath = null,
            )
            baseTypeface = Typeface.createFromAsset(context.assets, assetPath)
            metadata
        } catch (e: Exception) {
            Log.e(TAG, "Unable to load bundled OPPOBigClock asset", e)
            loadBundledFallback()
        }
    }

    private fun loadBundledFallback(): FontMetadata {
        activeFile = null
        activeAssetPath = null
        baseTypeface = ResourcesCompat.getFont(context, R.font.outfit) ?: Typeface.DEFAULT
        return try {
            val bytes = context.resources.openRawResource(R.font.outfit).use { it.readBytes() }
            OpenTypeInspector.inspect(
                bytes = bytes,
                fileName = "outfit.ttf",
                sourceKind = FontSourceKind.BUNDLED_FALLBACK,
                filePath = null,
            ).copy(
                // Ensure the fallback is clearly identified until OPPOBigClock.ttf is provided
                axes = inspectFallbackAxes(bytes),
            )
        } catch (e: Exception) {
            Log.w(TAG, "Fallback font inspection failed", e)
            FontMetadata(
                familyName = "Outfit",
                subfamilyName = "Regular",
                fileName = "outfit.ttf",
                sourceKind = FontSourceKind.BUNDLED_FALLBACK,
                hasFvarTable = false,
                axes = emptyList(),
            )
        }
    }

    private fun inspectFallbackAxes(bytes: ByteArray): List<FontAxisSpec> =
        OpenTypeInspector.inspect(bytes, "outfit.ttf", FontSourceKind.BUNDLED_FALLBACK).axes

    companion object {
        private const val TAG = "TypographyEngine"
    }
}
