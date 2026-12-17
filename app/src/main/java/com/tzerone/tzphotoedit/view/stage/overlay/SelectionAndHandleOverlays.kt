package com.tzerone.tzphotoedit.view.stage

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.GradientCropMath
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartGuideLine
import com.tzerone.tzphotoedit.engine.LayerTransformMath.StageHandleHit
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.SnapEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.GradientCropConfig
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MaskOverlayShape
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun StageOverlayRenderer.drawCropOverlayImpl(
        canvas: Canvas,
        cropRect: RectF,
        imgW: Float,
        imgH: Float,
        invScale: Float,
        manualMode: Boolean = false,
        hasManualSelection: Boolean = false
    ) {
    tempPath.reset()
    tempPath.fillType = Path.FillType.EVEN_ODD
    tempPath.addRect(0f, 0f, imgW, imgH, Path.Direction.CW)
    tempPath.addRect(cropRect, Path.Direction.CW)
    canvas.drawPath(tempPath, cropMaskPaint)
    tempPath.fillType = Path.FillType.WINDING

    if (manualMode && hasManualSelection) {
        canvas.drawRect(cropRect, manualCropFillPaint)
    }

    cropBorderShadowPaint.strokeWidth = 3.5f * invScale
    cropBorderPaint.strokeWidth = 2f * invScale
    manualCropBorderPaint.strokeWidth = 2.2f * invScale
    cropGridPaint.strokeWidth = 1f * invScale
    handleBorderPaint.strokeWidth = 1.8f * invScale

    canvas.drawRect(cropRect, cropBorderShadowPaint)
    canvas.drawRect(cropRect, if (manualMode) manualCropBorderPaint else cropBorderPaint)

    val rw = cropRect.width()
    val rh = cropRect.height()
    for (i in 1..2) {
        val gx = cropRect.left + rw * i / 3f
        val gy = cropRect.top + rh * i / 3f
        canvas.drawLine(gx, cropRect.top, gx, cropRect.bottom, cropGridPaint)
        canvas.drawLine(cropRect.left, gy, cropRect.right, gy, cropGridPaint)
    }

    val cx = cropRect.centerX()
    val cy = cropRect.centerY()
    val hr = 11f * invScale
    drawCropHandleCircle(canvas, cropRect.left, cropRect.top, hr)
    drawCropHandleCircle(canvas, cropRect.right, cropRect.top, hr)
    drawCropHandleCircle(canvas, cropRect.left, cropRect.bottom, hr)
    drawCropHandleCircle(canvas, cropRect.right, cropRect.bottom, hr)
    drawCropHandleCircle(canvas, cx, cropRect.top, hr)
    drawCropHandleCircle(canvas, cx, cropRect.bottom, hr)
    drawCropHandleCircle(canvas, cropRect.left, cy, hr)
    drawCropHandleCircle(canvas, cropRect.right, cy, hr)
}

internal fun StageOverlayRenderer.drawCropHandleCircleImpl(canvas: Canvas, hx: Float, hy: Float, hr: Float) {
    canvas.drawCircle(hx, hy, hr, handleFillPaint)
    canvas.drawCircle(hx, hy, hr, handleBorderPaint)
}

