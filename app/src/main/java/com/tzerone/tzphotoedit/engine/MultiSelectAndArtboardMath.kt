package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.ProjectState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure JVM-testable geometric and state helpers for:
 * - Drag-to-Select marquee intersection with rotated canvas layers
 * - Multi-artboard workspace bounds, layout placement, hit-testing, and contained-layer motion
 * - Compact normalized SVG-like path command encoding/parsing for custom boolean vector shapes
 */
object MultiSelectAndArtboardMath {

    data class BoundsRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    ) {
        val width: Float get() = (right - left).coerceAtLeast(0f)
        val height: Float get() = (bottom - top).coerceAtLeast(0f)
        val centerX: Float get() = (left + right) / 2f
        val centerY: Float get() = (top + bottom) / 2f

        fun intersects(other: BoundsRect): Boolean {
            return left <= other.right && right >= other.left &&
                top <= other.bottom && bottom >= other.top
        }

        fun containsPoint(px: Float, py: Float): Boolean {
            return px in left..right && py in top..bottom
        }
    }

    sealed class PathToken {
        data class MoveTo(val x: Float, val y: Float) : PathToken()
        data class LineTo(val x: Float, val y: Float) : PathToken()
        data class QuadTo(val cx: Float, val cy: Float, val x: Float, val y: Float) : PathToken()
        data class CubicTo(val c1x: Float, val c1y: Float, val c2x: Float, val c2y: Float, val x: Float, val y: Float) : PathToken()
        object Close : PathToken()
    }

    fun computeLayerAabb(layer: CanvasLayer): BoundsRect {
        val vb = LayerTransformMath.computeLayerLocalVisualBounds(layer)
        val raw = LayerTransformMath.computeLocalRectWorldAabb(
            layerX = layer.x,
            layerY = layer.y,
            rotationDeg = layer.rotation,
            localLeft = vb.left,
            localTop = vb.top,
            localW = vb.width,
            localH = vb.height
        )
        return BoundsRect(
            left = raw[0],
            top = raw[1],
            right = raw[0] + raw[2],
            bottom = raw[1] + raw[3]
        )
    }

    fun selectIntersectingLayers(
        layers: List<CanvasLayer>,
        marqueeLeft: Float,
        marqueeTop: Float,
        marqueeRight: Float,
        marqueeBottom: Float
    ): LinkedHashSet<String> {
        val norm = BoundsRect(
            left = min(marqueeLeft, marqueeRight),
            top = min(marqueeTop, marqueeBottom),
            right = max(marqueeLeft, marqueeRight),
            bottom = max(marqueeTop, marqueeBottom)
        )
        val hit = LinkedHashSet<String>()
        for (layer in layers) {
            if (layer.hidden || layer.locked) continue
            if (computeLayerAabb(layer).intersects(norm)) {
                hit.add(layer.id)
            }
        }
        return hit
    }

    fun computeLayersUnionBounds(layers: List<CanvasLayer>): BoundsRect? {
        if (layers.isEmpty()) return null
        var minL = Float.POSITIVE_INFINITY
        var minT = Float.POSITIVE_INFINITY
        var maxR = Float.NEGATIVE_INFINITY
        var maxB = Float.NEGATIVE_INFINITY
        for (l in layers) {
            val b = computeLayerAabb(l)
            if (b.left < minL) minL = b.left
            if (b.top < minT) minT = b.top
            if (b.right > maxR) maxR = b.right
            if (b.bottom > maxB) maxB = b.bottom
        }
        return BoundsRect(minL, minT, maxR, maxB)
    }

    data class MultiRotateSnapResult(
        val deltaDeg: Float,
        val snapped: Boolean,
        val snappedDisplayDeg: Float? = null
    )

    fun normalizeSignedAngleDeg(deg: Float): Float {
        var d = deg % 360f
        if (d > 180f) d -= 360f
        if (d <= -180f) d += 360f
        return d
    }

    /**
     * Snaps a multi-selection group rotation delta magnetically to cardinal 90° steps (0, ±90, ±180),
     * 45° diagonals (±45, ±135), and — when all selected layers/lines share a uniform orientation
     * modulo 90° — directly onto cardinal 0°/90°/180° or diagonal ±45°/±135° world axes.
     * Applies a smooth C1 magnetic pull-in/release ramp just outside each lock zone so entering
     * and exiting snap points feels fluid without sudden jumps while keeping intermediate angles free.
     */
    fun snapGroupRotationDelta(
        rawDeltaDeg: Float,
        originRotations: List<Float>,
        snapEnabled: Boolean = true,
        cardinalThresholdDeg: Float = 6.0f,
        diagonalThresholdDeg: Float = 5.0f,
        pullMarginDeg: Float = 3.5f
    ): MultiRotateSnapResult {
        val normDelta = normalizeSignedAngleDeg(rawDeltaDeg)
        if (!snapEnabled) {
            return MultiRotateSnapResult(normDelta, snapped = false, snappedDisplayDeg = null)
        }

        var bestDelta = normDelta
        var bestScore = Float.MAX_VALUE
        var bestDisplay: Float? = null

        var pullScore = Float.MAX_VALUE
        var pullTargetDelta = normDelta
        var pullSignedDiff = 0f
        var pullLockThresh = cardinalThresholdDeg

        val cardinalTargets = floatArrayOf(0f, 90f, -90f, 180f, -180f)
        for (target in cardinalTargets) {
            val signedDiff = normalizeSignedAngleDeg(normDelta - target)
            val d = abs(signedDiff)
            val canonTarget = if (target == -180f) 180f else target
            if (d <= cardinalThresholdDeg && d < bestScore) {
                bestScore = d
                bestDelta = canonTarget
                bestDisplay = canonTarget
            } else if (pullMarginDeg > 0f && d < cardinalThresholdDeg + pullMarginDeg && d < pullScore) {
                pullScore = d
                pullTargetDelta = canonTarget
                pullSignedDiff = signedDiff
                pullLockThresh = cardinalThresholdDeg
            }
        }

        // If all non-locked items share an orientation mod 90° (e.g. parallel or orthogonal lines at 22° / 112°),
        // snap their resulting orientation cleanly onto exact 0°/±45°/±90°/±135°/180° world axes too.
        if (originRotations.isNotEmpty()) {
            fun mod90Signed(a: Float): Float {
                var r = ((a % 90f) + 90f) % 90f
                if (r > 45f) r -= 90f
                return r
            }
            val refMod = mod90Signed(originRotations[0])
            val uniformMod90 = originRotations.all { rot ->
                var diff = abs(mod90Signed(rot) - refMod)
                if (diff > 45f) diff = 90f - diff
                diff <= 1.25f
            }
            if (uniformMod90) {
                val baseRot = originRotations[0]
                val curWorld = baseRot + normDelta
                val nearest45World = kotlin.math.round(curWorld / 45f) * 45f
                val step45Idx = kotlin.math.round(curWorld / 45f).toInt()
                val isCardinalWorld = (step45Idx % 2 == 0)
                val worldThresh = if (isCardinalWorld) cardinalThresholdDeg else diagonalThresholdDeg
                val signedWorldDiff = curWorld - nearest45World
                val dWorld = abs(signedWorldDiff)
                val alignDelta = normalizeSignedAngleDeg(nearest45World - baseRot)
                // Slightly favor exact delta snap if equally close; otherwise snap to world axis
                val score = dWorld + 0.05f
                if (dWorld <= worldThresh) {
                    if (score < bestScore) {
                        bestScore = score
                        bestDelta = alignDelta
                        bestDisplay = normalizeSignedAngleDeg(nearest45World)
                    }
                } else if (pullMarginDeg > 0f && dWorld < worldThresh + pullMarginDeg && score < pullScore) {
                    pullScore = score
                    pullTargetDelta = alignDelta
                    pullSignedDiff = signedWorldDiff
                    pullLockThresh = worldThresh
                }
            }
        }

        // Secondary 45° diagonal snap if no cardinal snap matched closely
        val diagonalTargets = floatArrayOf(45f, -45f, 135f, -135f)
        for (target in diagonalTargets) {
            val signedDiff = normalizeSignedAngleDeg(normDelta - target)
            val d = abs(signedDiff)
            if (bestDisplay == null && d <= diagonalThresholdDeg && d < bestScore) {
                bestScore = d
                bestDelta = target
                bestDisplay = target
            } else if (pullMarginDeg > 0f && d < diagonalThresholdDeg + pullMarginDeg && d < pullScore) {
                pullScore = d
                pullTargetDelta = target
                pullSignedDiff = signedDiff
                pullLockThresh = diagonalThresholdDeg
            }
        }

        if (bestDisplay != null) {
            return MultiRotateSnapResult(bestDelta, snapped = true, snappedDisplayDeg = bestDisplay)
        }
        if (pullMarginDeg > 0f && pullScore < Float.MAX_VALUE) {
            val absDiff = abs(pullSignedDiff)
            val u = ((absDiff - pullLockThresh) / pullMarginDeg).coerceIn(0f, 1f)
            val smooth = u * u * (3f - 2f * u)
            val eased = normalizeSignedAngleDeg(pullTargetDelta + pullSignedDiff * smooth)
            return MultiRotateSnapResult(eased, snapped = false, snappedDisplayDeg = null)
        }
        return MultiRotateSnapResult(normDelta, snapped = false, snappedDisplayDeg = null)
    }

    /**
     * Returns true when `(px, py)` lies inside [bounds] expanded by [marginPx], used to keep
     * multi-selection or active selection intact while dragging gaps or interacting nearby.
     */
    fun isPointWithinMultiSelectZone(
        px: Float,
        py: Float,
        bounds: BoundsRect?,
        marginPx: Float
    ): Boolean {
        if (bounds == null) return false
        val m = marginPx.coerceAtLeast(0f)
        return px >= bounds.left - m &&
            px <= bounds.right + m &&
            py >= bounds.top - m &&
            py <= bounds.bottom + m
    }

    fun computeNextArtboardOrigin(
        existing: List<ArtboardState>,
        newWidth: Int,
        newHeight: Int,
        gap: Float = 120f
    ): Pair<Float, Float> = computeNextArtboardOriginImpl(existing, newWidth, newHeight, gap)
    fun findArtboardAt(artboards: List<ArtboardState>, worldX: Float, worldY: Float): ArtboardState? = findArtboardAtImpl(artboards, worldX, worldY)
    fun findArtboardTitleAt(
        titleRects: List<Pair<String, BoundsRect>>,
        x: Float,
        y: Float,
        padPx: Float = 0f
    ): String? = findArtboardTitleAtImpl(titleRects, x, y, padPx)
    data class PopupOffset(val x: Float, val y: Float)
    fun computeAboveElementPopupPosition(
        elementBounds: BoundsRect,
        popupWidth: Float,
        popupHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        gapPx: Float,
        edgeMarginPx: Float
    ): PopupOffset = computeAboveElementPopupPositionImpl(elementBounds, popupWidth, popupHeight, viewportWidth, viewportHeight, gapPx, edgeMarginPx)
    enum class ArtboardResizeCorner {
        TOP_LEFT,
        TOP_RIGHT,
        BOTTOM_LEFT,
        BOTTOM_RIGHT,
        LEFT,
        TOP,
        RIGHT,
        BOTTOM
    }
    data class ArtboardBoundsResult(
        val x: Float,
        val y: Float,
        val width: Int,
        val height: Int
    )
    fun hitTestArtboardCorner(
        artboard: ArtboardState,
        worldX: Float,
        worldY: Float,
        hitRadius: Float
    ): ArtboardResizeCorner? = hitTestArtboardCornerImpl(artboard, worldX, worldY, hitRadius)
    fun resizeArtboardBounds(
        origX: Float,
        origY: Float,
        origW: Int,
        origH: Int,
        corner: ArtboardResizeCorner,
        worldX: Float,
        worldY: Float,
        minSize: Int = 64,
        maxSize: Int = 8192
    ): ArtboardBoundsResult = resizeArtboardBoundsImpl(origX, origY, origW, origH, corner, worldX, worldY, minSize, maxSize)
    fun findContainedLayerIds(artboard: ArtboardState, layers: List<CanvasLayer>): Set<String> = findContainedLayerIdsImpl(artboard, layers)
    fun formatPathCommands(tokens: List<PathToken>): String = formatPathCommandsImpl(tokens)
    fun parsePathCommands(commands: String): List<PathToken> = parsePathCommandsImpl(commands)
    internal fun fmt(v: Float): String = fmtImpl(v)
    fun computeWorkspaceBounds(project: ProjectState): BoundsRect = computeWorkspaceBoundsImpl(project)
    data class LayerOriginSnapshot(
        val id: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val rotation: Float,
        val fontSize: Float
    )
    data class GroupScaledPose(
        val id: String,
        val x: Float,
        val y: Float,
        val width: Float,
        val height: Float,
        val fontSize: Float
    )
    data class GroupRotatedPose(
        val id: String,
        val x: Float,
        val y: Float,
        val rotation: Float
    )
    fun computeGroupScaleTransform(
        origins: List<LayerOriginSnapshot>,
        anchorX: Float,
        anchorY: Float,
        scaleFactor: Float
    ): Map<String, GroupScaledPose> = computeGroupScaleTransformImpl(origins, anchorX, anchorY, scaleFactor)
    fun computeGroupAxisScaleTransform(
        origins: List<LayerOriginSnapshot>,
        anchorX: Float,
        anchorY: Float,
        scaleX: Float,
        scaleY: Float
    ): Map<String, GroupScaledPose> = computeGroupAxisScaleTransformImpl(origins, anchorX, anchorY, scaleX, scaleY)
    fun computeGroupRotateTransform(
        origins: List<LayerOriginSnapshot>,
        pivotX: Float,
        pivotY: Float,
        deltaDeg: Float
    ): Map<String, GroupRotatedPose> = computeGroupRotateTransformImpl(origins, pivotX, pivotY, deltaDeg)
    data class ArtboardSnapResult(
        val snappedX: Float,
        val snappedY: Float,
        val guideX: Float?,
        val guideY: Float?
    )
    fun computeArtboardSnapDelta(
        draggedId: String,
        rawX: Float,
        rawY: Float,
        draggedW: Int,
        draggedH: Int,
        allArtboards: List<ArtboardState>,
        thresholdWorld: Float = 24f
    ): ArtboardSnapResult = computeArtboardSnapDeltaImpl(draggedId, rawX, rawY, draggedW, draggedH, allArtboards, thresholdWorld)
    data class ArtboardResizeSnapResult(
        val x: Float,
        val y: Float,
        val width: Int,
        val height: Int,
        val guideX: Float?,
        val guideY: Float?,
        val matchedWidth: Boolean,
        val matchedHeight: Boolean
    )
    fun computeArtboardResizeSnap(
        resizedId: String,
        origX: Float,
        origY: Float,
        origW: Int,
        origH: Int,
        corner: ArtboardResizeCorner,
        worldX: Float,
        worldY: Float,
        allArtboards: List<ArtboardState>,
        thresholdWorld: Float = 24f,
        minSize: Int = 64
    ): ArtboardResizeSnapResult = computeArtboardResizeSnapImpl(resizedId, origX, origY, origW, origH, corner, worldX, worldY, allArtboards, thresholdWorld, minSize)
    enum class GroupTreePos {
        NONE,
        SINGLE,
        TOP,
        MIDDLE,
        BOTTOM
    }
    fun pruneEmptyFolders(project: ProjectState): ProjectState = pruneEmptyFoldersImpl(project)
    fun buildLayerDrawerNodes(project: ProjectState): List<LayerDrawerNode> = buildLayerDrawerNodesImpl(project)
    internal fun isSameVisualCluster(
        groupA: String,
        groupB: String,
        gMap: Map<String, LayerGroup>
    ): Boolean = isSameVisualClusterImpl(groupA, groupB, gMap)
    fun createEmptyFolder(
        project: ProjectState,
        groupId: String,
        groupName: String,
        parentGroupId: String? = null,
        kind: com.tzerone.tzphotoedit.model.LayerContainerKind =
            com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
    ): ProjectState = createEmptyFolderImpl(project, groupId, groupName, parentGroupId, kind)
    fun groupLayers(
        project: ProjectState,
        layerIds: Set<String>,
        groupId: String,
        groupName: String,
        parentGroupId: String? = null,
        kind: com.tzerone.tzphotoedit.model.LayerContainerKind =
            com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
    ): ProjectState = groupLayersImpl(project, layerIds, groupId, groupName, parentGroupId, kind)
    fun ungroupFolder(project: ProjectState, groupId: String): ProjectState = ungroupFolderImpl(project, groupId)
    fun moveLayersToGroup(
        project: ProjectState,
        layerIds: Set<String>,
        targetGroupId: String?
    ): ProjectState = moveLayersToGroupImpl(project, layerIds, targetGroupId)
    fun moveGroupToParent(
        project: ProjectState,
        groupId: String,
        targetParentGroupId: String?
    ): ProjectState = moveGroupToParentImpl(project, groupId, targetParentGroupId)
    fun deleteGroup(project: ProjectState, groupId: String, deleteContents: Boolean): ProjectState = deleteGroupImpl(project, groupId, deleteContents)
    fun resolveCanvasTapSelection(
        project: ProjectState,
        tappedLayerId: String,
        activeEnteredGroupId: String?
    ): Pair<Set<String>, String?> = resolveCanvasTapSelectionImpl(project, tappedLayerId, activeEnteredGroupId)
    fun stepLayersUp(
        layers: List<CanvasLayer>,
        selectedIds: Set<String>
    ): List<CanvasLayer>? = stepLayersUpImpl(layers, selectedIds)
    fun stepLayersDown(
        layers: List<CanvasLayer>,
        selectedIds: Set<String>
    ): List<CanvasLayer>? = stepLayersDownImpl(layers, selectedIds)
    enum class FigmaLayoutCategory(val label: String) {
        PHONE("Phones"),
        TABLET("Tablets"),
        DESKTOP("Desktop / PC"),
        SOCIAL_APP("Social & App"),
        MULTI_FRAME("Multi-Frame Packs"),
        CUSTOM("Custom")
    }
    data class FrameSpec(
        val name: String,
        val width: Int,
        val height: Int
    )
    data class FigmaLayoutPreset(
        val id: String,
        val category: FigmaLayoutCategory,
        val title: String,
        val subtitle: String,
        val frames: List<FrameSpec>
    )
    data class LayoutPreviewBox(
        val widthDp: Float,
        val heightDp: Float
    )
    fun computeLayoutPreviewBoxes(
        frames: List<FrameSpec>,
        maxTotalWidthDp: Float = 48f,
        maxTotalHeightDp: Float = 36f,
        gapDp: Float = 3f,
        minSideDp: Float = 5f
    ): List<LayoutPreviewBox> = computeLayoutPreviewBoxesImpl(frames, maxTotalWidthDp, maxTotalHeightDp, gapDp, minSideDp)
    fun computePresetExportDimensions(
        abW: Int,
        abH: Int,
        targetBase: Int,
        maxDim: Int = 8192
    ): Pair<Int, Int> = computePresetExportDimensionsImpl(abW, abH, targetBase, maxDim)
    fun computeOriginalExportDimensions(
        abW: Int,
        abH: Int,
        bgImageW: Int = 0,
        bgImageH: Int = 0,
        bgRotationDeg: Int = 0,
        primaryImgW: Int = 0,
        primaryImgH: Int = 0,
        maxDim: Int = 8192
    ): Pair<Int, Int> = computeOriginalExportDimensionsImpl(abW, abH, bgImageW, bgImageH, bgRotationDeg, primaryImgW, primaryImgH, maxDim)
    fun calculateInSampleSize(rawW: Int, rawH: Int, maxDim: Int = 2048): Int = calculateInSampleSizeImpl(rawW, rawH, maxDim)
}
