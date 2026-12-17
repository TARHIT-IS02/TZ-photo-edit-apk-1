package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.Matrix2D
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.ParsedSvgElement
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.SvgStyle
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.arcToCubicTokens
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.argb
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.attrOrNull
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.buildEllipseTokens
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.computeTokenBounds
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.extractFloats
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.mergeStyle
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseCircleElement
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseEllipseElement
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseLen
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseLineElement
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parsePolyElement
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseRectElement
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseSvgColor
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseSvgPathD
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.parseTransformList
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.rgb
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.transformTokens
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

internal fun SvgVectorCodec.coalesceByColorImpl(items: List<ParsedSvgElement>, limit: Int): List<ParsedSvgElement> {
    val byKey = LinkedHashMap<Long, MutableList<ParsedSvgElement>>()
    for (item in items) {
        val k = ((item.fillColor ?: 0).toLong() shl 32) or ((item.strokeColor ?: 0).toLong() and 0xFFFFFFFFL)
        byKey.getOrPut(k) { ArrayList() }.add(item)
    }
    if (byKey.size <= limit) {
        return byKey.values.map { group ->
            val allTokens = ArrayList<PathToken>(group.sumOf { it.tokens.size })
            var minX = Float.POSITIVE_INFINITY
            var minY = Float.POSITIVE_INFINITY
            var maxX = Float.NEGATIVE_INFINITY
            var maxY = Float.NEGATIVE_INFINITY
            for (g in group) {
                allTokens.addAll(g.tokens)
                minX = min(minX, g.minX); minY = min(minY, g.minY)
                maxX = max(maxX, g.maxX); maxY = max(maxY, g.maxY)
            }
            val first = group.first()
            first.copy(tokens = allTokens, minX = minX, minY = minY, maxX = maxX, maxY = maxY)
        }
    }
    return items.take(limit)
}

