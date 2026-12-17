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

internal fun PixelLabRenderer.renderArtboardBackgroundAndFxImpl(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState,
        skipTransparentBg: Boolean = false
    ) {
    val w = artboard.width.toFloat()
    val h = artboard.height.toFloat()
    val sc = RenderPools.scratch()
    val isPureTransparent = artboard.background.type == BackgroundType.TRANSPARENT
    val abProject = if (project.background == artboard.background && project.width == artboard.width && project.height == artboard.height) {
        project
    } else {
        project.copy(width = artboard.width, height = artboard.height, background = artboard.background)
    }
    val bgSave = canvas.save()
    canvas.translate(artboard.x, artboard.y)
    BackgroundRenderer.clipArtboardShape(canvas, artboard.background, w, h, sc)
    if (!skipTransparentBg) {
        BackgroundRenderer.renderBackground(context, canvas, abProject, w, h)
    }
    canvas.restoreToCount(bgSave)
}

internal fun PixelLabRenderer.renderArtboardVignetteImpl(
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState
    ) {
    if (!project.effects.vignetteEnabled) return
    val w = artboard.width.toFloat()
    val h = artboard.height.toFloat()
    val sc = RenderPools.scratch()
    val vigSave = canvas.save()
    canvas.translate(artboard.x, artboard.y)
    BackgroundRenderer.clipArtboardShape(canvas, artboard.background, w, h, sc)
    BackgroundRenderer.renderVignette(canvas, w, h, project.effects)
    canvas.restoreToCount(vigSave)
}

internal fun PixelLabRenderer.renderArtboardPostOverlaysImpl(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState
    ) {
    val fx = project.effects
    if (!fx.stripesEnabled && !fx.noiseEnabled && !fx.vignetteEnabled) return
    val w = artboard.width.toFloat()
    val h = artboard.height.toFloat()
    val sc = RenderPools.scratch()
    val fxSave = canvas.save()
    canvas.translate(artboard.x, artboard.y)
    BackgroundRenderer.clipArtboardShape(canvas, artboard.background, w, h, sc)
    if (fx.stripesEnabled) {
        BackgroundRenderer.renderStripes(context, canvas, w, h, fx)
    }
    if (fx.noiseEnabled) {
        BackgroundRenderer.renderNoise(context, canvas, w, h, fx)
    }
    if (fx.vignetteEnabled) {
        BackgroundRenderer.renderVignette(canvas, w, h, fx)
    }
    canvas.restoreToCount(fxSave)
}

internal fun PixelLabRenderer.computeWorkspaceRenderBoundsImpl(
        project: ProjectState,
        artboards: List<com.tzerone.tzphotoedit.model.ArtboardState>,
        excludedLayerIds: Set<String>
    ): FloatArray {
    var minX = artboards.minOfOrNull { it.x } ?: 0f
    var minY = artboards.minOfOrNull { it.y } ?: 0f
    var maxX = artboards.maxOfOrNull { it.x + it.width } ?: project.width.toFloat().coerceAtLeast(1f)
    var maxY = artboards.maxOfOrNull { it.y + it.height } ?: project.height.toFloat().coerceAtLeast(1f)
    val gMap = project.groupMap()
    for (layer in project.layers) {
        if (layer.id in excludedLayerIds) continue
        if (project.isLayerEffectivelyHidden(layer, gMap)) continue
        val aabb = MultiSelectAndArtboardMath.computeLayerAabb(layer)
        val rsPad = RealisticShadowEngine.computeShadowPadding(layer)
        val effectMargin = max(max(512f, max(layer.width, layer.height) * 0.65f), rsPad + 32f)
        if (aabb.left - effectMargin < minX) minX = aabb.left - effectMargin
        if (aabb.top - effectMargin < minY) minY = aabb.top - effectMargin
        if (aabb.right + effectMargin > maxX) maxX = aabb.right + effectMargin
        if (aabb.bottom + effectMargin > maxY) maxY = aabb.bottom + effectMargin
    }
    val basePad = 256f
    return floatArrayOf(
        min(minX, (artboards.minOfOrNull { it.x } ?: 0f) - basePad),
        min(minY, (artboards.minOfOrNull { it.y } ?: 0f) - basePad),
        max(maxX, (artboards.maxOfOrNull { it.x + it.width } ?: 0f) + basePad),
        max(maxY, (artboards.maxOfOrNull { it.y + it.height } ?: 0f) + basePad)
    )
}

