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

/**
 * Facade & coordinator for canvas rendering, offscreen layer bitmap caching (including 3D-rotated layers),
 * progressive interactive/settled preview baking, and high-res export.
 * Actual layer-specific drawing lives cleanly in modular files under `engine.render`.
 */
object PixelLabRenderer {

    fun clearCache() = RenderPools.clearAll()
    fun invalidateFontCaches() = RenderPools.invalidateFontCaches()

    fun trimMemory(level: Int) = RenderPools.trimMemory(level)

    fun trimMemoryCritical() = RenderPools.trimMemoryCritical()

    fun loadBitmap(context: Context, uriString: String): Bitmap? = RenderPools.loadBitmap(context, uriString)

    fun loadHighResBitmap(context: Context, uriString: String, maxDim: Int = 4096): Bitmap? =
        RenderPools.loadHighResBitmap(context, uriString, maxDim)

    fun resolveTextLines(layer: TextLayer, paint: Paint, wrapWidth: Float? = null): List<String> =
        TextLayerRenderer.resolveTextLines(layer, paint, wrapWidth)

    fun measureTextBounds(layer: TextLayer, context: Context? = null): Pair<Float, Float> =
        TextLayerRenderer.measureTextBounds(layer, context)

    fun measureWrappedTextBounds(layer: TextLayer, targetBoxW: Float, context: Context? = null): Pair<Float, Float> =
        TextLayerRenderer.measureWrappedTextBounds(layer, targetBoxW, context)

    fun remeasureTextLayer(updated: TextLayer, prevLayer: TextLayer? = null, context: Context? = null): TextLayer =
        if (prevLayer != null) {
            TextLayerRenderer.remeasurePreservingWrap(updated, prevLayer, context)
        } else {
            val (nw, nh) = TextLayerRenderer.measureTextBounds(updated, context)
            updated.copy(width = nw, height = nh)
        }

    fun buildBezierPathInto(path: Path, anchors: List<BezierAnchor>, closed: Boolean, w: Float, h: Float) =
        ShapeAndVectorRenderer.buildBezierPathInto(path, anchors, closed, w, h)

