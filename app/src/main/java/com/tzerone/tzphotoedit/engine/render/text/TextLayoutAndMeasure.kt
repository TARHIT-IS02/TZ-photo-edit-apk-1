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

internal fun TextLayerRenderer.resolveTextLinesImpl(layer: TextLayer, paint: Paint, wrapWidth: Float? = null): List<String> {
    val paragraphs = layer.text.split("\n").ifEmpty { listOf(" ") }
    val maxW = wrapWidth?.takeIf { it > 0.5f && layer.curve == 0 } ?: return paragraphs
    val out = mutableListOf<String>()
    for (para in paragraphs) {
        if (para.isEmpty()) {
            out.add(" ")
            continue
        }
        if (paint.measureText(para) <= maxW) {
            out.add(para)
            continue
        }
        val words = para.split(" ")
        var line = StringBuilder()
        for (word in words) {
            val candidate = if (line.isEmpty()) word else "$line $word"
            if (paint.measureText(candidate) <= maxW) {
                line = StringBuilder(candidate)
            } else {
                if (line.isNotEmpty()) {
                    out.add(line.toString())
                    line = StringBuilder()
                }
                if (paint.measureText(word) <= maxW) {
                    line.append(word)
                } else {
                    var chunk = StringBuilder()
                    for (ch in word) {
                        val next = chunk.toString() + ch
                        if (chunk.isNotEmpty() && paint.measureText(next) > maxW) {
                            out.add(chunk.toString())
                            chunk = StringBuilder(ch.toString())
                        } else {
                            chunk.append(ch)
                        }
                    }
                    line = chunk
                }
            }
        }
        if (line.isNotEmpty()) out.add(line.toString())
    }
    return out.ifEmpty { listOf(" ") }
}

internal data class CenteredTextMetrics(
    val lines: List<String>,
    val lineHeight: Float,
    val maxLineW: Float,
    val rawMaxW: Float,
    val inkLeft: Float,
    val inkTop: Float,
    val inkRight: Float,
    val inkBottom: Float,
    val startY: Float,
    val blockShiftX: Float,
    val padCenterShiftX: Float
)

