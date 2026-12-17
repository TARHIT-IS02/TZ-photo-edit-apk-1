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
import com.tzerone.tzphotoedit.engine.BrushPackCodec.BrushParseResult
import com.tzerone.tzphotoedit.engine.BrushPackCodec.ImportedBrushTip
import com.tzerone.tzphotoedit.engine.BrushPackCodec.MAX_BRUSHES_PER_FILE
import com.tzerone.tzphotoedit.engine.BrushPackCodec.MAX_TIP_DIM
import com.tzerone.tzphotoedit.engine.BrushPackCodec.PngCodecDelegate
import com.tzerone.tzphotoedit.engine.BrushPackCodec.alphaToVectorSvg
import com.tzerone.tzphotoedit.engine.BrushPackCodec.appendCubic
import com.tzerone.tzphotoedit.engine.BrushPackCodec.collectNormalizedPolygonsFromSvg
import com.tzerone.tzphotoedit.engine.BrushPackCodec.escapeXml
import com.tzerone.tzphotoedit.engine.BrushPackCodec.extractPdfStreams
import com.tzerone.tzphotoedit.engine.BrushPackCodec.inflateZlib
import com.tzerone.tzphotoedit.engine.BrushPackCodec.isZipHeader
import com.tzerone.tzphotoedit.engine.BrushPackCodec.normalizePolygons
import com.tzerone.tzphotoedit.engine.BrushPackCodec.parseAbr
import com.tzerone.tzphotoedit.engine.BrushPackCodec.parsePdfVectorStreamPolys
import com.tzerone.tzphotoedit.engine.BrushPackCodec.parsePostScriptPolys
import com.tzerone.tzphotoedit.engine.BrushPackCodec.parseSvgBrushes
import com.tzerone.tzphotoedit.engine.BrushPackCodec.rasterizeSvgTokensToAlpha
import com.tzerone.tzphotoedit.engine.BrushPackCodec.sanitizeSlug

internal fun BrushPackCodec.parseSvgBrushesImpl(
        svgMarkup: String,
        fallbackName: String = "SVG Brush",
        sourceFormat: String = "svg"
    ): BrushParseResult {
    val result = SvgVectorCodec.parseSvgToResult(
        svgMarkup = svgMarkup,
        targetCenterX = 0f,
        targetCenterY = 0f,
        maxDimension = 256f
    )
    if (result.layers.isEmpty()) {
        return BrushParseResult(emptyList(), listOf("$fallbackName: No vector paths found in SVG"), sourceFormat)
    }
    val tipDim = 256
    val tips = ArrayList<ImportedBrushTip>()

    // If multi-shape SVG, produce merged full stamp PLUS individual distinct named shapes (up to 12)
    val mergedAlpha = rasterizeSvgTokensToAlpha(
        polygons = collectNormalizedPolygonsFromSvg(result.layers),
        dim = tipDim
    )
    tips.add(
        ImportedBrushTip(
            idHint = "${sourceFormat}_merged",
            name = fallbackName.ifBlank { "Vector Brush" },
            width = tipDim,
            height = tipDim,
            alphaBytes = mergedAlpha,
            spacing = 0.22f,
            hardness = 95,
            sourceFormat = sourceFormat
        )
    )

    if (result.layers.size in 2..16) {
        result.layers.forEachIndexed { idx, layer ->
            val polys = collectNormalizedPolygonsFromSvg(listOf(layer))
            if (polys.isNotEmpty()) {
                val singleAlpha = rasterizeSvgTokensToAlpha(polys, tipDim)
                tips.add(
                    ImportedBrushTip(
                        idHint = "${sourceFormat}_${idx + 1}",
                        name = layer.name.takeIf { it.isNotBlank() && !it.startsWith("SVG Part") }
                            ?: "$fallbackName ${idx + 1}",
                        width = tipDim,
                        height = tipDim,
                        alphaBytes = singleAlpha,
                        spacing = 0.24f,
                        hardness = 95,
                        sourceFormat = sourceFormat
                    )
                )
            }
        }
    }

    return BrushParseResult(tips, emptyList(), sourceFormat)
}