internal fun PixelLabRenderer.renderArtboardContentsImpl(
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
    ) = PerfTrace.section("Renderer.renderArtboard") {
    val sc = RenderPools.scratch()
    val fx = project.effects
    val globalColorFilter = RenderPools.buildColorMatrixFilter(
        fx.brightness,
        fx.contrast,
        fx.saturation,
        fx.hue
    )
    val colorAdjSave = if (globalColorFilter != null) {
        val adjPaint = sc.auxPaint
        adjPaint.reset()
        adjPaint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
        adjPaint.colorFilter = globalColorFilter
        if (clipToArtboard) {
            canvas.saveLayer(
                artboard.x,
                artboard.y,
                artboard.x + artboard.width,
                artboard.y + artboard.height,
                adjPaint
            )
        } else {
            val wb = computeWorkspaceRenderBounds(project, listOf(artboard), excludedLayerIds)
            canvas.saveLayer(wb[0], wb[1], wb[2], wb[3], adjPaint)
        }.also {
            adjPaint.colorFilter = null
        }
    } else -1

    renderArtboardBackgroundAndFx(context, canvas, project, artboard, skipTransparentBg)
    val layerSave = if (clipToArtboard) {
        canvas.save().also {
            canvas.translate(artboard.x, artboard.y)
            BackgroundRenderer.clipArtboardShape(canvas, artboard.background, artboard.width.toFloat(), artboard.height.toFloat(), sc)
            canvas.translate(-artboard.x, -artboard.y)
        }
    } else {
        -1
    }
    val gMap = project.groupMap()
    for (layer in project.layers) {
        if (layer.id in excludedLayerIds) continue
        if (!project.isLayerEffectivelyHidden(layer, gMap)) {
            renderLayer(
                context = context,
                canvas = canvas,
                layer = layer,
                overrideImageBitmaps = overrideImageBitmaps,
                overrideImageSizes = overrideImageSizes,
                overrideLayerRotations = overrideLayerRotations,
                useLayerCache = useLayerCache,
                displayZoom = displayZoom
            )
        }
    }
    if (layerSave >= 0) {
        canvas.restoreToCount(layerSave)
    }
    if (colorAdjSave >= 0) {
        canvas.restoreToCount(colorAdjSave)
    }
    renderArtboardPostOverlays(context, canvas, project, artboard)
}

