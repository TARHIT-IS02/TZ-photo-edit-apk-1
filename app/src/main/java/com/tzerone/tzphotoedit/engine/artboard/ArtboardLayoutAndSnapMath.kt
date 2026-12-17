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
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.ArtboardBoundsResult
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.ArtboardResizeCorner
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.ArtboardResizeSnapResult
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.ArtboardSnapResult
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.BoundsRect
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.GroupRotatedPose
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.GroupScaledPose
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.LayerOriginSnapshot
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PopupOffset
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.computeGroupAxisScaleTransform
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.fmt
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.resizeArtboardBounds

internal fun MultiSelectAndArtboardMath.computeNextArtboardOriginImpl(
        existing: List<ArtboardState>,
        newWidth: Int,
        newHeight: Int,
        gap: Float = 120f
    ): Pair<Float, Float> {
    if (existing.isEmpty()) return 0f to 0f
    // Place neatly to the right of the rightmost artboard aligned with its top, or wrap every 4 artboards
    val cols = 4
    if (existing.size % cols == 0) {
        val minX = existing.minOf { it.x }
        val maxBottom = existing.maxOf { it.y + it.height }
        return minX to (maxBottom + gap)
    }
    val rowStartIdx = (existing.size / cols) * cols
    val rowItems = existing.subList(rowStartIdx, existing.size)
    val rightEdge = rowItems.maxOf { it.x + it.width }
    val baseY = rowItems.first().y
    return (rightEdge + gap) to baseY
}

internal fun MultiSelectAndArtboardMath.findArtboardAtImpl(artboards: List<ArtboardState>, worldX: Float, worldY: Float): ArtboardState? {
    // Iterate from last to first so newer/top artboards win if overlapping
    for (i in artboards.indices.reversed()) {
        val ab = artboards[i]
        if (worldX >= ab.x && worldX <= ab.x + ab.width &&
            worldY >= ab.y && worldY <= ab.y + ab.height
        ) {
            return ab
        }
    }
    return null
}

internal fun MultiSelectAndArtboardMath.findArtboardTitleAtImpl(
        titleRects: List<Pair<String, BoundsRect>>,
        x: Float,
        y: Float,
        padPx: Float = 0f
    ): String? {
    for (i in titleRects.indices.reversed()) {
        val (id, r) = titleRects[i]
        if (x >= r.left - padPx && x <= r.right + padPx &&
            y >= r.top - padPx && y <= r.bottom + padPx
        ) {
            return id
        }
    }
    return null
}


/**
 * Positions a floating action bar (Copy / Delete) horizontally centered over the selected
 * element's top edge, clamping cleanly within the viewport and falling back below the element
 * only if placing it above would clip off the top edge.
 */
internal fun MultiSelectAndArtboardMath.computeAboveElementPopupPositionImpl(
        elementBounds: BoundsRect,
        popupWidth: Float,
        popupHeight: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        gapPx: Float,
        edgeMarginPx: Float
    ): PopupOffset {
    val maxX = max(edgeMarginPx, viewportWidth - popupWidth - edgeMarginPx)
    val x = (elementBounds.centerX - popupWidth * 0.5f).coerceIn(edgeMarginPx, maxX)
    val aboveY = elementBounds.top - popupHeight - gapPx
    val belowY = elementBounds.bottom + gapPx
    val maxY = max(edgeMarginPx, viewportHeight - popupHeight - edgeMarginPx)
    val y = when {
        aboveY >= edgeMarginPx -> aboveY.coerceAtMost(maxY)
        belowY + popupHeight <= viewportHeight - edgeMarginPx -> belowY.coerceAtLeast(edgeMarginPx)
        else -> edgeMarginPx
    }
    return PopupOffset(x = x, y = y)
}



