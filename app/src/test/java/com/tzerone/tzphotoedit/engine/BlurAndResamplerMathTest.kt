package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlurAndResamplerMathTest {

    @Test
    fun gaussianKernel_isSymmetricAndNormalized() {
        val kernel = BlurEngine.computeGaussianKernel(5)
        assertEquals(11, kernel.size)
        var sum = 0f
        for (w in kernel) sum += w
        assertEquals(1f, sum, 0.001f)
        assertEquals(kernel[0], kernel[10], 0.0001f)
        assertTrue(kernel[5] > kernel[4])
        assertTrue(kernel[4] > kernel[0])
    }

    @Test
    fun lensDiscOffsets_respectsCircularApertureAndRadius() {
        val offsets = BlurEngine.computeLensDiscOffsets(3)
        assertTrue(offsets.isNotEmpty())
        assertTrue(offsets.contains(0 to 0))
        assertFalse(offsets.contains(3 to 3))
        for ((dx, dy) in offsets) {
            assertTrue(dx * dx + dy * dy <= 9)
        }
    }

    @Test
    fun resolutionChange_scalesPixelsWhenResampleEnabledAndClampsSafely() {
        val doubled = AdvanceImageResampler.computeResolutionChange(
            anchorW = 1920f,
            anchorH = 1080f,
            anchorDpi = 300f,
            newDpi = 600f,
            resample = true
        )
        assertEquals(3840f, doubled.widthPx, 0.01f)
        assertEquals(2160f, doubled.heightPx, 0.01f)
        assertFalse(doubled.clamped)

        val lockedNoResample = AdvanceImageResampler.computeResolutionChange(
            anchorW = 1920f,
            anchorH = 1080f,
            anchorDpi = 300f,
            newDpi = 600f,
            resample = false
        )
        assertEquals(1920f, lockedNoResample.widthPx, 0.01f)
        assertEquals(1080f, lockedNoResample.heightPx, 0.01f)

        val clampedMax = AdvanceImageResampler.computeResolutionChange(
            anchorW = 3840f,
            anchorH = 2160f,
            anchorDpi = 72f,
            newDpi = 600f,
            resample = true
        )
        assertTrue(clampedMax.clamped)
        assertEquals(AdvanceImageResampler.MAX_DIM.toFloat(), clampedMax.widthPx, 0.01f)
    }

    @Test
    fun aspectLockedResize_maintainsProportions() {
        val (w, h) = AdvanceImageResampler.computeAspectLockedResize(
            editedPx = 1920f,
            editIsWidth = true,
            link = true,
            aspect = 16f / 9f,
            fallbackOtherPx = 100f
        )
        assertEquals(1920f, w, 0.01f)
        assertEquals(1080f, h, 0.5f)
    }

    @Test
    fun noiseBlendFactor_isResponsiveAcrossAllResamplingModes() {
        for (method in AdvanceImageResampler.ResampleMethod.entries) {
            val zero = AdvanceImageResampler.computeNoiseBlendFactor(method, isUpscale = true, reduceNoisePct = 0)
            val mid = AdvanceImageResampler.computeNoiseBlendFactor(method, isUpscale = true, reduceNoisePct = 50)
            val full = AdvanceImageResampler.computeNoiseBlendFactor(method, isUpscale = true, reduceNoisePct = 100)
            assertTrue("Mode ${method.name} should increase with noise %", full > mid)
            if (method != AdvanceImageResampler.ResampleMethod.SMOOTHER) {
                assertEquals(0f, zero, 0.0001f)
            }
            assertTrue("Mode ${method.name} should stay in [0, 1]", full in 0.1f..1f)
            val downMid = AdvanceImageResampler.computeNoiseBlendFactor(method, isUpscale = false, reduceNoisePct = 50)
            val downFull = AdvanceImageResampler.computeNoiseBlendFactor(method, isUpscale = false, reduceNoisePct = 100)
            assertTrue("Mode ${method.name} downscale should increase with noise %", downFull > downMid)
        }
    }

    @Test
    fun bevelHeightMap_tapersSmoothlyInsideOpaqueRegionAndStaysZeroOutside() {
        val w = 15
        val h = 15
        val alpha = FloatArray(w * h)
        for (y in 4..10) {
            for (x in 4..10) {
                alpha[y * w + x] = 1f
            }
        }
        val height = BlurEngine.computeBevelHeightMapFromAlpha(alpha, w, h, bevel = 22)
        // Transparent border stays strictly zero
        assertEquals(0f, height[0], 0.0001f)
        assertEquals(0f, height[3 * w + 7], 0.0001f)
        // Center of solid square reaches higher height than edge pixel inside square
        val edgeHeight = height[4 * w + 7]
        val centerHeight = height[7 * w + 7]
        assertTrue("Interior edge should bevel (>0)", edgeHeight > 0.05f)
        assertTrue("Center should be taller than bevel edge ($centerHeight > $edgeHeight)", centerHeight > edgeHeight)
    }

    @Test
    fun fibonacciBokehOffsets_capsSamplesAndStaysWithinRadius() {
        val res = BlurEngine.computeFibonacciBokehOffsets(radius = 80f, sampleCount = 40)
        val xs = res[0]
        val ys = res[1]
        assertEquals(40, xs.size)
        assertEquals(40, ys.size)
        assertEquals(0f, xs[0], 0.0001f)
        assertEquals(0f, ys[0], 0.0001f)
        val maxR = 36.01f
        for (i in xs.indices) {
            val d = kotlin.math.hypot(xs[i], ys[i])
            assertTrue("Sample $i distance $d exceeds capped radius $maxR", d <= maxR)
        }
    }

    @Test
    fun adaptiveMaxWorkDim_capsHeavyModesSafelyWhenInteractiveOrMax() {
        val lensInter = BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.LENS, 1280, true)
        val lensSettled = BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.LENS, 1280, false)
        assertEquals(640, lensInter)
        assertEquals(800, lensSettled)

        val radialInter = BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.RADIAL, 1280, true)
        assertEquals(800, radialInter)

        val gaussSettled = BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.GAUSSIAN, 1280, false)
        assertEquals(1280, gaussSettled)

        val gaussExport4k = BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.GAUSSIAN, 4096, false)
        assertEquals(4096, gaussExport4k)
        val gaussExport8k = BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.GAUSSIAN, 7680, false)
        assertEquals(7680, gaussExport8k)
        val lensExport = BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.LENS, 4096, false)
        assertEquals(3072, lensExport)

        assertEquals(120, BlurEngine.adaptiveMaxWorkDim(com.tzerone.tzphotoedit.model.BlurMode.GAUSSIAN, 120, false))
    }

    @Test
    fun computeEffectiveRadius_clampsAtExtremeMaxBlurValues() {
        assertEquals(0, BlurEngine.computeEffectiveRadius(0, 1f))
        assertEquals(48, BlurEngine.computeEffectiveRadius(60, 1.5f, maxRadius = 48))
        assertEquals(1, BlurEngine.computeEffectiveRadius(60, 0.01f, maxRadius = 48))
    }

    @Test
    fun extrudedProjectionAlpha_staysGaplessAlongLargeVectorWithZeroBlur() {
        val sw = 24
        val sh = 24
        val orig = IntArray(sw * sh)
        for (y in 8..15) {
            for (x in 8..15) {
                orig[y * sw + x] = 255
            }
        }
        val dx = 120f
        val dy = 90f
        val res = ContourMaskMath.computeExtrudedProjectionAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            dx = dx,
            dy = dy,
            blur = 0f,
            hardnessPct = 80,
            maxSteps = 40
        )
        // Even when caller passes small maxSteps=40, gapless ray marching fills every pixel along (0..dx, 0..dy)
        for (i in 0..30) {
            val t = i / 30f
            val px = (res.originX + 12f + dx * t).toInt()
            val py = (res.originY + 12f + dy * t).toInt()
            val a = res.alpha[py * res.width + px]
            assertTrue("Expected solid extruded shadow along ray at t=$t, got $a", a >= 240)
        }
    }
}
