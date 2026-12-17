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
import com.tzerone.tzphotoedit.view.CanvasStageView.DragMode
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode

internal fun CanvasStageView.cancelSingleFingerInteractionsImpl(preserveInteractiveDrag: Boolean = false) {
    cancelPendingContextMenu()
    if (dragSnapshotSent) {
        if (!preserveInteractiveDrag) RenderCacheManager.setInteractiveDrag(false)
        onTransformEnd?.invoke()
    }
    if (shadowDragging) {
        shadowDragging = false
        if (!preserveInteractiveDrag) RenderCacheManager.setInteractiveDrag(false)
    }
    reconcilePanAfterArtboardDrag()
    dragMode = DragMode.NONE
    pendingMultiTapSingleId = null
    activeArtboardContainedIds = null
    marqueeRect = null
    multiMoveOrigins = emptyMap()
    multiTransformOrigins = emptyList()
    multiGroupActiveW = 0f
    multiGroupActiveH = 0f
    multiGroupPreviewRot = 0f
    multiRotateSnappedDeg = null
    singleRotateSnappedDeg = null
    lastRotateSnapDeg = null
    multiOriginRotations = emptyList()
    multiScaleEdgeMode = 0
    activeArtboardDragId = null
    activeArtboardCorner = null
    shapeBuilderSession?.highlightedCellIds?.clear()
    shapeBuilderSession?.dragTrailPoints?.clear()
    activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
    emptyTapPending = false
    dragSnapshotSent = false
    dragSlopPassed = false
    activeSmartGuides = emptyList()
    activeSmartSpacingGuides = emptyList()
    sizeSnapMatchedW = false
    sizeSnapMatchedH = false
    sizeSnapRefWBounds = null
    sizeSnapRefHBounds = null
    activeCropHandle = CropHandle.NONE
    cropDraggingNewRect = false
    pendingTitleArtboardId = null
    activePerspectiveIndex = -1
    activeVertexIndex = -1
    warpActiveVertex = -1
    warpLastBmpPt = null
    brushIndicatorPt = null
    brushPinLabel = null
    val hadActiveDraw = activeDrawPoints.isNotEmpty() || drawLastPt != null
    activeDrawPoints.clear()
    drawLastPt = null
    if (hadActiveDraw) {
        onDrawingActiveChanged?.invoke(false)
        if (pendingStrokes.isEmpty()) {
            liveDrawBitmap?.takeIf { !it.isRecycled }?.eraseColor(Color.TRANSPARENT)
        } else {
            rebuildLiveDrawBitmap()
        }
        invalidate()
    }
    activeEraserPoints.clear()
    eraserStrokeAdded = false
    eyedropperDragging = false
    cutoutPendingTap = false
    cutoutBrushMoved = false
    cutoutDragStartBmp = null
    cutoutDragCurBmp = null
    cutoutLastBrushBmp = null
    colorRangeLoupeActive = false
    if (toolMode == StageToolMode.CUTOUT && cutoutMode != CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.isNotEmpty()) {
        cutoutPolyPts.clear()
        onPolygonPointsChanged?.invoke(0)
    }
    retouchMoved = false
    retouchLastBmpPt = null
    onActiveSnapGuidesChanged?.invoke(null, null)
    onDrawingActiveChanged?.invoke(false)
    invalidate()
}

internal fun CanvasStageView.syncActivePointers(event: MotionEvent) {
    val count = event.pointerCount
    for (i in 0 until count) {
        val pid = event.getPointerId(i)
        activePointers[pid] = event.getX(i) to event.getY(i)
    }
    val iter = activePointers.keys.iterator()
    while (iter.hasNext()) {
        val pid = iter.next()
        var stillPresent = false
        for (i in 0 until count) {
            if (event.getPointerId(i) == pid) {
                stillPresent = true
                break
            }
        }
        if (!stillPresent) iter.remove()
    }
}

internal fun CanvasStageView.firstTwoPointerEntries(): Pair<Map.Entry<Int, Pair<Float, Float>>, Map.Entry<Int, Pair<Float, Float>>>? {
    val iter = activePointers.entries.iterator()
    if (!iter.hasNext()) return null
    val a = iter.next()
    if (!iter.hasNext()) return null
    val b = iter.next()
    return a to b
}