/**
 * Exports selected brushes into an Illustrator-compatible Pack .zip containing:
 * - Clean scalable `.svg` files per brush
 * - Crisp 256x256 `.png` alpha masks per brush
 * - `manifest.json`
 */
internal fun BrushPackCodec.encodeIllustratorZipImpl(
        tips: List<ImportedBrushTip>,
        pngCodec: PngCodecDelegate
    ): ByteArray {
    val baos = ByteArrayOutputStream()
    val manifestBrushes = JSONArray()
    ZipOutputStream(baos).use { zos ->
        tips.take(MAX_BRUSHES_PER_FILE).forEachIndexed { idx, tip ->
            val slug = sanitizeSlug(tip.name, "brush_${idx + 1}")
            val svgStr = alphaToVectorSvg(tip.name, tip.width, tip.height, tip.alphaBytes)
            val svgEntry = "svg/${idx + 1}_$slug.svg"
            zos.putNextEntry(ZipEntry(svgEntry))
            zos.write(svgStr.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            val pngEntry = "png/${idx + 1}_$slug.png"
            val pngBytes = pngCodec.encodeAlphaToPng(tip.width, tip.height, tip.alphaBytes)
            if (pngBytes != null) {
                zos.putNextEntry(ZipEntry(pngEntry))
                zos.write(pngBytes)
                zos.closeEntry()
            }

            manifestBrushes.put(JSONObject().apply {
                put("id", tip.idHint)
                put("name", tip.name)
                put("svgFile", svgEntry)
                put("pngFile", pngEntry)
                put("width", tip.width)
                put("height", tip.height)
                put("spacing", tip.spacing.toDouble())
                put("hardness", tip.hardness)
                put("rot", tip.rot)
            })
        }
        val manifest = JSONObject().apply {
            put("format", "tz-illustrator-brush-pack")
            put("version", 1)
            put("brushes", manifestBrushes)
        }
        zos.putNextEntry(ZipEntry("manifest.json"))
        zos.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
        zos.closeEntry()
        zos.finish()
    }
    return baos.toByteArray()
}

// =========================================================================
// 3. Native .brushpack & Generic Brush ZIP Importer / Exporter
// =========================================================================

internal fun BrushPackCodec.encodeBrushPackBytesImpl(
        tips: List<ImportedBrushTip>,
        pngCodec: PngCodecDelegate
    ): ByteArray {
    val baos = ByteArrayOutputStream()
    val arr = JSONArray()
    ZipOutputStream(baos).use { zos ->
        tips.take(MAX_BRUSHES_PER_FILE).forEachIndexed { idx, tip ->
            val slug = sanitizeSlug(tip.name, "tip_${idx + 1}")
            val tipFile = "tips/${idx + 1}_$slug.png"
            val png = pngCodec.encodeAlphaToPng(tip.width, tip.height, tip.alphaBytes)
            if (png != null) {
                zos.putNextEntry(ZipEntry(tipFile))
                zos.write(png)
                zos.closeEntry()
                arr.put(JSONObject().apply {
                    put("id", tip.idHint)
                    put("name", tip.name)
                    put("tipFile", tipFile)
                    put("width", tip.width)
                    put("height", tip.height)
                    put("spacing", tip.spacing.toDouble())
                    put("hardness", tip.hardness)
                    put("rot", tip.rot)
                    put("sourceFormat", tip.sourceFormat)
                })
            }
        }
        val manifest = JSONObject().apply {
            put("format", "tz-brushpack")
            put("version", 1)
            put("brushes", arr)
        }
        zos.putNextEntry(ZipEntry("manifest.json"))
        zos.write(manifest.toString(2).toByteArray(Charsets.UTF_8))
        zos.closeEntry()
        zos.finish()
    }
    return baos.toByteArray()
}

internal fun BrushPackCodec.parseBrushPackZipImpl(
        bytes: ByteArray,
        fileName: String,
        pngCodec: PngCodecDelegate?
    ): BrushParseResult = parseZipBrushArchive(bytes, fileName, pngCodec, expectedFormat = "brushpack")

    internal fun parseZipBrushArchive(
        bytes: ByteArray,
        fileName: String,
        pngCodec: PngCodecDelegate?,
        expectedFormat: String = "zip"
): BrushParseResult {
    if (!isZipHeader(bytes)) {
        return BrushParseResult(emptyList(), listOf("$fileName: Corrupt ZIP / brushpack archive"), expectedFormat)
    }
    val entries = LinkedHashMap<String, ByteArray>()
    val warnings = ArrayList<String>()
    var totalUncompressed = 0L
    runCatching {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null && entries.size < 400) {
                if (!entry.isDirectory) {
                    val b = zis.readBytes()
                    totalUncompressed += b.size
                    if (totalUncompressed > 64L * 1024L * 1024L) {
                        warnings.add("$fileName: Archive exceeded safety size limit")
                        break
                    }
                    entries[entry.name] = b
                }
                entry = zis.nextEntry
            }
        }
    }.onFailure {
        return BrushParseResult(emptyList(), listOf("$fileName: Corrupt ZIP / brushpack archive"), expectedFormat)
    }
    if (entries.isEmpty()) {
        warnings.add("$fileName: Empty or corrupt ZIP / brushpack archive")
        return BrushParseResult(emptyList(), warnings, expectedFormat)
    }

    val out = ArrayList<ImportedBrushTip>()
    val manifestBytes = entries["manifest.json"]
    if (manifestBytes != null) {
        runCatching {
            val obj = JSONObject(String(manifestBytes, Charsets.UTF_8))
            val arr = obj.optJSONArray("brushes")
            if (arr != null) {
                for (i in 0 until min(arr.length(), MAX_BRUSHES_PER_FILE)) {
                    val item = arr.optJSONObject(i) ?: continue
                    val name = item.optString("name", "Brush ${i + 1}")
                    val idHint = item.optString("id", "pack_${i + 1}")
                    val spacing = item.optDouble("spacing", 0.18).toFloat().coerceIn(0.04f, 1.5f)
                    val hardness = item.optInt("hardness", 85).coerceIn(0, 100)
                    val rot = item.optBoolean("rot", false)
                    val fmt = item.optString("sourceFormat", expectedFormat)
                    val tipPath = item.optString("tipFile", item.optString("pngFile", ""))
                    val svgPath = item.optString("svgFile", "")
                    val pngBytes = if (tipPath.isNotBlank()) entries[tipPath] else null
                    if (pngBytes != null && pngCodec != null) {
                        val dec = pngCodec.decodePngToAlpha(pngBytes, MAX_TIP_DIM)
                        if (dec != null) {
                            out.add(
                                ImportedBrushTip(
                                    idHint = idHint,
                                    name = name,
                                    width = dec.first,
                                    height = dec.second,
                                    alphaBytes = dec.third,
                                    spacing = spacing,
                                    hardness = hardness,
                                    rot = rot,
                                    sourceFormat = fmt
                                )
                            )
                            continue
                        }
                    }
                    if (svgPath.isNotBlank()) {
                        val svgBytes = entries[svgPath]
                        if (svgBytes != null) {
                            val parsedSvg = parseSvgBrushes(String(svgBytes, Charsets.UTF_8), name, "svg")
                            parsedSvg.brushes.firstOrNull()?.let {
                                out.add(it.copy(idHint = idHint, spacing = spacing, hardness = hardness, rot = rot))
                            }
                        }
                    }
                }
            }
        }
    }

    // Fallback: read any loose .abr, .svg, .ai, or .png inside ZIP
    if (out.isEmpty()) {
        for ((name, data) in entries) {
            if (out.size >= MAX_BRUSHES_PER_FILE) break
            val low = name.lowercase(Locale.ROOT)
            when {
                low.endsWith(".abr") -> out.addAll(parseAbr(data, name.substringAfterLast('/')).brushes)
                low.endsWith(".svg") -> out.addAll(parseSvgBrushes(String(data, Charsets.UTF_8), name.substringAfterLast('/').substringBeforeLast('.')).brushes)
                low.endsWith(".png") && pngCodec != null -> {
                    pngCodec.decodePngToAlpha(data, MAX_TIP_DIM)?.let { (w, h, alpha) ->
                        out.add(
                            ImportedBrushTip(
                                idHint = "zip_${out.size + 1}",
                                name = name.substringAfterLast('/').substringBeforeLast('.').ifBlank { "Brush ${out.size + 1}" },
                                width = w,
                                height = h,
                                alphaBytes = alpha,
                                sourceFormat = expectedFormat
                            )
                        )
                    }
                }
            }
        }
    }

    if (out.isEmpty() && warnings.isEmpty()) {
        warnings.add("$fileName: No compatible brushes found in archive")
    }
    return BrushParseResult(out.take(MAX_BRUSHES_PER_FILE), warnings, expectedFormat)
}

