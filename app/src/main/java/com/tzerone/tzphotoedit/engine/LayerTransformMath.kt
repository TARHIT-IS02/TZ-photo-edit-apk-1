package com.tzerone.tzphotoedit.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

object LayerTransformMath {

    enum class AlignTarget {
        LEFT, CENTER_H, RIGHT, TOP, CENTER_V, BOTTOM
    }

    fun rotatedHalfExtents(width: Float, height: Float, rotationDeg: Float): Pair<Float, Float> {
        val rad = Math.toRadians(rotationDeg.toDouble())
        val cosA = abs(cos(rad)).toFloat()
        val sinA = abs(sin(rad)).toFloat()
        val halfW = (abs(width) * cosA + abs(height) * sinA) / 2f
        val halfH = (abs(width) * sinA + abs(height) * cosA) / 2f
        return halfW to halfH
    }

    fun alignLayerToCanvasBounds(
        curX: Float,
        curY: Float,
        width: Float,
        height: Float,
        rotationDeg: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        target: AlignTarget
    ): Pair<Float, Float> {
        val (halfW, halfH) = rotatedHalfExtents(width, height, rotationDeg)
        val cw = canvasWidth.toFloat()
        val ch = canvasHeight.toFloat()
        return when (target) {
            AlignTarget.LEFT -> halfW to curY
            AlignTarget.CENTER_H -> (cw / 2f) to curY
            AlignTarget.RIGHT -> (cw - halfW) to curY
            AlignTarget.TOP -> curX to halfH
            AlignTarget.CENTER_V -> curX to (ch / 2f)
            AlignTarget.BOTTOM -> curX to (ch - halfH)
        }
    }

    data class RelativeSizeResult(
        val widthPx: Float,
        val heightPx: Float,
        val widthPct: Int,
        val heightPct: Int
    )

    fun resizeFromWidthPct(
        widthPct: Int,
        curHeightPx: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        maintainRatio: Boolean,
        lockedAspect: Float,
        maxPct: Int = 300
    ): RelativeSizeResult {
        val cw = canvasWidth.coerceAtLeast(1).toFloat()
        val ch = canvasHeight.coerceAtLeast(1).toFloat()
        val clampedW = widthPct.coerceIn(1, maxPct)
        val newW = (cw * (clampedW / 100f)).coerceAtLeast(1f)
        val newH = if (maintainRatio) {
            (newW / lockedAspect.coerceAtLeast(0.01f)).coerceAtLeast(1f)
        } else {
            curHeightPx.coerceAtLeast(1f)
        }
        val newHPct = ((newH / ch) * 100f).roundToInt().coerceIn(1, maxPct)
        return RelativeSizeResult(newW, newH, clampedW, newHPct)
    }

    fun resizeFromHeightPct(
        heightPct: Int,
        curWidthPx: Float,
        canvasWidth: Int,
        canvasHeight: Int,
        maintainRatio: Boolean,
        lockedAspect: Float,
        maxPct: Int = 300
    ): RelativeSizeResult {
        val cw = canvasWidth.coerceAtLeast(1).toFloat()
        val ch = canvasHeight.coerceAtLeast(1).toFloat()
        val clampedH = heightPct.coerceIn(1, maxPct)
        val newH = (ch * (clampedH / 100f)).coerceAtLeast(1f)
        val newW = if (maintainRatio) {
            (newH * lockedAspect.coerceAtLeast(0.01f)).coerceAtLeast(1f)
        } else {
            curWidthPx.coerceAtLeast(1f)
        }
        val newWPct = ((newW / cw) * 100f).roundToInt().coerceIn(1, maxPct)
        return RelativeSizeResult(newW, newH, newWPct, clampedH)
    }

    val ROTATE_3D_SNAP_TARGETS = floatArrayOf(
        -360f, -315f, -270f, -240f, -225f, -180f, -135f, -120f, -90f, -45f,
        0f,
        45f, 90f, 120f, 135f, 180f, 225f, 240f, 270f, 315f, 360f
    )

    fun snapAngleMagnetic(
        deg: Float,
        targets: FloatArray = ROTATE_3D_SNAP_TARGETS,
        thresholdDeg: Float = 4f
    ): Float {
        var bestTarget = deg
        var bestDist = thresholdDeg
        for (target in targets) {
            val d = abs(deg - target)
            if (d <= bestDist) {
                bestDist = d
                bestTarget = target
            }
        }
        return bestTarget
    }