internal fun SvgVectorCodec.parseCssRulesImpl(svg: String): Map<String, String> {
    val map = HashMap<String, String>()
    val styleBlockRegex = Regex("<style[^>]*>(.*?)</style>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    val ruleRegex = Regex("([.#]?[a-zA-Z0-9_-]+)\\s*\\{([^}]*)\\}")
    for (block in styleBlockRegex.findAll(svg)) {
        val css = block.groupValues[1]
        for (m in ruleRegex.findAll(css)) {
            val selector = m.groupValues[1].trim()
            val decl = m.groupValues[2].trim()
            map[selector] = decl
        }
    }
    return map
}

internal fun SvgVectorCodec.parseSvgElementsImpl(svg: String, cssRules: Map<String, String>): List<ParsedSvgElement> {
    val doc = runCatching {
        val dbf = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        }
        dbf.newDocumentBuilder().parse(InputSource(StringReader(svg)))
    }.getOrNull() ?: return emptyList()

    val root = doc.documentElement ?: return emptyList()
    val out = ArrayList<ParsedSvgElement>()
    var autoGroupIdx = 0

    fun visit(el: Element, curMatrix: Matrix2D, curStyle: SvgStyle, curGroupPath: List<Pair<String, String>>) {
        val tag = (el.tagName ?: el.nodeName).substringAfter(':').lowercase(Locale.ROOT)
        if (tag == "defs" || tag == "clippath" || tag == "mask" || tag == "pattern" || tag == "lineargradient" || tag == "radialgradient" || tag == "style") {
            return
        }
        val attrTransform = el.getAttribute("transform")
        val nextMatrix = if (attrTransform.isNotBlank()) {
            curMatrix.concat(parseTransformList(attrTransform))
        } else curMatrix
        val nextStyle = mergeStyle(curStyle, el, cssRules)

        val nextGroupPath = if (tag == "g") {
            autoGroupIdx++
            val gIdAttr = el.getAttribute("id").trim()
            val gLabelAttr = el.getAttribute("inkscape:label").trim().ifBlank { gIdAttr }
            val gKey = gIdAttr.ifBlank { "g$autoGroupIdx" }.replace(Regex("[^a-zA-Z0-9_-]"), "_") + "_$autoGroupIdx"
            val gName = gLabelAttr.ifBlank { "Group $autoGroupIdx" }
            curGroupPath + (gKey to gName)
        } else {
            curGroupPath
        }

        val rawTokens: List<PathToken>? = when (tag) {
            "path" -> {
                val d = el.getAttribute("d")
                if (d.isNotBlank()) parseSvgPathD(d) else null
            }
            "rect" -> parseRectElement(el)
            "circle" -> parseCircleElement(el)
            "ellipse" -> parseEllipseElement(el)
            "polygon" -> parsePolyElement(el, close = true)
            "polyline" -> parsePolyElement(el, close = false)
            "line" -> parseLineElement(el)
            else -> null
        }
        if (!rawTokens.isNullOrEmpty()) {
            val transformed = transformTokens(rawTokens, nextMatrix)
            val bounds = computeTokenBounds(transformed)
            if (bounds != null && (bounds[2] - bounds[0] > 0.001f || bounds[3] - bounds[1] > 0.001f)) {
                val idName = el.getAttribute("id")
                val fillCol = if (nextStyle.fillNone) null else nextStyle.fillColor
                val opacityMult = (nextStyle.fillOpacity * nextStyle.opacity).coerceIn(0f, 1f)
                val fillPct = (opacityMult * 100f).roundToInt().coerceIn(0, 100)
                val strokeCol = if (nextStyle.strokeNone) null else nextStyle.strokeColor
                val strokeW = nextStyle.strokeWidth * nextMatrix.approxScale()
                if (fillCol != null || (strokeCol != null && strokeW > 0.05f)) {
                    out.add(
                        ParsedSvgElement(
                            tokens = transformed,
                            fillColor = fillCol,
                            fillOpacityPct = fillPct,
                            fillEvenOdd = nextStyle.fillEvenOdd,
                            strokeColor = strokeCol,
                            strokeWidth = strokeW,
                            minX = bounds[0],
                            minY = bounds[1],
                            maxX = bounds[2],
                            maxY = bounds[3],
                            nameHint = idName,
                            groupPath = nextGroupPath
                        )
                    )
                }
            }
        }

        val children = el.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && node is Element) {
                visit(node, nextMatrix, nextStyle, nextGroupPath)
            }
        }
    }

    visit(root, Matrix2D(), SvgStyle(), emptyList())
    return out
}

internal fun SvgVectorCodec.mergeStyleImpl(parent: SvgStyle, el: Element, cssRules: Map<String, String>): SvgStyle {
    var s = parent
    fun applyKv(kRaw: String, vRaw: String) {
        val k = kRaw.trim().lowercase(Locale.ROOT)
        val v = vRaw.trim()
        if (v.isEmpty()) return
        when (k) {
            "fill" -> {
                if (v.equals("none", ignoreCase = true) || v.equals("transparent", ignoreCase = true)) {
                    s = s.copy(fillSet = true, fillNone = true)
                } else {
                    parseSvgColor(v)?.let { col ->
                        s = s.copy(fillSet = true, fillNone = false, fillColor = col)
                    }
                }
            }
            "fill-opacity" -> v.toFloatOrNull()?.let { s = s.copy(fillOpacity = it.coerceIn(0f, 1f)) }
            "opacity" -> v.toFloatOrNull()?.let { s = s.copy(opacity = parent.opacity * it.coerceIn(0f, 1f)) }
            "fill-rule" -> s = s.copy(fillEvenOdd = v.equals("evenodd", ignoreCase = true))
            "stroke" -> {
                if (v.equals("none", ignoreCase = true) || v.equals("transparent", ignoreCase = true)) {
                    s = s.copy(strokeSet = true, strokeNone = true)
                } else {
                    parseSvgColor(v)?.let { col ->
                        s = s.copy(strokeSet = true, strokeNone = false, strokeColor = col)
                    }
                }
            }
            "stroke-width" -> {
                v.removeSuffix("px").trim().toFloatOrNull()?.let { w ->
                    s = s.copy(strokeWidth = w.coerceAtLeast(0f))
                }
            }
        }
    }
    fun applyCssDecl(decl: String?) {
        if (decl.isNullOrBlank()) return
        for (part in decl.split(';')) {
            val colon = part.indexOf(':')
            if (colon > 0) {
                applyKv(part.substring(0, colon), part.substring(colon + 1))
            }
        }
    }
    el.attrOrNull("class")?.split(Regex("\\s+"))?.forEach { cls ->
        applyCssDecl(cssRules[".$cls"])
    }
    el.attrOrNull("id")?.let { id ->
        applyCssDecl(cssRules["#$id"])
    }
    val attrs = el.attributes
    for (i in 0 until attrs.length) {
        val attr = attrs.item(i) ?: continue
        val attrName = attr.nodeName
        val attrVal = attr.nodeValue
        if (!attrName.isNullOrBlank() && attrVal != null && !attrName.equals("style", ignoreCase = true)) {
            applyKv(attrName, attrVal)
        }
    }
    applyCssDecl(el.attrOrNull("style"))
    return s
}

