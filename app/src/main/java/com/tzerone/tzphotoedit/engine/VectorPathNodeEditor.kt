package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM-testable vector node/handle editor for ShapeLayer.
 * Supports parsing CUSTOM_PATH commands (M/L/Q/C/Z) and converting primitive ShapeLayer shapes
 * into editable Bezier subpaths, moving anchors/handles, De Casteljau segment splitting,
 * smooth/corner handle conversion, open/close toggling, node deletion, and tight bounds recomputation.
 */
object VectorPathNodeEditor {

    data class EditableNode(
        val x: Float,
        val y: Float,
        val ctrlInX: Float = x,
        val ctrlInY: Float = y,
        val ctrlOutX: Float = x,
        val ctrlOutY: Float = y
    ) {
        fun hasIn(): Boolean = hypot(ctrlInX - x, ctrlInY - y) > 1e-4f
        fun hasOut(): Boolean = hypot(ctrlOutX - x, ctrlOutY - y) > 1e-4f
    }

    data class EditableSubpath(
        val nodes: List<EditableNode>,
        val closed: Boolean
    )

    data class HitResult(
        val subpathIdx: Int,
        val nodeIdx: Int,
        val part: Int // 0 = anchor, 1 = ctrlIn, 2 = ctrlOut
    )

    data class SegmentHitResult(
        val subpathIdx: Int,
        val segmentStartNodeIdx: Int,
        val t: Float,
        val distPx: Float
    )

    fun extractSubpaths(layer: ShapeLayer): List<EditableSubpath> {
        val cvp = layer.customVectorPath
        if (layer.shapeLabel == BoundedShapeLabel.CUSTOM_PATH && cvp != null && cvp.commands.isNotBlank()) {
            return tokensToSubpaths(MultiSelectAndArtboardMath.parsePathCommands(cvp.commands))
        }
        return primitiveToSubpaths(layer)
    }

    fun tokensToSubpaths(tokens: List<PathToken>): List<EditableSubpath> {
        val out = ArrayList<EditableSubpath>()
        var curNodes = ArrayList<EditableNode>()
        var curClosed = false

        fun flush() {
            if (curNodes.isEmpty()) return
            if (curClosed && curNodes.size >= 2) {
                val first = curNodes.first()
                val last = curNodes.last()
                if (hypot(last.x - first.x, last.y - first.y) <= 1e-3f) {
                    curNodes[0] = first.copy(ctrlInX = last.ctrlInX, ctrlInY = last.ctrlInY)
                    curNodes.removeAt(curNodes.lastIndex)
                }
            }
            if (curNodes.isNotEmpty()) {
                out.add(EditableSubpath(curNodes.toList(), curClosed))
            }
            curNodes = ArrayList()
            curClosed = false
        }

        for (tok in tokens) {
            when (tok) {
                is PathToken.MoveTo -> {
                    flush()
                    curNodes.add(EditableNode(tok.x, tok.y))
                }
                is PathToken.LineTo -> {
                    if (curNodes.isEmpty()) {
                        curNodes.add(EditableNode(tok.x, tok.y))
                    } else {
                        val lastIdx = curNodes.lastIndex
                        val prev = curNodes[lastIdx]
                        curNodes[lastIdx] = prev.copy(ctrlOutX = prev.x, ctrlOutY = prev.y)
                        curNodes.add(EditableNode(tok.x, tok.y))
                    }
                }
                is PathToken.QuadTo -> {
                    if (curNodes.isEmpty()) {
                        curNodes.add(EditableNode(tok.x, tok.y))
                    } else {
                        val lastIdx = curNodes.lastIndex
                        val prev = curNodes[lastIdx]
                        val c1x = prev.x + (2f / 3f) * (tok.cx - prev.x)
                        val c1y = prev.y + (2f / 3f) * (tok.cy - prev.y)
                        val c2x = tok.x + (2f / 3f) * (tok.cx - tok.x)
                        val c2y = tok.y + (2f / 3f) * (tok.cy - tok.y)
                        curNodes[lastIdx] = prev.copy(ctrlOutX = c1x, ctrlOutY = c1y)
                        curNodes.add(EditableNode(tok.x, tok.y, c2x, c2y, tok.x, tok.y))
                    }
                }
                is PathToken.CubicTo -> {
                    if (curNodes.isEmpty()) {
                        curNodes.add(EditableNode(tok.x, tok.y, tok.c2x, tok.c2y, tok.x, tok.y))
                    } else {
                        val lastIdx = curNodes.lastIndex
                        val prev = curNodes[lastIdx]
                        curNodes[lastIdx] = prev.copy(ctrlOutX = tok.c1x, ctrlOutY = tok.c1y)
                        curNodes.add(EditableNode(tok.x, tok.y, tok.c2x, tok.c2y, tok.x, tok.y))
                    }
                }
                PathToken.Close -> {
                    curClosed = true
                    flush()
                }
            }
        }
        flush()
        return out
    }

