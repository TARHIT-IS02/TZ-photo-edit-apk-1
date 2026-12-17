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

/**
 * Modular ImageLayer renderer with adaptive silhouette resolution during 3D/blur/emboss drags,
 * contour Drop Shadow (with Spread + Gradient), contour Inner Shadow (with Choke + Gradient),
 * adaptive 3D extrusion stride, proportional reflection with gradient reverse,
 * PNG alpha cutout 3D shadow presets, and OOM-safe high-res export.
 */
internal object ImageLayerRenderer {

    internal fun acquireImageBitmap(
        context: Context,
        layer: ImageLayer,
        overrideBitmap: Bitmap?,
        highResDecode: Boolean,
        sc: RenderScratch,
        ownedBitmaps: MutableList<Bitmap>
    ): Bitmap? = acquireImageBitmapImpl(context, layer, overrideBitmap, highResDecode, sc, ownedBitmaps)
    fun buildImageSilhouette(
        context: Context,
        layer: ImageLayer,
        sc: RenderScratch,
        highRes: Boolean = false
    ): LayerSilhouette? = buildImageSilhouetteImpl(context, layer, sc, highRes)
    fun renderImageLayer(
        context: Context,
        canvas: Canvas,
        layer: ImageLayer,
        alphaFactor: Float,
        sc: RenderScratch,
        overrideBitmap: Bitmap? = null,
        overrideSize: Pair<Float, Float>? = null,
        highResDecode: Boolean = false
    ) = PerfTrace.section("ImageLayer.render") {
        val drawW = (overrideSize?.first ?: layer.width).coerceAtLeast(1f)
        val drawH = (overrideSize?.second ?: layer.height).coerceAtLeast(1f)
        val hw = drawW / 2f
        val hh = drawH / 2f
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)