internal fun MultiSelectAndArtboardMath.hitTestArtboardCornerImpl(
        artboard: ArtboardState,
        worldX: Float,
        worldY: Float,
        hitRadius: Float
    ): ArtboardResizeCorner? {
    val left = artboard.x
    val top = artboard.y
    val right = artboard.x + artboard.width
    val bottom = artboard.y + artboard.height
    val midX = (left + right) * 0.5f
    val midY = (top + bottom) * 0.5f
    val corners = arrayOf(
        ArtboardResizeCorner.TOP_LEFT to (left to top),
        ArtboardResizeCorner.TOP_RIGHT to (right to top),
        ArtboardResizeCorner.BOTTOM_LEFT to (left to bottom),
        ArtboardResizeCorner.BOTTOM_RIGHT to (right to bottom)
    )
    var bestCorner: ArtboardResizeCorner? = null
    var bestDistSq = hitRadius * hitRadius
    for ((corner, pt) in corners) {
        val dx = worldX - pt.first
        val dy = worldY - pt.second
        val dSq = dx * dx + dy * dy
        if (dSq <= bestDistSq) {
            bestDistSq = dSq
            bestCorner = corner
        }
    }
    if (bestCorner != null) return bestCorner

    val pillHalfLen = hitRadius * 1.45f
    var bestEdge: ArtboardResizeCorner? = null
    var bestEdgeDistSq = Float.POSITIVE_INFINITY
    val edgeChecks = arrayOf(
        Triple(ArtboardResizeCorner.TOP, midX to top, true),
        Triple(ArtboardResizeCorner.BOTTOM, midX to bottom, true),
        Triple(ArtboardResizeCorner.LEFT, left to midY, false),
        Triple(ArtboardResizeCorner.RIGHT, right to midY, false)
    )
    for ((edge, pt, horizontal) in edgeChecks) {
        val dx = kotlin.math.abs(worldX - pt.first)
        val dy = kotlin.math.abs(worldY - pt.second)
        val hit = if (horizontal) {
            dx <= pillHalfLen && dy <= hitRadius
        } else {
            dx <= hitRadius && dy <= pillHalfLen
        }
        if (hit) {
            val dSq = dx * dx + dy * dy
            if (dSq < bestEdgeDistSq) {
                bestEdgeDistSq = dSq
                bestEdge = edge
            }
        }
    }
    return bestEdge
}

internal fun MultiSelectAndArtboardMath.resizeArtboardBoundsImpl(
        origX: Float,
        origY: Float,
        origW: Int,
        origH: Int,
        corner: ArtboardResizeCorner,
        worldX: Float,
        worldY: Float,
        minSize: Int = 64,
        maxSize: Int = 8192
    ): ArtboardBoundsResult {
    val origRight = origX + origW
    val origBottom = origY + origH
    val minF = minSize.toFloat()
    val maxF = maxSize.toFloat()
    val left: Float
    val top: Float
    val right: Float
    val bottom: Float
    when (corner) {
        ArtboardResizeCorner.TOP_LEFT -> {
            right = origRight
            bottom = origBottom
            left = worldX.coerceIn(origRight - maxF, origRight - minF)
            top = worldY.coerceIn(origBottom - maxF, origBottom - minF)
        }
        ArtboardResizeCorner.TOP_RIGHT -> {
            left = origX
            bottom = origBottom
            right = worldX.coerceIn(origX + minF, origX + maxF)
            top = worldY.coerceIn(origBottom - maxF, origBottom - minF)
        }
        ArtboardResizeCorner.BOTTOM_LEFT -> {
            right = origRight
            top = origY
            left = worldX.coerceIn(origRight - maxF, origRight - minF)
            bottom = worldY.coerceIn(origY + minF, origY + maxF)
        }
        ArtboardResizeCorner.BOTTOM_RIGHT -> {
            left = origX
            top = origY
            right = worldX.coerceIn(origX + minF, origX + maxF)
            bottom = worldY.coerceIn(origY + minF, origY + maxF)
        }
        ArtboardResizeCorner.LEFT -> {
            right = origRight
            top = origY
            bottom = origBottom
            left = worldX.coerceIn(origRight - maxF, origRight - minF)
        }
        ArtboardResizeCorner.RIGHT -> {
            left = origX
            top = origY
            bottom = origBottom
            right = worldX.coerceIn(origX + minF, origX + maxF)
        }
        ArtboardResizeCorner.TOP -> {
            left = origX
            right = origRight
            bottom = origBottom
            top = worldY.coerceIn(origBottom - maxF, origBottom - minF)
        }
        ArtboardResizeCorner.BOTTOM -> {
            left = origX
            right = origRight
            top = origY
            bottom = worldY.coerceIn(origY + minF, origY + maxF)
        }
    }
    val newW = kotlin.math.round(right - left).toInt().coerceIn(minSize, maxSize)
    val newH = kotlin.math.round(bottom - top).toInt().coerceIn(minSize, maxSize)
    val finalX = when (corner) {
        ArtboardResizeCorner.TOP_LEFT,
        ArtboardResizeCorner.BOTTOM_LEFT,
        ArtboardResizeCorner.LEFT -> origRight - newW
        else -> origX
    }
    val finalY = when (corner) {
        ArtboardResizeCorner.TOP_LEFT,
        ArtboardResizeCorner.TOP_RIGHT,
        ArtboardResizeCorner.TOP -> origBottom - newH
        else -> origY
    }
    return ArtboardBoundsResult(x = finalX, y = finalY, width = newW, height = newH)
}

