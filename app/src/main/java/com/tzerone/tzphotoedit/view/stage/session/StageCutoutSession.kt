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
import com.tzerone.tzphotoedit.view.CanvasStageView.CutoutCommitResult

internal fun CanvasStageView.syncCutoutAntsLoopImpl() {
    val needsAnim = isAttachedToWindow &&
        toolMode == StageToolMode.CUTOUT &&
        (cutoutSession?.hasMask == true || cutoutPolyPts.isNotEmpty() || cutoutDragStartBmp != null)
    if (needsAnim && !cutoutAntsRunning) {
        cutoutAntsRunning = true
        removeCallbacks(cutoutAntsRunnable)
        postDelayed(cutoutAntsRunnable, 45L)
    } else if (!needsAnim && cutoutAntsRunning) {
        cutoutAntsRunning = false
        removeCallbacks(cutoutAntsRunnable)
    }
}

internal fun CanvasStageView.trimCutoutStackImpl(stack: ArrayDeque<CutoutEngine.CutoutUndoSnapshot>) {
    val maxBytes = 48L * 1024L * 1024L
    var totalBytes = 0L
    for (s in stack) {
        totalBytes += s.estimatedBytes()
    }
    while (stack.size > 20 || (stack.size > 1 && totalBytes > maxBytes)) {
        val removed = stack.removeFirst()
        totalBytes -= removed.estimatedBytes()
    }
}

internal fun CanvasStageView.pushCutoutUndoSnapshotImpl() {
    val sess = cutoutSession ?: return
    val snap = CutoutEngine.captureSnapshot(sess) ?: return
    cutoutUndoStack.addLast(snap)
    trimCutoutStack(cutoutUndoStack)
    cutoutRedoStack.clear()
}

internal fun CanvasStageView.canUndoCutoutImpl(): Boolean = cutoutUndoStack.isNotEmpty()
internal fun CanvasStageView.canRedoCutoutImpl(): Boolean = cutoutRedoStack.isNotEmpty()

internal fun CanvasStageView.undoCutoutStepImpl(): Boolean {
    val sess = cutoutSession ?: return false
    val snap = if (cutoutUndoStack.isNotEmpty()) cutoutUndoStack.removeLast() else return false
    CutoutEngine.captureSnapshot(sess)?.let {
        cutoutRedoStack.addLast(it)
        trimCutoutStack(cutoutRedoStack)
    }
    if (!CutoutEngine.restoreSnapshot(sess, snap)) return false
    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
    syncCutoutAntsLoop()
    invalidate()
    return true
}

internal fun CanvasStageView.redoCutoutStepImpl(): Boolean {
    val sess = cutoutSession ?: return false
    val snap = if (cutoutRedoStack.isNotEmpty()) cutoutRedoStack.removeLast() else return false
    CutoutEngine.captureSnapshot(sess)?.let {
        cutoutUndoStack.addLast(it)
        trimCutoutStack(cutoutUndoStack)
    }
    if (!CutoutEngine.restoreSnapshot(sess, snap)) return false
    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
    syncCutoutAntsLoop()
    invalidate()
    return true
}

internal fun CanvasStageView.hasCutoutSessionImpl(): Boolean = cutoutSession != null

internal fun CanvasStageView.initCutoutImpl(layer: ImageLayer): Boolean {
    clearCutoutState()
    val loaded = PixelLabRenderer.loadHighResBitmap(context, layer.uriString, 4096) ?: return false
    cutoutTargetLayerId = layer.id
    cutoutOverlayVisible = true
    val sess = try {
        CutoutEngine.createSession(loaded)
    } catch (_: OutOfMemoryError) {
        PixelLabRenderer.trimMemoryCritical()
        null
    }
    if (!loaded.isRecycled) loaded.recycle()
    if (sess == null) {
        cutoutTargetLayerId = null
        return false
    }
    // Allow cutout selections freely anywhere on the layer, including parts extending outside the artboard
    sess.canvasAllowedMask = null
    cutoutSession = sess
    cutoutFeather = 0
    cutoutExpand = 0
    cutoutSmooth = 0
    cutoutContrast = 0
    cutoutPolyPts.clear()
    cutoutUndoStack.clear()
    cutoutRedoStack.clear()
    onPolygonPointsChanged?.invoke(0)
    onCutoutStateChanged?.invoke(false, false)
    syncCutoutAntsLoop()
    invalidate()
    onCutoutSessionReady?.invoke()
    return true
}

