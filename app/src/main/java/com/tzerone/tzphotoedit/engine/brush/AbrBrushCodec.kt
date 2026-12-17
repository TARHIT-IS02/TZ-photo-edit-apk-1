package com.tzerone.tzphotoedit.engine

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.tzerone.tzphotoedit.engine.BrushPackCodec.AbrDescEntry
import com.tzerone.tzphotoedit.engine.BrushPackCodec.BrushParseResult
import com.tzerone.tzphotoedit.engine.BrushPackCodec.ImportedBrushTip
import com.tzerone.tzphotoedit.engine.BrushPackCodec.MAX_BRUSHES_PER_FILE
import com.tzerone.tzphotoedit.engine.BrushPackCodec.MAX_RAW_ABR_DIM
import com.tzerone.tzphotoedit.engine.BrushPackCodec.MAX_TIP_DIM
import com.tzerone.tzphotoedit.engine.BrushPackCodec.decodeAbrSamplePixels
import com.tzerone.tzphotoedit.engine.BrushPackCodec.decodeUtf16BEString
import com.tzerone.tzphotoedit.engine.BrushPackCodec.downscaleAlphaIfNeeded
import com.tzerone.tzphotoedit.engine.BrushPackCodec.encodePackBitsRow
import com.tzerone.tzphotoedit.engine.BrushPackCodec.extractAbrV6DescMetadata
import com.tzerone.tzphotoedit.engine.BrushPackCodec.parseAbrV1V2
import com.tzerone.tzphotoedit.engine.BrushPackCodec.parseAbrV6Plus
import com.tzerone.tzphotoedit.engine.BrushPackCodec.parseAbrV6SampRecord
import com.tzerone.tzphotoedit.engine.BrushPackCodec.s32BE
import com.tzerone.tzphotoedit.engine.BrushPackCodec.synthesizeParametricTip
import com.tzerone.tzphotoedit.engine.BrushPackCodec.tryDecodeAbrV6AtOffset
import com.tzerone.tzphotoedit.engine.BrushPackCodec.u16BE

internal fun BrushPackCodec.parseAbrImpl(bytes: ByteArray, fileName: String = "brushes.abr"): BrushParseResult {
    if (bytes.size < 4) {
        return BrushParseResult(emptyList(), listOf("$fileName: Truncated ABR header"), "abr")
    }
    val version = u16BE(bytes, 0)
    val subOrCount = u16BE(bytes, 2)
    val baseStem = fileName.substringBeforeLast('.').ifBlank { "ABR Brush" }
    return when {
        version == 1 || version == 2 -> parseAbrV1V2(bytes, version, subOrCount, baseStem)
        version in 6..10 -> parseAbrV6Plus(bytes, subOrCount, baseStem)
        else -> {
            val v6 = parseAbrV6Plus(bytes, subOrCount.coerceIn(1, 2), baseStem)
            if (v6.brushes.isNotEmpty()) v6
            else BrushParseResult(emptyList(), listOf("$fileName: Unsupported ABR version $version"), "abr")
        }
    }
}

