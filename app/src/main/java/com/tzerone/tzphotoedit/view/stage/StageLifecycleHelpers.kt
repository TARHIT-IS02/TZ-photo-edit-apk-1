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

    internal fun CanvasStageView.getWorkspaceDotsPaintImpl(): Paint {
    workspaceDotsPaintCache?.let { return it }
    val spacing = kotlin.math.round(22f * resources.displayMetrics.density).toInt().coerceAtLeast(16)
    val dotRadius = (1.1f * resources.displayMetrics.density).coerceAtLeast(1.2f)
    val bmp = Bitmap.createBitmap(spacing, spacing, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawColor(if (isDarkTheme) Color.parseColor("#121212") else Color.parseColor("#FAFAFA"))
    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isDarkTheme) Color.argb(40, 255, 255, 255) else Color.argb(46, 127, 127, 127)
        style = Paint.Style.FILL
    }
    c.drawCircle(spacing * 0.5f, spacing * 0.5f, dotRadius, dotPaint)
    return Paint().apply {
        shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }.also { workspaceDotsPaintCache = it }
}

    internal fun CanvasStageView.dpPxImpl(dpVal: Float): Float = dpVal * context.resources.displayMetrics.density

    internal fun CanvasStageView.uiDensityScaleImpl(): Float = (context.resources.displayMetrics.density / 2f).coerceIn(1f, 1.8f)

    internal fun CanvasStageView.onAttachedToWindowImpl() {
    RenderCacheManager.addAsyncFrameListener(asyncFrameListener)
    syncCutoutAntsLoop()
}

    internal fun CanvasStageView.onDetachedFromWindowImpl() {
    cancelPendingContextMenu()
    removeCallbacks(cutoutAntsRunnable)
    cutoutAntsRunning = false
    cutoutJobGen.incrementAndGet()
    eyedropperSnapshotGen++
    eyedropperBitmap?.recycle()
    eyedropperBitmap = null
    clearDragBoundsCache()
    RenderCacheManager.setInteractiveDrag(false)
    RenderCacheManager.setViewportZooming(false)
    shadowDragging = false
    dragSnapshotSent = false
    RenderCacheManager.removeAsyncFrameListener(asyncFrameListener)
}

    internal fun CanvasStageView.onWindowVisibilityChangedImpl(visibility: Int) {
    if (visibility != View.VISIBLE) {
        cancelPendingContextMenu()
        removeCallbacks(cutoutAntsRunnable)
        cutoutAntsRunning = false
        RenderCacheManager.setInteractiveDrag(false)
    RenderCacheManager.setViewportZooming(false)
    } else {
        syncCutoutAntsLoop()
    }
}

    internal fun CanvasStageView.onSizeChangedImpl(w: Int, h: Int, oldw: Int, oldh: Int) {
    if (w > 0 && h > 0 && autoFit) {
        fitToScreen()
    } else if (w > 0 && h > 0) {
        notifyViewportOrGridChanged()
    }
}

