package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadiusToolMathTest {

    @Test
    fun cornerSpecs_coverAllFourCornersWithAccurateFlipOrientations() {
        val specs = RadiusToolMath.CORNER_SPECS
        assertEquals(4, specs.size)
        assertEquals(setOf(0, 1, 2, 3), specs.map { it.cornerIndex }.toSet())

        val byIdx = specs.associateBy { it.cornerIndex }
        // ic_radius base vector has solid rounded corner at Top-Right (+1, +1)
        assertEquals(-1f to 1f, byIdx[0]!!.let { it.iconScaleX to it.iconScaleY })   // Top-Left: flipped X
        assertEquals(1f to 1f, byIdx[1]!!.let { it.iconScaleX to it.iconScaleY })    // Top-Right: unflipped
        assertEquals(1f to -1f, byIdx[2]!!.let { it.iconScaleX to it.iconScaleY })   // Bottom-Right: flipped Y
        assertEquals(-1f to -1f, byIdx[3]!!.let { it.iconScaleX to it.iconScaleY })  // Bottom-Left: flipped X & Y
    }

    @Test
    fun effectiveInitialRadii_respectsEnabledFlagsAndLegacyShapePercentage() {
        val disabledTopLeft = RadiusToolMath.effectiveInitialRadii(
            rawRadii = listOf(40f, 25f, 15f, 10f),
            legacyUniformPct = 0,
            enabled = listOf(false, true, true, true),
            maxRadius = 100
        )
        assertArrayEquals(floatArrayOf(0f, 25f, 15f, 10f), disabledTopLeft, 0.001f)

        val legacyShape = RadiusToolMath.effectiveInitialRadii(
            rawRadii = null,
            legacyUniformPct = 50,
            enabled = listOf(true, true, true, true),
            maxRadius = 200
        )
        assertArrayEquals(floatArrayOf(100f, 100f, 100f, 100f), legacyShape, 0.001f)
    }

    @Test
    fun applyCornerChange_syncsAllCornersWhenLockedAndIsolatesCornerWhenUnlocked() {
        val radii = floatArrayOf(0f, 0f, 0f, 0f)
        val enabled = booleanArrayOf(false, true, true, true)

        RadiusToolMath.applyCornerChange(radii, enabled, cornerIndex = 1, newValue = 32f, locked = true, maxRadius = 120)
        assertArrayEquals(floatArrayOf(32f, 32f, 32f, 32f), radii, 0.001f)
        assertTrue(enabled.all { it })

        RadiusToolMath.applyCornerChange(radii, enabled, cornerIndex = 2, newValue = 75f, locked = false, maxRadius = 120)
        assertArrayEquals(floatArrayOf(32f, 32f, 75f, 32f), radii, 0.001f)
    }

    @Test
    fun syncOnLockEnabled_andResetAll_updateStatePredictably() {
        val radii = floatArrayOf(12f, 48f, 24f, 6f)
        val enabled = booleanArrayOf(true, false, true, true)

        RadiusToolMath.syncOnLockEnabled(radii, enabled, sourceCornerIndex = 2, maxRadius = 100)
        assertArrayEquals(floatArrayOf(24f, 24f, 24f, 24f), radii, 0.001f)
        assertTrue(enabled.all { it })

        RadiusToolMath.resetAll(radii, enabled)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 0f), radii, 0.001f)
        assertTrue(enabled.all { it })
    }
}
