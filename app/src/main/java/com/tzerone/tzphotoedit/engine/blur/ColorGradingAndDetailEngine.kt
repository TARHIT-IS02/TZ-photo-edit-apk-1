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

internal fun BlurEngine.applyColorGradingDirectImpl(
        src: Bitmap,
        config: ColorGradingConfig,
        maxWorkDim: Int = 3072
    ): Bitmap {
    if (src.isRecycled || src.width < 2 || src.height < 2) return src
    if (!config.hasEffectiveAdjustments()) return src
    val isExporting = (com.tzerone.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    val interactive = !isExporting && RenderCacheManager.isInteractiveDrag
    val settledCap = maxWorkDim.coerceIn(64, 8192)
    val activeCap = when {
        isExporting -> settledCap
        interactive -> min(settledCap, 540)
        else -> settledCap
    }
    return runCatching { renderColorGradingBitmap(src, config, activeCap) }.getOrElse { src }
}

internal fun BlurEngine.applyColorGradingCachedImpl(
        src: Bitmap,
        config: ColorGradingConfig,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 4096
    ): Bitmap {
    if (src.isRecycled || src.width < 2 || src.height < 2) return src
    if (!config.hasEffectiveAdjustments()) return src

    val isExporting = (com.tzerone.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    val interactive = !isExporting && RenderCacheManager.isInteractiveDrag
    val settledCap = maxWorkDim.coerceIn(64, 8192)
    val activeCap = when {
        isExporting -> settledCap
        interactive -> min(settledCap, 540)
        else -> settledCap
    }

    val settledKey = buildColorGradingKey(cacheKeyPrefix, src, config, settledCap)
    blurCache.get(settledKey)?.takeIf { !it.isRecycled }?.let { return it }

    val activeKey = if (activeCap == settledCap) settledKey else buildColorGradingKey(cacheKeyPrefix, src, config, activeCap)
    blurCache.get(activeKey)?.takeIf { !it.isRecycled }?.let { cached ->
        if (!isExporting && activeCap < settledCap) {
            com.tzerone.tzphotoedit.engine.render.RenderPools.usedAsyncFallback.set(true)
            if (!interactive) {
                scheduleAsyncColorGrading(src, config, settledKey, settledCap)
            }
        }
        return cached
    }

    val outBmp = runCatching {
        renderColorGradingBitmap(src, config, activeCap)
    }.getOrElse { src }
    if (outBmp !== src && !outBmp.isRecycled) {
        blurCache.put(activeKey, outBmp)
    }
    if (!isExporting && activeCap < settledCap) {
        com.tzerone.tzphotoedit.engine.render.RenderPools.usedAsyncFallback.set(true)
        if (!interactive) {
            scheduleAsyncColorGrading(src, config, settledKey, settledCap)
        }
    }
    return outBmp
}

internal fun BlurEngine.buildColorGradingKeyImpl(
        prefix: String,
        src: Bitmap,
        c: ColorGradingConfig,
        capDim: Int
    ): String {
    return "cg|$prefix|${src.generationId}|$capDim|" +
        "${c.shadowHue}:${c.shadowSat}:${c.shadowLum}|" +
        "${c.midtoneHue}:${c.midtoneSat}:${c.midtoneLum}|" +
        "${c.highlightHue}:${c.highlightSat}:${c.highlightLum}|" +
        "${c.balance}:${c.blending}:${c.temperature}:${c.tint}:${c.vibrance}:${c.fade}"
}

internal fun BlurEngine.scheduleAsyncColorGradingImpl(
        src: Bitmap,
        config: ColorGradingConfig,
        settledKey: String,
        capDim: Int
    ) {
    if (src.isRecycled) return
    val slotKey = "cg_slot|${src.generationId}"
    RenderCacheManager.submitLatestTask(slotKey, RenderCacheManager.renderExecutor, invalidateOnDone = true) {
        if (src.isRecycled) return@submitLatestTask
        if (blurCache.get(settledKey)?.takeIf { !it.isRecycled } != null) return@submitLatestTask
        val hi = renderColorGradingBitmap(src, config, capDim)
        if (hi !== src && !hi.isRecycled) {
            blurCache.put(settledKey, hi)
        }
    }
}

internal fun BlurEngine.hueToUnitTintImpl(hueDeg: Int, outRgb: FloatArray) {
    val h = ((hueDeg % 360) + 360) % 360
    val color = Color.HSVToColor(floatArrayOf(h.toFloat(), 1f, 1f))
    val r = Color.red(color) / 255f
    val g = Color.green(color) / 255f
    val b = Color.blue(color) / 255f
    val avg = (r + g + b) / 3f
    // Zero-centered chromatic offset vector so neutral greys keep exact luminance while shifting hue cleanly
    outRgb[0] = r - avg
    outRgb[1] = g - avg
    outRgb[2] = b - avg
}

internal fun BlurEngine.renderColorGradingBitmapImpl(
        src: Bitmap,
        c: ColorGradingConfig,
        maxWorkDim: Int
    ): Bitmap {
    val origW = src.width.coerceAtLeast(1)
    val origH = src.height.coerceAtLeast(1)
    val scale = min(1f, maxWorkDim.toFloat() / max(origW, origH).toFloat())
    val w = max(2, (origW * scale).roundToInt())
    val h = max(2, (origH * scale).roundToInt())
    val work = createMutableArgbCopy(src, w, h) ?: return src

    val shVec = FloatArray(3)
    val mdVec = FloatArray(3)
    val hiVec = FloatArray(3)
    hueToUnitTint(c.shadowHue, shVec)
    hueToUnitTint(c.midtoneHue, mdVec)
    hueToUnitTint(c.highlightHue, hiVec)

    val shSat = (c.shadowSat.coerceIn(0, 100) / 100f) * 0.58f
    val mdSat = (c.midtoneSat.coerceIn(0, 100) / 100f) * 0.52f
    val hiSat = (c.highlightSat.coerceIn(0, 100) / 100f) * 0.54f

    val shLum = (c.shadowLum.coerceIn(-100, 100) / 100f) * 0.24f
    val mdLum = (c.midtoneLum.coerceIn(-100, 100) / 100f) * 0.26f
    val hiLum = (c.highlightLum.coerceIn(-100, 100) / 100f) * 0.24f

    val shTint = floatArrayOf(shVec[0] * shSat + shLum, shVec[1] * shSat + shLum, shVec[2] * shSat + shLum)
    val mdTint = floatArrayOf(mdVec[0] * mdSat + mdLum, mdVec[1] * mdSat + mdLum, mdVec[2] * mdSat + mdLum)
    val hiTint = floatArrayOf(hiVec[0] * hiSat + hiLum, hiVec[1] * hiSat + hiLum, hiVec[2] * hiSat + hiLum)

    // Fast full-resolution GPU single-pass linear-light color grading (AGSL API 33+ or GLES2 API <= 32)
    val gpuOut = GpuEffectPipeline.runColorGrading(work, c, shTint, mdTint, hiTint)
    if (gpuOut != null && !gpuOut.isRecycled) {
        if (gpuOut !== work && !work.isRecycled) BitmapPool.release(work)
        return gpuOut
    }

    val px = IntArray(w * h)
    work.getPixels(px, 0, w, 0, 0, w, h)

    val balShift = (c.balance.coerceIn(-100, 100) / 100f) * 0.30f
    val blendNorm = (c.blending.coerceIn(0, 100) / 100f)
    val temp = (c.temperature.coerceIn(-100, 100) / 100f) * 0.22f
    val tint = (c.tint.coerceIn(-100, 100) / 100f) * 0.20f
    val vib = (c.vibrance.coerceIn(-100, 100) / 100f) * 0.85f
    val fadeLift = (c.fade.coerceIn(0, 100) / 100f) * 0.24f
    val fadeCompress = 1f - fadeLift * 0.55f

    val pivotMid = (0.50f - balShift * 0.45f).coerceIn(0.22f, 0.78f)
    val sharpPow = 1.25f + (1f - blendNorm) * 2.2f

    for (y in 0 until h) {
        val rowOff = y * w
        for (x in 0 until w) {
            val i = rowOff + x
            val argb = px[i]
            val a = (argb ushr 24) and 0xFF
            if (a == 0) continue

            var r = ((argb ushr 16) and 0xFF) / 255f
            var g = ((argb ushr 8) and 0xFF) / 255f
            var b = (argb and 0xFF) / 255f

            // 1. White balance: Temperature & Tint
            if (temp != 0f || tint != 0f) {
                r = (r + temp + tint * 0.45f).coerceIn(0f, 1f)
                g = (g - tint * 0.65f).coerceIn(0f, 1f)
                b = (b - temp + tint * 0.45f).coerceIn(0f, 1f)
            }

            // 2. Vibrance (protects already high-saturation colors)
            if (vib != 0f) {
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val sat = maxC - minC
                val lumaV = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val gain = if (vib >= 0f) {
                    1f + vib * (1f - sat) * (1f - sat * 0.35f)
                } else {
                    1f + vib
                }
                r = (lumaV + (r - lumaV) * gain).coerceIn(0f, 1f)
                g = (lumaV + (g - lumaV) * gain).coerceIn(0f, 1f)
                b = (lumaV + (b - lumaV) * gain).coerceIn(0f, 1f)
            }

            // 3. 3-way Lightroom color wheels
            val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
            val shiftedLum = (lum + balShift * 0.5f).coerceIn(0f, 1f)

            val rawSh = (1f - shiftedLum / pivotMid.coerceAtLeast(0.18f)).coerceIn(0f, 1f).pow(sharpPow)
            val rawHi = ((shiftedLum - pivotMid) / (1f - pivotMid).coerceAtLeast(0.18f)).coerceIn(0f, 1f).pow(sharpPow)
            val rawMid = (1f - abs(shiftedLum - pivotMid) * 2.0f).coerceIn(0f, 1f)
            val wSum = (rawSh + rawMid + rawHi).coerceAtLeast(0.0001f)
            val wSh = rawSh / wSum
            val wMid = rawMid / wSum
            val wHi = rawHi / wSum

            val lumDelta = wSh * shLum + wMid * mdLum + wHi * hiLum
            if (lumDelta != 0f) {
                r = (r + lumDelta).coerceIn(0f, 1f)
                g = (g + lumDelta).coerceIn(0f, 1f)
                b = (b + lumDelta).coerceIn(0f, 1f)
            }

            val shStrength = wSh * shSat * (0.25f + 0.75f * lum + 0.45f * (1f - lum))
            val mdStrength = wMid * mdSat
            val hiStrength = wHi * hiSat * (0.30f + 0.70f * (1f - lum * 0.35f))

            val dR = shVec[0] * shStrength + mdVec[0] * mdStrength + hiVec[0] * hiStrength
            val dG = shVec[1] * shStrength + mdVec[1] * mdStrength + hiVec[1] * hiStrength
            val dB = shVec[2] * shStrength + mdVec[2] * mdStrength + hiVec[2] * hiStrength

            r = (r + dR).coerceIn(0f, 1f)
            g = (g + dG).coerceIn(0f, 1f)
            b = (b + dB).coerceIn(0f, 1f)

            // 4. Matte film Fade
            if (fadeLift > 0f) {
                r = (fadeLift + r * fadeCompress).coerceIn(0f, 1f)
                g = (fadeLift + g * fadeCompress).coerceIn(0f, 1f)
                b = (fadeLift + b * fadeCompress).coerceIn(0f, 1f)
            }

            val dither = LinearColorSpaceMath.tpdfDither(x, y) * 0.40f
            val nr = (r * 255f + dither).roundToInt().coerceIn(0, 255)
            val ng = (g * 255f + dither).roundToInt().coerceIn(0, 255)
            val nb = (b * 255f + dither).roundToInt().coerceIn(0, 255)
            px[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
    }

    work.setPixels(px, 0, w, 0, 0, w, h)
    return work
}

internal fun BlurEngine.applyImageDetailAndGrainCachedImpl(
        src: Bitmap,
        details: Int,
        grain: Int,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 4096
    ): Bitmap {
    val d = details.coerceIn(-100, 100)
    val g = grain.coerceIn(0, 100)
    if (src.isRecycled || src.width < 2 || src.height < 2) return src
    if (d == 0 && g == 0) return src

    val hwCap = GpuOffscreenProcessor.maxTextureSize()
    val exportDim = com.tzerone.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0
    val isExporting = exportDim > 0
    val interactive = RenderCacheManager.isInteractiveDrag
    val settledCap = maxWorkDim.coerceIn(64, min(8192, hwCap))
    val activeCap = if (!isExporting && interactive) {
        min(settledCap, 960)
    } else {
        settledCap
    }

    val activeKey = "dg|$cacheKeyPrefix|${src.generationId}|$d|$g|$activeCap"
    blurCache.get(activeKey)?.takeIf { !it.isRecycled }?.let { return it }

    val settledKey = "dg|$cacheKeyPrefix|${src.generationId}|$d|$g|$settledCap"
    if (activeCap != settledCap) {
        blurCache.get(settledKey)?.takeIf { !it.isRecycled }?.let { return it }
    }

    val outBmp = runCatching {
        renderDetailAndGrainBitmap(src, d, g, activeCap)
    }.getOrElse { src }

    if (outBmp !== src && !outBmp.isRecycled) {
        blurCache.put(activeKey, outBmp)
    }
    if (!isExporting && activeCap < settledCap) {
        com.tzerone.tzphotoedit.engine.render.RenderPools.usedAsyncFallback.set(true)
        if (!interactive) {
            scheduleAsyncDetailAndGrain(src, d, g, settledKey, settledCap)
        }
    }
    return outBmp
}

internal fun BlurEngine.scheduleAsyncDetailAndGrainImpl(
        src: Bitmap,
        details: Int,
        grain: Int,
        settledKey: String,
        capDim: Int
    ) {
    if (src.isRecycled) return
    val slotKey = "dg_slot|${src.generationId}"
    RenderCacheManager.submitLatestTask(slotKey, RenderCacheManager.renderExecutor, invalidateOnDone = true) {
        if (src.isRecycled) return@submitLatestTask
        if (blurCache.get(settledKey)?.takeIf { !it.isRecycled } != null) return@submitLatestTask
        val hi = renderDetailAndGrainBitmap(src, details, grain, capDim)
        if (hi !== src && !hi.isRecycled) {
            blurCache.put(settledKey, hi)
        }
    }
}

internal fun BlurEngine.renderDetailAndGrainBitmapImpl(
        src: Bitmap,
        details: Int,
        grain: Int,
        maxWorkDim: Int
    ): Bitmap {
    val origW = src.width.coerceAtLeast(1)
    val origH = src.height.coerceAtLeast(1)
    val scale = min(1f, maxWorkDim.toFloat() / max(origW, origH).toFloat())
    val w = max(2, (origW * scale).roundToInt())
    val h = max(2, (origH * scale).roundToInt())
    val work = createMutableArgbCopy(src, w, h) ?: return src

    val gpuOut = GpuEffectPipeline.runDetailAndGrain(work, details, grain)
    if (gpuOut != null && !gpuOut.isRecycled) {
        if (gpuOut !== work && !work.isRecycled) BitmapPool.release(work)
        return gpuOut
    }

    // Pure-Kotlin CPU fallback for Details (clarity) + Film Grain
    val px = IntArray(w * h)
    work.getPixels(px, 0, w, 0, 0, w, h)
    val out = px.copyOf()
    val detNorm = details.coerceIn(-100, 100) / 100f
    val grainNorm = grain.coerceIn(0, 100) / 100f

    for (y in 0 until h) {
        val ym1 = max(0, y - 1)
        val yp1 = min(h - 1, y + 1)
        val ym2 = max(0, y - 2)
        val yp2 = min(h - 1, y + 2)
        val rowOff = y * w
        for (x in 0 until w) {
            val idx = rowOff + x
            val c = px[idx]
            val a = (c ushr 24) and 0xFF
            if (a == 0) continue

            var r = (c ushr 16) and 0xFF
            var g = (c ushr 8) and 0xFF
            var b = c and 0xFF

            if (detNorm != 0f) {
                val xm1 = max(0, x - 1)
                val xp1 = min(w - 1, x + 1)
                val xm2 = max(0, x - 2)
                val xp2 = min(w - 1, x + 2)
                val s1 = px[y * w + xm1]
                val s2 = px[y * w + xp1]
                val s3 = px[ym1 * w + x]
                val s4 = px[yp1 * w + x]
                val w1 = px[ym2 * w + xm2]
                val w2 = px[ym2 * w + xp2]
                val w3 = px[yp2 * w + xm2]
                val w4 = px[yp2 * w + xp2]

                val avgR = (((s1 ushr 16) and 0xFF) + ((s2 ushr 16) and 0xFF) + ((s3 ushr 16) and 0xFF) + ((s4 ushr 16) and 0xFF) +
                    ((w1 ushr 16) and 0xFF) + ((w2 ushr 16) and 0xFF) + ((w3 ushr 16) and 0xFF) + ((w4 ushr 16) and 0xFF)) / 8f
                val avgG = (((s1 ushr 8) and 0xFF) + ((s2 ushr 8) and 0xFF) + ((s3 ushr 8) and 0xFF) + ((s4 ushr 8) and 0xFF) +
                    ((w1 ushr 8) and 0xFF) + ((w2 ushr 8) and 0xFF) + ((w3 ushr 8) and 0xFF) + ((w4 ushr 8) and 0xFF)) / 8f
                val avgB = ((s1 and 0xFF) + (s2 and 0xFF) + (s3 and 0xFF) + (s4 and 0xFF) +
                    (w1 and 0xFF) + (w2 and 0xFF) + (w3 and 0xFF) + (w4 and 0xFF)) / 8f

                if (detNorm > 0f) {
                    val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                    val gain = detNorm * 1.45f * (1f - abs(lum - 0.5f) * 0.55f)
                    r = (r + (r - avgR) * gain).roundToInt().coerceIn(0, 255)
                    g = (g + (g - avgG) * gain).roundToInt().coerceIn(0, 255)
                    b = (b + (b - avgB) * gain).roundToInt().coerceIn(0, 255)
                } else {
                    val soft = (-detNorm * 0.72f).coerceIn(0f, 0.72f)
                    r = (r + (avgR - r) * soft).roundToInt().coerceIn(0, 255)
                    g = (g + (avgG - g) * soft).roundToInt().coerceIn(0, 255)
                    b = (b + (avgB - b) * soft).roundToInt().coerceIn(0, 255)
                }
            }

            if (grainNorm > 0f) {
                val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
                val diff = lum * 2f - 1f
                val toneMask = 0.35f + 0.65f * (1f - diff * diff)
                var hVal = (x * 374761393) xor (y * 668265263) xor 0x5bf03635
                hVal = (hVal xor (hVal ushr 13)) * 1274126177
                val unitNoise = ((hVal ushr 24) and 0xFF) / 127.5f - 1f
                val delta = (unitNoise * grainNorm * 34f * toneMask).roundToInt()
                r = (r + delta).coerceIn(0, 255)
                g = (g + delta).coerceIn(0, 255)
                b = (b + delta).coerceIn(0, 255)
            }

            out[idx] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
    }
    work.setPixels(out, 0, w, 0, 0, w, h)
    return work
}