// =========================================================================
// Vector & Pixel Helpers (Pure JVM)
// =========================================================================

internal fun BrushPackCodec.extractPdfStreamsImpl(bytes: ByteArray): List<ByteArray> {
    val out = ArrayList<ByteArray>()
    val raw = String(bytes, Charsets.ISO_8859_1)
    var searchIdx = 0
    while (searchIdx < raw.length && out.size < 2048) {
        val sIdx = raw.indexOf("stream", searchIdx)
        if (sIdx < 0) break
        // Verify preceding whitespace or delimiter so we don't match "endstream"
        if (sIdx > 0 && raw[sIdx - 1].isLetter()) {
            searchIdx = sIdx + 6
            continue
        }
        var dataStart = sIdx + 6
        if (dataStart < bytes.size && bytes[dataStart] == '\r'.code.toByte()) dataStart++
        if (dataStart < bytes.size && bytes[dataStart] == '\n'.code.toByte()) dataStart++
        val eIdx = raw.indexOf("endstream", dataStart)
        if (eIdx < 0) break
        var dataEnd = eIdx
        if (dataEnd > dataStart && bytes[dataEnd - 1] == '\n'.code.toByte()) dataEnd--
        if (dataEnd > dataStart && bytes[dataEnd - 1] == '\r'.code.toByte()) dataEnd--

        val dictLookback = raw.substring(max(0, sIdx - 768), sIdx)
        val isFlate = dictLookback.contains("/FlateDecode")
        val slice = if (dataEnd > dataStart) bytes.copyOfRange(dataStart, min(dataEnd, bytes.size)) else ByteArray(0)
        if (slice.isNotEmpty()) {
            if (isFlate) {
                inflateZlib(slice)?.let { out.add(it) }
            } else {
                out.add(slice)
            }
        }
        searchIdx = eIdx + 9
    }
    return out
}

