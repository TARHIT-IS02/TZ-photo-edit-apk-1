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
import com.tzerone.tzphotoedit.view.CanvasStageView.DragMode
import com.tzerone.tzphotoedit.view.CanvasStageView.ShadowDragTarget
import com.tzerone.tzphotoedit.view.CanvasStageView.CropTarget

internal fun CanvasStageView.handleShapeBuilderTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sess = shapeBuilderSession ?: return
    val isCutMode = sess.mode == com.tzerone.tzphotoedit.engine.ShapeBuilderMode.CUT
    val invScale = (1f / baseScale).coerceAtLeast(0.01f)
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            sess.highlightedCellIds.clear()
            sess.dragTrailPoints.clear()
            sess.dragTrailPoints.add(px to py)
            sbLastProjX = px
            sbLastProjY = py
            if (!isCutMode) {
                sess.findCellAt(px, py, invScale)?.let { sess.highlightedCellIds.add(it.id) }
            }
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            val dx = px - sbLastProjX
            val dy = py - sbLastProjY
            val dist = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (isCutMode) {
                if (sess.cutStraightMode) {
                    if (sess.dragTrailPoints.size <= 1) {
                        sess.dragTrailPoints.add(px to py)
                    } else {
                        sess.dragTrailPoints[1] = px to py
                    }
                    invalidate()
                } else if (dist >= 2.5f) {
                    sess.dragTrailPoints.add(px to py)
                    sbLastProjX = px
                    sbLastProjY = py
                    invalidate()
                }
            } else {
                if (dist >= 0.25f) {
                    sess.dragTrailPoints.add(px to py)
                    for (hitCell in sess.findCellsAlongSegment(sbLastProjX, sbLastProjY, px, py, invScale)) {
                        sess.highlightedCellIds.add(hitCell.id)
                    }
                    sbLastProjX = px
                    sbLastProjY = py
                    invalidate()
                } else if (sess.highlightedCellIds.isEmpty()) {
                    sess.findCellAt(px, py, invScale)?.let { sess.highlightedCellIds.add(it.id) }
                }
            }
        }
        MotionEvent.ACTION_UP -> {
            val changed = if (isCutMode) {
                if (sess.cutStraightMode) {
                    if (sess.dragTrailPoints.size <= 1) {
                        sess.dragTrailPoints.add(px to py)
                    } else {
                        sess.dragTrailPoints[1] = px to py
                    }
                } else {
                    sess.dragTrailPoints.add(px to py)
                }
                sess.cutWithPolyline(sess.dragTrailPoints, straightLine = sess.cutStraightMode)
            } else {
                for (hitCell in sess.findCellsAlongSegment(sbLastProjX, sbLastProjY, px, py, invScale)) {
                    sess.highlightedCellIds.add(hitCell.id)
                }
                if (sess.highlightedCellIds.isEmpty()) {
                    sess.findCellAt(px, py, invScale)?.let { sess.highlightedCellIds.add(it.id) }
                }
                sess.commitGesture(sess.highlightedCellIds)
            }
            sess.highlightedCellIds.clear()
            sess.dragTrailPoints.clear()
            if (changed) {
                onShapeBuilderStateChanged?.invoke()
            }
            invalidate()
        }
        MotionEvent.ACTION_CANCEL -> {
            sess.highlightedCellIds.clear()
            sess.dragTrailPoints.clear()
            invalidate()
        }
    }
}

