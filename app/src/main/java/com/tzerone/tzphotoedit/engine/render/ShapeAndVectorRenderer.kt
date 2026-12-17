package com.tzerone.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ThreeDProjectionMath
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Modular renderer for ShapeLayer (with Spread shadow, gradient Inner Shadow, adaptive 3D extrusion, & Emboss),
 * BezierLayer, ArrowLayer, and DrawingLayer strokes.
 */
internal object ShapeAndVectorRenderer {

    fun buildLocalShapePath(layer: ShapeLayer): Path {
        val out = Path()
        buildShapePathInto(layer, out, RenderPools.scratch())
        return out
    }

    private fun buildShapePathInto(layer: ShapeLayer, sc: RenderScratch): Path {
        buildShapePathInto(layer, sc.path, sc)
        return sc.path
    }

    private fun buildShapePathInto(layer: ShapeLayer, path: Path, sc: RenderScratch) {
        val hw = layer.width / 2f
        val hh = layer.height / 2f
        val cvp = layer.customVectorPath
        if (layer.shapeLabel == BoundedShapeLabel.CUSTOM_PATH && cvp != null && cvp.commands.isNotBlank()) {
            ShapePathBuilder.buildCustomPathInto(path, cvp.commands, cvp.fillEvenOdd, layer.width, layer.height)
            return
        }
        val radiiList = layer.cornerRadii
        if (layer.shapeLabel == BoundedShapeLabel.RECT && radiiList != null && radiiList.size == 4) {
            val maxR = min(layer.width, layer.height) / 2f
            val r0 = if (layer.cornerEnabled.getOrElse(0) { true }) radiiList[0].coerceIn(0f, maxR) else 0f
            val r1 = if (layer.cornerEnabled.getOrElse(1) { true }) radiiList[1].coerceIn(0f, maxR) else 0f
            val r2 = if (layer.cornerEnabled.getOrElse(2) { true }) radiiList[2].coerceIn(0f, maxR) else 0f
            val r3 = if (layer.cornerEnabled.getOrElse(3) { true }) radiiList[3].coerceIn(0f, maxR) else 0f
            if (r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f) {
                path.reset()
                sc.rectF.set(-hw, -hh, hw, hh)
                val rad8 = sc.radii8
                rad8[0] = r0; rad8[1] = r0
                rad8[2] = r1; rad8[3] = r1
                rad8[4] = r2; rad8[5] = r2
                rad8[6] = r3; rad8[7] = r3
                path.addRoundRect(sc.rectF, rad8, Path.Direction.CW)
                return
            }
        }
        ShapePathBuilder.buildBoundedShapePathInto(path, layer.shapeLabel, layer.width, layer.height, layer.cornerRadius)
    }