internal fun SvgVectorCodec.parseRectElementImpl(el: Element): List<PathToken>? {
    val x = parseLen(el.attrOrNull("x"), 0f)
    val y = parseLen(el.attrOrNull("y"), 0f)
    val w = parseLen(el.attrOrNull("width"), 0f)
    val h = parseLen(el.attrOrNull("height"), 0f)
    if (w <= 0f || h <= 0f) return null
    val rxAttr = el.attrOrNull("rx")
    val ryAttr = el.attrOrNull("ry")
    var rx = parseLen(rxAttr ?: ryAttr, 0f).coerceIn(0f, w * 0.5f)
    var ry = parseLen(ryAttr ?: rxAttr, 0f).coerceIn(0f, h * 0.5f)
    if (rx <= 0.01f && ry <= 0.01f) {
        return listOf(
            PathToken.MoveTo(x, y),
            PathToken.LineTo(x + w, y),
            PathToken.LineTo(x + w, y + h),
            PathToken.LineTo(x, y + h),
            PathToken.Close
        )
    }
    if (rx <= 0f) rx = ry
    if (ry <= 0f) ry = rx
    val k = 0.5522848f
    val kx = rx * k
    val ky = ry * k
    return listOf(
        PathToken.MoveTo(x + rx, y),
        PathToken.LineTo(x + w - rx, y),
        PathToken.CubicTo(x + w - rx + kx, y, x + w, y + ry - ky, x + w, y + ry),
        PathToken.LineTo(x + w, y + h - ry),
        PathToken.CubicTo(x + w, y + h - ry + ky, x + w - rx + kx, y + h, x + w - rx, y + h),
        PathToken.LineTo(x + rx, y + h),
        PathToken.CubicTo(x + rx - kx, y + h, x, y + h - ry + ky, x, y + h - ry),
        PathToken.LineTo(x, y + ry),
        PathToken.CubicTo(x, y + ry - ky, x + rx - kx, y, x + rx, y),
        PathToken.Close
    )
}

internal fun SvgVectorCodec.parseCircleElementImpl(el: Element): List<PathToken>? {
    val cx = parseLen(el.attrOrNull("cx"), 0f)
    val cy = parseLen(el.attrOrNull("cy"), 0f)
    val r = parseLen(el.attrOrNull("r"), 0f)
    if (r <= 0f) return null
    return buildEllipseTokens(cx, cy, r, r)
}

