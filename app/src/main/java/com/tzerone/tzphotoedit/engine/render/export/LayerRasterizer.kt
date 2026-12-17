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

internal fun PixelLabRenderer.rasterizeLayerToImageLayerImpl(context: Context, layer: CanvasLayer): ImageLayer? {
    if (layer is ImageLayer) return layer
    val neutral = layer.copyBase(
        x = 0f,
        y = 0f,
        hidden = false,
        rotation = 0f,
        rotX = 0f,
        rotY = 0f,
        opacity = 100
    )
    val b = computeCachedLayerBounds(neutral)
    val worldLeft = b[0]
    val worldTop = b[1]
    val worldW = b[2].coerceAtLeast(16f)
    val worldH = b[3].coerceAtLeast(16f)
    val targets = floatArrayOf(4096f, 2800f, 2200f, 1600f, 1200f)
    var rawW = 0
    var rawH = 0
    var rawBmp: Bitmap? = null
    var fitScale = 1f
    for (targetMax in targets) {
        val s = (targetMax / max(worldW, worldH)).coerceIn(0.25f, 4.0f)
        val cw = (worldW * s).roundToInt().coerceIn(32, targetMax.toInt())
        val ch = (worldH * s).roundToInt().coerceIn(32, targetMax.toInt())
        val cand = runCatching { Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (cand != null) {
            rawBmp = cand
            rawW = cw
            rawH = ch
            fitScale = s
            break
        }
        trimMemoryCritical()
    }
    val validRawBmp = rawBmp ?: return null

    var outBmp: Bitmap? = null
    val prevExportMax = RenderPools.exportRenderMaxDim.get()
    val prevExportZoom = RenderPools.exportZoomScale.get()
    try {
        RenderPools.exportRenderMaxDim.set(max(rawW, rawH))
        RenderPools.exportZoomScale.set(fitScale.coerceIn(1f, 6f))
        val canvas = Canvas(validRawBmp)
        canvas.save()
        canvas.scale(rawW.toFloat() / worldW, rawH.toFloat() / worldH)
        canvas.translate(-worldLeft, -worldTop)
        renderLayer(context, canvas, neutral, useLayerCache = false)
        canvas.restore()

        var minX = rawW
        var minY = rawH
        var maxX = -1
        var maxY = -1
        val pixels = try {
            IntArray(rawW * rawH).also { validRawBmp.getPixels(it, 0, rawW, 0, 0, rawW, rawH) }
        } catch (_: OutOfMemoryError) {
            null
        }
        if (pixels != null) {
            for (py in 0 until rawH) {
                val rowOff = py * rawW
                for (px in 0 until rawW) {
                    val a = (pixels[rowOff + px] ushr 24) and 0xFF
                    if (a > 2) {
                        if (px < minX) minX = px
                        if (px > maxX) maxX = px
                        if (py < minY) minY = py
                        if (py > maxY) maxY = py
                    }
                }
            }
        }

        val hasOpaque = pixels != null && maxX >= minX && maxY >= minY
        outBmp = if (hasOpaque) {
            val cropW = (maxX - minX + 1).coerceAtLeast(1)
            val cropH = (maxY - minY + 1).coerceAtLeast(1)
            runCatching { Bitmap.createBitmap(validRawBmp, minX, minY, cropW, cropH) }.getOrNull() ?: validRawBmp
        } else {
            validRawBmp
        }

        val savedPath = runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val outFile = File(dir, "rast_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
            FileOutputStream(outFile).use { out ->
                outBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            outFile.absolutePath
        }.getOrNull() ?: return null

        val trimmed = if (hasOpaque) {
            LayerTransformMath.computeTrimmedWorldBounds(
                layerX = layer.x,
                layerY = layer.y,
                rotationDeg = layer.rotation,
                worldLeft = worldLeft,
                worldTop = worldTop,
                worldW = worldW,
                worldH = worldH,
                bmpW = rawW,
                bmpH = rawH,
                trimMinX = minX,
                trimMinY = minY,
                trimMaxX = maxX,
                trimMaxY = maxY
            )
        } else {
            floatArrayOf(layer.x, layer.y, layer.width.coerceAtLeast(16f), layer.height.coerceAtLeast(16f))
        }

        return ImageLayer(
            id = layer.id,
            name = layer.name,
            x = trimmed[0],
            y = trimmed[1],
            width = trimmed[2],
            height = trimmed[3],
            rotation = layer.rotation,
            rotX = layer.rotX,
            rotY = layer.rotY,
            opacity = layer.opacity,
            locked = layer.locked,
            hidden = layer.hidden,
            groupId = layer.groupId,
            uriString = savedPath
        )
    } finally {
        RenderPools.exportRenderMaxDim.set(prevExportMax)
        RenderPools.exportZoomScale.set(prevExportZoom)
        if (outBmp != null && outBmp !== validRawBmp && !outBmp.isRecycled) outBmp.recycle()
        if (!validRawBmp.isRecycled) validRawBmp.recycle()
    }
}

/**
 * Merges multiple layers into a single transparent-cropped [ImageLayer] whose bounding box
 * fits tightly around the combined visible pixels rather than expanding to full artboard bounds.
 */
internal fun PixelLabRenderer.mergeLayersToTightImageImpl(
        context: Context,
        layers: List<CanvasLayer>,
        id: String = "merged_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name: String = "Merged Layer"
): ImageLayer? {
    if (layers.isEmpty()) return null
    val aabbs = ArrayList<FloatArray>(layers.size)
    val rawBoxAabbs = ArrayList<FloatArray>(layers.size)
    for (layer in layers) {
        val baseB = computeCachedLayerBounds(layer)
        var locL = baseB[0]
        var locT = baseB[1]
        var locR = baseB[0] + baseB[2]
        var locB = baseB[1] + baseB[3]

        val perspPts = when (layer) {
            is TextLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
            is ShapeLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
            is ImageLayer -> if (layer.perspectiveEnabled && layer.perspectivePoints.size == 4) layer.perspectivePoints else null
            else -> null
        }
        if (perspPts != null) {
            for (pt in perspPts) {
                val px = (pt.x - 0.5f) * layer.width
                val py = (pt.y - 0.5f) * layer.height
                locL = min(locL, px - 24f)
                locT = min(locT, py - 24f)
                locR = max(locR, px + 24f)
                locB = max(locB, py + 24f)
            }
        }

        if (layer.rotX != 0f || layer.rotY != 0f) {
            val td = when (layer) {
                is TextLayer -> layer.threeD
                is ShapeLayer -> layer.threeD
                is ImageLayer -> layer.threeD
                else -> null
            }
            val depthZ = if (td != null && td.enabled && td.depth > 0) td.depth * 4.2f else 0f
            val focal = ThreeDProjectionMath.recommendedFocalDistance(layer.width, layer.height, td?.depth ?: 0)
            val isPersp = td?.viewMode != ThreeDViewMode.OBLIQUE
            var pMinX = Float.POSITIVE_INFINITY
            var pMinY = Float.POSITIVE_INFINITY
            var pMaxX = Float.NEGATIVE_INFINITY
            var pMaxY = Float.NEGATIVE_INFINITY
            val zVals = if (depthZ > 0f) floatArrayOf(0f, depthZ) else floatArrayOf(0f)
            val xs = floatArrayOf(locL, locR)
            val ys = floatArrayOf(locT, locB)
            for (z in zVals) {
                val matVals = ThreeDProjectionMath.computePerspectiveSliceMatrix(
                    rotXDeg = layer.rotX,
                    rotYDeg = layer.rotY,
                    rotZDeg = 0f,
                    offsetX = 0f,
                    offsetY = 0f,
                    offsetZ = z,
                    focalDistance = focal,
                    isPerspective = isPersp
                )
                val m = android.graphics.Matrix().apply { setValues(matVals) }
                val pts = floatArrayOf(
                    xs[0], ys[0],
                    xs[1], ys[0],
                    xs[1], ys[1],
                    xs[0], ys[1]
                )
                m.mapPoints(pts)
                for (i in 0..3) {
                    val px = pts[i * 2]
                    val py = pts[i * 2 + 1]
                    if (px < pMinX) pMinX = px
                    if (px > pMaxX) pMaxX = px
                    if (py < pMinY) pMinY = py
                    if (py > pMaxY) pMaxY = py
                }
            }
            if (pMinX.isFinite() && pMaxX > pMinX && pMinY.isFinite() && pMaxY > pMinY) {
                locL = min(locL, pMinX - 16f)
                locT = min(locT, pMinY - 16f)
                locR = max(locR, pMaxX + 16f)
                locB = max(locB, pMaxY + 16f)
            }
        }

        aabbs.add(
            LayerTransformMath.computeLocalRectWorldAabb(
                layerX = layer.x,
                layerY = layer.y,
                rotationDeg = layer.rotation,
                localLeft = locL,
                localTop = locT,
                localW = (locR - locL).coerceAtLeast(16f),
                localH = (locB - locT).coerceAtLeast(16f)
            )
        )
        rawBoxAabbs.add(
            LayerTransformMath.computeLocalRectWorldAabb(
                layerX = layer.x,
                layerY = layer.y,
                rotationDeg = layer.rotation,
                localLeft = -layer.width.coerceAtLeast(16f) * 0.5f,
                localTop = -layer.height.coerceAtLeast(16f) * 0.5f,
                localW = layer.width.coerceAtLeast(16f),
                localH = layer.height.coerceAtLeast(16f)
            )
        )
    }

    val union = LayerTransformMath.unionWorldAabbs(aabbs)
    val rawUnion = LayerTransformMath.unionWorldAabbs(rawBoxAabbs)
    val unionLeft = union[0]
    val unionTop = union[1]
    val unionW = union[2].coerceAtLeast(16f)
    val unionH = union[3].coerceAtLeast(16f)

    val targets = floatArrayOf(4096f, 2800f, 2200f, 1600f, 1200f)
    var rawW = 0
    var rawH = 0
    var rawBmp: Bitmap? = null
    var fitScale = 1f
    for (targetMax in targets) {
        val s = (targetMax / max(unionW, unionH)).coerceIn(0.25f, 4.0f)
        val cw = (unionW * s).roundToInt().coerceIn(16, targetMax.toInt())
        val ch = (unionH * s).roundToInt().coerceIn(16, targetMax.toInt())
        val cand = runCatching { Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (cand != null) {
            rawBmp = cand
            rawW = cw
            rawH = ch
            fitScale = s
            break
        }
        trimMemoryCritical()
    }
    val validRawBmp = rawBmp ?: return null

    var outBmp: Bitmap? = null
    val prevExportMax = RenderPools.exportRenderMaxDim.get()
    val prevExportZoom = RenderPools.exportZoomScale.get()
    try {
        RenderPools.exportRenderMaxDim.set(max(rawW, rawH).coerceIn(1024, 8192))
        RenderPools.exportZoomScale.set(fitScale.coerceIn(1f, 6f))
        val canvas = Canvas(validRawBmp)
        canvas.save()
        canvas.scale(rawW.toFloat() / unionW, rawH.toFloat() / unionH)
        canvas.translate(-unionLeft, -unionTop)
        val anyVisible = layers.any { !it.hidden }
        for (layer in layers) {
            if (anyVisible && layer.hidden) continue
            renderLayer(context, canvas, layer.copyBase(hidden = false), useLayerCache = false)
        }
        canvas.restore()

        var minX = rawW
        var minY = rawH
        var maxX = -1
        var maxY = -1
        val pixels = try {
            IntArray(rawW * rawH).also { validRawBmp.getPixels(it, 0, rawW, 0, 0, rawW, rawH) }
        } catch (_: OutOfMemoryError) {
            null
        }
        if (pixels != null) {
            for (py in 0 until rawH) {
                val rowOff = py * rawW
                for (px in 0 until rawW) {
                    val a = (pixels[rowOff + px] ushr 24) and 0xFF
                    if (a > 1) {
                        if (px < minX) minX = px
                        if (px > maxX) maxX = px
                        if (py < minY) minY = py
                        if (py > maxY) maxY = py
                    }
                }
            }
        }

        val hasOpaque = pixels != null && maxX >= minX && maxY >= minY
        outBmp = if (hasOpaque) {
            val cropW = (maxX - minX + 1).coerceAtLeast(1)
            val cropH = (maxY - minY + 1).coerceAtLeast(1)
            runCatching { Bitmap.createBitmap(validRawBmp, minX, minY, cropW, cropH) }.getOrNull() ?: validRawBmp
        } else {
            validRawBmp
        }

        val savedPath = runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val outFile = File(dir, "merged_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
            FileOutputStream(outFile).use { out ->
                outBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            outFile.absolutePath
        }.getOrNull() ?: return null

        val trimmed = if (hasOpaque) {
            LayerTransformMath.computeTrimmedWorldBounds(
                layerX = 0f,
                layerY = 0f,
                rotationDeg = 0f,
                worldLeft = unionLeft,
                worldTop = unionTop,
                worldW = unionW,
                worldH = unionH,
                bmpW = rawW,
                bmpH = rawH,
                trimMinX = minX,
                trimMinY = minY,
                trimMaxX = maxX,
                trimMaxY = maxY
            )
        } else {
            floatArrayOf(
                rawUnion[0] + rawUnion[2] * 0.5f,
                rawUnion[1] + rawUnion[3] * 0.5f,
                rawUnion[2].coerceAtLeast(16f),
                rawUnion[3].coerceAtLeast(16f)
            )
        }

        return ImageLayer(
            id = id,
            name = name,
            x = trimmed[0],
            y = trimmed[1],
            width = trimmed[2],
            height = trimmed[3],
            uriString = savedPath
        )
    } finally {
        RenderPools.exportRenderMaxDim.set(prevExportMax)
        RenderPools.exportZoomScale.set(prevExportZoom)
        if (outBmp != null && outBmp !== validRawBmp && !outBmp.isRecycled) outBmp.recycle()
        if (!validRawBmp.isRecycled) validRawBmp.recycle()
    }
}