internal fun CanvasStageView.beginTwoFingerGesture(): Boolean {
    val entries = firstTwoPointerEntries() ?: return false
    val pidA = entries.first.key
    val ptA = entries.first.value
    val pidB = entries.second.key
    val ptB = entries.second.value
    gesturePid0 = pidA
    gesturePid1 = pidB
    gestureInitialDist = max(1f, hypot(ptA.first - ptB.first, ptA.second - ptB.second))
    gestureInitialZoom = zoom
    gestureInitialPanX = panX
    gestureInitialPanY = panY
    val midX = (ptA.first + ptB.first) * 0.5f
    val midY = (ptA.second + ptB.second) * 0.5f
    gestureStartMidX = midX
    gestureStartMidY = midY
    gesturePrevDist = gestureInitialDist
    gesturePrevMidX = midX
    gesturePrevMidY = midY
    val ws = project.workspaceBounds()
    val (ux, uy) = CropZoomMath.viewToImage(
        midX, midY,
        width.toFloat().coerceAtLeast(1f),
        height.toFloat().coerceAtLeast(1f),
        ws.width.coerceAtLeast(1f),
        ws.height.coerceAtLeast(1f),
        zoom, panX, panY
    )
    gestureAnchorImgX = ux
    gestureAnchorImgY = uy
    gestureActive = true
    gestureWaitingAllUp = false
    RenderCacheManager.setViewportZooming(true)
    return true
}

