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

/**
 * Pure math + GPU-accelerated Photoshop-style Blur, Emboss Height-Map, & Color Grading engine.
 * Runs GPUImage shaders on persistent EGL14/FBO contexts up to hardware GL_MAX_TEXTURE_SIZE with
 * linear-light math, Scharr normal estimation, cavity AO, and TPDF micro-dither fallbacks.
 */
object BlurEngine {

    internal data class BevelField(
        val w: Int,
        val h: Int,
        val bevel: Int,
        val alpha01: FloatArray,
        val nx: FloatArray,
        val ny: FloatArray,
        val nnz: FloatArray,
        val slopeMag: FloatArray,
        val cavityAo: FloatArray,
        val origRgb: IntArray?
    )

    internal val heapBytes = Runtime.getRuntime().maxMemory().coerceAtLeast(64L * 1024L * 1024L)
    internal val blurCacheBytes = (heapBytes / 12L).coerceIn(8L * 1024L * 1024L, 32L * 1024L * 1024L).toInt()
    internal val bevelFieldCacheBytes = (heapBytes / 18L).coerceIn(4L * 1024L * 1024L, 18L * 1024L * 1024L).toInt()

    internal val blurCache = object : LruCache<String, Bitmap>(blurCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return if (value.isRecycled) 1 else value.allocationByteCount.coerceAtLeast(1)
        }
    }

    internal val bevelFieldCache = object : LruCache<String, BevelField>(bevelFieldCacheBytes) {
        override fun sizeOf(key: String, value: BevelField): Int {
            val len = value.alpha01.size
            val arraysCount = if (value.origRgb != null) 7 else 6
            return (len * 4 * arraysCount).coerceAtLeast(1024)
        }
    }

    fun clearCache() {
        blurCache.evictAll()
        bevelFieldCache.evictAll()
    }

    fun invalidatePrefix(uriHint: String?) {
        if (uriHint.isNullOrBlank()) return
        val hashToken = uriHint.hashCode().toString()
        blurCache.snapshot().keys.forEach { k ->
            if (k.contains(uriHint) || k.contains(hashToken)) {
                blurCache.remove(k)
            }
        }
        bevelFieldCache.snapshot().keys.forEach { k ->
            if (k.contains(uriHint) || k.contains(hashToken)) {
                bevelFieldCache.remove(k)
            }
        }
    }

    internal fun runGpuImageFilter(src: Bitmap, filter: GPUImageFilter): Bitmap? {
        if (src.isRecycled || src.width < 2 || src.height < 2) return null
        return GpuOffscreenProcessor.runFilter(src, filter)
    }

    fun applyGpuColorAdjustmentsCached(
        src: Bitmap,
        brightness: Int,
        contrast: Int,
        saturation: Int,
        hue: Int,
        sharpen: Float = 0f,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 4096
    ): Bitmap? {
        if (src.isRecycled || src.width < 2 || src.height < 2) return null
        if (brightness == 0 && contrast == 0 && saturation == 0 && hue == 0 && sharpen <= 0.001f) {
            return src
        }
        val hwCap = GpuOffscreenProcessor.maxTextureSize()
        val cap = maxWorkDim.coerceIn(64, min(8192, hwCap))
        val key = "gpu_clr|$cacheKeyPrefix|${src.generationId}|$brightness|$contrast|$saturation|$hue|${(sharpen * 100f).roundToInt()}|$cap"
        blurCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

        val work = if (max(src.width, src.height) > cap) {
            val scale = cap.toFloat() / max(src.width, src.height).toFloat()
            val nw = max(2, (src.width * scale).roundToInt())
            val nh = max(2, (src.height * scale).roundToInt())
            createMutableArgbCopy(src, nw, nh) ?: return null
        } else {
            src
        }

        val out = GpuEffectPipeline.runColorAdjustments(work, brightness, contrast, saturation, hue, sharpen)
        if (work !== src && !work.isRecycled) BitmapPool.release(work)
        if (out != null && !out.isRecycled) {
            blurCache.put(key, out)
        }
        return out
    }

    /**
     * Generates a normalized 1D Gaussian convolution kernel for unit-tested bell-curve weights.
     */
    fun computeGaussianKernel(radius: Int): FloatArray {
        val r = radius.coerceIn(0, 64)
        if (r == 0) return floatArrayOf(1f)
        val sigma = max(0.8f, r / 2.2f)
        val twoSigmaSq = 2f * sigma * sigma
        val size = r * 2 + 1
        val kernel = FloatArray(size)
        var sum = 0f
        for (i in -r..r) {
            val w = exp(-(i * i) / twoSigmaSq)
            kernel[i + r] = w
            sum += w
        }
        val inv = if (sum > 0f) 1f / sum else 1f
        for (i in kernel.indices) {
            kernel[i] *= inv
        }
        return kernel
    }

    /**
     * Builds disc sample offsets (dx, dy) for circular Bokeh / Lens Blur (preserved for deterministic API & tests).
     */
    fun computeLensDiscOffsets(radius: Int): List<Pair<Int, Int>> {
        val r = radius.coerceIn(1, 24)
        val rSq = r * r
        val out = ArrayList<Pair<Int, Int>>(rSq * 4)
        for (dy in -r..r) {
            for (dx in -r..r) {
                if (dx * dx + dy * dy <= rSq) {
                    out.add(dx to dy)
                }
            }
        }
        return out
    }

    /**
     * Builds golden-angle Fibonacci sunflower disc offsets (dx, dy) capped at [sampleCount] points.
     * Produces smoother, 15x faster Lens Bokeh blur with zero freeze even at max blur radius.
     */
    fun computeFibonacciBokehOffsets(radius: Float, sampleCount: Int = 38): Array<FloatArray> {
        val rMax = radius.coerceIn(0.5f, 36f)
        val count = sampleCount.coerceIn(12, 56)
        val goldenAngle = 2.3999632f
        val xs = FloatArray(count)
        val ys = FloatArray(count)
        xs[0] = 0f
        ys[0] = 0f
        for (i in 1 until count) {
            val frac = sqrt((i + 0.5f) / count.toFloat())
            val theta = i * goldenAngle
            val rad = frac * rMax
            xs[i] = cos(theta) * rad
            ys[i] = sin(theta) * rad
        }
        return arrayOf(xs, ys)
    }

    fun computeEffectiveRadius(radius: Int, scale: Float, maxRadius: Int = 48): Int {
        if (radius <= 0) return 0
        return max(1, (radius * scale).roundToInt()).coerceIn(1, maxRadius)
    }

    fun clampFocal(v: Float): Float = v.coerceIn(0.05f, 0.95f)

    fun adaptiveMaxWorkDim(mode: BlurMode, requestedMaxDim: Int, interactive: Boolean): Int {
        val exportBoost = requestedMaxDim > 1280
        val modeCap = when (mode) {
            BlurMode.LENS -> when {
                exportBoost -> requestedMaxDim.coerceIn(1024, 3072)
                interactive -> 640
                else -> 800
            }
            BlurMode.RADIAL, BlurMode.ZOOM -> when {
                exportBoost -> requestedMaxDim.coerceIn(1280, 4096)
                interactive -> 800
                else -> 960
            }
            BlurMode.NORMAL, BlurMode.GAUSSIAN, BlurMode.BOX -> when {
                exportBoost -> requestedMaxDim.coerceIn(2048, 8192)
                interactive -> 1200
                else -> 1600
            }
        }
        return min(requestedMaxDim.coerceIn(64, 8192), modeCap)
    }

    fun applyBlurCached(
        src: Bitmap,
        config: BlurConfig,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 2048
    ): Bitmap {
        if (!config.enabled || config.radius <= 0 || src.isRecycled) return src
        val isExporting = (com.tzerone.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0) > 0
        val interactive = !isExporting && RenderCacheManager.isInteractiveDrag
        val settledMaxDim = if (isExporting) {
            maxWorkDim.coerceIn(64, 8192)
        } else {
            adaptiveMaxWorkDim(config.mode, maxWorkDim, false)
        }
        val effMaxDim = when {
            isExporting -> settledMaxDim
            interactive -> adaptiveMaxWorkDim(config.mode, min(maxWorkDim, 640), true)
            else -> settledMaxDim
        }

        val settledKey = buildBlurCacheKey(cacheKeyPrefix, src, config, settledMaxDim)
        blurCache.get(settledKey)?.takeIf { !it.isRecycled }?.let { return it }

        val activeKey = if (effMaxDim == settledMaxDim) settledKey else buildBlurCacheKey(cacheKeyPrefix, src, config, effMaxDim)
        blurCache.get(activeKey)?.takeIf { !it.isRecycled }?.let { cachedFast ->
            if (!isExporting && effMaxDim < settledMaxDim) {
                com.tzerone.tzphotoedit.engine.render.RenderPools.usedAsyncFallback.set(true)
                if (!interactive) {
                    scheduleAsyncBlur(src, config, settledKey, settledMaxDim)
                }
            }
            return cachedFast
        }

        val result = applyBlur(src, config, effMaxDim)
        if (result !== src && !result.isRecycled) {
            blurCache.put(activeKey, result)
        }
        if (!isExporting && effMaxDim < settledMaxDim) {
            com.tzerone.tzphotoedit.engine.render.RenderPools.usedAsyncFallback.set(true)
            if (!interactive) {
                scheduleAsyncBlur(src, config, settledKey, settledMaxDim)
            }
        }
        return result
    }

    internal fun scheduleAsyncBlur(src: Bitmap, config: BlurConfig, cacheKey: String, maxDim: Int) {
        if (src.isRecycled) return
        val slotKey = "blur_slot|${src.generationId}|${config.mode.name}"
        RenderCacheManager.submitLatestTask(slotKey, RenderCacheManager.renderExecutor, invalidateOnDone = true) {
            if (src.isRecycled) return@submitLatestTask
            if (blurCache.get(cacheKey)?.takeIf { !it.isRecycled } != null) return@submitLatestTask
            val hiRes = applyBlur(src, config, maxDim)
            if (hiRes !== src && !hiRes.isRecycled) {
                blurCache.put(cacheKey, hiRes)
            }
        }
    }

    internal fun buildBlurCacheKey(prefix: String, src: Bitmap, config: BlurConfig, maxDim: Int): String = buildString(96) {
        append(prefix).append('|')
        append(src.generationId).append('|')
        append(src.width).append('x').append(src.height).append('|')
        append(config.mode.name).append('|')
        append(config.radius).append('|')
        append(config.intensity).append('|')
        append((config.centerX * 100).roundToInt()).append(',')
        append((config.centerY * 100).roundToInt()).append('|')
        append(maxDim)
    }

    fun applyBlur(
        src: Bitmap,
        config: BlurConfig,
        maxWorkDim: Int = 2048
    ): Bitmap {
        if (!config.enabled || config.radius <= 0 || src.isRecycled) {
            return src
        }
        val safeCap = maxWorkDim.coerceIn(64, 8192)
        return PerfTrace.section("BlurEngine.applyBlur") {
            try {
                applyBlurInternal(src, config, safeCap)
            } catch (_: OutOfMemoryError) {
                clearCache()
                try {
                    applyBlurInternal(src, config, min(256, safeCap / 2).coerceAtLeast(64))
                } catch (_: Throwable) {
                    src
                }
            } catch (_: Throwable) {
                src
            }
        }
    }

    internal fun applyBlurInternal(
        src: Bitmap,
        config: BlurConfig,
        maxWorkDim: Int
    ): Bitmap {
        val origW = src.width.coerceAtLeast(1)
        val origH = src.height.coerceAtLeast(1)
        val scale = min(1f, maxWorkDim.toFloat() / max(origW, origH).toFloat())
        val workW = max(2, (origW * scale).roundToInt()).coerceAtLeast(2)
        val workH = max(2, (origH * scale).roundToInt()).coerceAtLeast(2)

        val working = createMutableArgbCopy(src, workW, workH) ?: return src
        val strength = (config.intensity.coerceIn(10, 100) / 100f)
        val safeRadius = config.radius.coerceIn(0, 120)
        val maxBlurRad = if (max(workW, workH) > 1200) 140 else max(46, (max(workW, workH) * 0.08f).roundToInt())
        val effRadius = computeEffectiveRadius(safeRadius, scale * 0.75f, maxRadius = max(2, min(maxBlurRad, max(workW, workH) - 1)))

        if (workW >= 4 && workH >= 4) {
            val gpuOut = GpuEffectPipeline.runBlur(working, config, effRadius, strength)
            if (gpuOut != null && !gpuOut.isRecycled) {
                if (gpuOut !== working && !working.isRecycled) {
                    BitmapPool.release(working)
                }
                return gpuOut
            }
        }

        val pxCount = workW * workH
        val pixels = IntArray(pxCount)
        working.getPixels(pixels, 0, workW, 0, 0, workW, workH)

        val outPixels = when (config.mode) {
            BlurMode.NORMAL -> applyBoxBlurMultiPass(pixels, workW, workH, max(1, (effRadius * 0.65f).roundToInt()), passes = 2)
            BlurMode.GAUSSIAN -> applyBoxBlurMultiPass(pixels, workW, workH, effRadius, passes = 3)
            BlurMode.BOX -> applyBoxBlurMultiPass(pixels, workW, workH, effRadius, passes = 1)
            BlurMode.LENS -> applyLensBokehBlur(pixels, workW, workH, max(1.5f, (effRadius * 0.62f).coerceAtMost(18f)), strength)
            BlurMode.RADIAL -> applyRadialSpinBlur(
                pixels, workW, workH,
                clampFocal(config.centerX) * workW,
                clampFocal(config.centerY) * workH,
                (safeRadius / 100f) * strength
            )
            BlurMode.ZOOM -> applyZoomBlur(
                pixels, workW, workH,
                clampFocal(config.centerX) * workW,
                clampFocal(config.centerY) * workH,
                (safeRadius / 100f) * strength
            )
        }

        val finalPixels = if (strength < 0.99f && (config.mode == BlurMode.NORMAL || config.mode == BlurMode.GAUSSIAN || config.mode == BlurMode.BOX)) {
            blendPixelArrays(pixels, outPixels, strength)
        } else {
            outPixels
        }

        working.setPixels(finalPixels, 0, workW, 0, 0, workW, workH)
        return working
    }

    internal fun createMutableArgbCopy(src: Bitmap, workW: Int, workH: Int): Bitmap? {
        if (src.isRecycled || workW <= 0 || workH <= 0) return null
        val swSrc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            src.config == Bitmap.Config.HARDWARE
        ) {
            runCatching { src.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null
        } else {
            src
        }
        return try {
            val out = BitmapPool.acquire(workW, workH, Bitmap.Config.ARGB_8888, eraseTransparent = true)
            val sc = RenderPools.scratch()
            val c = Canvas(out)
            val p = sc.bitmapPaint
            p.reset()
            p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            sc.auxRectF.set(0f, 0f, workW.toFloat(), workH.toFloat())
            c.drawBitmap(swSrc, null, sc.auxRectF, p)
            out
        } catch (_: Throwable) {
            null
        } finally {
            if (swSrc !== src && !swSrc.isRecycled) swSrc.recycle()
        }
    }

    /**
     * Pure-math O(W*H) separable box blur on normalized float arrays (used for smooth interior bevel heightmaps).
     */
    fun blurFloatArraySeparable(src: FloatArray, w: Int, h: Int, radius: Int, passes: Int = 2): FloatArray = blurFloatArraySeparableImpl(src, w, h, radius, passes)
    internal fun edt1D(f: FloatArray, d: FloatArray, v: IntArray, z: FloatArray, n: Int) = edt1DImpl(f, d, v, z, n)
    internal fun smoothFloatArrayGaussian3x3(src: FloatArray, w: Int, h: Int, passes: Int = 2): FloatArray = smoothFloatArrayGaussian3x3Impl(src, w, h, passes)
    fun computeBevelHeightMapFromAlpha(alpha01: FloatArray, w: Int, h: Int, bevel: Int): FloatArray = computeBevelHeightMapFromAlphaImpl(alpha01, w, h, bevel)
    internal fun extractNormalizedAlpha(bmp: Bitmap): FloatArray = extractNormalizedAlphaImpl(bmp)
    internal fun getOrBuildImageBevelField(src: Bitmap, bevel: Int, w: Int, h: Int): BevelField = getOrBuildImageBevelFieldImpl(src, bevel, w, h)
    internal fun getOrBuildAlphaBevelField(alphaMask: Bitmap, bevel: Int, w: Int, h: Int): BevelField = getOrBuildAlphaBevelFieldImpl(alphaMask, bevel, w, h)
    internal fun buildNormalField(
        w: Int,
        h: Int,
        bevel: Int,
        alpha01: FloatArray,
        heightMap: FloatArray,
        depthSlopeDivisor: Float,
        minSlope: Float,
        maxSlope: Float,
        origRgb: IntArray?
    ): BevelField = buildNormalFieldImpl(w, h, bevel, alpha01, heightMap, depthSlopeDivisor, minSlope, maxSlope, origRgb)
    fun applyImageEmbossCached(
        src: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 2560
    ): Bitmap = applyImageEmbossCachedImpl(src, emboss, cacheKeyPrefix, maxWorkDim)
    internal fun scheduleAsyncImageEmboss(src: Bitmap, emboss: EmbossConfig, settledKey: String, capDim: Int) = scheduleAsyncImageEmbossImpl(src, emboss, settledKey, capDim)
    internal fun renderImageEmbossWithField(src: Bitmap, emboss: EmbossConfig, maxWorkDim: Int): Bitmap = renderImageEmbossWithFieldImpl(src, emboss, maxWorkDim)
    fun applyAlphaBevelReliefCached(
        alphaMask: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String
    ): Bitmap = applyAlphaBevelReliefCachedImpl(alphaMask, emboss, cacheKeyPrefix)
    internal fun computeAlphaBevelReliefBitmap(
        alphaMask: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String
    ): Bitmap = computeAlphaBevelReliefBitmapImpl(alphaMask, emboss, cacheKeyPrefix)
    internal fun buildEmbossKey(tag: String, prefix: String, src: Bitmap, emboss: EmbossConfig, capDim: Int): String = buildEmbossKeyImpl(tag, prefix, src, emboss, capDim)
    internal fun blendPixelArrays(a: IntArray, b: IntArray, t: Float): IntArray = blendPixelArraysImpl(a, b, t)
    internal fun applyBoxBlurMultiPass(src: IntArray, w: Int, h: Int, radius: Int, passes: Int): IntArray = applyBoxBlurMultiPassImpl(src, w, h, radius, passes)
    internal fun applyLensBokehBlur(src: IntArray, w: Int, h: Int, radius: Float, strength: Float): IntArray = applyLensBokehBlurImpl(src, w, h, radius, strength)
    internal fun sampleBilinearPremul(
        src: IntArray,
        w: Int,
        h: Int,
        fx: Float,
        fy: Float,
        outSample: FloatArray
    ) = sampleBilinearPremulImpl(src, w, h, fx, fy, outSample)
    internal fun applyRadialSpinBlur(
        src: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        amount: Float
    ): IntArray = applyRadialSpinBlurImpl(src, w, h, cx, cy, amount)
    internal fun applyZoomBlur(
        src: IntArray,
        w: Int,
        h: Int,
        cx: Float,
        cy: Float,
        amount: Float
    ): IntArray = applyZoomBlurImpl(src, w, h, cx, cy, amount)
    fun applyColorGradingDirect(
        src: Bitmap,
        config: ColorGradingConfig,
        maxWorkDim: Int = 3072
    ): Bitmap = applyColorGradingDirectImpl(src, config, maxWorkDim)
    fun applyColorGradingCached(
        src: Bitmap,
        config: ColorGradingConfig,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 4096
    ): Bitmap = applyColorGradingCachedImpl(src, config, cacheKeyPrefix, maxWorkDim)
    internal fun buildColorGradingKey(
        prefix: String,
        src: Bitmap,
        c: ColorGradingConfig,
        capDim: Int
    ): String = buildColorGradingKeyImpl(prefix, src, c, capDim)
    internal fun scheduleAsyncColorGrading(
        src: Bitmap,
        config: ColorGradingConfig,
        settledKey: String,
        capDim: Int
    ) = scheduleAsyncColorGradingImpl(src, config, settledKey, capDim)
    internal fun hueToUnitTint(hueDeg: Int, outRgb: FloatArray) = hueToUnitTintImpl(hueDeg, outRgb)
    internal fun renderColorGradingBitmap(
        src: Bitmap,
        c: ColorGradingConfig,
        maxWorkDim: Int
    ): Bitmap = renderColorGradingBitmapImpl(src, c, maxWorkDim)
    fun applyImageDetailAndGrainCached(
        src: Bitmap,
        details: Int,
        grain: Int,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 4096
    ): Bitmap = applyImageDetailAndGrainCachedImpl(src, details, grain, cacheKeyPrefix, maxWorkDim)
    internal fun scheduleAsyncDetailAndGrain(
        src: Bitmap,
        details: Int,
        grain: Int,
        settledKey: String,
        capDim: Int
    ) = scheduleAsyncDetailAndGrainImpl(src, details, grain, settledKey, capDim)
    internal fun renderDetailAndGrainBitmap(
        src: Bitmap,
        details: Int,
        grain: Int,
        maxWorkDim: Int
    ): Bitmap = renderDetailAndGrainBitmapImpl(src, details, grain, maxWorkDim)
}
