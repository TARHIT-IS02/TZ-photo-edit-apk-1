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

internal fun CanvasStageView.canvasToCutoutBmpImpl(layer: ImageLayer, sess: CutoutEngine.CutoutSession, px: Float, py: Float): PointF {
    val np = projectToLayerNormalized(layer, px, py)
    val u = if (layer.flipH) 1f - np.x else np.x
    val v = if (layer.flipV) 1f - np.y else np.y
    return PointF(u * sess.w.toFloat(), v * sess.h.toFloat())
}

internal fun CanvasStageView.maybeSnapProjectPointImpl(px: Float, py: Float): Pair<Float, Float> {
    if (!advancedGridTool || !grid.snap) {
        onActiveSnapGuidesChanged?.invoke(null, null)
        return px to py
    }
    val ab = project.activeArtboard()
    val sd = SnapEngine.snapPoint(
        x = px - ab.x,
        y = py - ab.y,
        canvasWidth = ab.width.toFloat(),
        canvasHeight = ab.height.toFloat(),
        gridEnabled = grid.enabled,
        gridSize = grid.size,
        zoom = baseScale,
        magneticFieldPx = grid.magneticField,
        snapStrengthPct = grid.snapStrength,
        showGuides = grid.showGuides,
        vGuidesNorm = grid.vGuides,
        hGuidesNorm = grid.hGuides
    )
    onActiveSnapGuidesChanged?.invoke(sd.guideX, sd.guideY)
    return (px + sd.dx) to (py + sd.dy)
}