    fun subpathsToTokens(subpaths: List<EditableSubpath>): List<PathToken> {
        val out = ArrayList<PathToken>()
        for (sp in subpaths) {
            val nodes = sp.nodes
            if (nodes.isEmpty()) continue
            out.add(PathToken.MoveTo(nodes[0].x, nodes[0].y))
            for (i in 1 until nodes.size) {
                val prev = nodes[i - 1]
                val cur = nodes[i]
                if (prev.hasOut() || cur.hasIn()) {
                    out.add(
                        PathToken.CubicTo(
                            prev.ctrlOutX, prev.ctrlOutY,
                            cur.ctrlInX, cur.ctrlInY,
                            cur.x, cur.y
                        )
                    )
                } else {
                    out.add(PathToken.LineTo(cur.x, cur.y))
                }
            }
            if (sp.closed && nodes.size >= 2) {
                val last = nodes.last()
                val first = nodes.first()
                if (last.hasOut() || first.hasIn()) {
                    out.add(
                        PathToken.CubicTo(
                            last.ctrlOutX, last.ctrlOutY,
                            first.ctrlInX, first.ctrlInY,
                            first.x, first.y
                        )
                    )
                }
                out.add(PathToken.Close)
            }
        }
        return out
    }

    fun subpathsToSerializedPath(subpaths: List<EditableSubpath>, fillEvenOdd: Boolean): SerializedVectorPath {
        val tokens = subpathsToTokens(subpaths)
        return SerializedVectorPath(
            fillEvenOdd = fillEvenOdd,
            commands = MultiSelectAndArtboardMath.formatPathCommands(tokens)
        )
    }

    fun hitTestNodeOrHandle(
        layerWidth: Float,
        layerHeight: Float,
        subpaths: List<EditableSubpath>,
        normX: Float,
        normY: Float,
        hitThresholdPx: Float
    ): HitResult? {
        var best: HitResult? = null
        var bestDist = hitThresholdPx
        val w = layerWidth.coerceAtLeast(0.5f)
        val h = layerHeight.coerceAtLeast(0.5f)
        // Priority 1: anchor points
        for (spIdx in subpaths.indices) {
            val nodes = subpaths[spIdx].nodes
            for (nIdx in nodes.indices) {
                val n = nodes[nIdx]
                val d = hypot((n.x - normX) * w, (n.y - normY) * h)
                if (d < bestDist) {
                    bestDist = d
                    best = HitResult(spIdx, nIdx, 0)
                }
            }
        }
        if (best != null) return best
        // Priority 2: control handles
        for (spIdx in subpaths.indices) {
            val nodes = subpaths[spIdx].nodes
            for (nIdx in nodes.indices) {
                val n = nodes[nIdx]
                if (n.hasIn()) {
                    val dIn = hypot((n.ctrlInX - normX) * w, (n.ctrlInY - normY) * h)
                    if (dIn < bestDist) {
                        bestDist = dIn
                        best = HitResult(spIdx, nIdx, 1)
                    }
                }
                if (n.hasOut()) {
                    val dOut = hypot((n.ctrlOutX - normX) * w, (n.ctrlOutY - normY) * h)
                    if (dOut < bestDist) {
                        bestDist = dOut
                        best = HitResult(spIdx, nIdx, 2)
                    }
                }
            }
        }
        return best
    }

