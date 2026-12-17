package com.tzerone.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.ProjectState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Modular renderer for canvas backgrounds, adaptive/async background blur, stripes, noise, vignette, and artboard clipping.
 */
internal object BackgroundRenderer {

    fun hasBgCornerRadius(bg: BackgroundState, w: Float, h: Float): Boolean {
        if (bg.circular) return false
        val maxR = min(w, h) / 2f
        if (maxR <= 0f) return false
        for (i in 0..3) {
            if (bg.cornerEnabled.getOrElse(i) { true } && bg.cornerRadii.getOrElse(i) { 0f }.coerceIn(0f, maxR) > 0.5f) {
                return true
            }
        }
        return false
    }

    fun buildArtboardClipPath(
        bg: BackgroundState,
        w: Float,
        h: Float,
        outPath: Path,
        outRect: RectF,
        radii8: FloatArray
    ): Boolean {
        outPath.reset()
        outRect.set(0f, 0f, w, h)
        if (bg.circular) {
            outPath.addOval(outRect, Path.Direction.CW)
            return true
        }
        val maxR = min(w, h) / 2f
        val r0 = if (bg.cornerEnabled.getOrElse(0) { true }) bg.cornerRadii.getOrElse(0) { 0f }.coerceIn(0f, maxR) else 0f
        val r1 = if (bg.cornerEnabled.getOrElse(1) { true }) bg.cornerRadii.getOrElse(1) { 0f }.coerceIn(0f, maxR) else 0f
        val r2 = if (bg.cornerEnabled.getOrElse(2) { true }) bg.cornerRadii.getOrElse(2) { 0f }.coerceIn(0f, maxR) else 0f
        val r3 = if (bg.cornerEnabled.getOrElse(3) { true }) bg.cornerRadii.getOrElse(3) { 0f }.coerceIn(0f, maxR) else 0f
        if (r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f) {
            radii8[0] = r0; radii8[1] = r0
            radii8[2] = r1; radii8[3] = r1
            radii8[4] = r2; radii8[5] = r2
            radii8[6] = r3; radii8[7] = r3
            outPath.addRoundRect(outRect, radii8, Path.Direction.CW)
            return true
        }
        return false
    }

    fun clipArtboardShape(canvas: Canvas, bg: BackgroundState, w: Float, h: Float, sc: RenderScratch) {
        canvas.clipRect(0f, 0f, w, h)
        if (buildArtboardClipPath(bg, w, h, sc.auxPath, sc.auxRectF, sc.radii8)) {
            canvas.clipPath(sc.auxPath)
        }
    }

    fun drawRawBackgroundContent(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        w: Float,
        h: Float,
        sc: RenderScratch
    ) {
        val bg = project.background
        val paint = sc.bitmapPaint
        paint.reset()
        paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        paint.colorFilter = null

        when (bg.type) {
            BackgroundType.COLOR -> {
                paint.color = bg.color
                canvas.drawRect(0f, 0f, w, h, paint)
            }
            BackgroundType.GRADIENT -> {
                paint.shader = ShapePathBuilder.createShader(bg.gradient, 0f, 0f, w, h)
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = null
            }
            BackgroundType.IMAGE -> {
                val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
                val bmp = bg.imageUri?.let { uri ->
                    if (exportDim > 0) {
                        RenderPools.loadCachedHighResBitmap(context, uri, exportDim.coerceIn(2048, 8192))
                    } else {
                        RenderPools.loadCachedHighResBitmap(context, uri, 4608)
                            ?: RenderPools.loadBitmap(context, uri)
                    }
                }
                if (bmp != null) {
                    canvas.save()
                    canvas.translate(w / 2f, h / 2f)
                    if (bg.imageRotation != 0) canvas.rotate(bg.imageRotation.toFloat())
                    canvas.scale(if (bg.flipH) -1f else 1f, if (bg.flipV) -1f else 1f)
                    val isSwapped = bg.imageRotation % 180 != 0
                    val targetW = if (isSwapped) h else w
                    val targetH = if (isSwapped) w else h
                    val scale = max(targetW / bmp.width, targetH / bmp.height)
                    val drawW = bmp.width * scale
                    val drawH = bmp.height * scale
                    sc.rectF.set(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f)
                    canvas.drawBitmap(bmp, null, sc.rectF, paint)
                    canvas.restore()
                } else {
                    paint.color = bg.color
                    canvas.drawRect(0f, 0f, w, h, paint)
                }
            }
            BackgroundType.TRANSPARENT -> Unit
        }
        paint.colorFilter = null
    }

