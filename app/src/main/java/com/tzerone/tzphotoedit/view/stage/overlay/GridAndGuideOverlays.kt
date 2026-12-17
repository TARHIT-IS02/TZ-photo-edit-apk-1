package com.tzerone.tzphotoedit.view.stage

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.GradientCropMath
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartGuideLine
import com.tzerone.tzphotoedit.engine.LayerTransformMath.StageHandleHit
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.SnapEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.GradientCropConfig
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MaskOverlayShape
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun StageOverlayRenderer.drawAutoBgLoadingOverlayScreenSpaceImpl(
        canvas: Canvas,
        viewWidth: Float,
        viewHeight: Float,
        density: Float
    ) {
    val label = "Detecting subject..."
    loadingTextPaint.textSize = 13f * density
    val textW = loadingTextPaint.measureText(label)
    val spinnerSize = 18f * density
    val gap = 10f * density
    val padH = 18f * density
    val pillH = 44f * density
    val pillW = padH * 2f + spinnerSize + gap + textW
    val bx = (viewWidth - pillW) * 0.5f
    val by = (viewHeight - pillH) * 0.5f
    val cornerR = 14f * density

    tempStageRect.set(bx, by, bx + pillW, by + pillH)
    loadingPillStrokePaint.strokeWidth = 1f * density
    canvas.drawRoundRect(tempStageRect, cornerR, cornerR, loadingPillPaint)
    canvas.drawRoundRect(tempStageRect, cornerR, cornerR, loadingPillStrokePaint)

    val sx = bx + padH
    val sy = by + (pillH - spinnerSize) * 0.5f
    tempArcRect.set(sx, sy, sx + spinnerSize, sy + spinnerSize)
    val sw = 2.4f * density
    loadingArcTrackPaint.strokeWidth = sw
    loadingArcPaint.strokeWidth = sw
    canvas.drawOval(tempArcRect, loadingArcTrackPaint)
    val startAngle = ((SystemClock.uptimeMillis() % 900L) / 900f) * 360f
    canvas.drawArc(tempArcRect, startAngle, 110f, false, loadingArcPaint)

    val fm = loadingTextPaint.fontMetrics
    val baseline = by + (pillH - (fm.descent - fm.ascent)) * 0.5f - fm.ascent
    canvas.drawText(label, sx + spinnerSize + gap, baseline, loadingTextPaint)
}