internal fun CanvasStageView.initCutoutAsyncImpl(layer: ImageLayer, onComplete: (Boolean) -> Unit) {
    clearCutoutState()
    val gen = cutoutJobGen.incrementAndGet()
    val appCtx = context.applicationContext
    cutoutTargetLayerId = layer.id
    cutoutOverlayVisible = true
    cutoutFeather = 0
    cutoutExpand = 0
    cutoutSmooth = 0
    cutoutContrast = 0
    cutoutPolyPts.clear()
    cutoutUndoStack.clear()
    cutoutRedoStack.clear()
    onPolygonPointsChanged?.invoke(0)
    onCutoutStateChanged?.invoke(false, false)
    RenderCacheManager.ioExecutor.execute {
        try {
            if (cutoutJobGen.get() != gen) return@execute
            var loaded: Bitmap? = null
            var sess: CutoutEngine.CutoutSession? = null
            try {
                loaded = PixelLabRenderer.loadHighResBitmap(appCtx, layer.uriString, 4096)
                if (loaded != null && cutoutJobGen.get() == gen) {
                    sess = try {
                        CutoutEngine.createSession(loaded)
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
                if (cutoutJobGen.get() != gen || !isAttachedToWindow || cutoutTargetLayerId != layer.id) {
                    created?.recycle()
                    return@postMain
                }
                if (created == null) {
                    cutoutTargetLayerId = null
                    onComplete(false)
                    return@postMain
                }
                created.canvasAllowedMask = null
                cutoutSession = created
                syncCutoutAntsLoop()
                invalidate()
                onComplete(true)
                onCutoutSessionReady?.invoke()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.hasCutoutSelectionImpl(): Boolean = cutoutSession?.hasMask == true
internal fun CanvasStageView.hasCutoutImageChangesImpl(): Boolean = cutoutSession?.hasImageChanges == true
internal fun CanvasStageView.cutoutPolyPointCountImpl(): Int = cutoutPolyPts.size

internal fun CanvasStageView.applyPendingCutoutModifiersImpl(sess: CutoutEngine.CutoutSession) {
    if (cutoutFeather > 0 || cutoutExpand != 0 || cutoutSmooth > 0 || cutoutContrast > 0) {
        CutoutEngine.applyMaskModifiers(sess, cutoutFeather, cutoutExpand, cutoutSmooth, cutoutContrast)
    }
}

internal fun CanvasStageView.closePolygonCutoutSelectionImpl(pushUndo: Boolean = true): Boolean {
    val sess = cutoutSession ?: return false
    if (cutoutPolyPts.size < 3) return false
    if (pushUndo) pushCutoutUndoSnapshot()
    val pts = cutoutPolyPts.toList()
    cutoutPolyPts.clear()
    onPolygonPointsChanged?.invoke(0)
    CutoutEngine.applyPathSelection(sess, cutoutOp) { c, p ->
        val path = Path().apply { fillType = Path.FillType.WINDING }
        path.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
        path.close()
        c.drawPath(path, p)
    }
    applyPendingCutoutModifiers(sess)
    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
    syncCutoutAntsLoop()
    invalidate()
    return true
}

internal fun CanvasStageView.ensurePendingPolygonClosedIfReadyImpl(): Boolean {
    if (cutoutMode == CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.size >= 3) {
        return closePolygonCutoutSelection(pushUndo = false)
    }
    return false
}

internal fun CanvasStageView.clearPolygonPointsImpl() {
    if (cutoutPolyPts.isNotEmpty()) {
        cutoutPolyPts.clear()
        onPolygonPointsChanged?.invoke(0)
        syncCutoutAntsLoop()
        invalidate()
    }
}

internal fun CanvasStageView.setCutoutRubylithOverlayImpl(enabled: Boolean) {
    val sess = cutoutSession ?: return
    if (sess.rubylithOverlay != enabled) {
        sess.rubylithOverlay = enabled
        sess.updateOverlay()
        invalidate()
    }
}

/**
 * Runs automatic subject detection & background removal off the main thread using the
 * embedded `u2netp.pth` model (falling back cleanly to heuristic auto-subject if unavailable).
 *
 * @param applyTransparentNow When true, projects the mask directly onto `workBmp` so the
 *   background becomes transparent immediately while keeping `session.mask` fully editable
 *   with manual Erase / Restore brushes and a toggleable mask overlay.
 * @param onComplete Callback `(success: Boolean, usedNeuralModel: Boolean)` invoked on UI thread.
 */
internal fun CanvasStageView.runAutoBgRemovalImpl(
        applyTransparentNow: Boolean = true,
        onStart: (() -> Unit)? = null,
    onComplete: ((Boolean, Boolean) -> Unit)? = null
) {
    val sess = cutoutSession ?: run {
        onComplete?.invoke(false, false)
        return
    }
    val targetLayerId = cutoutTargetLayerId
    val gen = cutoutJobGen.incrementAndGet()
    isAutoBgRunning = true
    onStart?.invoke()

    val sw = sess.w
    val sh = sess.h
    val srcCopy: Bitmap? = runCatching {
        val base = if (!sess.initialBmp.isRecycled) sess.initialBmp else sess.workBmp
        base.copy(Bitmap.Config.ARGB_8888, false)
    }.getOrNull()
    val pxCopy: IntArray? = if (srcCopy == null) runCatching { sess.getInitialPixels().copyOf() }.getOrNull() else null
    val appCtx = context.applicationContext

    RenderCacheManager.ioExecutor.execute {
        try {
            val cancelCheck = { cutoutJobGen.get() != gen }
            var usedNeural = false
            var resultMask: ByteArray? = null
            try {
                if (srcCopy != null && !cancelCheck()) {
                    val neural = com.tzerone.tzphotoedit.engine.U2NetpEngine.segmentSubjectMask(
                        context = appCtx,
                        src = srcCopy,
                        isCancelled = cancelCheck
                    )
                    if (neural != null && neural.size == sw * sh) {
                        var nonZero = 0
                        for (b in neural) {
                            if ((b.toInt() and 0xFF) > 20) nonZero++
                        }
                        // Ensure mask is meaningful (not completely blank)
                        if (nonZero > (sw * sh) / 500) {
                            resultMask = neural
                            usedNeural = true
                        }
                    }
                }
                if (resultMask == null && !cancelCheck()) {
                    val fallbackPx = pxCopy ?: IntArray(sw * sh).also { buf ->
                        srcCopy?.getPixels(buf, 0, sw, 0, 0, sw, sh)
                    }
                    resultMask = CutoutEngine.computeAutoSubjectMask(
                        pixels = fallbackPx,
                        existingMask = ByteArray(sw * sh),
                        w = sw,
                        h = sh,
                        tapX = sw / 2,
                        tapY = sh / 2,
                        tolerance = 42,
                        op = CutoutEngine.SelectionOp.NEW,
                        allowedMask = sess.canvasAllowedMask,
                        isCancelled = cancelCheck
                    )
                }
            } finally {
                if (srcCopy != null && !srcCopy.isRecycled) srcCopy.recycle()
            }

            if (cancelCheck()) {
                post {
                    if (cutoutJobGen.get() == gen) isAutoBgRunning = false
                }
                return@execute
            }

            val finalMask = resultMask
            post {
                isAutoBgRunning = false
                if (cutoutJobGen.get() != gen || cutoutSession !== sess || cutoutTargetLayerId != targetLayerId) {
                    return@post
                }
                if (finalMask == null || finalMask.size != sess.mask.size) {
                    onComplete?.invoke(false, usedNeural)
                    return@post
                }
                pushCutoutUndoSnapshot()
                System.arraycopy(finalMask, 0, sess.mask, 0, finalMask.size)
                sess.snapshotBaseMask()
                applyPendingCutoutModifiers(sess)
                sess.rubylithOverlay = applyTransparentNow
                cutoutLiveBgRemoval = applyTransparentNow
                if (applyTransparentNow) {
                    CutoutEngine.applyMaskDirectlyToWorkBmp(sess)
                } else {
                    sess.updateOverlay()
                }
                onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                syncCutoutAntsLoop()
                invalidate()
                onComplete?.invoke(true, usedNeural)
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.invertCutoutSelectionImpl() {
    val sess = cutoutSession ?: return
    val closedPending = ensurePendingPolygonClosedIfReady()
    if (!sess.hasMask && !closedPending && !cutoutLiveBgRemoval) return
    pushCutoutUndoSnapshot()
    CutoutEngine.invertSelection(sess)
    if (cutoutLiveBgRemoval) {
        CutoutEngine.applyMaskDirectlyToWorkBmp(sess)
    }
    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
    syncCutoutAntsLoop()
    invalidate()
}

internal fun CanvasStageView.clearCutoutSelectionImpl() {
    val sess = cutoutSession ?: return
    cutoutJobGen.incrementAndGet()
    if (sess.hasMask) pushCutoutUndoSnapshot()
    cutoutPolyPts.clear()
    onPolygonPointsChanged?.invoke(0)
    sess.clearMask()
    lastColorRangeX = -1
    lastColorRangeY = -1
    lastColorRangeBaseMask = null
    onCutoutStateChanged?.invoke(false, sess.hasImageChanges)
    syncCutoutAntsLoop()
    invalidate()
}

internal fun CanvasStageView.hasColorRangeSampleImpl(): Boolean = lastColorRangeX >= 0 && lastColorRangeBaseMask != null && cutoutSession != null

internal fun CanvasStageView.updateColorRangeToleranceLiveImpl(newTolerance: Int) {
    val tolSnap = newTolerance.coerceIn(1, 200)
    cutoutTolerance = tolSnap
    val sess = cutoutSession ?: return
    if (cutoutMode != CutoutEngine.CutoutMode.COLOR_RANGE) return
    val baseMask = lastColorRangeBaseMask ?: return
    val tx = lastColorRangeX
    val ty = lastColorRangeY
    if (tx !in 0 until sess.w || ty !in 0 until sess.h) return
    if (baseMask.size != sess.w * sess.h) return

    val gen = cutoutJobGen.incrementAndGet()
    val opSnap = lastColorRangeOp
    val targetLayerId = cutoutTargetLayerId
    val pxCopy: IntArray
    val baseCopy: ByteArray
    try {
        pxCopy = sess.pixels.copyOf()
        baseCopy = baseMask.copyOf()
    } catch (_: OutOfMemoryError) {
        PixelLabRenderer.trimMemoryCritical()
        return
    }
    val allowed = sess.canvasAllowedMask
    val sw = sess.w
    val sh = sess.h
    RenderCacheManager.ioExecutor.execute {
        try {
            val cancelCheck = { cutoutJobGen.get() != gen }
            val resultMask = CutoutEngine.computeColorRangeMask(
                pxCopy, baseCopy, sw, sh, tx, ty, tolSnap, opSnap, allowed, cancelCheck
            ) ?: return@execute
            if (cancelCheck()) return@execute
            post {
                if (cutoutJobGen.get() != gen || cutoutSession !== sess || cutoutTargetLayerId != targetLayerId) {
                    return@post
                }
                CutoutEngine.applyComputedMask(sess, resultMask)
                applyPendingCutoutModifiers(sess)
                onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                syncCutoutAntsLoop()
                invalidate()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.updateCutoutModifiersImpl(
        featherPx: Int = cutoutFeather,
        expandPx: Int = cutoutExpand,
        smoothPx: Int = cutoutSmooth,
        contrastPct: Int = cutoutContrast
    ) {
    cutoutFeather = featherPx
    cutoutExpand = expandPx
    cutoutSmooth = smoothPx
    cutoutContrast = contrastPct
    val sess = cutoutSession ?: return
    if (sess.hasMask || cutoutLiveBgRemoval) {
        CutoutEngine.applyMaskModifiers(sess, featherPx, expandPx, smoothPx, contrastPct)
        if (cutoutLiveBgRemoval) {
            CutoutEngine.applyMaskDirectlyToWorkBmp(sess)
        }
        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
        syncCutoutAntsLoop()
        invalidate()
    }
}

internal fun CanvasStageView.keepInsideCutoutImpl(): Boolean {
    val sess = cutoutSession ?: return false
    pushCutoutUndoSnapshot()
    ensurePendingPolygonClosedIfReady()
    val ok = CutoutEngine.keepInsideSelection(sess)
    if (ok) {
        onCutoutStateChanged?.invoke(false, true)
        syncCutoutAntsLoop()
        invalidate()
    } else if (cutoutUndoStack.isNotEmpty()) {
        cutoutUndoStack.removeLast()
    }
    return ok
}

internal fun CanvasStageView.eraseInsideCutoutImpl(): Boolean {
    val sess = cutoutSession ?: return false
    pushCutoutUndoSnapshot()
    ensurePendingPolygonClosedIfReady()
    val ok = CutoutEngine.eraseInsideSelection(sess)
    if (ok) {
        onCutoutStateChanged?.invoke(false, true)
        syncCutoutAntsLoop()
        invalidate()
    } else if (cutoutUndoStack.isNotEmpty()) {
        cutoutUndoStack.removeLast()
    }
    return ok
}

internal fun CanvasStageView.extractCutoutAsNewImageLayerImpl(offsetPx: Float = 24f): ImageLayer? {
    val sess = cutoutSession ?: return null
    val layer = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer ?: return null
    if (cutoutMode == CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.size >= 3) {
        closePolygonCutoutSelection(pushUndo = true)
    }
    val (cropped, r) = CutoutEngine.extractSelectionWithBounds(sess) ?: return null
    val path = CutoutEngine.saveExactBitmap(context, cropped, "cutout_extract")
    if (!cropped.isRecycled) cropped.recycle()
    if (path == null) return null

    val bw = sess.w.coerceAtLeast(1).toFloat()
    val bh = sess.h.coerceAtLeast(1).toFloat()
    val u = (r.left + r.width() * 0.5f) / bw
    val v = (r.top + r.height() * 0.5f) / bh
    val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
    val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
    val rad = layer.rotation * PI / 180.0
    val dx = (lx * cos(rad) - ly * sin(rad)).toFloat()
    val dy = (lx * sin(rad) + ly * cos(rad)).toFloat()

    return ImageLayer(
        id = "cut_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name = "${layer.name} Cutout",
        x = layer.x + dx + offsetPx,
        y = layer.y + dy + offsetPx,
        width = max(16f, (r.width() / bw) * layer.width),
        height = max(16f, (r.height() / bh) * layer.height),
        rotation = layer.rotation,
        flipH = layer.flipH,
        flipV = layer.flipV,
        uriString = path
    )
}

internal fun CanvasStageView.cutToNewImageLayerImpl(): ImageLayer? {
    val sess = cutoutSession ?: return null
    if (cutoutMode == CutoutEngine.CutoutMode.POLYGON && cutoutPolyPts.size >= 3) {
        closePolygonCutoutSelection(pushUndo = true)
    }
    val extracted = extractCutoutAsNewImageLayer(offsetPx = 0f) ?: return null
    pushCutoutUndoSnapshot()
    CutoutEngine.eraseInsideSelection(sess)
    onCutoutStateChanged?.invoke(false, true)
    syncCutoutAntsLoop()
    invalidate()
    return extracted
}

internal fun CanvasStageView.resetCutoutImpl() {
    val sess = cutoutSession ?: return
    cutoutJobGen.incrementAndGet()
    pushCutoutUndoSnapshot()
    cutoutPolyPts.clear()
    onPolygonPointsChanged?.invoke(0)
    CutoutEngine.resetSession(sess)
    onCutoutStateChanged?.invoke(false, false)
    syncCutoutAntsLoop()
    invalidate()
}

internal fun CanvasStageView.commitCutoutImpl(): CutoutCommitResult? {
    val sess = cutoutSession
    val layer = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer
    val res = if (sess != null && layer != null && sess.hasImageChanges) {
        val saved = CutoutEngine.saveTrimmedBitmap(context, sess.workBmp, "cutout")
        if (saved != null) {
            val (path, r) = saved
            val bw = sess.w.coerceAtLeast(1).toFloat()
            val bh = sess.h.coerceAtLeast(1).toFloat()
            val u = (r.left + r.width() * 0.5f) / bw
            val v = (r.top + r.height() * 0.5f) / bh
            val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
            val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
            val rad = layer.rotation * PI / 180.0
            val dx = (lx * cos(rad) - ly * sin(rad)).toFloat()
            val dy = (lx * sin(rad) + ly * cos(rad)).toFloat()
            CutoutCommitResult(
                uriString = path,
                newX = layer.x + dx,
                newY = layer.y + dy,
                newW = max(16f, (r.width() / bw) * layer.width),
                newH = max(16f, (r.height() / bh) * layer.height)
            )
        } else null
    } else null
    clearCutoutState()
    return res
}

internal fun CanvasStageView.commitCutoutAsyncImpl(onComplete: (CutoutCommitResult?) -> Unit) {
    val sess = cutoutSession
    val layer = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer
    val appCtx = context.applicationContext

    cutoutJobGen.incrementAndGet()
    removeCallbacks(cutoutAntsRunnable)
    cutoutAntsRunning = false
    cutoutUndoStack.clear()
    cutoutRedoStack.clear()
    cutoutSession = null
    cutoutTargetLayerId = null
    cutoutPolyPts.clear()
    onPolygonPointsChanged?.invoke(0)
    cutoutDragStartBmp = null
    cutoutDragCurBmp = null
    cutoutLastBrushBmp = null
    colorRangeLoupeActive = false
    lastColorRangeX = -1
    lastColorRangeY = -1
    lastColorRangeBaseMask = null
    cutoutOverlayVisible = true
    cutoutLiveBgRemoval = false
    isAutoBgRunning = false
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.CUTOUT) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()

    if (sess == null || layer == null || !sess.hasImageChanges) {
        sess?.recycle()
        onComplete(null)
        return
    }

    RenderCacheManager.ioExecutor.execute {
        try {
            var res: CutoutCommitResult? = null
            try {
                val saved = CutoutEngine.saveTrimmedBitmap(appCtx, sess.workBmp, "cutout")
                if (saved != null) {
                    val (path, r) = saved
                    val bw = sess.w.coerceAtLeast(1).toFloat()
                    val bh = sess.h.coerceAtLeast(1).toFloat()
                    val u = (r.left + r.width() * 0.5f) / bw
                    val v = (r.top + r.height() * 0.5f) / bh
                    val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
                    val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
                    val rad = layer.rotation * PI / 180.0
                    val dx = (lx * cos(rad) - ly * sin(rad)).toFloat()
                    val dy = (lx * sin(rad) + ly * cos(rad)).toFloat()
                    res = CutoutCommitResult(
                        uriString = path,
                        newX = layer.x + dx,
                        newY = layer.y + dy,
                        newW = max(16f, (r.width() / bw) * layer.width),
                        newH = max(16f, (r.height() / bh) * layer.height)
                    )
                }
            } finally {
                sess.recycle()
            }
            val finalRes = res
            RenderCacheManager.postMain { onComplete(finalRes) }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.clearCutoutStateImpl() {
    cutoutJobGen.incrementAndGet()
    removeCallbacks(cutoutAntsRunnable)
    cutoutAntsRunning = false
    cutoutUndoStack.clear()
    cutoutRedoStack.clear()
    cutoutSession?.recycle()
    cutoutSession = null
    cutoutTargetLayerId = null
    cutoutPolyPts.clear()
    onPolygonPointsChanged?.invoke(0)
    cutoutDragStartBmp = null
    cutoutDragCurBmp = null
    cutoutLastBrushBmp = null
    colorRangeLoupeActive = false
    lastColorRangeX = -1
    lastColorRangeY = -1
    lastColorRangeBaseMask = null
    cutoutOverlayVisible = true
    cutoutLiveBgRemoval = false
    isAutoBgRunning = false
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.CUTOUT) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()
}