internal fun SvgVectorCodec.parseEllipseElementImpl(el: Element): List<PathToken>? {
    val cx = parseLen(el.attrOrNull("cx"), 0f)
    val cy = parseLen(el.attrOrNull("cy"), 0f)
    val rx = parseLen(el.attrOrNull("rx"), 0f)
    val ry = parseLen(el.attrOrNull("ry"), 0f)
    if (rx <= 0f || ry <= 0f) return null
    return buildEllipseTokens(cx, cy, rx, ry)
}

internal fun SvgVectorCodec.buildEllipseTokensImpl(cx: Float, cy: Float, rx: Float, ry: Float): List<PathToken> {
    val kx = rx * 0.5522848f
    val ky = ry * 0.5522848f
    return listOf(
        PathToken.MoveTo(cx, cy - ry),
        PathToken.CubicTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy),
        PathToken.CubicTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry),
        PathToken.CubicTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy),
        PathToken.CubicTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry),
        PathToken.Close
    )
}

internal fun SvgVectorCodec.parsePolyElementImpl(el: Element, close: Boolean): List<PathToken>? {
    val ptsStr = el.attrOrNull("points") ?: return null
    val nums = extractFloats(ptsStr)
    if (nums.size < 4) return null
    val out = ArrayList<PathToken>(nums.size / 2 + 1)
    out.add(PathToken.MoveTo(nums[0], nums[1]))
    var i = 2
    while (i + 1 < nums.size) {
        out.add(PathToken.LineTo(nums[i], nums[i + 1]))
        i += 2
    }
    if (close) out.add(PathToken.Close)
    return out
}

internal fun SvgVectorCodec.parseLineElementImpl(el: Element): List<PathToken> {
    val x1 = parseLen(el.attrOrNull("x1"), 0f)
    val y1 = parseLen(el.attrOrNull("y1"), 0f)
    val x2 = parseLen(el.attrOrNull("x2"), 0f)
    val y2 = parseLen(el.attrOrNull("y2"), 0f)
    return listOf(PathToken.MoveTo(x1, y1), PathToken.LineTo(x2, y2))
}

internal fun SvgVectorCodec.parseLenImpl(s: String?, def: Float): Float {
    if (s.isNullOrBlank()) return def
    return s.trim().removeSuffix("px").removeSuffix("pt").toFloatOrNull() ?: def
}

internal fun SvgVectorCodec.parseTransformListImpl(raw: String): Matrix2D {
    var mat = Matrix2D()
    val cmdRegex = Regex("(matrix|translate|scale|rotate|skewX|skewY)\\s*\\(([^)]*)\\)", RegexOption.IGNORE_CASE)
    for (m in cmdRegex.findAll(raw)) {
        val name = m.groupValues[1].lowercase(Locale.ROOT)
        val args = extractFloats(m.groupValues[2])
        val t = when (name) {
            "matrix" -> if (args.size >= 6) Matrix2D(args[0], args[1], args[2], args[3], args[4], args[5]) else Matrix2D()
            "translate" -> Matrix2D(1f, 0f, 0f, 1f, args.getOrElse(0) { 0f }, args.getOrElse(1) { 0f })
            "scale" -> {
                val sx = args.getOrElse(0) { 1f }
                val sy = args.getOrElse(1) { sx }
                Matrix2D(sx, 0f, 0f, sy, 0f, 0f)
            }
            "rotate" -> {
                val deg = args.getOrElse(0) { 0f }
                val rad = deg * PI / 180.0
                val cs = cos(rad).toFloat()
                val sn = sin(rad).toFloat()
                if (args.size >= 3) {
                    val cx = args[1]
                    val cy = args[2]
                    Matrix2D(1f, 0f, 0f, 1f, cx, cy)
                        .concat(Matrix2D(cs, sn, -sn, cs, 0f, 0f))
                        .concat(Matrix2D(1f, 0f, 0f, 1f, -cx, -cy))
                } else {
                    Matrix2D(cs, sn, -sn, cs, 0f, 0f)
                }
            }
            "skewx" -> Matrix2D(1f, 0f, tan(args.getOrElse(0) { 0f } * PI / 180.0).toFloat(), 1f, 0f, 0f)
            "skewy" -> Matrix2D(1f, tan(args.getOrElse(0) { 0f } * PI / 180.0).toFloat(), 0f, 1f, 0f, 0f)
            else -> Matrix2D()
        }
        mat = mat.concat(t)
    }
    return mat
}