    fun moveNodeOrHandle(
        subpaths: List<EditableSubpath>,
        subpathIdx: Int,
        nodeIdx: Int,
        part: Int,
        newNormX: Float,
        newNormY: Float,
        symmetricHandles: Boolean = false
    ): List<EditableSubpath> {
        if (subpathIdx !in subpaths.indices) return subpaths
        val sp = subpaths[subpathIdx]
        if (nodeIdx !in sp.nodes.indices) return subpaths
        val old = sp.nodes[nodeIdx]
        val updated = when (part) {
            1 -> {
                if (symmetricHandles && old.hasOut()) {
                    val dx = old.x - newNormX
                    val dy = old.y - newNormY
                    val outLen = hypot(old.ctrlOutX - old.x, old.ctrlOutY - old.y)
                    val inLen = hypot(dx, dy).coerceAtLeast(1e-5f)
                    val scale = outLen / inLen
                    old.copy(
                        ctrlInX = newNormX,
                        ctrlInY = newNormY,
                        ctrlOutX = old.x + dx * scale,
                        ctrlOutY = old.y + dy * scale
                    )
                } else {
                    old.copy(ctrlInX = newNormX, ctrlInY = newNormY)
                }
            }
            2 -> {
                if (symmetricHandles && old.hasIn()) {
                    val dx = old.x - newNormX
                    val dy = old.y - newNormY
                    val inLen = hypot(old.ctrlInX - old.x, old.ctrlInY - old.y)
                    val outLen = hypot(dx, dy).coerceAtLeast(1e-5f)
                    val scale = inLen / outLen
                    old.copy(
                        ctrlOutX = newNormX,
                        ctrlOutY = newNormY,
                        ctrlInX = old.x + dx * scale,
                        ctrlInY = old.y + dy * scale
                    )
                } else {
                    old.copy(ctrlOutX = newNormX, ctrlOutY = newNormY)
                }
            }
            else -> {
                val dx = newNormX - old.x
                val dy = newNormY - old.y
                old.copy(
                    x = newNormX,
                    y = newNormY,
                    ctrlInX = old.ctrlInX + dx,
                    ctrlInY = old.ctrlInY + dy,
                    ctrlOutX = old.ctrlOutX + dx,
                    ctrlOutY = old.ctrlOutY + dy
                )
            }
        }
        val nextNodes = sp.nodes.toMutableList()
        nextNodes[nodeIdx] = updated
        return subpaths.toMutableList().apply {
            this[subpathIdx] = sp.copy(nodes = nextNodes)
        }
    }