internal fun MultiSelectAndArtboardMath.findContainedLayerIdsImpl(artboard: ArtboardState, layers: List<CanvasLayer>): Set<String> {
    val abRect = BoundsRect(
        artboard.x,
        artboard.y,
        artboard.x + artboard.width,
        artboard.y + artboard.height
    )
    val ids = HashSet<String>()
    for (layer in layers) {
        if (abRect.containsPoint(layer.x, layer.y)) {
            ids.add(layer.id)
        }
    }
    return ids
}

internal fun MultiSelectAndArtboardMath.formatPathCommandsImpl(tokens: List<PathToken>): String {
    val sb = StringBuilder(tokens.size * 18)
    for (i in tokens.indices) {
        if (i > 0) sb.append(' ')
        when (val t = tokens[i]) {
            is PathToken.MoveTo -> sb.append("M ").append(fmt(t.x)).append(' ').append(fmt(t.y))
            is PathToken.LineTo -> sb.append("L ").append(fmt(t.x)).append(' ').append(fmt(t.y))
            is PathToken.QuadTo -> sb.append("Q ")
                .append(fmt(t.cx)).append(' ').append(fmt(t.cy)).append(' ')
                .append(fmt(t.x)).append(' ').append(fmt(t.y))
            is PathToken.CubicTo -> sb.append("C ")
                .append(fmt(t.c1x)).append(' ').append(fmt(t.c1y)).append(' ')
                .append(fmt(t.c2x)).append(' ').append(fmt(t.c2y)).append(' ')
                .append(fmt(t.x)).append(' ').append(fmt(t.y))
            PathToken.Close -> sb.append('Z')
        }
    }
    return sb.toString()
}

internal fun MultiSelectAndArtboardMath.parsePathCommandsImpl(commands: String): List<PathToken> {
    if (commands.isEmpty()) return emptyList()
    val len = commands.length
    var idx = 0

    fun skipWs() {
        while (idx < len && commands[idx] <= ' ') idx++
    }

    fun nextToken(): String? {
        skipWs()
        if (idx >= len) return null
        val start = idx
        while (idx < len && commands[idx] > ' ') idx++
        return commands.substring(start, idx)
    }

    fun nextFloat(): Float? = nextToken()?.toFloatOrNull()

    val out = ArrayList<PathToken>(max(4, len / 18))
    while (idx < len) {
        val op = nextToken() ?: break
        when (op) {
            "M" -> {
                val x = nextFloat()
                val y = nextFloat()
                if (x != null && y != null) out.add(PathToken.MoveTo(x, y))
            }
            "L" -> {
                val x = nextFloat()
                val y = nextFloat()
                if (x != null && y != null) out.add(PathToken.LineTo(x, y))
            }
            "Q" -> {
                val cx = nextFloat()
                val cy = nextFloat()
                val x = nextFloat()
                val y = nextFloat()
                if (cx != null && cy != null && x != null && y != null) {
                    out.add(PathToken.QuadTo(cx, cy, x, y))
                }
            }
            "C" -> {
                val c1x = nextFloat()
                val c1y = nextFloat()
                val c2x = nextFloat()
                val c2y = nextFloat()
                val x = nextFloat()
                val y = nextFloat()
                if (c1x != null && c1y != null && c2x != null && c2y != null && x != null && y != null) {
                    out.add(PathToken.CubicTo(c1x, c1y, c2x, c2y, x, y))
                }
            }
            "Z" -> out.add(PathToken.Close)
        }
    }
    return out
}

