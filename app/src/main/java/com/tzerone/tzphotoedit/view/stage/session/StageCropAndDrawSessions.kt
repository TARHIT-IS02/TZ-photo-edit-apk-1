package com.tzerone.tzphotoedit.view

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.CropBounds
import com.tzerone.tzphotoedit.engine.CropHandle
import com.tzerone.tzphotoedit.engine.CropZoomMath
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.render.PerfTrace
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.SnapEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.view.stage.StageOverlayRenderer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import com.tzerone.tzphotoedit.view.CanvasStageView.CropTarget
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode

internal fun CanvasStageView.getImageCropOriginFrameImpl(sel: ImageLayer): FloatArray {
    val origUri = sel.cropOriginalUri?.takeIf { it.isNotBlank() }
    if (origUri == null) {
        return floatArrayOf(sel.x, sel.y, sel.width.coerceAtLeast(0.5f), sel.height.coerceAtLeast(0.5f))
    }
    val spanW = (sel.cropRight - sel.cropLeft).coerceAtLeast(0.01f)
    val spanH = (sel.cropBottom - sel.cropTop).coerceAtLeast(0.01f)
    val fullW = (sel.width / spanW).coerceAtLeast(0.5f)
    val fullH = (sel.height / spanH).coerceAtLeast(0.5f)
    val ccx = ((sel.cropLeft + sel.cropRight) * 0.5f - 0.5f) * fullW
    val ccy = ((sel.cropTop + sel.cropBottom) * 0.5f - 0.5f) * fullH
    val rad = sel.rotation * PI / 180.0
    val dxRot = (ccx * cos(rad) - ccy * sin(rad)).toFloat()
    val dyRot = (ccx * sin(rad) + ccy * cos(rad)).toFloat()
    return floatArrayOf(sel.x - dxRot, sel.y - dyRot, fullW, fullH)
}

internal fun CanvasStageView.getCanvasCropOriginMetricsImpl(ab: ArtboardState): FloatArray {
    val bg = ab.background
    if (bg.type == BackgroundType.IMAGE && !bg.cropOriginalUri.isNullOrBlank()) {
        val spanW = (bg.cropRight - bg.cropLeft).coerceAtLeast(0.01f)
        val spanH = (bg.cropBottom - bg.cropTop).coerceAtLeast(0.01f)
        val fullW = (ab.width.toFloat() / spanW).coerceAtLeast(1f)
        val fullH = (ab.height.toFloat() / spanH).coerceAtLeast(1f)
        return floatArrayOf(bg.cropLeft * fullW, bg.cropTop * fullH, fullW, fullH)
    }
    return floatArrayOf(0f, 0f, ab.width.toFloat().coerceAtLeast(1f), ab.height.toFloat().coerceAtLeast(1f))
}

internal fun CanvasStageView.getCropImageDimensionsImpl(): Pair<Float, Float> {
    return if (cropTarget == CropTarget.IMAGE_LAYER) {
        val sel = project.layers.firstOrNull { it.id == selectedLayerId } as? ImageLayer
        if (sel != null) {
            val frame = getImageCropOriginFrame(sel)
            frame[2] to frame[3]
        } else {
            val ab = project.activeArtboard()
            ab.width.toFloat().coerceAtLeast(1f) to ab.height.toFloat().coerceAtLeast(1f)
        }
    } else {
        val ab = project.activeArtboard()
        val m = getCanvasCropOriginMetrics(ab)
        m[2] to m[3]
    }
}

internal fun CanvasStageView.initCropImpl(target: CropTarget) {
    cropTarget = target
    val (imgW, imgH) = getCropImageDimensions()
    cropAspectRatio = null
    cropManualMode = true
    cropDraggingNewRect = false
    activeCropHandle = CropHandle.NONE
    if (target == CropTarget.IMAGE_LAYER) {
        val sel = project.layers.firstOrNull { it.id == selectedLayerId } as? ImageLayer
        if (sel != null && !sel.cropOriginalUri.isNullOrBlank()) {
            cropRect = RectF(sel.cropLeft * imgW, sel.cropTop * imgH, sel.cropRight * imgW, sel.cropBottom * imgH)
            straightenAngle = sel.cropStraightenAngle
            hasManualCropSelection = sel.cropLeft > 0.002f || sel.cropTop > 0.002f || sel.cropRight < 0.998f || sel.cropBottom < 0.998f
        } else {
            cropRect = RectF(0f, 0f, imgW, imgH)
            straightenAngle = 0f
            hasManualCropSelection = false
        }
    } else {
        val ab = project.activeArtboard()
        val bg = ab.background
        if (bg.type == BackgroundType.IMAGE && !bg.cropOriginalUri.isNullOrBlank()) {
            cropRect = RectF(bg.cropLeft * imgW, bg.cropTop * imgH, bg.cropRight * imgW, bg.cropBottom * imgH)
            straightenAngle = bg.cropStraightenAngle
            hasManualCropSelection = bg.cropLeft > 0.002f || bg.cropTop > 0.002f || bg.cropRight < 0.998f || bg.cropBottom < 0.998f
        } else {
            cropRect = RectF(0f, 0f, imgW, imgH)
            straightenAngle = 0f
            hasManualCropSelection = false
        }
    }
    toolMode = StageToolMode.CROP
    invalidate()
}

