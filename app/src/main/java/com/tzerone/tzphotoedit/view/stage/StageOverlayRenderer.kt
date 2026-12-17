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

internal class StageOverlayRenderer {

    internal val tempArcRect = RectF()
    internal val tempPath = Path()
    internal val tempMaskOverlayPath = Path()
    internal val tempStageRect = RectF()
    internal val tempBoxRect = RectF()
    internal val tempPerspPts = FloatArray(8)
    internal val tempDash2 = FloatArray(2)
    internal val tempCutoutDash2 = FloatArray(2)
    internal val tempArtboardRadii8 = FloatArray(8)

    internal val shapeMaskTintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(95, 239, 68, 68)
    }
    internal val shapeMaskBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#EF4444")
    }
    internal val shapeMaskGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(140, 239, 68, 68)
    }
    internal val loadingPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(228, 20, 24, 31)
    }
    internal val loadingPillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(110, 255, 255, 255)
    }
    internal val loadingArcTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(65, 255, 255, 255)
    }
    internal val loadingArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#38BDF8")
    }
    internal val loadingTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    internal val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(190, 56, 189, 248)
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }
    internal val selShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        color = Color.argb(95, 0, 0, 0)
    }
    internal val selStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f
        color = Color.WHITE
    }
    internal val rotArcShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(130, 0, 0, 0)
    }
    internal val rotArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.WHITE
    }
    internal val overlayWirePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.parseColor("#2F6BFF")
    }
    internal val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    internal val handleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.argb(130, 0, 0, 0)
    }
    internal val activeHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#2F6BFF")
    }
    internal val activeHandleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f
        color = Color.WHITE
    }
    internal val activeRotArcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#2F6BFF")
    }
    internal val handleWarnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.parseColor("#2F6BFF")
    }
    internal val bezierCtrlStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = Color.parseColor("#2F6BFF")
    }
    internal val bezierCloseAnchorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.parseColor("#2F6BFF")
    }
    internal val cropMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#88000000")
    }
    internal val cropBorderShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
        color = Color.argb(120, 0, 0, 0)
    }
    internal val cropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        color = Color.WHITE
    }
    internal val manualCropFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(46, 47, 107, 255)
    }
    internal val manualCropBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        color = Color.parseColor("#2F6BFF")
    }
    internal val cropGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = Color.argb(145, 255, 255, 255)
    }
    internal val gridEditHandleSelStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    internal val cutoutDarkUnderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(190, 0, 0, 0)
    }
    internal val cutoutLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    internal val cutoutFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(45, 47, 107, 255)
    }
    internal val warpMeshLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    internal val brushGlowShader = RadialGradient(
        0f, 0f, 1f,
        intArrayOf(
            Color.argb(110, 47, 107, 255),
            Color.argb(42, 47, 107, 255),
            Color.argb(12, 255, 255, 255)
        ),
        floatArrayOf(0f, 0.55f, 1f),
        Shader.TileMode.CLAMP
    )
    internal val brushGlowMatrix = Matrix()
    internal val brushGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = brushGlowShader
    }
    internal val brushBackingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(64, 128, 128, 128)
    }
    internal val brushTipPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    internal val brushParamFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    internal val brushParamRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    internal val brushMosaicGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(140, 255, 255, 255)
    }
    internal var cachedParamShaderKey: String = ""
    internal var cachedParamShader: RadialGradient? = null
    internal val brushDarkRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(166, 0, 0, 0)
    }
    internal val brushLightRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(242, 255, 255, 255)
    }
    internal val brushInnerDarkDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(150, 0, 0, 0)
    }
    internal val brushInnerLightDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(225, 255, 255, 255)
    }
    internal val brushDotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    internal val brushDotStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(200, 0, 0, 0)
    }
    internal val brushLabelTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }
    internal val brushLabelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 16, 16, 20)
    }
    internal val smartGuideSolidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    internal val smartGuideDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    internal val retouchFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(38, 47, 107, 255)
    }
    internal val marqueeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(36, 47, 107, 255)
    }
    internal val marqueeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    internal val multiSelItemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    internal val multiSelGroupPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.parseColor("#2F6BFF")
    }
    internal val multiSelBoxOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    internal val tempMultiSelectedLayers = ArrayList<CanvasLayer>(16)
    internal val sbCellFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    internal val sbCellStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    internal val sbTrailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    internal val artboardFramePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    internal val artboardScreenBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    internal val artboardScreenBadgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    internal val artboardScreenBadgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    internal var cachedSmartDashInvScale = -1f
    internal val tempSmartDash2 = FloatArray(2)
    internal var cachedBrushHardnessInvScale = -1f
    internal var cachedBrushHardnessEffect: DashPathEffect? = null
    internal var cachedCutoutInvScale = -1f
    internal var cachedCutoutPhase = -1f
    internal var cachedCutoutEffect: DashPathEffect? = null
    internal val tempWarpCorner = FloatArray(8)

    internal fun getCachedBrushHardnessDash(invScale: Float): DashPathEffect {
        val existing = cachedBrushHardnessEffect
        if (existing != null && kotlin.math.abs(invScale - cachedBrushHardnessInvScale) <= 0.002f) {
            return existing
        }
        cachedBrushHardnessInvScale = invScale
        tempDash2[0] = 4f * invScale
        tempDash2[1] = 3f * invScale
        return DashPathEffect(tempDash2, 0f).also { cachedBrushHardnessEffect = it }
    }

    internal fun getCachedCutoutDash(invScale: Float, phasePx: Float = 0f): DashPathEffect {
        val phase = phasePx * invScale
        val existing = cachedCutoutEffect
        if (existing != null && kotlin.math.abs(invScale - cachedCutoutInvScale) <= 0.002f && kotlin.math.abs(phase - cachedCutoutPhase) <= 0.25f) {
            return existing
        }
        cachedCutoutInvScale = invScale
        cachedCutoutPhase = phase
        tempCutoutDash2[0] = 8f * invScale
        tempCutoutDash2[1] = 6f * invScale
        return DashPathEffect(tempCutoutDash2, phase).also { cachedCutoutEffect = it }
    }

    fun drawCropOverlay(
        canvas: Canvas,
        cropRect: RectF,
        imgW: Float,
        imgH: Float,
        invScale: Float,
        manualMode: Boolean = false,
        hasManualSelection: Boolean = false
    ) = drawCropOverlayImpl(canvas, cropRect, imgW, imgH, invScale, manualMode, hasManualSelection)
    internal fun drawCropHandleCircle(canvas: Canvas, hx: Float, hy: Float, hr: Float) = drawCropHandleCircleImpl(canvas, hx, hy, hr)
    fun drawSelectionOverlay(
        canvas: Canvas,
        layer: CanvasLayer,
        invScale: Float,
        activeHandle: StageHandleHit = StageHandleHit.NONE,
        extraBoxPadPx: Float = 0f,
        snappedAngleDeg: Float? = null
    ) = drawSelectionOverlayImpl(canvas, layer, invScale, activeHandle, extraBoxPadPx, snappedAngleDeg)
    internal fun drawSnappedAnglePill(
        canvas: Canvas,
        cx: Float,
        py: Float,
        invScale: Float,
        snappedAngleDeg: Float
    ) = drawSnappedAnglePillImpl(canvas, cx, py, invScale, snappedAngleDeg)
    fun drawPerspectiveOverlay(canvas: Canvas, layer: CanvasLayer, invScale: Float) = drawPerspectiveOverlayImpl(canvas, layer, invScale)
    fun drawMaskOverlay(canvas: Canvas, layer: CanvasLayer, invScale: Float) = drawMaskOverlayImpl(canvas, layer, invScale)
    fun drawBezierOverlay(
        canvas: Canvas,
        layer: BezierLayer,
        activeVertexIndex: Int,
        bezierActionMode: Int,
        invScale: Float
    ) = drawBezierOverlayImpl(canvas, layer, activeVertexIndex, bezierActionMode, invScale)
    fun drawShapeNodesOverlay(
        canvas: Canvas,
        layer: ShapeLayer,
        activeSubpathIndex: Int,
        activeVertexIndex: Int,
        invScale: Float
    ) = drawShapeNodesOverlayImpl(canvas, layer, activeSubpathIndex, activeVertexIndex, invScale)
    fun drawShapeMaskOverlay(
        canvas: Canvas,
        layer: CanvasLayer,
        invScale: Float,
        showRedPreviewTint: Boolean = true
    ) = drawShapeMaskOverlayImpl(canvas, layer, invScale, showRedPreviewTint)
    fun drawAutoBgLoadingOverlayScreenSpace(
        canvas: Canvas,
        viewWidth: Float,
        viewHeight: Float,
        density: Float
    ) = drawAutoBgLoadingOverlayScreenSpaceImpl(canvas, viewWidth, viewHeight, density)
    fun drawMixedGridOverlay(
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
    ) = drawMixedGridOverlayImpl(canvas, grid, gridEditMode, selectedGuideIsHorizontal, selectedGuideIndex, pw, ph, baseScale, invScale, drawLines)
    internal fun getOrBuildParamRadialShader(key: String, innerCol: Int, midCol: Int, outerCol: Int, midStop: Float): RadialGradient = getOrBuildParamRadialShaderImpl(key, innerCol, midCol, outerCol, midStop)
    fun drawBrushIndicatorOverlay(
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
    ) = drawBrushIndicatorOverlayImpl(canvas, pt, toolMode, warpSize, retouchSize, cutoutBrushRadius, brushConfig, brushPinLabel, density, invScale, warpStrength, retouchMode, retouchStrength, retouchOpacity, cutoutMode, cutoutHardness, cutoutFeather)
    fun drawSmartGuidesOverlay(
        canvas: Canvas,
        guides: List<SmartGuideLine>,
        invScale: Float
    ) = drawSmartGuidesOverlayImpl(canvas, guides, invScale)
    fun drawSmartSpacingOverlay(
        canvas: Canvas,
        spacingGuides: List<com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartSpacingGuide>,
        invScale: Float,
        density: Float
    ) = drawSmartSpacingOverlayImpl(canvas, spacingGuides, invScale, density)
    fun drawSizeSnapOverlay(
        canvas: Canvas,
        activeLayer: CanvasLayer,
        matchedW: Boolean,
        matchedH: Boolean,
        refWBounds: com.tzerone.tzphotoedit.engine.LayerTransformMath.LayerBounds?,
        refHBounds: com.tzerone.tzphotoedit.engine.LayerTransformMath.LayerBounds?,
        invScale: Float
    ) = drawSizeSnapOverlayImpl(canvas, activeLayer, matchedW, matchedH, refWBounds, refHBounds, invScale)
    internal fun expandedWarpBmpToCanvas(layer: ImageLayer, session: WarpEngine.WarpSession, bx: Float, by: Float): Pair<Float, Float> = expandedWarpBmpToCanvasImpl(layer, session, bx, by)
    internal fun expandedWarpBmpToCanvas(layer: ImageLayer, session: WarpEngine.WarpSession, p: PointF): Pair<Float, Float> = expandedWarpBmpToCanvasImpl(layer, session, p)
    internal fun drawLayerSelectionOutline(canvas: Canvas, layer: ImageLayer, invScale: Float) = drawLayerSelectionOutlineImpl(canvas, layer, invScale)
    fun drawWarpOverlay(
        canvas: Canvas,
        layer: ImageLayer,
        warpSession: WarpEngine.WarpSession?,
        warpMode: WarpEngine.WarpMode,
        invScale: Float,
        visible: Boolean = true
    ) = drawWarpOverlayImpl(canvas, layer, warpSession, warpMode, invScale, visible)
    internal fun layerBmpToCanvas(layer: ImageLayer, bw: Float, bh: Float, bx: Float, by: Float): Pair<Float, Float> = layerBmpToCanvasImpl(layer, bw, bh, bx, by)
    fun drawCutoutOverlay(
        canvas: Canvas,
        layer: ImageLayer,
        cutoutSession: CutoutEngine.CutoutSession?,
        cutoutMode: CutoutEngine.CutoutMode,
        cutoutPolyPts: List<PointF>,
        cutoutDragStartBmp: PointF?,
        cutoutDragCurBmp: PointF?,
        invScale: Float,
        visible: Boolean = true,
        antsPhase: Float = 0f,
        highContrastAnts: Boolean = true
    ) = drawCutoutOverlayImpl(canvas, layer, cutoutSession, cutoutMode, cutoutPolyPts, cutoutDragStartBmp, cutoutDragCurBmp, invScale, visible, antsPhase, highContrastAnts)
    fun drawRetouchOverlay(
        canvas: Canvas,
        layer: ImageLayer,
        dirtyBmpRect: RectF?,
        bmpW: Int,
        bmpH: Int,
        visible: Boolean,
        invScale: Float
    ) = drawRetouchOverlayImpl(canvas, layer, dirtyBmpRect, bmpW, bmpH, visible, invScale)
    fun drawMultiSelectionOverlay(
        canvas: Canvas,
        layers: List<CanvasLayer>,
        selectedIds: Set<String>,
        invScale: Float,
        previewRotationDeg: Float = 0f,
        previewCenterX: Float = Float.NaN,
        previewCenterY: Float = Float.NaN,
        previewWidth: Float = 0f,
        previewHeight: Float = 0f,
        activeHandle: StageHandleHit = StageHandleHit.NONE,
        effectivelyHiddenIds: Set<String> = emptySet(),
        snappedAngleDeg: Float? = null) = drawMultiSelectionOverlayImpl(canvas, layers, selectedIds, invScale, previewRotationDeg, previewCenterX, previewCenterY, previewWidth, previewHeight, activeHandle, effectivelyHiddenIds, snappedAngleDeg)
    fun drawMarqueeOverlay(canvas: Canvas, rect: RectF, invScale: Float) = drawMarqueeOverlayImpl(canvas, rect, invScale)
    fun drawShapeBuilderOverlay(
        canvas: Canvas,
        session: VectorBooleanEngine.ShapeBuilderSession,
        invScale: Float
    ) = drawShapeBuilderOverlayImpl(canvas, session, invScale)
    fun drawArtboardFrames(
        canvas: Canvas,
        artboards: List<ArtboardState>,
        activeArtboardId: String,
        selectArtboardMode: Boolean,
        artboardTransformUnlocked: Boolean = false,
        invScale: Float,
        activeArtboardCorner: MultiSelectAndArtboardMath.ArtboardResizeCorner? = null
    ) {
        artboardFramePaint.color = Color.argb(185, 148, 163, 184)
        artboardFramePaint.strokeWidth = 1.25f * invScale
        for (ab in artboards) {
            val isActive = ab.id == activeArtboardId
            val left = ab.x
            val top = ab.y
            val right = ab.x + ab.width
            val bottom = ab.y + ab.height
            tempBoxRect.set(left, top, right, bottom)
            val isShapedAb = ab.background.circular ||
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.hasBgCornerRadius(
                    ab.background,
                    ab.width.toFloat(),
                    ab.height.toFloat()
                )
            if (!isShapedAb) {
                canvas.drawRect(tempBoxRect, artboardFramePaint)
            }

            if (selectArtboardMode && isActive) {
                selShadowPaint.strokeWidth = 3.2f * invScale
                selStrokePaint.strokeWidth = 1.8f * invScale
                if (isShapedAb && !artboardTransformUnlocked) {
                    if (com.tzerone.tzphotoedit.engine.PixelLabRenderer.buildArtboardClipPath(
                            ab.background,
                            ab.width.toFloat(),
                            ab.height.toFloat(),
                            tempPath,
                            tempStageRect,
                            tempArtboardRadii8
                        )
                    ) {
                        canvas.save()
                        canvas.translate(left, top)
                        canvas.drawPath(tempPath, selShadowPaint)
                        canvas.drawPath(tempPath, selStrokePaint)
                        canvas.restore()
                    } else {
                        canvas.drawRect(tempBoxRect, selShadowPaint)
                        canvas.drawRect(tempBoxRect, selStrokePaint)
                    }
                } else {
                    canvas.drawRect(tempBoxRect, selShadowPaint)
                    canvas.drawRect(tempBoxRect, selStrokePaint)
                }
            }

            if (selectArtboardMode && isActive && artboardTransformUnlocked) {
                handleBorderPaint.strokeWidth = 1.8f * invScale
                activeHandleRingPaint.strokeWidth = 2.4f * invScale
                val cornerR = 13.5f * invScale
                val midX = (left + right) * 0.5f
                val midY = (top + bottom) * 0.5f

                fun drawArtboardCornerCircle(
                    hx: Float,
                    hy: Float,
                    corner: MultiSelectAndArtboardMath.ArtboardResizeCorner
                ) {
                    if (activeArtboardCorner == corner) {
                        val ar = cornerR * 1.12f
                        canvas.drawCircle(hx, hy, ar, activeHandleFillPaint)
                        canvas.drawCircle(hx, hy, ar, activeHandleRingPaint)
                    } else {
                        canvas.drawCircle(hx, hy, cornerR, handleFillPaint)
                        canvas.drawCircle(hx, hy, cornerR, handleBorderPaint)
                    }
                }

                fun drawArtboardEdgePill(
                    cx: Float,
                    cy: Float,
                    horizontal: Boolean,
                    corner: MultiSelectAndArtboardMath.ArtboardResizeCorner
                ) {
                    val active = activeArtboardCorner == corner
                    val halfLen = 17f * invScale * if (active) 1.12f else 1f
                    val halfThick = 5f * invScale * if (active) 1.12f else 1f
                    if (horizontal) {
                        tempStageRect.set(cx - halfLen, cy - halfThick, cx + halfLen, cy + halfThick)
                    } else {
                        tempStageRect.set(cx - halfThick, cy - halfLen, cx + halfThick, cy + halfLen)
                    }
                    if (active) {
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleFillPaint)
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, activeHandleRingPaint)
                    } else {
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleFillPaint)
                        canvas.drawRoundRect(tempStageRect, halfThick, halfThick, handleBorderPaint)
                    }
                }

                // 4 corner circular handles
                drawArtboardCornerCircle(left, top, MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP_LEFT)
                drawArtboardCornerCircle(right, top, MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP_RIGHT)
                drawArtboardCornerCircle(left, bottom, MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_LEFT)
                drawArtboardCornerCircle(right, bottom, MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_RIGHT)

                // 4 cardinal side pill handles matching text/element bounding boxes
                drawArtboardEdgePill(midX, top, horizontal = true, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP)
                drawArtboardEdgePill(midX, bottom, horizontal = true, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM)
                drawArtboardEdgePill(left, midY, horizontal = false, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.LEFT)
                drawArtboardEdgePill(right, midY, horizontal = false, corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.RIGHT)
            }
        }
    }

    fun drawArtboardTitlesScreenSpace(
        canvas: Canvas,
        artboards: List<ArtboardState>,
        activeArtboardId: String,
        stageLeft: Float,
        stageTop: Float,
        baseScale: Float,
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        isDarkTheme: Boolean,
        outTitleHitRects: MutableList<Pair<String, RectF>>? = null
    ) {
        outTitleHitRects?.clear()
        if (artboards.size < 2) return
        val margin = 8f * density
        val padH = 8f * density
        val pillH = 20f * density
        val cornerR = 6f * density
        artboardScreenBadgeTextPaint.textSize = 11f * density
        artboardScreenBadgeTextPaint.letterSpacing = 0.02f
        artboardScreenBadgeStrokePaint.strokeWidth = 1f * density

        val fm = artboardScreenBadgeTextPaint.fontMetrics
        val textBaselineOffset = (pillH - (fm.descent - fm.ascent)) * 0.5f - fm.ascent

        for (ab in artboards) {
            val left = stageLeft + ab.x * baseScale
            val top = stageTop + ab.y * baseScale
            val right = stageLeft + (ab.x + ab.width) * baseScale
            val bottom = stageTop + (ab.y + ab.height) * baseScale
            if (right < -margin || left > viewWidth + margin || bottom < -pillH - margin || top > viewHeight + margin) {
                continue
            }

            val label = "${ab.name}  ·  ${ab.width}×${ab.height}"
            val tw = artboardScreenBadgeTextPaint.measureText(label) + padH * 2f

            var bx = left
            if (bx < margin && right > margin * 2f) {
                bx = min(margin, max(left, right - tw))
            }
            if (bx + tw > viewWidth - margin && left < viewWidth - margin * 2f) {
                bx = max(left, viewWidth - tw - margin)
            }

            var by = top - pillH - 6f * density
            if (by < margin && bottom > pillH + margin * 2f) {
                by = min(bottom - pillH - margin, margin)
            } else if (by > viewHeight - pillH - margin && top < viewHeight - margin) {
                by = max(top, viewHeight - pillH - margin)
            }

            val isSelected = ab.id == activeArtboardId
            artboardScreenBadgeBgPaint.color = if (isSelected) {
                Color.parseColor("#2563EB")
            } else if (isDarkTheme) {
                Color.argb(232, 30, 34, 42)
            } else {
                Color.argb(236, 30, 41, 59)
            }
            artboardScreenBadgeStrokePaint.color = if (isSelected) {
                Color.parseColor("#60A5FA")
            } else {
                Color.argb(150, 148, 163, 184)
            }

            tempStageRect.set(bx, by, bx + tw, by + pillH)
            canvas.drawRoundRect(tempStageRect, cornerR, cornerR, artboardScreenBadgeBgPaint)
            canvas.drawRoundRect(tempStageRect, cornerR, cornerR, artboardScreenBadgeStrokePaint)
            canvas.drawText(label, bx + padH, by + textBaselineOffset, artboardScreenBadgeTextPaint)
            outTitleHitRects?.add(ab.id to RectF(tempStageRect))
        }
    }

    internal val gradLineShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    internal val gradLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    internal val gradHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255)
        style = Paint.Style.FILL
    }
    internal val gradHandleRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#475569")
        style = Paint.Style.STROKE
    }
    internal val lightCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FBBF24")
        style = Paint.Style.FILL
    }
    internal val lightRayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(210, 251, 191, 36)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    fun drawGradCropOverlay(
        canvas: Canvas,
        layer: CanvasLayer,
        cfg: GradientCropConfig,
        activeHandle: Int,
        invScale: Float
    ) {
        val w = layer.width.coerceAtLeast(1f)
        val h = layer.height.coerceAtLeast(1f)
        val handles = GradientCropMath.computeHandlesNormalized(cfg)
        val x0 = (handles.startX - 0.5f) * w
        val y0 = (handles.startY - 0.5f) * h
        val x1 = (handles.endX - 0.5f) * w
        val y1 = (handles.endY - 0.5f) * h

        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (layer.rotation != 0f) canvas.rotate(layer.rotation)

        // Subtle selection outline matching canvas chrome
        val hw = w * 0.5f
        val hh = h * 0.5f
        selShadowPaint.strokeWidth = 2.4f * invScale
        selStrokePaint.strokeWidth = 1.4f * invScale
        tempBoxRect.set(-hw, -hh, hw, hh)
        canvas.drawRect(tempBoxRect, selShadowPaint)
        canvas.drawRect(tempBoxRect, selStrokePaint)

        // Connecting line + directional chevrons matching GradientPreviewBox
        gradLineShadowPaint.strokeWidth = 2.6f * invScale
        gradLinePaint.strokeWidth = 1.6f * invScale
        canvas.drawLine(x0, y0, x1, y1, gradLineShadowPaint)
        canvas.drawLine(x0, y0, x1, y1, gradLinePaint)

        val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        if (dist > 36f * invScale) {
            val angleDeg = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
            val chev = 5.5f * invScale
            for (t in floatArrayOf(0.28f, 0.5f, 0.72f)) {
                val ax = x0 + (x1 - x0) * t
                val ay = y0 + (y1 - y0) * t
                canvas.save()
                canvas.translate(ax, ay)
                canvas.rotate(angleDeg)
                tempPath.reset()
                tempPath.moveTo(-chev, -chev)
                tempPath.lineTo(chev * 0.6f, 0f)
                tempPath.lineTo(-chev, chev)
                canvas.drawPath(tempPath, gradLineShadowPaint)
                canvas.drawPath(tempPath, gradLinePaint)
                canvas.restore()
            }
        }

        fun drawHandle(hx: Float, hy: Float, isActive: Boolean, isStart: Boolean) {
            val r = (if (isActive) 16.5f else 12f) * invScale
            gradHandleRingPaint.strokeWidth = 1.8f * invScale
            gradHandleRingPaint.color = if (isActive) Color.parseColor("#2F6BFF") else Color.parseColor("#475569")
            canvas.drawCircle(hx, hy, r, gradHandleFillPaint)
            canvas.drawCircle(hx, hy, r, gradHandleRingPaint)
            val innerR = 4.6f * invScale
            if (isStart) {
                canvas.drawCircle(hx, hy, innerR, gradHandleRingPaint)
            } else {
                // Hollow ring for transparent end handle
                canvas.drawCircle(hx, hy, innerR, gradHandleRingPaint)
            }
        }

        drawHandle(x0, y0, activeHandle == 1, isStart = true)
        drawHandle(x1, y1, activeHandle == 2, isStart = false)
        canvas.restore()
    }

    fun realisticShadowLightLocalPos(layer: CanvasLayer, rs: RealisticShadowConfig): Pair<Float, Float> {
        val lightRad = Math.toRadians((rs.angleDeg + 180).toDouble())
        val baseDist = max(layer.width, layer.height) * 0.42f + 42f
        val dist = baseDist + ((100 - rs.elevation.coerceIn(0, 100)) * 1.1f)
        return (cos(lightRad).toFloat() * dist) to (sin(lightRad).toFloat() * dist)
    }

    fun drawRealisticShadowLightOverlay(
        canvas: Canvas,
        layer: CanvasLayer,
        rs: RealisticShadowConfig,
        activeDrag: Boolean,
        invScale: Float
    ) {
        if (!rs.enabled) return
        val (lx, ly) = realisticShadowLightLocalPos(layer, rs)
        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (layer.rotation != 0f) canvas.rotate(layer.rotation)

        // Subtle dashed guide ray from light handle to object center
        shapeMaskGuidePaint.strokeWidth = 1.5f * invScale
        tempDash2[0] = 7f * invScale
        tempDash2[1] = 5f * invScale
        shapeMaskGuidePaint.pathEffect = DashPathEffect(tempDash2, 0f)
        shapeMaskGuidePaint.color = Color.argb(175, 251, 191, 36)
        canvas.drawLine(lx, ly, 0f, 0f, shapeMaskGuidePaint)
        shapeMaskGuidePaint.pathEffect = null

        val r = (if (activeDrag) 16f else 13f) * invScale
        // Rays around sun indicator
        lightRayPaint.strokeWidth = 1.8f * invScale
        val rayIn = r + 3.5f * invScale
        val rayOut = r + 7.5f * invScale
        for (i in 0 until 8) {
            val a = i * (PI / 4.0)
            val ca = cos(a).toFloat()
            val sa = sin(a).toFloat()
            canvas.drawLine(lx + ca * rayIn, ly + sa * rayIn, lx + ca * rayOut, ly + sa * rayOut, lightRayPaint)
        }

        canvas.drawCircle(lx, ly, r, gradHandleFillPaint)
        gradHandleRingPaint.strokeWidth = 1.8f * invScale
        gradHandleRingPaint.color = if (activeDrag) Color.parseColor("#2F6BFF") else Color.parseColor("#475569")
        canvas.drawCircle(lx, ly, r, gradHandleRingPaint)
        canvas.drawCircle(lx, ly, r * 0.52f, lightCorePaint)
        canvas.restore()
    }

    internal fun drawShaperStrokeOverlay(canvas: Canvas, points: List<PointF>, invScale: Float) {
        if (points.size < 2) return
        tempPath.reset()
        tempPath.moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) {
            tempPath.lineTo(points[i].x, points[i].y)
        }
        shapeMaskGuidePaint.color = Color.argb(95, 56, 189, 248)
        shapeMaskGuidePaint.strokeWidth = 10f * invScale
        shapeMaskGuidePaint.strokeCap = Paint.Cap.ROUND
        shapeMaskGuidePaint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(tempPath, shapeMaskGuidePaint)

        shapeMaskBorderPaint.color = Color.parseColor("#38BDF8")
        shapeMaskBorderPaint.strokeWidth = 3.2f * invScale
        shapeMaskBorderPaint.strokeCap = Paint.Cap.ROUND
        shapeMaskBorderPaint.strokeJoin = Paint.Join.ROUND
        canvas.drawPath(tempPath, shapeMaskBorderPaint)
    }
}
