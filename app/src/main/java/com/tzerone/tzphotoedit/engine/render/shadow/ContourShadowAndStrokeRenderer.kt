package com.tzerone.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.ContourMaskMath
import com.tzerone.tzphotoedit.engine.FloorShadowMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ThreeDProjectionMath
import com.tzerone.tzphotoedit.model.ColorGradingConfig
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowConfig
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.engine.render.relight.RelightEngine
import com.tzerone.tzphotoedit.model.RelightConfig
import com.tzerone.tzphotoedit.model.RimLightConfig
import com.tzerone.tzphotoedit.model.ShadowConfig
import com.tzerone.tzphotoedit.model.ShiningConfig
import com.tzerone.tzphotoedit.model.ShiningStyle
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ShadowAndEmbossRenderer.drawPathInnerShadowImpl(
        canvas: Canvas,
        path: Path,
        shadow: ShadowConfig,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
    val bounds = sc.auxRectF
    path.computeBounds(bounds, true)
    if (bounds.isEmpty) return

    val opFactor = (shadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
    val opAlpha = (255f * opFactor).roundToInt().coerceIn(0, 255)
    if (opAlpha <= 0) return

    val pad = 4f
    val layerLeft = bounds.left - pad
    val layerTop = bounds.top - pad
    val layerRight = bounds.right + pad
    val layerBottom = bounds.bottom + pad
    val blurRadius = if (shadow.blur > 0.35f) shadow.blur.coerceIn(0.8f, 120f) else 0f
    val spreadNorm = shadow.spread.coerceIn(0, 100) / 50f

    // Smooth glitch-free vector Inner Shadow via DST_OUT cutout compositing (never Path.Op.DIFFERENCE)
    val saved = canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, null)
    canvas.clipPath(path)

    val isp = sc.paint
    if (spreadNorm > 0.001f || shadow.isGradient) {
        // Optional choke contrast filter when spread > 0
        val chokePaint = if (spreadNorm > 0.001f) {
            val scale = 1f + spreadNorm * 2.4f
            val cm = ColorMatrix(
                floatArrayOf(
                    1f, 0f, 0f, 0f, 0f,
                    0f, 1f, 0f, 0f, 0f,
                    0f, 0f, 1f, 0f, 0f,
                    0f, 0f, 0f, scale, 0f
                )
            )
            sc.auxPaint.apply {
                reset()
                colorFilter = ColorMatrixColorFilter(cm)
            }
        } else null

        val maskSave = if (chokePaint != null) {
            canvas.saveLayer(layerLeft, layerTop, layerRight, layerBottom, chokePaint)
        } else -1

        isp.reset()
        isp.flags = Paint.ANTI_ALIAS_FLAG
        isp.style = Paint.Style.FILL
        if (shadow.isGradient) {
            isp.color = Color.argb(opAlpha, 255, 255, 255)
        } else {
            isp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
        }
        canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, isp)

        isp.reset()
        isp.flags = Paint.ANTI_ALIAS_FLAG
        isp.style = Paint.Style.FILL
        isp.color = Color.BLACK
        isp.xfermode = sc.dstOutXfermode
        if (blurRadius > 0f) {
            isp.maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.save()
        canvas.translate(shadow.offsetX, shadow.offsetY)
        canvas.drawPath(path, isp)
        canvas.restore()
        isp.xfermode = null
        isp.maskFilter = null

        if (maskSave >= 0) {
            canvas.restoreToCount(maskSave)
            chokePaint?.colorFilter = null
        }

        if (shadow.isGradient) {
            val gp = sc.auxPaint
            gp.reset()
            gp.flags = Paint.ANTI_ALIAS_FLAG
            gp.style = Paint.Style.FILL
            gp.shader = ShapePathBuilder.createShader(
                shadow.gradient,
                bounds.left,
                bounds.top,
                bounds.width(),
                bounds.height()
            )
            gp.alpha = opAlpha
            gp.xfermode = sc.srcInXfermode
            canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, gp)
            gp.shader = null
            gp.xfermode = null
        }
    } else {
        isp.reset()
        isp.flags = Paint.ANTI_ALIAS_FLAG
        isp.style = Paint.Style.FILL
        isp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
        canvas.drawRect(layerLeft, layerTop, layerRight, layerBottom, isp)

        isp.reset()
        isp.flags = Paint.ANTI_ALIAS_FLAG
        isp.style = Paint.Style.FILL
        isp.color = Color.BLACK
        isp.xfermode = sc.dstOutXfermode
        if (blurRadius > 0f) {
            isp.maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.save()
        canvas.translate(shadow.offsetX, shadow.offsetY)
        canvas.drawPath(path, isp)
        canvas.restore()
        isp.xfermode = null
        isp.maskFilter = null
    }

    canvas.restoreToCount(saved)
}