internal fun CanvasStageView.enableManualCropModeImpl() {
    val (imgW, imgH) = getCropImageDimensions()
    cropManualMode = true
    cropAspectRatio = null
    hasManualCropSelection = false
    cropDraggingNewRect = false
    cropRect = RectF(0f, 0f, imgW, imgH)
    activeCropHandle = CropHandle.NONE
    invalidate()
}

internal fun CanvasStageView.setCropAspectRatioImpl(ratio: Float?) {
    cropManualMode = false
    hasManualCropSelection = false
    cropDraggingNewRect = false
    cropAspectRatio = ratio
    val (imgW, imgH) = getCropImageDimensions()
    val fitted = CropZoomMath.aspectRatioRect(imgW, imgH, ratio)
    cropRect.set(fitted.left, fitted.top, fitted.right, fitted.bottom)
    invalidate()
}

internal fun CanvasStageView.setStraightenAngleImpl(deg: Float) {
    straightenAngle = deg.coerceIn(-45f, 45f)
    invalidate()
}

internal fun CanvasStageView.resetCropImpl() {
    val (imgW, imgH) = getCropImageDimensions()
    cropRect = RectF(0f, 0f, imgW, imgH)
    cropAspectRatio = null
    cropManualMode = true
    hasManualCropSelection = false
    cropDraggingNewRect = false
    straightenAngle = 0f
    activeCropHandle = CropHandle.NONE
    invalidate()
}

internal fun CanvasStageView.clearCropStateImpl() {
    cropAspectRatio = null
    hasManualCropSelection = false
    cropDraggingNewRect = false
    straightenAngle = 0f
    activeCropHandle = CropHandle.NONE
    if (toolMode == StageToolMode.CROP) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()
}

internal fun CanvasStageView.ensureLiveDrawBitmapImpl(ptX: Float = Float.NaN, ptY: Float = Float.NaN): Bitmap? {
    val ws = project.workspaceBounds()
    val basePad = max(ws.width, ws.height).coerceAtLeast(400f) * 0.75f
    val cur = liveDrawBitmap
    val hasPt = !ptX.isNaN() && !ptY.isNaN()
    val ptPad = (brushConfig.width * 1.5f).coerceAtLeast(64f)
    if (cur != null && !cur.isRecycled && liveDrawWorldW > 1f && liveDrawWorldH > 1f) {
        val coversPt = !hasPt || (
            ptX - ptPad >= liveDrawOriginX &&
            ptX + ptPad <= liveDrawOriginX + liveDrawWorldW &&
            ptY - ptPad >= liveDrawOriginY &&
            ptY + ptPad <= liveDrawOriginY + liveDrawWorldH
        )
        if (coversPt) {
            return cur
        }
    }

    var minX = ws.left - basePad
    var minY = ws.top - basePad
    var maxX = ws.right + basePad
    var maxY = ws.bottom + basePad
    if (cur != null && !cur.isRecycled && liveDrawWorldW > 1f && liveDrawWorldH > 1f) {
        minX = min(minX, liveDrawOriginX)
        minY = min(minY, liveDrawOriginY)
        maxX = max(maxX, liveDrawOriginX + liveDrawWorldW)
        maxY = max(maxY, liveDrawOriginY + liveDrawWorldH)
    }
    for (st in pendingStrokes) {
        val r = (st.width * 1.5f).coerceAtLeast(32f)
        for (pt in st.points) {
            if (pt.x - r < minX) minX = pt.x - r - basePad * 0.25f
            if (pt.y - r < minY) minY = pt.y - r - basePad * 0.25f
            if (pt.x + r > maxX) maxX = pt.x + r + basePad * 0.25f
            if (pt.y + r > maxY) maxY = pt.y + r + basePad * 0.25f
        }
    }
    if (hasPt) {
        if (ptX - ptPad < minX) minX = ptX - ptPad - basePad * 0.35f
        if (ptY - ptPad < minY) minY = ptY - ptPad - basePad * 0.35f
        if (ptX + ptPad > maxX) maxX = ptX + ptPad + basePad * 0.35f
        if (ptY + ptPad > maxY) maxY = ptY + ptPad + basePad * 0.35f
    }

    val ww = (maxX - minX).coerceAtLeast(1f)
    val wh = (maxY - minY).coerceAtLeast(1f)
    val s = min(1f, 2400f / max(ww, wh))
    var bw = (ww * s).roundToInt().coerceIn(64, 2400)
    var bh = (wh * s).roundToInt().coerceIn(64, 2400)
    val originChanged = liveDrawOriginX != minX || liveDrawOriginY != minY ||
        liveDrawWorldW != ww || liveDrawWorldH != wh
    if (cur != null && !cur.isRecycled && cur.width == bw && cur.height == bh && !originChanged) {
        liveDrawScale = bw.toFloat() / ww
        return cur
    }

    val oldBmp = cur?.takeIf { !it.isRecycled }
    val oldOriginX = liveDrawOriginX
    val oldOriginY = liveDrawOriginY
    val oldWorldW = liveDrawWorldW
    val oldWorldH = liveDrawWorldH

    liveDrawOriginX = minX
    liveDrawOriginY = minY
    liveDrawWorldW = ww
    liveDrawWorldH = wh
    liveDrawBitmap = null

    for (attempt in 0..2) {
        try {
            liveDrawScale = bw.toFloat() / ww
            val created = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            liveDrawBitmap = created
            if (oldBmp != null && oldWorldW > 1f && oldWorldH > 1f) {
                val c = Canvas(created)
                c.scale(liveDrawScale, liveDrawScale)
                c.translate(-liveDrawOriginX, -liveDrawOriginY)
                tempStageRect.set(oldOriginX, oldOriginY, oldOriginX + oldWorldW, oldOriginY + oldWorldH)
                c.drawBitmap(oldBmp, null, tempStageRect, null)
            } else if (pendingStrokes.isNotEmpty()) {
                val c = Canvas(created)
                c.scale(liveDrawScale, liveDrawScale)
                c.translate(-liveDrawOriginX, -liveDrawOriginY)
                for (st in pendingStrokes) {
                    PixelLabRenderer.drawStroke(c, st, 1f)
                }
            }
            oldBmp?.recycle()
            return created
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
            bw = (bw / 2).coerceAtLeast(64)
            bh = (bh / 2).coerceAtLeast(64)
        }
    }
    oldBmp?.recycle()
    return null
}

