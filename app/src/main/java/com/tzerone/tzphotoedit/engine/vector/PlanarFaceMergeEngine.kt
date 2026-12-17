package com.tzerone.tzphotoedit.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.ClosedInputPoly
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.ExtractedFace
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.HalfEdge
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.Pt
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.RawCycle
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.RawSeg
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.cleanupPolygonRing
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.computeRingPerimeter
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.computeSignedArea
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.distanceToEvenOddRings
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.extractFaces
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.findHitCellIndex
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.findInteriorPoint
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.intersectAndCollectSplits
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.isPointInEvenOddRings
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.isPointInOrNearEvenOddRings
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.isPointInPolygon
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.isSliverOrDegenerateRing
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.makeSeg
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.pointToSegmentDistance
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.segmentsIntersectInclusive

internal fun PlanarShapeBuilderMath.mergeFacesImpl(
        closedPolys: List<ClosedInputPoly>,
        weldEps: Double = 0.22
    ): List<ExtractedFace> {
    if (closedPolys.isEmpty()) return emptyList()
    if (closedPolys.size == 1) {
        return extractFaces(closedPolys, emptyList(), weldEps)
    }

    val rawSegs = ArrayList<RawSeg>(256)
    for (poly in closedPolys) {
        for (ring in poly.rings) {
            if (ring.size < 3) continue
            for (i in ring.indices) {
                val p0 = ring[i]
                val p1 = ring[(i + 1) % ring.size]
                if (hypot(p1.x - p0.x, p1.y - p0.y) >= 1e-3) {
                    rawSegs.add(makeSeg(p0.x, p0.y, p1.x, p1.y))
                }
            }
        }
    }
    if (rawSegs.isEmpty()) return emptyList()

    val splits = Array(rawSegs.size) { ArrayList<Double>(4).apply { add(0.0); add(1.0) } }
    val bboxPad = max(0.04, weldEps)
    val snapProjEps = max(0.03, weldEps * 0.45)

    for (i in rawSegs.indices) {
        val s1 = rawSegs[i]
        for (j in (i + 1) until rawSegs.size) {
            val s2 = rawSegs[j]
            if (s1.maxX + bboxPad < s2.minX || s2.maxX + bboxPad < s1.minX ||
                s1.maxY + bboxPad < s2.minY || s2.maxY + bboxPad < s1.minY
            ) continue
            intersectAndCollectSplits(s1, s2, snapProjEps, splits[i], splits[j])
        }
    }

    val cellSize = max(0.1, weldEps * 2.0)
    val spatialGrid = HashMap<Long, MutableList<Int>>()
    val weldedPts = ArrayList<Pt>(rawSegs.size * 2)

    fun weldVertex(x: Double, y: Double): Int {
        val gx = kotlin.math.floor(x / cellSize).toInt()
        val gy = kotlin.math.floor(y / cellSize).toInt()
        var bestIdx = -1
        var bestDist = weldEps
        for (dxCell in -1..1) {
            for (dyCell in -1..1) {
                val key = ((gx + dxCell).toLong() shl 32) xor ((gy + dyCell).toLong() and 0xFFFFFFFFL)
                val bucket = spatialGrid[key] ?: continue
                for (idx in bucket) {
                    val pt = weldedPts[idx]
                    val d = hypot(pt.x - x, pt.y - y)
                    if (d <= bestDist) {
                        bestDist = d
                        bestIdx = idx
                    }
                }
            }
        }
        if (bestIdx >= 0) return bestIdx
        val newIdx = weldedPts.size
        weldedPts.add(Pt(x, y))
        val key = (gx.toLong() shl 32) xor (gy.toLong() and 0xFFFFFFFFL)
        spatialGrid.getOrPut(key) { ArrayList(2) }.add(newIdx)
        return newIdx
    }

    val edgeSet = LinkedHashSet<Long>(rawSegs.size * 2)
    val adj = HashMap<Int, LinkedHashSet<Int>>()
    for (i in rawSegs.indices) {
        val s = rawSegs[i]
        val ts = splits[i]
        ts.sort()
        var prevT = 0.0
        var prevV = weldVertex(s.x1, s.y1)
        val endV = weldVertex(s.x2, s.y2)
        for (k in 1 until ts.size) {
            val rawT = ts[k]
            val t = if (k == ts.lastIndex || rawT >= 1.0 - 1e-5) 1.0 else rawT
            if (t - prevT <= 1e-5 && k != ts.lastIndex) continue
            val curV = if (t >= 1.0 - 1e-5) endV else {
                weldVertex(s.x1 + (s.x2 - s.x1) * t, s.y1 + (s.y2 - s.y1) * t)
            }
            if (curV != prevV) {
                val u = min(prevV, curV)
                val v = max(prevV, curV)
                val eKey = (u.toLong() shl 32) xor (v.toLong() and 0xFFFFFFFFL)
                if (edgeSet.add(eKey)) {
                    adj.getOrPut(u) { LinkedHashSet() }.add(v)
                    adj.getOrPut(v) { LinkedHashSet() }.add(u)
                }
            }
            prevT = t
            prevV = curV
        }
    }

    val queue = ArrayDeque<Int>()
    for ((v, nbrs) in adj) {
        if (nbrs.size <= 1) queue.addLast(v)
    }
    while (queue.isNotEmpty()) {
        val u = queue.removeFirst()
        val nbrs = adj[u] ?: continue
        if (nbrs.size > 1) continue
        val it = nbrs.iterator()
        if (it.hasNext()) {
            val v = it.next()
            nbrs.clear()
            adj[v]?.let { vNbrs ->
                vNbrs.remove(u)
                if (vNbrs.size <= 1) queue.addLast(v)
            }
        }
    }

    val halfEdges = ArrayList<HalfEdge>(edgeSet.size * 2)
    val outgoing = HashMap<Int, MutableList<Int>>()
    for (eKey in edgeSet) {
        val u = (eKey ushr 32).toInt()
        val v = (eKey and 0xFFFFFFFFL).toInt()
        if (adj[u]?.contains(v) != true) continue
        val pU = weldedPts[u]
        val pV = weldedPts[v]
        val idx0 = halfEdges.size
        val idx1 = idx0 + 1
        halfEdges.add(HalfEdge(u, v, idx1, atan2(pV.y - pU.y, pV.x - pU.x)))
        halfEdges.add(HalfEdge(v, u, idx0, atan2(pU.y - pV.y, pU.x - pV.x)))
        outgoing.getOrPut(u) { ArrayList(4) }.add(idx0)
        outgoing.getOrPut(v) { ArrayList(4) }.add(idx1)
    }
    if (halfEdges.isEmpty()) return emptyList()

    val posInOrigin = IntArray(halfEdges.size)
    for ((_, list) in outgoing) {
        list.sortBy { halfEdges[it].angle }
        for (pos in list.indices) {
            posInOrigin[list[pos]] = pos
        }
    }

    val nextEdge = IntArray(halfEdges.size) { -1 }
    for (e in halfEdges.indices) {
        val twin = halfEdges[e].twin
        val dest = halfEdges[e].to
        val outList = outgoing[dest] ?: continue
        val deg = outList.size
        if (deg == 0) continue
        val tPos = posInOrigin[twin]
        nextEdge[e] = outList[(tPos - 1 + deg) % deg]
    }

    // Partition planar edges into minimal cycles and record whether each cycle is inside the selected union
    val cycleOfEdge = IntArray(halfEdges.size) { -1 }
    val cycleIsInside = ArrayList<Boolean>(64)
    val cycleEdgeSeqs = ArrayList<List<Int>>(64)
    val cycleAreas = ArrayList<Double>(64)
    val cyclePerimeters = ArrayList<Double>(64)
    val visited = BooleanArray(halfEdges.size)

    for (startEdge in halfEdges.indices) {
        if (visited[startEdge]) continue
        val edgeSeq = ArrayList<Int>(16)
        val cyclePts = ArrayList<Pt>(16)
        var cur = startEdge
        var steps = 0
        var closed = false
        while (cur >= 0 && !visited[cur] && steps <= halfEdges.size) {
            visited[cur] = true
            edgeSeq.add(cur)
            cyclePts.add(weldedPts[halfEdges[cur].from])
            cur = nextEdge[cur]
            steps++
            if (cur == startEdge) {
                closed = true
                break
            }
        }
        if (!closed || cyclePts.size < 3) continue
        val signedArea = computeSignedArea(cyclePts)
        if (signedArea > 1e-4) {
            val pt = findInteriorPoint(cyclePts, emptyList())
            val inside = pt != null && closedPolys.any { poly -> isPointInEvenOddRings(pt, poly.rings) }
            val cIdx = cycleIsInside.size
            cycleIsInside.add(inside)
            cycleEdgeSeqs.add(edgeSeq)
            cycleAreas.add(signedArea)
            var perim = 0.0
            for (k in cyclePts.indices) {
                val a = cyclePts[k]
                val b = cyclePts[(k + 1) % cyclePts.size]
                perim += hypot(b.x - a.x, b.y - a.y)
            }
            cyclePerimeters.add(perim)
            for (he in edgeSeq) cycleOfEdge[he] = cIdx
        }
    }

    // Absorb micro-sliver seam pockets sandwiched between INSIDE faces so touching flattened curves
    // or slight overlap gaps never emit stray interior slit lines when merged.
    var changedPocket = true
    var passCount = 0
    while (changedPocket && passCount < 3) {
        changedPocket = false
        passCount++
        for (cIdx in cycleIsInside.indices) {
            if (cycleIsInside[cIdx]) continue
            val area = cycleAreas[cIdx]
            val perim = cyclePerimeters[cIdx].coerceAtLeast(1e-6)
            val thickness = (4.0 * area) / perim
            val isMicroPocket = area <= 4.0 || (area <= 18.0 && thickness < 1.15)
            if (!isMicroPocket) continue
            var insideSharedLen = 0.0
            for (he in cycleEdgeSeqs[cIdx]) {
                val cTwin = cycleOfEdge[halfEdges[he].twin]
                if (cTwin >= 0 && cycleIsInside[cTwin]) {
                    val pA = weldedPts[halfEdges[he].from]
                    val pB = weldedPts[halfEdges[he].to]
                    insideSharedLen += hypot(pB.x - pA.x, pB.y - pA.y)
                }
            }
            if (insideSharedLen >= perim * 0.65) {
                cycleIsInside[cIdx] = true
                changedPocket = true
            }
        }
    }

    // Keep ONLY directed boundary half-edges separating INSIDE on left from genuine OUTSIDE on right
    val kept = BooleanArray(halfEdges.size)
    for (e in halfEdges.indices) {
        val cLeft = cycleOfEdge[e]
        if (cLeft < 0 || !cycleIsInside[cLeft]) continue
        val cRight = cycleOfEdge[halfEdges[e].twin]
        if (cRight < 0 || !cycleIsInside[cRight]) {
            kept[e] = true
        }
    }

    // Trace union outer rings (+) and interior hole rings (-) seamlessly
    val visitedKept = BooleanArray(halfEdges.size)
    val outers = ArrayList<RawCycle>()
    val holes = ArrayList<RawCycle>()

    for (startEdge in halfEdges.indices) {
        if (!kept[startEdge] || visitedKept[startEdge]) continue
        val pts = ArrayList<Pt>(32)
        var cur = startEdge
        var steps = 0
        var closed = false
        while (cur >= 0 && kept[cur] && !visitedKept[cur] && steps <= halfEdges.size) {
            visitedKept[cur] = true
            pts.add(weldedPts[halfEdges[cur].from])
            val deg = outgoing[halfEdges[cur].to]?.size ?: 0
            var probe = nextEdge[cur]
            var guard = 0
            while (probe >= 0 && !kept[probe] && guard <= deg) {
                probe = nextEdge[halfEdges[probe].twin]
                guard++
            }
            cur = if (probe >= 0 && kept[probe]) probe else -1
            steps++
            if (cur == startEdge) {
                closed = true
                break
            }
        }
        if (!closed || pts.size < 3) continue
        val rawArea = computeSignedArea(pts)
        val cleaned = cleanupPolygonRing(if (rawArea < 0) pts.reversed() else pts)
        if (cleaned.size < 3 || isSliverOrDegenerateRing(cleaned, minArea = 1.5, minThickness = 0.25)) continue
        val absArea = abs(computeSignedArea(cleaned))
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (p in cleaned) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        if (rawArea > 1.0) {
            outers.add(RawCycle(cleaned, absArea, minX, minY, maxX, maxY))
        } else {
            holes.add(RawCycle(cleaned, absArea, minX, minY, maxX, maxY))
        }
    }

    if (outers.isEmpty()) return emptyList()
    outers.sortBy { it.absArea }
    val holeBuckets = Array(outers.size) { ArrayList<List<Pt>>() }
    for (h in holes) {
        val hPt = findInteriorPoint(h.points, emptyList()) ?: continue
        for (i in outers.indices) {
            val o = outers[i]
            if (h.absArea >= o.absArea - 0.5) continue
            if (hPt.x <= o.minX || hPt.x >= o.maxX || hPt.y <= o.minY || hPt.y >= o.maxY) continue
            if (isPointInPolygon(hPt, o.points)) {
                holeBuckets[i].add(h.points)
                break
            }
        }
    }

    val topOwner = closedPolys.maxOf { it.ownerIndex }
    val topColor = closedPolys.maxByOrNull { it.ownerIndex }?.color ?: 0
    val allOwners = closedPolys.mapTo(LinkedHashSet()) { it.ownerIndex }
    return outers.mapIndexed { idx, o ->
        ExtractedFace(
            outer = o.points,
            holes = holeBuckets[idx],
            topOwnerIndex = topOwner,
            color = topColor,
            allOwnerIndices = allOwners
        )
    }
}

