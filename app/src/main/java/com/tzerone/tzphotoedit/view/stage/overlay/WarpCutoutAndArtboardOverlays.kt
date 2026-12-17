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

internal fun StageOverlayRenderer.expandedWarpBmpToCanvasImpl(layer: ImageLayer, session: WarpEngine.WarpSession, bx: Float, by: Float): Pair<Float, Float> {
    val bw = session.workBmp.width.coerceAtLeast(1).toFloat()
    val bh = session.workBmp.height.coerceAtLeast(1).toFloat()
    val u = bx / bw
    val v = by / bh
    val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * session.paddedCanvasW
    val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * session.paddedCanvasH
    val rad = layer.rotation * PI / 180.0
    val cx = layer.x + (lx * cos(rad) - ly * sin(rad)).toFloat()
    val cy = layer.y + (lx * sin(rad) + ly * cos(rad)).toFloat()
    return cx to cy
}

internal fun StageOverlayRenderer.expandedWarpBmpToCanvasImpl(layer: ImageLayer, session: WarpEngine.WarpSession, p: PointF): Pair<Float, Float> =
    expandedWarpBmpToCanvas(layer, session, p.x, p.y)

internal fun StageOverlayRenderer.drawLayerSelectionOutlineImpl(canvas: Canvas, layer: ImageLayer, invScale: Float) {
    cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
    cutoutLinePaint.strokeWidth = 1.9f * invScale
    cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)

    canvas.save()
    canvas.translate(layer.x, layer.y)
    if (layer.rotation != 0f) canvas.rotate(layer.rotation)
    canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
    tempStageRect.set(-layer.width * 0.5f, -layer.height * 0.5f, layer.width * 0.5f, layer.height * 0.5f)
    canvas.drawRect(tempStageRect, cutoutDarkUnderPaint)
    canvas.drawRect(tempStageRect, cutoutLinePaint)
    canvas.restore()
}

internal fun StageOverlayRenderer.drawWarpOverlayImpl(
        canvas: Canvas,
        layer: ImageLayer,
        warpSession: WarpEngine.WarpSession?,
        warpMode: WarpEngine.WarpMode,
        invScale: Float,
        visible: Boolean = true
    ) {
    val sess = warpSession ?: return
    if (warpMode != WarpEngine.WarpMode.PAPER || sess.gridPts.size != WarpEngine.GRID_N * WarpEngine.GRID_N) {
        if (!visible) return
        val r = sess.imgRectInBmp
        if (r.width() > 1f && r.height() > 1f) {
            val c0 = expandedWarpBmpToCanvas(layer, sess, r.left, r.top)
            val c1 = expandedWarpBmpToCanvas(layer, sess, r.right, r.top)
            val c2 = expandedWarpBmpToCanvas(layer, sess, r.right, r.bottom)
            val c3 = expandedWarpBmpToCanvas(layer, sess, r.left, r.bottom)
            tempPath.reset()
            tempPath.moveTo(c0.first, c0.second)
            tempPath.lineTo(c1.first, c1.second)
            tempPath.lineTo(c2.first, c2.second)
            tempPath.lineTo(c3.first, c3.second)
            tempPath.close()
            cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
            cutoutLinePaint.strokeWidth = 1.9f * invScale
            cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
            canvas.drawPath(tempPath, cutoutDarkUnderPaint)
            canvas.drawPath(tempPath, cutoutLinePaint)
        }
        return
    }

    if (visible) {
        val r = sess.imgRectInBmp
        if (r.width() > 1f && r.height() > 1f) {
            val c0 = expandedWarpBmpToCanvas(layer, sess, r.left, r.top)
            val c1 = expandedWarpBmpToCanvas(layer, sess, r.right, r.top)
            val c2 = expandedWarpBmpToCanvas(layer, sess, r.right, r.bottom)
            val c3 = expandedWarpBmpToCanvas(layer, sess, r.left, r.bottom)
            tempPath.reset()
            tempPath.moveTo(c0.first, c0.second)
            tempPath.lineTo(c1.first, c1.second)
            tempPath.lineTo(c2.first, c2.second)
            tempPath.lineTo(c3.first, c3.second)
            tempPath.close()
            cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
            cutoutLinePaint.strokeWidth = 1.9f * invScale
            cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
            canvas.drawPath(tempPath, cutoutDarkUnderPaint)
            canvas.drawPath(tempPath, cutoutLinePaint)
        }
    }

    // Paper 4x4 mesh grid remains visible even when the outer subject selection outline is hidden
    val pts = sess.gridPts
    warpMeshLinePaint.strokeWidth = 1.8f * invScale
    val n = WarpEngine.GRID_N
    for (r in 0 until n) {
        tempPath.reset()
        for (c in 0 until n) {
            val (cx, cy) = expandedWarpBmpToCanvas(layer, sess, pts[r * n + c])
            if (c == 0) tempPath.moveTo(cx, cy) else tempPath.lineTo(cx, cy)
        }
        canvas.drawPath(tempPath, warpMeshLinePaint)
    }
    for (c in 0 until n) {
        tempPath.reset()
        for (r in 0 until n) {
            val (cx, cy) = expandedWarpBmpToCanvas(layer, sess, pts[r * n + c])
            if (r == 0) tempPath.moveTo(cx, cy) else tempPath.lineTo(cx, cy)
        }
        canvas.drawPath(tempPath, warpMeshLinePaint)
    }
    val hr = 10f * invScale
    for (p in pts) {
        val (cx, cy) = expandedWarpBmpToCanvas(layer, sess, p)
        canvas.drawCircle(cx, cy, hr, handleFillPaint)
        canvas.drawCircle(cx, cy, hr, warpMeshLinePaint)
    }
}