    fun toggleSmoothCorner(
        subpaths: List<EditableSubpath>,
        subpathIdx: Int,
        nodeIdx: Int
    ): List<EditableSubpath> {
        if (subpathIdx !in subpaths.indices) return subpaths
        val sp = subpaths[subpathIdx]
        val nodes = sp.nodes
        if (nodeIdx !in nodes.indices || nodes.size < 2) return subpaths
        val cur = nodes[nodeIdx]
        val updated = if (cur.hasIn() || cur.hasOut()) {
            // Convert smooth/bezier node to sharp corner (retract handles)
            cur.copy(ctrlInX = cur.x, ctrlInY = cur.y, ctrlOutX = cur.x, ctrlOutY = cur.y)
        } else {
            // Promote corner node to smooth node using tangent from neighbors
            val prevIdx = if (nodeIdx > 0) nodeIdx - 1 else if (sp.closed) nodes.lastIndex else -1
            val nextIdx = if (nodeIdx < nodes.lastIndex) nodeIdx + 1 else if (sp.closed) 0 else -1
            val prev = if (prevIdx >= 0) nodes[prevIdx] else null
            val next = if (nextIdx >= 0) nodes[nextIdx] else null
            val tx: Float
            val ty: Float
            when {
                prev != null && next != null -> {
                    tx = next.x - prev.x
                    ty = next.y - prev.y
                }
                next != null -> {
                    tx = next.x - cur.x
                    ty = next.y - cur.y
                }
                prev != null -> {
                    tx = cur.x - prev.x
                    ty = cur.y - prev.y
                }
                else -> return subpaths
            }
            val len = hypot(tx, ty).coerceAtLeast(1e-4f)
            val ux = tx / len
            val uy = ty / len
            val prevDist = prev?.let { hypot(cur.x - it.x, cur.y - it.y) * 0.28f } ?: 0.08f
            val nextDist = next?.let { hypot(it.x - cur.x, it.y - cur.y) * 0.28f } ?: 0.08f
            cur.copy(
                ctrlInX = if (prev != null) cur.x - ux * prevDist else cur.x,
                ctrlInY = if (prev != null) cur.y - uy * prevDist else cur.y,
                ctrlOutX = if (next != null) cur.x + ux * nextDist else cur.x,
                ctrlOutY = if (next != null) cur.y + uy * nextDist else cur.y
            )
        }
        val nextList = nodes.toMutableList()
        nextList[nodeIdx] = updated
        return subpaths.toMutableList().apply { this[subpathIdx] = sp.copy(nodes = nextList) }
    }

    fun deleteNode(
        subpaths: List<EditableSubpath>,
        subpathIdx: Int,
        nodeIdx: Int
    ): List<EditableSubpath> {
        if (subpathIdx !in subpaths.indices) return subpaths
        val sp = subpaths[subpathIdx]
        if (nodeIdx !in sp.nodes.indices) return subpaths
        if (sp.nodes.size <= 2) {
            if (subpaths.size <= 1) return subpaths
            return subpaths.toMutableList().apply { removeAt(subpathIdx) }
        }
        val nextNodes = sp.nodes.toMutableList()
        nextNodes.removeAt(nodeIdx)
        val nextClosed = if (nextNodes.size < 3) false else sp.closed
        return subpaths.toMutableList().apply {
            this[subpathIdx] = sp.copy(nodes = nextNodes, closed = nextClosed)
        }
    }

    fun toggleSubpathClosed(subpaths: List<EditableSubpath>, subpathIdx: Int): List<EditableSubpath> {
        if (subpathIdx !in subpaths.indices) return subpaths
        val sp = subpaths[subpathIdx]
        if (sp.nodes.size < 2) return subpaths
        return subpaths.toMutableList().apply {
            this[subpathIdx] = sp.copy(closed = !sp.closed)
        }
    }