internal fun PlanarShapeBuilderMath.computeRingPerimeterImpl(ring: List<Pt>): Double {
    if (ring.size < 2) return 0.0
    var p = 0.0
    for (i in ring.indices) {
        val a = ring[i]
        val b = ring[(i + 1) % ring.size]
        p += hypot(b.x - a.x, b.y - a.y)
    }
    return p
}

/**
 * Strips near-duplicate vertices, sharp zero-width backtrack spike spurs (`A -> B -> A`),
 * and collinear intermediate vertices from a closed ring while keeping real corners crisp.
 */
internal fun PlanarShapeBuilderMath.cleanupPolygonRingImpl(
        ring: List<Pt>,
        dupEps: Double = 0.04,
        collinearEps: Double = 0.025,
        spurEps: Double = 0.14
    ): List<Pt> {
    if (ring.size < 3) return ring
    val pts = ArrayList<Pt>(ring.size)
    for (p in ring) {
        if (pts.isEmpty() || hypot(p.x - pts.last().x, p.y - pts.last().y) > dupEps) {
            pts.add(p)
        }
    }
    while (pts.size >= 3 && hypot(pts.first().x - pts.last().x, pts.first().y - pts.last().y) <= dupEps) {
        pts.removeAt(pts.lastIndex)
    }
    if (pts.size < 3) return pts

    var changed = true
    var guard = 0
    while (changed && pts.size >= 3 && guard < 8) {
        changed = false
        guard++
        var i = 0
        while (i < pts.size && pts.size >= 3) {
            val prev = pts[(i - 1 + pts.size) % pts.size]
            val cur = pts[i]
            val next = pts[(i + 1) % pts.size]

            val dBack = hypot(prev.x - next.x, prev.y - next.y)
            if (dBack <= dupEps) {
                pts.removeAt(i)
                changed = true
                continue
            }

            val ax = prev.x - cur.x
            val ay = prev.y - cur.y
            val bx = next.x - cur.x
            val by = next.y - cur.y
            val lenA = hypot(ax, ay)
            val lenB = hypot(bx, by)
            if (lenA <= dupEps || lenB <= dupEps) {
                pts.removeAt(i)
                changed = true
                continue
            }
            val dot = (ax * bx + ay * by) / (lenA * lenB)
            val distChord = pointToSegmentDistance(cur, prev, next)
            val spurGap = min(
                pointToSegmentDistance(prev, cur, next),
                pointToSegmentDistance(next, cur, prev)
            )
            // Remove collinear vertices (dot ~ -1) AND needle backtrack spurs (dot ~ +1)
            if ((dot < -0.999 && distChord <= collinearEps) ||
                (dot > 0.96 && (dBack <= spurEps || spurGap <= spurEps))
            ) {
                pts.removeAt(i)
                changed = true
                continue
            }
            i++
        }
    }
    return pts
}

