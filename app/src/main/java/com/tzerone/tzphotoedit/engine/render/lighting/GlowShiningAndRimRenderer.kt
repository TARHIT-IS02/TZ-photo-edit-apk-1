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

internal fun ShadowAndEmbossRenderer.deriveAutoLuminousColorImpl(subjectColor: Int, boostSat: Float = 1.15f): Int {
    val hsv = FloatArray(3)
    Color.colorToHSV(subjectColor, hsv)
    if (hsv[1] < 0.14f) {
        return if (hsv[2] > 0.72f) Color.parseColor("#E0F2FE") else Color.parseColor("#7DD3FC")
    }
    hsv[1] = (hsv[1] * boostSat).coerceIn(0.45f, 0.95f)
    hsv[2] = max(0.94f, hsv[2])
    return Color.HSVToColor(255, hsv)
}

internal fun ShadowAndEmbossRenderer.deriveAutoLuminousGradientImpl(grad: GradientFill): GradientFill = grad.copy(
    stops = grad.stops.map { st ->
        GradientStop(st.offset, deriveAutoLuminousColor(st.color))
    }
)

internal fun ShadowAndEmbossRenderer.blendColorsImpl(c1: Int, c2: Int, t: Float): Int {
    val f = t.coerceIn(0f, 1f)
    val inv = 1f - f
    val r = (Color.red(c1) * inv + Color.red(c2) * f).roundToInt().coerceIn(0, 255)
    val g = (Color.green(c1) * inv + Color.green(c2) * f).roundToInt().coerceIn(0, 255)
    val b = (Color.blue(c1) * inv + Color.blue(c2) * f).roundToInt().coerceIn(0, 255)
    val a = (Color.alpha(c1) * inv + Color.alpha(c2) * f).roundToInt().coerceIn(0, 255)
    return Color.argb(a, r, g, b)
}

