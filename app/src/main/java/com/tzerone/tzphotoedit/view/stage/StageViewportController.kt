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

internal fun CanvasStageView.getViewportMetricsImpl(): FloatArray {
    updateStageMetrics()
    val ab = project.activeArtboard()
    return floatArrayOf(
        stageLeft + ab.x * baseScale,
        stageTop + ab.y * baseScale,
        baseScale,
        ab.width.toFloat(),
        ab.height.toFloat()
    )
}

internal fun CanvasStageView.computeSelectionViewBoundsRectImpl(): RectF? {
    updateStageMetrics()
    val gMap = project.groupMap()
    val worldBounds = if (selectedLayerIds.size >= 2) {
        val vis = project.layers.filter {
            it.id in selectedLayerIds && !project.isLayerEffectivelyHidden(it, gMap)
        }
        MultiSelectAndArtboardMath.computeLayersUnionBounds(vis)
    } else {
        val sel = project.layers.firstOrNull { it.id == selectedLayerId }
        if (sel != null && !project.isLayerEffectivelyHidden(sel, gMap)) {
            MultiSelectAndArtboardMath.computeLayerAabb(sel)
        } else {
            null
        }
    } ?: return null
    return RectF(
        stageLeft + worldBounds.left * baseScale,
        stageTop + worldBounds.top * baseScale,
        stageLeft + worldBounds.right * baseScale,
        stageTop + worldBounds.bottom * baseScale
    )
}

internal fun CanvasStageView.notifyViewportOrGridChangedImpl() {
    if (width <= 0 || height <= 0) return
    updateStageMetrics()
    onViewportOrGridChanged?.invoke()
}

internal fun CanvasStageView.notifyZoomChangedImpl() {
    val fitScale = computeFitScale(width.toFloat(), height.toFloat())
    val pct = if (fitScale > 0.0001f) {
        ((zoom / fitScale) * 100f).roundToIntCompat().coerceIn(5, 3200)
    } else {
        100
    }
    val visible = zoomModeEnabled || !autoFit || abs(zoom - fitScale) > 0.01f
    if (pct != lastNotifiedZoomPct || visible != lastNotifiedZoomVisible) {
        lastNotifiedZoomPct = pct
        lastNotifiedZoomVisible = visible
        onZoomChanged?.invoke(pct, visible)
    }
}

internal fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

internal fun CanvasStageView.computeFitScaleImpl(vw: Float, vh: Float): Float {
    val ws = project.workspaceBounds()
    return CropZoomMath.computeFitZoom(
        viewportW = vw,
        viewportH = vh,
        imageW = ws.width.coerceAtLeast(1f),
        imageH = ws.height.coerceAtLeast(1f)
    )
}

internal fun CanvasStageView.computePanWorkspaceExtentImpl(): Pair<Float, Float> {
    val ws = project.workspaceBounds()
    var minL = ws.left
    var minT = ws.top
    var maxR = ws.right
    var maxB = ws.bottom
    val gMap = project.groupMap()
    for (l in project.layers) {
        if (project.isLayerEffectivelyHidden(l, gMap)) continue
        val aabb = MultiSelectAndArtboardMath.computeLayerAabb(l)
        if (aabb.left < minL) minL = aabb.left
        if (aabb.top < minT) minT = aabb.top
        if (aabb.right > maxR) maxR = aabb.right
        if (aabb.bottom > maxB) maxB = aabb.bottom
    }
    val halfSpanW = max(ws.centerX - minL, maxR - ws.centerX)
    val halfSpanH = max(ws.centerY - minT, maxB - ws.centerY)
    return max(ws.width, halfSpanW * 2f).coerceAtLeast(1f) to
        max(ws.height, halfSpanH * 2f).coerceAtLeast(1f)
}

internal fun CanvasStageView.clampPanImpl() {
    val vw = width.toFloat().coerceAtLeast(1f)
    val vh = height.toFloat().coerceAtLeast(1f)
    val (panW, panH) = computePanWorkspaceExtent()
    val (cx, cy) = CropZoomMath.clampPan(
        panX = panX,
        panY = panY,
        viewportW = vw,
        viewportH = vh,
        imageW = panW,
        imageH = panH,
        zoom = zoom
    )
    panX = cx
    panY = cy
}