/**
 * Identifies degenerate, zero-area, or hairline sliver contours produced along tangent booleans.
 */
internal fun PlanarShapeBuilderMath.isSliverOrDegenerateRingImpl(
        ring: List<Pt>,
        minArea: Double = 1.5,
        minThickness: Double = 0.28
    ): Boolean {
    if (ring.size < 3) return true
    val area = abs(computeSignedArea(ring))
    if (area < minArea) return true
    var minX = Double.POSITIVE_INFINITY
    var minY = Double.POSITIVE_INFINITY
    var maxX = Double.NEGATIVE_INFINITY
    var maxY = Double.NEGATIVE_INFINITY
    for (p in ring) {
        if (p.x < minX) minX = p.x
        if (p.y < minY) minY = p.y
        if (p.x > maxX) maxX = p.x
        if (p.y > maxY) maxY = p.y
    }
    if ((maxX - minX) < 0.6 || (maxY - minY) < 0.6) return true
    val perim = computeRingPerimeter(ring).coerceAtLeast(1e-6)
    val isoperimetricThickness = (4.0 * area) / perim
    return isoperimetricThickness < minThickness
}

internal fun PlanarShapeBuilderMath.cleanAndFilterRingsImpl(
        rings: List<List<Pt>>,
        minArea: Double = 1.5,
        minThickness: Double = 0.28
    ): List<List<Pt>> {
    val out = ArrayList<List<Pt>>(rings.size)
    for (r in rings) {
        val cleaned = cleanupPolygonRing(r)
        if (!isSliverOrDegenerateRing(cleaned, minArea = minArea, minThickness = minThickness)) {
            out.add(cleaned)
        }
    }
    return out
}

