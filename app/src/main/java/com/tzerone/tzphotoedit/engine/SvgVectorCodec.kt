package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.model.ArrowHeadStyle
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.TextLayer
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Pure JVM-testable SVG Vector Importer, Markup Parser, Exporter, and Raster-Guard validator.
 * Converts external or pasted `<svg>` markup directly into editable [ShapeLayer] vector paths
 * (supporting Pathfinder, Shape Builder, color/gradient/stroke/3D/shadow, and transforms),
 * and generates clean standards-compliant SVG XML markup + Copy Code output.
 */
object SvgVectorCodec {

    data class SvgExportEligibility(
        val eligible: Boolean,
        val reasonTitle: String = "",
        val reasonMessage: String = ""
    )

    data class ParsedSvgResult(
        val layers: List<ShapeLayer>,
        val groups: List<LayerGroup> = emptyList()
    )

    data class ParsedSvgElement(
        val tokens: List<PathToken>,
        val fillColor: Int?,
        val fillOpacityPct: Int,
        val fillEvenOdd: Boolean,
        val strokeColor: Int?,
        val strokeWidth: Float,
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float,
        val nameHint: String,
        val groupPath: List<Pair<String, String>> = emptyList()
    )

    data class Matrix2D(
        val a: Float = 1f,
        val b: Float = 0f,
        val c: Float = 0f,
        val d: Float = 1f,
        val e: Float = 0f,
        val f: Float = 0f
    ) {
        fun mapX(x: Float, y: Float): Float = a * x + c * y + e
        fun mapY(x: Float, y: Float): Float = b * x + d * y + f
        fun concat(child: Matrix2D): Matrix2D = Matrix2D(
            a = a * child.a + c * child.b,
            b = b * child.a + d * child.b,
            c = a * child.c + c * child.d,
            d = b * child.c + d * child.d,
            e = a * child.e + c * child.f + e,
            f = b * child.e + d * child.f + f
        )
        fun approxScale(): Float {
            val sx = sqrt((a * a + b * b).toDouble()).toFloat()
            val sy = sqrt((c * c + d * d).toDouble()).toFloat()
            return ((sx + sy) * 0.5f).coerceAtLeast(0.01f)
        }
    }

    internal const val COLOR_BLACK = 0xFF000000.toInt()
    internal const val COLOR_WHITE = 0xFFFFFFFF.toInt()
    internal const val COLOR_TRANSPARENT = 0

    internal fun rgb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    internal fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    internal fun colorAlpha(c: Int): Int = (c ushr 24) and 0xFF
    internal fun colorRed(c: Int): Int = (c ushr 16) and 0xFF
    internal fun colorGreen(c: Int): Int = (c ushr 8) and 0xFF
    internal fun colorBlue(c: Int): Int = c and 0xFF

    internal data class SvgStyle(
        val fillSet: Boolean = false,
        val fillNone: Boolean = false,
        val fillColor: Int = COLOR_BLACK,
        val fillOpacity: Float = 1f,
        val opacity: Float = 1f,
        val fillEvenOdd: Boolean = false,
        val strokeSet: Boolean = false,
        val strokeNone: Boolean = true,
        val strokeColor: Int = COLOR_BLACK,
        val strokeWidth: Float = 1f
    )

