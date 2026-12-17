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

internal fun ImageLayerRenderer.buildImageSilhouetteKeyImpl(
        layer: ImageLayer,
        bmp: Bitmap,
        hasOverrideBmp: Boolean,
        hasOverrideSize: Boolean,
        silW: Int,
        silH: Int,
        r0: Float,
        r1: Float,
        r2: Float,
        r3: Float
    ): String {
    val srcId = if (hasOverrideBmp) "ov_${bmp.generationId}" else layer.uriString
    return buildString(96) {
        append(srcId).append('|').append(silW).append('x').append(silH)
        append('|').append(if (layer.flipH) 1 else 0).append(if (layer.flipV) 1 else 0)
        append('|').append(if (!hasOverrideSize && layer.circularCrop) 1 else 0)
        if (!hasOverrideSize) {
            append('|').append(r0.roundToInt()).append(',').append(r1.roundToInt())
                .append(',').append(r2.roundToInt()).append(',').append(r3.roundToInt())
        }
        if (!hasOverrideBmp && layer.removeColorEnabled) {
            append("|ck:").append(
                ChromaKeyMath.cacheKeySuffix(
                    layer.removeColorTarget,
                    layer.removeColorTolerance,
                    layer.removeColorSmoothEdges,
                    layer.removeColorAdditional
                )
            )
        }
        if (!hasOverrideBmp && layer.blur.enabled && layer.blur.radius > 0) {
            append("|bl:").append(layer.blur.mode.name).append(':').append(layer.blur.radius)
                .append(':').append(layer.blur.intensity).append(':')
                .append((layer.blur.centerX * 100f).roundToInt()).append(',')
                .append((layer.blur.centerY * 100f).roundToInt())
        }
        if (layer.eraserStrokes.isNotEmpty()) {
            append("|es:").append(layer.eraserStrokes.size).append(':').append(layer.eraserStrokes.hashCode())
        }
    }
}

internal fun ImageLayerRenderer.getOrBuildImageSilhouetteImpl(
        silKey: String,
        layer: ImageLayer,
        bmp: Bitmap,
        drawW: Float,
        drawH: Float,
        silW: Int,
        silH: Int,
        silScale: Float,
        circular: Boolean,
        hasCornerRadius: Boolean,
        r0: Float,
        r1: Float,
        r2: Float,
        r3: Float
    ): Bitmap {
    RenderPools.contourMaskCache.get("sil|$silKey")?.takeIf { !it.isRecycled }?.let { return it }

    val argb = Bitmap.createBitmap(silW, silH, Bitmap.Config.ARGB_8888)
    val c = Canvas(argb)
    val clipRect = RectF(0f, 0f, silW.toFloat(), silH.toFloat())
    if (circular) {
        val cp = Path().apply { addOval(clipRect, Path.Direction.CW) }
        c.clipPath(cp)
    } else if (hasCornerRadius) {
        val maxSr = min(silW, silH) * 0.5f
        val rad = floatArrayOf(
            (r0 * silScale).coerceIn(0f, maxSr), (r0 * silScale).coerceIn(0f, maxSr),
            (r1 * silScale).coerceIn(0f, maxSr), (r1 * silScale).coerceIn(0f, maxSr),
            (r2 * silScale).coerceIn(0f, maxSr), (r2 * silScale).coerceIn(0f, maxSr),
            (r3 * silScale).coerceIn(0f, maxSr), (r3 * silScale).coerceIn(0f, maxSr)
        )
        val cp = Path().apply { addRoundRect(clipRect, rad, Path.Direction.CW) }
        c.clipPath(cp)
    }

    c.save()
    c.translate(silW * 0.5f, silH * 0.5f)
    c.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
    c.translate(-silW * 0.5f, -silH * 0.5f)
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    c.drawBitmap(bmp, null, clipRect, p)
    c.restore()

    if (layer.eraserStrokes.isNotEmpty()) {
        val eraserSx = silW.toFloat() / drawW.coerceAtLeast(1f)
        val eraserSy = silH.toFloat() / drawH.coerceAtLeast(1f)
        val eraserAvgScale = (eraserSx + eraserSy) * 0.5f
        val ptsBuf = ArrayList<DrawPoint>(64)
        for (es in layer.eraserStrokes) {
            ptsBuf.clear()
            for (pt in es.points) {
                ptsBuf.add(DrawPoint(pt.x * silW, pt.y * silH))
            }
            ShapeAndVectorRenderer.drawStroke(
                canvas = c,
                stroke = es.copy(
                    points = ptsBuf,
                    width = (es.width * eraserAvgScale).coerceAtLeast(1f),
                    blur = es.blur * eraserAvgScale,
                    eraser = true
                ),
                alphaFactor = 1f
            )
        }
    }

    val alphaBmp = argb.extractAlpha()
    if (!argb.isRecycled) argb.recycle()
    RenderPools.contourMaskCache.put("sil|$silKey", alphaBmp)
    return alphaBmp
}