/**
 * Checks whether [candidateRings] is a thin orphaned sliver adjacent to any of [targetRingsList]
 * so single-action Subtract sweeps away hairline border artifacts automatically.
 */
internal fun PlanarShapeBuilderMath.isAdjacentMicroSliverImpl(
        candidateRings: List<List<Pt>>,
        targetRingsList: List<List<List<Pt>>>,
        maxSliverArea: Double = 24.0,
        maxSliverThickness: Double = 1.8,
        proximityTol: Double = 2.0
    ): Boolean {
    if (candidateRings.isEmpty() || targetRingsList.isEmpty()) return false
    var totalArea = 0.0
    var outerPerim = 0.0
    for (i in candidateRings.indices) {
        val a = abs(computeSignedArea(candidateRings[i]))
        if (i == 0) {
            totalArea += a
            outerPerim = computeRingPerimeter(candidateRings[i])
        } else {
            totalArea = (totalArea - a).coerceAtLeast(0.0)
        }
    }
    val thickness = (4.0 * totalArea) / outerPerim.coerceAtLeast(1e-6)
    val isSmallSliver = totalArea <= maxSliverArea && thickness < maxSliverThickness
    if (!isSmallSliver) return false

    val outer = candidateRings.firstOrNull() ?: return false
    for (p in outer) {
        for (targetRings in targetRingsList) {
            if (isPointInOrNearEvenOddRings(p, targetRings, edgeTol = proximityTol)) {
                return true
            }
        }
    }
    return false
}

