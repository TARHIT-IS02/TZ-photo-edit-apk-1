package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderZoomTierMathTest {

    @Test
    fun quantizeDisplayZoomProducesStableTiersUpTo3200Percent() {
        assertEquals(1.0f, RenderZoomTierMath.quantizeDisplayZoom(0.25f), 0.0001f)
        assertEquals(1.0f, RenderZoomTierMath.quantizeDisplayZoom(1.20f), 0.0001f)
        assertEquals(1.5f, RenderZoomTierMath.quantizeDisplayZoom(1.50f), 0.0001f)
        assertEquals(2.25f, RenderZoomTierMath.quantizeDisplayZoom(2.40f), 0.0001f)
        assertEquals(3.0f, RenderZoomTierMath.quantizeDisplayZoom(3.50f), 0.0001f)
        assertEquals(4.5f, RenderZoomTierMath.quantizeDisplayZoom(4.80f), 0.0001f)
        assertEquals(6.0f, RenderZoomTierMath.quantizeDisplayZoom(10.0f), 0.0001f)
        assertEquals(6.0f, RenderZoomTierMath.quantizeDisplayZoom(32.0f), 0.0001f)
        assertEquals(1.0f, RenderZoomTierMath.quantizeDisplayZoom(Float.NaN), 0.0001f)
    }

    @Test
    fun computeCachedLayerTargetDimScalesReasonablyAndRespectsCaps() {
        // Small layer at 1x zoom stays at sensible minimum instead of forcing 1600px+
        assertEquals(512, RenderZoomTierMath.computeCachedLayerTargetDim(280f, 90f, 1.0f, maxInteractiveCap = 2304))

        // Medium layer scales cleanly in 256px buckets
        assertEquals(1024, RenderZoomTierMath.computeCachedLayerTargetDim(600f, 400f, 1.5f, maxInteractiveCap = 2304))

        // Deep zoom (1000%-3200%) stays capped safely under interactive RAM limit
        assertEquals(2304, RenderZoomTierMath.computeCachedLayerTargetDim(1080f, 1080f, 32.0f, maxInteractiveCap = 2304))
        assertEquals(1792, RenderZoomTierMath.computeCachedLayerTargetDim(1080f, 1080f, 32.0f, maxInteractiveCap = 1792))
    }

    @Test
    fun shouldKnockoutTextStrokeInteriorHandlesZeroReducedAndTranslucentFill() {
        // 100% opaque fill covers interior directly without knockout
        assertFalse(
            RenderZoomTierMath.shouldKnockoutTextStrokeInterior(
                fillOpacityPct = 100,
                layerOpacityFactor = 1.0f,
                hasTexture = false,
                isGradientFill = false,
                fillColorAlpha = 255,
                gradientMinStopAlpha = 255
            )
        )

        // Fill opacity = 0% (stroke-only) MUST knock out interior
        assertTrue(
            RenderZoomTierMath.shouldKnockoutTextStrokeInterior(
                fillOpacityPct = 0,
                layerOpacityFactor = 1.0f,
                hasTexture = false,
                isGradientFill = false,
                fillColorAlpha = 255,
                gradientMinStopAlpha = 255
            )
        )

        // Reduced fill opacity = 45% MUST knock out interior
        assertTrue(
            RenderZoomTierMath.shouldKnockoutTextStrokeInterior(
                fillOpacityPct = 45,
                layerOpacityFactor = 1.0f,
                hasTexture = false,
                isGradientFill = false,
                fillColorAlpha = 255,
                gradientMinStopAlpha = 255
            )
        )

        // Translucent layer opacity < 100% MUST knock out interior
        assertTrue(
            RenderZoomTierMath.shouldKnockoutTextStrokeInterior(
                fillOpacityPct = 100,
                layerOpacityFactor = 0.5f,
                hasTexture = false,
                isGradientFill = false,
                fillColorAlpha = 255,
                gradientMinStopAlpha = 255
            )
        )

        // Translucent solid/gradient color stops MUST knock out interior
        assertTrue(
            RenderZoomTierMath.shouldKnockoutTextStrokeInterior(
                fillOpacityPct = 100,
                layerOpacityFactor = 1.0f,
                hasTexture = false,
                isGradientFill = true,
                fillColorAlpha = 255,
                gradientMinStopAlpha = 180
            )
        )
    }

    @Test
    fun computeStrokeLayerAlphaPreservesStrokeAndOverallLayerOpacity() {
        assertEquals(255, RenderZoomTierMath.computeStrokeLayerAlpha(100, 255, false, 1.0f))
        assertEquals(128, RenderZoomTierMath.computeStrokeLayerAlpha(50, 255, false, 1.0f))
        assertEquals(64, RenderZoomTierMath.computeStrokeLayerAlpha(50, 255, false, 0.5f))
        assertEquals(102, RenderZoomTierMath.computeStrokeLayerAlpha(80, 255, true, 0.5f))
        assertEquals(0, RenderZoomTierMath.computeStrokeLayerAlpha(0, 255, false, 1.0f))
    }
}
