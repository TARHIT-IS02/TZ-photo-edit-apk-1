package com.tzerone.tzphotoedit.engine.adobe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.Inflater
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin & Android streaming Adobe Photoshop (.PSD) binary codec.
 * Supports:
 * - Layered PSD Export (8BPS v1, 8-bit RGB/RGBA, PackBits RLE, blend modes, opacity, visibility, Unicode layer names, composite preview)
 * - Layered & Flattened PSD Import (extracts individual layers as editable ImageLayers with blend mode, opacity, position & bounds)
 */
object PsdCodec {

    private const val MAX_EXPORT_DIM = 4096
    private const val MAX_IMPORT_DIM = 8192
    private const val MAX_LAYER_PIXEL_BUDGET = 16_777_216L // 16 MP cap per decoded layer to prevent OOM on 500MB PSDs

    fun isPsdHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 26 &&
            bytes[0] == '8'.code.toByte() &&
            bytes[1] == 'B'.code.toByte() &&
            bytes[2] == 'P'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
    }

    fun isPsdMagicPrefix(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == '8'.code.toByte() &&
            bytes[1] == 'B'.code.toByte() &&
            bytes[2] == 'P'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
    }

    fun isPsdFileHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 26L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(26)
                val n = raf.read(head)
                n >= 26 && isPsdHeader(head)
            }
        }.getOrDefault(false)
    }

    // =========================================================================
    // 1. Export Project Artboard -> Layered Adobe Photoshop (.PSD)
    // =========================================================================

    fun encodeProjectToPsdBytes(
        context: Context,
        project: ProjectState,
        artboard: ArtboardState,
        requestedW: Int = artboard.width,
        requestedH: Int = artboard.height
    ): ByteArray {
        val scaleDown = min(1f, MAX_EXPORT_DIM.toFloat() / max(requestedW, requestedH).coerceAtLeast(1))
        val outW = (requestedW * scaleDown).roundToInt().coerceIn(8, MAX_EXPORT_DIM)
        val outH = (requestedH * scaleDown).roundToInt().coerceIn(8, MAX_EXPORT_DIM)

        val gMap = project.groupMap()
        val containedIds = if (project.effectiveArtboards().size > 1) {
            MultiSelectAndArtboardMath.findContainedLayerIds(artboard, project.layers)
        } else null
        val visibleLayers = project.layers.filter { layer ->
            !project.isLayerEffectivelyHidden(layer, gMap) &&
                (containedIds == null || layer.id in containedIds)
        }

        data class PsdLayerEntry(
            val name: String,
            val top: Int,
            val left: Int,
            val bottom: Int,
            val right: Int,
            val opacity: Int,
            val blendKey: String,
            val hidden: Boolean,
            val channels: List<Pair<Int, ByteArray>> // channelId (-1,0,1,2) -> compressed PackBits payload (without 2-byte compression header)
        )

        val entries = ArrayList<PsdLayerEntry>(visibleLayers.size + 1)

        // Background layer at bottom if not pure transparent
        if (artboard.background.type != BackgroundType.TRANSPARENT) {
            val bgProj = project.copy(
                layers = emptyList(),
                width = artboard.width,
                height = artboard.height,
                background = artboard.background
            )
            val bgBmp = PixelLabRenderer.exportArtboardToBitmap(
                context = context,
                project = bgProj,
                artboard = artboard,
                outWidth = outW,
                outHeight = outH,
                includeBackground = true
            )
            try {
                encodeBitmapRegionChannels(bgBmp, 0, 0, outW, outH)?.let { ch ->
                    entries.add(
                        PsdLayerEntry(
                            name = "Background",
                            top = 0,
                            left = 0,
                            bottom = outH,
                            right = outW,
                            opacity = 255,
                            blendKey = "norm",
                            hidden = false,
                            channels = ch
                        )
                    )
                }
            } finally {
                if (!bgBmp.isRecycled) bgBmp.recycle()
            }
        }

        // Individual editable layers (bottom -> top)
        val transparentAb = artboard.copy(background = BackgroundState(type = BackgroundType.TRANSPARENT))
        for (layer in visibleLayers) {
            val isolatedLayer = layer.copyBase(
                opacity = 100,
                blendMode = LayerBlendMode.NORMAL,
                hidden = false
            )
            val singleProj = project.copy(
                layers = listOf(isolatedLayer),
                background = BackgroundState(type = BackgroundType.TRANSPARENT)
            )
            val layerBmp = PixelLabRenderer.exportArtboardToBitmap(
                context = context,
                project = singleProj,
                artboard = transparentAb,
                outWidth = outW,
                outHeight = outH,
                includeBackground = false
            )
            try {
                val tight = findOpaqueBounds(layerBmp)
                if (tight != null) {
                    val (l, t, r, b) = tight
                    encodeBitmapRegionChannels(layerBmp, l, t, r, b)?.let { ch ->
                        entries.add(
                            PsdLayerEntry(
                                name = layer.name.ifBlank { "Layer" },
                                top = t,
                                left = l,
                                bottom = b,
                                right = r,
                                opacity = ((layer.opacity.coerceIn(0, 100) / 100f) * 255f).roundToInt().coerceIn(0, 255),
                                blendKey = toPsdBlendKey(layer.blendMode),
                                hidden = false,
                                channels = ch
                            )
                        )
                    }
                }
            } finally {
                if (!layerBmp.isRecycled) layerBmp.recycle()
            }
        }

        val out = ByteArrayOutputStream(65536)

        // 1. File Header (26 bytes)
        out.write("8BPS".toByteArray(Charsets.ISO_8859_1))
        writeU16BE(out, 1) // Version 1
        out.write(ByteArray(6)) // Reserved 6 zero bytes
        writeU16BE(out, 4) // 4 channels: R, G, B, A
        writeS32BE(out, outH)
        writeS32BE(out, outW)
        writeU16BE(out, 8) // 8 bits per channel
        writeU16BE(out, 3) // RGB Color Mode

        // 2. Color Mode Data Section (4 bytes)
        writeS32BE(out, 0)

        // 3. Image Resources Section (Resolution Info 8BIM 0x03ED)
        val resSection = ByteArrayOutputStream(64)
        resSection.write("8BIM".toByteArray(Charsets.ISO_8859_1))
        writeU16BE(resSection, 0x03ED) // ResolutionInfo
        writeU16BE(resSection, 0) // Pascal name "" padded to even (2 bytes)
        writeS32BE(resSection, 16) // data length
        val dpiFixed = (project.dpi.coerceIn(72f, 600f) * 65536f).roundToInt()
        writeS32BE(resSection, dpiFixed) // hRes
        writeU16BE(resSection, 1) // hResUnit = px/inch
        writeU16BE(resSection, 1) // widthUnit = inch
        writeS32BE(resSection, dpiFixed) // vRes
        writeU16BE(resSection, 1) // vResUnit = px/inch
        writeU16BE(resSection, 1) // heightUnit = inch
        val resBytes = resSection.toByteArray()
        writeS32BE(out, resBytes.size)
        out.write(resBytes)

        // 4. Layer and Mask Information Section
        if (entries.isEmpty()) {
            writeS32BE(out, 0)
        } else {
            val layerInfoBuf = ByteArrayOutputStream(65536)
            writeS16BE(layerInfoBuf, entries.size) // layer count

            // Layer records
            for (e in entries) {
                writeS32BE(layerInfoBuf, e.top)
                writeS32BE(layerInfoBuf, e.left)
                writeS32BE(layerInfoBuf, e.bottom)
                writeS32BE(layerInfoBuf, e.right)
                writeU16BE(layerInfoBuf, e.channels.size)
                for ((chId, chPayload) in e.channels) {
                    writeS16BE(layerInfoBuf, chId)
                    writeS32BE(layerInfoBuf, 2 + chPayload.size) // +2 for compression u16
                }
                layerInfoBuf.write("8BIM".toByteArray(Charsets.ISO_8859_1))
                layerInfoBuf.write(e.blendKey.toByteArray(Charsets.ISO_8859_1), 0, 4)
                layerInfoBuf.write(e.opacity and 0xFF)
                layerInfoBuf.write(0) // clipping = base
                layerInfoBuf.write(if (e.hidden) 2 else 0) // flags
                layerInfoBuf.write(0) // filler

                // Extra data: mask(0) + blending ranges(0) + Pascal name (padded to 4) + Unicode name (luni)
                val extraBuf = ByteArrayOutputStream(128)
                writeS32BE(extraBuf, 0) // layer mask data len
                writeS32BE(extraBuf, 0) // blending ranges len

                val asciiName = e.name.take(64).toByteArray(Charsets.ISO_8859_1)
                val pLen = asciiName.size.coerceAtMost(255)
                extraBuf.write(pLen)
                extraBuf.write(asciiName, 0, pLen)
                val totalPascal = 1 + pLen
                val pad4 = (4 - (totalPascal and 3)) and 3
                repeat(pad4) { extraBuf.write(0) }

                // Unicode layer name ('luni' tagged block)
                val utf16Chars = e.name.toCharArray()
                val luniDataLen = 4 + utf16Chars.size * 2
                val luniPad = if ((luniDataLen and 1) != 0) 1 else 0
                extraBuf.write("8BIMluni".toByteArray(Charsets.ISO_8859_1))
                writeS32BE(extraBuf, luniDataLen + luniPad)
                writeS32BE(extraBuf, utf16Chars.size)
                for (ch in utf16Chars) {
                    writeU16BE(extraBuf, ch.code)
                }
                repeat(luniPad) { extraBuf.write(0) }

                val extraBytes = extraBuf.toByteArray()
                writeS32BE(layerInfoBuf, extraBytes.size)
                layerInfoBuf.write(extraBytes)
            }

            // Channel image data (matching order of records & channels)
            for (e in entries) {
                for ((_, chPayload) in e.channels) {
                    writeU16BE(layerInfoBuf, 1) // compression = 1 (PackBits RLE)
                    layerInfoBuf.write(chPayload)
                }
            }

            if ((layerInfoBuf.size() and 1) != 0) layerInfoBuf.write(0)
            val layerInfoBytes = layerInfoBuf.toByteArray()

            val layerAndMaskSection = ByteArrayOutputStream(layerInfoBytes.size + 16)
            writeS32BE(layerAndMaskSection, layerInfoBytes.size)
            layerAndMaskSection.write(layerInfoBytes)
            writeS32BE(layerAndMaskSection, 0) // Global layer mask info length = 0

            val lmBytes = layerAndMaskSection.toByteArray()
            writeS32BE(out, lmBytes.size)
            out.write(lmBytes)
        }

        // 5. Image Data Section (Composite RGBA, PackBits RLE)
        val compBmp = PixelLabRenderer.exportArtboardToBitmap(
            context = context,
            project = project,
            artboard = artboard,
            outWidth = outW,
            outHeight = outH,
            includeBackground = true
        )
        try {
            writeCompositePackBitsImageData(out, compBmp)
        } finally {
            if (!compBmp.isRecycled) compBmp.recycle()
        }

        return out.toByteArray()
    }

    // =========================================================================
    // 2. Import Adobe Photoshop (.PSD) -> Editable Layered ProjectState
    // =========================================================================

    private interface PsdByteSource : Closeable {
        val length: Long
        fun readBytes(pos: Long, dst: ByteArray, dstOff: Int, len: Int): Int
        fun readRange(pos: Long, len: Int): ByteArray {
            if (len <= 0) return ByteArray(0)
            val out = ByteArray(len)
            val n = readBytes(pos, out, 0, len)
            return if (n == len) out else out.copyOf(n.coerceAtLeast(0))
        }
        fun u8(pos: Long): Int
        fun u16BE(pos: Long): Int
        fun s16BE(pos: Long): Int {
            val u = u16BE(pos)
            return if (u >= 0x8000) u - 0x10000 else u
        }
        fun s32BE(pos: Long): Int
        fun u32BE(pos: Long): Long = s32BE(pos).toLong() and 0xFFFFFFFFL
    }

    private class ByteArrayPsdSource(private val data: ByteArray) : PsdByteSource {
        override val length: Long = data.size.toLong()
        override fun readBytes(pos: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
            if (pos < 0L || pos >= data.size || len <= 0) return 0
            val p = pos.toInt()
            val avail = min(len, data.size - p)
            if (avail > 0) System.arraycopy(data, p, dst, dstOff, avail)
            return avail
        }
        override fun u8(pos: Long): Int {
            val p = pos.toInt()
            return if (p in data.indices) (data[p].toInt() and 0xFF) else 0
        }
        override fun u16BE(pos: Long): Int {
            val p = pos.toInt()
            if (p < 0 || p + 1 >= data.size) return 0
            return ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF)
        }
        override fun s32BE(pos: Long): Int {
            val p = pos.toInt()
            if (p < 0 || p + 3 >= data.size) return 0
            return ((data[p].toInt() and 0xFF) shl 24) or
                ((data[p + 1].toInt() and 0xFF) shl 16) or
                ((data[p + 2].toInt() and 0xFF) shl 8) or
                (data[p + 3].toInt() and 0xFF)
        }
        override fun close() = Unit
    }

    private class RandomAccessFilePsdSource(file: File) : PsdByteSource {
        private val raf = RandomAccessFile(file, "r")
        override val length: Long = raf.length()
        private val page = ByteArray(65536)
        private var pageStart: Long = -1L
        private var pageLen: Int = 0

        private fun ensurePage(pos: Long): Boolean {
            if (pos < 0L || pos >= length) return false
            if (pageStart >= 0L && pos >= pageStart && pos < pageStart + pageLen) {
                return true
            }
            raf.seek(pos)
            val n = raf.read(page)
            if (n <= 0) return false
            pageStart = pos
            pageLen = n
            return true
        }

        override fun readBytes(pos: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
            if (pos < 0L || pos >= length || len <= 0) return 0
            var cur = pos
            var outOff = dstOff
            var rem = min(len.toLong(), length - pos).toInt()
            var total = 0
            while (rem > 0) {
                if (rem > page.size) {
                    raf.seek(cur)
                    val n = raf.read(dst, outOff, rem)
                    if (n <= 0) break
                    cur += n
                    outOff += n
                    rem -= n
                    total += n
                } else {
                    if (!ensurePage(cur)) break
                    val inPage = (cur - pageStart).toInt()
                    val take = min(rem, pageLen - inPage)
                    if (take <= 0) break
                    System.arraycopy(page, inPage, dst, outOff, take)
                    cur += take
                    outOff += take
                    rem -= take
                    total += take
                }
            }
            return total
        }

        override fun u8(pos: Long): Int {
            if (!ensurePage(pos)) return 0
            return page[(pos - pageStart).toInt()].toInt() and 0xFF
        }

        override fun u16BE(pos: Long): Int {
            if (pos < 0L || pos + 2L > length) return 0
            if (pageStart >= 0L && pos >= pageStart && pos + 2L <= pageStart + pageLen) {
                val p = (pos - pageStart).toInt()
                return ((page[p].toInt() and 0xFF) shl 8) or (page[p + 1].toInt() and 0xFF)
            }
            val b0 = u8(pos)
            val b1 = u8(pos + 1L)
            return (b0 shl 8) or b1
        }

        override fun s32BE(pos: Long): Int {
            if (pos < 0L || pos + 4L > length) return 0
            if (pageStart >= 0L && pos >= pageStart && pos + 4L <= pageStart + pageLen) {
                val p = (pos - pageStart).toInt()
                return ((page[p].toInt() and 0xFF) shl 24) or
                    ((page[p + 1].toInt() and 0xFF) shl 16) or
                    ((page[p + 2].toInt() and 0xFF) shl 8) or
                    (page[p + 3].toInt() and 0xFF)
            }
            val b0 = u8(pos)
            val b1 = u8(pos + 1L)
            val b2 = u8(pos + 2L)
            val b3 = u8(pos + 3L)
            return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }

        override fun close() {
            runCatching { raf.close() }
        }
    }

    fun importPsdToProject(
        context: Context,
        bytes: ByteArray,
        fileName: String = "Imported.psd"
    ): ProjectState? {
        if (!isPsdHeader(bytes)) return null
        return ByteArrayPsdSource(bytes).use { src ->
            importPsdFromSource(context, src, fileName)
        }
    }

    fun importPsdFileToProject(
        context: Context,
        psdFile: File,
        fileName: String = psdFile.name
    ): ProjectState? {
        if (!isPsdFileHeader(psdFile)) return null
        return RandomAccessFilePsdSource(psdFile).use { src ->
            importPsdFromSource(context, src, fileName)
        }
    }

    private fun computeStrideForDims(w: Int, h: Int): Int {
        var step = 1
        while (step < 16) {
            val dw = max(1, w / step)
            val dh = max(1, h / step)
            if (dw <= MAX_IMPORT_DIM && dh <= MAX_IMPORT_DIM && dw.toLong() * dh.toLong() <= MAX_LAYER_PIXEL_BUDGET) {
                break
            }
            step++
        }
        return step
    }

    private fun importPsdFromSource(
        context: Context,
        src: PsdByteSource,
        fileName: String
    ): ProjectState? {
        if (src.length < 26L) return null
        val sig = src.readRange(0L, 4)
        if (sig.size < 4 || sig[0] != '8'.code.toByte() || sig[1] != 'B'.code.toByte() || sig[2] != 'P'.code.toByte() || sig[3] != 'S'.code.toByte()) {
            return null
        }
        val version = src.u16BE(4L)
        if (version != 1) return null // PSB (version 2) uses 64-bit offsets
        val docChannels = src.u16BE(12L).coerceIn(1, 56)
        val docH = src.s32BE(14L)
        val docW = src.s32BE(18L)
        val depth = src.u16BE(22L)
        val colorMode = src.u16BE(24L)
        if (docW !in 1..30000 || docH !in 1..30000) return null
        if (depth != 8 && depth != 16 && depth != 32) return null
        if (colorMode !in intArrayOf(1, 2, 3, 4, 9)) return null // Grayscale, Indexed, RGB, CMYK, Lab

        var pos = 26L
        if (pos + 4L > src.length) return null
        val colorModeLen = src.u32BE(pos)
        val colorPalette = if (colorMode == 2 && colorModeLen >= 768L && pos + 4L + 768L <= src.length) {
            src.readRange(pos + 4L, 768)
        } else null
        pos += 4L + colorModeLen

        if (pos + 4L > src.length) return null
        val imgResLen = src.u32BE(pos)
        pos += 4L + imgResLen

        if (pos + 4L > src.length) return null
        val layerMaskLen = src.u32BE(pos)
        val layerMaskStart = pos + 4L
        val layerMaskEnd = min(src.length, layerMaskStart + layerMaskLen)

        val importScale = min(1f, MAX_IMPORT_DIM.toFloat() / max(docW, docH).coerceAtLeast(1))
        val targetDocW = (docW * importScale).roundToInt().coerceIn(8, MAX_IMPORT_DIM)
        val targetDocH = (docH * importScale).roundToInt().coerceIn(8, MAX_IMPORT_DIM)

        val importedLayers = ArrayList<CanvasLayer>()
        val importDir = File(context.filesDir, "psd_imports").apply { mkdirs() }
        val stamp = System.currentTimeMillis()

        if (layerMaskLen > 4L && layerMaskStart + 4L <= layerMaskEnd) {
            val layerInfoLen = src.u32BE(layerMaskStart)
            var lp = layerMaskStart + 4L
            val layerInfoEnd = min(layerMaskEnd, lp + layerInfoLen)
            if (layerInfoLen > 0L && lp + 2L <= layerInfoEnd) {
                val rawCount = src.s16BE(lp)
                lp += 2L
                val layerCount = kotlin.math.abs(rawCount).coerceAtMost(1024)

                data class ParsedChannelMeta(val id: Int, val byteLen: Long)
                data class ParsedLayerMeta(
                    val top: Int,
                    val left: Int,
                    val bottom: Int,
                    val right: Int,
                    val channels: List<ParsedChannelMeta>,
                    val blendKey: String,
                    val opacity: Int,
                    val hidden: Boolean,
                    val name: String
                )

                val metas = ArrayList<ParsedLayerMeta>(layerCount)
                for (i in 0 until layerCount) {
                    if (lp + 18L > layerInfoEnd) break
                    val top = src.s32BE(lp)
                    val left = src.s32BE(lp + 4L)
                    val bottom = src.s32BE(lp + 8L)
                    val right = src.s32BE(lp + 12L)
                    val chCount = src.u16BE(lp + 16L).coerceIn(0, 24)
                    lp += 18L
                    val chList = ArrayList<ParsedChannelMeta>(chCount)
                    for (c in 0 until chCount) {
                        if (lp + 6L > layerInfoEnd) break
                        val chId = src.s16BE(lp)
                        val chLen = src.u32BE(lp + 2L)
                        lp += 6L
                        chList.add(ParsedChannelMeta(chId, chLen))
                    }
                    if (lp + 16L > layerInfoEnd) break
                    lp += 4L // 8BIM signature
                    val blendKey = String(src.readRange(lp, 4), Charsets.ISO_8859_1)
                    lp += 4L
                    val opacity = src.u8(lp++)
                    lp++ // clipping
                    val flags = src.u8(lp++)
                    lp++ // filler
                    val extraLen = src.u32BE(lp)
                    lp += 4L
                    val extraEnd = min(layerInfoEnd, lp + extraLen)

                    var layerName = "Layer ${i + 1}"
                    if (lp + 8L <= extraEnd) {
                        val maskLen = src.u32BE(lp)
                        var ep = min(extraEnd, lp + 4L + maskLen)
                        if (ep + 4L <= extraEnd) {
                            val blendRangesLen = src.u32BE(ep)
                            ep = min(extraEnd, ep + 4L + blendRangesLen)
                        }
                        if (ep < extraEnd) {
                            val pLen = src.u8(ep)
                            if (ep + 1L + pLen <= extraEnd && pLen > 0) {
                                layerName = String(src.readRange(ep + 1L, pLen), Charsets.ISO_8859_1).trim().ifBlank { layerName }
                            }
                            val pTotal = 1 + pLen
                            ep += pTotal + ((4 - (pTotal and 3)) and 3)
                            while (ep + 12L <= extraEnd) {
                                val blkSig = src.readRange(ep, 4)
                                if (blkSig.size == 4 && blkSig[0] == '8'.code.toByte() && blkSig[1] == 'B'.code.toByte() &&
                                    blkSig[2] == 'I'.code.toByte() && blkSig[3] == 'M'.code.toByte()
                                ) {
                                    val tag = String(src.readRange(ep + 4L, 4), Charsets.ISO_8859_1)
                                    val tLen = src.u32BE(ep + 8L)
                                    val tStart = ep + 12L
                                    if (tag == "luni" && tLen >= 4L && tStart + tLen <= extraEnd) {
                                        val uChars = src.s32BE(tStart)
                                        if (uChars in 1..256 && tStart + 4L + uChars * 2L <= extraEnd) {
                                            val sb = StringBuilder(uChars)
                                            for (ci in 0 until uChars) {
                                                val code = src.u16BE(tStart + 4L + ci * 2L)
                                                if (code != 0) sb.append(code.toChar())
                                            }
                                            val uni = sb.toString().trim()
                                            if (uni.isNotBlank()) layerName = uni
                                        }
                                    }
                                    val paddedLen = (tLen + 1L) and 1L.inv()
                                    ep = tStart + max(tLen, paddedLen)
                                } else {
                                    break
                                }
                            }
                        }
                    }
                    lp = extraEnd
                    metas.add(
                        ParsedLayerMeta(
                            top = top,
                            left = left,
                            bottom = bottom,
                            right = right,
                            channels = chList,
                            blendKey = blendKey,
                            opacity = opacity,
                            hidden = (flags and 2) != 0,
                            name = layerName
                        )
                    )
                }

                // Decode channel pixels one layer at a time so heap stays bounded even for 500 MB PSDs
                for ((idx, m) in metas.withIndex()) {
                    val w = m.right - m.left
                    val h = m.bottom - m.top
                    val step = if (w > 0 && h > 0) computeStrideForDims(w, h) else 1
                    val decW = if (w > 0) max(1, w / step) else 0
                    val decH = if (h > 0) max(1, h / step) else 0
                    var ch0: ByteArray? = null
                    var ch1: ByteArray? = null
                    var ch2: ByteArray? = null
                    var ch3: ByteArray? = null
                    var aBytes: ByteArray? = null

                    for (ch in m.channels) {
                        val chStart = lp
                        val chEnd = min(layerInfoEnd, lp + ch.byteLen)
                        lp = chEnd
                        if (w <= 0 || h <= 0 || w > 30000 || h > 30000 || chEnd - chStart < 2L) continue
                        if (ch.id !in -1..3) continue
                        val comp = src.u16BE(chStart)
                        val decoded = decodeChannelPixelsFromSource(
                            src = src,
                            dataOff = chStart + 2L,
                            chEnd = chEnd,
                            w = w,
                            h = h,
                            step = step,
                            decW = decW,
                            decH = decH,
                            comp = comp,
                            depth = depth
                        )
                        if (decoded != null) {
                            when (ch.id) {
                                0 -> ch0 = decoded
                                1 -> ch1 = decoded
                                2 -> ch2 = decoded
                                3 -> ch3 = decoded
                                -1 -> aBytes = decoded
                            }
                        }
                    }

                    if (decW > 0 && decH > 0 && ch0 != null) {
                        val bmp = if (colorMode == 4 && ch1 != null && ch2 != null && ch3 != null) {
                            buildCmykLayerBitmap(decW, decH, ch0, ch1, ch2, ch3, aBytes)
                        } else if (colorMode == 2 && colorPalette != null) {
                            buildIndexedLayerBitmap(decW, decH, ch0, colorPalette, aBytes)
                        } else if (colorMode == 9 && ch1 != null && ch2 != null) {
                            buildLabLayerBitmap(decW, decH, ch0, ch1, ch2, aBytes)
                        } else {
                            val gArr = ch1 ?: ch0
                            val bArr = ch2 ?: ch0
                            buildLayerBitmap(decW, decH, ch0, gArr, bArr, aBytes)
                        }
                        ch0 = null; ch1 = null; ch2 = null; ch3 = null; aBytes = null
                        if (bmp != null) {
                            val savedFile = File(importDir, "psd_${stamp}_$idx.png")
                            val savedOk = runCatching {
                                val targetLw = max(1, (w * importScale).roundToInt())
                                val targetLh = max(1, (h * importScale).roundToInt())
                                val scaledBmp = if (bmp.width != targetLw || bmp.height != targetLh) {
                                    Bitmap.createScaledBitmap(bmp, targetLw, targetLh, true).also {
                                        if (it !== bmp && !bmp.isRecycled) bmp.recycle()
                                    }
                                } else bmp
                                try {
                                    FileOutputStream(savedFile).use { fos ->
                                        scaledBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                    }
                                } finally {
                                    if (!scaledBmp.isRecycled) scaledBmp.recycle()
                                }
                                true
                            }.getOrDefault(false)
                            if (savedOk) {
                                val cx = (m.left + w * 0.5f) * importScale
                                val cy = (m.top + h * 0.5f) * importScale
                                val lw = max(4f, w * importScale)
                                val lh = max(4f, h * importScale)
                                importedLayers.add(
                                    ImageLayer(
                                        id = "img_psd_${stamp}_${MediaImportHelper.nextSequenceId()}_$idx",
                                        name = m.name,
                                        x = cx,
                                        y = cy,
                                        width = lw,
                                        height = lh,
                                        opacity = ((m.opacity / 255f) * 100f).roundToInt().coerceIn(0, 100),
                                        hidden = m.hidden,
                                        blendMode = fromPsdBlendKey(m.blendKey),
                                        uriString = savedFile.absolutePath
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        // Fallback: if no layers were extracted (flattened PSD), decode composite Image Data section from source
        if (importedLayers.isEmpty() && layerMaskEnd + 2L <= src.length) {
            val comp = src.u16BE(layerMaskEnd)
            val compositeBmp = decodeCompositeImageDataFromSource(
                src = src,
                dataOff = layerMaskEnd + 2L,
                w = docW,
                h = docH,
                channels = docChannels,
                colorMode = colorMode,
                comp = comp,
                depth = depth,
                palette = colorPalette
            )
            if (compositeBmp != null) {
                val savedFile = File(importDir, "psd_${stamp}_flat.png")
                val scaledBmp = if (compositeBmp.width != targetDocW || compositeBmp.height != targetDocH) {
                    Bitmap.createScaledBitmap(compositeBmp, targetDocW, targetDocH, true).also {
                        if (it !== compositeBmp && !compositeBmp.isRecycled) compositeBmp.recycle()
                    }
                } else compositeBmp
                try {
                    runCatching {
                        FileOutputStream(savedFile).use { fos ->
                            scaledBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                        }
                    }
                } finally {
                    if (!scaledBmp.isRecycled) scaledBmp.recycle()
                }
                importedLayers.add(
                    ImageLayer(
                        id = "img_psd_${stamp}_${MediaImportHelper.nextSequenceId()}_flat",
                        name = "PSD Composite",
                        x = targetDocW * 0.5f,
                        y = targetDocH * 0.5f,
                        width = targetDocW.toFloat(),
                        height = targetDocH.toFloat(),
                        uriString = savedFile.absolutePath
                    )
                )
            }
        }

        if (importedLayers.isEmpty()) return null
        val projName = fileName.substringBeforeLast('.').ifBlank { "PSD Design" }
        val ab = ArtboardState(
            id = "ab_main",
            name = projName,
            x = 0f,
            y = 0f,
            width = targetDocW,
            height = targetDocH,
            background = BackgroundState(type = BackgroundType.TRANSPARENT)
        )
        return ProjectState(
            id = "prj_psd_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = projName,
            width = targetDocW,
            height = targetDocH,
            background = ab.background,
            effects = com.tzerone.tzphotoedit.model.EffectsState(vignetteEnabled = false),
            layers = importedLayers,
            artboards = listOf(ab),
            activeArtboardId = ab.id
        )
    }

    // =========================================================================
    // Helpers: Pixel Packing, PackBits RLE, Blend Modes, Big-Endian IO
    // =========================================================================

    private fun findOpaqueBounds(bmp: Bitmap): IntArray? {
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) > 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return intArrayOf(minX, minY, maxX + 1, maxY + 1)
    }

    private fun encodeBitmapRegionChannels(
        bmp: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int
    ): List<Pair<Int, ByteArray>>? {
        val w = right - left
        val h = bottom - top
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, left, top, w, h)

        val alphaStream = ByteArrayOutputStream(w * h / 2 + h * 2)
        val rStream = ByteArrayOutputStream(w * h / 2 + h * 2)
        val gStream = ByteArrayOutputStream(w * h / 2 + h * 2)
        val bStream = ByteArrayOutputStream(w * h / 2 + h * 2)

        val aRow = ByteArray(w)
        val rRow = ByteArray(w)
        val gRow = ByteArray(w)
        val bRow = ByteArray(w)

        val aRows = ArrayList<ByteArray>(h)
        val rRows = ArrayList<ByteArray>(h)
        val gRows = ArrayList<ByteArray>(h)
        val bRows = ArrayList<ByteArray>(h)

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) {
                val c = pixels[rowOff + x]
                aRow[x] = ((c ushr 24) and 0xFF).toByte()
                rRow[x] = ((c ushr 16) and 0xFF).toByte()
                gRow[x] = ((c ushr 8) and 0xFF).toByte()
                bRow[x] = (c and 0xFF).toByte()
            }
            aRows.add(encodePackBitsRow(aRow))
            rRows.add(encodePackBitsRow(rRow))
            gRows.add(encodePackBitsRow(gRow))
            bRows.add(encodePackBitsRow(bRow))
        }

        fun packChannel(rows: List<ByteArray>, dst: ByteArrayOutputStream): ByteArray {
            for (r in rows) writeU16BE(dst, r.size)
            for (r in rows) dst.write(r)
            return dst.toByteArray()
        }

        return listOf(
            -1 to packChannel(aRows, alphaStream),
            0 to packChannel(rRows, rStream),
            1 to packChannel(gRows, gStream),
            2 to packChannel(bRows, bStream)
        )
    }

    private fun writeCompositePackBitsImageData(out: ByteArrayOutputStream, bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        writeU16BE(out, 1) // PackBits RLE

        val rRows = ArrayList<ByteArray>(h)
        val gRows = ArrayList<ByteArray>(h)
        val bRows = ArrayList<ByteArray>(h)
        val aRows = ArrayList<ByteArray>(h)

        val rRow = ByteArray(w)
        val gRow = ByteArray(w)
        val bRow = ByteArray(w)
        val aRow = ByteArray(w)

        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val c = pixels[off + x]
                rRow[x] = ((c ushr 16) and 0xFF).toByte()
                gRow[x] = ((c ushr 8) and 0xFF).toByte()
                bRow[x] = (c and 0xFF).toByte()
                aRow[x] = ((c ushr 24) and 0xFF).toByte()
            }
            rRows.add(encodePackBitsRow(rRow))
            gRows.add(encodePackBitsRow(gRow))
            bRows.add(encodePackBitsRow(bRow))
            aRows.add(encodePackBitsRow(aRow))
        }

        // In composite Image Data, ALL scanline byte counts for all channels come first!
        for (r in rRows) writeU16BE(out, r.size)
        for (r in gRows) writeU16BE(out, r.size)
        for (r in bRows) writeU16BE(out, r.size)
        for (r in aRows) writeU16BE(out, r.size)

        for (r in rRows) out.write(r)
        for (r in gRows) out.write(r)
        for (r in bRows) out.write(r)
        for (r in aRows) out.write(r)
    }

    private fun extractStridedSampleFromRow(row: ByteArray, col: Int, bps: Int): Byte {
        return when (bps) {
            4 -> {
                val off = col * 4
                if (off + 3 >= row.size) 0 else {
                    val bits = ((row[off].toInt() and 0xFF) shl 24) or
                        ((row[off + 1].toInt() and 0xFF) shl 16) or
                        ((row[off + 2].toInt() and 0xFF) shl 8) or
                        (row[off + 3].toInt() and 0xFF)
                    val f = Float.fromBits(bits)
                    if (f.isFinite()) (f.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte() else 0
                }
            }
            2 -> {
                val off = col * 2
                if (off < row.size) row[off] else 0
            }
            else -> if (col < row.size) row[col] else 0
        }
    }

    private fun decodeZipChannelFromSource(
        src: PsdByteSource,
        dataOff: Long,
        chEnd: Long,
        w: Int,
        h: Int,
        step: Int,
        decW: Int,
        decH: Int,
        bytesPerSample: Int,
        withPrediction: Boolean
    ): ByteArray? {
        val rowBytes = w * bytesPerSample
        val rowBuf = ByteArray(rowBytes)
        val out = ByteArray(decW * decH)
        val inBuf = ByteArray(65536)
        val inflater = Inflater()
        var srcPos = dataOff
        try {
            var y = 0
            var rowFill = 0
            while (y < h) {
                if (inflater.needsInput()) {
                    val rem = (chEnd - srcPos).coerceAtMost(inBuf.size.toLong()).toInt()
                    if (rem <= 0) break
                    val read = src.readBytes(srcPos, inBuf, 0, rem)
                    if (read <= 0) break
                    srcPos += read
                    inflater.setInput(inBuf, 0, read)
                }
                val n = inflater.inflate(rowBuf, rowFill, rowBytes - rowFill)
                if (n > 0) {
                    rowFill += n
                    if (rowFill == rowBytes) {
                        if (withPrediction) {
                            if (bytesPerSample == 1) {
                                var acc = 0
                                for (x in 0 until w) {
                                    acc = (acc + (rowBuf[x].toInt() and 0xFF)) and 0xFF
                                    rowBuf[x] = acc.toByte()
                                }
                            } else if (bytesPerSample == 2) {
                                var acc = 0
                                for (x in 0 until w) {
                                    val p = x * 2
                                    val delta = ((rowBuf[p].toInt() and 0xFF) shl 8) or (rowBuf[p + 1].toInt() and 0xFF)
                                    acc = (acc + delta) and 0xFFFF
                                    rowBuf[p] = (acc ushr 8).toByte()
                                    rowBuf[p + 1] = (acc and 0xFF).toByte()
                                }
                            }
                        }
                        if (y % step == 0) {
                            val dy = y / step
                            if (dy < decH) {
                                val dstRow = dy * decW
                                for (dx in 0 until decW) {
                                    out[dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bytesPerSample)
                                }
                            }
                        }
                        rowFill = 0
                        y++
                    }
                } else if (inflater.finished() || inflater.needsDictionary()) {
                    break
                }
            }
        } catch (_: Throwable) {
            return null
        } finally {
            inflater.end()
        }
        return out
    }

    private fun decodeChannelPixelsFromSource(
        src: PsdByteSource,
        dataOff: Long,
        chEnd: Long,
        w: Int,
        h: Int,
        step: Int,
        decW: Int,
        decH: Int,
        comp: Int,
        depth: Int = 8
    ): ByteArray? {
        val bps = when (depth) { 32 -> 4; 16 -> 2; else -> 1 }
        val rowBytes = w * bps
        if (comp == 0) {
            val out = ByteArray(decW * decH)
            val rowBuf = ByteArray(rowBytes)
            var pos = dataOff
            for (y in 0 until h) {
                val avail = min(rowBytes.toLong(), chEnd - pos).toInt()
                if (avail <= 0) break
                val n = src.readBytes(pos, rowBuf, 0, avail)
                pos += rowBytes.toLong()
                if (n <= 0) break
                if (y % step == 0) {
                    val dy = y / step
                    if (dy < decH) {
                        val dstRow = dy * decW
                        for (dx in 0 until decW) {
                            out[dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                        }
                    }
                }
            }
            return out
        }
        if (comp == 1) {
            if (dataOff + h * 2L > chEnd) return null
            val rowLens = IntArray(h) { y -> src.u16BE(dataOff + y * 2L) }
            var curPos = dataOff + h * 2L
            val out = ByteArray(decW * decH)
            val rowBuf = ByteArray(rowBytes)
            var maxRLen = 256
            for (l in rowLens) if (l > maxRLen) maxRLen = l
            val packBuf = ByteArray(maxRLen.coerceAtMost(rowBytes * 2 + 256))
            for (y in 0 until h) {
                val rLen = rowLens[y]
                if (curPos + rLen > chEnd) break
                if (y % step == 0) {
                    val dy = y / step
                    if (dy < decH && rLen > 0) {
                        val packed = if (rLen <= packBuf.size) packBuf else ByteArray(rLen)
                        val got = src.readBytes(curPos, packed, 0, rLen)
                        java.util.Arrays.fill(rowBuf, 0.toByte())
                        decodePackBitsRow(packed, 0, got, rowBuf, 0, rowBytes)
                        val dstRow = dy * decW
                        for (dx in 0 until decW) {
                            out[dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                        }
                    }
                }
                curPos += rLen.toLong()
            }
            return out
        }
        if (comp == 2 || comp == 3) {
            return decodeZipChannelFromSource(src, dataOff, chEnd, w, h, step, decW, decH, bps, withPrediction = (comp == 3))
        }
        return null
    }

    private fun decodeCompositeImageDataFromSource(
        src: PsdByteSource,
        dataOff: Long,
        w: Int,
        h: Int,
        channels: Int,
        colorMode: Int,
        comp: Int,
        depth: Int = 8,
        palette: ByteArray? = null
    ): Bitmap? {
        if (w <= 0 || h <= 0 || w > 30000 || h > 30000) return null
        val chCount = channels.coerceIn(1, 5)
        val step = computeStrideForDims(w, h)
        val decW = max(1, w / step)
        val decH = max(1, h / step)
        val bps = when (depth) { 32 -> 4; 16 -> 2; else -> 1 }
        val rowBytes = w * bps
        val planeRawSize = rowBytes.toLong() * h.toLong()
        val planes = Array(chCount) { ByteArray(decW * decH) }

        if (comp == 0) {
            val rowBuf = ByteArray(rowBytes)
            var p = dataOff
            for (c in 0 until chCount) {
                var rPos = p
                for (y in 0 until h) {
                    val avail = min(rowBytes.toLong(), src.length - rPos).toInt()
                    if (avail <= 0) break
                    val got = src.readBytes(rPos, rowBuf, 0, avail)
                    rPos += rowBytes.toLong()
                    if (got <= 0) break
                    if (y % step == 0) {
                        val dy = y / step
                        if (dy < decH) {
                            val dstRow = dy * decW
                            for (dx in 0 until decW) {
                                planes[c][dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                            }
                        }
                    }
                }
                p += planeRawSize
            }
        } else if (comp == 1) {
            val totalRows = channels * h
            if (dataOff + totalRows * 2L > src.length) return null
            val rowLens = IntArray(totalRows) { idx -> src.u16BE(dataOff + idx * 2L) }
            var curPos = dataOff + totalRows * 2L
            val rowBuf = ByteArray(rowBytes)
            val packBuf = ByteArray(rowBytes * 2 + 256)
            for (c in 0 until channels) {
                for (y in 0 until h) {
                    val rLen = rowLens[c * h + y]
                    if (curPos + rLen > src.length) break
                    if (c < chCount && y % step == 0) {
                        val dy = y / step
                        if (dy < decH && rLen > 0) {
                            val packed = if (rLen <= packBuf.size) packBuf else ByteArray(rLen)
                            val got = src.readBytes(curPos, packed, 0, rLen)
                            java.util.Arrays.fill(rowBuf, 0.toByte())
                            decodePackBitsRow(packed, 0, got, rowBuf, 0, rowBytes)
                            val dstRow = dy * decW
                            for (dx in 0 until decW) {
                                planes[c][dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                            }
                        }
                    }
                    curPos += rLen.toLong()
                }
            }
        } else if (comp == 2 || comp == 3) {
            val rowBuf = ByteArray(rowBytes)
            val inBuf = ByteArray(65536)
            val inflater = Inflater()
            var srcPos = dataOff
            try {
                for (c in 0 until chCount) {
                    var y = 0
                    var rowFill = 0
                    while (y < h) {
                        if (inflater.needsInput()) {
                            val rem = (src.length - srcPos).coerceAtMost(inBuf.size.toLong()).toInt()
                            if (rem <= 0) break
                            val read = src.readBytes(srcPos, inBuf, 0, rem)
                            if (read <= 0) break
                            srcPos += read
                            inflater.setInput(inBuf, 0, read)
                        }
                        val n = inflater.inflate(rowBuf, rowFill, rowBytes - rowFill)
                        if (n > 0) {
                            rowFill += n
                            if (rowFill == rowBytes) {
                                if (y % step == 0) {
                                    val dy = y / step
                                    if (dy < decH) {
                                        val dstRow = dy * decW
                                        for (dx in 0 until decW) {
                                            planes[c][dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                                        }
                                    }
                                }
                                rowFill = 0
                                y++
                            }
                        } else if (inflater.finished() || inflater.needsDictionary()) {
                            break
                        }
                    }
                }
            } catch (_: Throwable) {
                return null
            } finally {
                inflater.end()
            }
        } else {
            return null
        }

        if (colorMode == 2 && palette != null) {
            val a = if (chCount >= 2) planes[1] else null
            return buildIndexedLayerBitmap(decW, decH, planes[0], palette, a)
        }
        if (colorMode == 9 && chCount >= 3) {
            val a = if (chCount >= 4) planes[3] else null
            return buildLabLayerBitmap(decW, decH, planes[0], planes[1], planes[2], a)
        }
        if (colorMode == 4 && chCount >= 4) {
            val a = if (chCount >= 5) planes[4] else null
            return buildCmykLayerBitmap(decW, decH, planes[0], planes[1], planes[2], planes[3], a)
        }
        val r = planes[0]
        val g = if (colorMode == 1 || chCount < 3) planes[0] else planes[1]
        val b = if (colorMode == 1 || chCount < 3) planes[0] else planes[2]
        val a = if (colorMode == 3 && chCount >= 4) planes[3] else if (colorMode == 1 && chCount >= 2) planes[1] else null
        return buildLayerBitmap(decW, decH, r, g, b, a)
    }

    private fun buildCmykLayerBitmap(
        w: Int,
        h: Int,
        cArr: ByteArray,
        mArr: ByteArray,
        yArr: ByteArray,
        kArr: ByteArray,
        aArr: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val av = if (aArr != null) (aArr[i].toInt() and 0xFF) else 255
            // Photoshop stores CMYK channels inverted (255 = 0% ink, 0 = 100% ink)
            val c = (cArr[i].toInt() and 0xFF) / 255f
            val m = (mArr[i].toInt() and 0xFF) / 255f
            val y = (yArr[i].toInt() and 0xFF) / 255f
            val k = (kArr[i].toInt() and 0xFF) / 255f
            val rv = (c * k * 255f).roundToInt().coerceIn(0, 255)
            val gv = (m * k * 255f).roundToInt().coerceIn(0, 255)
            val bv = (y * k * 255f).roundToInt().coerceIn(0, 255)
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching {
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    private fun buildLayerBitmap(
        w: Int,
        h: Int,
        r: ByteArray,
        g: ByteArray,
        b: ByteArray,
        a: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val av = if (a != null) (a[i].toInt() and 0xFF) else 255
            val rv = r[i].toInt() and 0xFF
            val gv = g[i].toInt() and 0xFF
            val bv = b[i].toInt() and 0xFF
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching {
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    private fun encodePackBitsRow(row: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(row.size)
        var i = 0
        val n = row.size
        while (i < n) {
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

    private fun decodePackBitsRow(
        src: ByteArray,
        srcStart: Int,
        srcEnd: Int,
        dst: ByteArray,
        dstStart: Int,
        width: Int
    ) {
        var p = srcStart
        var outIdx = 0
        while (p < srcEnd && outIdx < width) {
            val n = src[p++].toInt() // signed -128..127
            if (n in 0..127) {
                val count = n + 1
                val avail = min(count, min(srcEnd - p, width - outIdx))
                if (avail > 0) {
                    System.arraycopy(src, p, dst, dstStart + outIdx, avail)
                }
                p += count
                outIdx += avail
            } else if (n in -127..-1) {
                if (p >= srcEnd) break
                val rep = src[p++]
                val count = 1 - n
                val avail = min(count, width - outIdx)
                for (k in 0 until avail) {
                    dst[dstStart + outIdx + k] = rep
                }
                outIdx += avail
            }
        }
    }

    private fun toPsdBlendKey(mode: LayerBlendMode): String = when (mode) {
        LayerBlendMode.NORMAL -> "norm"
        LayerBlendMode.MULTIPLY -> "mul "
        LayerBlendMode.SCREEN -> "scrn"
        LayerBlendMode.OVERLAY -> "over"
        LayerBlendMode.DARKEN -> "dark"
        LayerBlendMode.LIGHTEN -> "lite"
        LayerBlendMode.ADD -> "lddg"
        LayerBlendMode.COLOR_DODGE -> "div "
        LayerBlendMode.COLOR_BURN -> "idiv"
        LayerBlendMode.SOFT_LIGHT -> "sLit"
        LayerBlendMode.HARD_LIGHT -> "hLit"
        LayerBlendMode.DIFFERENCE -> "diff"
        LayerBlendMode.EXCLUSION -> "smud"
        LayerBlendMode.HUE -> "hue "
        LayerBlendMode.SATURATION -> "sat "
        LayerBlendMode.COLOR -> "colr"
        LayerBlendMode.LUMINOSITY -> "lum "
    }

    private fun fromPsdBlendKey(key: String): LayerBlendMode = when (key.lowercase(Locale.ROOT)) {
        "mul " -> LayerBlendMode.MULTIPLY
        "scrn" -> LayerBlendMode.SCREEN
        "over" -> LayerBlendMode.OVERLAY
        "dark" -> LayerBlendMode.DARKEN
        "lite" -> LayerBlendMode.LIGHTEN
        "lddg" -> LayerBlendMode.ADD
        "div " -> LayerBlendMode.COLOR_DODGE
        "idiv" -> LayerBlendMode.COLOR_BURN
        "slit" -> LayerBlendMode.SOFT_LIGHT
        "hlit" -> LayerBlendMode.HARD_LIGHT
        "diff" -> LayerBlendMode.DIFFERENCE
        "smud" -> LayerBlendMode.EXCLUSION
        "hue " -> LayerBlendMode.HUE
        "sat " -> LayerBlendMode.SATURATION
        "colr" -> LayerBlendMode.COLOR
        "lum " -> LayerBlendMode.LUMINOSITY
        else -> LayerBlendMode.NORMAL
    }

    private fun writeU16BE(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeS16BE(out: ByteArrayOutputStream, v: Int) = writeU16BE(out, v)

    private fun writeS32BE(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun buildIndexedLayerBitmap(
        w: Int,
        h: Int,
        idxArr: ByteArray,
        palette: ByteArray,
        aArr: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val idx = idxArr[i].toInt() and 0xFF
            val rv = palette[idx].toInt() and 0xFF
            val gv = palette[256 + idx].toInt() and 0xFF
            val bv = palette[512 + idx].toInt() and 0xFF
            val av = if (aArr != null) (aArr[i].toInt() and 0xFF) else 255
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
    }

    private fun buildLabLayerBitmap(
        w: Int,
        h: Int,
        lArr: ByteArray,
        aChArr: ByteArray,
        bChArr: ByteArray,
        alphaArr: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val l = (lArr[i].toInt() and 0xFF) * 100.0 / 255.0
            val a = (aChArr[i].toInt() and 0xFF) - 128.0
            val b = (bChArr[i].toInt() and 0xFF) - 128.0
            val fy = (l + 16.0) / 116.0
            val fx = a / 500.0 + fy
            val fz = fy - b / 200.0
            fun fInv(t: Double) = if (t > 0.20689655) t * t * t else (t - 16.0 / 116.0) / 7.787
            val x = 0.95047 * fInv(fx)
            val y = 1.00000 * fInv(fy)
            val z = 1.08883 * fInv(fz)
            fun gamma(u: Double): Int {
                val c = if (u <= 0.0031308) 12.92 * u else 1.055 * Math.pow(u, 1.0 / 2.4) - 0.055
                return (c.coerceIn(0.0, 1.0) * 255.0).roundToInt().coerceIn(0, 255)
            }
            val rv = gamma(3.2406 * x - 1.5372 * y - 0.4986 * z)
            val gv = gamma(-0.9689 * x + 1.8758 * y + 0.0415 * z)
            val bv = gamma(0.0557 * x - 0.2040 * y + 1.0570 * z)
            val av = if (alphaArr != null) (alphaArr[i].toInt() and 0xFF) else 255
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
    }
}