    val ROTATE_45_SNAP_TARGETS = floatArrayOf(
        -180f, -135f, -90f, -45f, 0f, 45f, 90f, 135f, 180f
    )

    data class RotationSnapResult(
        val angleDeg: Float,
        val snapped: Boolean,
        val snappedDisplayDeg: Float? = null
    )

    fun normalizeSignedRotationDeg(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return if (d == -0f) 0f else d
    }

    /**
     * Smooth magnetic 45-degree rotation snapping (`0°, ±45°, ±90°, ±135°, ±180°`).
     * - Within [lockThresholdDeg]: snaps crisply to the target increment (`snapped = true`).
     * - Between [lockThresholdDeg] and [pullThresholdDeg]: eases smoothly with a C1-continuous
     *   smoothstep curve so entering and leaving a snap point feels fluid with zero jump.
     * - Outside [pullThresholdDeg]: returns the normalized raw angle 1:1 for free rotation.
     */
    fun snapRotationAngle45(
        rawAngleDeg: Float,
        snapEnabled: Boolean = true,
        lockThresholdDeg: Float = 5.0f,
        pullThresholdDeg: Float = 9.0f
    ): RotationSnapResult {
        val norm = normalizeSignedRotationDeg(rawAngleDeg)
        if (!snapEnabled) {
            return RotationSnapResult(norm, snapped = false, snappedDisplayDeg = null)
        }
        val lock = lockThresholdDeg.coerceAtLeast(0.1f)
        val pull = maxOf(pullThresholdDeg, lock)

        var bestTarget = norm
        var bestSignedDiff = 0f
        var bestAbsDist = Float.MAX_VALUE
        for (target in ROTATE_45_SNAP_TARGETS) {
            var diff = norm - target
            while (diff > 180f) diff -= 360f
            while (diff <= -180f) diff += 360f
            val ad = abs(diff)
            val preferTie = abs(ad - bestAbsDist) < 0.001f &&
                ((norm < 0f && target == -180f) || (norm >= 0f && target == 180f))
            if (ad < bestAbsDist - 0.001f || preferTie) {
                bestAbsDist = ad
                bestTarget = target
                bestSignedDiff = diff
            }
        }

        if (bestAbsDist <= lock) {
            val snappedAngle = if (bestTarget == -0f) 0f else bestTarget
            return RotationSnapResult(
                angleDeg = snappedAngle,
                snapped = true,
                snappedDisplayDeg = snappedAngle
            )
        }
        if (pull > lock && bestAbsDist < pull) {
            val u = ((bestAbsDist - lock) / (pull - lock)).coerceIn(0f, 1f)
            val smooth = u * u * (3f - 2f * u)
            val eased = normalizeSignedRotationDeg(bestTarget + bestSignedDiff * smooth)
            return RotationSnapResult(
                angleDeg = eased,
                snapped = false,
                snappedDisplayDeg = null
            )
        }
        return RotationSnapResult(norm, snapped = false, snappedDisplayDeg = null)
    }

    enum class StageHandleHit {
        NONE, RESIZE_CORNER, RESIZE_LEFT, RESIZE_RIGHT, RESIZE_TOP, RESIZE_BOTTOM, ROTATE
    }