internal fun CanvasStageView.handleSelectArtboardTouchImpl(event: MotionEvent, px: Float, py: Float) {
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            dragSnapshotSent = false
            dragSlopPassed = false
            touchStartViewX = event.x
            touchStartViewY = event.y
            touchStartProjX = px
            touchStartProjY = py
            val activeAb = project.activeArtboard()
            if (!artboardTransformUnlocked) {
                // Artboard transform is locked by default; only allow selecting/switching artboards
                val hitAb = MultiSelectAndArtboardMath.findArtboardAt(project.effectiveArtboards(), px, py)
                if (hitAb != null && hitAb.id != activeAb.id) {
                    suppressNextAutoFit = true
                    onArtboardSelected?.invoke(hitAb.id)
                }
                activeArtboardDragId = null
                activeArtboardCorner = null
                dragMode = DragMode.NONE
                invalidate()
                return
            }
            val invScale = (1f / baseScale).coerceAtLeast(0.01f)
            val cornerHitRadius = max(32f * invScale * uiDensityScale(), 18f * invScale)
            val corner = MultiSelectAndArtboardMath.hitTestArtboardCorner(activeAb, px, py, cornerHitRadius)
            if (corner != null) {
                updateStageMetrics()
                artboardDragStageLeft = stageLeft
                artboardDragStageTop = stageTop
                artboardDragBaseScale = baseScale
                artboardDragFrozen = true
                activeArtboardDragId = activeAb.id
                activeArtboardCorner = corner
                origArtboardX = activeAb.x
                origArtboardY = activeAb.y
                origArtboardW = activeAb.width
                origArtboardH = activeAb.height
                dragMode = DragMode.RESIZE_ARTBOARD
                invalidate()
                return
            }
            val hitAb = MultiSelectAndArtboardMath.findArtboardAt(project.effectiveArtboards(), px, py)
            if (hitAb != null) {
                if (hitAb.id != activeAb.id) {
                    suppressNextAutoFit = true
                    onArtboardSelected?.invoke(hitAb.id)
                }
                updateStageMetrics()
                artboardDragStageLeft = stageLeft
                artboardDragStageTop = stageTop
                artboardDragBaseScale = baseScale
                artboardDragFrozen = true
                activeArtboardDragId = hitAb.id
                activeArtboardContainedIds = MultiSelectAndArtboardMath.findContainedLayerIds(hitAb, project.layers)
                activeArtboardCorner = null
                origArtboardX = hitAb.x
                origArtboardY = hitAb.y
                origArtboardW = hitAb.width
                origArtboardH = hitAb.height
                dragMode = DragMode.MOVE_ARTBOARD
            } else {
                activeArtboardDragId = null
                activeArtboardContainedIds = null
                activeArtboardCorner = null
                dragMode = DragMode.NONE
            }
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            if (!artboardTransformUnlocked) return
            val abId = activeArtboardDragId ?: return
            if (dragMode != DragMode.MOVE_ARTBOARD && dragMode != DragMode.RESIZE_ARTBOARD) return
            if (!dragSlopPassed) {
                if (hypot(event.x - touchStartViewX, event.y - touchStartViewY) < dpPx(5f)) {
                    return
                }
                dragSlopPassed = true
            }
            if (!dragSnapshotSent) {
                dragSnapshotSent = true
                RenderCacheManager.setInteractiveDrag(true)
                onBeforeTransform?.invoke()
            }
            val allAbs = project.effectiveArtboards()
            val thresholdW = (24f / baseScale.coerceAtLeast(0.25f)).coerceIn(8f, 96f)
            if (dragMode == DragMode.RESIZE_ARTBOARD) {
                val corner = activeArtboardCorner ?: return
                if (grid.artboardSnap && allAbs.size > 1) {
                    val snapRes = MultiSelectAndArtboardMath.computeArtboardResizeSnap(
                        resizedId = abId,
                        origX = origArtboardX,
                        origY = origArtboardY,
                        origW = origArtboardW,
                        origH = origArtboardH,
                        corner = corner,
                        worldX = px,
                        worldY = py,
                        allArtboards = allAbs,
                        thresholdWorld = thresholdW
                    )
                    val guides = ArrayList<LayerTransformMath.SmartGuideLine>(2)
                    snapRes.guideX?.let { gx ->
                        guides.add(
                            LayerTransformMath.SmartGuideLine(
                                isHorizontal = false,
                                coord = gx,
                                startSpan = snapRes.y - 120f,
                                endSpan = snapRes.y + snapRes.height + 120f,
                                isCanvasOrCenter = snapRes.matchedWidth
                            )
                        )
                    }
                    snapRes.guideY?.let { gy ->
                        guides.add(
                            LayerTransformMath.SmartGuideLine(
                                isHorizontal = true,
                                coord = gy,
                                startSpan = snapRes.x - 120f,
                                endSpan = snapRes.x + snapRes.width + 120f,
                                isCanvasOrCenter = snapRes.matchedHeight
                            )
                        )
                    }
                    activeSmartGuides = guides
                    onArtboardBoundsChanged?.invoke(abId, snapRes.x, snapRes.y, snapRes.width, snapRes.height)
                } else {
                    activeSmartGuides = emptyList()
                    activeSmartSpacingGuides = emptyList()
                    val nextBounds = MultiSelectAndArtboardMath.resizeArtboardBounds(
                        origX = origArtboardX,
                        origY = origArtboardY,
                        origW = origArtboardW,
                        origH = origArtboardH,
                        corner = corner,
                        worldX = px,
                        worldY = py
                    )
                    onArtboardBoundsChanged?.invoke(abId, nextBounds.x, nextBounds.y, nextBounds.width, nextBounds.height)
                }
            } else {
                val rawX = origArtboardX + (px - touchStartProjX)
                val rawY = origArtboardY + (py - touchStartProjY)
                if (grid.artboardSnap && allAbs.size > 1) {
                    val snap = MultiSelectAndArtboardMath.computeArtboardSnapDelta(
                        draggedId = abId,
                        rawX = rawX,
                        rawY = rawY,
                        draggedW = origArtboardW,
                        draggedH = origArtboardH,
                        allArtboards = allAbs,
                        thresholdWorld = thresholdW
                    )
                    val guides = ArrayList<LayerTransformMath.SmartGuideLine>(2)
                    snap.guideX?.let { gx ->
                        guides.add(
                            LayerTransformMath.SmartGuideLine(
                                isHorizontal = false,
                                coord = gx,
                                startSpan = snap.snappedY - 120f,
                                endSpan = snap.snappedY + origArtboardH + 120f,
                                isCanvasOrCenter = true
                            )
                        )
                    }
                    snap.guideY?.let { gy ->
                        guides.add(
                            LayerTransformMath.SmartGuideLine(
                                isHorizontal = true,
                                coord = gy,
                                startSpan = snap.snappedX - 120f,
                                endSpan = snap.snappedX + origArtboardW + 120f,
                                isCanvasOrCenter = true
                            )
                        )
                    }
                    activeSmartGuides = guides
                    onArtboardMoved?.invoke(abId, snap.snappedX, snap.snappedY, activeArtboardContainedIds)
                } else {
                    activeSmartGuides = emptyList()
                    activeSmartSpacingGuides = emptyList()
                    onArtboardMoved?.invoke(abId, rawX, rawY, activeArtboardContainedIds)
                }
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            activeSmartGuides = emptyList()
            activeSmartSpacingGuides = emptyList()
            reconcilePanAfterArtboardDrag()
            if (dragSnapshotSent) {
                RenderCacheManager.setInteractiveDrag(false)
                onTransformEnd?.invoke()
            }
            dragSnapshotSent = false
            dragSlopPassed = false
            dragMode = DragMode.NONE
            activeArtboardDragId = null
            activeArtboardContainedIds = null
            activeArtboardCorner = null
            notifyViewportOrGridChanged()
            invalidate()
        }
    }
}