internal fun PlanarShapeBuilderMath.distanceToEvenOddRingsImpl(pt: Pt, rings: List<List<Pt>>): Double {
    if (isPointInEvenOddRings(pt, rings)) return 0.0
    var best = Double.POSITIVE_INFINITY
    for (ring in rings) {
        if (ring.size < 2) continue
        for (i in ring.indices) {
            val d = pointToSegmentDistance(pt, ring[i], ring[(i + 1) % ring.size])
            if (d < best) best = d
        }
    }
    return best
}

/**
 * Priority-based hit-test across ordered cells:
 * 1) Strict interior check (topmost z-order wins) so touching inside a cell never steals focus to a neighbor border.
 * 2) Closest ring proximity check within [edgeTol] for thin shapes & curved slivers.
 */
internal fun PlanarShapeBuilderMath.findHitCellIndexImpl(
        px: Double,
        py: Double,
        cellPolys: List<List<List<Pt>>>,
        edgeTol: Double = 2.5
    ): Int {
    val pt = Pt(px, py)
    for (i in cellPolys.indices.reversed()) {
        val rings = cellPolys[i]
        if (rings.isNotEmpty() && isPointInEvenOddRings(pt, rings)) {
            return i
        }
    }
    if (edgeTol <= 0.0) return -1
    var bestIdx = -1
    var bestDist = edgeTol
    for (i in cellPolys.indices.reversed()) {
        val rings = cellPolys[i]
        if (rings.isEmpty()) continue
        val d = distanceToEvenOddRings(pt, rings)
        if (d <= bestDist) {
            bestDist = d
            bestIdx = i
        }
    }
    return bestIdx
}