    fun checkSvgExportEligibility(
        project: ProjectState,
        artboards: List<ArtboardState>
    ): SvgExportEligibility {
        if (artboards.isEmpty()) {
            return SvgExportEligibility(
                eligible = false,
                reasonTitle = "Cannot Export as SVG",
                reasonMessage = "No artboard selected to export."
            )
        }
        val allLayers = project.layers.filter { !it.hidden }
        val relevantLayers = if (artboards.size == 1 && project.effectiveArtboards().size == 1) {
            allLayers
        } else {
            val idSet = HashSet<String>()
            for (ab in artboards) {
                idSet.addAll(MultiSelectAndArtboardMath.findContainedLayerIds(ab, allLayers))
            }
            allLayers.filter { it.id in idSet }
        }
        val hasVectorOrText = relevantLayers.any {
            it is ShapeLayer || it is TextLayer || it is BezierLayer || it is ArrowLayer || it is DrawingLayer
        }
        val hasRasterImage = relevantLayers.any { it is ImageLayer }
        val hasRasterBg = artboards.any { it.background.type == BackgroundType.IMAGE && !it.background.imageUri.isNullOrBlank() }

        if (!hasVectorOrText && (hasRasterImage || hasRasterBg)) {
            return SvgExportEligibility(
                eligible = false,
                reasonTitle = "SVG Export Not Available",
                reasonMessage = "Plain imported raster images (PNG/JPG photos) cannot be exported as SVG vector files. Add vector shapes, SVGs, or text—or choose PNG / JPG format instead."
            )
        }
        if (relevantLayers.isEmpty() && !hasRasterBg) {
            return SvgExportEligibility(eligible = true)
        }
        return SvgExportEligibility(eligible = true)
    }

    fun parseSvgToShapeLayers(
        svgMarkup: String,
        targetCenterX: Float,
        targetCenterY: Float,
        maxDimension: Float,
        layerIdPrefix: String = "svg",
        baseTimeMs: Long = System.currentTimeMillis()
    ): List<ShapeLayer> = parseSvgToResult(
        svgMarkup = svgMarkup,
        targetCenterX = targetCenterX,
        targetCenterY = targetCenterY,
        maxDimension = maxDimension,
        layerIdPrefix = layerIdPrefix,
        baseTimeMs = baseTimeMs
    ).layers