    fun renderBackground(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        w: Float,
        h: Float
    ) {
        val bg = project.background
        if (bg.type == BackgroundType.TRANSPARENT) return

        val sc = RenderPools.scratch()
        val saveCount = if (buildArtboardClipPath(bg, w, h, sc.path, sc.auxRectF, sc.radii8)) {
            val c = canvas.save()
            canvas.clipPath(sc.path)
            c
        } else -1

        if (bg.blur.enabled && bg.blur.radius > 0) {
            val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
            val isExporting = exportDim > 0
            val interactive = !isExporting && RenderCacheManager.isInteractiveDrag
            val exportBlurLimit = when (bg.blur.mode) {
                com.tzerone.tzphotoedit.model.BlurMode.LENS -> 4096
                com.tzerone.tzphotoedit.model.BlurMode.RADIAL,
                com.tzerone.tzphotoedit.model.BlurMode.ZOOM -> 6144
                else -> 8192
            }
            val screenZoom = RenderPools.effectiveRenderZoom()
            val reqBlurDim = if (isExporting) {
                exportDim.coerceIn(1200, exportBlurLimit)
            } else {
                (max(w, h) * screenZoom).roundToInt().coerceIn(1600, 3200)
            }
            val settledDim = if (isExporting) reqBlurDim else BlurEngine.adaptiveMaxWorkDim(bg.blur.mode, reqBlurDim, interactive = false)
            val activeDim = if (isExporting) reqBlurDim else BlurEngine.adaptiveMaxWorkDim(bg.blur.mode, reqBlurDim, interactive = interactive)

            val baseKey = buildString(96) {
                append(bg.type.name).append('|').append(bg.color).append('|')
                if (bg.type == BackgroundType.GRADIENT) {
                    append(bg.gradient.hashCode()).append('|')
                }
                append(bg.imageUri ?: "").append('|')
                append(bg.imageRotation).append('|').append(if (bg.flipH) 1 else 0).append(if (bg.flipV) 1 else 0).append('|')
                append(bg.blur.mode.name).append(':').append(bg.blur.radius).append(':').append(bg.blur.intensity)
                append(':').append((bg.blur.centerX * 100).roundToInt()).append(',').append((bg.blur.centerY * 100).roundToInt())
            }

            val settledKey = "$settledDim|$baseKey"
            val cachedSettled = RenderPools.bgBlurCache.get(settledKey)?.takeIf { !it.isRecycled }
            val blurred = if (cachedSettled != null) {
                cachedSettled
            } else {
                val activeKey = "$activeDim|$baseKey"
                RenderPools.bgBlurCache.get(activeKey)?.takeIf { !it.isRecycled }?.also {
                    if (!interactive && activeDim < settledDim) {
                        scheduleAsyncBgBlur(context, project, w, h, settledKey, settledDim)
                    }
                } ?: run {
                    val scale = min(1f, activeDim.toFloat() / max(w, h).coerceAtLeast(1f))
                    val bw = max(4, (w * scale).roundToInt())
                    val bh = max(4, (h * scale).roundToInt())
                    val raw = runCatching { Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888) }.getOrNull()
                    val out = if (raw != null) {
                        drawRawBackgroundContent(context, Canvas(raw), project, bw.toFloat(), bh.toFloat(), sc)
                        val b = BlurEngine.applyBlur(raw, bg.blur, maxWorkDim = activeDim)
                        if (b !== raw && !raw.isRecycled) raw.recycle()
                        b
                    } else null
                    if (out != null && !out.isRecycled) {
                        RenderPools.bgBlurCache.put(activeKey, out)
                    }
                    if (!interactive && activeDim < settledDim) {
                        scheduleAsyncBgBlur(context, project, w, h, settledKey, settledDim)
                    }
                    out
                }
            }

            if (blurred != null && !blurred.isRecycled) {
                val paint = sc.bitmapPaint
                paint.reset()
                paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
                sc.rectF.set(0f, 0f, w, h)
                canvas.drawBitmap(blurred, null, sc.rectF, paint)
            } else {
                drawRawBackgroundContent(context, canvas, project, w, h, sc)
            }
        } else {
            drawRawBackgroundContent(context, canvas, project, w, h, sc)
        }

