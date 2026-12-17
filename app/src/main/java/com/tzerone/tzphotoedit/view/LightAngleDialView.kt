package com.tzerone.tzphotoedit.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Interactive 360-degree studio light angle dial for Simulate Lighting on Emboss and 3D tools.
 */
class LightAngleDialView(context: Context) : View(context) {

    var angleDeg: Int = 45
        set(value) {
            val norm = ((value % 360) + 360) % 360
            if (field != norm) {
                field = norm
                invalidate()
            }
        }

    var onAngleChanged: ((Int) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val dark: Boolean
        get() = ThemeManager.isDark(context)

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    private val glowMatrix = Matrix()
    private val glowColors = IntArray(2)
    private var cachedGlowAccent: Int = 0
    private var cachedGlowShader: RadialGradient? = null

    private fun dpF(v: Float): Float = v * density

    private fun ensureGlowShader(accent: Int): RadialGradient {
        val existing = cachedGlowShader
        if (existing != null && cachedGlowAccent == accent) {
            return existing
        }
        cachedGlowAccent = accent
        glowColors[0] = Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent))
        glowColors[1] = Color.TRANSPARENT
        return RadialGradient(
            0f,
            0f,
            1f,
            glowColors,
            null,
            Shader.TileMode.CLAMP
        ).also {
            cachedGlowShader = it
        }
    }

    override fun onDetachedFromWindow() {
        RenderCacheManager.setInteractiveDrag(false)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = dark
        val cx = width * 0.5f
        val cy = height * 0.5f
        val outerR = (min(width, height) * 0.5f - dpF(8f)).coerceAtLeast(dpF(18f))

        // Background disc
        fillPaint.shader = null
        fillPaint.color = ThemeManager.cardElevatedBg(d)
        canvas.drawCircle(cx, cy, outerR, fillPaint)

        // Subtle directional light glow from knob toward center (zero per-frame allocations)
        val rad = angleDeg * (PI.toFloat() / 180f)
        val knobR = outerR - dpF(5f)
        val kx = cx + cos(rad) * knobR
        val ky = cy + sin(rad) * knobR
        val accent = ThemeManager.accentBlue(d)

        val glowShader = ensureGlowShader(accent)
        val glowR = (outerR * 1.45f).coerceAtLeast(1f)
        glowMatrix.setScale(glowR, glowR)
        glowMatrix.postTranslate(kx, ky)
        glowShader.setLocalMatrix(glowMatrix)
        beamPaint.shader = glowShader
        canvas.drawCircle(cx, cy, outerR, beamPaint)
        beamPaint.shader = null

        // Outer track ring
        ringPaint.strokeWidth = dpF(1.6f)
        ringPaint.color = ThemeManager.borderColor(d)
        canvas.drawCircle(cx, cy, outerR, ringPaint)

        // 8 compass tick marks
        linePaint.strokeWidth = dpF(1.2f)
        linePaint.color = if (d) Color.parseColor("#64748B") else Color.parseColor("#94A3B8")
        val rIn = outerR - dpF(5f)
        val rOut = outerR - dpF(1f)
        for (i in 0 until 8) {
            val a = i * (PI.toFloat() / 4f)
            val ca = cos(a)
            val sa = sin(a)
            canvas.drawLine(cx + ca * rIn, cy + sa * rIn, cx + ca * rOut, cy + sa * rOut, linePaint)
        }

        // Ray line from center to sun/light orb
        linePaint.strokeWidth = dpF(2f)
        linePaint.color = accent
        canvas.drawLine(cx, cy, kx, ky, linePaint)

        // Center dot + readout
        textPaint.textSize = dpF(11.5f)
        textPaint.color = ThemeManager.textPrimary(d)
        val fm = textPaint.fontMetrics
        canvas.drawText("${angleDeg}°", cx, cy - (fm.ascent + fm.descent) * 0.5f, textPaint)

        // Draggable sun orb
        fillPaint.color = accent
        canvas.drawCircle(kx, ky, dpF(7f), fillPaint)
        ringPaint.strokeWidth = dpF(2f)
        ringPaint.color = Color.WHITE
        canvas.drawCircle(kx, ky, dpF(7f), ringPaint)
    }

    private fun updateAngleFromTouch(ex: Float, ey: Float) {
        val cx = width * 0.5f
        val cy = height * 0.5f
        val deg = Math.toDegrees(atan2((ey - cy).toDouble(), (ex - cx).toDouble()))
        val norm = (((deg.roundToInt()) % 360) + 360) % 360
        if (norm != angleDeg) {
            angleDeg = norm
            onAngleChanged?.invoke(norm)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                RenderCacheManager.setInteractiveDrag(true)
                updateAngleFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateAngleFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                RenderCacheManager.setInteractiveDrag(false)
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
