package com.example.typography

import com.example.model.FontAxisSpec
import com.example.model.FontMetadata
import com.example.model.FontSourceKind
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

/**
 * Pure binary OpenType/TrueType table inspector.
 * Reads the sfnt directory, `name` table, and `fvar` table directly so the app
 * never assumes any specific variation axis (such as `HGHT`) exists until verified.
 */
object OpenTypeInspector {

    private const val TAG_FVAR = 0x66766172 // 'fvar'
    private const val TAG_NAME = 0x6E616D65 // 'name'
    private const val TAG_TTCF = 0x74746366 // 'ttcf'

    private const val SFNT_TRUETYPE = 0x00010000
    private const val SFNT_OTTO = 0x4F54544F     // 'OTTO'
    private const val SFNT_TRUE = 0x74727565     // 'true'

    private const val AXIS_FLAG_HIDDEN = 0x0001

    private val knownAxisLabels = mapOf(
        "wght" to "Weight",
        "wdth" to "Width",
        "HGHT" to "Height",
        "hght" to "Height",
        "opsz" to "Optical Size",
        "slnt" to "Slant",
        "ital" to "Italic",
        "GRAD" to "Grade",
        "XOPQ" to "Thick Stroke",
        "YOPQ" to "Thin Stroke",
        "XTRA" to "Counter Width",
        "YTAS" to "Ascender Height",
        "YTDE" to "Descender Depth",
        "YTFI" to "Figure Height",
        "YTLC" to "Lowercase Height",
        "YTUC" to "Uppercase Height",
        "ROUN" to "Roundness",
        "ROND" to "Roundness",
        "SOFT" to "Softness",
        "WONK" to "Wonky",
        "FILL" to "Fill",
        "CRSV" to "Cursive",
        "CASL" to "Casual",
        "MONO" to "Monospace",
    )

    fun inspect(
        bytes: ByteArray,
        fileName: String,
        sourceKind: FontSourceKind,
        filePath: String? = null,
    ): FontMetadata {
        if (bytes.size < 12) {
            return fallbackMetadata(fileName, sourceKind, filePath)
        }

        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val firstTag = buffer.getInt(0)

        val sfntOffset = when (firstTag) {
            TAG_TTCF -> {
                if (bytes.size < 16) return fallbackMetadata(fileName, sourceKind, filePath)
                val numFonts = buffer.getInt(8)
                if (numFonts <= 0) return fallbackMetadata(fileName, sourceKind, filePath)
                buffer.getInt(12)
            }
            SFNT_TRUETYPE, SFNT_OTTO, SFNT_TRUE -> 0
            else -> return fallbackMetadata(fileName, sourceKind, filePath)
        }

        if (sfntOffset < 0 || sfntOffset + 12 > bytes.size) {
            return fallbackMetadata(fileName, sourceKind, filePath)
        }

        val numTables = buffer.getShort(sfntOffset + 4).toInt() and 0xFFFF
        val tableDirectoryEnd = sfntOffset + 12 + numTables * 16
        if (tableDirectoryEnd > bytes.size) {
            return fallbackMetadata(fileName, sourceKind, filePath)
        }

        var fvarOffset = -1
        var fvarLength = 0
        var nameOffset = -1
        var nameLength = 0

        for (i in 0 until numTables) {
            val recordOffset = sfntOffset + 12 + i * 16
            val tag = buffer.getInt(recordOffset)
            val offset = buffer.getInt(recordOffset + 8)
            val length = buffer.getInt(recordOffset + 12)
            if (offset < 0 || length < 0 || offset.toLong() + length.toLong() > bytes.size.toLong()) {
                continue
            }
            when (tag) {
                TAG_FVAR -> {
                    fvarOffset = offset
                    fvarLength = length
                }
                TAG_NAME -> {
                    nameOffset = offset
                    nameLength = length
                }
            }
        }

        val names = if (nameOffset >= 0 && nameLength >= 6) {
            parseNameTable(buffer, nameOffset, nameLength)
        } else {
            emptyMap()
        }

        val familyName = names[16] ?: names[1] ?: fileName.substringBeforeLast('.')
        val subfamilyName = names[17] ?: names[2] ?: "Regular"

        val axes = if (fvarOffset >= 0 && fvarLength >= 16) {
            parseFvarTable(buffer, fvarOffset, fvarLength, names)
        } else {
            emptyList()
        }

        return FontMetadata(
            familyName = familyName.trim().ifEmpty { fileName.substringBeforeLast('.') },
            subfamilyName = subfamilyName.trim().ifEmpty { "Regular" },
            fileName = fileName,
            sourceKind = sourceKind,
            filePath = filePath,
            hasFvarTable = fvarOffset >= 0,
            axes = axes,
        )
    }