internal fun SvgVectorCodec.transformTokensImpl(tokens: List<PathToken>, m: Matrix2D): List<PathToken> {
    if (m.a == 1f && m.b == 0f && m.c == 0f && m.d == 1f && m.e == 0f && m.f == 0f) return tokens
    return tokens.map { tok ->
        when (tok) {
            is PathToken.MoveTo -> PathToken.MoveTo(m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y))
            is PathToken.LineTo -> PathToken.LineTo(m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y))
            is PathToken.QuadTo -> PathToken.QuadTo(
                m.mapX(tok.cx, tok.cy), m.mapY(tok.cx, tok.cy),
                m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y)
            )
            is PathToken.CubicTo -> PathToken.CubicTo(
                m.mapX(tok.c1x, tok.c1y), m.mapY(tok.c1x, tok.c1y),
                m.mapX(tok.c2x, tok.c2y), m.mapY(tok.c2x, tok.c2y),
                m.mapX(tok.x, tok.y), m.mapY(tok.x, tok.y)
            )
            PathToken.Close -> PathToken.Close
        }
    }
}

internal fun SvgVectorCodec.computeTokenBoundsImpl(tokens: List<PathToken>): FloatArray? {
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    fun acc(x: Float, y: Float) {
        if (x.isFinite() && y.isFinite()) {
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
        }
    }
    for (t in tokens) {
        when (t) {
            is PathToken.MoveTo -> acc(t.x, t.y)
            is PathToken.LineTo -> acc(t.x, t.y)
            is PathToken.QuadTo -> {
                acc(t.cx, t.cy)
                acc(t.x, t.y)
            }
            is PathToken.CubicTo -> {
                acc(t.c1x, t.c1y)
                acc(t.c2x, t.c2y)
                acc(t.x, t.y)
            }
            PathToken.Close -> Unit
        }
    }
    return if (minX.isFinite()) floatArrayOf(minX, minY, maxX, maxY) else null
}

