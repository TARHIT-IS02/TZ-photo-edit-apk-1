package com.tzerone.tzphotoedit.engine.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromaKeyMathTest {

    @Test
    fun processPixel_removesPrimaryAndAdditionalTargetColorsWithinTolerance() {
        val red = 0xFFFF0000.toInt()
        val blue = 0xFF0000FF.toInt()
        val green = 0xFF00FF00.toInt()
        val nearRed = 0xFFFA0505.toInt()
        val targets = ChromaKeyMath.buildTargetColorArray(red, listOf(blue))

        assertEquals(0, (ChromaKeyMath.processPixel(red, targets, 10, 0) ushr 24) and 0xFF)
        assertEquals(0, (ChromaKeyMath.processPixel(nearRed, targets, 10, 0) ushr 24) and 0xFF)
        assertEquals(0, (ChromaKeyMath.processPixel(blue, targets, 10, 0) ushr 24) and 0xFF)
        assertEquals(255, (ChromaKeyMath.processPixel(green, targets, 10, 0) ushr 24) and 0xFF)
    }

    @Test
    fun processPixel_smoothEdgesFeathersBoundaryWithoutAffectingAlreadyTransparentPixels() {
        val black = 0xFF000000.toInt()
        val targets = ChromaKeyMath.buildTargetColorArray(black, emptyList())
        // tolerancePct=5 -> hardDist ~ 22.08; gray(30,30,30) has dist ~ 51.96
        val boundaryGray = 0xFF1E1E1E.toInt()

        val hardAlpha = (ChromaKeyMath.processPixel(boundaryGray, targets, 5, 0) ushr 24) and 0xFF
        val featheredAlpha = (ChromaKeyMath.processPixel(boundaryGray, targets, 5, 100) ushr 24) and 0xFF

        assertEquals(255, hardAlpha)
        assertTrue("Expected partial feather alpha, got $featheredAlpha", featheredAlpha in 1 until 255)

        val transparent = 0x001E1E1E
        assertEquals(transparent, ChromaKeyMath.processPixel(transparent, targets, 5, 100))
    }

    @Test
    fun cacheKeySuffix_distinguishesSmoothEdgesAndAdditionalColors() {
        val k0 = ChromaKeyMath.cacheKeySuffix(0xFFFFFFFF.toInt(), 20, 0, emptyList())
        val kSmooth = ChromaKeyMath.cacheKeySuffix(0xFFFFFFFF.toInt(), 20, 45, emptyList())
        val kExtra = ChromaKeyMath.cacheKeySuffix(0xFFFFFFFF.toInt(), 20, 45, listOf(0xFF00FF00.toInt()))

        assertTrue(k0 != kSmooth)
        assertTrue(kSmooth != kExtra)
    }
}
