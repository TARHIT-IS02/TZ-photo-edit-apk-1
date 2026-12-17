package com.tzerone.tzphotoedit.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin planar arrangement & segment-splitting math for Adobe Illustrator-style
 * Shape Builder. Splits overlapping closed polygon contours AND open cut polylines at every
 * segment-segment intersection, prunes dangling dead-end branches, and extracts minimal
 * non-overlapping bounded faces (preserving nested holes cleanly).
 */
object PlanarShapeBuilderMath {

    data class Pt(val x: Double, val y: Double)

    data class ClosedInputPoly(
        val ownerIndex: Int,
        val color: Int,
        val rings: List<List<Pt>>
    )

    data class ExtractedFace(
        val outer: List<Pt>,
        val holes: List<List<Pt>>,
        val topOwnerIndex: Int,
        val color: Int,
        val allOwnerIndices: Set<Int>
    )

    internal data class RawSeg(
        val x1: Double,
        val y1: Double,
        val x2: Double,
        val y2: Double,
        val minX: Double,
        val minY: Double,
        val maxX: Double,
        val maxY: Double
    )

    internal data class HalfEdge(
        val from: Int,
        val to: Int,
        val twin: Int,
        val angle: Double
    )

    internal data class RawCycle(
        val points: List<Pt>,
        val absArea: Double,
        val minX: Double,
        val minY: Double,
        val maxX: Double,
        val maxY: Double
    )

    /**
     * Simplifies a dragged polyline with Ramer-Douglas-Peucker while preserving endpoints.
     */
    fun simplifyPolyline(points: List<Pt>, epsilon: Double): List<Pt> {
        if (points.size <= 2) return points
        var maxDist = 0.0
        var splitIdx = 0
        val a = points.first()
        val b = points.last()
        for (i in 1 until points.lastIndex) {
            val d = pointToSegmentDistance(points[i], a, b)
            if (d > maxDist) {
                maxDist = d
                splitIdx = i
            }
        }
        return if (maxDist > epsilon) {
            val left = simplifyPolyline(points.subList(0, splitIdx + 1), epsilon)
            val right = simplifyPolyline(points.subList(splitIdx, points.size), epsilon)
            val out = ArrayList<Pt>(left.size + right.size - 1)
            out.addAll(left)
            for (k in 1 until right.size) out.add(right[k])
            out
        } else {
            listOf(a, b)
        }
    }

    /**
     * Computes planar arrangement faces from [closedPolys] sliced by each other and by
     * optional [openPolylines] (e.g., open Bezier curves or Shape Builder cut lines).
     */
    fun extractFaces(
        closedPolys: List<ClosedInputPoly>,
        openPolylines: List<List<Pt>> = emptyList(),
        weldEps: Double = 0.08
    ): List<ExtractedFace> {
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

        for (line in openPolylines) {
            if (line.size < 2) continue
            for (i in 0 until line.lastIndex) {
                val p0 = line[i]
                val p1 = line[i + 1]
                if (hypot(p1.x - p0.x, p1.y - p0.y) >= 1e-3) {
                    rawSegs.add(makeSeg(p0.x, p0.y, p1.x, p1.y))
                }
            }
        }

        if (rawSegs.isEmpty()) return emptyList()

        // 1. Find all segment-segment intersections & near T-junctions and record split parameters t in [0, 1]
        val splits = Array(rawSegs.size) { ArrayList<Double>(4).apply { add(0.0); add(1.0) } }
        val bboxPad = max(0.02, weldEps)
        val snapProjEps = max(0.015, weldEps * 0.25)

        for (i in rawSegs.indices) {
            val s1 = rawSegs[i]
            for (j in (i + 1) until rawSegs.size) {
                val s2 = rawSegs[j]
                if (s1.maxX + bboxPad < s2.minX || s2.maxX + bboxPad < s1.minX ||
                    s1.maxY + bboxPad < s2.minY || s2.maxY + bboxPad < s1.minY
                ) {
                    continue
                }
                intersectAndCollectSplits(s1, s2, snapProjEps, splits[i], splits[j])
            }
        }

        // 2. Split segments and weld vertices using spatial hash + 3x3 metric search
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
                    val px = s.x1 + (s.x2 - s.x1) * t
                    val py = s.y1 + (s.y2 - s.y1) * t
                    weldVertex(px, py)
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

        // 3. Iteratively prune degree-1 dangling vertices (open line tails / incomplete slits)
        val queue = ArrayDeque<Int>()
        for ((v, nbrs) in adj) {
            if (nbrs.size <= 1) queue.addLast(v)
        }
        while (queue.isNotEmpty()) {
            val u = queue.removeFirst()
            val nbrs = adj[u] ?: continue
            if (nbrs.size > 1) continue
            val iterator = nbrs.iterator()
            if (iterator.hasNext()) {
                val v = iterator.next()
                nbrs.clear()
                val vNbrs = adj[v]
                if (vNbrs != null) {
                    vNbrs.remove(u)
                    if (vNbrs.size <= 1) {
                        queue.addLast(v)
                    }
                }
            }
        }

        // Collect surviving edges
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

        // 4. Sort outgoing half-edges CCW at each vertex and precompute next half-edge map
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
            // Step clockwise from incoming twin to trace bounded minimal cycle with positive shoelace area
            val prevPos = (tPos - 1 + deg) % deg
            nextEdge[e] = outList[prevPos]
        }

