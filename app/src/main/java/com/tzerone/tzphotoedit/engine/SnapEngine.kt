package com.tzerone.tzphotoedit.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure Kotlin grid spacing & magnetic snapping engine implementing the reference design formulas.
 * Kept free of android.* drawing dependencies so geometry math stays deterministic and unit-testable.
 */
object SnapEngine {

    data class SnapAxisResult(
        val delta: Float,
        val guide: Float?
    )

    data class SnapDeltaResult(
        val dx: Float,
        val dy: Float,
        val guideX: Float?,
        val guideY: Float?
    )

    /**
     * Computes zoom-adaptive grid spacing so screen cell spacing never collapses below 8px.
     */
    fun computeEffectiveStep(gridSize: Int, zoom: Float): Float {
        val safeZoom = max(0.05f, zoom)
        var step = gridSize.coerceIn(8, 400).toFloat()
        var guard = 0
        while (step * safeZoom < 8f && guard < 12) {
            step *= 2f
            guard++
        }
        return step
    }

    /**
     * Computes edge-aligned grid line coordinates across [canvasSpan] so every interior cell
     * has equal width/height and outer boundary lines sit flush at 0 and [canvasSpan] with
     * zero partial cutoff cells or stray lines.
     */
    fun computeAlignedAxisLines(canvasSpan: Float, requestedStep: Float): FloatArray {
        val safeSpan = max(1f, canvasSpan)
        val safeStep = requestedStep.coerceAtLeast(8f)
        val count = max(1, (safeSpan / safeStep).roundToInt())
        val cell = safeSpan / count.toFloat()
        val out = FloatArray(count + 1)
        out[0] = 0f
        for (i in 1 until count) {
            out[i] = i * cell
        }
        out[count] = safeSpan
        return out
    }

    fun snapAxis(
        values: FloatArray,
        lines: FloatArray,
        gridEnabled: Boolean,
        gridSize: Int,
        zoom: Float,
        magneticFieldPx: Int,
        snapStrengthPct: Int,
        alignedGridLines: FloatArray? = null
    ): SnapAxisResult {
        val safeZoom = max(0.05f, zoom)
        val fieldF = max(2f, magneticFieldPx.coerceIn(2, 60).toFloat()) / safeZoom
        val strengthT = (snapStrengthPct.coerceIn(0, 100) / 100f).coerceIn(0f, 1f)
        val step = gridSize.coerceIn(8, 400).toFloat()

        var hasBest = false
        var bestAbsD = Float.MAX_VALUE
        var bestD = 0f
        var bestG = 0f

        fun considerCandidate(v: Float, g: Float) {
            val d = g - v
            val ad = abs(d)
            if (ad < fieldF && (!hasBest || ad < bestAbsD)) {
                hasBest = true
                bestAbsD = ad
                bestD = d
                bestG = g
            }
        }

        for (v in values) {
            for (g in lines) {
                considerCandidate(v, g)
            }
            if (gridEnabled) {
                if (alignedGridLines != null && alignedGridLines.isNotEmpty()) {
                    for (g in alignedGridLines) {
                        considerCandidate(v, g)
                    }
                } else {
                    val snappedGrid = (v / step).roundToInt() * step
                    considerCandidate(v, snappedGrid)
                }
            }
        }

        if (!hasBest) return SnapAxisResult(delta = 0f, guide = null)

        val k = strengthT + (1f - strengthT) * (1f - bestAbsD / fieldF)
        val residual = abs(bestD * (1f - k))
        val guide = if (residual < 0.6f / safeZoom) bestG else null
        return SnapAxisResult(delta = bestD * k, guide = guide)
    }

