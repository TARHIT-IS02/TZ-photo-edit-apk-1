package com.tzerone.tzphotoedit.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import com.tzerone.tzphotoedit.engine.LayerTransformMath.EdgeSnapResult
import com.tzerone.tzphotoedit.engine.LayerTransformMath.LayerBounds
import com.tzerone.tzphotoedit.engine.LayerTransformMath.MoveSnapResult
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SizeSnapResult
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartGuideLine
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartSpacingGuide
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SnapCandidate
import com.tzerone.tzphotoedit.engine.LayerTransformMath.buildAxisSnapCandidates
import com.tzerone.tzphotoedit.engine.LayerTransformMath.collectMatchedGuidesForAxis
import com.tzerone.tzphotoedit.engine.LayerTransformMath.computeSnapThreshold
import com.tzerone.tzphotoedit.engine.LayerTransformMath.hypot
import com.tzerone.tzphotoedit.engine.LayerTransformMath.perpendicularSpanGap
import com.tzerone.tzphotoedit.engine.snap.EqualSpacingSnapEngine








internal fun LayerTransformMath.computeSnapThresholdImpl(gridEnabled: Boolean, baseScale: Float, magneticFieldPx: Int): Float {
    val safeScale = baseScale.coerceAtLeast(0.05f)
    return if (gridEnabled) {
        ((magneticFieldPx.coerceIn(4, 36).toFloat() * 0.52f) / safeScale).coerceAtMost(24f)
    } else {
        (maxOf(6.5f, magneticFieldPx.coerceIn(4, 36).toFloat() * 0.40f) / safeScale).coerceAtMost(20f)
    }
}

internal fun LayerTransformMath.perpendicularSpanGapImpl(aStart: Float, aEnd: Float, bStart: Float, bEnd: Float): Float {
    if (aEnd >= bStart && bEnd >= aStart) return 0f
    return minOf(abs(aStart - bEnd), abs(bStart - aEnd))
}

internal fun LayerTransformMath.buildAxisSnapCandidatesImpl(
        isHorizontalAxis: Boolean,
        canvasTotal: Float,
        crossTotal: Float,
        otherBounds: List<LayerBounds>,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float = 1f,
        includeArtboardLines: Boolean = true
    ): List<SnapCandidate> {
    val alignedGrid = if (gridEnabled && showPixelGrid && canvasTotal > 0f) {
        SnapEngine.computeAlignedAxisLines(
            canvasTotal,
            SnapEngine.computeEffectiveStep(gridStep, baseScale)
        )
    } else null
    val out = ArrayList<SnapCandidate>(12 + otherBounds.size * 3 + guidesNorm.size + (alignedGrid?.size ?: 0))
    if (includeArtboardLines) {
        val mid = canvasTotal * 0.5f
        out.add(SnapCandidate(0f, 0f, crossTotal, true))
        out.add(SnapCandidate(mid, 0f, crossTotal, true))
        out.add(SnapCandidate(canvasTotal, 0f, crossTotal, true))
    }

    for (i in otherBounds.indices) {
        val b = otherBounds[i]
        val s0 = if (isHorizontalAxis) b.top else b.left
        val s1 = if (isHorizontalAxis) b.bottom else b.right
        if (isHorizontalAxis) {
            out.add(SnapCandidate(b.left, s0, s1, false))
            out.add(SnapCandidate(b.centerX, s0, s1, false))
            out.add(SnapCandidate(b.right, s0, s1, false))
        } else {
            out.add(SnapCandidate(b.top, s0, s1, false))
            out.add(SnapCandidate(b.centerY, s0, s1, false))
            out.add(SnapCandidate(b.bottom, s0, s1, false))
        }
    }

    if (gridEnabled && showGuides) {
        for (i in guidesNorm.indices) {
            out.add(SnapCandidate(guidesNorm[i] * canvasTotal, 0f, crossTotal, true))
        }
    }

    if (alignedGrid != null) {
        for (i in 1 until alignedGrid.lastIndex) {
            out.add(SnapCandidate(alignedGrid[i], 0f, crossTotal, true))
        }
    }
    return out
}