    data class LocalBoxBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = (right - left).coerceAtLeast(1f)
        val height: Float get() = (bottom - top).coerceAtLeast(1f)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    fun computeLayerLocalVisualBounds(
        layer: com.tzerone.tzphotoedit.model.CanvasLayer,
        extraBoxPadPx: Float = 0f
    ): LocalBoxBounds {
        val hw = layer.width / 2f + extraBoxPadPx
        val hh = layer.height / 2f + extraBoxPadPx
        var boxL = -hw
        var boxT = -hh
        var boxR = hw
        var boxB = hh

        val perspEnabled = when (layer) {
            is com.tzerone.tzphotoedit.model.TextLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
            is com.tzerone.tzphotoedit.model.ShapeLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
            is com.tzerone.tzphotoedit.model.ImageLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
            else -> false
        }
        if (perspEnabled) {
            val pts = when (layer) {
                is com.tzerone.tzphotoedit.model.TextLayer -> layer.perspectivePoints
                is com.tzerone.tzphotoedit.model.ShapeLayer -> layer.perspectivePoints
                is com.tzerone.tzphotoedit.model.ImageLayer -> layer.perspectivePoints
                else -> emptyList()
            }
            if (pts.size == 4) {
                val lw = layer.width.coerceAtLeast(1f)
                val lh = layer.height.coerceAtLeast(1f)
                var pMinX = Float.MAX_VALUE
                var pMinY = Float.MAX_VALUE
                var pMaxX = -Float.MAX_VALUE
                var pMaxY = -Float.MAX_VALUE
                for (pt in pts) {
                    val lx = (pt.x - 0.5f) * lw
                    val ly = (pt.y - 0.5f) * lh
                    if (lx < pMinX) pMinX = lx
                    if (ly < pMinY) pMinY = ly
                    if (lx > pMaxX) pMaxX = lx
                    if (ly > pMaxY) pMaxY = ly
                }
                if (pMaxX > pMinX + 1f && pMaxY > pMinY + 1f) {
                    boxL = pMinX
                    boxT = pMinY
                    boxR = pMaxX
                    boxB = pMaxY
                }
            }
        }

        val activeShapeMask = when (layer) {
            is com.tzerone.tzphotoedit.model.TextLayer -> layer.shapeMask
            is com.tzerone.tzphotoedit.model.ShapeLayer -> layer.shapeMask
            is com.tzerone.tzphotoedit.model.ImageLayer -> layer.shapeMask
            else -> null
        }
        if (activeShapeMask != null &&
            activeShapeMask.enabled &&
            !activeShapeMask.invert &&
            activeShapeMask.shape == com.tzerone.tzphotoedit.model.MaskOverlayShape.RECTANGLE
        ) {
            val lw = layer.width.coerceAtLeast(1f)
            val lh = layer.height.coerceAtLeast(1f)
            val mCx = (activeShapeMask.centerX - 0.5f) * lw
            val mCy = (activeShapeMask.centerY - 0.5f) * lh
            val mHw = (activeShapeMask.widthRatio * lw * 0.5f).coerceAtLeast(1f)
            val mHh = (activeShapeMask.heightRatio * lh * 0.5f).coerceAtLeast(1f)
            boxL = maxOf(-hw, mCx - mHw)
            boxT = maxOf(-hh, mCy - mHh)
            boxR = minOf(hw, mCx + mHw)
            boxB = minOf(hh, mCy + mHh)
            if (boxR <= boxL + 1f || boxB <= boxT + 1f) {
                boxL = -hw; boxT = -hh; boxR = hw; boxB = hh
            }
        }

        val activePad = when (layer) {
            is com.tzerone.tzphotoedit.model.TextLayer -> layer.boxPadding
            is com.tzerone.tzphotoedit.model.ShapeLayer -> layer.boxPadding
            is com.tzerone.tzphotoedit.model.ImageLayer -> layer.boxPadding
            else -> null
        }
        if (activePad != null && activePad.hasPadding()) {
            boxL -= activePad.left.coerceAtLeast(0f)
            boxT -= activePad.top.coerceAtLeast(0f)
            boxR += activePad.right.coerceAtLeast(0f)
            boxB += activePad.bottom.coerceAtLeast(0f)
        }
        return LocalBoxBounds(boxL, boxT, boxR, boxB)
    }

    fun resolveSelectionHandleHit(
        isTextLayer: Boolean,
        localX: Float,
        localY: Float,
        boxBounds: LocalBoxBounds,
        baseScale: Float,
        densityScale: Float = 1f
    ): StageHandleHit {
        return resolveSelectionHandleHit(
            isTextLayer = isTextLayer,
            localX = localX - boxBounds.centerX,
            localY = localY - boxBounds.centerY,
            layerWidth = boxBounds.width,
            layerHeight = boxBounds.height,
            baseScale = baseScale,
            densityScale = densityScale
        )
    }

