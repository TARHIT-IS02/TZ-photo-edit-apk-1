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

internal fun PixelLabRenderer.exportToBitmapImpl(
        context: Context,
        project: ProjectState,
        outWidth: Int,
        outHeight: Int,
        includeBackground: Boolean = true
    ): Bitmap {
    return exportArtboardToBitmap(
        context = context,
        project = project,
        artboard = project.activeArtboard(),
        outWidth = outWidth,
        outHeight = outHeight,
        includeBackground = includeBackground
    )
}

internal fun PixelLabRenderer.createBitmapWithOomFallbackImpl(reqW: Int, reqH: Int): Bitmap {
    var tw = reqW.coerceAtLeast(1)
    var th = reqH.coerceAtLeast(1)
    for (attempt in 0..3) {
        try {
            return Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            RenderPools.trimMemoryCritical()
            tw = (tw * 0.65f).roundToInt().coerceAtLeast(64)
            th = (th * 0.65f).roundToInt().coerceAtLeast(64)
        }
    }
    return Bitmap.createBitmap(tw.coerceAtMost(512), th.coerceAtMost(512), Bitmap.Config.ARGB_8888)
}

internal fun PixelLabRenderer.invalidateLayerImpl(layerId: String, uriHint: String? = null) {
    RenderPools.invalidateLayer(layerId, uriHint)
}

internal fun PixelLabRenderer.exportArtboardToBitmapImpl(
        context: Context,
        project: ProjectState,
        artboard: com.tzerone.tzphotoedit.model.ArtboardState,
        outWidth: Int,
        outHeight: Int,
        includeBackground: Boolean = true
    ): Bitmap {
    if (max(outWidth, outHeight) >= 2048) {
        RenderPools.layerRenderCache.evictAll()
        RenderPools.threeDRenderCache.evictAll()
        RenderPools.threeDFrontCache.evictAll()
        RenderPools.bgBlurCache.evictAll()
    }
    val out = createBitmapWithOomFallback(outWidth.coerceAtLeast(1), outHeight.coerceAtLeast(1))
    val actualW = out.width
    val actualH = out.height
    val canvas = Canvas(out)
    val sx = actualW.toFloat() / artboard.width.toFloat().coerceAtLeast(1f)
    val sy = actualH.toFloat() / artboard.height.toFloat().coerceAtLeast(1f)
    val prevExportDim = RenderPools.exportRenderMaxDim.get()
    val prevExportZoom = RenderPools.exportZoomScale.get()
    val exportZoom = max(sx, sy).coerceAtLeast(1f)
    RenderPools.exportRenderMaxDim.set(max(actualW, actualH).coerceIn(1024, 8192))
    RenderPools.exportZoomScale.set(exportZoom)
    try {
        canvas.save()
        canvas.scale(sx, sy)
        canvas.translate(-artboard.x, -artboard.y)
        val abProject = project.copy(
            width = artboard.width,
            height = artboard.height,
            background = artboard.background
        )
        renderSingleArtboardAndLayers(
            context = context,
            canvas = canvas,
            project = abProject,
            artboard = artboard,
            skipTransparentBg = !includeBackground,
            clipToArtboard = true,
            useLayerCache = false,
            displayZoom = exportZoom
        )
        canvas.restore()
    } finally {
        if (prevExportDim == null) {
            RenderPools.exportRenderMaxDim.remove()
        } else {
            RenderPools.exportRenderMaxDim.set(prevExportDim)
        }
        if (prevExportZoom == null) {
            RenderPools.exportZoomScale.remove()
        } else {
            RenderPools.exportZoomScale.set(prevExportZoom)
        }
    }
    return out
}

