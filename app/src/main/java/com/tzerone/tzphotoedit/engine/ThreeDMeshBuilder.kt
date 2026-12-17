package com.tzerone.tzphotoedit.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure JVM 3D mesh generator for native Android OpenGL ES rendering.
 * Converts vector path loops or alpha silhouettes into watertight extruded 3D geometry
 * (triangulated polygon-with-holes caps + crease-aware smooth side walls).
 */
object ThreeDMeshBuilder {

    const val FLOATS_PER_VERTEX = 8 // x, y, z, nx, ny, nz, u, v

    data class Vec2(val x: Float, val y: Float)

    data class ContourLoop(
        val points: List<Vec2>,
        val isHole: Boolean = false
    )

    data class MeshBuffers(
        val vertexData: FloatArray,
        val frontCapVertexCount: Int,
        val sideWallVertexCount: Int,
        val backCapVertexCount: Int
    ) {
        val totalVertexCount: Int
            get() = frontCapVertexCount + sideWallVertexCount + backCapVertexCount
    }

    private data class EdgeSeg(
        val ax: Float,
        val ay: Float,
        val bx: Float,
        val by: Float
    )

    fun signedArea(pts: List<Vec2>): Float {
        if (pts.size < 3) return 0f
        var sum = 0.0
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            sum += (a.x.toDouble() * b.y.toDouble() - b.x.toDouble() * a.y.toDouble())
        }
        return (sum * 0.5).toFloat()
    }

    fun pointInPolygon(px: Float, py: Float, poly: List<Vec2>): Boolean {
        if (poly.size < 3) return false
        var inside = false
        var j = poly.lastIndex
        for (i in poly.indices) {
            val xi = poly[i].x
            val yi = poly[i].y
            val xj = poly[j].x
            val yj = poly[j].y
            val intersect = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-8f) 1e-8f else it }) + xi)
            if (intersect) inside = !inside
            j = i
        }
        return inside
    }

    /**
     * Subpixel Marching Squares contour extraction from an alpha mask (`0..255` row-major).
     * Automatically classifies nested shells and holes via even-odd containment.
     */
    fun extractContoursFromAlpha(
        alpha: IntArray,
        w: Int,
        h: Int,
        left: Float,
        top: Float,
        worldW: Float,
        worldH: Float,
        threshold: Int = 112,
        simplifyEpsPx: Float = 0.28f
    ): List<ContourLoop> {
        if (w <= 1 || h <= 1 || alpha.size < w * h) return emptyList()
        val pw = w + 2
        val ph = h + 2
        val grid = FloatArray(pw * ph)
        for (y in 0 until h) {
            val srcOff = y * w
            val dstOff = (y + 1) * pw + 1
            for (x in 0 until w) {
                grid[dstOff + x] = alpha[srcOff + x].toFloat()
            }
        }

        val iso = threshold.coerceIn(16, 235).toFloat()
        val rawSegs = ArrayList<EdgeSeg>(min(65536, pw * ph))

        fun interp(v0: Float, v1: Float): Float {
            val d = v1 - v0
            return if (abs(d) < 1e-4f) 0.5f else ((iso - v0) / d).coerceIn(0.02f, 0.98f)
        }

        for (y in 0 until ph - 1) {
            val row0 = y * pw
            val row1 = (y + 1) * pw
            for (x in 0 until pw - 1) {
                val tl = grid[row0 + x]
                val tr = grid[row0 + x + 1]
                val br = grid[row1 + x + 1]
                val bl = grid[row1 + x]
                val b0 = if (tl >= iso) 8 else 0
                val b1 = if (tr >= iso) 4 else 0
                val b2 = if (br >= iso) 2 else 0
                val b3 = if (bl >= iso) 1 else 0
                val mask = b0 or b1 or b2 or b3
                if (mask == 0 || mask == 15) continue

                val fx = x.toFloat()
                val fy = y.toFloat()
                // Edge midpoints:
                // 0 = top (tl->tr), 1 = right (tr->br), 2 = bottom (bl->br), 3 = left (tl->bl)
                fun pt(edge: Int): Pair<Float, Float> = when (edge) {
                    0 -> (fx + interp(tl, tr)) to fy
                    1 -> (fx + 1f) to (fy + interp(tr, br))
                    2 -> (fx + interp(bl, br)) to (fy + 1f)
                    else -> fx to (fy + interp(tl, bl))
                }

                fun emit(eA: Int, eB: Int) {
                    val a = pt(eA)
                    val b = pt(eB)
                    rawSegs.add(EdgeSeg(a.first, a.second, b.first, b.second))
                }

                when (mask) {
                    1 -> emit(2, 3)
                    2 -> emit(1, 2)
                    3 -> emit(1, 3)
                    4 -> emit(0, 1)
                    5 -> {
                        val center = (tl + tr + br + bl) * 0.25f
                        if (center >= iso) {
                            emit(0, 3)
                            emit(2, 1)
                        } else {
                            emit(0, 1)
                            emit(2, 3)
                        }
                    }
                    6 -> emit(0, 2)
                    7 -> emit(0, 3)
                    8 -> emit(3, 0)
                    9 -> emit(2, 0)
                    10 -> {
                        val center = (tl + tr + br + bl) * 0.25f
                        if (center >= iso) {
                            emit(3, 2)
                            emit(1, 0)
                        } else {
                            emit(1, 2)
                            emit(3, 0)
                        }
                    }
                    11 -> emit(1, 0)
                    12 -> emit(3, 1)
                    13 -> emit(2, 1)
                    14 -> emit(3, 2)
                }
            }
        }

        if (rawSegs.isEmpty()) return emptyList()

        // Chain directed segments by quantized key
        fun keyOf(px: Float, py: Float): Long {
            val qx = (px * 128f).roundToInt().toLong() and 0xFFFFFFFFL
            val qy = (py * 128f).roundToInt().toLong() and 0xFFFFFFFFL
            return (qx shl 32) or qy
        }

        val outgoing = HashMap<Long, MutableList<Int>>(rawSegs.size)
        for (i in rawSegs.indices) {
            val s = rawSegs[i]
            val k = keyOf(s.ax, s.ay)
            outgoing.getOrPut(k) { ArrayList(2) }.add(i)
        }
        val used = BooleanArray(rawSegs.size)
        val rawLoops = ArrayList<List<Vec2>>()

        for (i in rawSegs.indices) {
            if (used[i]) continue
            used[i] = true
            val first = rawSegs[i]
            val pts = ArrayList<Vec2>(64)
            pts.add(Vec2(first.ax, first.ay))
            var curX = first.bx
            var curY = first.by
            val startKey = keyOf(first.ax, first.ay)
            var guard = 0
            while (guard++ <= rawSegs.size) {
                val curKey = keyOf(curX, curY)
                if (curKey == startKey) break
                pts.add(Vec2(curX, curY))
                val cands = outgoing[curKey] ?: break
                var nextIdx = -1
                for (c in cands) {
                    if (!used[c]) {
                        nextIdx = c
                        break
                    }
                }
                if (nextIdx < 0) break
                used[nextIdx] = true
                val ns = rawSegs[nextIdx]
                curX = ns.bx
                curY = ns.by
            }
            if (pts.size >= 3 && keyOf(curX, curY) == startKey) {
                rawLoops.add(pts)
            }
        }

        val scaleX = worldW / max(1, w).toFloat()
        val scaleY = worldH / max(1, h).toFloat()
        val minAreaWorld = (scaleX * scaleY) * 2.5f

        val cleanedLoops = ArrayList<List<Vec2>>(rawLoops.size)
        for (loop in rawLoops) {
            val simplified = simplifyClosedLoop(loop, simplifyEpsPx)
            if (simplified.size < 3) continue
            val smoothed = smoothCornerPreserving(simplified, cornerDegThreshold = 30f)
            val worldPts = smoothed.map { p ->
                // Grid coordinates are shifted by +1 pixel due to 1px zero padding; cell center aligns at -1 + 0.5
                Vec2(
                    left + ((p.x - 1.0f) * scaleX),
                    top + ((p.y - 1.0f) * scaleY)
                )
            }
            if (abs(signedArea(worldPts)) >= minAreaWorld) {
                cleanedLoops.add(worldPts)
            }
        }

        return classifyContoursEvenOdd(cleanedLoops)
    }

    /**
     * Classifies arbitrary closed loops into outer shells (`isHole = false`, CCW positive area)
     * and interior holes (`isHole = true`, CW negative area) using even-odd polygon containment.
     */
    fun classifyContoursEvenOdd(loops: List<List<Vec2>>): List<ContourLoop> {
        if (loops.isEmpty()) return emptyList()
        val areas = DoubleArray(loops.size) { abs(signedArea(loops[it]).toDouble()) }
        val sortedIndices = loops.indices.sortedByDescending { areas[it] }
        val result = ArrayList<ContourLoop>(loops.size)

        for (idx in sortedIndices) {
            val pts = loops[idx]
            if (pts.size < 3 || areas[idx] < 1e-4) continue
            val sample = findInteriorSamplePoint(pts)
            var depth = 0
            for (otherIdx in sortedIndices) {
                if (otherIdx == idx || areas[otherIdx] <= areas[idx]) continue
                if (pointInPolygon(sample.x, sample.y, loops[otherIdx])) {
                    depth++
                }
            }
            val isHole = (depth % 2) == 1
            val sArea = signedArea(pts)
            val normalized = if (!isHole) {
                if (sArea < 0f) pts.asReversed() else pts
            } else {
                if (sArea > 0f) pts.asReversed() else pts
            }
            result.add(ContourLoop(normalized, isHole))
        }
        return result
    }

    private fun findInteriorSamplePoint(poly: List<Vec2>): Vec2 {
        // Test midpoint of first valid ear or vertex jitter slightly inward, fallback to vertex[0]
        if (poly.size >= 3) {
            for (i in poly.indices) {
                val a = poly[(i + poly.size - 1) % poly.size]
                val b = poly[i]
                val c = poly[(i + 1) % poly.size]
                val mx = (a.x + b.x + c.x) / 3f
                val my = (a.y + b.y + c.y) / 3f
                if (pointInPolygon(mx, my, poly)) return Vec2(mx, my)
            }
        }
        return poly[0]
    }

    fun simplifyClosedLoop(pts: List<Vec2>, eps: Float): List<Vec2> {
        if (pts.size <= 4 || eps <= 0f) return pts
        // Remove adjacent near-duplicates
        val dedup = ArrayList<Vec2>(pts.size)
        for (p in pts) {
            if (dedup.isEmpty() || hypot((p.x - dedup.last().x).toDouble(), (p.y - dedup.last().y).toDouble()) > 1e-3) {
                dedup.add(p)
            }
        }
        while (dedup.size > 3 && hypot((dedup.first().x - dedup.last().x).toDouble(), (dedup.first().y - dedup.last().y).toDouble()) <= 1e-3) {
            dedup.removeAt(dedup.lastIndex)
        }
        if (dedup.size <= 4) return dedup

        // Pick anchor p0 and opposite vertex p1 furthest from p0
        var farIdx = 1
        var bestDist = -1f
        val p0 = dedup[0]
        for (i in 1 until dedup.size) {
            val dx = dedup[i].x - p0.x
            val dy = dedup[i].y - p0.y
            val d = dx * dx + dy * dy
            if (d > bestDist) {
                bestDist = d
                farIdx = i
            }
        }
        val firstHalf = rdpOpen(dedup.subList(0, farIdx + 1), eps)
        val secondList = ArrayList<Vec2>(dedup.size - farIdx + 1)
        for (i in farIdx until dedup.size) secondList.add(dedup[i])
        secondList.add(dedup[0])
        val secondHalf = rdpOpen(secondList, eps)

        val out = ArrayList<Vec2>(firstHalf.size + secondHalf.size)
        for (i in 0 until firstHalf.size - 1) out.add(firstHalf[i])
        for (i in 0 until secondHalf.size - 1) out.add(secondHalf[i])
        return if (out.size >= 3) out else dedup
    }

    private fun rdpOpen(pts: List<Vec2>, eps: Float): List<Vec2> {
        if (pts.size <= 2) return pts
        val a = pts.first()
        val b = pts.last()
        var maxDist = -1f
        var maxIdx = -1
        for (i in 1 until pts.lastIndex) {
            val d = pointToSegmentDist(pts[i], a, b)
            if (d > maxDist) {
                maxDist = d
                maxIdx = i
            }
        }
        return if (maxDist > eps && maxIdx > 0) {
            val left = rdpOpen(pts.subList(0, maxIdx + 1), eps)
            val right = rdpOpen(pts.subList(maxIdx, pts.size), eps)
            val merged = ArrayList<Vec2>(left.size + right.size - 1)
            merged.addAll(left.subList(0, left.size - 1))
            merged.addAll(right)
            merged
        } else {
            listOf(a, b)
        }
    }

    private fun pointToSegmentDist(p: Vec2, a: Vec2, b: Vec2): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-8f) return hypot((p.x - a.x).toDouble(), (p.y - a.y).toDouble()).toFloat()
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        val px = a.x + t * dx
        val py = a.y + t * dy
        return hypot((p.x - px).toDouble(), (p.y - py).toDouble()).toFloat()
    }

    private fun smoothCornerPreserving(pts: List<Vec2>, cornerDegThreshold: Float): List<Vec2> {
        if (pts.size < 6) return pts
        val n = pts.size
        val cosThresh = cos(cornerDegThreshold * PI / 180.0).toFloat()
        val out = ArrayList<Vec2>(n)
        for (i in 0 until n) {
            val prev = pts[(i + n - 1) % n]
            val cur = pts[i]
            val next = pts[(i + 1) % n]
            val v1x = cur.x - prev.x
            val v1y = cur.y - prev.y
            val v2x = next.x - cur.x
            val v2y = next.y - cur.y
            val l1 = hypot(v1x.toDouble(), v1y.toDouble()).toFloat()
            val l2 = hypot(v2x.toDouble(), v2y.toDouble()).toFloat()
            if (l1 < 1e-4f || l2 < 1e-4f) continue
            val dot = (v1x * v2x + v1y * v2y) / (l1 * l2)
            if (dot < cosThresh) {
                // Sharp corner -> preserve exact corner vertex
                out.add(cur)
            } else {
                // Smooth curve -> subtle 1-2-1 Laplacian relax
                out.add(
                    Vec2(
                        prev.x * 0.22f + cur.x * 0.56f + next.x * 0.22f,
                        prev.y * 0.22f + cur.y * 0.56f + next.y * 0.22f
                    )
                )
            }
        }
        return if (out.size >= 3) out else pts
    }

    /**
     * Triangulates a set of outer shells and interior holes into 2D triangle vertex coordinates `[x0,y0, x1,y1, x2,y2...]`.
     */
    fun triangulatePolygonsWithHoles(loops: List<ContourLoop>): FloatArray {
        if (loops.isEmpty()) return FloatArray(0)
        val normalized = classifyContoursEvenOdd(loops.map { it.points })
        if (normalized.isEmpty()) return FloatArray(0)

        val outers = ArrayList<ContourLoop>()
        val holes = ArrayList<ContourLoop>()
        for (l in normalized) {
            if (l.isHole) holes.add(l) else outers.add(l)
        }
        // Sort outers smallest-first so nested islands claim their own inner holes first
        val outersSmallestFirst = outers.sortedBy { abs(signedArea(it.points)) }
        val assignedHoles = HashMap<Int, MutableList<List<Vec2>>>(outersSmallestFirst.size)
        for (hole in holes) {
            val sample = findInteriorSamplePoint(hole.points)
            val holeArea = abs(signedArea(hole.points))
            for (oIdx in outersSmallestFirst.indices) {
                val outerPts = outersSmallestFirst[oIdx].points
                if (abs(signedArea(outerPts)) > holeArea && pointInPolygon(sample.x, sample.y, outerPts)) {
                    assignedHoles.getOrPut(oIdx) { ArrayList() }.add(hole.points)
                    break
                }
            }
        }

        val tris = ArrayList<Float>(512)
        for (oIdx in outersSmallestFirst.indices) {
            val outer = outersSmallestFirst[oIdx].points
            val innerHoles = assignedHoles[oIdx].orEmpty()
            val mergedPoly = bridgeHolesIntoOuter(outer, innerHoles)
            earClipSimplePolygon(mergedPoly, tris)
        }
        return tris.toFloatArray()
    }

    private fun bridgeHolesIntoOuter(outer: List<Vec2>, holes: List<List<Vec2>>): List<Vec2> {
        if (holes.isEmpty()) return outer
        var poly = outer.toMutableList()
        // Process holes sorted by largest X vertex descending (guaranteed bridge to unobstructed outer right edge)
        val holesWithMaxX = holes.map { h ->
            var maxIdx = 0
            for (i in 1 until h.size) {
                if (h[i].x > h[maxIdx].x || (h[i].x == h[maxIdx].x && h[i].y < h[maxIdx].y)) {
                    maxIdx = i
                }
            }
            Triple(h, maxIdx, h[maxIdx].x)
        }.sortedByDescending { it.third }

        for ((hole, mIdx, _) in holesWithMaxX) {
            val m = hole[mIdx]
            // Ray cast from M in +X direction to find closest edge intersection on current poly
            var bestT = Float.POSITIVE_INFINITY
            var bestIx = Float.POSITIVE_INFINITY
            var bestEdgeIdx = -1
            for (i in poly.indices) {
                val a = poly[i]
                val b = poly[(i + 1) % poly.size]
                if ((a.y <= m.y && b.y > m.y) || (b.y <= m.y && a.y > m.y)) {
                    val t = (m.y - a.y) / (b.y - a.y)
                    val ix = a.x + t * (b.x - a.x)
                    if (ix >= m.x - 1e-4f && ix < bestIx) {
                        bestIx = ix
                        bestT = t
                        bestEdgeIdx = i
                    }
                }
            }
            if (bestEdgeIdx < 0) continue

            val a = poly[bestEdgeIdx]
            val b = poly[(bestEdgeIdx + 1) % poly.size]
            var pIdx = if (a.x >= b.x) bestEdgeIdx else (bestEdgeIdx + 1) % poly.size
            // Check if any vertex inside triangle (M, I, P) is closer to M
            val pVert = poly[pIdx]
            val iPt = Vec2(bestIx, m.y)
            var bestScore = Float.POSITIVE_INFINITY
            for (j in poly.indices) {
                val v = poly[j]
                if (v.x >= m.x - 1e-4f && pointInTriangle(v, m, iPt, pVert)) {
                    val distSq = (v.x - m.x) * (v.x - m.x) + (v.y - m.y) * (v.y - m.y)
                    if (distSq < bestScore) {
                        bestScore = distSq
                        pIdx = j
                    }
                }
            }

            // Splice hole into poly at pIdx
            val nextPoly = ArrayList<Vec2>(poly.size + hole.size + 2)
            for (i in 0..pIdx) nextPoly.add(poly[i])
            for (k in hole.indices) {
                nextPoly.add(hole[(mIdx + k) % hole.size])
            }
            nextPoly.add(hole[mIdx])
            nextPoly.add(poly[pIdx])
            for (i in pIdx + 1 until poly.size) nextPoly.add(poly[i])
            poly = nextPoly
        }
        return poly
    }

    private fun cross2D(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float {
        return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
    }

    private fun pointInTriangle(p: Vec2, a: Vec2, b: Vec2, c: Vec2): Boolean {
        val c1 = cross2D(a.x, a.y, b.x, b.y, p.x, p.y)
        val c2 = cross2D(b.x, b.y, c.x, c.y, p.x, p.y)
        val c3 = cross2D(c.x, c.y, a.x, a.y, p.x, p.y)
        val hasNeg = (c1 < -1e-5f) || (c2 < -1e-5f) || (c3 < -1e-5f)
        val hasPos = (c1 > 1e-5f) || (c2 > 1e-5f) || (c3 > 1e-5f)
        return !(hasNeg && hasPos)
    }

    private fun earClipSimplePolygon(input: List<Vec2>, outTris: MutableList<Float>) {
        if (input.size < 3) return
        val pts = if (signedArea(input) < 0f) input.asReversed().toMutableList() else input.toMutableList()
        if (pts.size == 3) {
            outTris.add(pts[0].x); outTris.add(pts[0].y)
            outTris.add(pts[1].x); outTris.add(pts[1].y)
            outTris.add(pts[2].x); outTris.add(pts[2].y)
            return
        }

        val indices = IntArray(pts.size) { it }
        var n = pts.size
        var count = 2 * n
        var v = n - 1
        while (n > 2 && count > 0) {
            count--
            var u = v
            if (n <= u) u = 0
            v = u + 1
            if (n <= v) v = 0
            var w = v + 1
            if (n <= w) w = 0

            val a = pts[indices[u]]
            val b = pts[indices[v]]
            val c = pts[indices[w]]
            val area2 = cross2D(a.x, a.y, b.x, b.y, c.x, c.y)
            if (area2 > 1e-6f) {
                var empty = true
                for (p in 0 until n) {
                    if (p == u || p == v || p == w) continue
                    val pt = pts[indices[p]]
                    // Skip bridge duplicate vertices equal to a, b, or c
                    if ((abs(pt.x - a.x) < 1e-5f && abs(pt.y - a.y) < 1e-5f) ||
                        (abs(pt.x - b.x) < 1e-5f && abs(pt.y - b.y) < 1e-5f) ||
                        (abs(pt.x - c.x) < 1e-5f && abs(pt.y - c.y) < 1e-5f)
                    ) {
                        continue
                    }
                    if (pointInTriangle(pt, a, b, c)) {
                        empty = false
                        break
                    }
                }
                if (empty) {
                    outTris.add(a.x); outTris.add(a.y)
                    outTris.add(b.x); outTris.add(b.y)
                    outTris.add(c.x); outTris.add(c.y)
                    for (k in v until n - 1) indices[k] = indices[k + 1]
                    n--
                    count = 2 * n
                }
            } else if (abs(area2) <= 1e-6f) {
                // Remove collinear middle vertex
                for (k in v until n - 1) indices[k] = indices[k + 1]
                n--
                count = 2 * n
            }
        }
    }

    /**
     * Builds a complete watertight 3D extruded mesh from [loops].
     * Coordinate system matches Android Canvas: +X right, +Y down, +Z away from camera.
     */
    fun buildExtrudedMesh(
        loops: List<ContourLoop>,
        depthZ: Float,
        shiftX: Float,
        shiftY: Float,
        texLeft: Float,
        texTop: Float,
        texW: Float,
        texH: Float,
        creaseAngleDeg: Float = 44f,
        includeFrontAndBackCaps: Boolean = true
    ): MeshBuffers {
        val safeTexW = max(1f, texW)
        val safeTexH = max(1f, texH)
        val tris2D = if (includeFrontAndBackCaps) triangulatePolygonsWithHoles(loops) else FloatArray(0)
        val capVertCount = tris2D.size / 2

        var sideVertCount = 0
        if (depthZ > 0.01f) {
            for (l in loops) {
                if (l.points.size >= 3) {
                    sideVertCount += l.points.size * 6
                }
            }
        }

        val totalVerts = (if (includeFrontAndBackCaps) capVertCount * 2 else 0) + sideVertCount
        val buf = FloatArray(totalVerts * FLOATS_PER_VERTEX)
        var outIdx = 0

        fun emitVertex(x: Float, y: Float, z: Float, nx: Float, ny: Float, nz: Float, u: Float, v: Float) {
            buf[outIdx++] = x
            buf[outIdx++] = y
            buf[outIdx++] = z
            buf[outIdx++] = nx
            buf[outIdx++] = ny
            buf[outIdx++] = nz
            buf[outIdx++] = u
            buf[outIdx++] = v
        }

        // 1. Front Cap at z = 0 (normal = (0, 0, -1))
        if (includeFrontAndBackCaps) {
            var i = 0
            while (i < tris2D.size) {
                for (k in 0 until 3) {
                    val vx = tris2D[i + k * 2]
                    val vy = tris2D[i + k * 2 + 1]
                    val u = ((vx - texLeft) / safeTexW).coerceIn(0f, 1f)
                    val v = ((vy - texTop) / safeTexH).coerceIn(0f, 1f)
                    emitVertex(vx, vy, 0f, 0f, 0f, -1f, u, v)
                }
                i += 6
            }
        }

        // 2. Extruded Side Walls (crease-aware smooth vs sharp corner normals)
        val cosCrease = cos(creaseAngleDeg * PI / 180.0).toFloat()
        if (depthZ > 0.01f) {
            for (loop in loops) {
                val pts = loop.points
                val m = pts.size
                if (m < 3) continue

                val edgeNx = FloatArray(m)
                val edgeNy = FloatArray(m)
                val edgeNz = FloatArray(m)
                for (e in 0 until m) {
                    val p0 = pts[e]
                    val p1 = pts[(e + 1) % m]
                    val ex = p1.x - p0.x
                    val ey = p1.y - p0.y
                    // Cross product of edge (ex, ey, 0) and extrude direction (shiftX, shiftY, depthZ):
                    // For CCW outer loop in +X right / +Y down, outward normal is (ey, -ex, 0) adjusted for slant!
                    var nx = ey * depthZ
                    var ny = -ex * depthZ
                    var nz = ex * shiftY - ey * shiftX
                    val len = sqrt(nx * nx + ny * ny + nz * nz)
                    if (len > 1e-6f) {
                        val inv = 1f / len
                        nx *= inv; ny *= inv; nz *= inv
                    } else {
                        nx = 0f; ny = 1f; nz = 0f
                    }
                    edgeNx[e] = nx
                    edgeNy[e] = ny
                    edgeNz[e] = nz
                }

                for (e in 0 until m) {
                    val prevE = (e + m - 1) % m
                    val nextE = (e + 1) % m
                    val p0 = pts[e]
                    val p1 = pts[nextE]

                    val fNx = edgeNx[e]
                    val fNy = edgeNy[e]
                    val fNz = edgeNz[e]

                    // Smooth start normal if adjacent edge angle <= creaseAngleDeg
                    val dotPrev = fNx * edgeNx[prevE] + fNy * edgeNy[prevE] + fNz * edgeNz[prevE]
                    val n0x: Float
                    val n0y: Float
                    val n0z: Float
                    if (dotPrev >= cosCrease) {
                        val sx = fNx + edgeNx[prevE]
                        val sy = fNy + edgeNy[prevE]
                        val sz = fNz + edgeNz[prevE]
                        val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
                        n0x = sx / sl; n0y = sy / sl; n0z = sz / sl
                    } else {
                        n0x = fNx; n0y = fNy; n0z = fNz
                    }

                    // Smooth end normal if next edge angle <= creaseAngleDeg
                    val dotNext = fNx * edgeNx[nextE] + fNy * edgeNy[nextE] + fNz * edgeNz[nextE]
                    val n1x: Float
                    val n1y: Float
                    val n1z: Float
                    if (dotNext >= cosCrease) {
                        val sx = fNx + edgeNx[nextE]
                        val sy = fNy + edgeNy[nextE]
                        val sz = fNz + edgeNz[nextE]
                        val sl = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-5f)
                        n1x = sx / sl; n1y = sy / sl; n1z = sz / sl
                    } else {
                        n1x = fNx; n1y = fNy; n1z = fNz
                    }

                    val q0x = p0.x + shiftX
                    val q0y = p0.y + shiftY
                    val q1x = p1.x + shiftX
                    val q1y = p1.y + shiftY

                    val u0 = ((p0.x - texLeft) / safeTexW).coerceIn(0f, 1f)
                    val v0 = ((p0.y - texTop) / safeTexH).coerceIn(0f, 1f)
                    val u1 = ((p1.x - texLeft) / safeTexW).coerceIn(0f, 1f)
                    val v1 = ((p1.y - texTop) / safeTexH).coerceIn(0f, 1f)

                    // Triangle 1: p0 -> q0 -> p1
                    emitVertex(p0.x, p0.y, 0f, n0x, n0y, n0z, u0, v0)
                    emitVertex(q0x, q0y, depthZ, n0x, n0y, n0z, u0, v0)
                    emitVertex(p1.x, p1.y, 0f, n1x, n1y, n1z, u1, v1)

                    // Triangle 2: p1 -> q0 -> q1
                    emitVertex(p1.x, p1.y, 0f, n1x, n1y, n1z, u1, v1)
                    emitVertex(q0x, q0y, depthZ, n0x, n0y, n0z, u0, v0)
                    emitVertex(q1x, q1y, depthZ, n1x, n1y, n1z, u1, v1)
                }
            }
        }

        // 3. Back Cap at z = depthZ (normal = (0, 0, +1))
        if (includeFrontAndBackCaps) {
            var i = 0
            while (i < tris2D.size) {
                // Reverse triangle vertex order for back-facing cap
                val ks = intArrayOf(0, 2, 1)
                for (k in ks) {
                    val vx = tris2D[i + k * 2]
                    val vy = tris2D[i + k * 2 + 1]
                    val u = ((vx - texLeft) / safeTexW).coerceIn(0f, 1f)
                    val v = ((vy - texTop) / safeTexH).coerceIn(0f, 1f)
                    emitVertex(vx + shiftX, vy + shiftY, depthZ, 0f, 0f, 1f, u, v)
                }
                i += 6
            }
        }

        return MeshBuffers(
            vertexData = buf,
            frontCapVertexCount = if (includeFrontAndBackCaps) capVertCount else 0,
            sideWallVertexCount = sideVertCount,
            backCapVertexCount = if (includeFrontAndBackCaps) capVertCount else 0
        )
    }

    /**
     * Subdivided 3D planar mesh `[x, y, z, nx, ny, nz, u, v]` for smooth 3D rotation without extrusion.
     */
    fun buildTiltedQuadMesh(
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        z: Float = 0f,
        cols: Int = 8,
        rows: Int = 8
    ): FloatArray {
        val cCount = cols.coerceIn(1, 24)
        val rCount = rows.coerceIn(1, 24)
        val out = FloatArray(cCount * rCount * 6 * FLOATS_PER_VERTEX)
        var idx = 0

        fun emit(col: Int, row: Int) {
            val u = col.toFloat() / cCount
            val v = row.toFloat() / rCount
            out[idx++] = left + u * width
            out[idx++] = top + v * height
            out[idx++] = z
            out[idx++] = 0f
            out[idx++] = 0f
            out[idx++] = -1f
            out[idx++] = u
            out[idx++] = v
        }

        for (r in 0 until rCount) {
            for (c in 0 until cCount) {
                emit(c, r)
                emit(c, r + 1)
                emit(c + 1, r)

                emit(c + 1, r)
                emit(c, r + 1)
                emit(c + 1, r + 1)
            }
        }
        return out
    }
}