internal fun CanvasStageView.rebuildLiveDrawBitmapImpl() {
    val bmp = ensureLiveDrawBitmap() ?: return
    if (bmp.isRecycled) return
    val c = Canvas(bmp)
    c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    c.save()
    c.scale(liveDrawScale, liveDrawScale)
    c.translate(-liveDrawOriginX, -liveDrawOriginY)
    for (st in pendingStrokes) {
        PixelLabRenderer.drawStroke(c, st, 1f)
    }
    c.restore()
}

internal fun CanvasStageView.undoPendingStrokeImpl() {
    if (pendingStrokes.isNotEmpty()) {
        pendingStrokes.removeAt(pendingStrokes.lastIndex)
        rebuildLiveDrawBitmap()
        onDrawStrokeCountChanged?.invoke(pendingStrokes.size)
        invalidate()
    }
}

internal fun CanvasStageView.clearPendingDrawingImpl() {
    pendingStrokes.clear()
    activeDrawPoints.clear()
    drawLastPt = null
    brushIndicatorPt = null
    liveDrawBitmap?.recycle()
    liveDrawBitmap = null
    onDrawStrokeCountChanged?.invoke(0)
    invalidate()
}

internal fun CanvasStageView.finishDrawingLayerImpl(): DrawingLayer? {
    if (pendingStrokes.isEmpty()) {
        clearPendingDrawing()
        return null
    }
    val b = LayerTransformMath.computeTightStrokeBounds(pendingStrokes, minBoxSize = 24f)
    val left = b[0]
    val top = b[1]
    val tightW = b[2]
    val tightH = b[3]
    val normalizedStrokes = pendingStrokes.map { st ->
        st.copy(points = st.points.map { pt -> DrawPoint(pt.x - left, pt.y - top) })
    }
    val layer = DrawingLayer(
        id = "draw_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name = "Drawing",
        x = left + tightW * 0.5f,
        y = top + tightH * 0.5f,
        width = tightW,
        height = tightH,
        sourceWidth = tightW,
        sourceHeight = tightH,
        strokes = normalizedStrokes
    )
    pendingStrokes.clear()
    activeDrawPoints.clear()
    drawLastPt = null
    brushIndicatorPt = null
    liveDrawBitmap?.recycle()
    liveDrawBitmap = null
    onDrawStrokeCountChanged?.invoke(0)
    invalidate()
    return layer
}