        // 5. Extract all minimal bounded positive-area cycles
        val visited = BooleanArray(halfEdges.size)
        val positiveCycles = ArrayList<RawCycle>()
        for (startEdge in halfEdges.indices) {
            if (visited[startEdge]) continue
            val cyclePts = ArrayList<Pt>(16)
            var cur = startEdge
            var steps = 0
            var closed = false
            while (cur >= 0 && !visited[cur] && steps <= halfEdges.size) {
                visited[cur] = true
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
            if (signedArea > 1.0) {
                var minX = Double.POSITIVE_INFINITY
                var minY = Double.POSITIVE_INFINITY
                var maxX = Double.NEGATIVE_INFINITY
                var maxY = Double.NEGATIVE_INFINITY
                for (p in cyclePts) {
                    if (p.x < minX) minX = p.x
                    if (p.y < minY) minY = p.y
                    if (p.x > maxX) maxX = p.x
                    if (p.y > maxY) maxY = p.y
                }
                if (maxX - minX >= 1.0 && maxY - minY >= 1.0) {
                    positiveCycles.add(RawCycle(cyclePts, signedArea, minX, minY, maxX, maxY))
                }
            }
        }

        if (positiveCycles.isEmpty()) return emptyList()

        // 6. Build containment hierarchy so disjoint nested cycles become clean non-overlapping holes
        positiveCycles.sortBy { it.absArea }
        val parentIdx = IntArray(positiveCycles.size) { -1 }
        val directHoles = Array(positiveCycles.size) { ArrayList<List<Pt>>() }
        val samplePts = Array<Pt?>(positiveCycles.size) { null }

        for (i in positiveCycles.indices) {
            val inner = positiveCycles[i]
            val innerPt = findInteriorPoint(inner.points, emptyList()) ?: continue
            samplePts[i] = innerPt
            for (j in (i + 1) until positiveCycles.size) {
                val outer = positiveCycles[j]
                if (inner.absArea >= outer.absArea - 0.5) continue
                if (innerPt.x <= outer.minX || innerPt.x >= outer.maxX ||
                    innerPt.y <= outer.minY || innerPt.y >= outer.maxY
                ) continue
                if (isPointInPolygon(innerPt, outer.points)) {
                    parentIdx[i] = j
                    directHoles[j].add(inner.points)
                    break
                }
            }
        }

        // 7. Filter faces against ClosedInputPolys and pick topmost visual owner
        val results = ArrayList<ExtractedFace>(positiveCycles.size)
        for (i in positiveCycles.indices) {
            val cycle = positiveCycles[i]
            val holes = directHoles[i]
            val pt = if (holes.isEmpty()) {
                samplePts[i] ?: findInteriorPoint(cycle.points, emptyList())
            } else {
                findInteriorPoint(cycle.points, holes)
            } ?: continue

            if (closedPolys.isNotEmpty()) {
                val owners = LinkedHashSet<Int>()
                var topOwner = -1
                var topColor = 0
                for (poly in closedPolys) {
                    if (isPointInEvenOddRings(pt, poly.rings)) {
                        owners.add(poly.ownerIndex)
                        if (poly.ownerIndex >= topOwner) {
                            topOwner = poly.ownerIndex
                            topColor = poly.color
                        }
                    }
                }
                if (owners.isEmpty()) continue
                results.add(
                    ExtractedFace(
                        outer = cycle.points,
                        holes = holes,
                        topOwnerIndex = topOwner,
                        color = topColor,
                        allOwnerIndices = owners
                    )
                )
            } else {
                results.add(
                    ExtractedFace(
                        outer = cycle.points,
                        holes = holes,
                        topOwnerIndex = 0,
                        color = 0,
                        allOwnerIndices = emptySet()
                    )
                )
            }
        }
        return results
    }