internal fun BrushPackCodec.parseAbrV1V2Impl(
        bytes: ByteArray,
        version: Int,
        countRaw: Int,
        baseStem: String
    ): BrushParseResult {
    val count = countRaw.coerceIn(0, MAX_BRUSHES_PER_FILE)
    val out = ArrayList<ImportedBrushTip>()
    val warnings = ArrayList<String>()
    var pos = 4
    for (idx in 0 until count) {
        if (pos + 6 > bytes.size) break
        val brushType = u16BE(bytes, pos)
        val brushSize = s32BE(bytes, pos + 2)
        pos += 6
        if (brushSize <= 0 || pos + brushSize > bytes.size) {
            warnings.add("Brush #${idx + 1}: Invalid record length")
            break
        }
        val recStart = pos
        val recEnd = pos + brushSize
        pos = recEnd

        when (brushType) {
            1 -> { // Computed parametric brush
                runCatching {
                    var off = recStart + 4 // misc
                    val spacing = u16BE(bytes, off).coerceIn(1, 1000) / 100f
                    off += 2
                    var name = "$baseStem ${idx + 1}"
                    if (version == 2 && off + 4 <= recEnd) {
                        val charCount = s32BE(bytes, off)
                        off += 4
                        if (charCount in 1..256 && off + charCount * 2 <= recEnd) {
                            name = decodeUtf16BEString(bytes, off, charCount * 2).ifBlank { name }
                            off += charCount * 2
                        }
                    }
                    if (off + 6 <= recEnd) {
                        val diam = u16BE(bytes, off).coerceIn(16, 256)
                        val roundness = if (off + 4 <= recEnd) u16BE(bytes, off + 2).coerceIn(10, 100) else 100
                        val hardness = if (off + 8 <= recEnd) u16BE(bytes, off + 6).coerceIn(0, 100) else 80
                        val tipSize = diam.coerceIn(32, 256)
                        val alpha = synthesizeParametricTip(tipSize, hardness, roundness / 100f)
                        out.add(
                            ImportedBrushTip(
                                idHint = "abr_${idx + 1}",
                                name = name,
                                width = tipSize,
                                height = tipSize,
                                alphaBytes = alpha,
                                spacing = spacing.coerceIn(0.05f, 1.5f),
                                hardness = hardness,
                                sourceFormat = "abr"
                            )
                        )
                    }
                }.onFailure { warnings.add("Brush #${idx + 1}: Skipped malformed computed tip") }
            }
            2 -> { // Sampled brush
                runCatching {
                    var off = recStart + 4 // misc
                    val spacing = if (off + 2 <= recEnd) u16BE(bytes, off).coerceIn(1, 1000) / 100f else 0.18f
                    off += 2
                    var name = "$baseStem ${idx + 1}"
                    if (version == 2 && off + 4 <= recEnd) {
                        val charCount = s32BE(bytes, off)
                        off += 4
                        if (charCount in 0..512 && off + charCount * 2 <= recEnd) {
                            val parsedName = decodeUtf16BEString(bytes, off, charCount * 2)
                            if (parsedName.isNotBlank()) name = parsedName
                            off += charCount * 2
                        }
                    }
                    // Skip antialias (1) + short bounds (8) -> try 9 bytes then probe bounds
                    val candidates = listOf(off + 9, off + 1, off + 8, off)
                    var parsedTip: Triple<Int, Int, ByteArray>? = null
                    for (cOff in candidates) {
                        if (cOff + 19 > recEnd) continue
                        val top = s32BE(bytes, cOff)
                        val left = s32BE(bytes, cOff + 4)
                        val bottom = s32BE(bytes, cOff + 8)
                        val right = s32BE(bytes, cOff + 12)
                        val depth = u16BE(bytes, cOff + 16)
                        val comp = bytes[cOff + 18].toInt() and 0xFF
                        val w = right - left
                        val h = bottom - top
                        if (w in 1..MAX_RAW_ABR_DIM && h in 1..MAX_RAW_ABR_DIM &&
                            depth in listOf(1, 8, 16) && (comp == 0 || comp == 1)
                        ) {
                            val decoded = decodeAbrSamplePixels(bytes, cOff + 19, recEnd, w, h, depth, comp)
                            if (decoded != null) {
                                parsedTip = downscaleAlphaIfNeeded(w, h, decoded, MAX_TIP_DIM)
                                break
                            }
                        }
                    }
                    if (parsedTip != null) {
                        out.add(
                            ImportedBrushTip(
                                idHint = "abr_${idx + 1}",
                                name = name,
                                width = parsedTip.first,
                                height = parsedTip.second,
                                alphaBytes = parsedTip.third,
                                spacing = spacing.coerceIn(0.05f, 1.5f),
                                hardness = 90,
                                sourceFormat = "abr"
                            )
                        )
                    } else {
                        warnings.add("Brush #${idx + 1}: Could not decode sampled bitmap")
                    }
                }.onFailure { warnings.add("Brush #${idx + 1}: Skipped corrupt record") }
            }
        }
    }
    return BrushParseResult(out, warnings, "abr")
}


