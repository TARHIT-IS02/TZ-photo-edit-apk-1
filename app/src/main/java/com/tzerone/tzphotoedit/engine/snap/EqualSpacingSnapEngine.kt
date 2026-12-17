package com.tzerone.tzphotoedit.engine.snap

import com.tzerone.tzphotoedit.engine.LayerTransformMath.LayerBounds
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartSpacingGuide
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Modular magnetic equal-spacing engine for horizontal and vertical object gaps.
 */
object EqualSpacingSnapEngine {

    private const val MAX_NEARBY_LAYERS = 12

    private fun perpendicularSpanGap(aStart: Float, aEnd: Float, bStart: Float, bEnd: Float): Float {
        if (aEnd >= bStart && bEnd >= aStart) return 0f
        return min(abs(aStart - bEnd), abs(bStart - aEnd))
    }

    private fun overlapMid(a0: Float, a1: Float, b0: Float, b1: Float): Float {
        val lo = maxOf(a0, b0)
        val hi = minOf(a1, b1)
        return if (hi >= lo) (lo + hi) * 0.5f else ((a0 + a1) * 0.5f + (b0 + b1) * 0.5f) * 0.5f
    }

    private fun selectNearestLayers(
        rawX: Float,
        rawY: Float,
        allBounds: List<LayerBounds>
    ): List<LayerBounds> {
        if (allBounds.size <= MAX_NEARBY_LAYERS) return allBounds
        return allBounds
            .sortedBy { b ->
                val dx = b.centerX - rawX
                val dy = b.centerY - rawY
                dx * dx + dy * dy
            }
            .take(MAX_NEARBY_LAYERS)
    }