internal fun StageOverlayRenderer.drawMixedGridOverlayImpl(
        canvas: Canvas,
        grid: GridState,
        gridEditMode: Boolean,
        selectedGuideIsHorizontal: Boolean,
        selectedGuideIndex: Int,
        pw: Float,
        ph: Float,
        baseScale: Float,
        invScale: Float,
        drawLines: Boolean = true
    ) {
    if (drawLines) {
        val baseAlpha = ((grid.opacity.coerceIn(5, 100) / 100f) * 255f).roundToInt().coerceIn(8, 255)
        val rC = Color.red(grid.color)
        val gC = Color.green(grid.color)
        val bC = Color.blue(grid.color)

        canvas.save()
        canvas.clipRect(0f, 0f, pw, ph)
        if (grid.showPixelGrid) {
            var step = grid.size.coerceIn(8, 400).toFloat()
            while (step * baseScale < 8f) step *= 2f
            val subAlpha = if (grid.showGuides) (baseAlpha * 0.5f).roundToInt().coerceIn(8, 255) else baseAlpha
            gridPaint.color = Color.argb(subAlpha, rC, gC, bC)
            gridPaint.pathEffect = null
            gridPaint.strokeWidth = 1f * invScale
            val xLines = SnapEngine.computeAlignedAxisLines(pw, step)
            for (i in 1 until xLines.lastIndex) {
                val gx = xLines[i]
                canvas.drawLine(gx, 0f, gx, ph, gridPaint)
            }
            val yLines = SnapEngine.computeAlignedAxisLines(ph, step)
            for (j in 1 until yLines.lastIndex) {
                val gy = yLines[j]
                canvas.drawLine(0f, gy, pw, gy, gridPaint)
            }
            canvas.drawRect(0f, 0f, pw, ph, gridPaint)
        }

        if (grid.showGuides) {
            val activeGuideColor = Color.parseColor("#2F6BFF")
            for (i in grid.vGuides.indices) {
                val gx = grid.vGuides[i] * pw
                val isSel = gridEditMode && !selectedGuideIsHorizontal && selectedGuideIndex == i
                gridPaint.color = if (isSel) activeGuideColor else Color.argb(baseAlpha, rC, gC, bC)
                gridPaint.pathEffect = null
                gridPaint.strokeWidth = (if (isSel) 2.2f else 1.25f) * invScale
                canvas.drawLine(gx, 0f, gx, ph, gridPaint)
            }
            for (i in grid.hGuides.indices) {
                val gy = grid.hGuides[i] * ph
                val isSel = gridEditMode && selectedGuideIsHorizontal && selectedGuideIndex == i
                gridPaint.color = if (isSel) activeGuideColor else Color.argb(baseAlpha, rC, gC, bC)
                gridPaint.pathEffect = null
                gridPaint.strokeWidth = (if (isSel) 2.2f else 1.25f) * invScale
                canvas.drawLine(0f, gy, pw, gy, gridPaint)
            }
        }
        canvas.restore()
    }

    if (gridEditMode && grid.showGuides) {
        val hr = 9f * invScale
        gridEditHandleSelStrokePaint.strokeWidth = 2f * invScale
        handleBorderPaint.strokeWidth = 1.6f * invScale
        val denseMode = (grid.hGuides.size + grid.vGuides.size) > 40
        for (i in grid.vGuides.indices) {
            val isSel = !selectedGuideIsHorizontal && selectedGuideIndex == i
            if (denseMode && !isSel) continue
            val gx = grid.vGuides[i] * pw
            val strokeP = if (isSel) gridEditHandleSelStrokePaint else handleBorderPaint
            canvas.drawCircle(gx, 0f, hr, handleFillPaint)
            canvas.drawCircle(gx, 0f, hr, strokeP)
            canvas.drawCircle(gx, ph, hr, handleFillPaint)
            canvas.drawCircle(gx, ph, hr, strokeP)
        }
        for (i in grid.hGuides.indices) {
            val isSel = selectedGuideIsHorizontal && selectedGuideIndex == i
            if (denseMode && !isSel) continue
            val gy = grid.hGuides[i] * ph
            val strokeP = if (isSel) gridEditHandleSelStrokePaint else handleBorderPaint
            canvas.drawCircle(0f, gy, hr, handleFillPaint)
            canvas.drawCircle(0f, gy, hr, strokeP)
            canvas.drawCircle(pw, gy, hr, handleFillPaint)
            canvas.drawCircle(pw, gy, hr, strokeP)
        }
    }
}

internal fun StageOverlayRenderer.getOrBuildParamRadialShaderImpl(key: String, innerCol: Int, midCol: Int, outerCol: Int, midStop: Float): RadialGradient {
    val existingShader = cachedParamShader
    if (cachedParamShaderKey == key && existingShader != null) {
        return existingShader
    }
    val stop = midStop.coerceIn(0.08f, 0.94f)
    val shader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(innerCol, midCol, outerCol),
        floatArrayOf(0f, stop, 1f),
        Shader.TileMode.CLAMP
    )
    cachedParamShaderKey = key
    cachedParamShader = shader
    return shader
}