internal fun MultiSelectAndArtboardMath.fmtImpl(v: Float): String {
    val safe = if (v.isFinite()) v else 0f
    val rounded = (kotlin.math.round(safe.toDouble() * 1_000_000.0) / 1_000_000.0).toFloat()
    return if (rounded == -0.0f) "0.0" else rounded.toString()
}

internal fun MultiSelectAndArtboardMath.computeWorkspaceBoundsImpl(project: ProjectState): BoundsRect {
    val absList = project.effectiveArtboards()
    var minX = Float.POSITIVE_INFINITY
    var minY = Float.POSITIVE_INFINITY
    var maxX = Float.NEGATIVE_INFINITY
    var maxY = Float.NEGATIVE_INFINITY
    for (ab in absList) {
        if (ab.x < minX) minX = ab.x
        if (ab.y < minY) minY = ab.y
        if (ab.x + ab.width > maxX) maxX = ab.x + ab.width
        if (ab.y + ab.height > maxY) maxY = ab.y + ab.height
    }
    if (!minX.isFinite()) return BoundsRect(0f, 0f, project.width.toFloat(), project.height.toFloat())
    return BoundsRect(minX, minY, maxX, maxY)
}

// =========================================================================
// Photoshop-Style Multi-Selection Group Scale (Fixed Aspect) & Rotation



internal fun MultiSelectAndArtboardMath.computeGroupScaleTransformImpl(
        origins: List<LayerOriginSnapshot>,
        anchorX: Float,
        anchorY: Float,
        scaleFactor: Float
    ): Map<String, GroupScaledPose> =
    computeGroupAxisScaleTransform(origins, anchorX, anchorY, scaleFactor, scaleFactor)

internal fun MultiSelectAndArtboardMath.computeGroupAxisScaleTransformImpl(
        origins: List<LayerOriginSnapshot>,
        anchorX: Float,
        anchorY: Float,
        scaleX: Float,
        scaleY: Float
    ): Map<String, GroupScaledPose> {
    val sx = scaleX.coerceAtLeast(0.001f)
    val sy = scaleY.coerceAtLeast(0.001f)
    val uniformScale = abs(sx - sy) <= 0.0005f
    val out = LinkedHashMap<String, GroupScaledPose>(origins.size)
    for (orig in origins) {
        val nx = anchorX + (orig.x - anchorX) * sx
        val ny = anchorY + (orig.y - anchorY) * sy
        val nw = (orig.width * sx).coerceAtLeast(0.5f)
        val nh = (orig.height * sy).coerceAtLeast(0.5f)
        val nfs = if (orig.fontSize > 0f && uniformScale) {
            (orig.fontSize * sx).coerceAtLeast(0.5f)
        } else {
            orig.fontSize
        }
        out[orig.id] = GroupScaledPose(orig.id, nx, ny, nw, nh, nfs)
    }
    return out
}