internal fun LayerTransformMath.collectMatchedGuidesForAxisImpl(
        isHorizontalLine: Boolean,
        snappedAnchors: FloatArray,
        movingCrossStart: Float,
        movingCrossEnd: Float,
        crossTotal: Float,
        candidates: List<SnapCandidate>,
        outGuides: MutableList<SmartGuideLine>
    ) {
    val tol = 0.65f
    // Group matched candidates by rounded coordinate so coincident edges/centers merge cleanly into one crisp extension line
    val matchedCoords = ArrayList<Float>(4)
    val matchedSpansStart = ArrayList<Float>(4)
    val matchedSpansEnd = ArrayList<Float>(4)
    val matchedCanvasFlags = ArrayList<Boolean>(4)

    for (cand in candidates) {
        var hit = false
        for (av in snappedAnchors) {
            if (abs(av - cand.coord) <= tol) {
                hit = true
                break
            }
        }
        if (!hit) continue

        val spanS = if (cand.isCanvasOrGrid) 0f else minOf(movingCrossStart, cand.spanStart)
        val spanE = if (cand.isCanvasOrGrid) crossTotal else maxOf(movingCrossEnd, cand.spanEnd)

        var merged = false
        for (j in matchedCoords.indices) {
            if (abs(matchedCoords[j] - cand.coord) <= tol) {
                matchedSpansStart[j] = minOf(matchedSpansStart[j], spanS)
                matchedSpansEnd[j] = maxOf(matchedSpansEnd[j], spanE)
                matchedCanvasFlags[j] = matchedCanvasFlags[j] || cand.isCanvasOrGrid
                merged = true
                break
            }
        }
        if (!merged) {
            matchedCoords.add(cand.coord)
            matchedSpansStart.add(spanS)
            matchedSpansEnd.add(spanE)
            matchedCanvasFlags.add(cand.isCanvasOrGrid)
        }
    }

    for (j in matchedCoords.indices) {
        outGuides.add(
            SmartGuideLine(
                isHorizontal = isHorizontalLine,
                coord = matchedCoords[j],
                startSpan = matchedSpansStart[j],
                endSpan = matchedSpansEnd[j],
                isCanvasOrCenter = matchedCanvasFlags[j]
            )
        )
    }
}