internal fun BrushPackCodec.inflateZlibImpl(compressed: ByteArray): ByteArray? {
    return runCatching {
        val inf = Inflater()
        try {
            inf.setInput(compressed)
            val out = ByteArrayOutputStream(min(compressed.size * 4, 2 * 1024 * 1024))
            val buf = ByteArray(8192)
            var total = 0
            while (!inf.finished() && total < 8 * 1024 * 1024) {
                val count = inf.inflate(buf)
                if (count <= 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break
                } else {
                    out.write(buf, 0, count)
                    total += count
                }
            }
            out.toByteArray()
        } finally {
            inf.end()
        }
    }.getOrNull()
}

internal fun BrushPackCodec.parsePdfVectorStreamPolysImpl(streamText: String, outPolys: MutableList<List<Pair<Float, Float>>>) {
    val tokens = streamText.replace('\n', ' ').replace('\r', ' ').split(' ').filter { it.isNotBlank() }
    val numStack = ArrayList<Float>(16)
    var curPoly = ArrayList<Pair<Float, Float>>()
    var curX = 0f
    var curY = 0f
    fun flushPoly(close: Boolean) {
        if (curPoly.size >= 3) {
            if (close && curPoly.first() != curPoly.last()) {
                curPoly.add(curPoly.first())
            }
            outPolys.add(curPoly)
        }
        curPoly = ArrayList()
    }
    for (tok in tokens) {
        val num = tok.toFloatOrNull()
        if (num != null) {
            if (numStack.size < 16) numStack.add(num)
            continue
        }
        when (tok) {
            "m" -> if (numStack.size >= 2) {
                flushPoly(false)
                curX = numStack[numStack.size - 2]
                curY = -numStack[numStack.size - 1]
                curPoly.add(curX to curY)
            }
            "l" -> if (numStack.size >= 2) {
                curX = numStack[numStack.size - 2]
                curY = -numStack[numStack.size - 1]
                curPoly.add(curX to curY)
            }
            "c" -> if (numStack.size >= 6) {
                val x1 = numStack[numStack.size - 6]
                val y1 = -numStack[numStack.size - 5]
                val x2 = numStack[numStack.size - 4]
                val y2 = -numStack[numStack.size - 3]
                val x3 = numStack[numStack.size - 2]
                val y3 = -numStack[numStack.size - 1]
                appendCubic(curPoly, curX, curY, x1, y1, x2, y2, x3, y3)
                curX = x3; curY = y3
            }
            "re" -> if (numStack.size >= 4) {
                flushPoly(false)
                val rx = numStack[numStack.size - 4]
                val ry = -numStack[numStack.size - 3]
                val rw = numStack[numStack.size - 2]
                val rh = -numStack[numStack.size - 1]
                outPolys.add(listOf(rx to ry, (rx + rw) to ry, (rx + rw) to (ry + rh), rx to (ry + rh), rx to ry))
            }
            "h" -> flushPoly(true)
            "f", "F", "f*", "S", "s", "B", "B*", "b", "b*" -> flushPoly(true)
        }
        numStack.clear()
    }
    flushPoly(false)
}

