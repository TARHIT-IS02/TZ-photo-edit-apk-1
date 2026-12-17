package com.tzerone.tzphotoedit.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmoothReorderTouchHelperTest {

    @Test
    fun computeClampedDragDy_strictlyEnforcesTopAndBottomBoundaries() {
        // Row starts at [100, 160], top boundary at 100 (e.g. top layer / locked header boundary)
        assertEquals(0f, SmoothReorderTouchHelper.computeClampedDragDy(
            itemTop = 100,
            itemBottom = 160,
            requestedDy = -45f,
            topBound = 100f,
            bottomBound = 600f
        ), 0.001f)

        // Row at [125, 185] trying to drag -80 up stops strictly at topBound 100 -> -25
        assertEquals(-25f, SmoothReorderTouchHelper.computeClampedDragDy(
            itemTop = 125,
            itemBottom = 185,
            requestedDy = -80f,
            topBound = 100f,
            bottomBound = 600f
        ), 0.001f)

        // Row at [550, 610] trying to drag +50 down clamps to bottomBound 620 -> +10
        assertEquals(10f, SmoothReorderTouchHelper.computeClampedDragDy(
            itemTop = 550,
            itemBottom = 610,
            requestedDy = 50f,
            topBound = 100f,
            bottomBound = 620f
        ), 0.001f)

        // Normal drag well within boundaries passes through unmodified
        assertEquals(42f, SmoothReorderTouchHelper.computeClampedDragDy(
            itemTop = 200,
            itemBottom = 260,
            requestedDy = 42f,
            topBound = 100f,
            bottomBound = 600f
        ), 0.001f)
    }

    @Test
    fun computeBottomFlushOffset_keepsLastItemsAtBottomWithoutForcingUpward() {
        val rvHeight = 500
        val rowHeight = 60
        val itemCount = 20

        // Last item (pos 19) should align flush to bottom (500 - 60 = 440)
        val lastOffset = SmoothReorderTouchHelper.computeBottomFlushOffset(
            rvHeight = rvHeight,
            rowHeight = rowHeight,
            pos = 19,
            itemCount = itemCount
        )
        assertEquals(440, lastOffset)

        // Second-to-last item (pos 18) sits comfortably above bottom with 1 row margin
        val nearBottomOffset = SmoothReorderTouchHelper.computeBottomFlushOffset(
            rvHeight = rvHeight,
            rowHeight = rowHeight,
            pos = 18,
            itemCount = itemCount
        )
        assertTrue(nearBottomOffset in 300..440)

        // Middle item centers smoothly in viewport
        val midOffset = SmoothReorderTouchHelper.computeBottomFlushOffset(
            rvHeight = rvHeight,
            rowHeight = rowHeight,
            pos = 8,
            itemCount = itemCount
        )
        assertEquals((rvHeight - rowHeight) / 2, midOffset)
    }

    @Test
    fun computeClampedVisibleDelta_neverOverscrollsPastTopOrBottom() {
        // Already visible inside [0, 500]
        assertEquals(0, SmoothReorderTouchHelper.computeClampedVisibleDelta(
            childTop = 100,
            childBottom = 160,
            visibleTop = 0,
            visibleBottom = 500,
            currentScrollOffset = 120,
            maxScrollOffset = 400,
            marginPx = 8
        ))

        // Partially below bottom, clamped by remaining scroll range
        val downDelta = SmoothReorderTouchHelper.computeClampedVisibleDelta(
            childTop = 470,
            childBottom = 530,
            visibleTop = 0,
            visibleBottom = 500,
            currentScrollOffset = 380,
            maxScrollOffset = 400,
            marginPx = 8
        )
        assertEquals(20, downDelta)

        // Partially above top, clamped at 0 scroll offset
        val upDelta = SmoothReorderTouchHelper.computeClampedVisibleDelta(
            childTop = -30,
            childBottom = 30,
            visibleTop = 0,
            visibleBottom = 500,
            currentScrollOffset = 15,
            maxScrollOffset = 400,
            marginPx = 8
        )
        assertEquals(-15, upDelta)
    }
}
