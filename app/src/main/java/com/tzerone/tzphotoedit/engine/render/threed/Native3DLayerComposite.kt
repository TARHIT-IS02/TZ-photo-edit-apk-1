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

internal fun PixelLabRenderer.stripNon3DForegroundEffectsImpl(layer: CanvasLayer): CanvasLayer {
    return when (layer) {
        is TextLayer -> layer.copy(
            x = 0f,
            y = 0f,
            rotation = 0f,
            opacity = 100,
            hidden = false,
            locked = false,
            blendMode = LayerBlendMode.NORMAL,
            threeD = layer.threeD.copy(depth = 0),
            shadow = layer.shadow.copy(enabled = false),
            threeDShadow = layer.threeDShadow.copy(enabled = false),
            realisticShadow = RealisticShadowConfig(),
            reflection = layer.reflection.copy(enabled = false)
        )
        is ShapeLayer -> layer.copy(
            x = 0f,
            y = 0f,
            rotation = 0f,
            opacity = 100,
            hidden = false,
            locked = false,
            blendMode = LayerBlendMode.NORMAL,
            threeD = layer.threeD.copy(depth = 0),
            shadow = layer.shadow.copy(enabled = false),
            threeDShadow = layer.threeDShadow.copy(enabled = false),
            realisticShadow = RealisticShadowConfig()
        )
        is ImageLayer -> layer.copy(
            x = 0f,
            y = 0f,
            rotation = 0f,
            opacity = 100,
            hidden = false,
            locked = false,
            blendMode = LayerBlendMode.NORMAL,
            threeD = layer.threeD.copy(depth = 0),
            shadow = layer.shadow.copy(enabled = false),
            threeDShadow = layer.threeDShadow.copy(enabled = false),
            realisticShadow = RealisticShadowConfig(),
            reflection = layer.reflection.copy(enabled = false)
        )
        else -> layer
    }
}

internal fun PixelLabRenderer.stripLayerIdAndSpatialImpl(layer: CanvasLayer): CanvasLayer = when (layer) {
    is TextLayer -> layer.copy(
        id = "", name = "", groupId = null, x = 0f, y = 0f, rotation = 0f, opacity = 100, hidden = false, locked = false,
        blendMode = LayerBlendMode.NORMAL, shadow = ShadowConfig(), threeDShadow = ThreeDShadowConfig(),
        realisticShadow = RealisticShadowConfig(), reflection = ReflectionConfig()
    )
    is ShapeLayer -> layer.copy(
        id = "", name = "", groupId = null, x = 0f, y = 0f, rotation = 0f, opacity = 100, hidden = false, locked = false,
        blendMode = LayerBlendMode.NORMAL, shadow = ShadowConfig(), threeDShadow = ThreeDShadowConfig(),
        realisticShadow = RealisticShadowConfig()
    )
    is ImageLayer -> layer.copy(
        id = "", name = "", groupId = null, x = 0f, y = 0f, rotation = 0f, opacity = 100, hidden = false, locked = false,
        blendMode = LayerBlendMode.NORMAL, shadow = ShadowConfig(), threeDShadow = ThreeDShadowConfig(),
        realisticShadow = RealisticShadowConfig(), reflection = ReflectionConfig()
    )
    else -> layer
}

internal fun PixelLabRenderer.buildNative3DCacheKeyImpl(
        layer: CanvasLayer,
        interactive: Boolean,
        zoomTier: Int = 1
    ): String {
    val norm3D = stripLayerIdAndSpatial(layer)
    val td = when (layer) {
        is TextLayer -> layer.threeD
        is ShapeLayer -> layer.threeD
        is ImageLayer -> layer.threeD
        else -> ThreeDConfig()
    }
    return buildString(80) {
        append("gl3d")
        append('|').append(norm3D.hashCode())
        append('|').append(layer.width.roundToInt()).append('x').append(layer.height.roundToInt())
        append('|').append((layer.rotX * 10f).roundToInt()).append(',').append((layer.rotY * 10f).roundToInt())
        append('|').append(if (td.enabled) td.depth else 0).append(',').append(td.angle)
        append(',').append(td.viewMode.ordinal).append(',').append(if (td.simulateLighting) 1 else 0)
        append(',').append(if (interactive) 1 else 0).append('|').append(zoomTier)
    }
}