        if (saveCount >= 0) canvas.restoreToCount(saveCount)
    }

    private fun scheduleAsyncBgBlur(
        context: Context,
        project: ProjectState,
        w: Float,
        h: Float,
        settledKey: String,
        settledDim: Int
    ) {
        val bg = project.background
        RenderCacheManager.submitAsyncTask("bg_blur|$settledKey") {
            if (RenderPools.bgBlurCache.get(settledKey)?.takeIf { !it.isRecycled } != null) return@submitAsyncTask
            val scale = min(1f, settledDim.toFloat() / max(w, h).coerceAtLeast(1f))
            val bw = max(4, (w * scale).roundToInt())
            val bh = max(4, (h * scale).roundToInt())
            val raw = runCatching { Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888) }.getOrNull()
                ?: return@submitAsyncTask
            val localSc = RenderPools.scratch()
            drawRawBackgroundContent(context, Canvas(raw), project, bw.toFloat(), bh.toFloat(), localSc)
            val out = BlurEngine.applyBlur(raw, bg.blur, maxWorkDim = settledDim)
            if (out !== raw && !raw.isRecycled) raw.recycle()
            if (!out.isRecycled) {
                RenderPools.bgBlurCache.put(settledKey, out)
            }
        }
    }

    fun renderStripes(context: Context, canvas: Canvas, w: Float, h: Float, fx: EffectsState) {
        val sc = RenderPools.scratch()
        val assetStripe = RenderPools.loadBitmap(context, "asset://effects/stripe.png")
        if (assetStripe != null) {
            val scale = (h / (fx.stripesRepeat.coerceIn(2, 40) * assetStripe.height.coerceAtLeast(1) * 0.4f)).coerceIn(0.25f, 6f)
            sc.matrixShader.setScale(scale, scale)
            val prevStripeShader = sc.cachedStripeShader
            val shader = if (sc.cachedStripeBmp === assetStripe && prevStripeShader != null) {
                prevStripeShader
            } else {
                BitmapShader(assetStripe, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
                    sc.cachedStripeBmp = assetStripe
                    sc.cachedStripeShader = it
                }
            }
            shader.setLocalMatrix(sc.matrixShader)
            val p = sc.bitmapPaint
            p.reset()
            p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            p.shader = shader
            p.alpha = fx.stripesAlpha.coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, h, p)
            p.shader = null
            return
        }
        val count = fx.stripesRepeat.coerceIn(2, 40)
        val stripeH = h / (count * 2f)
        val paint = sc.paint
        paint.reset()
        paint.flags = Paint.ANTI_ALIAS_FLAG
        paint.color = Color.argb(fx.stripesAlpha.coerceIn(0, 255), 255, 255, 255)
        var y = 0f
        while (y < h) {
            canvas.drawRect(0f, y, w, y + stripeH, paint)
            y += stripeH * 2f
        }
    }

    fun renderNoise(context: Context, canvas: Canvas, w: Float, h: Float, fx: EffectsState) {
        val sc = RenderPools.scratch()
        val assetNoise = RenderPools.loadBitmap(context, "asset://effects/noise.png")
        if (assetNoise != null) {
            val scale = (fx.noiseScale.coerceIn(2, 24) / 7f).coerceIn(0.4f, 4f)
            sc.matrixShader.setScale(scale, scale)
            val prevNoiseShader = sc.cachedNoiseShader
            val shader = if (sc.cachedNoiseBmp === assetNoise && prevNoiseShader != null) {
                prevNoiseShader
            } else {
                BitmapShader(assetNoise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
                    sc.cachedNoiseBmp = assetNoise
                    sc.cachedNoiseShader = it
                }
            }
            shader.setLocalMatrix(sc.matrixShader)
            val p = sc.bitmapPaint
            p.reset()
            p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            p.shader = shader
            p.alpha = fx.noiseAlpha.coerceIn(0, 255)
            canvas.drawRect(0f, 0f, w, h, p)
            p.shader = null
            return
        }
        val scale = (fx.noiseScale.coerceIn(2, 24) / 7f).coerceIn(0.4f, 4f)
        val shader = sc.fallbackNoiseShader ?: run {
            val tileSize = 128
            val px = IntArray(tileSize * tileSize)
            val rng = Random(42)
            for (i in px.indices) {
                if (rng.nextFloat() > 0.45f) {
                    val lum = if (rng.nextBoolean()) 255 else 0
                    px[i] = Color.argb(140, lum, lum, lum)
                } else {
                    px[i] = 0
                }
            }
            val tileBmp = Bitmap.createBitmap(tileSize, tileSize, Bitmap.Config.ARGB_8888)
            tileBmp.setPixels(px, 0, tileSize, 0, 0, tileSize, tileSize)
            BitmapShader(tileBmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).also {
                sc.fallbackNoiseShader = it
            }
        }
        sc.matrixShader.setScale(scale, scale)
        shader.setLocalMatrix(sc.matrixShader)
        val p = sc.bitmapPaint
        p.reset()
        p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
        p.shader = shader
        p.alpha = fx.noiseAlpha.coerceIn(0, 255)
        canvas.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }

    fun renderVignette(canvas: Canvas, w: Float, h: Float, fx: EffectsState) {
        val sc = RenderPools.scratch()
        val alpha = fx.vignetteAlpha.coerceIn(0, 255)
        val key = "${w.toInt()}x${h.toInt()}_${fx.vignetteColor}_$alpha"
        val prevVigShader = sc.cachedVignetteShader
        val shader = if (sc.cachedVignetteKey == key && prevVigShader != null) {
            prevVigShader
        } else {
            val cx = w / 2f
            val cy = h / 2f
            val radius = max(w, h) * 0.72f
            val edgeColor = Color.argb(
                alpha,
                Color.red(fx.vignetteColor),
                Color.green(fx.vignetteColor),
                Color.blue(fx.vignetteColor)
            )
            RadialGradient(
                cx, cy, radius.coerceAtLeast(1f),
                intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, edgeColor),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            ).also {
                sc.cachedVignetteKey = key
                sc.cachedVignetteShader = it
            }
        }
        val p = sc.paint
        p.reset()
        p.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        p.shader = shader
        canvas.drawRect(0f, 0f, w, h, p)
        p.shader = null
    }
}