    fun getOrBuildShapeSilhouette(
        layer: ShapeLayer,
        sc: RenderScratch,
        highRes: Boolean = false
    ): LayerSilhouette? {
        if (layer.width <= 0.1f || layer.height <= 0.1f) return null
        val path = buildShapePathInto(layer, sc)
        val hw = layer.width / 2f
        val hh = layer.height / 2f
        val pad = 12f
        val boxW = layer.width + pad * 2f
        val boxH = layer.height + pad * 2f
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val targetZoom = RenderPools.effectiveRenderZoom()
        val silMax = when {
            exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
            else -> 2800f
        }
        val silScale = min(targetZoom, silMax / max(boxW, boxH).coerceAtLeast(1f))
        val silW = (boxW * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
        val silH = (boxH * silScale).roundToInt().coerceIn(8, silMax.roundToInt())
        val shpSilKey = buildString(96) {
            append("shp_sil|").append(layer.shapeLabel.name)
            append('|').append(silW).append('x').append(silH)
            append('|').append(layer.cornerRadius)
            append('|').append(layer.cornerRadii?.joinToString(",") ?: "")
            append('|').append(layer.cornerEnabled.joinToString(","))
            layer.customVectorPath?.let { append('|').append(it.commands.hashCode()).append('|').append(it.fillEvenOdd) }
        }
        val alphaBmp = RenderPools.contourMaskCache.get(shpSilKey)?.takeIf { !it.isRecycled } ?: run {
            val argb = Bitmap.createBitmap(silW, silH, Bitmap.Config.ARGB_8888)
            val c = Canvas(argb)
            c.scale(silW.toFloat() / boxW, silH.toFloat() / boxH)
            c.translate(hw + pad, hh + pad)
            val sp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            c.drawPath(path, sp)
            val extracted = argb.extractAlpha()
            if (!argb.isRecycled) argb.recycle()
            RenderPools.contourMaskCache.put(shpSilKey, extracted)
            extracted
        }
        return LayerSilhouette(
            alphaBmp = alphaBmp,
            key = shpSilKey,
            left = -hw - pad,
            top = -hh - pad,
            width = boxW,
            height = boxH,
            halfW = hw,
            halfH = hh,
            defaultSeedColor = layer.effectiveFillColor()
        )
    }

    fun drawShapeVectorSlice(
        canvas: Canvas,
        layer: ShapeLayer,
        color: Int,
        alphaFactor: Float,
        sc: RenderScratch,
        gradient: GradientFill? = null
    ) {
        val path = buildShapePathInto(layer, sc)
        val tdPaint = sc.paint
        tdPaint.reset()
        tdPaint.flags = Paint.ANTI_ALIAS_FLAG
        tdPaint.style = Paint.Style.FILL
        if (gradient != null) {
            tdPaint.shader = ShapePathBuilder.createShader(gradient, -layer.width / 2f, -layer.height / 2f, layer.width, layer.height)
            tdPaint.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
        } else {
            tdPaint.shader = null
            tdPaint.color = RenderPools.multiplyAlpha(color, alphaFactor)
        }
        canvas.drawPath(path, tdPaint)
        tdPaint.shader = null
    }

    private fun applyStrokeConfig(
        sp: Paint,
        stroke: StrokeConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        alphaFactor: Float
    ) {
        sp.reset()
        sp.flags = Paint.ANTI_ALIAS_FLAG
        sp.style = Paint.Style.STROKE
        sp.strokeCap = when (stroke.resolvedCapStyle()) {
            0 -> Paint.Cap.BUTT
            2 -> Paint.Cap.SQUARE
            else -> Paint.Cap.ROUND
        }
        sp.strokeJoin = when (stroke.joinStyle) {
            1 -> Paint.Join.BEVEL
            2 -> Paint.Join.MITER
            else -> Paint.Join.ROUND
        }
        sp.strokeMiter = stroke.miterLimit.coerceIn(1f, 100f)
        sp.strokeWidth = stroke.width
        sp.pathEffect = if (stroke.dashPattern.isNotEmpty()) {
            val intervals = if (stroke.dashPattern.size == 1) {
                floatArrayOf(stroke.dashPattern[0], stroke.dashPattern[0])
            } else {
                stroke.dashPattern.toFloatArray()
            }
            DashPathEffect(intervals, stroke.dashPhase.coerceAtLeast(0f))
        } else null
        if (stroke.fillType == FillType.GRADIENT) {
            sp.shader = ShapePathBuilder.createShader(stroke.gradient, left, top, width, height)
            val strokeAlpha = ((stroke.opacity.coerceIn(0, 100) / 100f) * (255f * alphaFactor)).roundToInt().coerceIn(0, 255)
            sp.alpha = strokeAlpha
        } else {
            sp.shader = null
            sp.color = RenderPools.strokePaintColor(stroke, alphaFactor)
        }
        if (stroke.blurRadius > 0.5f) {
            sp.maskFilter = BlurMaskFilter(stroke.blurRadius.coerceIn(1f, 60f), BlurMaskFilter.Blur.NORMAL)
        } else {
            sp.maskFilter = null
        }
    }

    fun measureForegroundLocalBounds(layer: ShapeLayer, sc: RenderScratch): FloatArray {
        val hw = layer.width.coerceAtLeast(0.5f) * 0.5f
        val hh = layer.height.coerceAtLeast(0.5f) * 0.5f
        val path = buildShapePathInto(layer, sc)
        path.computeBounds(sc.auxRectF, true)
        val minL = min(-hw, sc.auxRectF.left)
        val minT = min(-hh, sc.auxRectF.top)
        val maxR = max(hw, sc.auxRectF.right)
        val maxB = max(hh, sc.auxRectF.bottom)
        val sp = if (layer.stroke.enabled && layer.stroke.width > 0f) {
            layer.stroke.width * 1.45f + ceil(layer.stroke.blurRadius * 2.5f)
        } else 0f
        val pad = sp + 12f
        return floatArrayOf(minL - pad, minT - pad, (maxR - minL + pad * 2f).coerceAtLeast(0.5f), (maxB - minT + pad * 2f).coerceAtLeast(0.5f))
    }

    fun renderShapeLayer(
        context: Context,
        canvas: Canvas,
        layer: ShapeLayer,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
        val hw = layer.width / 2f
        val hh = layer.height / 2f
        val path = buildShapePathInto(layer, sc)
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)

        val needsSil = layer.emboss.enabled ||
            layer.glow.enabled ||
            layer.rimLight.enabled ||
            (layer.threeDShadow.enabled && layer.threeDShadow.preset != ThreeDShadowPreset.FLOOR_LINE)
        val shapeSil = if (needsSil) getOrBuildShapeSilhouette(layer, sc, highRes = false) else null
        val silScale = if (shapeSil != null) shapeSil.alphaBmp.width.toFloat() / shapeSil.width.coerceAtLeast(1f) else 1f
        val autoSeedGrad = if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
        val autoSeedColor = layer.effectiveFillColor()

        val gcPad = 24f +
            (if (layer.stroke.enabled && layer.stroke.width > 0f) layer.stroke.width * 1.6f + ceil(layer.stroke.blurRadius * 2.5f) + 12f else 0f) +
            (if (layer.shadow.enabled) ceil(layer.shadow.blur * 2.5f) + kotlin.math.abs(layer.shadow.offsetX) + kotlin.math.abs(layer.shadow.offsetY) + layer.shadow.spread + 16f else 0f) +
            (if (layer.threeD.enabled && layer.threeD.depth > 0) layer.threeD.depth * 1.5f + 16f else 0f) +
            (if (layer.threeDShadow.enabled) max(layer.width, layer.height) * 0.55f + layer.threeDShadow.blur * 2.2f + 24f else 0f) +
            (if (layer.glow.enabled) layer.glow.radius * 2.5f + 20f else 0f) +
            (if (layer.rimLight.enabled) 42f else 0f)
        val gcUvBounds = RectF(-hw, -hh, hw, hh)
        val gcSaveBounds = RectF(-hw - gcPad, -hh - gcPad, hw + gcPad, hh + gcPad)
        com.tzerone.tzphotoedit.engine.GradientCropMath.drawWithGradientCrop(
            canvas = canvas,
            layerId = layer.id,
            cfg = layer.gradientCrop,
            localBounds = gcSaveBounds,
            interactive = com.tzerone.tzphotoedit.engine.RenderCacheManager.isInteractiveDrag,
            uvBounds = gcUvBounds
        ) {
        // 3D Shadow (Preset-aware: 3D Shape, Attached, Floor Line)
        if (layer.threeDShadow.enabled) {
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, layer.threeD.depth)
            val autoSeedGrad = if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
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
                silAlphaBmp = shapeSil?.alphaBmp,
                silKey = shapeSil?.key ?: "",
                silLeft = shapeSil?.left ?: (-hw - 12f),
                silTop = shapeSil?.top ?: (-hh - 12f),
                silRight = shapeSil?.let { it.left + it.width } ?: (hw + 12f),
                silBottom = shapeSil?.let { it.top + it.height } ?: (hh + 12f),
                focalDistance = focal,
                alphaFactor = alphaFactor,
                sc = sc,
                isPerspective = (layer.threeD.viewMode == ThreeDViewMode.PERSPECTIVE),
                autoSeedColor = layer.effectiveFillColor(),
                autoSeedGradient = autoSeedGrad
            )
        }

