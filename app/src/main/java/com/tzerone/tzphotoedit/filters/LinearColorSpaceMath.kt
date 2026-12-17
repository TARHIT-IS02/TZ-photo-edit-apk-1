package com.tzerone.tzphotoedit.filters

import kotlin.math.pow

/**
 * Pure-Kotlin linear-light transfer math, edge boundary addressing, isotropic gradient
 * helpers, and TPDF blue-noise micro-dithering adapted from `/filters/` algorithms
 * (`LinearGaussianBlur`, `FastGaussianBlur2D`, `ReliefLight`, `HeightAmbientOcclusion`,
 * `AgxToneMapping`, and `ConstrainedSharpen`) for zero-clipping, zero-banding rendering.
 */
object LinearColorSpaceMath {

    private val srgbToLinearLut = FloatArray(256) { idx ->
        srgbToLinear(idx / 255f)
    }

    fun srgbByteToLinear(v: Int): Float = srgbToLinearLut[v.coerceIn(0, 255)]

    fun srgbToLinear(v: Float): Float {
        val c = v.coerceIn(0f, 1f)
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    fun linearToSrgb(v: Float): Float {
        val c = v.coerceIn(0f, 1f)
        return if (c <= 0.0031308f) 12.92f * c else 1.055f * c.pow(1f / 2.4f) - 0.055f
    }

    fun toLinear(v: Float, transferFunc: TransferFunc): Float {
        val c = v.coerceIn(0f, 1f)
        return when (transferFunc) {
            TransferFunc.SRGB -> srgbToLinear(c)
            TransferFunc.REC709 -> if (c < 0.081f) c / 4.5f else ((c + 0.099f) / 1.099f).pow(1f / 0.45f)
            TransferFunc.GAMMA2P2 -> c.pow(2.2f)
            TransferFunc.GAMMA2P8 -> c.pow(2.8f)
        }
    }

    fun fromLinear(v: Float, transferFunc: TransferFunc): Float {
        val c = v.coerceIn(0f, 1f)
        return when (transferFunc) {
            TransferFunc.SRGB -> linearToSrgb(c)
            TransferFunc.REC709 -> if (c < 0.018f) 4.5f * c else 1.099f * c.pow(0.45f) - 0.099f
            TransferFunc.GAMMA2P2 -> c.pow(1f / 2.2f)
            TransferFunc.GAMMA2P8 -> c.pow(1f / 2.8f)
        }
    }

    /**
     * Edge addressing helper matching OpenCV / `/filters/` `BlurEdgeMode`.
     */
    fun sampleCoord(coord: Int, size: Int, edgeMode: BlurEdgeMode): Int {
        if (size <= 1) return 0
        return when (edgeMode) {
            BlurEdgeMode.Clamp -> coord.coerceIn(0, size - 1)
            BlurEdgeMode.Wrap -> {
                val m = coord % size
                if (m < 0) m + size else m
            }
            BlurEdgeMode.Reflect -> {
                val period = size * 2
                var m = coord % period
                if (m < 0) m += period
                if (m >= size) period - 1 - m else m
            }
            BlurEdgeMode.Reflect101 -> {
                val period = (size - 1) * 2
                var m = coord % period
                if (m < 0) m += period
                if (m >= size) period - m else m
            }
        }
    }

    /**
     * Stateless 2D hash-based triangular PDF dither in [-1.0, +1.0] (1/255 LSB scale)
     * to prevent 8-bit gradient banding on emboss, shadows, and color grading.
     */
    fun tpdfDither(x: Int, y: Int): Float {
        var h1 = (x * 374761393) xor (y * 668265263)
        h1 = (h1 xor (h1 ushr 13)) * 1274126177
        val u1 = ((h1 xor (h1 ushr 16)) and 0xFFFF) / 65535f

        var h2 = ((x + 17) * 2246822519L).toInt() xor ((y + 31) * 3266489917L).toInt()
        h2 = (h2 xor (h2 ushr 13)) * 668265263
        val u2 = ((h2 xor (h2 ushr 16)) and 0xFFFF) / 65535f

        return u1 - u2
    }

    fun linearToSrgbByteDithered(linear: Float, x: Int, y: Int, ditherScale: Float = 0.45f): Int {
        val srgb255 = linearToSrgb(linear) * 255f + tpdfDither(x, y) * ditherScale
        return (srgb255 + 0.5f).toInt().coerceIn(0, 255)
    }

    /**
     * Soft highlight roll-off (adapted from AgxToneMapping philosophy) to prevent harsh
     * specular channel clipping while preserving color hue ratios.
     */
    fun softClipLinearRgb(r: Float, g: Float, b: Float): FloatArray {
        val peak = maxOf(r, maxOf(g, b))
        if (peak <= 0.94f) {
            return floatArrayOf(r.coerceAtLeast(0f), g.coerceAtLeast(0f), b.coerceAtLeast(0f))
        }
        val excess = peak - 0.94f
        val compressedPeak = 0.94f + 0.06f * (excess / (excess + 0.18f))
        val ratio = compressedPeak / peak.coerceAtLeast(1e-5f)
        return floatArrayOf(
            (r * ratio).coerceIn(0f, 1f),
            (g * ratio).coerceIn(0f, 1f),
            (b * ratio).coerceIn(0f, 1f)
        )
    }
}