internal fun BrushPackCodec.parseAbrV6PlusImpl(
        bytes: ByteArray,
        subVersion: Int,
        baseStem: String
    ): BrushParseResult {
    val out = ArrayList<ImportedBrushTip>()
    val warnings = ArrayList<String>()
    var sampStart = -1
    var sampEnd = -1
    var descBytes: ByteArray? = null

    var pos = 4
    while (pos + 12 <= bytes.size) {
        if (bytes[pos] != '8'.code.toByte() || bytes[pos + 1] != 'B'.code.toByte() ||
            bytes[pos + 2] != 'I'.code.toByte() || bytes[pos + 3] != 'M'.code.toByte()
        ) {
            pos++
            continue
        }
        val tag = String(bytes, pos + 4, 4, Charsets.ISO_8859_1)
        val chunkLen = s32BE(bytes, pos + 8)
        val dataStart = pos + 12
        if (chunkLen < 0 || dataStart + chunkLen > bytes.size) break
        when (tag) {
            "samp" -> {
                sampStart = dataStart
                sampEnd = dataStart + chunkLen
            }
            "desc" -> {
                descBytes = bytes.copyOfRange(dataStart, dataStart + chunkLen)
            }
        }
        val padded = (chunkLen + 1) and 1.inv()
        pos = dataStart + max(chunkLen, padded)
        if (pos > bytes.size) pos = dataStart + chunkLen
    }

    val descMeta = if (descBytes != null) extractAbrV6DescMetadata(descBytes) else emptyList()
    val metaBySampledId = HashMap<String, AbrDescEntry>()
    for (m in descMeta) {
        if (!m.sampledId.isNullOrBlank()) {
            metaBySampledId[m.sampledId] = m
        }
    }

    if (sampStart >= 0 && sampEnd > sampStart) {
        var sp = sampStart
        var idx = 0
        while (sp + 4 <= sampEnd && out.size < MAX_BRUSHES_PER_FILE) {
            val recLen = s32BE(bytes, sp)
            sp += 4
            if (recLen <= 0 || sp + recLen > sampEnd) break
            val recStart = sp
            val recEnd = sp + recLen
            // Records inside samp are 4-byte padded
            val paddedLen = (recLen + 3) and 3.inv()
            sp = min(sampEnd, recStart + paddedLen)

            val uuidLen = bytes[recStart].toInt() and 0xFF
            val uuidKey = if (uuidLen in 1..64 && recStart + 1 + uuidLen <= recEnd) {
                String(bytes, recStart + 1, uuidLen, Charsets.ISO_8859_1).trim('\u0000', ' ')
            } else ""

            val meta = metaBySampledId[uuidKey] ?: descMeta.getOrNull(idx)
            val name = meta?.name?.takeIf { it.isNotBlank() } ?: "$baseStem ${idx + 1}"

            val tip = parseAbrV6SampRecord(bytes, recStart, recEnd, subVersion)
            if (tip != null) {
                val scaled = downscaleAlphaIfNeeded(tip.first, tip.second, tip.third, MAX_TIP_DIM)
                out.add(
                    ImportedBrushTip(
                        idHint = "abr6_${idx + 1}",
                        name = name,
                        width = scaled.first,
                        height = scaled.second,
                        alphaBytes = scaled.third,
                        spacing = (meta?.spacing ?: 0.18f).coerceIn(0.04f, 1.5f),
                        hardness = (meta?.hardness ?: 88).coerceIn(0, 100),
                        sourceFormat = "abr"
                    )
                )
            } else {
                warnings.add("$name: Skipped unsupported sample header")
            }
            idx++
        }
    }

    // If samp yielded nothing, try parametric entries from desc metadata
    if (out.isEmpty() && descMeta.isNotEmpty()) {
        descMeta.take(MAX_BRUSHES_PER_FILE).forEachIndexed { idx, entry ->
            val hard = entry.hardness ?: 80
            val alpha = synthesizeParametricTip(128, hard, 1f)
            out.add(
                ImportedBrushTip(
                    idHint = "abr_param_${idx + 1}",
                    name = entry.name.ifBlank { "$baseStem ${idx + 1}" },
                    width = 128,
                    height = 128,
                    alphaBytes = alpha,
                    spacing = entry.spacing ?: 0.15f,
                    hardness = hard,
                    sourceFormat = "abr"
                )
            )
        }
    }

    return BrushParseResult(out, warnings, "abr")
}