    fun hitTestClosestSegment(
        layerWidth: Float,
        layerHeight: Float,
        subpaths: List<EditableSubpath>,
        normX: Float,
        normY: Float,
        maxDistPx: Float
    ): SegmentHitResult? {
        val w = layerWidth.coerceAtLeast(0.5f)
        val h = layerHeight.coerceAtLeast(0.5f)
        var best: SegmentHitResult? = null
        var bestDist = maxDistPx
        for (spIdx in subpaths.indices) {
            val sp = subpaths[spIdx]
            val n = sp.nodes.size
            if (n < 2) continue
            val segCount = if (sp.closed) n else n - 1
            for (sIdx in 0 until segCount) {
                val p0 = sp.nodes[sIdx]
                val p3 = sp.nodes[(sIdx + 1) % n]
                val isCurve = p0.hasOut() || p3.hasIn()
                val steps = if (isCurve) 24 else 12
                for (step in 1 until steps) {
                    val t = step.toFloat() / steps.toFloat()
                    val mt = 1f - t
                    val sx: Float
                    val sy: Float
                    if (isCurve) {
                        sx = mt * mt * mt * p0.x + 3f * mt * mt * t * p0.ctrlOutX + 3f * mt * t * t * p3.ctrlInX + t * t * t * p3.x
                        sy = mt * mt * mt * p0.y + 3f * mt * mt * t * p0.ctrlOutY + 3f * mt * t * t * p3.ctrlInY + t * t * t * p3.y
                    } else {
                        sx = p0.x + (p3.x - p0.x) * t
                        sy = p0.y + (p3.y - p0.y) * t
                    }
                    val dist = hypot((sx - normX) * w, (sy - normY) * h)
                    if (dist < bestDist) {
                        bestDist = dist
                        best = SegmentHitResult(spIdx, sIdx, t, dist)
                    }
                }
            }
        }
        return best
    }

    fun insertNodeOnSegment(
        subpaths: List<EditableSubpath>,
        subpathIdx: Int,
        segStartIdx: Int,
        tRaw: Float
    ): Pair<List<EditableSubpath>, Int> {
        if (subpathIdx !in subpaths.indices) return subpaths to -1
        val sp = subpaths[subpathIdx]
        val nodes = sp.nodes.toMutableList()
        if (nodes.size < 2 || segStartIdx !in nodes.indices) return subpaths to -1
        val nextIdx = (segStartIdx + 1) % nodes.size
        val t = tRaw.coerceIn(0.05f, 0.95f)
        val p0 = nodes[segStartIdx]
        val p3 = nodes[nextIdx]
        val isCurve = p0.hasOut() || p3.hasIn()
        val insertedIdx: Int
        if (!isCurve) {
            val mx = p0.x + (p3.x - p0.x) * t
            val my = p0.y + (p3.y - p0.y) * t
            val newNode = EditableNode(mx, my)
            val insertAt = if (segStartIdx + 1 <= nodes.size) segStartIdx + 1 else nodes.size
            nodes.add(insertAt, newNode)
            insertedIdx = insertAt
        } else {
            val mt = 1f - t
            val p01x = p0.x * mt + p0.ctrlOutX * t
            val p01y = p0.y * mt + p0.ctrlOutY * t
            val p12x = p0.ctrlOutX * mt + p3.ctrlInX * t
            val p12y = p0.ctrlOutY * mt + p3.ctrlInY * t
            val p23x = p3.ctrlInX * mt + p3.x * t
            val p23y = p3.ctrlInY * mt + p3.y * t
            val p012x = p01x * mt + p12x * t
            val p012y = p01y * mt + p12y * t
            val p123x = p12x * mt + p23x * t
            val p123y = p12y * mt + p23y * t
            val qx = p012x * mt + p123x * t
            val qy = p012y * mt + p123y * t
            nodes[segStartIdx] = p0.copy(ctrlOutX = p01x, ctrlOutY = p01y)
            nodes[nextIdx] = p3.copy(ctrlInX = p23x, ctrlInY = p23y)
            val newNode = EditableNode(qx, qy, p012x, p012y, p123x, p123y)
            val insertAt = if (segStartIdx + 1 <= nodes.size) segStartIdx + 1 else nodes.size
            nodes.add(insertAt, newNode)
            insertedIdx = insertAt
        }
        val updated = subpaths.toMutableList().apply { this[subpathIdx] = sp.copy(nodes = nodes) }
        return updated to insertedIdx
    }

