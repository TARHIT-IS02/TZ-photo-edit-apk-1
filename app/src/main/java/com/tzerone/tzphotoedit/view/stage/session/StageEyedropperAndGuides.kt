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
import com.tzerone.tzphotoedit.engine.renderProjectImpl

internal fun CanvasStageView.computeEyedropperWorldBoundsImpl(projSnap: ProjectState = project): FloatArray {
    val ws = projSnap.workspaceBounds()
    val margin = max(240f, max(ws.width, ws.height) * 0.45f)
    var minX = ws.left - margin
    var minY = ws.top - margin
    var maxX = ws.right + margin
    var maxY = ws.bottom + margin
    for (b in collectOtherLayerBounds("")) {
        if (b.left - 40f < minX) minX = b.left - 40f
        if (b.top - 40f < minY) minY = b.top - 40f
        if (b.right + 40f > maxX) maxX = b.right + 40f
        if (b.bottom + 40f > maxY) maxY = b.bottom + 40f
    }
    if (liveDrawBitmap != null && liveDrawBitmap?.isRecycled == false && liveDrawWorldW > 1f && liveDrawWorldH > 1f) {
        if (liveDrawOriginX < minX) minX = liveDrawOriginX
        if (liveDrawOriginY < minY) minY = liveDrawOriginY
        if (liveDrawOriginX + liveDrawWorldW > maxX) maxX = liveDrawOriginX + liveDrawWorldW
        if (liveDrawOriginY + liveDrawWorldH > maxY) maxY = liveDrawOriginY + liveDrawWorldH
    }
    return floatArrayOf(minX, minY, (maxX - minX).coerceAtLeast(1f), (maxY - minY).coerceAtLeast(1f))
}

internal fun CanvasStageView.getEyedropperCoordsImpl(): Pair<Float, Float> {
    val ab = project.activeArtboard()
    val bounds = if (eyedropperBitmap != null && eyedropperBitmap?.isRecycled == false && eyedropperWorldW > 1f) {
        floatArrayOf(eyedropperWorldX, eyedropperWorldY, eyedropperWorldW, eyedropperWorldH)
    } else {
        computeEyedropperWorldBounds()
    }
    val wx = bounds[0]
    val wy = bounds[1]
    val ww = bounds[2]
    val wh = bounds[3]
    val cx = if (!eyedropperX.isNaN()) eyedropperX else ab.x + ab.width * 0.5f
    val cy = if (!eyedropperY.isNaN()) eyedropperY else ab.y + ab.height * 0.5f
    return cx.coerceIn(wx, wx + ww) to cy.coerceIn(wy, wy + wh)
}

internal fun CanvasStageView.setEyedropperPositionAndSampleImpl(px: Float, py: Float, notifyCallbacks: Boolean = true): Int {
    ensureEyedropperBitmap()
    val wx = eyedropperWorldX
    val wy = eyedropperWorldY
    val ww = eyedropperWorldW.coerceAtLeast(1f)
    val wh = eyedropperWorldH.coerceAtLeast(1f)
    val clampedPx = px.coerceIn(wx, wx + ww)
    val clampedPy = py.coerceIn(wy, wy + wh)
    eyedropperX = clampedPx
    eyedropperY = clampedPy
    eyedropperBitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }?.let { snap ->
        val ix = (((clampedPx - wx) / ww) * (snap.width - 1)).roundToInt().coerceIn(0, snap.width - 1)
        val iy = (((clampedPy - wy) / wh) * (snap.height - 1)).roundToInt().coerceIn(0, snap.height - 1)
        eyedropperColor = snap.getPixel(ix, iy)
    }
    if (notifyCallbacks) {
        onEyedropperColor?.invoke(eyedropperColor)
        onEyedropperSampled?.invoke(clampedPx, clampedPy, eyedropperColor)
        val grad = extractGradientAtPoint(clampedPx, clampedPy)
        onEyedropperStyleSampled?.invoke(EyedropperStateLogic.SampledStyle(eyedropperColor, grad))
    }
    invalidate()
    return eyedropperColor
}