internal fun CanvasStageView.handleCutoutTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer ?: return
    val sess = cutoutSession ?: return
    val shouldSnapCutout = advancedGridTool && grid.snap && (
        cutoutMode == CutoutEngine.CutoutMode.RECT ||
            cutoutMode == CutoutEngine.CutoutMode.ELLIPSE ||
            cutoutMode == CutoutEngine.CutoutMode.POLYGON
        )
    val (spx, spy) = if (shouldSnapCutout) maybeSnapProjectPoint(px, py) else (px to py)
    val bp = canvasToCutoutBmp(sel, sess, spx, spy)

    when (cutoutMode) {
        CutoutEngine.CutoutMode.LASSO -> {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cutoutPolyPts.clear()
                    cutoutPolyPts.add(bp)
                    onPolygonPointsChanged?.invoke(1)
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val last = cutoutPolyPts.lastOrNull()
                    if (last == null || hypot(bp.x - last.x, bp.y - last.y) >= 0.5f) {
                        cutoutPolyPts.add(bp)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val last = cutoutPolyPts.lastOrNull()
                    if (last == null || hypot(bp.x - last.x, bp.y - last.y) >= 0.25f) {
                        cutoutPolyPts.add(bp)
                    }
                    if (cutoutPolyPts.size >= 3) {
                        pushCutoutUndoSnapshot()
                        val pts = cutoutPolyPts.toList()
                        CutoutEngine.applyPathSelection(sess, cutoutOp) { c, p ->
                            val path = Path().apply { fillType = Path.FillType.WINDING }
                            path.moveTo(pts[0].x, pts[0].y)
                            for (i in 1 until pts.size) path.lineTo(pts[i].x, pts[i].y)
                            path.close()
                            c.drawPath(path, p)
                        }
                        applyPendingCutoutModifiers(sess)
                        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                    }
                    cutoutPolyPts.clear()
                    onPolygonPointsChanged?.invoke(0)
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    cutoutPolyPts.clear()
                    onPolygonPointsChanged?.invoke(0)
                    syncCutoutAntsLoop()
                    invalidate()
                }
            }
        }
        CutoutEngine.CutoutMode.POLYGON -> {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cutoutPendingTap = true
                    cutoutTapStartViewX = event.x
                    cutoutTapStartViewY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (cutoutPendingTap && hypot(event.x - cutoutTapStartViewX, event.y - cutoutTapStartViewY) > dpPx(12f)) {
                        cutoutPendingTap = false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    onActiveSnapGuidesChanged?.invoke(null, null)
                    if (cutoutPendingTap) {
                        cutoutPendingTap = false
                        if (cutoutPolyPts.size >= 3) {
                            val first = cutoutPolyPts[0]
                            val hitPx = hypot(bp.x - first.x, bp.y - first.y) * (sel.width / sess.w.coerceAtLeast(1))
                            if (hitPx < max(28f / baseScale, 18f)) {
                                closePolygonCutoutSelection()
                                return
                            }
                        }
                        cutoutPolyPts.add(bp)
                        onPolygonPointsChanged?.invoke(cutoutPolyPts.size)
                        syncCutoutAntsLoop()
                        invalidate()
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    cutoutPendingTap = false
                    onActiveSnapGuidesChanged?.invoke(null, null)
                }
            }
        }
        CutoutEngine.CutoutMode.RECT, CutoutEngine.CutoutMode.ELLIPSE -> {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cutoutDragStartBmp = bp
                    cutoutDragCurBmp = bp
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    cutoutDragCurBmp = bp
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    onActiveSnapGuidesChanged?.invoke(null, null)
                    val d0 = cutoutDragStartBmp
                    val d1 = bp
                    cutoutDragStartBmp = null
                    cutoutDragCurBmp = null
                    if (d0 != null && abs(d1.x - d0.x) >= 3f && abs(d1.y - d0.y) >= 3f) {
                        pushCutoutUndoSnapshot()
                        val rect = RectF(min(d0.x, d1.x), min(d0.y, d1.y), max(d0.x, d1.x), max(d0.y, d1.y))
                        CutoutEngine.applyPathSelection(sess, cutoutOp) { c, p ->
                            if (cutoutMode == CutoutEngine.CutoutMode.RECT) c.drawRect(rect, p)
                            else c.drawOval(rect, p)
                        }
                        applyPendingCutoutModifiers(sess)
                        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                    }
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    onActiveSnapGuidesChanged?.invoke(null, null)
                    cutoutDragStartBmp = null
                    cutoutDragCurBmp = null
                    syncCutoutAntsLoop()
                    invalidate()
                }
            }
        }
        CutoutEngine.CutoutMode.COLOR_RANGE -> {
            fun updateColorRangePreview() {
                val bx = bp.x.roundToInt().coerceIn(0, sess.w - 1)
                val by = bp.y.roundToInt().coerceIn(0, sess.h - 1)
                colorRangeSampleBmpX = bx
                colorRangeSampleBmpY = by
                colorRangeTouchViewX = event.x
                colorRangeTouchViewY = event.y
                colorRangeSampledColor = sess.pixels[by * sess.w + bx]
                colorRangeLoupeActive = true
            }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cutoutPendingTap = true
                    updateColorRangePreview()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (cutoutPendingTap) {
                        updateColorRangePreview()
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val wasLoupeActive = colorRangeLoupeActive
                    val shouldSample = cutoutPendingTap || colorRangeLoupeActive
                    cutoutPendingTap = false
                    colorRangeLoupeActive = false
                    invalidate()
                    if (shouldSample) {
                        val gen = cutoutJobGen.incrementAndGet()
                        val opSnap = cutoutOp
                        val tolSnap = cutoutTolerance
                        val tx = (if (wasLoupeActive) colorRangeSampleBmpX else bp.x.roundToInt()).coerceIn(0, sess.w - 1)
                        val ty = (if (wasLoupeActive) colorRangeSampleBmpY else bp.y.roundToInt()).coerceIn(0, sess.h - 1)
                        val targetLayerId = cutoutTargetLayerId
                        val pxCopy: IntArray
                        val maskCopy: ByteArray
                        try {
                            pxCopy = sess.pixels.copyOf()
                            maskCopy = sess.mask.copyOf()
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
                                    pxCopy, maskCopy, sw, sh, tx, ty, tolSnap, opSnap, allowed, cancelCheck
                                ) ?: return@execute
                                if (cancelCheck()) return@execute
                                post {
                                    if (cutoutJobGen.get() != gen || cutoutSession !== sess || cutoutTargetLayerId != targetLayerId) {
                                        return@post
                                    }
                                    pushCutoutUndoSnapshot()
                                    lastColorRangeX = tx
                                    lastColorRangeY = ty
                                    lastColorRangeOp = opSnap
                                    lastColorRangeBaseMask = maskCopy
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
                }
                MotionEvent.ACTION_CANCEL -> {
                    cutoutPendingTap = false
                    colorRangeLoupeActive = false
                    invalidate()
                }
            }
        }
        CutoutEngine.CutoutMode.AUTO_SELECT -> {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    cutoutPendingTap = true
                    cutoutTapStartViewX = event.x
                    cutoutTapStartViewY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    if (cutoutPendingTap && hypot(event.x - cutoutTapStartViewX, event.y - cutoutTapStartViewY) > dpPx(12f)) {
                        cutoutPendingTap = false
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (cutoutPendingTap) {
                        cutoutPendingTap = false
                        val gen = cutoutJobGen.incrementAndGet()
                        val modeSnap = cutoutMode
                        val opSnap = cutoutOp
                        val tolSnap = cutoutTolerance
                        val tx = bp.x.roundToInt()
                        val ty = bp.y.roundToInt()
                        val targetLayerId = cutoutTargetLayerId
                        val pxCopy: IntArray
                        val maskCopy: ByteArray
                        try {
                            pxCopy = sess.pixels.copyOf()
                            maskCopy = sess.mask.copyOf()
                        } catch (_: OutOfMemoryError) {
                            PixelLabRenderer.trimMemoryCritical()
                            return
                        }
                        val allowed = sess.canvasAllowedMask
                        val sw = sess.w
                        val sh = sess.h
                        val appCtx = context.applicationContext
                        val srcSnapForAuto: Bitmap? = if (modeSnap == CutoutEngine.CutoutMode.AUTO_SELECT) {
                            runCatching {
                                val base = if (!sess.initialBmp.isRecycled) sess.initialBmp else sess.workBmp
                                base.copy(Bitmap.Config.ARGB_8888, false)
                            }.getOrNull()
                        } else null
                        RenderCacheManager.ioExecutor.execute {
                            try {
                                val cancelCheck = { cutoutJobGen.get() != gen }
                                val resultMask = try {
                                    val cacheKey = "${targetLayerId ?: "cutout"}_${sw}x${sh}_${srcSnapForAuto?.generationId ?: 0}"
                                    val neural = if (srcSnapForAuto != null) {
                                        com.tzerone.tzphotoedit.engine.U2NetpEngine.segmentSubjectMaskCached(
                                            context = appCtx,
                                            src = srcSnapForAuto,
                                            cacheKey = cacheKey,
                                            isCancelled = cancelCheck
                                        )
                                    } else null
                                    val tapIdx = if (tx in 0 until sw && ty in 0 until sh) ty * sw + tx else -1
                                    val tapInSalient = neural != null && neural.size == sw * sh &&
                                        (tapIdx < 0 || (neural[tapIdx].toInt() and 0xFF) >= 64)
                                    if (tapInSalient && neural != null) {
                                        val combined = maskCopy.copyOf()
                                        CutoutEngine.applyMaskBuffer(combined, neural, opSnap)
                                        combined
                                    } else {
                                        CutoutEngine.computeAutoSubjectMask(pxCopy, maskCopy, sw, sh, tx, ty, tolSnap, opSnap, allowed, cancelCheck)
                                    }
                                } finally {
                                    if (srcSnapForAuto != null && !srcSnapForAuto.isRecycled) srcSnapForAuto.recycle()
                                } ?: return@execute
                                if (cancelCheck()) return@execute
                                post {
                                    if (cutoutJobGen.get() != gen || cutoutSession !== sess || cutoutTargetLayerId != targetLayerId) {
                                        return@post
                                    }
                                    pushCutoutUndoSnapshot()
                                    CutoutEngine.applyComputedMask(sess, resultMask)
                                    applyPendingCutoutModifiers(sess)
                                    if (cutoutLiveBgRemoval) {
                                        CutoutEngine.applyMaskDirectlyToWorkBmp(sess)
                                    }
                                    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                                    syncCutoutAntsLoop()
                                    invalidate()
                                }
                        
                            } catch (_: OutOfMemoryError) {
                                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                            } catch (_: Throwable) {}
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    cutoutPendingTap = false
                }
            }
        }
        CutoutEngine.CutoutMode.QUICK_SELECT -> {
            val bmpRad = max(3f, cutoutBrushRadius * (sess.w.toFloat() / sel.width.coerceAtLeast(1f)))
            val isSub = cutoutOp == CutoutEngine.SelectionOp.SUB
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    onDrawingActiveChanged?.invoke(true)
                    pushCutoutUndoSnapshot()
                    cutoutLastBrushBmp = bp
                    cutoutTapStartViewX = event.x
                    cutoutTapStartViewY = event.y
                    cutoutBrushMoved = true
                    brushPinLabel = null
                    brushIndicatorPt = DrawPoint(px, py)
                    CutoutEngine.paintQuickSelection(sess, bp.x, bp.y, bp.x, bp.y, bmpRad, isSub, cutoutTolerance)
                    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    val last = cutoutLastBrushBmp ?: bp
                    CutoutEngine.paintQuickSelection(sess, last.x, last.y, bp.x, bp.y, bmpRad, isSub, cutoutTolerance)
                    cutoutLastBrushBmp = bp
                    brushIndicatorPt = DrawPoint(px, py)
                    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    onDrawingActiveChanged?.invoke(false)
                    if (!cutoutBrushMoved && cutoutLastBrushBmp != null) {
                        CutoutEngine.paintQuickSelection(sess, bp.x, bp.y, bp.x, bp.y, bmpRad, isSub)
                        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                    }
                    cutoutLastBrushBmp = null
                    cutoutBrushMoved = false
                    brushIndicatorPt = null
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    onDrawingActiveChanged?.invoke(false)
                    cutoutLastBrushBmp = null
                    cutoutBrushMoved = false
                    brushIndicatorPt = null
                    syncCutoutAntsLoop()
                    invalidate()
                }
            }
        }
        CutoutEngine.CutoutMode.BRUSH_ERASE,
        CutoutEngine.CutoutMode.BRUSH_RESTORE -> {
            val bmpRad = max(2f, cutoutBrushRadius * (sess.w.toFloat() / sel.width.coerceAtLeast(1f)))
            val isRestore = cutoutMode == CutoutEngine.CutoutMode.BRUSH_RESTORE
            val syncWork = cutoutLiveBgRemoval || sess.hasImageChanges
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    onDrawingActiveChanged?.invoke(true)
                    pushCutoutUndoSnapshot()
                    // If user enters manual Erase/Restore in cutout with an empty mask on a fresh image,
                    // initialize mask from current pixel alpha so erasing/restoring feels natural.
                    if (!sess.hasMask && !cutoutLiveBgRemoval) {
                        for (i in sess.pixels.indices) {
                            val a = ((sess.pixels[i] ushr 24) and 0xFF).toByte()
                            sess.mask[i] = a
                            sess.baseMask[i] = a
                        }
                        sess.hasMask = true
                    }
                    cutoutLastBrushBmp = bp
                    cutoutTapStartViewX = event.x
                    cutoutTapStartViewY = event.y
                    cutoutBrushMoved = false
                    brushPinLabel = if (isRestore) "Restore" else "Erase"
                    brushIndicatorPt = DrawPoint(px, py)
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!cutoutBrushMoved && hypot(event.x - cutoutTapStartViewX, event.y - cutoutTapStartViewY) < dpPx(3f)) {
                        brushIndicatorPt = DrawPoint(px, py)
                        invalidate()
                        return
                    }
                    cutoutBrushMoved = true
                    val last = cutoutLastBrushBmp ?: bp
                    CutoutEngine.paintMaskBrush(
                        session = sess,
                        x0 = last.x,
                        y0 = last.y,
                        x1 = bp.x,
                        y1 = bp.y,
                        radius = bmpRad,
                        hardnessPct = cutoutBrushHardness,
                        restore = isRestore,
                        syncWorkBmp = syncWork
                    )
                    cutoutLastBrushBmp = bp
                    brushIndicatorPt = DrawPoint(px, py)
                    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_UP -> {
                    onDrawingActiveChanged?.invoke(false)
                    if (!cutoutBrushMoved && cutoutLastBrushBmp != null) {
                        CutoutEngine.paintMaskBrush(
                            session = sess,
                            x0 = bp.x,
                            y0 = bp.y,
                            x1 = bp.x,
                            y1 = bp.y,
                            radius = bmpRad,
                            hardnessPct = cutoutBrushHardness,
                            restore = isRestore,
                            syncWorkBmp = syncWork
                        )
                        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                    }
                    cutoutLastBrushBmp = null
                    cutoutBrushMoved = false
                    brushIndicatorPt = null
                    brushPinLabel = null
                    syncCutoutAntsLoop()
                    invalidate()
                }
                MotionEvent.ACTION_CANCEL -> {
                    onDrawingActiveChanged?.invoke(false)
                    cutoutLastBrushBmp = null
                    cutoutBrushMoved = false
                    brushIndicatorPt = null
                    brushPinLabel = null
                    syncCutoutAntsLoop()
                    invalidate()
                }
            }
        }
    }
}