internal fun StageOverlayRenderer.layerBmpToCanvasImpl(layer: ImageLayer, bw: Float, bh: Float, bx: Float, by: Float): Pair<Float, Float> {
    val u = bx / bw.coerceAtLeast(1f)
    val v = by / bh.coerceAtLeast(1f)
    val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
    val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
    val rad = layer.rotation * PI / 180.0
    val cx = layer.x + (lx * cos(rad) - ly * sin(rad)).toFloat()
    val cy = layer.y + (lx * sin(rad) + ly * cos(rad)).toFloat()
    return cx to cy
}

internal fun StageOverlayRenderer.drawCutoutOverlayImpl(
        canvas: Canvas,
        layer: ImageLayer,
        cutoutSession: CutoutEngine.CutoutSession?,
        cutoutMode: CutoutEngine.CutoutMode,
        cutoutPolyPts: List<PointF>,
        cutoutDragStartBmp: PointF?,
        cutoutDragCurBmp: PointF?,
        invScale: Float,
        visible: Boolean = true,
        antsPhase: Float = 0f,
        highContrastAnts: Boolean = true
    ) {
    cutoutDarkUnderPaint.alpha = if (highContrastAnts) 205 else 90
    cutoutLinePaint.alpha = if (highContrastAnts) 255 else 195
    if (visible) {
        drawLayerSelectionOutline(canvas, layer, invScale)
    }
    val sess = cutoutSession ?: return
    if (sess.hasMask && !sess.overlayBmp.isRecycled) {
        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (layer.rotation != 0f) canvas.rotate(layer.rotation)
        canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
        tempStageRect.set(-layer.width * 0.5f, -layer.height * 0.5f, layer.width * 0.5f, layer.height * 0.5f)
        canvas.drawBitmap(sess.overlayBmp, null, tempStageRect, null)
        canvas.restore()
    }

    val bw = sess.w.toFloat().coerceAtLeast(1f)
    val bh = sess.h.toFloat().coerceAtLeast(1f)
    cutoutDarkUnderPaint.strokeWidth = (if (highContrastAnts) 2.8f else 1.8f) * invScale
    cutoutLinePaint.strokeWidth = 2f * invScale
    cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, antsPhase)

    if (cutoutPolyPts.isNotEmpty()) {
        tempPath.reset()
        cutoutPolyPts.forEachIndexed { idx, pt ->
            val (cx, cy) = layerBmpToCanvas(layer, bw, bh, pt.x, pt.y)
            if (idx == 0) tempPath.moveTo(cx, cy) else tempPath.lineTo(cx, cy)
        }
        canvas.drawPath(tempPath, cutoutDarkUnderPaint)
        canvas.drawPath(tempPath, cutoutLinePaint)
        if (cutoutMode == CutoutEngine.CutoutMode.POLYGON) {
            val p0 = layerBmpToCanvas(layer, bw, bh, cutoutPolyPts[0].x, cutoutPolyPts[0].y)
            canvas.drawCircle(p0.first, p0.second, 9f * invScale, handleFillPaint)
            canvas.drawCircle(p0.first, p0.second, 9f * invScale, cutoutLinePaint)
            for (i in 1 until cutoutPolyPts.size) {
                val pi = layerBmpToCanvas(layer, bw, bh, cutoutPolyPts[i].x, cutoutPolyPts[i].y)
                canvas.drawCircle(pi.first, pi.second, 5f * invScale, handleFillPaint)
            }
        }
    }

    if (cutoutDragStartBmp != null && cutoutDragCurBmp != null) {
        val minX = min(cutoutDragStartBmp.x, cutoutDragCurBmp.x)
        val minY = min(cutoutDragStartBmp.y, cutoutDragCurBmp.y)
        val maxX = max(cutoutDragStartBmp.x, cutoutDragCurBmp.x)
        val maxY = max(cutoutDragStartBmp.y, cutoutDragCurBmp.y)
        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (layer.rotation != 0f) canvas.rotate(layer.rotation)
        canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
        tempBoxRect.set(
            (minX / bw - 0.5f) * layer.width,
            (minY / bh - 0.5f) * layer.height,
            (maxX / bw - 0.5f) * layer.width,
            (maxY / bh - 0.5f) * layer.height
        )
        if (cutoutMode == CutoutEngine.CutoutMode.RECT) {
            canvas.drawRect(tempBoxRect, cutoutFillPaint)
            canvas.drawRect(tempBoxRect, cutoutDarkUnderPaint)
            canvas.drawRect(tempBoxRect, cutoutLinePaint)
        } else if (cutoutMode == CutoutEngine.CutoutMode.ELLIPSE) {
            canvas.drawOval(tempBoxRect, cutoutFillPaint)
            canvas.drawOval(tempBoxRect, cutoutDarkUnderPaint)
            canvas.drawOval(tempBoxRect, cutoutLinePaint)
        }
        canvas.restore()
    }
}

