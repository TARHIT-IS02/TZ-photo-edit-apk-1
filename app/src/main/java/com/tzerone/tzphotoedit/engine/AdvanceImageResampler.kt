package com.tzerone.tzphotoedit.engine

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object AdvanceImageResampler {

    const val MAX_DIM = 8192
    const val MIN_DIM = 1

    enum class SizeUnit(val code: String, val label: String) {
        PX("px", "Pixels"),
        PCT("pct", "Percent"),
        IN("in", "Inches"),
        CM("cm", "Centimeters"),
        MM("mm", "Millimeters"),
        PT("pt", "Points"),
        PC("pc", "Picas")
    }

    enum class ResUnit(val code: String, val label: String) {
        PPI("ppi", "Pixels/Inch"),
        PPCM("ppcm", "Pixels/Centimeter")
    }

    enum class ResampleMethod(val code: String, val label: String) {
        AUTO("auto", "Automatic"),
        PRESERVE("preserve", "Preserve Details 2.0"),
        SMOOTHER("smoother", "Bicubic Smoother"),
        SHARPER("sharper", "Bicubic Sharper"),
        BICUBIC("bicubic", "Bicubic"),
        BILINEAR("bilinear", "Bilinear"),
        NEAREST("nearest", "Nearest Neighbor")
    }

    data class FitPreset(val key: String, val label: String, val w: Int?, val h: Int?)

    val FIT_PRESETS = listOf(
        FitPreset("orig", "Original Size", null, null),
        FitPreset("custom", "Custom", null, null),
        FitPreset("640x480", "640 × 480", 640, 480),
        FitPreset("800x600", "800 × 600", 800, 600),
        FitPreset("1024x768", "1024 × 768", 1024, 768),
        FitPreset("1280x720", "1280 × 720 (HD)", 1280, 720),
        FitPreset("1280x960", "1280 × 960", 1280, 960),
        FitPreset("1920x1080", "1920 × 1080 (FHD)", 1920, 1080),
        FitPreset("2560x1440", "2560 × 1440 (2K)", 2560, 1440),
        FitPreset("3840x2160", "3840 × 2160 (4K)", 3840, 2160),
        FitPreset("1080x1080", "1080 × 1080 (Square)", 1080, 1080),
        FitPreset("1080x1350", "1080 × 1350 (Portrait)", 1080, 1350),
        FitPreset("1080x1920", "1080 × 1920 (Story)", 1080, 1920)
    )

    fun toUnit(px: Float, unit: SizeUnit, origPx: Int, dpi: Float): Float {
        val safeDpi = dpi.coerceAtLeast(1f)
        val safeOrig = origPx.coerceAtLeast(1).toFloat()
        return when (unit) {
            SizeUnit.PX -> px
            SizeUnit.PCT -> (px / safeOrig) * 100f
            SizeUnit.IN -> px / safeDpi
            SizeUnit.CM -> (px / safeDpi) * 2.54f
            SizeUnit.MM -> (px / safeDpi) * 25.4f
            SizeUnit.PT -> (px / safeDpi) * 72f
            SizeUnit.PC -> (px / safeDpi) * 6f
        }
    }

    fun toInches(value: Float, unit: SizeUnit): Float = when (unit) {
        SizeUnit.IN -> value
        SizeUnit.CM -> value / 2.54f
        SizeUnit.MM -> value / 25.4f
        SizeUnit.PT -> value / 72f
        SizeUnit.PC -> value / 6f
        else -> value
    }

    fun fromUnit(value: Float, unit: SizeUnit, origPx: Int, dpi: Float): Float {
        val safeDpi = dpi.coerceAtLeast(1f)
        return when (unit) {
            SizeUnit.PX -> value
            SizeUnit.PCT -> (value / 100f) * origPx.coerceAtLeast(1).toFloat()
            else -> toInches(value, unit) * safeDpi
        }
    }

    fun formatValue(v: Float, unit: SizeUnit): String {
        return when (unit) {
            SizeUnit.PX -> v.roundToInt().toString()
            SizeUnit.PCT -> String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
            else -> String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
        }
    }

    fun formatMegabytes(w: Int, h: Int): String {
        val mb = (w.toLong() * h.toLong() * 4L) / 1048576.0
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1fM", mb)
        } else {
            String.format(Locale.US, "%.2fM", mb)
        }
    }

    data class ResolutionChangeResult(
        val widthPx: Float,
        val heightPx: Float,
        val clamped: Boolean
    )

    fun computeResolutionChange(
        anchorW: Float,
        anchorH: Float,
        anchorDpi: Float,
        newDpi: Float,
        resample: Boolean
    ): ResolutionChangeResult {
        val safeW = anchorW.coerceIn(MIN_DIM.toFloat(), MAX_DIM.toFloat())
        val safeH = anchorH.coerceIn(MIN_DIM.toFloat(), MAX_DIM.toFloat())
        if (!resample) {
            return ResolutionChangeResult(safeW, safeH, clamped = false)
        }
        val scale = newDpi.coerceIn(1f, 99999f) / anchorDpi.coerceAtLeast(1f)
        var rawW = safeW * scale
        var rawH = safeH * scale
        var clamped = false
        val maxF = MAX_DIM.toFloat()
        val minF = MIN_DIM.toFloat()
        if (rawW > maxF || rawH > maxF) {
            val down = min(maxF / rawW, maxF / rawH)
            rawW *= down
            rawH *= down
            clamped = true
        }
        if (rawW < minF || rawH < minF) {
            val up = max(minF / rawW.coerceAtLeast(1e-4f), minF / rawH.coerceAtLeast(1e-4f))
            rawW = (rawW * up).coerceAtMost(maxF)
            rawH = (rawH * up).coerceAtMost(maxF)
            clamped = true
        }
        return ResolutionChangeResult(
            widthPx = rawW.coerceIn(minF, maxF),
            heightPx = rawH.coerceIn(minF, maxF),
            clamped = clamped
        )
    }

    fun computeAspectLockedResize(
        editedPx: Float,
        editIsWidth: Boolean,
        link: Boolean,
        aspect: Float,
        fallbackOtherPx: Float
    ): Pair<Float, Float> {
        val minF = MIN_DIM.toFloat()
        val maxF = MAX_DIM.toFloat()
        val safeAspect = aspect.coerceIn(0.01f, 100f)
        if (!link) {
            val clampedEdit = editedPx.coerceIn(minF, maxF)
            val clampedOther = fallbackOtherPx.coerceIn(minF, maxF)
            return if (editIsWidth) clampedEdit to clampedOther else clampedOther to clampedEdit
        }
        return if (editIsWidth) {
            var w = editedPx.coerceIn(minF, maxF)
            var h = w / safeAspect
            if (h > maxF) {
                h = maxF
                w = (h * safeAspect).coerceIn(minF, maxF)
            } else if (h < minF) {
                h = minF
                w = (h * safeAspect).coerceIn(minF, maxF)
            }
            w to h
        } else {
            var h = editedPx.coerceIn(minF, maxF)
            var w = h * safeAspect
            if (w > maxF) {
                w = maxF
                h = (w / safeAspect).coerceIn(minF, maxF)
            } else if (w < minF) {
                w = minF
                h = (w / safeAspect).coerceIn(minF, maxF)
            }
            w to h
        }
    }

    fun computeNoiseBlendFactor(
        method: ResampleMethod,
        isUpscale: Boolean,
        reduceNoisePct: Int
    ): Float {
        val pctNorm = reduceNoisePct.coerceIn(0, 100) / 100f
        return when (method) {
            ResampleMethod.PRESERVE -> if (isUpscale) pctNorm * 0.85f else pctNorm * 0.65f
            ResampleMethod.SMOOTHER -> max(if (isUpscale) 0.35f else 0.15f, pctNorm * 0.85f)
            ResampleMethod.AUTO -> pctNorm * (if (isUpscale) 0.80f else 0.60f)
            ResampleMethod.BICUBIC, ResampleMethod.BILINEAR -> pctNorm * 0.70f
            ResampleMethod.SHARPER -> pctNorm * 0.50f
            ResampleMethod.NEAREST -> pctNorm * 0.45f
        }
    }

    fun resampleBitmap(
        src: Bitmap,
        nw: Int,
        nh: Int,
        method: ResampleMethod,
        reduceNoisePct: Int
    ): Bitmap {
        val tw = nw.coerceIn(1, MAX_DIM)
        val th = nh.coerceIn(1, MAX_DIM)
        val isUpscale = tw > src.width || th > src.height
        val resolved = if (method == ResampleMethod.AUTO) {
            if (isUpscale) ResampleMethod.PRESERVE else ResampleMethod.SHARPER
        } else method

        if (tw == src.width && th == src.height) {
            val out = try {
                src.copy(Bitmap.Config.ARGB_8888, true)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
                try {
                    src.copy(Bitmap.Config.ARGB_8888, true)
                } catch (_: OutOfMemoryError) {
                    return src
                }
            }
            val noiseFactor = computeNoiseBlendFactor(resolved, false, reduceNoisePct)
            if (noiseFactor > 0.01f) {
                applyLightNoiseSmooth(out, noiseFactor)
            }
            return out
        }

        if (resolved == ResampleMethod.NEAREST) {
            val out = try {
                Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
                return safeFallbackScaledBitmap(src, tw, th, filter = false)
            }
            val c = Canvas(out)
            val p = Paint(0).apply { isFilterBitmap = false }
            c.drawBitmap(src, null, android.graphics.Rect(0, 0, tw, th), p)
            val noiseFactor = computeNoiseBlendFactor(ResampleMethod.NEAREST, isUpscale, reduceNoisePct)
            if (noiseFactor > 0.01f) {
                applyLightNoiseSmooth(out, noiseFactor)
            }
            return out
        }

        val useBicubic = (resolved == ResampleMethod.BICUBIC ||
            resolved == ResampleMethod.SMOOTHER ||
            resolved == ResampleMethod.SHARPER ||
            resolved == ResampleMethod.PRESERVE) &&
            tw.toLong() * th.toLong() <= 12_600_000L &&
            src.width.toLong() * src.height.toLong() <= 12_600_000L

        // Progressive halving for clean downscaling without aliasing
        var cur = src
        var ownedCur = false
        while (cur.width > tw * 2 || cur.height > th * 2) {
            val hw = max(tw, (cur.width * 0.5f).roundToInt())
            val hh = max(th, (cur.height * 0.5f).roundToInt())
            val next = try {
                Bitmap.createScaledBitmap(cur, hw, hh, true)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
                break
            }
            if (ownedCur && !cur.isRecycled) cur.recycle()
            cur = next
            ownedCur = true
        }

        val out: Bitmap = if (useBicubic) {
            val bicubicOut = resampleBicubicCatmullRom(cur, tw, th)
            if (ownedCur && bicubicOut !== cur && !cur.isRecycled) cur.recycle()
            bicubicOut
        } else {
            val scaled = safeFallbackScaledBitmap(cur, tw, th, filter = true)
            if (ownedCur && cur !== scaled && !cur.isRecycled) cur.recycle()
            if (scaled.config != Bitmap.Config.ARGB_8888 || !scaled.isMutable) {
                val copy = try {
                    scaled.copy(Bitmap.Config.ARGB_8888, true)
                } catch (_: OutOfMemoryError) {
                    null
                }
                if (copy != null) {
                    if (scaled !== src && !scaled.isRecycled) scaled.recycle()
                    copy
                } else {
                    scaled
                }
            } else {
                scaled
            }
        }

        if (out.isMutable) {
            when (resolved) {
                ResampleMethod.SHARPER -> applyLaplacianSharpen(out, 0.36f)
                ResampleMethod.PRESERVE -> {
                    // Edge-aware detail crispness balanced against flat-area noise reduction
                    val nr = reduceNoisePct.coerceIn(0, 100) / 100f
                    val detailBoost = (0.34f * (1f - nr * 0.45f)).coerceIn(0.14f, 0.34f)
                    applyEdgeAwareDetailSharpen(out, detailBoost)
                }
                ResampleMethod.SMOOTHER -> applyLightNoiseSmooth(out, 0.25f)
                else -> Unit
            }

            val blurFactor = computeNoiseBlendFactor(resolved, isUpscale, reduceNoisePct)
            if (blurFactor > 0.01f) {
                applyLightNoiseSmooth(out, blurFactor)
            }
        }
        return out
    }

    private fun safeFallbackScaledBitmap(src: Bitmap, tw: Int, th: Int, filter: Boolean): Bitmap {
        var scaleDown = 1f
        for (attempt in 0..3) {
            val rw = max(1, (tw * scaleDown).roundToInt())
            val rh = max(1, (th * scaleDown).roundToInt())
            try {
                return Bitmap.createScaledBitmap(src, rw, rh, filter)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
                scaleDown *= 0.65f
            }
        }
        return src
    }

    private fun cubicWeight(t: Float): Float {
        val x = kotlin.math.abs(t)
        return when {
            x <= 1f -> (1.5f * x * x * x) - (2.5f * x * x) + 1f
            x < 2f -> (-0.5f * x * x * x) + (2.5f * x * x) - (4f * x) + 2f
            else -> 0f
        }
    }

    private fun resampleBicubicCatmullRom(src: Bitmap, tw: Int, th: Int): Bitmap {
        val sw = src.width.coerceAtLeast(1)
        val sh = src.height.coerceAtLeast(1)
        val srcPx: IntArray
        val dstPx: IntArray
        try {
            srcPx = IntArray(sw * sh)
            src.getPixels(srcPx, 0, sw, 0, 0, sw, sh)
            dstPx = IntArray(tw * th)
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
            return safeFallbackScaledBitmap(src, tw, th, filter = true)
        }
        val scaleX = sw.toFloat() / tw.toFloat()
        val scaleY = sh.toFloat() / th.toFloat()

        for (y in 0 until th) {
            val fy = (y + 0.5f) * scaleY - 0.5f
            val iy = kotlin.math.floor(fy.toDouble()).toInt()
            val dy = fy - iy
            val wy0 = cubicWeight(dy + 1f)
            val wy1 = cubicWeight(dy)
            val wy2 = cubicWeight(dy - 1f)
            val wy3 = cubicWeight(dy - 2f)
            val y0 = (iy - 1).coerceIn(0, sh - 1)
            val y1 = iy.coerceIn(0, sh - 1)
            val y2 = (iy + 1).coerceIn(0, sh - 1)
            val y3 = (iy + 2).coerceIn(0, sh - 1)
            val wys = floatArrayOf(wy0, wy1, wy2, wy3)
            val ys = intArrayOf(y0 * sw, y1 * sw, y2 * sw, y3 * sw)

            val rowOff = y * tw
            for (x in 0 until tw) {
                val fx = (x + 0.5f) * scaleX - 0.5f
                val ix = kotlin.math.floor(fx.toDouble()).toInt()
                val dx = fx - ix
                val wx0 = cubicWeight(dx + 1f)
                val wx1 = cubicWeight(dx)
                val wx2 = cubicWeight(dx - 1f)
                val wx3 = cubicWeight(dx - 2f)
                val x0 = (ix - 1).coerceIn(0, sw - 1)
                val x1 = ix.coerceIn(0, sw - 1)
                val x2 = (ix + 1).coerceIn(0, sw - 1)
                val x3 = (ix + 2).coerceIn(0, sw - 1)

                var sumA = 0f
                var sumR = 0f
                var sumG = 0f
                var sumB = 0f
                var sumW = 0f
                for (j in 0..3) {
                    val wy = wys[j]
                    val yOff = ys[j]
                    val c0 = srcPx[yOff + x0]
                    val c1 = srcPx[yOff + x1]
                    val c2 = srcPx[yOff + x2]
                    val c3 = srcPx[yOff + x3]

                    val w0 = wy * wx0
                    val w1 = wy * wx1
                    val w2 = wy * wx2
                    val w3 = wy * wx3
                    sumW += w0 + w1 + w2 + w3

                    val a0 = (c0 ushr 24) and 0xFF
                    val a1 = (c1 ushr 24) and 0xFF
                    val a2 = (c2 ushr 24) and 0xFF
                    val a3 = (c3 ushr 24) and 0xFF
                    sumA += a0 * w0 + a1 * w1 + a2 * w2 + a3 * w3
                    sumR += ((c0 ushr 16) and 0xFF) * w0 + ((c1 ushr 16) and 0xFF) * w1 + ((c2 ushr 16) and 0xFF) * w2 + ((c3 ushr 16) and 0xFF) * w3
                    sumG += ((c0 ushr 8) and 0xFF) * w0 + ((c1 ushr 8) and 0xFF) * w1 + ((c2 ushr 8) and 0xFF) * w2 + ((c3 ushr 8) and 0xFF) * w3
                    sumB += (c0 and 0xFF) * w0 + (c1 and 0xFF) * w1 + (c2 and 0xFF) * w2 + (c3 and 0xFF) * w3
                }
                val invW = if (sumW != 0f) 1f / sumW else 1f
                val na = (sumA * invW).roundToInt().coerceIn(0, 255)
                val nr = (sumR * invW).roundToInt().coerceIn(0, 255)
                val ng = (sumG * invW).roundToInt().coerceIn(0, 255)
                val nb = (sumB * invW).roundToInt().coerceIn(0, 255)
                dstPx[rowOff + x] = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return try {
            Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888).apply {
                setPixels(dstPx, 0, tw, 0, 0, tw, th)
            }
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
            safeFallbackScaledBitmap(src, tw, th, filter = true)
        }
    }

    private fun applyEdgeAwareDetailSharpen(bmp: Bitmap, k: Float) {
        val w = bmp.width
        val h = bmp.height
        if (w < 3 || h < 3 || !bmp.isMutable) return
        val s: IntArray
        val out: IntArray
        try {
            s = IntArray(w * h)
            out = IntArray(w * h)
        } catch (_: OutOfMemoryError) {
            return
        }
        bmp.getPixels(s, 0, w, 0, 0, w, h)
        System.arraycopy(s, 0, out, 0, s.size)
        for (y in 1 until h - 1) {
            val rowOff = y * w
            for (x in 1 until w - 1) {
                val i = rowOff + x
                val c = s[i]
                val a = (c ushr 24) and 0xFF
                if (a == 0) continue
                val l = s[i - 1]
                val r = s[i + 1]
                val u = s[i - w]
                val d = s[i + w]
                val cr = (c ushr 16) and 0xFF
                val cg = (c ushr 8) and 0xFF
                val cb = c and 0xFF
                val diffR = 4 * cr - ((l ushr 16) and 0xFF) - ((r ushr 16) and 0xFF) - ((u ushr 16) and 0xFF) - ((d ushr 16) and 0xFF)
                val diffG = 4 * cg - ((l ushr 8) and 0xFF) - ((r ushr 8) and 0xFF) - ((u ushr 8) and 0xFF) - ((d ushr 8) and 0xFF)
                val diffB = 4 * cb - (l and 0xFF) - (r and 0xFF) - (u and 0xFF) - (d and 0xFF)
                // Dampen micro-grain in flat areas while preserving true edges
                val energy = kotlin.math.abs(diffR) + kotlin.math.abs(diffG) + kotlin.math.abs(diffB)
                val edgeWeight = if (energy < 18) 0.15f else 1f
                val effK = k * edgeWeight
                val nr = (cr + effK * diffR).roundToInt().coerceIn(0, 255)
                val ng = (cg + effK * diffG).roundToInt().coerceIn(0, 255)
                val nb = (cb + effK * diffB).roundToInt().coerceIn(0, 255)
                out[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        bmp.setPixels(out, 0, w, 0, 0, w, h)
    }

    private fun applyLaplacianSharpen(bmp: Bitmap, k: Float) {
        val w = bmp.width
        val h = bmp.height
        if (w < 3 || h < 3 || !bmp.isMutable) return
        val s: IntArray
        val out: IntArray
        try {
            s = IntArray(w * h)
            out = IntArray(w * h)
        } catch (_: OutOfMemoryError) {
            return
        }
        bmp.getPixels(s, 0, w, 0, 0, w, h)
        System.arraycopy(s, 0, out, 0, s.size)
        for (y in 1 until h - 1) {
            val rowOff = y * w
            for (x in 1 until w - 1) {
                val i = rowOff + x
                val c = s[i]
                val a = (c ushr 24) and 0xFF
                if (a == 0) continue
                val l = s[i - 1]
                val r = s[i + 1]
                val u = s[i - w]
                val d = s[i + w]

                val cr = (c ushr 16) and 0xFF
                val cg = (c ushr 8) and 0xFF
                val cb = c and 0xFF

                val nr = (cr + k * (4 * cr - ((l ushr 16) and 0xFF) - ((r ushr 16) and 0xFF) - ((u ushr 16) and 0xFF) - ((d ushr 16) and 0xFF))).roundToInt().coerceIn(0, 255)
                val ng = (cg + k * (4 * cg - ((l ushr 8) and 0xFF) - ((r ushr 8) and 0xFF) - ((u ushr 8) and 0xFF) - ((d ushr 8) and 0xFF))).roundToInt().coerceIn(0, 255)
                val nb = (cb + k * (4 * cb - (l and 0xFF) - (r and 0xFF) - (u and 0xFF) - (d and 0xFF))).roundToInt().coerceIn(0, 255)
                out[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        bmp.setPixels(out, 0, w, 0, 0, w, h)
    }

    private fun applyLightNoiseSmooth(bmp: Bitmap, strength: Float) {
        val w = bmp.width
        val h = bmp.height
        if (w < 3 || h < 3 || !bmp.isMutable) return
        val blend = (strength * 0.45f).coerceIn(0f, 0.45f)
        val inv = 1f - blend
        val s: IntArray
        val out: IntArray
        try {
            s = IntArray(w * h)
            out = IntArray(w * h)
        } catch (_: OutOfMemoryError) {
            return
        }
        bmp.getPixels(s, 0, w, 0, 0, w, h)
        System.arraycopy(s, 0, out, 0, s.size)
        for (y in 1 until h - 1) {
            val rowOff = y * w
            for (x in 1 until w - 1) {
                val i = rowOff + x
                val c = s[i]
                val a = (c ushr 24) and 0xFF
                if (a == 0) continue
                val n1 = s[i - 1]
                val n2 = s[i + 1]
                val n3 = s[i - w]
                val n4 = s[i + w]
                val avgR = (((n1 ushr 16) and 0xFF) + ((n2 ushr 16) and 0xFF) + ((n3 ushr 16) and 0xFF) + ((n4 ushr 16) and 0xFF)) * 0.25f
                val avgG = (((n1 ushr 8) and 0xFF) + ((n2 ushr 8) and 0xFF) + ((n3 ushr 8) and 0xFF) + ((n4 ushr 8) and 0xFF)) * 0.25f
                val avgB = ((n1 and 0xFF) + (n2 and 0xFF) + (n3 and 0xFF) + (n4 and 0xFF)) * 0.25f
                val nr = (((c ushr 16) and 0xFF) * inv + avgR * blend).roundToInt().coerceIn(0, 255)
                val ng = (((c ushr 8) and 0xFF) * inv + avgG * blend).roundToInt().coerceIn(0, 255)
                val nb = ((c and 0xFF) * inv + avgB * blend).roundToInt().coerceIn(0, 255)
                out[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        bmp.setPixels(out, 0, w, 0, 0, w, h)
    }

    private fun savePngToMedia(context: Context, bmp: Bitmap, prefix: String): String? {
        return runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val file = File(dir, "${prefix}_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
            FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            file.absolutePath
        }.getOrNull()
    }

    fun applyAdvanceResize(
        context: Context,
        project: ProjectState,
        targetW: Int,
        targetH: Int,
        newDpi: Float,
        resample: Boolean,
        method: ResampleMethod,
        reduceNoisePct: Int
    ): ProjectState {
        val nw = targetW.coerceIn(MIN_DIM, MAX_DIM)
        val nh = targetH.coerceIn(MIN_DIM, MAX_DIM)
        val clampedDpi = newDpi.coerceIn(1f, 99999f)
        val activeAb = project.activeArtboard()
        val refW = activeAb.width.coerceAtLeast(1)
        val refH = activeAb.height.coerceAtLeast(1)

        if (!resample || (nw == refW && nh == refH && reduceNoisePct <= 0)) {
            return project.copy(dpi = clampedDpi, updatedAt = System.currentTimeMillis())
        }

        val sx = nw.toFloat() / refW.toFloat()
        val sy = nh.toFloat() / refH.toFloat()
        val avgS = (sx + sy) * 0.5f

        fun resampleBackgroundState(bg: com.tzerone.tzphotoedit.model.BackgroundState): com.tzerone.tzphotoedit.model.BackgroundState {
            if (bg.type == BackgroundType.IMAGE && !bg.imageUri.isNullOrBlank()) {
                var bgBmp: Bitmap? = null
                var resampled: Bitmap? = null
                return try {
                    bgBmp = PixelLabRenderer.loadHighResBitmap(context, bg.imageUri, MAX_DIM)
                    if (bgBmp != null) {
                        resampled = resampleBitmap(
                            bgBmp,
                            max(1, (bgBmp.width * sx).roundToInt()),
                            max(1, (bgBmp.height * sy).roundToInt()),
                            method,
                            reduceNoisePct
                        )
                        val newPath = savePngToMedia(context, resampled, "bg_res")
                        if (newPath != null) bg.copy(imageUri = newPath) else bg
                    } else bg
                } catch (_: OutOfMemoryError) {
                    PixelLabRenderer.trimMemoryCritical()
                    bg
                } finally {
                    if (resampled != null && resampled !== bgBmp && !resampled.isRecycled) resampled.recycle()
                    if (bgBmp != null && !bgBmp.isRecycled) bgBmp.recycle()
                }
            }
            return bg.copy(cornerRadii = bg.cornerRadii.map { it * avgS })
        }

        val newBg = resampleBackgroundState(activeAb.background)
        val scaledArtboards = if (project.artboards.isNotEmpty()) {
            project.artboards.map { ab ->
                if (ab.id == activeAb.id) {
                    ab.copy(
                        x = ab.x * sx,
                        y = ab.y * sy,
                        width = nw,
                        height = nh,
                        background = newBg
                    )
                } else {
                    ab.copy(
                        x = ab.x * sx,
                        y = ab.y * sy,
                        width = (ab.width * sx).roundToInt().coerceIn(MIN_DIM, MAX_DIM),
                        height = (ab.height * sy).roundToInt().coerceIn(MIN_DIM, MAX_DIM),
                        background = resampleBackgroundState(ab.background)
                    )
                }
            }
        } else emptyList()

        val scaledLayers = project.layers.map { l ->
            val nx = l.x * sx
            val ny = l.y * sy
            val lw = (l.width * sx).coerceAtLeast(4f)
            val lh = (l.height * sy).coerceAtLeast(4f)
            when (l) {
                is TextLayer -> l.copy(
                    x = nx,
                    y = ny,
                    width = lw,
                    height = lh,
                    fontSize = (l.fontSize * sy).coerceIn(6f, 1200f),
                    letterSpacing = l.letterSpacing * sx,
                    paddingLeft = l.paddingLeft * sx,
                    paddingRight = l.paddingRight * sx,
                    stroke = l.stroke.copy(width = l.stroke.width * avgS),
                    shadow = l.shadow.copy(
                        blur = l.shadow.blur * avgS,
                        offsetX = l.shadow.offsetX * sx,
                        offsetY = l.shadow.offsetY * sy
                    ),
                    innerShadow = l.innerShadow.copy(
                        blur = l.innerShadow.blur * avgS,
                        offsetX = l.innerShadow.offsetX * sx,
                        offsetY = l.innerShadow.offsetY * sy
                    ),
                    background = l.background.copy(
                        radius = l.background.radius * avgS,
                        padLeft = l.background.padLeft * sx,
                        padRight = l.background.padRight * sx
                    ),
                    threeDShadow = l.threeDShadow.copy(
                        blur = l.threeDShadow.blur * avgS,
                        offsetX = l.threeDShadow.offsetX * sx,
                        offsetY = l.threeDShadow.offsetY * sy
                    ),
                    reflection = l.reflection.copy(
                        offset = l.reflection.offset * sy
                    )
                )
                is ShapeLayer -> l.copy(
                    x = nx,
                    y = ny,
                    width = lw,
                    height = lh,
                    cornerRadii = l.cornerRadii?.map { it * avgS },
                    stroke = l.stroke.copy(width = l.stroke.width * avgS),
                    shadow = l.shadow.copy(
                        blur = l.shadow.blur * avgS,
                        offsetX = l.shadow.offsetX * sx,
                        offsetY = l.shadow.offsetY * sy
                    ),
                    innerShadow = l.innerShadow.copy(
                        blur = l.innerShadow.blur * avgS,
                        offsetX = l.innerShadow.offsetX * sx,
                        offsetY = l.innerShadow.offsetY * sy
                    ),
                    threeDShadow = l.threeDShadow.copy(
                        blur = l.threeDShadow.blur * avgS,
                        offsetX = l.threeDShadow.offsetX * sx,
                        offsetY = l.threeDShadow.offsetY * sy
                    )
                )
                is ArrowLayer -> l.copy(
                    x = nx,
                    y = ny,
                    width = lw,
                    height = lh,
                    headSize = l.headSize * avgS,
                    stemWidth = l.stemWidth * avgS,
                    stroke = l.stroke.copy(width = l.stroke.width * avgS),
                    shadow = l.shadow.copy(
                        blur = l.shadow.blur * avgS,
                        offsetX = l.shadow.offsetX * sx,
                        offsetY = l.shadow.offsetY * sy
                    )
                )
                is BezierLayer -> l.copy(
                    x = nx,
                    y = ny,
                    width = lw,
                    height = lh,
                    stroke = l.stroke.copy(width = l.stroke.width * avgS),
                    shadow = l.shadow.copy(
                        blur = l.shadow.blur * avgS,
                        offsetX = l.shadow.offsetX * sx,
                        offsetY = l.shadow.offsetY * sy
                    )
                )
                is DrawingLayer -> l.copy(
                    x = nx,
                    y = ny,
                    width = lw,
                    height = lh
                )
                is ImageLayer -> {
                    var newUri = l.uriString
                    if (l.uriString.isNotBlank()) {
                        var srcBmp: Bitmap? = null
                        var resampled: Bitmap? = null
                        try {
                            srcBmp = PixelLabRenderer.loadHighResBitmap(context, l.uriString, MAX_DIM)
                            if (srcBmp != null) {
                                val targetBmpW = max(1, (srcBmp.width * sx).roundToInt()).coerceAtMost(MAX_DIM)
                                val targetBmpH = max(1, (srcBmp.height * sy).roundToInt()).coerceAtMost(MAX_DIM)
                                resampled = resampleBitmap(srcBmp, targetBmpW, targetBmpH, method, reduceNoisePct)
                                val saved = savePngToMedia(context, resampled, "img_res")
                                if (saved != null) newUri = saved
                            }
                        } catch (_: OutOfMemoryError) {
                            PixelLabRenderer.trimMemoryCritical()
                        } finally {
                            if (resampled != null && resampled !== srcBmp && !resampled.isRecycled) resampled.recycle()
                            if (srcBmp != null && !srcBmp.isRecycled) srcBmp.recycle()
                        }
                    }
                    l.copy(
                        x = nx,
                        y = ny,
                        width = lw,
                        height = lh,
                        uriString = newUri,
                        cornerRadii = l.cornerRadii.map { it * avgS },
                        stroke = l.stroke.copy(width = l.stroke.width * avgS),
                        shadow = l.shadow.copy(
                            blur = l.shadow.blur * avgS,
                            offsetX = l.shadow.offsetX * sx,
                            offsetY = l.shadow.offsetY * sy
                        ),
                        innerShadow = l.innerShadow.copy(
                            blur = l.innerShadow.blur * avgS,
                            offsetX = l.innerShadow.offsetX * sx,
                            offsetY = l.innerShadow.offsetY * sy
                        ),
                        threeDShadow = l.threeDShadow.copy(
                            blur = l.threeDShadow.blur * avgS,
                            offsetX = l.threeDShadow.offsetX * sx,
                            offsetY = l.threeDShadow.offsetY * sy
                        ),
                        reflection = l.reflection.copy(
                            offset = l.reflection.offset * sy
                        )
                    )
                }
            }
        }

        PixelLabRenderer.clearCache()
        return project.copy(
            width = nw,
            height = nh,
            dpi = clampedDpi,
            background = newBg,
            layers = scaledLayers,
            artboards = scaledArtboards,
            updatedAt = System.currentTimeMillis()
        )
    }
}
