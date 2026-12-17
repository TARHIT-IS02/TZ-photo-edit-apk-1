package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapEngineTest {

    @Test
    fun computeEffectiveStep_doublesWhenScreenSpacingDropsBelowEightPx() {
        assertEquals(50f, SnapEngine.computeEffectiveStep(50, 1.0f), 0.001f)
        // 50 * 0.1 = 5 < 8 -> doubles to 100 (100 * 0.1 = 10 >= 8)
        assertEquals(100f, SnapEngine.computeEffectiveStep(50, 0.1f), 0.001f)
        // Clamps extreme inputs cleanly
        assertEquals(8f, SnapEngine.computeEffectiveStep(1, 2.0f), 0.001f)
        assertEquals(400f, SnapEngine.computeEffectiveStep(999, 1.0f), 0.001f)
    }

    @Test
    fun snapDelta_snapsLayerCenterToCanvasCenterAndEmitsGuide() {
        val result = SnapEngine.snapDelta(
            left = 447f,
            centerX = 497f,
            right = 547f,
            top = 497f,
            centerY = 502f,
            bottom = 507f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            gridEnabled = false,
            gridSize = 50,
            zoom = 1f,
            magneticFieldPx = 14,
            snapStrengthPct = 100,
            showGuides = false
        )

        assertEquals(3f, result.dx, 0.001f)
        assertEquals(-2f, result.dy, 0.001f)
        assertEquals(500f, result.guideX!!, 0.001f)
        assertEquals(500f, result.guideY!!, 0.001f)
    }

    @Test
    fun snapDelta_respectsMagneticFieldCutoff() {
        val outside = SnapEngine.snapDelta(
            left = 420f,
            centerX = 470f,
            right = 520f,
            top = 220f,
            centerY = 270f,
            bottom = 320f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            gridEnabled = false,
            gridSize = 50,
            zoom = 1f,
            magneticFieldPx = 14,
            snapStrengthPct = 100
        )

        assertEquals(0f, outside.dx, 0.001f)
        assertEquals(0f, outside.dy, 0.001f)
        assertNull(outside.guideX)
        assertNull(outside.guideY)
    }

    @Test
    fun snapDelta_usesGridLinesWhenGridEnabledAndCustomGuidesWhenShown() {
        // Snap left edge (96) to grid line 100 with 100% strength
        val gridSnap = SnapEngine.snapDelta(
            left = 96f,
            centerX = 146f,
            right = 196f,
            top = 148f,
            centerY = 198f,
            bottom = 248f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            gridEnabled = true,
            gridSize = 50,
            zoom = 1f,
            magneticFieldPx = 14,
            snapStrengthPct = 100
        )
        assertEquals(4f, gridSnap.dx, 0.001f)
        assertEquals(2f, gridSnap.dy, 0.001f)
        assertEquals(100f, gridSnap.guideX!!, 0.001f)
        assertEquals(150f, gridSnap.guideY!!, 0.001f)

        // Snap point to normalized custom guide at 0.30 * 1000 = 300
        val guideSnap = SnapEngine.snapPoint(
            x = 295f,
            y = 746f,
            canvasWidth = 1000f,
            canvasHeight = 1000f,
            gridEnabled = false,
            gridSize = 50,
            zoom = 1f,
            magneticFieldPx = 14,
            snapStrengthPct = 100,
            showGuides = true,
            vGuidesNorm = listOf(0.3f),
            hGuidesNorm = listOf(0.75f)
        )
        assertEquals(5f, guideSnap.dx, 0.001f)
        assertEquals(4f, guideSnap.dy, 0.001f)
        assertNotNull(guideSnap.guideX)
        assertEquals(300f, guideSnap.guideX!!, 0.001f)
        assertEquals(750f, guideSnap.guideY!!, 0.001f)
    }

    @Test
    fun snapAxis_partialStrengthPullsProportionallyWithoutHardGuideLockWhenResidualLarge() {
        val partial = SnapEngine.snapAxis(
            values = floatArrayOf(492f), // distance = 8px to 500
            lines = floatArrayOf(500f),
            gridEnabled = false,
            gridSize = 50,
            zoom = 1f,
            magneticFieldPx = 16,
            snapStrengthPct = 40
        )
        // k = 0.4 + 0.6 * (1 - 8/16) = 0.7 -> delta = 5.6
        assertEquals(5.6f, partial.delta, 0.01f)
        assertTrue(partial.delta > 0f && partial.delta < 8f)
        // Residual = 2.4 >= 0.6 -> no snapped guide indicator yet
        assertNull(partial.guide)
    }

    @Test
    fun computeAlignedAxisLines_hasZeroPartialEdgeCellsOnArbitrarySpans() {
        val lines1080 = SnapEngine.computeAlignedAxisLines(canvasSpan = 1080f, requestedStep = 50f)
        assertEquals(0f, lines1080.first(), 0.0001f)
        assertEquals(1080f, lines1080.last(), 0.0001f)
        val cell = lines1080[1] - lines1080[0]
        for (i in 1 until lines1080.size) {
            assertEquals(cell, lines1080[i] - lines1080[i - 1], 0.01f)
        }

        // Snapping on 1080x1080 with 50px requested grid snaps to the aligned 21st interior line and 1080 edge
        val lastInterior = lines1080[lines1080.lastIndex - 1]
        val snapInterior = SnapEngine.snapPoint(
            x = lastInterior - 3f,
            y = 1077f,
            canvasWidth = 1080f,
            canvasHeight = 1080f,
            gridEnabled = true,
            gridSize = 50,
            zoom = 1f,
            magneticFieldPx = 14,
            snapStrengthPct = 100
        )
        assertEquals(3f, snapInterior.dx, 0.05f)
        assertEquals(3f, snapInterior.dy, 0.05f)
        assertEquals(lastInterior, snapInterior.guideX!!, 0.05f)
        assertEquals(1080f, snapInterior.guideY!!, 0.05f)
    }
}