internal fun TextLayerRenderer.computeCenteredTextMetricsImpl(
        layer: TextLayer,
        basePaint: TextPaint,
        wrapWidthOverride: Float? = null,
        forceUnwrapped: Boolean = false,
        sc: RenderScratch
    ): CenteredTextMetrics {
    val padAndMargin = layer.paddingLeft + layer.paddingRight
    val rawParagraphs = layer.text.split("\n").ifEmpty { listOf(" ") }
    var rawMaxW = 0f
    for (para in rawParagraphs) {
        rawMaxW = max(rawMaxW, basePaint.measureText(para.ifEmpty { " " }))
    }
    val lines = if (forceUnwrapped || layer.curve != 0) {
        rawParagraphs
    } else {
        val availTextW = (wrapWidthOverride ?: (layer.width - padAndMargin)).coerceAtLeast(basePaint.measureText("W"))
        if (availTextW < rawMaxW - 2f) {
            resolveTextLines(layer, basePaint, availTextW)
        } else {
            rawParagraphs
        }
    }

    val fm = basePaint.fontMetrics
    val lineHeight = (fm.descent - fm.ascent) * layer.lineSpacing
    var maxLineW = 0f
    for (l in lines) {
        maxLineW = max(maxLineW, basePaint.measureText(l.ifEmpty { " " }))
    }

    val probePaint = TextPaint(basePaint).apply {
        textAlign = Paint.Align.LEFT
        style = Paint.Style.FILL
        shader = null
        maskFilter = null
        isUnderlineText = false
        isStrikeThruText = false
        hinting = Paint.HINTING_OFF
        flags = Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG
    }
    val strokeThickness = max(1f, probePaint.textSize * 0.068f)
    val runPath = sc.tempVectorRunPath

    var rawInkL = Float.POSITIVE_INFINITY
    var rawInkT = Float.POSITIVE_INFINITY
    var rawInkR = Float.NEGATIVE_INFINITY
    var rawInkB = Float.NEGATIVE_INFINITY
    var hasAnyInk = false

    fun expandInk(l: Float, t: Float, r: Float, b: Float) {
        if (r < l || b < t) return
        if (!hasAnyInk) {
            rawInkL = l
            rawInkT = t
            rawInkR = r
            rawInkB = b
            hasAnyInk = true
        } else {
            rawInkL = min(rawInkL, l)
            rawInkT = min(rawInkT, t)
            rawInkR = max(rawInkR, r)
            rawInkB = max(rawInkB, b)
        }
    }

    for (idx in lines.indices) {
        val line = lines[idx]
        if (line.isBlank()) continue
        val lineW = probePaint.measureText(line)
        val relLineLeftX = when (layer.align) {
            0 -> -maxLineW * 0.5f
            2 -> maxLineW * 0.5f - lineW
            else -> -lineW * 0.5f
        }
        val relBaselineY = idx * lineHeight

        val segments = TextVectorRunSplitter.splitLineSegments(line)
        var curX = relLineLeftX
        for (seg in segments) {
            val segText = seg.text
            val segW = probePaint.measureText(segText)
            if (segText.isNotBlank()) {
                if (seg.isPotentialEmoji && TextVectorRunSplitter.containsForcedColorEmoji(segText)) {
                    probePaint.getTextBounds(segText, 0, segText.length, sc.rect)
                    if (!sc.rect.isEmpty) {
                        expandInk(
                            curX + sc.rect.left,
                            relBaselineY + sc.rect.top,
                            curX + sc.rect.right,
                            relBaselineY + sc.rect.bottom
                        )
                    } else {
                        expandInk(
                            curX,
                            relBaselineY + fm.ascent,
                            curX + segW,
                            relBaselineY + fm.descent
                        )
                    }
                } else {
                    runPath.reset()
                    probePaint.getTextPath(segText, 0, segText.length, curX, relBaselineY, runPath)
                    if (!runPath.isEmpty) {
                        runPath.computeBounds(sc.auxRectF, true)
                        if (!sc.auxRectF.isEmpty) {
                            expandInk(sc.auxRectF.left, sc.auxRectF.top, sc.auxRectF.right, sc.auxRectF.bottom)
                        }
                    } else {
                        probePaint.getTextBounds(segText, 0, segText.length, sc.rect)
                        if (!sc.rect.isEmpty) {
                            expandInk(
                                curX + sc.rect.left,
                                relBaselineY + sc.rect.top,
                                curX + sc.rect.right,
                                relBaselineY + sc.rect.bottom
                            )
                        } else {
                            expandInk(
                                curX,
                                relBaselineY + fm.ascent,
                                curX + segW,
                                relBaselineY + fm.descent
                            )
                        }
                    }
                }
            }
            curX += segW
        }

        if (layer.underline && lineW > 0.5f) {
            val ulTop = relBaselineY + max(strokeThickness * 0.8f, fm.descent * 0.25f)
            expandInk(relLineLeftX, ulTop, relLineLeftX + lineW, ulTop + strokeThickness)
        }
        if (layer.strikethrough && lineW > 0.5f) {
            val stMid = relBaselineY + (fm.ascent + fm.descent) * 0.34f
            expandInk(
                relLineLeftX,
                stMid - strokeThickness * 0.5f,
                relLineLeftX + lineW,
                stMid + strokeThickness * 0.5f
            )
        }
    }

    if (!hasAnyInk) {
        rawInkL = -maxLineW * 0.5f
        rawInkR = maxLineW * 0.5f
        rawInkT = fm.ascent
        rawInkB = (lines.size - 1) * lineHeight + fm.descent
    }

    val padCenterShiftX = (layer.paddingLeft - layer.paddingRight) * 0.5f
    val blockShiftX = padCenterShiftX - 0.5f * (rawInkL + rawInkR)
    val startY = -0.5f * (rawInkT + rawInkB)
    return CenteredTextMetrics(
        lines = lines,
        lineHeight = lineHeight,
        maxLineW = maxLineW,
        rawMaxW = rawMaxW,
        inkLeft = rawInkL + blockShiftX,
        inkTop = rawInkT + startY,
        inkRight = rawInkR + blockShiftX,
        inkBottom = rawInkB + startY,
        startY = startY,
        blockShiftX = blockShiftX,
        padCenterShiftX = padCenterShiftX
    )
}