internal fun StageOverlayRenderer.drawSelectionOverlayImpl(
        canvas: Canvas,
        layer: CanvasLayer,
        invScale: Float,
        activeHandle: StageHandleHit = StageHandleHit.NONE,
        extraBoxPadPx: Float = 0f,
        snappedAngleDeg: Float? = null
    ) {
    canvas.save()
    canvas.translate(layer.x, layer.y)
    canvas.rotate(layer.rotation)
    val hw = layer.width / 2f + extraBoxPadPx
    val hh = layer.height / 2f + extraBoxPadPx

    // Align bounding box to cropped rectangular shapeMask when active (e.g. Crop to Artboard)
    val activeShapeMask = when (layer) {
        is TextLayer -> layer.shapeMask
        is ShapeLayer -> layer.shapeMask
        is ImageLayer -> layer.shapeMask
        else -> null
    }
    var boxL = -hw
    var boxT = -hh
    var boxR = hw
    var boxB = hh

    val perspPts = when (layer) {
        is TextLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
        is ShapeLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
        is ImageLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
        else -> null
    }
    if (perspPts != null) {
        val lw = layer.width.coerceAtLeast(1f)
        val lh = layer.height.coerceAtLeast(1f)
        var pMinX = Float.MAX_VALUE
        var pMinY = Float.MAX_VALUE
        var pMaxX = -Float.MAX_VALUE
        var pMaxY = -Float.MAX_VALUE
        for (pt in perspPts) {
            val lx = (pt.x - 0.5f) * lw
            val ly = (pt.y - 0.5f) * lh
            if (lx < pMinX) pMinX = lx
            if (ly < pMinY) pMinY = ly
            if (lx > pMaxX) pMaxX = lx
            if (ly > pMaxY) pMaxY = ly
        }
        if (pMaxX > pMinX + 1f && pMaxY > pMinY + 1f) {
            boxL = pMinX
            boxT = pMinY
            boxR = pMaxX
            boxB = pMaxY
        }
    }
    if (activeShapeMask != null &&
        activeShapeMask.enabled &&
        !activeShapeMask.invert &&
        activeShapeMask.shape == MaskOverlayShape.RECTANGLE
    ) {
        val lw = layer.width.coerceAtLeast(1f)
        val lh = layer.height.coerceAtLeast(1f)
        val mCx = (activeShapeMask.centerX - 0.5f) * lw
        val mCy = (activeShapeMask.centerY - 0.5f) * lh
        val mHw = (activeShapeMask.widthRatio * lw * 0.5f).coerceAtLeast(1f)
        val mHh = (activeShapeMask.heightRatio * lh * 0.5f).coerceAtLeast(1f)
        boxL = max(-hw, mCx - mHw)
        boxT = max(-hh, mCy - mHh)
        boxR = min(hw, mCx + mHw)
        boxB = min(hh, mCy + mHh)
        if (boxR <= boxL + 1f || boxB <= boxT + 1f) {
            boxL = -hw; boxT = -hh; boxR = hw; boxB = hh
        }
    }

    // Expand visible bounding box margin when Padding is enabled without resizing the subject
    val activePad = when (layer) {
        is TextLayer -> layer.boxPadding
        is ShapeLayer -> layer.boxPadding
        is ImageLayer -> layer.boxPadding
        else -> null
    }
    val hasVisPad = activePad != null && activePad.hasPadding()
    if (hasVisPad) {
        boxL -= activePad.left.coerceAtLeast(0f)
        boxT -= activePad.top.coerceAtLeast(0f)
        boxR += activePad.right.coerceAtLeast(0f)
        boxB += activePad.bottom.coerceAtLeast(0f)
    }
    val boxCx = (boxL + boxR) * 0.5f
    val boxCy = (boxT + boxB) * 0.5f

    selShadowPaint.strokeWidth = 3.2f * invScale
    selStrokePaint.strokeWidth = 1.8f * invScale
    handleBorderPaint.strokeWidth = 1.8f * invScale
    activeHandleRingPaint.strokeWidth = 2.4f * invScale
    rotArcShadowPaint.strokeWidth = 5.8f * invScale
    rotArcPaint.strokeWidth = 3.4f * invScale
    activeRotArcPaint.strokeWidth = 4.2f * invScale

    canvas.drawRect(boxL, boxT, boxR, boxB, selShadowPaint)
    canvas.drawRect(boxL, boxT, boxR, boxB, selStrokePaint)

    fun drawEdgePill(cx: Float, cy: Float, horizontal: Boolean, active: Boolean) {
        val halfLen = 17f * invScale * if (active) 1.12f else 1f
        val halfThick = 5f * invScale * if (active) 1.12f else 1f
        if (horizontal) {
            tempStageRect.set(cx - halfLen, cy - halfThick, cx + halfLen, cy + halfThick)
        } else {
            tempStageRect.set(cx - halfThick, cy - halfLen, cx + halfThick, cy + halfLen)
        }
        if (active) {
            canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleFillPaint)
            canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleRingPaint)
        } else {
            canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleFillPaint)
            canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleBorderPaint)
        }
    }

    // 4 cardinal edge resize pill handles
    drawEdgePill(boxCx, boxT, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_TOP)
    drawEdgePill(boxCx, boxB, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_BOTTOM)
    drawEdgePill(boxL, boxCy, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_LEFT)
    drawEdgePill(boxR, boxCy, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_RIGHT)

    // Bottom-right circular corner resize handle
    val cornerR = 14f * invScale
    if (activeHandle == StageHandleHit.RESIZE_CORNER) {
        val ar = cornerR * 1.12f
        canvas.drawCircle(boxR, boxB, ar, activeHandleFillPaint)
        canvas.drawCircle(boxR, boxB, ar, activeHandleRingPaint)
    } else {
        canvas.drawCircle(boxR, boxB, cornerR, handleFillPaint)
        canvas.drawCircle(boxR, boxB, cornerR, handleBorderPaint)
    }

    // Bottom-left curved rotation arc
    val arcR = 23f * invScale
    tempArcRect.set(boxL - arcR, boxB - arcR, boxL + arcR, boxB + arcR)
    canvas.drawArc(tempArcRect, 102f, 66f, false, rotArcShadowPaint)
    canvas.drawArc(
        tempArcRect,
        102f,
        66f,
        false,
        if (activeHandle == StageHandleHit.ROTATE) activeRotArcPaint else rotArcPaint
    )

    canvas.restore()

    if (snappedAngleDeg != null) {
        val boxW = (boxR - boxL).coerceAtLeast(1f)
        val boxH = (boxB - boxT).coerceAtLeast(1f)
        val rotRad = Math.toRadians(layer.rotation.toDouble())
        val cosR = cos(rotRad).toFloat()
        val sinR = sin(rotRad).toFloat()
        val visCx = layer.x + boxCx * cosR - boxCy * sinR
        val visCy = layer.y + boxCx * sinR + boxCy * cosR
        val rotHalfH = (abs(boxW) * abs(sinR) + abs(boxH) * abs(cosR)) * 0.5f
        val py = visCy - rotHalfH - 26f * invScale
        drawSnappedAnglePill(canvas, visCx, py, invScale, snappedAngleDeg)
    }
}

