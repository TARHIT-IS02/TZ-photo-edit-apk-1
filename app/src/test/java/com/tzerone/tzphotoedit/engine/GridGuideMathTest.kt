package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.GridState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GridGuideMathTest {

    @Test
    fun makeEqualGuides_distributesEvenlyAndClampsToRange() {
        assertTrue(GridGuideMath.makeEqualGuides(0).isEmpty())
        assertTrue(GridGuideMath.makeEqualGuides(-5).isEmpty())

        val g3 = GridGuideMath.makeEqualGuides(3)
        assertEquals(listOf(0.25f, 0.5f, 0.75f), g3)

        val capped = GridGuideMath.makeEqualGuides(999)
        assertEquals(GridGuideMath.MAX_GUIDE_COUNT, capped.size)
    }

    @Test
    fun applyAxisCount_updatesAxisAndPreservesValidSelection() {
        val base = GridState(enabled = false, showGuides = false, hGuides = listOf(0.5f), vGuides = listOf(0.5f))
        val (g1, nh1, ni1) = GridGuideMath.applyAxisCount(
            grid = base,
            horizontal = true,
            count = 4,
            preferHorizontal = false,
            currentIndex = 0
        )
        assertTrue(g1.enabled)
        assertTrue(g1.showGuides)
        assertEquals(4, g1.hGuides.size)
        assertEquals(1, g1.vGuides.size)
        assertTrue(nh1)
        assertEquals(0, ni1)

        // Clearing horizontal falls back selection to remaining vertical guide
        val (g2, nh2, ni2) = GridGuideMath.clearAxis(g1, horizontal = true, preferHorizontal = true, currentIndex = 2)
        assertTrue(g2.hGuides.isEmpty())
        assertEquals(false, nh2)
        assertEquals(0, ni2)
    }

    @Test
    fun updateGuidePositionPct_clampsAndModifiesSelectedGuide() {
        val base = GridState(hGuides = listOf(0.25f, 0.75f), vGuides = emptyList())
        val updated = GridGuideMath.updateGuidePositionPct(base, horizontal = true, index = 1, pct = 60)
        assertEquals(0.25f, updated.hGuides[0], 0.0001f)
        assertEquals(0.60f, updated.hGuides[1], 0.0001f)
        assertEquals(60, GridGuideMath.activeGuidePositionPct(updated, horizontal = true, index = 1))

        val clampedLow = GridGuideMath.updateGuidePositionPct(base, horizontal = true, index = 0, pct = 0)
        assertEquals(1, GridGuideMath.activeGuidePositionPct(clampedLow, horizontal = true, index = 0))
        val clampedHigh = GridGuideMath.updateGuidePositionPct(base, horizontal = true, index = 0, pct = 150)
        assertEquals(99, GridGuideMath.activeGuidePositionPct(clampedHigh, horizontal = true, index = 0))
        assertNull(GridGuideMath.activeGuidePositionPct(base, horizontal = false, index = 0))
    }

    @Test
    fun stepGuideSelection_cyclesAcrossHorizontalAndVerticalGuides() {
        val base = GridState(hGuides = listOf(0.25f, 0.75f), vGuides = listOf(0.5f))
        assertEquals(true to 1, GridGuideMath.stepGuideSelection(base, true, 0, +1))
        assertEquals(false to 0, GridGuideMath.stepGuideSelection(base, true, 1, +1))
        assertEquals(true to 0, GridGuideMath.stepGuideSelection(base, false, 0, +1))
        assertEquals(false to 0, GridGuideMath.stepGuideSelection(base, true, 0, -1))

        val empty = GridState(hGuides = emptyList(), vGuides = emptyList())
        assertEquals(true to -1, GridGuideMath.stepGuideSelection(empty, true, 0, +1))
    }
}