internal fun TextLayerRenderer.isTextWrappedImpl(layer: TextLayer, context: Context? = null): Boolean {
    if (layer.curve != 0) return false
    val sc = RenderPools.scratch()
    val paint = sc.auxTextPaint
    configureTextPaint(paint, context, layer, alphaOverride = 255)
    val padAndMargin = layer.paddingLeft + layer.paddingRight
    val availTextW = (layer.width - padAndMargin).coerceAtLeast(paint.measureText("W"))
    val paragraphs = layer.text.split("\n").ifEmpty { listOf(" ") }
    var rawMaxW = 0f
    for (para in paragraphs) {
        rawMaxW = max(rawMaxW, paint.measureText(para.ifEmpty { " " }))
    }
    return availTextW < rawMaxW - 2f
}

internal fun TextLayerRenderer.remeasurePreservingWrapImpl(updated: TextLayer, prevLayer: TextLayer, context: Context? = null): TextLayer {
    val (nw, nh) = if (updated.curve == 0 && isTextWrapped(prevLayer, context)) {
        measureWrappedTextBounds(updated, prevLayer.width, context)
    } else {
        measureTextBounds(updated, context)
    }
    return updated.copy(width = nw, height = nh)
}

internal fun TextLayerRenderer.measureTextBoundsImpl(layer: TextLayer, context: Context? = null): Pair<Float, Float> {
    val sc = RenderPools.scratch()
    val paint = sc.auxTextPaint
    configureTextPaint(paint, context, layer, alphaOverride = 255)
    val strokePad = if (layer.stroke.enabled) {
        layer.stroke.width * 0.55f + layer.stroke.blurRadius * 0.75f
    } else {
        0f
    }
    val symPadX = max(2f, layer.fontSize * 0.03f) + strokePad
    val symPadY = max(2f, layer.fontSize * 0.04f) + strokePad
    val padAndMargin = layer.paddingLeft + layer.paddingRight
    if (layer.curve != 0) {
        val info = computeTextLayout(layer, paint, sc)
        val curveSpanX = max(info.effW, max(abs(info.inkLeft), abs(info.inkRight)) * 2f)
        val curveSpanY = max(info.effH, max(abs(info.inkTop), abs(info.inkBottom)) * 2f)
        val totalW = (curveSpanX + padAndMargin + symPadX * 2f).coerceAtLeast(0.5f)
        val totalH = (curveSpanY + symPadY * 2f).coerceAtLeast(0.5f)
        return Pair(totalW, totalH)
    }
    val metrics = computeCenteredTextMetrics(
        layer = layer,
        basePaint = paint,
        wrapWidthOverride = null,
        forceUnwrapped = true,
        sc = sc
    )
    val inkSpanX = max(metrics.inkRight - metrics.inkLeft, max(abs(metrics.inkLeft), abs(metrics.inkRight)) * 2f)
    val contentW = max(metrics.maxLineW, inkSpanX)
    val inkH = max(metrics.inkBottom - metrics.inkTop, max(abs(metrics.inkTop), abs(metrics.inkBottom)) * 2f).coerceAtLeast(0f)
    var totalW = (contentW + padAndMargin + symPadX * 2f).coerceAtLeast(0.5f)
    var totalH = (inkH + symPadY * 2f).coerceAtLeast(0.5f)
    if (layer.background.enabled) {
        val bg = layer.background
        val bgScale = bg.size.coerceIn(0, 500) / 100f
        val bgCenterL = min(-metrics.maxLineW * 0.5f + metrics.blockShiftX, metrics.inkLeft)
        val bgCenterR = max(metrics.maxLineW * 0.5f + metrics.blockShiftX, metrics.inkRight)
        val bgL = bgCenterL - bg.padLeft * bgScale
        val bgR = bgCenterR + bg.padRight * bgScale
        val bgT = metrics.inkTop - bg.padTop * bgScale
        val bgB = metrics.inkBottom + bg.padBottom * bgScale
        val bgBoundW = max(bgR - bgL, max(abs(bgL), abs(bgR)) * 2f)
        val bgBoundH = max(bgB - bgT, max(abs(bgT), abs(bgB)) * 2f)
        val bgMargin = max(2f, strokePad)
        totalW = max(totalW, bgBoundW + bgMargin * 2f)
        totalH = max(totalH, bgBoundH + bgMargin * 2f)
    }
    return Pair(totalW, totalH)
}

