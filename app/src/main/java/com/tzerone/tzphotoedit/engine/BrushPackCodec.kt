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

/**
 * Offline binary & vector codecs for Brush Import/Export:
 * - Adobe Photoshop .abr (v1, v2, v6+ 8BIM samp/desc + PackBits RLE)
 * - Adobe Illustrator .ai (PDF streams / FlateDecode / vector paths / embedded images, PostScript, embedded SVG)
 * - Standard .svg vector brushes (via SvgVectorCodec)
 * - Illustrator Brush Pack .zip (vector .svg + .png + manifest.json)
 * - Native TZ .brushpack (manifest.json + PNG alpha tips)
 */
object BrushPackCodec {

    const val MAX_TIP_DIM = 512
    const val MAX_RAW_ABR_DIM = 4096
    const val MAX_BRUSHES_PER_FILE = 120
    const val MAX_INPUT_BYTES = 64 * 1024 * 1024

    data class ImportedBrushTip(
        val idHint: String,
        val name: String,
        val width: Int,
        val height: Int,
        val alphaBytes: ByteArray,
        val spacing: Float = 0.18f,
        val hardness: Int = 85,
        val rot: Boolean = false,
        val sourceFormat: String = "custom"
    )

    data class BrushParseResult(
        val brushes: List<ImportedBrushTip>,
        val warnings: List<String> = emptyList(),
        val detectedFormat: String = ""
    )

    interface PngCodecDelegate {
        fun decodePngToAlpha(bytes: ByteArray, maxDim: Int = MAX_TIP_DIM): Triple<Int, Int, ByteArray>?
        fun encodeAlphaToPng(width: Int, height: Int, alphaBytes: ByteArray): ByteArray?
    }

    fun parseAnyBrushFile(
        fileName: String,
        bytes: ByteArray,
        pngCodec: PngCodecDelegate? = null
    ): BrushParseResult {
        if (bytes.isEmpty()) {
            return BrushParseResult(emptyList(), listOf("$fileName: File is empty"))
        }
        if (bytes.size > MAX_INPUT_BYTES) {
            return BrushParseResult(emptyList(), listOf("$fileName: File exceeds 48 MB safety limit"))
        }
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val headerStr = String(bytes, 0, min(bytes.size, 64), Charsets.ISO_8859_1)

        val isRasterImage = ext in setOf("png", "jpg", "jpeg", "webp") || isLikelyRasterImage(bytes)
        return when {
            ext == "abr" || isLikelyAbr(bytes) -> parseAbr(bytes, fileName)
            ext == "brushpack" -> parseBrushPackZip(bytes, fileName, pngCodec)
            ext == "zip" || isZipHeader(bytes) -> parseZipBrushArchive(bytes, fileName, pngCodec)
            ext == "svg" || headerStr.contains("<svg", ignoreCase = true) || headerStr.contains("<?xml", ignoreCase = true) ->
                parseSvgBrushes(String(bytes, Charsets.UTF_8), fileName.substringBeforeLast('.'), "svg")
            isRasterImage && pngCodec != null -> {
                val decoded = pngCodec.decodePngToAlpha(bytes, MAX_TIP_DIM)
                if (decoded != null) {
                    val stem = fileName.substringBeforeLast('.').ifBlank { "Image Brush" }
                    BrushParseResult(
                        listOf(
                            ImportedBrushTip(
                                idHint = "img_${stem.hashCode()}",
                                name = stem,
                                width = decoded.first,
                                height = decoded.second,
                                alphaBytes = decoded.third,
                                spacing = 0.18f,
                                hardness = 90,
                                sourceFormat = ext.ifBlank { "png" }
                            )
                        ),
                        emptyList(),
                        ext.ifBlank { "png" }
                    )
                } else {
                    BrushParseResult(emptyList(), listOf("$fileName: Could not decode image brush"))
                }
            }
            else -> BrushParseResult(emptyList(), listOf("$fileName: Unsupported brush file format"))
        }
    }