internal fun PixelLabRenderer.buildFrontSurfaceCacheKeyImpl(
        @Suppress("UNUSED_PARAMETER") layerId: String,
        frontLayer: CanvasLayer,
        hasExtrusion: Boolean,
        td: ThreeDConfig,
        interactive: Boolean,
        zoomTier: Int = 1
): String {
    val sharedFront = when (frontLayer) {
        is TextLayer -> frontLayer.copy(id = "", name = "", groupId = null)
        is ShapeLayer -> frontLayer.copy(id = "", name = "", groupId = null)
        is ImageLayer -> frontLayer.copy(id = "", name = "", groupId = null)
        else -> frontLayer
    }
    return buildString(80) {
        append("f3d")
        append('|').append(sharedFront.hashCode())
        append('|').append(frontLayer.width.roundToInt()).append('x').append(frontLayer.height.roundToInt())
        append('|').append(if (hasExtrusion) 1 else 0)
        append('|').append(if (td.colorAuto) 1 else 0).append(',').append(td.darken).append(',').append(td.color)
        append('|').append(if (interactive) 1 else 0).append('|').append(zoomTier)
    }
}

internal fun PixelLabRenderer.renderNative3DObjectUncachedImpl(
        context: Context,
        layer: CanvasLayer,
        interactive: Boolean,
        sc: RenderScratch,
        displayZoom: Float = 1f
    ): Cached3DRender? {
    val td: ThreeDConfig = when (layer) {
        is TextLayer -> layer.threeD
        is ShapeLayer -> layer.threeD
        is ImageLayer -> layer.threeD
        else -> return null
    }
    val frontLayer = stripNon3DForegroundEffects(layer)
    val hasExtrusion = td.enabled && td.depth > 0
    val zoomTier = (RenderZoomTierMath.quantizeDisplayZoom(displayZoom) * 4f).roundToInt()
    val settledFrontKey = buildFrontSurfaceCacheKey(layer.id, frontLayer, hasExtrusion, td, interactive = false, zoomTier = zoomTier)
    val frontSurfaceKey = buildFrontSurfaceCacheKey(layer.id, frontLayer, hasExtrusion, td, interactive = interactive, zoomTier = zoomTier)

    val cachedFront: CachedFrontSurface = RenderPools.threeDFrontCache.get(settledFrontKey)
        ?.takeIf { !it.bmp.isRecycled }
        ?: (if (interactive) {
            RenderPools.threeDFrontCache.get(frontSurfaceKey)?.takeIf { !it.bmp.isRecycled }
        } else {
            null
        })
        ?: run {
            val fgBounds = when (frontLayer) {
                is TextLayer -> TextLayerRenderer.measureForegroundLocalBounds(context, frontLayer, sc)
                is ShapeLayer -> ShapeAndVectorRenderer.measureForegroundLocalBounds(frontLayer, sc)
                is ImageLayer -> {
                    val strokePad = if (frontLayer.stroke.enabled) {
                        frontLayer.stroke.width * 1.45f + ceil(frontLayer.stroke.blurRadius * 2.5f) + 8f
                    } else 6f
                    val pad = strokePad + 6f
                    val hw = frontLayer.width.coerceAtLeast(16f) * 0.5f
                    val hh = frontLayer.height.coerceAtLeast(16f) * 0.5f
                    floatArrayOf(
                        -hw - pad,
                        -hh - pad,
                        frontLayer.width.coerceAtLeast(16f) + pad * 2f,
                        frontLayer.height.coerceAtLeast(16f) + pad * 2f
                    )
                }
                else -> return null
            }
            val texLeft = fgBounds[0]
            val texTop = fgBounds[1]
            val texW = fgBounds[2].coerceAtLeast(8f)
            val texH = fgBounds[3].coerceAtLeast(8f)

            val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
            val frontMaxDim = when {
                exportDim > 0 -> exportDim.toFloat().coerceIn(1536f, 8192f)
                interactive -> 1280f
                displayZoom > 1.35f -> (2048f * displayZoom.coerceAtMost(2.2f)).coerceAtMost(3600f)
                else -> 2240f
            }
            val maxTexScale = if (exportDim > 0) 8.0f else if (interactive) 2.2f else 4.5f
            val frontScale = min(maxTexScale, frontMaxDim / max(texW, texH))
            val maxOutCap = if (exportDim > 0) 8192 else if (interactive) 1440 else 3600
            val frontW = (texW * frontScale).roundToInt().coerceIn(8, maxOutCap)
            val frontH = (texH * frontScale).roundToInt().coerceIn(8, maxOutCap)
            val frontBmp = runCatching {
                Bitmap.createBitmap(frontW, frontH, Bitmap.Config.ARGB_8888)
            }.getOrNull() ?: return null

            val fc = Canvas(frontBmp)
            fc.save()
            fc.scale(frontW.toFloat() / texW, frontH.toFloat() / texH)
            fc.translate(-texLeft, -texTop)
            applyLayerMaskIfNeeded(fc, frontLayer, sc)
            when (frontLayer) {
                is TextLayer -> TextLayerRenderer.renderTextLayer(context, fc, frontLayer, 1f, sc)
                is ShapeLayer -> ShapeAndVectorRenderer.renderShapeLayer(context, fc, frontLayer, 1f, sc)
                is ImageLayer -> ImageLayerRenderer.renderImageLayer(context, fc, frontLayer, 1f, sc, highResDecode = true)
                else -> Unit
            }
            fc.restore()

            val flatStep = if (interactive) 0.65f else 0.42f
            val vecEps = if (interactive) 0.22f else 0.14f
            val vectorContours: List<ThreeDMeshBuilder.ContourLoop>? = if (hasExtrusion) {
                when {
                    frontLayer is TextLayer &&
                        !frontLayer.background.enabled &&
                        !frontLayer.maskEnabled &&
                        (!frontLayer.stroke.enabled || frontLayer.stroke.width <= 1.5f) &&
                        !TextLayerRenderer.hasFallbackRuns(context, frontLayer, sc) -> {
                        val vecPath = TextLayerRenderer.extractWorldVectorPath(context, frontLayer)
                        VectorPath3DContourExtractor.extractContoursFromPath(vecPath, flatStepPx = flatStep, simplifyEps = vecEps)
                            .takeIf { it.isNotEmpty() }
                    }
                    frontLayer is ShapeLayer &&
                        !frontLayer.maskEnabled &&
                        (!frontLayer.stroke.enabled || frontLayer.stroke.width <= 1.5f) -> {
                        val vecPath = ShapeAndVectorRenderer.buildLocalShapePath(frontLayer)
                        VectorPath3DContourExtractor.extractContoursFromPath(vecPath, flatStepPx = flatStep, simplifyEps = vecEps)
                            .takeIf { it.isNotEmpty() }
                    }
                    else -> null
                }
            } else {
                emptyList()
            }

            val contours = vectorContours ?: if (hasExtrusion) {
                val exportDimNow = RenderPools.exportRenderMaxDim.get() ?: 0
                val contourMax = when {
                    interactive -> 512f
                    exportDimNow > 0 -> 2048f
                    else -> 1440f
                }
                val maxCap = contourMax.toInt()
                val cScale = min(1f, contourMax / max(frontW, frontH).toFloat())
                val cw = (frontW * cScale).roundToInt().coerceIn(8, maxCap)
                val ch = (frontH * cScale).roundToInt().coerceIn(8, maxCap)
                val cBmp = if (cw < frontW - 1 || ch < frontH - 1) {
                    Bitmap.createScaledBitmap(frontBmp, cw, ch, true)
                } else {
                    frontBmp
                }
                val pixels = IntArray(cw * ch)
                cBmp.getPixels(pixels, 0, cw, 0, 0, cw, ch)
                if (cBmp !== frontBmp && !cBmp.isRecycled) {
                    cBmp.recycle()
                }
                val rawAlpha = IntArray(cw * ch) { idx -> (pixels[idx] ushr 24) and 0xFF }
                val smoothedAlpha = VectorPath3DContourExtractor.smoothAlphaForContour(rawAlpha, cw, ch)
                ThreeDMeshBuilder.extractContoursFromAlpha(
                    alpha = smoothedAlpha,
                    w = cw,
                    h = ch,
                    left = texLeft,
                    top = texTop,
                    worldW = texW,
                    worldH = texH,
                    threshold = 80,
                    simplifyEpsPx = 0.3f
                ).ifEmpty {
                    ThreeDMeshBuilder.extractContoursFromAlpha(
                        alpha = smoothedAlpha,
                        w = cw,
                        h = ch,
                        left = texLeft,
                        top = texTop,
                        worldW = texW,
                        worldH = texH,
                        threshold = 24,
                        simplifyEpsPx = 0.3f
                    )
                }
            } else {
                emptyList()
            }

            val baseSeedColor = when (layer) {
                is TextLayer -> layer.effectiveFillColor()
                is ShapeLayer -> layer.effectiveFillColor()
                is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                    layer.colorOverlay
                } else {
                    RenderPools.getOrSampleDominantColor(frontBmp)
                }
                else -> Color.DKGRAY
            }
            val sideColor = if (td.colorAuto) {
                RenderPools.darkenColor(baseSeedColor, td.darken / 100f)
            } else {
                td.color
            }
            CachedFrontSurface(
                bmp = frontBmp,
                texLeft = texLeft,
                texTop = texTop,
                texW = texW,
                texH = texH,
                contours = contours,
                sideColor = sideColor,
                isInteractivePreview = interactive
            ).also { built ->
                RenderPools.threeDFrontCache.put(frontSurfaceKey, built)
            }
        }

    val sideGradient: GradientFill? = if (td.colorAuto) {
        when (layer) {
            is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                RenderPools.darkenGradient(layer.gradient, td.darken)
            } else null
            is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                RenderPools.darkenGradient(layer.gradient, td.darken)
            } else null
            is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) {
                RenderPools.darkenGradient(layer.colorOverlayGradient, td.darken)
            } else null
            else -> null
        }
    } else if (td.fillType == FillType.GRADIENT) {
        td.gradient
    } else {
        null
    }

    val depth = if (td.enabled) td.depth else 0
    val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
    val isPersp = td.viewMode != ThreeDViewMode.OBLIQUE
    val hasTilt3D = (layer.rotX != 0f || layer.rotY != 0f)
    val activeFrontKey = if (cachedFront.isInteractivePreview) frontSurfaceKey else settledFrontKey
    val meshKey = "$activeFrontKey|m|$depth|${td.angle}|p=${if (isPersp) 1 else 0}|t=${if (hasTilt3D) 1 else 0}"

    val res = Native3DGlRenderer.render3DObject(
        frontBitmap = cachedFront.bmp,
        texLeft = cachedFront.texLeft,
        texTop = cachedFront.texTop,
        texW = cachedFront.texW,
        texH = cachedFront.texH,
        contours = cachedFront.contours,
        rotXDeg = layer.rotX,
        rotYDeg = layer.rotY,
        extrudeEnabled = hasExtrusion,
        extrudeDepth = depth,
        extrudeAngleDeg = td.angle,
        isPerspective = isPersp,
        focalDistance = focal,
        sideColor = cachedFront.sideColor,
        sideGradient = sideGradient,
        simulateLighting = td.simulateLighting,
        lightAngleDeg = td.lightAngle,
        lightIntensityPct = td.lightIntensity,
        interactive = interactive,
        frontKey = activeFrontKey,
        meshKey = meshKey,
        displayZoom = displayZoom
    ) ?: return null

    return Cached3DRender(
        bmp = res.bitmap,
        worldLeft = res.worldLeft,
        worldTop = res.worldTop,
        worldWidth = res.worldWidth,
        worldHeight = res.worldHeight,
        isInteractivePreview = res.isInteractivePreview
    )
}