internal fun LayerTransformMath.snapMoveWithSmartGuidesImpl(
        centerX: Float,
        centerY: Float,
        halfW: Float,
        halfH: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        includeArtboardLines: Boolean = true,
        equalSpacingSnapEnabled: Boolean = true
    ): MoveSnapResult {
    if (!snapEnabled) return MoveSnapResult(centerX, centerY, emptyList(), emptyList())
    val threshold = computeSnapThreshold(gridEnabled, baseScale, magneticFieldPx)

    val xAnchors = floatArrayOf(centerX - halfW, centerX, centerX + halfW)
    val xCandidates = buildAxisSnapCandidates(
        isHorizontalAxis = true,
        canvasTotal = canvasWidth,
        crossTotal = canvasHeight,
        otherBounds = otherBounds,
        gridEnabled = gridEnabled,
        showGuides = showGuides,
        guidesNorm = vGuidesNorm,
        showPixelGrid = showPixelGrid,
        gridStep = gridStep,
        baseScale = baseScale,
        includeArtboardLines = includeArtboardLines
    )
    val movingCrossY0 = centerY - halfH
    val movingCrossY1 = centerY + halfH
    val maxCrossObjDistX = maxOf(680f, halfH * 16f)
    var bestScoreX = Float.MAX_VALUE
    var bestDeltaX = 0f
    var bestWasCanvasX = true
    var snappedXHit = false
    for (cand in xCandidates) {
        val crossGap = if (cand.isCanvasOrGrid) 0f else {
            perpendicularSpanGap(movingCrossY0, movingCrossY1, cand.spanStart, cand.spanEnd)
        }
        if (!cand.isCanvasOrGrid && crossGap > maxCrossObjDistX) continue
        val crossPenalty = if (cand.isCanvasOrGrid) 0f else {
            minOf(crossGap * 0.018f, 6.0f)
        }
        for (anchor in xAnchors) {
            val d = cand.coord - anchor
            val ad = abs(d)
            if (ad > threshold) continue
            val score = ad + crossPenalty
            if (score < bestScoreX - 0.01f || (abs(score - bestScoreX) <= 0.01f && bestWasCanvasX && !cand.isCanvasOrGrid)) {
                bestScoreX = score
                bestDeltaX = d
                bestWasCanvasX = cand.isCanvasOrGrid
                snappedXHit = true
            }
        }
    }

    val yAnchors = floatArrayOf(centerY - halfH, centerY, centerY + halfH)
    val yCandidates = buildAxisSnapCandidates(
        isHorizontalAxis = false,
        canvasTotal = canvasHeight,
        crossTotal = canvasWidth,
        otherBounds = otherBounds,
        gridEnabled = gridEnabled,
        showGuides = showGuides,
        guidesNorm = hGuidesNorm,
        showPixelGrid = showPixelGrid,
        gridStep = gridStep,
        baseScale = baseScale,
        includeArtboardLines = includeArtboardLines
    )
    val movingCrossX0 = centerX - halfW
    val movingCrossX1 = centerX + halfW
    val maxCrossObjDistY = maxOf(680f, halfW * 16f)
    var bestScoreY = Float.MAX_VALUE
    var bestDeltaY = 0f
    var bestWasCanvasY = true
    var snappedYHit = false
    for (cand in yCandidates) {
        val crossGap = if (cand.isCanvasOrGrid) 0f else {
            perpendicularSpanGap(movingCrossX0, movingCrossX1, cand.spanStart, cand.spanEnd)
        }
        if (!cand.isCanvasOrGrid && crossGap > maxCrossObjDistY) continue
        val crossPenalty = if (cand.isCanvasOrGrid) 0f else {
            minOf(crossGap * 0.018f, 6.0f)
        }
        for (anchor in yAnchors) {
            val d = cand.coord - anchor
            val ad = abs(d)
            if (ad > threshold) continue
            val score = ad + crossPenalty
            if (score < bestScoreY - 0.01f || (abs(score - bestScoreY) <= 0.01f && bestWasCanvasY && !cand.isCanvasOrGrid)) {
                bestScoreY = score
                bestDeltaY = d
                bestWasCanvasY = cand.isCanvasOrGrid
                snappedYHit = true
            }
        }
    }

    val fx = if (snappedXHit) centerX + bestDeltaX else centerX
    val fy = if (snappedYHit) centerY + bestDeltaY else centerY
    val guides = ArrayList<SmartGuideLine>(4)
    if (snappedXHit) {
        collectMatchedGuidesForAxis(
            isHorizontalLine = false,
            snappedAnchors = floatArrayOf(fx - halfW, fx, fx + halfW),
            movingCrossStart = fy - halfH,
            movingCrossEnd = fy + halfH,
            crossTotal = canvasHeight,
            candidates = xCandidates,
            outGuides = guides
        )
    }
    if (snappedYHit) {
        collectMatchedGuidesForAxis(
            isHorizontalLine = true,
            snappedAnchors = floatArrayOf(fy - halfH, fy, fy + halfH),
            movingCrossStart = fx - halfW,
            movingCrossEnd = fx + halfW,
            crossTotal = canvasWidth,
            candidates = yCandidates,
            outGuides = guides
        )
    }
    var finalX = fx
    var finalY = fy
    val spacingGuides = ArrayList<SmartSpacingGuide>(6)
    if (equalSpacingSnapEnabled && otherBounds.isNotEmpty()) {
        val spacingRes = EqualSpacingSnapEngine.resolveEqualSpacingSnap(
            rawX = centerX,
            rawY = centerY,
            alignedX = fx,
            alignedY = fy,
            snappedXToObject = snappedXHit && !bestWasCanvasX,
            snappedYToObject = snappedYHit && !bestWasCanvasY,
            halfW = halfW,
            halfH = halfH,
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            otherBounds = otherBounds,
            threshold = threshold,
            edgeSnapDistX = if (snappedXHit && !bestWasCanvasX) bestScoreX else Float.MAX_VALUE,
            edgeSnapDistY = if (snappedYHit && !bestWasCanvasY) bestScoreY else Float.MAX_VALUE
        )
        finalX = spacingRes.first
        finalY = spacingRes.second
        spacingGuides.addAll(spacingRes.third)
    }
    return MoveSnapResult(finalX, finalY, guides, spacingGuides)
}