        val ownedBitmaps = ArrayList<Bitmap>(2)
        try {
            val bmp = acquireImageBitmap(context, layer, overrideBitmap, highResDecode, sc, ownedBitmaps) ?: return

            val rect = sc.rectF
            rect.set(-hw, -hh, hw, hh)
            val maxR = min(drawW, drawH) / 2f
            val r0 = if (overrideSize == null && layer.cornerEnabled.getOrElse(0) { true }) layer.cornerRadii.getOrElse(0) { 0f }.coerceIn(0f, maxR) else 0f
            val r1 = if (overrideSize == null && layer.cornerEnabled.getOrElse(1) { true }) layer.cornerRadii.getOrElse(1) { 0f }.coerceIn(0f, maxR) else 0f
            val r2 = if (overrideSize == null && layer.cornerEnabled.getOrElse(2) { true }) layer.cornerRadii.getOrElse(2) { 0f }.coerceIn(0f, maxR) else 0f
            val r3 = if (overrideSize == null && layer.cornerEnabled.getOrElse(3) { true }) layer.cornerRadii.getOrElse(3) { 0f }.coerceIn(0f, maxR) else 0f
            val hasCornerRadius = r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f

            val shapePath = sc.path
            shapePath.reset()
            when {
                overrideSize == null && layer.circularCrop -> shapePath.addOval(rect, Path.Direction.CW)
                hasCornerRadius -> {
                    val rad8 = sc.radii8
                    rad8[0] = r0; rad8[1] = r0
                    rad8[2] = r1; rad8[3] = r1
                    rad8[4] = r2; rad8[5] = r2
                    rad8[6] = r3; rad8[7] = r3
                    shapePath.addRoundRect(rect, rad8, Path.Direction.CW)
                }
                else -> shapePath.addRect(rect, Path.Direction.CW)
            }

            val needsContourEffect = layer.shadow.enabled ||
                layer.innerShadow.enabled ||
                layer.glow.enabled ||
                layer.rimLight.enabled ||
                (layer.stroke.enabled && layer.stroke.width > 0f) ||
                (layer.threeD.enabled && layer.threeD.depth > 0) ||
                (layer.threeDShadow.enabled && layer.threeDShadow.preset != ThreeDShadowPreset.FLOOR_LINE)
            var silScale = 1f
            var silAlphaBmp: Bitmap? = null
            var silKey = ""
            if (needsContourEffect) {
                val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
                val targetZoom = RenderPools.effectiveRenderZoom()
                val silMax = when {
                    exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
                    else -> 3200f
                }
                silScale = min(targetZoom, silMax / max(drawW, drawH))
                val silW = (drawW * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
                val silH = (drawH * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
                silKey = buildImageSilhouetteKey(layer, bmp, overrideBitmap != null, overrideSize != null, silW, silH, r0, r1, r2, r3)
                silAlphaBmp = getOrBuildImageSilhouette(silKey, layer, bmp, drawW, drawH, silW, silH, silScale, overrideSize == null && layer.circularCrop, hasCornerRadius, r0, r1, r2, r3)
            }

            val gcPadBase = 24f +
                (if (layer.stroke.enabled) layer.stroke.width * 1.45f + ceil(layer.stroke.blurRadius * 2.5f) + 12f else 0f) +
                (if (layer.shadow.enabled) ceil(layer.shadow.blur * 2.5f) + abs(layer.shadow.offsetX) + abs(layer.shadow.offsetY) + layer.shadow.spread + 16f else 0f) +
                (if (layer.threeD.enabled && layer.threeD.depth > 0) layer.threeD.depth * 1.5f + 16f else 0f) +
                (if (layer.glow.enabled) layer.glow.radius * 2.5f + 20f else 0f) +
                (if (layer.rimLight.enabled) 42f else 0f) +
                (if (layer.boxPadding.hasPadding()) max(max(layer.boxPadding.left, layer.boxPadding.right), max(layer.boxPadding.top, layer.boxPadding.bottom)).coerceAtLeast(0f) else 0f)
            val gcReflExtraB = if (layer.reflection.enabled && overrideSize == null) {
                drawH * (layer.reflection.stretch.coerceIn(10, 300) / 100f) + max(0f, layer.reflection.offset) + 32f
            } else 0f
            val gcUvBounds = RectF(-hw, -hh, hw, hh)
            sc.auxRectF.set(
                -hw - gcPadBase,
                -hh - gcPadBase,
                hw + gcPadBase,
                hh + gcPadBase + gcReflExtraB
            )
            com.tzerone.tzphotoedit.engine.GradientCropMath.drawWithGradientCrop(
                canvas = canvas,
                layerId = layer.id,
                cfg = layer.gradientCrop,
                localBounds = sc.auxRectF,
                interactive = RenderCacheManager.isInteractiveDrag,
                uvBounds = gcUvBounds
            ) {
            // 0. 3D Shadow (Preset-aware: 3D Shape, Attached, Floor Line with PNG Alpha Cutout support)
            if (overrideSize == null && layer.threeDShadow.enabled) {
                val focal = ThreeDProjectionMath.recommendedFocalDistance(drawW, drawH, layer.threeD.depth)
                val autoSeedGrad = if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) {
                    layer.colorOverlayGradient
                } else null
                val autoSeedCol = if (layer.threeDShadow.colorAuto) {
                    if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        RenderPools.getOrSampleDominantColor(bmp)
                    }
                } else layer.threeDShadow.color
                ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
                    canvas = canvas,
                    halfW = hw,
                    halfH = hh,
                    tdShadow = layer.threeDShadow,
                    threeDDepth = if (layer.threeD.enabled) layer.threeD.depth else 10,
                    threeDAngle = layer.threeD.angle,
                    rotXDeg = layer.rotX,
                    rotYDeg = layer.rotY,
                    rotZDeg = 0f,
                    silAlphaBmp = silAlphaBmp,
                    silKey = silKey,
                    silLeft = -hw,
                    silTop = -hh,
                    silRight = hw,
                    silBottom = hh,
                    focalDistance = focal,
                    alphaFactor = alphaFactor,
                    sc = sc,
                    isPerspective = (layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE),
                    autoSeedColor = autoSeedCol,
                    autoSeedGradient = autoSeedGrad
                )
            }

            val imgAutoSeedGrad = if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) {
                layer.colorOverlayGradient
            } else null
            val imgAutoSeedColor = if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                layer.colorOverlay
            } else {
                RenderPools.getOrSampleDominantColor(bmp)
            }

            fun drawStrokeAndForegroundSurface() {
                // Contour-based PNG Stroke (Solid Color or Gradient, optional blur)
                if (layer.stroke.enabled && layer.stroke.width > 0f && silAlphaBmp != null) {
                    val strokeRadPx = (layer.stroke.width * silScale).coerceAtLeast(0.9f)
                    val blurWorld = if (layer.stroke.blurRadius > 0.5f) layer.stroke.blurRadius.coerceIn(1f, 60f) else 0f
                    val strokeBlurPx = blurWorld * silScale
                    val pad = ceil(strokeRadPx + strokeBlurPx * 2.2f).toInt().coerceIn(2, 360) + 4
                    val stKey = "$silKey|st|$pad|${(strokeRadPx * 4f).roundToInt()}|bl${(strokeBlurPx * 2f).roundToInt()}"
                    val strokeAlphaBmp = ShadowAndEmbossRenderer.getOrBuildContourStroke(stKey, silAlphaBmp, pad, strokeRadPx, strokeBlurPx)
                    val padWorld = pad / silScale
                    sc.auxRectF.set(-hw - padWorld, -hh - padWorld, hw + padWorld, hh + padWorld)
                    val sp = sc.bitmapPaint
                    sp.reset()
                    sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                    if (layer.stroke.fillType == FillType.GRADIENT) {
                        val stAlpha = ((layer.stroke.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
                        val stLayer = canvas.saveLayer(sc.auxRectF, null)
                        sp.color = Color.argb(stAlpha, 255, 255, 255)
                        canvas.drawBitmap(strokeAlphaBmp, null, sc.auxRectF, sp)
                        val gp = sc.paint
                        gp.reset()
                        gp.flags = Paint.ANTI_ALIAS_FLAG
                        gp.style = Paint.Style.FILL
                        gp.shader = ShapePathBuilder.createShader(layer.stroke.gradient, -hw, -hh, drawW, drawH)
                        gp.xfermode = sc.srcInXfermode
                        canvas.drawRect(sc.auxRectF, gp)
                        gp.shader = null
                        gp.xfermode = null
                        canvas.restoreToCount(stLayer)
                    } else {
                        sp.color = RenderPools.strokePaintColor(layer.stroke, alphaFactor)
                        canvas.drawBitmap(strokeAlphaBmp, null, sc.auxRectF, sp)
                    }
                }

                // Foreground Bitmap + Color Overlay + Color Grading + Eraser Strokes + 3D Simulate Lighting + Inner Glow + Relight + Shining
                val isGradientTint = layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT
                val has3dFaceLighting = layer.threeD.enabled && layer.threeD.simulateLighting
                val hasImgInnerGlow = layer.glow.enabled && layer.glow.mode != GlowMode.OUTER && silAlphaBmp != null
                val needOffscreen = layer.eraserStrokes.isNotEmpty() || isGradientTint || has3dFaceLighting ||
                    hasImgInnerGlow || layer.relight.enabled || layer.shining.enabled
                val hasBoxPad = overrideBitmap == null && layer.boxPadding.hasPadding()
                val padScaleX = drawW / layer.width.coerceAtLeast(1f)
                val padScaleY = drawH / layer.height.coerceAtLeast(1f)
                val padExpL = if (hasBoxPad) layer.boxPadding.left.coerceAtLeast(0f) * padScaleX else 0f
                val padExpT = if (hasBoxPad) layer.boxPadding.top.coerceAtLeast(0f) * padScaleY else 0f
                val padExpR = if (hasBoxPad) layer.boxPadding.right.coerceAtLeast(0f) * padScaleX else 0f
                val padExpB = if (hasBoxPad) layer.boxPadding.bottom.coerceAtLeast(0f) * padScaleY else 0f
                val maxBoxPad = max(max(padExpL, padExpR), max(padExpT, padExpB))
                val offPad = max(24f, if (layer.stroke.enabled) layer.stroke.width * 1.45f + ceil(layer.stroke.blurRadius * 2.5f) + 10f else 20f) + maxBoxPad
                val offscreenSave = if (needOffscreen) {
                    canvas.saveLayer(-hw - offPad, -hh - offPad, hw + offPad, hh + offPad, null)
                } else {
                    canvas.save()
                }

                if ((overrideSize == null && layer.circularCrop) || hasCornerRadius) {
                    canvas.clipPath(shapePath)
                }

                canvas.save()
                canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)

                val paint = sc.bitmapPaint
                paint.reset()
                paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
                paint.alpha = mainAlpha
                val hasColorAdj = layer.brightness != 0 || layer.contrast != 0 || layer.saturation != 0 || layer.hue != 0
                val exportDimNow = RenderPools.exportRenderMaxDim.get() ?: 0
                val screenZoomNow = RenderPools.effectiveRenderZoom()
                val gpuColoredBmp = if (
                    overrideBitmap == null &&
                    !(layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) &&
                    hasColorAdj &&
                    !RenderCacheManager.isInteractiveDrag
                ) {
                    val adjCap = if (exportDimNow > 0) {
                        exportDimNow.coerceIn(2048, 8192)
                    } else {
                        (max(layer.width, layer.height) * screenZoomNow).roundToInt().coerceIn(2400, 4096)
                    }
                    val adjPadSuffix = if (hasBoxPad) {
                        val bp = layer.boxPadding
                        "_p${(bp.left * 10f).roundToInt()}_${(bp.top * 10f).roundToInt()}_${(bp.right * 10f).roundToInt()}_${(bp.bottom * 10f).roundToInt()}"
                    } else ""
                    BlurEngine.applyGpuColorAdjustmentsCached(
                        src = bmp,
                        brightness = layer.brightness,
                        contrast = layer.contrast,
                        saturation = layer.saturation,
                        hue = layer.hue,
                        sharpen = 0f,
                        cacheKeyPrefix = "img_${layer.uriString.hashCode()}$adjPadSuffix",
                        maxWorkDim = adjCap
                    )
                } else {
                    null
                }
                var drawBmp = if (gpuColoredBmp != null && !gpuColoredBmp.isRecycled) gpuColoredBmp else bmp
                if (overrideBitmap == null &&
                    !(layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) &&
                    layer.colorGrading.hasEffectiveAdjustments()
                ) {
                    val cgCap = if (exportDimNow > 0) {
                        exportDimNow.coerceIn(1600, 8192)
                    } else {
                        (max(layer.width, layer.height) * screenZoomNow).roundToInt().coerceIn(2400, 4096)
                    }
                    val cgPadSuffix = if (hasBoxPad) {
                        val bp = layer.boxPadding
                        "_p${(bp.left * 10f).roundToInt()}_${(bp.top * 10f).roundToInt()}_${(bp.right * 10f).roundToInt()}_${(bp.bottom * 10f).roundToInt()}"
                    } else ""
                    drawBmp = BlurEngine.applyColorGradingCached(
                        src = drawBmp,
                        config = layer.colorGrading,
                        cacheKeyPrefix = "img_cg_${layer.uriString.hashCode()}$cgPadSuffix",
                        maxWorkDim = cgCap
                    )
                }
                if (overrideBitmap == null &&
                    !(layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) &&
                    (layer.details != 0 || layer.grain != 0)
                ) {
                    val dgCap = if (exportDimNow > 0) {
                        exportDimNow.coerceIn(2048, 8192)
                    } else {
                        (max(layer.width, layer.height) * screenZoomNow).roundToInt().coerceIn(2400, 4096)
                    }
                    val dgPadSuffix = if (hasBoxPad) {
                        val bp = layer.boxPadding
                        "_p${(bp.left * 10f).roundToInt()}_${(bp.top * 10f).roundToInt()}_${(bp.right * 10f).roundToInt()}_${(bp.bottom * 10f).roundToInt()}"
                    } else ""
                    drawBmp = BlurEngine.applyImageDetailAndGrainCached(
                        src = drawBmp,
                        details = layer.details,
                        grain = layer.grain,
                        cacheKeyPrefix = "img_dg_${layer.uriString.hashCode()}$dgPadSuffix",
                        maxWorkDim = dgCap
                    )
                }
                paint.colorFilter = if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                    PorterDuffColorFilter(layer.colorOverlay, PorterDuff.Mode.SRC_ATOP)
                } else if (gpuColoredBmp != null) {
                    null
                } else {
                    RenderPools.buildColorMatrixFilter(layer.brightness, layer.contrast, layer.saturation, layer.hue)
                }
                sc.rectF.set(-hw - padExpL, -hh - padExpT, hw + padExpR, hh + padExpB)
                canvas.drawBitmap(drawBmp, null, sc.rectF, paint)
                paint.colorFilter = null
                canvas.restore()

                if (isGradientTint) {
                    val gp = sc.paint
                    gp.reset()
                    gp.flags = Paint.ANTI_ALIAS_FLAG
                    gp.shader = ShapePathBuilder.createShader(layer.colorOverlayGradient, -hw, -hh, drawW, drawH)
                    gp.alpha = mainAlpha
                    gp.xfermode = sc.srcAtopXfermode
                    sc.rectF.set(-hw, -hh, hw, hh)
                    canvas.drawRect(sc.rectF, gp)
                    gp.shader = null
                    gp.xfermode = null
                }

                if (has3dFaceLighting) {
                    val lRad = layer.threeD.lightAngle * PI.toFloat() / 180f
                    val lAmt = (layer.threeD.lightIntensity.coerceIn(0, 100) / 100f)
                    val span = max(hw, hh) * 1.15f
                    val lx = cos(lRad) * span
                    val ly = sin(lRad) * span
                    val hiA = (75f * lAmt).roundToInt().coerceIn(0, 95)
                    val shA = (65f * lAmt).roundToInt().coerceIn(0, 85)
                    val lp = sc.paint
                    lp.reset()
                    lp.flags = Paint.ANTI_ALIAS_FLAG
                    lp.shader = LinearGradient(
                        lx, ly, -lx, -ly,
                        intArrayOf(Color.argb(hiA, 255, 255, 255), Color.TRANSPARENT, Color.argb(shA, 0, 0, 0)),
                        floatArrayOf(0f, 0.5f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    lp.xfermode = sc.srcAtopXfermode
                    sc.rectF.set(-hw, -hh, hw, hh)
                    canvas.drawRect(sc.rectF, lp)
                    lp.shader = null
                    lp.xfermode = null
                }

                if (layer.eraserStrokes.isNotEmpty()) {
                    val eraserScale = drawW / layer.width.coerceAtLeast(1f)
                    val ptsBuf = ArrayList<DrawPoint>(64)
                    for (es in layer.eraserStrokes) {
                        ptsBuf.clear()
                        for (pt in es.points) {
                            ptsBuf.add(DrawPoint((pt.x - 0.5f) * drawW, (pt.y - 0.5f) * drawH))
                        }
                        ShapeAndVectorRenderer.drawStroke(
                            canvas = canvas,
                            stroke = es.copy(
                                points = ptsBuf,
                                width = (es.width * eraserScale).coerceAtLeast(1f),
                                blur = es.blur * eraserScale,
                                eraser = true
                            ),
                            alphaFactor = 1f
                        )
                    }
                }

                if (hasImgInnerGlow) {
                    ShadowAndEmbossRenderer.renderLayerInnerGlow(
                        canvas = canvas,
                        glow = layer.glow,
                        silAlphaBmp = silAlphaBmp,
                        silKey = silKey,
                        silScale = silScale,
                        boxLeft = -hw,
                        boxTop = -hh,
                        boxW = drawW,
                        boxH = drawH,
                        alphaFactor = alphaFactor,
                        autoSeedColor = imgAutoSeedColor,
                        autoSeedGradient = imgAutoSeedGrad,
                        sc = sc
                    )
                }

                if (layer.relight.enabled) {
                    ShadowAndEmbossRenderer.renderLayerRelight(
                        canvas = canvas,
                        relight = layer.relight,
                        left = -hw,
                        top = -hh,
                        width = drawW,
                        height = drawH,
                        alphaFactor = alphaFactor,
                        autoSeedColor = imgAutoSeedColor,
                        sc = sc
                    )
                }

                if (layer.shining.enabled) {
                    ShadowAndEmbossRenderer.renderLayerShining(
                        canvas = canvas,
                        shining = layer.shining,
                        left = -hw,
                        top = -hh,
                        width = drawW,
                        height = drawH,
                        alphaFactor = alphaFactor,
                        autoSeedColor = imgAutoSeedColor,
                        autoSeedGradient = imgAutoSeedGrad,
                        sc = sc
                    )
                }

                // Contour-based PNG Inner Shadow (supports Solid + Gradient + Spread/Choke)
                if (layer.innerShadow.enabled && silAlphaBmp != null) {
                    val blurScaled = (layer.innerShadow.blur * silScale).coerceAtLeast(0f)
                    val dxScaled = layer.innerShadow.offsetX * silScale
                    val dyScaled = layer.innerShadow.offsetY * silScale
                    val ishKey = "$silKey|ish|${(dxScaled * 4f).roundToInt()}|${(dyScaled * 4f).roundToInt()}|${(blurScaled * 4f).roundToInt()}"
                    val ishAlphaBmp = ShadowAndEmbossRenderer.getOrBuildContourInnerShadow(
                        ishKey, silAlphaBmp, dxScaled, dyScaled, blurScaled, layer.innerShadow.spread
                    )
                    ShadowAndEmbossRenderer.drawMaskedInnerShadowBitmap(
                        canvas = canvas,
                        ishAlphaBmp = ishAlphaBmp,
                        shadow = layer.innerShadow,
                        alphaFactor = alphaFactor,
                        drawLeft = -hw,
                        drawTop = -hh,
                        drawRight = hw,
                        drawBottom = hh,
                        sc = sc
                    )
                }

                canvas.restoreToCount(offscreenSave)

                if (layer.rimLight.enabled && silAlphaBmp != null) {
                    ShadowAndEmbossRenderer.renderLayerRimLight(
                        canvas = canvas,
                        rimLight = layer.rimLight,
                        silAlphaBmp = silAlphaBmp,
                        silKey = silKey,
                        silScale = silScale,
                        boxLeft = -hw,
                        boxTop = -hh,
                        boxW = drawW,
                        boxH = drawH,
                        alphaFactor = alphaFactor,
                        autoSeedColor = imgAutoSeedColor,
                        autoSeedGradient = imgAutoSeedGrad,
                        sc = sc
                    )
                }
            }

            // 0.5. Image Reflection (1:1 non-stretched default, flush at offset=0, gradient & gradientReverse toggle)
            if (layer.reflection.enabled && overrideSize == null) {
                val reflGeom = ThreeDProjectionMath.computeReflectionGeometry(
                    anchorBottomY = hh,
                    contentHeight = drawH,
                    offset = layer.reflection.offset,
                    stretchPct = layer.reflection.stretch
                )
                val profile = ThreeDProjectionMath.computeReflectionGradientProfile(
                    opacityPct = layer.reflection.opacity,
                    gradientPct = layer.reflection.gradient,
                    reverse = layer.reflection.gradientReverse
                )
                val strokePad = if (layer.stroke.enabled) {
                    layer.stroke.width * 1.45f + ceil(layer.stroke.blurRadius * 2.5f) + 8f
                } else 6f
                val reflBoxL = -hw - strokePad
                val reflBoxR = hw + strokePad
                val reflBoxT = min(reflGeom.topY, reflGeom.bottomY) - strokePad
                val reflBoxB = max(reflGeom.topY, reflGeom.bottomY) + strokePad

                val reflLayer = canvas.saveLayer(reflBoxL, reflBoxT, reflBoxR, reflBoxB, null)
                canvas.save()
                canvas.translate(0f, reflGeom.topY)
                canvas.scale(1f, reflGeom.scaleY)
                canvas.translate(0f, -hh)
                drawStrokeAndForegroundSurface()
                canvas.restore()

                val gp = sc.paint
                gp.reset()
                gp.flags = Paint.ANTI_ALIAS_FLAG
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

            // 1. Contour-based Drop Shadow (supports Solid + Gradient Shadow + Spread)
            if (layer.shadow.enabled && silAlphaBmp != null) {
                val blurScaled = (layer.shadow.blur * silScale).coerceAtLeast(0f)
                val pad = if (blurScaled > 0.5f) ceil(blurScaled * 2.2f).toInt().coerceIn(4, 160) else 2
                val shKey = "$silKey|sh|$pad|${(blurScaled * 4f).roundToInt()}"
                val (shadowAlphaBmp, actualPad) = ShadowAndEmbossRenderer.getOrBuildContourShadow(
                    shKey, silAlphaBmp, pad, blurScaled, layer.shadow.spread
                )
                val padWorld = actualPad / silScale
                ShadowAndEmbossRenderer.drawMaskedDropShadowBitmap(
                    canvas = canvas,
                    shadowAlphaBmp = shadowAlphaBmp,
                    shadow = layer.shadow,
                    alphaFactor = alphaFactor,
                    drawLeft = -hw - padWorld + layer.shadow.offsetX,
                    drawTop = -hh - padWorld + layer.shadow.offsetY,
                    drawRight = hw + padWorld + layer.shadow.offsetX,
                    drawBottom = hh + padWorld + layer.shadow.offsetY,
                    sc = sc
                )
            }

            // 1.5. Image-to-3D Extrusion with Auto/Color/Gradient depth, Perspective/Oblique projection & adaptive drag stride
            if (layer.threeD.enabled && layer.threeD.depth > 0 && silAlphaBmp != null) {
                val autoUseGrad = layer.threeD.colorAuto && layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT
                val manualUseGrad = !layer.threeD.colorAuto && layer.threeD.fillType == FillType.GRADIENT
                val extrudeGrad = if (autoUseGrad) {
                    RenderPools.darkenGradient(layer.colorOverlayGradient, layer.threeD.darken)
                } else if (manualUseGrad) {
                    layer.threeD.gradient
                } else null

                val autoSeed = if (layer.threeD.colorAuto) {
                    if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        RenderPools.getOrSampleDominantColor(bmp)
                    }
                } else layer.threeD.color
                val baseExtrudeColor = if (layer.threeD.colorAuto) {
                    RenderPools.darkenColor(autoSeed, layer.threeD.darken / 100f)
                } else {
                    layer.threeD.color
                }
                val gradSliceBmp = if (extrudeGrad != null) {
                    val gw = silAlphaBmp.width.coerceAtLeast(1)
                    val gh = silAlphaBmp.height.coerceAtLeast(1)
                    val gKey = "g3d|$silKey|${extrudeGrad.hashCode()}|${gw}x$gh"
                    RenderPools.contourMaskCache.get(gKey)?.takeIf { !it.isRecycled } ?: run {
                        val out = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
                        val gc = Canvas(out)
                        val gp = sc.paint
                        gp.reset()
                        gp.flags = Paint.ANTI_ALIAS_FLAG
                        gp.color = Color.WHITE
                        gc.drawBitmap(silAlphaBmp, 0f, 0f, gp)
                        gp.shader = ShapePathBuilder.createShader(extrudeGrad, 0f, 0f, gw.toFloat(), gh.toFloat())
                        gp.xfermode = sc.srcInXfermode
                        gc.drawRect(0f, 0f, gw.toFloat(), gh.toFloat(), gp)
                        gp.shader = null
                        gp.xfermode = null
                        RenderPools.contourMaskCache.put(gKey, out)
                        out
                    }
                } else null

                val ep = sc.bitmapPaint
                ep.reset()
                ep.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
                val depth = layer.threeD.depth.coerceAtLeast(1)
                val stride = 1
                val isPersp = layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE
                val focal = ThreeDProjectionMath.recommendedFocalDistance(drawW, drawH, depth)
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
                    val shw = hw * slice.scale
                    val shh = hh * slice.scale
                    sc.auxRectF.set(-shw + slice.offsetX, -shh + slice.offsetY, shw + slice.offsetX, shh + slice.offsetY)
                    if (gradSliceBmp != null) {
                        ep.alpha = mainAlpha
                        ep.colorFilter = if (layer.threeD.simulateLighting) {
                            RenderPools.buildColorMatrixFilter(
                                brightness = ((slice.brightnessFactor - 1f) * 100f).roundToInt().coerceIn(-80, 80),
                                contrast = 0,
                                saturation = 0,
                                hue = 0
                            )
                        } else null
                        canvas.drawBitmap(gradSliceBmp, null, sc.auxRectF, ep)
                    } else {
                        ep.colorFilter = null
                        val litCol = if (layer.threeD.simulateLighting) {
                            RenderPools.modulateRgbBrightness(baseExtrudeColor, slice.brightnessFactor)
                        } else {
                            baseExtrudeColor
                        }
                        ep.color = RenderPools.multiplyAlpha(litCol, alphaFactor)
                        canvas.drawBitmap(silAlphaBmp, null, sc.auxRectF, ep)
                    }
                }
                ep.colorFilter = null
            }

            // 1.8. Outer Glow around PNG/Image contour (behind stroke + foreground)
            if (layer.glow.enabled && layer.glow.mode != GlowMode.INNER && silAlphaBmp != null) {
                ShadowAndEmbossRenderer.renderLayerOuterGlow(
                    canvas = canvas,
                    glow = layer.glow,
                    silAlphaBmp = silAlphaBmp,
                    silKey = silKey,
                    silScale = silScale,
                    boxLeft = -hw,
                    boxTop = -hh,
                    boxW = drawW,
                    boxH = drawH,
                    alphaFactor = alphaFactor,
                    autoSeedColor = imgAutoSeedColor,
                    autoSeedGradient = imgAutoSeedGrad,
                    sc = sc
                )
            }

            // 2 & 3 & 4. Stroke + Foreground + Inner Shadow + Rim Light
            drawStrokeAndForegroundSurface()
            }
        } finally {
            for (b in ownedBitmaps) {
                if (!b.isRecycled) b.recycle()
            }
        }
    }

    internal fun buildImageSilhouetteKey(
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
    ): String = buildImageSilhouetteKeyImpl(layer, bmp, hasOverrideBmp, hasOverrideSize, silW, silH, r0, r1, r2, r3)
    internal fun getOrBuildImageSilhouette(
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
    ): Bitmap = getOrBuildImageSilhouetteImpl(silKey, layer, bmp, drawW, drawH, silW, silH, silScale, circular, hasCornerRadius, r0, r1, r2, r3)
    fun renderImageLayerHighRes(context: Context, layer: ImageLayer): Bitmap? = renderImageLayerHighResImpl(context, layer)
}