internal fun ShadowAndEmbossRenderer.drawMaskedInnerShadowBitmapImpl(
        canvas: Canvas,
        ishAlphaBmp: Bitmap,
        shadow: ShadowConfig,
        alphaFactor: Float,
        drawLeft: Float,
        drawTop: Float,
        drawRight: Float,
        drawBottom: Float,
        sc: RenderScratch
    ) {
    sc.rectF.set(drawLeft, drawTop, drawRight, drawBottom)
    if (shadow.isGradient) {
        val saved = canvas.saveLayer(sc.rectF, null)
        val isp = sc.bitmapPaint
        isp.reset()
        isp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        val opAlpha = ((shadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor * 255f).roundToInt().coerceIn(0, 255)
        isp.color = Color.argb(opAlpha, 255, 255, 255)
        canvas.drawBitmap(ishAlphaBmp, null, sc.rectF, isp)

        val gp = sc.paint
        gp.reset()
        gp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        gp.style = Paint.Style.FILL
        gp.shader = ShapePathBuilder.createShader(
            shadow.gradient,
            sc.rectF.left,
            sc.rectF.top,
            sc.rectF.width(),
            sc.rectF.height()
        )
        gp.xfermode = sc.srcInXfermode
        canvas.drawRect(sc.rectF, gp)
        gp.shader = null
        gp.xfermode = null
        canvas.restoreToCount(saved)
    } else {
        val isp = sc.bitmapPaint
        isp.reset()
        isp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        isp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
        canvas.drawBitmap(ishAlphaBmp, null, sc.rectF, isp)
    }
}

internal fun ShadowAndEmbossRenderer.drawMaskedDropShadowBitmapImpl(
        canvas: Canvas,
        shadowAlphaBmp: Bitmap,
        shadow: ShadowConfig,
        alphaFactor: Float,
        drawLeft: Float,
        drawTop: Float,
        drawRight: Float,
        drawBottom: Float,
        sc: RenderScratch
    ) {
    sc.auxRectF.set(drawLeft, drawTop, drawRight, drawBottom)
    val mainAlpha = (255 * alphaFactor).roundToInt().coerceIn(0, 255)
    if (shadow.isGradient) {
        val shLayer = canvas.saveLayer(sc.auxRectF, null)
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = Color.argb(((shadow.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255), 255, 255, 255)
        canvas.drawBitmap(shadowAlphaBmp, null, sc.auxRectF, sp)
        val gp = sc.paint
        gp.reset()
        gp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        gp.style = Paint.Style.FILL
        gp.shader = ShapePathBuilder.createShader(
            shadow.gradient,
            sc.auxRectF.left,
            sc.auxRectF.top,
            sc.auxRectF.width(),
            sc.auxRectF.height()
        )
        gp.xfermode = sc.srcInXfermode
        canvas.drawRect(sc.auxRectF, gp)
        gp.shader = null
        gp.xfermode = null
        canvas.restoreToCount(shLayer)
    } else {
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = RenderPools.shadowPaintColor(shadow, alphaFactor)
        canvas.drawBitmap(shadowAlphaBmp, null, sc.auxRectF, sp)
    }
}

internal fun ShadowAndEmbossRenderer.getOrBuildContourShadowImpl(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        blurScaled: Float,
        spreadPct: Int = 0
): Pair<Bitmap, Int> {
    val fullKey = "$key|sp$spreadPct"
    RenderPools.contourMaskCache.get(fullKey)?.takeIf { !it.isRecycled }?.let { cached ->
        val inferredPad = ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
        return cached to inferredPad
    }
    val isExporting = (RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    if (spreadPct > 0) {
        val silMax = max(silAlphaBmp.width, silAlphaBmp.height)
        if (isExporting || silMax <= 460) {
            val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
            val res = ContourMaskMath.computeContourDropShadowAlpha(
                origAlpha = origAlpha,
                sw = silAlphaBmp.width,
                sh = silAlphaBmp.height,
                blur = blurScaled,
                spreadPct = spreadPct
            )
            val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
            RenderPools.contourMaskCache.put(fullKey, outAlpha)
            return outAlpha to res.pad
        } else {
            RenderPools.usedAsyncFallback.set(true)
            val taskKey = "cspread|$fullKey"
            if (!RenderCacheManager.isTaskInFlight(taskKey)) {
                val silCopy = runCatching {
                    silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                }.getOrNull()
                if (silCopy != null) {
                    RenderCacheManager.submitAsyncTask(taskKey) {
                        try {
                            if (RenderPools.contourMaskCache.get(fullKey)?.isRecycled == false) return@submitAsyncTask
                            val origAlpha = extractSilhouetteAlphaArray(silCopy)
                            val res = ContourMaskMath.computeContourDropShadowAlpha(
                                origAlpha = origAlpha,
                                sw = silCopy.width,
                                sh = silCopy.height,
                                blur = blurScaled,
                                spreadPct = spreadPct
                            )
                            val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                            RenderPools.contourMaskCache.put(fullKey, outAlpha)
                        } finally {
                            if (!silCopy.isRecycled) silCopy.recycle()
                        }
                    }
                }
            }
            if (RenderCacheManager.isInteractiveDrag) {
                val fastKey = "$fullKey|fast420"
                RenderPools.contourMaskCache.get(fastKey)?.takeIf { !it.isRecycled }?.let { cached ->
                    val inferredPad = ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
                    return cached to inferredPad
                }
                val ratio = min(1f, 420f / silMax.toFloat())
                val fw = max(4, (silAlphaBmp.width * ratio).roundToInt())
                val fh = max(4, (silAlphaBmp.height * ratio).roundToInt())
                val smallBmp = Bitmap.createScaledBitmap(silAlphaBmp, fw, fh, true)
                val origAlpha = extractSilhouetteAlphaArray(smallBmp)
                if (smallBmp !== silAlphaBmp && !smallBmp.isRecycled) smallBmp.recycle()
                val res = ContourMaskMath.computeContourDropShadowAlpha(
                    origAlpha = origAlpha,
                    sw = fw,
                    sh = fh,
                    blur = blurScaled * ratio,
                    spreadPct = spreadPct
                )
                val smallOut = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                val targetPad = (res.pad / ratio).roundToInt().coerceAtLeast(2)
                val upscaledOut = Bitmap.createScaledBitmap(
                    smallOut,
                    silAlphaBmp.width + targetPad * 2,
                    silAlphaBmp.height + targetPad * 2,
                    true
                )
                if (upscaledOut !== smallOut && !smallOut.isRecycled) smallOut.recycle()
                RenderPools.contourMaskCache.put(fastKey, upscaledOut)
                return upscaledOut to targetPad
            }
            val fallbackKey = "$key|sp0_fallback"
            RenderPools.contourMaskCache.get(fallbackKey)?.takeIf { !it.isRecycled }?.let { cached ->
                return cached to pad
            }
            val w = silAlphaBmp.width + pad * 2
            val h = silAlphaBmp.height + pad * 2
            val padded = BitmapPool.acquire(w, h, Bitmap.Config.ARGB_8888, eraseTransparent = true)
            val c = Canvas(padded)
            val p = RenderPools.scratch().auxPaint
            p.reset()
            p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            p.color = Color.WHITE
            if (blurScaled > 0.5f) {
                p.maskFilter = BlurMaskFilter(blurScaled.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            c.drawBitmap(silAlphaBmp, pad.toFloat(), pad.toFloat(), p)
            p.maskFilter = null
            val out = padded.extractAlpha()
            BitmapPool.release(padded)
            RenderPools.contourMaskCache.put(fallbackKey, out)
            return out to pad
        }
    }
    val w = silAlphaBmp.width + pad * 2
    val h = silAlphaBmp.height + pad * 2
    val padded = BitmapPool.acquire(w, h, Bitmap.Config.ARGB_8888, eraseTransparent = true)
    val c = Canvas(padded)
    val p = RenderPools.scratch().auxPaint
    p.reset()
    p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
    p.color = Color.WHITE
    if (blurScaled > 0.5f) {
        p.maskFilter = BlurMaskFilter(blurScaled.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
    }
    c.drawBitmap(silAlphaBmp, pad.toFloat(), pad.toFloat(), p)
    p.maskFilter = null
    val out = padded.extractAlpha()
    BitmapPool.release(padded)
    RenderPools.contourMaskCache.put(fullKey, out)
    return out to pad
}

internal fun ShadowAndEmbossRenderer.extractSilhouetteAlphaArrayImpl(silAlphaBmp: Bitmap): IntArray {
    val sw = silAlphaBmp.width
    val sh = silAlphaBmp.height
    if (silAlphaBmp.config == Bitmap.Config.ALPHA_8 && silAlphaBmp.rowBytes == sw) {
        val buf = ByteBuffer.allocate(sw * sh)
        silAlphaBmp.copyPixelsToBuffer(buf)
        val bytes = buf.array()
        val out = IntArray(sw * sh)
        for (i in out.indices) {
            out[i] = bytes[i].toInt() and 0xFF
        }
        return out
    }
    val argb = BitmapPool.acquire(sw, sh, Bitmap.Config.ARGB_8888, eraseTransparent = true)
    val p = RenderPools.scratch().auxPaint
    p.reset()
    p.color = Color.WHITE
    Canvas(argb).drawBitmap(silAlphaBmp, 0f, 0f, p)
    val px = IntArray(sw * sh)
    argb.getPixels(px, 0, sw, 0, 0, sw, sh)
    BitmapPool.release(argb)
    for (i in px.indices) {
        px[i] = (px[i] ushr 24) and 0xFF
    }
    return px
}

internal fun ShadowAndEmbossRenderer.alphaArrayToAlphaBitmapImpl(alpha: IntArray, w: Int, h: Int): Bitmap {
    val alphaBmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
    if (alphaBmp.config == Bitmap.Config.ALPHA_8 && alphaBmp.rowBytes == w) {
        val bytes = ByteArray(w * h)
        for (i in bytes.indices) {
            bytes[i] = alpha[i].coerceIn(0, 255).toByte()
        }
        alphaBmp.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
        return alphaBmp
    }
    if (!alphaBmp.isRecycled) alphaBmp.recycle()
    val px = IntArray(alpha.size)
    for (i in alpha.indices) {
        px[i] = (alpha[i].coerceIn(0, 255) shl 24) or 0x00FFFFFF
    }
    val argb = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    argb.setPixels(px, 0, w, 0, 0, w, h)
    val outAlpha = argb.extractAlpha()
    if (!argb.isRecycled) argb.recycle()
    return outAlpha
}

internal fun ShadowAndEmbossRenderer.buildStrokeAlphaSyncImpl(
        silAlphaBmp: Bitmap,
        pad: Int,
        radiusPx: Float,
        blurPx: Float
    ): Bitmap {
    val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
    val res = ContourMaskMath.computeContourStrokeAlpha(
        origAlpha = origAlpha,
        sw = silAlphaBmp.width,
        sh = silAlphaBmp.height,
        pad = pad,
        radiusPx = radiusPx
    )
    val strokeAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
    if (blurPx <= 0.35f) return strokeAlpha

    return try {
        val padded = BitmapPool.acquire(res.width, res.height, Bitmap.Config.ARGB_8888, eraseTransparent = true)
        val c = Canvas(padded)
        val p = RenderPools.scratch().auxPaint
        p.reset()
        p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
        p.color = Color.WHITE
        p.maskFilter = BlurMaskFilter(blurPx.coerceIn(0.6f, 160f), BlurMaskFilter.Blur.NORMAL)
        c.drawBitmap(strokeAlpha, 0f, 0f, p)
        p.maskFilter = null
        val blurredAlpha = padded.extractAlpha()
        BitmapPool.release(padded)
        if (!strokeAlpha.isRecycled) strokeAlpha.recycle()
        blurredAlpha
    } catch (_: OutOfMemoryError) {
        strokeAlpha
    }
}

internal fun ShadowAndEmbossRenderer.getOrBuildContourStrokeImpl(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        radiusPx: Float,
        blurPx: Float = 0f
): Bitmap {
    val fullKey = if (blurPx > 0.35f) "$key|b${(blurPx * 4f).roundToInt()}" else key
    RenderPools.contourMaskCache.get(fullKey)?.takeIf { !it.isRecycled }?.let { return it }

    val isExporting = (RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    val silMax = max(silAlphaBmp.width, silAlphaBmp.height)
    if (!isExporting && silMax > 460) {
        val fastKey = "$fullKey|fast420"
        if (!RenderCacheManager.isInteractiveDrag) {
            val taskKey = "cstroke|$fullKey"
            if (!RenderCacheManager.isTaskInFlight(taskKey)) {
                val silCopy = runCatching {
                    silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                }.getOrNull()
                if (silCopy != null) {
                    RenderCacheManager.submitAsyncTask(taskKey) {
                        try {
                            if (RenderPools.contourMaskCache.get(fullKey)?.isRecycled == false) return@submitAsyncTask
                            val built = buildStrokeAlphaSync(silCopy, pad, radiusPx, blurPx)
                            RenderPools.contourMaskCache.put(fullKey, built)
                        } catch (_: OutOfMemoryError) {
                            RenderPools.trimMemoryCritical()
                        } finally {
                            if (!silCopy.isRecycled) silCopy.recycle()
                        }
                    }
                }
            }
            RenderPools.usedAsyncFallback.set(true)
        }
        RenderPools.contourMaskCache.get(fastKey)?.takeIf { !it.isRecycled }?.let { return it }

        return try {
            val ratio = min(1f, 420f / silMax.toFloat())
            val fw = max(4, (silAlphaBmp.width * ratio).roundToInt())
            val fh = max(4, (silAlphaBmp.height * ratio).roundToInt())
            val smallBmp = Bitmap.createScaledBitmap(silAlphaBmp, fw, fh, true)
            val fastPad = (pad * ratio).roundToInt().coerceIn(2, 160)
            val smallStroke = buildStrokeAlphaSync(smallBmp, fastPad, radiusPx * ratio, blurPx * ratio)
            if (smallBmp !== silAlphaBmp && !smallBmp.isRecycled) smallBmp.recycle()
            val outW = (silAlphaBmp.width + pad * 2).coerceAtLeast(4)
            val outH = (silAlphaBmp.height + pad * 2).coerceAtLeast(4)
            val upscaled = Bitmap.createScaledBitmap(smallStroke, outW, outH, true)
            if (upscaled !== smallStroke && !smallStroke.isRecycled) smallStroke.recycle()
            RenderPools.contourMaskCache.put(fastKey, upscaled)
            upscaled
        } catch (_: OutOfMemoryError) {
            RenderPools.trimMemoryCritical()
            silAlphaBmp
        }
    }

    return try {
        val outAlpha = buildStrokeAlphaSync(silAlphaBmp, pad, radiusPx, blurPx)
        RenderPools.contourMaskCache.put(fullKey, outAlpha)
        outAlpha
    } catch (_: OutOfMemoryError) {
        RenderPools.trimMemoryCritical()
        silAlphaBmp
    }
}

internal fun ShadowAndEmbossRenderer.getOrBuildContourInnerShadowImpl(
        key: String,
        silAlphaBmp: Bitmap,
        dxScaled: Float,
        dyScaled: Float,
        blurScaled: Float,
        spreadPct: Int = 0
): Bitmap {
    val fullKey = "$key|sp$spreadPct"
    RenderPools.contourMaskCache.get(fullKey)?.takeIf { !it.isRecycled }?.let { return it }
    val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
    val res = ContourMaskMath.computeContourInnerShadowAlpha(
        origAlpha = origAlpha,
        sw = silAlphaBmp.width,
        sh = silAlphaBmp.height,
        dx = dxScaled,
        dy = dyScaled,
        blur = blurScaled,
        spreadPct = spreadPct
    )
    val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
    RenderPools.contourMaskCache.put(fullKey, outAlpha)
    return outAlpha
}