internal fun PixelLabRenderer.renderSingleArtboardAndLayersImpl(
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
) {
    val gMap = project.groupMap()
    val hasCustomBlendLayer = project.layers.any { layer ->
        layer.id !in excludedLayerIds &&
            !project.isLayerEffectivelyHidden(layer, gMap) &&
            layer.blendMode != LayerBlendMode.NORMAL
    }
    val hasGlobalColorGrade = project.effects.colorGrading.hasEffectiveAdjustments()

    if (hasGlobalColorGrade) {
        val bounds = if (clipToArtboard) {
            floatArrayOf(
                artboard.x,
                artboard.y,
                artboard.x + artboard.width.toFloat().coerceAtLeast(2f),
                artboard.y + artboard.height.toFloat().coerceAtLeast(2f)
            )
        } else {
            computeWorkspaceRenderBounds(project, listOf(artboard), excludedLayerIds)
        }
        val minX = bounds[0]
        val minY = bounds[1]
        val w = (bounds[2] - minX).coerceAtLeast(2f)
        val h = (bounds[3] - minY).coerceAtLeast(2f)
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val targetMax = when {
            exportDim > 0 -> exportDim.coerceIn(1024, 8192)
            RenderCacheManager.isInteractiveDrag -> 2400
            else -> 3200
        }
        val s = min(max(1f, displayZoom), targetMax.toFloat() / max(w, h))
        val bw = (w * s).roundToInt().coerceIn(8, targetMax)
        val bh = (h * s).roundToInt().coerceIn(8, targetMax)
        val rawBmp = runCatching { createBitmapWithOomFallback(bw, bh) }.getOrNull()
        if (rawBmp != null) {
            var graded: Bitmap? = null
            try {
                val abCanvas = Canvas(rawBmp)
                abCanvas.save()
                abCanvas.scale(bw.toFloat() / w, bh.toFloat() / h)
                abCanvas.translate(-minX, -minY)
                renderArtboardContents(
                    context = context,
                    canvas = abCanvas,
                    project = project,
                    artboard = artboard,
                    skipTransparentBg = skipTransparentBg,
                    clipToArtboard = clipToArtboard,
                    overrideImageBitmaps = overrideImageBitmaps,
                    overrideImageSizes = overrideImageSizes,
                    overrideLayerRotations = overrideLayerRotations,
                    useLayerCache = useLayerCache,
                    displayZoom = displayZoom,
                    excludedLayerIds = excludedLayerIds
                )
                abCanvas.restore()
                graded = BlurEngine.applyColorGradingDirect(
                    src = rawBmp,
                    config = project.effects.colorGrading,
                    maxWorkDim = targetMax
                )
                val sc = RenderPools.scratch()
                val bp = sc.bitmapPaint
                bp.reset()
                bp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
                sc.rectF.set(minX, minY, minX + w, minY + h)
                canvas.drawBitmap(graded, null, sc.rectF, bp)
            } finally {
                val gBmp = graded
                if (gBmp != null && gBmp !== rawBmp && !gBmp.isRecycled) gBmp.recycle()
                if (!rawBmp.isRecycled) rawBmp.recycle()
            }
            return
        }
    }

    val isolationSave = if (hasCustomBlendLayer) {
        if (clipToArtboard) {
            canvas.saveLayer(
                artboard.x,
                artboard.y,
                artboard.x + artboard.width,
                artboard.y + artboard.height,
                null
            )
        } else {
            val wb = computeWorkspaceRenderBounds(project, listOf(artboard), excludedLayerIds)
            canvas.saveLayer(wb[0], wb[1], wb[2], wb[3], null)
        }
    } else -1

    renderArtboardContents(
        context = context,
        canvas = canvas,
        project = project,
        artboard = artboard,
        skipTransparentBg = skipTransparentBg,
        clipToArtboard = clipToArtboard,
        overrideImageBitmaps = overrideImageBitmaps,
        overrideImageSizes = overrideImageSizes,
        overrideLayerRotations = overrideLayerRotations,
        useLayerCache = useLayerCache,
        displayZoom = displayZoom,
        excludedLayerIds = excludedLayerIds
    )

    if (isolationSave >= 0) {
        canvas.restoreToCount(isolationSave)
    }
}