    internal fun makeSeg(x1: Double, y1: Double, x2: Double, y2: Double): RawSeg {
        return RawSeg(
            x1 = x1,
            y1 = y1,
            x2 = x2,
            y2 = y2,
            minX = min(x1, x2),
            minY = min(y1, y2),
            maxX = max(x1, x2),
            maxY = max(y1, y2)
        )
    }

    internal fun intersectAndCollectSplits(
        s1: RawSeg,
        s2: RawSeg,
        snapEps: Double,
        splits1: MutableList<Double>,
        splits2: MutableList<Double>
    ) {
        val dx1 = s1.x2 - s1.x1
        val dy1 = s1.y2 - s1.y1
        val dx2 = s2.x2 - s2.x1
        val dy2 = s2.y2 - s2.y1
        val denom = dx1 * dy2 - dy1 * dx2
        val len1 = hypot(dx1, dy1)
        val len2 = hypot(dx2, dy2)
        val sinTol = 1e-8 * len1 * len2

        if (abs(denom) > sinTol) {
            val rx = s2.x1 - s1.x1
            val ry = s2.y1 - s1.y1
            val t1 = (rx * dy2 - ry * dx2) / denom
            val t2 = (rx * dy1 - ry * dx1) / denom
            val pad1 = (snapEps / max(1e-6, len1)).coerceAtMost(0.05)
            val pad2 = (snapEps / max(1e-6, len2)).coerceAtMost(0.05)
            if (t1 >= -pad1 && t1 <= 1.0 + pad1 && t2 >= -pad2 && t2 <= 1.0 + pad2) {
                val ct1 = t1.coerceIn(0.0, 1.0)
                val ct2 = t2.coerceIn(0.0, 1.0)
                if (ct1 > 1e-5 && ct1 < 1.0 - 1e-5) splits1.add(ct1)
                if (ct2 > 1e-5 && ct2 < 1.0 - 1e-5) splits2.add(ct2)
                return
            }
        }

        // Collinear or near-touching endpoint T-junction checks
        maybeAddEndpointSplit(s2.x1, s2.y1, s1, snapEps, splits1)
        maybeAddEndpointSplit(s2.x2, s2.y2, s1, snapEps, splits1)
        maybeAddEndpointSplit(s1.x1, s1.y1, s2, snapEps, splits2)
        maybeAddEndpointSplit(s1.x2, s1.y2, s2, snapEps, splits2)
    }