internal fun MultiSelectAndArtboardMath.computeGroupRotateTransformImpl(
        origins: List<LayerOriginSnapshot>,
        pivotX: Float,
        pivotY: Float,
        deltaDeg: Float
    ): Map<String, GroupRotatedPose> {
    val rad = deltaDeg * PI / 180.0
    val cs = cos(rad).toFloat()
    val sn = sin(rad).toFloat()
    val out = LinkedHashMap<String, GroupRotatedPose>(origins.size)
    for (orig in origins) {
        val dx = orig.x - pivotX
        val dy = orig.y - pivotY
        val nx = pivotX + dx * cs - dy * sn
        val ny = pivotY + dx * sn + dy * cs
        var rot = orig.rotation + deltaDeg
        while (rot > 180f) rot -= 360f
        while (rot < -180f) rot += 360f
        out[orig.id] = GroupRotatedPose(orig.id, nx, ny, rot)
    }
    return out
}

// =========================================================================
// Artboard Snap & Figma-Style Layout Frames
// =========================================================================


internal fun MultiSelectAndArtboardMath.computeArtboardSnapDeltaImpl(
        draggedId: String,
        rawX: Float,
        rawY: Float,
        draggedW: Int,
        draggedH: Int,
        allArtboards: List<ArtboardState>,
        thresholdWorld: Float = 24f
    ): ArtboardSnapResult {
    val w = draggedW.toFloat()
    val h = draggedH.toFloat()
    val rawCx = rawX + w * 0.5f
    val rawR = rawX + w
    val rawCy = rawY + h * 0.5f
    val rawB = rawY + h

    var bestDx = 0f
    var bestDistX = thresholdWorld
    var guideX: Float? = null

    var bestDy = 0f
    var bestDistY = thresholdWorld
    var guideY: Float? = null

    for (other in allArtboards) {
        if (other.id == draggedId) continue
        val oL = other.x
        val oCx = other.x + other.width * 0.5f
        val oR = other.x + other.width
        val oT = other.y
        val oCy = other.y + other.height * 0.5f
        val oB = other.y + other.height

        val candXTargets = floatArrayOf(oL, oCx, oR)
        val candXSrcs = floatArrayOf(rawX, rawCx, rawR)
        for (t in candXTargets) {
            for (s in candXSrcs) {
                val d = t - s
                if (abs(d) < abs(bestDistX)) {
                    bestDistX = abs(d)
                    bestDx = d
                    guideX = t
                }
            }
        }

        val candYTargets = floatArrayOf(oT, oCy, oB)
        val candYSrcs = floatArrayOf(rawY, rawCy, rawB)
        for (t in candYTargets) {
            for (s in candYSrcs) {
                val d = t - s
                if (abs(d) < abs(bestDistY)) {
                    bestDistY = abs(d)
                    bestDy = d
                    guideY = t
                }
            }
        }
    }
    return ArtboardSnapResult(
        snappedX = rawX + bestDx,
        snappedY = rawY + bestDy,
        guideX = guideX,
        guideY = guideY
    )
}

/**
 * Snaps an active artboard corner resize against sibling artboard edges/centers AND sibling
 * artboard dimensions (width/height matching), working identically when growing or shrinking.
 */