    fun parseSvgToResult(
        svgMarkup: String,
        targetCenterX: Float,
        targetCenterY: Float,
        maxDimension: Float,
        layerIdPrefix: String = "svg",
        baseTimeMs: Long = System.currentTimeMillis()
    ): ParsedSvgResult {
        val raw = svgMarkup.trim()
        if (raw.isBlank() || (!raw.contains("<svg", ignoreCase = true) && !raw.contains("<path", ignoreCase = true))) {
            return ParsedSvgResult(emptyList())
        }
        val wrapped = if (raw.contains("<svg", ignoreCase = true)) raw else "<svg viewBox=\"0 0 512 512\">$raw</svg>"
        val cssRules = parseCssRules(wrapped)
        val parsed = parseSvgElements(wrapped, cssRules)
        if (parsed.isEmpty()) return ParsedSvgResult(emptyList())

        // Compute global SVG bounding box across all elements
        var gMinX = Float.POSITIVE_INFINITY
        var gMinY = Float.POSITIVE_INFINITY
        var gMaxX = Float.NEGATIVE_INFINITY
        var gMaxY = Float.NEGATIVE_INFINITY
        for (el in parsed) {
            gMinX = min(gMinX, el.minX)
            gMinY = min(gMinY, el.minY)
            gMaxX = max(gMaxX, el.maxX)
            gMaxY = max(gMaxY, el.maxY)
        }
        val totalW = (gMaxX - gMinX).coerceAtLeast(1f)
        val totalH = (gMaxY - gMinY).coerceAtLeast(1f)
        val gCx = (gMinX + gMaxX) * 0.5f
        val gCy = (gMinY + gMaxY) * 0.5f
        val fitScale = (maxDimension.coerceAtLeast(64f) / max(totalW, totalH))

        // Cap extreme multi-path SVGs at 64 separate ShapeLayers to preserve smooth 120fps performance
        val grouped = if (parsed.size <= 64) {
            parsed
        } else {
            coalesceByColor(parsed, 64)
        }

        // Materialize unique LayerGroups referenced by elements' <g> ancestor chains
        val groupByKey = LinkedHashMap<String, LayerGroup>()
        for (el in grouped) {
            var parentId: String? = null
            for ((rawKey, rawName) in el.groupPath) {
                val gId = "${layerIdPrefix}_grp_${baseTimeMs}_$rawKey"
                if (!groupByKey.containsKey(gId)) {
                    groupByKey[gId] = LayerGroup(
                        id = gId,
                        name = rawName.ifBlank { "SVG Group" },
                        parentGroupId = parentId,
                        expanded = true
                    )
                }
                parentId = gId
            }
        }

        val out = ArrayList<ShapeLayer>(grouped.size)
        grouped.forEachIndexed { idx, el ->
            val ew = ((el.maxX - el.minX) * fitScale).coerceAtLeast(8f)
            val eh = ((el.maxY - el.minY) * fitScale).coerceAtLeast(8f)
            val eCx = targetCenterX + ((el.minX + el.maxX) * 0.5f - gCx) * fitScale
            val eCy = targetCenterY + ((el.minY + el.maxY) * 0.5f - gCy) * fitScale
            val rawW = (el.maxX - el.minX).coerceAtLeast(1e-4f)
            val rawH = (el.maxY - el.minY).coerceAtLeast(1e-4f)
            val rawCx = (el.minX + el.maxX) * 0.5f
            val rawCy = (el.minY + el.maxY) * 0.5f
            val normalizedTokens = el.tokens.map { tok ->
                when (tok) {
                    is PathToken.MoveTo -> PathToken.MoveTo((tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH)
                    is PathToken.LineTo -> PathToken.LineTo((tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH)
                    is PathToken.QuadTo -> PathToken.QuadTo(
                        (tok.cx - rawCx) / rawW, (tok.cy - rawCy) / rawH,
                        (tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH
                    )
                    is PathToken.CubicTo -> PathToken.CubicTo(
                        (tok.c1x - rawCx) / rawW, (tok.c1y - rawCy) / rawH,
                        (tok.c2x - rawCx) / rawW, (tok.c2y - rawCy) / rawH,
                        (tok.x - rawCx) / rawW, (tok.y - rawCy) / rawH
                    )
                    PathToken.Close -> PathToken.Close
                }
            }
            val commands = MultiSelectAndArtboardMath.formatPathCommands(normalizedTokens)
            val fillCol = el.fillColor ?: if (el.strokeColor == null) COLOR_WHITE else COLOR_TRANSPARENT
            val fillEnabled = el.fillColor != null || el.strokeColor == null
            val hasStroke = el.strokeColor != null && el.strokeWidth > 0.05f
            val scaledStrokeW = (el.strokeWidth * fitScale).coerceIn(1f, 64f)
            val assignedGroupId = el.groupPath.lastOrNull()?.let { (rawKey, _) ->
                "${layerIdPrefix}_grp_${baseTimeMs}_$rawKey"
            }
            out.add(
                ShapeLayer(
                    id = "${layerIdPrefix}_${baseTimeMs}_$idx",
                    name = el.nameHint.ifBlank { if (grouped.size == 1) "SVG Vector" else "SVG Part ${idx + 1}" },
                    x = eCx,
                    y = eCy,
                    width = ew,
                    height = eh,
                    groupId = assignedGroupId,
                    shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                    fillType = FillType.COLOR,
                    colorEnabled = fillEnabled,
                    color = fillCol,
                    fillOpacity = if (el.fillColor != null) el.fillOpacityPct.coerceIn(0, 100) else 0,
                    stroke = StrokeConfig(
                        enabled = hasStroke,
                        color = el.strokeColor ?: COLOR_BLACK,
                        width = scaledStrokeW,
                        opacity = 100
                    ),
                    customVectorPath = SerializedVectorPath(
                        fillEvenOdd = el.fillEvenOdd,
                        commands = commands
                    )
                )
            )
        }
        val rawGroups = groupByKey.values.toList()
        if (out.size <= 1) {
            return ParsedSvgResult(layers = out, groups = rawGroups)
        }
        val rootGroupCount = rawGroups.count { it.parentGroupId == null }
        val ungroupedCount = out.count { it.groupId == null }
        if (rootGroupCount == 1 && ungroupedCount == 0) {
            return ParsedSvgResult(layers = out, groups = rawGroups)
        }
        val rootGroupId = "${layerIdPrefix}_grp_${baseTimeMs}_root"
        val rootGroup = LayerGroup(
            id = rootGroupId,
            name = "SVG Group",
            parentGroupId = null,
            expanded = true
        )
        val wrappedGroups = ArrayList<LayerGroup>(rawGroups.size + 1).apply {
            add(rootGroup)
            for (g in rawGroups) {
                add(if (g.parentGroupId == null) g.copy(parentGroupId = rootGroupId) else g)
            }
        }
        val wrappedLayers = out.map { l ->
            if (l.groupId == null) l.copy(groupId = rootGroupId) else l
        }
        return ParsedSvgResult(layers = wrappedLayers, groups = wrappedGroups)
    }

    internal fun coalesceByColor(items: List<ParsedSvgElement>, limit: Int): List<ParsedSvgElement> = coalesceByColorImpl(items, limit)
    internal fun parseCssRules(svg: String): Map<String, String> = parseCssRulesImpl(svg)
    internal fun parseSvgElements(svg: String, cssRules: Map<String, String>): List<ParsedSvgElement> = parseSvgElementsImpl(svg, cssRules)
    internal fun Element.attrOrNull(name: String): String? =
        if (hasAttribute(name)) getAttribute(name) else null

    internal fun mergeStyle(parent: SvgStyle, el: Element, cssRules: Map<String, String>): SvgStyle = mergeStyleImpl(parent, el, cssRules)
    internal fun parseRectElement(el: Element): List<PathToken>? = parseRectElementImpl(el)
    internal fun parseCircleElement(el: Element): List<PathToken>? = parseCircleElementImpl(el)
    internal fun parseEllipseElement(el: Element): List<PathToken>? = parseEllipseElementImpl(el)
    internal fun buildEllipseTokens(cx: Float, cy: Float, rx: Float, ry: Float): List<PathToken> = buildEllipseTokensImpl(cx, cy, rx, ry)
    internal fun parsePolyElement(el: Element, close: Boolean): List<PathToken>? = parsePolyElementImpl(el, close)
    internal fun parseLineElement(el: Element): List<PathToken> = parseLineElementImpl(el)
    internal fun parseLen(s: String?, def: Float): Float = parseLenImpl(s, def)
    internal fun parseTransformList(raw: String): Matrix2D = parseTransformListImpl(raw)
    internal fun transformTokens(tokens: List<PathToken>, m: Matrix2D): List<PathToken> = transformTokensImpl(tokens, m)
    internal fun computeTokenBounds(tokens: List<PathToken>): FloatArray? = computeTokenBoundsImpl(tokens)
    fun parseSvgPathD(d: String): List<PathToken> = parseSvgPathDImpl(d)
    internal fun arcToCubicTokens(
        x0: Float, y0: Float,
        rxIn: Float, ryIn: Float,
        angleDeg: Float,
        largeArcFlag: Boolean,
        sweepFlag: Boolean,
        x: Float, y: Float,
        out: MutableList<PathToken>
    ) = arcToCubicTokensImpl(x0, y0, rxIn, ryIn, angleDeg, largeArcFlag, sweepFlag, x, y, out)
    internal fun extractFloats(raw: String): List<Float> = extractFloatsImpl(raw)
    fun parseSvgColor(raw: String): Int? = parseSvgColorImpl(raw)
    fun generateSvgForArtboard(
        project: ProjectState,
        artboard: ArtboardState,
        outWidth: Int = artboard.width,
        outHeight: Int = artboard.height
    ): String = generateSvgForArtboardImpl(project, artboard, outWidth, outHeight)
    internal fun shapeLayerToSvgPathD(layer: ShapeLayer, w: Float, h: Float): String = shapeLayerToSvgPathDImpl(layer, w, h)
    internal fun regularPolyPath(sides: Int, hw: Float, hh: Float): String = regularPolyPathImpl(sides, hw, hh)
    internal fun starPolyPath(points: Int, hw: Float, hh: Float, innerFrac: Float): String = starPolyPathImpl(points, hw, hh, innerFrac)
    internal fun toHexRgb(color: Int): String = toHexRgbImpl(color)
    internal fun xmlEscape(s: String): String = xmlEscapeImpl(s)
    internal fun fmt(v: Float): String = fmtImpl(v)
}
