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
import com.tzerone.tzphotoedit.engine.BlurEngine.BevelField
import com.tzerone.tzphotoedit.engine.BlurEngine.bevelFieldCache
import com.tzerone.tzphotoedit.engine.BlurEngine.blurCache
import com.tzerone.tzphotoedit.engine.BlurEngine.buildEmbossKey
import com.tzerone.tzphotoedit.engine.BlurEngine.buildNormalField
import com.tzerone.tzphotoedit.engine.BlurEngine.clearCache
import com.tzerone.tzphotoedit.engine.BlurEngine.computeAlphaBevelReliefBitmap
import com.tzerone.tzphotoedit.engine.BlurEngine.computeBevelHeightMapFromAlpha
import com.tzerone.tzphotoedit.engine.BlurEngine.createMutableArgbCopy
import com.tzerone.tzphotoedit.engine.BlurEngine.edt1D
import com.tzerone.tzphotoedit.engine.BlurEngine.extractNormalizedAlpha
import com.tzerone.tzphotoedit.engine.BlurEngine.getOrBuildAlphaBevelField
import com.tzerone.tzphotoedit.engine.BlurEngine.getOrBuildImageBevelField
import com.tzerone.tzphotoedit.engine.BlurEngine.renderImageEmbossWithField
import com.tzerone.tzphotoedit.engine.BlurEngine.runGpuImageFilter
import com.tzerone.tzphotoedit.engine.BlurEngine.scheduleAsyncImageEmboss
import com.tzerone.tzphotoedit.engine.BlurEngine.smoothFloatArrayGaussian3x3

