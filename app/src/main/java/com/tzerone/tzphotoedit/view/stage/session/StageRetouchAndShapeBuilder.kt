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
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode
import com.tzerone.tzphotoedit.view.CanvasStageView.DragMode

internal fun CanvasStageView.hasRetouchSessionImpl(): Boolean = retouchSession != null

internal fun CanvasStageView.initRetouchImpl(layer: ImageLayer): Boolean {
    clearRetouchState()
    val loaded = PixelLabRenderer.loadHighResBitmap(context, layer.uriString, 4096) ?: return false
    retouchTargetLayerId = layer.id
    retouchOverlayVisible = true
    retouchDirtyBounds = null
    retouchSession = try {
        RetouchEngine.createSession(loaded)
    } catch (_: OutOfMemoryError) {
        PixelLabRenderer.trimMemoryCritical()
        null
    }
    if (!loaded.isRecycled) loaded.recycle()
    if (retouchSession == null) {
        retouchTargetLayerId = null
        return false
    }
    invalidate()
    return true
}

internal fun CanvasStageView.initRetouchAsyncImpl(layer: ImageLayer, onComplete: (Boolean) -> Unit) {
    clearRetouchState()
    val gen = retouchJobGen.incrementAndGet()
    val appCtx = context.applicationContext
    retouchTargetLayerId = layer.id
    retouchOverlayVisible = true
    retouchDirtyBounds = null
    RenderCacheManager.ioExecutor.execute {
        try {
            if (retouchJobGen.get() != gen) return@execute
            var loaded: Bitmap? = null
            var sess: RetouchEngine.RetouchSession? = null
            try {
                loaded = PixelLabRenderer.loadHighResBitmap(appCtx, layer.uriString, 4096)
                if (loaded != null && retouchJobGen.get() == gen) {
                    sess = try {
                        RetouchEngine.createSession(loaded)
                    } catch (_: OutOfMemoryError) {
                        PixelLabRenderer.trimMemoryCritical()
                        null
                    }
                }
            } finally {
                if (loaded != null && !loaded.isRecycled) loaded.recycle()
            }
            val created = sess
            RenderCacheManager.postMain {
                if (retouchJobGen.get() != gen || !isAttachedToWindow || retouchTargetLayerId != layer.id) {
                    created?.recycle()
                    return@postMain
                }
                if (created == null) {
                    retouchTargetLayerId = null
                    onComplete(false)
                    return@postMain
                }
                retouchSession = created
                invalidate()
                onComplete(true)
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.resetRetouchImpl() {
    retouchSession?.reset()
    retouchDirtyBounds = null
    invalidate()
}

internal fun CanvasStageView.commitRetouchImpl(): String? {
    val sess = retouchSession
    val saved = if (sess != null && sess.hasChanges) {
        RetouchEngine.saveRetouchBitmap(context, sess.workBmp)
    } else null
    clearRetouchState()
    return saved
}

internal fun CanvasStageView.commitRetouchAsyncImpl(onComplete: (String?) -> Unit) {
    val sess = retouchSession
    val appCtx = context.applicationContext
    retouchJobGen.incrementAndGet()
    retouchSession = null
    retouchTargetLayerId = null
    retouchLastBmpPt = null
    retouchDirtyBounds = null
    retouchOverlayVisible = true
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.RETOUCH) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()

    if (sess == null || !sess.hasChanges) {
        sess?.recycle()
        onComplete(null)
        return
    }

    RenderCacheManager.ioExecutor.execute {
        try {
            val saved = try {
                RetouchEngine.saveRetouchBitmap(appCtx, sess.workBmp)
            } finally {
                sess.recycle()
            }
            RenderCacheManager.postMain { onComplete(saved) }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.clearRetouchStateImpl() {
    retouchJobGen.incrementAndGet()
    retouchSession?.recycle()
    retouchSession = null
    retouchTargetLayerId = null
    retouchLastBmpPt = null
    retouchDirtyBounds = null
    retouchOverlayVisible = true
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.RETOUCH) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()
}

internal fun CanvasStageView.reconcilePanAfterArtboardDragImpl() {
    if (!artboardDragFrozen) return
    artboardDragFrozen = false
    val vw = width.toFloat().coerceAtLeast(1f)
    val vh = height.toFloat().coerceAtLeast(1f)
    val ws = project.workspaceBounds()
    val wsW = ws.width.coerceAtLeast(1f) * baseScale
    val wsH = ws.height.coerceAtLeast(1f) * baseScale
    autoFit = false
    panX = artboardDragStageLeft - ((vw - wsW) * 0.5f - ws.left * baseScale)
    panY = artboardDragStageTop - ((vh - wsH) * 0.5f - ws.top * baseScale)
    clampPan()
    notifyZoomChanged()
}

internal fun CanvasStageView.updateStageMetricsImpl() {
    if (artboardDragFrozen && (dragMode == DragMode.MOVE_ARTBOARD || dragMode == DragMode.RESIZE_ARTBOARD)) {
        baseScale = artboardDragBaseScale
        stageLeft = artboardDragStageLeft
        stageTop = artboardDragStageTop
        return
    }
    val vw = width.toFloat().coerceAtLeast(1f)
    val vh = height.toFloat().coerceAtLeast(1f)
    baseScale = CropZoomMath.clampZoom(zoom)
    val ws = project.workspaceBounds()
    val wsW = ws.width.coerceAtLeast(1f) * baseScale
    val wsH = ws.height.coerceAtLeast(1f) * baseScale
    stageLeft = (vw - wsW) * 0.5f - ws.left * baseScale + panX
    stageTop = (vh - wsH) * 0.5f - ws.top * baseScale + panY
}

// ---- Interactive Shape Builder API ----
internal fun CanvasStageView.initShapeBuilderImpl(layers: List<CanvasLayer>): Boolean {
    clearShapeBuilderState()
    val sess = VectorBooleanEngine.ShapeBuilderSession.create(context, project, layers) ?: return false
    shapeBuilderSession = sess
    toolMode = StageToolMode.SHAPE_BUILDER
    onShapeBuilderStateChanged?.invoke()
    invalidate()
    return true
}

internal fun CanvasStageView.getShapeBuilderSessionImpl(): VectorBooleanEngine.ShapeBuilderSession? = shapeBuilderSession

internal fun CanvasStageView.setShapeBuilderModeImpl(mode: ShapeBuilderMode) {
    shapeBuilderSession?.mode = mode
    onShapeBuilderStateChanged?.invoke()
    invalidate()
}

internal fun CanvasStageView.getShapeBuilderModeImpl(): ShapeBuilderMode = shapeBuilderSession?.mode ?: ShapeBuilderMode.MERGE

internal fun CanvasStageView.setShapeBuilderCutStraightImpl(enabled: Boolean) {
    shapeBuilderSession?.let { s ->
        s.cutStraightMode = enabled
        onShapeBuilderStateChanged?.invoke()
        invalidate()
    }
}

internal fun CanvasStageView.isShapeBuilderCutStraightImpl(): Boolean = shapeBuilderSession?.cutStraightMode != false

internal fun CanvasStageView.setShapeBuilderColorImpl(color: Int) {
    shapeBuilderSession?.let { s ->
        s.setColor(color)
        onShapeBuilderStateChanged?.invoke()
        invalidate()
    }
}

internal fun CanvasStageView.getShapeBuilderColorImpl(): Int = shapeBuilderSession?.activeColor ?: Color.WHITE

internal fun CanvasStageView.canUndoShapeBuilderImpl(): Boolean = shapeBuilderSession?.canUndo() == true

internal fun CanvasStageView.undoShapeBuilderImpl(): Boolean {
    val ok = shapeBuilderSession?.undo() == true
    if (ok) {
        onShapeBuilderStateChanged?.invoke()
        invalidate()
    }
    return ok
}

internal fun CanvasStageView.commitShapeBuilderImpl(): Pair<ProjectState, Set<String>>? {
    val sess = shapeBuilderSession ?: return null
    val res = sess.applyToProject(project)
    clearShapeBuilderState()
    return res
}

internal fun CanvasStageView.clearShapeBuilderStateImpl() {
    shapeBuilderSession = null
    if (toolMode == StageToolMode.SHAPE_BUILDER) {
        toolMode = StageToolMode.NORMAL
    }
    onShapeBuilderStateChanged?.invoke()
    invalidate()
}

internal fun CanvasStageView.viewToProjectImpl(vx: Float, vy: Float): Pair<Float, Float> {
    updateStageMetrics()
    val px = (vx - stageLeft) / baseScale
    val py = (vy - stageTop) / baseScale
    return Pair(px, py)
}

internal fun CanvasStageView.projectToLayerNormalizedImpl(layer: CanvasLayer, px: Float, py: Float): DrawPoint {
    val dx = px - layer.x
    val dy = py - layer.y
    val rad = -layer.rotation * PI / 180.0
    val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
    val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
    val nx = (lx / layer.width.coerceAtLeast(1f)) + 0.5f
    val ny = (ly / layer.height.coerceAtLeast(1f)) + 0.5f
    return DrawPoint(nx, ny)
}