internal fun ShadowAndEmbossRenderer.multiplyAlphaImpl(color: Int, factor: Float): Int {
    val a = (Color.alpha(color) * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
    return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
}

internal fun ShadowAndEmbossRenderer.resolveGlowStyleImpl(
        glow: GlowConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): Triple<Boolean, Int, GradientFill> {
    if (!glow.colorAuto) {
        return Triple(glow.fillType == FillType.GRADIENT, glow.color, glow.gradient)
    }
    return if (autoSeedGradient != null) {
        Triple(true, autoSeedColor, deriveAutoLuminousGradient(autoSeedGradient))
    } else {
        Triple(false, deriveAutoLuminousColor(autoSeedColor), glow.gradient)
    }
}

internal fun ShadowAndEmbossRenderer.resolveRimStyleImpl(
        rim: RimLightConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): Triple<Boolean, Int, GradientFill> {
    if (!rim.colorAuto) {
        return Triple(rim.fillType == FillType.GRADIENT, rim.color, rim.gradient)
    }
    return if (autoSeedGradient != null) {
        Triple(true, autoSeedColor, deriveAutoLuminousGradient(autoSeedGradient))
    } else {
        Triple(false, deriveAutoLuminousColor(autoSeedColor, 1.05f), rim.gradient)
    }
}

internal fun ShadowAndEmbossRenderer.resolveShiningStyleImpl(
        shining: ShiningConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): Triple<Boolean, Int, GradientFill> {
    if (!shining.colorAuto) {
        return Triple(shining.fillType == FillType.GRADIENT, shining.color, shining.gradient)
    }
    return if (autoSeedGradient != null) {
        val lumGrad = deriveAutoLuminousGradient(autoSeedGradient)
        val stops = lumGrad.stops
        val brightStops = stops.map { st ->
            GradientStop(st.offset, blendColors(st.color, Color.WHITE, 0.45f))
        }
        Triple(true, Color.WHITE, lumGrad.copy(stops = brightStops))
    } else {
        val lum = deriveAutoLuminousColor(autoSeedColor)
        Triple(false, blendColors(lum, Color.WHITE, 0.55f), shining.gradient)
    }
}

internal fun ShadowAndEmbossRenderer.getOrBuildContourGlowImpl(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        radiusScaled: Float,
        spreadPct: Int,
        intensityPct: Int,
        isInner: Boolean
    ): Pair<Bitmap, Int> {
    val fullKey = "$key|glow_${if (isInner) "in" else "out"}|r${(radiusScaled * 2f).roundToInt()}|s$spreadPct|i$intensityPct|p$pad"
    RenderPools.contourMaskCache.get(fullKey)?.takeIf { !it.isRecycled }?.let { cached ->
        val inferredPad = if (isInner) 0 else ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
        return cached to inferredPad
    }

    val isExporting = (RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    val silMax = max(silAlphaBmp.width, silAlphaBmp.height)
    if (!isExporting && silMax > 720) {
        val fastKey = "$fullKey|fast512"
        if (!RenderCacheManager.isInteractiveDrag) {
            val taskKey = "cglow|$fullKey"
            if (!RenderCacheManager.isTaskInFlight(taskKey)) {
                val silCopy = runCatching {
                    silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                }.getOrNull()
                if (silCopy != null) {
                    RenderCacheManager.submitAsyncTask(taskKey) {
                        try {
                            if (RenderPools.contourMaskCache.get(fullKey)?.isRecycled == false) return@submitAsyncTask
                            val origAlpha = extractSilhouetteAlphaArray(silCopy)
                            val res = ContourMaskMath.computeContourGlowAlpha(
                                origAlpha, silCopy.width, silCopy.height, pad, radiusScaled, spreadPct, intensityPct, isInner
                            )
                            val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                            RenderPools.contourMaskCache.put(fullKey, outAlpha)
                        } finally {
                            if (!silCopy.isRecycled) silCopy.recycle()
                        }
                    }
                }
            }
            RenderPools.usedAsyncFallback.set(true)
        }
        RenderPools.contourMaskCache.get(fastKey)?.takeIf { !it.isRecycled }?.let { cached ->
            val inferredPad = if (isInner) 0 else ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
            return cached to inferredPad
        }
        val ratio = min(1f, 512f / silMax.toFloat())
        val fw = max(4, (silAlphaBmp.width * ratio).roundToInt())
        val fh = max(4, (silAlphaBmp.height * ratio).roundToInt())
        val smallBmp = Bitmap.createScaledBitmap(silAlphaBmp, fw, fh, true)
        val fastPad = if (isInner) 0 else (pad * ratio).roundToInt().coerceIn(2, 160)
        val origAlpha = extractSilhouetteAlphaArray(smallBmp)
        if (smallBmp !== silAlphaBmp && !smallBmp.isRecycled) smallBmp.recycle()
        val res = ContourMaskMath.computeContourGlowAlpha(
            origAlpha, fw, fh, fastPad, radiusScaled * ratio, spreadPct, intensityPct, isInner
        )
        val smallOut = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
        val targetPad = if (isInner) 0 else (res.pad / ratio).roundToInt().coerceAtLeast(2)
        val upscaled = Bitmap.createScaledBitmap(
            smallOut,
            (silAlphaBmp.width + targetPad * 2).coerceAtLeast(4),
            (silAlphaBmp.height + targetPad * 2).coerceAtLeast(4),
            true
        )
        if (upscaled !== smallOut && !smallOut.isRecycled) smallOut.recycle()
        RenderPools.contourMaskCache.put(fastKey, upscaled)
        return upscaled to targetPad
    }

    val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
    val res = ContourMaskMath.computeContourGlowAlpha(
        origAlpha, silAlphaBmp.width, silAlphaBmp.height, pad, radiusScaled, spreadPct, intensityPct, isInner
    )
    val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
    RenderPools.contourMaskCache.put(fullKey, outAlpha)
    return outAlpha to res.pad
}

internal fun ShadowAndEmbossRenderer.renderLayerOuterGlowImpl(
        canvas: Canvas,
        glow: GlowConfig,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silScale: Float,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) {
    if (!glow.enabled || glow.mode == GlowMode.INNER || silAlphaBmp == null || silAlphaBmp.isRecycled) return
    val op = (glow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
    if (op <= 0.005f) return

    val radiusScaled = (glow.radius.coerceIn(1f, 120f) * silScale).coerceAtLeast(1.5f)
    val spreadPx = (glow.spread.coerceIn(0, 100) / 100f) * radiusScaled * 0.45f
    val pad = ceil(radiusScaled * 2.15f + spreadPx + 8f).toInt().coerceIn(8, 360)
    val (glowAlpha, actualPad) = getOrBuildContourGlow(
        key = silKey,
        silAlphaBmp = silAlphaBmp,
        pad = pad,
        radiusScaled = radiusScaled,
        spreadPct = glow.spread,
        intensityPct = glow.intensity,
        isInner = false
    )
    val padWorld = actualPad / silScale.coerceAtLeast(0.05f)
    val dl = boxLeft - padWorld
    val dt = boxTop - padWorld
    val dr = boxLeft + boxW + padWorld
    val db = boxTop + boxH + padWorld
    val (isGrad, solidCol, gradFill) = resolveGlowStyle(glow, autoSeedColor, autoSeedGradient)

    sc.auxRectF.set(dl, dt, dr, db)
    val mainA = (255f * op).roundToInt().coerceIn(0, 255)
    if (isGrad) {
        val saved = canvas.saveLayer(sc.auxRectF, null)
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = Color.argb(mainA, 255, 255, 255)
        canvas.drawBitmap(glowAlpha, null, sc.auxRectF, sp)

        val gp = sc.paint
        gp.reset()
        gp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        gp.style = Paint.Style.FILL
        gp.shader = ShapePathBuilder.createShader(gradFill, boxLeft, boxTop, boxW, boxH)
        gp.xfermode = sc.srcInXfermode
        canvas.drawRect(sc.auxRectF, gp)
        gp.shader = null
        gp.xfermode = null
        canvas.restoreToCount(saved)

        if (glow.intensity >= 45) {
            val coreBoost = ((glow.intensity - 40) / 60f * 0.38f * op).coerceIn(0f, 0.38f)
            val coreCol = blendColors(
                gradFill.stops.firstOrNull()?.color ?: Color.WHITE,
                Color.WHITE,
                0.62f
            )
            sp.color = multiplyAlpha(coreCol, coreBoost)
            canvas.drawBitmap(glowAlpha, null, sc.auxRectF, sp)
        }
    } else {
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = multiplyAlpha(solidCol, op)
        canvas.drawBitmap(glowAlpha, null, sc.auxRectF, sp)
        // Soft hot inner core optical bloom when intensity is moderate to high
        if (glow.intensity >= 35) {
            val midBoost = ((glow.intensity - 35) / 65f * 0.32f * op).coerceIn(0f, 0.32f)
            sp.color = multiplyAlpha(solidCol, midBoost)
            canvas.drawBitmap(glowAlpha, null, sc.auxRectF, sp)
        }
        if (glow.intensity >= 60) {
            val coreBoost = ((glow.intensity - 55) / 45f * 0.42f * op).coerceIn(0f, 0.42f)
            sp.color = multiplyAlpha(blendColors(solidCol, Color.WHITE, 0.52f), coreBoost)
            canvas.drawBitmap(glowAlpha, null, sc.auxRectF, sp)
        }
    }
}

internal fun ShadowAndEmbossRenderer.renderLayerInnerGlowImpl(
        canvas: Canvas,
        glow: GlowConfig,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silScale: Float,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) {
    if (!glow.enabled || glow.mode == GlowMode.OUTER || silAlphaBmp == null || silAlphaBmp.isRecycled) return
    val op = (glow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
    if (op <= 0.005f) return

    val radiusScaled = (glow.radius.coerceIn(1f, 120f) * 0.72f * silScale).coerceAtLeast(1.5f)
    val (glowAlpha, _) = getOrBuildContourGlow(
        key = silKey,
        silAlphaBmp = silAlphaBmp,
        pad = 0,
        radiusScaled = radiusScaled,
        spreadPct = glow.spread,
        intensityPct = glow.intensity,
        isInner = true
    )
    val (isGrad, solidCol, gradFill) = resolveGlowStyle(glow, autoSeedColor, autoSeedGradient)
    sc.rectF.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
    val mainA = (255f * op).roundToInt().coerceIn(0, 255)

    val saveP = sc.auxPaint
    saveP.reset()
    saveP.xfermode = sc.srcAtopXfermode
    val clipLayer = canvas.saveLayer(sc.rectF, saveP)
    saveP.xfermode = null
    if (isGrad) {
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = Color.argb(mainA, 255, 255, 255)
        canvas.drawBitmap(glowAlpha, null, sc.rectF, sp)

        val gp = sc.paint
        gp.reset()
        gp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        gp.style = Paint.Style.FILL
        gp.shader = ShapePathBuilder.createShader(gradFill, boxLeft, boxTop, boxW, boxH)
        gp.xfermode = sc.srcInXfermode
        canvas.drawRect(sc.rectF, gp)
        gp.shader = null
        gp.xfermode = null
    } else {
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = multiplyAlpha(solidCol, op)
        canvas.drawBitmap(glowAlpha, null, sc.rectF, sp)
        if (glow.intensity >= 50) {
            val coreBoost = ((glow.intensity - 45) / 55f * 0.36f * op).coerceIn(0f, 0.36f)
            sp.color = multiplyAlpha(blendColors(solidCol, Color.WHITE, 0.48f), coreBoost)
            canvas.drawBitmap(glowAlpha, null, sc.rectF, sp)
        }
    }
    canvas.restoreToCount(clipLayer)
}

internal fun ShadowAndEmbossRenderer.renderLayerShiningImpl(
        canvas: Canvas,
        shining: ShiningConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) {
    if (!shining.enabled || width <= 2f || height <= 2f) return
    val op = (shining.opacity.coerceIn(0, 100) / 100f) * alphaFactor * (shining.intensity.coerceIn(0, 100) / 100f)
    if (op <= 0.005f) return

    val (isGrad, resolvedColor, resolvedGrad) = resolveShiningStyle(shining, autoSeedColor, autoSeedGradient)
    val right = left + width
    val bottom = top + height
    val cx = left + width * 0.5f
    val cy = top + height * 0.5f
    val diag = max(width, height).coerceAtLeast(16f)
    val rad = shining.angle * (PI.toFloat() / 180f)
    val dx = cos(rad)
    val dy = sin(rad)
    val posNorm = (shining.position.coerceIn(0, 100) / 100f) - 0.5f
    val shiftDist = posNorm * diag * 1.15f
    val beamCx = cx + dx * shiftDist
    val beamCy = cy + dy * shiftDist
    val halfSpan = (diag * (0.14f + (shining.width.coerceIn(8, 100) / 100f) * 0.65f)).coerceAtLeast(8f)
    val softNorm = (shining.softness.coerceIn(0, 100) / 100f)
    val specBoost = (shining.specularBoost.coerceIn(0, 100) / 100f)

    val saveP = sc.auxPaint
    saveP.reset()
    saveP.xfermode = sc.srcAtopXfermode
    val saveLayerId = canvas.saveLayer(
        left - 4f, top - 4f, right + 4f, bottom + 4f,
        saveP
    )
    saveP.xfermode = null

    val baseHueCol = if (isGrad) {
        blendColors(resolvedGrad.stops.firstOrNull()?.color ?: Color.WHITE, resolvedGrad.stops.lastOrNull()?.color ?: Color.WHITE, 0.5f)
    } else {
        resolvedColor
    }
    val coreWhite = blendColors(baseHueCol, Color.WHITE, 0.72f)
    val glowCol = Color.argb((215f * op).roundToInt().coerceIn(0, 255), Color.red(baseHueCol), Color.green(baseHueCol), Color.blue(baseHueCol))
    val hotCol = Color.argb(((160f + 95f * specBoost) * op).roundToInt().coerceIn(0, 255), Color.red(coreWhite), Color.green(coreWhite), Color.blue(coreWhite))
    val p = sc.paint
    p.reset()
    p.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
    p.style = Paint.Style.FILL

    when (shining.style) {
        ShiningStyle.SWEEP -> {
            val coreW = (0.12f + (1f - softNorm) * 0.24f).coerceIn(0.08f, 0.36f)
            p.shader = LinearGradient(
                beamCx - dx * halfSpan, beamCy - dy * halfSpan,
                beamCx + dx * halfSpan, beamCy + dy * halfSpan,
                intArrayOf(Color.TRANSPARENT, glowCol, hotCol, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f - coreW, 0.5f, 0.5f + coreW, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(left, top, right, bottom, p)
            if (isGrad) {
                p.shader = ShapePathBuilder.createShader(resolvedGrad, left, top, width, height)
                p.xfermode = sc.srcInXfermode
                p.alpha = (235f * op).roundToInt().coerceIn(0, 255)
                canvas.drawRect(left, top, right, bottom, p)
                p.xfermode = null
            }
        }
        ShiningStyle.DUAL_BEAM -> {
            val offsetSpan = halfSpan * 0.58f
            val subHalf = halfSpan * 0.42f
            val subAlpha = Color.argb((195f * op).roundToInt().coerceIn(0, 255), Color.red(coreWhite), Color.green(coreWhite), Color.blue(coreWhite))
            for (sign in intArrayOf(-1, 1)) {
                val bX = beamCx + dx * offsetSpan * sign
                val bY = beamCy + dy * offsetSpan * sign
                p.shader = LinearGradient(
                    bX - dx * subHalf, bY - dy * subHalf,
                    bX + dx * subHalf, bY + dy * subHalf,
                    intArrayOf(Color.TRANSPARENT, glowCol, subAlpha, glowCol, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.28f, 0.5f, 0.72f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(left, top, right, bottom, p)
            }
            if (isGrad) {
                p.shader = ShapePathBuilder.createShader(resolvedGrad, left, top, width, height)
                p.xfermode = sc.srcInXfermode
                p.alpha = (235f * op).roundToInt().coerceIn(0, 255)
                canvas.drawRect(left, top, right, bottom, p)
                p.xfermode = null
            }
        }
        ShiningStyle.STARBURST -> {
            val r = (halfSpan * 1.15f).coerceAtLeast(16f)
            val starX = left + width * (0.18f + (shining.position.coerceIn(0, 100) / 100f) * 0.64f)
            val starY = top + height * (0.28f + 0.44f * ((1f + sin(rad)) * 0.5f))
            p.shader = RadialGradient(
                starX, starY, r,
                intArrayOf(hotCol, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, (0.35f + softNorm * 0.35f).coerceIn(0.15f, 0.85f), 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(starX, starY, r, p)
            p.shader = null
            // Crisp 4-point optical star glint rays
            val rayLen = r * (0.75f + 0.35f * specBoost)
            val rayThick = max(2f, r * 0.085f)
            p.color = hotCol
            canvas.save()
            canvas.translate(starX, starY)
            canvas.rotate(shining.angle.toFloat())
            val starPath = sc.auxPath
            starPath.reset()
            starPath.moveTo(0f, -rayLen)
            starPath.lineTo(rayThick, -rayThick)
            starPath.lineTo(rayLen, 0f)
            starPath.lineTo(rayThick, rayThick)
            starPath.lineTo(0f, rayLen)
            starPath.lineTo(-rayThick, rayThick)
            starPath.lineTo(-rayLen, 0f)
            starPath.lineTo(-rayThick, -rayThick)
            starPath.close()
            canvas.drawPath(starPath, p)
            canvas.restore()
            if (isGrad) {
                p.shader = ShapePathBuilder.createShader(resolvedGrad, left, top, width, height)
                p.xfermode = sc.srcInXfermode
                canvas.drawRect(left, top, right, bottom, p)
                p.xfermode = null
            }
        }
        ShiningStyle.TOP_EDGE_GLEAM,
        ShiningStyle.BOTTOM_EDGE_GLEAM -> {
            val isTop = shining.style == ShiningStyle.TOP_EDGE_GLEAM
            val edgeY = if (isTop) {
                top + height * (0.08f + softNorm * 0.14f)
            } else {
                bottom - height * (0.08f + softNorm * 0.14f)
            }
            val streakH = max(4f, height * (0.14f + (shining.width.coerceIn(8, 100) / 100f) * 0.34f))
            val gleamX = left + width * (0.14f + (shining.position.coerceIn(0, 100) / 100f) * 0.72f)
            val coreBand = Color.argb(((210f + 45f * specBoost) * op).roundToInt().coerceIn(0, 255), 255, 255, 255)
            // Soft vertical luminous edge rim
            p.shader = LinearGradient(
                cx, if (isTop) top else bottom,
                cx, if (isTop) top + streakH else bottom - streakH,
                intArrayOf(coreBand, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, (0.28f + softNorm * 0.32f).coerceIn(0.18f, 0.72f), 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(left, top, right, bottom, p)
            // Tapered horizontal high-impact specular gleam along the edge
            val gleamHalfW = max(20f, width * (0.22f + (shining.width.coerceIn(8, 100) / 100f) * 0.42f))
            val gleamHalfH = max(3f, streakH * (0.18f + softNorm * 0.22f))
            canvas.save()
            canvas.translate(gleamX, edgeY)
            canvas.scale(gleamHalfW, gleamHalfH)
            p.shader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(Color.argb((255f * op).roundToInt().coerceIn(0, 255), 255, 255, 255), hotCol, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, 0.22f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(0f, 0f, 1f, p)
            canvas.restore()
            if (specBoost > 0.2f) {
                val starLen = max(10f, min(width, height) * (0.20f + specBoost * 0.25f))
                val starThick = max(1.4f, starLen * 0.08f)
                p.shader = null
                p.color = Color.argb((240f * specBoost * op).roundToInt().coerceIn(0, 255), 255, 255, 255)
                canvas.save()
                canvas.translate(gleamX, edgeY)
                val spPath = sc.auxPath
                spPath.reset()
                spPath.moveTo(0f, -starLen * 0.72f)
                spPath.lineTo(starThick, -starThick)
                spPath.lineTo(starLen * 1.45f, 0f)
                spPath.lineTo(starThick, starThick)
                spPath.lineTo(0f, starLen * 0.72f)
                spPath.lineTo(-starThick, starThick)
                spPath.lineTo(-starLen * 1.45f, 0f)
                spPath.lineTo(-starThick, -starThick)
                spPath.close()
                canvas.drawPath(spPath, p)
                canvas.restore()
            }
            if (isGrad) {
                p.shader = ShapePathBuilder.createShader(resolvedGrad, left, top, width, height)
                p.xfermode = sc.srcInXfermode
                p.alpha = (235f * op).roundToInt().coerceIn(0, 255)
                canvas.drawRect(left, top, right, bottom, p)
                p.xfermode = null
            }
        }
        ShiningStyle.EDGE_DUAL_STREAK -> {
            val bandH = max(5f, height * (0.14f + (shining.width.coerceIn(8, 100) / 100f) * 0.24f))
            val coreBand = Color.argb(((205f + 50f * specBoost) * op).roundToInt().coerceIn(0, 255), 255, 255, 255)
            val softStop = (0.25f + softNorm * 0.35f).coerceIn(0.15f, 0.7f)
            // Crisp top metallic specular rim
            p.shader = LinearGradient(
                cx, top, cx, top + bandH,
                intArrayOf(coreBand, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, softStop, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(left, top, right, top + bandH, p)
            // Crisp bottom specular rim
            p.shader = LinearGradient(
                cx, bottom, cx, bottom - bandH,
                intArrayOf(coreBand, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, softStop, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(left, bottom - bandH, right, bottom, p)
            // Subtle diagonal metallic sweep bridging top and bottom
            val subCol = Color.argb((125f * op).roundToInt().coerceIn(0, 255), Color.red(coreWhite), Color.green(coreWhite), Color.blue(coreWhite))
            p.shader = LinearGradient(
                beamCx - dx * halfSpan * 0.7f, beamCy - dy * halfSpan * 0.7f,
                beamCx + dx * halfSpan * 0.7f, beamCy + dy * halfSpan * 0.7f,
                intArrayOf(Color.TRANSPARENT, subCol, Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(left, top, right, bottom, p)
            // Dual opposite edge gleam dots
            val posFrac = (shining.position.coerceIn(0, 100) / 100f)
            val topGx = left + width * (0.18f + posFrac * 0.64f)
            val botGx = right - width * (0.18f + posFrac * 0.64f)
            val gxHalfW = max(16f, width * 0.24f)
            val gxHalfH = max(3f, bandH * 0.32f)
            for ((gx, gy) in arrayOf(topGx to (top + bandH * 0.18f), botGx to (bottom - bandH * 0.18f))) {
                canvas.save()
                canvas.translate(gx, gy)
                canvas.scale(gxHalfW, gxHalfH)
                p.shader = RadialGradient(
                    0f, 0f, 1f,
                    intArrayOf(coreBand, glowCol, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(0f, 0f, 1f, p)
                canvas.restore()
            }
            if (isGrad) {
                p.shader = ShapePathBuilder.createShader(resolvedGrad, left, top, width, height)
                p.xfermode = sc.srcInXfermode
                canvas.drawRect(left, top, right, bottom, p)
                p.xfermode = null
            }
        }
        ShiningStyle.ANAMORPHIC_FLARE -> {
            val flareX = left + width * (0.15f + (shining.position.coerceIn(0, 100) / 100f) * 0.70f)
            val flareY = top + height * (0.22f + 0.56f * ((1f + sin(rad)) * 0.5f))
            val streakHalfW = max(24f, width * (0.38f + (shining.width.coerceIn(8, 100) / 100f) * 0.55f))
            val streakHalfH = max(3f, height * (0.045f + softNorm * 0.085f))
            val pureCore = Color.argb((255f * op).roundToInt().coerceIn(0, 255), 255, 255, 255)
            // Wide horizontal anamorphic glow streak
            canvas.save()
            canvas.translate(flareX, flareY)
            canvas.rotate((shining.angle - 38).toFloat() * 0.35f)
            canvas.scale(streakHalfW, streakHalfH * 1.9f)
            p.shader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(pureCore, hotCol, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, 0.18f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(0f, 0f, 1f, p)
            canvas.restore()
            // Razor-thin hot white inner filament
            canvas.save()
            canvas.translate(flareX, flareY)
            canvas.rotate((shining.angle - 38).toFloat() * 0.35f)
            canvas.scale(streakHalfW * 0.88f, max(1.8f, streakHalfH * 0.42f))
            p.shader = RadialGradient(
                0f, 0f, 1f,
                intArrayOf(pureCore, pureCore, Color.TRANSPARENT),
                floatArrayOf(0f, 0.32f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(0f, 0f, 1f, p)
            canvas.restore()
            // Compact vertical optical bloom
            val coreR = max(8f, min(width, height) * (0.16f + specBoost * 0.18f))
            p.shader = RadialGradient(
                flareX, flareY, coreR,
                intArrayOf(pureCore, glowCol, Color.TRANSPARENT),
                floatArrayOf(0f, 0.35f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(flareX, flareY, coreR, p)
            if (isGrad) {
                p.shader = ShapePathBuilder.createShader(resolvedGrad, left, top, width, height)
                p.xfermode = sc.srcInXfermode
                canvas.drawRect(left, top, right, bottom, p)
                p.xfermode = null
            }
        }
        ShiningStyle.SATIN_SHEEN -> {
            val sheenSpan = diag * 0.72f
            val midX = beamCx - dx * sheenSpan * 0.12f
            val midY = beamCy - dy * sheenSpan * 0.12f
            val lowCol = Color.argb((70f * op).roundToInt().coerceIn(0, 255), Color.red(glowCol), Color.green(glowCol), Color.blue(glowCol))
            p.shader = LinearGradient(
                midX - dx * sheenSpan, midY - dy * sheenSpan,
                midX + dx * sheenSpan, midY + dy * sheenSpan,
                intArrayOf(Color.TRANSPARENT, lowCol, hotCol, lowCol, Color.TRANSPARENT),
                floatArrayOf(0f, 0.25f, 0.52f, 0.82f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(left, top, right, bottom, p)
            if (isGrad) {
                p.shader = ShapePathBuilder.createShader(resolvedGrad, left, top, width, height)
                p.xfermode = sc.srcInXfermode
                canvas.drawRect(left, top, right, bottom, p)
                p.xfermode = null
            }
        }
    }

    // Specular hot glint dot along the main sweep ridge when specularBoost > 15%
    if ((shining.style == ShiningStyle.SWEEP || shining.style == ShiningStyle.DUAL_BEAM || shining.style == ShiningStyle.SATIN_SHEEN) && specBoost > 0.15f) {
        val glintR = max(6f, halfSpan * 0.28f)
        val gx = beamCx.coerceIn(left + width * 0.12f, right - width * 0.12f)
        val gy = beamCy.coerceIn(top + height * 0.12f, bottom - height * 0.12f)
        p.shader = RadialGradient(
            gx, gy, glintR,
            intArrayOf(Color.argb((190f * specBoost * op).roundToInt().coerceIn(0, 255), 255, 255, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(gx, gy, glintR, p)
    }

    p.shader = null
    p.xfermode = null
    canvas.restoreToCount(saveLayerId)
}

internal fun ShadowAndEmbossRenderer.renderLayerRelightImpl(
        canvas: Canvas,
        relight: RelightConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        sc: RenderScratch
    ) {
    RelightEngine.render(canvas, relight, left, top, width, height, alphaFactor, autoSeedColor, sc)
}

internal fun ShadowAndEmbossRenderer.getOrBuildContourRimLightImpl(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        angleDeg: Int,
        widthPxScaled: Float,
        softnessPct: Int,
        coveragePct: Int,
        intensityPct: Int,
        haloPxScaled: Float
    ): Pair<Bitmap, Int> {
    val fullKey = "$key|rim|a$angleDeg|w${(widthPxScaled * 2f).roundToInt()}|s$softnessPct|c$coveragePct|i$intensityPct|h${(haloPxScaled * 2f).roundToInt()}|p$pad"
    RenderPools.contourMaskCache.get(fullKey)?.takeIf { !it.isRecycled }?.let { cached ->
        val inferredPad = ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
        return cached to inferredPad
    }

    val isExporting = (RenderPools.exportRenderMaxDim.get() ?: 0) > 0
    val silMax = max(silAlphaBmp.width, silAlphaBmp.height)
    if (!isExporting && silMax > 720) {
        val fastKey = "$fullKey|fast512"
        if (!RenderCacheManager.isInteractiveDrag) {
            val taskKey = "crim|$fullKey"
            if (!RenderCacheManager.isTaskInFlight(taskKey)) {
                val silCopy = runCatching {
                    silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                }.getOrNull()
                if (silCopy != null) {
                    RenderCacheManager.submitAsyncTask(taskKey) {
                        try {
                            if (RenderPools.contourMaskCache.get(fullKey)?.isRecycled == false) return@submitAsyncTask
                            val origAlpha = extractSilhouetteAlphaArray(silCopy)
                            val res = ContourMaskMath.computeContourRimLightAlpha(
                                origAlpha, silCopy.width, silCopy.height, pad,
                                angleDeg, widthPxScaled, softnessPct, coveragePct, intensityPct, haloPxScaled
                            )
                            val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                            RenderPools.contourMaskCache.put(fullKey, outAlpha)
                        } finally {
                            if (!silCopy.isRecycled) silCopy.recycle()
                        }
                    }
                }
            }
            RenderPools.usedAsyncFallback.set(true)
        }
        RenderPools.contourMaskCache.get(fastKey)?.takeIf { !it.isRecycled }?.let { cached ->
            val inferredPad = ((cached.width - silAlphaBmp.width) / 2).coerceAtLeast(pad)
            return cached to inferredPad
        }
        val ratio = min(1f, 512f / silMax.toFloat())
        val fw = max(4, (silAlphaBmp.width * ratio).roundToInt())
        val fh = max(4, (silAlphaBmp.height * ratio).roundToInt())
        val smallBmp = Bitmap.createScaledBitmap(silAlphaBmp, fw, fh, true)
        val fastPad = (pad * ratio).roundToInt().coerceIn(2, 120)
        val origAlpha = extractSilhouetteAlphaArray(smallBmp)
        if (smallBmp !== silAlphaBmp && !smallBmp.isRecycled) smallBmp.recycle()
        val res = ContourMaskMath.computeContourRimLightAlpha(
            origAlpha, fw, fh, fastPad, angleDeg,
            widthPxScaled * ratio, softnessPct, coveragePct, intensityPct, haloPxScaled * ratio
        )
        val smallOut = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
        val targetPad = (res.pad / ratio).roundToInt().coerceAtLeast(2)
        val upscaled = Bitmap.createScaledBitmap(
            smallOut,
            (silAlphaBmp.width + targetPad * 2).coerceAtLeast(4),
            (silAlphaBmp.height + targetPad * 2).coerceAtLeast(4),
            true
        )
        if (upscaled !== smallOut && !smallOut.isRecycled) smallOut.recycle()
        RenderPools.contourMaskCache.put(fastKey, upscaled)
        return upscaled to targetPad
    }

    val origAlpha = extractSilhouetteAlphaArray(silAlphaBmp)
    val res = ContourMaskMath.computeContourRimLightAlpha(
        origAlpha, silAlphaBmp.width, silAlphaBmp.height, pad,
        angleDeg, widthPxScaled, softnessPct, coveragePct, intensityPct, haloPxScaled
    )
    val outAlpha = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
    RenderPools.contourMaskCache.put(fullKey, outAlpha)
    return outAlpha to res.pad
}

internal fun ShadowAndEmbossRenderer.renderLayerRimLightImpl(
        canvas: Canvas,
        rimLight: RimLightConfig,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silScale: Float,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) {
    if (!rimLight.enabled || silAlphaBmp == null || silAlphaBmp.isRecycled) return
    val op = (rimLight.opacity.coerceIn(0, 100) / 100f) * alphaFactor
    if (op <= 0.005f) return

    val widthPxWorld = (2.5f + (rimLight.width.coerceIn(4, 100) / 100f) * max(18f, min(boxW, boxH) * 0.12f))
    val haloPxWorld = if (rimLight.outerHalo > 0) (rimLight.outerHalo.coerceIn(0, 100) / 100f) * 26f else 0f
    val widthScaled = (widthPxWorld * silScale).coerceAtLeast(1.5f)
    val haloScaled = haloPxWorld * silScale
    val pad = ceil(haloScaled + 6f).toInt().coerceIn(4, 120)

    val (rimAlpha, actualPad) = getOrBuildContourRimLight(
        key = silKey,
        silAlphaBmp = silAlphaBmp,
        pad = pad,
        angleDeg = rimLight.angle,
        widthPxScaled = widthScaled,
        softnessPct = rimLight.softness,
        coveragePct = rimLight.coverage,
        intensityPct = rimLight.intensity,
        haloPxScaled = haloScaled
    )
    val padWorld = actualPad / silScale.coerceAtLeast(0.05f)
    sc.auxRectF.set(boxLeft - padWorld, boxTop - padWorld, boxLeft + boxW + padWorld, boxTop + boxH + padWorld)
    val (isGrad, solidCol, gradFill) = resolveRimStyle(rimLight, autoSeedColor, autoSeedGradient)
    val mainA = (255f * op).roundToInt().coerceIn(0, 255)

    if (isGrad) {
        val saved = canvas.saveLayer(sc.auxRectF, null)
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = Color.argb(mainA, 255, 255, 255)
        canvas.drawBitmap(rimAlpha, null, sc.auxRectF, sp)

        val gp = sc.paint
        gp.reset()
        gp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        gp.style = Paint.Style.FILL
        gp.shader = ShapePathBuilder.createShader(gradFill, boxLeft, boxTop, boxW, boxH)
        gp.xfermode = sc.srcInXfermode
        canvas.drawRect(sc.auxRectF, gp)
        gp.shader = null
        gp.xfermode = null
        canvas.restoreToCount(saved)
    } else {
        val sp = sc.bitmapPaint
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sp.color = multiplyAlpha(solidCol, op)
        canvas.drawBitmap(rimAlpha, null, sc.auxRectF, sp)
        // Crisp specular core edge punch
        val hotRimCol = blendColors(solidCol, Color.WHITE, 0.55f)
        sp.color = multiplyAlpha(hotRimCol, (op * 0.45f).coerceIn(0f, 1f))
        canvas.drawBitmap(rimAlpha, null, sc.auxRectF, sp)
    }
}

/**
 * Captures a vector/text foreground draw lambda into a pooled/cached bitmap when Lightroom
 * ColorGradingConfig is active so Shadows/Midtones/Highlights wheels, Temp/Tint, Vibrance,
 * and Fade apply pixel-accurately across solid, gradient, and textured Text & Shapes.
 */
internal fun ShadowAndEmbossRenderer.drawWithColorGradingImpl(
        canvas: Canvas,
        config: ColorGradingConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        cacheKeyPrefix: String,
        sc: RenderScratch,
        drawContent: (Canvas) -> Unit
    ) {
    if (!config.hasEffectiveAdjustments() || width <= 1f || height <= 1f) {
        drawContent(canvas)
        return
    }
    val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
    val zoom = RenderPools.effectiveRenderZoom()
    val maxDim = if (exportDim > 0) exportDim.toFloat().coerceIn(512f, 8192f) else (max(width, height) * zoom).coerceIn(128f, 3200f)
    val maxDimInt = maxDim.roundToInt().coerceIn(128, 8192)
    val scale = min(zoom, maxDim / max(width, height).coerceAtLeast(1f)).coerceAtLeast(0.1f)
    val bw = (width * scale).roundToInt().coerceIn(2, maxDimInt)
    val bh = (height * scale).roundToInt().coerceIn(2, maxDimInt)
    val raw = runCatching { Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888) }.getOrNull()
    if (raw == null) {
        drawContent(canvas)
        return
    }
    var graded: Bitmap? = null
    try {
        val c = Canvas(raw)
        c.scale(bw.toFloat() / width, bh.toFloat() / height)
        c.translate(-left, -top)
        drawContent(c)
        graded = BlurEngine.applyColorGradingDirect(raw, config, maxWorkDim = max(bw, bh))
        val bp = sc.bitmapPaint
        bp.reset()
        bp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        sc.rectF.set(left, top, left + width, top + height)
        canvas.drawBitmap(graded, null, sc.rectF, bp)
    } finally {
        val gBmp = graded
        if (gBmp != null && gBmp !== raw && !gBmp.isRecycled) gBmp.recycle()
        if (!raw.isRecycled) raw.recycle()
    }
}