internal fun PixelLabRenderer.renderLayerPreviewBitmapImpl(context: Context, layer: CanvasLayer, size: Int = 96): Bitmap {
    val s = size.coerceIn(48, 256)
    val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val sc = RenderPools.scratch()

    val tile = (s / 8).coerceAtLeast(6)
    val pLight = sc.paint.apply { reset(); color = Color.parseColor("#7A828E") }
    val pDark = sc.auxPaint.apply { reset(); color = Color.parseColor("#646B75") }
    var y = 0
    while (y < s) {
        var x = 0
        val rowOdd = (y / tile) % 2 == 1
        while (x < s) {
            val colOdd = (x / tile) % 2 == 1
            canvas.drawRect(
                x.toFloat(), y.toFloat(),
                (x + tile).toFloat(), (y + tile).toFloat(),
                if (rowOdd xor colOdd) pDark else pLight
            )
            x += tile
        }
        y += tile
    }

    val previewLayer = layer.copyBase(
        hidden = false,
        opacity = if (layer.opacity <= 10) 100 else layer.opacity
    )
    val localBounds: FloatArray = when (previewLayer) {
        is TextLayer -> {
            val fixed = if (previewLayer.width < 4f || previewLayer.height < 4f) {
                val (mw, mh) = measureTextBounds(previewLayer, context)
                previewLayer.copy(width = mw, height = mh)
            } else previewLayer
            TextLayerRenderer.measureForegroundLocalBounds(context, fixed, sc)
        }
        is ShapeLayer -> ShapeAndVectorRenderer.measureForegroundLocalBounds(previewLayer, sc)
        is ArrowLayer -> {
            val hw = max(previewLayer.width, 16f) * 0.5f
            val arrowH = max(previewLayer.height, max(previewLayer.headSize, previewLayer.stemWidth))
            val pad = if (previewLayer.stroke.enabled) previewLayer.stroke.width * 0.8f + 6f else 6f
            val hh = arrowH * 0.5f + pad
            floatArrayOf(-hw - pad, -hh, (hw + pad) * 2f, hh * 2f)
        }
        is BezierLayer -> {
            val hw = max(previewLayer.width, 16f) * 0.5f
            val pad = if (previewLayer.stroke.enabled) previewLayer.stroke.width * 0.8f + 6f else 6f
            val hh = max(previewLayer.height, 16f) * 0.5f + pad
            floatArrayOf(-hw - pad, -hh, (hw + pad) * 2f, (hh) * 2f)
        }
        is ImageLayer -> {
            val hw = max(previewLayer.width, 16f) * 0.5f
            val hh = max(previewLayer.height, 16f) * 0.5f
            val pad = if (previewLayer.stroke.enabled) previewLayer.stroke.width * 0.8f + 4f else 2f
            floatArrayOf(-hw - pad, -hh - pad, (hw + pad) * 2f, (hh + pad) * 2f)
        }
        else -> {
            val lw = previewLayer.width.coerceAtLeast(16f)
            val lh = previewLayer.height.coerceAtLeast(16f)
            floatArrayOf(-lw * 0.5f, -lh * 0.5f, lw, lh)
        }
    }

    val worldAabb = LayerTransformMath.computeLocalRectWorldAabb(
        layerX = 0f,
        layerY = 0f,
        rotationDeg = previewLayer.rotation,
        localLeft = localBounds[0],
        localTop = localBounds[1],
        localW = localBounds[2].coerceAtLeast(16f),
        localH = localBounds[3].coerceAtLeast(16f)
    )
    val aabbCenterX = worldAabb[0] + worldAabb[2] * 0.5f
    val aabbCenterY = worldAabb[1] + worldAabb[3] * 0.5f
    val fitScale = min((s * 0.82f) / worldAabb[2].coerceAtLeast(16f), (s * 0.82f) / worldAabb[3].coerceAtLeast(16f))

    canvas.save()
    canvas.translate(s / 2f, s / 2f)
    canvas.scale(fitScale, fitScale)
    canvas.translate(-(previewLayer.x + aabbCenterX), -(previewLayer.y + aabbCenterY))
    renderLayer(context, canvas, previewLayer, useLayerCache = false, displayZoom = max(1f, fitScale))
    canvas.restore()
    return out
}