    fun scalePaddingConfig(
        pad: com.tzerone.tzphotoedit.model.LayerPaddingConfig,
        scaleX: Float,
        scaleY: Float
    ): com.tzerone.tzphotoedit.model.LayerPaddingConfig {
        if (!pad.hasPadding()) return pad
        val sx = scaleX.coerceAtLeast(0.001f)
        val sy = scaleY.coerceAtLeast(0.001f)
        return pad.copy(
            top = (pad.top * sy).coerceIn(0f, 800f),
            bottom = (pad.bottom * sy).coerceIn(0f, 800f),
            left = (pad.left * sx).coerceIn(0f, 800f),
            right = (pad.right * sx).coerceIn(0f, 800f)
        )
    }

    fun getLayerPaddingConfig(layer: com.tzerone.tzphotoedit.model.CanvasLayer): com.tzerone.tzphotoedit.model.LayerPaddingConfig? =
        when (layer) {
            is com.tzerone.tzphotoedit.model.TextLayer -> layer.boxPadding
            is com.tzerone.tzphotoedit.model.ShapeLayer -> layer.boxPadding
            is com.tzerone.tzphotoedit.model.ImageLayer -> layer.boxPadding
            else -> null
        }

    fun withScaledPadding(
        layer: com.tzerone.tzphotoedit.model.CanvasLayer,
        origPad: com.tzerone.tzphotoedit.model.LayerPaddingConfig?,
        scaleX: Float,
        scaleY: Float
    ): com.tzerone.tzphotoedit.model.CanvasLayer {
        val pad = origPad ?: return layer
        if (!pad.hasPadding()) return layer
        val scaled = scalePaddingConfig(pad, scaleX, scaleY)
        return when (layer) {
            is com.tzerone.tzphotoedit.model.TextLayer -> {
                val effL = if (scaled.enabled) (12f + scaled.left).coerceIn(0f, 800f) else layer.paddingLeft
                val effR = if (scaled.enabled) (12f + scaled.right).coerceIn(0f, 800f) else layer.paddingRight
                layer.copy(boxPadding = scaled, paddingLeft = effL, paddingRight = effR)
            }
            is com.tzerone.tzphotoedit.model.ShapeLayer -> layer.copy(boxPadding = scaled)
            is com.tzerone.tzphotoedit.model.ImageLayer -> layer.copy(boxPadding = scaled)
            else -> layer
        }
    }

    fun resolveSelectionHandleHit(
        @Suppress("UNUSED_PARAMETER") isTextLayer: Boolean,
        localX: Float,
        localY: Float,
        layerWidth: Float,
        layerHeight: Float,
        baseScale: Float,
        densityScale: Float = 1f
    ): StageHandleHit {
        val safeScale = baseScale.coerceAtLeast(0.05f)
        val invScale = (1f / safeScale) * densityScale.coerceAtLeast(0.5f)
        val hw = layerWidth / 2f
        val hh = layerHeight / 2f

        val cornerHitR = 64f * invScale
        val edgeHitR = 58f * invScale
        val rotateHitR = 68f * invScale

        // Protect interior center drag even on thin, small, or zoomed-out layers
        val insideCenter = abs(localX) <= hw * 0.60f && abs(localY) <= hh * 0.60f
        val insideBox = abs(localX) <= hw && abs(localY) <= hh
        val minHalf = minOf(hw, hh).coerceAtLeast(1f)
        val effCornerR = if (insideBox) {
            minOf(cornerHitR, minHalf * 0.34f, 26f * invScale)
        } else {
            cornerHitR
        }
        val effEdgeR = if (insideBox) {
            minOf(edgeHitR, minHalf * 0.28f, 22f * invScale)
        } else {
            edgeHitR
        }
        val effRotateR = if (insideBox) {
            minOf(rotateHitR, minHalf * 0.28f, 28f * invScale)
        } else {
            rotateHitR
        }

        if (!insideCenter) {
            var bestHandle = StageHandleHit.NONE
            var bestDist = Float.MAX_VALUE

            // Bottom-left curved rotation arc around (-hw - 16*invScale, hh + 16*invScale)
            val rotX = -hw - 16f * invScale
            val rotY = hh + 16f * invScale
            val rotDist = hypot(localX - rotX, localY - rotY)
            if (rotDist <= effRotateR) {
                bestDist = rotDist
                bestHandle = StageHandleHit.ROTATE
            }

            // Bottom-right circular corner resize dot at (hw, hh)
            val cornerDist = hypot(localX - hw, localY - hh)
            if (cornerDist <= effCornerR && cornerDist < bestDist) {
                bestDist = cornerDist
                bestHandle = StageHandleHit.RESIZE_CORNER
            }

            // 4 cardinal edge midpoint resize pill handles
            val edgeCandidates = arrayOf(
                StageHandleHit.RESIZE_RIGHT to hypot(localX - hw, localY),
                StageHandleHit.RESIZE_LEFT to hypot(localX + hw, localY),
                StageHandleHit.RESIZE_TOP to hypot(localX, localY + hh),
                StageHandleHit.RESIZE_BOTTOM to hypot(localX, localY - hh)
            )
            for ((handle, dist) in edgeCandidates) {
                if (dist <= effEdgeR && dist < bestDist) {
                    bestDist = dist
                    bestHandle = handle
                }
            }
            if (bestHandle != StageHandleHit.NONE) return bestHandle
        }
        return StageHandleHit.NONE
    }

