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

internal fun CanvasStageView.handleSelectActionDown(event: MotionEvent, px: Float, py: Float): Boolean {
    clearDragBoundsCache()
    dragSnapshotSent = false
    dragSlopPassed = false
    touchStartViewX = event.x
    touchStartViewY = event.y
    lastTouchViewX = event.x
    lastTouchViewY = event.y
    touchStartProjX = px
    touchStartProjY = py

    // Priority 1: Dragging an editable Grid Guide when gridEditMode is ON
    if (grid.enabled && gridEditMode && grid.showGuides) {
        val ab = project.activeArtboard()
        val lx = px - ab.x
        val ly = py - ab.y
        val hitDist = max(28f / baseScale, 20f)
        val pw = ab.width.toFloat().coerceAtLeast(1f)
        val ph = ab.height.toFloat().coerceAtLeast(1f)
        var bestH = -1
        var bestHD = hitDist
        for (i in grid.hGuides.indices) {
            val d = abs(ly - grid.hGuides[i] * ph)
            if (d < bestHD) {
                bestHD = d; bestH = i
            }
        }
        var bestV = -1
        var bestVD = hitDist
        for (i in grid.vGuides.indices) {
            val d = abs(lx - grid.vGuides[i] * pw)
            if (d < bestVD) {
                bestVD = d; bestV = i
            }
        }
        if (bestH >= 0 || bestV >= 0) {
            val pickH = bestH >= 0 && (bestV < 0 || bestHD <= bestVD)
            selectedGuideIsHorizontal = pickH
            selectedGuideIndex = if (pickH) bestH else bestV
            dragMode = DragMode.MOVE_GUIDE
            val normPos = if (pickH) grid.hGuides[bestH] else grid.vGuides[bestV]
            onGuideSelected?.invoke(pickH, selectedGuideIndex, normPos)
            invalidate()
            return true
        }
    }

    if (selectedLayerIds.size >= 2) {
        val multiHandle = hitTestMultiTransformHandle(px, py)
        if (multiHandle != LayerTransformMath.StageHandleHit.NONE) {
            val gMap = project.groupMap()
            val selLayers = project.layers.filter {
                it.id in selectedLayerIds &&
                    !project.isLayerEffectivelyHidden(it, gMap) &&
                    !project.isLayerEffectivelyLocked(it, gMap)
            }
            val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(selLayers)
            if (union != null && selLayers.isNotEmpty()) {
                multiTransformOrigins = selLayers.map { layer ->
                    MultiSelectAndArtboardMath.LayerOriginSnapshot(
                        id = layer.id,
                        x = layer.x,
                        y = layer.y,
                        width = layer.width,
                        height = layer.height,
                        rotation = layer.rotation,
                        fontSize = (layer as? TextLayer)?.fontSize ?: 0f
                    )
                }
                multiPadOrigins = selLayers.associate { layer ->
                    layer.id to LayerTransformMath.getLayerPaddingConfig(layer)
                }
                multiGroupOrigCx = union.centerX
                multiGroupOrigCy = union.centerY
                multiGroupCx = union.centerX
                multiGroupCy = union.centerY
                multiGroupOrigW = union.width.coerceAtLeast(0.5f)
                multiGroupOrigH = union.height.coerceAtLeast(0.5f)
                multiGroupActiveW = multiGroupOrigW
                multiGroupActiveH = multiGroupOrigH
                multiGroupPreviewRot = 0f
                multiRotateSnappedDeg = null
                lastRotateSnapDeg = null
                multiOriginRotations = multiTransformOrigins.map { it.rotation }
                activeSelectionHandle = multiHandle
                if (multiHandle == LayerTransformMath.StageHandleHit.ROTATE) {
                    dragMode = DragMode.MULTI_ROTATE
                    origTouchAngleDeg = (atan2(py - multiGroupCy, px - multiGroupCx) * 180.0 / PI).toFloat()
                } else {
                    dragMode = DragMode.MULTI_RESIZE_CORNER
                    multiScaleEdgeMode = when (multiHandle) {
                        LayerTransformMath.StageHandleHit.RESIZE_LEFT,
                        LayerTransformMath.StageHandleHit.RESIZE_RIGHT -> 1
                        LayerTransformMath.StageHandleHit.RESIZE_TOP,
                        LayerTransformMath.StageHandleHit.RESIZE_BOTTOM -> 2
                        else -> 0
                    }
                }
                invalidate()
                return true
            }
        }
    }

    val gMap = project.groupMap()
    val sel = if (selectedLayerIds.size <= 1) {
        project.layers.firstOrNull {
            it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(
                project.isLayerEffectivelyHidden(it, gMap),
                project.isLayerEffectivelyLocked(it, gMap)
            )
        }
    } else null
    if (sel != null) {
        val hitHandleEnum = resolveHandleHitEnum(sel, px, py)
        val handleDragMode = handleHitToDragMode(hitHandleEnum)
        if (handleDragMode != DragMode.NONE) {
            activeSelectionHandle = hitHandleEnum
            dragMode = handleDragMode
            val vb = LayerTransformMath.computeLayerLocalVisualBounds(sel)
            origLayerX = sel.x
            origLayerY = sel.y
            origLayerW = sel.width
            origLayerH = sel.height
            origRot = sel.rotation
            origFontSize = (sel as? TextLayer)?.fontSize ?: 0f
            origPadConfig = LayerTransformMath.getLayerPaddingConfig(sel)
            origBoxL = vb.left
            origBoxT = vb.top
            origBoxR = vb.right
            origBoxB = vb.bottom
            origTextPadL = (sel as? TextLayer)?.paddingLeft ?: 12f
            origTextPadR = (sel as? TextLayer)?.paddingRight ?: 12f
            origAspect = (vb.width / vb.height.coerceAtLeast(0.01f)).coerceAtLeast(0.0001f)
            origTouchAngleDeg = (atan2(py - sel.y, px - sel.x) * 180.0 / PI).toFloat()
            singleRotateSnappedDeg = null
            lastRotateSnapDeg = null
            val (lx, ly) = projectToLayerLocal(sel, px, py)
            origLocalX = lx
            origLocalY = ly
            origHandleEdgeOffsetX = when (handleDragMode) {
                DragMode.RESIZE_LEFT -> lx - vb.left
                else -> lx - vb.right
            }
            origHandleEdgeOffsetY = when (handleDragMode) {
                DragMode.RESIZE_TOP -> ly - vb.top
                else -> ly - vb.bottom
            }
            invalidate()
            return true
        }
    }

    cancelPendingContextMenu()
    pendingMultiTapSingleId = null
    lastTouchProjX = px
    lastTouchProjY = py
    moveAnchorProjX = px
    moveAnchorProjY = py

    val nearZoneMargin = max(24f / baseScale, 16f)
    val deselectMargin = max(48f / baseScale, 32f)
    val activeMultiUnion = if (selectedLayerIds.size >= 2) {
        val visSel = project.layers.filter {
            it.id in selectedLayerIds && !project.isLayerEffectivelyHidden(it, gMap)
        }
        MultiSelectAndArtboardMath.computeLayersUnionBounds(visSel)
    } else null

    val hit = hitTestLayer(px, py, preferIds = selectedLayerIds)
    if (hit != null) {
        val isAlreadyActiveHit = if (selectedLayerIds.size >= 2) {
            hit.id in selectedLayerIds
        } else {
            hit.id == selectedLayerId
        }
        val hitIdx = if (selectedLayerIds.size >= 2 && !isAlreadyActiveHit) {
            project.layers.indexOfFirst { it.id == hit.id }
        } else -1
        val minSelIdx = if (selectedLayerIds.size >= 2 && !isAlreadyActiveHit) {
            var m = Int.MAX_VALUE
            for (idx in project.layers.indices) {
                if (project.layers[idx].id in selectedLayerIds) {
                    m = idx
                    break
                }
            }
            m
        } else Int.MAX_VALUE
        val hitIsBehindActiveMulti = selectedLayerIds.size >= 2 &&
            !isAlreadyActiveHit &&
            hitIdx in 0 until minSelIdx &&
            MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(px, py, activeMultiUnion, nearZoneMargin)

        if (lockLayerSelectionOnCanvas && !isAlreadyActiveHit) {
            multiMoveOrigins = emptyMap()
            dragMode = DragMode.NONE
            emptyTapPending = false
        } else if ((selectedLayerIds.size >= 2 && hit.id in selectedLayerIds) || hitIsBehindActiveMulti) {
            // Keep multi-selection active on drag or tap; never collapse to a single layer here.
            pendingMultiTapSingleId = null
            multiMoveOrigins = project.layers
                .filter {
                    it.id in selectedLayerIds &&
                        !project.isLayerEffectivelyHidden(it, gMap) &&
                        !project.isLayerEffectivelyLocked(it, gMap)
                }
                .associate { it.id to (it.x to it.y) }
            if (multiMoveOrigins.isNotEmpty()) {
                dragMode = DragMode.MOVE
                origLayerX = activeMultiUnion?.centerX ?: hit.x
                origLayerY = activeMultiUnion?.centerY ?: hit.y
                scheduleContextMenuHold()
            } else {
                dragMode = DragMode.NONE
            }
        } else if (lockLayerSelectionOnCanvas) {
            multiMoveOrigins = emptyMap()
            if (!project.isLayerEffectivelyLocked(hit, gMap)) {
                dragMode = DragMode.MOVE
                origLayerX = hit.x
                origLayerY = hit.y
                scheduleContextMenuHold()
            } else {
                dragMode = DragMode.NONE
            }
        } else {
            val (grpIds, singleId) = MultiSelectAndArtboardMath.resolveCanvasTapSelection(
                project = project,
                tappedLayerId = hit.id,
                activeEnteredGroupId = activeEnteredGroupId
            )
            if (grpIds.size >= 2) {
                val enteredGid = activeEnteredGroupId
                if (enteredGid != null && hit.groupId !in project.descendantGroupIds(enteredGid)) {
                    activeEnteredGroupId = null
                    onEnteredGroupChanged?.invoke(null)
                }
                if (selectedLayerIds != grpIds) {
                    selectedLayerIds = grpIds
                    onMultiLayerSelected?.invoke(grpIds)
                }
                multiMoveOrigins = project.layers
                    .filter {
                        it.id in grpIds &&
                            !project.isLayerEffectivelyHidden(it, gMap) &&
                            !project.isLayerEffectivelyLocked(it, gMap)
                    }
                    .associate { it.id to (it.x to it.y) }
                if (multiMoveOrigins.isNotEmpty()) {
                    dragMode = DragMode.MOVE
                    scheduleContextMenuHold()
                } else {
                    dragMode = DragMode.NONE
                }
                origLayerX = hit.x
                origLayerY = hit.y
            } else {
                val enteredGid = activeEnteredGroupId
                if (enteredGid != null && (hit.groupId == null || hit.groupId !in project.descendantGroupIds(enteredGid))) {
                    activeEnteredGroupId = null
                    onEnteredGroupChanged?.invoke(null)
                }
                multiMoveOrigins = emptyMap()
                val targetId = singleId ?: hit.id
                if (!(selectedLayerId == targetId && selectedLayerIds.isEmpty())) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(targetId)
                }
                if (!project.isLayerEffectivelyLocked(hit, gMap)) {
                    dragMode = DragMode.MOVE
                    origLayerX = hit.x
                    origLayerY = hit.y
                    scheduleContextMenuHold()
                } else {
                    dragMode = DragMode.NONE
                }
            }
        }
    } else if (selectedLayerIds.size >= 2 &&
        MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(px, py, activeMultiUnion, nearZoneMargin)
    ) {
        // Touching empty gap inside or right around the multi-selection bounding box drags all selected layers
        pendingMultiTapSingleId = null
        emptyTapPending = false
        multiMoveOrigins = project.layers
            .filter {
                it.id in selectedLayerIds &&
                    !project.isLayerEffectivelyHidden(it, gMap) &&
                    !project.isLayerEffectivelyLocked(it, gMap)
            }
            .associate { it.id to (it.x to it.y) }
        if (multiMoveOrigins.isNotEmpty()) {
            dragMode = DragMode.MOVE
            origLayerX = activeMultiUnion?.centerX ?: px
            origLayerY = activeMultiUnion?.centerY ?: py
            scheduleContextMenuHold()
        } else {
            dragMode = DragMode.NONE
        }
    } else if (selectedLayerIds.size >= 2 &&
        MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(px, py, activeMultiUnion, deselectMargin)
    ) {
        // Near multi-select edges/handles/rotation arc: keep multi-selection intact and avoid accidental deselect/marquee
        multiMoveOrigins = emptyMap()
        dragMode = DragMode.NONE
        emptyTapPending = false
    } else if (sel != null && isPointNearLayer(sel, px, py, deselectMargin)) {
        // Near active single selection / thin line / handle: keep selection intact
        multiMoveOrigins = emptyMap()
        dragMode = DragMode.NONE
        emptyTapPending = false
    } else {
        multiMoveOrigins = emptyMap()
        dragMode = DragMode.NONE
        emptyTapPending = !lockLayerSelectionOnCanvas
    }
    return true
}