internal fun BrushPackCodec.parsePostScriptPolysImpl(psText: String, outPolys: MutableList<List<Pair<Float, Float>>>) {
    val tokens = psText.replace('\n', ' ').replace('\r', ' ').split(' ').filter { it.isNotBlank() }
    val numStack = ArrayList<Float>(16)
    var curPoly = ArrayList<Pair<Float, Float>>()
    var curX = 0f
    var curY = 0f
    fun flush(close: Boolean) {
        if (curPoly.size >= 3) {
            if (close && curPoly.first() != curPoly.last()) curPoly.add(curPoly.first())
            outPolys.add(curPoly)
        }
        curPoly = ArrayList()
    }
    for (tok in tokens) {
        val num = tok.toFloatOrNull()
        if (num != null) {
            if (numStack.size < 16) numStack.add(num)
            continue
        }
        when (tok) {
            "moveto", "m" -> if (numStack.size >= 2) {
                flush(false)
                curX = numStack[numStack.size - 2]
                curY = -numStack[numStack.size - 1]
                curPoly.add(curX to curY)
            }
            "lineto", "L", "l" -> if (numStack.size >= 2) {
                curX = numStack[numStack.size - 2]
                curY = -numStack[numStack.size - 1]
                curPoly.add(curX to curY)
            }
            "curveto", "C", "c" -> if (numStack.size >= 6) {
                val x1 = numStack[numStack.size - 6]
                val y1 = -numStack[numStack.size - 5]
                val x2 = numStack[numStack.size - 4]
                val y2 = -numStack[numStack.size - 3]
                val x3 = numStack[numStack.size - 2]
                val y3 = -numStack[numStack.size - 1]
                appendCubic(curPoly, curX, curY, x1, y1, x2, y2, x3, y3)
                curX = x3; curY = y3
            }
            "re" -> if (numStack.size >= 4) {
                flush(false)
                val rx = numStack[numStack.size - 4]
                val ry = -numStack[numStack.size - 3]
                val rw = numStack[numStack.size - 2]
                val rh = -numStack[numStack.size - 1]
                outPolys.add(listOf(rx to ry, (rx + rw) to ry, (rx + rw) to (ry + rh), rx to (ry + rh), rx to ry))
            }
            "h", "H", "closepath", "f", "F", "f*", "fill", "eofill", "stroke", "s", "S", "b", "B", "b*", "B*" -> flush(true)
        }
        numStack.clear()
    }
    flush(false)
}