internal fun BrushPackCodec.parseAbrV6SampRecordImpl(
        bytes: ByteArray,
        recStart: Int,
        recEnd: Int,
        subVersion: Int
    ): Triple<Int, Int, ByteArray>? {
    val len = recEnd - recStart
    if (len < 32) return null

    val strLen = bytes[recStart].toInt() and 0xFF
    val afterStr = if (strLen in 1..128 && recStart + 1 + strLen < recEnd) {
        recStart + 1 + strLen
    } else {
        recStart
    }

    // Try standard ABR v6 offsets first, then verified bounded scan
    val preferredOffsets = ArrayList<Int>(6)
    if (subVersion == 1) {
        preferredOffsets.add(afterStr + 10)
        preferredOffsets.add(recStart + 47)
        preferredOffsets.add(recStart + 37)
        preferredOffsets.add(afterStr + 263)
    } else {
        preferredOffsets.add(afterStr + 264)
        preferredOffsets.add(afterStr + 263)
        preferredOffsets.add(recStart + 301)
        preferredOffsets.add(recStart + 300)
        preferredOffsets.add(afterStr + 10)
    }

    for (hdr in preferredOffsets) {
        tryDecodeAbrV6AtOffset(bytes, hdr, recEnd)?.let { return it }
    }

    // Exact structural verification scan over metadata region (first 420 bytes)
    val scanLimit = min(recEnd - 19, recStart + 1024)
    for (hdr in recStart..scanLimit) {
        tryDecodeAbrV6AtOffset(bytes, hdr, recEnd)?.let { return it }
    }
    return null
}

internal fun BrushPackCodec.tryDecodeAbrV6AtOffsetImpl(
        bytes: ByteArray,
        boundsOff: Int,
        recEnd: Int
    ): Triple<Int, Int, ByteArray>? {
    if (boundsOff < 0 || boundsOff + 19 > recEnd) return null
    val top = s32BE(bytes, boundsOff)
    val left = s32BE(bytes, boundsOff + 4)
    val bottom = s32BE(bytes, boundsOff + 8)
    val right = s32BE(bytes, boundsOff + 12)
    val depth = u16BE(bytes, boundsOff + 16)
    val comp = bytes[boundsOff + 18].toInt() and 0xFF
    val w = right - left
    val h = bottom - top
    if (top < -100 || left < -100 || w !in 2..MAX_RAW_ABR_DIM || h !in 2..MAX_RAW_ABR_DIM) return null
    if (depth != 8 && depth != 16 && depth != 1) return null
    if (comp != 0 && comp != 1) return null

    val dataOff = boundsOff + 19
    val remaining = recEnd - dataOff
    if (comp == 0) {
        val rowBytes = if (depth == 1) (w + 7) / 8 else w * (depth / 8)
        val expected = rowBytes * h
        if (remaining < expected) return null
    } else {
        if (remaining < h * 2) return null
        var sumRowLens = 0
        for (y in 0 until h) {
            val rl = u16BE(bytes, dataOff + y * 2)
            if (rl <= 0 || rl > w * 4 + 32) return null
            sumRowLens += rl
        }
        val expected = h * 2 + sumRowLens
        if (remaining < expected) return null
    }

    val alpha = decodeAbrSamplePixels(bytes, dataOff, recEnd, w, h, depth, comp) ?: return null
    return Triple(w, h, alpha)
}