internal fun CanvasStageView.handleRetouchTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull { it.id == retouchTargetLayerId } as? ImageLayer ?: return
    val sess = retouchSession ?: return
    val np = projectToLayerNormalized(sel, px, py)
    val u = if (sel.flipH) 1f - np.x else np.x
    val v = if (sel.flipV) 1f - np.y else np.y
    val bx = u * sess.w.toFloat()
    val by = v * sess.h.toFloat()
    val bmpRad = max(3f, (retouchSize * 0.5f) * (sess.w.toFloat() / sel.width.coerceAtLeast(1f)))

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            RenderCacheManager.setInteractiveDrag(true)
            onDrawingActiveChanged?.invoke(true)
            retouchLastBmpPt = PointF(bx, by)
            retouchStartViewX = event.x
            retouchStartViewY = event.y
            retouchMoved = false
            brushPinLabel = null
            brushIndicatorPt = DrawPoint(px, py)
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            if (!retouchMoved && hypot(event.x - retouchStartViewX, event.y - retouchStartViewY) < dpPx(4f)) {
                brushIndicatorPt = DrawPoint(px, py)
                invalidate()
                return
            }
            retouchMoved = true
            val last = retouchLastBmpPt ?: PointF(bx, by)
            RetouchEngine.retouchSegment(sess.workBmp, retouchMode, last.x, last.y, bx, by, bmpRad, retouchStrength, retouchOpacity)
            retouchLastBmpPt = PointF(bx, by)
            brushIndicatorPt = DrawPoint(px, py)
            sess.hasChanges = true
            invalidate()
        }
        MotionEvent.ACTION_UP -> {
            RenderCacheManager.setInteractiveDrag(false)
            onDrawingActiveChanged?.invoke(false)
            if (!retouchMoved && retouchLastBmpPt != null) {
                RetouchEngine.retouchSegment(sess.workBmp, retouchMode, bx, by, bx, by, bmpRad, retouchStrength, retouchOpacity)
                sess.hasChanges = true
            }
            retouchLastBmpPt = null
            retouchMoved = false
            brushIndicatorPt = null
            invalidate()
        }
        MotionEvent.ACTION_CANCEL -> {
            RenderCacheManager.setInteractiveDrag(false)
            onDrawingActiveChanged?.invoke(false)
            retouchLastBmpPt = null
            retouchMoved = false
            brushIndicatorPt = null
            invalidate()
        }
    }
}