internal fun CanvasStageView.extractGradientAtPointImpl(px: Float, py: Float): GradientFill? {
    val hit = hitTestLayer(px, py) ?: return null
    return when (hit) {
        is ShapeLayer -> if (hit.textureUri == null && hit.effectiveFillType() == FillType.GRADIENT && hit.gradient.stops.isNotEmpty()) hit.gradient else null
        is TextLayer -> if (hit.textureUri == null && hit.effectiveFillType() == FillType.GRADIENT && hit.gradient.stops.isNotEmpty()) hit.gradient else null
        is ArrowLayer -> if (hit.fillType == FillType.GRADIENT && hit.gradient.stops.isNotEmpty()) hit.gradient else null
        is BezierLayer -> if (hit.fillEnabled && hit.fillType == FillType.GRADIENT && hit.gradient.stops.isNotEmpty()) hit.gradient else null
        else -> null
    }
}

internal fun CanvasStageView.prewarmEyedropperBitmapAsyncImpl() {
    val gen = ++eyedropperSnapshotGen
    val projSnap = project
    val bounds = computeEyedropperWorldBounds(projSnap)
    val wx = bounds[0]
    val wy = bounds[1]
    val ww = bounds[2]
    val wh = bounds[3]
    val maxSide = max(ww, wh).coerceAtLeast(1f)
    val snapScale = min(1f, 1280f / maxSide)
    val initSw = (ww * snapScale).roundToInt().coerceIn(64, 1280)
    val initSh = (wh * snapScale).roundToInt().coerceIn(64, 1280)
    val appCtx = context.applicationContext
    val wsBgColor = ThemeManager.workspaceBg(ThemeManager.isDark(appCtx))
    RenderCacheManager.renderExecutor.execute {
        try {
            var sw = initSw
            var sh = initSh
            var baseSnap: Bitmap? = null
            for (attempt in 0..1) {
                if (gen != eyedropperSnapshotGen) return@execute
                try {
                    val bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
                    val sc = Canvas(bmp)
                    sc.drawColor(wsBgColor)
                    sc.save()
                    sc.scale(sw.toFloat() / ww, sh.toFloat() / wh)
                    sc.translate(-wx, -wy)
                    PixelLabRenderer.renderProjectImpl(
                        context = appCtx,
                        canvas = sc,
                        project = projSnap,
                        skipTransparentBg = false,
                        clipToArtboard = false,
                        useLayerCache = false,
                        displayZoom = snapScale
                    )
                    sc.restore()
                    baseSnap = bmp
                    break
                } catch (_: OutOfMemoryError) {
                    PixelLabRenderer.trimMemoryCritical()
                    sw = (sw / 2).coerceAtLeast(64)
                    sh = (sh / 2).coerceAtLeast(64)
                }
            }
            val readySnap = baseSnap ?: return@execute
            if (readySnap.isRecycled) return@execute
            post {
                if (gen != eyedropperSnapshotGen || toolMode != StageToolMode.EYEDROPPER || !isAttachedToWindow) {
                    if (!readySnap.isRecycled) readySnap.recycle()
                    return@post
                }
                liveDrawBitmap?.takeIf { !it.isRecycled }?.let { liveBmp ->
                    val sc = Canvas(readySnap)
                    sc.save()
                    sc.scale(readySnap.width.toFloat() / ww, readySnap.height.toFloat() / wh)
                    sc.translate(-wx, -wy)
                    tempStageRect.set(liveDrawOriginX, liveDrawOriginY, liveDrawOriginX + liveDrawWorldW, liveDrawOriginY + liveDrawWorldH)
                    sc.drawBitmap(liveBmp, null, tempStageRect, null)
                    sc.restore()
                }
                eyedropperWorldX = wx
                eyedropperWorldY = wy
                eyedropperWorldW = ww
                eyedropperWorldH = wh
                val old = eyedropperBitmap
                eyedropperBitmap = readySnap
                eyedropperBitmapDirty = false
                if (old != null && old !== readySnap && !old.isRecycled) {
                    old.recycle()
                }
                if (!eyedropperX.isNaN() && !eyedropperY.isNaN()) {
                    val ix = (((eyedropperX - wx) / ww) * (readySnap.width - 1)).roundToInt().coerceIn(0, readySnap.width - 1)
                    val iy = (((eyedropperY - wy) / wh) * (readySnap.height - 1)).roundToInt().coerceIn(0, readySnap.height - 1)
                    eyedropperColor = readySnap.getPixel(ix, iy)
                    onEyedropperColor?.invoke(eyedropperColor)
                    onEyedropperSampled?.invoke(eyedropperX, eyedropperY, eyedropperColor)
                    invalidate()
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun CanvasStageView.ensureEyedropperBitmapImpl() {
    if (eyedropperBitmap != null && eyedropperBitmap?.isRecycled == false && !eyedropperBitmapDirty) {
        return
    }
    eyedropperSnapshotGen++
    eyedropperBitmap?.recycle()
    eyedropperBitmap = null
    val bounds = computeEyedropperWorldBounds(project)
    val wx = bounds[0]
    val wy = bounds[1]
    val ww = bounds[2]
    val wh = bounds[3]
    val maxSide = max(ww, wh).coerceAtLeast(1f)
    val snapScale = min(1f, 1280f / maxSide)
    var sw = (ww * snapScale).roundToInt().coerceIn(64, 1280)
    var sh = (wh * snapScale).roundToInt().coerceIn(64, 1280)
    val wsBgColor = ThemeManager.workspaceBg(ThemeManager.isDark(context))
    var baseSnap: Bitmap? = null
    for (attempt in 0..1) {
        try {
            val bmp = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            val sc = Canvas(bmp)
            sc.drawColor(wsBgColor)
            sc.save()
            sc.scale(sw.toFloat() / ww, sh.toFloat() / wh)
            sc.translate(-wx, -wy)
            PixelLabRenderer.renderProjectImpl(
                context = context,
                canvas = sc,
                project = project,
                skipTransparentBg = false,
                clipToArtboard = false,
                useLayerCache = false,
                displayZoom = snapScale
            )
            sc.restore()
            baseSnap = bmp
            break
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
            sw = (sw / 2).coerceAtLeast(64)
            sh = (sh / 2).coerceAtLeast(64)
        }
    }
    if (baseSnap != null && !baseSnap.isRecycled) {
        liveDrawBitmap?.takeIf { !it.isRecycled }?.let { liveBmp ->
            val sc = Canvas(baseSnap)
            sc.save()
            sc.scale(baseSnap.width.toFloat() / ww, baseSnap.height.toFloat() / wh)
            sc.translate(-wx, -wy)
            tempStageRect.set(liveDrawOriginX, liveDrawOriginY, liveDrawOriginX + liveDrawWorldW, liveDrawOriginY + liveDrawWorldH)
            sc.drawBitmap(liveBmp, null, tempStageRect, null)
            sc.restore()
        }
        eyedropperWorldX = wx
        eyedropperWorldY = wy
        eyedropperWorldW = ww
        eyedropperWorldH = wh
        eyedropperBitmap = baseSnap
        eyedropperBitmapDirty = false
    }
}

// ---- Mixed Grid Edit Helpers ----
internal fun CanvasStageView.addGuideImpl(horizontal: Boolean): GridState {
    val list = (if (horizontal) grid.hGuides else grid.vGuides).toMutableList()
    val nextPos = if (list.isEmpty()) 0.5f else {
        val sorted = list.sorted()
        var bestGap = sorted.first()
        var bestMid = sorted.first() * 0.5f
        for (i in 0 until sorted.size - 1) {
            val g = sorted[i + 1] - sorted[i]
            if (g > bestGap) {
                bestGap = g
                bestMid = (sorted[i] + sorted[i + 1]) * 0.5f
            }
        }
        val tailGap = 1f - sorted.last()
        if (tailGap > bestGap) {
            bestMid = (sorted.last() + 1f) * 0.5f
        }
        bestMid.coerceIn(0.05f, 0.95f)
    }
    list.add(nextPos)
    val updated = if (horizontal) {
        grid.copy(enabled = true, showGuides = true, hGuides = list)
    } else {
        grid.copy(enabled = true, showGuides = true, vGuides = list)
    }
    grid = updated
    selectedGuideIsHorizontal = horizontal
    selectedGuideIndex = list.lastIndex
    onGridChanged?.invoke(updated)
    onGuideSelected?.invoke(horizontal, selectedGuideIndex, nextPos)
    invalidate()
    return updated
}

internal fun CanvasStageView.deleteSelectedGuideImpl(): GridState? {
    if (selectedGuideIndex < 0) return null
    val updated = if (selectedGuideIsHorizontal) {
        if (selectedGuideIndex !in grid.hGuides.indices) return null
        val next = grid.hGuides.toMutableList().apply { removeAt(selectedGuideIndex) }
        grid.copy(hGuides = next)
    } else {
        if (selectedGuideIndex !in grid.vGuides.indices) return null
        val next = grid.vGuides.toMutableList().apply { removeAt(selectedGuideIndex) }
        grid.copy(vGuides = next)
    }
    grid = updated
    if (updated.hGuides.isNotEmpty()) {
        selectedGuideIsHorizontal = true
        selectedGuideIndex = selectedGuideIndex.coerceIn(0, updated.hGuides.lastIndex)
    } else if (updated.vGuides.isNotEmpty()) {
        selectedGuideIsHorizontal = false
        selectedGuideIndex = selectedGuideIndex.coerceIn(0, updated.vGuides.lastIndex)
    } else {
        selectedGuideIndex = -1
    }
    onGridChanged?.invoke(updated)
    invalidate()
    return updated
}

internal fun CanvasStageView.removeGuideImpl(horizontal: Boolean): GridState? {
    val list = if (horizontal) grid.hGuides else grid.vGuides
    if (list.isEmpty()) return null
    val removeIdx = if (selectedGuideIsHorizontal == horizontal && selectedGuideIndex in list.indices) {
        selectedGuideIndex
    } else {
        list.lastIndex
    }
    val next = list.toMutableList().apply { removeAt(removeIdx) }
    val updated = if (horizontal) grid.copy(hGuides = next) else grid.copy(vGuides = next)
    grid = updated
    if (selectedGuideIsHorizontal == horizontal) {
        selectedGuideIndex = if (next.isNotEmpty()) removeIdx.coerceIn(0, next.lastIndex) else -1
    }
    if (selectedGuideIndex < 0) {
        if (updated.hGuides.isNotEmpty()) {
            selectedGuideIsHorizontal = true
            selectedGuideIndex = updated.hGuides.lastIndex
        } else if (updated.vGuides.isNotEmpty()) {
            selectedGuideIsHorizontal = false
            selectedGuideIndex = updated.vGuides.lastIndex
        }
    }
    onGridChanged?.invoke(updated)
    invalidate()
    return updated
}

internal fun CanvasStageView.clearAxisGuidesImpl(horizontal: Boolean): GridState {
    val updated = if (horizontal) grid.copy(hGuides = emptyList()) else grid.copy(vGuides = emptyList())
    grid = updated
    if (selectedGuideIsHorizontal == horizontal) {
        val fallback = if (horizontal) updated.vGuides else updated.hGuides
        if (fallback.isNotEmpty()) {
            selectedGuideIsHorizontal = !horizontal
            selectedGuideIndex = fallback.lastIndex
        } else {
            selectedGuideIndex = -1
        }
    }
    onGridChanged?.invoke(updated)
    invalidate()
    return updated
}

internal fun CanvasStageView.getSelectedGuidePositionImpl(): Float? {
    val idx = selectedGuideIndex
    return if (selectedGuideIsHorizontal) {
        grid.hGuides.getOrNull(idx)
    } else {
        grid.vGuides.getOrNull(idx)
    }
}

internal fun CanvasStageView.setSelectedGuidePositionImpl(normPos: Float): GridState? {
    val norm = normPos.coerceIn(0.01f, 0.99f)
    val idx = selectedGuideIndex
    val updated = if (selectedGuideIsHorizontal) {
        if (idx !in grid.hGuides.indices) return null
        val next = grid.hGuides.toMutableList().apply { set(idx, norm) }
        grid.copy(hGuides = next)
    } else {
        if (idx !in grid.vGuides.indices) return null
        val next = grid.vGuides.toMutableList().apply { set(idx, norm) }
        grid.copy(vGuides = next)
    }
    grid = updated
    onGridChanged?.invoke(updated)
    invalidate()
    return updated
}

internal fun CanvasStageView.applyGuideCountImpl(hCount: Int, vCount: Int): GridState {
    val hN = hCount.coerceIn(0, 500)
    val vN = vCount.coerceIn(0, 500)
    val hs = (1..hN).map { it.toFloat() / (hN + 1) }
    val vs = (1..vN).map { it.toFloat() / (vN + 1) }
    val updated = grid.copy(enabled = true, showGuides = true, hGuides = hs, vGuides = vs)
    grid = updated
    if (hs.isNotEmpty()) {
        selectedGuideIsHorizontal = true
        selectedGuideIndex = 0
    } else if (vs.isNotEmpty()) {
        selectedGuideIsHorizontal = false
        selectedGuideIndex = 0
    } else {
        selectedGuideIndex = -1
    }
    onGridChanged?.invoke(updated)
    invalidate()
    return updated
}

// ---- Retouch Session API ----