internal fun StageOverlayRenderer.drawBrushIndicatorOverlayImpl(
        canvas: Canvas,
        pt: DrawPoint,
        toolMode: CanvasStageView.StageToolMode,
        warpSize: Float,
        retouchSize: Float,
        cutoutBrushRadius: Float,
        brushConfig: CanvasStageView.BrushConfig,
        brushPinLabel: String?,
        density: Float,
        invScale: Float,
        warpStrength: Int = 50,
        retouchMode: RetouchEngine.RetouchMode = RetouchEngine.RetouchMode.HEAL,
        retouchStrength: Int = 55,
        retouchOpacity: Int = 100,
        cutoutMode: CutoutEngine.CutoutMode = CutoutEngine.CutoutMode.BRUSH_ERASE,
        cutoutHardness: Int = 80,
        cutoutFeather: Int = 0
    ) {
    val diameter = when (toolMode) {
        CanvasStageView.StageToolMode.WARP -> warpSize
        CanvasStageView.StageToolMode.RETOUCH -> retouchSize
        CanvasStageView.StageToolMode.CUTOUT -> cutoutBrushRadius * 2f
        else -> brushConfig.width
    }
    val r = max(1f, diameter * 0.5f)
    val strokeThin = 1.5f * invScale
    brushDarkRingPaint.strokeWidth = strokeThin
    brushLightRingPaint.strokeWidth = strokeThin
    brushDotStrokePaint.strokeWidth = 1.2f * invScale

    val isPaintOrBitmapEraser =
        toolMode == CanvasStageView.StageToolMode.DRAW ||
        toolMode == CanvasStageView.StageToolMode.BITMAP_ERASER
    if (isPaintOrBitmapEraser) {
        canvas.drawCircle(pt.x, pt.y, r, brushBackingPaint)
        val preset = BrushEngine.presetOf(brushConfig.presetId)
        val previewColor = if (brushConfig.eraser) Color.WHITE else brushConfig.color
        val tipBmp = BrushEngine.getTintedTip(preset, diameter.coerceAtLeast(2f), brushConfig.hardness, previewColor, brushConfig.eraser)
        val alpha01 = BrushEngine.computePreviewAlpha01(brushConfig.opacity, brushConfig.flow)
        brushTipPaint.alpha = (alpha01 * 255f).roundToInt().coerceIn(8, 255)
        tempBoxRect.set(pt.x - r, pt.y - r, pt.x + r, pt.y + r)
        if (!tipBmp.isRecycled) {
            canvas.drawBitmap(tipBmp, null, tempBoxRect, brushTipPaint)
        }
        brushTipPaint.alpha = 255
    } else if (toolMode == CanvasStageView.StageToolMode.WARP) {
        val strength01 = warpStrength.coerceIn(5, 100) / 100f
        val centerA = (70f + 145f * strength01).roundToInt().coerceIn(30, 220)
        val midA = (28f + 95f * strength01).roundToInt().coerceIn(15, 160)
        val shader = getOrBuildParamRadialShader(
            key = "warp|$warpStrength",
            innerCol = Color.argb(centerA, 56, 189, 248),
            midCol = Color.argb(midA, 47, 107, 255),
            outerCol = Color.argb(12, 47, 107, 255),
            midStop = (0.30f + 0.42f * strength01)
        )
        brushGlowMatrix.reset()
        brushGlowMatrix.setScale(r, r)
        brushGlowMatrix.postTranslate(pt.x, pt.y)
        shader.setLocalMatrix(brushGlowMatrix)
        brushParamFillPaint.shader = shader
        brushParamFillPaint.alpha = 255
        canvas.drawCircle(pt.x, pt.y, r, brushParamFillPaint)
        brushParamFillPaint.shader = null

        val strengthR = r * (0.18f + 0.62f * strength01)
        brushParamRingPaint.color = Color.argb((110f + 130f * strength01).roundToInt(), 56, 189, 248)
        brushParamRingPaint.strokeWidth = (1.3f + 1.2f * strength01) * invScale
        canvas.drawCircle(pt.x, pt.y, strengthR, brushParamRingPaint)
        val tickInner = strengthR
        val tickOuter = min(r * 0.96f, strengthR + r * (0.08f + 0.16f * strength01))
        brushParamRingPaint.strokeWidth = 1.4f * invScale
        canvas.drawLine(pt.x + tickInner, pt.y, pt.x + tickOuter, pt.y, brushParamRingPaint)
        canvas.drawLine(pt.x - tickInner, pt.y, pt.x - tickOuter, pt.y, brushParamRingPaint)
        canvas.drawLine(pt.x, pt.y + tickInner, pt.x, pt.y + tickOuter, brushParamRingPaint)
        canvas.drawLine(pt.x, pt.y - tickInner, pt.x, pt.y - tickOuter, brushParamRingPaint)
    } else if (toolMode == CanvasStageView.StageToolMode.RETOUCH) {
        val strength01 = retouchStrength.coerceIn(5, 100) / 100f
        val opacity01 = retouchOpacity.coerceIn(1, 100) / 100f
        val modeRgb = when (retouchMode) {
            RetouchEngine.RetouchMode.HEAL -> Triple(16, 185, 129)
            RetouchEngine.RetouchMode.DODGE -> Triple(253, 224, 71)
            RetouchEngine.RetouchMode.BURN -> Triple(249, 115, 22)
            RetouchEngine.RetouchMode.BLUR -> Triple(56, 189, 248)
            RetouchEngine.RetouchMode.MOSAIC -> Triple(168, 85, 247)
        }
        val effA = ((0.22f + 0.68f * strength01) * opacity01 * 235f).roundToInt().coerceIn(12, 235)
        val midA = (effA * 0.55f).roundToInt().coerceIn(6, 180)
        val shader = getOrBuildParamRadialShader(
            key = "retouch|${retouchMode.name}|$effA|$retouchStrength",
            innerCol = Color.argb(effA, modeRgb.first, modeRgb.second, modeRgb.third),
            midCol = Color.argb(midA, modeRgb.first, modeRgb.second, modeRgb.third),
            outerCol = Color.argb(8, modeRgb.first, modeRgb.second, modeRgb.third),
            midStop = (0.34f + 0.44f * strength01)
        )
        brushGlowMatrix.reset()
        brushGlowMatrix.setScale(r, r)
        brushGlowMatrix.postTranslate(pt.x, pt.y)
        shader.setLocalMatrix(brushGlowMatrix)
        brushParamFillPaint.shader = shader
        brushParamFillPaint.alpha = 255
        canvas.drawCircle(pt.x, pt.y, r, brushParamFillPaint)
        brushParamFillPaint.shader = null

        val coreR = r * (0.20f + 0.60f * strength01)
        brushParamRingPaint.color = Color.argb((effA * 0.95f).roundToInt().coerceIn(45, 240), modeRgb.first, modeRgb.second, modeRgb.third)
        brushParamRingPaint.strokeWidth = 1.4f * invScale
        canvas.drawCircle(pt.x, pt.y, coreR, brushParamRingPaint)

        if (retouchMode == RetouchEngine.RetouchMode.MOSAIC) {
            val cell = (r * 0.36f).coerceAtLeast(3f * invScale)
            brushMosaicGridPaint.strokeWidth = 1.0f * invScale
            canvas.drawLine(pt.x - cell, pt.y - r * 0.5f, pt.x - cell, pt.y + r * 0.5f, brushMosaicGridPaint)
            canvas.drawLine(pt.x + cell, pt.y - r * 0.5f, pt.x + cell, pt.y + r * 0.5f, brushMosaicGridPaint)
            canvas.drawLine(pt.x - r * 0.5f, pt.y - cell, pt.x + r * 0.5f, pt.y - cell, brushMosaicGridPaint)
            canvas.drawLine(pt.x - r * 0.5f, pt.y + cell, pt.x + r * 0.5f, pt.y + cell, brushMosaicGridPaint)
        }
    } else if (toolMode == CanvasStageView.StageToolMode.CUTOUT) {
        val hard01 = cutoutHardness.coerceIn(10, 100) / 100f
        val modeRgb = when (cutoutMode) {
            CutoutEngine.CutoutMode.BRUSH_ERASE -> Triple(239, 68, 68)
            CutoutEngine.CutoutMode.BRUSH_RESTORE -> Triple(16, 185, 129)
            else -> Triple(56, 189, 248)
        }
        val shader = getOrBuildParamRadialShader(
            key = "cutout|${cutoutMode.name}|$cutoutHardness",
            innerCol = Color.argb(128, modeRgb.first, modeRgb.second, modeRgb.third),
            midCol = Color.argb(82, modeRgb.first, modeRgb.second, modeRgb.third),
            outerCol = Color.argb((12f + 46f * hard01).roundToInt(), modeRgb.first, modeRgb.second, modeRgb.third),
            midStop = hard01 * 0.90f
        )
        brushGlowMatrix.reset()
        brushGlowMatrix.setScale(r, r)
        brushGlowMatrix.postTranslate(pt.x, pt.y)
        shader.setLocalMatrix(brushGlowMatrix)
        brushParamFillPaint.shader = shader
        brushParamFillPaint.alpha = 255
        canvas.drawCircle(pt.x, pt.y, r, brushParamFillPaint)
        brushParamFillPaint.shader = null
    } else {
        brushGlowMatrix.reset()
        brushGlowMatrix.setScale(r, r)
        brushGlowMatrix.postTranslate(pt.x, pt.y)
        brushGlowShader.setLocalMatrix(brushGlowMatrix)
        brushGlowPaint.alpha = 255
        canvas.drawCircle(pt.x, pt.y, r, brushGlowPaint)
    }

    canvas.drawCircle(pt.x, pt.y, r + 1f * invScale, brushDarkRingPaint)
    canvas.drawCircle(pt.x, pt.y, r, brushLightRingPaint)

    val dashEffect = getCachedBrushHardnessDash(invScale)
    if (isPaintOrBitmapEraser && BrushEngine.shouldDrawHardnessRing(brushConfig.hardness, isWarp = false)) {
        val hr = (r * (brushConfig.hardness.coerceIn(0, 100) / 100f)).coerceAtLeast(1.2f)
        brushInnerDarkDashPaint.strokeWidth = 1.2f * invScale
        brushInnerDarkDashPaint.pathEffect = dashEffect
        brushInnerLightDashPaint.strokeWidth = 1.2f * invScale
        brushInnerLightDashPaint.pathEffect = dashEffect
        canvas.drawCircle(pt.x, pt.y, hr + 0.8f * invScale, brushInnerDarkDashPaint)
        canvas.drawCircle(pt.x, pt.y, hr, brushInnerLightDashPaint)
    } else if (toolMode == CanvasStageView.StageToolMode.CUTOUT) {
        if (cutoutHardness < 98) {
            val hr = (r * (cutoutHardness.coerceIn(10, 100) / 100f)).coerceAtLeast(1.2f)
            brushInnerDarkDashPaint.strokeWidth = 1.2f * invScale
            brushInnerDarkDashPaint.pathEffect = dashEffect
            brushInnerLightDashPaint.strokeWidth = 1.2f * invScale
            brushInnerLightDashPaint.pathEffect = dashEffect
            canvas.drawCircle(pt.x, pt.y, hr + 0.8f * invScale, brushInnerDarkDashPaint)
            canvas.drawCircle(pt.x, pt.y, hr, brushInnerLightDashPaint)
        }
        if (cutoutFeather > 0) {
            val featherR = r + cutoutFeather * 0.5f
            brushInnerDarkDashPaint.strokeWidth = 1.1f * invScale
            brushInnerDarkDashPaint.pathEffect = dashEffect
            brushInnerLightDashPaint.strokeWidth = 1.1f * invScale
            brushInnerLightDashPaint.pathEffect = dashEffect
            canvas.drawCircle(pt.x, pt.y, featherR + 0.7f * invScale, brushInnerDarkDashPaint)
            canvas.drawCircle(pt.x, pt.y, featherR, brushInnerLightDashPaint)
        }
    }

    canvas.drawCircle(pt.x, pt.y, 2.5f * invScale, brushDotFillPaint)
    canvas.drawCircle(pt.x, pt.y, 2.5f * invScale, brushDotStrokePaint)

    if (!brushPinLabel.isNullOrEmpty()) {
        brushLabelTextPaint.textSize = 12f * invScale * density
        val tw = brushLabelTextPaint.measureText(brushPinLabel) + 14f * invScale * density
        val th = 22f * invScale * density
        val ty = pt.y + r + 10f * invScale * density
        tempBoxRect.set(pt.x - tw * 0.5f, ty, pt.x + tw * 0.5f, ty + th)
        val corner = 6f * invScale * density
        canvas.drawRoundRect(tempBoxRect, corner, corner, brushLabelBgPaint)
        canvas.drawText(brushPinLabel, pt.x, ty + th * 0.72f, brushLabelTextPaint)
    }
}