internal fun LayerTransformMath.snapEdgeCoordinateImpl(
        rawCoord: Float,
        draggedCrossStart: Float,
        draggedCrossEnd: Float,
        isHorizontalAxisCoord: Boolean,
        canvasWidth: Float,
        canvasHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        includeArtboardLines: Boolean = true
    ): EdgeSnapResult {
    if (!snapEnabled) return EdgeSnapResult(rawCoord, false, emptyList())
    val threshold = computeSnapThreshold(gridEnabled, baseScale, magneticFieldPx)
    val canvasTotal = if (isHorizontalAxisCoord) canvasWidth else canvasHeight
    val crossTotal = if (isHorizontalAxisCoord) canvasHeight else canvasWidth
    val candidates = buildAxisSnapCandidates(
        isHorizontalAxis = isHorizontalAxisCoord,
        canvasTotal = canvasTotal,
        crossTotal = crossTotal,
        otherBounds = otherBounds,
        gridEnabled = gridEnabled,
        showGuides = showGuides,
        guidesNorm = guidesNorm,
        showPixelGrid = showPixelGrid,
        gridStep = gridStep,
        baseScale = baseScale,
        includeArtboardLines = includeArtboardLines
    )
    var bestScore = Float.MAX_VALUE
    var bestCoord = rawCoord
    var bestWasCanvas = true
    var hit = false
    for (cand in candidates) {
        val ad = abs(cand.coord - rawCoord)
        if (ad > threshold) continue
        val crossPenalty = if (cand.isCanvasOrGrid) 0f else {
            minOf(perpendicularSpanGap(draggedCrossStart, draggedCrossEnd, cand.spanStart, cand.spanEnd) * 0.012f, 4.5f)
        }
        val score = ad + crossPenalty
        if (score < bestScore - 0.01f || (abs(score - bestScore) <= 0.01f && bestWasCanvas && !cand.isCanvasOrGrid)) {
            bestScore = score
            bestCoord = cand.coord
            bestWasCanvas = cand.isCanvasOrGrid
            hit = true
        }
    }
    if (!hit) return EdgeSnapResult(rawCoord, false, emptyList())
    val guides = ArrayList<SmartGuideLine>(2)
    collectMatchedGuidesForAxis(
        isHorizontalLine = !isHorizontalAxisCoord,
        snappedAnchors = floatArrayOf(bestCoord),
        movingCrossStart = draggedCrossStart,
        movingCrossEnd = draggedCrossEnd,
        crossTotal = crossTotal,
        candidates = candidates,
        outGuides = guides
    )
    return EdgeSnapResult(bestCoord, true, guides)
}

/**
 * Snaps resized width/height cleanly to the nearest neighboring object's dimensions
 * without locking free resizing when outside threshold.
 */
internal fun LayerTransformMath.snapResizeDimensionsImpl(
        rawW: Float,
        rawH: Float,
        centerX: Float,
        centerY: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        baseScale: Float,
        magneticFieldPx: Int,
        snapW: Boolean = true,
        snapH: Boolean = true
    ): SizeSnapResult {
    if (!snapEnabled || otherBounds.isEmpty()) {
        return SizeSnapResult(rawW, rawH, matchedWidth = false, matchedHeight = false)
    }
    val safeScale = baseScale.coerceAtLeast(0.15f)
    val threshold = minOf(
        computeSnapThreshold(gridEnabled, baseScale, magneticFieldPx) * 0.85f,
        14f / safeScale
    )
    var outW = rawW
    var outH = rawH
    var bestWScore = Float.MAX_VALUE
    var bestHScore = Float.MAX_VALUE
    var matchedWB: LayerBounds? = null
    var matchedHB: LayerBounds? = null

    for (b in otherBounds) {
        val bw = b.right - b.left
        val bh = b.bottom - b.top
        val distPenalty = minOf(hypot(centerX - b.centerX, centerY - b.centerY) * 0.008f, 3.5f)
        if (snapW && bw >= 16f) {
            val dw = abs(bw - rawW)
            if (dw <= threshold) {
                val sc = dw + distPenalty
                if (sc < bestWScore) {
                    bestWScore = sc
                    outW = bw
                    matchedWB = b
                }
            }
        }
        if (snapH && bh >= 16f) {
            val dh = abs(bh - rawH)
            if (dh <= threshold) {
                val sc = dh + distPenalty
                if (sc < bestHScore) {
                    bestHScore = sc
                    outH = bh
                    matchedHB = b
                }
            }
        }
    }
    return SizeSnapResult(
        snappedW = outW,
        snappedH = outH,
        matchedWidth = matchedWB != null,
        matchedHeight = matchedHB != null,
        matchedWidthBounds = matchedWB,
        matchedHeightBounds = matchedHB
    )
}

/**
 * Computes a tight world bounding box [left, top, width, height] around painted brush strokes,
 * expanding only by each stroke's actual radius, blur, and neon glow.
 */
