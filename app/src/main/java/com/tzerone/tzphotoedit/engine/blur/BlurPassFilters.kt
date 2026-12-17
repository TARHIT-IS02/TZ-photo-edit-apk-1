package com.tzerone.tzphotoedit.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.util.LruCache
import com.tzerone.tzphotoedit.engine.render.BitmapPool
import com.tzerone.tzphotoedit.engine.render.GpuEffectPipeline
import com.tzerone.tzphotoedit.engine.render.GpuOffscreenProcessor
import com.tzerone.tzphotoedit.engine.render.PerfTrace
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.filters.BlurEdgeMode
import com.tzerone.tzphotoedit.filters.LinearColorSpaceMath
import com.tzerone.tzphotoedit.filters.TransferFunc
import com.tzerone.tzphotoedit.model.BlurConfig
import com.tzerone.tzphotoedit.model.BlurMode
import com.tzerone.tzphotoedit.model.ColorGradingConfig
import com.tzerone.tzphotoedit.model.EmbossConfig
import jp.co.cyberagent.android.gpuimage.filter.GPUImageAlphaBevelEmbossFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageBoxBlurFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageBrightnessFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageColorGradingFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageContrastFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageDetailGrainFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageEmbossFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageFilterGroup
import jp.co.cyberagent.android.gpuimage.filter.GPUImageHueFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageLensBokehFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageLinearGaussianBlurFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageRadialBlurFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageSaturationFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageSharpenFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageZoomBlurFilter
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun BlurEngine.blendPixelArraysImpl(a: IntArray, b: IntArray, t: Float): IntArray {
    val inv = 1f - t
    val out = IntArray(a.size)
    for (i in a.indices) {
        val c1 = a[i]
        val c2 = b[i]
        val na = (((c1 ushr 24) and 0xFF) * inv + ((c2 ushr 24) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val nr = (((c1 ushr 16) and 0xFF) * inv + ((c2 ushr 16) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val ng = (((c1 ushr 8) and 0xFF) * inv + ((c2 ushr 8) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        val nb = ((c1 and 0xFF) * inv + (c2 and 0xFF) * t).roundToInt().coerceIn(0, 255)
        out[i] = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
    }
    return out
}

/**
 * Premultiplied-alpha O(W*H) separable sliding-window box blur (1 pass = Box, 2 = Normal, 3 = Gaussian).
 */
internal fun BlurEngine.applyBoxBlurMultiPassImpl(src: IntArray, w: Int, h: Int, radius: Int, passes: Int): IntArray {
    if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
    val r = radius.coerceIn(1, min(120, max(w, h) - 1))
    val win = 2 * r + 1
    val bufA = src.copyOf()
    val bufB = IntArray(w * h)

    repeat(passes.coerceIn(1, 3)) {
        for (y in 0 until h) {
            val rowOff = y * w
            var sumA = 0L
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            for (dx in -r..r) {
                val c = bufA[rowOff + dx.coerceIn(0, w - 1)]
                val a = (c ushr 24) and 0xFF
                sumA += a
                sumR += ((c ushr 16) and 0xFF) * a
                sumG += ((c ushr 8) and 0xFF) * a
                sumB += (c and 0xFF) * a
            }
            for (x in 0 until w) {
                val avgA = (sumA / win).toInt().coerceIn(0, 255)
                bufB[rowOff + x] = if (avgA == 0 || sumA == 0L) {
                    0
                } else {
                    val nr = (sumR / sumA).toInt().coerceIn(0, 255)
                    val ng = (sumG / sumA).toInt().coerceIn(0, 255)
                    val nb = (sumB / sumA).toInt().coerceIn(0, 255)
                    (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
                val outC = bufA[rowOff + (x - r).coerceIn(0, w - 1)]
                val inC = bufA[rowOff + (x + r + 1).coerceIn(0, w - 1)]
                val outA = (outC ushr 24) and 0xFF
                val inA = (inC ushr 24) and 0xFF
                sumA += inA - outA
                sumR += ((inC ushr 16) and 0xFF) * inA - ((outC ushr 16) and 0xFF) * outA
                sumG += ((inC ushr 8) and 0xFF) * inA - ((outC ushr 8) and 0xFF) * outA
                sumB += (inC and 0xFF) * inA - (outC and 0xFF) * outA
            }
        }

        for (x in 0 until w) {
            var sumA = 0L
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            for (dy in -r..r) {
                val c = bufB[dy.coerceIn(0, h - 1) * w + x]
                val a = (c ushr 24) and 0xFF
                sumA += a
                sumR += ((c ushr 16) and 0xFF) * a
                sumG += ((c ushr 8) and 0xFF) * a
                sumB += (c and 0xFF) * a
            }
            for (y in 0 until h) {
                val avgA = (sumA / win).toInt().coerceIn(0, 255)
                bufA[y * w + x] = if (avgA == 0 || sumA == 0L) {
                    0
                } else {
                    val nr = (sumR / sumA).toInt().coerceIn(0, 255)
                    val ng = (sumG / sumA).toInt().coerceIn(0, 255)
                    val nb = (sumB / sumA).toInt().coerceIn(0, 255)
                    (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
                }
                val outC = bufB[(y - r).coerceIn(0, h - 1) * w + x]
                val inC = bufB[(y + r + 1).coerceIn(0, h - 1) * w + x]
                val outA = (outC ushr 24) and 0xFF
                val inA = (inC ushr 24) and 0xFF
                sumA += inA - outA
                sumR += ((inC ushr 16) and 0xFF) * inA - ((outC ushr 16) and 0xFF) * outA
                sumG += ((inC ushr 8) and 0xFF) * inA - ((outC ushr 8) and 0xFF) * outA
                sumB += (inC and 0xFF) * inA - (outC and 0xFF) * outA
            }
        }
    }
    return bufA
}

/**
 * Circular aperture Bokeh / Lens blur using Fibonacci sunflower sampling (<= 40 taps).
 * Eliminates the 617-tap freeze/crash when blur is maximized while preserving specular highlight discs.
 */
internal fun BlurEngine.applyLensBokehBlurImpl(src: IntArray, w: Int, h: Int, radius: Float, strength: Float): IntArray {
    val sampleCount = 40
    val disc = computeFibonacciBokehOffsets(radius, sampleCount)
    val dxs = disc[0]
    val dys = disc[1]
    val dxInt = IntArray(sampleCount) { dxs[it].roundToInt() }
    val dyInt = IntArray(sampleCount) { dys[it].roundToInt() }
    val out = IntArray(w * h)
    val highlightPow = 1f + strength * 2.1f
    val invSamples = 1f / sampleCount.toFloat()

    for (y in 0 until h) {
        val rowOff = y * w
        for (x in 0 until w) {
            var sumW = 0f
            var sumA = 0f
            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            for (s in 0 until sampleCount) {
                val sx = (x + dxInt[s]).coerceIn(0, w - 1)
                val sy = (y + dyInt[s]).coerceIn(0, h - 1)
                val c = src[sy * w + sx]
                val a = ((c ushr 24) and 0xFF) / 255f
                if (a <= 0.001f) continue
                val r = LinearColorSpaceMath.srgbByteToLinear((c ushr 16) and 0xFF)
                val g = LinearColorSpaceMath.srgbByteToLinear((c ushr 8) and 0xFF)
                val b = LinearColorSpaceMath.srgbByteToLinear(c and 0xFF)
                val lum = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val bokehW = (0.55f + lum.pow(highlightPow) * 1.9f) * a
                sumW += bokehW
                sumA += a * bokehW
                sumR += r * bokehW
                sumG += g * bokehW
                sumB += b * bokehW
            }
            if (sumW <= 0.001f) {
                out[rowOff + x] = 0
            } else {
                val na = ((sumA * invSamples) * 255f).roundToInt().coerceIn(0, 255)
                val origA = (src[rowOff + x] ushr 24) and 0xFF
                val finalA = max(na, (origA * 0.4f).roundToInt()).coerceIn(0, 255)
                val nr = LinearColorSpaceMath.linearToSrgbByteDithered(sumR / sumW, x, y, 0.35f)
                val ng = LinearColorSpaceMath.linearToSrgbByteDithered(sumG / sumW, x, y, 0.35f)
                val nb = LinearColorSpaceMath.linearToSrgbByteDithered(sumB / sumW, x, y, 0.35f)
                out[rowOff + x] = (finalA shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
    }
    return out
}

internal fun BlurEngine.sampleBilinearPremulImpl(
        src: IntArray,
        w: Int,
        h: Int,
        fx: Float,
        fy: Float,
        outSample: FloatArray
    ) {
    val cx = fx.coerceIn(0f, (w - 1).toFloat())
    val cy = fy.coerceIn(0f, (h - 1).toFloat())
    val x0 = floor(cx).toInt().coerceIn(0, w - 1)
    val y0 = floor(cy).toInt().coerceIn(0, h - 1)
    val x1 = (x0 + 1).coerceAtMost(w - 1)
    val y1 = (y0 + 1).coerceAtMost(h - 1)
    val tx = cx - x0
    val ty = cy - y0
    val w00 = (1f - tx) * (1f - ty)
    val w10 = tx * (1f - ty)
    val w01 = (1f - tx) * ty
    val w11 = tx * ty

    val c00 = src[y0 * w + x0]
    val c10 = src[y0 * w + x1]
    val c01 = src[y1 * w + x0]
    val c11 = src[y1 * w + x1]

    val a00 = ((c00 ushr 24) and 0xFF).toFloat()
    val a10 = ((c10 ushr 24) and 0xFF).toFloat()
    val a01 = ((c01 ushr 24) and 0xFF).toFloat()
    val a11 = ((c11 ushr 24) and 0xFF).toFloat()

    val fa00 = a00 / 255f
    val fa10 = a10 / 255f
    val fa01 = a01 / 255f
    val fa11 = a11 / 255f

    outSample[0] = a00 * w00 + a10 * w10 + a01 * w01 + a11 * w11
    outSample[1] = ((c00 ushr 16) and 0xFF) * fa00 * w00 +
        ((c10 ushr 16) and 0xFF) * fa10 * w10 +
        ((c01 ushr 16) and 0xFF) * fa01 * w01 +
        ((c11 ushr 16) and 0xFF) * fa11 * w11
    outSample[2] = ((c00 ushr 8) and 0xFF) * fa00 * w00 +
        ((c10 ushr 8) and 0xFF) * fa10 * w10 +
        ((c01 ushr 8) and 0xFF) * fa01 * w01 +
        ((c11 ushr 8) and 0xFF) * fa11 * w11
    outSample[3] = (c00 and 0xFF) * fa00 * w00 +
        (c10 and 0xFF) * fa10 * w10 +
        (c01 and 0xFF) * fa01 * w01 +
        (c11 and 0xFF) * fa11 * w11
}

/**
 * Rotational tangential Spin / Radial Blur around (cx, cy) with bilinear premultiplied sampling.
 */
internal fun BlurEngine.applyRadialSpinBlurImpl(
        src: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        amount: Float
    ): IntArray {
    val out = IntArray(w * h)
    val maxAngle = (amount.coerceIn(0.01f, 1f) * 0.55f)
    val samples = 13
    val half = samples / 2
    val maxDim = max(w, h).toFloat().coerceAtLeast(1f)
    val sampleBuf = FloatArray(4)

    for (y in 0 until h) {
        val dy = y - cy
        val rowOff = y * w
        for (x in 0 until w) {
            val dx = x - cx
            val distNorm = (sqrt(dx * dx + dy * dy) / (maxDim * 0.5f)).coerceIn(0f, 1.3f)
            val thetaSpan = maxAngle * distNorm
            if (thetaSpan < 0.003f) {
                out[rowOff + x] = src[rowOff + x]
                continue
            }
            var sumA = 0f
            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var sumW = 0f
            for (s in -half..half) {
                val ang = (s.toFloat() / half) * thetaSpan
                val ca = cos(ang)
                val sa = sin(ang)
                val fx = cx + dx * ca - dy * sa
                val fy = cy + dx * sa + dy * ca
                sampleBilinearPremul(src, w, h, fx, fy, sampleBuf)
                val weight = 1f - (kotlin.math.abs(s).toFloat() / (half + 1)) * 0.45f
                sumA += sampleBuf[0] * weight
                sumR += sampleBuf[1] * weight
                sumG += sampleBuf[2] * weight
                sumB += sampleBuf[3] * weight
                sumW += weight
            }
            val avgA = (sumA / sumW).roundToInt().coerceIn(0, 255)
            if (avgA == 0) {
                out[rowOff + x] = 0
            } else {
                val aScale = 255f / avgA.toFloat()
                val nr = ((sumR / sumW) * aScale).roundToInt().coerceIn(0, 255)
                val ng = ((sumG / sumW) * aScale).roundToInt().coerceIn(0, 255)
                val nb = ((sumB / sumW) * aScale).roundToInt().coerceIn(0, 255)
                out[rowOff + x] = (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
    }
    return out
}

/**
 * Radial Zoom Blur diverging outward from (cx, cy) with bilinear premultiplied sampling.
 */
internal fun BlurEngine.applyZoomBlurImpl(
        src: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        amount: Float
    ): IntArray {
    val out = IntArray(w * h)
    val zoomSpan = (amount.coerceIn(0.01f, 1f) * 0.42f)
    val samples = 14
    val sampleBuf = FloatArray(4)

    for (y in 0 until h) {
        val dy = y - cy
        val rowOff = y * w
        for (x in 0 until w) {
            val dx = x - cx
            var sumA = 0f
            var sumR = 0f
            var sumG = 0f
            var sumB = 0f
            var sumW = 0f
            for (s in 0 until samples) {
                val t = s.toFloat() / (samples - 1)
                val scale = 1f - zoomSpan * t
                val fx = cx + dx * scale
                val fy = cy + dy * scale
                sampleBilinearPremul(src, w, h, fx, fy, sampleBuf)
                val weight = 1f - t * 0.55f
                sumA += sampleBuf[0] * weight
                sumR += sampleBuf[1] * weight
                sumG += sampleBuf[2] * weight
                sumB += sampleBuf[3] * weight
                sumW += weight
            }
            val avgA = (sumA / sumW).roundToInt().coerceIn(0, 255)
            if (avgA == 0) {
                out[rowOff + x] = 0
            } else {
                val aScale = 255f / avgA.toFloat()
                val nr = ((sumR / sumW) * aScale).roundToInt().coerceIn(0, 255)
                val ng = ((sumG / sumW) * aScale).roundToInt().coerceIn(0, 255)
                val nb = ((sumB / sumW) * aScale).roundToInt().coerceIn(0, 255)
                out[rowOff + x] = (avgA shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
    }
    return out
}

/**
 * Lightroom-style 3-way Color Grading (Shadows / Midtones / Highlights hue-sat-lum wheels,
 * tonal balance & blending, Temperature, Tint, Vibrance, and Matte Fade) with LRU caching
 * and non-blocking async high-res promotion.
 */
/**
 * Synchronous color grading for transient offscreen surfaces (already cached by parent layer/surface)
 * so unique bitmap generationIds do not churn blurCache or spawn orphaned async upgrades.
 */
