package com.tzerone.tzphotoedit.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin helpers for zoom-tier quantization, cached layer bitmap sizing,
 * and clean outer-text-stroke knockout decisions.
 */
object RenderZoomTierMath {

    /**
     * Quantizes continuous pinch/zoom display scale into discrete tiers so offscreen
     * silhouette, blur, and emboss caches never churn by 1px per animation frame.
     */
    fun quantizeDisplayZoom(rawZoom: Float): Float {
        val z = if (rawZoom.isFinite()) rawZoom else 1f
        return when {
            z <= 1.25f -> 1.0f
            z <= 1.85f -> 1.5f
            z <= 2.75f -> 2.25f
            z <= 3.80f -> 3.0f
            z <= 5.50f -> 4.5f
            else -> 6.0f
        }
    }

    /**
     * Computes a quantized offscreen cache target dimension (bucketed to 256px steps)
     * bounded between a sensible natural floor and [maxInteractiveCap] so deep zoom
     * (up to 3200%) stays responsive without 64 MB bitmap thrashing or GC pauses.
     */
    fun computeCachedLayerTargetDim(
        layerWidth: Float,
        layerHeight: Float,
        displayZoom: Float,
        maxInteractiveCap: Int = 2048
    ): Int {
        val cap = maxInteractiveCap.coerceIn(512, 4096)
        val naturalMax = max(layerWidth, layerHeight).coerceAtLeast(64f)
        val minNaturalFloor = min(naturalMax.roundToInt().coerceIn(512, 1024), cap)
        val zoomTier = quantizeDisplayZoom(displayZoom)
        val scaled = (naturalMax * zoomTier).roundToInt()
        val bucketed = ((scaled + 255) / 256) * 256
        return bucketed.coerceIn(minNaturalFloor, cap)
    }

    /**
     * Determines whether text stroke rendering must isolate in a saveLayer and knock out
     * the interior glyph silhouette via DST_OUT so only the outer contour remains clean.
     */
    fun shouldKnockoutTextStrokeInterior(
        fillOpacityPct: Int,
        layerOpacityFactor: Float,
        hasTexture: Boolean,
        isGradientFill: Boolean,
        fillColorAlpha: Int,
        gradientMinStopAlpha: Int
    ): Boolean {
        if (hasTexture) return true
        if (fillOpacityPct.coerceIn(0, 100) < 100) return true
        if (layerOpacityFactor < 0.999f) return true
        val effectiveAlpha = if (isGradientFill) gradientMinStopAlpha else fillColorAlpha
        return effectiveAlpha.coerceIn(0, 255) < 255
    }

    /**
     * Computes composite alpha (0..255) for an isolated outer stroke layer, preserving
     * stroke color alpha, stroke opacity percentage, and overall layer opacity.
     */
    fun computeStrokeLayerAlpha(
        strokeOpacityPct: Int,
        strokeColorAlpha: Int,
        isGradientStroke: Boolean,
        layerOpacityFactor: Float
    ): Int {
        val op = strokeOpacityPct.coerceIn(0, 100) / 100f
        val baseColorAlpha = if (isGradientStroke) 255f else strokeColorAlpha.coerceIn(0, 255).toFloat()
        return ((baseColorAlpha / 255f) * op * layerOpacityFactor.coerceIn(0f, 1f) * 255f)
            .roundToInt()
            .coerceIn(0, 255)
    }
}