internal fun PixelLabRenderer.renderLayerHighResBitmapImpl(context: Context, layer: CanvasLayer, maxDim: Int = 1600): Bitmap? {
    if (layer is ImageLayer) {
        ImageLayerRenderer.renderImageLayerHighRes(context, layer)?.let { return it }
    }
    val lw = layer.width.coerceAtLeast(32f)
    val lh = layer.height.coerceAtLeast(32f)
    val padFrac = 1.12f
    val targetMax = maxDim.coerceIn(512, 4096).toFloat()
    val fitScale = targetMax / max(lw * padFrac, lh * padFrac)
    val outW = (lw * padFrac * fitScale).toInt().coerceIn(64, 4096)
    val outH = (lh * padFrac * fitScale).toInt().coerceIn(64, 4096)
    val out = runCatching {
        Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
    }.getOrElse {
        RenderPools.trimMemoryCritical()
        runCatching { Bitmap.createBitmap((outW / 2).coerceAtLeast(64), (outH / 2).coerceAtLeast(64), Bitmap.Config.ARGB_8888) }.getOrNull()
    } ?: return null
    val actualScale = fitScale * (out.width.toFloat() / outW.toFloat())
    val canvas = Canvas(out)
    canvas.save()
    canvas.translate(out.width / 2f, out.height / 2f)
    canvas.scale(actualScale, actualScale)
    canvas.translate(-layer.x, -layer.y)
    renderLayer(context, canvas, layer.copyBase(hidden = false), useLayerCache = false)
    canvas.restore()
    return out
}

internal fun PixelLabRenderer.renderBackgroundHighResBitmapImpl(context: Context, project: ProjectState, maxDim: Int = 2400): Bitmap? {
    val activeAb = project.activeArtboard()
    val bg = activeAb.background
    val pw = activeAb.width.coerceAtLeast(1)
    val ph = activeAb.height.coerceAtLeast(1)
    if (bg.type == BackgroundType.IMAGE && !bg.imageUri.isNullOrBlank()) {
        val srcBmp = RenderPools.loadHighResBitmap(context, bg.imageUri, maxDim = 8192)
        if (srcBmp != null) {
            try {
                val targetMax = max(max(srcBmp.width, srcBmp.height), max(pw, ph)).coerceIn(256, 8192)
                val scale = targetMax.toFloat() / max(pw, ph).toFloat()
                val reqW = (pw * scale).toInt().coerceAtLeast(64)
                val reqH = (ph * scale).toInt().coerceAtLeast(64)
                val out = createBitmapWithOomFallback(reqW, reqH)
                val outW = out.width
                val outH = out.height
                val effScale = outW.toFloat() / pw.toFloat()
                val canvas = Canvas(out)
                val sc = RenderPools.scratch()
                val w = outW.toFloat()
                val h = outH.toFloat()

                val scaledBg = bg.copy(cornerRadii = bg.cornerRadii.map { it * effScale })
                val saveCount = if (BackgroundRenderer.buildArtboardClipPath(scaledBg, w, h, sc.path, sc.auxRectF, sc.radii8)) {
                    val c = canvas.save()
                    canvas.clipPath(sc.path)
                    c
                } else -1

                val paint = sc.bitmapPaint
                paint.reset()
                paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG
                paint.colorFilter = RenderPools.buildColorMatrixFilter(
                    project.effects.brightness,
                    project.effects.contrast,
                    project.effects.saturation,
                    project.effects.hue
                )
                canvas.save()
                canvas.translate(w / 2f, h / 2f)
                if (bg.imageRotation != 0) canvas.rotate(bg.imageRotation.toFloat())
                canvas.scale(if (bg.flipH) -1f else 1f, if (bg.flipV) -1f else 1f)
                val isSwapped = bg.imageRotation % 180 != 0
                val targetW = if (isSwapped) h else w
                val targetH = if (isSwapped) w else h
                val imgScale = max(targetW / srcBmp.width, targetH / srcBmp.height)
                val drawW = srcBmp.width * imgScale
                val drawH = srcBmp.height * imgScale
                sc.rectF.set(-drawW / 2f, -drawH / 2f, drawW / 2f, drawH / 2f)
                canvas.drawBitmap(srcBmp, null, sc.rectF, paint)
                paint.colorFilter = null
                canvas.restore()
                if (saveCount >= 0) canvas.restoreToCount(saveCount)
                if (bg.blur.enabled && bg.blur.radius > 0) {
                    val blurred = BlurEngine.applyBlur(out, bg.blur, maxWorkDim = 4096)
                    if (blurred !== out && !out.isRecycled) out.recycle()
                    return blurred
                }
                return out
            } finally {
                if (!srcBmp.isRecycled) srcBmp.recycle()
            }
        }
    }
    val scale = min(1f, maxDim.toFloat() / max(pw, ph).toFloat())
    val bw = (pw * scale).toInt().coerceAtLeast(64)
    val bh = (ph * scale).toInt().coerceAtLeast(64)
    return exportArtboardToBitmap(context, project.copy(layers = emptyList()), activeAb, bw, bh, includeBackground = true)
}

