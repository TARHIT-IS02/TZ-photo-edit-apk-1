package com.tzerone.tzphotoedit.engine

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.tzerone.tzphotoedit.engine.render.BackgroundRenderer
import com.tzerone.tzphotoedit.engine.render.Cached3DRender
import com.tzerone.tzphotoedit.engine.render.CachedFrontSurface
import com.tzerone.tzphotoedit.engine.render.CachedLayerBitmap
import com.tzerone.tzphotoedit.engine.render.ImageLayerRenderer
import com.tzerone.tzphotoedit.engine.render.LayerSilhouette
import com.tzerone.tzphotoedit.engine.render.Native3DGlRenderer
import com.tzerone.tzphotoedit.engine.render.PerfTrace
import com.tzerone.tzphotoedit.engine.render.RealisticShadowEngine
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.engine.render.RenderScratch
import com.tzerone.tzphotoedit.engine.render.ShadowAndEmbossRenderer
import com.tzerone.tzphotoedit.engine.render.ShapeAndVectorRenderer
import com.tzerone.tzphotoedit.engine.render.TextLayerRenderer
import com.tzerone.tzphotoedit.engine.render.VectorPath3DContourExtractor
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowConfig
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ReflectionConfig
import com.tzerone.tzphotoedit.model.RimLightConfig
import com.tzerone.tzphotoedit.model.ShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShapeMaskConfig
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ThreeDConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun PixelLabRenderer.renderFlatOrCachedContentImpl(
    context: Context,
    canvas: Canvas,
    layer: CanvasLayer,
    alphaFactor: Float,
    hasOverride: Boolean,
    overrideImageBitmaps: Map<String, Bitmap>,
    overrideImageSizes: Map<String, Pair<Float, Float>>,
    useLayerCache: Boolean,
    displayZoom: Float = 1f,
    sc: RenderScratch
) {
    var crispZoomBoost = RenderZoomTierMath.quantizeDisplayZoom(displayZoom)
    val hasHeavyRasterFxForZoom = when (layer) {
        is TextLayer -> layer.threeD.enabled || layer.emboss.enabled || layer.threeDShadow.enabled ||
            layer.reflection.enabled || layer.glow.enabled || layer.relight.enabled ||
            layer.rimLight.enabled || layer.shining.enabled || layer.colorGrading.hasEffectiveAdjustments() ||
            layer.maskEnabled || layer.gradientCrop.enabled || layer.innerShadow.enabled
        is ShapeLayer -> layer.threeD.enabled || layer.emboss.enabled || layer.threeDShadow.enabled ||
            layer.glow.enabled || layer.relight.enabled || layer.rimLight.enabled ||
            layer.shining.enabled || layer.colorGrading.hasEffectiveAdjustments() ||
            layer.maskEnabled || layer.gradientCrop.enabled || layer.innerShadow.enabled
        is BezierLayer, is ArrowLayer -> false
        is ImageLayer -> layer.threeD.enabled || layer.emboss.enabled || layer.threeDShadow.enabled ||
            layer.reflection.enabled || layer.glow.enabled || layer.relight.enabled ||
            layer.rimLight.enabled || layer.shining.enabled || layer.colorGrading.hasEffectiveAdjustments() ||
            layer.maskEnabled || layer.gradientCrop.enabled || layer.innerShadow.enabled ||
            layer.shadow.enabled || layer.stroke.enabled || layer.blur.enabled ||
            layer.removeColorEnabled || layer.colorOverlayEnabled || layer.eraserStrokes.isNotEmpty() ||
            layer.brightness != 0 || layer.contrast != 0 || layer.saturation != 0 || layer.hue != 0 ||
            layer.boxPadding.hasPadding()
        else -> true
    }
    val canBypassCacheForCrispZoom = (layer is TextLayer || layer is ShapeLayer || layer is BezierLayer || layer is ArrowLayer || layer is ImageLayer) &&
        layer.rotX == 0f && layer.rotY == 0f &&
        !isPerspectiveEnabled(layer) &&
        !hasHeavyRasterFxForZoom
    if (useLayerCache && !canBypassCacheForCrispZoom && shouldUseLayerCache(layer, hasOverride)) {
        val norm = normalizeLayerForCache(layer)
        val interactive = RenderCacheManager.isInteractiveDrag
        val cacheMaxCap = RenderPools.interactiveLayerCacheMaxDim()
        val desiredMaxDim = RenderZoomTierMath.computeCachedLayerTargetDim(
            layerWidth = norm.width,
            layerHeight = norm.height,
            displayZoom = displayZoom,
            maxInteractiveCap = cacheMaxCap
        )
        crispZoomBoost = RenderZoomTierMath.quantizeDisplayZoom(displayZoom)
        val cacheKey = "layer_${norm.hashCode()}"
        val fallbackKey = "${layer.id}_${normalizeLayerForDragFallback(norm).hashCode()}"
        val existing = RenderPools.layerRenderCache.get(cacheKey)
        val cacheHit = existing != null && !existing.bmp.isRecycled && existing.normalizedLayer == norm
        val canDrawCrispUncachedOnResize = interactive &&
            layer.rotX == 0f &&
            layer.rotY == 0f &&
            !isPerspectiveEnabled(layer) &&
            !isLayerMaskActive(layer) &&
            (layer !is ImageLayer || (layer.eraserStrokes.isEmpty() && !layer.blur.enabled && !layer.emboss.enabled && !layer.removeColorEnabled)) &&
            layer !is DrawingLayer
        val fbForDrag = if (interactive && !cacheHit) {
            RenderPools.dragFallbackLayerCache.get(fallbackKey)?.takeIf { !it.bmp.isRecycled }
        } else null
        if (interactive && !cacheHit) {
            val fb = fbForDrag
            val fbW = fb?.normalizedLayer?.width ?: 0f
            val fbH = fb?.normalizedLayer?.height ?: 0f
            val fbNorm = fb?.normalizedLayer
            val textCurveMatches = if (layer is TextLayer && fbNorm is TextLayer) {
                fbNorm.curve == layer.curve
            } else true
            val textAspectOk = if (layer is TextLayer && fb != null && fbW > 0.5f && fbH > 0.5f) {
                val curAsp = norm.width.coerceAtLeast(0.5f) / norm.height.coerceAtLeast(0.5f)
                val fbAsp = fbW / fbH
                textCurveMatches && abs(curAsp - fbAsp) / fbAsp.coerceAtLeast(0.1f) <= 0.12f
            } else true
            if (fb != null &&
                fbW > 0.5f &&
                fbH > 0.5f &&
                textAspectOk &&
                (!canDrawCrispUncachedOnResize || hasHeavyLayerEffects(layer))
            ) {
                val sx = norm.width.coerceAtLeast(0.5f) / fbW
                val sy = norm.height.coerceAtLeast(0.5f) / fbH
                val p = sc.bitmapPaint
                p.reset()
                p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                p.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
                ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(p, layer.blendMode)
                sc.rectF.set(
                    fb.worldLeft * sx,
                    fb.worldTop * sy,
                    (fb.worldLeft + fb.worldW) * sx,
                    (fb.worldTop + fb.worldH) * sy
                )
                canvas.drawBitmap(fb.bmp, null, sc.rectF, p)
                ShadowAndEmbossRenderer.clearLayerBlendMode(p)
                return
            }
        }
        val cached = if (cacheHit && existing != null) {
            val curMaxBmp = max(existing.bmp.width, existing.bmp.height)
            if (!interactive && !RenderCacheManager.isViewportZooming && (existing.isInteractivePreview || curMaxBmp < (desiredMaxDim * 0.72f).toInt())) {
                // Draw cached preview right away, then re-render zoom-sharp bitmap at desiredMaxDim!
                RenderCacheManager.submitAsyncTask("layer_settle|$cacheKey|$desiredMaxDim") {
                    val cur = RenderPools.layerRenderCache.get(cacheKey)
                    if (cur != null && !cur.isInteractivePreview && cur.normalizedLayer == norm &&
                        max(cur.bmp.width, cur.bmp.height) >= (desiredMaxDim * 0.72f).toInt()
                    ) {
                        return@submitAsyncTask
                    }
                    bakeLayerBitmap(context, norm, targetMaxDim = desiredMaxDim, isInteractivePreview = false)?.let { full ->
                        val latest = RenderPools.layerRenderCache.get(cacheKey)
                        if (latest == null || latest.normalizedLayer == norm) {
                            RenderPools.layerRenderCache.put(cacheKey, full)
                            RenderPools.dragFallbackLayerCache.put(fallbackKey, full)
                        }
                    }
                }
            }
            existing
        } else if (interactive) {
            if (fbForDrag != null && canDrawCrispUncachedOnResize) {
                null
            } else {
                val fastDim = min(desiredMaxDim, 1800)
                bakeLayerBitmap(context, norm, targetMaxDim = fastDim, isInteractivePreview = true)?.also {
                    RenderPools.layerRenderCache.put(cacheKey, it)
                    RenderPools.dragFallbackLayerCache.put(fallbackKey, it)
                }
            }
        } else {
            val fastSyncDim = min(desiredMaxDim, 1440)
            val needUpgrade = desiredMaxDim > fastSyncDim
            val initial = bakeLayerBitmap(context, norm, targetMaxDim = fastSyncDim, isInteractivePreview = needUpgrade)?.also {
                RenderPools.layerRenderCache.put(cacheKey, it)
                RenderPools.dragFallbackLayerCache.put(fallbackKey, it)
            }
            if (needUpgrade && initial != null) {
                RenderCacheManager.submitAsyncTask("layer_settle|$cacheKey|$desiredMaxDim") {
                    if (RenderCacheManager.isInteractiveDrag) return@submitAsyncTask
                    bakeLayerBitmap(context, norm, targetMaxDim = desiredMaxDim, isInteractivePreview = false)?.let { full ->
                        val latest = RenderPools.layerRenderCache.get(cacheKey)
                        if (latest == null || latest.normalizedLayer == norm) {
                            RenderPools.layerRenderCache.put(cacheKey, full)
                            RenderPools.dragFallbackLayerCache.put(fallbackKey, full)
                        }
                    }
                }
            }
            initial
        }

        if (cached != null) {
            RenderPools.dragFallbackLayerCache.put(fallbackKey, cached)
            val p = sc.bitmapPaint
            p.reset()
            p.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
            p.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
            ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(p, layer.blendMode)
            sc.rectF.set(
                cached.worldLeft,
                cached.worldTop,
                cached.worldLeft + cached.worldW,
                cached.worldTop + cached.worldH
            )
            canvas.drawBitmap(cached.bmp, null, sc.rectF, p)
            ShadowAndEmbossRenderer.clearLayerBlendMode(p)
            return
        }
    }

    val perspective = when (layer) {
        is TextLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
        is ShapeLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
        is ImageLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
        else -> null
    }
    if (perspective != null) {
        val hw = layer.width / 2f
        val hh = layer.height / 2f
        val src = sc.srcPts
        src[0] = -hw; src[1] = -hh
        src[2] = hw; src[3] = -hh
        src[4] = hw; src[5] = hh
        src[6] = -hw; src[7] = hh

        val dst = sc.dstPts
        for (i in 0..3) {
            dst[i * 2] = (perspective[i].x - 0.5f) * layer.width
            dst[i * 2 + 1] = (perspective[i].y - 0.5f) * layer.height
        }
        if (sc.matrixPersp.setPolyToPoly(src, 0, dst, 0, 4)) {
            canvas.concat(sc.matrixPersp)
        }
    }

    val blendSave = if (layer.blendMode != LayerBlendMode.NORMAL) {
        val b = computeCachedLayerBounds(layer)
        val bp = sc.auxPaint
        bp.reset()
        bp.flags = Paint.ANTI_ALIAS_FLAG
        ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(bp, layer.blendMode)
        canvas.saveLayer(b[0], b[1], b[0] + b[2], b[1] + b[3], bp).also {
            ShadowAndEmbossRenderer.clearLayerBlendMode(bp)
        }
    } else -1

    applyLayerMaskIfNeeded(canvas, layer, sc)

    val prevDisplayZoom = RenderPools.displayZoomScale.get()
    RenderPools.displayZoomScale.set(crispZoomBoost.coerceIn(1f, 6f))
    try {
        when (layer) {
            is TextLayer -> TextLayerRenderer.renderTextLayer(context, canvas, layer, alphaFactor, sc)
            is ShapeLayer -> ShapeAndVectorRenderer.renderShapeLayer(context, canvas, layer, alphaFactor, sc)
            is BezierLayer -> ShapeAndVectorRenderer.renderBezierLayer(canvas, layer, alphaFactor, sc)
            is ArrowLayer -> ShapeAndVectorRenderer.renderArrowLayer(canvas, layer, alphaFactor, sc)
            is DrawingLayer -> ShapeAndVectorRenderer.renderDrawingLayer(canvas, layer, alphaFactor, sc)
            is ImageLayer -> ImageLayerRenderer.renderImageLayer(
                context, canvas, layer, alphaFactor, sc,
                overrideImageBitmaps[layer.id],
                overrideImageSizes[layer.id],
                highResDecode = true
            )
        }
    } finally {
        if (blendSave >= 0) {
            canvas.restoreToCount(blendSave)
        }
        if (prevDisplayZoom == null) {
            RenderPools.displayZoomScale.remove()
        } else {
            RenderPools.displayZoomScale.set(prevDisplayZoom)
        }
    }
}

