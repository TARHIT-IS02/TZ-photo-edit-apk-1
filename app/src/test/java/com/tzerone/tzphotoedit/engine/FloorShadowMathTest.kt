package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FloorShadowMathTest {

    @Test
    fun `hardness does not resize core shadow footprint`() {
        val soft = FloorShadowMath.computeSpec(
            halfW = 140f,
            expandPct = 50,
            stretchPct = 100,
            hardnessPct = 0,
            blurRadius = 18f
        )
        val mid = FloorShadowMath.computeSpec(
            halfW = 140f,
            expandPct = 50,
            stretchPct = 100,
            hardnessPct = 50,
            blurRadius = 18f
        )
        val hard = FloorShadowMath.computeSpec(
            halfW = 140f,
            expandPct = 50,
            stretchPct = 100,
            hardnessPct = 100,
            blurRadius = 18f
        )

        assertEquals(soft.baseRx, mid.baseRx, 0.001f)
        assertEquals(mid.baseRx, hard.baseRx, 0.001f)
        assertEquals(soft.baseRy, mid.baseRy, 0.001f)
        assertEquals(mid.baseRy, hard.baseRy, 0.001f)
        assertTrue("Hardness should increase plateau hold", hard.plateau > soft.plateau)
        assertTrue("Hardness should strengthen center alpha", hard.centerAlphaScale > soft.centerAlphaScale)
    }

    @Test
    fun `blur radius transitions smoothly from zero through low and max values`() {
        val zero = FloorShadowMath.computeSpec(120f, 50, 100, 60, 0f)
        val one = FloorShadowMath.computeSpec(120f, 50, 100, 60, 1f)
        val two = FloorShadowMath.computeSpec(120f, 50, 100, 60, 2f)
        val max = FloorShadowMath.computeSpec(120f, 50, 100, 60, 60f)

        assertEquals(zero.baseRx, zero.outerRx, 0.001f)
        assertEquals(zero.baseRy, zero.outerRy, 0.001f)
        assertTrue(one.outerRx > zero.outerRx)
        assertTrue(two.outerRx > one.outerRx)
        assertTrue(max.outerRx > two.outerRx)
        assertTrue((one.outerRx - zero.outerRx) < 3f)
    }

    @Test
    fun `gradient stop table is strictly increasing and fades cleanly to zero`() {
        val spec = FloorShadowMath.computeSpec(150f, 40, 120, 45, 24f)
        val table = FloorShadowMath.buildGradientStopTable(spec)
        assertEquals(0f, table.positions.first(), 0.0001f)
        assertEquals(1f, table.positions.last(), 0.0001f)
        assertEquals(0f, table.alphaScales.last(), 0.0001f)

        for (i in 1 until table.positions.size) {
            assertTrue("Stops must be strictly increasing", table.positions[i] > table.positions[i - 1])
            assertTrue("Alpha must be non-increasing", table.alphaScales[i] <= table.alphaScales[i - 1] + 0.0001f)
        }
    }
}
