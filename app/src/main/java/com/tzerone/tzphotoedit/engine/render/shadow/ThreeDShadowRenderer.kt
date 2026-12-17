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
import com.tzerone.tzphotoedit.engine.render.ShadowAndEmbossRenderer.ExtrudeMaskPick

internal fun ShadowAndEmbossRenderer.resolveEffectiveThreeDShadowImpl(
        tdShadow: ThreeDShadowConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): ThreeDShadowConfig {
    if (!tdShadow.colorAuto) return tdShadow
    if (tdShadow.preset == ThreeDShadowPreset.ATTACHED) {
        return tdShadow.copy(
            isGradient = false,
            color = Color.argb(Color.alpha(autoSeedColor).coerceAtLeast(215), 20, 24, 33)
        )
    }
    return if (autoSeedGradient != null) {
        tdShadow.copy(
            isGradient = true,
            gradient = RenderPools.deriveAutoShadowGradient(autoSeedGradient)
        )
    } else {
        tdShadow.copy(
            isGradient = false,
            color = RenderPools.deriveAutoShadowColor(autoSeedColor)
        )
    }
}

internal fun ShadowAndEmbossRenderer.renderThreeDShadowWithPresetImpl(
        canvas: Canvas,
        halfW: Float,
        halfH: Float,
        tdShadow: ThreeDShadowConfig,
        threeDDepth: Int,
        threeDAngle: Int,
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silLeft: Float,
        silTop: Float,
        silRight: Float,
        silBottom: Float,
        focalDistance: Float,
        alphaFactor: Float,
        sc: RenderScratch,
        isPerspective: Boolean = true,
    autoSeedColor: Int = Color.parseColor("#252B36"),
    autoSeedGradient: GradientFill? = null
) {
    if (!tdShadow.enabled) return
    val op = (tdShadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
    if (op <= 0.005f) return

    val effShadow = resolveEffectiveThreeDShadow(tdShadow, autoSeedColor, autoSeedGradient)

    when (effShadow.preset) {
        ThreeDShadowPreset.FLOOR_LINE -> {
            val cosZ = abs(kotlin.math.cos(rotZDeg * PI / 180.0)).toFloat()
            val sinZ = abs(sin(rotZDeg * PI / 180.0)).toFloat()
            val effHalfW = (halfW * cosZ + halfH * sinZ).coerceAtLeast(14f)
            val effHalfH = (halfW * sinZ + halfH * cosZ).coerceAtLeast(10f)
            val cosY = abs(kotlin.math.cos(rotYDeg * PI / 180.0)).toFloat()
            val tiltShiftX = -sin(rotYDeg * PI / 180.0).toFloat() * effHalfW * 0.16f
            val floorHalfW = (effHalfW * (0.42f + 0.58f * cosY)).coerceAtLeast(14f)
            canvas.save()
            canvas.translate(effShadow.offsetX + tiltShiftX, 0f)
            renderThreeDShadow(canvas, floorHalfW, effHalfH, effShadow, alphaFactor, sc)
            canvas.restore()
        }

        ThreeDShadowPreset.ATTACHED -> {
            if (silAlphaBmp == null || silAlphaBmp.isRecycled) {
                canvas.save()
                canvas.translate(effShadow.offsetX, 0f)
                renderThreeDShadow(canvas, halfW, halfH, effShadow, alphaFactor, sc)
                canvas.restore()
                return
            }
            val worldW = (silRight - silLeft).coerceAtLeast(1f)
            val worldH = (silBottom - silTop).coerceAtLeast(1f)
            val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
            val isExporting = exportDim > 0
            val capDim = when {
                isExporting -> exportDim.toFloat().coerceIn(1440f, 3200f)
                RenderCacheManager.isInteractiveDrag -> 360f
                else -> 1280f
            }
            val silMax = max(silAlphaBmp.width, silAlphaBmp.height).coerceAtLeast(1)
            val workRatio = min(1f, capDim / silMax.toFloat())
            val ww = max(4, (silAlphaBmp.width * workRatio).roundToInt())
            val wh = max(4, (silAlphaBmp.height * workRatio).roundToInt())

            var workBmpCache: Bitmap? = null
            var cachedOrigAlpha: IntArray? = null
            fun obtainWorkAlpha(): IntArray {
                cachedOrigAlpha?.let { return it }
                val wb = workBmpCache ?: if (ww < silAlphaBmp.width - 1 || wh < silAlphaBmp.height - 1) {
                    Bitmap.createScaledBitmap(silAlphaBmp, ww, wh, true)
                } else {
                    silAlphaBmp
                }.also { workBmpCache = it }
                return extractSilhouetteAlphaArray(wb).also { cachedOrigAlpha = it }
            }

            try {
                val inkNorm: FloatArray? = if (silKey.isNotEmpty()) {
                    RenderPools.silhouetteInkCache.get(silKey) ?: run {
                        val alphaArr = obtainWorkAlpha()
                        val b = ContourMaskMath.findAlphaInkBounds(alphaArr, ww, wh, threshold = 8)
                        if (b != null) {
                            floatArrayOf(
                                b.minX.toFloat() / ww.toFloat(),
                                b.minY.toFloat() / wh.toFloat(),
                                (b.maxX + 1).toFloat() / ww.toFloat(),
                                (b.maxY + 1).toFloat() / wh.toFloat()
                            ).also { RenderPools.silhouetteInkCache.put(silKey, it) }
                        } else {
                            floatArrayOf(-1f, -1f, -1f, -1f).also { RenderPools.silhouetteInkCache.put(silKey, it) }
                        }
                    }
                } else {
                    val alphaArr = obtainWorkAlpha()
                    val b = ContourMaskMath.findAlphaInkBounds(alphaArr, ww, wh, threshold = 8)
                    if (b != null) {
                        floatArrayOf(
                            b.minX.toFloat() / ww.toFloat(),
                            b.minY.toFloat() / wh.toFloat(),
                            (b.maxX + 1).toFloat() / ww.toFloat(),
                            (b.maxY + 1).toFloat() / wh.toFloat()
                        )
                    } else null
                }
                if (inkNorm == null || inkNorm[0] < 0f) return

                val inkLeft = silLeft + inkNorm[0] * worldW
                val inkTop = silTop + inkNorm[1] * worldH
                val inkRight = silLeft + inkNorm[2] * worldW
                val inkBottom = silTop + inkNorm[3] * worldH
                val inkCenterX = (inkLeft + inkRight) * 0.5f
                val inkCenterY = (inkTop + inkBottom) * 0.5f
                val inkHalfW = ((inkRight - inkLeft) * 0.5f).coerceAtLeast(12f)
                val inkHalfH = ((inkBottom - inkTop) * 0.5f).coerceAtLeast(12f)

                val spec = ThreeDProjectionMath.computeGroundShadowSpec(
                    halfW = inkHalfW,
                    halfH = inkHalfH,
                    offsetX = effShadow.offsetX,
                    offsetY = effShadow.offsetY,
                    expandPct = effShadow.expand,
                    blur = effShadow.blur,
                    rotXDeg = rotXDeg,
                    rotYDeg = rotYDeg,
                    rotZDeg = rotZDeg,
                    extrudeAngleDeg = threeDAngle,
                    stretchPct = effShadow.stretch,
                    shadowAngleDeg = effShadow.shadowAngle
                )

                val hardNorm = effShadow.hardness.coerceIn(0, 100) / 100f
                val rawBlur = effShadow.blur.coerceAtLeast(0f)
                val hardBlurScale = (1.42f - hardNorm * 1.26f).coerceIn(0.16f, 1.42f)
                val blurWorld = if (rawBlur < 0.08f) 0f else rawBlur * 0.80f * hardBlurScale
                val workScaleX = ww.toFloat() / worldW
                val workScaleY = wh.toFloat() / worldH
                val colXLen = kotlin.math.hypot(spec.m00.toDouble(), spec.m10.toDouble()).toFloat().coerceIn(0.22f, 2.2f)
                val colYLen = kotlin.math.hypot(spec.m01.toDouble(), spec.m11.toDouble()).toFloat().coerceIn(0.18f, 2.2f)
                val blurPxX = if (blurWorld <= 0f) 0f else ((blurWorld / colXLen) * workScaleX).coerceIn(0f, 150f)
                val blurPxY = if (blurWorld <= 0f) 0f else ((blurWorld / colYLen) * workScaleY).coerceIn(0f, 220f)

                val attKey = if (silKey.isNotEmpty()) {
                    "$silKey|tda3|${ww}x$wh|bx${(blurPxX * 4f).roundToInt()}|by${(blurPxY * 4f).roundToInt()}|h${effShadow.hardness}"
                } else ""
                val cachedBmp = if (attKey.isNotEmpty()) RenderPools.contourMaskCache.get(attKey)?.takeIf { !it.isRecycled } else null
                val cachedPads = if (attKey.isNotEmpty()) RenderPools.attachedPadCache.get(attKey) else null

                val attachedBmp: Bitmap
                val pads: IntArray
                if (cachedBmp != null && cachedPads != null && cachedPads.size >= 4) {
                    attachedBmp = cachedBmp
                    pads = cachedPads
                } else {
                    val origAlpha = obtainWorkAlpha()
                    val inkMinYPx = (inkNorm[1] * wh).roundToInt().coerceIn(0, wh - 1)
                    val inkMaxYPx = (inkNorm[3] * wh).roundToInt().coerceIn(inkMinYPx, wh - 1)
                    val res = ContourMaskMath.computeAttachedShadowAlpha(
                        origAlpha = origAlpha,
                        sw = ww,
                        sh = wh,
                        blurX = blurPxX,
                        blurY = blurPxY,
                        hardnessPct = effShadow.hardness,
                        inkMinY = inkMinYPx,
                        inkMaxY = inkMaxYPx
                    )
                    attachedBmp = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                    pads = intArrayOf(res.padLeft, res.padTop, res.padRight, res.padBottom)
                    if (attKey.isNotEmpty()) {
                        RenderPools.contourMaskCache.put(attKey, attachedBmp)
                        RenderPools.attachedPadCache.put(attKey, pads)
                    }
                }

                val padWorldL = pads[0] / workScaleX.coerceAtLeast(0.002f)
                val padWorldT = pads[1] / workScaleY.coerceAtLeast(0.002f)
                val padWorldR = pads[2] / workScaleX.coerceAtLeast(0.002f)
                val padWorldB = pads[3] / workScaleY.coerceAtLeast(0.002f)
                val dl = silLeft - padWorldL
                val dt = silTop - padWorldT
                val dr = silRight + padWorldR
                val db = silBottom + padWorldB

                val groundedCast = ShadowConfig(
                    enabled = true,
                    color = effShadow.color,
                    isGradient = effShadow.isGradient,
                    gradient = effShadow.gradient,
                    opacity = effShadow.opacity,
                    blur = effShadow.blur,
                    spread = 0
                )
                val floorY = inkCenterY +
                    (inkBottom - inkCenterY) * abs(kotlin.math.cos(rotXDeg * PI / 180.0)).toFloat() +
                    sin(rotXDeg * PI / 180.0).toFloat() * inkHalfH * 0.10f

                canvas.save()
                canvas.translate(inkCenterX + spec.shiftX, floorY + effShadow.offsetY)
                if (spec.syncRotationDeg != 0f) canvas.rotate(spec.syncRotationDeg)
                sc.matrix3D.setValues(
                    floatArrayOf(
                        spec.m00, spec.m01, 0f,
                        spec.m10, spec.m11, 0f,
                        0f, 0f, 1f
                    )
                )
                canvas.concat(sc.matrix3D)
                canvas.translate(-inkCenterX, -inkBottom)
                drawMaskedDropShadowBitmap(canvas, attachedBmp, groundedCast, alphaFactor, dl, dt, dr, db, sc)
                canvas.restore()
            } finally {
                val wb = workBmpCache
                if (wb != null && wb !== silAlphaBmp && !wb.isRecycled) {
                    wb.recycle()
                }
            }
        }

        ThreeDShadowPreset.EXTRUDED_PROJECTION -> {
            if (silAlphaBmp == null || silAlphaBmp.isRecycled) {
                canvas.save()
                canvas.translate(effShadow.offsetX, 0f)
                renderThreeDShadow(canvas, halfW, halfH, effShadow, alphaFactor, sc)
                canvas.restore()
                return
            }
            val worldW = (silRight - silLeft).coerceAtLeast(1f)
            val silScaleX = silAlphaBmp.width / worldW
            val (dirWorldX, dirWorldY) = ThreeDProjectionMath.computeExtrudedShadowVector(
                depth = max(threeDDepth, 8),
                extrudeAngleDeg = threeDAngle,
                offsetX = effShadow.offsetX,
                offsetY = effShadow.offsetY,
                expandPct = effShadow.expand,
                rotXDeg = rotXDeg,
                rotYDeg = rotYDeg,
                stretchPct = effShadow.stretch
            )
            val rawDxPx = dirWorldX * silScaleX
            val rawDyPx = dirWorldY * silScaleX
            val rawBlurPx = if (effShadow.blur < 0.08f) 0f else (effShadow.blur * 0.60f * silScaleX).coerceIn(0f, 120f)
            val rawEstW = silAlphaBmp.width + abs(rawDxPx)
            val rawEstH = silAlphaBmp.height + abs(rawDyPx)

            fun buildAdaptiveExtrudeKey(capDim: Float): String {
                val wScale = min(1f, capDim / max(rawEstW, rawEstH).coerceAtLeast(1f))
                val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                val wh = max(4, (silAlphaBmp.height * wScale).roundToInt())
                val sx = silScaleX * (ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1))
                return "$silKey|tdex|${ww}x$wh|${(dirWorldX * sx * 2f).roundToInt()}|${(dirWorldY * sx * 2f).roundToInt()}|${(rawBlurPx * (ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1)) * 3f).roundToInt()}|h${effShadow.hardness}"
            }

            fun computeForCap(capDim: Float): Triple<Bitmap, Int, Int> {
                val wScale = min(1f, capDim / max(rawEstW, rawEstH).coerceAtLeast(1f))
                val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                val wh = max(4, (silAlphaBmp.height * wScale).roundToInt())
                val workBmp = if (ww < silAlphaBmp.width - 1 || wh < silAlphaBmp.height - 1) {
                    Bitmap.createScaledBitmap(silAlphaBmp, ww, wh, true)
                } else {
                    silAlphaBmp
                }
                val ratio = workBmp.width.toFloat() / silAlphaBmp.width.coerceAtLeast(1)
                val effScaleX = silScaleX * ratio
                val dxPx = dirWorldX * effScaleX
                val dyPx = dirWorldY * effScaleX
                val blurScaled = rawBlurPx * ratio
                val vecHypot = kotlin.math.hypot(dxPx.toDouble(), dyPx.toDouble()).toFloat()
                val stepCap = if (capDim <= 420f) 44 else if (capDim >= 1600f) 280 else 140
                val gaplessSteps = ceil(vecHypot * 1.15f).toInt().coerceIn(18, stepCap)
                val origAlpha = extractSilhouetteAlphaArray(workBmp)
                if (workBmp !== silAlphaBmp && !workBmp.isRecycled) {
                    workBmp.recycle()
                }
                val res = ContourMaskMath.computeExtrudedProjectionAlpha(
                    origAlpha = origAlpha,
                    sw = ww,
                    sh = wh,
                    dx = dxPx,
                    dy = dyPx,
                    blur = blurScaled,
                    hardnessPct = effShadow.hardness,
                    maxSteps = gaplessSteps
                )
                val built = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                return Triple(built, res.originX, res.originY)
            }

            val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
            val isExporting = exportDim > 0
            val settledCap = if (isExporting) {
                exportDim.toFloat().coerceIn(1600f, 4096f)
            } else if (rawBlurPx <= 0.6f) {
                960f
            } else {
                840f
            }
            val fastCap = 320f
            val settledKey = buildAdaptiveExtrudeKey(settledCap)
            val settledInfoKey = "$settledKey|meta"
            val fastKey = buildAdaptiveExtrudeKey(fastCap)
            val fastInfoKey = "$fastKey|meta"

            val cachedSettled = RenderPools.contourMaskCache.get(settledKey)?.takeIf { !it.isRecycled }
            val cachedFast = if (cachedSettled == null && !isExporting) {
                RenderPools.contourMaskCache.get(fastKey)?.takeIf { !it.isRecycled }
            } else null

            val picked: ExtrudeMaskPick? = when {
                cachedSettled != null -> {
                    val info = RenderPools.extrudedOriginCache.get(settledInfoKey)
                    val wScale = min(1f, settledCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                    val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                    ExtrudeMaskPick(cachedSettled, info?.first ?: 0, info?.second ?: 0, ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1))
                }
                isExporting -> {
                    val wScale = min(1f, settledCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                    val ww = max(4, (silAlphaBmp.width * wScale).roundToInt())
                    val ratio = ww.toFloat() / silAlphaBmp.width.coerceAtLeast(1)
                    val built = computeForCap(settledCap)
                    RenderPools.contourMaskCache.put(settledKey, built.first)
                    RenderPools.extrudedOriginCache.put(settledInfoKey, built.second to built.third)
                    ExtrudeMaskPick(built.first, built.second, built.third, ratio)
                }
                else -> {
                    RenderPools.usedAsyncFallback.set(true)
                    // Schedule high-res settled mask off UI thread
                    if (!RenderCacheManager.isTaskInFlight(settledKey)) {
                        val silCopy = runCatching {
                            silAlphaBmp.copy(silAlphaBmp.config ?: Bitmap.Config.ALPHA_8, false)
                        }.getOrNull()
                        if (silCopy != null) {
                            RenderCacheManager.submitAsyncTask(settledKey) {
                                try {
                                    if (RenderPools.contourMaskCache.get(settledKey)?.isRecycled == false) return@submitAsyncTask
                                    val wScale = min(1f, settledCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                                    val ww = max(4, (silCopy.width * wScale).roundToInt())
                                    val wh = max(4, (silCopy.height * wScale).roundToInt())
                                    val workBmp = if (ww < silCopy.width - 1 || wh < silCopy.height - 1) {
                                        Bitmap.createScaledBitmap(silCopy, ww, wh, true)
                                    } else {
                                        silCopy
                                    }
                                    val r = workBmp.width.toFloat() / silCopy.width.coerceAtLeast(1)
                                    val effSx = silScaleX * r
                                    val dxP = dirWorldX * effSx
                                    val dyP = dirWorldY * effSx
                                    val bS = rawBlurPx * r
                                    val vHyp = kotlin.math.hypot(dxP.toDouble(), dyP.toDouble()).toFloat()
                                    val gSteps = ceil(vHyp * 1.15f).toInt().coerceIn(18, 140)
                                    val origA = extractSilhouetteAlphaArray(workBmp)
                                    if (workBmp !== silCopy && !workBmp.isRecycled) workBmp.recycle()
                                    val res = ContourMaskMath.computeExtrudedProjectionAlpha(
                                        origAlpha = origA,
                                        sw = ww,
                                        sh = wh,
                                        dx = dxP,
                                        dy = dyP,
                                        blur = bS,
                                        hardnessPct = effShadow.hardness,
                                        maxSteps = gSteps
                                    )
                                    val fullBmp = alphaArrayToAlphaBitmap(res.alpha, res.width, res.height)
                                    RenderPools.contourMaskCache.put(settledKey, fullBmp)
                                    RenderPools.extrudedOriginCache.put(settledInfoKey, res.originX to res.originY)
                                } finally {
                                    if (!silCopy.isRecycled) silCopy.recycle()
                                }
                            }
                        }
                    }
                    if (cachedFast != null) {
                        val info = RenderPools.extrudedOriginCache.get(fastInfoKey)
                        val wScaleFast = min(1f, fastCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                        val wwFast = max(4, (silAlphaBmp.width * wScaleFast).roundToInt())
                        ExtrudeMaskPick(cachedFast, info?.first ?: 0, info?.second ?: 0, wwFast.toFloat() / silAlphaBmp.width.coerceAtLeast(1))
                    } else {
                        val wScaleFast = min(1f, fastCap / max(rawEstW, rawEstH).coerceAtLeast(1f))
                        val wwFast = max(4, (silAlphaBmp.width * wScaleFast).roundToInt())
                        val ratioFast = wwFast.toFloat() / silAlphaBmp.width.coerceAtLeast(1)
                        val builtFast = computeForCap(fastCap)
                        RenderPools.contourMaskCache.put(fastKey, builtFast.first)
                        RenderPools.extrudedOriginCache.put(fastInfoKey, builtFast.second to builtFast.third)
                        ExtrudeMaskPick(builtFast.first, builtFast.second, builtFast.third, ratioFast)
                    }
                }
            }

            val has3dTilt = (rotXDeg != 0f || rotYDeg != 0f || rotZDeg != 0f)
            val synth = ShadowConfig(
                enabled = true,
                color = effShadow.color,
                isGradient = effShadow.isGradient,
                gradient = effShadow.gradient,
                opacity = effShadow.opacity,
                blur = 0f,
                spread = 0
            )
            canvas.save()
            if (has3dTilt) {
                val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                    rotXDeg = rotXDeg,
                    rotYDeg = rotYDeg,
                    rotZDeg = rotZDeg,
                    offsetX = 0f,
                    offsetY = 0f,
                    offsetZ = max(threeDDepth, 8) * 1.15f,
                    focalDistance = focalDistance,
                    isPerspective = isPerspective
                )
                sc.matrix3D.setValues(matVals)
                canvas.concat(sc.matrix3D)
            }
            if (picked != null) {
                val invScale = 1f / (silScaleX * picked.ratio).coerceAtLeast(0.002f)
                val dl = silLeft - picked.ox * invScale
                val dt = silTop - picked.oy * invScale
                val dr = dl + picked.bmp.width * invScale
                val db = dt + picked.bmp.height * invScale
                drawMaskedDropShadowBitmap(canvas, picked.bmp, synth, alphaFactor, dl, dt, dr, db, sc)
            } else {
                // Batched zero-freeze preview stamps until async extruded projection mask finishes (single saveLayer for gradient)
                val previewSteps = 10
                val stepWeight = 1f / previewSteps
                if (synth.isGradient) {
                    val uL = min(silLeft, silLeft + dirWorldX) - 2f
                    val uT = min(silTop, silTop + dirWorldY) - 2f
                    val uR = max(silRight, silRight + dirWorldX) + 2f
                    val uB = max(silBottom, silBottom + dirWorldY) + 2f
                    val shLayer = canvas.saveLayer(uL, uT, uR, uB, null)
                    val sp = sc.bitmapPaint
                    sp.reset()
                    sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                    val baseOp = (synth.opacity.coerceIn(0, 100) / 100f) * alphaFactor
                    for (s in 1..previewSteps) {
                        val t = s.toFloat() / previewSteps
                        val ox = dirWorldX * t
                        val oy = dirWorldY * t
                        val stepA = (255f * baseOp * (1f - t * 0.58f) * (0.42f + stepWeight)).roundToInt().coerceIn(8, 255)
                        sp.color = Color.argb(stepA, 255, 255, 255)
                        sc.auxRectF.set(silLeft + ox, silTop + oy, silRight + ox, silBottom + oy)
                        canvas.drawBitmap(silAlphaBmp, null, sc.auxRectF, sp)
                    }
                    val gp = sc.paint
                    gp.reset()
                    gp.flags = Paint.ANTI_ALIAS_FLAG
                    gp.style = Paint.Style.FILL
                    gp.shader = ShapePathBuilder.createShader(synth.gradient, uL, uT, (uR - uL).coerceAtLeast(1f), (uB - uT).coerceAtLeast(1f))
                    gp.xfermode = sc.srcInXfermode
                    canvas.drawRect(uL, uT, uR, uB, gp)
                    gp.shader = null
                    gp.xfermode = null
                    canvas.restoreToCount(shLayer)
                } else {
                    val sp = sc.bitmapPaint
                    sp.reset()
                    sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                    for (s in 1..previewSteps) {
                        val t = s.toFloat() / previewSteps
                        val ox = dirWorldX * t
                        val oy = dirWorldY * t
                        val stepAlpha = alphaFactor * (1f - t * 0.58f) * (0.42f + stepWeight)
                        sp.color = RenderPools.shadowPaintColor(synth, stepAlpha.coerceIn(0.05f, 1f))
                        sc.auxRectF.set(silLeft + ox, silTop + oy, silRight + ox, silBottom + oy)
                        canvas.drawBitmap(silAlphaBmp, null, sc.auxRectF, sp)
                    }
                }
            }
            canvas.restore()
        }
    }
}

internal fun ShadowAndEmbossRenderer.renderThreeDShadowImpl(
        canvas: Canvas,
        halfW: Float,
        halfH: Float,
        tdShadow: ThreeDShadowConfig,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
    if (!tdShadow.enabled) return
    val op = (tdShadow.opacity.coerceIn(0, 100) / 100f) * alphaFactor
    if (op <= 0.005f) return

    val spec = FloorShadowMath.computeSpec(
        halfW = halfW,
        expandPct = tdShadow.expand,
        stretchPct = tdShadow.stretch,
        hardnessPct = tdShadow.hardness,
        blurRadius = tdShadow.blur,
        scalePct = tdShadow.floorScale
    )
    val cy = halfH + tdShadow.offsetY

    val p = sc.paint
    p.reset()
    p.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
    p.style = Paint.Style.FILL
    p.maskFilter = null

    val hasRot = kotlin.math.abs(tdShadow.floorRotation) > 0.01f
    if (hasRot) {
        canvas.save()
        canvas.rotate(tdShadow.floorRotation, 0f, cy)
    }
    try {
        // Crisp unblurred fill when Blur Radius is 0
        if (spec.rawBlur <= 0.01f) {
            val effOp = (op * spec.centerAlphaScale).coerceIn(0f, 1f)
            sc.auxRectF.set(-spec.baseRx, cy - spec.baseRy, spec.baseRx, cy + spec.baseRy)
            if (tdShadow.isGradient) {
                p.shader = ShapePathBuilder.createShader(
                    tdShadow.gradient,
                    -spec.baseRx,
                    cy - spec.baseRy,
                    spec.baseRx * 2f,
                    spec.baseRy * 2f
                )
                p.alpha = (255f * effOp).roundToInt().coerceIn(0, 255)
            } else {
                p.shader = null
                p.color = RenderPools.multiplyAlpha(tdShadow.color, effOp)
            }
            canvas.drawOval(sc.auxRectF, p)
            p.shader = null
            return
        }

        val table = FloorShadowMath.buildGradientStopTable(spec, transitionSteps = 11)
        val outerRx = spec.outerRx
        val outerRy = spec.outerRy
        sc.auxRectF.set(-outerRx, cy - outerRy, outerRx, cy + outerRy)

        if (tdShadow.isGradient) {
            val pad = 4f
            val saved = canvas.saveLayer(
                -outerRx - pad,
                cy - outerRy - pad,
                outerRx + pad,
                cy + outerRy + pad,
                null
            )
            p.shader = ShapePathBuilder.createShader(
                tdShadow.gradient,
                -outerRx,
                cy - outerRy,
                outerRx * 2f,
                outerRy * 2f
            )
            p.alpha = (255f * op).roundToInt().coerceIn(0, 255)
            canvas.drawOval(sc.auxRectF, p)

            val maskColors = IntArray(table.alphaScales.size) { idx ->
                val a = (255f * table.alphaScales[idx]).roundToInt().coerceIn(0, 255)
                Color.argb(a, 0, 0, 0)
            }
            val maskGrad = RadialGradient(
                0f,
                0f,
                1f,
                maskColors,
                table.positions,
                Shader.TileMode.CLAMP
            )
            sc.matrixShader.reset()
            sc.matrixShader.setScale(outerRx, outerRy)
            sc.matrixShader.postTranslate(0f, cy)
            maskGrad.setLocalMatrix(sc.matrixShader)
            p.shader = maskGrad
            p.alpha = 255
            p.xfermode = sc.dstInXfermode
            canvas.drawOval(sc.auxRectF, p)
            p.xfermode = null
            p.shader = null
            canvas.restoreToCount(saved)

            // Grounded studio contact AO core right beneath the object base
            val aoSeed = tdShadow.gradient.stops.firstOrNull()?.color ?: Color.BLACK
            val coreOp = (op * (0.20f + 0.12f * spec.hardNorm)).coerceIn(0f, 0.36f)
            if (coreOp > 0.01f) {
                val coreRx = (spec.baseRx * 0.62f).coerceAtLeast(6f)
                val coreRy = (spec.baseRy * 0.44f).coerceAtLeast(2.5f)
                val coreGrad = RadialGradient(
                    0f, 0f, 1f,
                    intArrayOf(
                        RenderPools.multiplyAlpha(aoSeed, coreOp),
                        RenderPools.multiplyAlpha(aoSeed, coreOp * 0.42f),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
                sc.matrixShader.reset()
                sc.matrixShader.setScale(coreRx, coreRy)
                sc.matrixShader.postTranslate(0f, cy)
                coreGrad.setLocalMatrix(sc.matrixShader)
                p.shader = coreGrad
                sc.auxRectF.set(-coreRx, cy - coreRy, coreRx, cy + coreRy)
                canvas.drawOval(sc.auxRectF, p)
                p.shader = null
            }
        } else {
            val gradColors = IntArray(table.alphaScales.size) { idx ->
                RenderPools.multiplyAlpha(tdShadow.color, op * table.alphaScales[idx])
            }
            val falloffGrad = RadialGradient(
                0f,
                0f,
                1f,
                gradColors,
                table.positions,
                Shader.TileMode.CLAMP
            )
            sc.matrixShader.reset()
            sc.matrixShader.setScale(outerRx, outerRy)
            sc.matrixShader.postTranslate(0f, cy)
            falloffGrad.setLocalMatrix(sc.matrixShader)
            p.shader = falloffGrad
            canvas.drawOval(sc.auxRectF, p)
            p.shader = null

            // Grounded studio contact AO core right beneath the object base
            val coreOp = (op * (0.20f + 0.12f * spec.hardNorm)).coerceIn(0f, 0.36f)
            if (coreOp > 0.01f) {
                val coreRx = (spec.baseRx * 0.62f).coerceAtLeast(6f)
                val coreRy = (spec.baseRy * 0.44f).coerceAtLeast(2.5f)
                val coreGrad = RadialGradient(
                    0f, 0f, 1f,
                    intArrayOf(
                        RenderPools.multiplyAlpha(tdShadow.color, coreOp),
                        RenderPools.multiplyAlpha(tdShadow.color, coreOp * 0.42f),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.48f, 1f),
                    Shader.TileMode.CLAMP
                )
                sc.matrixShader.reset()
                sc.matrixShader.setScale(coreRx, coreRy)
                sc.matrixShader.postTranslate(0f, cy)
                coreGrad.setLocalMatrix(sc.matrixShader)
                p.shader = coreGrad
                sc.auxRectF.set(-coreRx, cy - coreRy, coreRx, cy + coreRy)
                canvas.drawOval(sc.auxRectF, p)
                p.shader = null
            }
        }
    } finally {
        if (hasRot) {
            canvas.restore()
        }
    }
}

