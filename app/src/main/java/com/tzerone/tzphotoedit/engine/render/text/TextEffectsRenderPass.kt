package com.tzerone.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.RenderZoomTierMath
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.TextVectorRunSplitter
import com.tzerone.tzphotoedit.engine.ThreeDProjectionMath
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.TextLayer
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

internal fun TextLayerRenderer.renderTextLayerImpl(
        context: Context,
        canvas: Canvas,
        layer: TextLayer,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
    val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)
    val basePaint = sc.textPaint
    configureTextPaint(basePaint, context, layer, mainAlpha)
    val info = computeTextLayout(layer, basePaint, sc)
    val isCurved = layer.curve != 0
    val geom = if (!isCurved) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
    val canUsePureVectorFx = geom != null && !geom.vectorPath.isEmpty && geom.fallbackRuns.isEmpty()

    val geomBounds = geom?.bounds
    val effLeft = if (geomBounds != null && !geomBounds.isEmpty) min(info.effLeft, geomBounds.left) else info.effLeft
    val effTop = if (geomBounds != null && !geomBounds.isEmpty) min(info.effTop, geomBounds.top) else info.effTop
    val effRight = if (geomBounds != null && !geomBounds.isEmpty) max(info.effLeft + info.effW, geomBounds.right) else (info.effLeft + info.effW)
    val effBottom = if (geomBounds != null && !geomBounds.isEmpty) max(info.effTop + info.effH, geomBounds.bottom) else (info.effTop + info.effH)
    val effW = max(effRight - effLeft, info.effW)
    val effH = max(effBottom - effTop, info.effH)
    val maxLineW = info.maxLineW
    val totalTextH = info.totalTextH
    val padCenterShiftX = info.padCenterShiftX

    fun drawLinesOnCanvas(targetCanvas: Canvas, p: Paint, dx: Float = 0f, dy: Float = 0f) {
        drawLinesWithLayout(targetCanvas, layer, info, geom, p, sc, dx, dy)
    }

    val fillTypeEff = layer.effectiveFillType()
    val gradMinAlpha = if (fillTypeEff == FillType.GRADIENT) {
        layer.gradient.stops.minOfOrNull { Color.alpha(it.color) } ?: 255
    } else {
        255
    }
    val needStrokeKnockout = RenderZoomTierMath.shouldKnockoutTextStrokeInterior(
        fillOpacityPct = layer.fillOpacity,
        layerOpacityFactor = alphaFactor,
        hasTexture = layer.textureUri != null,
        isGradientFill = fillTypeEff == FillType.GRADIENT,
        fillColorAlpha = Color.alpha(layer.effectiveFillColor()),
        gradientMinStopAlpha = gradMinAlpha
    )

    fun saveClippedLayer(
        targetCanvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        paint: Paint?,
        expandMargin: Float = 0f
    ): Int {
        var sl = left
        var st = top
        var sr = right
        var sb = bottom
        if (targetCanvas.getClipBounds(sc.rect) && !sc.rect.isEmpty) {
            val pad = expandMargin.coerceAtLeast(4f)
            val cl = sc.rect.left - pad
            val ct = sc.rect.top - pad
            val cr = sc.rect.right + pad
            val cb = sc.rect.bottom + pad
            sl = max(sl, cl)
            st = max(st, ct)
            sr = min(sr, cr)
            sb = min(sb, cb)
        }
        if (sr <= sl || sb <= st) {
            return targetCanvas.save()
        }
        return targetCanvas.saveLayer(sl, st, sr, sb, paint)
    }

    fun drawOuterTextStroke(targetCanvas: Canvas, performKnockout: Boolean = needStrokeKnockout) {
        if (!layer.stroke.enabled || layer.stroke.width <= 0f) return
        val isGradStroke = layer.stroke.fillType == FillType.GRADIENT
        val layerStrokeAlpha = RenderZoomTierMath.computeStrokeLayerAlpha(
            strokeOpacityPct = layer.stroke.opacity,
            strokeColorAlpha = Color.alpha(layer.stroke.color),
            isGradientStroke = isGradStroke,
            layerOpacityFactor = alphaFactor
        )
        if (layerStrokeAlpha <= 0) return

        val blurPad = ceil(layer.stroke.blurRadius * 2.5f)
        val strokeMargin = layer.stroke.width * 1.45f + blurPad +
            if (isCurved) max(layer.fontSize * 0.75f, 24f) else 16f
        val needSaveLayer = performKnockout || layerStrokeAlpha < 255
        var strokeSaveId = -1
        if (needSaveLayer) {
            val layerPaint = sc.auxPaint
            layerPaint.reset()
            layerPaint.flags = Paint.ANTI_ALIAS_FLAG
            layerPaint.alpha = layerStrokeAlpha
            strokeSaveId = saveClippedLayer(
                targetCanvas,
                effLeft - strokeMargin,
                effTop - strokeMargin,
                effRight + strokeMargin,
                effBottom + strokeMargin,
                layerPaint,
                expandMargin = blurPad + layer.stroke.width * 0.6f + 8f
            )
        }

        val strokePaint = sc.auxTextPaint
        configureTextPaint(strokePaint, context, layer, 255)
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeCap = when (layer.stroke.resolvedCapStyle()) {
            0 -> Paint.Cap.BUTT
            2 -> Paint.Cap.SQUARE
            else -> Paint.Cap.ROUND
        }
        strokePaint.strokeJoin = when (layer.stroke.joinStyle) {
            1 -> Paint.Join.BEVEL
            2 -> Paint.Join.MITER
            else -> Paint.Join.ROUND
        }
        strokePaint.strokeMiter = layer.stroke.miterLimit.coerceIn(1f, 100f)
        strokePaint.strokeWidth = layer.stroke.width
        strokePaint.pathEffect = if (layer.stroke.dashPattern.isNotEmpty()) {
            val intervals = if (layer.stroke.dashPattern.size == 1) {
                floatArrayOf(layer.stroke.dashPattern[0], layer.stroke.dashPattern[0])
            } else {
                layer.stroke.dashPattern.toFloatArray()
            }
            android.graphics.DashPathEffect(intervals, layer.stroke.dashPhase.coerceAtLeast(0f))
        } else null
        strokePaint.maskFilter = if (layer.stroke.blurRadius > 0.5f) {
            BlurMaskFilter(layer.stroke.blurRadius.coerceIn(1f, 60f), BlurMaskFilter.Blur.NORMAL)
        } else null
        if (isGradStroke) {
            strokePaint.shader = ShapePathBuilder.createShader(
                layer.stroke.gradient,
                info.effLeft,
                info.effTop,
                info.effW,
                info.effH
            )
            strokePaint.alpha = 255
        } else {
            strokePaint.shader = null
            strokePaint.color = (layer.stroke.color and 0x00FFFFFF) or (0xFF shl 24)
        }
        drawLinesOnCanvas(targetCanvas, strokePaint)
        strokePaint.pathEffect = null
        strokePaint.maskFilter = null
        strokePaint.shader = null

        if (performKnockout) {
            val knockoutPaint = sc.auxTextPaint
            configureTextPaint(knockoutPaint, context, layer, 255)
            knockoutPaint.style = Paint.Style.FILL
            knockoutPaint.color = Color.BLACK
            knockoutPaint.shader = null
            knockoutPaint.maskFilter = null
            knockoutPaint.xfermode = sc.dstOutXfermode
            drawLinesOnCanvas(targetCanvas, knockoutPaint)
            knockoutPaint.xfermode = null
        }

        if (strokeSaveId >= 0) {
            targetCanvas.restoreToCount(strokeSaveId)
        }
    }

    // Build/fetch cached text silhouette ONLY when Emboss, Preset 3D Shadow, or non-vector fallback Inner Shadow/Spread needs it
    val needsSpreadFallback = layer.shadow.enabled && layer.shadow.spread > 0 && !canUsePureVectorFx
    val needsInnerFallback = layer.innerShadow.enabled && !canUsePureVectorFx
    val needsPreset3DShadow = layer.threeDShadow.enabled && layer.threeDShadow.preset != ThreeDShadowPreset.FLOOR_LINE
    val needsTextSilhouette = (layer.emboss.enabled || needsInnerFallback || needsSpreadFallback || needsPreset3DShadow || layer.glow.enabled || layer.rimLight.enabled) && effW > 1f && effH > 1f
    val autoSeedGrad = if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
    val autoSeedColor = layer.effectiveFillColor()
    var boxLeft = effLeft
    var boxTop = effTop
    var boxW = effW
    var boxH = effH
    var silScale = 1f
    var silKey = ""
    var textSilAlpha: Bitmap? = null

    if (needsTextSilhouette) {
        val extraPad = max(14f, layer.fontSize * 0.28f)
        boxLeft = effLeft - extraPad
        boxTop = effTop - extraPad
        boxW = effW + extraPad * 2f
        boxH = effH + extraPad * 2f
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val targetZoom = RenderPools.effectiveRenderZoom()
        val silMaxDim = when {
            exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
            else -> 3200f
        }
        silScale = min(targetZoom, silMaxDim / max(boxW, boxH).coerceAtLeast(1f))
        val silW = (boxW * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
        val silH = (boxH * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
        silKey = buildString(96) {
            append("txt_sil|").append(layer.text.hashCode())
            append('|').append(layer.fontName).append('|').append((layer.fontSize * 10f).roundToInt())
            append('|').append(if (layer.bold) 1 else 0).append(if (layer.italic) 1 else 0)
            append(if (layer.underline) 1 else 0).append(if (layer.strikethrough) 1 else 0)
            append('|').append((layer.letterSpacing * 100f).roundToInt())
            append('|').append((layer.lineSpacing * 100f).roundToInt())
            append('|').append(layer.align).append('|').append(layer.width.roundToInt())
            append('|').append(layer.curve)
            append('|').append(silW).append('x').append(silH)
        }
        textSilAlpha = RenderPools.contourMaskCache.get(silKey)?.takeIf { !it.isRecycled } ?: run {
            val argb = Bitmap.createBitmap(silW, silH, Bitmap.Config.ARGB_8888)
            val c = Canvas(argb)
            c.scale(silW.toFloat() / boxW, silH.toFloat() / boxH)
            c.translate(-boxLeft, -boxTop)
            val silPaint = sc.auxTextPaint
            configureTextPaint(silPaint, context, layer, 255)
            silPaint.color = Color.WHITE
            silPaint.shader = null
            drawLinesOnCanvas(c, silPaint)
            val extracted = argb.extractAlpha()
            if (!argb.isRecycled) argb.recycle()
            RenderPools.contourMaskCache.put(silKey, extracted)
            extracted
        }
    }

    val hw = layer.width.coerceAtLeast(1f) * 0.5f
    val hh = layer.height.coerceAtLeast(1f) * 0.5f
    val gcPad = max(24f, layer.fontSize * 0.45f) +
        (if (layer.stroke.enabled) layer.stroke.width * 1.6f + ceil(layer.stroke.blurRadius * 2.5f) + 12f else 0f) +
        (if (layer.shadow.enabled) ceil(layer.shadow.blur * 2.5f) + abs(layer.shadow.offsetX) + abs(layer.shadow.offsetY) + layer.shadow.spread + 16f else 0f) +
        (if (layer.threeD.enabled && layer.threeD.depth > 0) layer.threeD.depth * 1.5f + 16f else 0f) +
        (if (layer.threeDShadow.enabled) max(layer.width, layer.height) * 0.55f + layer.threeDShadow.blur * 2.2f + 24f else 0f) +
        (if (layer.glow.enabled) layer.glow.radius * 2.5f + 20f else 0f) +
        (if (layer.rimLight.enabled) 42f else 0f) +
        (if (isCurved) max(layer.width, layer.height) * 0.7f else 0f)
    val gcReflExtraB = if (layer.reflection.enabled) {
        layer.height * (layer.reflection.stretch.coerceIn(10, 300) / 100f) + max(0f, layer.reflection.offset) + 32f
    } else 0f
    val gcUvBounds = RectF(-hw, -hh, hw, hh)
    val gcSaveBounds = RectF(
        min(-hw, min(effLeft, boxLeft)) - gcPad,
        min(-hh, min(effTop, boxTop)) - gcPad,
        max(hw, max(effRight, boxLeft + boxW)) + gcPad,
        max(hh, max(effBottom, boxTop + boxH)) + gcPad + gcReflExtraB
    )
    com.tzerone.tzphotoedit.engine.GradientCropMath.drawWithGradientCrop(
        canvas = canvas,
        layerId = layer.id,
        cfg = layer.gradientCrop,
        localBounds = gcSaveBounds,
        interactive = com.tzerone.tzphotoedit.engine.RenderCacheManager.isInteractiveDrag,
        uvBounds = gcUvBounds
    ) {
    // 3D Shadow beneath text (Preset-aware: 3D Shape, Attached, Floor Line)
    if (layer.threeDShadow.enabled) {
        val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, layer.threeD.depth)
        val autoSeedGrad = if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
        canvas.save()
        canvas.translate(padCenterShiftX, 0f)
        ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
            canvas = canvas,
            halfW = max(effW * 0.5f, 16f),
            halfH = max(info.inkBottom, 12f),
            tdShadow = layer.threeDShadow,
            threeDDepth = if (layer.threeD.enabled) layer.threeD.depth else 10,
            threeDAngle = layer.threeD.angle,
            rotXDeg = layer.rotX,
            rotYDeg = layer.rotY,
            rotZDeg = 0f,
            silAlphaBmp = textSilAlpha,
            silKey = silKey,
            silLeft = boxLeft - padCenterShiftX,
            silTop = boxTop,
            silRight = boxLeft + boxW - padCenterShiftX,
            silBottom = boxTop + boxH,
            focalDistance = focal,
            alphaFactor = alphaFactor,
            sc = sc,
            isPerspective = (layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE),
            autoSeedColor = layer.effectiveFillColor(),
            autoSeedGradient = autoSeedGrad
        )
        canvas.restore()
    }

    // Optional Background box
    if (layer.background.enabled && !isCurved) {
        val bg = layer.background
        val bgScale = bg.size.coerceIn(0, 500) / 100f
        val bgCenterL = min(-maxLineW * 0.5f + info.blockShiftX, info.inkLeft)
        val bgCenterR = max(maxLineW * 0.5f + info.blockShiftX, info.inkRight)
        val bgRect = sc.rectF
        bgRect.set(
            bgCenterL - bg.padLeft * bgScale,
            info.inkTop - bg.padTop * bgScale,
            bgCenterR + bg.padRight * bgScale,
            info.inkBottom + bg.padBottom * bgScale
        )
        val bgPaint = sc.paint
        bgPaint.reset()
        bgPaint.flags = Paint.ANTI_ALIAS_FLAG
        if (bg.fillType == FillType.GRADIENT) {
            bgPaint.shader = ShapePathBuilder.createShader(bg.gradient, bgRect.left, bgRect.top, bgRect.width(), bgRect.height())
        } else {
            bgPaint.color = bg.color
        }
        bgPaint.alpha = mainAlpha
        canvas.drawRoundRect(bgRect, bg.radius, bg.radius, bgPaint)
        bgPaint.shader = null
    }

    // Reflection (flush 1:1 mirror at offset=0 & stretch=100, with smooth fade gradient & reverse toggle)
    if (layer.reflection.enabled) {
        val anchorBottomY = info.inkBottom
        val contentH = max(8f, anchorBottomY - info.inkTop)
        val reflGeom = ThreeDProjectionMath.computeReflectionGeometry(
            anchorBottomY = anchorBottomY,
            contentHeight = contentH,
            offset = layer.reflection.offset,
            stretchPct = layer.reflection.stretch
        )
        val profile = ThreeDProjectionMath.computeReflectionGradientProfile(
            opacityPct = layer.reflection.opacity,
            gradientPct = layer.reflection.gradient,
            reverse = layer.reflection.gradientReverse
        )
        val strokePad = if (layer.stroke.enabled) {
            layer.stroke.width * max(1.45f, abs(reflGeom.scaleY)) + ceil(layer.stroke.blurRadius * 2.5f) + 12f
        } else {
            8f
        }
        val reflBoxL = effLeft - strokePad
        val reflBoxR = effRight + strokePad
        val reflBoxT = min(reflGeom.topY, reflGeom.bottomY) - strokePad
        val reflBoxB = max(reflGeom.topY, reflGeom.bottomY) + strokePad

        val reflLayer = canvas.saveLayer(reflBoxL, reflBoxT, reflBoxR, reflBoxB, null)
        canvas.save()
        canvas.translate(0f, reflGeom.topY)
        canvas.scale(1f, reflGeom.scaleY)
        canvas.translate(0f, -anchorBottomY)
        drawOuterTextStroke(canvas)
        val reflFillAlpha = ((layer.fillOpacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
        if (reflFillAlpha > 0) {
            val rp = sc.auxTextPaint
            configureTextPaint(rp, context, layer, reflFillAlpha)
            applyTextFill(context, rp, layer, info.effLeft, info.effTop, info.effW, info.effH, reflFillAlpha, sc)
            drawLinesOnCanvas(canvas, rp)
            rp.shader = null
        }
        canvas.restore()

        val gp = sc.paint
        gp.reset()
        gp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        gp.style = Paint.Style.FILL
        val gradCols = IntArray(profile.alphas.size) { i ->
            Color.argb((profile.alphas[i] * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0)
        }
        gp.shader = LinearGradient(
            0f, reflGeom.topY,
            0f, max(reflGeom.topY + 1f, reflGeom.bottomY),
            gradCols,
            profile.positions,
            Shader.TileMode.CLAMP
        )
        gp.xfermode = sc.dstInXfermode
        canvas.drawRect(reflBoxL, reflBoxT, reflBoxR, reflBoxB, gp)
        gp.xfermode = null
        gp.shader = null
        canvas.restoreToCount(reflLayer)
    }

    // Outer Shadow / Glow (pure vector Path with Solid, Gradient, and Spread)
    if (layer.shadow.enabled) {
        if (layer.shadow.spread > 0 && !canUsePureVectorFx && textSilAlpha != null) {
            val blurScaled = (layer.shadow.blur * silScale).coerceAtLeast(0f)
            val pad = if (blurScaled > 0.5f) ceil(blurScaled * 2.2f).toInt().coerceIn(4, 160) else 4
            val shKey = "$silKey|sh|$pad|${(blurScaled * 4f).roundToInt()}"
            val (shadowAlphaBmp, actualPad) = ShadowAndEmbossRenderer.getOrBuildContourShadow(
                shKey, textSilAlpha, pad, blurScaled, layer.shadow.spread
            )
            val padWorld = actualPad / silScale
            ShadowAndEmbossRenderer.drawMaskedDropShadowBitmap(
                canvas = canvas,
                shadowAlphaBmp = shadowAlphaBmp,
                shadow = layer.shadow,
                alphaFactor = alphaFactor,
                drawLeft = boxLeft - padWorld + layer.shadow.offsetX,
                drawTop = boxTop - padWorld + layer.shadow.offsetY,
                drawRight = boxLeft + boxW + padWorld + layer.shadow.offsetX,
                drawBottom = boxTop + boxH + padWorld + layer.shadow.offsetY,
                sc = sc
            )
        } else {
            val sp = sc.auxTextPaint
            val shAlpha = ((layer.shadow.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
            configureTextPaint(sp, context, layer, shAlpha)
            val spreadPx = if (layer.shadow.spread > 0 && canUsePureVectorFx) {
                (layer.shadow.blur * 0.55f + 4.5f) * (layer.shadow.spread.coerceIn(0, 100) / 50f)
            } else 0f
            if (spreadPx > 0.5f) {
                sp.style = Paint.Style.FILL_AND_STROKE
                sp.strokeWidth = spreadPx * 2f
                sp.strokeJoin = Paint.Join.ROUND
                sp.strokeCap = Paint.Cap.ROUND
            } else {
                sp.style = Paint.Style.FILL
            }
            if (layer.shadow.isGradient) {
                sp.shader = ShapePathBuilder.createShader(
                    layer.shadow.gradient,
                    info.effLeft + layer.shadow.offsetX,
                    info.effTop + layer.shadow.offsetY,
                    info.effW,
                    info.effH
                )
            } else {
                sp.shader = null
                sp.color = RenderPools.shadowPaintColor(layer.shadow, alphaFactor)
            }
            sp.maskFilter = if (layer.shadow.blur > 0.5f) {
                BlurMaskFilter(layer.shadow.blur.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            } else null
            drawLinesOnCanvas(canvas, sp, layer.shadow.offsetX, layer.shadow.offsetY)
            sp.maskFilter = null
            sp.shader = null
        }
    }

    // 3D Extrusion with Perspective/Oblique projection, Auto/Color/Gradient depth, Simulate Lighting & adaptive drag stride
    if (layer.threeD.enabled && layer.threeD.depth > 0) {
        val autoUseGrad = layer.threeD.colorAuto && layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT
        val manualUseGrad = !layer.threeD.colorAuto && layer.threeD.fillType == FillType.GRADIENT
        val useGradDepth = autoUseGrad || manualUseGrad
        val baseExtrudeGrad = if (useGradDepth) {
            if (autoUseGrad) RenderPools.darkenGradient(layer.gradient, layer.threeD.darken) else layer.threeD.gradient
        } else null
        val baseExtrudeColor = if (layer.threeD.colorAuto) {
            RenderPools.darkenColor(layer.effectiveFillColor(), layer.threeD.darken / 100f)
        } else {
            layer.threeD.color
        }
        val tdPaint = sc.auxTextPaint
        configureTextPaint(tdPaint, context, layer, mainAlpha)
        tdPaint.shader = null
        val depth = layer.threeD.depth.coerceAtLeast(1)
        val stride = 1
        val isPersp = layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE
        val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
        val slices = ThreeDProjectionMath.computeExtrusionSlices(
            depth = depth,
            angleDeg = layer.threeD.angle,
            stride = stride,
            hasTilt3D = false,
            simulateLighting = layer.threeD.simulateLighting,
            lightAngleDeg = layer.threeD.lightAngle,
            lightIntensityPct = layer.threeD.lightIntensity,
            isPerspective = isPersp,
            focalDistance = focal
        )
        for (slice in slices) {
            if (baseExtrudeGrad != null) {
                val litGrad = if (layer.threeD.simulateLighting) {
                    RenderPools.modulateGradientBrightness(baseExtrudeGrad, slice.brightnessFactor)
                } else {
                    baseExtrudeGrad
                }
                tdPaint.shader = ShapePathBuilder.createShader(litGrad, info.effLeft, info.effTop, info.effW, info.effH)
                tdPaint.alpha = mainAlpha
            } else {
                tdPaint.shader = null
                val litCol = if (layer.threeD.simulateLighting) {
                    RenderPools.modulateRgbBrightness(baseExtrudeColor, slice.brightnessFactor)
                } else {
                    baseExtrudeColor
                }
                tdPaint.color = RenderPools.multiplyAlpha(litCol, alphaFactor)
            }
            canvas.save()
            canvas.translate(slice.offsetX, slice.offsetY)
            if (slice.scale != 1f) {
                canvas.scale(slice.scale, slice.scale)
            }
            drawLinesOnCanvas(canvas, tdPaint)
            canvas.restore()
        }
        tdPaint.shader = null
    }

    // Outer Glow (behind foreground stroke & fill)
    if (layer.glow.enabled && layer.glow.mode != GlowMode.INNER && textSilAlpha != null) {
        ShadowAndEmbossRenderer.renderLayerOuterGlow(
            canvas = canvas,
            glow = layer.glow,
            silAlphaBmp = textSilAlpha,
            silKey = silKey,
            silScale = silScale,
            boxLeft = boxLeft,
            boxTop = boxTop,
            boxW = boxW,
            boxH = boxH,
            alphaFactor = alphaFactor,
            autoSeedColor = autoSeedColor,
            autoSeedGradient = autoSeedGrad,
            sc = sc
        )
    }

    // Main Fill (+ Fill Opacity + Color Grading) + Sculpted Interior Bevel Emboss + Simulate Lighting + Inner Glow + Relight + Shining
    val fillFactor = layer.fillOpacity.coerceIn(0, 100) / 100f
    val fillAlphaFactor = alphaFactor * fillFactor
    val fillAlpha = (255f * fillAlphaFactor).roundToInt().coerceIn(0, 255)
    val useTextLighting = fillAlpha > 0 && ((layer.emboss.enabled && layer.emboss.simulateLighting) ||
        (layer.threeD.enabled && layer.threeD.simulateLighting))
    val hasFgColorGrade = fillAlpha > 0 && layer.colorGrading.hasEffectiveAdjustments()
    val hasInnerGlow = fillAlpha > 0 && layer.glow.enabled && layer.glow.mode != GlowMode.OUTER && textSilAlpha != null
    val hasRelight = fillAlpha > 0 && layer.relight.enabled
    val hasShining = fillAlpha > 0 && layer.shining.enabled
    val needFgSaveLayer = fillAlpha > 0 && ((layer.emboss.enabled && textSilAlpha != null) || useTextLighting || hasInnerGlow || hasRelight || hasShining)

    // When a stroke is active with translucent fill and no extra foreground SRC_ATOP effects,
    // composite stroke + fill inside one viewport-clipped layer using PorterDuff.Mode.SRC for the fill.
    // Skia computes (1 - a) * stroke + a * fill on anti-aliased boundary pixels, eliminating
    // background bleed-through halos and hairline seams across all zoom levels (up to 3200%).
    val useUnifiedSrcComposite = layer.stroke.enabled &&
        layer.stroke.width > 0f &&
        needStrokeKnockout &&
        fillAlpha > 0 &&
        !needFgSaveLayer &&
        !hasFgColorGrade

    if (!useUnifiedSrcComposite) {
        drawOuterTextStroke(canvas, performKnockout = needStrokeKnockout)
    }

    val saveL = min(boxLeft, effLeft) - 8f
    val saveT = min(boxTop, effTop) - 8f
    val saveR = max(boxLeft + boxW, effLeft + effW) + 8f
    val saveB = max(boxTop + boxH, effTop + effH) + 8f
    val fgSave = if (needFgSaveLayer) {
        saveClippedLayer(canvas, saveL, saveT, saveR, saveB, null, expandMargin = 12f)
    } else {
        canvas.save()
    }

    if (useUnifiedSrcComposite) {
        val blurPad = ceil(layer.stroke.blurRadius * 2.5f)
        val strokeMargin = layer.stroke.width * 1.45f + blurPad +
            if (isCurved) max(layer.fontSize * 0.75f, 24f) else 16f
        val unifiedSave = saveClippedLayer(
            canvas,
            effLeft - strokeMargin,
            effTop - strokeMargin,
            effRight + strokeMargin,
            effBottom + strokeMargin,
            null,
            expandMargin = blurPad + layer.stroke.width * 0.6f + 8f
        )
        drawOuterTextStroke(canvas, performKnockout = false)
        applyTextFill(context, basePaint, layer, info.effLeft, info.effTop, info.effW, info.effH, fillAlpha, sc)
        basePaint.xfermode = sc.srcXfermode
        drawLinesOnCanvas(canvas, basePaint)
        basePaint.xfermode = null
        basePaint.shader = null
        canvas.restoreToCount(unifiedSave)
    } else if (fillAlpha > 0) {
        if (hasFgColorGrade) {
            val cgLeft = effLeft - 6f
            val cgTop = effTop - 6f
            val cgW = effW + 12f
            val cgH = effH + 12f
            ShadowAndEmbossRenderer.drawWithColorGrading(
                canvas = canvas,
                config = layer.colorGrading,
                left = cgLeft,
                top = cgTop,
                width = cgW,
                height = cgH,
                cacheKeyPrefix = "txt_${layer.text.hashCode()}_${layer.fontName.hashCode()}_$fillAlpha",
                sc = sc
            ) { targetC ->
                applyTextFill(context, basePaint, layer, info.effLeft, info.effTop, info.effW, info.effH, fillAlpha, sc)
                drawLinesOnCanvas(targetC, basePaint)
                basePaint.shader = null
            }
        } else {
            applyTextFill(context, basePaint, layer, info.effLeft, info.effTop, info.effW, info.effH, fillAlpha, sc)
            drawLinesOnCanvas(canvas, basePaint)
            basePaint.shader = null
        }
    }

    if (fillAlpha > 0 && layer.emboss.enabled && textSilAlpha != null) {
        val reliefBmp = BlurEngine.applyAlphaBevelReliefCached(textSilAlpha, layer.emboss, "txt_${layer.text.hashCode()}")
        val bp = sc.bitmapPaint
        bp.reset()
        bp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
        bp.alpha = fillAlpha
        bp.xfermode = sc.srcAtopXfermode
        sc.rectF.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH)
        canvas.drawBitmap(reliefBmp, null, sc.rectF, bp)
        bp.xfermode = null
    }

    if (useTextLighting && effW > 4f && effH > 4f) {
        val only3dLighting = !(layer.emboss.enabled && layer.emboss.simulateLighting)
        val lAngle = if (only3dLighting) layer.threeD.lightAngle else layer.emboss.lightAngle
        val lStrength = if (only3dLighting) layer.threeD.lightIntensity / 100f else layer.emboss.intensity / 100f
        val lRad = lAngle * PI.toFloat() / 180f
        val span = max(effW, effH) * 0.6f
        val lx = cos(lRad) * span
        val ly = sin(lRad) * span
        val cx = effLeft + effW * 0.5f
        val cy = effTop + effH * 0.5f
        val boost = if (only3dLighting) 1.0f else 0.55f
        val hiA = (110f * lStrength * boost * fillAlphaFactor).roundToInt().coerceIn(0, 130)
        val hiMidA = (hiA * 0.42f).roundToInt().coerceIn(0, 130)
        val shA = (85f * lStrength * boost * fillAlphaFactor).roundToInt().coerceIn(0, 105)
        val shMidA = (shA * 0.42f).roundToInt().coerceIn(0, 105)
        val lp = sc.paint
        lp.reset()
        lp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        lp.style = Paint.Style.FILL
        lp.shader = LinearGradient(
            cx + lx, cy + ly, cx - lx, cy - ly,
            intArrayOf(
                Color.argb(hiA, 255, 255, 255),
                Color.argb(hiMidA, 255, 255, 255),
                Color.TRANSPARENT,
                Color.argb(shMidA, 0, 0, 0),
                Color.argb(shA, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
        lp.xfermode = sc.srcAtopXfermode
        canvas.drawRect(saveL, saveT, saveR, saveB, lp)
        lp.xfermode = null
        lp.shader = null
    }

    if (hasInnerGlow) {
        ShadowAndEmbossRenderer.renderLayerInnerGlow(
            canvas = canvas,
            glow = layer.glow,
            silAlphaBmp = textSilAlpha,
            silKey = silKey,
            silScale = silScale,
            boxLeft = boxLeft,
            boxTop = boxTop,
            boxW = boxW,
            boxH = boxH,
            alphaFactor = fillAlphaFactor,
            autoSeedColor = autoSeedColor,
            autoSeedGradient = autoSeedGrad,
            sc = sc
        )
    }

    if (hasRelight) {
        ShadowAndEmbossRenderer.renderLayerRelight(
            canvas = canvas,
            relight = layer.relight,
            left = effLeft,
            top = effTop,
            width = effW,
            height = effH,
            alphaFactor = fillAlphaFactor,
            autoSeedColor = autoSeedColor,
            sc = sc
        )
    }

    if (hasShining) {
        ShadowAndEmbossRenderer.renderLayerShining(
            canvas = canvas,
            shining = layer.shining,
            left = effLeft,
            top = effTop,
            width = effW,
            height = effH,
            alphaFactor = fillAlphaFactor,
            autoSeedColor = autoSeedColor,
            autoSeedGradient = autoSeedGrad,
            sc = sc
        )
    }

    canvas.restoreToCount(fgSave)

    if (layer.innerShadow.enabled) {
        if (canUsePureVectorFx && geom != null) {
            sc.vectorTextPath.set(geom.vectorPath)
            ShadowAndEmbossRenderer.drawPathInnerShadow(canvas, sc.vectorTextPath, layer.innerShadow, alphaFactor, sc)
        } else if (textSilAlpha != null) {
            val blurScaled = (layer.innerShadow.blur * silScale).coerceAtLeast(0f)
            val dxScaled = layer.innerShadow.offsetX * silScale
            val dyScaled = layer.innerShadow.offsetY * silScale
            val ishKey = "$silKey|ish|${(dxScaled * 4f).roundToInt()}|${(dyScaled * 4f).roundToInt()}|${(blurScaled * 4f).roundToInt()}"
            val ishAlpha = ShadowAndEmbossRenderer.getOrBuildContourInnerShadow(
                ishKey, textSilAlpha, dxScaled, dyScaled, blurScaled, layer.innerShadow.spread
            )
            ShadowAndEmbossRenderer.drawMaskedInnerShadowBitmap(
                canvas = canvas,
                ishAlphaBmp = ishAlpha,
                shadow = layer.innerShadow,
                alphaFactor = alphaFactor,
                drawLeft = boxLeft,
                drawTop = boxTop,
                drawRight = boxLeft + boxW,
                drawBottom = boxTop + boxH,
                sc = sc
            )
        }
    }

    // Rim Light (directional edge & outer halo contour lighting)
    if (layer.rimLight.enabled && textSilAlpha != null) {
        ShadowAndEmbossRenderer.renderLayerRimLight(
            canvas = canvas,
            rimLight = layer.rimLight,
            silAlphaBmp = textSilAlpha,
            silKey = silKey,
            silScale = silScale,
            boxLeft = boxLeft,
            boxTop = boxTop,
            boxW = boxW,
            boxH = boxH,
            alphaFactor = alphaFactor,
            autoSeedColor = autoSeedColor,
            autoSeedGradient = autoSeedGrad,
            sc = sc
        )
    }
    }
}

/**
 * Extracts pure vector glyph outlines for [layer] in project workspace coordinates
 * (handles multiline layout, text alignment, underline/strikethrough, and curved arc text
 * via PathMeasure glyph placement without bitmap rasterization).
 */