    fun appendNodeToOpenSubpath(
        subpaths: List<EditableSubpath>,
        subpathIdx: Int,
        normX: Float,
        normY: Float,
        straight: Boolean
    ): Pair<List<EditableSubpath>, Int> {
        if (subpaths.isEmpty()) {
            val sp = EditableSubpath(listOf(EditableNode(normX, normY)), closed = false)
            return listOf(sp) to 0
        }
        val idx = subpathIdx.coerceIn(0, subpaths.lastIndex)
        val sp = subpaths[idx]
        val nodes = sp.nodes.toMutableList()
        val prev = nodes.lastOrNull()
        val added = if (straight || prev == null) {
            EditableNode(normX, normY)
        } else {
            val rawDx = (normX - prev.x) * 0.25f
            val rawDy = (normY - prev.y) * 0.25f
            val mag = hypot(rawDx, rawDy)
            val dx = if (mag < 0.015f) 0.06f else rawDx
            val dy = if (mag < 0.015f) 0f else rawDy
            EditableNode(normX, normY, normX - dx, normY - dy, normX + dx, normY + dy)
        }
        nodes.add(added)
        val updated = subpaths.toMutableList().apply { this[idx] = sp.copy(nodes = nodes) }
        return updated to nodes.lastIndex
    }

    fun applySubpathsAndRecomputeBounds(
        layer: ShapeLayer,
        subpaths: List<EditableSubpath>,
        fillEvenOdd: Boolean = layer.customVectorPath?.fillEvenOdd ?: false
    ): ShapeLayer {
        if (subpaths.isEmpty()) return layer
        val w = layer.width.coerceAtLeast(1f)
        val h = layer.height.coerceAtLeast(1f)
        var minX = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY

        fun expand(lx: Float, ly: Float) {
            if (lx < minX) minX = lx
            if (lx > maxX) maxX = lx
            if (ly < minY) minY = ly
            if (ly > maxY) maxY = ly
        }

        for (sp in subpaths) {
            val nodes = sp.nodes
            if (nodes.isEmpty()) continue
            for (n in nodes) {
                expand(n.x * w, n.y * h)
            }
            val segCount = if (sp.closed && nodes.size >= 2) nodes.size else nodes.size - 1
            for (i in 0 until segCount) {
                val p0 = nodes[i]
                val p3 = nodes[(i + 1) % nodes.size]
                if (p0.hasOut() || p3.hasIn()) {
                    val x0 = p0.x * w; val y0 = p0.y * h
                    val x1 = p0.ctrlOutX * w; val y1 = p0.ctrlOutY * h
                    val x2 = p3.ctrlInX * w; val y2 = p3.ctrlInY * h
                    val x3 = p3.x * w; val y3 = p3.y * h
                    for (t in findCubicExtrema(x0, x1, x2, x3)) {
                        val mt = 1f - t
                        expand(mt * mt * mt * x0 + 3f * mt * mt * t * x1 + 3f * mt * t * t * x2 + t * t * t * x3,
                            mt * mt * mt * y0 + 3f * mt * mt * t * y1 + 3f * mt * t * t * y2 + t * t * t * y3)
                    }
                    for (t in findCubicExtrema(y0, y1, y2, y3)) {
                        val mt = 1f - t
                        expand(mt * mt * mt * x0 + 3f * mt * mt * t * x1 + 3f * mt * t * t * x2 + t * t * t * x3,
                            mt * mt * mt * y0 + 3f * mt * mt * t * y1 + 3f * mt * t * t * y2 + t * t * t * y3)
                    }
                }
            }
        }
        if (!minX.isFinite() || !minY.isFinite()) return layer
        val newW = max(maxX - minX, 1f)
        val newH = max(maxY - minY, 1f)
        val cxLocal = (minX + maxX) * 0.5f
        val cyLocal = (minY + maxY) * 0.5f
        val rad = layer.rotation * PI / 180.0
        val newCenterX = layer.x + (cxLocal * cos(rad) - cyLocal * sin(rad)).toFloat()
        val newCenterY = layer.y + (cxLocal * sin(rad) + cyLocal * cos(rad)).toFloat()

        fun remapX(nx: Float): Float = ((nx * w - cxLocal) / newW)
        fun remapY(ny: Float): Float = ((ny * h - cyLocal) / newH)

        val remapped = subpaths.map { sp ->
            sp.copy(
                nodes = sp.nodes.map { n ->
                    EditableNode(
                        x = remapX(n.x),
                        y = remapY(n.y),
                        ctrlInX = remapX(n.ctrlInX),
                        ctrlInY = remapY(n.ctrlInY),
                        ctrlOutX = remapX(n.ctrlOutX),
                        ctrlOutY = remapY(n.ctrlOutY)
                    )
                }
            )
        }
        val cvp = subpathsToSerializedPath(remapped, fillEvenOdd)
        return layer.copy(
            shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
            customVectorPath = cvp,
            x = newCenterX,
            y = newCenterY,
            width = newW,
            height = newH
        )
    }

