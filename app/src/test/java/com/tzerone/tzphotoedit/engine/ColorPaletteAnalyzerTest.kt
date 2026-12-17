package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorPaletteAnalyzerTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)

    @Test
    fun analyzePixels_emptyOrTransparentPixels_returnsSafeFallbackPalettes() {
        val empty = ColorPaletteAnalyzer.analyzePixels(IntArray(0), 0, 0)
        assertTrue(empty.primaryColors.isNotEmpty())
        assertTrue(empty.highlightColors.isNotEmpty())
        assertTrue(empty.shadowColors.isNotEmpty())
        assertTrue(empty.primaryGradients.isNotEmpty())
        assertTrue(empty.secondaryGradients.isNotEmpty())

        val flat = IntArray(32 * 32) { argb(40, 120, 220) }
        val flatRes = ColorPaletteAnalyzer.analyzePixels(flat, 32, 32)
        assertTrue(flatRes.primaryColors.isNotEmpty())
        assertTrue(flatRes.highlightColors.isNotEmpty())
        assertTrue(flatRes.shadowColors.isNotEmpty())
        assertTrue(flatRes.primaryGradients.isNotEmpty())
        assertTrue(flatRes.allGradients.all { it.stops.size >= 2 })
    }

    @Test
    fun analyzePixels_richMultiToneGradient_extractsHighlightsShadowsAndCapturesHorizontalAlignment() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val t = x / (w - 1f)
                // Left deep dark shadow indigo -> bright warm highlight yellow-white on right
                val r = (18 + t * 234).toInt().coerceIn(0, 255)
                val g = (24 + t * 226).toInt().coerceIn(0, 255)
                val b = (60 + t * 170).toInt().coerceIn(0, 255)
                pixels[y * w + x] = argb(r, g, b)
            }
        }

        val res = ColorPaletteAnalyzer.analyzePixels(pixels, w, h)
        assertTrue(res.primaryColors.isNotEmpty())
        assertTrue(res.highlightColors.any { ColorPaletteAnalyzer.argbLuminance(it) >= 0.65 })
        assertTrue(res.shadowColors.any { ColorPaletteAnalyzer.argbLuminance(it) <= 0.32 })
        assertTrue(res.primaryGradients.isNotEmpty())
        assertTrue(res.secondaryGradients.isNotEmpty())
        assertEquals(GradientDirection.LINEAR_H, res.detectedDirection)

        val hero = res.primaryGradients.first()
        assertNotNull(hero.startX)
        assertNotNull(hero.endX)
        assertTrue(hero.stops.size >= 2)
        // Left end darker than right end
        assertTrue(
            ColorPaletteAnalyzer.argbLuminance(hero.stops.first().color) <
                ColorPaletteAnalyzer.argbLuminance(hero.stops.last().color)
        )
    }

    @Test
    fun analyzePixels_radialVignette_detectsRadialGradientDirection() {
        val w = 64
        val h = 64
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val dx = (x - 31.5f) / 31.5f
                val dy = (y - 31.5f) / 31.5f
                val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).coerceIn(0.0, 1.0)
                val r = (250 * (1.0 - dist) + 15 * dist).toInt().coerceIn(0, 255)
                val g = (190 * (1.0 - dist) + 20 * dist).toInt().coerceIn(0, 255)
                val b = (60 * (1.0 - dist) + 95 * dist).toInt().coerceIn(0, 255)
                pixels[y * w + x] = argb(r, g, b)
            }
        }
        val res = ColorPaletteAnalyzer.analyzePixels(pixels, w, h)
        assertEquals(GradientDirection.RADIAL, res.detectedDirection)
        assertEquals(GradientDirection.RADIAL, res.primaryGradients.first().type)
    }

    @Test
    fun analyzeGradient_capturesExactSourceGradientAsFirstPrimaryAndNormalizesStops() {
        val srcGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 135f,
            stops = listOf(
                GradientStop(0f, argb(255, 80, 120)),
                GradientStop(0.5f, argb(180, 40, 200)),
                GradientStop(1f, argb(20, 30, 80))
            )
        )
        val res = ColorPaletteAnalyzer.analyzeGradient(srcGrad)
        assertTrue(res.primaryGradients.isNotEmpty())
        val first = res.primaryGradients.first()
        assertEquals(3, first.stops.size)
        assertEquals(GradientDirection.LINEAR_DIAG, first.type)
        assertEquals(135f, first.angle, 0.1f)
        assertNotNull(first.startX)
        assertNotNull(first.startY)
        assertNotNull(first.endX)
        assertNotNull(first.endY)
    }

    @Test
    fun colorHexHslWcagContrastAndHarmonies_computeAccurateValues() {
        val blue = argb(59, 130, 246)
        assertEquals("#3B82F6", ColorPaletteAnalyzer.toHex(blue))

        val hsl = ColorPaletteAnalyzer.rgbToHsl(blue)
        val roundTrip = ColorPaletteAnalyzer.hslToArgb(hsl[0], hsl[1], hsl[2])
        assertTrue(ColorPaletteAnalyzer.colorDist(blue, roundTrip) < 3.0)

        val bwContrast = ColorPaletteAnalyzer.contrastRatio(argb(255, 255, 255), argb(0, 0, 0))
        assertEquals(21.0, bwContrast, 0.05)
        assertEquals("AAA", ColorPaletteAnalyzer.wcagRating(bwContrast))
        assertEquals("Low", ColorPaletteAnalyzer.wcagRating(1.5))

        val harmony = ColorPaletteAnalyzer.buildHarmonySet(blue)
        assertEquals(7, harmony.tintsAndShades.size)
        assertTrue(harmony.complementary.size >= 2)
        assertTrue(harmony.analogous.size >= 3)
        assertTrue(harmony.triadic.size == 3)
        assertTrue(harmony.splitComplementary.size == 3)
        assertTrue(harmony.tetradic.size == 4)
        assertTrue(ColorPaletteAnalyzer.contrastRatio(harmony.suggestedTextColor, blue) >= 4.5)
    }

    @Test
    fun remixGradient_reversesStopsRotatesAngleAndTogglesRadial() {
        val base = GradientFill(
            type = GradientDirection.LINEAR_H,
            angle = 90f,
            stops = listOf(
                GradientStop(0f, argb(255, 0, 0)),
                GradientStop(1f, argb(0, 0, 255))
            )
        )
        val reversed = ColorPaletteAnalyzer.remixGradient(base, reverseStops = true)
        assertEquals(argb(0, 0, 255), reversed.stops.first().color)
        assertEquals(argb(255, 0, 0), reversed.stops.last().color)

        val rotated = ColorPaletteAnalyzer.remixGradient(base, rotateAngleDelta = 45f)
        assertEquals(GradientDirection.LINEAR_DIAG, rotated.type)
        assertEquals(135f, rotated.angle, 0.1f)

        val radial = ColorPaletteAnalyzer.remixGradient(base, forceRadial = true)
        assertEquals(GradientDirection.RADIAL, radial.type)
        val linearBack = ColorPaletteAnalyzer.remixGradient(radial, forceRadial = false)
        assertEquals(GradientDirection.LINEAR_DIAG, linearBack.type)
    }
}
