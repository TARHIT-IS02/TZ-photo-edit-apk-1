package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CutoutEngineTest {

    @Test
    fun cutoutModeAndSelectionOp_exposeAllRequiredVariants() {
        assertEquals(9, CutoutEngine.CutoutMode.values().size)
        assertEquals(
            setOf(
                "LASSO",
                "POLYGON",
                "RECT",
                "ELLIPSE",
                "COLOR_RANGE",
                "QUICK_SELECT",
                "AUTO_SELECT",
                "BRUSH_ERASE",
                "BRUSH_RESTORE"
            ),
            CutoutEngine.CutoutMode.values().map { it.name }.toSet()
        )
        assertEquals(
            listOf(
                CutoutEngine.SelectionOp.NEW,
                CutoutEngine.SelectionOp.ADD,
                CutoutEngine.SelectionOp.SUB,
                CutoutEngine.SelectionOp.INT,
                CutoutEngine.SelectionOp.EXC
            ),
            CutoutEngine.SelectionOp.values().toList()
        )
    }

    @Test
    fun combineMaskValue_andApplyMaskBuffer_respectBooleanOps() {
        assertEquals(180, CutoutEngine.combineMaskValue(120, 180, CutoutEngine.SelectionOp.NEW))
        assertEquals(200, CutoutEngine.combineMaskValue(200, 120, CutoutEngine.SelectionOp.ADD))
        assertEquals(80, CutoutEngine.combineMaskValue(200, 120, CutoutEngine.SelectionOp.SUB))
        assertEquals(120, CutoutEngine.combineMaskValue(200, 120, CutoutEngine.SelectionOp.INT))

        val base = byteArrayOf(0, 200.toByte(), 150.toByte(), 50)
        val incoming = byteArrayOf(100, 100, 220.toByte(), 255.toByte())
        CutoutEngine.applyMaskBuffer(base, incoming, CutoutEngine.SelectionOp.SUB)
        assertArrayEquals(byteArrayOf(0, 100, 0, 0), base)
    }

    @Test
    fun computeMagicWandMask_floodFillsConnectedRegionAndHonorsCancellation() {
        // 4x4 grid: top-left 2x2 is white, rest is black
        val w = 4
        val h = 4
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val pixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x < 2 && y < 2) white else black
        }
        val existing = ByteArray(w * h)

        val mask = CutoutEngine.computeMagicWandMask(
            pixels = pixels,
            existingMask = existing,
            w = w,
            h = h,
            tapX = 0,
            tapY = 0,
            tolerance = 10,
            op = CutoutEngine.SelectionOp.NEW
        )
        assertNotNull(mask)
        val m = mask!!
        for (y in 0 until h) {
            for (x in 0 until w) {
                val expected = if (x < 2 && y < 2) 255 else 0
                assertEquals(expected, m[y * w + x].toInt() and 0xFF)
            }
        }

        // Invalid tap coords return null safely
        assertNull(
            CutoutEngine.computeMagicWandMask(pixels, existing, w, h, -1, 0, 10, CutoutEngine.SelectionOp.NEW)
        )
        // Immediate cancellation returns null
        assertNull(
            CutoutEngine.computeMagicWandMask(
                pixels, existing, w, h, 0, 0, 10, CutoutEngine.SelectionOp.NEW,
                isCancelled = { true }
            )
        )
    }

    @Test
    fun computeColorRangeMask_selectsGlobalMatchingPixelsAcrossDisjointRegions() {
        val w = 4
        val h = 2
        val red = 0xFFFF0000.toInt()
        val blue = 0xFF0000FF.toInt()
        // Red at (0,0) and disjoint (3,1)
        val pixels = intArrayOf(
            red, blue, blue, blue,
            blue, blue, blue, red
        )
        val existing = ByteArray(w * h)
        val out = CutoutEngine.computeColorRangeMask(
            pixels = pixels,
            existingMask = existing,
            w = w,
            h = h,
            tapX = 0,
            tapY = 0,
            tolerance = 20,
            op = CutoutEngine.SelectionOp.NEW
        )!!

        assertEquals(255, out[0].toInt() and 0xFF)
        assertEquals(255, out[7].toInt() and 0xFF)
        assertEquals(0, out[1].toInt() and 0xFF)
        assertEquals(0, out[4].toInt() and 0xFF)
    }

    @Test
    fun computeAutoSubjectMask_isolatesForegroundSubjectFromUniformCorners() {
        val w = 5
        val h = 5
        val bg = 0xFFF2F2F2.toInt()
        val fg = 0xFFCC2244.toInt()
        val pixels = IntArray(w * h) { bg }
        for (y in 1..3) {
            for (x in 1..3) {
                pixels[y * w + x] = fg
            }
        }
        val existing = ByteArray(w * h)
        val out = CutoutEngine.computeAutoSubjectMask(
            pixels = pixels,
            existingMask = existing,
            w = w,
            h = h,
            tapX = 2,
            tapY = 2,
            tolerance = 24,
            op = CutoutEngine.SelectionOp.NEW
        )!!

        assertEquals(255, out[2 * w + 2].toInt() and 0xFF)
        assertEquals(255, out[1 * w + 1].toInt() and 0xFF)
        assertEquals(0, out[0].toInt() and 0xFF)
        assertEquals(0, out[w * h - 1].toInt() and 0xFF)
        assertTrue(out.count { (it.toInt() and 0xFF) > 0 } == 9)
    }

    @Test
    fun maskInversionAndEraseMath_handlesBoundaryAndCustomSelectionValues() {
        val originalMask = byteArrayOf(0, 128.toByte(), 255.toByte(), 64)
        val inverted = ByteArray(originalMask.size) { i ->
            (255 - (originalMask[i].toInt() and 0xFF)).toByte()
        }
        assertArrayEquals(byteArrayOf(255.toByte(), 127, 0, 191.toByte()), inverted)

        // Erase inside inverted mask zeroes out previously unselected regions while keeping selected intact
        val pixelAlpha = 255
        val keepWhenSelected = (pixelAlpha * (255 - (inverted[2].toInt() and 0xFF))) / 255
        val eraseWhenUnselected = (pixelAlpha * (255 - (inverted[0].toInt() and 0xFF))) / 255
        assertEquals(255, keepWhenSelected)
        assertEquals(0, eraseWhenUnselected)
    }
}

