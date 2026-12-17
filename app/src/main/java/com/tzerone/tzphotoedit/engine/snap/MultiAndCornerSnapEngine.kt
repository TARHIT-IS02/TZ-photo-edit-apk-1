package com.tzerone.tzphotoedit.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import com.tzerone.tzphotoedit.engine.LayerTransformMath.CornerResizeSnapResult
import com.tzerone.tzphotoedit.engine.LayerTransformMath.LayerBounds
import com.tzerone.tzphotoedit.engine.LayerTransformMath.MultiMoveSnapResult
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartGuideLine
import com.tzerone.tzphotoedit.engine.LayerTransformMath.snapEdgeCoordinate
import com.tzerone.tzphotoedit.engine.LayerTransformMath.snapMoveWithSmartGuides


/**
 * Computes snapped translation deltas `(snappedDx, snappedDy)` when moving multiple selected
 * objects together, matching single-object smart-guide, grid, and artboard snapping.
 */
internal fun LayerTransformMath.snapMultiSelectMoveImpl(
        unionLeft: Float,
        unionTop: Float,
        unionRight: Float,
        unionBottom: Float,
        rawDx: Float,
        rawDy: Float,
        artboardX: Float,
        artboardY: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        otherBounds: List<LayerBounds>,
        advancedGridTool: Boolean,
        snapEnabled: Boolean,
        artboardSnap: Boolean,
        gridEnabled: Boolean,
        gridSize: Int,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        baseScale: Float,
        magneticFieldPx: Int,
        snapStrengthPct: Int
    ): MultiMoveSnapResult {
    if (!snapEnabled && !artboardSnap) {
        return MultiMoveSnapResult(rawDx, rawDy, emptyList(), null, null)
    }
    val movedCenterX = (unionLeft + unionRight) * 0.5f + rawDx
    val movedCenterY = (unionTop + unionBottom) * 0.5f + rawDy
    val halfW = ((unionRight - unionLeft) * 0.5f).coerceAtLeast(0.5f)
    val halfH = ((unionBottom - unionTop) * 0.5f).coerceAtLeast(0.5f)

    if (advancedGridTool) {
        val sd = SnapEngine.snapDelta(
            left = movedCenterX - halfW - artboardX,
            centerX = movedCenterX - artboardX,
            right = movedCenterX + halfW - artboardX,
            top = movedCenterY - halfH - artboardY,
            centerY = movedCenterY - artboardY,
            bottom = movedCenterY + halfH - artboardY,
            canvasWidth = artboardWidth,
            canvasHeight = artboardHeight,
            gridEnabled = gridEnabled && snapEnabled,
            gridSize = gridSize,
            zoom = baseScale,
            magneticFieldPx = magneticFieldPx,
            snapStrengthPct = snapStrengthPct,
            showGuides = showGuides,
            vGuidesNorm = vGuidesNorm,
            hGuidesNorm = hGuidesNorm
        )
        return MultiMoveSnapResult(
            snappedDx = rawDx + sd.dx,
            snappedDy = rawDy + sd.dy,
            guides = emptyList(),
            advGuideX = sd.guideX,
            advGuideY = sd.guideY
        )
    }

    val relBounds = otherBounds.map {
        it.copy(
            left = it.left - artboardX,
            centerX = it.centerX - artboardX,
            right = it.right - artboardX,
            top = it.top - artboardY,
            centerY = it.centerY - artboardY,
            bottom = it.bottom - artboardY
        )
    }
    val res = snapMoveWithSmartGuides(
        centerX = movedCenterX - artboardX,
        centerY = movedCenterY - artboardY,
        halfW = halfW,
        halfH = halfH,
        canvasWidth = artboardWidth,
        canvasHeight = artboardHeight,
        otherBounds = relBounds,
        snapEnabled = snapEnabled || artboardSnap,
        gridEnabled = gridEnabled,
        showGuides = showGuides,
        vGuidesNorm = vGuidesNorm,
        hGuidesNorm = hGuidesNorm,
        showPixelGrid = showPixelGrid && snapEnabled,
        gridStep = gridSize,
        baseScale = baseScale,
        magneticFieldPx = magneticFieldPx,
        includeArtboardLines = artboardSnap
    )
    val snappedDx = (res.snappedX + artboardX) - ((unionLeft + unionRight) * 0.5f)
    val snappedDy = (res.snappedY + artboardY) - ((unionTop + unionBottom) * 0.5f)
    val worldGuides = res.guides.map { g ->
        SmartGuideLine(
            isHorizontal = g.isHorizontal,
            coord = g.coord + if (g.isHorizontal) artboardY else artboardX,
            startSpan = g.startSpan + if (g.isHorizontal) artboardX else artboardY,
            endSpan = g.endSpan + if (g.isHorizontal) artboardX else artboardY,
            isCanvasOrCenter = g.isCanvasOrCenter
        )
    }
    return MultiMoveSnapResult(snappedDx, snappedDy, worldGuides, null, null)
}


