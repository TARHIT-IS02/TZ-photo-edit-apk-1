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

internal fun CanvasStageView.handleSelectActionUp(event: MotionEvent): Boolean {
    val tappedMultiId = pendingMultiTapSingleId
    pendingMultiTapSingleId = null
    cancelPendingContextMenu()
    if (dragMode == DragMode.MARQUEE) {
        val finalRect = marqueeRect
        marqueeRect = null
        dragMode = DragMode.NONE
        if (finalRect != null && event.actionMasked == MotionEvent.ACTION_UP) {
            val gMap = project.groupMap()
            val selectableLayers = project.layers.filter {
                !project.isLayerEffectivelyHidden(it, gMap) && !project.isLayerEffectivelyLocked(it, gMap)
            }
            val hitIds = MultiSelectAndArtboardMath.selectIntersectingLayers(
                selectableLayers, finalRect.left, finalRect.top, finalRect.right, finalRect.bottom
            )
            if (hitIds.size >= 2) {
                selectedLayerIds = hitIds
                onMultiLayerSelected?.invoke(hitIds)
            } else if (hitIds.size == 1) {
                selectedLayerIds = emptySet()
                onLayerSelected?.invoke(hitIds.first())
            } else {
                selectedLayerIds = emptySet()
                onLayerSelected?.invoke(null)
            }
        } else {
            selectedLayerIds = emptySet()
        }
        invalidate()
        return true
    }
    if (!lockLayerSelectionOnCanvas && tappedMultiId != null && !dragSlopPassed && !dragSnapshotSent && !doubleTapConsumedGesture &&
        event.actionMasked == MotionEvent.ACTION_UP &&
        hypot(event.x - touchStartViewX, event.y - touchStartViewY) < moveTouchSlopPx()
    ) {
        val (grpIds, singleId) = MultiSelectAndArtboardMath.resolveCanvasTapSelection(
            project = project,
            tappedLayerId = tappedMultiId,
            activeEnteredGroupId = activeEnteredGroupId
        )
        if (grpIds.size >= 2) {
            selectedLayerIds = grpIds
            onMultiLayerSelected?.invoke(grpIds)
        } else {
            selectedLayerIds = emptySet()
            onLayerSelected?.invoke(singleId ?: tappedMultiId)
        }
    }
    activeSmartGuides = emptyList()
    activeSmartSpacingGuides = emptyList()
    onActiveSnapGuidesChanged?.invoke(null, null)
    sizeSnapMatchedW = false
    sizeSnapMatchedH = false
    sizeSnapRefWBounds = null
    sizeSnapRefHBounds = null
    if (!lockLayerSelectionOnCanvas && emptyTapPending && event.actionMasked == MotionEvent.ACTION_UP) {
        if (activeEnteredGroupId != null) {
            activeEnteredGroupId = null
            onEnteredGroupChanged?.invoke(null)
        }
        selectedLayerIds = emptySet()
        onLayerSelected?.invoke(null)
    }
    emptyTapPending = false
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
    if (dragSnapshotSent) {
        RenderCacheManager.setInteractiveDrag(false)
        onTransformEnd?.invoke()
    }
    dragMode = DragMode.NONE
    activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
    dragSnapshotSent = false
    clearDragBoundsCache()
    invalidate()
    return true
}