internal fun StageOverlayRenderer.drawRetouchOverlayImpl(
        canvas: Canvas,
        layer: ImageLayer,
        dirtyBmpRect: RectF?,
        bmpW: Int,
        bmpH: Int,
        visible: Boolean,
        invScale: Float
    ) {
    val bw = bmpW.coerceAtLeast(1).toFloat()
    val bh = bmpH.coerceAtLeast(1).toFloat()
    cutoutDarkUnderPaint.strokeWidth = 2.6f * invScale
    cutoutLinePaint.strokeWidth = 1.9f * invScale
    cutoutLinePaint.pathEffect = getCachedCutoutDash(invScale, 0f)

    canvas.save()
    canvas.translate(layer.x, layer.y)
    if (layer.rotation != 0f) canvas.rotate(layer.rotation)
    canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)

    if (visible) {
        tempStageRect.set(-layer.width * 0.5f, -layer.height * 0.5f, layer.width * 0.5f, layer.height * 0.5f)
        canvas.drawRect(tempStageRect, cutoutDarkUnderPaint)
        canvas.drawRect(tempStageRect, cutoutLinePaint)
    }

    // Selection box over retouched strokes intentionally omitted for clean in-place retouching
    canvas.restore()
}

internal fun StageOverlayRenderer.drawMultiSelectionOverlayImpl(
        canvas: Canvas,
        layers: List<CanvasLayer>,
        selectedIds: Set<String>,
        invScale: Float,
        previewRotationDeg: Float = 0f,
        previewCenterX: Float = Float.NaN,
        previewCenterY: Float = Float.NaN,
        previewWidth: Float = 0f,
        previewHeight: Float = 0f,
        activeHandle: StageHandleHit = StageHandleHit.NONE,
        effectivelyHiddenIds: Set<String> = emptySet(),
        snappedAngleDeg: Float? = null
) {
    if (selectedIds.size < 2) return
    tempMultiSelectedLayers.clear()
    for (layer in layers) {
        if (layer.id in selectedIds && !layer.hidden && layer.id !in effectivelyHiddenIds) {
            tempMultiSelectedLayers.add(layer)
        }
    }
    if (tempMultiSelectedLayers.isEmpty()) return

    selShadowPaint.strokeWidth = 2.8f * invScale
    selStrokePaint.strokeWidth = 1.6f * invScale
    for (layer in tempMultiSelectedLayers) {
        val vb = com.tzerone.tzphotoedit.engine.LayerTransformMath.computeLayerLocalVisualBounds(layer)
        canvas.save()
        canvas.translate(layer.x, layer.y)
        canvas.rotate(layer.rotation)
        canvas.drawRect(vb.left, vb.top, vb.right, vb.bottom, selShadowPaint)
        canvas.drawRect(vb.left, vb.top, vb.right, vb.bottom, selStrokePaint)
        canvas.restore()
    }

    val pad = 0f
    val boxCx: Float
    val boxCy: Float
    val boxHw: Float
    val boxHh: Float
    val rotDeg: Float
    if (previewWidth > 0f && previewHeight > 0f && !previewCenterX.isNaN() && !previewCenterY.isNaN()) {
        boxCx = previewCenterX
        boxCy = previewCenterY
        boxHw = previewWidth * 0.5f + pad
        boxHh = previewHeight * 0.5f + pad
        rotDeg = previewRotationDeg
    } else {
        val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(tempMultiSelectedLayers) ?: return
        boxCx = union.centerX
        boxCy = union.centerY
        boxHw = union.width * 0.5f + pad
        boxHh = union.height * 0.5f + pad
        rotDeg = 0f
    }

    canvas.save()
    canvas.translate(boxCx, boxCy)
    if (rotDeg != 0f) canvas.rotate(rotDeg)

    selShadowPaint.strokeWidth = 3.2f * invScale
    selStrokePaint.strokeWidth = 1.8f * invScale
    handleBorderPaint.strokeWidth = 1.8f * invScale
    activeHandleRingPaint.strokeWidth = 2.4f * invScale
    rotArcShadowPaint.strokeWidth = 5.8f * invScale
    rotArcPaint.strokeWidth = 3.4f * invScale
    activeRotArcPaint.strokeWidth = 4.2f * invScale

    tempBoxRect.set(-boxHw, -boxHh, boxHw, boxHh)
    canvas.drawRect(tempBoxRect, selShadowPaint)
    canvas.drawRect(tempBoxRect, selStrokePaint)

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

    // 4 cardinal edge resize pill handles matching single-select
    drawEdgePill(0f, -boxHh, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_TOP)
    drawEdgePill(0f, boxHh, horizontal = true, active = activeHandle == StageHandleHit.RESIZE_BOTTOM)
    drawEdgePill(-boxHw, 0f, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_LEFT)
    drawEdgePill(boxHw, 0f, horizontal = false, active = activeHandle == StageHandleHit.RESIZE_RIGHT)

    // Bottom-right circular corner resize handle matching single-select
    val cornerR = 14f * invScale
    if (activeHandle == StageHandleHit.RESIZE_CORNER) {
        val ar = cornerR * 1.12f
        canvas.drawCircle(boxHw, boxHh, ar, activeHandleFillPaint)
        canvas.drawCircle(boxHw, boxHh, ar, activeHandleRingPaint)
    } else {
        canvas.drawCircle(boxHw, boxHh, cornerR, handleFillPaint)
        canvas.drawCircle(boxHw, boxHh, cornerR, handleBorderPaint)
    }

    // Bottom-left curved rotation arc matching single-select
    val arcR = 23f * invScale
    tempArcRect.set(-boxHw - arcR, boxHh - arcR, -boxHw + arcR, boxHh + arcR)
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
        val ext = kotlin.math.max(boxHw, boxHh)
        val py = boxCy - ext - 26f * invScale
        drawSnappedAnglePill(canvas, boxCx, py, invScale, snappedAngleDeg)
    }
}