internal fun StageOverlayRenderer.drawSnappedAnglePillImpl(
        canvas: Canvas,
        cx: Float,
        py: Float,
        invScale: Float,
        snappedAngleDeg: Float
    ) {
    val rounded = snappedAngleDeg.roundToInt().let { if (it == 0) 0 else it }
    val label = "${rounded}°"
    brushLabelTextPaint.textSize = 12f * invScale
    val tw = brushLabelTextPaint.measureText(label)
    val padH = 10f * invScale
    val padV = 5f * invScale
    val fm = brushLabelTextPaint.fontMetrics
    val th = fm.descent - fm.ascent
    val pillW = tw + padH * 2f
    val pillH = th + padV * 2f
    tempStageRect.set(
        cx - pillW * 0.5f,
        py - pillH * 0.5f,
        cx + pillW * 0.5f,
        py + pillH * 0.5f
    )
    val cr = pillH * 0.5f
    canvas.drawRoundRect(tempStageRect, cr, cr, brushLabelBgPaint)
    activeHandleRingPaint.strokeWidth = 1.4f * invScale
    canvas.drawRoundRect(tempStageRect, cr, cr, activeHandleRingPaint)
    val baseline = py - (fm.ascent + fm.descent) * 0.5f
    canvas.drawText(label, cx, baseline, brushLabelTextPaint)
}