    private fun findCubicExtrema(p0: Float, p1: Float, p2: Float, p3: Float): List<Float> {
        val a = 3f * (-p0 + 3f * p1 - 3f * p2 + p3)
        val b = 6f * (p0 - 2f * p1 + p2)
        val c = 3f * (p1 - p0)
        val out = ArrayList<Float>(2)
        if (abs(a) < 1e-6f) {
            if (abs(b) > 1e-6f) {
                val t = -c / b
                if (t > 0f && t < 1f) out.add(t)
            }
            return out
        }
        val disc = b * b - 4f * a * c
        if (disc >= 0f) {
            val s = sqrt(disc)
            val t1 = (-b + s) / (2f * a)
            val t2 = (-b - s) / (2f * a)
            if (t1 > 0f && t1 < 1f) out.add(t1)
            if (t2 > 0f && t2 < 1f) out.add(t2)
        }
        return out
    }

    fun primitiveToSubpaths(layer: ShapeLayer): List<EditableSubpath> {
        val w = layer.width.coerceAtLeast(1f)
        val h = layer.height.coerceAtLeast(1f)
        val tokens = ArrayList<PathToken>()
        when (layer.shapeLabel) {
            BoundedShapeLabel.RECT -> {
                val r = (layer.cornerRadius.coerceIn(0, 100) / 100f) * (min(w, h) * 0.5f)
                val rx = (r / w).coerceIn(0f, 0.5f)
                val ry = (r / h).coerceIn(0f, 0.5f)
                if (rx <= 0.001f || ry <= 0.001f) {
                    tokens.add(PathToken.MoveTo(-0.5f, -0.5f))
                    tokens.add(PathToken.LineTo(0.5f, -0.5f))
                    tokens.add(PathToken.LineTo(0.5f, 0.5f))
                    tokens.add(PathToken.LineTo(-0.5f, 0.5f))
                    tokens.add(PathToken.Close)
                } else {
                    val kx = rx * 0.5522848f
                    val ky = ry * 0.5522848f
                    tokens.add(PathToken.MoveTo(-0.5f + rx, -0.5f))
                    tokens.add(PathToken.LineTo(0.5f - rx, -0.5f))
                    tokens.add(PathToken.CubicTo(0.5f - rx + kx, -0.5f, 0.5f, -0.5f + ry - ky, 0.5f, -0.5f + ry))
                    tokens.add(PathToken.LineTo(0.5f, 0.5f - ry))
                    tokens.add(PathToken.CubicTo(0.5f, 0.5f - ry + ky, 0.5f - rx + kx, 0.5f, 0.5f - rx, 0.5f))
                    tokens.add(PathToken.LineTo(-0.5f + rx, 0.5f))
                    tokens.add(PathToken.CubicTo(-0.5f + rx - kx, 0.5f, -0.5f, 0.5f - ry + ky, -0.5f, 0.5f - ry))
                    tokens.add(PathToken.LineTo(-0.5f, -0.5f + ry))
                    tokens.add(PathToken.CubicTo(-0.5f, -0.5f + ry - ky, -0.5f + rx - kx, -0.5f, -0.5f + rx, -0.5f))
                    tokens.add(PathToken.Close)
                }
            }
            BoundedShapeLabel.OVAL -> {
                val kx = 0.5f * 0.5522848f
                val ky = 0.5f * 0.5522848f
                tokens.add(PathToken.MoveTo(0f, -0.5f))
                tokens.add(PathToken.CubicTo(kx, -0.5f, 0.5f, -ky, 0.5f, 0f))
                tokens.add(PathToken.CubicTo(0.5f, ky, kx, 0.5f, 0f, 0.5f))
                tokens.add(PathToken.CubicTo(-kx, 0.5f, -0.5f, ky, -0.5f, 0f))
                tokens.add(PathToken.CubicTo(-0.5f, -ky, -kx, -0.5f, 0f, -0.5f))
                tokens.add(PathToken.Close)
            }
            BoundedShapeLabel.TRI1 -> {
                tokens.add(PathToken.MoveTo(0f, -0.5f))
                tokens.add(PathToken.LineTo(0.5f, 0.5f))
                tokens.add(PathToken.LineTo(-0.5f, 0.5f))
                tokens.add(PathToken.Close)
            }
            BoundedShapeLabel.TRI2 -> {
                tokens.add(PathToken.MoveTo(-0.5f, -0.5f))
                tokens.add(PathToken.LineTo(0.5f, 0.5f))
                tokens.add(PathToken.LineTo(-0.5f, 0.5f))
                tokens.add(PathToken.Close)
            }
            BoundedShapeLabel.DIAMOND -> {
                tokens.add(PathToken.MoveTo(0f, -0.5f))
                tokens.add(PathToken.LineTo(0.5f, 0f))
                tokens.add(PathToken.LineTo(0f, 0.5f))
                tokens.add(PathToken.LineTo(-0.5f, 0f))
                tokens.add(PathToken.Close)
            }
            BoundedShapeLabel.PENT -> addPolygonTokens(tokens, 5, -90.0)
            BoundedShapeLabel.HEX -> addPolygonTokens(tokens, 6, -90.0)
            BoundedShapeLabel.OCT -> addPolygonTokens(tokens, 8, -67.5)
            BoundedShapeLabel.STAR -> {
                for (i in 0 until 10) {
                    val angle = (-90.0 + i * 36.0) * PI / 180.0
                    val rad = if (i % 2 == 0) 0.5f else 0.21f
                    val px = (cos(angle) * rad).toFloat()
                    val py = (sin(angle) * rad).toFloat()
                    if (i == 0) tokens.add(PathToken.MoveTo(px, py)) else tokens.add(PathToken.LineTo(px, py))
                }
                tokens.add(PathToken.Close)
            }
            BoundedShapeLabel.LINE -> {
                tokens.add(PathToken.MoveTo(-0.5f, 0f))
                tokens.add(PathToken.LineTo(0.5f, 0f))
            }
            else -> {
                tokens.add(PathToken.MoveTo(-0.5f, -0.5f))
                tokens.add(PathToken.LineTo(0.5f, -0.5f))
                tokens.add(PathToken.LineTo(0.5f, 0.5f))
                tokens.add(PathToken.LineTo(-0.5f, 0.5f))
                tokens.add(PathToken.Close)
            }
        }
        return tokensToSubpaths(tokens)
    }

    private fun addPolygonTokens(out: MutableList<PathToken>, sides: Int, startDeg: Double) {
        val step = 360.0 / sides
        for (i in 0 until sides) {
            val rad = (startDeg + i * step) * PI / 180.0
            val px = (cos(rad) * 0.5f).toFloat()
            val py = (sin(rad) * 0.5f).toFloat()
            if (i == 0) out.add(PathToken.MoveTo(px, py)) else out.add(PathToken.LineTo(px, py))
        }
        out.add(PathToken.Close)
    }
}
