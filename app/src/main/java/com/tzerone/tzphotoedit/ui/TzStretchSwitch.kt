package com.tzerone.tzphotoedit.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.Checkable
import kotlin.math.roundToInt

/**
 * Tactile 46x28dp pill toggle switch matching reference design:
 * smooth spring-like thumb slide with brief horizontal stretch feedback on press/toggle.
 */
class TzStretchSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), Checkable {

    private val density = context.resources.displayMetrics.density
    private val widthPx = (46f * density).roundToInt()
    private val heightPx = (28f * density).roundToInt()

    private var checkedState: Boolean = false
    private var thumbProgress: Float = 0f // 0f = left, 1f = right
    private var stretchProgress: Float = 0f // 0f..1f thumb horizontal stretch

    private var progressAnim: ValueAnimator? = null
    private var stretchAnim: ValueAnimator? = null

    var accentColor: Int = ThemeManager.accentPrimary(ThemeManager.isDark(context))
        set(value) {
            field = value
            invalidate()
        }

    var trackOffColor: Int = if (ThemeManager.isDark(context)) Color.parseColor("#6180808C") else Color.parseColor("#61787886")
        set(value) {
            field = value
            invalidate()
        }

    var borderOffColor: Int = ThemeManager.borderColor(ThemeManager.isDark(context))
        set(value) {
            field = value
            invalidate()
        }

    var onCheckedChangeListener: ((TzStretchSwitch, Boolean) -> Unit)? = null

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
    }
    private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(42, 0, 0, 0)
    }
    private val trackRect = RectF()
    private val thumbRect = RectF()

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onDetachedFromWindow() {
        progressAnim?.cancel()
        progressAnim = null
        stretchAnim?.cancel()
        stretchAnim = null
        super.onDetachedFromWindow()
    }

    fun applyTheme(dark: Boolean) {
        accentColor = ThemeManager.accentPrimary(dark)
        trackOffColor = if (dark) Color.argb(98, 128, 128, 140) else Color.argb(96, 120, 124, 138)
        borderOffColor = ThemeManager.borderColor(dark)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(widthPx, heightPx)
    }

    override fun isChecked(): Boolean = checkedState

    override fun setChecked(checked: Boolean) {
        setChecked(checked, animate = false, notify = false)
    }

    fun setCheckedSilently(checked: Boolean) {
        setChecked(checked, animate = false, notify = false)
    }

    override fun toggle() {
        setChecked(!checkedState, animate = true, notify = true)
    }

    private fun setChecked(checked: Boolean, animate: Boolean, notify: Boolean) {
        val changed = checkedState != checked
        checkedState = checked
        val target = if (checked) 1f else 0f
        if (animate && changed) {
            animateThumbTo(target)
        } else {
            progressAnim?.cancel()
            thumbProgress = target
            stretchProgress = 0f
            invalidate()
        }
        if (notify && changed) {
            onCheckedChangeListener?.invoke(this, checkedState)
        }
    }

    private fun animateThumbTo(target: Float) {
        progressAnim?.cancel()
        progressAnim = ValueAnimator.ofFloat(thumbProgress, target).apply {
            duration = 210L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                thumbProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        animateStretch(0f)
    }

    private fun animateStretch(target: Float) {
        stretchAnim?.cancel()
        stretchAnim = ValueAnimator.ofFloat(stretchProgress, target).apply {
            duration = 130L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                stretchProgress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animateStretch(1f)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                animateStretch(0f)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val inside = event.x in -4f..(width + 4f) && event.y in -4f..(height + 4f)
                if (inside) {
                    toggle()
                    performClick()
                } else {
                    animateStretch(0f)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val inset = 3f * density
        val thumbSize = 22f * density
        val extraStretch = 4f * density * stretchProgress
        val curThumbW = thumbSize + extraStretch
        val radius = h * 0.5f

        trackRect.set(0f, 0f, w, h)
        trackPaint.color = blendColor(trackOffColor, accentColor, thumbProgress)
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint)

        val borderAlpha = ((1f - thumbProgress) * Color.alpha(borderOffColor)).roundToInt().coerceIn(0, 255)
        if (borderAlpha > 0) {
            borderPaint.color = Color.argb(borderAlpha, Color.red(borderOffColor), Color.green(borderOffColor), Color.blue(borderOffColor))
            borderPaint.strokeWidth = 1f * density
            val halfStroke = borderPaint.strokeWidth * 0.5f
            trackRect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
            canvas.drawRoundRect(trackRect, radius, radius, borderPaint)
        }

        val travel = (w - inset * 2f - curThumbW).coerceAtLeast(0f)
        val left = inset + travel * thumbProgress
        val thumbRadius = thumbSize * 0.5f
        val shadowDy = 1.0f * density
        thumbRect.set(left, inset + shadowDy, left + curThumbW, inset + thumbSize + shadowDy)
        canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, thumbShadowPaint)
        thumbRect.set(left, inset, left + curThumbW, inset + thumbSize)
        canvas.drawRoundRect(thumbRect, thumbRadius, thumbRadius, thumbPaint)
    }

    private fun blendColor(from: Int, to: Int, t: Float): Int {
        val inv = 1f - t
        val a = (Color.alpha(from) * inv + Color.alpha(to) * t).roundToInt().coerceIn(0, 255)
        val r = (Color.red(from) * inv + Color.red(to) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(from) * inv + Color.green(to) * t).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(from) * inv + Color.blue(to) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }
}