internal fun SvgVectorCodec.parseSvgPathDImpl(d: String): List<PathToken> {
    val out = ArrayList<PathToken>()
    val len = d.length
    var i = 0
    var curCmd = ' '
    var curX = 0f
    var curY = 0f
    var startX = 0f
    var startY = 0f
    var lastCtrlX = 0f
    var lastCtrlY = 0f
    var prevCmd = ' '

    fun skipSeparators() {
        while (i < len) {
            val ch = d[i]
            if (ch == ' ' || ch == ',' || ch == '\t' || ch == '\n' || ch == '\r') i++ else break
        }
    }
    fun nextNumber(): Float? {
        skipSeparators()
        if (i >= len) return null
        val start = i
        if (d[i] == '+' || d[i] == '-') i++
        var hasDot = false
        var hasDigit = false
        while (i < len) {
            val ch = d[i]
            if (ch in '0'..'9') {
                hasDigit = true; i++
            } else if (ch == '.' && !hasDot) {
                hasDot = true; i++
            } else if ((ch == 'e' || ch == 'E') && hasDigit) {
                i++
                if (i < len && (d[i] == '+' || d[i] == '-')) i++
            } else break
        }
        if (!hasDigit) {
            i = start
            return null
        }
        return d.substring(start, i).toFloatOrNull()
    }
    fun nextFlag(): Int? {
        skipSeparators()
        if (i >= len) return null
        val ch = d[i]
        return if (ch == '0' || ch == '1') {
            i++
            ch - '0'
        } else null
    }

    while (i < len) {
        skipSeparators()
        if (i >= len) break
        val ch = d[i]
        if ((ch in 'A'..'Z') || (ch in 'a'..'z')) {
            curCmd = ch
            i++
        } else if (curCmd == ' ') {
            break
        }
        when (curCmd) {
            'M', 'm' -> {
                val rel = curCmd == 'm'
                val x = nextNumber() ?: break
                val y = nextNumber() ?: break
                curX = if (rel) curX + x else x
                curY = if (rel) curY + y else y
                startX = curX; startY = curY
                out.add(PathToken.MoveTo(curX, curY))
                lastCtrlX = curX; lastCtrlY = curY
                prevCmd = curCmd
                curCmd = if (rel) 'l' else 'L'
            }
            'L', 'l' -> {
                val rel = curCmd == 'l'
                val x = nextNumber() ?: break
                val y = nextNumber() ?: break
                curX = if (rel) curX + x else x
                curY = if (rel) curY + y else y
                out.add(PathToken.LineTo(curX, curY))
                lastCtrlX = curX; lastCtrlY = curY
                prevCmd = curCmd
            }
            'H', 'h' -> {
                val rel = curCmd == 'h'
                val x = nextNumber() ?: break
                curX = if (rel) curX + x else x
                out.add(PathToken.LineTo(curX, curY))
                lastCtrlX = curX; lastCtrlY = curY
                prevCmd = curCmd
            }
            'V', 'v' -> {
                val rel = curCmd == 'v'
                val y = nextNumber() ?: break
                curY = if (rel) curY + y else y
                out.add(PathToken.LineTo(curX, curY))
                lastCtrlX = curX; lastCtrlY = curY
                prevCmd = curCmd
            }
            'C', 'c' -> {
                val rel = curCmd == 'c'
                val x1 = nextNumber() ?: break
                val y1 = nextNumber() ?: break
                val x2 = nextNumber() ?: break
                val y2 = nextNumber() ?: break
                val x = nextNumber() ?: break
                val y = nextNumber() ?: break
                val ax1 = if (rel) curX + x1 else x1
                val ay1 = if (rel) curY + y1 else y1
                val ax2 = if (rel) curX + x2 else x2
                val ay2 = if (rel) curY + y2 else y2
                val ax = if (rel) curX + x else x
                val ay = if (rel) curY + y else y
                out.add(PathToken.CubicTo(ax1, ay1, ax2, ay2, ax, ay))
                lastCtrlX = ax2; lastCtrlY = ay2
                curX = ax; curY = ay
                prevCmd = curCmd
            }
            'S', 's' -> {
                val rel = curCmd == 's'
                val x2 = nextNumber() ?: break
                val y2 = nextNumber() ?: break
                val x = nextNumber() ?: break
                val y = nextNumber() ?: break
                val refl = prevCmd in charArrayOf('C', 'c', 'S', 's')
                val ax1 = if (refl) 2f * curX - lastCtrlX else curX
                val ay1 = if (refl) 2f * curY - lastCtrlY else curY
                val ax2 = if (rel) curX + x2 else x2
                val ay2 = if (rel) curY + y2 else y2
                val ax = if (rel) curX + x else x
                val ay = if (rel) curY + y else y
                out.add(PathToken.CubicTo(ax1, ay1, ax2, ay2, ax, ay))
                lastCtrlX = ax2; lastCtrlY = ay2
                curX = ax; curY = ay
                prevCmd = curCmd
            }
            'Q', 'q' -> {
                val rel = curCmd == 'q'
                val cx = nextNumber() ?: break
                val cy = nextNumber() ?: break
                val x = nextNumber() ?: break
                val y = nextNumber() ?: break
                val acx = if (rel) curX + cx else cx
                val acy = if (rel) curY + cy else cy
                val ax = if (rel) curX + x else x
                val ay = if (rel) curY + y else y
                out.add(PathToken.QuadTo(acx, acy, ax, ay))
                lastCtrlX = acx; lastCtrlY = acy
                curX = ax; curY = ay
                prevCmd = curCmd
            }
            'T', 't' -> {
                val rel = curCmd == 't'
                val x = nextNumber() ?: break
                val y = nextNumber() ?: break
                val refl = prevCmd in charArrayOf('Q', 'q', 'T', 't')
                val acx = if (refl) 2f * curX - lastCtrlX else curX
                val acy = if (refl) 2f * curY - lastCtrlY else curY
                val ax = if (rel) curX + x else x
                val ay = if (rel) curY + y else y
                out.add(PathToken.QuadTo(acx, acy, ax, ay))
                lastCtrlX = acx; lastCtrlY = acy
                curX = ax; curY = ay
                prevCmd = curCmd
            }
            'A', 'a' -> {
                val rel = curCmd == 'a'
                val rx = nextNumber() ?: break
                val ry = nextNumber() ?: break
                val xAxisRot = nextNumber() ?: break
                val largeArc = nextFlag() ?: break
                val sweep = nextFlag() ?: break
                val x = nextNumber() ?: break
                val y = nextNumber() ?: break
                val ax = if (rel) curX + x else x
                val ay = if (rel) curY + y else y
                arcToCubicTokens(curX, curY, rx, ry, xAxisRot, largeArc != 0, sweep != 0, ax, ay, out)
                curX = ax; curY = ay
                lastCtrlX = curX; lastCtrlY = curY
                prevCmd = curCmd
            }
            'Z', 'z' -> {
                out.add(PathToken.Close)
                curX = startX; curY = startY
                lastCtrlX = curX; lastCtrlY = curY
                prevCmd = curCmd
            }
            else -> break
        }
    }
    return out
}

