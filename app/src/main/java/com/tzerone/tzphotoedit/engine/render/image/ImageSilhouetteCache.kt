package com.tzerone.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ThreeDProjectionMath
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ImageLayerRenderer.acquireImageBitmapImpl(
        context: Context,
        layer: ImageLayer,
        overrideBitmap: Bitmap?,
        highResDecode: Boolean,
        sc: RenderScratch,
        ownedBitmaps: MutableList<Bitmap>
    ): Bitmap? {
    if (overrideBitmap != null) return overrideBitmap.takeIf { !it.isRecycled }
    val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
    val screenZoom = RenderPools.effectiveRenderZoom()
    val useHiRes = highResDecode || exportDim > 0
    val decodeCap = if (exportDim > 0) max(4096, exportDim.coerceIn(2048, 8192)) else 6144
    var bmp = if (useHiRes) {
        RenderPools.loadCachedHighResBitmap(context, layer.uriString, decodeCap)
            ?: RenderPools.loadBitmap(context, layer.uriString)
    } else {
        RenderPools.loadBitmap(context, layer.uriString)
    } ?: return null

    val ckWorkDim = when {
        exportDim > 0 -> exportDim.coerceIn(2048, 8192)
        highResDecode -> 4096
        else -> 2560
    }
    if (layer.removeColorEnabled) {
        val ckSuffix = ChromaKeyMath.cacheKeySuffix(
            layer.removeColorTarget,
            layer.removeColorTolerance,
            layer.removeColorSmoothEdges,
            layer.removeColorAdditional
        )
        val key = "${layer.uriString}_${ckSuffix}_w$ckWorkDim"
        val cached = RenderPools.chromaCache.get(key)
        bmp = if (cached != null && !cached.isRecycled) {
            cached
        } else {
            RenderPools.applyChromaKey(
                bmp,
                layer.removeColorTarget,
                layer.removeColorTolerance,
                layer.removeColorSmoothEdges,
                layer.removeColorAdditional,
                maxWorkDim = ckWorkDim
            ).also {
                RenderPools.chromaCache.put(key, it)
            }
        }
    }
    var imgCachePrefix = "img_${layer.uriString.hashCode()}"
    if (layer.boxPadding.hasPadding()) {
        val bp = layer.boxPadding
        val safeLw = layer.width.coerceAtLeast(1f)
        val safeLh = layer.height.coerceAtLeast(1f)
        val maxDim = if (exportDim > 0) exportDim.coerceIn(2048, 8192) else 2800
        val padLCanvas = bp.left.coerceAtLeast(0f)
        val padTCanvas = bp.top.coerceAtLeast(0f)
        val padRCanvas = bp.right.coerceAtLeast(0f)
        val padBCanvas = bp.bottom.coerceAtLeast(0f)
        if (padLCanvas > 0f || padTCanvas > 0f || padRCanvas > 0f || padBCanvas > 0f) {
            // Keep exact unclamped canvas-to-bitmap ratio so the subject never zooms/scales up
            val rawPxL = (padLCanvas / safeLw) * bmp.width.toFloat()
            val rawPxT = (padTCanvas / safeLh) * bmp.height.toFloat()
            val rawPxR = (padRCanvas / safeLw) * bmp.width.toFloat()
            val rawPxB = (padBCanvas / safeLh) * bmp.height.toFloat()
            val totalW = (bmp.width.toFloat() + rawPxL + rawPxR).coerceAtLeast(1f)
            val totalH = (bmp.height.toFloat() + rawPxT + rawPxB).coerceAtLeast(1f)
            val fitScale = min(1f, maxDim.toFloat() / max(totalW, totalH))
            val outW = (totalW * fitScale).roundToInt().coerceAtLeast(1)
            val outH = (totalH * fitScale).roundToInt().coerceAtLeast(1)
            val dstL = (rawPxL / totalW) * outW
            val dstT = (rawPxT / totalH) * outH
            val dstR = dstL + (bmp.width.toFloat() / totalW) * outW
            val dstB = dstT + (bmp.height.toFloat() / totalH) * outH
            val pKeyL = (padLCanvas * 10f).roundToInt()
            val pKeyT = (padTCanvas * 10f).roundToInt()
            val pKeyR = (padRCanvas * 10f).roundToInt()
            val pKeyB = (padBCanvas * 10f).roundToInt()
            val padKey = "pad_${layer.uriString.hashCode()}_${bmp.width}x${bmp.height}_${pKeyL}_${pKeyT}_${pKeyR}_${pKeyB}_${outW}x$outH"
            val cachedPad = RenderPools.chromaCache.get(padKey)
            bmp = if (cachedPad != null && !cachedPad.isRecycled) {
                cachedPad
            } else {
                BitmapPool.acquire(outW, outH, Bitmap.Config.ARGB_8888, eraseTransparent = true).also { padded ->
                    runCatching { padded.setHasMipMap(true) }
                    val pc = Canvas(padded)
                    val pp = sc.bitmapPaint
                    pp.reset()
                    pp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                    sc.auxRectF.set(dstL, dstT, dstR, dstB)
                    pc.drawBitmap(bmp, null, sc.auxRectF, pp)
                    RenderPools.chromaCache.put(padKey, padded)
                }
            }
            imgCachePrefix = "${imgCachePrefix}_p${pKeyL}_${pKeyT}_${pKeyR}_${pKeyB}"
        }
    }
    if (layer.blur.enabled && layer.blur.radius > 0) {
        val blurCap = if (exportDim > 0) {
            exportDim.coerceIn(1600, 8192)
        } else {
            (max(layer.width, layer.height) * screenZoom).roundToInt().coerceIn(2048, 4096)
        }
        bmp = BlurEngine.applyBlurCached(bmp, layer.blur, imgCachePrefix, maxWorkDim = blurCap)
    }
    if (layer.emboss.enabled) {
        val embCap = if (exportDim > 0) {
            exportDim.coerceIn(1600, 8192)
        } else {
            (max(layer.width, layer.height) * screenZoom).roundToInt().coerceIn(2048, 4096)
        }
        bmp = BlurEngine.applyImageEmbossCached(bmp, layer.emboss, imgCachePrefix, maxWorkDim = embCap)
    }
    return bmp
}