    internal fun maybeAddEndpointSplit(
        px: Double,
        py: Double,
        seg: RawSeg,
        snapEps: Double,
        splits: MutableList<Double>
    ) {
        val dx = seg.x2 - seg.x1
        val dy = seg.y2 - seg.y1
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-9) return
        val t = ((px - seg.x1) * dx + (py - seg.y1) * dy) / lenSq
        if (t <= 1e-5 || t >= 1.0 - 1e-5) return
        val projX = seg.x1 + t * dx
        val projY = seg.y1 + t * dy
        if (hypot(px - projX, py - projY) <= snapEps) {
            splits.add(t)
        }
    }

    internal fun pointToSegmentDistance(p: Pt, a: Pt, b: Pt): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-12) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    fun computeSignedArea(ring: List<Pt>): Double {
        if (ring.size < 3) return 0.0
        var sum = 0.0
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            sum += a.x * b.y - b.x * a.y
        }
        return sum * 0.5
    }

    fun findInteriorPoint(outer: List<Pt>, holes: List<List<Pt>>): Pt? {
        if (outer.size < 3) return null
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (p in outer) {
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
        val spanY = maxY - minY
        if (spanY <= 1e-4) return null

        val candidateYs = ArrayList<Double>(24)
        val fracs = doubleArrayOf(0.5, 0.31, 0.69, 0.17, 0.83, 0.42, 0.58, 0.08, 0.92)
        for (f in fracs) candidateYs.add(minY + spanY * f)

        val sortedYs = outer.map { it.y }.sorted()
        for (i in 0 until sortedYs.lastIndex) {
            val dy = sortedYs[i + 1] - sortedYs[i]
            if (dy > 1e-2) {
                candidateYs.add((sortedYs[i] + sortedYs[i + 1]) * 0.5)
                if (candidateYs.size >= 36) break
            }
        }

        var bestPt: Pt? = null
        var bestSpan = 0.0
        val xs = ArrayList<Double>(16)

        for (scanY in candidateYs) {
            xs.clear()
            collectScanlineIntersections(outer, scanY, xs)
            for (hole in holes) {
                collectScanlineIntersections(hole, scanY, xs)
            }
            if (xs.size < 2) continue
            xs.sort()
            var idx = 0
            while (idx + 1 < xs.size) {
                val x0 = xs[idx]
                val x1 = xs[idx + 1]
                val width = x1 - x0
                if (width > bestSpan) {
                    val mid = Pt((x0 + x1) * 0.5, scanY)
                    if (isPointInPolygon(mid, outer) && holes.none { isPointInPolygon(mid, it) }) {
                        bestSpan = width
                        bestPt = mid
                    }
                }
                idx += 2
            }
            if (bestPt != null && bestSpan > 2.0) break
        }
        return bestPt
    }

    internal fun collectScanlineIntersections(ring: List<Pt>, scanY: Double, outXs: MutableList<Double>) {
        if (ring.size < 3) return
        for (i in ring.indices) {
            val p1 = ring[i]
            val p2 = ring[(i + 1) % ring.size]
            val crosses = (p1.y <= scanY && p2.y > scanY) || (p2.y <= scanY && p1.y > scanY)
            if (crosses) {
                val x = p1.x + (scanY - p1.y) * (p2.x - p1.x) / (p2.y - p1.y)
                outXs.add(x)
            }
        }
    }

    fun isPointInPolygon(pt: Pt, ring: List<Pt>): Boolean {
        if (ring.size < 3) return false
        var inside = false
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            val crosses = (a.y > pt.y) != (b.y > pt.y)
            if (crosses) {
                val intersectX = (b.x - a.x) * (pt.y - a.y) / (b.y - a.y) + a.x
                if (pt.x < intersectX) inside = !inside
            }
        }
        return inside
    }

    fun isPointInEvenOddRings(pt: Pt, rings: List<List<Pt>>): Boolean {
        var inside = false
        for (ring in rings) {
            if (isPointInPolygon(pt, ring)) inside = !inside
        }
        return inside
    }

    fun isPointInOrNearEvenOddRings(pt: Pt, rings: List<List<Pt>>, edgeTol: Double = 1.5): Boolean {
        if (isPointInEvenOddRings(pt, rings)) return true
        if (edgeTol <= 0.0) return false
        for (ring in rings) {
            if (ring.size < 2) continue
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[(i + 1) % ring.size]
                if (pointToSegmentDistance(pt, a, b) <= edgeTol) return true
            }
        }
        return false
    }

    /**
     * Merges a set of polygons into seamless union faces using planar half-edge boundary extraction.
     * Cancels all shared interior edges between adjacent/overlapping faces cleanly with zero hairline gaps.
     */
    fun mergeFaces(
        closedPolys: List<ClosedInputPoly>,
        weldEps: Double = 0.22
    ): List<ExtractedFace> = mergeFacesImpl(closedPolys, weldEps)
    fun computeRingPerimeter(ring: List<Pt>): Double = computeRingPerimeterImpl(ring)
    fun cleanupPolygonRing(
        ring: List<Pt>,
        dupEps: Double = 0.04,
        collinearEps: Double = 0.025,
        spurEps: Double = 0.14
    ): List<Pt> = cleanupPolygonRingImpl(ring, dupEps, collinearEps, spurEps)
    fun isSliverOrDegenerateRing(
        ring: List<Pt>,
        minArea: Double = 1.5,
        minThickness: Double = 0.28
    ): Boolean = isSliverOrDegenerateRingImpl(ring, minArea, minThickness)
    fun cleanAndFilterRings(
        rings: List<List<Pt>>,
        minArea: Double = 1.5,
        minThickness: Double = 0.28
    ): List<List<Pt>> = cleanAndFilterRingsImpl(rings, minArea, minThickness)
    fun isAdjacentMicroSliver(
        candidateRings: List<List<Pt>>,
        targetRingsList: List<List<List<Pt>>>,
        maxSliverArea: Double = 24.0,
        maxSliverThickness: Double = 1.8,
        proximityTol: Double = 2.0
    ): Boolean = isAdjacentMicroSliverImpl(candidateRings, targetRingsList, maxSliverArea, maxSliverThickness, proximityTol)
    fun distanceToEvenOddRings(pt: Pt, rings: List<List<Pt>>): Double = distanceToEvenOddRingsImpl(pt, rings)
    fun findHitCellIndex(
        px: Double,
        py: Double,
        cellPolys: List<List<List<Pt>>>,
        edgeTol: Double = 2.5
    ): Int = findHitCellIndexImpl(px, py, cellPolys, edgeTol)
    internal fun segmentsIntersectInclusive(a1: Pt, a2: Pt, b1: Pt, b2: Pt): Boolean = segmentsIntersectInclusiveImpl(a1, a2, b1, b2)
    fun findCellsAlongSegment(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        cellPolys: List<List<List<Pt>>>,
        edgeTol: Double = 2.5
    ): LinkedHashSet<Int> = findCellsAlongSegmentImpl(x0, y0, x1, y1, cellPolys, edgeTol)
}
