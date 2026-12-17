package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CropZoomMathTest {

    @Test
    fun computeFitZoom_fitsInsideViewportWithPadding() {
        val z = CropZoomMath.computeFitZoom(
            viewportW = 1000f,
            viewportH = 500f,
            imageW = 2000f,
            imageH = 2000f,
            paddingFactor = 0.9f
        )
        assertEquals(0.225f, z, 0.0001f)
    }

    @Test
    fun zoomAnchoredAt_keepsFocalImagePointFixedInViewport() {
        val viewportW = 1080f
        val viewportH = 1920f
        val imageW = 1000f
        val imageH = 800f
        val focusX = 320f
        val focusY = 640f

        val beforeImg = CropZoomMath.viewToImage(
            focusX, focusY, viewportW, viewportH, imageW, imageH,
            zoom = 1.5f, panX = 40f, panY = -30f
        )
        val next = CropZoomMath.zoomAnchoredAt(
            focusViewX = focusX,
            focusViewY = focusY,
            targetZoom = 3.0f,
            viewportW = viewportW,
            viewportH = viewportH,
            imageW = imageW,
            imageH = imageH,
            currentZoom = 1.5f,
            currentPanX = 40f,
            currentPanY = -30f
        )
        val afterImg = CropZoomMath.viewToImage(
            focusX, focusY, viewportW, viewportH, imageW, imageH,
            zoom = next.zoom, panX = next.panX, panY = next.panY
        )

        assertEquals(beforeImg.first, afterImg.first, 0.01f)
        assertEquals(beforeImg.second, afterImg.second, 0.01f)
    }

    @Test
    fun aspectRatioRect_centersAndFitsTargetRatio() {
        val rect = CropZoomMath.aspectRatioRect(1000f, 1000f, 16f / 9f)
        assertEquals(0f, rect.left, 0.01f)
        assertEquals(1000f, rect.right, 0.01f)
        assertEquals(16f / 9f, rect.width / rect.height, 0.001f)
        assertEquals(500f, rect.centerY, 0.01f)
    }

    @Test
    fun hitCropHandle_prioritizesCornersAndDetectsInteriorMove() {
        val bounds = CropBounds(100f, 100f, 400f, 300f)
        assertEquals(CropHandle.TL, CropZoomMath.hitCropHandle(bounds, 105f, 102f, 20f))
        assertEquals(CropHandle.BR, CropZoomMath.hitCropHandle(bounds, 395f, 295f, 20f))
        assertEquals(CropHandle.MOVE, CropZoomMath.hitCropHandle(bounds, 250f, 200f, 20f))
        assertEquals(CropHandle.NONE, CropZoomMath.hitCropHandle(bounds, 20f, 20f, 20f))
    }

    @Test
    fun resizeCrop_respectsBoundsAndLockedAspectRatio() {
        val start = CropBounds(100f, 100f, 500f, 300f)
        val moved = CropZoomMath.resizeCrop(
            handle = CropHandle.MOVE,
            dx = 900f,
            dy = 900f,
            start = start,
            imageW = 1000f,
            imageH = 800f,
            aspectRatio = null
        )
        assertEquals(600f, moved.left, 0.01f)
        assertEquals(1000f, moved.right, 0.01f)
        assertEquals(600f, moved.top, 0.01f)
        assertEquals(800f, moved.bottom, 0.01f)

        val lockedResize = CropZoomMath.resizeCrop(
            handle = CropHandle.BR,
            dx = 200f,
            dy = 50f,
            start = start,
            imageW = 1000f,
            imageH = 800f,
            aspectRatio = 2f
        )
        assertEquals(2f, lockedResize.width / lockedResize.height, 0.01f)
        assertTrue(lockedResize.right <= 1000f && lockedResize.bottom <= 800f)
    }

    @Test
    fun marqueeSelectionRect_clampsAndSupportsAnyDragDirection() {
        val fwd = CropZoomMath.marqueeSelectionRect(
            startX = 120f,
            startY = 80f,
            curX = 520f,
            curY = 380f,
            imageW = 1000f,
            imageH = 800f
        )
        assertEquals(120f, fwd.left, 0.01f)
        assertEquals(80f, fwd.top, 0.01f)
        assertEquals(520f, fwd.right, 0.01f)
        assertEquals(380f, fwd.bottom, 0.01f)

        val rev = CropZoomMath.marqueeSelectionRect(
            startX = 400f,
            startY = 300f,
            curX = -50f,
            curY = 100f,
            imageW = 1000f,
            imageH = 800f
        )
        assertEquals(0f, rev.left, 0.01f)
        assertEquals(100f, rev.top, 0.01f)
        assertEquals(400f, rev.right, 0.01f)
        assertEquals(300f, rev.bottom, 0.01f)

        val tiny = CropZoomMath.marqueeSelectionRect(
            startX = 200f,
            startY = 200f,
            curX = 204f,
            curY = 205f,
            imageW = 1000f,
            imageH = 800f
        )
        assertTrue(tiny.width >= CropZoomMath.MIN_CROP_SIZE - 0.01f)
        assertTrue(tiny.height >= CropZoomMath.MIN_CROP_SIZE - 0.01f)
    }
}
