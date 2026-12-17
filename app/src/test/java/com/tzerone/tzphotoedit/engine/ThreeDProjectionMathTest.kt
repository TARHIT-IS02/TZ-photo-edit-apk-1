package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ThreeDProjectionMathTest {

    @Test
    fun reflectionGeometry_zeroOffsetAndDefaultStretch_isFlushAndUnstretched() {
        val geom = ThreeDProjectionMath.computeReflectionGeometry(
            anchorBottomY = 120f,
            contentHeight = 80f,
            offset = 0f,
            stretchPct = 100
        )
        assertEquals(-1f, geom.scaleY, 0.001f)
        assertEquals(120f, geom.topY, 0.001f)
        assertEquals(200f, geom.bottomY, 0.001f)
    }

    @Test
    fun reflectionGeometry_stretchAndOffsetScaleProportionally() {
        val geom = ThreeDProjectionMath.computeReflectionGeometry(
            anchorBottomY = 50f,
            contentHeight = 100f,
            offset = 12f,
            stretchPct = 150
        )
        assertEquals(-1.5f, geom.scaleY, 0.001f)
        assertEquals(62f, geom.topY, 0.001f)
        assertEquals(212f, geom.bottomY, 0.001f)
    }

    @Test
    fun reflectionGradientProfile_reversesDirectionCleanly() {
        val normal = ThreeDProjectionMath.computeReflectionGradientProfile(
            opacityPct = 80,
            gradientPct = 100,
            reverse = false
        )
        assertEquals(0.80f, normal.alphas[0], 0.001f)
        assertEquals(0.00f, normal.alphas[2], 0.001f)

        val reversed = ThreeDProjectionMath.computeReflectionGradientProfile(
            opacityPct = 80,
            gradientPct = 100,
            reverse = true
        )
        assertEquals(0.00f, reversed.alphas[0], 0.001f)
        assertEquals(0.80f, reversed.alphas[2], 0.001f)
    }

    @Test
    fun perspectiveSliceMatrix_identityAtZeroAnglesAndZeroOffset() {
        val m = ThreeDProjectionMath.computePerspectiveSliceMatrix(0f, 0f, 0f)
        assertEquals(1f, m[0], 1e-5f)
        assertEquals(0f, m[1], 1e-5f)
        assertEquals(0f, m[2], 1e-5f)
        assertEquals(0f, m[3], 1e-5f)
        assertEquals(1f, m[4], 1e-5f)
        assertEquals(0f, m[5], 1e-5f)
        assertEquals(0f, m[6], 1e-5f)
        assertEquals(0f, m[7], 1e-5f)
        assertEquals(1f, m[8], 1e-5f)
    }

    @Test
    fun perspectiveSliceMatrix_separatesDepthSlicesWhenRotatedAroundY() {
        val front = ThreeDProjectionMath.computePerspectiveSliceMatrix(
            rotXDeg = 0f,
            rotYDeg = 35f,
            rotZDeg = 0f,
            offsetX = 0f,
            offsetY = 0f,
            offsetZ = 0f,
            focalDistance = 1000f
        )
        val back = ThreeDProjectionMath.computePerspectiveSliceMatrix(
            rotXDeg = 0f,
            rotYDeg = 35f,
            rotZDeg = 0f,
            offsetX = 0f,
            offsetY = 0f,
            offsetZ = 40f,
            focalDistance = 1000f
        )
        // Z-offset slice must project cleanly in screen X when rotated around Y
        val frontScreenX = front[2] / front[8]
        val backScreenX = back[2] / back[8]
        assertTrue(abs(backScreenX - frontScreenX) > 15f)
        // Perspective foreshortening term m[6] should be non-zero for Y rotation
        assertTrue(abs(front[6]) > 0.0002f)
    }

    @Test
    fun extrusionSlices_backToFrontOrderAndZDepthIncreasesWithDepth() {
        val slices = ThreeDProjectionMath.computeExtrusionSlices(
            depth = 20,
            angleDeg = 135,
            stride = 2,
            hasTilt3D = true,
            simulateLighting = true,
            lightAngleDeg = 45,
            lightIntensityPct = 70
        )
        assertTrue(slices.isNotEmpty())
        assertTrue(slices.first().offsetZ > slices.last().offsetZ)
        assertTrue(slices.first().step == 20)
    }

    @Test
    fun perspectiveVsOblique_projectionMatricesAndExtrusionSlicesBehaveDistinctly() {
        val obliqueMat = ThreeDProjectionMath.computePerspectiveSliceMatrix(
            rotXDeg = 18f,
            rotYDeg = 32f,
            rotZDeg = 10f,
            offsetZ = 40f,
            isPerspective = false
        )
        assertEquals(0f, obliqueMat[6], 1e-6f)
        assertEquals(0f, obliqueMat[7], 1e-6f)
        assertEquals(1f, obliqueMat[8], 1e-6f)
        assertTrue(abs(obliqueMat[2]) > 10f)

        val perspSlices = ThreeDProjectionMath.computeExtrusionSlices(
            depth = 24,
            angleDeg = 135,
            stride = 2,
            hasTilt3D = false,
            simulateLighting = true,
            lightAngleDeg = 45,
            lightIntensityPct = 70,
            isPerspective = true,
            focalDistance = 960f
        )
        val obliqueSlices = ThreeDProjectionMath.computeExtrusionSlices(
            depth = 24,
            angleDeg = 135,
            stride = 2,
            hasTilt3D = false,
            simulateLighting = true,
            lightAngleDeg = 45,
            lightIntensityPct = 70,
            isPerspective = false,
            focalDistance = 960f
        )
        assertTrue(perspSlices.first().scale < 0.98f)
        assertEquals(1f, obliqueSlices.first().scale, 1e-5f)
    }

    @Test
    fun groundShadowSpec_groundsNearBaseWithOffsetsAndSyncsWithRotation() {
        val base = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 200f,
            halfH = 120f,
            offsetX = 0f,
            offsetY = 0f,
            expandPct = 30,
            blur = 16f,
            rotXDeg = 20f,
            rotYDeg = 25f,
            rotZDeg = 40f
        )
        val shifted = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 200f,
            halfH = 120f,
            offsetX = 35f,
            offsetY = 18f,
            expandPct = 30,
            blur = 16f,
            rotXDeg = 20f,
            rotYDeg = 25f,
            rotZDeg = 40f
        )
        assertEquals(base.shiftX + 35f, shifted.shiftX, 0.01f)
        assertEquals(base.contactY + 18f, shifted.contactY, 0.01f)
        assertEquals(base.centerY + 18f, shifted.centerY, 0.01f)
        assertEquals(40f * 0.85f, base.syncRotationDeg, 0.01f)
        assertTrue(abs(base.skewX) > 0.05f)
        assertTrue(base.contactY > 120f)
        assertTrue(base.centerY < base.contactY)
    }

    @Test
    fun extrudedShadowSteps_applyOffsetXAndEaseAlphaSmoothly() {
        val steps = ThreeDProjectionMath.computeExtrudedShadowSteps(
            depth = 20,
            extrudeAngleDeg = 135,
            offsetX = 45f,
            offsetY = -20f,
            expandPct = 50,
            rotXDeg = 0f,
            rotYDeg = 0f,
            stepsCount = 10
        )
        assertEquals(10, steps.size)
        assertTrue(steps.first().alphaWeight > steps.last().alphaWeight)
        assertTrue(steps.last().offsetX > 0f)
    }

    @Test
    fun threeDShadowStretch_scalesExtrudedVectorAndGroundShadowProportionally() {
        val baseVec = ThreeDProjectionMath.computeExtrudedShadowVector(
            depth = 20,
            extrudeAngleDeg = 90,
            offsetX = 0f,
            offsetY = 0f,
            expandPct = 50,
            rotXDeg = 0f,
            rotYDeg = 0f,
            stretchPct = 100
        )
        val doubleVec = ThreeDProjectionMath.computeExtrudedShadowVector(
            depth = 20,
            extrudeAngleDeg = 90,
            offsetX = 0f,
            offsetY = 0f,
            expandPct = 50,
            rotXDeg = 0f,
            rotYDeg = 0f,
            stretchPct = 200
        )
        val halfVec = ThreeDProjectionMath.computeExtrudedShadowVector(
            depth = 20,
            extrudeAngleDeg = 90,
            offsetX = 0f,
            offsetY = 0f,
            expandPct = 50,
            rotXDeg = 0f,
            rotYDeg = 0f,
            stretchPct = 50
        )
        assertEquals(baseVec.second * 2f, doubleVec.second, 0.05f)
        assertEquals(baseVec.second * 0.5f, halfVec.second, 0.05f)

        val baseGround = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 200f,
            halfH = 120f,
            offsetX = 0f,
            offsetY = 0f,
            expandPct = 40,
            blur = 10f,
            rotXDeg = 0f,
            rotYDeg = 0f,
            rotZDeg = 0f,
            stretchPct = 100
        )
        val stretchedGround = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 200f,
            halfH = 120f,
            offsetX = 0f,
            offsetY = 0f,
            expandPct = 40,
            blur = 10f,
            rotXDeg = 0f,
            rotYDeg = 0f,
            rotZDeg = 0f,
            stretchPct = 200
        )
        val shrunkGround = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 200f,
            halfH = 120f,
            offsetX = 0f,
            offsetY = 0f,
            expandPct = 40,
            blur = 10f,
            rotXDeg = 0f,
            rotYDeg = 0f,
            rotZDeg = 0f,
            stretchPct = 50
        )
        assertEquals(baseGround.scaleY * 2f, stretchedGround.scaleY, 0.01f)
        assertEquals(baseGround.scaleY * 0.5f, shrunkGround.scaleY, 0.01f)
        // Base contactY stays pinned under feet regardless of stretch, while cast centerY stretches backward
        assertEquals(baseGround.contactY, stretchedGround.contactY, 0.01f)
        assertEquals(baseGround.contactY, shrunkGround.contactY, 0.01f)
        assertTrue(stretchedGround.centerY < baseGround.centerY)
        assertTrue(shrunkGround.centerY > baseGround.centerY)
    }

    @Test
    fun attachedShadow_findsInkBoundsAndFadesGracefullyFromContactToTip() {
        val w = 32
        val h = 40
        val alpha = IntArray(w * h)
        for (y in 8..31) {
            for (x in 10..21) {
                alpha[y * w + x] = 255
            }
        }
        val bounds = ContourMaskMath.findAlphaInkBounds(alpha, w, h, threshold = 8)!!
        assertEquals(10, bounds.minX)
        assertEquals(8, bounds.minY)
        assertEquals(21, bounds.maxX)
        assertEquals(31, bounds.maxY)

        val mask = ContourMaskMath.computeAttachedShadowAlpha(
            origAlpha = alpha,
            sw = w,
            sh = h,
            blurX = 4f,
            blurY = 12f,
            hardnessPct = 38,
            inkMinY = bounds.minY,
            inkMaxY = bounds.maxY
        )
        assertTrue(mask.padTop > mask.padLeft)
        val centerPx = 15 + mask.padLeft
        val baseSampleY = 26 + mask.padTop
        val edgeContactY = 30 + mask.padTop
        val tipSampleY = 9 + mask.padTop
        val baseAlpha = mask.alpha[baseSampleY * mask.width + centerPx]
        val edgeAlpha = mask.alpha[edgeContactY * mask.width + centerPx]
        val tipAlpha = mask.alpha[tipSampleY * mask.width + centerPx]
        assertTrue(baseAlpha > tipAlpha)
        assertTrue(edgeAlpha > tipAlpha)
        assertTrue(baseAlpha >= 200)
        assertTrue(edgeAlpha >= 120)
    }

    @Test
    fun multiLayerUnionAndTrim_producesTightCombinedBoundingBox() {
        val boxA = LayerTransformMath.computeLocalRectWorldAabb(
            layerX = 200f,
            layerY = 300f,
            rotationDeg = 0f,
            localLeft = -50f,
            localTop = -40f,
            localW = 100f,
            localH = 80f
        )
        val boxB = LayerTransformMath.computeLocalRectWorldAabb(
            layerX = 360f,
            layerY = 340f,
            rotationDeg = 0f,
            localLeft = -40f,
            localTop = -30f,
            localW = 80f,
            localH = 60f
        )
        val union = LayerTransformMath.unionWorldAabbs(listOf(boxA, boxB))
        assertEquals(150f, union[0], 0.01f)
        assertEquals(260f, union[1], 0.01f)
        assertEquals(250f, union[2], 0.01f)
        assertEquals(110f, union[3], 0.01f)

        val trimmed = LayerTransformMath.computeTrimmedWorldBounds(
            layerX = 0f,
            layerY = 0f,
            rotationDeg = 0f,
            worldLeft = union[0],
            worldTop = union[1],
            worldW = union[2],
            worldH = union[3],
            bmpW = 250,
            bmpH = 110,
            trimMinX = 10,
            trimMinY = 5,
            trimMaxX = 239,
            trimMaxY = 104
        )
        assertEquals(275f, trimmed[0], 0.01f)
        assertEquals(315f, trimmed[1], 0.01f)
        assertEquals(230f, trimmed[2], 0.01f)
        assertEquals(100f, trimmed[3], 0.01f)
    }

    @Test
    fun groundShadowSpec_rotates360AroundPinnedContactWithNonDegenerateHorizontalCast() {
        val backLeft = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 120f, halfH = 160f, expandPct = 20, blur = 24f,
            rotXDeg = 0f, rotYDeg = 0f, rotZDeg = 0f, shadowAngleDeg = 236f
        )
        val backRight = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 120f, halfH = 160f, expandPct = 20, blur = 24f,
            rotXDeg = 0f, rotYDeg = 0f, rotZDeg = 0f, shadowAngleDeg = 304f
        )
        val forwardDown = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 120f, halfH = 160f, expandPct = 20, blur = 24f,
            rotXDeg = 0f, rotYDeg = 0f, rotZDeg = 0f, shadowAngleDeg = 90f
        )
        val rightSide = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 120f, halfH = 160f, expandPct = 20, blur = 24f,
            rotXDeg = 0f, rotYDeg = 0f, rotZDeg = 0f, shadowAngleDeg = 0f
        )
        val leftSide = ThreeDProjectionMath.computeGroundShadowSpec(
            halfW = 120f, halfH = 160f, expandPct = 20, blur = 24f,
            rotXDeg = 0f, rotYDeg = 0f, rotZDeg = 0f, shadowAngleDeg = 180f
        )

        // Contact pivot Y remains identical across all 360 degrees
        assertEquals(backLeft.contactY, backRight.contactY, 0.01f)
        assertEquals(backLeft.contactY, forwardDown.contactY, 0.01f)
        assertEquals(backLeft.contactY, rightSide.contactY, 0.01f)

        // Top point (dx=0, dy=-100) casts into expected quadrants
        val headY = -100f
        assertTrue(backLeft.m01 * headY < -10f && backLeft.m11 * headY < -20f) // up-left
        assertTrue(backRight.m01 * headY > 10f && backRight.m11 * headY < -20f) // up-right
        assertTrue(forwardDown.m11 * headY > 20f) // down-forward in front of feet
        assertTrue(rightSide.m01 * headY > 20f) // right
        assertTrue(leftSide.m01 * headY < -20f) // left

        // Sideways 0°/180° never collapse to zero determinant
        val detRight = abs(rightSide.m00 * rightSide.m11 - rightSide.m01 * rightSide.m10)
        val detLeft = abs(leftSide.m00 * leftSide.m11 - leftSide.m01 * leftSide.m10)
        assertTrue(detRight > 0.05f)
        assertTrue(detLeft > 0.05f)
    }

    @Test
    fun attachedShadowMask_hardnessAndSubPixelBlurRespondSmoothly() {
        val w = 32
        val h = 40
        val alpha = IntArray(w * h)
        for (y in 8..31) {
            for (x in 10..21) {
                alpha[y * w + x] = 255
            }
        }
        val soft = ContourMaskMath.computeAttachedShadowAlpha(
            origAlpha = alpha, sw = w, sh = h,
            blurX = 6f, blurY = 14f, hardnessPct = 0, inkMinY = 8, inkMaxY = 31
        )
        val crisp = ContourMaskMath.computeAttachedShadowAlpha(
            origAlpha = alpha, sw = w, sh = h,
            blurX = 6f, blurY = 14f, hardnessPct = 100, inkMinY = 8, inkMaxY = 31
        )
        val slightBlur = ContourMaskMath.computeAttachedShadowAlpha(
            origAlpha = alpha, sw = w, sh = h,
            blurX = 1.2f, blurY = 1.6f, hardnessPct = 38, inkMinY = 8, inkMaxY = 31
        )
        val tipSoft = soft.alpha[(10 + soft.padTop) * soft.width + (15 + soft.padLeft)]
        val tipCrisp = crisp.alpha[(10 + crisp.padTop) * crisp.width + (15 + crisp.padLeft)]
        assertTrue(tipCrisp > tipSoft)
        // Fractional sub-pixel blur still softens the exterior pixel slightly past the hard silhouette
        val justOutside = slightBlur.alpha[(20 + slightBlur.padTop) * slightBlur.width + (9 + slightBlur.padLeft)]
        assertTrue(justOutside > 0)
    }
}