    fun computeSlopBoundaryViewPoint(
        startX: Float,
        startY: Float,
        curX: Float,
        curY: Float,
        slopPx: Float
    ): Pair<Float, Float> {
        val dx = curX - startX
        val dy = curY - startY
        val dist = hypot(dx, dy)
        if (dist <= 0.0001f || slopPx <= 0f) return curX to curY
        val clampDist = minOf(slopPx, dist)
        val ratio = clampDist / dist
        return (startX + dx * ratio) to (startY + dy * ratio)
    }

    fun isLayerSelectableOnArtboard(hidden: Boolean, locked: Boolean): Boolean = !hidden && !locked

    fun shouldShowArtboardSelection(hidden: Boolean, locked: Boolean): Boolean = !hidden && !locked

    data class AxisSnapResult(
        val snappedCenter: Float,
        val guideCoord: Float?
    )

    fun snapAxisCrisp(
        center: Float,
        halfExtent: Float,
        total: Float,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int
    ): AxisSnapResult {
        if (!snapEnabled) return AxisSnapResult(center, null)
        val safeScale = baseScale.coerceAtLeast(0.05f)
        val thresholdProj = if (gridEnabled) {
            (magneticFieldPx.coerceIn(4, 36).toFloat() * 0.6f) / safeScale
        } else {
            6.5f / safeScale
        }

        var bestDist = thresholdProj
        var bestDelta = 0f
        var bestTarget: Float? = null

        fun considerAnchorTarget(anchorVal: Float, targetVal: Float) {
            val d = targetVal - anchorVal
            val ad = abs(d)
            if (ad < bestDist) {
                bestDist = ad
                bestDelta = d
                bestTarget = targetVal
            }
        }

        fun checkTarget(t: Float) {
            considerAnchorTarget(center - halfExtent, t)
            considerAnchorTarget(center, t)
            considerAnchorTarget(center + halfExtent, t)
        }

        val mid = total * 0.5f
        if (!gridEnabled) {
            // When grid overlay is off, only crisp-snap center alignment to keep moving super smooth
            considerAnchorTarget(center, mid)
        } else {
            checkTarget(0f)
            checkTarget(mid)
            checkTarget(total)

            if (showGuides) {
                for (i in guidesNorm.indices) {
                    checkTarget(guidesNorm[i] * total)
                }
            }

            if (showPixelGrid) {
                val aligned = SnapEngine.computeAlignedAxisLines(
                    total,
                    SnapEngine.computeEffectiveStep(gridStep, baseScale)
                )
                for (i in 1 until aligned.lastIndex) {
                    checkTarget(aligned[i])
                }
            }
        }

        return if (bestTarget != null) {
            AxisSnapResult(center + bestDelta, bestTarget)
        } else {
            AxisSnapResult(center, null)
        }
    }