internal fun BlurEngine.blurFloatArraySeparableImpl(src: FloatArray, w: Int, h: Int, radius: Int, passes: Int = 2): FloatArray {
    if (radius <= 0 || w <= 1 || h <= 1) return src.copyOf()
    val r = radius.coerceIn(1, min(32, max(w, h) - 1))
    val win = (2 * r + 1).toFloat()
    val bufA = src.copyOf()
    val bufB = FloatArray(w * h)

    repeat(passes.coerceIn(1, 3)) {
        for (y in 0 until h) {
            val rowOff = y * w
            var sum = 0f
            for (dx in -r..r) {
                sum += bufA[rowOff + dx.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                bufB[rowOff + x] = (sum / win).coerceIn(0f, 1f)
                val outV = bufA[rowOff + (x - r).coerceIn(0, w - 1)]
                val inV = bufA[rowOff + (x + r + 1).coerceIn(0, w - 1)]
                sum += inV - outV
            }
        }
        for (x in 0 until w) {
            var sum = 0f
            for (dy in -r..r) {
                sum += bufB[dy.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                bufA[y * w + x] = (sum / win).coerceIn(0f, 1f)
                val outV = bufB[(y - r).coerceIn(0, h - 1) * w + x]
                val inV = bufB[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sum += inV - outV
            }
        }
    }
    return bufA
}

/**
 * Exact 1D squared Euclidean Distance Transform (Felzenszwalb-Huttenlocher, O(n)).
 */
internal fun BlurEngine.edt1DImpl(f: FloatArray, d: FloatArray, v: IntArray, z: FloatArray, n: Int) {
    if (n <= 0) return
    var k = 0
    v[0] = 0
    z[0] = -1e12f
    z[1] = 1e12f
    for (q in 1 until n) {
        var s: Float
        while (true) {
            val vk = v[k]
            s = ((f[q] + q * q) - (f[vk] + vk * vk)) / (2f * (q - vk))
            if (s > z[k]) break
            k--
        }
        k++
        v[k] = q
        z[k] = s
        z[k + 1] = 1e12f
    }
    k = 0
    for (q in 0 until n) {
        while (z[k + 1] < q) k++
        val vk = v[k]
        val dx = (q - vk).toFloat()
        d[q] = dx * dx + f[vk]
    }
}

/**
 * Separable 3-tap Gaussian [0.25, 0.5, 0.25] pass on normalized float array to remove micro-noise
 * before computing Sobel surface normals.
 */
internal fun BlurEngine.smoothFloatArrayGaussian3x3Impl(src: FloatArray, w: Int, h: Int, passes: Int = 2): FloatArray {
    if (w <= 2 || h <= 2) return src.copyOf()
    var cur = src.copyOf()
    var tmp = FloatArray(w * h)
    repeat(passes.coerceIn(1, 4)) {
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val xm = if (x > 0) x - 1 else 0
                val xp = if (x + 1 < w) x + 1 else w - 1
                tmp[row + x] = cur[row + xm] * 0.25f + cur[row + x] * 0.5f + cur[row + xp] * 0.25f
            }
        }
        for (y in 0 until h) {
            val ym = (if (y > 0) y - 1 else 0) * w
            val y0 = y * w
            val yp = (if (y + 1 < h) y + 1 else h - 1) * w
            for (x in 0 until w) {
                cur[y0 + x] = tmp[ym + x] * 0.25f + tmp[y0 + x] * 0.5f + tmp[yp + x] * 0.25f
            }
        }
    }
    return cur
}

/**
 * Builds an isotropic, artifact-free inward bevel height-map from normalized silhouette alpha
 * using exact 2D Felzenszwalb-Huttenlocher Euclidean Distance Transform + Hermite smoothstep profile.
 */
internal fun BlurEngine.computeBevelHeightMapFromAlphaImpl(alpha01: FloatArray, w: Int, h: Int, bevel: Int): FloatArray {
    val len = w * h
    if (len <= 0 || alpha01.size < len) return FloatArray(0)
    val inf = 1e9f
    val d1 = FloatArray(len)
    val maxLen = max(w, h)
    val fBuf = FloatArray(maxLen)
    val dBuf = FloatArray(maxLen)
    val vBuf = IntArray(maxLen)
    val zBuf = FloatArray(maxLen + 1)

    // Seed exterior (a <= 0.08) with 0, anti-aliased edge subtly seeded for subpixel smoothness
    for (x in 0 until w) {
        for (y in 0 until h) {
            val a = alpha01[y * w + x]
            fBuf[y] = when {
                a <= 0.08f -> 0f
                a < 0.94f -> {
                    val sub = a * 0.85f
                    sub * sub
                }
                else -> inf
            }
        }
        edt1D(fBuf, dBuf, vBuf, zBuf, h)
        for (y in 0 until h) {
            d1[y * w + x] = dBuf[y]
        }
    }

    val scaleFactor = (min(w, h).coerceAtLeast(24) / 240f).coerceIn(0.65f, 3.2f)
    val maxBevelDist = max(2.2f, bevel.coerceIn(1, 100) * 0.20f * scaleFactor)
    val invMaxDist = 1f / maxBevelDist
    val out = FloatArray(len)

    for (y in 0 until h) {
        val rowOff = y * w
        for (x in 0 until w) fBuf[x] = d1[rowOff + x]
        edt1D(fBuf, dBuf, vBuf, zBuf, w)
        for (x in 0 until w) {
            val i = rowOff + x
            val a = alpha01[i]
            if (a <= 0.001f) {
                out[i] = 0f
            } else {
                val dist = sqrt(max(0f, dBuf[x]))
                val t = (dist * invMaxDist).coerceIn(0f, 1f)
                val smooth = t * t * (3f - 2f * t)
                out[i] = smooth * a
            }
        }
    }
    return out
}

internal fun BlurEngine.extractNormalizedAlphaImpl(bmp: Bitmap): FloatArray {
    val w = bmp.width
    val h = bmp.height
    val out = FloatArray(w * h)
    if (bmp.config == Bitmap.Config.ALPHA_8 && bmp.rowBytes == w) {
        val buf = ByteBuffer.allocate(w * h)
        bmp.copyPixelsToBuffer(buf)
        val bytes = buf.array()
        for (i in out.indices) {
            out[i] = (bytes[i].toInt() and 0xFF) / 255f
        }
        return out
    }
    val argb = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    Canvas(argb).drawBitmap(bmp, 0f, 0f, Paint().apply { color = Color.WHITE })
    val px = IntArray(w * h)
    argb.getPixels(px, 0, w, 0, 0, w, h)
    if (!argb.isRecycled) argb.recycle()
    for (i in px.indices) {
        out[i] = ((px[i] ushr 24) and 0xFF) / 255f
    }
    return out
}

internal fun BlurEngine.getOrBuildImageBevelFieldImpl(src: Bitmap, bevel: Int, w: Int, h: Int): BevelField {
    val key = "img_bf|${src.generationId}|$w|$h|$bevel"
    bevelFieldCache.get(key)?.let { return it }

    val work = createMutableArgbCopy(src, w, h) ?: return BevelField(
        w, h, bevel, FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0), FloatArray(0), null
    )
    val px = IntArray(w * h)
    work.getPixels(px, 0, w, 0, 0, w, h)
    if (work !== src && !work.isRecycled) work.recycle()

    val alpha01 = FloatArray(w * h)
    val lumArr = FloatArray(w * h)
    for (i in px.indices) {
        val c = px[i]
        val a = ((c ushr 24) and 0xFF) / 255f
        alpha01[i] = a
        val lr = LinearColorSpaceMath.srgbByteToLinear((c ushr 16) and 0xFF)
        val lg = LinearColorSpaceMath.srgbByteToLinear((c ushr 8) and 0xFF)
        val lb = LinearColorSpaceMath.srgbByteToLinear(c and 0xFF)
        lumArr[i] = 0.2126f * lr + 0.7152f * lg + 0.0722f * lb
    }

    val alphaBevel = computeBevelHeightMapFromAlpha(alpha01, w, h, bevel)
    val lumSmooth = smoothFloatArrayGaussian3x3(lumArr, w, h, passes = 2)
    val heightMap = FloatArray(w * h)
    for (i in px.indices) {
        val a = alpha01[i]
        heightMap[i] = if (a <= 0.001f) 0f else (lumSmooth[i] * 0.40f + alphaBevel[i] * 0.60f) * a
    }

    val field = buildNormalField(w, h, bevel, alpha01, heightMap, depthSlopeDivisor = 11.5f, minSlope = 0.60f, maxSlope = 4.8f, origRgb = px)
    bevelFieldCache.put(key, field)
    return field
}

