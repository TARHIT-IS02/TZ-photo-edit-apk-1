package com.tzerone.tzphotoedit.ui.dialogs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun makeCheckerShader(ctx: Context): BitmapShader {
    val cell = (6 * ctx.resources.displayMetrics.density).roundToInt().coerceAtLeast(6)
    val bmp = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint()
    p.color = Color.WHITE
    c.drawRect(0f, 0f, cell * 2f, cell * 2f, p)
    p.color = Color.parseColor("#CBD5E1")
    c.drawRect(cell.toFloat(), 0f, cell * 2f, cell.toFloat(), p)
    c.drawRect(0f, cell.toFloat(), cell.toFloat(), cell * 2f, p)
    return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
}

internal class ColorWheelView(ctx: Context, private val maxWheelPx: Int) : View(ctx) {
    private var hue = 0f
    private var sat = 1f
    var onChange: ((Float, Float) -> Unit)? = null

    private var wheelBmp: Bitmap? = null
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#CBD5E1")
    }
    private val selDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#1E293B")
    }
    private val selWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * ctx.resources.displayMetrics.density
        color = Color.WHITE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val availW = if (wMode == MeasureSpec.UNSPECIFIED) maxWheelPx else MeasureSpec.getSize(widthMeasureSpec)
        val availH = if (hMode == MeasureSpec.UNSPECIFIED) maxWheelPx else MeasureSpec.getSize(heightMeasureSpec)
        val side = min(min(availW, availH), maxWheelPx).coerceAtLeast(1)
        setMeasuredDimension(side, side)
    }

    fun setHueSat(h: Float, s: Float) {
        hue = ((h % 360f) + 360f) % 360f
        sat = s.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        wheelBmp?.recycle()
        wheelBmp = null
        if (w <= 0 || h <= 0) return
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f - 4f * resources.displayMetrics.density
        if (r > 4f) {
            val hueColors = intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
            )
            val sweep = SweepGradient(cx, cy, hueColors, null)
            val radial = RadialGradient(cx, cy, r, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.save()
            c.rotate(180f, cx, cy)
            p.shader = sweep
            c.drawCircle(cx, cy, r, p)
            c.restore()
            p.shader = radial
            c.drawCircle(cx, cy, r, p)
            c.drawCircle(cx, cy, r, outerRingPaint)
        }
        wheelBmp = bmp
    }

    override fun onDetachedFromWindow() {
        wheelBmp?.recycle()
        wheelBmp = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        wheelBmp?.let { canvas.drawBitmap(it, 0f, 0f, bmpPaint) }
        val cx = width / 2f
        val cy = height / 2f
        val r = (min(width, height) / 2f - 4f * resources.displayMetrics.density).coerceAtLeast(1f)
        val rad = Math.toRadians((hue + 180f).toDouble())
        val sx = cx + (cos(rad) * sat * r).toFloat()
        val sy = cy + (sin(rad) * sat * r).toFloat()
        val ringR = 5.5f * resources.displayMetrics.density
        canvas.drawCircle(sx, sy, ringR, selDarkPaint)
        canvas.drawCircle(sx, sy, ringR - resources.displayMetrics.density, selWhitePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val cx = width / 2f
                val cy = height / 2f
                val r = (min(width, height) / 2f - 4f * resources.displayMetrics.density).coerceAtLeast(1f)
                val dx = event.x - cx
                val dy = event.y - cy
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                val newSat = (dist / r).coerceIn(0f, 1f)
                val rawDeg = Math.toDegrees(atan2(-dy.toDouble(), -dx.toDouble())).toFloat()
                val newHue = ((rawDeg % 360f) + 360f) % 360f
                hue = newHue
                sat = newSat
                onChange?.invoke(hue, sat)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

internal class GradientRangeBar(
    ctx: Context,
    useChecker: Boolean,
    private val colorsProvider: () -> Pair<Int, Int>
) : View(ctx) {
    private var progress = 1f
    var onValueChange: ((Float) -> Unit)? = null

    private val checkerPaint = if (useChecker) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    } else null
    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#94A3B8")
    }
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val thumbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#475569")
    }
    private val trackRect = RectF()

    fun setProgress(p: Float) {
        progress = p.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val pad = height * 0.48f
        val left = pad
        val right = (width - pad).coerceAtLeast(left + 1f)
        val top = 2f * resources.displayMetrics.density
        val bottom = height - top
        trackRect.set(left, top, right, bottom)

        if (checkerPaint != null) {
            canvas.drawRect(trackRect, checkerPaint)
        }
        val (c0, c1) = colorsProvider()
        gradPaint.shader = LinearGradient(left, 0f, right, 0f, c0, c1, Shader.TileMode.CLAMP)
        canvas.drawRect(trackRect, gradPaint)
        canvas.drawRect(trackRect, borderPaint)

        val tx = left + progress * (right - left)
        val ty = height / 2f
        val tr = (height / 2f - 1.5f * resources.displayMetrics.density).coerceAtLeast(6f)
        canvas.drawCircle(tx, ty, tr, thumbFill)
        canvas.drawCircle(tx, ty, tr, thumbStroke)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pad = height * 0.48f
        val left = pad
        val right = (width - pad).coerceAtLeast(left + 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val frac = ((event.x - left) / (right - left)).coerceIn(0f, 1f)
                progress = frac
                onValueChange?.invoke(frac)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

internal class EyedropperCanvasView(ctx: Context) : View(ctx) {
    private var targetBmp: Bitmap? = null
    private var crossNormX = 0.5f
    private var crossNormY = 0.5f
    private var lastSampledColor = Color.WHITE
    private var isSamplingDrag = false
    private var isPanningDrag = false

    var handToolEnabled: Boolean = false
    var pickingEnabled: Boolean = false

    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var baseScale = 1f
    private var baseLeft = 0f
    private var baseTop = 0f

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var prevFocusX = 0f
    private var prevFocusY = 0f
    private var isMultiTouchGesture = false

    var onColorSampled: ((Int) -> Unit)? = null
    var onSampleCommitted: ((Int) -> Unit)? = null
    var onZoomStateChanged: ((Float) -> Unit)? = null
    var onLoupeOverlayInvalidated: (() -> Unit)? = null

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    private val dstRect = RectF()
    private val loupeDrawer = PixelLoupeDrawer(ctx.resources.displayMetrics.density)
    private val scrollTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 148, 163, 184)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private val scaleDetector = ScaleGestureDetector(
        ctx,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                prevFocusX = detector.focusX
                prevFocusY = detector.focusY
                lastPanX = detector.focusX
                lastPanY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val prevZoom = zoom
                zoom = (zoom * detector.scaleFactor).coerceIn(1f, 8f)
                val factor = zoom / prevZoom
                val prevFx = prevFocusX - width / 2f
                val prevFy = prevFocusY - height / 2f
                val currFx = detector.focusX - width / 2f
                val currFy = detector.focusY - height / 2f
                panX = (panX - prevFx) * factor + currFx
                panY = (panY - prevFy) * factor + currFy
                prevFocusX = detector.focusX
                prevFocusY = detector.focusY
                lastPanX = detector.focusX
                lastPanY = detector.focusY
                clampPan(snapAtBaseZoom = !handToolEnabled)
                onZoomStateChanged?.invoke(zoom)
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        ctx,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                resetZoom()
                return true
            }
        }
    )

    fun setTargetBitmap(bmp: Bitmap) {
        targetBmp = bmp
        crossNormX = 0.5f
        crossNormY = 0.5f
        isSamplingDrag = false
        isPanningDrag = false
        zoom = 1f
        panX = 0f
        panY = 0f
        recomputeBaseMetrics()
        onZoomStateChanged?.invoke(zoom)
        if (pickingEnabled) {
            sampleAtCrosshair()
        }
        invalidate()
        onLoupeOverlayInvalidated?.invoke()
    }

    fun clearTargetBitmap() {
        targetBmp = null
        isSamplingDrag = false
        isPanningDrag = false
        invalidate()
        onLoupeOverlayInvalidated?.invoke()
    }

    fun cycleZoom() {
        val target = when {
            zoom < 1.95f -> 2f
            zoom < 3.95f -> 4f
            else -> 1f
        }
        if (target <= 1.01f) resetZoom() else zoomTo(target)
    }

    fun zoomTo(targetZoom: Float) {
        val bmp = targetBmp ?: return
        zoom = targetZoom.coerceIn(1f, 8f)
        if (zoom <= 1.01f) {
            zoom = 1f
            panX = 0f
            panY = 0f
        } else if (width > 0 && height > 0) {
            val drawW = bmp.width * baseScale * zoom
            val drawH = bmp.height * baseScale * zoom
            panX = -(crossNormX - 0.5f) * drawW
            panY = -(crossNormY - 0.5f) * drawH
            clampPan()
        }
        onZoomStateChanged?.invoke(zoom)
        invalidate()
    }

    fun resetZoom() {
        zoom = 1f
        panX = 0f
        panY = 0f
        onZoomStateChanged?.invoke(zoom)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeBaseMetrics()
        clampPan()
    }

    private fun recomputeBaseMetrics() {
        val bmp = targetBmp ?: return
        if (width <= 0 || height <= 0) return
        baseScale = min(width.toFloat() / bmp.width.coerceAtLeast(1), height.toFloat() / bmp.height.coerceAtLeast(1))
        val drawW = bmp.width * baseScale
        val drawH = bmp.height * baseScale
        baseLeft = (width - drawW) / 2f
        baseTop = (height - drawH) / 2f
    }

    private fun clampPan(snapAtBaseZoom: Boolean = false) {
        val bmp = targetBmp ?: return
        if (zoom <= 1f && (snapAtBaseZoom || (!handToolEnabled && panX == 0f && panY == 0f))) {
            panX = 0f
            panY = 0f
            return
        }
        val scaledW = bmp.width * baseScale * zoom
        val scaledH = bmp.height * baseScale * zoom
        val margin = 40f * resources.displayMetrics.density
        val extraX = if (handToolEnabled || zoom <= 1.01f) width * 0.45f else 0f
        val extraY = if (handToolEnabled || zoom <= 1.01f) height * 0.45f else 0f
        val maxPanX = max(extraX, (scaledW - width) / 2f + margin)
        val maxPanY = max(extraY, (scaledH - height) / 2f + margin)
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun currentDrawRect(): RectF {
        val bmp = targetBmp ?: return RectF()
        val drawW = bmp.width * baseScale * zoom
        val drawH = bmp.height * baseScale * zoom
        val cx = width / 2f + panX
        val cy = height / 2f + panY
        dstRect.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f)
        return dstRect
    }

    private fun sampleAtCrosshair() {
        val bmp = targetBmp ?: return
        if (bmp.isRecycled) return
        val px = (crossNormX * (bmp.width - 1)).roundToInt().coerceIn(0, bmp.width - 1)
        val py = (crossNormY * (bmp.height - 1)).roundToInt().coerceIn(0, bmp.height - 1)
        lastSampledColor = bmp.getPixel(px, py)
        onColorSampled?.invoke(lastSampledColor)
    }

    fun drawExternalLoupeOverlay(canvas: Canvas, rootContainer: View) {
        if (!isSamplingDrag) return
        val bmp = targetBmp ?: return
        if (bmp.isRecycled) return
        val rect = currentDrawRect()
        var ox = 0f
        var oy = 0f
        var cur: View? = this
        while (cur != null && cur !== rootContainer) {
            ox += cur.left
            oy += cur.top
            cur = cur.parent as? View
        }
        val touchRootX = ox + rect.left + crossNormX * rect.width()
        val touchRootY = oy + rect.top + crossNormY * rect.height()
        val px = (crossNormX * (bmp.width - 1)).roundToInt().coerceIn(0, bmp.width - 1)
        val py = (crossNormY * (bmp.height - 1)).roundToInt().coerceIn(0, bmp.height - 1)
        loupeDrawer.drawLoupeWithCrosshair(
            canvas = canvas,
            viewWidth = rootContainer.width.toFloat(),
            viewHeight = rootContainer.height.toFloat(),
            bitmap = bmp,
            sampleBmpX = px,
            sampleBmpY = py,
            touchX = touchRootX,
            touchY = touchRootY,
            sampledColor = lastSampledColor,
            showLoupe = true,
            flipThresholdTopPx = 52f * resources.displayMetrics.density
        )
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = targetBmp ?: return
        if (bmp.isRecycled) return
        val rect = currentDrawRect()
        canvas.drawRect(rect, checkerPaint)
        bmpPaint.isFilterBitmap = rect.width() <= bmp.width * 1.35f
        canvas.drawBitmap(bmp, null, rect, bmpPaint)

        if (!isSamplingDrag) {
            val cx = rect.left + crossNormX * rect.width()
            val cy = rect.top + crossNormY * rect.height()
            val crossColor = if (pickingEnabled) {
                lastSampledColor
            } else {
                Color.argb(110, Color.red(lastSampledColor), Color.green(lastSampledColor), Color.blue(lastSampledColor))
            }
            loupeDrawer.drawCrosshairOnly(canvas, cx, cy, crossColor)
        }

        if (zoom > 1.02f) {
            val barThick = 3.5f * resources.displayMetrics.density
            val margin = 4f * resources.displayMetrics.density
            if (rect.height() > height) {
                val thumbH = max(dp(24).toFloat(), height * (height / rect.height()))
                val fracY = ((-rect.top) / (rect.height() - height)).coerceIn(0f, 1f)
                val topY = fracY * (height - thumbH)
                canvas.drawRoundRect(
                    width - barThick - margin, topY,
                    width - margin, topY + thumbH,
                    barThick, barThick, scrollTrackPaint
                )
            }
            if (rect.width() > width) {
                val thumbW = max(dp(24).toFloat(), width * (width / rect.width()))
                val fracX = ((-rect.left) / (rect.width() - width)).coerceIn(0f, 1f)
                val leftX = fracX * (width - thumbW)
                canvas.drawRoundRect(
                    leftX, height - barThick - margin,
                    leftX + thumbW, height - margin,
                    barThick, barThick, scrollTrackPaint
                )
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount >= 2) {
            isMultiTouchGesture = true
            isPanningDrag = false
            isSamplingDrag = false
            lastPanX = (event.getX(0) + event.getX(1)) / 2f
            lastPanY = (event.getY(0) + event.getY(1)) / 2f
            prevFocusX = lastPanX
            prevFocusY = lastPanY
            invalidate()
            onLoupeOverlayInvalidated?.invoke()
        } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.pointerCount == 2) {
            val remIdx = if (event.actionIndex == 0) 1 else 0
            activePointerId = event.getPointerId(remIdx)
            lastPanX = event.getX(remIdx)
            lastPanY = event.getY(remIdx)
        }
        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress) {
            isMultiTouchGesture = true
            isPanningDrag = false
            if (isSamplingDrag) {
                isSamplingDrag = false
                invalidate()
                onLoupeOverlayInvalidated?.invoke()
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                isMultiTouchGesture = false
                lastPanX = event.x
                lastPanY = event.y
                if (handToolEnabled || !pickingEnabled) {
                    isPanningDrag = true
                    isSamplingDrag = false
                } else {
                    isPanningDrag = false
                    isSamplingDrag = true
                    updateCrosshairAt(event.x, event.y)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2 || isMultiTouchGesture) {
                    if (event.pointerCount >= 2) {
                        val mx = (event.getX(0) + event.getX(1)) / 2f
                        val my = (event.getY(0) + event.getY(1)) / 2f
                        panX += mx - lastPanX
                        panY += my - lastPanY
                        lastPanX = mx
                        lastPanY = my
                        clampPan()
                        invalidate()
                    } else if (handToolEnabled || !pickingEnabled) {
                        val pIdx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                        val cx = event.getX(pIdx)
                        val cy = event.getY(pIdx)
                        panX += cx - lastPanX
                        panY += cy - lastPanY
                        lastPanX = cx
                        lastPanY = cy
                        clampPan()
                        invalidate()
                    }
                } else if (handToolEnabled || !pickingEnabled) {
                    isPanningDrag = true
                    isSamplingDrag = false
                    val pIdx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                    val cx = event.getX(pIdx)
                    val cy = event.getY(pIdx)
                    panX += cx - lastPanX
                    panY += cy - lastPanY
                    lastPanX = cx
                    lastPanY = cy
                    clampPan()
                    invalidate()
                } else {
                    isSamplingDrag = true
                    updateCrosshairAt(event.x, event.y)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val shouldCommit = event.actionMasked == MotionEvent.ACTION_UP &&
                    isSamplingDrag && pickingEnabled && !handToolEnabled && !isMultiTouchGesture
                if (shouldCommit) {
                    updateCrosshairAt(event.x, event.y)
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isMultiTouchGesture = false
                isPanningDrag = false
                isSamplingDrag = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                onLoupeOverlayInvalidated?.invoke()
                if (shouldCommit) {
                    onSampleCommitted?.invoke(lastSampledColor)
                }
                return true
            }
        }
        return true
    }

    private fun updateCrosshairAt(x: Float, y: Float) {
        val rect = currentDrawRect()
        if (rect.width() <= 1f || rect.height() <= 1f) return
        crossNormX = ((x - rect.left) / rect.width()).coerceIn(0f, 1f)
        crossNormY = ((y - rect.top) / rect.height()).coerceIn(0f, 1f)
        sampleAtCrosshair()
        invalidate()
        onLoupeOverlayInvalidated?.invoke()
    }
}

