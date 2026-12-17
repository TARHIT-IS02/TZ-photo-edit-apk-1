package com.tzerone.tzphotoedit.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import com.tzerone.tzphotoedit.engine.SnapEngine
import com.tzerone.tzphotoedit.model.GridState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Hardware-friendly overlay view rendering crisp edge-aligned artboard grid lines
 * (major + zoom subdivisions + center axis hairline) and magnetic snap guide lines
 * when Advanced Grid Tool is enabled.
 */
class GridOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var gridState: GridState = GridState()
    private var advancedEnabled: Boolean = false
    private var stageLeft: Float = 0f
    private var stageTop: Float = 0f
    private var zoomScale: Float = 1f
    private var artboardWidth: Float = 1080f
    private var artboardHeight: Float = 1080f

    private var snapGuideX: Float? = null
    private var snapGuideY: Float? = null
    private var guideLineColor: Int = Color.parseColor("#2F6BFF")

    private var cachedGridSpanW: Float = -1f
    private var cachedGridSpanH: Float = -1f
    private var cachedGridStep: Float = -1f
    private var cachedXLines: FloatArray = FloatArray(0)
    private var cachedYLines: FloatArray = FloatArray(0)

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val subGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val centerAxisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val customGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    private val activeSnapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }

    private fun ensureAlignedLines(aw: Float, ah: Float, step: Float) {
        if (cachedGridSpanW == aw && cachedGridSpanH == ah && cachedGridStep == step) return
        cachedGridSpanW = aw
        cachedGridSpanH = ah
        cachedGridStep = step
        cachedXLines = SnapEngine.computeAlignedAxisLines(aw, step)
        cachedYLines = SnapEngine.computeAlignedAxisLines(ah, step)
    }

    fun updateState(
        grid: GridState,
        advancedGridTool: Boolean,
        stageLeft: Float,
        stageTop: Float,
        baseScale: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        guideHighlightColor: Int,
        activeGuideX: Float? = snapGuideX,
        activeGuideY: Float? = snapGuideY
    ) {
        this.gridState = grid
        this.advancedEnabled = advancedGridTool
        this.stageLeft = stageLeft
        this.stageTop = stageTop
        this.zoomScale = max(0.05f, baseScale)
        this.artboardWidth = max(1f, artboardWidth)
        this.artboardHeight = max(1f, artboardHeight)
        this.guideLineColor = guideHighlightColor
        this.snapGuideX = activeGuideX
        this.snapGuideY = activeGuideY

        val shouldShow = advancedGridTool && (grid.enabled || activeGuideX != null || activeGuideY != null)
        visibility = if (shouldShow) VISIBLE else GONE
        if (shouldShow) invalidate()
    }

    fun setActiveSnapGuides(guideX: Float?, guideY: Float?) {
        if (snapGuideX == guideX && snapGuideY == guideY) return
        snapGuideX = guideX
        snapGuideY = guideY
        val shouldShow = advancedEnabled && (gridState.enabled || guideX != null || guideY != null)
        visibility = if (shouldShow) VISIBLE else GONE
        if (shouldShow) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!advancedEnabled) return

        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 1f || vh <= 1f) return

        val ox = stageLeft
        val oy = stageTop
        val aw = artboardWidth
        val ah = artboardHeight
        val z = zoomScale

        val abRight = ox + aw * z
        val abBottom = oy + ah * z
        val x0 = max(0f, ox)
        val y0 = max(0f, oy)
        val x1 = min(vw, abRight)
        val y1 = min(vh, abBottom)
        if (x1 <= x0 || y1 <= y0) return

        if (gridState.enabled) {
            val step = SnapEngine.computeEffectiveStep(gridState.size, z)
            val sp = step * z
            if (sp >= 2f) {
                ensureAlignedLines(aw, ah, step)
                val alphaFrac = (gridState.opacity / 100f).coerceIn(0.05f, 1f)
                val baseRgb = gridState.color
                val r = Color.red(baseRgb)
                val g = Color.green(baseRgb)
                val b = Color.blue(baseRgb)
                val majorAlpha = (alphaFrac * 185f).roundToInt().coerceIn(14, 235)
                val accentMajorAlpha = (alphaFrac * 235f).roundToInt().coerceIn(22, 255)
                val subAlpha = (majorAlpha * 0.30f).roundToInt().coerceIn(6, 90)
                gridPaint.strokeWidth = 1f
                subGridPaint.color = Color.argb(subAlpha, r, g, b)
                subGridPaint.strokeWidth = 1f
                centerAxisPaint.color = guideLineColor
                centerAxisPaint.alpha = (alphaFrac * 135f).roundToInt().coerceIn(28, 165)

                canvas.save()
                canvas.clipRect(x0, y0, x1, y1)

                val drawSubdivisions = sp >= 40f
                val subCount = 4

                // Vertical aligned lines
                val xLines = cachedXLines
                for (i in 0 until xLines.lastIndex) {
                    val gxStart = ox + xLines[i] * z
                    val gxEnd = ox + xLines[i + 1] * z
                    if (drawSubdivisions && gxEnd >= x0 && gxStart <= x1) {
                        val cellSpan = gxEnd - gxStart
                        val invSub = cellSpan / subCount
                        for (s in 1 until subCount) {
                            val sx = round(gxStart + invSub * s) + 0.5f
                            if (sx > x0 + 0.5f && sx < x1 - 0.5f) {
                                canvas.drawLine(sx, y0, sx, y1, subGridPaint)
                            }
                        }
                    }
                    if (i > 0) {
                        val vx = round(gxStart) + 0.5f
                        if (vx > x0 && vx < x1) {
                            gridPaint.color = Color.argb(if (i % 4 == 0) accentMajorAlpha else majorAlpha, r, g, b)
                            canvas.drawLine(vx, y0, vx, y1, gridPaint)
                        }
                    }
                }

                // Horizontal aligned lines
                val yLines = cachedYLines
                for (j in 0 until yLines.lastIndex) {
                    val gyStart = oy + yLines[j] * z
                    val gyEnd = oy + yLines[j + 1] * z
                    if (drawSubdivisions && gyEnd >= y0 && gyStart <= y1) {
                        val cellSpan = gyEnd - gyStart
                        val invSub = cellSpan / subCount
                        for (s in 1 until subCount) {
                            val sy = round(gyStart + invSub * s) + 0.5f
                            if (sy > y0 + 0.5f && sy < y1 - 0.5f) {
                                canvas.drawLine(x0, sy, x1, sy, subGridPaint)
                            }
                        }
                    }
                    if (j > 0) {
                        val hy = round(gyStart) + 0.5f
                        if (hy > y0 && hy < y1) {
                            gridPaint.color = Color.argb(if (j % 4 == 0) accentMajorAlpha else majorAlpha, r, g, b)
                            canvas.drawLine(x0, hy, x1, hy, gridPaint)
                        }
                    }
                }

                // Crisp artboard center crosshair axis lines in Advanced Grid
                val cxScreen = round(ox + aw * 0.5f * z) + 0.5f
                val cyScreen = round(oy + ah * 0.5f * z) + 0.5f
                if (cxScreen > x0 && cxScreen < x1) {
                    canvas.drawLine(cxScreen, y0, cxScreen, y1, centerAxisPaint)
                }
                if (cyScreen > y0 && cyScreen < y1) {
                    canvas.drawLine(x0, cyScreen, x1, cyScreen, centerAxisPaint)
                }

                // Crisp flush outer boundary lines
                gridPaint.color = Color.argb(majorAlpha, r, g, b)
                canvas.drawRect(ox + 0.5f, oy + 0.5f, abRight - 0.5f, abBottom - 0.5f, gridPaint)

                if (gridState.showGuides) {
                    customGuidePaint.color = guideLineColor
                    customGuidePaint.alpha = (alphaFrac * 190f).toInt().coerceIn(45, 220)
                    for (i in gridState.vGuides.indices) {
                        val gx = round(ox + gridState.vGuides[i] * aw * z) + 0.5f
                        if (gx >= x0 && gx <= x1) {
                            canvas.drawLine(gx, y0, gx, y1, customGuidePaint)
                        }
                    }
                    for (i in gridState.hGuides.indices) {
                        val gy = round(oy + gridState.hGuides[i] * ah * z) + 0.5f
                        if (gy >= y0 && gy <= y1) {
                            canvas.drawLine(x0, gy, x1, gy, customGuidePaint)
                        }
                    }
                }
                canvas.restore()
            }
        }

        val gx = snapGuideX
        val gy = snapGuideY
        if (gx != null || gy != null) {
            activeSnapPaint.color = guideLineColor
            activeSnapPaint.strokeWidth = 1.5f * resources.displayMetrics.density
            if (gx != null) {
                val sx = round(ox + gx * z) + 0.5f
                canvas.drawLine(sx, y0, sx, y1, activeSnapPaint)
            }
            if (gy != null) {
                val sy = round(oy + gy * z) + 0.5f
                canvas.drawLine(x0, sy, x1, sy, activeSnapPaint)
            }
        }
    }
}