    fun snapDelta(
        left: Float,
        centerX: Float,
        right: Float,
        top: Float,
        centerY: Float,
        bottom: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        gridEnabled: Boolean,
        gridSize: Int,
        zoom: Float,
        magneticFieldPx: Int,
        snapStrengthPct: Int,
        showGuides: Boolean = false,
        vGuidesNorm: List<Float> = emptyList(),
        hGuidesNorm: List<Float> = emptyList(),
        snapGridLines: Boolean = gridEnabled
    ): SnapDeltaResult {
        val linesX = buildAxisLines(canvasWidth, showGuides, vGuidesNorm)
        val linesY = buildAxisLines(canvasHeight, showGuides, hGuidesNorm)
        val effStep = computeEffectiveStep(gridSize, zoom)
        val alignedX = if (gridEnabled && snapGridLines && canvasWidth > 0f) {
            computeAlignedAxisLines(canvasWidth, effStep)
        } else null
        val alignedY = if (gridEnabled && snapGridLines && canvasHeight > 0f) {
            computeAlignedAxisLines(canvasHeight, effStep)
        } else null

        val rx = snapAxis(
            values = floatArrayOf(left, centerX, right),
            lines = linesX,
            gridEnabled = gridEnabled && snapGridLines,
            gridSize = gridSize,
            zoom = zoom,
            magneticFieldPx = magneticFieldPx,
            snapStrengthPct = snapStrengthPct,
            alignedGridLines = alignedX
        )
        val ry = snapAxis(
            values = floatArrayOf(top, centerY, bottom),
            lines = linesY,
            gridEnabled = gridEnabled && snapGridLines,
            gridSize = gridSize,
            zoom = zoom,
            magneticFieldPx = magneticFieldPx,
            snapStrengthPct = snapStrengthPct,
            alignedGridLines = alignedY
        )
        return SnapDeltaResult(dx = rx.delta, dy = ry.delta, guideX = rx.guide, guideY = ry.guide)
    }

    fun snapPoint(
        x: Float,
        y: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        gridEnabled: Boolean,
        gridSize: Int,
        zoom: Float,
        magneticFieldPx: Int,
        snapStrengthPct: Int,
        showGuides: Boolean = false,
        vGuidesNorm: List<Float> = emptyList(),
        hGuidesNorm: List<Float> = emptyList()
    ): SnapDeltaResult {
        val linesX = buildAxisLines(canvasWidth, showGuides, vGuidesNorm)
        val linesY = buildAxisLines(canvasHeight, showGuides, hGuidesNorm)
        val effStep = computeEffectiveStep(gridSize, zoom)
        val alignedX = if (gridEnabled && canvasWidth > 0f) {
            computeAlignedAxisLines(canvasWidth, effStep)
        } else null
        val alignedY = if (gridEnabled && canvasHeight > 0f) {
            computeAlignedAxisLines(canvasHeight, effStep)
        } else null

        val rx = snapAxis(
            values = floatArrayOf(x),
            lines = linesX,
            gridEnabled = gridEnabled,
            gridSize = gridSize,
            zoom = zoom,
            magneticFieldPx = magneticFieldPx,
            snapStrengthPct = snapStrengthPct,
            alignedGridLines = alignedX
        )
        val ry = snapAxis(
            values = floatArrayOf(y),
            lines = linesY,
            gridEnabled = gridEnabled,
            gridSize = gridSize,
            zoom = zoom,
            magneticFieldPx = magneticFieldPx,
            snapStrengthPct = snapStrengthPct,
            alignedGridLines = alignedY
        )
        return SnapDeltaResult(dx = rx.delta, dy = ry.delta, guideX = rx.guide, guideY = ry.guide)
    }

    private fun buildAxisLines(
        canvasSpan: Float,
        showGuides: Boolean,
        guidesNorm: List<Float>
    ): FloatArray {
        val extraCount = if (showGuides) guidesNorm.size else 0
        val out = FloatArray(3 + extraCount)
        out[0] = 0f
        out[1] = canvasSpan * 0.5f
        out[2] = canvasSpan
        if (showGuides) {
            for (i in guidesNorm.indices) {
                out[3 + i] = guidesNorm[i] * canvasSpan
            }
        }
        return out
    }
}