    fun resolveEqualSpacingSnap(
        rawX: Float,
        rawY: Float,
        alignedX: Float,
        alignedY: Float,
        snappedXToObject: Boolean,
        snappedYToObject: Boolean,
        halfW: Float,
        halfH: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        otherBounds: List<LayerBounds>,
        threshold: Float,
        edgeSnapDistX: Float = Float.MAX_VALUE,
        edgeSnapDistY: Float = Float.MAX_VALUE
    ): Triple<Float, Float, List<SmartSpacingGuide>> {
        val allLayerBounds = otherBounds.filter { !it.id.startsWith("__ab_") }
        if (allLayerBounds.isEmpty()) return Triple(alignedX, alignedY, emptyList())

        val layerBounds = selectNearestLayers(rawX, rawY, allLayerBounds)
        val outGuides = ArrayList<SmartSpacingGuide>(6)
        var outX = alignedX
        var outY = alignedY
        val w = halfW * 2f
        val h = halfH * 2f
        val maxCrossGap = maxOf(280f, maxOf(w, h) * 1.4f)

        // --- Horizontal equal-spacing snap (left / right) ---
        val mTop = outY - halfH
        val mBot = outY + halfH
        val canOverrideWeakX = snappedXToObject && edgeSnapDistX < Float.MAX_VALUE
        var bestXDist = when {
            !snappedXToObject -> threshold
            canOverrideWeakX -> threshold * 0.85f
            else -> 1.5f
        }
        var bestTargetX = outX
        var xGapGuides: List<SmartSpacingGuide>? = null

        if (layerBounds.size >= 2) {
            for (i in layerBounds.indices) {
                val a = layerBounds[i]
                for (j in layerBounds.indices) {
                    if (i == j) continue
                    val b = layerBounds[j]
                    if (a.right >= b.left - 1f) continue
                    if (perpendicularSpanGap(a.top, a.bottom, b.top, b.bottom) > maxCrossGap) continue

                    val gapAB = b.left - a.right
                    // Case 1: Moving centered between A and B (A | gap | Moving | gap | B)
                    if (gapAB >= w + 2f &&
                        perpendicularSpanGap(mTop, mBot, a.top, a.bottom) <= maxCrossGap &&
                        perpendicularSpanGap(mTop, mBot, b.top, b.bottom) <= maxCrossGap
                    ) {
                        val targetCx = (a.right + b.left) * 0.5f
                        val dist = abs(rawX - targetCx)
                        if (dist <= bestXDist) {
                            bestXDist = dist
                            bestTargetX = targetCx
                            val eachGap = ((gapAB - w) * 0.5f).roundToInt().coerceAtLeast(1)
                            val cyL = overlapMid(a.top, a.bottom, mTop, mBot)
                            val cyR = overlapMid(mTop, mBot, b.top, b.bottom)
                            xGapGuides = listOf(
                                SmartSpacingGuide(true, a.right, targetCx - halfW, cyL, eachGap),
                                SmartSpacingGuide(true, targetCx + halfW, b.left, cyR, eachGap)
                            )
                        }
                    }

                    // Case 2: Sequence A -> B -> Moving
                    if (gapAB > 2f && perpendicularSpanGap(mTop, mBot, b.top, b.bottom) <= maxCrossGap) {
                        val targetCx = b.right + gapAB + halfW
                        val dist = abs(rawX - targetCx)
                        if (dist <= bestXDist) {
                            bestXDist = dist
                            bestTargetX = targetCx
                            val gPx = gapAB.roundToInt().coerceAtLeast(1)
                            val cy1 = overlapMid(a.top, a.bottom, b.top, b.bottom)
                            val cy2 = overlapMid(b.top, b.bottom, mTop, mBot)
                            xGapGuides = listOf(
                                SmartSpacingGuide(true, a.right, b.left, cy1, gPx),
                                SmartSpacingGuide(true, b.right, targetCx - halfW, cy2, gPx)
                            )
                        }
                    }

                    // Case 3: Sequence Moving -> A -> B
                    if (gapAB > 2f && perpendicularSpanGap(mTop, mBot, a.top, a.bottom) <= maxCrossGap) {
                        val targetCx = a.left - gapAB - halfW
                        val dist = abs(rawX - targetCx)
                        if (dist <= bestXDist) {
                            bestXDist = dist
                            bestTargetX = targetCx
                            val gPx = gapAB.roundToInt().coerceAtLeast(1)
                            val cy1 = overlapMid(mTop, mBot, a.top, a.bottom)
                            val cy2 = overlapMid(a.top, a.bottom, b.top, b.bottom)
                            xGapGuides = listOf(
                                SmartSpacingGuide(true, targetCx + halfW, a.left, cy1, gPx),
                                SmartSpacingGuide(true, a.right, b.left, cy2, gPx)
                            )
                        }
                    }
                }
            }
        }
        if (xGapGuides == null && canvasWidth > 0f) {
            // Margin fallback: match nearest horizontally aligned neighbor's canvas edge margin
            for (a in layerBounds) {
                if (perpendicularSpanGap(mTop, mBot, a.top, a.bottom) > maxCrossGap) continue
                val leftMargin = a.left
                if (leftMargin in 4f..(canvasWidth * 0.45f)) {
                    val targetCx = a.right + leftMargin + halfW
                    val dist = abs(rawX - targetCx)
                    if (dist <= bestXDist) {
                        bestXDist = dist
                        bestTargetX = targetCx
                        val gPx = leftMargin.roundToInt().coerceAtLeast(1)
                        val cy = overlapMid(a.top, a.bottom, mTop, mBot)
                        xGapGuides = listOf(
                            SmartSpacingGuide(true, 0f, a.left, a.centerY, gPx),
                            SmartSpacingGuide(true, a.right, targetCx - halfW, cy, gPx)
                        )
                    }
                }
                val rightMargin = canvasWidth - a.right
                if (rightMargin in 4f..(canvasWidth * 0.45f)) {
                    val targetCx = a.left - rightMargin - halfW
                    val dist = abs(rawX - targetCx)
                    if (dist <= bestXDist) {
                        bestXDist = dist
                        bestTargetX = targetCx
                        val gPx = rightMargin.roundToInt().coerceAtLeast(1)
                        val cy = overlapMid(a.top, a.bottom, mTop, mBot)
                        xGapGuides = listOf(
                            SmartSpacingGuide(true, targetCx + halfW, a.left, cy, gPx),
                            SmartSpacingGuide(true, a.right, canvasWidth, a.centerY, gPx)
                        )
                    }
                }
            }
        }
        if (xGapGuides != null) {
            val applyX = !snappedXToObject || (canOverrideWeakX && bestXDist < edgeSnapDistX)
            if (applyX) {
                outX = bestTargetX
                outGuides.addAll(xGapGuides)
            } else if (abs(outX - bestTargetX) <= 1.5f) {
                outGuides.addAll(xGapGuides)
            }
        }

        // --- Vertical equal-spacing snap (top / bottom) ---
        val mLeft = outX - halfW
        val mRight = outX + halfW
        val canOverrideWeakY = snappedYToObject && edgeSnapDistY < Float.MAX_VALUE
        var bestYDist = when {
            !snappedYToObject -> threshold
            canOverrideWeakY -> threshold * 0.85f
            else -> 1.5f
        }
        var bestTargetY = outY
        var yGapGuides: List<SmartSpacingGuide>? = null

        if (layerBounds.size >= 2) {
            for (i in layerBounds.indices) {
                val a = layerBounds[i]
                for (j in layerBounds.indices) {
                    if (i == j) continue
                    val b = layerBounds[j]
                    if (a.bottom >= b.top - 1f) continue
                    if (perpendicularSpanGap(a.left, a.right, b.left, b.right) > maxCrossGap) continue

                    val gapAB = b.top - a.bottom
                    // Case 1: Moving centered vertically between A and B
                    if (gapAB >= h + 2f &&
                        perpendicularSpanGap(mLeft, mRight, a.left, a.right) <= maxCrossGap &&
                        perpendicularSpanGap(mLeft, mRight, b.left, b.right) <= maxCrossGap
                    ) {
                        val targetCy = (a.bottom + b.top) * 0.5f
                        val dist = abs(rawY - targetCy)
                        if (dist <= bestYDist) {
                            bestYDist = dist
                            bestTargetY = targetCy
                            val eachGap = ((gapAB - h) * 0.5f).roundToInt().coerceAtLeast(1)
                            val cxT = overlapMid(a.left, a.right, mLeft, mRight)
                            val cxB = overlapMid(mLeft, mRight, b.left, b.right)
                            yGapGuides = listOf(
                                SmartSpacingGuide(false, a.bottom, targetCy - halfH, cxT, eachGap),
                                SmartSpacingGuide(false, targetCy + halfH, b.top, cxB, eachGap)
                            )
                        }
                    }

                    // Case 2: Sequence A -> B -> Moving vertically
                    if (gapAB > 2f && perpendicularSpanGap(mLeft, mRight, b.left, b.right) <= maxCrossGap) {
                        val targetCy = b.bottom + gapAB + halfH
                        val dist = abs(rawY - targetCy)
                        if (dist <= bestYDist) {
                            bestYDist = dist
                            bestTargetY = targetCy
                            val gPx = gapAB.roundToInt().coerceAtLeast(1)
                            val cx1 = overlapMid(a.left, a.right, b.left, b.right)
                            val cx2 = overlapMid(b.left, b.right, mLeft, mRight)
                            yGapGuides = listOf(
                                SmartSpacingGuide(false, a.bottom, b.top, cx1, gPx),
                                SmartSpacingGuide(false, b.bottom, targetCy - halfH, cx2, gPx)
                            )
                        }
                    }

                    // Case 3: Sequence Moving -> A -> B vertically
                    if (gapAB > 2f && perpendicularSpanGap(mLeft, mRight, a.left, a.right) <= maxCrossGap) {
                        val targetCy = a.top - gapAB - halfH
                        val dist = abs(rawY - targetCy)
                        if (dist <= bestYDist) {
                            bestYDist = dist
                            bestTargetY = targetCy
                            val gPx = gapAB.roundToInt().coerceAtLeast(1)
                            val cx1 = overlapMid(mLeft, mRight, a.left, a.right)
                            val cx2 = overlapMid(a.left, a.right, b.left, b.right)
                            yGapGuides = listOf(
                                SmartSpacingGuide(false, targetCy + halfH, a.top, cx1, gPx),
                                SmartSpacingGuide(false, a.bottom, b.top, cx2, gPx)
                            )
                        }
                    }
                }
            }
        }
        if (yGapGuides == null && canvasHeight > 0f) {
            // Margin fallback: match nearest vertically aligned neighbor's top/bottom canvas margin
            for (a in layerBounds) {
                if (perpendicularSpanGap(mLeft, mRight, a.left, a.right) > maxCrossGap) continue
                val topMargin = a.top
                if (topMargin in 4f..(canvasHeight * 0.45f)) {
                    val targetCy = a.bottom + topMargin + halfH
                    val dist = abs(rawY - targetCy)
                    if (dist <= bestYDist) {
                        bestYDist = dist
                        bestTargetY = targetCy
                        val gPx = topMargin.roundToInt().coerceAtLeast(1)
                        val cx = overlapMid(a.left, a.right, mLeft, mRight)
                        yGapGuides = listOf(
                            SmartSpacingGuide(false, 0f, a.top, a.centerX, gPx),
                            SmartSpacingGuide(false, a.bottom, targetCy - halfH, cx, gPx)
                        )
                    }
                }
                val bottomMargin = canvasHeight - a.bottom
                if (bottomMargin in 4f..(canvasHeight * 0.45f)) {
                    val targetCy = a.top - bottomMargin - halfH
                    val dist = abs(rawY - targetCy)
                    if (dist <= bestYDist) {
                        bestYDist = dist
                        bestTargetY = targetCy
                        val gPx = bottomMargin.roundToInt().coerceAtLeast(1)
                        val cx = overlapMid(a.left, a.right, mLeft, mRight)
                        yGapGuides = listOf(
                            SmartSpacingGuide(false, targetCy + halfH, a.top, cx, gPx),
                            SmartSpacingGuide(false, a.bottom, canvasHeight, a.centerX, gPx)
                        )
                    }
                }
            }
        }
        if (yGapGuides != null) {
            val applyY = !snappedYToObject || (canOverrideWeakY && bestYDist < edgeSnapDistY)
            if (applyY) {
                outY = bestTargetY
                outGuides.addAll(yGapGuides)
            } else if (abs(outY - bestTargetY) <= 1.5f) {
                outGuides.addAll(yGapGuides)
            }
        }

        return Triple(outX, outY, outGuides)
    }
}