internal fun CanvasStageView.fitToScreenImpl() {
    val vw = width.toFloat()
    val vh = height.toFloat()
    if (vw <= 0f || vh <= 0f) {
        autoFit = true
        return
    }
    zoom = computeFitScale(vw, vh)
    panX = 0f
    panY = 0f
    autoFit = true
    notifyZoomChanged()
    notifyViewportOrGridChanged()
    invalidate()
}

internal fun CanvasStageView.zoomAtImpl(viewX: Float, viewY: Float, targetZoom: Float) {
    val vw = width.toFloat().coerceAtLeast(1f)
    val vh = height.toFloat().coerceAtLeast(1f)
    val ws = project.workspaceBounds()
    val iw = ws.width.coerceAtLeast(1f)
    val ih = ws.height.coerceAtLeast(1f)
    val next = CropZoomMath.zoomAnchoredAt(
        focusViewX = viewX,
        focusViewY = viewY,
        targetZoom = targetZoom,
        viewportW = vw,
        viewportH = vh,
        imageW = iw,
        imageH = ih,
        currentZoom = zoom,
        currentPanX = panX,
        currentPanY = panY
    )
    zoom = next.zoom
    panX = next.panX
    panY = next.panY
    autoFit = false
    clampPan()
    RenderCacheManager.setInteractiveDrag(true)
    RenderCacheManager.setInteractiveDrag(false, settleDelayMs = 120L)
    notifyZoomChanged()
    notifyViewportOrGridChanged()
    invalidate()
}

internal fun CanvasStageView.zoomInImpl() {
    zoomAt(width * 0.5f, height * 0.5f, zoom * 1.25f)
}

internal fun CanvasStageView.zoomOutImpl() {
    zoomAt(width * 0.5f, height * 0.5f, zoom / 1.25f)
}

internal fun CanvasStageView.zoomTo100Impl() {
    zoomAt(width * 0.5f, height * 0.5f, 1f)
}

internal fun CanvasStageView.resetZoomToFitImpl() {
    fitToScreen()
}

internal fun CanvasStageView.resetZoomImpl() {
    fitToScreen()
}

internal fun CanvasStageView.resetViewportAndTransientStateImpl(fitToCanvas: Boolean = true) {
    cancelPendingContextMenu()
    activePointers.clear()
    gestureActive = false
    gestureWaitingAllUp = false
    doubleTapConsumedGesture = false
    activeEnteredGroupId = null
    pendingMultiTapSingleId = null
    pendingTitleArtboardId = null
    multiMoveOrigins = emptyMap()
    multiTransformOrigins = emptyList()
    multiPadOrigins = emptyMap()
    multiGroupActiveW = 0f
    multiGroupActiveH = 0f
    multiGroupPreviewRot = 0f
    multiRotateSnappedDeg = null
    singleRotateSnappedDeg = null
    lastRotateSnapDeg = null
    multiOriginRotations = emptyList()
    multiScaleEdgeMode = 0
    marqueeRect = null
    activeSmartGuides = emptyList()
    activeSmartSpacingGuides = emptyList()
    sizeSnapMatchedW = false
    sizeSnapMatchedH = false
    sizeSnapRefWBounds = null
    sizeSnapRefHBounds = null
    activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
    dragMode = DragMode.NONE
    dragSlopPassed = false
    dragSnapshotSent = false
    emptyTapPending = false
    shadowDragging = false
    artboardDragFrozen = false
    activeArtboardDragId = null
    activeArtboardCorner = null
    clearDragBoundsCache()
    eyedropperBitmapDirty = true
    zoomModeEnabled = false
    gridEditMode = false
    selectedGuideIndex = -1
    toolMode = StageToolMode.NORMAL
    onActiveSnapGuidesChanged?.invoke(null, null)
    RenderCacheManager.setInteractiveDrag(false, settleDelayMs = 0L)
    if (fitToCanvas) {
        fitToScreen()
    } else {
        updateStageMetrics()
        notifyZoomChanged()
        notifyViewportOrGridChanged()
        invalidate()
    }
}