        // Drop Shadow (supports Gradient Shadow + Spread)
        if (layer.shadow.enabled) {
            val sp = sc.paint
            sp.reset()
            sp.flags = Paint.ANTI_ALIAS_FLAG
            val spreadPx = if (layer.shadow.spread > 0) {
                (layer.shadow.blur * 0.55f + 4.5f) * (layer.shadow.spread.coerceIn(0, 100) / 50f)
            } else 0f
            if (spreadPx > 0.5f) {
                sp.style = Paint.Style.FILL_AND_STROKE
                sp.strokeWidth = spreadPx * 2f
                sp.strokeJoin = Paint.Join.ROUND
            } else {
                sp.style = Paint.Style.FILL
            }
            if (layer.shadow.isGradient) {
                sp.shader = ShapePathBuilder.createShader(layer.shadow.gradient, -hw, -hh, layer.width, layer.height)
                sp.alpha = ((layer.shadow.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
            } else {
                sp.shader = null
                sp.color = RenderPools.shadowPaintColor(layer.shadow, alphaFactor)
            }
            if (layer.shadow.blur > 0.5f) {
                sp.maskFilter = BlurMaskFilter(layer.shadow.blur.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(layer.shadow.offsetX, layer.shadow.offsetY)
            canvas.drawPath(path, sp)
            canvas.restore()
            sp.maskFilter = null
            sp.shader = null
        }

        // 3D Extrusion with Auto/Color/Gradient depth, Perspective/Oblique projection, Simulate Lighting & adaptive drag stride
        if (layer.threeD.enabled && layer.threeD.depth > 0) {
            val autoUseGrad = layer.threeD.colorAuto && layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT
            val manualUseGrad = !layer.threeD.colorAuto && layer.threeD.fillType == FillType.GRADIENT
            val baseExtrudeGrad = if (autoUseGrad) {
                RenderPools.darkenGradient(layer.gradient, layer.threeD.darken)
            } else if (manualUseGrad) {
                layer.threeD.gradient
            } else null
            val extrudeCol = if (layer.threeD.colorAuto) RenderPools.darkenColor(layer.effectiveFillColor(), layer.threeD.darken / 100f) else layer.threeD.color
            val tdPaint = sc.paint
            tdPaint.reset()
            tdPaint.flags = Paint.ANTI_ALIAS_FLAG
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
                    tdPaint.shader = ShapePathBuilder.createShader(litGrad, -hw, -hh, layer.width, layer.height)
                    tdPaint.alpha = mainAlpha
                } else {
                    tdPaint.shader = null
                    val litCol = if (layer.threeD.simulateLighting) {
                        RenderPools.modulateRgbBrightness(extrudeCol, slice.brightnessFactor)
                    } else {
                        extrudeCol
                    }
                    tdPaint.color = RenderPools.multiplyAlpha(litCol, alphaFactor)
                }
                canvas.save()
                canvas.translate(slice.offsetX, slice.offsetY)
                if (slice.scale != 1f) {
                    canvas.scale(slice.scale, slice.scale)
                }
                canvas.drawPath(path, tdPaint)
                canvas.restore()
            }
            tdPaint.shader = null
        }

        // Outer Glow (radiates smoothly around foreground contour)
        if (layer.glow.enabled && layer.glow.mode != GlowMode.INNER && shapeSil != null) {
            ShadowAndEmbossRenderer.renderLayerOuterGlow(
                canvas = canvas,
                glow = layer.glow,
                silAlphaBmp = shapeSil.alphaBmp,
                silKey = shapeSil.key,
                silScale = silScale,
                boxLeft = shapeSil.left,
                boxTop = shapeSil.top,
                boxW = shapeSil.width,
                boxH = shapeSil.height,
                alphaFactor = alphaFactor,
                autoSeedColor = autoSeedColor,
                autoSeedGradient = autoSeedGrad,
                sc = sc
            )
        }

        // Main Fill (+ Texture + Fill Opacity + Color Grading) + Sculpted Interior Bevel Emboss + Simulate Lighting + Inner Glow + Relight + Shining
        val fillFactor = layer.fillOpacity.coerceIn(0, 100) / 100f
        val fillAlphaFactor = alphaFactor * fillFactor
        val fillAlpha = (255f * fillAlphaFactor).roundToInt().coerceIn(0, 255)
        val useShapeLighting = fillAlpha > 0 && ((layer.emboss.enabled && layer.emboss.simulateLighting) ||
            (layer.threeD.enabled && layer.threeD.simulateLighting))
        val hasShapeColorGrade = fillAlpha > 0 && layer.colorGrading.hasEffectiveAdjustments()
        val hasInnerGlow = fillAlpha > 0 && layer.glow.enabled && layer.glow.mode != GlowMode.OUTER && shapeSil != null
        val hasRelight = fillAlpha > 0 && layer.relight.enabled
        val hasShining = fillAlpha > 0 && layer.shining.enabled
        val needShapeSaveLayer = fillAlpha > 0 && ((layer.emboss.enabled && shapeSil != null) || hasInnerGlow || hasRelight || hasShining)
        val layerPad = max(12f, if (layer.stroke.enabled) layer.stroke.width * 1.45f + ceil(layer.stroke.blurRadius * 2.5f) + 12f else 8f)
        val shapeFgSave = if (needShapeSaveLayer) {
            canvas.saveLayer(-hw - layerPad, -hh - layerPad, hw + layerPad, hh + layerPad, null)
        } else {
            canvas.save()
        }

        if (fillAlpha > 0) {
            val texBmp = layer.textureUri?.let { uri ->
                val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
                val targetZoom = RenderPools.effectiveRenderZoom()
                if (exportDim > 0 || targetZoom > 1.15f) {
                    val maxTexDim = if (exportDim > 0) exportDim.coerceIn(2048, 8192) else (1800f * targetZoom).roundToInt().coerceIn(2048, 4096)
                    RenderPools.loadCachedHighResBitmap(context, uri, maxTexDim) ?: RenderPools.loadBitmap(context, uri)
                } else {
                    RenderPools.loadBitmap(context, uri)
                }
            }
            fun drawShapeFill(targetC: Canvas) {
                val fillPaint = sc.paint
                fillPaint.reset()
                fillPaint.flags = Paint.ANTI_ALIAS_FLAG
                fillPaint.style = Paint.Style.FILL
                if (texBmp != null) {
                    fillPaint.shader = RenderPools.shaderForTexture(sc, texBmp)
                    fillPaint.alpha = fillAlpha
                } else if (layer.effectiveFillType() == FillType.GRADIENT) {
                    fillPaint.shader = ShapePathBuilder.createShader(layer.gradient, -hw, -hh, layer.width, layer.height)
                    fillPaint.alpha = fillAlpha
                } else {
                    fillPaint.color = RenderPools.multiplyAlpha(layer.effectiveFillColor(), fillAlphaFactor)
                }
                targetC.drawPath(path, fillPaint)
                fillPaint.shader = null
            }
            if (hasShapeColorGrade) {
                ShadowAndEmbossRenderer.drawWithColorGrading(
                    canvas = canvas,
                    config = layer.colorGrading,
                    left = -hw - 6f,
                    top = -hh - 6f,
                    width = layer.width + 12f,
                    height = layer.height + 12f,
                    cacheKeyPrefix = "shp_${layer.shapeLabel.name}_$fillAlpha",
                    sc = sc
                ) { targetC -> drawShapeFill(targetC) }
            } else {
                drawShapeFill(canvas)
            }
        }

        if (fillAlpha > 0 && layer.emboss.enabled && shapeSil != null) {
            val reliefBmp = BlurEngine.applyAlphaBevelReliefCached(shapeSil.alphaBmp, layer.emboss, "shp_${layer.shapeLabel.name}")
            val bp = sc.bitmapPaint
            bp.reset()
            bp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
            bp.alpha = fillAlpha
            bp.xfermode = sc.srcAtopXfermode
            sc.rectF.set(shapeSil.left, shapeSil.top, shapeSil.left + shapeSil.width, shapeSil.top + shapeSil.height)
            canvas.drawBitmap(reliefBmp, null, sc.rectF, bp)
            bp.xfermode = null
        }

        if (useShapeLighting) {
            val only3dLighting = !(layer.emboss.enabled && layer.emboss.simulateLighting)
            val lAngle = if (only3dLighting) layer.threeD.lightAngle else layer.emboss.lightAngle
            val lStrength = if (only3dLighting) layer.threeD.lightIntensity / 100f else layer.emboss.intensity / 100f
            val lRad = lAngle * PI.toFloat() / 180f
            val span = max(hw, hh) * 1.15f
            val lx = cos(lRad) * span
            val ly = sin(lRad) * span
            val boost = if (only3dLighting) 1.0f else 0.55f
            val hiA = (105f * lStrength * boost * fillAlphaFactor).roundToInt().coerceIn(0, 125)
            val hiMidA = (hiA * 0.42f).roundToInt().coerceIn(0, 125)
            val shA = (80f * lStrength * boost * fillAlphaFactor).roundToInt().coerceIn(0, 100)
            val shMidA = (shA * 0.42f).roundToInt().coerceIn(0, 100)
            val lp = sc.paint
            lp.reset()
            lp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
            lp.style = Paint.Style.FILL
            lp.shader = LinearGradient(
                lx, ly, -lx, -ly,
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
            if (needShapeSaveLayer) {
                lp.xfermode = sc.srcAtopXfermode
                canvas.drawPath(path, lp)
                lp.xfermode = null
            } else {
                lp.xfermode = null
                val clipSave = canvas.save()
                canvas.clipPath(path)
                canvas.drawRect(-hw, -hh, hw, hh, lp)
                canvas.restoreToCount(clipSave)
            }
            lp.shader = null
        }

        if (hasInnerGlow && shapeSil != null) {
            ShadowAndEmbossRenderer.renderLayerInnerGlow(
                canvas = canvas,
                glow = layer.glow,
                silAlphaBmp = shapeSil.alphaBmp,
                silKey = shapeSil.key,
                silScale = silScale,
                boxLeft = shapeSil.left,
                boxTop = shapeSil.top,
                boxW = shapeSil.width,
                boxH = shapeSil.height,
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
                left = -hw,
                top = -hh,
                width = layer.width,
                height = layer.height,
                alphaFactor = fillAlphaFactor,
                autoSeedColor = autoSeedColor,
                sc = sc
            )
        }

        if (hasShining) {
            ShadowAndEmbossRenderer.renderLayerShining(
                canvas = canvas,
                shining = layer.shining,
                left = -hw,
                top = -hh,
                width = layer.width,
                height = layer.height,
                alphaFactor = fillAlphaFactor,
                autoSeedColor = autoSeedColor,
                autoSeedGradient = autoSeedGrad,
                sc = sc
            )
        }

        canvas.restoreToCount(shapeFgSave)

        if (layer.innerShadow.enabled) {
            ShadowAndEmbossRenderer.drawPathInnerShadow(canvas, path, layer.innerShadow, alphaFactor, sc)
        }

        // Stroke (supports solid/gradient, joinStyle, & blurRadius)
        if (layer.stroke.enabled && layer.stroke.width > 0f) {
            val sp = sc.paint
            applyStrokeConfig(sp, layer.stroke, -hw, -hh, layer.width, layer.height, alphaFactor)
            canvas.drawPath(path, sp)
            sp.pathEffect = null
            sp.maskFilter = null
            sp.shader = null
        }

        // Rim Light (crisp directional contour edge & outer halo)
        if (layer.rimLight.enabled && shapeSil != null) {
            ShadowAndEmbossRenderer.renderLayerRimLight(
                canvas = canvas,
                rimLight = layer.rimLight,
                silAlphaBmp = shapeSil.alphaBmp,
                silKey = shapeSil.key,
                silScale = silScale,
                boxLeft = shapeSil.left,
                boxTop = shapeSil.top,
                boxW = shapeSil.width,
                boxH = shapeSil.height,
                alphaFactor = alphaFactor,
                autoSeedColor = autoSeedColor,
                autoSeedGradient = autoSeedGrad,
                sc = sc
            )
        }
        }
    }

    fun renderBezierLayer(canvas: Canvas, layer: BezierLayer, alphaFactor: Float, sc: RenderScratch) {
        if (layer.anchors.size < 2) return
        val path = sc.path
        buildBezierPathInto(path, layer.anchors, layer.closed, layer.width, layer.height)
        val hw = layer.width / 2f
        val hh = layer.height / 2f
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)

        if (layer.shadow.enabled) {
            val sp = sc.paint
            sp.reset()
            sp.flags = Paint.ANTI_ALIAS_FLAG
            sp.strokeCap = Paint.Cap.ROUND
            sp.strokeJoin = Paint.Join.ROUND
            val spreadPx = if (layer.shadow.spread > 0) (layer.shadow.blur * 0.45f + 3f) * (layer.shadow.spread.coerceIn(0, 100) / 50f) else 0f
            sp.style = when {
                layer.fillEnabled && (layer.stroke.enabled || spreadPx > 0.5f) -> Paint.Style.FILL_AND_STROKE
                layer.fillEnabled -> Paint.Style.FILL
                else -> Paint.Style.STROKE
            }
            sp.strokeWidth = layer.stroke.width + spreadPx * 2f
            if (layer.shadow.isGradient) {
                sp.shader = ShapePathBuilder.createShader(layer.shadow.gradient, -hw, -hh, layer.width, layer.height)
                sp.alpha = ((layer.shadow.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
            } else {
                sp.shader = null
                sp.color = RenderPools.shadowPaintColor(layer.shadow, alphaFactor)
            }
            if (layer.shadow.blur > 0.5f) {
                sp.maskFilter = BlurMaskFilter(layer.shadow.blur.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(layer.shadow.offsetX, layer.shadow.offsetY)
            canvas.drawPath(path, sp)
            canvas.restore()
            sp.maskFilter = null
            sp.shader = null
        }

        if (layer.fillEnabled) {
            val fp = sc.paint
            fp.reset()
            fp.flags = Paint.ANTI_ALIAS_FLAG
            fp.style = Paint.Style.FILL
            if (layer.fillType == FillType.GRADIENT) {
                fp.shader = ShapePathBuilder.createShader(layer.gradient, -hw, -hh, layer.width, layer.height)
                fp.alpha = mainAlpha
            } else {
                fp.color = RenderPools.multiplyAlpha(layer.color, alphaFactor)
            }
            canvas.drawPath(path, fp)
            fp.shader = null
        }

        if (layer.stroke.enabled && layer.stroke.width > 0f) {
            val stp = sc.paint
            applyStrokeConfig(stp, layer.stroke, -hw, -hh, layer.width, layer.height, alphaFactor)
            canvas.drawPath(path, stp)
            stp.pathEffect = null
            stp.maskFilter = null
            stp.shader = null
        }
    }

    fun buildBezierPathInto(path: Path, anchors: List<BezierAnchor>, closed: Boolean, w: Float, h: Float) {
        path.reset()
        if (anchors.isEmpty()) return
        fun toX(nx: Float) = (nx - 0.5f) * w
        fun toY(ny: Float) = (ny - 0.5f) * h
        path.moveTo(toX(anchors[0].x), toY(anchors[0].y))
        for (i in 1 until anchors.size) {
            val prev = anchors[i - 1]
            val cur = anchors[i]
            path.cubicTo(
                toX(prev.ctrlOutX), toY(prev.ctrlOutY),
                toX(cur.ctrlInX), toY(cur.ctrlInY),
                toX(cur.x), toY(cur.y)
            )
        }
        if (closed && anchors.size >= 2) {
            val last = anchors.last()
            val first = anchors.first()
            path.cubicTo(
                toX(last.ctrlOutX), toY(last.ctrlOutY),
                toX(first.ctrlInX), toY(first.ctrlInY),
                toX(first.x), toY(first.y)
            )
            path.close()
        }
    }

    fun renderArrowLayer(canvas: Canvas, layer: ArrowLayer, alphaFactor: Float, sc: RenderScratch) {
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)
        if (layer.shadow.enabled) {
            val shadowPaint = sc.paint
            shadowPaint.reset()
            shadowPaint.flags = Paint.ANTI_ALIAS_FLAG
            if (layer.shadow.isGradient) {
                shadowPaint.shader = ShapePathBuilder.createShader(layer.shadow.gradient, -layer.width / 2f, -layer.height / 2f, layer.width, layer.height)
                shadowPaint.alpha = ((layer.shadow.opacity.coerceIn(0, 100) / 100f) * mainAlpha).roundToInt().coerceIn(0, 255)
            } else {
                shadowPaint.shader = null
                shadowPaint.color = RenderPools.shadowPaintColor(layer.shadow, alphaFactor)
            }
            if (layer.shadow.blur > 0.5f) {
                shadowPaint.maskFilter = BlurMaskFilter(layer.shadow.blur.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
            }
            canvas.save()
            canvas.translate(layer.shadow.offsetX, layer.shadow.offsetY)
            ShapePathBuilder.drawArrow(
                canvas, shadowPaint, null, layer.width, layer.stemWidth, layer.headSize,
                layer.startStyle, layer.endStyle
            )
            canvas.restore()
            shadowPaint.maskFilter = null
            shadowPaint.shader = null
        }

        val fillPaint = sc.paint
        fillPaint.reset()
        fillPaint.flags = Paint.ANTI_ALIAS_FLAG
        fillPaint.style = Paint.Style.FILL
        if (layer.fillType == FillType.GRADIENT) {
            fillPaint.shader = ShapePathBuilder.createShader(layer.gradient, -layer.width / 2f, -layer.height / 2f, layer.width, layer.height)
        } else {
            fillPaint.color = layer.color
        }
        fillPaint.alpha = mainAlpha

        val strokePaint = if (layer.stroke.enabled && layer.stroke.width > 0f) {
            sc.auxPaint.apply {
                applyStrokeConfig(this, layer.stroke, -layer.width / 2f, -layer.height / 2f, layer.width, layer.height, alphaFactor)
            }
        } else null

        ShapePathBuilder.drawArrow(
            canvas, fillPaint, strokePaint, layer.width, layer.stemWidth, layer.headSize,
            layer.startStyle, layer.endStyle
        )
        fillPaint.shader = null
        strokePaint?.let {
            it.pathEffect = null
            it.maskFilter = null
            it.shader = null
        }
    }

    fun renderDrawingLayer(canvas: Canvas, layer: DrawingLayer, alphaFactor: Float, sc: RenderScratch) {
        val hw = layer.width / 2f
        val hh = layer.height / 2f
        val hasBrushEngine = layer.strokes.any { it.presetId != "legacy" }
        if (hasBrushEngine) {
            val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
            val targetZoom = RenderPools.effectiveRenderZoom()
            val srcW = layer.sourceWidth.roundToInt().coerceIn(24, 8192)
            val srcH = layer.sourceHeight.roundToInt().coerceIn(24, 8192)
            val maxBmpDim = if (exportDim > 0) exportDim.coerceIn(1600, 8192) else 2400
            val scaleCap = min(targetZoom, maxBmpDim.toFloat() / max(srcW, srcH).toFloat())
            val bmpW = (srcW * scaleCap).roundToInt().coerceIn(24, maxBmpDim)
            val bmpH = (srcH * scaleCap).roundToInt().coerceIn(24, maxBmpDim)
            val key = "dl|${layer.strokes.hashCode()}|$bmpW|$bmpH|${layer.strokes.size}|${layer.strokes.lastOrNull()?.hashCode() ?: 0}"
            val bmp = RenderPools.drawingLayerCache.get(key)?.takeIf { !it.isRecycled } ?: Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888).also { created ->
                val c = Canvas(created)
                c.scale(bmpW.toFloat() / layer.sourceWidth.coerceAtLeast(1f), bmpH.toFloat() / layer.sourceHeight.coerceAtLeast(1f))
                for (st in layer.strokes) {
                    drawStroke(c, st, 1f)
                }
                RenderPools.drawingLayerCache.put(key, created)
            }
            val paint = sc.bitmapPaint
            paint.reset()
            paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            paint.alpha = (255 * alphaFactor).roundToInt().coerceIn(0, 255)
            sc.rectF.set(-hw, -hh, hw, hh)
            canvas.drawBitmap(bmp, null, sc.rectF, paint)
            return
        }

        val sx = layer.width / layer.sourceWidth.coerceAtLeast(1f)
        val sy = layer.height / layer.sourceHeight.coerceAtLeast(1f)

        val saveLayer = canvas.saveLayer(-hw - 30f, -hh - 30f, hw + 30f, hh + 30f, null)
        canvas.translate(-hw, -hh)
        canvas.scale(sx, sy)
        for (stroke in layer.strokes) {
            drawStroke(canvas, stroke, alphaFactor)
        }
        canvas.restoreToCount(saveLayer)
    }

    fun drawStroke(canvas: Canvas, stroke: DrawingStroke, alphaFactor: Float = 1f) {
        if (stroke.presetId != "legacy") {
            BrushEngine.renderStroke(canvas, stroke, alphaFactor)
            return
        }
        drawStrokePoints(
            canvas = canvas,
            points = stroke.points,
            color = stroke.color,
            width = stroke.width,
            blur = stroke.blur,
            dashed = stroke.dashed,
            neon = stroke.neon,
            fill = stroke.fill,
            eraser = stroke.eraser,
            alphaFactor = alphaFactor
        )
    }

    fun drawStrokePoints(
        canvas: Canvas,
        points: List<DrawPoint>,
        color: Int,
        width: Float,
        blur: Float,
        dashed: Boolean,
        neon: Boolean,
        fill: Boolean,
        eraser: Boolean,
        alphaFactor: Float = 1f
    ) {
        if (points.isEmpty()) return
        val sc = RenderPools.scratch()
        val path = sc.auxPath
        path.reset()
        path.moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val midX = (prev.x + curr.x) / 2f
            val midY = (prev.y + curr.y) / 2f
            path.quadTo(prev.x, prev.y, midX, midY)
        }
        if (points.size > 1) {
            val last = points.last()
            path.lineTo(last.x, last.y)
        } else {
            path.lineTo(points[0].x + 0.5f, points[0].y + 0.5f)
        }
        if (fill) path.close()

        val p = sc.paint
        p.reset()
        p.flags = Paint.ANTI_ALIAS_FLAG
        p.strokeWidth = width
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.style = if (fill) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        if (eraser) {
            p.xfermode = sc.clearXfermode
        } else {
            p.color = RenderPools.multiplyAlpha(color, alphaFactor)
            if (dashed) {
                p.pathEffect = DashPathEffect(floatArrayOf(width * 2.2f, width * 1.5f), 0f)
            }
            if (neon) {
                p.maskFilter = BlurMaskFilter((blur + 8f).coerceAtLeast(6f), BlurMaskFilter.Blur.SOLID)
            } else if (blur > 0.5f) {
                p.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            }
        }
        canvas.drawPath(path, p)
        p.xfermode = null
        p.pathEffect = null
        p.maskFilter = null
    }
}