internal fun StageOverlayRenderer.drawSmartGuidesOverlayImpl(
        canvas: Canvas,
        guides: List<SmartGuideLine>,
        invScale: Float
    ) {
    if (guides.isEmpty()) return
    smartGuideSolidPaint.strokeWidth = 1.6f * invScale
    smartGuideDashPaint.strokeWidth = 1.5f * invScale
    if (kotlin.math.abs(invScale - cachedSmartDashInvScale) > 0.002f) {
        cachedSmartDashInvScale = invScale
        tempSmartDash2[0] = 9f * invScale
        tempSmartDash2[1] = 7f * invScale
        smartGuideDashPaint.pathEffect = DashPathEffect(tempSmartDash2, 0f)
    }
    val tick = 4.5f * invScale
    for (i in guides.indices) {
        val g = guides[i]
        val p = if (g.isCanvasOrCenter) smartGuideDashPaint else smartGuideSolidPaint
        if (g.isHorizontal) {
            canvas.drawLine(g.startSpan, g.coord, g.endSpan, g.coord, p)
            if (!g.isCanvasOrCenter) {
                canvas.drawLine(g.startSpan, g.coord - tick, g.startSpan, g.coord + tick, smartGuideSolidPaint)
                canvas.drawLine(g.endSpan, g.coord - tick, g.endSpan, g.coord + tick, smartGuideSolidPaint)
            }
        } else {
            canvas.drawLine(g.coord, g.startSpan, g.coord, g.endSpan, p)
            if (!g.isCanvasOrCenter) {
                canvas.drawLine(g.coord - tick, g.startSpan, g.coord + tick, g.startSpan, smartGuideSolidPaint)
                canvas.drawLine(g.coord - tick, g.endSpan, g.coord + tick, g.endSpan, smartGuideSolidPaint)
            }
        }
    }
}