internal fun PixelLabRenderer.renderProjectImpl(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        skipTransparentBg: Boolean = false,
        clipToArtboard: Boolean = true,
        overrideImageBitmaps: Map<String, Bitmap> = emptyMap(),
        overrideImageSizes: Map<String, Pair<Float, Float>> = emptyMap(),
        overrideLayerRotations: Map<String, Float> = emptyMap(),
        useLayerCache: Boolean = true,
    displayZoom: Float = 1f,
    excludedLayerIds: Set<String> = emptySet()
) {
    val artboards = project.effectiveArtboards()
    if (artboards.size == 1) {
        val ab = artboards.first()
        renderSingleArtboardAndLayers(
            context = context,
            canvas = canvas,
            project = project,
            artboard = ab,
            skipTransparentBg = skipTransparentBg,
            clipToArtboard = clipToArtboard,
            overrideImageBitmaps = overrideImageBitmaps,
            overrideImageSizes = overrideImageSizes,
            overrideLayerRotations = overrideLayerRotations,
            useLayerCache = useLayerCache,
            displayZoom = displayZoom,
            excludedLayerIds = excludedLayerIds
        )
        return
    }
    val gMap = project.groupMap()
    val hasCustomBlendLayer = project.layers.any { layer ->
        layer.id !in excludedLayerIds &&
            !project.isLayerEffectivelyHidden(layer, gMap) &&
            layer.blendMode != LayerBlendMode.NORMAL
    }
    val fx = project.effects
    val globalColorFilter = RenderPools.buildColorMatrixFilter(
        fx.brightness,
        fx.contrast,
        fx.saturation,
        fx.hue
    )
    val hasGlobalColorGrade = fx.colorGrading.hasEffectiveAdjustments()
    val wb = computeWorkspaceRenderBounds(project, artboards, excludedLayerIds)
    val minX = wb[0]
    val minY = wb[1]
    val maxX = wb[2]
    val maxY = wb[3]

    if (hasGlobalColorGrade) {
        if (clipToArtboard) {
            for (ab in artboards) {
                renderSingleArtboardAndLayers(
                    context = context,
                    canvas = canvas,
                    project = project,
                    artboard = ab,
                    skipTransparentBg = skipTransparentBg,
                    clipToArtboard = true,
                    overrideImageBitmaps = overrideImageBitmaps,
                    overrideImageSizes = overrideImageSizes,
                    overrideLayerRotations = overrideLayerRotations,
                    useLayerCache = useLayerCache,
                    displayZoom = displayZoom,
                    excludedLayerIds = excludedLayerIds
                )
            }
            return
        }
        val w = (maxX - minX).coerceAtLeast(2f)
        val h = (maxY - minY).coerceAtLeast(2f)
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val targetMax = when {
            exportDim > 0 -> exportDim.coerceIn(1024, 8192)
            RenderCacheManager.isInteractiveDrag -> 2400
            else -> 3200
        }
        val s = min(max(1f, displayZoom), targetMax.toFloat() / max(w, h))
        val bw = (w * s).roundToInt().coerceIn(8, targetMax)
        val bh = (h * s).roundToInt().coerceIn(8, targetMax)
        val rawBmp = runCatching { createBitmapWithOomFallback(bw, bh) }.getOrNull()
        if (rawBmp != null) {
            var graded: Bitmap? = null
            try {
                val wsCanvas = Canvas(rawBmp)
                wsCanvas.save()
                wsCanvas.scale(bw.toFloat() / w, bh.toFloat() / h)
                wsCanvas.translate(-minX, -minY)
                for (ab in artboards) {
                    renderArtboardBackgroundAndFx(context, wsCanvas, project, ab, skipTransparentBg)
                }
                for (layer in project.layers) {
                    if (layer.id in excludedLayerIds) continue
                    if (!project.isLayerEffectivelyHidden(layer, gMap)) {
                        renderLayer(
                            context = context,
                            canvas = wsCanvas,
                            layer = layer,
                            overrideImageBitmaps = overrideImageBitmaps,
                            overrideImageSizes = overrideImageSizes,
                            overrideLayerRotations = overrideLayerRotations,
                            useLayerCache = useLayerCache,
                            displayZoom = displayZoom
                        )
                    }
                }
                wsCanvas.restore()
                graded = BlurEngine.applyColorGradingDirect(
                    src = rawBmp,
                    config = fx.colorGrading,
                    maxWorkDim = targetMax
                )
                val sc = RenderPools.scratch()
                val bp = sc.bitmapPaint
                bp.reset()
                bp.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG
                sc.rectF.set(minX, minY, minX + w, minY + h)
                canvas.drawBitmap(graded, null, sc.rectF, bp)
                for (ab in artboards) {
                    renderArtboardPostOverlays(context, canvas, project, ab)
                }
            } finally {
                val gBmp = graded
                if (gBmp != null && gBmp !== rawBmp && !gBmp.isRecycled) gBmp.recycle()
                if (!rawBmp.isRecycled) rawBmp.recycle()
            }
            return
        }
    }

    val multiIsoSave = if (hasCustomBlendLayer || globalColorFilter != null) {
        val layerPaint = globalColorFilter?.let { cf ->
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { colorFilter = cf }
        }
        canvas.saveLayer(minX, minY, maxX, maxY, layerPaint)
    } else -1

    for (ab in artboards) {
        renderArtboardBackgroundAndFx(context, canvas, project, ab, skipTransparentBg)
    }
    for (layer in project.layers) {
        if (layer.id in excludedLayerIds) continue
        if (!project.isLayerEffectivelyHidden(layer, gMap)) {
            renderLayer(
                context = context,
                canvas = canvas,
                layer = layer,
                overrideImageBitmaps = overrideImageBitmaps,
                overrideImageSizes = overrideImageSizes,
                overrideLayerRotations = overrideLayerRotations,
                useLayerCache = useLayerCache,
                displayZoom = displayZoom
            )
        }
    }
    if (multiIsoSave >= 0) {
        canvas.restoreToCount(multiIsoSave)
    }
    for (ab in artboards) {
        renderArtboardPostOverlays(context, canvas, project, ab)
    }
}

/**
 * Allow offscreen bitmap caching EVEN when rotX/rotY != 0!
 * `renderLayer` applies 3D Camera rotX/rotY transform on `canvas` BEFORE blitting the cached bitmap,
 * turning 3D rotation dragging on Text, Shapes, and Image layers into a <1ms GPU blit.
 */