internal fun CanvasStageView.handleShadowOffsetTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull { it.id == selectedLayerId && !it.hidden && !it.locked } ?: return
    if (shadowDragTarget == ShadowDragTarget.NONE) return
    val curShadow = when (shadowDragTarget) {
        ShadowDragTarget.DROP_SHADOW -> when (sel) {
            is TextLayer -> sel.shadow
            is ShapeLayer -> sel.shadow
            is BezierLayer -> sel.shadow
            is ArrowLayer -> sel.shadow
            is ImageLayer -> sel.shadow
            else -> return
        }
        ShadowDragTarget.INNER_SHADOW -> when (sel) {
            is TextLayer -> sel.innerShadow
            is ShapeLayer -> sel.innerShadow
            is ImageLayer -> sel.innerShadow
            else -> return
        }
        ShadowDragTarget.NONE -> return
    }
    if (!curShadow.enabled) return

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            touchStartProjX = px
            touchStartProjY = py
            shadowOrigOffsetX = curShadow.offsetX
            shadowOrigOffsetY = curShadow.offsetY
            shadowDragging = true
            RenderCacheManager.setInteractiveDrag(true)
        }
        MotionEvent.ACTION_MOVE -> {
            if (!shadowDragging) return
            val dx = px - touchStartProjX
            val dy = py - touchStartProjY
            val rad = -sel.rotation * PI / 180.0
            val localDx = (dx * cos(rad) - dy * sin(rad)).toFloat()
            val localDy = (dx * sin(rad) + dy * cos(rad)).toFloat()
            val nextOx = (shadowOrigOffsetX + localDx).coerceIn(-500f, 500f)
            val nextOy = (shadowOrigOffsetY + localDy).coerceIn(-500f, 500f)
            val nextShadow = curShadow.copy(enabled = true, offsetX = nextOx, offsetY = nextOy)
            val updated = when (shadowDragTarget) {
                ShadowDragTarget.DROP_SHADOW -> when (sel) {
                    is TextLayer -> sel.copy(shadow = nextShadow)
                    is ShapeLayer -> sel.copy(shadow = nextShadow)
                    is BezierLayer -> sel.copy(shadow = nextShadow)
                    is ArrowLayer -> sel.copy(shadow = nextShadow)
                    is ImageLayer -> sel.copy(shadow = nextShadow)
                    else -> sel
                }
                ShadowDragTarget.INNER_SHADOW -> when (sel) {
                    is TextLayer -> sel.copy(innerShadow = nextShadow)
                    is ShapeLayer -> sel.copy(innerShadow = nextShadow)
                    is ImageLayer -> sel.copy(innerShadow = nextShadow)
                    else -> sel
                }
                ShadowDragTarget.NONE -> sel
            }
            onLayerTransform?.invoke(updated)
            onShadowOffsetChanged?.invoke(nextOx, nextOy)
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            shadowDragging = false
            RenderCacheManager.setInteractiveDrag(false)
        }
    }
}