internal fun StageOverlayRenderer.drawPerspectiveOverlayImpl(canvas: Canvas, layer: CanvasLayer, invScale: Float) {
    val pts = when (layer) {
        is TextLayer -> layer.perspectivePoints
        is ShapeLayer -> layer.perspectivePoints
        is ImageLayer -> layer.perspectivePoints
        else -> return
    }
    if (pts.size != 4) return
    canvas.save()
    canvas.translate(layer.x, layer.y)
    canvas.rotate(layer.rotation)
    overlayWirePaint.strokeWidth = 3f * invScale
    handleWarnPaint.strokeWidth = 3.5f * invScale

    for (i in 0..3) {
        tempPerspPts[i * 2] = (pts[i].x - 0.5f) * layer.width
        tempPerspPts[i * 2 + 1] = (pts[i].y - 0.5f) * layer.height
    }
    tempPath.reset()
    tempPath.moveTo(tempPerspPts[0], tempPerspPts[1])
    for (i in 1..3) tempPath.lineTo(tempPerspPts[i * 2], tempPerspPts[i * 2 + 1])
    tempPath.close()
    canvas.drawPath(tempPath, overlayWirePaint)

    val hr = 16f * invScale
    for (i in 0..3) {
        val cx = tempPerspPts[i * 2]
        val cy = tempPerspPts[i * 2 + 1]
        canvas.drawCircle(cx, cy, hr, handleFillPaint)
        canvas.drawCircle(cx, cy, hr, handleWarnPaint)
    }
    canvas.restore()
}

internal fun StageOverlayRenderer.drawMaskOverlayImpl(canvas: Canvas, layer: CanvasLayer, invScale: Float) {
    val pts = when (layer) {
        is TextLayer -> layer.maskPoints
        is ShapeLayer -> layer.maskPoints
        is ImageLayer -> layer.maskPoints
        else -> return
    }
    canvas.save()
    canvas.translate(layer.x, layer.y)
    canvas.rotate(layer.rotation)
    overlayWirePaint.strokeWidth = 3f * invScale
    handleWarnPaint.strokeWidth = 3f * invScale
    if (pts.size >= 2) {
        tempPath.reset()
        tempPath.moveTo((pts[0].x - 0.5f) * layer.width, (pts[0].y - 0.5f) * layer.height)
        for (i in 1 until pts.size) {
            tempPath.lineTo((pts[i].x - 0.5f) * layer.width, (pts[i].y - 0.5f) * layer.height)
        }
        if (pts.size >= 3) tempPath.close()
        canvas.drawPath(tempPath, overlayWirePaint)
    }
    val hr = 14f * invScale
    for (pt in pts) {
        val lx = (pt.x - 0.5f) * layer.width
        val ly = (pt.y - 0.5f) * layer.height
        canvas.drawCircle(lx, ly, hr, handleFillPaint)
        canvas.drawCircle(lx, ly, hr, handleWarnPaint)
    }
    canvas.restore()
}

internal fun StageOverlayRenderer.drawBezierOverlayImpl(
        canvas: Canvas,
        layer: BezierLayer,
        activeVertexIndex: Int,
        bezierActionMode: Int,
        invScale: Float
    ) {
    canvas.save()
    canvas.translate(layer.x, layer.y)
    canvas.rotate(layer.rotation)
    overlayWirePaint.strokeWidth = 2.5f * invScale
    handleWarnPaint.strokeWidth = 3f * invScale
    bezierCtrlStrokePaint.strokeWidth = 2.2f * invScale
    bezierCloseAnchorPaint.strokeWidth = 3.2f * invScale
    val hr = 14f * invScale
    for ((idx, anc) in layer.anchors.withIndex()) {
        val ax = (anc.x - 0.5f) * layer.width
        val ay = (anc.y - 0.5f) * layer.height
        val ix = (anc.ctrlInX - 0.5f) * layer.width
        val iy = (anc.ctrlInY - 0.5f) * layer.height
        val ox = (anc.ctrlOutX - 0.5f) * layer.width
        val oy = (anc.ctrlOutY - 0.5f) * layer.height
        val minCtrlDist = 1.5f * invScale
        val hasIn = kotlin.math.hypot(ix - ax, iy - ay) > minCtrlDist
        val hasOut = kotlin.math.hypot(ox - ax, oy - ay) > minCtrlDist
        if (hasIn) {
            canvas.drawLine(ix, iy, ax, ay, overlayWirePaint)
            canvas.drawCircle(ix, iy, hr * 0.65f, handleFillPaint)
            canvas.drawCircle(ix, iy, hr * 0.65f, bezierCtrlStrokePaint)
        }
        if (hasOut) {
            canvas.drawLine(ax, ay, ox, oy, overlayWirePaint)
            canvas.drawCircle(ox, oy, hr * 0.65f, handleFillPaint)
            canvas.drawCircle(ox, oy, hr * 0.65f, bezierCtrlStrokePaint)
        }
        val isSel = idx == activeVertexIndex
        val isCloseTarget = idx == 0 && !layer.closed && layer.anchors.size >= 3 && bezierActionMode == 0
        val r = if (isSel || isCloseTarget) hr * 1.15f else hr
        canvas.drawCircle(ax, ay, r, handleFillPaint)
        canvas.drawCircle(ax, ay, r, if (isCloseTarget) bezierCloseAnchorPaint else handleWarnPaint)
    }
    canvas.restore()
}