/**
 * Resolves magnetic corner resize snapping against artboard edges, aligned grid lines,
 * guides, and neighboring objects while permitting resizing outside the artboard.
 * For [isShapeLayer], when both axes snap independently to grid/artboard lines, both
 * dimensions snap cleanly to the grid intersection with zero mismatch.
 */
internal fun LayerTransformMath.snapCornerResizeImpl(
        rawW: Float,
        rawH: Float,
        origAspect: Float,
        isShapeLayer: Boolean,
        isHorizRot: Boolean,
        isVertRot: Boolean,
        anchorCanvasX: Float,
        anchorCanvasY: Float,
        rawCornerCanvasX: Float,
        rawCornerCanvasY: Float,
        artboardX: Float,
        artboardY: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        artboardSnap: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        minW: Float,
        minH: Float
    ): CornerResizeSnapResult {
    if ((!snapEnabled && !artboardSnap) || (!isHorizRot && !isVertRot)) {
        return CornerResizeSnapResult(rawW, rawH, edgeSnapped = false, guides = emptyList())
    }
    val relAnchorX = anchorCanvasX - artboardX
    val relAnchorY = anchorCanvasY - artboardY
    val relCornerX = rawCornerCanvasX - artboardX
    val relCornerY = rawCornerCanvasY - artboardY
    val crossMinX = minOf(relAnchorX, relCornerX)
    val crossMaxX = maxOf(relAnchorX, relCornerX)
    val crossMinY = minOf(relAnchorY, relCornerY)
    val crossMaxY = maxOf(relAnchorY, relCornerY)
    val relOthers = if (snapEnabled) {
        otherBounds.map {
            it.copy(
                left = it.left - artboardX,
                centerX = it.centerX - artboardX,
                right = it.right - artboardX,
                top = it.top - artboardY,
                centerY = it.centerY - artboardY,
                bottom = it.bottom - artboardY
            )
        }
    } else {
        emptyList()
    }
    val effShowGrid = snapEnabled && gridEnabled && showPixelGrid
    val snapX = snapEdgeCoordinate(
        rawCoord = relCornerX,
        draggedCrossStart = crossMinY,
        draggedCrossEnd = crossMaxY,
        isHorizontalAxisCoord = true,
        canvasWidth = artboardWidth,
        canvasHeight = artboardHeight,
        otherBounds = relOthers,
        snapEnabled = true,
        gridEnabled = gridEnabled,
        showGuides = snapEnabled && showGuides,
        guidesNorm = vGuidesNorm,
        showPixelGrid = effShowGrid,
        gridStep = gridStep,
        baseScale = baseScale,
        magneticFieldPx = magneticFieldPx,
        includeArtboardLines = artboardSnap
    )
    val snapY = snapEdgeCoordinate(
        rawCoord = relCornerY,
        draggedCrossStart = crossMinX,
        draggedCrossEnd = crossMaxX,
        isHorizontalAxisCoord = false,
        canvasWidth = artboardWidth,
        canvasHeight = artboardHeight,
        otherBounds = relOthers,
        snapEnabled = true,
        gridEnabled = gridEnabled,
        showGuides = snapEnabled && showGuides,
        guidesNorm = hGuidesNorm,
        showPixelGrid = effShowGrid,
        gridStep = gridStep,
        baseScale = baseScale,
        magneticFieldPx = magneticFieldPx,
        includeArtboardLines = artboardSnap
    )

    val spanAbsX = abs(snapX.snappedCoord - relAnchorX)
    val spanAbsY = abs(snapY.snappedCoord - relAnchorY)

    fun toWorldGuides(list: List<SmartGuideLine>): List<SmartGuideLine> = list.map { g ->
        SmartGuideLine(
            isHorizontal = g.isHorizontal,
            coord = g.coord + if (g.isHorizontal) artboardY else artboardX,
            startSpan = g.startSpan + if (g.isHorizontal) artboardX else artboardY,
            endSpan = g.endSpan + if (g.isHorizontal) artboardX else artboardY,
            isCanvasOrCenter = g.isCanvasOrCenter
        )
    }

    val safeAspect = origAspect.coerceAtLeast(0.0001f)
    val validX = snapX.snapped && (if (isHorizRot) spanAbsX >= minW else spanAbsX >= minH)
    val validY = snapY.snapped && (if (isHorizRot) spanAbsY >= minH else spanAbsY >= minW)

    // When resizing a shape and both grid/artboard axes snap cleanly, align both dimensions
    if (isShapeLayer && validX && validY) {
        val nextW = (if (isHorizRot) spanAbsX else spanAbsY).coerceAtLeast(minW)
        val nextH = (if (isHorizRot) spanAbsY else spanAbsX).coerceAtLeast(minH)
        return CornerResizeSnapResult(
            width = nextW,
            height = nextH,
            edgeSnapped = true,
            guides = toWorldGuides(snapX.guides + snapY.guides)
        )
    }

    val candWFromX = if (isHorizRot) spanAbsX else (spanAbsX * safeAspect)
    val candWFromY = if (isHorizRot) (spanAbsY * safeAspect) else spanAbsY
    val distX = if (validX && candWFromX >= minW) abs(snapX.snappedCoord - relCornerX) else Float.MAX_VALUE
    val distY = if (validY && candWFromY >= minW) abs(snapY.snappedCoord - relCornerY) else Float.MAX_VALUE

    if (distX < Float.MAX_VALUE && distX <= distY) {
        val nw = candWFromX.coerceAtLeast(minW)
        val nh = (nw / safeAspect).coerceAtLeast(minH)
        val resultingCornerRelY = if (isHorizRot) {
            relAnchorY + (if (relCornerY >= relAnchorY) nh else -nh)
        } else {
            relAnchorY + (if (relCornerY >= relAnchorY) nw else -nw)
        }
        val guides = if (validY && abs(resultingCornerRelY - snapY.snappedCoord) <= 1.2f) {
            snapX.guides + snapY.guides
        } else {
            snapX.guides
        }
        return CornerResizeSnapResult(nw, nh, edgeSnapped = true, guides = toWorldGuides(guides))
    }
    if (distY < Float.MAX_VALUE) {
        val nw = candWFromY.coerceAtLeast(minW)
        val nh = (nw / safeAspect).coerceAtLeast(minH)
        val resultingCornerRelX = if (isHorizRot) {
            relAnchorX + (if (relCornerX >= relAnchorX) nw else -nw)
        } else {
            relAnchorX + (if (relCornerX >= relAnchorX) nh else -nh)
        }
        val guides = if (validX && abs(resultingCornerRelX - snapX.snappedCoord) <= 1.2f) {
            snapY.guides + snapX.guides
        } else {
            snapY.guides
        }
        return CornerResizeSnapResult(nw, nh, edgeSnapped = true, guides = toWorldGuides(guides))
    }
    return CornerResizeSnapResult(rawW, rawH, edgeSnapped = false, guides = emptyList())
}

