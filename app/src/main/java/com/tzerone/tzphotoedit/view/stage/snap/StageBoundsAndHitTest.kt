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

internal fun CanvasStageView.expandRetouchDirtyBoundsImpl(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        radius: Float,
        bmpW: Float,
        bmpH: Float
    ) {
    val left = (min(x0, x1) - radius).coerceIn(0f, bmpW)
    val top = (min(y0, y1) - radius).coerceIn(0f, bmpH)
    val right = (max(x0, x1) + radius).coerceIn(0f, bmpW)
    val bottom = (max(y0, y1) + radius).coerceIn(0f, bmpH)
    val r = retouchDirtyBounds
    if (r == null) {
        retouchDirtyBounds = RectF(left, top, right, bottom)
    } else {
        r.union(left, top, right, bottom)
    }
}

internal fun CanvasStageView.collectOtherLayerBoundsImpl(excludeLayerId: String): List<LayerTransformMath.LayerBounds> {
    val out = ArrayList<LayerTransformMath.LayerBounds>(project.layers.size)
    for (l in project.layers) {
        if (l.id == excludeLayerId || l.hidden) continue
        val perspPts = when (l) {
            is TextLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
            is ShapeLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
            is ImageLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
            else -> null
        }
        if (perspPts != null) {
            val rad = l.rotation * PI / 180.0
            val cosR = cos(rad).toFloat()
            val sinR = sin(rad).toFloat()
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (pt in perspPts) {
                val lx = (pt.x - 0.5f) * l.width
                val ly = (pt.y - 0.5f) * l.height
                val wx = l.x + (lx * cosR - ly * sinR)
                val wy = l.y + (lx * sinR + ly * cosR)
                minX = min(minX, wx); maxX = max(maxX, wx)
                minY = min(minY, wy); maxY = max(maxY, wy)
            }
            out.add(
                LayerTransformMath.LayerBounds(
                    id = l.id,
                    left = minX,
                    centerX = (minX + maxX) * 0.5f,
                    right = maxX,
                    top = minY,
                    centerY = (minY + maxY) * 0.5f,
                    bottom = maxY
                )
            )
        } else {
            val abRect = MultiSelectAndArtboardMath.computeLayerAabb(l)
            out.add(
                LayerTransformMath.LayerBounds(
                    id = l.id,
                    left = abRect.left,
                    centerX = abRect.centerX,
                    right = abRect.right,
                    top = abRect.top,
                    centerY = abRect.centerY,
                    bottom = abRect.bottom
                )
            )
        }
    }
    return out
}

internal fun CanvasStageView.getCachedOtherBoundsWorldImpl(
        excludeLayerId: String,
        ab: ArtboardState,
        snapLayers: Boolean,
        snapArtboards: Boolean,
        excludeActiveArtboard: Boolean
    ): List<LayerTransformMath.LayerBounds> {
    val cached = dragBoundsCacheWorld
    if (cached != null &&
        dragBoundsCacheLayerId == excludeLayerId &&
        dragBoundsCacheArtboardId == ab.id &&
        dragBoundsCacheSnapLayers == snapLayers &&
        dragBoundsCacheSnapArtboards == snapArtboards &&
        dragBoundsCacheExcludeActiveAb == excludeActiveArtboard
    ) {
        return cached
    }
    val list = if (snapLayers) collectOtherLayerBounds(excludeLayerId).toMutableList() else mutableListOf()
    if (snapArtboards) {
        for (art in project.effectiveArtboards()) {
            if (!excludeActiveArtboard || art.id != ab.id) {
                list.add(
                    LayerTransformMath.LayerBounds(
                        id = "__ab_${art.id}",
                        left = art.x,
                        centerX = art.x + art.width * 0.5f,
                        right = art.x + art.width,
                        top = art.y,
                        centerY = art.y + art.height * 0.5f,
                        bottom = art.y + art.height
                    )
                )
            }
        }
    }
    dragBoundsCacheLayerId = excludeLayerId
    dragBoundsCacheArtboardId = ab.id
    dragBoundsCacheSnapLayers = snapLayers
    dragBoundsCacheSnapArtboards = snapArtboards
    dragBoundsCacheExcludeActiveAb = excludeActiveArtboard
    dragBoundsCacheWorld = list
    dragBoundsCacheRel = null
    return list
}