internal fun BrushPackCodec.collectNormalizedPolygonsFromSvgImpl(layers: List<com.tzerone.tzphotoedit.model.ShapeLayer>): List<List<Pair<Float, Float>>> {
    if (layers.isEmpty()) return emptyList()
    var gMinX = Float.POSITIVE_INFINITY
    var gMinY = Float.POSITIVE_INFINITY
    var gMaxX = Float.NEGATIVE_INFINITY
    var gMaxY = Float.NEGATIVE_INFINITY
    for (l in layers) {
        gMinX = min(gMinX, l.x - l.width * 0.5f)
        gMinY = min(gMinY, l.y - l.height * 0.5f)
        gMaxX = max(gMaxX, l.x + l.width * 0.5f)
        gMaxY = max(gMaxY, l.y + l.height * 0.5f)
    }
    val span = max(gMaxX - gMinX, gMaxY - gMinY).coerceAtLeast(1f)
    val cx = (gMinX + gMaxX) * 0.5f
    val cy = (gMinY + gMaxY) * 0.5f

    val polys = ArrayList<List<Pair<Float, Float>>>()
    for (l in layers) {
        val cmds = l.customVectorPath?.commands
        if (cmds.isNullOrBlank()) continue
        val toks = MultiSelectAndArtboardMath.parsePathCommands(cmds)
        var curPoly = ArrayList<Pair<Float, Float>>()
        var curX = 0f
        var curY = 0f
        fun toNorm(nx: Float, ny: Float): Pair<Float, Float> {
            val wx = l.x + nx * l.width
            val wy = l.y + ny * l.height
            return ((wx - cx) / span + 0.5f) to ((wy - cy) / span + 0.5f)
        }
        for (t in toks) {
            when (t) {
                is MultiSelectAndArtboardMath.PathToken.MoveTo -> {
                    if (curPoly.size >= 3) polys.add(curPoly)
                    curPoly = ArrayList()
                    val p = toNorm(t.x, t.y)
                    curX = p.first; curY = p.second
                    curPoly.add(p)
                }
                is MultiSelectAndArtboardMath.PathToken.LineTo -> {
                    val p = toNorm(t.x, t.y)
                    curX = p.first; curY = p.second
                    curPoly.add(p)
                }
                is MultiSelectAndArtboardMath.PathToken.QuadTo -> {
                    val c = toNorm(t.cx, t.cy)
                    val p = toNorm(t.x, t.y)
                    for (s in 1..6) {
                        val u = s / 6f
                        val inv = 1f - u
                        val qx = inv * inv * curX + 2 * inv * u * c.first + u * u * p.first
                        val qy = inv * inv * curY + 2 * inv * u * c.second + u * u * p.second
                        curPoly.add(qx to qy)
                    }
                    curX = p.first; curY = p.second
                }
                is MultiSelectAndArtboardMath.PathToken.CubicTo -> {
                    val c1 = toNorm(t.c1x, t.c1y)
                    val c2 = toNorm(t.c2x, t.c2y)
                    val p = toNorm(t.x, t.y)
                    appendCubic(curPoly, curX, curY, c1.first, c1.second, c2.first, c2.second, p.first, p.second)
                    curX = p.first; curY = p.second
                }
                MultiSelectAndArtboardMath.PathToken.Close -> {
                    if (curPoly.size >= 3) {
                        curPoly.add(curPoly.first())
                        polys.add(curPoly)
                    }
                    curPoly = ArrayList()
                }
            }
        }
        if (curPoly.size >= 3) polys.add(curPoly)
    }
    return polys
}

