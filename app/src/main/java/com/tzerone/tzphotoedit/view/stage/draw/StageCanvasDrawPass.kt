package com.tzerone.tzphotoedit.view

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.CropBounds
import com.tzerone.tzphotoedit.engine.CropHandle
import com.tzerone.tzphotoedit.engine.CropZoomMath
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.render.PerfTrace
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.SnapEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.view.stage.StageOverlayRenderer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode
import com.tzerone.tzphotoedit.view.CanvasStageView.CropTarget
import com.tzerone.tzphotoedit.view.CanvasStageView.DragMode
import com.tzerone.tzphotoedit.engine.renderProjectImpl
import com.tzerone.tzphotoedit.engine.previewingShapeMaskLayerId

internal fun CanvasStageView.onDrawImpl(canvas: Canvas) {
    PerfTrace.section("CanvasStage.onDraw") {
    canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), getWorkspaceDotsPaint())
    updateStageMetrics()

    val activeAb = project.activeArtboard()
    val canvasCropFullAb: ArtboardState?
    val renderProjectBase: ProjectState
    val bgOnlyProject: ProjectState?
    val layersProject: ProjectState?
    val prevCropAngle: Float

    if (toolMode == StageToolMode.CROP) {
        val angleKey = if (cropTarget == CropTarget.IMAGE_LAYER) straightenAngle else 0f
        if (
            cachedCropPreviewProj !== project ||
            cachedCropPreviewTarget != cropTarget ||
            cachedCropPreviewSelectedId != selectedLayerId ||
            cachedCropPreviewAngle != angleKey
        ) {
            val canvasCropMetrics = if (cropTarget == CropTarget.CANVAS) {
                getCanvasCropOriginMetrics(activeAb)
            } else null
            val fullAb = if (
                canvasCropMetrics != null &&
                activeAb.background.type == BackgroundType.IMAGE &&
                !activeAb.background.cropOriginalUri.isNullOrBlank()
            ) {
                val bg = activeAb.background
                val offX = canvasCropMetrics[0]
                val offY = canvasCropMetrics[1]
                val fullW = canvasCropMetrics[2]
                val fullH = canvasCropMetrics[3]
                val effImgRot = ((bg.imageRotation + bg.cropImageRotation) % 360 + 360) % 360
                activeAb.copy(
                    x = activeAb.x - offX,
                    y = activeAb.y - offY,
                    width = fullW.roundToInt().coerceAtLeast(1),
                    height = fullH.roundToInt().coerceAtLeast(1),
                    background = bg.copy(
                        imageUri = bg.cropOriginalUri,
                        flipH = bg.flipH xor bg.cropFlipH,
                        flipV = bg.flipV xor bg.cropFlipV,
                        imageRotation = effImgRot
                    )
                )
            } else null

            val baseProj = if (cropTarget == CropTarget.IMAGE_LAYER) {
                val selId = selectedLayerId
                val selImg = if (selId != null) project.layers.firstOrNull { it.id == selId } as? ImageLayer else null
                val origCropUri = selImg?.cropOriginalUri?.takeIf { it.isNotBlank() }
                if (selImg != null && origCropUri != null) {
                    val f = getImageCropOriginFrame(selImg)
                    val previewImg = selImg.copy(
                        uriString = origCropUri,
                        x = f[0],
                        y = f[1],
                        width = f[2],
                        height = f[3],
                        rotation = selImg.rotation + straightenAngle,
                        flipH = selImg.flipH xor selImg.cropFlipH,
                        flipV = selImg.flipV xor selImg.cropFlipV
                    )
                    project.copy(layers = project.layers.map { if (it.id == selImg.id) previewImg else it })
                } else project
            } else if (fullAb != null) {
                project.copy(
                    artboards = project.effectiveArtboards().map { if (it.id == activeAb.id) fullAb else it },
                    width = if (activeAb.id == project.activeArtboardId) fullAb.width else project.width,
                    height = if (activeAb.id == project.activeArtboardId) fullAb.height else project.height,
                    background = if (activeAb.id == project.activeArtboardId) fullAb.background else project.background
                )
            } else project

            val pAngle = if (fullAb != null) activeAb.background.cropStraightenAngle else 0f
            if (fullAb != null && abs(pAngle) > 0.01f) {
                val noBgActiveAb = fullAb.copy(background = BackgroundState(type = BackgroundType.TRANSPARENT))
                cachedCropBgOnlyProj = baseProj.copy(
                    width = fullAb.width,
                    height = fullAb.height,
                    background = fullAb.background
                )
                cachedCropLayersProj = baseProj.copy(
                    artboards = baseProj.effectiveArtboards().map { if (it.id == activeAb.id) noBgActiveAb else it },
                    background = if (activeAb.id == baseProj.activeArtboardId) noBgActiveAb.background else baseProj.background
                )
            } else {
                cachedCropBgOnlyProj = null
                cachedCropLayersProj = null
            }
            cachedCropFullAb = fullAb
            cachedCropCanvasMetrics = canvasCropMetrics
            cachedCropRenderBase = baseProj
            cachedCropPrevAngle = pAngle
            cachedCropPreviewProj = project
            cachedCropPreviewTarget = cropTarget
            cachedCropPreviewSelectedId = selectedLayerId
            cachedCropPreviewAngle = angleKey
        }
        canvasCropFullAb = cachedCropFullAb
        renderProjectBase = cachedCropRenderBase ?: project
        bgOnlyProject = cachedCropBgOnlyProj
        layersProject = cachedCropLayersProj
        prevCropAngle = cachedCropPrevAngle
    } else {
        if (cachedCropPreviewProj != null) {
            clearCropPreviewCache()
        }
        canvasCropFullAb = null
        renderProjectBase = project
        bgOnlyProject = null
        layersProject = null
        prevCropAngle = 0f
    }

    val allArtboards = project.effectiveArtboards()
    val renderArtboards = renderProjectBase.effectiveArtboards()
    val pw = activeAb.width.toFloat()
    val ph = activeAb.height.toFloat()
    canvas.save()
    canvas.translate(stageLeft, stageTop)
    canvas.save()
    canvas.scale(baseScale, baseScale)

    for (ab in renderArtboards) {
        val abW = ab.width.toFloat()
        val abH = ab.height.toFloat()
        val hasAbCorners = PixelLabRenderer.hasBgCornerRadius(ab.background, abW, abH)
        val isTransparentOrAlphaBg = ab.background.type == BackgroundType.TRANSPARENT ||
            ab.background.type == BackgroundType.IMAGE ||
            (ab.background.type == BackgroundType.COLOR && Color.alpha(ab.background.color) < 255)
        if (isTransparentOrAlphaBg) {
            canvas.save()
            canvas.translate(ab.x, ab.y)
            if ((ab.background.circular || hasAbCorners) &&
                PixelLabRenderer.buildArtboardClipPath(ab.background, abW, abH, tempPath, tempStageRect, tempStageRadii8)
            ) {
                canvas.clipPath(tempPath)
            }
            canvas.drawRect(0f, 0f, abW, abH, checkerPaint)
            canvas.restore()
        }
    }

    tempOverrideBitmaps.clear()
    tempOverrideSizes.clear()
    tempOverrideRotations.clear()
    if (
        toolMode == StageToolMode.CROP &&
        cropTarget == CropTarget.IMAGE_LAYER &&
        abs(straightenAngle) > 0.01f
    ) {
        val selId = selectedLayerId
        if (selId != null) {
            val imgLayer = project.layers.firstOrNull { it.id == selId } as? ImageLayer
            if (imgLayer != null && imgLayer.cropOriginalUri.isNullOrBlank()) {
                tempOverrideRotations[selId] = imgLayer.rotation + straightenAngle
            }
        }
    }
    val curWarpId = warpTargetLayerId
    val curCutoutId = cutoutTargetLayerId
    val curRetouchId = retouchTargetLayerId
    if (toolMode == StageToolMode.WARP && curWarpId != null) {
        warpSession?.let { sess ->
            tempOverrideBitmaps[curWarpId] = sess.workBmp
            tempOverrideSizes[curWarpId] = sess.paddedCanvasW to sess.paddedCanvasH
        }
    } else if (toolMode == StageToolMode.CUTOUT && curCutoutId != null) {
        cutoutSession?.let { sess ->
            tempOverrideBitmaps[curCutoutId] = sess.workBmp
        }
    } else if (toolMode == StageToolMode.RETOUCH && curRetouchId != null) {
        retouchSession?.let { sess ->
            tempOverrideBitmaps[curRetouchId] = sess.workBmp
        }
    }

    val excludedIds = if (toolMode == StageToolMode.SHAPE_BUILDER) {
        shapeBuilderSession?.participatingLayerIds ?: emptySet()
    } else {
        emptySet()
    }
    if (canvasCropFullAb != null && abs(prevCropAngle) > 0.01f && bgOnlyProject != null && layersProject != null) {
        val fullW = canvasCropFullAb.width.toFloat()
        val fullH = canvasCropFullAb.height.toFloat()
        val fullCx = canvasCropFullAb.x + fullW * 0.5f
        val fullCy = canvasCropFullAb.y + fullH * 0.5f
        canvas.save()
        canvas.translate(canvasCropFullAb.x, canvasCropFullAb.y)
        if (abs(straightenAngle) > 0.01f) {
            canvas.rotate(straightenAngle, fullW * 0.5f, fullH * 0.5f)
        }
        PixelLabRenderer.renderBackground(context, canvas, bgOnlyProject, fullW, fullH)
        canvas.restore()

        val deltaAngle = straightenAngle - prevCropAngle
        canvas.save()
        if (abs(deltaAngle) > 0.01f) {
            canvas.rotate(deltaAngle, fullCx, fullCy)
        }
        PixelLabRenderer.renderProjectImpl(
            context = context,
            canvas = canvas,
            project = layersProject,
            skipTransparentBg = false,
            clipToArtboard = false,
            overrideImageBitmaps = tempOverrideBitmaps,
            overrideImageSizes = tempOverrideSizes,
            overrideLayerRotations = tempOverrideRotations,
            useLayerCache = true,
            displayZoom = baseScale,
            excludedLayerIds = excludedIds
        )
        canvas.restore()
    } else {
        canvas.save()
        if (toolMode == StageToolMode.CROP && cropTarget == CropTarget.CANVAS && abs(straightenAngle) > 0.01f) {
            val rotAb = canvasCropFullAb ?: activeAb
            canvas.rotate(straightenAngle, rotAb.x + rotAb.width * 0.5f, rotAb.y + rotAb.height * 0.5f)
        }
        PixelLabRenderer.renderProjectImpl(
            context = context,
            canvas = canvas,
            project = renderProjectBase,
            skipTransparentBg = false,
            clipToArtboard = false,
            overrideImageBitmaps = tempOverrideBitmaps,
            overrideImageSizes = tempOverrideSizes,
            overrideLayerRotations = tempOverrideRotations,
            useLayerCache = true,
            displayZoom = baseScale,
            excludedLayerIds = excludedIds
        )
        canvas.restore()
    }

    if (toolMode == StageToolMode.DRAW || toolMode == StageToolMode.EYEDROPPER) {
        liveDrawBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            tempStageRect.set(
                liveDrawOriginX,
                liveDrawOriginY,
                liveDrawOriginX + liveDrawWorldW,
                liveDrawOriginY + liveDrawWorldH
            )
            canvas.drawBitmap(bmp, null, tempStageRect, null)
        }
    }

    val invScale = (1f / baseScale).coerceAtLeast(0.01f)
    val uiInvScale = invScale * uiDensityScale()

    for (ab in renderArtboards) {
        val abW = ab.width.toFloat()
        val abH = ab.height.toFloat()
        val hasAbCorners = PixelLabRenderer.hasBgCornerRadius(ab.background, abW, abH)
        if (ab.background.circular || hasAbCorners) {
            canvas.save()
            canvas.translate(ab.x, ab.y)
            if (PixelLabRenderer.buildArtboardClipPath(ab.background, abW, abH, tempPath, tempStageRect, tempStageRadii8)) {
                val prevW = stageBorderPaint.strokeWidth
                stageBorderPaint.strokeWidth = 1.5f * invScale
                canvas.drawPath(tempPath, stageBorderPaint)
                stageBorderPaint.strokeWidth = prevW
            }
            canvas.restore()
        }
    }

    overlayRenderer.drawArtboardFrames(
        canvas = canvas,
        artboards = allArtboards,
        activeArtboardId = activeAb.id,
        selectArtboardMode = toolMode == StageToolMode.SELECT_ARTBOARD,
        artboardTransformUnlocked = artboardTransformUnlocked,
        invScale = uiInvScale,
        activeArtboardCorner = activeArtboardCorner
    )

    if (grid.enabled) {
        canvas.save()
        canvas.translate(activeAb.x, activeAb.y)
        overlayRenderer.drawMixedGridOverlay(
            canvas = canvas,
            grid = grid,
            gridEditMode = gridEditMode,
            selectedGuideIsHorizontal = selectedGuideIsHorizontal,
            selectedGuideIndex = selectedGuideIndex,
            pw = pw,
            ph = ph,
            baseScale = baseScale,
            invScale = uiInvScale,
            drawLines = !advancedGridTool
        )
        canvas.restore()
    }

    if (activeSmartGuides.isNotEmpty()) {
        overlayRenderer.drawSmartGuidesOverlay(canvas, activeSmartGuides, uiInvScale)
    }
    if (activeSmartSpacingGuides.isNotEmpty()) {
        overlayRenderer.drawSmartSpacingOverlay(canvas, activeSmartSpacingGuides, uiInvScale, resources.displayMetrics.density)
    }

    val gMap = project.groupMap()
    val selected = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.shouldShowArtboardSelection(
            project.isLayerEffectivelyHidden(it, gMap),
            project.isLayerEffectivelyLocked(it, gMap)
        )
    }
    if (selected != null && (sizeSnapMatchedW || sizeSnapMatchedH)) {
        overlayRenderer.drawSizeSnapOverlay(
            canvas = canvas,
            activeLayer = selected,
            matchedW = sizeSnapMatchedW,
            matchedH = sizeSnapMatchedH,
            refWBounds = sizeSnapRefWBounds,
            refHBounds = sizeSnapRefHBounds,
            invScale = uiInvScale
        )
    }
    val sbSess = shapeBuilderSession
    if (toolMode == StageToolMode.SHAPE_BUILDER && sbSess != null) {
        overlayRenderer.drawShapeBuilderOverlay(canvas, sbSess, uiInvScale)
    } else if (toolMode == StageToolMode.SHAPER && shaperStrokePoints.size >= 2) {
        overlayRenderer.drawShaperStrokeOverlay(canvas, shaperStrokePoints, uiInvScale)
    } else if (toolMode == StageToolMode.SELECT_ARTBOARD) {
        // Active artboard frame + corner handles already rendered above
    } else if (toolMode == StageToolMode.CROP) {
        if (cropTarget == CropTarget.CANVAS) {
            val m = cachedCropCanvasMetrics ?: getCanvasCropOriginMetrics(activeAb)
            val offX = m[0]
            val offY = m[1]
            val fullW = m[2]
            val fullH = m[3]
            canvas.save()
            canvas.translate(activeAb.x - offX, activeAb.y - offY)
            overlayRenderer.drawCropOverlay(
                canvas,
                cropRect,
                fullW,
                fullH,
                uiInvScale,
                manualMode = cropManualMode,
                hasManualSelection = hasManualCropSelection || cropDraggingNewRect
            )
            canvas.restore()
        } else if (selected is ImageLayer) {
            val f = getImageCropOriginFrame(selected)
            val fx = f[0]
            val fy = f[1]
            val fw = f[2]
            val fh = f[3]
            canvas.save()
            canvas.translate(fx - fw * 0.5f, fy - fh * 0.5f)
            if (selected.rotation != 0f) {
                canvas.rotate(selected.rotation, fw * 0.5f, fh * 0.5f)
            }
            overlayRenderer.drawCropOverlay(
                canvas,
                cropRect,
                fw,
                fh,
                uiInvScale,
                manualMode = cropManualMode,
                hasManualSelection = hasManualCropSelection || cropDraggingNewRect
            )
            canvas.restore()
        }
    } else if (toolMode == StageToolMode.WARP && selected is ImageLayer) {
        overlayRenderer.drawWarpOverlay(canvas, selected, warpSession, warpMode, uiInvScale, visible = warpOverlayVisible)
    } else if (toolMode == StageToolMode.CUTOUT && selected is ImageLayer) {
        overlayRenderer.drawCutoutOverlay(
            canvas = canvas,
            layer = selected,
            cutoutSession = cutoutSession,
            cutoutMode = cutoutMode,
            cutoutPolyPts = cutoutPolyPts,
            cutoutDragStartBmp = cutoutDragStartBmp,
            cutoutDragCurBmp = cutoutDragCurBmp,
            invScale = uiInvScale,
            visible = cutoutOverlayVisible,
            antsPhase = cutoutAntsPhase,
            highContrastAnts = cutoutHighContrastAnts
        )
    } else if (toolMode == StageToolMode.RETOUCH && selected is ImageLayer) {
        overlayRenderer.drawRetouchOverlay(
            canvas = canvas,
            layer = selected,
            dirtyBmpRect = retouchDirtyBounds,
            bmpW = retouchSession?.w ?: 1,
            bmpH = retouchSession?.h ?: 1,
            visible = retouchOverlayVisible,
            invScale = uiInvScale
        )
    } else if (toolMode == StageToolMode.NORMAL && selectedLayerIds.size >= 2) {
        tempEffHiddenIds.clear()
        for (l in project.layers) {
            if (project.isLayerEffectivelyHidden(l, gMap)) {
                tempEffHiddenIds.add(l.id)
            }
        }
        overlayRenderer.drawMultiSelectionOverlay(
            canvas = canvas,
            layers = project.layers,
            selectedIds = selectedLayerIds,
            invScale = uiInvScale,
            previewRotationDeg = multiGroupPreviewRot,
            previewCenterX = if (dragMode == DragMode.MULTI_ROTATE || dragMode == DragMode.MULTI_RESIZE_CORNER) multiGroupCx else Float.NaN,
            previewCenterY = if (dragMode == DragMode.MULTI_ROTATE || dragMode == DragMode.MULTI_RESIZE_CORNER) multiGroupCy else Float.NaN,
            previewWidth = multiGroupActiveW,
            previewHeight = multiGroupActiveH,
            activeHandle = activeSelectionHandle,
            effectivelyHiddenIds = tempEffHiddenIds,
            snappedAngleDeg = if (dragMode == DragMode.MULTI_ROTATE) multiRotateSnappedDeg else null
        )
    } else if (selected != null) {
        val textExtraPad = 0f
        val singleRotBadge = if (dragMode == DragMode.ROTATE) singleRotateSnappedDeg else null
        when (toolMode) {
            StageToolMode.NORMAL -> overlayRenderer.drawSelectionOverlay(canvas, selected, uiInvScale, activeSelectionHandle, textExtraPad, singleRotBadge)
            StageToolMode.SHADOW_OFFSET -> overlayRenderer.drawSelectionOverlay(canvas, selected, uiInvScale, activeSelectionHandle, textExtraPad, singleRotBadge)
            StageToolMode.PERSPECTIVE -> overlayRenderer.drawPerspectiveOverlay(canvas, selected, uiInvScale)
            StageToolMode.MASK -> overlayRenderer.drawMaskOverlay(canvas, selected, uiInvScale)
            StageToolMode.SHAPE_MASK -> overlayRenderer.drawShapeMaskOverlay(
                canvas = canvas,
                layer = selected,
                invScale = uiInvScale,
                showRedPreviewTint = previewingShapeMaskLayerId == selected.id
            )
            StageToolMode.BEZIER -> when (selected) {
                is BezierLayer -> overlayRenderer.drawBezierOverlay(canvas, selected, activeVertexIndex, bezierActionMode, uiInvScale)
                is ShapeLayer -> overlayRenderer.drawShapeNodesOverlay(canvas, selected, activeShapeSubpathIdx, activeVertexIndex, uiInvScale)
                else -> Unit
            }
            StageToolMode.BITMAP_ERASER -> overlayRenderer.drawSelectionOverlay(canvas, selected, uiInvScale, activeSelectionHandle)
            StageToolMode.GRAD_CROP -> {
                val gc = when (selected) {
                    is TextLayer -> selected.gradientCrop
                    is ShapeLayer -> selected.gradientCrop
                    is ImageLayer -> selected.gradientCrop
                    else -> null
                }
                if (gc != null) {
                    overlayRenderer.drawGradCropOverlay(canvas, selected, gc, gradCropActiveHandle, uiInvScale)
                }
            }
            StageToolMode.REALISTIC_SHADOW -> {
                val rs = when (selected) {
                    is TextLayer -> selected.realisticShadow
                    is ShapeLayer -> selected.realisticShadow
                    is ImageLayer -> selected.realisticShadow
                    else -> null
                }
                if (rs != null && rs.enabled) {
                    overlayRenderer.drawRealisticShadowLightOverlay(canvas, selected, rs, realisticLightDragging, uiInvScale)
                }
            }
            else -> Unit
        }
    }

    val mRect = marqueeRect
    if (mRect != null && dragMode == DragMode.MARQUEE) {
        if (selectedLayerIds.size == 1) {
            val singleMarquee = project.layers.firstOrNull {
                it.id in selectedLayerIds && !project.isLayerEffectivelyHidden(it, gMap)
            }
            if (singleMarquee != null) {
                overlayRenderer.drawSelectionOverlay(canvas, singleMarquee, uiInvScale, LayerTransformMath.StageHandleHit.NONE)
            }
        }
        overlayRenderer.drawMarqueeOverlay(canvas, mRect, uiInvScale)
    }

    val showBrushCircle = (
        toolMode == StageToolMode.DRAW ||
        toolMode == StageToolMode.BITMAP_ERASER ||
        (toolMode == StageToolMode.WARP && warpMode == WarpEngine.WarpMode.BRUSH) ||
        toolMode == StageToolMode.RETOUCH ||
        (toolMode == StageToolMode.CUTOUT && (
            cutoutMode == CutoutEngine.CutoutMode.QUICK_SELECT ||
                cutoutMode == CutoutEngine.CutoutMode.BRUSH_ERASE ||
                cutoutMode == CutoutEngine.CutoutMode.BRUSH_RESTORE
            ))
    )
    val curBrushPt = brushIndicatorPt
    if (showBrushCircle && curBrushPt != null) {
        overlayRenderer.drawBrushIndicatorOverlay(
            canvas = canvas,
            pt = curBrushPt,
            toolMode = toolMode,
            warpSize = warpSize,
            retouchSize = retouchSize,
            cutoutBrushRadius = cutoutBrushRadius,
            brushConfig = if (toolMode == StageToolMode.BITMAP_ERASER) imageEraserConfig else brushConfig,
            brushPinLabel = brushPinLabel,
            density = resources.displayMetrics.density,
            invScale = invScale,
            warpStrength = warpStrength,
            retouchMode = retouchMode,
            retouchStrength = retouchStrength,
            retouchOpacity = retouchOpacity,
            cutoutMode = cutoutMode,
            cutoutHardness = cutoutBrushHardness,
            cutoutFeather = cutoutFeather
        )
    }

    canvas.restore()
    canvas.restore()

    overlayRenderer.drawArtboardTitlesScreenSpace(
        canvas = canvas,
        artboards = allArtboards,
        activeArtboardId = activeAb.id,
        stageLeft = stageLeft,
        stageTop = stageTop,
        baseScale = baseScale,
        viewWidth = width.toFloat(),
        viewHeight = height.toFloat(),
        density = resources.displayMetrics.density,
        isDarkTheme = isDarkTheme,
        outTitleHitRects = artboardTitleHitRects
    )

    if (toolMode == StageToolMode.EYEDROPPER && !eyedropperX.isNaN() && !eyedropperY.isNaN()) {
        val vx = stageLeft + eyedropperX * baseScale
        val vy = stageTop + eyedropperY * baseScale
        val snap = eyedropperBitmap
        if (snap != null && !snap.isRecycled) {
            val ix = (((eyedropperX - eyedropperWorldX) / eyedropperWorldW.coerceAtLeast(1f)) * (snap.width - 1)).roundToInt().coerceIn(0, snap.width - 1)
            val iy = (((eyedropperY - eyedropperWorldY) / eyedropperWorldH.coerceAtLeast(1f)) * (snap.height - 1)).roundToInt().coerceIn(0, snap.height - 1)
            loupeDrawer.drawLoupeWithCrosshair(
                canvas = canvas,
                viewWidth = width.toFloat(),
                viewHeight = height.toFloat(),
                bitmap = snap,
                sampleBmpX = ix,
                sampleBmpY = iy,
                touchX = vx,
                touchY = vy,
                sampledColor = eyedropperColor,
                showLoupe = eyedropperDragging,
                flipThresholdTopPx = 56f * resources.displayMetrics.density
            )
        } else {
            loupeDrawer.drawCrosshairOnly(canvas, vx, vy, eyedropperColor)
        }
    }
    if (toolMode == StageToolMode.CUTOUT && cutoutMode == CutoutEngine.CutoutMode.COLOR_RANGE && colorRangeLoupeActive) {
        val sess = cutoutSession
        if (sess != null && !sess.workBmp.isRecycled) {
            loupeDrawer.drawLoupeWithCrosshair(
                canvas = canvas,
                viewWidth = width.toFloat(),
                viewHeight = height.toFloat(),
                bitmap = sess.workBmp,
                sampleBmpX = colorRangeSampleBmpX,
                sampleBmpY = colorRangeSampleBmpY,
                touchX = colorRangeTouchViewX,
                touchY = colorRangeTouchViewY,
                sampledColor = colorRangeSampledColor,
                showLoupe = true,
                flipThresholdTopPx = 56f * resources.displayMetrics.density
            )
        }
    }
    if (isAutoBgRunning) {
        overlayRenderer.drawAutoBgLoadingOverlayScreenSpace(
            canvas = canvas,
            viewWidth = width.toFloat(),
            viewHeight = height.toFloat(),
            density = resources.displayMetrics.density
        )
        postInvalidateOnAnimation()
    }
    }
}

