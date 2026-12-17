package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class ShadowPolarMathTest {

    @Test
    fun normalizeAngleDeg_wrapsNegativesAndMultiples() {
        assertEquals(0, ShadowPolarMath.normalizeAngleDeg(0f))
        assertEquals(0, ShadowPolarMath.normalizeAngleDeg(360f))
        assertEquals(270, ShadowPolarMath.normalizeAngleDeg(-90f))
        assertEquals(45, ShadowPolarMath.normalizeAngleDeg(405f))
        assertEquals(315, ShadowPolarMath.normalizeAngleDeg(-45f))
    }

    @Test
    fun toPolarAndFromPolar_roundTripAcrossAllQuadrants() {
        val cases = listOf(
            0 to 12f,
            45 to 18f,
            90 to 10f,
            135 to 16f,
            180 to 14f,
            225 to 20f,
            270 to 9f,
            315 to 22f
        )
        for ((angle, dist) in cases) {
            val cart = ShadowPolarMath.fromPolar(angle, dist)
            val polar = ShadowPolarMath.toPolar(cart.offsetX, cart.offsetY)
            assertEquals("Angle round-trip mismatch for $angle", angle, polar.angleDeg)
            assertEquals("Distance round-trip mismatch for $angle", dist, polar.distancePx, 0.25f)
        }
    }

    @Test
    fun zeroDistance_usesDefaultAngleWithoutNaN() {
        val polar = ShadowPolarMath.toPolar(0f, 0f)
        assertEquals(90, polar.angleDeg)
        assertEquals(0f, polar.distancePx, 0.001f)

        val cart = ShadowPolarMath.fromPolar(135, -10f)
        assertEquals(0f, cart.offsetX, 0.001f)
        assertEquals(0f, cart.offsetY, 0.001f)
    }

    @Test
    fun roundTrip_handlesExtendedVerticalOffsetRange500() {
        val offsets = listOf(-500f, -350f, 350f, 500f)
        for (oy in offsets) {
            val polar = ShadowPolarMath.toPolar(0f, oy)
            val cart = ShadowPolarMath.fromPolar(polar.angleDeg, polar.distancePx)
            assertEquals(0f, cart.offsetX, 0.25f)
            assertEquals(oy, cart.offsetY, 0.25f)
        }
    }
}