internal fun PixelLabRenderer.renderProjectPreviewBitmapImpl(
        context: Context,
        project: ProjectState,
        maxDim: Int = 180,
        includeAllArtboards: Boolean = false
    ): Bitmap {
    val artboards = if (includeAllArtboards) project.effectiveArtboards() else emptyList()
    if (includeAllArtboards && artboards.size > 1) {
        return renderMultiArtboardPreviewBitmap(context, project, artboards, maxDim)
    }
    val ab = project.activeArtboard()
    val pw = ab.width.coerceAtLeast(1)
    val ph = ab.height.coerceAtLeast(1)
    val scale = min(maxDim.toFloat() / pw, maxDim.toFloat() / ph)
    val reqW = (pw * scale).toInt().coerceIn(32, maxDim)
    val reqH = (ph * scale).toInt().coerceIn(32, maxDim)
    val out = createBitmapWithOomFallback(reqW, reqH)
    val outW = out.width
    val outH = out.height
    val canvas = Canvas(out)
    val sc = RenderPools.scratch()

    if (ab.background.type == BackgroundType.TRANSPARENT ||
        ab.background.circular ||
        BackgroundRenderer.hasBgCornerRadius(ab.background, pw.toFloat(), ph.toFloat())
    ) {
        drawPreviewCheckerboard(canvas, 0f, 0f, outW.toFloat(), outH.toFloat(), 14f, sc)
    }

    val sx = outW.toFloat() / pw
    val sy = outH.toFloat() / ph
    canvas.save()
    canvas.scale(sx, sy)
    canvas.translate(-ab.x, -ab.y)
    renderSingleArtboardAndLayers(
        context = context,
        canvas = canvas,
        project = project,
        artboard = ab,
        skipTransparentBg = false,
        clipToArtboard = true,
        useLayerCache = false
    )
    canvas.restore()
    return out
}

internal fun PixelLabRenderer.drawPreviewCheckerboardImpl(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        tile: Float,
        sc: RenderScratch
    ) {
    val safeTile = tile.coerceAtLeast(4f)
    val pLight = sc.paint.apply { reset(); color = Color.WHITE }
    val pDark = sc.auxPaint.apply { reset(); color = Color.parseColor("#D9D9D9") }
    var row = 0
    var y = top
    while (y < bottom) {
        val ny = min(y + safeTile, bottom)
        var col = 0
        var x = left
        while (x < right) {
            val nx = min(x + safeTile, right)
            canvas.drawRect(x, y, nx, ny, if ((row + col) % 2 == 1) pDark else pLight)
            x = nx
            col++
        }
        y = ny
        row++
    }
}