internal fun BrushPackCodec.normalizePolygonsImpl(rawPolys: List<List<Pair<Float, Float>>>): List<List<Pair<Float, Float>>> {
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (poly in rawPolys) {
        for ((x, y) in poly) {
            minX = min(minX, x); minY = min(minY, y)
            maxX = max(maxX, x); maxY = max(maxY, y)
        }
    }
    val span = max(maxX - minX, maxY - minY).coerceAtLeast(1e-4f)
    val cx = (minX + maxX) * 0.5f
    val cy = (minY + maxY) * 0.5f
    return rawPolys.map { poly ->
        poly.map { (x, y) ->
            ((x - cx) / span * 0.86f + 0.5f) to ((y - cy) / span * 0.86f + 0.5f)
        }
    }
}

internal fun BrushPackCodec.appendCubicImpl(
        out: MutableList<Pair<Float, Float>>,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float
    ) {
    for (s in 1..8) {
        val t = s / 8f
        val inv = 1f - t
        val px = inv * inv * inv * x0 + 3 * inv * inv * t * x1 + 3 * inv * t * t * x2 + t * t * t * x3
        val py = inv * inv * inv * y0 + 3 * inv * inv * t * y1 + 3 * inv * t * t * y2 + t * t * t * y3
        out.add(px to py)
    }
}

/**
 * Pure JVM 2x2 supersampled scanline polygon rasterizer (even-odd fill rule).
 */
internal fun BrushPackCodec.rasterizeSvgTokensToAlphaImpl(polygons: List<List<Pair<Float, Float>>>, dim: Int): ByteArray {
    val alpha = ByteArray(dim * dim)
    if (polygons.isEmpty()) return alpha
    val ss = 2
    val subOffsets = floatArrayOf(0.25f, 0.75f)
    val intersections = FloatArray(512)
    for (y in 0 until dim) {
        val rowOff = y * dim
        val accum = IntArray(dim)
        for (sy in subOffsets) {
            val py = (y + sy) / dim.toFloat()
            var hitCount = 0
            for (poly in polygons) {
                val m = poly.size
                if (m < 3) continue
                for (i in 0 until m) {
                    val p0 = poly[i]
                    val p1 = poly[(i + 1) % m]
                    val y0 = p0.second
                    val y1 = p1.second
                    if ((y0 <= py && y1 > py) || (y1 <= py && y0 > py)) {
                        val t = (py - y0) / (y1 - y0)
                        val ix = p0.first + t * (p1.first - p0.first)
                        if (hitCount < intersections.size) {
                            intersections[hitCount++] = ix
                        }
                    }
                }
            }
            if (hitCount >= 2) {
                intersections.sort(0, hitCount)
                var k = 0
                while (k + 1 < hitCount) {
                    val xStart = intersections[k] * dim
                    val xEnd = intersections[k + 1] * dim
                    val col0 = floor(xStart).toInt().coerceIn(0, dim - 1)
                    val col1 = ceil(xEnd).toInt().coerceIn(0, dim - 1)
                    for (x in col0..col1) {
                        for (sx in subOffsets) {
                            val px = x + sx
                            if (px >= xStart && px <= xEnd) {
                                accum[x]++
                            }
                        }
                    }
                    k += 2
                }
            }
        }
        for (x in 0 until dim) {
            val cov = (accum[x] * 255) / (ss * ss)
            alpha[rowOff + x] = cov.coerceIn(0, 255).toByte()
        }
    }
    return alpha
}