internal fun PixelLabRenderer.applyLayerMaskIfNeededImpl(canvas: Canvas, layer: CanvasLayer, sc: RenderScratch) {
    val enabled: Boolean
    val invert: Boolean
    val pts: List<DrawPoint>
    val shapeMask: ShapeMaskConfig
    when (layer) {
        is TextLayer -> { enabled = layer.maskEnabled; invert = layer.maskInvert; pts = layer.maskPoints; shapeMask = layer.shapeMask }
        is ShapeLayer -> { enabled = layer.maskEnabled; invert = layer.maskInvert; pts = layer.maskPoints; shapeMask = layer.shapeMask }
        is ImageLayer -> { enabled = layer.maskEnabled; invert = layer.maskInvert; pts = layer.maskPoints; shapeMask = layer.shapeMask }
        else -> return
    }
    val hw = layer.width / 2f
    val hh = layer.height / 2f
    if (enabled && pts.size >= 3) {
        val maskPath = sc.path
        maskPath.reset()
        maskPath.moveTo((pts[0].x - 0.5f) * layer.width, (pts[0].y - 0.5f) * layer.height)
        for (i in 1 until pts.size) {
            maskPath.lineTo((pts[i].x - 0.5f) * layer.width, (pts[i].y - 0.5f) * layer.height)
        }
        maskPath.close()
        if (invert) {
            val outer = sc.auxPath
            outer.reset()
            outer.addRect(-hw * 3f, -hh * 3f, hw * 3f, hh * 3f, Path.Direction.CW)
            outer.op(maskPath, Path.Op.DIFFERENCE)
            canvas.clipPath(outer)
        } else {
            canvas.clipPath(maskPath)
        }
    }
    if (shapeMask.enabled && layer.id != previewingShapeMaskLayerId) {
        val smPath = ShapePathBuilder.buildShapeMaskPath(shapeMask, layer.width, layer.height, sc.path)
        if (shapeMask.invert) {
            val outer = sc.auxPath
            outer.reset()
            outer.addRect(-hw * 3f, -hh * 3f, hw * 3f, hh * 3f, Path.Direction.CW)
            outer.op(smPath, Path.Op.DIFFERENCE)
            canvas.clipPath(outer)
        } else {
            canvas.clipPath(smPath)
        }
    }
}