    data class LayerBounds(
        val id: String,
        val left: Float,
        val centerX: Float,
        val right: Float,
        val top: Float,
        val centerY: Float,
        val bottom: Float
    )
    data class SmartGuideLine(
        val isHorizontal: Boolean,
        val coord: Float,
        val startSpan: Float,
        val endSpan: Float,
        val isCanvasOrCenter: Boolean = false
    )
    data class SmartSpacingGuide(
        val isHorizontal: Boolean,
        val start: Float,
        val end: Float,
        val crossCoord: Float,
        val gapPx: Int
    )
    data class MoveSnapResult(
        val snappedX: Float,
        val snappedY: Float,
        val guides: List<SmartGuideLine>,
        val spacingGuides: List<SmartSpacingGuide> = emptyList()
    )
    data class EdgeSnapResult(
        val snappedCoord: Float,
        val snapped: Boolean,
        val guides: List<SmartGuideLine>
    )
    internal data class SnapCandidate(
        val coord: Float,
        val spanStart: Float,
        val spanEnd: Float,
        val isCanvasOrGrid: Boolean
    )
    data class SizeSnapResult(
        val snappedW: Float,
        val snappedH: Float,
        val matchedWidth: Boolean,
        val matchedHeight: Boolean,
        val matchedWidthBounds: LayerBounds? = null,
        val matchedHeightBounds: LayerBounds? = null
    )
    internal fun computeSnapThreshold(gridEnabled: Boolean, baseScale: Float, magneticFieldPx: Int): Float = computeSnapThresholdImpl(gridEnabled, baseScale, magneticFieldPx)
    internal fun perpendicularSpanGap(aStart: Float, aEnd: Float, bStart: Float, bEnd: Float): Float = perpendicularSpanGapImpl(aStart, aEnd, bStart, bEnd)
    internal fun buildAxisSnapCandidates(
        isHorizontalAxis: Boolean,
        canvasTotal: Float,
        crossTotal: Float,
        otherBounds: List<LayerBounds>,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float = 1f,
        includeArtboardLines: Boolean = true
    ): List<SnapCandidate> = buildAxisSnapCandidatesImpl(isHorizontalAxis, canvasTotal, crossTotal, otherBounds, gridEnabled, showGuides, guidesNorm, showPixelGrid, gridStep, baseScale, includeArtboardLines)
    internal fun collectMatchedGuidesForAxis(
        isHorizontalLine: Boolean,
        snappedAnchors: FloatArray,
        movingCrossStart: Float,
        movingCrossEnd: Float,
        crossTotal: Float,
        candidates: List<SnapCandidate>,
        outGuides: MutableList<SmartGuideLine>
    ) = collectMatchedGuidesForAxisImpl(isHorizontalLine, snappedAnchors, movingCrossStart, movingCrossEnd, crossTotal, candidates, outGuides)
    fun snapMoveWithSmartGuides(
        centerX: Float,
        centerY: Float,
        halfW: Float,
        halfH: Float,
        canvasWidth: Float,
        canvasHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        includeArtboardLines: Boolean = true,
        equalSpacingSnapEnabled: Boolean = true
    ): MoveSnapResult = snapMoveWithSmartGuidesImpl(centerX, centerY, halfW, halfH, canvasWidth, canvasHeight, otherBounds, snapEnabled, gridEnabled, showGuides, vGuidesNorm, hGuidesNorm, showPixelGrid, gridStep, baseScale, magneticFieldPx, includeArtboardLines, equalSpacingSnapEnabled)
    fun snapEdgeCoordinate(
        rawCoord: Float,
        draggedCrossStart: Float,
        draggedCrossEnd: Float,
        isHorizontalAxisCoord: Boolean,
        canvasWidth: Float,
        canvasHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        guidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        includeArtboardLines: Boolean = true
    ): EdgeSnapResult = snapEdgeCoordinateImpl(rawCoord, draggedCrossStart, draggedCrossEnd, isHorizontalAxisCoord, canvasWidth, canvasHeight, otherBounds, snapEnabled, gridEnabled, showGuides, guidesNorm, showPixelGrid, gridStep, baseScale, magneticFieldPx, includeArtboardLines)
    fun snapResizeDimensions(
        rawW: Float,
        rawH: Float,
        centerX: Float,
        centerY: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        gridEnabled: Boolean,
        baseScale: Float,
        magneticFieldPx: Int,
        snapW: Boolean = true,
        snapH: Boolean = true
    ): SizeSnapResult = snapResizeDimensionsImpl(rawW, rawH, centerX, centerY, otherBounds, snapEnabled, gridEnabled, baseScale, magneticFieldPx, snapW, snapH)
    fun computeTightStrokeBounds(
        strokes: List<com.tzerone.tzphotoedit.model.DrawingStroke>,
        minBoxSize: Float = 24f
    ): FloatArray {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var anyNonEraser = false

        fun includeStroke(st: com.tzerone.tzphotoedit.model.DrawingStroke) {
            if (st.points.isEmpty()) return
            val blurPad = if (st.blur > 0.5f) st.blur * 1.4f else 0f
            val neonPad = if (st.neon) maxOf(10f, st.blur + 8f) else 0f
            val pad = maxOf(4f, st.width * 0.5f + blurPad + neonPad + 2f)
            for (pt in st.points) {
                minX = minOf(minX, pt.x - pad)
                maxX = maxOf(maxX, pt.x + pad)
                minY = minOf(minY, pt.y - pad)
                maxY = maxOf(maxY, pt.y + pad)
            }
        }

        for (st in strokes) {
            if (!st.eraser && st.points.isNotEmpty()) {
                anyNonEraser = true
                includeStroke(st)
            }
        }
        if (!anyNonEraser) {
            for (st in strokes) {
                includeStroke(st)
            }
        }
        if (minX == Float.MAX_VALUE) {
            return floatArrayOf(0f, 0f, minBoxSize, minBoxSize)
        }
        var w = maxX - minX
        var h = maxY - minY
        if (w < minBoxSize) {
            val extra = (minBoxSize - w) * 0.5f
            minX -= extra
            w = minBoxSize
        }
        if (h < minBoxSize) {
            val extra = (minBoxSize - h) * 0.5f
            minY -= extra
            h = minBoxSize
        }
        return floatArrayOf(minX, minY, w, h)
    }

