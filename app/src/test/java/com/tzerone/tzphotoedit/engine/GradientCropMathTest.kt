package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.GradCropCurve
import com.tzerone.tzphotoedit.model.GradCropDirection
import com.tzerone.tzphotoedit.model.GradCropMode
import com.tzerone.tzphotoedit.model.GradCropPreset
import com.tzerone.tzphotoedit.model.GradientCropConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GradientCropMathTest {

    @Test
    fun snapAngle_snapsAt45DegreeMultiples() {
        val (s0, hit0) = GradientCropMath.snapAngle(2.5f)
        assertTrue(hit0)
        assertEquals(0f, s0, 0.01f)

        val (s45, hit45) = GradientCropMath.snapAngle(43.2f)
        assertTrue(hit45)
        assertEquals(45f, s45, 0.01f)

        val (s90, hit90) = GradientCropMath.snapAngle(93.8f)
        assertTrue(hit90)
        assertEquals(90f, s90, 0.01f)

        val (s360, hit360) = GradientCropMath.snapAngle(357.5f)
        assertTrue(hit360)
        assertEquals(0f, s360, 0.01f)

        val (free, miss) = GradientCropMath.snapAngle(62f)
        assertFalse(miss)
        assertEquals(62f, free, 0.01f)
    }

    @Test
    fun linearMode_fadesFromStartOpacityToEndOpacityAlongAxis() {
        val cfg = GradientCropConfig(
            enabled = true,
            mode = GradCropMode.LINEAR,
            angleDeg = 0f, // Left (0) -> Right (1)
            startPos = 20,
            endPos = 80,
            curve = GradCropCurve.LINEAR,
            startOpacity = 100,
            endOpacity = 0,
            strength = 100
        )
        assertEquals(1f, GradientCropMath.evaluateAlphaNormalized(cfg, 0.10f, 0.5f), 0.01f)
        assertEquals(0.5f, GradientCropMath.evaluateAlphaNormalized(cfg, 0.50f, 0.5f), 0.02f)
        assertEquals(0f, GradientCropMath.evaluateAlphaNormalized(cfg, 0.90f, 0.5f), 0.01f)

        val inverted = cfg.copy(inverted = true)
        assertEquals(0f, GradientCropMath.evaluateAlphaNormalized(inverted, 0.10f, 0.5f), 0.01f)
        assertEquals(1f, GradientCropMath.evaluateAlphaNormalized(inverted, 0.90f, 0.5f), 0.01f)
    }

    @Test
    fun mirroredAndRadialAndEdgesModes_behaveAccurately() {
        val mirrored = GradientCropMath.presetConfig(GradCropPreset.FADE_BOTH_SIDES)
        val centerA = GradientCropMath.evaluateAlphaNormalized(mirrored, 0.5f, 0.5f)
        val leftA = GradientCropMath.evaluateAlphaNormalized(mirrored, 0.02f, 0.5f)
        val rightA = GradientCropMath.evaluateAlphaNormalized(mirrored, 0.98f, 0.5f)
        assertEquals(1f, centerA, 0.01f)
        assertEquals(leftA, rightA, 0.02f)
        assertTrue(leftA < 0.1f)

        val vignette = GradientCropMath.presetConfig(GradCropPreset.SOFT_VIGNETTE)
        assertEquals(1f, GradientCropMath.evaluateAlphaNormalized(vignette, 0.5f, 0.5f), 0.01f)
        assertEquals(0f, GradientCropMath.evaluateAlphaNormalized(vignette, 0.0f, 0.5f), 0.01f)

        val edges = GradientCropConfig(
            enabled = true,
            mode = GradCropMode.EDGES,
            edgeTop = 40,
            edgeBottom = 0,
            edgeLeft = 0,
            edgeRight = 0,
            curve = GradCropCurve.LINEAR,
            startOpacity = 100,
            endOpacity = 0
        )
        assertEquals(0f, GradientCropMath.evaluateAlphaNormalized(edges, 0.5f, 0.0f), 0.01f)
        assertEquals(1f, GradientCropMath.evaluateAlphaNormalized(edges, 0.5f, 0.5f), 0.01f)
    }

    @Test
    fun curvesAndCustomBezier_monotonicInExpectedRange() {
        val base = GradientCropConfig(
            enabled = true,
            curve = GradCropCurve.CUSTOM,
            bezierX1 = 0.25f,
            bezierY1 = 0.1f,
            bezierX2 = 0.25f,
            bezierY2 = 1.0f
        )
        var prev = -1f
        for (i in 0..10) {
            val v = GradientCropMath.evaluateCurve(i / 10f, base)
            assertTrue("Curve must stay in [0, 1]", v in 0f..1f)
            assertTrue("Curve must remain monotonic", v >= prev - 1e-4f)
            prev = v
        }
        assertEquals(0f, GradientCropMath.evaluateCurve(0f, base), 0.001f)
        assertEquals(1f, GradientCropMath.evaluateCurve(1f, base), 0.001f)
    }

    @Test
    fun handleComputationAndDrag_roundTripLinearAndRadial() {
        val cfg = GradientCropConfig(
            enabled = true,
            mode = GradCropMode.LINEAR,
            angleDeg = GradCropDirection.RIGHT.angleDeg,
            startPos = 25,
            endPos = 75
        )
        val handles = GradientCropMath.computeHandlesNormalized(cfg)
        assertEquals(0.25f, handles.startX, 0.02f)
        assertEquals(0.75f, handles.endX, 0.02f)

        val (updated, snapped) = GradientCropMath.applyHandleDragNormalized(
            cfg = cfg,
            handles = handles,
            isStart = false,
            nu = 0.90f,
            nv = 0.50f,
            enableAngleSnap = true
        )
        assertTrue(snapped)
        assertEquals(0f, updated.angleDeg, 0.5f)
        assertEquals(90, updated.endPos)
    }
}