internal fun TextLayerRenderer.measureWrappedTextBoundsImpl(layer: TextLayer, targetBoxW: Float, context: Context? = null): Pair<Float, Float> {
    val sc = RenderPools.scratch()
    val paint = sc.auxTextPaint
    configureTextPaint(paint, context, layer, alphaOverride = 255)
    if (layer.curve != 0) {
        return measureTextBounds(layer, context)
    }
    val strokePad = if (layer.stroke.enabled) {
        layer.stroke.width * 0.55f + layer.stroke.blurRadius * 0.75f
    } else {
        0f
    }
    val padAndMargin = layer.paddingLeft + layer.paddingRight
    val minCharW = min(paint.measureText("W"), (targetBoxW - padAndMargin).coerceAtLeast(0.5f))
    val availTextW = (targetBoxW - padAndMargin).coerceAtLeast(minCharW)
    val metrics = computeCenteredTextMetrics(
        layer = layer,
        basePaint = paint,
        wrapWidthOverride = availTextW,
        forceUnwrapped = false,
        sc = sc
    )
    val symPadX = max(2f, layer.fontSize * 0.03f) + strokePad
    val symPadY = max(2f, layer.fontSize * 0.04f) + strokePad
    val inkSpanX = max(metrics.inkRight - metrics.inkLeft, max(abs(metrics.inkLeft), abs(metrics.inkRight)) * 2f)
    val contentW = max(metrics.maxLineW, inkSpanX)
    val inkH = max(metrics.inkBottom - metrics.inkTop, max(abs(metrics.inkTop), abs(metrics.inkBottom)) * 2f).coerceAtLeast(0f)
    var finalW = if (metrics.rawMaxW <= availTextW + 2f) {
        max(targetBoxW, contentW + padAndMargin + symPadX * 2f)
    } else {
        max(targetBoxW, contentW + padAndMargin + symPadX)
    }.coerceAtLeast(0.5f)
    var finalH = (inkH + symPadY * 2f).coerceAtLeast(0.5f)
    if (layer.background.enabled) {
        val bg = layer.background
        val bgScale = bg.size.coerceIn(0, 500) / 100f
        val bgCenterL = min(-metrics.maxLineW * 0.5f + metrics.blockShiftX, metrics.inkLeft)
        val bgCenterR = max(metrics.maxLineW * 0.5f + metrics.blockShiftX, metrics.inkRight)
        val bgL = bgCenterL - bg.padLeft * bgScale
        val bgR = bgCenterR + bg.padRight * bgScale
        val bgT = metrics.inkTop - bg.padTop * bgScale
        val bgB = metrics.inkBottom + bg.padBottom * bgScale
        val bgBoundW = max(bgR - bgL, max(abs(bgL), abs(bgR)) * 2f)
        val bgBoundH = max(bgB - bgT, max(abs(bgT), abs(bgB)) * 2f)
        val bgMargin = max(2f, strokePad)
        finalW = max(finalW, bgBoundW + bgMargin * 2f)
        finalH = max(finalH, bgBoundH + bgMargin * 2f)
    }
    return Pair(finalW, finalH)
}

internal fun TextLayerRenderer.configureTextPaintImpl(paint: TextPaint, context: Context?, layer: TextLayer, alphaOverride: Int) {
    val styleBits = when {
        layer.bold && layer.italic -> Typeface.BOLD_ITALIC
        layer.bold -> Typeface.BOLD
        layer.italic -> Typeface.ITALIC
        else -> Typeface.NORMAL
    }
    paint.reset()
    paint.flags = Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG
    paint.hinting = Paint.HINTING_OFF
    paint.typeface = AssetRepository.resolveTypeface(context, layer.fontName, styleBits)
    paint.textSize = layer.fontSize
    paint.isUnderlineText = layer.underline
    paint.isStrikeThruText = layer.strikethrough
    paint.letterSpacing = layer.letterSpacing
    paint.color = layer.effectiveFillColor()
    paint.alpha = alphaOverride
}