internal fun CanvasStageView.handleCropTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val (cx, cy) = if (cropTarget == CropTarget.IMAGE_LAYER) {
        val sel = project.layers.firstOrNull {
            it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
        } as? ImageLayer ?: return
        val f = getImageCropOriginFrame(sel)
        val dx = px - f[0]
        val dy = py - f[1]
        val rad = -sel.rotation * PI / 180.0
        val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
        val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
        (lx + f[2] * 0.5f) to (ly + f[3] * 0.5f)
    } else {
        val ab = project.activeArtboard()
        val m = getCanvasCropOriginMetrics(ab)
        (px - (ab.x - m[0])) to (py - (ab.y - m[1]))
    }
    val (imgW, imgH) = getCropImageDimensions()
    val invScale = (1f / baseScale).coerceAtLeast(0.01f)
    val hitRadius = max(34f * invScale * uiDensityScale(), 12f * invScale)

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            val bounds = CropBounds(cropRect.left, cropRect.top, cropRect.right, cropRect.bottom)
            val hit = if (!cropManualMode || hasManualCropSelection) {
                CropZoomMath.hitCropHandle(bounds, cx, cy, hitRadius)
            } else {
                CropHandle.NONE
            }
            if (hit != CropHandle.NONE) {
                activeCropHandle = hit
                cropDraggingNewRect = false
                cropDragStartX = cx
                cropDragStartY = cy
                cropRectStart = bounds
            } else if (cropManualMode) {
                activeCropHandle = CropHandle.NONE
                cropDraggingNewRect = true
                cropDragStartX = cx.coerceIn(0f, imgW)
                cropDragStartY = cy.coerceIn(0f, imgH)
            } else {
                activeCropHandle = CropHandle.NONE
                cropDraggingNewRect = false
            }
        }
        MotionEvent.ACTION_MOVE -> {
            if (cropDraggingNewRect) {
                val next = CropZoomMath.marqueeSelectionRect(
                    startX = cropDragStartX,
                    startY = cropDragStartY,
                    curX = cx,
                    curY = cy,
                    imageW = imgW,
                    imageH = imgH,
                    minSize = 2f
                )
                cropRect.set(next.left, next.top, next.right, next.bottom)
                hasManualCropSelection = true
                invalidate()
            } else if (activeCropHandle != CropHandle.NONE) {
                val next = CropZoomMath.resizeCrop(
                    handle = activeCropHandle,
                    dx = cx - cropDragStartX,
                    dy = cy - cropDragStartY,
                    start = cropRectStart,
                    imageW = imgW,
                    imageH = imgH,
                    aspectRatio = cropAspectRatio,
                    minSize = 8f
                )
                cropRect.set(next.left, next.top, next.right, next.bottom)
                invalidate()
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            if (cropDraggingNewRect) {
                if (abs(cx - cropDragStartX) < 6f && abs(cy - cropDragStartY) < 6f) {
                    cropRect.set(0f, 0f, imgW, imgH)
                    hasManualCropSelection = false
                } else {
                    val finalized = CropZoomMath.marqueeSelectionRect(
                        startX = cropDragStartX,
                        startY = cropDragStartY,
                        curX = cx,
                        curY = cy,
                        imageW = imgW,
                        imageH = imgH,
                        minSize = 8f
                    )
                    cropRect.set(finalized.left, finalized.top, finalized.right, finalized.bottom)
                    hasManualCropSelection = true
                }
                cropDraggingNewRect = false
                invalidate()
            }
            activeCropHandle = CropHandle.NONE
        }
    }
}