/**
 * Transforms an unrotated layer-local rectangle (localLeft, localTop, localW, localH)
 * by [rotationDeg] around (layerX, layerY) and returns its world axis-aligned bounding box
 * as [worldLeft, worldTop, worldW, worldH].
 */
internal fun LayerTransformMath.computeLocalRectWorldAabbImpl(
        layerX: Float,
        layerY: Float,
        rotationDeg: Float,
        localLeft: Float,
        localTop: Float,
        localW: Float,
        localH: Float
    ): FloatArray {
    val localR = localLeft + localW.coerceAtLeast(1f)
    val localB = localTop + localH.coerceAtLeast(1f)
    val rad = Math.toRadians(rotationDeg.toDouble())
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    val xs = floatArrayOf(localLeft, localR, localR, localLeft)
    val ys = floatArrayOf(localTop, localTop, localB, localB)
    for (i in 0..3) {
        val lx = xs[i]
        val ly = ys[i]
        val wx = layerX + (lx * cosR - ly * sinR)
        val wy = layerY + (lx * sinR + ly * cosR)
        if (wx < minX) minX = wx
        if (wx > maxX) maxX = wx
        if (wy < minY) minY = wy
        if (wy > maxY) maxY = wy
    }
    return floatArrayOf(minX, minY, (maxX - minX).coerceAtLeast(1f), (maxY - minY).coerceAtLeast(1f))
}

/**
 * Unions a list of world AABBs ([left, top, width, height]) into a single [left, top, width, height].
 */
internal fun LayerTransformMath.unionWorldAabbsImpl(aabbs: List<FloatArray>): FloatArray {
    if (aabbs.isEmpty()) return floatArrayOf(0f, 0f, 16f, 16f)
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (b in aabbs) {
        if (b.size < 4) continue
        val l = b[0]
        val t = b[1]
        val r = b[0] + b[2].coerceAtLeast(0f)
        val bot = b[1] + b[3].coerceAtLeast(0f)
        if (l < minX) minX = l
        if (t < minY) minY = t
        if (r > maxX) maxX = r
        if (bot > maxY) maxY = bot
    }
    if (!minX.isFinite() || !minY.isFinite() || !maxX.isFinite() || !maxY.isFinite()) {
        return floatArrayOf(0f, 0f, 16f, 16f)
    }
    return floatArrayOf(minX, minY, (maxX - minX).coerceAtLeast(1f), (maxY - minY).coerceAtLeast(1f))
}
