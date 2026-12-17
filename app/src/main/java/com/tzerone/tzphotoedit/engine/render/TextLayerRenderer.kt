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

/**
 * Modular TextLayer measurement & renderer using vector glyph outlines (Adobe Illustrator-style
 * Create Outlines via Paint.getTextPath) for razor-sharp rendering at any zoom level,
 * with emoji fallback preservation, adaptive 3D extrusion, vector Spread/Inner Shadow, and Emboss.
 */
internal object TextLayerRenderer {

    fun resolveTextLines(layer: TextLayer, paint: Paint, wrapWidth: Float? = null): List<String> = resolveTextLinesImpl(layer, paint, wrapWidth)
    internal fun computeCenteredTextMetrics(
        layer: TextLayer,
        basePaint: TextPaint,
        wrapWidthOverride: Float? = null,
        forceUnwrapped: Boolean = false,
        sc: RenderScratch
    ): CenteredTextMetrics = computeCenteredTextMetricsImpl(layer, basePaint, wrapWidthOverride, forceUnwrapped, sc)
    fun isTextWrapped(layer: TextLayer, context: Context? = null): Boolean = isTextWrappedImpl(layer, context)
    fun remeasurePreservingWrap(updated: TextLayer, prevLayer: TextLayer, context: Context? = null): TextLayer = remeasurePreservingWrapImpl(updated, prevLayer, context)
    fun measureTextBounds(layer: TextLayer, context: Context? = null): Pair<Float, Float> = measureTextBoundsImpl(layer, context)
    fun measureWrappedTextBounds(layer: TextLayer, targetBoxW: Float, context: Context? = null): Pair<Float, Float> = measureWrappedTextBoundsImpl(layer, targetBoxW, context)
    fun configureTextPaint(paint: TextPaint, context: Context?, layer: TextLayer, alphaOverride: Int) = configureTextPaintImpl(paint, context, layer, alphaOverride)
    internal fun applyTextFill(
        context: Context,
        paint: Paint,
        layer: TextLayer,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        alphaOverride: Int,
        sc: RenderScratch
    ) = applyTextFillImpl(context, paint, layer, left, top, w, h, alphaOverride, sc)
    internal fun computeTextLayout(layer: TextLayer, basePaint: TextPaint, sc: RenderScratch): TextLayoutInfo = computeTextLayoutImpl(layer, basePaint, sc)
    internal fun getOrBuildTextVectorGeometry(
        layer: TextLayer,
        info: TextLayoutInfo,
        basePaint: TextPaint,
        sc: RenderScratch
    ): TextVectorGeometry = getOrBuildTextVectorGeometryImpl(layer, info, basePaint, sc)
    internal fun drawLinesWithLayout(
        targetCanvas: Canvas,
        layer: TextLayer,
        info: TextLayoutInfo,
        geom: TextVectorGeometry?,
        p: Paint,
        sc: RenderScratch,
        dx: Float = 0f,
        dy: Float = 0f
    ) = drawLinesWithLayoutImpl(targetCanvas, layer, info, geom, p, sc, dx, dy)
    fun buildTextSilhouette(
        context: Context,
        layer: TextLayer,
        sc: RenderScratch,
        highRes: Boolean = false
    ): LayerSilhouette? {
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        val geom = if (layer.curve == 0) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
        val contentL = if (geom != null && !geom.bounds.isEmpty) min(info.effLeft, geom.bounds.left) else info.effLeft
        val contentT = if (geom != null && !geom.bounds.isEmpty) min(info.effTop, geom.bounds.top) else info.effTop
        val contentR = if (geom != null && !geom.bounds.isEmpty) max(info.effLeft + info.effW, geom.bounds.right) else (info.effLeft + info.effW)
        val contentB = if (geom != null && !geom.bounds.isEmpty) max(info.effTop + info.effH, geom.bounds.bottom) else (info.effTop + info.effH)
        val contentW = (contentR - contentL).coerceAtLeast(1f)
        val contentH = (contentB - contentT).coerceAtLeast(1f)

        val extraPad = max(14f, layer.fontSize * 0.28f)
        val boxLeft = contentL - extraPad
        val boxTop = contentT - extraPad
        val boxW = contentW + extraPad * 2f
        val boxH = contentH + extraPad * 2f
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val targetZoom = RenderPools.effectiveRenderZoom()
        val silMaxDim = when {
            exportDim > 0 -> exportDim.toFloat().coerceIn(1600f, 8192f)
            else -> 3200f
        }
        val silScale = min(targetZoom, silMaxDim / max(boxW, boxH).coerceAtLeast(1f))
        val silW = (boxW * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
        val silH = (boxH * silScale).roundToInt().coerceIn(8, silMaxDim.roundToInt())
        val silKey = buildString(96) {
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
        val bmp = RenderPools.contourMaskCache.get(silKey)?.takeIf { !it.isRecycled } ?: run {
            val argb = Bitmap.createBitmap(silW, silH, Bitmap.Config.ARGB_8888)
            val c = Canvas(argb)
            c.scale(silW.toFloat() / boxW, silH.toFloat() / boxH)
            c.translate(-boxLeft, -boxTop)
            val silPaint = sc.auxTextPaint
            configureTextPaint(silPaint, context, layer, 255)
            silPaint.color = Color.WHITE
            silPaint.shader = null
            drawLinesWithLayout(c, layer, info, geom, silPaint, sc)
            val extracted = argb.extractAlpha()
            if (!argb.isRecycled) argb.recycle()
            RenderPools.contourMaskCache.put(silKey, extracted)
            extracted
        }
        return LayerSilhouette(
            alphaBmp = bmp,
            key = silKey,
            left = boxLeft,
            top = boxTop,
            width = boxW,
            height = boxH,
            halfW = max(contentW * 0.5f, 16f),
            halfH = max(info.inkBottom, 12f),
            defaultSeedColor = layer.effectiveFillColor()
        )
    }

    fun drawTextVectorSlice(
        context: Context,
        canvas: Canvas,
        layer: TextLayer,
        color: Int,
        alphaFactor: Float,
        sc: RenderScratch,
        gradient: GradientFill? = null
    ) {
        val mainAlpha = (255 * alphaFactor).toInt().coerceIn(0, 255)
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, mainAlpha)
        val info = computeTextLayout(layer, basePaint, sc)
        val geom = if (layer.curve == 0) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
        val tdPaint = sc.auxTextPaint
        configureTextPaint(tdPaint, context, layer, mainAlpha)
        if (gradient != null) {
            tdPaint.shader = ShapePathBuilder.createShader(gradient, info.effLeft, info.effTop, info.effW, info.effH)
            tdPaint.alpha = mainAlpha
        } else {
            tdPaint.shader = null
            tdPaint.color = RenderPools.multiplyAlpha(color, alphaFactor)
        }
        drawLinesWithLayout(canvas, layer, info, geom, tdPaint, sc)
        tdPaint.shader = null
    }

    fun measureForegroundLocalBounds(
        context: Context,
        layer: TextLayer,
        sc: RenderScratch
    ): FloatArray {
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        val isCurved = layer.curve != 0
        val geom = if (!isCurved) getOrBuildTextVectorGeometry(layer, info, basePaint, sc) else null
        val gb = geom?.bounds
        var minL = if (gb != null && !gb.isEmpty) min(info.effLeft, gb.left) else info.effLeft
        var minT = if (gb != null && !gb.isEmpty) min(info.effTop, gb.top) else info.effTop
        var maxR = if (gb != null && !gb.isEmpty) max(info.effLeft + info.effW, gb.right) else (info.effLeft + info.effW)
        var maxB = if (gb != null && !gb.isEmpty) max(info.effTop + info.effH, gb.bottom) else (info.effTop + info.effH)
        if (layer.background.enabled && !isCurved) {
            val bg = layer.background
            val bgScale = bg.size.coerceIn(0, 500) / 100f
            val bgCenterL = min(-info.maxLineW * 0.5f + info.blockShiftX, info.inkLeft)
            val bgCenterR = max(info.maxLineW * 0.5f + info.blockShiftX, info.inkRight)
            minL = min(minL, bgCenterL - bg.padLeft * bgScale)
            minT = min(minT, info.inkTop - bg.padTop * bgScale)
            maxR = max(maxR, bgCenterR + bg.padRight * bgScale)
            maxB = max(maxB, info.inkBottom + bg.padBottom * bgScale)
        }
        val extraPad = (if (layer.stroke.enabled) layer.stroke.width * 1.45f + ceil(layer.stroke.blurRadius * 2.5f) else 0f) + max(1f, layer.fontSize * 0.16f)
        val left = minL - extraPad
        val top = minT - extraPad
        val w = (maxR - minL + extraPad * 2f).coerceAtLeast(0.5f)
        val h = (maxB - minT + extraPad * 2f).coerceAtLeast(0.5f)
        return floatArrayOf(left, top, w, h)
    }

    fun measureInkVerticalSpan(
        context: Context,
        layer: TextLayer,
        sc: RenderScratch
    ): Pair<Float, Float> {
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        return info.inkTop to info.inkBottom
    }

    fun renderTextLayer(
        context: Context,
        canvas: Canvas,
        layer: TextLayer,
        alphaFactor: Float,
        sc: RenderScratch
    ) = renderTextLayerImpl(context, canvas, layer, alphaFactor, sc)
    fun extractWorldVectorPath(context: Context, layer: TextLayer): Path {
        val sc = RenderPools.scratch()
        val basePaint = TextPaint().apply {
            configureTextPaint(this, context, layer, 255)
        }
        val info = computeTextLayout(layer, basePaint, sc)
        val localPath = Path().apply { fillType = Path.FillType.WINDING }
        val curvePath = info.curvePath
        if (curvePath != null) {
            val flat = info.flatText.ifEmpty { " " }
            val pm = android.graphics.PathMeasure(curvePath, false)
            val arcLen = pm.length
            val textW = basePaint.measureText(flat).coerceAtLeast(1f)
            var dist = (arcLen - textW) * 0.5f + info.padCenterShiftX
            val pos = FloatArray(2)
            val tan = FloatArray(2)
            val glyphPath = Path()
            val glyphMat = android.graphics.Matrix()
            var idx = 0
            while (idx < flat.length) {
                val cpCount = Character.charCount(flat.codePointAt(idx))
                val ch = flat.substring(idx, idx + cpCount)
                val chW = basePaint.measureText(ch)
                val midDist = (dist + chW * 0.5f).coerceIn(0f, arcLen)
                if (pm.getPosTan(midDist, pos, tan)) {
                    glyphPath.reset()
                    basePaint.getTextPath(ch, 0, ch.length, -chW * 0.5f, 0f, glyphPath)
                    if (!glyphPath.isEmpty) {
                        val angleDeg = (kotlin.math.atan2(tan[1].toDouble(), tan[0].toDouble()) * 180.0 / PI).toFloat()
                        glyphMat.reset()
                        glyphMat.postRotate(angleDeg)
                        glyphMat.postTranslate(pos[0], pos[1])
                        glyphPath.transform(glyphMat)
                        localPath.addPath(glyphPath)
                    }
                }
                dist += chW
                idx += cpCount
            }
        } else {
            val geom = getOrBuildTextVectorGeometry(layer, info, basePaint, sc)
            if (!geom.vectorPath.isEmpty) {
                localPath.set(geom.vectorPath)
            }
        }
        val worldMat = android.graphics.Matrix()
        if (layer.rotation != 0f) worldMat.postRotate(layer.rotation)
        worldMat.postTranslate(layer.x, layer.y)
        localPath.transform(worldMat)
        return localPath
    }

    fun hasFallbackRuns(context: Context, layer: TextLayer, sc: RenderScratch): Boolean {
        if (layer.curve != 0) return false
        val basePaint = sc.textPaint
        configureTextPaint(basePaint, context, layer, 255)
        val info = computeTextLayout(layer, basePaint, sc)
        val geom = getOrBuildTextVectorGeometry(layer, info, basePaint, sc)
        return geom.fallbackRuns.isNotEmpty()
    }
}