internal fun TextLayerRenderer.applyTextFillImpl(
        context: Context,
        paint: Paint,
        layer: TextLayer,
        left: Float,
        top: Float,
        w: Float,
        h: Float,
        alphaOverride: Int,
        sc: RenderScratch
    ) {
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
    if (texBmp != null) {
        paint.shader = RenderPools.shaderForTexture(sc, texBmp)
        paint.alpha = alphaOverride
    } else if (layer.effectiveFillType() == FillType.GRADIENT) {
        paint.shader = ShapePathBuilder.createShader(layer.gradient, left, top, w, h)
        paint.alpha = alphaOverride
    } else {
        paint.shader = null
        paint.color = layer.effectiveFillColor()
        paint.alpha = alphaOverride
    }
}

internal data class TextLayoutInfo(
    val lines: List<String>,
    val flatText: String,
    val curvePath: Path?,
    val effLeft: Float,
    val effTop: Float,
    val effW: Float,
    val effH: Float,
    val maxLineW: Float,
    val lineHeight: Float,
    val totalTextH: Float,
    val startY: Float,
    val blockShiftX: Float,
    val padCenterShiftX: Float,
    val inkLeft: Float,
    val inkTop: Float,
    val inkRight: Float,
    val inkBottom: Float
)

internal fun TextLayerRenderer.computeTextLayoutImpl(layer: TextLayer, basePaint: TextPaint, sc: RenderScratch): TextLayoutInfo {
    val isCurved = layer.curve != 0
    val padCenterShiftX = (layer.paddingLeft - layer.paddingRight) * 0.5f

    if (isCurved) {
        val rawParagraphs = layer.text.split("\n").ifEmpty { listOf(" ") }
        val fm = basePaint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent) * layer.lineSpacing
        val totalTextH = lineHeight * rawParagraphs.size
        var maxLineW = 0f
        for (l in rawParagraphs) {
            maxLineW = max(maxLineW, basePaint.measureText(l.ifEmpty { " " }))
        }
        val startY = -totalTextH / 2f - fm.ascent
        val flatText = layer.text.replace("\n", " ")

        val radius = (1800f / abs(layer.curve).coerceAtLeast(1)).coerceIn(80f, 1800f)
        val path = sc.path
        path.reset()
        val arcRect = sc.rectF
        if (layer.curve > 0) {
            arcRect.set(-radius, -radius * 0.1f, radius, radius * 1.9f)
        } else {
            arcRect.set(-radius, -radius * 1.9f, radius, radius * 0.1f)
        }
        val sweep = if (layer.curve > 0) 170f else -170f
        val start = if (layer.curve > 0) -90f - sweep / 2f else 90f - sweep / 2f

        val flatLen = basePaint.measureText(flatText.ifEmpty { " " })
        val halfTheta = min(PI.toFloat() * 0.47f, (flatLen * 0.52f) / radius)
        val radialOverhang = abs(fm.ascent) * sin(halfTheta)
        val spanX = radius * sin(halfTheta) + radialOverhang + max(4f, layer.fontSize * 0.14f)
        val vertSafety = max(2f, layer.fontSize * 0.08f)
        val rawArcTop: Float
        val rawArcBot: Float
        if (layer.curve > 0) {
            rawArcTop = -radius * 0.1f + fm.ascent - vertSafety
            rawArcBot = radius * 0.9f - radius * cos(halfTheta) + fm.descent + vertSafety
        } else {
            rawArcTop = -radius * 0.9f + radius * cos(halfTheta) + fm.ascent - vertSafety
            rawArcBot = radius * 0.1f + fm.descent + vertSafety
        }
        val arcCenterY = (rawArcTop + rawArcBot) * 0.5f
        arcRect.offset(0f, -arcCenterY)
        path.addArc(arcRect, start, sweep)
        val arcTop = rawArcTop - arcCenterY
        val arcBot = rawArcBot - arcCenterY
        val halfW = max(spanX, maxLineW * 0.5f)
        val effLeft = padCenterShiftX - halfW
        val effTop = arcTop
        val effW = (halfW * 2f).coerceAtLeast(0.5f)
        val effH = max(arcBot - arcTop, lineHeight).coerceAtLeast(0.5f)
        return TextLayoutInfo(
            lines = rawParagraphs,
            flatText = flatText,
            curvePath = path,
            effLeft = effLeft,
            effTop = effTop,
            effW = effW,
            effH = effH,
            maxLineW = maxLineW,
            lineHeight = lineHeight,
            totalTextH = totalTextH,
            startY = startY,
            blockShiftX = padCenterShiftX,
            padCenterShiftX = padCenterShiftX,
            inkLeft = effLeft,
            inkTop = effTop,
            inkRight = effLeft + effW,
            inkBottom = effTop + effH
        )
    }

    val metrics = computeCenteredTextMetrics(
        layer = layer,
        basePaint = basePaint,
        wrapWidthOverride = null,
        forceUnwrapped = false,
        sc = sc
    )
    val effLeft = min(-metrics.maxLineW * 0.5f + metrics.blockShiftX, metrics.inkLeft)
    val effRight = max(metrics.maxLineW * 0.5f + metrics.blockShiftX, metrics.inkRight)
    val effTop = metrics.inkTop
    val effW = max(effRight - effLeft, 0.5f)
    val effH = max(metrics.inkBottom - metrics.inkTop, 0.5f)
    val totalTextH = effH

    return TextLayoutInfo(
        lines = metrics.lines,
        flatText = "",
        curvePath = null,
        effLeft = effLeft,
        effTop = effTop,
        effW = effW,
        effH = effH,
        maxLineW = metrics.maxLineW,
        lineHeight = metrics.lineHeight,
        totalTextH = totalTextH,
        startY = metrics.startY,
        blockShiftX = metrics.blockShiftX,
        padCenterShiftX = metrics.padCenterShiftX,
        inkLeft = metrics.inkLeft,
        inkTop = metrics.inkTop,
        inkRight = metrics.inkRight,
        inkBottom = max(metrics.inkTop + 0.5f, metrics.inkBottom)
    )
}