    fun drawStroke(canvas: Canvas, stroke: DrawingStroke, alphaFactor: Float = 1f) =
        ShapeAndVectorRenderer.drawStroke(canvas, stroke, alphaFactor)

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
    ) = ShapeAndVectorRenderer.drawStrokePoints(canvas, points, color, width, blur, dashed, neon, fill, eraser, alphaFactor)

    fun buildColorMatrixFilter(brightness: Int, contrast: Int, saturation: Int, hue: Int): ColorMatrixColorFilter? =
        RenderPools.buildColorMatrixFilter(brightness, contrast, saturation, hue)

    fun hasBgCornerRadius(bg: BackgroundState, w: Float, h: Float): Boolean =
        BackgroundRenderer.hasBgCornerRadius(bg, w, h)

    fun buildArtboardClipPath(
        bg: BackgroundState,
        w: Float,
        h: Float,
        outPath: Path,
        outRect: RectF,
        radii8: FloatArray
    ): Boolean = BackgroundRenderer.buildArtboardClipPath(bg, w, h, outPath, outRect, radii8)

    fun renderBackground(context: Context, canvas: Canvas, project: ProjectState, w: Float, h: Float) =
        BackgroundRenderer.renderBackground(context, canvas, project, w, h)

    fun exportToBitmap(
        context: Context,
        project: ProjectState,
        outWidth: Int,
        outHeight: Int,
        includeBackground: Boolean = true
    ): Bitmap = exportToBitmapImpl(context, project, outWidth, outHeight, includeBackground)
    internal fun createBitmapWithOomFallback(reqW: Int, reqH: Int): Bitmap = createBitmapWithOomFallbackImpl(reqW, reqH)
    fun invalidateLayer(layerId: String, uriHint: String? = null) = invalidateLayerImpl(layerId, uriHint)
    fun exportArtboardToBitmap(
        context: Context,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState,
        outWidth: Int,
        outHeight: Int,
        includeBackground: Boolean = true
    ): Bitmap = exportArtboardToBitmapImpl(context, project, artboard, outWidth, outHeight, includeBackground)
    fun renderLayerPreviewBitmap(context: Context, layer: CanvasLayer, size: Int = 96): Bitmap = renderLayerPreviewBitmapImpl(context, layer, size)
    fun renderLayerHighResBitmap(context: Context, layer: CanvasLayer, maxDim: Int = 1600): Bitmap? = renderLayerHighResBitmapImpl(context, layer, maxDim)
    fun renderBackgroundHighResBitmap(context: Context, project: ProjectState, maxDim: Int = 2400): Bitmap? = renderBackgroundHighResBitmapImpl(context, project, maxDim)
    fun renderProjectPreviewBitmap(
        context: Context,
        project: ProjectState,
        maxDim: Int = 180,
        includeAllArtboards: Boolean = false
    ): Bitmap = renderProjectPreviewBitmapImpl(context, project, maxDim, includeAllArtboards)
    internal fun drawPreviewCheckerboard(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        tile: Float,
        sc: RenderScratch
    ) = drawPreviewCheckerboardImpl(canvas, left, top, right, bottom, tile, sc)
    internal fun renderMultiArtboardPreviewBitmap(
        context: Context,
        project: ProjectState,
        artboards: List<com.tzerone.tzphotoedit.model.ArtboardState>,
        maxDim: Int
    ): Bitmap = renderMultiArtboardPreviewBitmapImpl(context, project, artboards, maxDim)
    fun renderArtboardBackgroundAndFx(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState,
        skipTransparentBg: Boolean = false
    ) = renderArtboardBackgroundAndFxImpl(context, canvas, project, artboard, skipTransparentBg)
    fun renderArtboardVignette(
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState
    ) = renderArtboardVignetteImpl(canvas, project, artboard)
    internal fun renderArtboardPostOverlays(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState
    ) = renderArtboardPostOverlaysImpl(context, canvas, project, artboard)
    internal fun computeWorkspaceRenderBounds(
        project: ProjectState,
        artboards: List<com.tzerone.tzphotoedit.model.ArtboardState>,
        excludedLayerIds: Set<String>
    ): FloatArray = computeWorkspaceRenderBoundsImpl(project, artboards, excludedLayerIds)
    internal fun renderArtboardContents(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState,
        skipTransparentBg: Boolean,
        clipToArtboard: Boolean,
        overrideImageBitmaps: Map<String, Bitmap>,
        overrideImageSizes: Map<String, Pair<Float, Float>>,
        overrideLayerRotations: Map<String, Float>,
        useLayerCache: Boolean,
        displayZoom: Float,
        excludedLayerIds: Set<String>
    ) = renderArtboardContentsImpl(context, canvas, project, artboard, skipTransparentBg, clipToArtboard, overrideImageBitmaps, overrideImageSizes, overrideLayerRotations, useLayerCache, displayZoom, excludedLayerIds)
    internal fun renderSingleArtboardAndLayers(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState,
        skipTransparentBg: Boolean = false,
        clipToArtboard: Boolean = true,
        overrideImageBitmaps: Map<String, Bitmap> = emptyMap(),
        overrideImageSizes: Map<String, Pair<Float, Float>> = emptyMap(),
        overrideLayerRotations: Map<String, Float> = emptyMap(),
        useLayerCache: Boolean = true,
        displayZoom: Float = 1f,
        excludedLayerIds: Set<String> = emptySet()
    ) = renderSingleArtboardAndLayersImpl(context, canvas, project, artboard, skipTransparentBg, clipToArtboard, overrideImageBitmaps, overrideImageSizes, overrideLayerRotations, useLayerCache, displayZoom, excludedLayerIds)
    fun renderProject(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        skipTransparentBg: Boolean = false,
        clipToArtboard: Boolean = true,
        overrideImageBitmaps: Map<String, Bitmap> = emptyMap(),
        overrideImageSizes: Map<String, Pair<Float, Float>> = emptyMap(),
        overrideLayerRotations: Map<String, Float> = emptyMap(),
        useLayerCache: Boolean = true,) = renderProjectImpl(context, canvas, project, skipTransparentBg, clipToArtboard, overrideImageBitmaps, overrideImageSizes, overrideLayerRotations, useLayerCache)
    internal fun isPerspectiveEnabled(layer: CanvasLayer): Boolean = isPerspectiveEnabledImpl(layer)
    internal fun isLayerMaskActive(layer: CanvasLayer): Boolean = isLayerMaskActiveImpl(layer)
    internal fun normalizeLayerForCache(layer: CanvasLayer): CanvasLayer = normalizeLayerForCacheImpl(layer)
    internal fun shouldUseLayerCache(layer: CanvasLayer, hasOverride: Boolean): Boolean = shouldUseLayerCacheImpl(layer, hasOverride)
    internal fun normalizeLayerForDragFallback(norm: CanvasLayer): CanvasLayer = normalizeLayerForDragFallbackImpl(norm)
    internal fun hasHeavyLayerEffects(layer: CanvasLayer): Boolean = hasHeavyLayerEffectsImpl(layer)
    internal fun computeCachedLayerBounds(layer: CanvasLayer): FloatArray = computeCachedLayerBoundsImpl(layer)
    internal fun bakeLayerBitmap(
        context: Context,
        norm: CanvasLayer,
        targetMaxDim: Int,
        isInteractivePreview: Boolean
    ): CachedLayerBitmap? = bakeLayerBitmapImpl(context, norm, targetMaxDim, isInteractivePreview)
    fun renderLayer(
        context: Context,
        canvas: Canvas,
        layer: CanvasLayer,
        overrideImageBitmaps: Map<String, Bitmap> = emptyMap(),
        overrideImageSizes: Map<String, Pair<Float, Float>> = emptyMap(),
        overrideLayerRotations: Map<String, Float> = emptyMap(),
        useLayerCache: Boolean = true,
        displayZoom: Float = 1f
    ) {
        val sc = RenderPools.scratch()
        val effRotation = overrideLayerRotations[layer.id] ?: layer.rotation
        val alphaFactor = (layer.opacity.coerceIn(0, 100) / 100f)
        val hasOverride = overrideImageBitmaps.containsKey(layer.id) || overrideImageSizes.containsKey(layer.id)

        val tdConfig: ThreeDConfig? = when (layer) {
            is TextLayer -> layer.threeD
            is ShapeLayer -> layer.threeD
            is ImageLayer -> layer.threeD
            else -> null
        }
        val tdShadowConfig: ThreeDShadowConfig? = when (layer) {
            is TextLayer -> layer.threeDShadow
            is ShapeLayer -> layer.threeDShadow
            is ImageLayer -> layer.threeDShadow
            else -> null
        }
        val dropShadowConfig: ShadowConfig? = when (layer) {
            is TextLayer -> layer.shadow
            is ShapeLayer -> layer.shadow
            is ImageLayer -> layer.shadow
            else -> null
        }
        val reflConfig: ReflectionConfig? = when (layer) {
            is TextLayer -> layer.reflection
            is ImageLayer -> layer.reflection
            else -> null
        }

        val isNative3DCandidate = (layer is TextLayer || layer is ShapeLayer || layer is ImageLayer) &&
            !hasOverride &&
            !isPerspectiveEnabled(layer) &&
            ((layer.rotX != 0f || layer.rotY != 0f) ||
                (tdConfig != null && tdConfig.enabled && tdConfig.depth > 0))

        if (isNative3DCandidate) {
            val depth = if (tdConfig?.enabled == true) tdConfig.depth else 10
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
            val isPersp = tdConfig?.viewMode != ThreeDViewMode.OBLIQUE

            val interactive = useLayerCache && RenderCacheManager.isInteractiveDrag
            val zoomTier = (RenderZoomTierMath.quantizeDisplayZoom(displayZoom) * 4f).roundToInt()
            val settledKey = buildNative3DCacheKey(layer, interactive = false, zoomTier = zoomTier)
            val fastKey = buildNative3DCacheKey(layer, interactive = true, zoomTier = zoomTier)

            val glRender: Cached3DRender? = if (!useLayerCache) {
                renderNative3DObjectUncached(context, layer, interactive = false, sc = sc, displayZoom = displayZoom)
            } else {
                val cachedSettled = RenderPools.threeDRenderCache.get(settledKey)?.takeIf { !it.bmp.isRecycled }
                if (cachedSettled != null) {
                    cachedSettled
                } else if (interactive) {
                    val cachedFast = RenderPools.threeDRenderCache.get(fastKey)?.takeIf { !it.bmp.isRecycled }
                    cachedFast ?: renderNative3DObjectUncached(context, layer, interactive = true, sc = sc, displayZoom = displayZoom)?.also {
                        RenderPools.threeDRenderCache.put(fastKey, it)
                    }
                } else {
                    val cachedFast = RenderPools.threeDRenderCache.get(fastKey)?.takeIf { !it.bmp.isRecycled }
                    val fastReady = cachedFast ?: renderNative3DObjectUncached(context, layer, interactive = true, sc = sc, displayZoom = displayZoom)?.also {
                        RenderPools.threeDRenderCache.put(fastKey, it)
                    }
                    RenderCacheManager.submitAsyncTask("gl3d_settle|$settledKey") {
                        if (RenderPools.threeDRenderCache.get(settledKey)?.bmp?.isRecycled == false) {
                            return@submitAsyncTask
                        }
                        val workerScratch = RenderPools.scratch()
                        renderNative3DObjectUncached(context, layer, interactive = false, sc = workerScratch, displayZoom = displayZoom)?.let { full ->
                            RenderPools.threeDRenderCache.put(settledKey, full)
                        }
                    }
                    fastReady
                }
            }

            if (glRender != null) {
                canvas.save()
                canvas.translate(layer.x, layer.y)
                if (effRotation != 0f) {
                    canvas.rotate(effRotation)
                }
                RealisticShadowEngine.drawShadowBehindLayer(context, canvas, layer, alphaFactor, sc)

                val needsSilForShadows = (tdShadowConfig?.enabled == true && tdShadowConfig.preset != ThreeDShadowPreset.FLOOR_LINE) ||
                    (dropShadowConfig?.enabled == true)
                val sil: LayerSilhouette? = if (needsSilForShadows) {
                    when (layer) {
                        is TextLayer -> TextLayerRenderer.buildTextSilhouette(context, layer, sc, highRes = !useLayerCache)
                        is ShapeLayer -> ShapeAndVectorRenderer.getOrBuildShapeSilhouette(layer, sc, highRes = !useLayerCache)
                        is ImageLayer -> ImageLayerRenderer.buildImageSilhouette(context, layer, sc, highRes = !useLayerCache)
                        else -> null
                    }
                } else {
                    null
                }

                if (tdShadowConfig != null && tdShadowConfig.enabled) {
                    val padShiftX = if (layer is TextLayer) (layer.paddingLeft - layer.paddingRight) * 0.5f else 0f
                    val shadowSeedCol = when (layer) {
                        is TextLayer -> layer.effectiveFillColor()
                        is ShapeLayer -> layer.effectiveFillColor()
                        is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                            layer.colorOverlay
                        } else {
                            sil?.defaultSeedColor ?: Color.parseColor("#252B36")
                        }
                        else -> Color.parseColor("#252B36")
                    }
                    val shadowSeedGrad: GradientFill? = when (layer) {
                        is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                        is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                        is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) layer.colorOverlayGradient else null
                        else -> null
                    }
                    canvas.save()
                    if (padShiftX != 0f) canvas.translate(padShiftX, 0f)
                    ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
                        canvas = canvas,
                        halfW = sil?.halfW ?: max(layer.width * 0.5f, 16f),
                        halfH = sil?.halfH ?: max(layer.height * 0.5f, 12f),
                        tdShadow = tdShadowConfig,
                        threeDDepth = depth,
                        threeDAngle = tdConfig?.angle ?: 45,
                        rotXDeg = layer.rotX,
                        rotYDeg = layer.rotY,
                        rotZDeg = 0f,
                        silAlphaBmp = sil?.alphaBmp,
                        silKey = sil?.key ?: "",
                        silLeft = (sil?.left ?: -layer.width * 0.5f) - padShiftX,
                        silTop = sil?.top ?: -layer.height * 0.5f,
                        silRight = (sil?.let { it.left + it.width } ?: (layer.width * 0.5f)) - padShiftX,
                        silBottom = sil?.let { it.top + it.height } ?: (layer.height * 0.5f),
                        focalDistance = focal,
                        alphaFactor = alphaFactor,
                        sc = sc,
                        isPerspective = isPersp,
                        autoSeedColor = shadowSeedCol,
                        autoSeedGradient = shadowSeedGrad
                    )
                    canvas.restore()
                }

                if (reflConfig != null && reflConfig.enabled) {
                    drawNative3DLayerReflection(
                        context = context,
                        canvas = canvas,
                        layer = layer,
                        reflection = reflConfig,
                        focalDistance = focal,
                        isPerspective = isPersp,
                        alphaFactor = alphaFactor,
                        sc = sc
                    )
                }

                if (dropShadowConfig != null && dropShadowConfig.enabled && sil != null) {
                    val silScaleX = sil.alphaBmp.width.toFloat() / sil.width.coerceAtLeast(1f)
                    val blurScaled = (dropShadowConfig.blur * silScaleX).coerceAtLeast(0f)
                    val pad = if (blurScaled > 0.5f) ceil(blurScaled * 2.2f).toInt().coerceIn(4, 160) else 2
                    val shKey = "${sil.key}|glsh|$pad|${(blurScaled * 4f).roundToInt()}"
                    val (shadowAlphaBmp, actualPad) = ShadowAndEmbossRenderer.getOrBuildContourShadow(
                        shKey, sil.alphaBmp, pad, blurScaled, dropShadowConfig.spread
                    )
                    val padWorld = actualPad / silScaleX.coerceAtLeast(0.01f)
                    canvas.save()
                    if (layer.rotX != 0f || layer.rotY != 0f) {
                        val shMat = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                            rotXDeg = layer.rotX,
                            rotYDeg = layer.rotY,
                            rotZDeg = 0f,
                            offsetX = 0f,
                            offsetY = 0f,
                            offsetZ = 0f,
                            focalDistance = focal,
                            isPerspective = isPersp
                        )
                        sc.matrix3D.setValues(shMat)
                        canvas.concat(sc.matrix3D)
                    }
                    ShadowAndEmbossRenderer.drawMaskedDropShadowBitmap(
                        canvas = canvas,
                        shadowAlphaBmp = shadowAlphaBmp,
                        shadow = dropShadowConfig,
                        alphaFactor = alphaFactor,
                        drawLeft = sil.left - padWorld + dropShadowConfig.offsetX,
                        drawTop = sil.top - padWorld + dropShadowConfig.offsetY,
                        drawRight = sil.left + sil.width + padWorld + dropShadowConfig.offsetX,
                        drawBottom = sil.top + sil.height + padWorld + dropShadowConfig.offsetY,
                        sc = sc
                    )
                    canvas.restore()
                }

                val glPaint = sc.bitmapPaint
                glPaint.reset()
                glPaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                glPaint.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
                ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(glPaint, layer.blendMode)
                sc.rectF.set(
                    glRender.worldLeft,
                    glRender.worldTop,
                    glRender.worldLeft + glRender.worldWidth,
                    glRender.worldTop + glRender.worldHeight
                )
                canvas.drawBitmap(glRender.bmp, null, sc.rectF, glPaint)
                ShadowAndEmbossRenderer.clearLayerBlendMode(glPaint)
                canvas.restore()
                return
            }
        }

        val hasTilted3D = (layer.rotX != 0f || layer.rotY != 0f) &&
            !hasOverride &&
            !isPerspectiveEnabled(layer) &&
            ((tdConfig != null && tdConfig.enabled && tdConfig.depth > 0) ||
                (tdShadowConfig != null && tdShadowConfig.enabled))

        if (hasTilted3D) {
            canvas.save()
            canvas.translate(layer.x, layer.y)
            if (effRotation != 0f) {
                canvas.rotate(effRotation)
            }
            RealisticShadowEngine.drawShadowBehindLayer(context, canvas, layer, alphaFactor, sc)

            val depth = tdConfig?.depth ?: 10
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, depth)
            val needsTiltedSil = layer is ImageLayer ||
                (tdShadowConfig != null && tdShadowConfig.enabled && tdShadowConfig.preset != ThreeDShadowPreset.FLOOR_LINE)
            val sil: LayerSilhouette? = if (needsTiltedSil) {
                when (layer) {
                    is TextLayer -> TextLayerRenderer.buildTextSilhouette(context, layer, sc, highRes = !useLayerCache)
                    is ShapeLayer -> ShapeAndVectorRenderer.getOrBuildShapeSilhouette(layer, sc, highRes = !useLayerCache)
                    is ImageLayer -> ImageLayerRenderer.buildImageSilhouette(context, layer, sc, highRes = !useLayerCache)
                    else -> null
                }
            } else {
                null
            }

            val isPersp = tdConfig?.viewMode != ThreeDViewMode.OBLIQUE

            if (tdShadowConfig != null && tdShadowConfig.enabled) {
                val padShiftX = if (layer is TextLayer) (layer.paddingLeft - layer.paddingRight) * 0.5f else 0f
                val shadowSeedCol = when (layer) {
                    is TextLayer -> layer.effectiveFillColor()
                    is ShapeLayer -> layer.effectiveFillColor()
                    is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        sil?.defaultSeedColor ?: Color.parseColor("#252B36")
                    }
                    else -> Color.parseColor("#252B36")
                }
                val shadowSeedGrad: GradientFill? = when (layer) {
                    is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                    is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) layer.gradient else null
                    is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) layer.colorOverlayGradient else null
                    else -> null
                }
                canvas.save()
                if (padShiftX != 0f) canvas.translate(padShiftX, 0f)
                ShadowAndEmbossRenderer.renderThreeDShadowWithPreset(
                    canvas = canvas,
                    halfW = sil?.halfW ?: max(layer.width * 0.5f, 16f),
                    halfH = sil?.halfH ?: max(layer.height * 0.5f, 12f),
                    tdShadow = tdShadowConfig,
                    threeDDepth = if (tdConfig?.enabled == true) tdConfig.depth else 10,
                    threeDAngle = tdConfig?.angle ?: 45,
                    rotXDeg = layer.rotX,
                    rotYDeg = layer.rotY,
                    rotZDeg = 0f,
                    silAlphaBmp = sil?.alphaBmp,
                    silKey = sil?.key ?: "",
                    silLeft = (sil?.left ?: -layer.width * 0.5f) - padShiftX,
                    silTop = sil?.top ?: -layer.height * 0.5f,
                    silRight = (sil?.let { it.left + it.width } ?: (layer.width * 0.5f)) - padShiftX,
                    silBottom = sil?.let { it.top + it.height } ?: (layer.height * 0.5f),
                    focalDistance = focal,
                    alphaFactor = alphaFactor,
                    sc = sc,
                    isPerspective = isPersp,
                    autoSeedColor = shadowSeedCol,
                    autoSeedGradient = shadowSeedGrad
                )
                canvas.restore()
            }

            if (tdConfig != null && tdConfig.enabled && tdConfig.depth > 0) {
                val stride = 1
                val slices = ThreeDProjectionMath.computeExtrusionSlices(
                    depth = tdConfig.depth,
                    angleDeg = tdConfig.angle,
                    stride = stride,
                    hasTilt3D = true,
                    simulateLighting = tdConfig.simulateLighting,
                    lightAngleDeg = tdConfig.lightAngle,
                    lightIntensityPct = tdConfig.lightIntensity,
                    isPerspective = isPersp,
                    focalDistance = focal
                )
                val baseSeedColor = when (layer) {
                    is TextLayer -> layer.effectiveFillColor()
                    is ShapeLayer -> layer.effectiveFillColor()
                    is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.COLOR) {
                        layer.colorOverlay
                    } else {
                        sil?.defaultSeedColor ?: Color.DKGRAY
                    }
                    else -> Color.DKGRAY
                }
                val baseExtrudeColor = if (tdConfig.colorAuto) {
                    RenderPools.darkenColor(baseSeedColor, tdConfig.darken / 100f)
                } else {
                    tdConfig.color
                }
                val autoExtrudeGrad: GradientFill? = if (tdConfig.colorAuto) {
                    when (layer) {
                        is TextLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                            RenderPools.darkenGradient(layer.gradient, tdConfig.darken)
                        } else null
                        is ShapeLayer -> if (layer.textureUri == null && layer.effectiveFillType() == FillType.GRADIENT) {
                            RenderPools.darkenGradient(layer.gradient, tdConfig.darken)
                        } else null
                        is ImageLayer -> if (layer.colorOverlayEnabled && layer.colorOverlayFillType == FillType.GRADIENT) {
                            RenderPools.darkenGradient(layer.colorOverlayGradient, tdConfig.darken)
                        } else null
                        else -> null
                    }
                } else if (tdConfig.fillType == FillType.GRADIENT) {
                    tdConfig.gradient
                } else {
                    null
                }

                val tiltedGradSilBmp = if (layer is ImageLayer && autoExtrudeGrad != null && sil != null) {
                    val gw = sil.alphaBmp.width.coerceAtLeast(1)
                    val gh = sil.alphaBmp.height.coerceAtLeast(1)
                    val tgKey = "tg3d|${sil.key}|${autoExtrudeGrad.hashCode()}|${gw}x$gh"
                    RenderPools.contourMaskCache.get(tgKey)?.takeIf { !it.isRecycled } ?: runCatching {
                        val out = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
                        val gc = Canvas(out)
                        val gp = Paint(Paint.ANTI_ALIAS_FLAG)
                        gp.color = Color.WHITE
                        gc.drawBitmap(sil.alphaBmp, 0f, 0f, gp)
                        gp.shader = ShapePathBuilder.createShader(autoExtrudeGrad, 0f, 0f, gw.toFloat(), gh.toFloat())
                        gp.xfermode = sc.srcInXfermode
                        gc.drawRect(0f, 0f, gw.toFloat(), gh.toFloat(), gp)
                        RenderPools.contourMaskCache.put(tgKey, out)
                        out
                    }.getOrNull()
                } else null

                val slicePaint = sc.bitmapPaint
                for (slice in slices) {
                    val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                        rotXDeg = layer.rotX,
                        rotYDeg = layer.rotY,
                        rotZDeg = 0f,
                        offsetX = slice.offsetX,
                        offsetY = slice.offsetY,
                        offsetZ = slice.offsetZ,
                        focalDistance = focal,
                        isPerspective = isPersp
                    )
                    canvas.save()
                    sc.matrix3D.setValues(matVals)
                    canvas.concat(sc.matrix3D)
                    applyLayerMaskIfNeeded(canvas, layer, sc)
                    val litGrad = if (autoExtrudeGrad != null && tdConfig.simulateLighting) {
                        RenderPools.modulateGradientBrightness(autoExtrudeGrad, slice.brightnessFactor)
                    } else {
                        autoExtrudeGrad
                    }
                    val litCol = if (tdConfig.simulateLighting) {
                        RenderPools.modulateRgbBrightness(baseExtrudeColor, slice.brightnessFactor)
                    } else {
                        baseExtrudeColor
                    }
                    when {
                        layer is TextLayer ->
                            TextLayerRenderer.drawTextVectorSlice(context, canvas, layer, litCol, alphaFactor, sc, litGrad)
                        layer is ShapeLayer ->
                            ShapeAndVectorRenderer.drawShapeVectorSlice(canvas, layer, litCol, alphaFactor, sc, litGrad)
                        tiltedGradSilBmp != null && sil != null -> {
                            slicePaint.reset()
                            slicePaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                            slicePaint.alpha = (255f * alphaFactor).roundToInt().coerceIn(0, 255)
                            slicePaint.colorFilter = if (tdConfig.simulateLighting) {
                                RenderPools.buildColorMatrixFilter(
                                    brightness = ((slice.brightnessFactor - 1f) * 100f).roundToInt().coerceIn(-80, 80),
                                    contrast = 0,
                                    saturation = 0,
                                    hue = 0
                                )
                            } else null
                            sc.auxRectF.set(sil.left, sil.top, sil.left + sil.width, sil.top + sil.height)
                            canvas.drawBitmap(tiltedGradSilBmp, null, sc.auxRectF, slicePaint)
                            slicePaint.colorFilter = null
                        }
                        sil != null -> {
                            slicePaint.reset()
                            slicePaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                            slicePaint.color = RenderPools.multiplyAlpha(litCol, alphaFactor)
                            sc.auxRectF.set(sil.left, sil.top, sil.left + sil.width, sil.top + sil.height)
                            canvas.drawBitmap(sil.alphaBmp, null, sc.auxRectF, slicePaint)
                        }
                    }
                    canvas.restore()
                }
            }

            // Front face at offsetZ = 0 with Perspective or Oblique matrix
            val frontMat = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                rotXDeg = layer.rotX,
                rotYDeg = layer.rotY,
                rotZDeg = 0f,
                offsetX = 0f,
                offsetY = 0f,
                offsetZ = 0f,
                focalDistance = focal,
                isPerspective = isPersp
            )
            canvas.save()
            sc.matrix3D.setValues(frontMat)
            canvas.concat(sc.matrix3D)

            val frontLayer: CanvasLayer = when (layer) {
                is TextLayer -> layer.copy(
                    threeD = layer.threeD.copy(depth = 0),
                    threeDShadow = layer.threeDShadow.copy(enabled = false),
                    realisticShadow = RealisticShadowConfig()
                )
                is ShapeLayer -> layer.copy(
                    threeD = layer.threeD.copy(depth = 0),
                    threeDShadow = layer.threeDShadow.copy(enabled = false),
                    realisticShadow = RealisticShadowConfig()
                )
                is ImageLayer -> layer.copy(
                    threeD = layer.threeD.copy(depth = 0),
                    threeDShadow = layer.threeDShadow.copy(enabled = false),
                    realisticShadow = RealisticShadowConfig()
                )
                else -> layer
            }

            renderFlatOrCachedContent(
                context = context,
                canvas = canvas,
                layer = frontLayer,
                alphaFactor = alphaFactor,
                hasOverride = hasOverride,
                overrideImageBitmaps = overrideImageBitmaps,
                overrideImageSizes = overrideImageSizes,
                useLayerCache = useLayerCache,
                displayZoom = displayZoom,
                sc = sc
            )
            canvas.restore()
            canvas.restore()
            return
        }

        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (effRotation != 0f) {
            canvas.rotate(effRotation)
        }
        RealisticShadowEngine.drawShadowBehindLayer(context, canvas, layer, alphaFactor, sc)

        if (layer.rotX != 0f || layer.rotY != 0f) {
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, tdConfig?.depth ?: 0)
            val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                rotXDeg = layer.rotX,
                rotYDeg = layer.rotY,
                rotZDeg = 0f,
                offsetX = 0f,
                offsetY = 0f,
                offsetZ = 0f,
                focalDistance = focal,
                isPerspective = (tdConfig?.viewMode != ThreeDViewMode.OBLIQUE)
            )
            sc.matrix3D.setValues(matVals)
            canvas.concat(sc.matrix3D)
        }

        renderFlatOrCachedContent(
            context = context,
            canvas = canvas,
            layer = layer,
            alphaFactor = alphaFactor,
            hasOverride = hasOverride,
            overrideImageBitmaps = overrideImageBitmaps,
            overrideImageSizes = overrideImageSizes,
            useLayerCache = useLayerCache,
            displayZoom = displayZoom,
            sc = sc
        )

        canvas.restore()
    }

    internal fun stripNon3DForegroundEffects(layer: CanvasLayer): CanvasLayer = stripNon3DForegroundEffectsImpl(layer)
    internal fun stripLayerIdAndSpatial(layer: CanvasLayer): CanvasLayer = stripLayerIdAndSpatialImpl(layer)
    internal fun buildNative3DCacheKey(
        layer: CanvasLayer,
        interactive: Boolean,
        zoomTier: Int = 1
    ): String = buildNative3DCacheKeyImpl(layer, interactive, zoomTier)
    internal fun buildFrontSurfaceCacheKey(
        @Suppress("UNUSED_PARAMETER") layerId: String,
        frontLayer: CanvasLayer,
        hasExtrusion: Boolean,
        td: ThreeDConfig,
        interactive: Boolean,
        zoomTier: Int = 1) = buildFrontSurfaceCacheKeyImpl(layerId, frontLayer, hasExtrusion, td, interactive, zoomTier)
    internal fun renderNative3DObjectUncached(
        context: Context,
        layer: CanvasLayer,
        interactive: Boolean,
        sc: RenderScratch,
        displayZoom: Float = 1f
    ): Cached3DRender? = renderNative3DObjectUncachedImpl(context, layer, interactive, sc, displayZoom)
    internal fun drawNative3DLayerReflection(
        context: Context,
        canvas: Canvas,
        layer: CanvasLayer,
        reflection: ReflectionConfig,
        focalDistance: Float,
        isPerspective: Boolean,
        alphaFactor: Float,
        sc: RenderScratch
    ) = drawNative3DLayerReflectionImpl(context, canvas, layer, reflection, focalDistance, isPerspective, alphaFactor, sc)
    internal fun renderFlatOrCachedContent(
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
    ) = renderFlatOrCachedContentImpl(context, canvas, layer, alphaFactor, hasOverride, overrideImageBitmaps, overrideImageSizes, useLayerCache, displayZoom, sc)
    internal fun applyLayerMaskIfNeeded(canvas: Canvas, layer: CanvasLayer, sc: RenderScratch) = applyLayerMaskIfNeededImpl(canvas, layer, sc)

    fun rasterizeLayerToImageLayer(context: Context, layer: CanvasLayer): ImageLayer? = rasterizeLayerToImageLayerImpl(context, layer)
    fun mergeLayersToTightImage(
        context: Context,
        layers: List<CanvasLayer>,
        id: String = "merged_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name: String = "Merged Layer") = mergeLayersToTightImageImpl(context, layers, id, name)
}