internal fun BrushPackCodec.decodeAbrSamplePixelsImpl(
        bytes: ByteArray,
        dataOff: Int,
        recEnd: Int,
        w: Int,
        h: Int,
        depth: Int,
        comp: Int
    ): ByteArray? {
    val out = ByteArray(w * h)
    if (comp == 0) {
        val rowBytes = if (depth == 1) (w + 7) / 8 else w * (depth / 8)
        if (dataOff + rowBytes * h > recEnd) return null
        for (y in 0 until h) {
            val rStart = dataOff + y * rowBytes
            val dstRow = y * w
            when (depth) {
                8 -> System.arraycopy(bytes, rStart, out, dstRow, w)
                16 -> for (x in 0 until w) {
                    out[dstRow + x] = bytes[rStart + x * 2]
                }
                1 -> for (x in 0 until w) {
                    val b = bytes[rStart + (x ushr 3)].toInt() and 0xFF
                    val bit = (b ushr (7 - (x and 7))) and 1
                    out[dstRow + x] = if (bit != 0) 0xFF.toByte() else 0
                }
            }
        }
        return out
    }

    // PackBits RLE per scanline (length table of h big-endian u16 first)
    if (dataOff + h * 2 > recEnd) return null
    val rowLens = IntArray(h) { y -> u16BE(bytes, dataOff + y * 2) }
    var srcPos = dataOff + h * 2
    val targetRowBytes = if (depth == 1) (w + 7) / 8 else w * (depth / 8)
    val rowBuf = ByteArray(targetRowBytes + 16)
    for (y in 0 until h) {
        val rLen = rowLens[y]
        if (srcPos + rLen > recEnd) return null
        val rEnd = srcPos + rLen
        var p = srcPos
        var outIdx = 0
        while (p < rEnd && outIdx < targetRowBytes) {
            val n = bytes[p++].toInt() // signed -128..127
            if (n in 0..127) {
                val count = n + 1
                val avail = min(count, min(rEnd - p, targetRowBytes - outIdx))
                System.arraycopy(bytes, p, rowBuf, outIdx, avail)
                p += count
                outIdx += avail
            } else if (n in -127..-1) {
                if (p >= rEnd) break
                val rep = bytes[p++]
                val count = 1 - n
                val avail = min(count, targetRowBytes - outIdx)
                for (k in 0 until avail) {
                    rowBuf[outIdx + k] = rep
                }
                outIdx += avail
            }
            // n == -128 is a no-op in PackBits
        }
        srcPos = rEnd
        val dstRow = y * w
        when (depth) {
            8 -> System.arraycopy(rowBuf, 0, out, dstRow, w)
            16 -> for (x in 0 until w) {
                out[dstRow + x] = rowBuf[x * 2]
            }
            1 -> for (x in 0 until w) {
                val b = rowBuf[x ushr 3].toInt() and 0xFF
                val bit = (b ushr (7 - (x and 7))) and 1
                out[dstRow + x] = if (bit != 0) 0xFF.toByte() else 0
            }
        }
    }
    return out
}