internal class GradientThumbView(
    ctx: Context,
    private val dir: GradientDirection,
    private val sx: Float,
    private val sy: Float,
    private val ex: Float,
    private val ey: Float
) : View(ctx) {
    private var stops: List<GradientStop> = GradientFill().stops
    private var isSelected = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rect = RectF()

    fun updateStops(newStops: List<GradientStop>, selected: Boolean) {
        stops = newStops.sortedBy { it.offset }
        isSelected = selected
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val pad = 2f * resources.displayMetrics.density
        rect.set(pad, pad, width - pad, height - pad)
        val w = rect.width().coerceAtLeast(1f)
        val h = rect.height().coerceAtLeast(1f)
        val cols = stops.map { it.color }.toIntArray()
        val pos = stops.map { it.offset.coerceIn(0f, 1f) }.toFloatArray()
        val x0 = rect.left + sx * w
        val y0 = rect.top + sy * h
        val x1 = rect.left + ex * w
        val y1 = rect.top + ey * h
        paint.shader = if (dir == GradientDirection.RADIAL) {
            val r = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(1f)
            RadialGradient(x0, y0, r, cols, pos, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(x0, y0, x1, y1, cols, pos, Shader.TileMode.CLAMP)
        }
        val cr = 4f * resources.displayMetrics.density
        canvas.drawRoundRect(rect, cr, cr, paint)
        paint.shader = null
        borderPaint.strokeWidth = (if (isSelected) 2.5f else 1f) * resources.displayMetrics.density
        borderPaint.color = if (isSelected) Color.parseColor("#1E88E5") else Color.parseColor("#CBD5E1")
        canvas.drawRoundRect(rect, cr, cr, borderPaint)
    }
}

internal class GradientPreviewBox(ctx: Context) : View(ctx) {
    private var dir: GradientDirection = GradientDirection.LINEAR_H
    private var stops: List<GradientStop> = GradientFill().stops
    private var sx = 0f
    private var sy = 0.5f
    private var ex = 1f
    private var ey = 0.5f
    private var draggingHandle = 0

    var onHandlesChanged: ((Float, Float, Float, Float) -> Unit)? = null

    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    private val lineShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0)
        strokeWidth = 2.6f * ctx.resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.6f * ctx.resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 255, 255, 255) }
    private val handleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#475569")
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * ctx.resources.displayMetrics.density
    }
    private val arrowPath = Path()
    private val boxRect = RectF()

    fun updateState(
        newDir: GradientDirection,
        newStops: List<GradientStop>,
        nsx: Float,
        nsy: Float,
        nex: Float,
        ney: Float
    ) {
        dir = newDir
        stops = newStops.sortedBy { it.offset }
        sx = nsx.coerceIn(0f, 1f)
        sy = nsy.coerceIn(0f, 1f)
        ex = nex.coerceIn(0f, 1f)
        ey = ney.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        boxRect.set(0f, 0f, w, h)
        canvas.drawRect(boxRect, checkerPaint)

        val cols = stops.map { it.color }.toIntArray()
        val pos = stops.map { it.offset.coerceIn(0f, 1f) }.toFloatArray()
        val x0 = sx * w
        val y0 = sy * h
        val x1 = ex * w
        val y1 = ey * h

        gradPaint.shader = if (dir == GradientDirection.RADIAL) {
            val r = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(1f)
            RadialGradient(x0, y0, r, cols, pos, Shader.TileMode.CLAMP)
        } else {
            val fx1 = if (kotlin.math.abs(x1 - x0) < 0.5f && kotlin.math.abs(y1 - y0) < 0.5f) x0 + 1f else x1
            LinearGradient(x0, y0, fx1, y1, cols, pos, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(boxRect, gradPaint)
        gradPaint.shader = null

        canvas.drawLine(x0, y0, x1, y1, lineShadowPaint)
        canvas.drawLine(x0, y0, x1, y1, linePaint)
        val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        if (dist > 36f) {
            val angleDeg = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
            val chev = 5f * resources.displayMetrics.density
            for (t in floatArrayOf(0.28f, 0.5f, 0.72f)) {
                val ax = x0 + (x1 - x0) * t
                val ay = y0 + (y1 - y0) * t
                canvas.save()
                canvas.translate(ax, ay)
                canvas.rotate(angleDeg)
                arrowPath.reset()
                arrowPath.moveTo(-chev, -chev)
                arrowPath.lineTo(chev * 0.6f, 0f)
                arrowPath.lineTo(-chev, chev)
                canvas.drawPath(arrowPath, lineShadowPaint)
                canvas.drawPath(arrowPath, linePaint)
                canvas.restore()
            }
        }

        fun drawHandle(hx: Float, hy: Float, active: Boolean) {
            val r = (if (active) 17f else 11.5f) * resources.displayMetrics.density
            canvas.drawCircle(hx, hy, r, handleFill)
            canvas.drawCircle(hx, hy, r, handleRing)
            val innerR = 4.5f * resources.displayMetrics.density
            canvas.drawCircle(hx, hy, innerR, handleRing)
        }
        drawHandle(x0, y0, draggingHandle == 1)
        drawHandle(x1, y1, draggingHandle == 2)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val x0 = sx * w
                val y0 = sy * h
                val x1 = ex * w
                val y1 = ey * h
                val d0 = hypot((event.x - x0).toDouble(), (event.y - y0).toDouble())
                val d1 = hypot((event.x - x1).toDouble(), (event.y - y1).toDouble())
                val hitR = 38f * resources.displayMetrics.density
                draggingHandle = when {
                    d0 <= d1 && d0 <= hitR -> 1
                    d1 <= hitR -> 2
                    d0 <= d1 -> 1
                    else -> 2
                }
                updateDraggedHandle(event.x, event.y, w, h)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingHandle != 0) {
                    updateDraggedHandle(event.x, event.y, w, h)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingHandle = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return true
    }

    private fun updateDraggedHandle(x: Float, y: Float, w: Float, h: Float) {
        val nx = (x / w).coerceIn(0f, 1f)
        val ny = (y / h).coerceIn(0f, 1f)
        if (draggingHandle == 1) {
            sx = nx
            sy = ny
        } else if (draggingHandle == 2) {
            ex = nx
            ey = ny
        }
        onHandlesChanged?.invoke(sx, sy, ex, ey)
        invalidate()
    }
}

internal class GradientStopsBar(ctx: Context) : View(ctx) {
    private var stops: List<GradientStop> = GradientFill().stops
    private var selectedIdx = 0
    private var draggingIdx = -1

    var onSelectStop: ((Int) -> Unit)? = null
    var onMoveStop: ((Int, Float) -> Unit)? = null

    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#CBD5E1")
    }
    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val barRect = RectF()
    private val markerPath = Path()

    fun updateState(newStops: List<GradientStop>, selIdx: Int) {
        stops = newStops.toList()
        selectedIdx = selIdx.coerceIn(0, (stops.size - 1).coerceAtLeast(0))
        invalidate()
    }

    private fun trackBounds(): Pair<Float, Float> {
        val pad = 12f * resources.displayMetrics.density
        return pad to (width - pad).coerceAtLeast(pad + 1f)
    }

    override fun onDraw(canvas: Canvas) {
        val (left, right) = trackBounds()
        val top = 2f * resources.displayMetrics.density
        val barBottom = 26f * resources.displayMetrics.density
        barRect.set(left, top, right, barBottom)

        canvas.drawRect(barRect, checkerPaint)
        val sorted = stops.sortedBy { it.offset }
        if (sorted.size >= 2) {
            val cols = sorted.map { it.color }.toIntArray()
            val pos = sorted.map { it.offset.coerceIn(0f, 1f) }.toFloatArray()
            gradPaint.shader = LinearGradient(left, 0f, right, 0f, cols, pos, Shader.TileMode.CLAMP)
            canvas.drawRect(barRect, gradPaint)
            gradPaint.shader = null
        }
        canvas.drawRect(barRect, barBorder)

        val mw = 7.5f * resources.displayMetrics.density
        val tipY = barBottom + 1f * resources.displayMetrics.density
        val midY = tipY + 6f * resources.displayMetrics.density
        val botY = height - 2f * resources.displayMetrics.density

        for (pass in 0..1) {
            for (i in stops.indices) {
                val isSel = i == selectedIdx
                if ((pass == 0 && isSel) || (pass == 1 && !isSel)) continue
                val st = stops[i]
                val mx = left + st.offset.coerceIn(0f, 1f) * (right - left)
                markerPath.reset()
                markerPath.moveTo(mx, tipY)
                markerPath.lineTo(mx + mw, midY)
                markerPath.lineTo(mx + mw, botY)
                markerPath.lineTo(mx - mw, botY)
                markerPath.lineTo(mx - mw, midY)
                markerPath.close()

                markerFill.color = st.color
                canvas.drawPath(markerPath, markerFill)
                markerBorder.strokeWidth = (if (isSel) 2.2f else 1.2f) * resources.displayMetrics.density
                markerBorder.color = if (isSel) Color.parseColor("#F97316") else Color.parseColor("#64748B")
                canvas.drawPath(markerPath, markerBorder)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val (left, right) = trackBounds()
        val span = (right - left).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                var bestIdx = -1
                var bestDist = Float.MAX_VALUE
                for (i in stops.indices) {
                    val mx = left + stops[i].offset * span
                    val d = kotlin.math.abs(event.x - mx)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                val hitTol = 26f * resources.displayMetrics.density
                if (bestIdx >= 0 && bestDist <= hitTol) {
                    draggingIdx = bestIdx
                    selectedIdx = bestIdx
                    onSelectStop?.invoke(bestIdx)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingIdx in stops.indices) {
                    val newOff = ((event.x - left) / span).coerceIn(0f, 1f)
                    val oldIdx = draggingIdx
                    onMoveStop?.invoke(oldIdx, newOff)
                    draggingIdx = selectedIdx
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingIdx = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }
}