internal fun BlurEngine.getOrBuildAlphaBevelFieldImpl(alphaMask: Bitmap, bevel: Int, w: Int, h: Int): BevelField {
    val key = "alp_bf|${alphaMask.generationId}|$w|$h|$bevel"
    bevelFieldCache.get(key)?.let { return it }

    val alpha01 = extractNormalizedAlpha(alphaMask)
    val rawHeight = computeBevelHeightMapFromAlpha(alpha01, w, h, bevel)
    // Subtle 3x3 Gaussian polish on distance field removes angular staircase kinks at arbitrary glyph corners
    val heightMap = smoothFloatArrayGaussian3x3(rawHeight, w, h, passes = 1)
    val field = buildNormalField(w, h, bevel, alpha01, heightMap, depthSlopeDivisor = 8.2f, minSlope = 0.80f, maxSlope = 6.0f, origRgb = null)
    bevelFieldCache.put(key, field)
    return field
}

internal fun BlurEngine.buildNormalFieldImpl(
        w: Int,
        h: Int,
        bevel: Int,
        alpha01: FloatArray,
        heightMap: FloatArray,
        depthSlopeDivisor: Float,
        minSlope: Float,
        maxSlope: Float,
        origRgb: IntArray?
    ): BevelField {
    val len = w * h
    val nxArr = FloatArray(len)
    val nyArr = FloatArray(len)
    val nnzArr = FloatArray(len)
    val slopeMagArr = FloatArray(len)
    val cavityAoArr = FloatArray(len)
    val depthSlope = (bevel / depthSlopeDivisor).coerceIn(minSlope, maxSlope)

    // Isotropic 3x3 Scharr gradient operator ([3, 10, 3] / 32) + curvature cavity AO
    for (y in 0 until h) {
        val yUp = if (y > 0) y - 1 else 0
        val yDn = if (y + 1 < h) y + 1 else h - 1
        val rowUp = yUp * w
        val row0 = y * w
        val rowDn = yDn * w
        for (x in 0 until w) {
            val i = row0 + x
            if (alpha01[i] <= 0.001f) {
                cavityAoArr[i] = 1f
                continue
            }
            val xLt = if (x > 0) x - 1 else 0
            val xRt = if (x + 1 < w) x + 1 else w - 1

            val tl = heightMap[rowUp + xLt]
            val tc = heightMap[rowUp + x]
            val tr = heightMap[rowUp + xRt]
            val ml = heightMap[row0 + xLt]
            val mc = heightMap[i]
            val mr = heightMap[row0 + xRt]
            val bl = heightMap[rowDn + xLt]
            val bc = heightMap[rowDn + x]
            val br = heightMap[rowDn + xRt]

            val gx = (((tr + br - tl - bl) * 3f) + ((mr - ml) * 10f)) * (depthSlope / 32f)
            val gy = (((bl + br - tl - tr) * 3f) + ((bc - tc) * 10f)) * (depthSlope / 32f)
            val nx = -gx
            val ny = -gy
            val invLen = 1f / sqrt(nx * nx + ny * ny + 1f)
            val fnx = nx * invLen
            val fny = ny * invLen
            nxArr[i] = fnx
            nyArr[i] = fny
            nnzArr[i] = invLen
            slopeMagArr[i] = sqrt(fnx * fnx + fny * fny)

            val avgRing = (tc + ml + mr + bc) * 0.25f
            val crease = ((avgRing - mc) * (1.8f + depthSlope * 0.55f)).coerceIn(0f, 0.38f)
            cavityAoArr[i] = 1f - crease
        }
    }
    return BevelField(w, h, bevel, alpha01, nxArr, nyArr, nnzArr, slopeMagArr, cavityAoArr, origRgb)
}