    /**
     * Maps trimmed bitmap pixel bounds [trimMinX..trimMaxX, trimMinY..trimMaxY] inside an unrotated
     * world rect (worldLeft, worldTop, worldW, worldH) back into rotated world coordinates
     * returning [newCenterX, newCenterY, tightW, tightH].
     */
    fun computeTrimmedWorldBounds(
        layerX: Float,
        layerY: Float,
        rotationDeg: Float,
        worldLeft: Float,
        worldTop: Float,
        worldW: Float,
        worldH: Float,
        bmpW: Int,
        bmpH: Int,
        trimMinX: Int,
        trimMinY: Int,
        trimMaxX: Int,
        trimMaxY: Int
    ): FloatArray {
        val bw = bmpW.coerceAtLeast(1).toFloat()
        val bh = bmpH.coerceAtLeast(1).toFloat()
        val u0 = (trimMinX.coerceIn(0, bmpW - 1)) / bw
        val u1 = ((trimMaxX + 1).coerceIn(1, bmpW)) / bw
        val v0 = (trimMinY.coerceIn(0, bmpH - 1)) / bh
        val v1 = ((trimMaxY + 1).coerceIn(1, bmpH)) / bh

        val localL = worldLeft + u0 * worldW
        val localR = worldLeft + u1 * worldW
        val localT = worldTop + v0 * worldH
        val localB = worldTop + v1 * worldH

        val tightW = (localR - localL).coerceAtLeast(8f)
        val tightH = (localB - localT).coerceAtLeast(8f)
        val localCx = (localL + localR) * 0.5f
        val localCy = (localT + localB) * 0.5f

        val rad = Math.toRadians(rotationDeg.toDouble())
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        val newX = layerX + (localCx * cosR - localCy * sinR)
        val newY = layerY + (localCx * sinR + localCy * cosR)
        return floatArrayOf(newX, newY, tightW, tightH)
    }

    fun isPointInExpandedQuad(px: Float, py: Float, quadXY: FloatArray, margin: Float): Boolean {
        if (quadXY.size < 8) return false
        var inside = false
        var j = 3
        for (i in 0 until 4) {
            val xi = quadXY[i * 2]
            val yi = quadXY[i * 2 + 1]
            val xj = quadXY[j * 2]
            val yj = quadXY[j * 2 + 1]
            val intersects = ((yi > py) != (yj > py)) &&
                (px < (xj - xi) * (py - yi) / ((yj - yi).let { if (abs(it) < 1e-5f) 1e-5f else it }) + xi)
            if (intersects) inside = !inside
            j = i
        }
        if (inside) return true
        val marginSq = margin.coerceAtLeast(0f).let { it * it }
        for (i in 0 until 4) {
            val next = (i + 1) % 4
            if (distPointToSegmentSq(
                    px, py,
                    quadXY[i * 2], quadXY[i * 2 + 1],
                    quadXY[next * 2], quadXY[next * 2 + 1]
                ) <= marginSq
            ) {
                return true
            }
        }
        return false
    }