internal fun PixelLabRenderer.drawNative3DLayerReflectionImpl(
        context: Context,
        canvas: Canvas,
        layer: CanvasLayer,
        reflection: ReflectionConfig,
        focalDistance: Float,
        isPerspective: Boolean,
        alphaFactor: Float,
        sc: RenderScratch
    ) {
    val frontLayer = stripNon3DForegroundEffects(layer)
    val anchorBottomY: Float
    val contentH: Float
    val bounds: FloatArray
    when (frontLayer) {
        is TextLayer -> {
            val span = TextLayerRenderer.measureInkVerticalSpan(context, frontLayer, sc)
            anchorBottomY = span.second
            contentH = max(8f, span.second - span.first)
            bounds = TextLayerRenderer.measureForegroundLocalBounds(context, frontLayer, sc)
        }
        is ImageLayer -> {
            val hh = frontLayer.height.coerceAtLeast(16f) * 0.5f
            val hw = frontLayer.width.coerceAtLeast(16f) * 0.5f
            val pad = (if (frontLayer.stroke.enabled) frontLayer.stroke.width * 1.45f + ceil(frontLayer.stroke.blurRadius * 2.5f) else 0f) + 8f
            anchorBottomY = hh
            contentH = frontLayer.height.coerceAtLeast(16f)
            bounds = floatArrayOf(-hw - pad, -hh - pad, frontLayer.width.coerceAtLeast(16f) + pad * 2f, frontLayer.height.coerceAtLeast(16f) + pad * 2f)
        }
        else -> return
    }

    val reflGeom = ThreeDProjectionMath.computeReflectionGeometry(
        anchorBottomY = anchorBottomY,
        contentHeight = contentH,
        offset = reflection.offset,
        stretchPct = reflection.stretch
    )
    val profile = ThreeDProjectionMath.computeReflectionGradientProfile(
        opacityPct = reflection.opacity,
        gradientPct = reflection.gradient,
        reverse = reflection.gradientReverse
    )
    val boxL = bounds[0] - 8f
    val boxR = bounds[0] + bounds[2] + 8f
    val boxT = min(reflGeom.topY, reflGeom.bottomY) - 8f
    val boxB = max(reflGeom.topY, reflGeom.bottomY) + 8f

    canvas.save()
    if (layer.rotX != 0f || layer.rotY != 0f) {
        val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
            rotXDeg = layer.rotX,
            rotYDeg = layer.rotY,
            rotZDeg = 0f,
            offsetX = 0f,
            offsetY = 0f,
            offsetZ = 0f,
            focalDistance = focalDistance,
            isPerspective = isPerspective
        )
        sc.matrix3D.setValues(matVals)
        canvas.concat(sc.matrix3D)
    }
    val reflLayer = canvas.saveLayer(boxL, boxT, boxR, boxB, null)
    canvas.save()
    canvas.translate(0f, reflGeom.topY)
    canvas.scale(1f, reflGeom.scaleY)
    canvas.translate(0f, -anchorBottomY)
    applyLayerMaskIfNeeded(canvas, frontLayer, sc)
    when (frontLayer) {
        is TextLayer -> TextLayerRenderer.renderTextLayer(context, canvas, frontLayer, alphaFactor, sc)
        is ImageLayer -> ImageLayerRenderer.renderImageLayer(context, canvas, frontLayer, alphaFactor, sc, highResDecode = true)
        else -> Unit
    }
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
    canvas.drawRect(boxL, boxT, boxR, boxB, gp)
    gp.xfermode = null
    gp.shader = null
    canvas.restoreToCount(reflLayer)
    canvas.restore()
}