internal fun StageOverlayRenderer.drawMarqueeOverlayImpl(canvas: Canvas, rect: RectF, invScale: Float) {
    val left = min(rect.left, rect.right)
    val top = min(rect.top, rect.bottom)
    val right = max(rect.left, rect.right)
    val bottom = max(rect.top, rect.bottom)
    tempBoxRect.set(left, top, right, bottom)
    canvas.drawRect(tempBoxRect, marqueeFillPaint)
    selShadowPaint.strokeWidth = 2.6f * invScale
    marqueeStrokePaint.strokeWidth = 1.8f * invScale
    marqueeStrokePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
    canvas.drawRect(tempBoxRect, selShadowPaint)
    canvas.drawRect(tempBoxRect, marqueeStrokePaint)
    marqueeStrokePaint.pathEffect = null
}

internal fun StageOverlayRenderer.drawShapeBuilderOverlayImpl(
        canvas: Canvas,
        session: VectorBooleanEngine.ShapeBuilderSession,
        invScale: Float
    ) {
    val isSubtract = session.mode == ShapeBuilderMode.SUBTRACT
    val isCut = session.mode == ShapeBuilderMode.CUT
    val accent = when {
        isSubtract -> Color.parseColor("#EF4444")
        isCut -> Color.parseColor("#0D9488")
        else -> Color.parseColor("#4B5563")
    }
    for (cell in session.cells) {
        if (cell.deleted) continue
        val isHi = cell.id in session.highlightedCellIds
        if (isHi) {
            val baseFillA = Color.alpha(cell.previewColor).coerceAtLeast(180)
            sbCellFillPaint.color = Color.argb(baseFillA, Color.red(cell.previewColor), Color.green(cell.previewColor), Color.blue(cell.previewColor))
            canvas.drawPath(cell.path, sbCellFillPaint)
            sbCellFillPaint.color = Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent))
            sbCellStrokePaint.color = accent
            sbCellStrokePaint.strokeWidth = 2.8f * invScale
            sbCellStrokePaint.pathEffect = null
        } else {
            val fillA = Color.alpha(cell.previewColor).coerceAtLeast(225)
            sbCellFillPaint.color = Color.argb(fillA, Color.red(cell.previewColor), Color.green(cell.previewColor), Color.blue(cell.previewColor))
            sbCellStrokePaint.color = if (isCut) Color.argb(225, 13, 148, 136) else Color.argb(225, 226, 232, 240)
            sbCellStrokePaint.strokeWidth = 1.6f * invScale
            sbCellStrokePaint.pathEffect = getCachedCutoutDash(invScale, 0f)
        }
        canvas.drawPath(cell.path, sbCellFillPaint)
        selShadowPaint.strokeWidth = 2.2f * invScale
        canvas.drawPath(cell.path, selShadowPaint)
        canvas.drawPath(cell.path, sbCellStrokePaint)
    }
    sbCellStrokePaint.pathEffect = null

    val trail = session.dragTrailPoints
    if (trail.size >= 2) {
        tempPath.reset()
        tempPath.moveTo(trail[0].first, trail[0].second)
        for (i in 1 until trail.size) {
            tempPath.lineTo(trail[i].first, trail[i].second)
        }
        sbTrailPaint.color = Color.argb(185, 255, 255, 255)
        sbTrailPaint.strokeWidth = (if (isCut) 6f else 7f) * invScale
        canvas.drawPath(tempPath, sbTrailPaint)
        sbTrailPaint.color = accent
        sbTrailPaint.strokeWidth = (if (isCut) 3.4f else 4f) * invScale
        sbTrailPaint.pathEffect = if (isCut) getCachedCutoutDash(invScale, 0f) else null
        canvas.drawPath(tempPath, sbTrailPaint)
        sbTrailPaint.pathEffect = null
        if (isCut) {
            val endR = 5.5f * invScale
            canvas.drawCircle(trail.first().first, trail.first().second, endR, handleFillPaint)
            canvas.drawCircle(trail.last().first, trail.last().second, endR, handleFillPaint)
        }
    }
}