internal fun SvgVectorCodec.arcToCubicTokensImpl(
        x0: Float, y0: Float,
        rxIn: Float, ryIn: Float,
        angleDeg: Float,
        largeArcFlag: Boolean,
        sweepFlag: Boolean,
        x: Float, y: Float,
        out: MutableList<PathToken>
    ) {
    if (abs(x0 - x) < 1e-4f && abs(y0 - y) < 1e-4f) return
    var rx = abs(rxIn.toDouble())
    var ry = abs(ryIn.toDouble())
    if (rx < 1e-4 || ry < 1e-4) {
        out.add(PathToken.LineTo(x, y))
        return
    }
    val phi = angleDeg * PI / 180.0
    val cosPhi = cos(phi)
    val sinPhi = sin(phi)
    val dx2 = (x0 - x) * 0.5
    val dy2 = (y0 - y) * 0.5
    val x1p = cosPhi * dx2 + sinPhi * dy2
    val y1p = -sinPhi * dx2 + cosPhi * dy2

    val lambda = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
    if (lambda > 1.0) {
        val s = sqrt(lambda)
        rx *= s
        ry *= s
    }
    val rx2 = rx * rx
    val ry2 = ry * ry
    val x1p2 = x1p * x1p
    val y1p2 = y1p * y1p
    val num = max(0.0, rx2 * ry2 - rx2 * y1p2 - ry2 * x1p2)
    val den = rx2 * y1p2 + ry2 * x1p2
    val coef = (if (largeArcFlag == sweepFlag) -1.0 else 1.0) * sqrt(if (den > 1e-12) num / den else 0.0)
    val cxp = coef * (rx * y1p / ry)
    val cyp = coef * -(ry * x1p / rx)
    val cx = cosPhi * cxp - sinPhi * cyp + (x0 + x) * 0.5
    val cy = sinPhi * cxp + cosPhi * cyp + (y0 + y) * 0.5

    fun vecAngle(ux: Double, uy: Double, vx: Double, vy: Double): Double {
        val dot = ux * vx + uy * vy
        val len = sqrt((ux * ux + uy * uy) * (vx * vx + vy * vy)).coerceAtLeast(1e-12)
        val ang = acos((dot / len).coerceIn(-1.0, 1.0))
        return if (ux * vy - uy * vx < 0.0) -ang else ang
    }

    val ux = (x1p - cxp) / rx
    val uy = (y1p - cyp) / ry
    val vx = (-x1p - cxp) / rx
    val vy = (-y1p - cyp) / ry
    val theta1 = vecAngle(1.0, 0.0, ux, uy)
    var dTheta = vecAngle(ux, uy, vx, vy)
    if (!sweepFlag && dTheta > 0.0) dTheta -= 2.0 * PI
    if (sweepFlag && dTheta < 0.0) dTheta += 2.0 * PI

    val segs = max(1, ceil(abs(dTheta) / (PI / 2.0)).toInt())
    val delta = dTheta / segs
    val alpha = 4.0 / 3.0 * tan(delta / 4.0)
    for (k in 0 until segs) {
        val t1 = theta1 + k * delta
        val t2 = t1 + delta
        val cos1 = cos(t1); val sin1 = sin(t1)
        val cos2 = cos(t2); val sin2 = sin(t2)
        val p1x = cos1 - alpha * sin1
        val p1y = sin1 + alpha * cos1
        val p2x = cos2 + alpha * sin2
        val p2y = sin2 - alpha * cos2

        val c1x = (cosPhi * rx * p1x - sinPhi * ry * p1y + cx).toFloat()
        val c1y = (sinPhi * rx * p1x + cosPhi * ry * p1y + cy).toFloat()
        val c2x = (cosPhi * rx * p2x - sinPhi * ry * p2y + cx).toFloat()
        val c2y = (sinPhi * rx * p2x + cosPhi * ry * p2y + cy).toFloat()
        val ex = if (k == segs - 1) x else (cosPhi * rx * cos2 - sinPhi * ry * sin2 + cx).toFloat()
        val ey = if (k == segs - 1) y else (sinPhi * rx * cos2 + cosPhi * ry * sin2 + cy).toFloat()
        out.add(PathToken.CubicTo(c1x, c1y, c2x, c2y, ex, ey))
    }
}