internal fun ImageLayerRenderer.buildImageSilhouetteImpl(
        context: Context,
        layer: ImageLayer,
        sc: RenderScratch,
        highRes: Boolean = false
    ): LayerSilhouette? {
    val drawW = layer.width.coerceAtLeast(1f)
    val drawH = layer.height.coerceAtLeast(1f)
    val hw = drawW / 2f
    val hh = drawH / 2f
    val ownedBitmaps = ArrayList<Bitmap>(2)
    try {
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val useHiRes = highRes || exportDim > 0
        val decodeCap = if (exportDim > 0) max(4096, exportDim.coerceIn(2048, 8192)) else 6144
        var bmp = if (useHiRes) {
            RenderPools.loadCachedHighResBitmap(context, layer.uriString, decodeCap)
                ?: RenderPools.loadBitmap(context, layer.uriString)
        } else {
            RenderPools.loadBitmap(context, layer.uriString)
        } ?: return null

        if (layer.removeColorEnabled) {
            val ckWorkDim = when {
                exportDim > 0 -> exportDim.coerceIn(2048, 8192)
                highRes -> 4096
                else -> 2560
            }
            val ckSuffix = ChromaKeyMath.cacheKeySuffix(
                layer.removeColorTarget,
                layer.removeColorTolerance,
                layer.removeColorSmoothEdges,
                layer.removeColorAdditional
            )
            val key = "${layer.uriString}_${ckSuffix}_w$ckWorkDim"
            val cached = RenderPools.chromaCache.get(key)
            bmp = if (cached != null && !cached.isRecycled) {
                cached
            } else {
                RenderPools.applyChromaKey(
                    bmp,
                    layer.removeColorTarget,
                    layer.removeColorTolerance,
                    layer.removeColorSmoothEdges,
                    layer.removeColorAdditional,
                    maxWorkDim = ckWorkDim
                ).also {
                    RenderPools.chromaCache.put(key, it)
                }
            }
        }
        if (layer.blur.enabled && layer.blur.radius > 0) {
            val blurCap = if (exportDim > 0) exportDim.coerceIn(1600, 8192) else 2560
            bmp = BlurEngine.applyBlurCached(bmp, layer.blur, "img_${layer.uriString.hashCode()}", maxWorkDim = blurCap)
        }

        val maxR = min(drawW, drawH) / 2f
        val r0 = if (layer.cornerEnabled.getOrElse(0) { true }) layer.cornerRadii.getOrElse(0) { 0f }.coerceIn(0f, maxR) else 0f
        val r1 = if (layer.cornerEnabled.getOrElse(1) { true }) layer.cornerRadii.getOrElse(1) { 0f }.coerceIn(0f, maxR) else 0f
        val r2 = if (layer.cornerEnabled.getOrElse(2) { true }) layer.cornerRadii.getOrElse(2) { 0f }.coerceIn(0f, maxR) else 0f
        val r3 = if (layer.cornerEnabled.getOrElse(3) { true }) layer.cornerRadii.getOrElse(3) { 0f }.coerceIn(0f, maxR) else 0f
        val hasCornerRadius = r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f

        val targetZoom = RenderPools.effectiveRenderZoom()
        val silMax = when {
            exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
            else -> 3200f
        }
        val silScale = min(targetZoom, silMax / max(drawW, drawH))
        val silW = (drawW * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
        val silH = (drawH * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
        val silKey = buildImageSilhouetteKey(layer, bmp, hasOverrideBmp = false, hasOverrideSize = false, silW = silW, silH = silH, r0 = r0, r1 = r1, r2 = r2, r3 = r3)
        val silAlphaBmp = getOrBuildImageSilhouette(
            silKey, layer, bmp, drawW, drawH, silW, silH, silScale,
            layer.circularCrop, hasCornerRadius, r0, r1, r2, r3
        )
        val seedColor = if (layer.threeD.colorAuto || (layer.threeDShadow.enabled && layer.threeDShadow.colorAuto)) {
            if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                layer.colorOverlay
            } else {
                RenderPools.getOrSampleDominantColor(bmp)
            }
        } else {
            layer.threeD.color
        }
        return LayerSilhouette(
            alphaBmp = silAlphaBmp,
            key = silKey,
            left = -hw,
            top = -hh,
            width = drawW,
            height = drawH,
            halfW = hw,
            halfH = hh,
            defaultSeedColor = seedColor
        )
    } finally {
        for (b in ownedBitmaps) {
            if (!b.isRecycled) b.recycle()
        }
    }
}