internal fun StageOverlayRenderer.drawShapeNodesOverlayImpl(
        canvas: Canvas,
        layer: ShapeLayer,
        activeSubpathIndex: Int,
        activeVertexIndex: Int,
        invScale: Float
    ) {
    val subpaths = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.extractSubpaths(layer)
    if (subpaths.isEmpty()) return
    val w = layer.width.coerceAtLeast(1f)
    val h = layer.height.coerceAtLeast(1f)
    canvas.save()
    canvas.translate(layer.x, layer.y)
    canvas.rotate(layer.rotation)
    overlayWirePaint.strokeWidth = 2.2f * invScale
    handleWarnPaint.strokeWidth = 2.8f * invScale
    bezierCtrlStrokePaint.strokeWidth = 2.0f * invScale
    activeHandleRingPaint.strokeWidth = 2.4f * invScale

    // Draw vector contour guide
    tempPath.reset()
    for (sp in subpaths) {
        val nodes = sp.nodes
        if (nodes.isEmpty()) continue
        tempPath.moveTo(nodes[0].x * w, nodes[0].y * h)
        for (i in 1 until nodes.size) {
            val prev = nodes[i - 1]
            val cur = nodes[i]
            if (prev.hasOut() || cur.hasIn()) {
                tempPath.cubicTo(
                    prev.ctrlOutX * w, prev.ctrlOutY * h,
                    cur.ctrlInX * w, cur.ctrlInY * h,
                    cur.x * w, cur.y * h
                )
            } else {
                tempPath.lineTo(cur.x * w, cur.y * h)
            }
        }
        if (sp.closed && nodes.size >= 2) {
            val last = nodes.last()
            val first = nodes.first()
            if (last.hasOut() || first.hasIn()) {
                tempPath.cubicTo(
                    last.ctrlOutX * w, last.ctrlOutY * h,
                    first.ctrlInX * w, first.ctrlInY * h,
                    first.x * w, first.y * h
                )
            }
            tempPath.close()
        }
    }
    canvas.drawPath(tempPath, overlayWirePaint)

    val hr = 11f * invScale
    val minCtrlDist = 1.5f * invScale
    for (spIdx in subpaths.indices) {
        val sp = subpaths[spIdx]
        val isActiveSubpath = spIdx == activeSubpathIndex
        for (nIdx in sp.nodes.indices) {
            val anc = sp.nodes[nIdx]
            val ax = anc.x * w
            val ay = anc.y * h
            val isSel = isActiveSubpath && nIdx == activeVertexIndex
            if (isSel || sp.nodes.size <= 32) {
                val ix = anc.ctrlInX * w
                val iy = anc.ctrlInY * h
                val ox = anc.ctrlOutX * w
                val oy = anc.ctrlOutY * h
                if (hypot(ix - ax, iy - ay) > minCtrlDist) {
                    canvas.drawLine(ix, iy, ax, ay, overlayWirePaint)
                    canvas.drawCircle(ix, iy, hr * 0.62f, handleFillPaint)
                    canvas.drawCircle(ix, iy, hr * 0.62f, bezierCtrlStrokePaint)
                }
                if (hypot(ox - ax, oy - ay) > minCtrlDist) {
                    canvas.drawLine(ax, ay, ox, oy, overlayWirePaint)
                    canvas.drawCircle(ox, oy, hr * 0.62f, handleFillPaint)
                    canvas.drawCircle(ox, oy, hr * 0.62f, bezierCtrlStrokePaint)
                }
            }
            val r = if (isSel) hr * 1.25f else hr
            if (isSel) {
                canvas.drawCircle(ax, ay, r, activeHandleFillPaint)
                canvas.drawCircle(ax, ay, r, activeHandleRingPaint)
            } else {
                canvas.drawCircle(ax, ay, r, handleFillPaint)
                canvas.drawCircle(ax, ay, r, handleWarnPaint)
            }
        }
    }
    canvas.restore()
}

