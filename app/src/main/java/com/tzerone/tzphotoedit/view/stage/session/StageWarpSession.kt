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
import com.tzerone.tzphotoedit.view.CanvasStageView.WarpCommitResult
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode

internal fun CanvasStageView.hasWarpSessionImpl(): Boolean = warpSession != null

internal fun CanvasStageView.initWarpImpl(layer: ImageLayer): Boolean {
    clearWarpState()
    val loaded = PixelLabRenderer.loadHighResBitmap(context, layer.uriString, 4096) ?: return false
    val ab = project.activeArtboard()
    warpMode = WarpEngine.WarpMode.BRUSH
    warpOverlayVisible = true
    warpTargetLayerId = layer.id
    warpSession = try {
        WarpEngine.createSession(
            src = loaded,
            layerW = layer.width,
            layerH = layer.height,
            canvasW = ab.width.toFloat(),
            canvasH = ab.height.toFloat()
        )
    } catch (_: OutOfMemoryError) {
        PixelLabRenderer.trimMemoryCritical()
        null
    }
    if (!loaded.isRecycled) loaded.recycle()
    if (warpSession == null) {
        warpTargetLayerId = null
        return false
    }
    warpHasChanges = false
    invalidate()
    return true
}

internal fun CanvasStageView.initWarpAsyncImpl(layer: ImageLayer, onComplete: (Boolean) -> Unit) {
    clearWarpState()
    val gen = warpJobGen.incrementAndGet()
    val ab = project.activeArtboard()
    val abW = ab.width.toFloat()
    val abH = ab.height.toFloat()
    val appCtx = context.applicationContext
    warpMode = WarpEngine.WarpMode.BRUSH
    warpOverlayVisible = true
    warpTargetLayerId = layer.id
    warpHasChanges = false
    RenderCacheManager.ioExecutor.execute {
        try {
            if (warpJobGen.get() != gen) return@execute
            var loaded: Bitmap? = null
            var sess: WarpEngine.WarpSession? = null
            try {
                loaded = PixelLabRenderer.loadHighResBitmap(appCtx, layer.uriString, 4096)
                if (loaded != null && warpJobGen.get() == gen) {
                    sess = try {
                        WarpEngine.createSession(
                            src = loaded,
                            layerW = layer.width,
                            layerH = layer.height,
                            canvasW = abW,
                            canvasH = abH
                        )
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
                if (warpJobGen.get() != gen || !isAttachedToWindow || warpTargetLayerId != layer.id) {
                    created?.let { s ->
                        if (!s.initialPaddedBmp.isRecycled) s.initialPaddedBmp.recycle()
                        if (!s.workBmp.isRecycled) s.workBmp.recycle()
                        if (!s.paperSrcBmp.isRecycled) s.paperSrcBmp.recycle()
                        s.hiPaperSrcBmp?.let { if (!it.isRecycled) it.recycle() }
                    }
                    return@postMain
                }
                if (created == null) {
                    warpTargetLayerId = null
                    onComplete(false)
                    return@postMain
                }
                warpSession = created
                warpHasChanges = false
                invalidate()
                onComplete(true)
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.switchWarpModeImpl(mode: WarpEngine.WarpMode) {
    val sess = warpSession ?: return
    if (warpMode == mode) return
    if (sess.needsBicubicRefine) {
        WarpEngine.refineDirtyRegionBicubic(sess)
    }
    if (mode == WarpEngine.WarpMode.PAPER) {
        val (sub, rect) = WarpEngine.buildPaperSourceFromWork(sess)
        if (!sess.paperSrcBmp.isRecycled) sess.paperSrcBmp.recycle()
        sess.paperSrcBmp = sub
        sess.imgRectInBmp.set(rect)
        sess.gridPts.clear()
        sess.gridPts.addAll(WarpEngine.createGridForRect(rect))
    } else {
        WarpEngine.snapshotBrushSourceFromWork(sess)
        sess.gridPts.clear()
        sess.gridPts.addAll(WarpEngine.createGridForRect(sess.imgRectInBmp))
    }
    warpMode = mode
    brushIndicatorPt = null
    brushPinLabel = null
    invalidate()
}

internal fun CanvasStageView.switchWarpModeAsyncImpl(mode: WarpEngine.WarpMode, onComplete: (() -> Unit)? = null) {
    val sess = warpSession ?: run {
        onComplete?.invoke()
        return
    }
    if (warpMode == mode) {
        onComplete?.invoke()
        return
    }
    val gen = warpJobGen.incrementAndGet()
    val targetId = warpTargetLayerId
    RenderCacheManager.renderExecutor.execute {
        try {
            if (warpJobGen.get() != gen) return@execute
            if (sess.needsBicubicRefine) {
                WarpEngine.refineDirtyRegionBicubic(sess)
            }
            if (mode == WarpEngine.WarpMode.PAPER) {
                val (sub, rect) = WarpEngine.buildPaperSourceFromWork(sess)
                val grid = WarpEngine.createGridForRect(rect)
                RenderCacheManager.postMain {
                    if (warpJobGen.get() != gen || warpSession !== sess || warpTargetLayerId != targetId) {
                        if (!sub.isRecycled && sub !== sess.paperSrcBmp) sub.recycle()
                        return@postMain
                    }
                    if (!sess.paperSrcBmp.isRecycled && sess.paperSrcBmp !== sub) sess.paperSrcBmp.recycle()
                    sess.paperSrcBmp = sub
                    sess.imgRectInBmp.set(rect)
                    sess.gridPts.clear()
                    sess.gridPts.addAll(grid)
                    warpMode = mode
                    brushIndicatorPt = null
                    brushPinLabel = null
                    invalidate()
                    onComplete?.invoke()
                }
            } else {
                WarpEngine.snapshotBrushSourceFromWork(sess)
                val grid = WarpEngine.createGridForRect(sess.imgRectInBmp)
                RenderCacheManager.postMain {
                    if (warpJobGen.get() != gen || warpSession !== sess || warpTargetLayerId != targetId) {
                        return@postMain
                    }
                    sess.gridPts.clear()
                    sess.gridPts.addAll(grid)
                    warpMode = mode
                    brushIndicatorPt = null
                    brushPinLabel = null
                    invalidate()
                    onComplete?.invoke()
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.showBrushCenterPreviewImpl(diameterPx: Float, label: String? = "${diameterPx.roundToInt()} px") {
    val vw = width.toFloat().coerceAtLeast(1f)
    val vh = height.toFloat().coerceAtLeast(1f)
    val (cx, cy) = viewToProject(vw * 0.5f, vh * 0.5f)
    brushIndicatorPt = DrawPoint(cx, cy)
    brushPinLabel = label
    invalidate()
}

internal fun CanvasStageView.hideBrushCenterPreviewImpl() {
    brushIndicatorPt = null
    brushPinLabel = null
    invalidate()
}

internal fun CanvasStageView.resetWarpImpl() {
    val sess = warpSession ?: return
    val c = Canvas(sess.workBmp)
    c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    c.drawBitmap(sess.initialPaddedBmp, 0f, 0f, null)
    val loaded = warpTargetLayerId?.let { id ->
        project.layers.firstOrNull { it.id == id } as? ImageLayer
    }?.let { PixelLabRenderer.loadHighResBitmap(context, it.uriString, 4096) }
    if (loaded != null) {
        val swLoaded = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            loaded.config == Bitmap.Config.HARDWARE
        ) {
            loaded.copy(Bitmap.Config.ARGB_8888, false).also { if (!loaded.isRecycled) loaded.recycle() }
        } else {
            loaded
        }
        val imgW = (sess.origLayerW * (sess.workBmp.width / sess.paddedCanvasW)).roundToInt().coerceAtLeast(8)
        val imgH = (sess.origLayerH * (sess.workBmp.height / sess.paddedCanvasH)).roundToInt().coerceAtLeast(8)
        val left = (sess.workBmp.width - imgW) * 0.5f
        val top = (sess.workBmp.height - imgH) * 0.5f
        sess.imgRectInBmp.set(left, top, left + imgW, top + imgH)
        if (!sess.paperSrcBmp.isRecycled) sess.paperSrcBmp.recycle()
        sess.paperSrcBmp = try {
            Bitmap.createScaledBitmap(swLoaded, imgW, imgH, true)
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
            try {
                Bitmap.createScaledBitmap(swLoaded, (imgW / 2).coerceAtLeast(8), (imgH / 2).coerceAtLeast(8), true)
            } catch (_: OutOfMemoryError) {
                Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            }
        }
        sess.hiPaperSrcBmp?.let { if (!it.isRecycled && it !== swLoaded) it.recycle() }
        sess.hiPaperSrcBmp = swLoaded
        val hw = swLoaded.width.coerceAtLeast(1)
        val hh = swLoaded.height.coerceAtLeast(1)
        val newOrig = IntArray(hw * hh)
        swLoaded.getPixels(newOrig, 0, hw, 0, 0, hw, hh)
        sess.origSrcPixels = newOrig
        sess.origSrcW = hw
        sess.origSrcH = hh
    }
    WarpEngine.resetBrushSession(sess)
    sess.gridPts.clear()
    sess.gridPts.addAll(WarpEngine.createGridForRect(sess.imgRectInBmp))
    warpHasChanges = false
    invalidate()
}

internal fun CanvasStageView.resetWarpAsyncImpl(onComplete: (() -> Unit)? = null) {
    val sess = warpSession ?: run {
        onComplete?.invoke()
        return
    }
    val gen = warpJobGen.incrementAndGet()
    val targetId = warpTargetLayerId
    val layer = targetId?.let { id -> project.layers.firstOrNull { it.id == id } as? ImageLayer }
    val appCtx = context.applicationContext
    val imgW = (sess.origLayerW * (sess.workBmp.width / sess.paddedCanvasW)).roundToInt().coerceAtLeast(8)
    val imgH = (sess.origLayerH * (sess.workBmp.height / sess.paddedCanvasH)).roundToInt().coerceAtLeast(8)
    val left = (sess.workBmp.width - imgW) * 0.5f
    val top = (sess.workBmp.height - imgH) * 0.5f
    RenderCacheManager.ioExecutor.execute {
        try {
            if (warpJobGen.get() != gen) return@execute
            var swLoaded: Bitmap? = null
            var newPaper: Bitmap? = null
            var newOrig: IntArray? = null
            var hw = 0
            var hh = 0
            if (layer != null) {
                val loaded = PixelLabRenderer.loadHighResBitmap(appCtx, layer.uriString, 4096)
                if (loaded != null) {
                    swLoaded = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                        loaded.config == Bitmap.Config.HARDWARE
                    ) {
                        loaded.copy(Bitmap.Config.ARGB_8888, false).also { if (!loaded.isRecycled) loaded.recycle() }
                    } else {
                        loaded
                    }
                    newPaper = try {
                        Bitmap.createScaledBitmap(swLoaded, imgW, imgH, true)
                    } catch (_: OutOfMemoryError) {
                        PixelLabRenderer.trimMemoryCritical()
                        try {
                            Bitmap.createScaledBitmap(swLoaded, (imgW / 2).coerceAtLeast(8), (imgH / 2).coerceAtLeast(8), true)
                        } catch (_: OutOfMemoryError) {
                            Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                        }
                    }
                    hw = swLoaded.width.coerceAtLeast(1)
                    hh = swLoaded.height.coerceAtLeast(1)
                    newOrig = IntArray(hw * hh).also { buf ->
                        swLoaded.getPixels(buf, 0, hw, 0, 0, hw, hh)
                    }
                }
            }
            RenderCacheManager.postMain {
                if (warpJobGen.get() != gen || warpSession !== sess || warpTargetLayerId != targetId || sess.workBmp.isRecycled) {
                    if (newPaper != null && !newPaper.isRecycled && newPaper !== sess.paperSrcBmp) newPaper.recycle()
                    if (swLoaded != null && !swLoaded.isRecycled && swLoaded !== newPaper && swLoaded !== sess.hiPaperSrcBmp) swLoaded.recycle()
                    return@postMain
                }
                val c = Canvas(sess.workBmp)
                c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                c.drawBitmap(sess.initialPaddedBmp, 0f, 0f, null)
                if (swLoaded != null && newPaper != null && newOrig != null) {
                    sess.imgRectInBmp.set(left, top, left + imgW, top + imgH)
                    if (!sess.paperSrcBmp.isRecycled && sess.paperSrcBmp !== newPaper) sess.paperSrcBmp.recycle()
                    sess.paperSrcBmp = newPaper
                    sess.hiPaperSrcBmp?.let { if (!it.isRecycled && it !== swLoaded) it.recycle() }
                    sess.hiPaperSrcBmp = swLoaded
                    sess.origSrcPixels = newOrig
                    sess.origSrcW = hw
                    sess.origSrcH = hh
                }
                WarpEngine.resetBrushSession(sess)
                sess.gridPts.clear()
                sess.gridPts.addAll(WarpEngine.createGridForRect(sess.imgRectInBmp))
                warpHasChanges = false
                invalidate()
                onComplete?.invoke()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.commitWarpImpl(): WarpCommitResult? {
    val sess = warpSession
    val targetId = warpTargetLayerId
    val layer = project.layers.firstOrNull { it.id == targetId } as? ImageLayer
    val changed = warpHasChanges
    val result = if (changed && sess != null && layer != null && !sess.workBmp.isRecycled) {
        if (sess.needsBicubicRefine) {
            WarpEngine.refineDirtyRegionBicubic(sess)
        }
        val trimmed = WarpEngine.trimAndMeasureResult(sess, layer.flipH, layer.flipV, layer.rotation)
        val path = WarpEngine.saveWarpedBitmap(context, trimmed.trimmedBmp)
        if (!trimmed.trimmedBmp.isRecycled) trimmed.trimmedBmp.recycle()
        if (path != null) {
            WarpCommitResult(
                uriString = path,
                newX = layer.x + trimmed.centerOffsetCanvasX,
                newY = layer.y + trimmed.centerOffsetCanvasY,
                newW = trimmed.newCanvasW,
                newH = trimmed.newCanvasH
            )
        } else null
    } else null
    clearWarpState()
    return result
}

internal fun CanvasStageView.commitWarpAsyncImpl(onComplete: (WarpCommitResult?) -> Unit) {
    val sess = warpSession
    val targetId = warpTargetLayerId
    val layer = project.layers.firstOrNull { it.id == targetId } as? ImageLayer
    val changed = warpHasChanges
    val appCtx = context.applicationContext

    warpJobGen.incrementAndGet()
    warpSession = null
    warpTargetLayerId = null
    warpActiveVertex = -1
    warpLastBmpPt = null
    warpHasChanges = false
    warpOverlayVisible = true
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.WARP) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()

    if (!changed || sess == null || layer == null || sess.workBmp.isRecycled) {
        sess?.let { s ->
            if (!s.initialPaddedBmp.isRecycled) s.initialPaddedBmp.recycle()
            if (!s.workBmp.isRecycled) s.workBmp.recycle()
            if (!s.paperSrcBmp.isRecycled) s.paperSrcBmp.recycle()
            s.hiPaperSrcBmp?.let { if (!it.isRecycled) it.recycle() }
        }
        onComplete(null)
        return
    }

    RenderCacheManager.ioExecutor.execute {
        try {
            var res: WarpCommitResult? = null
            try {
                if (sess.needsBicubicRefine) {
                    WarpEngine.refineDirtyRegionBicubic(sess)
                }
                val trimmed = WarpEngine.trimAndMeasureResult(sess, layer.flipH, layer.flipV, layer.rotation)
                val path = WarpEngine.saveWarpedBitmap(appCtx, trimmed.trimmedBmp)
                if (!trimmed.trimmedBmp.isRecycled) trimmed.trimmedBmp.recycle()
                if (path != null) {
                    res = WarpCommitResult(
                        uriString = path,
                        newX = layer.x + trimmed.centerOffsetCanvasX,
                        newY = layer.y + trimmed.centerOffsetCanvasY,
                        newW = trimmed.newCanvasW,
                        newH = trimmed.newCanvasH
                    )
                }
            } finally {
                if (!sess.initialPaddedBmp.isRecycled) sess.initialPaddedBmp.recycle()
                if (!sess.workBmp.isRecycled) sess.workBmp.recycle()
                if (!sess.paperSrcBmp.isRecycled) sess.paperSrcBmp.recycle()
                sess.hiPaperSrcBmp?.let { if (!it.isRecycled) it.recycle() }
            }
            val finalRes = res
            RenderCacheManager.postMain { onComplete(finalRes) }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.clearWarpStateImpl() {
    warpJobGen.incrementAndGet()
    warpSession?.let { s ->
        if (!s.initialPaddedBmp.isRecycled) s.initialPaddedBmp.recycle()
        if (!s.workBmp.isRecycled) s.workBmp.recycle()
        if (!s.paperSrcBmp.isRecycled) s.paperSrcBmp.recycle()
        s.hiPaperSrcBmp?.let { if (!it.isRecycled) it.recycle() }
    }
    warpSession = null
    warpTargetLayerId = null
    warpActiveVertex = -1
    warpLastBmpPt = null
    warpHasChanges = false
    warpOverlayVisible = true
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.WARP) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()
}

// ---- Cutout Session API ----