internal fun CanvasStageView.handleFreehandDrawImpl(event: MotionEvent, px: Float, py: Float) {
    if (gestureActive || gestureWaitingAllUp || event.pointerCount > 1) return
    val preset = BrushEngine.presetOf(brushConfig.presetId)
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            onDrawingActiveChanged?.invoke(true)
            activeDrawPoints.clear()
            activeDrawPoints.add(DrawPoint(px, py))
            drawLastPt = DrawPoint(px, py)
            brushIndicatorPt = null
            brushPinLabel = null
            currentStrokeSeed = liveDrawStampCounter
            val bmp = ensureLiveDrawBitmap(px, py)
            if (bmp != null && !bmp.isRecycled) {
                val c = Canvas(bmp)
                c.save()
                c.scale(liveDrawScale, liveDrawScale)
                c.translate(-liveDrawOriginX, -liveDrawOriginY)
                liveDrawStampCounter = BrushEngine.stampSegment(
                    canvas = c,
                    preset = preset,
                    diameter = brushConfig.width,
                    hardness = brushConfig.hardness,
                    color = brushConfig.color,
                    opacityPct = brushConfig.opacity,
                    flowPct = brushConfig.flow,
                    eraser = brushConfig.eraser,
                    x0 = px,
                    y0 = py,
                    x1 = px,
                    y1 = py,
                    stampCounterStart = liveDrawStampCounter
                )
                c.restore()
            }
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            if (activeDrawPoints.isEmpty()) return
            val prev = drawLastPt ?: DrawPoint(px, py)
            activeDrawPoints.add(DrawPoint(px, py))
            drawLastPt = DrawPoint(px, py)
            brushIndicatorPt = null
            val bmp = ensureLiveDrawBitmap(px, py)
            if (bmp != null && !bmp.isRecycled) {
                val c = Canvas(bmp)
                c.save()
                c.scale(liveDrawScale, liveDrawScale)
                c.translate(-liveDrawOriginX, -liveDrawOriginY)
                liveDrawStampCounter = BrushEngine.stampSegment(
                    canvas = c,
                    preset = preset,
                    diameter = brushConfig.width,
                    hardness = brushConfig.hardness,
                    color = brushConfig.color,
                    opacityPct = brushConfig.opacity,
                    flowPct = brushConfig.flow,
                    eraser = brushConfig.eraser,
                    x0 = prev.x,
                    y0 = prev.y,
                    x1 = px,
                    y1 = py,
                    stampCounterStart = liveDrawStampCounter
                )
                c.restore()
            }
            invalidate()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            onDrawingActiveChanged?.invoke(false)
            if (activeDrawPoints.isNotEmpty()) {
                pendingStrokes.add(
                    DrawingStroke(
                        points = activeDrawPoints.toList(),
                        color = brushConfig.color,
                        width = brushConfig.width,
                        blur = brushConfig.blur,
                        dashed = brushConfig.dashed,
                        neon = brushConfig.neon,
                        fill = brushConfig.fill,
                        eraser = brushConfig.eraser,
                        presetId = brushConfig.presetId,
                        hardness = brushConfig.hardness,
                        opacity = brushConfig.opacity,
                        flow = brushConfig.flow,
                        seed = currentStrokeSeed
                    )
                )
                activeDrawPoints.clear()
                onDrawStrokeCountChanged?.invoke(pendingStrokes.size)
            }
            drawLastPt = null
            brushIndicatorPt = null
            invalidate()
        }
    }
}