internal fun StageOverlayRenderer.drawSmartSpacingOverlayImpl(
        canvas: Canvas,
        spacingGuides: List<com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartSpacingGuide>,
        invScale: Float,
        density: Float
    ) {
    if (spacingGuides.isEmpty()) return
    smartGuideSolidPaint.strokeWidth = 1.6f * invScale
    val tick = 5.5f * invScale
    val pillH = 18f * invScale * density
    val corner = 5f * invScale * density
    brushLabelTextPaint.textSize = 10.5f * invScale * density
    for (i in spacingGuides.indices) {
        val g = spacingGuides[i]
        val label = "${g.gapPx}px"
        val tw = brushLabelTextPaint.measureText(label) + 10f * invScale * density
        if (g.isHorizontal) {
            val y = g.crossCoord
            canvas.drawLine(g.start, y, g.end, y, smartGuideSolidPaint)
            canvas.drawLine(g.start, y - tick, g.start, y + tick, smartGuideSolidPaint)
            canvas.drawLine(g.end, y - tick, g.end, y + tick, smartGuideSolidPaint)
            val mx = (g.start + g.end) * 0.5f
            val py = y - tick - pillH - 2f * invScale
            tempBoxRect.set(mx - tw * 0.5f, py, mx + tw * 0.5f, py + pillH)
            canvas.drawRoundRect(tempBoxRect, corner, corner, brushLabelBgPaint)
            canvas.drawText(label, mx, py + pillH * 0.72f, brushLabelTextPaint)
        } else {
            val x = g.crossCoord
            canvas.drawLine(x, g.start, x, g.end, smartGuideSolidPaint)
            canvas.drawLine(x - tick, g.start, x + tick, g.start, smartGuideSolidPaint)
            canvas.drawLine(x - tick, g.end, x + tick, g.end, smartGuideSolidPaint)
            val my = (g.start + g.end) * 0.5f
            val px = x + tick + 3f * invScale
            tempBoxRect.set(px, my - pillH * 0.5f, px + tw, my + pillH * 0.5f)
            canvas.drawRoundRect(tempBoxRect, corner, corner, brushLabelBgPaint)
            canvas.drawText(label, px + tw * 0.5f, my + pillH * 0.24f, brushLabelTextPaint)
        }
    }
}