internal fun BrushPackCodec.alphaToVectorSvgImpl(name: String, w: Int, h: Int, alpha: ByteArray): String {
    val sb = StringBuilder(2048)
    sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $w $h\" width=\"$w\" height=\"$h\">\n")
    sb.append("  <title>").append(escapeXml(name)).append("</title>\n")
    sb.append("  <path fill=\"#000000\" d=\"")
    // Horizontal run-length spans quantized cleanly into crisp SVG rectangles
    for (y in 0 until h) {
        val rowOff = y * w
        var x = 0
        while (x < w) {
            val a = alpha[rowOff + x].toInt() and 0xFF
            if (a >= 96) {
                val startX = x
                while (x < w && (alpha[rowOff + x].toInt() and 0xFF) >= 96) {
                    x++
                }
                val runW = x - startX
                sb.append('M').append(startX).append(',').append(y)
                    .append('h').append(runW)
                    .append("v1h-").append(runW).append('z')
            } else {
                x++
            }
        }
    }
    sb.append("\"/>\n</svg>\n")
    return sb.toString()
}

internal fun BrushPackCodec.escapeXmlImpl(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

internal fun BrushPackCodec.sanitizeSlugImpl(raw: String, fallback: String): String {
    val cleaned = raw.lowercase(Locale.ROOT)
        .replace(Regex("[^a-z0-9]+"), "_")
        .trim('_')
    return cleaned.ifBlank { fallback }.take(40)
}

internal fun BrushPackCodec.downscaleAlphaIfNeededImpl(w: Int, h: Int, alpha: ByteArray, maxDim: Int): Triple<Int, Int, ByteArray> {
    if (w <= maxDim && h <= maxDim) return Triple(w, h, alpha)
    val scale = min(maxDim.toFloat() / w, maxDim.toFloat() / h)
    val nw = (w * scale).roundToInt().coerceIn(8, maxDim)
    val nh = (h * scale).roundToInt().coerceIn(8, maxDim)
    val out = ByteArray(nw * nh)
    for (y in 0 until nh) {
        val sy = min(h - 1, (y * h) / nh)
        val dstRow = y * nw
        val srcRow = sy * w
        for (x in 0 until nw) {
            val sx = min(w - 1, (x * w) / nw)
            out[dstRow + x] = alpha[srcRow + sx]
        }
    }
    return Triple(nw, nh, out)
}

internal fun BrushPackCodec.synthesizeParametricTipImpl(size: Int, hardness: Int, roundness: Float): ByteArray {
    val out = ByteArray(size * size)
    val r = size * 0.5f
    val h = (hardness / 100f).coerceIn(0f, 0.98f)
    val rInv = 1f / r.coerceAtLeast(1f)
    val ryScale = 1f / roundness.coerceIn(0.15f, 1f)
    for (y in 0 until size) {
        val v = (y + 0.5f - r) * rInv * ryScale
        val rowOff = y * size
        for (x in 0 until size) {
            val u = (x + 0.5f - r) * rInv
            val n = hypot(u, v)
            val al = when {
                n >= 1f -> 0f
                n <= h -> 1f
                else -> 1f - (n - h) / (1f - h + 1e-5f)
            }
            out[rowOff + x] = (al * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
    }
    return out
}

internal fun BrushPackCodec.u16BEImpl(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

internal fun BrushPackCodec.s32BEImpl(b: ByteArray, off: Int): Int =
    ((b[off].toInt() and 0xFF) shl 24) or
        ((b[off + 1].toInt() and 0xFF) shl 16) or
        ((b[off + 2].toInt() and 0xFF) shl 8) or
        (b[off + 3].toInt() and 0xFF)

internal fun BrushPackCodec.decodeUtf16BEStringImpl(b: ByteArray, off: Int, byteLen: Int): String {
    if (byteLen <= 0 || off + byteLen > b.size) return ""
    return String(b, off, byteLen, Charsets.UTF_16BE).trim('\u0000', ' ')
}