/**
 * Generates a tactile Photoshop-style height-map emboss relief bitmap for any ImageLayer.
 * Uses cached BevelField surface normals so spinning Light Angle / intensity sliders is near-instant.
 */
internal fun BlurEngine.applyImageEmbossCachedImpl(
        src: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String,
        maxWorkDim: Int = 2560
    ): Bitmap {
    if (!emboss.enabled || src.isRecycled) return src
    val isExporting = (com.tzerone.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    val interactive = !isExporting && RenderCacheManager.isInteractiveDrag
    val settledCap = maxWorkDim.coerceIn(64, 8192)
    val capDim = when {
        isExporting -> settledCap
        interactive -> min(settledCap, 540)
        else -> settledCap
    }

    val settledKey = buildEmbossKey("img_emb", cacheKeyPrefix, src, emboss, settledCap)
    blurCache.get(settledKey)?.takeIf { !it.isRecycled }?.let { return it }

    val activeKey = if (capDim == settledCap) settledKey else buildEmbossKey("img_emb", cacheKeyPrefix, src, emboss, capDim)
    blurCache.get(activeKey)?.takeIf { !it.isRecycled }?.let { cachedFast ->
        if (!isExporting && capDim < settledCap) {
            com.tzerone.tzphotoedit.engine.render.RenderPools.usedAsyncFallback.set(true)
            if (!interactive) {
                scheduleAsyncImageEmboss(src, emboss, settledKey, settledCap)
            }
        }
        return cachedFast
    }

    val outBmp = runCatching {
        renderImageEmbossWithField(src, emboss, capDim)
    }.getOrElse { src }
    if (outBmp !== src && !outBmp.isRecycled) {
        blurCache.put(activeKey, outBmp)
    }
    if (!isExporting && capDim < settledCap) {
        com.tzerone.tzphotoedit.engine.render.RenderPools.usedAsyncFallback.set(true)
        if (!interactive) {
            scheduleAsyncImageEmboss(src, emboss, settledKey, settledCap)
        }
    }
    return outBmp
}

internal fun BlurEngine.scheduleAsyncImageEmbossImpl(src: Bitmap, emboss: EmbossConfig, settledKey: String, capDim: Int) {
    if (src.isRecycled) return
    val slotKey = "emb_slot|${src.generationId}"
    RenderCacheManager.submitLatestTask(slotKey, RenderCacheManager.renderExecutor, invalidateOnDone = true) {
        if (src.isRecycled) return@submitLatestTask
        if (blurCache.get(settledKey)?.takeIf { !it.isRecycled } != null) return@submitLatestTask
        val hi = renderImageEmbossWithField(src, emboss, capDim)
        if (hi !== src && !hi.isRecycled) {
            blurCache.put(settledKey, hi)
        }
    }
}

internal fun BlurEngine.renderImageEmbossWithFieldImpl(src: Bitmap, emboss: EmbossConfig, maxWorkDim: Int): Bitmap {
    val origW = src.width.coerceAtLeast(1)
    val origH = src.height.coerceAtLeast(1)
    val scale = min(1f, maxWorkDim.toFloat() / max(origW, origH).toFloat())
    val w = max(3, (origW * scale).roundToInt())
    val h = max(3, (origH * scale).roundToInt())

    val isExporting = (com.tzerone.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    val hwMaxTex = GpuOffscreenProcessor.maxTextureSize()
    var gpuEmbossPx: IntArray? = null
    if (!RenderCacheManager.isInteractiveDrag && emboss.intensity > 0 && max(w, h) <= min(4096, hwMaxTex)) {
        val gpuWork = createMutableArgbCopy(src, w, h)
        if (gpuWork != null) {
            val gpuFilter = GPUImageEmbossFilter(((emboss.intensity.coerceIn(0, 100) / 100f) * 1.45f).coerceIn(0.05f, 3.0f)).apply {
                setLightAngle(emboss.lightAngle.toFloat())
                setAmbient((0.35f + (emboss.ambient.coerceIn(0, 100) / 100f) * 0.65f))
                setHardness((emboss.hardness.coerceIn(0, 100) / 100f))
                setBevelSmoothness((0.9f + (emboss.bevel.coerceIn(1, 100) / 100f) * 1.6f))
            }
            val gpuOut = runGpuImageFilter(gpuWork, gpuFilter)
            if (gpuWork !== src && !gpuWork.isRecycled) gpuWork.recycle()
            if (gpuOut != null && !gpuOut.isRecycled) {
                gpuEmbossPx = IntArray(w * h).also { gpuOut.getPixels(it, 0, w, 0, 0, w, h) }
                gpuOut.recycle()
            }
        }
    }

    val field = getOrBuildImageBevelField(src, emboss.bevel, w, h)
    val px = field.origRgb ?: return src
    if (px.isEmpty()) return src

    val rad = emboss.lightAngle * (PI.toFloat() / 180f)
    val lx = cos(rad)
    val ly = sin(rad)
    val lz = 0.54f
    val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
    val nlx = lx / lLen
    val nly = ly / lLen
    val nlz = lz / lLen

    val hx = nlx
    val hy = nly
    val hz = nlz + 1f
    val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(0.001f)
    val nhx = hx / hLen
    val nhy = hy / hLen
    val nhz = hz / hLen

    val strength = (emboss.intensity.coerceIn(0, 100) / 100f)
    val ambientBase = 0.38f + (emboss.ambient.coerceIn(0, 100) / 100f) * 0.52f
    val specPower = 6f + (emboss.hardness.coerceIn(0, 100) / 100f) * 32f
    val specGain = if (emboss.simulateLighting) 0.44f * strength else 0.22f * strength

    val out = IntArray(w * h)
    val nxArr = field.nx
    val nyArr = field.ny
    val nnzArr = field.nnz
    val slopeArr = field.slopeMag
    val cavityArr = field.cavityAo

    for (y in 0 until h) {
        val rowOff = y * w
        val normY = (y.toFloat() / max(1, h - 1)) - 0.5f
        for (x in 0 until w) {
            val i = rowOff + x
            val c = px[i]
            val a = (c ushr 24) and 0xFF
            if (a == 0) {
                out[i] = 0
                continue
            }
            val nx = nxArr[i]
            val ny = nyArr[i]
            val nnz = nnzArr[i]

            val diffuse = ((nx * nlx + ny * nly + nnz * nlz) + 0.25f) / 1.25f
            val nDotH = (nx * nhx + ny * nhy + nnz * nhz).coerceIn(0f, 1f)
            val slopeWeight = min(1f, slopeArr[i] * 2.8f)
            val spec = nDotH.pow(specPower) * specGain * slopeWeight

            val simDirLight = if (emboss.simulateLighting) {
                val normX = (x.toFloat() / max(1, w - 1)) - 0.5f
                1f + ((normX * nlx + normY * nly) * 0.24f * strength)
            } else 1f

            val ao = cavityArr[i]
            val lightMult = ((ambientBase * ao + (diffuse - 0.48f) * strength * 1.20f) * simDirLight).coerceIn(0.18f, 1.85f)

            val linR = LinearColorSpaceMath.srgbByteToLinear((c ushr 16) and 0xFF) * lightMult + spec * 0.65f
            val linG = LinearColorSpaceMath.srgbByteToLinear((c ushr 8) and 0xFF) * lightMult + spec * 0.65f
            val linB = LinearColorSpaceMath.srgbByteToLinear(c and 0xFF) * lightMult + spec * 0.65f
            val clipped = LinearColorSpaceMath.softClipLinearRgb(linR, linG, linB)

            var nr = LinearColorSpaceMath.linearToSrgbByteDithered(clipped[0], x, y, 0.42f)
            var ng = LinearColorSpaceMath.linearToSrgbByteDithered(clipped[1], x, y, 0.42f)
            var nb = LinearColorSpaceMath.linearToSrgbByteDithered(clipped[2], x, y, 0.42f)

            if (gpuEmbossPx != null) {
                val gc = gpuEmbossPx[i]
                val gWeight = if (isExporting) 0.42f else 0.36f
                val invG = 1f - gWeight
                nr = (nr * invG + ((gc ushr 16) and 0xFF) * gWeight).roundToInt().coerceIn(0, 255)
                ng = (ng * invG + ((gc ushr 8) and 0xFF) * gWeight).roundToInt().coerceIn(0, 255)
                nb = (nb * invG + (gc and 0xFF) * gWeight).roundToInt().coerceIn(0, 255)
            }
            out[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
    }
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    bmp.setPixels(out, 0, w, 0, 0, w, h)
    return bmp
}

/**
 * Generates a crisp interior 3D bevel highlight/shadow relief overlay bitmap from an alpha silhouette
 * (TextLayer or ShapeLayer). Uses Scharr normals, curvature cavity AO, GPU alpha bevel acceleration,
 * and TPDF micro-dither for zero banding on smooth shapes & glyphs.
 */
internal fun BlurEngine.applyAlphaBevelReliefCachedImpl(
        alphaMask: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String
    ): Bitmap {
    val w = alphaMask.width.coerceAtLeast(3)
    val h = alphaMask.height.coerceAtLeast(3)
    val key = buildEmbossKey("alpha_bev", cacheKeyPrefix, alphaMask, emboss, w)
    blurCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }

    val isExporting = (com.tzerone.tzphotoedit.engine.render.RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    if (!isExporting && RenderCacheManager.isInteractiveDrag && max(w, h) > 640) {
        val fastKey = "$key|fast600"
        val cachedFast = blurCache.get(fastKey)?.takeIf { !it.isRecycled }
        if (cachedFast != null) return cachedFast
        return try {
            val ratio = min(1f, 600f / max(w, h).toFloat())
            val fw = max(4, (w * ratio).roundToInt())
            val fh = max(4, (h * ratio).roundToInt())
            val smallMask = Bitmap.createScaledBitmap(alphaMask, fw, fh, true)
            val smallRelief = computeAlphaBevelReliefBitmap(smallMask, emboss, "$cacheKeyPrefix|fast")
            if (smallMask !== alphaMask && !smallMask.isRecycled) smallMask.recycle()
            val upscaled = if (smallRelief.width != w || smallRelief.height != h) {
                Bitmap.createScaledBitmap(smallRelief, w, h, true).also {
                    if (it !== smallRelief && !smallRelief.isRecycled) smallRelief.recycle()
                }
            } else {
                smallRelief
            }
            blurCache.put(fastKey, upscaled)
            upscaled
        } catch (_: OutOfMemoryError) {
            clearCache()
            alphaMask
        }
    }

    return try {
        val reliefBmp = computeAlphaBevelReliefBitmap(alphaMask, emboss, cacheKeyPrefix)
        blurCache.put(key, reliefBmp)
        reliefBmp
    } catch (_: OutOfMemoryError) {
        clearCache()
        alphaMask
    }
}

internal fun BlurEngine.computeAlphaBevelReliefBitmapImpl(
        alphaMask: Bitmap,
        emboss: EmbossConfig,
        cacheKeyPrefix: String
    ): Bitmap {
    val w = alphaMask.width.coerceAtLeast(3)
    val h = alphaMask.height.coerceAtLeast(3)

    // Optional GPU contour micro-relief pass when mask is ARGB & within HW texture limits
    val hwMaxTex = GpuOffscreenProcessor.maxTextureSize()
    var gpuReliefPx: IntArray? = null
    if (!RenderCacheManager.isInteractiveDrag && max(w, h) in 8..min(3072, hwMaxTex)) {
        val argbWork = createMutableArgbCopy(alphaMask, w, h)
        if (argbWork != null) {
            val filter = GPUImageAlphaBevelEmbossFilter().apply {
                configure(
                    ((emboss.intensity.coerceIn(0, 100) / 100f) * 1.4f).coerceIn(0.1f, 2.8f),
                    emboss.lightAngle.toFloat(),
                    (emboss.ambient.coerceIn(0, 100) / 100f),
                    if (emboss.simulateLighting) 0.65f else 0.35f,
                    (emboss.hardness.coerceIn(0, 100) / 100f),
                    (1.0f + (emboss.bevel.coerceIn(1, 100) / 100f) * 2.2f)
                )
            }
            val gpuOut = runGpuImageFilter(argbWork, filter)
            if (argbWork !== alphaMask && !argbWork.isRecycled) argbWork.recycle()
            if (gpuOut != null && !gpuOut.isRecycled) {
                gpuReliefPx = IntArray(w * h).also { gpuOut.getPixels(it, 0, w, 0, 0, w, h) }
                gpuOut.recycle()
            }
        }
    }

    val field = getOrBuildAlphaBevelField(alphaMask, emboss.bevel, w, h)
    val rad = emboss.lightAngle * (PI.toFloat() / 180f)
    val lx = cos(rad)
    val ly = sin(rad)
    val lz = 0.56f
    val lLen = sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
    val nlx = lx / lLen
    val nly = ly / lLen
    val nlz = lz / lLen

    val hx = nlx
    val hy = nly
    val hz = nlz + 1f
    val hLen = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(0.001f)
    val nhx = hx / hLen
    val nhy = hy / hLen
    val nhz = hz / hLen

    val strength = (emboss.intensity.coerceIn(0, 100) / 100f)
    val ambFill = (emboss.ambient.coerceIn(0, 100) / 100f)
    val shadowSuppress = 1f - ambFill * 0.60f
    val specPower = 6f + (emboss.hardness.coerceIn(0, 100) / 100f) * 30f
    val specGain = (0.36f + (emboss.hardness.coerceIn(0, 100) / 100f) * 0.58f) * strength
    val baseAmbientDiff = nlz

    val out = IntArray(w * h)
    val alpha01 = field.alpha01
    val nxArr = field.nx
    val nyArr = field.ny
    val nnzArr = field.nnz
    val slopeArr = field.slopeMag
    val cavityArr = field.cavityAo

    for (y in 0 until h) {
        val rowOff = y * w
        val normY = (y.toFloat() / max(1, h - 1)) - 0.5f
        for (x in 0 until w) {
            val i = rowOff + x
            val a = alpha01[i]
            if (a <= 0.005f) {
                out[i] = 0
                continue
            }
            val nx = nxArr[i]
            val ny = nyArr[i]
            val nnz = nnzArr[i]
            val slopeMag = slopeArr[i]
            val aoCrease = (1f - cavityArr[i]) * 0.45f

            val diffuseDelta = ((nx * nlx + ny * nly + nnz * nlz) - baseAmbientDiff) * strength * 1.48f
            val nDotH = (nx * nhx + ny * nhy + nnz * nhz).coerceIn(0f, 1f)
            val spec = if (slopeMag > 0.02f) nDotH.pow(specPower) * specGain * min(1f, slopeMag * 3.8f) else 0f

            val dirSweep = if (emboss.simulateLighting) {
                val normX = (x.toFloat() / max(1, w - 1)) - 0.5f
                (normX * nlx + normY * nly) * 0.32f * strength
            } else 0f

            var net = diffuseDelta + spec + dirSweep - aoCrease * strength
            if (gpuReliefPx != null) {
                val gp = gpuReliefPx[i]
                val ga = ((gp ushr 24) and 0xFF) / 255f
                val gr = (gp ushr 16) and 0xFF
                val gpuSigned = if (gr >= 128) ga else -ga
                net = net * 0.78f + gpuSigned * 0.22f
            }

            // TPDF blue-noise micro-dither prevents gradient rings along wide bevels
            val dither = LinearColorSpaceMath.tpdfDither(x, y) * 0.65f
            val smoothEdge = (a * 1.15f).coerceIn(0f, 1f)
            if (net > 0.002f) {
                val alphaOut = (net * 238f * smoothEdge + dither).roundToInt().coerceIn(0, 240)
                out[i] = (alphaOut shl 24) or 0x00FFFFFF
            } else if (net < -0.002f) {
                val alphaOut = (-net * shadowSuppress * 232f * smoothEdge + dither).roundToInt().coerceIn(0, 228)
                out[i] = (alphaOut shl 24)
            } else {
                out[i] = 0
            }
        }
    }

    val reliefBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    reliefBmp.setPixels(out, 0, w, 0, 0, w, h)
    return reliefBmp
}

internal fun BlurEngine.buildEmbossKeyImpl(tag: String, prefix: String, src: Bitmap, emboss: EmbossConfig, capDim: Int): String = buildString(96) {
    append(tag).append('|').append(prefix).append('|')
    append(src.generationId).append('|')
    append(src.width).append('x').append(src.height).append('|')
    append(emboss.lightAngle).append('|')
    append(emboss.intensity).append('|')
    append(emboss.ambient).append('|')
    append(emboss.hardness).append('|')
    append(emboss.bevel).append('|')
    append(if (emboss.simulateLighting) 1 else 0).append('|')
    append(capDim)
}