internal fun TextLayerRenderer.getOrBuildTextVectorGeometryImpl(
        layer: TextLayer,
        info: TextLayoutInfo,
        basePaint: TextPaint,
        sc: RenderScratch
    ): TextVectorGeometry {
    val key = buildString(112) {
        append("tvec|").append(layer.text.hashCode()).append('|').append(layer.text.length)
        append('|').append(layer.fontName)
        append('|').append((layer.fontSize * 100f).roundToInt())
        append('|').append(if (layer.bold) 1 else 0)
        append(if (layer.italic) 1 else 0)
        append(if (layer.underline) 1 else 0)
        append(if (layer.strikethrough) 1 else 0)
        append('|').append((layer.letterSpacing * 1000f).roundToInt())
        append('|').append((layer.lineSpacing * 1000f).roundToInt())
        append('|').append(layer.align)
        append('|').append((layer.paddingLeft * 10f).roundToInt())
        append('|').append((layer.paddingRight * 10f).roundToInt())
        append('|').append((layer.width * 10f).roundToInt())
        append("|c2")
    }
    RenderPools.vectorTextCache.get(key)?.let { return it }

    val fullPath = Path().apply { fillType = Path.FillType.WINDING }
    val fallbackRuns = ArrayList<TextFallbackRun>()
    val probePaint = TextPaint(basePaint).apply {
        textAlign = Paint.Align.LEFT
        style = Paint.Style.FILL
        shader = null
        maskFilter = null
        isUnderlineText = false
        isStrikeThruText = false
        hinting = Paint.HINTING_OFF
        flags = Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG
    }
    val fm = probePaint.fontMetrics
    val strokeThickness = max(1f, probePaint.textSize * 0.068f)
    val runPath = sc.tempVectorRunPath

    for (idx in info.lines.indices) {
        val line = info.lines[idx]
        if (line.isBlank()) continue
        val lineW = probePaint.measureText(line)
        val lineLeftX = when (layer.align) {
            0 -> -info.maxLineW * 0.5f + info.blockShiftX
            2 -> info.maxLineW * 0.5f - lineW + info.blockShiftX
            else -> -lineW * 0.5f + info.blockShiftX
        }
        val baselineY = info.startY + idx * info.lineHeight

        val segments = TextVectorRunSplitter.splitLineSegments(line)
        var curX = lineLeftX
        for (seg in segments) {
            val segText = seg.text
            val segW = probePaint.measureText(segText)
            if (seg.isPotentialEmoji && TextVectorRunSplitter.containsForcedColorEmoji(segText)) {
                fallbackRuns.add(TextFallbackRun(segText, curX, baselineY))
            } else {
                runPath.reset()
                probePaint.getTextPath(segText, 0, segText.length, curX, baselineY, runPath)
                if (runPath.isEmpty && segText.isNotBlank()) {
                    fallbackRuns.add(TextFallbackRun(segText, curX, baselineY))
                } else if (!runPath.isEmpty) {
                    fullPath.addPath(runPath)
                }
            }
            curX += segW
        }

        if (layer.underline && lineW > 0.5f) {
            val ulTop = baselineY + max(strokeThickness * 0.8f, fm.descent * 0.25f)
            fullPath.addRect(lineLeftX, ulTop, lineLeftX + lineW, ulTop + strokeThickness, Path.Direction.CW)
        }
        if (layer.strikethrough && lineW > 0.5f) {
            val stMid = baselineY + (fm.ascent + fm.descent) * 0.34f
            fullPath.addRect(
                lineLeftX,
                stMid - strokeThickness * 0.5f,
                lineLeftX + lineW,
                stMid + strokeThickness * 0.5f,
                Path.Direction.CW
            )
        }
    }

    val bounds = RectF()
    fullPath.computeBounds(bounds, true)
    val geom = TextVectorGeometry(
        vectorPath = fullPath,
        bounds = bounds,
        fallbackRuns = fallbackRuns
    )
    RenderPools.vectorTextCache.put(key, geom)
    return geom
}