    internal fun isZipHeader(b: ByteArray): Boolean =
        b.size >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte() &&
            (b[2] == 0x03.toByte() || b[2] == 0x05.toByte())

    internal fun isLikelyRasterImage(b: ByteArray): Boolean {
        if (b.size < 12) return false
        if (b[0] == 0x89.toByte() && b[1] == 0x50.toByte() && b[2] == 0x4E.toByte() && b[3] == 0x47.toByte()) return true
        if (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()) return true
        if (b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() && b[2] == 'F'.code.toByte() && b[3] == 'F'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte() && b[10] == 'B'.code.toByte() && b[11] == 'P'.code.toByte()
        ) return true
        return false
    }

    internal fun isLikelyAbr(b: ByteArray): Boolean {
        if (b.size < 8) return false
        val ver = u16BE(b, 0)
        val subOrCount = u16BE(b, 2)
        if ((ver == 1 || ver == 2) && subOrCount in 1..4096) return true
        if (ver in 6..10 && b.size >= 12 &&
            b[4] == '8'.code.toByte() && b[5] == 'B'.code.toByte() &&
            b[6] == 'I'.code.toByte() && b[7] == 'M'.code.toByte()
        ) {
            return true
        }
        val scanLimit = min(b.size - 8, 512)
        for (i in 0..scanLimit) {
            if (b[i] == '8'.code.toByte() && b[i + 1] == 'B'.code.toByte() &&
                b[i + 2] == 'I'.code.toByte() && b[i + 3] == 'M'.code.toByte() &&
                ((b[i + 4] == 's'.code.toByte() && b[i + 5] == 'a'.code.toByte() && b[i + 6] == 'm'.code.toByte() && b[i + 7] == 'p'.code.toByte()) ||
                 (b[i + 4] == 'd'.code.toByte() && b[i + 5] == 'e'.code.toByte() && b[i + 6] == 's'.code.toByte() && b[i + 7] == 'c'.code.toByte()))
            ) {
                return true
            }
        }
        return false
    }

    // =========================================================================
    // 1. Adobe Photoshop .ABR Parser & Exporter (v1, v2, v6+)
    // =========================================================================