internal fun StageOverlayRenderer.drawSizeSnapOverlayImpl(
        canvas: Canvas,
        activeLayer: CanvasLayer,
        matchedW: Boolean,
        matchedH: Boolean,
        refWBounds: com.tzerone.tzphotoedit.engine.LayerTransformMath.LayerBounds?,
        refHBounds: com.tzerone.tzphotoedit.engine.LayerTransformMath.LayerBounds?,
        invScale: Float
    ) {
    if (!matchedW && !matchedH) return
    smartGuideSolidPaint.strokeWidth = 1.5f * invScale
    val tick = 5f * invScale
    val gap = 10f * invScale

    fun drawWidthDimension(left: Float, right: Float, y: Float, label: String) {
        canvas.drawLine(left, y, right, y, smartGuideSolidPaint)
        canvas.drawLine(left, y - tick, left, y + tick, smartGuideSolidPaint)
        canvas.drawLine(right, y - tick, right, y + tick, smartGuideSolidPaint)
        if (label.isNotEmpty()) {
            brushLabelTextPaint.textSize = 10.5f * invScale
            val tw = brushLabelTextPaint.measureText(label) + 10f * invScale
            val th = 16f * invScale
            val mx = (left + right) * 0.5f
            tempBoxRect.set(mx - tw * 0.5f, y - th - 3f * invScale, mx + tw * 0.5f, y - 3f * invScale)
            brushLabelBgPaint.color = Color.argb(215, 47, 107, 255)
            canvas.drawRoundRect(tempBoxRect, 4f * invScale, 4f * invScale, brushLabelBgPaint)
            brushLabelBgPaint.color = Color.argb(190, 16, 16, 20)
            canvas.drawText(label, mx, y - 6.5f * invScale, brushLabelTextPaint)
        }
    }

    fun drawHeightDimension(top: Float, bottom: Float, x: Float, label: String) {
        canvas.drawLine(x, top, x, bottom, smartGuideSolidPaint)
        canvas.drawLine(x - tick, top, x + tick, top, smartGuideSolidPaint)
        canvas.drawLine(x - tick, bottom, x + tick, bottom, smartGuideSolidPaint)
        if (label.isNotEmpty()) {
            brushLabelTextPaint.textSize = 10.5f * invScale
            val tw = brushLabelTextPaint.measureText(label) + 10f * invScale
            val th = 16f * invScale
            val my = (top + bottom) * 0.5f
            tempBoxRect.set(x + 4f * invScale, my - th * 0.5f, x + 4f * invScale + tw, my + th * 0.5f)
            brushLabelBgPaint.color = Color.argb(215, 47, 107, 255)
            canvas.drawRoundRect(tempBoxRect, 4f * invScale, 4f * invScale, brushLabelBgPaint)
            brushLabelBgPaint.color = Color.argb(190, 16, 16, 20)
            canvas.drawText(label, tempBoxRect.centerX(), my + 3.5f * invScale, brushLabelTextPaint)
        }
    }

    val activeAabb = MultiSelectAndArtboardMath.computeLayerAabb(activeLayer)
    val activeVb = com.tzerone.tzphotoedit.engine.LayerTransformMath.computeLayerLocalVisualBounds(activeLayer)
    if (matchedW && refWBounds != null) {
        val wPx = "${activeVb.width.roundToInt()}"
        drawWidthDimension(activeAabb.left, activeAabb.right, activeAabb.bottom + gap, "W $wPx")
        drawWidthDimension(refWBounds.left, refWBounds.right, refWBounds.bottom + gap, "")
    }
    if (matchedH && refHBounds != null) {
        val hPx = "${activeVb.height.roundToInt()}"
        drawHeightDimension(activeAabb.top, activeAabb.bottom, activeAabb.right + gap, "H $hPx")
        drawHeightDimension(refHBounds.top, refHBounds.bottom, refHBounds.right + gap, "")
    }
}