internal fun CanvasStageView.getCachedOtherBoundsRelativeImpl(
        excludeLayerId: String,
        ab: ArtboardState,
        snapLayers: Boolean,
        snapArtboards: Boolean,
        excludeActiveArtboard: Boolean
    ): List<LayerTransformMath.LayerBounds> {
    val cachedRel = dragBoundsCacheRel
    if (cachedRel != null &&
        dragBoundsCacheLayerId == excludeLayerId &&
        dragBoundsCacheArtboardId == ab.id &&
        dragBoundsCacheSnapLayers == snapLayers &&
        dragBoundsCacheSnapArtboards == snapArtboards &&
        dragBoundsCacheExcludeActiveAb == excludeActiveArtboard
    ) {
        return cachedRel
    }
    val world = getCachedOtherBoundsWorld(excludeLayerId, ab, snapLayers, snapArtboards, excludeActiveArtboard)
    val rel = world.map {
        it.copy(
            left = it.left - ab.x,
            centerX = it.centerX - ab.x,
            right = it.right - ab.x,
            top = it.top - ab.y,
            centerY = it.centerY - ab.y,
            bottom = it.bottom - ab.y
        )
    }
    dragBoundsCacheRel = rel
    return rel
}

internal fun CanvasStageView.snapLocalEdgeImpl(
        layerId: String,
        rawLocalEdge: Float,
        isLocalXEdge: Boolean,
        isPositiveSide: Boolean
    ): Float {
    if (!grid.snap && !grid.artboardSnap) {
        activeSmartGuides = emptyList()
        activeSmartSpacingGuides = emptyList()
        return rawLocalEdge
    }
    val rad = origRot * PI / 180.0
    val sinR = abs(sin(rad))
    val cosR = abs(cos(rad))
    val isHorizRot = sinR < 0.04
    val isVertRot = cosR < 0.04
    if (!isHorizRot && !isVertRot) {
        activeSmartGuides = emptyList()
        activeSmartSpacingGuides = emptyList()
        return rawLocalEdge
    }
    val ab = project.activeArtboard()
    val pw = ab.width.toFloat().coerceAtLeast(1f)
    val ph = ab.height.toFloat().coerceAtLeast(1f)
    val (cx, cy) = if (isLocalXEdge) {
        originLocalShiftToCanvas(rawLocalEdge, 0f)
    } else {
        originLocalShiftToCanvas(0f, rawLocalEdge)
    }
    val isCanvasHorizAxis = if (isLocalXEdge) isHorizRot else isVertRot
    val crossHalf = if (isLocalXEdge) ((origBoxB - origBoxT) * 0.5f) else ((origBoxR - origBoxL) * 0.5f)
    val crossCenter = if (isLocalXEdge) ((origBoxT + origBoxB) * 0.5f) else ((origBoxL + origBoxR) * 0.5f)
    val (boxCenterWorldX, boxCenterWorldY) = if (isLocalXEdge) {
        originLocalShiftToCanvas(0f, crossCenter)
    } else {
        originLocalShiftToCanvas(crossCenter, 0f)
    }
    val crossStart = if (isCanvasHorizAxis) {
        boxCenterWorldY - crossHalf - ab.y
    } else {
        boxCenterWorldX - crossHalf - ab.x
    }
    val crossEnd = if (isCanvasHorizAxis) {
        boxCenterWorldY + crossHalf - ab.y
    } else {
        boxCenterWorldX + crossHalf - ab.x
    }
    val relOtherBounds = getCachedOtherBoundsRelative(
        excludeLayerId = layerId,
        ab = ab,
        snapLayers = grid.snap,
        snapArtboards = grid.artboardSnap,
        excludeActiveArtboard = true
    )
    val guidesNorm = if (isCanvasHorizAxis) grid.vGuides else grid.hGuides
    val snapRes = LayerTransformMath.snapEdgeCoordinate(
        rawCoord = if (isCanvasHorizAxis) (cx - ab.x) else (cy - ab.y),
        draggedCrossStart = crossStart,
        draggedCrossEnd = crossEnd,
        isHorizontalAxisCoord = isCanvasHorizAxis,
        canvasWidth = pw,
        canvasHeight = ph,
        otherBounds = relOtherBounds,
        snapEnabled = grid.snap,
        gridEnabled = grid.enabled,
        showGuides = grid.showGuides,
        guidesNorm = guidesNorm,
        showPixelGrid = grid.snap && (grid.showPixelGrid || advancedGridTool),
        gridStep = grid.size,
        baseScale = baseScale,
        magneticFieldPx = grid.magneticField,
        includeArtboardLines = grid.artboardSnap
    )
    activeSmartGuides = snapRes.guides.map { g ->
        g.copy(
            coord = g.coord + if (g.isHorizontal) ab.y else ab.x,
            startSpan = g.startSpan + if (g.isHorizontal) ab.x else ab.y,
            endSpan = g.endSpan + if (g.isHorizontal) ab.x else ab.y
        )
    }
    if (!snapRes.snapped) return rawLocalEdge
    val snappedCanvasX = if (isCanvasHorizAxis) (snapRes.snappedCoord + ab.x) else cx
    val snappedCanvasY = if (isCanvasHorizAxis) cy else (snapRes.snappedCoord + ab.y)
    val (snappedLx, snappedLy) = projectToOriginLocal(snappedCanvasX, snappedCanvasY)
    return if (isLocalXEdge) {
        if (isPositiveSide) max(origBoxL + 0.5f, snappedLx) else min(origBoxR - 0.5f, snappedLx)
    } else {
        if (isPositiveSide) max(origBoxT + 0.5f, snappedLy) else min(origBoxB - 0.5f, snappedLy)
    }
}