    internal fun distPointToSegmentSq(
        px: Float, py: Float,
        ax: Float, ay: Float,
        bx: Float, by: Float
    ): Float {
        val abx = bx - ax
        val aby = by - ay
        val lenSq = abx * abx + aby * aby
        if (lenSq <= 1e-5f) {
            val dx = px - ax
            val dy = py - ay
            return dx * dx + dy * dy
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
        val cx = ax + t * abx
        val cy = ay + t * aby
        val dx = px - cx
        val dy = py - cy
        return dx * dx + dy * dy
    }

    internal fun hypot(dx: Float, dy: Float): Float =
        kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()

    data class MultiMoveSnapResult(
        val snappedDx: Float,
        val snappedDy: Float,
        val guides: List<SmartGuideLine>,
        val advGuideX: Float? = null,
        val advGuideY: Float? = null
    )
    fun snapMultiSelectMove(
        unionLeft: Float,
        unionTop: Float,
        unionRight: Float,
        unionBottom: Float,
        rawDx: Float,
        rawDy: Float,
        artboardX: Float,
        artboardY: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        otherBounds: List<LayerBounds>,
        advancedGridTool: Boolean,
        snapEnabled: Boolean,
        artboardSnap: Boolean,
        gridEnabled: Boolean,
        gridSize: Int,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        baseScale: Float,
        magneticFieldPx: Int,
        snapStrengthPct: Int
    ): MultiMoveSnapResult = snapMultiSelectMoveImpl(unionLeft, unionTop, unionRight, unionBottom, rawDx, rawDy, artboardX, artboardY, artboardWidth, artboardHeight, otherBounds, advancedGridTool, snapEnabled, artboardSnap, gridEnabled, gridSize, showGuides, vGuidesNorm, hGuidesNorm, showPixelGrid, baseScale, magneticFieldPx, snapStrengthPct)
    data class CornerResizeSnapResult(
        val width: Float,
        val height: Float,
        val edgeSnapped: Boolean,
        val guides: List<SmartGuideLine>
    )
    fun snapCornerResize(
        rawW: Float,
        rawH: Float,
        origAspect: Float,
        isShapeLayer: Boolean,
        isHorizRot: Boolean,
        isVertRot: Boolean,
        anchorCanvasX: Float,
        anchorCanvasY: Float,
        rawCornerCanvasX: Float,
        rawCornerCanvasY: Float,
        artboardX: Float,
        artboardY: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        otherBounds: List<LayerBounds>,
        snapEnabled: Boolean,
        artboardSnap: Boolean,
        gridEnabled: Boolean,
        showGuides: Boolean,
        vGuidesNorm: List<Float>,
        hGuidesNorm: List<Float>,
        showPixelGrid: Boolean,
        gridStep: Int,
        baseScale: Float,
        magneticFieldPx: Int,
        minW: Float,
        minH: Float
    ): CornerResizeSnapResult = snapCornerResizeImpl(rawW, rawH, origAspect, isShapeLayer, isHorizRot, isVertRot, anchorCanvasX, anchorCanvasY, rawCornerCanvasX, rawCornerCanvasY, artboardX, artboardY, artboardWidth, artboardHeight, otherBounds, snapEnabled, artboardSnap, gridEnabled, showGuides, vGuidesNorm, hGuidesNorm, showPixelGrid, gridStep, baseScale, magneticFieldPx, minW, minH)
    fun computeLocalRectWorldAabb(
        layerX: Float,
        layerY: Float,
        rotationDeg: Float,
        localLeft: Float,
        localTop: Float,
        localW: Float,
        localH: Float
    ): FloatArray = computeLocalRectWorldAabbImpl(layerX, layerY, rotationDeg, localLeft, localTop, localW, localH)
    fun unionWorldAabbs(aabbs: List<FloatArray>): FloatArray = unionWorldAabbsImpl(aabbs)
}