internal fun MultiSelectAndArtboardMath.computeArtboardResizeSnapImpl(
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
    ): ArtboardResizeSnapResult {
    val raw = resizeArtboardBounds(origX, origY, origW, origH, corner, worldX, worldY, minSize)
    if (allArtboards.size <= 1) {
        return ArtboardResizeSnapResult(raw.x, raw.y, raw.width, raw.height, null, null, false, false)
    }

    val anchorLeft = origX
    val anchorTop = origY
    val anchorRight = origX + origW.toFloat()
    val anchorBottom = origY + origH.toFloat()

    val resizeX = corner != ArtboardResizeCorner.TOP && corner != ArtboardResizeCorner.BOTTOM
    val resizeY = corner != ArtboardResizeCorner.LEFT && corner != ArtboardResizeCorner.RIGHT
    val dragLeftSide = corner == ArtboardResizeCorner.TOP_LEFT ||
        corner == ArtboardResizeCorner.BOTTOM_LEFT ||
        corner == ArtboardResizeCorner.LEFT
    val dragTopSide = corner == ArtboardResizeCorner.TOP_LEFT ||
        corner == ArtboardResizeCorner.TOP_RIGHT ||
        corner == ArtboardResizeCorner.TOP

    val rawEdgeX = if (dragLeftSide) raw.x else (raw.x + raw.width.toFloat())
    val rawEdgeY = if (dragTopSide) raw.y else (raw.y + raw.height.toFloat())

    var bestEdgeX = rawEdgeX
    var bestDistX = thresholdWorld
    var guideX: Float? = null
    var matchedW = false

    var bestEdgeY = rawEdgeY
    var bestDistY = thresholdWorld
    var guideY: Float? = null
    var matchedH = false

    for (other in allArtboards) {
        if (other.id == resizedId) continue
        val oL = other.x
        val oCx = other.x + other.width * 0.5f
        val oR = other.x + other.width
        val oT = other.y
        val oCy = other.y + other.height * 0.5f
        val oB = other.y + other.height

        if (resizeX) {
            // Edge/center X alignment
            for (tx in floatArrayOf(oL, oCx, oR)) {
                val candW = if (dragLeftSide) (anchorRight - tx) else (tx - anchorLeft)
                if (candW < minSize || candW > 8192f) continue
                val d = abs(tx - rawEdgeX)
                if (d < bestDistX) {
                    bestDistX = d
                    bestEdgeX = tx
                    guideX = tx
                    matchedW = false
                }
            }
            // Sibling width matching (growing or shrinking)
            val widthMatchEdgeX = if (dragLeftSide) (anchorRight - other.width) else (anchorLeft + other.width)
            val widthMatchDist = abs(widthMatchEdgeX - rawEdgeX)
            if (other.width in minSize..8192 && widthMatchDist <= bestDistX) {
                bestDistX = widthMatchDist
                bestEdgeX = widthMatchEdgeX
                guideX = widthMatchEdgeX
                matchedW = true
            }
        }

        if (resizeY) {
            // Edge/center Y alignment
            for (ty in floatArrayOf(oT, oCy, oB)) {
                val candH = if (dragTopSide) (anchorBottom - ty) else (ty - anchorTop)
                if (candH < minSize || candH > 8192f) continue
                val d = abs(ty - rawEdgeY)
                if (d < bestDistY) {
                    bestDistY = d
                    bestEdgeY = ty
                    guideY = ty
                    matchedH = false
                }
            }
            // Sibling height matching (growing or shrinking)
            val heightMatchEdgeY = if (dragTopSide) (anchorBottom - other.height) else (anchorTop + other.height)
            val heightMatchDist = abs(heightMatchEdgeY - rawEdgeY)
            if (other.height in minSize..8192 && heightMatchDist <= bestDistY) {
                bestDistY = heightMatchDist
                bestEdgeY = heightMatchEdgeY
                guideY = heightMatchEdgeY
                matchedH = true
            }
        }
    }

    val finalW = if (!resizeX) {
        origW
    } else if (dragLeftSide) {
        (anchorRight - bestEdgeX).roundToInt().coerceIn(minSize, 8192)
    } else {
        (bestEdgeX - anchorLeft).roundToInt().coerceIn(minSize, 8192)
    }
    val finalH = if (!resizeY) {
        origH
    } else if (dragTopSide) {
        (anchorBottom - bestEdgeY).roundToInt().coerceIn(minSize, 8192)
    } else {
        (bestEdgeY - anchorTop).roundToInt().coerceIn(minSize, 8192)
    }
    val finalX = if (resizeX && dragLeftSide) anchorRight - finalW.toFloat() else anchorLeft
    val finalY = if (resizeY && dragTopSide) anchorBottom - finalH.toFloat() else anchorTop

    return ArtboardResizeSnapResult(
        x = finalX,
        y = finalY,
        width = finalW,
        height = finalH,
        guideX = guideX,
        guideY = guideY,
        matchedWidth = matchedW,
        matchedHeight = matchedH
    )
}

// =========================================================================
// Photoshop / Illustrator-Style Layer Grouping, Folders & Hierarchy Helpers
// =========================================================================