    fun parseAbr(bytes: ByteArray, fileName: String = "brushes.abr"): BrushParseResult = parseAbrImpl(bytes, fileName)
    internal fun parseAbrV1V2(
        bytes: ByteArray,
        version: Int,
        countRaw: Int,
        baseStem: String
    ): BrushParseResult = parseAbrV1V2Impl(bytes, version, countRaw, baseStem)
    internal data class AbrDescEntry(
        val name: String,
        val sampledId: String?,
        val spacing: Float?,
        val hardness: Int?
    )
    internal fun parseAbrV6Plus(
        bytes: ByteArray,
        subVersion: Int,
        baseStem: String
    ): BrushParseResult = parseAbrV6PlusImpl(bytes, subVersion, baseStem)
    internal fun parseAbrV6SampRecord(
        bytes: ByteArray,
        recStart: Int,
        recEnd: Int,
        subVersion: Int
    ): Triple<Int, Int, ByteArray>? = parseAbrV6SampRecordImpl(bytes, recStart, recEnd, subVersion)
    internal fun tryDecodeAbrV6AtOffset(
        bytes: ByteArray,
        boundsOff: Int,
        recEnd: Int
    ): Triple<Int, Int, ByteArray>? = tryDecodeAbrV6AtOffsetImpl(bytes, boundsOff, recEnd)
    internal fun decodeAbrSamplePixels(
        bytes: ByteArray,
        dataOff: Int,
        recEnd: Int,
        w: Int,
        h: Int,
        depth: Int,
        comp: Int
    ): ByteArray? = decodeAbrSamplePixelsImpl(bytes, dataOff, recEnd, w, h, depth, comp)
    internal fun extractAbrV6DescMetadata(desc: ByteArray): List<AbrDescEntry> = extractAbrV6DescMetadataImpl(desc)
    fun encodeAbrBytes(tips: List<ImportedBrushTip>): ByteArray = encodeAbrBytesImpl(tips)
    internal fun encodePackBitsRow(row: ByteArray): ByteArray = encodePackBitsRowImpl(row)
    fun parseSvgBrushes(
        svgMarkup: String,
        fallbackName: String = "SVG Brush",
        sourceFormat: String = "svg"
    ): BrushParseResult = parseSvgBrushesImpl(svgMarkup, fallbackName, sourceFormat)
    fun encodeIllustratorZip(
        tips: List<ImportedBrushTip>,
        pngCodec: PngCodecDelegate
    ): ByteArray = encodeIllustratorZipImpl(tips, pngCodec)
    fun encodeBrushPackBytes(
        tips: List<ImportedBrushTip>,
        pngCodec: PngCodecDelegate
    ): ByteArray = encodeBrushPackBytesImpl(tips, pngCodec)
    fun parseBrushPackZip(
        bytes: ByteArray,
        fileName: String,
        pngCodec: PngCodecDelegate?
    ): BrushParseResult = parseBrushPackZipImpl(bytes, fileName, pngCodec)
    internal fun extractPdfStreams(bytes: ByteArray): List<ByteArray> = extractPdfStreamsImpl(bytes)
    internal fun inflateZlib(compressed: ByteArray): ByteArray? = inflateZlibImpl(compressed)
    internal fun parsePdfVectorStreamPolys(streamText: String, outPolys: MutableList<List<Pair<Float, Float>>>) = parsePdfVectorStreamPolysImpl(streamText, outPolys)
    internal fun parsePostScriptPolys(psText: String, outPolys: MutableList<List<Pair<Float, Float>>>) = parsePostScriptPolysImpl(psText, outPolys)
    internal fun collectNormalizedPolygonsFromSvg(layers: List<com.tzerone.tzphotoedit.model.ShapeLayer>): List<List<Pair<Float, Float>>> = collectNormalizedPolygonsFromSvgImpl(layers)
    internal fun normalizePolygons(rawPolys: List<List<Pair<Float, Float>>>): List<List<Pair<Float, Float>>> = normalizePolygonsImpl(rawPolys)
    internal fun appendCubic(
        out: MutableList<Pair<Float, Float>>,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float
    ) = appendCubicImpl(out, x0, y0, x1, y1, x2, y2, x3, y3)
    internal fun rasterizeSvgTokensToAlpha(polygons: List<List<Pair<Float, Float>>>, dim: Int): ByteArray = rasterizeSvgTokensToAlphaImpl(polygons, dim)
    internal fun alphaToVectorSvg(name: String, w: Int, h: Int, alpha: ByteArray): String = alphaToVectorSvgImpl(name, w, h, alpha)
    internal fun escapeXml(s: String): String = escapeXmlImpl(s)
    internal fun sanitizeSlug(raw: String, fallback: String): String = sanitizeSlugImpl(raw, fallback)
    fun downscaleAlphaIfNeeded(w: Int, h: Int, alpha: ByteArray, maxDim: Int): Triple<Int, Int, ByteArray> = downscaleAlphaIfNeededImpl(w, h, alpha, maxDim)
    internal fun synthesizeParametricTip(size: Int, hardness: Int, roundness: Float): ByteArray = synthesizeParametricTipImpl(size, hardness, roundness)
    internal fun u16BE(b: ByteArray, off: Int): Int = u16BEImpl(b, off)
    internal fun s32BE(b: ByteArray, off: Int): Int = s32BEImpl(b, off)
    internal fun decodeUtf16BEString(b: ByteArray, off: Int, byteLen: Int): String = decodeUtf16BEStringImpl(b, off, byteLen)
}