internal fun BrushPackCodec.extractAbrV6DescMetadataImpl(desc: ByteArray): List<AbrDescEntry> {
    // Scan UTF-16BE "Nm  TEXT" and sampledData ASCII UUIDs inside the ActionDescriptor stream cleanly
    val names = ArrayList<String>()
    val sampledIds = ArrayList<String>()
    var i = 0
    while (i + 12 < desc.size) {
        // Look for key "Nm  TEXT" (0x4E 0x6D 0x20 0x20 0x54 0x45 0x58 0x54)
        if (desc[i] == 'N'.code.toByte() && desc[i + 1] == 'm'.code.toByte() &&
            desc[i + 2] == ' '.code.toByte() && desc[i + 3] == ' '.code.toByte() &&
            desc[i + 4] == 'T'.code.toByte() && desc[i + 5] == 'E'.code.toByte() &&
            desc[i + 6] == 'X'.code.toByte() && desc[i + 7] == 'T'.code.toByte()
        ) {
            val charLen = s32BE(desc, i + 8)
            if (charLen in 1..256 && i + 12 + charLen * 2 <= desc.size) {
                val s = decodeUtf16BEString(desc, i + 12, charLen * 2)
                if (s.isNotBlank()) names.add(s)
                i += 12 + charLen * 2
                continue
            }
        }
        // Look for "sampledDataTEXT"
        if (i + 19 < desc.size &&
            desc[i] == 's'.code.toByte() && desc[i + 1] == 'a'.code.toByte() &&
            desc[i + 2] == 'm'.code.toByte() && desc[i + 3] == 'p'.code.toByte() &&
            desc[i + 4] == 'l'.code.toByte() && desc[i + 11] == 'T'.code.toByte() &&
            desc[i + 12] == 'E'.code.toByte() && desc[i + 13] == 'X'.code.toByte() &&
            desc[i + 14] == 'T'.code.toByte()
        ) {
            val charLen = s32BE(desc, i + 15)
            if (charLen in 1..128 && i + 19 + charLen * 2 <= desc.size) {
                val s = decodeUtf16BEString(desc, i + 19, charLen * 2)
                if (s.isNotBlank()) sampledIds.add(s)
                i += 19 + charLen * 2
                continue
            }
        }
        i++
    }
    return names.mapIndexed { index, nm ->
        AbrDescEntry(
            name = nm,
            sampledId = sampledIds.getOrNull(index),
            spacing = null,
            hardness = null
        )
    }
}

/**
 * Encodes brushes into a standard Photoshop ABR v6.2 binary archive (`8BIM` `samp` + `desc` + PackBits RLE).
 */