internal fun CanvasStageView.projectToOriginLocalImpl(px: Float, py: Float): Pair<Float, Float> {
    val dx = px - origLayerX
    val dy = py - origLayerY
    val rad = -origRot * PI / 180.0
    val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
    val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
    return lx to ly
}

internal fun CanvasStageView.originLocalShiftToCanvasImpl(cxLocal: Float, cyLocal: Float): Pair<Float, Float> {
    val rad = origRot * PI / 180.0
    val nx = origLayerX + (cxLocal * cos(rad) - cyLocal * sin(rad)).toFloat()
    val ny = origLayerY + (cxLocal * sin(rad) + cyLocal * cos(rad)).toFloat()
    return nx to ny
}

internal fun CanvasStageView.projectToLayerLocalImpl(layer: CanvasLayer, px: Float, py: Float): Pair<Float, Float> {
    val dx = px - layer.x
    val dy = py - layer.y
    val rad = -layer.rotation * PI / 180.0
    val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
    val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
    return lx to ly
}

internal fun CanvasStageView.hitTestMultiTransformHandleImpl(px: Float, py: Float): LayerTransformMath.StageHandleHit {
    if (selectedLayerIds.size < 2) return LayerTransformMath.StageHandleHit.NONE
    val gMap = project.groupMap()
    val selLayers = project.layers.filter {
        it.id in selectedLayerIds &&
            !project.isLayerEffectivelyHidden(it, gMap) &&
            !project.isLayerEffectivelyLocked(it, gMap)
    }
    val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(selLayers) ?: return LayerTransformMath.StageHandleHit.NONE
    val pad = 0f
    val boxW = union.width + 2f * pad
    val boxH = union.height + 2f * pad
    val hit = LayerTransformMath.resolveSelectionHandleHit(
        isTextLayer = false,
        localX = px - union.centerX,
        localY = py - union.centerY,
        layerWidth = boxW,
        layerHeight = boxH,
        baseScale = baseScale,
        densityScale = uiDensityScale()
    )
    when (hit) {
        LayerTransformMath.StageHandleHit.RESIZE_CORNER -> {
            multiScaleAnchorX = union.left
            multiScaleAnchorY = union.top
        }
        LayerTransformMath.StageHandleHit.RESIZE_TOP -> {
            multiScaleAnchorX = union.centerX
            multiScaleAnchorY = union.bottom
        }
        LayerTransformMath.StageHandleHit.RESIZE_BOTTOM -> {
            multiScaleAnchorX = union.centerX
            multiScaleAnchorY = union.top
        }
        LayerTransformMath.StageHandleHit.RESIZE_LEFT -> {
            multiScaleAnchorX = union.right
            multiScaleAnchorY = union.centerY
        }
        LayerTransformMath.StageHandleHit.RESIZE_RIGHT -> {
            multiScaleAnchorX = union.left
            multiScaleAnchorY = union.centerY
        }
        else -> Unit
    }
    return hit
}

internal fun CanvasStageView.resolveHandleHitEnumImpl(layer: CanvasLayer, px: Float, py: Float): LayerTransformMath.StageHandleHit {
    val (lx, ly) = projectToLayerLocal(layer, px, py)
    val vb = LayerTransformMath.computeLayerLocalVisualBounds(layer)
    return LayerTransformMath.resolveSelectionHandleHit(
        isTextLayer = layer is TextLayer,
        localX = lx,
        localY = ly,
        boxBounds = vb,
        baseScale = baseScale,
        densityScale = uiDensityScale()
    )
}

