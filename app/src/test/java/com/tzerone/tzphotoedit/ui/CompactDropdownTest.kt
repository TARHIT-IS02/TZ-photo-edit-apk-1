package com.tzerone.tzphotoedit.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompactDropdownTest {

    @Test
    fun startAlignment_preservesLeftAlignedLargeDropdownBehavior() {
        val placement = CompactDropdown.computePopupPlacement(
            align = CompactDropdown.PopupAlign.START,
            triggerWidthPx = 620,
            triggerLeftInWindowPx = 280,
            screenWidthPx = 1080,
            minStartWidthPx = 480,
            minCompactWidthPx = 300,
            contentNeededWidthPx = 500,
            maxWidthPx = 900,
            edgeMarginPx = 24
        )
        assertEquals(620, placement.widthPx)
        assertEquals(0, placement.xOffsetPx)
    }

    @Test
    fun endAlignment_alignsRightEdgeFlushWithCompactTriggerOnRightSideOfDialog() {
        // Simulates "Pixels" unit selector positioned on right side of Image Size dialog
        val triggerWidth = 280
        val triggerLeft = 660
        val placement = CompactDropdown.computePopupPlacement(
            align = CompactDropdown.PopupAlign.END,
            triggerWidthPx = triggerWidth,
            triggerLeftInWindowPx = triggerLeft,
            screenWidthPx = 1080,
            minStartWidthPx = 500,
            minCompactWidthPx = 360,
            contentNeededWidthPx = 420,
            maxWidthPx = 900,
            edgeMarginPx = 24
        )
        assertEquals(420, placement.widthPx)
        assertEquals(triggerWidth - 420, placement.xOffsetPx)
        val popupLeft = triggerLeft + placement.xOffsetPx
        val popupRight = popupLeft + placement.widthPx
        val triggerRight = triggerLeft + triggerWidth
        assertEquals(triggerRight, popupRight)
    }

    @Test
    fun endAlignment_clampsWithinScreenLeftMarginWhenTriggerNearLeftEdge() {
        val placement = CompactDropdown.computePopupPlacement(
            align = CompactDropdown.PopupAlign.END,
            triggerWidthPx = 120,
            triggerLeftInWindowPx = 40,
            screenWidthPx = 1080,
            minStartWidthPx = 400,
            minCompactWidthPx = 300,
            contentNeededWidthPx = 360,
            maxWidthPx = 900,
            edgeMarginPx = 24
        )
        assertEquals(360, placement.widthPx)
        val popupLeft = 40 + placement.xOffsetPx
        assertEquals(24, popupLeft)
        assertTrue(popupLeft + placement.widthPx <= 1080 - 24)
    }

    @Test
    fun endAlignment_capsPopupWidthAtMaxWidthPx() {
        val placement = CompactDropdown.computePopupPlacement(
            align = CompactDropdown.PopupAlign.END,
            triggerWidthPx = 200,
            triggerLeftInWindowPx = 700,
            screenWidthPx = 1080,
            minStartWidthPx = 500,
            minCompactWidthPx = 300,
            contentNeededWidthPx = 1200,
            maxWidthPx = 800,
            edgeMarginPx = 24
        )
        assertEquals(800, placement.widthPx)
        val popupRight = 700 + placement.xOffsetPx + placement.widthPx
        assertEquals(700 + 200, popupRight)
    }

    @Test
    fun centerAlignment_centersPopupUnderTriggerMidpointAndClampsNearEdge() {
        val triggerW = 100
        val triggerLeft = 500
        val centered = CompactDropdown.computePopupPlacement(
            align = CompactDropdown.PopupAlign.CENTER,
            triggerWidthPx = triggerW,
            triggerLeftInWindowPx = triggerLeft,
            screenWidthPx = 1080,
            minStartWidthPx = 400,
            minCompactWidthPx = 300,
            contentNeededWidthPx = 360,
            maxWidthPx = 900,
            edgeMarginPx = 24
        )
        assertEquals(360, centered.widthPx)
        val triggerCenter = triggerLeft + triggerW / 2
        val popupCenter = triggerLeft + centered.xOffsetPx + centered.widthPx / 2
        assertEquals(triggerCenter, popupCenter)
    }

    @Test
    fun boundedPopupHeight_usesCompactMeasuredHeightWhenSmallerThanCap() {
        val height = CompactDropdown.computeBoundedPopupHeightPx(
            measuredCardHeightPx = 310,
            screenHeightPx = 2400,
            maxHeightFrac = 0.74f,
            maxCapPx = 1560
        )
        assertEquals(310, height)
    }

    @Test
    fun boundedPopupHeight_clampsToFractionAndMaxCapWhenOversized() {
        val cappedByMax = CompactDropdown.computeBoundedPopupHeightPx(
            measuredCardHeightPx = 2100,
            screenHeightPx = 2400,
            maxHeightFrac = 0.74f,
            maxCapPx = 1560
        )
        assertEquals(1560, cappedByMax)

        val cappedByFrac = CompactDropdown.computeBoundedPopupHeightPx(
            measuredCardHeightPx = 1400,
            screenHeightPx = 1200,
            maxHeightFrac = 0.56f,
            maxCapPx = 1560
        )
        assertEquals(672, cappedByFrac)
    }

    @Test
    fun verticalPlacement_showsBelowWhenSpaceAvailableAndAboveWhenNearBottom() {
        val below = CompactDropdown.computePopupVerticalPlacement(
            anchorTopOnScreenPx = 120,
            anchorHeightPx = 96,
            popupHeightPx = 300,
            screenHeightPx = 2400,
            marginPx = 24,
            gapPx = 8
        )
        assertEquals(false, below.showAbove)
        assertEquals(8, below.yOffsetPx)

        val above = CompactDropdown.computePopupVerticalPlacement(
            anchorTopOnScreenPx = 2150,
            anchorHeightPx = 96,
            popupHeightPx = 300,
            screenHeightPx = 2400,
            marginPx = 24,
            gapPx = 8
        )
        assertEquals(true, above.showAbove)
        assertEquals(-(96 + 300 + 8), above.yOffsetPx)
    }
}