internal fun BrushPackCodec.encodeAbrBytesImpl(tips: List<ImportedBrushTip>): ByteArray {
    val capped = tips.take(MAX_BRUSHES_PER_FILE)
    val out = ByteArrayOutputStream()
    fun writeU16(v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }
    fun writeS32(v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }
    fun writeUtf16DescriptorText(buf: ByteArrayOutputStream, text: String) {
        val withNull = text + "\u0000"
        val len = withNull.length
        buf.write((len ushr 24) and 0xFF)
        buf.write((len ushr 16) and 0xFF)
        buf.write((len ushr 8) and 0xFF)
        buf.write(len and 0xFF)
        for (ch in withNull) {
            val code = ch.code
            buf.write((code ushr 8) and 0xFF)
            buf.write(code and 0xFF)
        }
    }

    // ABR Header: version=6, subVersion=2
    writeU16(6)
    writeU16(2)

    // Build samp payload
    val sampBuf = ByteArrayOutputStream()
    val uuids = ArrayList<String>(capped.size)
    for (tip in capped) {
        val uuid = UUID.nameUUIDFromBytes(tip.idHint.toByteArray()).toString()
        uuids.add(uuid)

        val w = tip.width.coerceIn(2, MAX_TIP_DIM)
        val h = tip.height.coerceIn(2, MAX_TIP_DIM)
        val recBuf = ByteArrayOutputStream()
        val uuidBytes = uuid.toByteArray(Charsets.ISO_8859_1)
        recBuf.write(uuidBytes.size.coerceAtMost(255))
        recBuf.write(uuidBytes, 0, uuidBytes.size.coerceAtMost(255))
        // 264-byte v6.2 metadata padding
        recBuf.write(ByteArray(264))
        // Bounds: top=0, left=0, bottom=h, right=w
        fun recS32(v: Int) {
            recBuf.write((v ushr 24) and 0xFF)
            recBuf.write((v ushr 16) and 0xFF)
            recBuf.write((v ushr 8) and 0xFF)
            recBuf.write(v and 0xFF)
        }
        recS32(0)
        recS32(0)
        recS32(h)
        recS32(w)
        // Depth = 8, Compression = 1 (PackBits)
        recBuf.write(0)
        recBuf.write(8)
        recBuf.write(1)

        val encodedRows = ArrayList<ByteArray>(h)
        for (y in 0 until h) {
            val start = y * w
            val row = if (start + w <= tip.alphaBytes.size) {
                tip.alphaBytes.copyOfRange(start, start + w)
            } else {
                ByteArray(w)
            }
            encodedRows.add(encodePackBitsRow(row))
        }
        for (er in encodedRows) {
            recBuf.write((er.size ushr 8) and 0xFF)
            recBuf.write(er.size and 0xFF)
        }
        for (er in encodedRows) {
            recBuf.write(er)
        }

        val recBytes = recBuf.toByteArray()
        sampBuf.write((recBytes.size ushr 24) and 0xFF)
        sampBuf.write((recBytes.size ushr 16) and 0xFF)
        sampBuf.write((recBytes.size ushr 8) and 0xFF)
        sampBuf.write(recBytes.size and 0xFF)
        sampBuf.write(recBytes)
        val pad = (4 - (recBytes.size and 3)) and 3
        repeat(pad) { sampBuf.write(0) }
    }
    val sampBytes = sampBuf.toByteArray()
    out.write("8BIMsamp".toByteArray(Charsets.ISO_8859_1))
    writeS32(sampBytes.size)
    out.write(sampBytes)
    if ((sampBytes.size and 1) == 1) out.write(0)

    // Build desc payload (metadata with names & UUID links)
    val descBuf = ByteArrayOutputStream()
    descBuf.write(byteArrayOf(0, 0, 0, 16)) // ActionDescriptor version 16
    capped.forEachIndexed { i, tip ->
        descBuf.write("Nm  TEXT".toByteArray(Charsets.ISO_8859_1))
        writeUtf16DescriptorText(descBuf, tip.name)
        descBuf.write("sampledDataTEXT".toByteArray(Charsets.ISO_8859_1))
        writeUtf16DescriptorText(descBuf, uuids[i])
    }
    val descBytes = descBuf.toByteArray()
    out.write("8BIMdesc".toByteArray(Charsets.ISO_8859_1))
    writeS32(descBytes.size)
    out.write(descBytes)
    if ((descBytes.size and 1) == 1) out.write(0)

    return out.toByteArray()
}

internal fun BrushPackCodec.encodePackBitsRowImpl(row: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(row.size)
    var i = 0
    val n = row.size
    while (i < n) {
        // Check for run >= 3
        var runLen = 1
        while (i + runLen < n && runLen < 128 && row[i + runLen] == row[i]) {
            runLen++
        }
        if (runLen >= 3) {
            out.write((1 - runLen) and 0xFF)
            out.write(row[i].toInt() and 0xFF)
            i += runLen
        } else {
            val litStart = i
            var litLen = 0
            while (i < n && litLen < 128) {
                var nextRun = 1
                while (i + nextRun < n && nextRun < 3 && row[i + nextRun] == row[i]) {
                    nextRun++
                }
                if (nextRun >= 3 && litLen > 0) break
                i++
                litLen++
            }
            out.write((litLen - 1) and 0xFF)
            out.write(row, litStart, litLen)
        }
    }
    return out.toByteArray()
}

// =========================================================================
// 2. Adobe Illustrator (.AI) & SVG Brush Parser & Illustrator Pack Writer
// =========================================================================