    private fun parseFvarTable(
        buffer: ByteBuffer,
        offset: Int,
        length: Int,
        names: Map<Int, String>,
    ): List<FontAxisSpec> {
        val majorVersion = buffer.getShort(offset).toInt() and 0xFFFF
        val minorVersion = buffer.getShort(offset + 2).toInt() and 0xFFFF
        if (majorVersion != 1 || minorVersion != 0) return emptyList()

        val axesArrayOffset = buffer.getShort(offset + 4).toInt() and 0xFFFF
        val axisCount = buffer.getShort(offset + 8).toInt() and 0xFFFF
        val axisSize = buffer.getShort(offset + 10).toInt() and 0xFFFF

        if (axisSize < 20 || axisCount <= 0) return emptyList()
        if (axesArrayOffset + axisCount * axisSize > length) return emptyList()

        val result = ArrayList<FontAxisSpec>(axisCount)
        for (i in 0 until axisCount) {
            val base = offset + axesArrayOffset + i * axisSize
            val tagBytes = byteArrayOf(
                buffer.get(base),
                buffer.get(base + 1),
                buffer.get(base + 2),
                buffer.get(base + 3),
            )
            val tag = String(tagBytes, StandardCharsets.US_ASCII)
            val minValue = readFixed1616(buffer, base + 4)
            val defaultValue = readFixed1616(buffer, base + 8)
            val maxValue = readFixed1616(buffer, base + 12)
            val flags = buffer.getShort(base + 16).toInt() and 0xFFFF
            val axisNameId = buffer.getShort(base + 18).toInt() and 0xFFFF

            if (minValue >= maxValue) continue

            val label = names[axisNameId]
                ?: knownAxisLabels[tag]
                ?: knownAxisLabels[tag.lowercase()]
                ?: tag.trim()

            result += FontAxisSpec(
                tag = tag,
                displayName = label.trim().ifEmpty { tag },
                minValue = minValue,
                defaultValue = defaultValue.coerceIn(minValue, maxValue),
                maxValue = maxValue,
                hidden = (flags and AXIS_FLAG_HIDDEN) != 0,
            )
        }
        return result
    }

    private fun parseNameTable(
        buffer: ByteBuffer,
        offset: Int,
        length: Int,
    ): Map<Int, String> {
        val count = buffer.getShort(offset + 2).toInt() and 0xFFFF
        val stringOffset = buffer.getShort(offset + 4).toInt() and 0xFFFF
        if (6 + count * 12 > length) return emptyMap()

        val storageStart = offset + stringOffset
        val storageEnd = offset + length
        val bestById = LinkedHashMap<Int, Pair<Int, String>>() // nameId -> (priority, value)

        for (i in 0 until count) {
            val rec = offset + 6 + i * 12
            val platformId = buffer.getShort(rec).toInt() and 0xFFFF
            val encodingId = buffer.getShort(rec + 2).toInt() and 0xFFFF
            val languageId = buffer.getShort(rec + 4).toInt() and 0xFFFF
            val nameId = buffer.getShort(rec + 6).toInt() and 0xFFFF
            val strLength = buffer.getShort(rec + 8).toInt() and 0xFFFF
            val strOffset = buffer.getShort(rec + 10).toInt() and 0xFFFF

            val absStart = storageStart + strOffset
            val absEnd = absStart + strLength
            if (strLength <= 0 || absStart < storageStart || absEnd > storageEnd) continue

            val priority = when {
                platformId == 3 && encodingId == 1 && languageId == 0x0409 -> 4 // Windows English US
                platformId == 3 && encodingId == 1 -> 3                           // Windows Unicode BMP
                platformId == 0 -> 2                                                // Unicode
                platformId == 1 && encodingId == 0 && languageId == 0 -> 1          // Mac Roman English
                else -> 0
            }
            if (priority == 0) continue

            val existing = bestById[nameId]
            if (existing != null && existing.first >= priority) continue

            val slice = ByteArray(strLength)
            for (j in 0 until strLength) {
                slice[j] = buffer.get(absStart + j)
            }
            val decoded = when (platformId) {
                3, 0 -> String(slice, StandardCharsets.UTF_16BE)
                else -> String(slice, StandardCharsets.ISO_8859_1)
            }.trim()

            if (decoded.isNotEmpty()) {
                bestById[nameId] = priority to decoded
            }
        }
        return bestById.mapValues { it.value.second }
    }

    private fun readFixed1616(buffer: ByteBuffer, offset: Int): Float =
        buffer.getInt(offset).toFloat() / 65536f

    private fun fallbackMetadata(
        fileName: String,
        sourceKind: FontSourceKind,
        filePath: String?,
    ): FontMetadata = FontMetadata(
        familyName = fileName.substringBeforeLast('.'),
        subfamilyName = "Regular",
        fileName = fileName,
        sourceKind = sourceKind,
        filePath = filePath,
        hasFvarTable = false,
        axes = emptyList(),
    )
}