internal fun TextLayerRenderer.drawLinesWithLayoutImpl(
        targetCanvas: Canvas,
        layer: TextLayer,
        info: TextLayoutInfo,
        geom: TextVectorGeometry?,
        p: Paint,
        sc: RenderScratch,
        dx: Float = 0f,
        dy: Float = 0f
    ) {
    val cp = info.curvePath
    if (cp != null) {
        p.textAlign = Paint.Align.CENTER
        if (dx != 0f || dy != 0f) {
            targetCanvas.save()
            targetCanvas.translate(dx, dy)
            targetCanvas.drawTextOnPath(info.flatText, cp, info.padCenterShiftX, 0f, p)
            targetCanvas.restore()
        } else {
            targetCanvas.drawTextOnPath(info.flatText, cp, info.padCenterShiftX, 0f, p)
        }
        return
    }

    if (geom != null) {
        val hasVector = !geom.vectorPath.isEmpty
        val hasFallback = geom.fallbackRuns.isNotEmpty()
        if (hasVector) {
            sc.vectorTextPath.set(geom.vectorPath)
            if (dx != 0f || dy != 0f) {
                targetCanvas.save()
                targetCanvas.translate(dx, dy)
                targetCanvas.drawPath(sc.vectorTextPath, p)
                targetCanvas.restore()
            } else {
                targetCanvas.drawPath(sc.vectorTextPath, p)
            }
        }
        if (hasFallback) {
            val prevAlign = p.textAlign
            val prevUl = p.isUnderlineText
            val prevSt = p.isStrikeThruText
            p.textAlign = Paint.Align.LEFT
            p.isUnderlineText = false
            p.isStrikeThruText = false
            for (run in geom.fallbackRuns) {
                targetCanvas.drawText(run.text, run.x + dx, run.y + dy, p)
            }
            p.textAlign = prevAlign
            p.isUnderlineText = prevUl
            p.isStrikeThruText = prevSt
        }
        if (hasVector || hasFallback) return
    }

    val alignOffset = when (layer.align) {
        0 -> -info.maxLineW / 2f
        2 -> info.maxLineW / 2f
        else -> 0f
    } + info.blockShiftX + dx
    p.textAlign = when (layer.align) {
        0 -> Paint.Align.LEFT
        2 -> Paint.Align.RIGHT
        else -> Paint.Align.CENTER
    }
    for (idx in info.lines.indices) {
        targetCanvas.drawText(info.lines[idx], alignOffset, info.startY + idx * info.lineHeight + dy, p)
    }
}