internal fun CanvasStageView.handleWarpTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull { it.id == warpTargetLayerId } as? ImageLayer ?: return
    val sess = warpSession ?: return
    val work = sess.workBmp
    val bw = work.width.coerceAtLeast(1).toFloat()
    val bh = work.height.coerceAtLeast(1).toFloat()

    // Map canvas (px, py) into expanded padded bitmap coordinates
    val dx = px - sel.x
    val dy = py - sel.y
    val rad = -sel.rotation * PI / 180.0
    val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
    val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
    val nx = (lx / sess.paddedCanvasW.coerceAtLeast(1f)) + 0.5f
    val ny = (ly / sess.paddedCanvasH.coerceAtLeast(1f)) + 0.5f
    val u = if (sel.flipH) 1f - nx else nx
    val v = if (sel.flipV) 1f - ny else ny
    val bx = u * bw
    val by = v * bh

    if (warpMode == WarpEngine.WarpMode.BRUSH) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                RenderCacheManager.setInteractiveDrag(true)
                warpLastBmpPt = PointF(bx, by)
                brushPinLabel = null
                brushIndicatorPt = DrawPoint(px, py)
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val last = warpLastBmpPt ?: PointF(bx, by)
                val bmpRadius = max(4f, (warpSize * 0.5f) * (bw / sess.paddedCanvasW.coerceAtLeast(1f)))
                WarpEngine.warpBrushSegment(sess, last.x, last.y, bx, by, bmpRadius, warpStrength, interactive = true)
                warpLastBmpPt = PointF(bx, by)
                brushPinLabel = null
                brushIndicatorPt = DrawPoint(px, py)
                warpHasChanges = true
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                RenderCacheManager.setInteractiveDrag(false)
                warpLastBmpPt = null
                brushIndicatorPt = null
                invalidate()
                if (sess.needsBicubicRefine) {
                    val gen = warpJobGen.get()
                    RenderCacheManager.renderExecutor.execute {
                        try {
                            if (warpJobGen.get() == gen && warpSession === sess && !sess.workBmp.isRecycled) {
                                WarpEngine.refineDirtyRegionBicubic(sess)
                                RenderCacheManager.postMain { invalidate() }
                            }
                        } catch (_: Throwable) {}
                    }
                }
            }
        }
    } else {
        val pts = sess.gridPts
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitThresh = max(42f / baseScale, 32f) * (bw / sess.paddedCanvasW.coerceAtLeast(1f))
                var bestIdx = -1
                var bestDist = hitThresh
                for (i in pts.indices) {
                    val d = hypot(pts[i].x - bx, pts[i].y - by)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                warpActiveVertex = bestIdx
                if (bestIdx >= 0) {
                    RenderCacheManager.setInteractiveDrag(true)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (warpActiveVertex in pts.indices) {
                    pts[warpActiveVertex].set(bx.coerceIn(0f, bw), by.coerceIn(0f, bh))
                    WarpEngine.renderPaperMesh(sess.paperSrcBmp, work, pts, subPerCell = 5)
                    sess.paperModified = true
                    sess.lastActiveMode = WarpEngine.WarpMode.PAPER
                    warpHasChanges = true
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                RenderCacheManager.setInteractiveDrag(false)
                if (warpActiveVertex in pts.indices && sess.paperModified && !work.isRecycled) {
                    WarpEngine.renderPaperMesh(sess.paperSrcBmp, work, pts, subPerCell = 8)
                    invalidate()
                }
                warpActiveVertex = -1
            }
        }
    }
}