internal fun StageOverlayRenderer.drawShapeMaskOverlayImpl(
        canvas: Canvas,
        layer: CanvasLayer,
        invScale: Float,
        showRedPreviewTint: Boolean = true
    ) {
    val cfg = when (layer) {
        is TextLayer -> layer.shapeMask
        is ShapeLayer -> layer.shapeMask
        is ImageLayer -> layer.shapeMask
        else -> return
    }
    val safeW = layer.width.coerceAtLeast(1f)
    val safeH = layer.height.coerceAtLeast(1f)
    val hw = safeW * 0.5f
    val hh = safeH * 0.5f

    val cx = (cfg.centerX - 0.5f) * safeW
    val cy = (cfg.centerY - 0.5f) * safeH
    var mw = (cfg.widthRatio.coerceIn(0.05f, 2f) * safeW).coerceAtLeast(8f)
    var mh = (cfg.heightRatio.coerceIn(0.05f, 2f) * safeH).coerceAtLeast(8f)
    if (cfg.shape == MaskOverlayShape.SQUARE || cfg.shape == MaskOverlayShape.CIRCLE) {
        val side = min(mw, mh)
        mw = side
        mh = side
    }
    val left = cx - mw * 0.5f
    val top = cy - mh * 0.5f
    val right = cx + mw * 0.5f
    val bottom = cy + mh * 0.5f

    canvas.save()
    canvas.translate(layer.x, layer.y)
    canvas.rotate(layer.rotation)

    ShapePathBuilder.buildShapeMaskPath(cfg, safeW, safeH, tempPath)
    if (showRedPreviewTint && cfg.enabled) {
        tempMaskOverlayPath.reset()
        if (cfg.invert) {
            tempMaskOverlayPath.set(tempPath)
        } else {
            val pad = max(safeW, safeH) * 0.02f
            tempMaskOverlayPath.addRect(-hw - pad, -hh - pad, hw + pad, hh + pad, Path.Direction.CW)
            tempMaskOverlayPath.op(tempPath, Path.Op.DIFFERENCE)
        }
        canvas.drawPath(tempMaskOverlayPath, shapeMaskTintPaint)
    }

    // Subtle bounding box for non-rectangular shapes so corners remain intuitive
    shapeMaskGuidePaint.strokeWidth = 1.5f * invScale
    tempDash2[0] = 8f * invScale
    tempDash2[1] = 6f * invScale
    shapeMaskGuidePaint.pathEffect = DashPathEffect(tempDash2, 0f)
    tempBoxRect.set(left, top, right, bottom)
    canvas.drawRect(tempBoxRect, shapeMaskGuidePaint)

    // Crisp red mask contour
    shapeMaskBorderPaint.strokeWidth = 2.8f * invScale
    canvas.drawPath(tempPath, shapeMaskBorderPaint)

    // Center crosshair for drag-to-position feedback
    val cross = 8f * invScale
    canvas.drawLine(cx - cross, cy, cx + cross, cy, shapeMaskBorderPaint)
    canvas.drawLine(cx, cy - cross, cx, cy + cross, shapeMaskBorderPaint)

    // 4 corner resize handles
    val hr = 12f * invScale
    val cornersX = floatArrayOf(left, right, right, left)
    val cornersY = floatArrayOf(top, top, bottom, bottom)
    for (i in 0..3) {
        canvas.drawCircle(cornersX[i], cornersY[i], hr, handleFillPaint)
        canvas.drawCircle(cornersX[i], cornersY[i], hr, shapeMaskBorderPaint)
    }
    canvas.restore()
}