internal fun CanvasStageView.handleHitToDragModeImpl(hit: LayerTransformMath.StageHandleHit): DragMode {
    return when (hit) {
        LayerTransformMath.StageHandleHit.NONE -> DragMode.NONE
        LayerTransformMath.StageHandleHit.RESIZE_CORNER -> DragMode.RESIZE_CORNER
        LayerTransformMath.StageHandleHit.RESIZE_LEFT -> DragMode.RESIZE_LEFT
        LayerTransformMath.StageHandleHit.RESIZE_RIGHT -> DragMode.RESIZE_RIGHT
        LayerTransformMath.StageHandleHit.RESIZE_TOP -> DragMode.RESIZE_TOP
        LayerTransformMath.StageHandleHit.RESIZE_BOTTOM -> DragMode.RESIZE_BOTTOM
        LayerTransformMath.StageHandleHit.ROTATE -> DragMode.ROTATE
    }
}

internal fun CanvasStageView.isPointNearLayerImpl(l: CanvasLayer, px: Float, py: Float, pad: Float): Boolean {
    val dx = px - l.x
    val dy = py - l.y
    val rad = -l.rotation * PI / 180.0
    val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
    val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
    val perspPts = when (l) {
        is TextLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
        is ShapeLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
        is ImageLayer -> if (l.perspectiveEnabled && l.perspectivePoints.size == 4) l.perspectivePoints else null
        else -> null
    }
    if (perspPts != null) {
        for (q in 0..3) {
            tempHitQuadXY[q * 2] = (perspPts[q].x - 0.5f) * l.width
            tempHitQuadXY[q * 2 + 1] = (perspPts[q].y - 0.5f) * l.height
        }
        return LayerTransformMath.isPointInExpandedQuad(lx, ly, tempHitQuadXY, pad)
    } else if (l is BezierLayer && l.anchors.isNotEmpty()) {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (a in l.anchors) {
            val ax0 = (a.x - 0.5f) * l.width
            val ay0 = (a.y - 0.5f) * l.height
            minX = min(minX, ax0); maxX = max(maxX, ax0)
            minY = min(minY, ay0); maxY = max(maxY, ay0)

            val ax1 = (a.ctrlInX - 0.5f) * l.width
            val ay1 = (a.ctrlInY - 0.5f) * l.height
            minX = min(minX, ax1); maxX = max(maxX, ax1)
            minY = min(minY, ay1); maxY = max(maxY, ay1)

            val ax2 = (a.ctrlOutX - 0.5f) * l.width
            val ay2 = (a.ctrlOutY - 0.5f) * l.height
            minX = min(minX, ax2); maxX = max(maxX, ax2)
            minY = min(minY, ay2); maxY = max(maxY, ay2)
        }
        val bPad = max(pad + l.stroke.width * 0.5f, 24f / baseScale)
        return lx in (minX - bPad)..(maxX + bPad) && ly in (minY - bPad)..(maxY + bPad)
    } else {
        val vb = LayerTransformMath.computeLayerLocalVisualBounds(l)
        return lx in (vb.left - pad)..(vb.right + pad) && ly in (vb.top - pad)..(vb.bottom + pad)
    }
}

internal fun CanvasStageView.hitTestLayerImpl(px: Float, py: Float, preferIds: Set<String> = emptySet()): CanvasLayer? {
    val gMap = project.groupMap()
    if (preferIds.isNotEmpty()) {
        val activePad = max(18f / baseScale, 14f)
        for (i in project.layers.indices.reversed()) {
            val l = project.layers[i]
            if (l.id !in preferIds) continue
            if (!LayerTransformMath.isLayerSelectableOnArtboard(
                    project.isLayerEffectivelyHidden(l, gMap),
                    project.isLayerEffectivelyLocked(l, gMap)
                )
            ) continue
            if (isPointNearLayer(l, px, py, activePad)) return l
        }
    }
    val pad = max(14f / baseScale, 10f)
    for (i in project.layers.indices.reversed()) {
        val l = project.layers[i]
        if (!LayerTransformMath.isLayerSelectableOnArtboard(
                project.isLayerEffectivelyHidden(l, gMap),
                project.isLayerEffectivelyLocked(l, gMap)
            )
        ) continue
        if (isPointNearLayer(l, px, py, pad)) return l
    }
    return null
}