internal fun SvgVectorCodec.extractFloatsImpl(raw: String): List<Float> {
    val regex = Regex("[-+]?(?:\\d*\\.\\d+|\\d+\\.?)(?:[eE][-+]?\\d+)?")
    return regex.findAll(raw).mapNotNull { it.value.toFloatOrNull() }.toList()
}

internal fun SvgVectorCodec.parseSvgColorImpl(raw: String): Int? {
    val c = raw.trim().lowercase(Locale.ROOT)
    if (c == "none" || c == "transparent") return null
    if (c.startsWith("#")) {
        val hex = c.substring(1)
        return when (hex.length) {
            3 -> {
                val r = "${hex[0]}${hex[0]}".toIntOrNull(16) ?: return null
                val g = "${hex[1]}${hex[1]}".toIntOrNull(16) ?: return null
                val b = "${hex[2]}${hex[2]}".toIntOrNull(16) ?: return null
                rgb(r, g, b)
            }
            6 -> {
                val v = hex.toIntOrNull(16) ?: return null
                (0xFF shl 24) or v
            }
            8 -> {
                val rgbVal = hex.substring(0, 6).toIntOrNull(16) ?: return null
                val a = hex.substring(6, 8).toIntOrNull(16) ?: return null
                (a shl 24) or rgbVal
            }
            else -> null
        }
    }
    if (c.startsWith("rgb")) {
        val vals = extractFloats(c)
        if (vals.size >= 3) {
            val r = vals[0].roundToInt().coerceIn(0, 255)
            val g = vals[1].roundToInt().coerceIn(0, 255)
            val b = vals[2].roundToInt().coerceIn(0, 255)
            val a = if (vals.size >= 4) (vals[3] * 255f).roundToInt().coerceIn(0, 255) else 255
            return argb(a, r, g, b)
        }
    }
    return NAMED_COLORS[c]
}

// =========================================================================
// SVG Code Generation (Export & Copy Code)
// =========================================================================