internal fun PixelLabRenderer.renderMultiArtboardPreviewBitmapImpl(
        context: Context,
        project: ProjectState,
        artboards: List<com.tzerone.tzphotoedit.model.ArtboardState>,
        maxDim: Int
    ): Bitmap {
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (ab in artboards) {
        val w = ab.width.coerceAtLeast(1).toFloat()
        val h = ab.height.coerceAtLeast(1).toFloat()
        if (ab.x < minX) minX = ab.x
        if (ab.y < minY) minY = ab.y
        if (ab.x + w > maxX) maxX = ab.x + w
        if (ab.y + h > maxY) maxY = ab.y + h
    }
    val rawSpanW = (maxX - minX).coerceAtLeast(1f)
    val rawSpanH = (maxY - minY).coerceAtLeast(1f)
    val aspect = kotlin.math.max(rawSpanW / rawSpanH, rawSpanH / rawSpanW)

    // If artboards are spread extremely far apart, lay out up to 4 artboards in a compact readable grid
    if (!aspect.isFinite() || aspect > 3.6f) {
        val out = createBitmapWithOomFallback(maxDim, maxDim)
        val canvas = Canvas(out)
        canvas.drawColor(Color.parseColor("#E2E8F0"))
        val shown = artboards.take(4)
        val cols = if (shown.size <= 1) 1 else 2
        val rows = if (shown.size <= 2) 1 else 2
        val pad = (out.width * 0.05f).coerceAtLeast(4f)
        val cellW = (out.width - pad * (cols + 1)) / cols
        val cellH = (out.height - pad * (rows + 1)) / rows
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f
        }
        val sc = RenderPools.scratch()
        for (idx in shown.indices) {
            val ab = shown[idx]
            val col = idx % cols
            val row = idx / cols
            val cx = pad + col * (cellW + pad)
            val cy = pad + row * (cellH + pad)
            val pw = ab.width.coerceAtLeast(1).toFloat()
            val ph = ab.height.coerceAtLeast(1).toFloat()
            val s = min(cellW / pw, cellH / ph)
            val dw = pw * s
            val dh = ph * s
            val dx = cx + (cellW - dw) * 0.5f
            val dy = cy + (cellH - dh) * 0.5f
            if (ab.background.type == BackgroundType.TRANSPARENT ||
                ab.background.circular ||
                BackgroundRenderer.hasBgCornerRadius(ab.background, pw, ph)
            ) {
                drawPreviewCheckerboard(canvas, dx, dy, dx + dw, dy + dh, 8f, sc)
            }
            canvas.save()
            canvas.translate(dx, dy)
            canvas.scale(s, s)
            canvas.translate(-ab.x, -ab.y)
            renderSingleArtboardAndLayers(
                context = context,
                canvas = canvas,
                project = project,
                artboard = ab,
                skipTransparentBg = false,
                clipToArtboard = true,
                useLayerCache = false
            )
            canvas.restore()
            borderPaint.color = if (ab.id == project.activeArtboardId) {
                Color.parseColor("#2693B5")
            } else {
                Color.parseColor("#94A3B8")
            }
            canvas.drawRect(dx, dy, dx + dw, dy + dh, borderPaint)
        }
        return out
    }

    val padWorld = kotlin.math.max(rawSpanW, rawSpanH) * 0.06f
    val spanW = rawSpanW + padWorld * 2f
    val spanH = rawSpanH + padWorld * 2f
    val scale = min(maxDim.toFloat() / spanW, maxDim.toFloat() / spanH)
    val reqW = (spanW * scale).toInt().coerceIn(48, maxDim)
    val reqH = (spanH * scale).toInt().coerceIn(48, maxDim)
    val out = createBitmapWithOomFallback(reqW, reqH)
    val canvas = Canvas(out)
    canvas.drawColor(Color.parseColor("#E2E8F0"))

    val sx = out.width.toFloat() / spanW
    val sy = out.height.toFloat() / spanH
    val sc = RenderPools.scratch()
    for (ab in artboards) {
        val pw = ab.width.coerceAtLeast(1).toFloat()
        val ph = ab.height.coerceAtLeast(1).toFloat()
        if (ab.background.type == BackgroundType.TRANSPARENT ||
            ab.background.circular ||
            BackgroundRenderer.hasBgCornerRadius(ab.background, pw, ph)
        ) {
            val left = (ab.x - (minX - padWorld)) * sx
            val top = (ab.y - (minY - padWorld)) * sy
            val right = left + pw * sx
            val bottom = top + ph * sy
            drawPreviewCheckerboard(canvas, left, top, right, bottom, 8f, sc)
        }
    }

    canvas.save()
    canvas.scale(sx, sy)
    canvas.translate(-(minX - padWorld), -(minY - padWorld))
    renderProject(
        context = context,
        canvas = canvas,
        project = project,
        skipTransparentBg = false,
        clipToArtboard = false,
        useLayerCache = false
    )
    canvas.restore()

    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    for (ab in artboards) {
        val left = (ab.x - (minX - padWorld)) * sx
        val top = (ab.y - (minY - padWorld)) * sy
        val right = left + ab.width.coerceAtLeast(1) * sx
        val bottom = top + ab.height.coerceAtLeast(1) * sy
        borderPaint.color = if (ab.id == project.activeArtboardId) {
            Color.parseColor("#2693B5")
        } else {
            Color.parseColor("#94A3B8")
        }
        canvas.drawRect(left, top, right, bottom, borderPaint)
    }
    return out
}