internal fun PlanarShapeBuilderMath.segmentsIntersectInclusiveImpl(a1: Pt, a2: Pt, b1: Pt, b2: Pt): Boolean {
    val minAx = min(a1.x, a2.x); val maxAx = max(a1.x, a2.x)
    val minAy = min(a1.y, a2.y); val maxAy = max(a1.y, a2.y)
    val minBx = min(b1.x, b2.x); val maxBx = max(b1.x, b2.x)
    val minBy = min(b1.y, b2.y); val maxBy = max(b1.y, b2.y)
    if (maxAx < minBx || maxBx < minAx || maxAy < minBy || maxBy < minAy) return false

    fun orient(p: Pt, q: Pt, r: Pt): Double =
        (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)

    val o1 = orient(a1, a2, b1)
    val o2 = orient(a1, a2, b2)
    val o3 = orient(b1, b2, a1)
    val o4 = orient(b1, b2, a2)
    if (((o1 > 0 && o2 < 0) || (o1 < 0 && o2 > 0)) &&
        ((o3 > 0 && o4 < 0) || (o3 < 0 && o4 > 0))
    ) return true
    val eps = 1e-6
    if (abs(o1) <= eps && b1.x in minAx..maxAx && b1.y in minAy..maxAy) return true
    if (abs(o2) <= eps && b2.x in minAx..maxAx && b2.y in minAy..maxAy) return true
    if (abs(o3) <= eps && a1.x in minBx..maxBx && a1.y in minBy..maxBy) return true
    if (abs(o4) <= eps && a2.x in minBx..maxBx && a2.y in minBy..maxBy) return true
    return false
}

/**
 * Collects every cell crossed by or lying within [edgeTol] of the drag segment `(x0,y0)->(x1,y1)`
 * so rapid gestures never skip narrow cells or thin borders.
 */
internal fun PlanarShapeBuilderMath.findCellsAlongSegmentImpl(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        cellPolys: List<List<List<Pt>>>,
        edgeTol: Double = 2.5
    ): LinkedHashSet<Int> {
    val hit = LinkedHashSet<Int>()
    val dist = hypot(x1 - x0, y1 - y0)
    val step = max(0.75, min(3.0, max(1.0, edgeTol * 0.55)))
    val samples = max(1, kotlin.math.ceil(dist / step).toInt()).coerceAtMost(256)
    for (s in 0..samples) {
        val t = s.toDouble() / samples
        val sx = x0 + (x1 - x0) * t
        val sy = y0 + (y1 - y0) * t
        val idx = findHitCellIndex(sx, sy, cellPolys, edgeTol = edgeTol)
        if (idx >= 0) hit.add(idx)
    }
    // Also intersect segment directly with cell ring boundaries in case a cell is narrower than step
    val p0 = Pt(x0, y0)
    val p1 = Pt(x1, y1)
    for (i in cellPolys.indices) {
        if (i in hit) continue
        val rings = cellPolys[i]
        var crossed = false
        for (ring in rings) {
            if (ring.size < 2) continue
            for (k in ring.indices) {
                if (segmentsIntersectInclusive(p0, p1, ring[k], ring[(k + 1) % ring.size])) {
                    crossed = true
                    break
                }
            }
            if (crossed) break
        }
        if (crossed) hit.add(i)
    }
    return hit
}
