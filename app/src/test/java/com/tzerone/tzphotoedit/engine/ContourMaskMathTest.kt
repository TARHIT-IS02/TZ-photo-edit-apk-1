package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContourMaskMathTest {

    @Test
    fun computeContourStrokeAlpha_buildsCrispRingAroundForegroundAndZeroBeyondRadius() {
        val sw = 21
        val sh = 21
        val orig = IntArray(sw * sh)
        // Single opaque 3x3 block centered at (10, 10)
        for (y in 9..11) {
            for (x in 9..11) {
                orig[y * sw + x] = 255
            }
        }

        val pad = 8
        val radiusPx = 4f
        val res = ContourMaskMath.computeContourStrokeAlpha(orig, sw, sh, pad, radiusPx)
        val w = res.width

        // At distance 2px outside edge: (cx + 1 + 2, cy) = (13, 10) in original coords
        val nearX = 13 + pad
        val nearY = 10 + pad
        assertEquals(255, res.alpha[nearY * w + nearX])

        // Far outside radius (distance 7px from block edge): (18, 10) in original coords
        val farX = 18 + pad
        val farY = 10 + pad
        assertEquals(0, res.alpha[farY * w + farX])
    }

    @Test
    fun computeContourInnerShadowAlpha_staysStrictlyInsideOpaqueSilhouette() {
        val sw = 24
        val sh = 24
        val orig = IntArray(sw * sh)
        for (y in 4 until 20) {
            for (x in 4 until 20) {
                orig[y * sw + x] = 255
            }
        }

        val res = ContourMaskMath.computeContourInnerShadowAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            dx = 2f,
            dy = 2f,
            blur = 4f
        )

        // Transparent exterior pixels must remain strictly zero
        assertEquals(0, res.alpha[0])
        assertEquals(0, res.alpha[2 * sw + 2])
        assertEquals(0, res.alpha[22 * sw + 22])

        // Top-left interior edge shifted into exterior should receive strong inner shadow
        val topLeftEdge = res.alpha[4 * sw + 4]
        val deepCenter = res.alpha[14 * sw + 14]
        assertTrue("Expected edge inner shadow ($topLeftEdge) > deep center ($deepCenter)", topLeftEdge > deepCenter)
        assertTrue(topLeftEdge > 50)
    }

    @Test
    fun computeContourDropShadowAlpha_spreadExpandsShadowHaloSafelyAtMaxBlur() {
        val sw = 20
        val sh = 20
        val orig = IntArray(sw * sh)
        for (y in 8..11) {
            for (x in 8..11) {
                orig[y * sw + x] = 255
            }
        }
        val noSpread = ContourMaskMath.computeContourDropShadowAlpha(orig, sw, sh, blur = 18f, spreadPct = 0)
        val highSpread = ContourMaskMath.computeContourDropShadowAlpha(orig, sw, sh, blur = 18f, spreadPct = 50)

        var sumNoSpread = 0L
        for (a in noSpread.alpha) sumNoSpread += a
        var sumHighSpread = 0L
        for (a in highSpread.alpha) sumHighSpread += a
        assertTrue("High spread ($sumHighSpread) should produce denser/wider halo than 0% ($sumNoSpread)", sumHighSpread > sumNoSpread)

        val maxBlur = ContourMaskMath.computeContourDropShadowAlpha(orig, sw, sh, blur = 60f, spreadPct = 50)
        assertEquals(maxBlur.width * maxBlur.height, maxBlur.alpha.size)
        assertTrue(maxBlur.alpha.any { it > 0 })
    }

    @Test
    fun computeContourInnerShadowAlpha_spreadChokeAmplifiesInteriorBandWithoutLeakingOutside() {
        val sw = 24
        val sh = 24
        val orig = IntArray(sw * sh)
        for (y in 4 until 20) {
            for (x in 4 until 20) {
                orig[y * sw + x] = 255
            }
        }
        val res0 = ContourMaskMath.computeContourInnerShadowAlpha(orig, sw, sh, dx = 3f, dy = 3f, blur = 8f, spreadPct = 0)
        val res50 = ContourMaskMath.computeContourInnerShadowAlpha(orig, sw, sh, dx = 3f, dy = 3f, blur = 8f, spreadPct = 50)

        assertEquals(0, res50.alpha[0])
        assertEquals(0, res50.alpha[22 * sw + 22])
        assertTrue(res50.alpha[5 * sw + 5] >= res0.alpha[5 * sw + 5])
    }

    @Test
    fun computeExtrudedProjectionAlpha_buildsContinuousExtrudedShapeWithoutGaps() {
        val sw = 20
        val sh = 20
        val orig = IntArray(sw * sh)
        for (y in 4..9) {
            for (x in 4..9) {
                orig[y * sw + x] = 255
            }
        }
        val crisp = ContourMaskMath.computeExtrudedProjectionAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            dx = 8f,
            dy = 8f,
            blur = 0f,
            hardnessPct = 100
        )
        // Endpoint near (7 + 8, 7 + 8) = (15, 15) and midpoint (11, 11) must both be solidly filled
        val midIdx = (11 + crisp.originY) * crisp.width + (11 + crisp.originX)
        val endIdx = (15 + crisp.originY) * crisp.width + (15 + crisp.originX)
        assertTrue("Midpoint along extrusion must be filled (${crisp.alpha[midIdx]})", crisp.alpha[midIdx] > 200)
        assertTrue("Endpoint along extrusion must be filled (${crisp.alpha[endIdx]})", crisp.alpha[endIdx] > 180)
        // Far opposite corner must remain strictly 0
        assertEquals(0, crisp.alpha[0])
    }

    @Test
    fun computeExtrudedProjectionAlpha_zeroBlurAndZeroHardness_preservesFullCrispOpacity() {
        val sw = 20
        val sh = 20
        val orig = IntArray(sw * sh)
        for (y in 4..9) {
            for (x in 4..9) {
                orig[y * sw + x] = 255
            }
        }
        val crisp = ContourMaskMath.computeExtrudedProjectionAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            dx = 8f,
            dy = 8f,
            blur = 0f,
            hardnessPct = 0
        )
        val midIdx = (11 + crisp.originY) * crisp.width + (11 + crisp.originX)
        val endIdx = (15 + crisp.originY) * crisp.width + (15 + crisp.originX)
        assertEquals(255, crisp.alpha[midIdx])
        assertEquals(255, crisp.alpha[endIdx])
        assertEquals(0, crisp.alpha[0])
    }

    @Test
    fun computeExtrudedProjectionAlpha_highHardnessLowBlur_yieldsSolidInteriorWithCleanAaEdge() {
        val sw = 24
        val sh = 24
        val orig = IntArray(sw * sh)
        for (y in 6..13) {
            for (x in 6..13) {
                orig[y * sw + x] = 255
            }
        }
        val highHard = ContourMaskMath.computeExtrudedProjectionAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            dx = 6f,
            dy = 6f,
            blur = 1.5f,
            hardnessPct = 95
        )
        val centerIdx = (12 + highHard.originY) * highHard.width + (12 + highHard.originX)
        assertEquals(255, highHard.alpha[centerIdx])
        assertEquals(0, highHard.alpha[0])
    }

    @Test
    fun applyCrispShadowEdgeTransfer_tightensCoreWithoutBinaryJaggies() {
        val src = IntArray(10) { idx -> (idx * 28).coerceIn(0, 255) }
        val dst = IntArray(src.size) { idx ->
            ContourMaskMath.applyCrispShadowEdgeTransfer(src[idx], hardNorm = 1f)
        }

        assertEquals(0, dst[0])
        assertEquals(255, dst[9])
        // Mid-transition values retain multi-level AA gradation instead of snapping purely to 0/255
        val intermediateLevels = dst.count { it in 1..254 }
        assertTrue("Expected smooth AA transition levels, got $intermediateLevels (${dst.toList()})", intermediateLevels >= 2)
    }

    @Test
    fun computeContourGlowAlpha_outerBloomsSmoothlyAndInnerStaysStrictlyInside() {
        val sw = 24
        val sh = 24
        val orig = IntArray(sw * sh)
        for (y in 6..17) {
            for (x in 6..17) {
                orig[y * sw + x] = 255
            }
        }

        val pad = 8
        val outer = ContourMaskMath.computeContourGlowAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            pad = pad,
            radiusPx = 6f,
            spreadPct = 20,
            intensityPct = 80,
            isInner = false
        )
        val nearOut = outer.alpha[(6 + pad) * outer.width + (4 + pad)]
        val farOut = outer.alpha[0]
        assertTrue("Expected outer glow near silhouette ($nearOut > 40)", nearOut > 40)
        assertEquals(0, farOut)

        val inner = ContourMaskMath.computeContourGlowAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            pad = 8,
            radiusPx = 5f,
            spreadPct = 15,
            intensityPct = 85,
            isInner = true
        )
        assertEquals(sw, inner.width)
        assertEquals(sh, inner.height)
        assertEquals(0, inner.alpha[0])
        assertEquals(0, inner.alpha[2 * sw + 2])
        val edgeIn = inner.alpha[6 * sw + 6]
        val deepCenter = inner.alpha[12 * sw + 12]
        assertTrue("Inner glow at border ($edgeIn) should exceed deep interior ($deepCenter)", edgeIn > deepCenter && edgeIn > 60)
    }

    @Test
    fun computeContourRimLightAlpha_lightsFacingEdgeMoreStronglyThanOppositeEdge() {
        val sw = 28
        val sh = 28
        val orig = IntArray(sw * sh)
        for (y in 6..21) {
            for (x in 6..21) {
                orig[y * sw + x] = 255
            }
        }
        val pad = 6
        // Angle 180° points left (-X normal facing left edge x=6..7)
        val rim = ContourMaskMath.computeContourRimLightAlpha(
            origAlpha = orig,
            sw = sw,
            sh = sh,
            pad = pad,
            angleDeg = 180,
            widthPx = 4f,
            softnessPct = 25,
            coveragePct = 45,
            intensityPct = 90,
            outerHaloPx = 3f
        )
        val w = rim.width
        val litLeftEdge = rim.alpha[(14 + pad) * w + (6 + pad)]
        val unlitRightEdge = rim.alpha[(14 + pad) * w + (21 + pad)]
        assertTrue(
            "Facing rim edge ($litLeftEdge) must be brighter than opposite edge ($unlitRightEdge)",
            litLeftEdge > 80 && litLeftEdge > unlitRightEdge
        )
    }
}