internal fun CanvasStageView.onTouchEventImpl(event: MotionEvent): Boolean {
    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
        requestUnbufferedDispatch(event)
        activePointers.clear()
        activePointers[event.getPointerId(0)] = event.x to event.y
        gestureActive = false
        gestureWaitingAllUp = false
        emptyTapPending = false
        doubleTapConsumedGesture = false
        gesturePid0 = -1
        gesturePid1 = -1
    }
    if (event.actionMasked == MotionEvent.ACTION_UP) {
        performClick()
    }
    gestureDetector.onTouchEvent(event)
    if (doubleTapConsumedGesture) {
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            activePointers.clear()
            gestureActive = false
            gestureWaitingAllUp = false
            doubleTapConsumedGesture = false
        }
        return true
    }

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> Unit
        MotionEvent.ACTION_POINTER_DOWN -> {
            syncActivePointers(event)
            if (activePointers.size >= 2 && !gestureActive) {
                cancelSingleFingerInteractions(preserveInteractiveDrag = true)
                beginTwoFingerGesture()
            }
            return true
        }
        MotionEvent.ACTION_MOVE -> {
            syncActivePointers(event)
            if (!gestureActive && activePointers.size >= 2) {
                cancelSingleFingerInteractions(preserveInteractiveDrag = true)
                beginTwoFingerGesture()
            }
            if (gestureActive && activePointers.size >= 2) {
                var a = activePointers[gesturePid0]
                var b = activePointers[gesturePid1]
                if (a == null || b == null) {
                    if (!beginTwoFingerGesture()) return true
                    a = activePointers[gesturePid0] ?: return true
                    b = activePointers[gesturePid1] ?: return true
                }
                val dist = max(1f, hypot(a.first - b.first, a.second - b.second))
                val midX = (a.first + b.first) * 0.5f
                val midY = (a.second + b.second) * 0.5f
                val vw = width.toFloat().coerceAtLeast(1f)
                val vh = height.toFloat().coerceAtLeast(1f)
                val ws = project.workspaceBounds()
                val iw = ws.width.coerceAtLeast(1f)
                val ih = ws.height.coerceAtLeast(1f)
                val targetZoom = CropZoomMath.clampZoom(zoom * (dist / max(1f, gesturePrevDist)))
                val stepped = CropZoomMath.pinchStepTransform(
                    prevMidX = gesturePrevMidX,
                    prevMidY = gesturePrevMidY,
                    curMidX = midX,
                    curMidY = midY,
                    targetZoom = targetZoom,
                    viewportW = vw,
                    viewportH = vh,
                    imageW = iw,
                    imageH = ih,
                    currentZoom = zoom,
                    currentPanX = panX,
                    currentPanY = panY
                )
                zoom = stepped.zoom
                val (cx, cy) = CropZoomMath.clampPan(stepped.panX, stepped.panY, vw, vh, iw, ih, zoom)
                panX = cx
                panY = cy
                gesturePrevDist = dist
                gesturePrevMidX = midX
                gesturePrevMidY = midY
                autoFit = false
                notifyZoomChanged()
                notifyViewportOrGridChanged()
                invalidate()
                return true
            }
            if (gestureWaitingAllUp) {
                if (event.pointerCount == 1 && zoomModeEnabled) {
                    panX += event.x - lastTouchX
                    panY += event.y - lastTouchY
                    autoFit = false
                    clampPan()
                    lastTouchX = event.x
                    lastTouchY = event.y
                    notifyZoomChanged()
                    notifyViewportOrGridChanged()
                    invalidate()
                }
                return true
            }
        }
        MotionEvent.ACTION_POINTER_UP -> {
            val liftedId = event.getPointerId(event.actionIndex)
            syncActivePointers(event)
            activePointers.remove(liftedId)
            if (activePointers.size >= 2) {
                if (liftedId == gesturePid0 || liftedId == gesturePid1 || !gestureActive) {
                    beginTwoFingerGesture()
                }
            } else {
                gestureActive = false
                gesturePid0 = -1
                gesturePid1 = -1
                gestureWaitingAllUp = true
                if (!zoomModeEnabled) {
                    RenderCacheManager.setViewportZooming(false, settleDelayMs = 60L)
                }
                val rem = activePointers.values.firstOrNull()
                if (rem != null) {
                    lastTouchX = rem.first
                    lastTouchY = rem.second
                }
            }
            return true
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            val hadMultiGesture = gestureActive || gestureWaitingAllUp
            activePointers.clear()
            gestureActive = false
            gesturePid0 = -1
            gesturePid1 = -1
            if (hadMultiGesture) {
                RenderCacheManager.setViewportZooming(false, settleDelayMs = 60L)
            }
            if (gestureWaitingAllUp) {
                gestureWaitingAllUp = false
                emptyTapPending = false
                dragMode = DragMode.NONE
                return true
            }
        }
    }


    if (zoomModeEnabled && toolMode != StageToolMode.CROP) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragMode = DragMode.PAN
                emptyTapPending = false
                lastTouchX = event.x
                lastTouchY = event.y
                RenderCacheManager.setViewportZooming(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragMode == DragMode.PAN && !gestureActive) {
                    panX += event.x - lastTouchX
                    panY += event.y - lastTouchY
                    autoFit = false
                    clampPan()
                    lastTouchX = event.x
                    lastTouchY = event.y
                    notifyZoomChanged()
                    notifyViewportOrGridChanged()
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                RenderCacheManager.setViewportZooming(false, settleDelayMs = 60L)
            }
        }
        return true
    }

    if (!gestureActive && !gestureWaitingAllUp &&
        ((toolMode == StageToolMode.NORMAL && !lockLayerSelectionOnCanvas) || toolMode == StageToolMode.SELECT_ARTBOARD)
    ) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tempTitleHitRectsForMath.clear()
                for (entry in artboardTitleHitRects) {
                    val r = entry.second
                    tempTitleHitRectsForMath.add(
                        entry.first to MultiSelectAndArtboardMath.BoundsRect(r.left, r.top, r.right, r.bottom)
                    )
                }
                val hitAbId = MultiSelectAndArtboardMath.findArtboardTitleAt(tempTitleHitRectsForMath, event.x, event.y, dpPx(4f))
                if (hitAbId != null) {
                    pendingTitleArtboardId = hitAbId
                    pendingTitleDownX = event.x
                    pendingTitleDownY = event.y
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (pendingTitleArtboardId != null) {
                    if (hypot(event.x - pendingTitleDownX, event.y - pendingTitleDownY) > dpPx(12f)) {
                        pendingTitleArtboardId = null
                    } else {
                        return true
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                val targetAbId = pendingTitleArtboardId
                if (targetAbId != null) {
                    pendingTitleArtboardId = null
                    suppressNextAutoFit = true
                    onArtboardSelected?.invoke(targetAbId)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                pendingTitleArtboardId = null
            }
        }
    }

    val (px, py) = viewToProject(event.x, event.y)

    when (toolMode) {
        StageToolMode.CROP -> {
            handleCropTouch(event, px, py)
            return true
        }
        StageToolMode.DRAW -> {
            handleFreehandDraw(event, px, py)
            return true
        }
        StageToolMode.PERSPECTIVE -> {
            handlePerspectiveTouch(event, px, py)
            return true
        }
        StageToolMode.MASK -> {
            handleMaskTouch(event, px, py)
            return true
        }
        StageToolMode.SHAPE_MASK -> {
            handleShapeMaskTouch(event, px, py)
            return true
        }
        StageToolMode.BEZIER -> {
            handleBezierTouch(event, px, py)
            return true
        }
        StageToolMode.BITMAP_ERASER -> {
            handleBitmapEraserTouch(event, px, py)
            return true
        }
        StageToolMode.WARP -> {
            handleWarpTouch(event, px, py)
            return true
        }
        StageToolMode.CUTOUT -> {
            handleCutoutTouch(event, px, py)
            return true
        }
        StageToolMode.RETOUCH -> {
            handleRetouchTouch(event, px, py)
            return true
        }
        StageToolMode.SHADOW_OFFSET -> {
            handleShadowOffsetTouch(event, px, py)
            return true
        }
        StageToolMode.SHAPE_BUILDER -> {
            handleShapeBuilderTouch(event, px, py)
            return true
        }
        StageToolMode.SHAPER -> {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    shaperStrokePoints.clear()
                    shaperStrokePoints.add(PointF(px, py))
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val last = shaperStrokePoints.lastOrNull()
                    if (last == null || kotlin.math.hypot(px - last.x, py - last.y) >= 3f) {
                        shaperStrokePoints.add(PointF(px, py))
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val pts = ArrayList(shaperStrokePoints)
                    shaperStrokePoints.clear()
                    invalidate()
                    if (pts.size >= 2) {
                        onShaperStrokeFinished?.invoke(pts)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    shaperStrokePoints.clear()
                    invalidate()
                }
            }
            return true
        }
        StageToolMode.SELECT_ARTBOARD -> {
            handleSelectArtboardTouch(event, px, py)
            return true
        }
        StageToolMode.GRAD_CROP -> {
            handleGradCropTouch(event, px, py)
            return true
        }
        StageToolMode.REALISTIC_SHADOW -> {
            handleRealisticShadowTouch(event, px, py)
            return true
        }
        StageToolMode.EYEDROPPER -> {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> eyedropperDragging = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> eyedropperDragging = false
            }
            if (event.actionMasked == MotionEvent.ACTION_DOWN || eyedropperBitmap == null || eyedropperBitmap?.isRecycled == true || (eyedropperBitmapDirty && !eyedropperDragging)) {
                ensureEyedropperBitmap()
            }
            val wx = eyedropperWorldX
            val wy = eyedropperWorldY
            val ww = eyedropperWorldW.coerceAtLeast(1f)
            val wh = eyedropperWorldH.coerceAtLeast(1f)
            val clampedPx = px.coerceIn(wx, wx + ww)
            val clampedPy = py.coerceIn(wy, wy + wh)
            eyedropperX = clampedPx
            eyedropperY = clampedPy
            val sampledGrad = extractGradientAtPoint(clampedPx, clampedPy)
            eyedropperBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { snap ->
                val ix = (((clampedPx - wx) / ww) * (snap.width - 1)).roundToInt().coerceIn(0, snap.width - 1)
                val iy = (((clampedPy - wy) / wh) * (snap.height - 1)).roundToInt().coerceIn(0, snap.height - 1)
                eyedropperColor = snap.getPixel(ix, iy)
                onEyedropperColor?.invoke(eyedropperColor)
                onEyedropperSampled?.invoke(clampedPx, clampedPy, eyedropperColor)
                onEyedropperStyleSampled?.invoke(EyedropperStateLogic.SampledStyle(eyedropperColor, sampledGrad))
            }
            if (event.actionMasked == MotionEvent.ACTION_UP) {
                onEyedropperCommit?.invoke(eyedropperColor)
                onEyedropperStyleCommit?.invoke(EyedropperStateLogic.SampledStyle(eyedropperColor, sampledGrad))
            }
            invalidate()
            return true
        }
        StageToolMode.NORMAL -> Unit
    }

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> return handleSelectActionDown(event, px, py)
        MotionEvent.ACTION_MOVE -> return handleSelectActionMove(event, px, py)
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return handleSelectActionUp(event)
    }
    return true
}