internal fun ImageLayerRenderer.renderImageLayerHighResImpl(context: Context, layer: ImageLayer): Bitmap? {
    val hasContourOrSurfaceFx = layer.shadow.enabled ||
        layer.innerShadow.enabled ||
        (layer.stroke.enabled && layer.stroke.width > 0f) ||
        (layer.blur.enabled && layer.blur.radius > 0) ||
        layer.emboss.enabled ||
        (layer.threeD.enabled && layer.threeD.depth > 0) ||
        layer.threeDShadow.enabled ||
        layer.reflection.enabled ||
        layer.shining.enabled ||
        layer.glow.enabled ||
        layer.relight.enabled ||
        layer.rimLight.enabled ||
        layer.gradientCrop.enabled ||
        layer.realisticShadow.enabled ||
        layer.colorGrading.hasEffectiveAdjustments()
    val srcBmp = if (!hasContourOrSurfaceFx) RenderPools.loadHighResBitmap(context, layer.uriString, maxDim = 8192) else null
    if (srcBmp == null) return null

    val hasCorner = layer.cornerRadii.any { it > 0.5f }
    val isUnmodified = !layer.flipH && !layer.flipV &&
        !layer.circularCrop && !hasCorner &&
        !layer.colorOverlayEnabled && !layer.removeColorEnabled &&
        layer.brightness == 0 && layer.contrast == 0 &&
        layer.saturation == 0 && layer.hue == 0 &&
        layer.details == 0 && layer.grain == 0 &&
        layer.eraserStrokes.isEmpty() && !hasContourOrSurfaceFx &&
        !layer.maskEnabled && !layer.perspectiveEnabled &&
        layer.opacity >= 100
    if (isUnmodified) {
        return srcBmp
    }

    val outScale = min(1f, 8192f / max(srcBmp.width, srcBmp.height).coerceAtLeast(1))
    val outW = (srcBmp.width * outScale).toInt().coerceAtLeast(1)
    val outH = (srcBmp.height * outScale).toInt().coerceAtLeast(1)
    val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val sc = RenderPools.scratch()
    val scaleFromLayer = outW.toFloat() / layer.width.coerceAtLeast(1f)
    val hw = outW / 2f
    val hh = outH / 2f

    var workingBmp = srcBmp
    if (layer.removeColorEnabled) {
        workingBmp = RenderPools.applyChromaKey(
            srcBmp,
            layer.removeColorTarget,
            layer.removeColorTolerance,
            layer.removeColorSmoothEdges,
            layer.removeColorAdditional,
            maxWorkDim = 8192
        )
    }

    canvas.save()
    canvas.translate(hw, hh)

    val rect = sc.rectF
    rect.set(-hw, -hh, hw, hh)
    val maxR = min(outW.toFloat(), outH.toFloat()) / 2f
    val r0 = if (layer.cornerEnabled.getOrElse(0) { true }) (layer.cornerRadii.getOrElse(0) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
    val r1 = if (layer.cornerEnabled.getOrElse(1) { true }) (layer.cornerRadii.getOrElse(1) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
    val r2 = if (layer.cornerEnabled.getOrElse(2) { true }) (layer.cornerRadii.getOrElse(2) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
    val r3 = if (layer.cornerEnabled.getOrElse(3) { true }) (layer.cornerRadii.getOrElse(3) { 0f } * scaleFromLayer).coerceIn(0f, maxR) else 0f
    val hasScaledCorner = r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f

    val shapePath = sc.path
    shapePath.reset()
    when {
        layer.circularCrop -> shapePath.addOval(rect, Path.Direction.CW)
        hasScaledCorner -> {
            val rad8 = sc.radii8
            rad8[0] = r0; rad8[1] = r0
            rad8[2] = r1; rad8[3] = r1
            rad8[4] = r2; rad8[5] = r2
            rad8[6] = r3; rad8[7] = r3
            shapePath.addRoundRect(rect, rad8, Path.Direction.CW)
        }
        else -> shapePath.addRect(rect, Path.Direction.CW)
    }

    if (layer.maskEnabled && layer.maskPoints.size >= 3) {
        val maskPath = sc.auxPath
        maskPath.reset()
        maskPath.moveTo((layer.maskPoints[0].x - 0.5f) * outW, (layer.maskPoints[0].y - 0.5f) * outH)
        for (i in 1 until layer.maskPoints.size) {
            maskPath.lineTo((layer.maskPoints[i].x - 0.5f) * outW, (layer.maskPoints[i].y - 0.5f) * outH)
        }
        maskPath.close()
        if (layer.maskInvert) {
            val outer = Path().apply { addRect(-hw * 2f, -hh * 2f, hw * 2f, hh * 2f, Path.Direction.CW) }
            outer.op(maskPath, Path.Op.DIFFERENCE)
            canvas.clipPath(outer)
        } else {
            canvas.clipPath(maskPath)
        }
    }
    if (layer.shapeMask.enabled) {
        val smPath = ShapePathBuilder.buildShapeMaskPath(layer.shapeMask, outW.toFloat(), outH.toFloat(), sc.auxPath)
        if (layer.shapeMask.invert) {
            val outer = Path().apply { addRect(-hw * 2f, -hh * 2f, hw * 2f, hh * 2f, Path.Direction.CW) }
            outer.op(smPath, Path.Op.DIFFERENCE)
            canvas.clipPath(outer)
        } else {
            canvas.clipPath(smPath)
        }
    }

    if (layer.circularCrop || hasScaledCorner) {
        canvas.clipPath(shapePath)
    }

    val alphaFactor = (layer.opacity.coerceIn(0, 100) / 100f)
    val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)
    val isGradientTint = layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT
    val needOffscreen = layer.eraserStrokes.isNotEmpty() || isGradientTint
    val offSave = if (needOffscreen) {
        canvas.saveLayer(-hw, -hh, hw, hh, null)
    } else {
        canvas.save()
    }

    canvas.save()
    canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
    var drawWorkBmp = workingBmp
    val isSolidColorTint = layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR
    var gpuToneApplied = false
    if (!isSolidColorTint && (layer.details != 0 || layer.grain != 0)) {
        if (layer.brightness != 0 || layer.contrast != 0 || layer.saturation != 0 || layer.hue != 0) {
            val toned = BlurEngine.applyGpuColorAdjustmentsCached(
                src = drawWorkBmp,
                brightness = layer.brightness,
                contrast = layer.contrast,
                saturation = layer.saturation,
                hue = layer.hue,
                sharpen = 0f,
                cacheKeyPrefix = "img_hr_${layer.uriString.hashCode()}",
                maxWorkDim = 8192
            )
            if (toned != null && !toned.isRecycled) {
                drawWorkBmp = toned
                gpuToneApplied = true
            }
        }
        drawWorkBmp = BlurEngine.applyImageDetailAndGrainCached(
            src = drawWorkBmp,
            details = layer.details,
            grain = layer.grain,
            cacheKeyPrefix = "img_dg_hr_${layer.uriString.hashCode()}",
            maxWorkDim = 8192
        )
    }
    val paint = sc.bitmapPaint
    paint.reset()
    paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
    paint.alpha = mainAlpha
    paint.colorFilter = if (isSolidColorTint) {
        PorterDuffColorFilter(layer.colorOverlay, PorterDuff.Mode.SRC_ATOP)
    } else if (gpuToneApplied) {
        null
    } else {
        RenderPools.buildColorMatrixFilter(layer.brightness, layer.contrast, layer.saturation, layer.hue)
    }
    canvas.drawBitmap(drawWorkBmp, null, rect, paint)
    paint.colorFilter = null
    canvas.restore()

    if (isGradientTint) {
        val gp = sc.paint
        gp.reset()
        gp.flags = Paint.ANTI_ALIAS_FLAG
        gp.shader = ShapePathBuilder.createShader(layer.colorOverlayGradient, -hw, -hh, outW.toFloat(), outH.toFloat())
        gp.alpha = mainAlpha
        gp.xfermode = sc.srcAtopXfermode
        canvas.drawRect(rect, gp)
        gp.shader = null
        gp.xfermode = null
    }

    if (layer.eraserStrokes.isNotEmpty()) {
        val ptsBuf = ArrayList<DrawPoint>(64)
        for (es in layer.eraserStrokes) {
            ptsBuf.clear()
            for (pt in es.points) {
                ptsBuf.add(DrawPoint((pt.x - 0.5f) * outW, (pt.y - 0.5f) * outH))
            }
            ShapeAndVectorRenderer.drawStroke(
                canvas = canvas,
                stroke = es.copy(
                    points = ptsBuf,
                    width = (es.width * scaleFromLayer).coerceAtLeast(1f),
                    blur = es.blur * scaleFromLayer,
                    eraser = true
                ),
                alphaFactor = 1f
            )
        }
    }

    canvas.restoreToCount(offSave)
    canvas.restore()

    if (workingBmp !== srcBmp && !workingBmp.isRecycled) workingBmp.recycle()
    if (!srcBmp.isRecycled) srcBmp.recycle()
    return out
}
