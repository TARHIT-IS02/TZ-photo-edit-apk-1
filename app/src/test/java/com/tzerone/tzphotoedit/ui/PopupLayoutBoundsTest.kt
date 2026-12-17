package com.tzerone.tzphotoedit.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupLayoutBoundsTest {

    @Test
    fun boundedDialogMaxHeight_respectsFractionWhenUnboundedOrLargerSpec() {
        val screenH = 2400
        val expectedMax = (screenH * 0.86f).toInt() // 2064
        assertEquals(
            expectedMax,
            ThemeManager.computeBoundedDialogMaxHeightPx(
                screenHeightPx = screenH,
                maxHeightFrac = 0.86f,
                incomingSpecSize = 0,
                hasIncomingBound = false
            )
        )
        assertEquals(
            expectedMax,
            ThemeManager.computeBoundedDialogMaxHeightPx(
                screenHeightPx = screenH,
                maxHeightFrac = 0.86f,
                incomingSpecSize = 2400,
                hasIncomingBound = true
            )
        )
    }

    @Test
    fun boundedDialogMaxHeight_clampsToIncomingWindowBoundWhenSmallerThanFraction() {
        // E.g. IME open / split-screen reduces available window height below 0.86 * screenHeight
        assertEquals(
            1100,
            ThemeManager.computeBoundedDialogMaxHeightPx(
                screenHeightPx = 2400,
                maxHeightFrac = 0.86f,
                incomingSpecSize = 1100,
                hasIncomingBound = true
            )
        )
    }

    @Test
    fun scrollableScaffoldHeights_wrapsExactCompactBodyInsteadOfInflatingToAvailHeight() {
        val res = ThemeManager.computeScrollableScaffoldHeights(
            availHeightPx = 2064,
            nonScrollHeightPx = 320,
            measuredScrollHeightPx = 680,
            minScrollHeightPx = 288
        )
        // Must wrap to 320 + 680 = 1000 instead of expanding to 2064
        assertEquals(1744, res.remainingScrollHeightPx)
        assertEquals(1000, res.totalHeightPx)
    }

    @Test
    fun scrollableScaffoldHeights_capsTotalHeightAtAvailableHeightWhenBodyExceedsBudget() {
        val res = ThemeManager.computeScrollableScaffoldHeights(
            availHeightPx = 1200,
            nonScrollHeightPx = 320,
            measuredScrollHeightPx = 1400,
            minScrollHeightPx = 288
        )
        assertEquals(880, res.remainingScrollHeightPx)
        assertEquals(1200, res.totalHeightPx)
        assertTrue(res.totalHeightPx <= 1200)
    }
}
