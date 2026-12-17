package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathIterator
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Region
import android.os.Build
import androidx.annotation.RequiresApi
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.engine.render.ShapeAndVectorRenderer
import com.tzerone.tzphotoedit.engine.render.TextLayerRenderer
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class VectorBooleanOp(val label: String) {
    UNITE("Unite"),
    SUBTRACT("Subtract"),
    INTERSECT("Intersect"),
    EXCLUDE("Exclude")
}

enum class ShapeBuilderMode { MERGE, SUBTRACT, CUT }

/**
 * Adobe Illustrator-grade Vector Pathfinder & Interactive Shape Builder Engine.
 * Supports ShapeLayer, TextLayer (pure glyph outline vector paths via Paint.getTextPath),
 * BezierLayer, and ArrowLayer with zero bitmap rasterization bottlenecks.
 */
object VectorBooleanEngine {

    fun isBooleanSupported(layer: CanvasLayer?): Boolean {
        return layer is ShapeLayer ||
            layer is TextLayer ||
            layer is BezierLayer ||
            layer is ArrowLayer
    }

    fun findOverlappingGroupForLayer(project: ProjectState, seedLayer: CanvasLayer): List<CanvasLayer> {
        if (!isBooleanSupported(seedLayer)) return emptyList()
        val candidates = project.layers.filter { !it.hidden && !it.locked && isBooleanSupported(it) }
        val seedAabb = MultiSelectAndArtboardMath.computeLayerAabb(seedLayer)
        val group = candidates.filter { cand ->
            cand.id == seedLayer.id || MultiSelectAndArtboardMath.computeLayerAabb(cand).intersects(seedAabb)
        }
        return if (group.size >= 2) group else listOf(seedLayer)
    }

    fun extractWorldVectorPath(context: Context, layer: CanvasLayer): Path {
        return when (layer) {
            is ShapeLayer -> {
                val p = ShapeAndVectorRenderer.buildLocalShapePath(layer)
                val mat = Matrix()
                if (layer.rotation != 0f) mat.postRotate(layer.rotation)
                mat.postTranslate(layer.x, layer.y)
                p.transform(mat)
                p
            }
            is TextLayer -> TextLayerRenderer.extractWorldVectorPath(context, layer)
            is BezierLayer -> {
                val p = Path()
                ShapeAndVectorRenderer.buildBezierPathInto(p, layer.anchors, layer.closed, layer.width, layer.height)
                val mat = Matrix()
                if (layer.rotation != 0f) mat.postRotate(layer.rotation)
                mat.postTranslate(layer.x, layer.y)
                p.transform(mat)
                p
            }
            is ArrowLayer -> {
                val p = Path()
                ShapePathBuilder.buildArrowOutlinePath(
                    outPath = p,
                    totalWidth = layer.width,
                    stemWidth = layer.stemWidth,
                    headSize = layer.headSize,
                    startStyle = layer.startStyle,
                    endStyle = layer.endStyle
                )
                val mat = Matrix()
                if (layer.rotation != 0f) mat.postRotate(layer.rotation)
                mat.postTranslate(layer.x, layer.y)
                p.transform(mat)
                p
            }
            else -> Path()
        }
    }

    fun hasNonEmptyArea(path: Path): Boolean {
        if (path.isEmpty) return false
        val b = RectF()
        path.computeBounds(b, true)
        if (b.width() < 2f || b.height() < 2f) return false
        val size = 28
        val rgn = Region()
        val clip = Region(0, 0, size, size)
        val mapped = Path(path)
        val m = Matrix().apply {
            postTranslate(-b.left, -b.top)
            postScale(size / max(b.width(), 1f), size / max(b.height(), 1f))
        }
        mapped.transform(m)
        return rgn.setPath(mapped, clip) && !rgn.isEmpty
    }

    internal fun serializePathToNormalizedCvp(
        worldPath: Path,
        bounds: RectF,
        flatStepPx: Float = 0.45f
    ): SerializedVectorPath? = serializePathToNormalizedCvpImpl(worldPath, bounds, flatStepPx)
    internal fun extractTokensViaPathIterator(
        path: Path,
        cx: Float,
        cy: Float,
        invW: Float,
        invH: Float
    ): List<PathToken> = extractTokensViaPathIteratorImpl(path, cx, cy, invW, invH)
    internal fun emitConicAsQuads(
        tokens: MutableList<PathToken>,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        w: Float,
        cx: Float,
        cy: Float,
        invW: Float,
        invH: Float,
        depth: Int
    ) = emitConicAsQuadsImpl(tokens, x0, y0, x1, y1, x2, y2, w, cx, cy, invW, invH, depth)
    internal fun extractTokensViaPathMeasure(
        path: Path,
        cx: Float,
        cy: Float,
        invW: Float,
        invH: Float,
        flatStepPx: Float
    ): List<PathToken> = extractTokensViaPathMeasureImpl(path, cx, cy, invW, invH, flatStepPx)
    internal fun sanitizePath(path: Path, flatStepPx: Float = 0.45f): Path = sanitizePathImpl(path, flatStepPx)
    fun serializeWorldPathToShapeLayer(
        worldPath: Path,
        templateLayer: CanvasLayer,
        id: String,
        name: String
    ): ShapeLayer? {
        if (worldPath.isEmpty) return null
        val cleanPath = sanitizePath(worldPath, flatStepPx = 0.45f)
        if (cleanPath.isEmpty) return null
        val bounds = RectF()
        cleanPath.computeBounds(bounds, true)
        if (bounds.width() < 0.8f || bounds.height() < 0.8f) return null
        val w = bounds.width().coerceAtLeast(4f)
        val h = bounds.height().coerceAtLeast(4f)
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val cvp = serializePathToNormalizedCvp(cleanPath, bounds, flatStepPx = 0.45f) ?: return null
        return createStyledShapeFromTemplate(
            template = templateLayer,
            id = id,
            name = name,
            cx = cx,
            cy = cy,
            w = w,
            h = h,
            cvp = cvp
        )
    }

    internal fun createStyledShapeFromTemplate(
        template: CanvasLayer,
        id: String,
        name: String,
        cx: Float,
        cy: Float,
        w: Float,
        h: Float,
        cvp: SerializedVectorPath
    ): ShapeLayer {
        return when (template) {
            is ShapeLayer -> template.copy(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                rotation = 0f,
                rotX = 0f,
                rotY = 0f,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                cornerRadius = 0,
                cornerRadii = null,
                maskEnabled = false,
                perspectiveEnabled = false,
                customVectorPath = cvp
            )
            is TextLayer -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                opacity = template.opacity,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                fillType = template.effectiveFillType(),
                fillOpacity = template.fillOpacity,
                colorEnabled = true,
                color = template.effectiveFillColor(),
                gradient = template.gradient,
                textureUri = template.textureUri,
                stroke = template.stroke,
                shadow = template.shadow,
                innerShadow = template.innerShadow,
                emboss = template.emboss,
                threeD = template.threeD,
                threeDShadow = template.threeDShadow,
                customVectorPath = cvp
            )
            is BezierLayer -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                opacity = template.opacity,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                fillType = template.fillType,
                colorEnabled = true,
                color = if (template.fillEnabled) template.color else template.stroke.color,
                gradient = template.gradient,
                stroke = template.stroke,
                shadow = template.shadow,
                customVectorPath = cvp
            )
            is ArrowLayer -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                opacity = template.opacity,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                fillType = template.fillType,
                colorEnabled = true,
                color = template.color,
                gradient = template.gradient,
                stroke = template.stroke,
                shadow = template.shadow,
                customVectorPath = cvp
            )
            else -> ShapeLayer(
                id = id,
                name = name,
                x = cx,
                y = cy,
                width = w,
                height = h,
                shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
                colorEnabled = true,
                customVectorPath = cvp
            )
        }
    }

    /**
     * Executes single-shot Pathfinder / Boolean operation on selected vector-capable layers
     * (`ShapeLayer`, `TextLayer`, `BezierLayer`, `ArrowLayer`) in project Z-order.
     */
    fun executeBooleanOp(
        context: Context,
        project: ProjectState,
        selectedIds: Set<String>,
        op: VectorBooleanOp
    ): Pair<ProjectState, String?>? {
        val ordered = project.layers.filter { it.id in selectedIds && isBooleanSupported(it) }
        if (ordered.size < 2) return null

        val paths = ordered.map { extractWorldVectorPath(context, it) }
        val resultPath = Path(paths.first())
        for (i in 1 until paths.size) {
            val next = paths[i]
            val ok = when (op) {
                VectorBooleanOp.UNITE -> resultPath.op(next, Path.Op.UNION)
                VectorBooleanOp.SUBTRACT -> resultPath.op(next, Path.Op.DIFFERENCE)
                VectorBooleanOp.INTERSECT -> resultPath.op(next, Path.Op.INTERSECT)
                VectorBooleanOp.EXCLUDE -> resultPath.op(next, Path.Op.XOR)
            }
            if (!ok) return null
        }

        if (!hasNonEmptyArea(resultPath)) {
            return project to null
        }

        val templateLayer = ordered.firstOrNull { it is ShapeLayer } ?: ordered.first()
        val newId = "shp_bool_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        val labelName = when (op) {
            VectorBooleanOp.UNITE -> "Merged Shape"
            VectorBooleanOp.SUBTRACT -> "Subtracted Shape"
            VectorBooleanOp.INTERSECT -> "Intersected Shape"
            VectorBooleanOp.EXCLUDE -> "Excluded Shape"
        }
        val created = serializeWorldPathToShapeLayer(resultPath, templateLayer, newId, labelName)
            ?: return project to null

        val insertIdx = project.layers.indexOfLast { it.id in selectedIds }.coerceAtLeast(0)
        val remaining = ArrayList<CanvasLayer>(project.layers.size)
        var inserted = false
        for (i in project.layers.indices) {
            val layer = project.layers[i]
            if (layer.id in selectedIds && isBooleanSupported(layer)) {
                if (i == insertIdx && !inserted) {
                    remaining.add(created)
                    inserted = true
                }
            } else {
                remaining.add(layer)
            }
        }
        if (!inserted) remaining.add(created)
        return project.copy(layers = remaining) to created.id
    }

    data class ShapeBuilderCell(
        val id: Int,
        val path: Path,
        val bounds: RectF,
        val previewColor: Int,
        val templateLayer: CanvasLayer,
        val deleted: Boolean = false,
        val rings: List<List<PlanarShapeBuilderMath.Pt>> = emptyList(),
        val overrideColor: Int? = null
    ) {
        fun buildRegion(clip: Region): Region {
            val r = Region()
            r.setPath(path, clip)
            return r
        }
    }

    internal fun flattenPathContours(
        path: Path,
        flatStepPx: Float = 0.35f
    ): List<List<PlanarShapeBuilderMath.Pt>> = flattenPathContoursImpl(path, flatStepPx)
    internal fun flattenContoursViaPathIterator(path: Path): List<List<PlanarShapeBuilderMath.Pt>> = flattenContoursViaPathIteratorImpl(path)
    internal fun buildPathFromExtractedFace(face: PlanarShapeBuilderMath.ExtractedFace): Path = buildPathFromExtractedFaceImpl(face)
    class ShapeBuilderSession private constructor(
        val participatingLayerIds: Set<String>,
        val insertIndex: Int,
        private var clipRegion: Region
    ) {
        var mode: ShapeBuilderMode = ShapeBuilderMode.MERGE
        var cutStraightMode: Boolean = true
        var activeColor: Int = Color.WHITE
        var hasCustomColor: Boolean = false

        fun setColor(color: Int) {
            activeColor = color
            hasCustomColor = true
        }
        var cells: MutableList<ShapeBuilderCell> = mutableListOf()
            private set
        var highlightedCellIds: LinkedHashSet<Int> = linkedSetOf()
        var dragTrailPoints: MutableList<Pair<Float, Float>> = mutableListOf()
        private val undoStack = ArrayDeque<List<ShapeBuilderCell>>()
        private var nextCellId = 1
        var hasEdited: Boolean = false
            private set

        private val cellRegions = HashMap<Int, Region>()

        fun canUndo(): Boolean = undoStack.isNotEmpty()

        fun rebuildRegions() {
            cellRegions.clear()
            val totalB = RectF()
            var any = false
            for (c in cells) {
                if (!c.deleted) {
                    if (!any) {
                        totalB.set(c.bounds)
                        any = true
                    } else {
                        totalB.union(c.bounds)
                    }
                }
            }
            if (any) {
                clipRegion = Region(
                    floor(totalB.left - 32f).toInt(),
                    floor(totalB.top - 32f).toInt(),
                    ceil(totalB.right + 32f).toInt(),
                    ceil(totalB.bottom + 32f).toInt()
                )
            }
            for (c in cells) {
                if (!c.deleted) {
                    cellRegions[c.id] = c.buildRegion(clipRegion)
                }
            }
        }

        fun findCellAt(worldX: Float, worldY: Float, invScale: Float = 1f): ShapeBuilderCell? {
            val edgeTol = (6.5 * invScale.coerceIn(0.4f, 6.0f)).coerceIn(1.2, 18.0)
            val activeCells = cells.filter { !it.deleted }
            if (activeCells.isEmpty()) return null
            val cellRingsList = activeCells.map { cell ->
                if (cell.rings.isNotEmpty()) cell.rings else flattenPathContours(cell.path, 0.4f)
            }
            val hitIdx = PlanarShapeBuilderMath.findHitCellIndex(
                px = worldX.toDouble(),
                py = worldY.toDouble(),
                cellPolys = cellRingsList,
                edgeTol = edgeTol
            )
            if (hitIdx in activeCells.indices) {
                return activeCells[hitIdx]
            }
            val ix = worldX.roundToInt()
            val iy = worldY.roundToInt()
            for (i in activeCells.indices.reversed()) {
                val cell = activeCells[i]
                val rgn = cellRegions[cell.id]
                if (rgn != null && rgn.contains(ix, iy)) {
                    return cell
                }
            }
            return null
        }

        fun findCellsAlongSegment(
            x0: Float,
            y0: Float,
            x1: Float,
            y1: Float,
            invScale: Float = 1f
        ): List<ShapeBuilderCell> {
            val edgeTol = (6.5 * invScale.coerceIn(0.4f, 6.0f)).coerceIn(1.2, 18.0)
            val activeCells = cells.filter { !it.deleted }
            if (activeCells.isEmpty()) return emptyList()
            val cellRingsList = activeCells.map { cell ->
                if (cell.rings.isNotEmpty()) cell.rings else flattenPathContours(cell.path, 0.4f)
            }
            val hitIndices = PlanarShapeBuilderMath.findCellsAlongSegment(
                x0 = x0.toDouble(),
                y0 = y0.toDouble(),
                x1 = x1.toDouble(),
                y1 = y1.toDouble(),
                cellPolys = cellRingsList,
                edgeTol = edgeTol
            )
            return hitIndices.mapNotNull { idx -> activeCells.getOrNull(idx) }
        }

        private fun pushUndo() {
            if (undoStack.size >= 30) undoStack.removeFirst()
            undoStack.addLast(cells.map { it.copy(path = Path(it.path), bounds = RectF(it.bounds)) })
        }

        fun undo(): Boolean {
            if (undoStack.isEmpty()) return false
            cells = undoStack.removeLast().toMutableList()
            highlightedCellIds.clear()
            dragTrailPoints.clear()
            rebuildRegions()
            hasEdited = undoStack.isNotEmpty()
            return true
        }

        fun commitGesture(cellIds: Set<Int>): Boolean {
            if (cellIds.isEmpty()) return false
            if (mode == ShapeBuilderMode.MERGE) {
                if (cellIds.size == 1) {
                    if (!hasCustomColor) return false
                    val targetId = cellIds.first()
                    val idx = cells.indexOfFirst { !it.deleted && it.id == targetId }
                    if (idx < 0) return false
                    pushUndo()
                    cells[idx] = cells[idx].copy(
                        previewColor = activeColor,
                        overrideColor = activeColor
                    )
                    hasEdited = true
                    rebuildRegions()
                    return true
                }
                if (cellIds.size < 2) return false
                val toMerge = cells.filter { !it.deleted && it.id in cellIds }
                if (toMerge.size < 2) return false
                pushUndo()

                val mergeInputs = ArrayList<PlanarShapeBuilderMath.ClosedInputPoly>(toMerge.size)
                toMerge.forEachIndexed { idx, cell ->
                    val rawRings = if (cell.rings.isNotEmpty()) cell.rings else flattenPathContours(cell.path, flatStepPx = 0.35f)
                    val cellRings = PlanarShapeBuilderMath.cleanAndFilterRings(rawRings, minArea = 1.0, minThickness = 0.2)
                    if (cellRings.isNotEmpty()) {
                        mergeInputs.add(
                            PlanarShapeBuilderMath.ClosedInputPoly(
                                ownerIndex = idx,
                                color = cell.previewColor,
                                rings = cellRings
                            )
                        )
                    }
                }

                val mergedFaces = if (mergeInputs.size >= 2) {
                    PlanarShapeBuilderMath.mergeFaces(mergeInputs, weldEps = 0.35)
                } else emptyList()

                val validFaces = mergedFaces.mapNotNull { face ->
                    val outer = PlanarShapeBuilderMath.cleanupPolygonRing(face.outer)
                    if (PlanarShapeBuilderMath.isSliverOrDegenerateRing(outer, minArea = 1.5, minThickness = 0.25)) {
                        null
                    } else {
                        val cleanHoles = PlanarShapeBuilderMath.cleanAndFilterRings(face.holes, minArea = 1.5, minThickness = 0.25)
                        face.copy(outer = outer, holes = cleanHoles)
                    }
                }

                if (validFaces.isNotEmpty()) {
                    cells.removeAll { it.id in cellIds }
                    for (face in validFaces) {
                        val facePath = buildPathFromExtractedFace(face)
                        val b = RectF()
                        facePath.computeBounds(b, true)
                        if (b.width() < 0.8f || b.height() < 0.8f) continue
                        val faceRings = ArrayList<List<PlanarShapeBuilderMath.Pt>>(1 + face.holes.size).apply {
                            add(face.outer)
                            addAll(face.holes)
                        }
                        cells.add(
                            ShapeBuilderCell(
                                id = nextCellId++,
                                path = facePath,
                                bounds = b,
                                previewColor = activeColor,
                                templateLayer = toMerge.first().templateLayer,
                                deleted = false,
                                rings = faceRings,
                                overrideColor = activeColor
                            )
                        )
                    }
                    hasEdited = true
                    rebuildRegions()
                    return true
                }

                // Fallback only if topological inputs were empty
                val rawUnion = Path(toMerge.first().path)
                for (i in 1 until toMerge.size) {
                    rawUnion.op(toMerge[i].path, Path.Op.UNION)
                }
                val cleanUnion = sanitizePath(rawUnion, flatStepPx = 0.35f)
                val b = RectF()
                cleanUnion.computeBounds(b, true)
                cells.removeAll { it.id in cellIds }
                if (b.width() >= 0.8f && b.height() >= 0.8f) {
                    val cleanRings = PlanarShapeBuilderMath.cleanAndFilterRings(
                        flattenPathContours(cleanUnion, flatStepPx = 0.35f),
                        minArea = 1.5,
                        minThickness = 0.25
                    )
                    cells.add(
                        ShapeBuilderCell(
                            id = nextCellId++,
                            path = cleanUnion,
                            bounds = b,
                            previewColor = activeColor,
                            templateLayer = toMerge.first().templateLayer,
                            deleted = false,
                            rings = cleanRings,
                            overrideColor = activeColor
                        )
                    )
                }
                hasEdited = true
                rebuildRegions()
                return true
            } else {
                val targetCells = cells.filter { !it.deleted && it.id in cellIds }
                if (targetCells.isEmpty()) return false
                val targetRingsList = targetCells.map { c ->
                    if (c.rings.isNotEmpty()) c.rings else flattenPathContours(c.path, 0.4f)
                }.filter { it.isNotEmpty() }

                val deleteIds = LinkedHashSet<Int>(cellIds)
                if (targetRingsList.isNotEmpty()) {
                    for (c in cells) {
                        if (c.deleted || c.id in deleteIds) continue
                        val cRings = if (c.rings.isNotEmpty()) c.rings else flattenPathContours(c.path, 0.4f)
                        if (cRings.isNotEmpty() && PlanarShapeBuilderMath.isAdjacentMicroSliver(cRings, targetRingsList)) {
                            deleteIds.add(c.id)
                        }
                    }
                }

                pushUndo()
                for (i in cells.indices) {
                    if (cells[i].id in deleteIds) {
                        cells[i] = cells[i].copy(deleted = true)
                    }
                }
                hasEdited = true
                rebuildRegions()
                return true
            }
        }

        fun cutWithPolyline(rawPoints: List<Pair<Float, Float>>, straightLine: Boolean = cutStraightMode): Boolean {
            if (rawPoints.size < 2) return false
            val activeCells = cells.filter { !it.deleted }
            if (activeCells.isEmpty()) return false

            val rawPts = rawPoints.map { PlanarShapeBuilderMath.Pt(it.first.toDouble(), it.second.toDouble()) }
            val linePts = if (straightLine || rawPts.size == 2) {
                listOf(rawPts.first(), rawPts.last())
            } else {
                PlanarShapeBuilderMath.simplifyPolyline(rawPts, 1.1)
            }
            if (linePts.size < 2) return false

            var lineLen = 0.0
            for (i in 0 until linePts.lastIndex) {
                lineLen += hypot(linePts[i + 1].x - linePts[i].x, linePts[i + 1].y - linePts[i].y)
            }
            if (lineLen < 4.0) return false

            val closedInputs = ArrayList<PlanarShapeBuilderMath.ClosedInputPoly>(activeCells.size)
            for (idx in activeCells.indices) {
                val cell = activeCells[idx]
                val rawRings = if (cell.rings.isNotEmpty()) cell.rings else flattenPathContours(cell.path, flatStepPx = 0.35f)
                val rings = PlanarShapeBuilderMath.cleanAndFilterRings(rawRings, minArea = 1.0, minThickness = 0.2)
                if (rings.isNotEmpty()) {
                    closedInputs.add(
                        PlanarShapeBuilderMath.ClosedInputPoly(
                            ownerIndex = idx,
                            color = cell.previewColor,
                            rings = rings
                        )
                    )
                }
            }
            if (closedInputs.isEmpty()) return false

            // Snap/extend endpoints slightly if user lifted finger within 4px of a cell boundary
            val adjustedLine = extendNearBoundaryEndpoints(linePts, closedInputs)

            val faces = PlanarShapeBuilderMath.extractFaces(
                closedPolys = closedInputs,
                openPolylines = listOf(adjustedLine),
                weldEps = 0.08
            ).filter { f ->
                val outer = PlanarShapeBuilderMath.cleanupPolygonRing(f.outer)
                !PlanarShapeBuilderMath.isSliverOrDegenerateRing(outer, minArea = 1.2, minThickness = 0.2)
            }
            if (faces.size <= activeCells.size) return false

            pushUndo()
            val deletedCells = cells.filter { it.deleted }
            val newCells = ArrayList<ShapeBuilderCell>(faces.size + deletedCells.size)
            newCells.addAll(deletedCells)
            for (f in faces) {
                val outerClean = PlanarShapeBuilderMath.cleanupPolygonRing(f.outer)
                val cleanHoles = PlanarShapeBuilderMath.cleanAndFilterRings(f.holes, minArea = 1.2, minThickness = 0.2)
                val cleanFace = f.copy(outer = outerClean, holes = cleanHoles)
                val parentCell = activeCells.getOrNull(f.topOwnerIndex) ?: activeCells.first()
                val facePath = buildPathFromExtractedFace(cleanFace)
                val b = RectF()
                facePath.computeBounds(b, true)
                if (b.width() < 0.8f || b.height() < 0.8f) continue
                val faceRings = ArrayList<List<PlanarShapeBuilderMath.Pt>>(1 + cleanHoles.size).apply {
                    add(outerClean)
                    addAll(cleanHoles)
                }
                newCells.add(
                    ShapeBuilderCell(
                        id = nextCellId++,
                        path = facePath,
                        bounds = b,
                        previewColor = parentCell.previewColor,
                        templateLayer = parentCell.templateLayer,
                        deleted = false,
                        rings = faceRings
                    )
                )
            }
            cells = newCells
            hasEdited = true
            rebuildRegions()
            return true
        }

        private fun extendNearBoundaryEndpoints(
            pts: List<PlanarShapeBuilderMath.Pt>,
            polys: List<PlanarShapeBuilderMath.ClosedInputPoly>
        ): List<PlanarShapeBuilderMath.Pt> {
            if (pts.size < 2) return pts
            val mutable = pts.toMutableList()
            val p0 = mutable[0]
            val p1 = mutable[1]
            val dx0 = p0.x - p1.x
            val dy0 = p0.y - p1.y
            val len0 = hypot(dx0, dy0)
            if (len0 > 1e-3 && isNearAnyEdge(p0, polys, 4.0)) {
                mutable[0] = PlanarShapeBuilderMath.Pt(p0.x + (dx0 / len0) * 4.5, p0.y + (dy0 / len0) * 4.5)
            }
            val pn = mutable[mutable.lastIndex]
            val prev = mutable[mutable.lastIndex - 1]
            val dxn = pn.x - prev.x
            val dyn = pn.y - prev.y
            val lenn = hypot(dxn, dyn)
            if (lenn > 1e-3 && isNearAnyEdge(pn, polys, 4.0)) {
                mutable[mutable.lastIndex] = PlanarShapeBuilderMath.Pt(pn.x + (dxn / lenn) * 4.5, pn.y + (dyn / lenn) * 4.5)
            }
            return mutable
        }

        private fun isNearAnyEdge(
            pt: PlanarShapeBuilderMath.Pt,
            polys: List<PlanarShapeBuilderMath.ClosedInputPoly>,
            tol: Double
        ): Boolean {
            for (poly in polys) {
                for (ring in poly.rings) {
                    if (ring.size < 2) continue
                    for (i in ring.indices) {
                        val a = ring[i]
                        val b = ring[(i + 1) % ring.size]
                        val dx = b.x - a.x
                        val dy = b.y - a.y
                        val lenSq = dx * dx + dy * dy
                        val d = if (lenSq <= 1e-9) hypot(pt.x - a.x, pt.y - a.y) else {
                            val t = (((pt.x - a.x) * dx + (pt.y - a.y) * dy) / lenSq).coerceIn(0.0, 1.0)
                            hypot(pt.x - (a.x + t * dx), pt.y - (a.y + t * dy))
                        }
                        if (d <= tol) return true
                    }
                }
            }
            return false
        }

        fun applyToProject(project: ProjectState): Pair<ProjectState, Set<String>> {
            val activeCells = cells.filter { !it.deleted }
            val resultShapes = ArrayList<ShapeLayer>(activeCells.size)
            val stamp = System.currentTimeMillis()
            val seq = MediaImportHelper.nextSequenceId()
            activeCells.forEachIndexed { idx, cell ->
                val created = serializeWorldPathToShapeLayer(
                    worldPath = cell.path,
                    templateLayer = cell.templateLayer,
                    id = "shp_sb_${stamp}_${seq}_$idx",
                    name = if (activeCells.size == 1) "Built Shape" else "Shape Part ${idx + 1}"
                )
                if (created != null) {
                    val finalShape = if (cell.overrideColor != null) {
                        created.copy(
                            fillType = FillType.COLOR,
                            colorEnabled = true,
                            color = cell.overrideColor,
                            textureUri = null
                        )
                    } else {
                        created
                    }
                    resultShapes.add(finalShape)
                }
            }
            val newLayers = ArrayList<CanvasLayer>(project.layers.size + resultShapes.size)
            var inserted = false
            for (i in project.layers.indices) {
                val l = project.layers[i]
                if (l.id in participatingLayerIds) {
                    if (i == insertIndex && !inserted) {
                        newLayers.addAll(resultShapes)
                        inserted = true
                    }
                } else {
                    newLayers.add(l)
                }
            }
            if (!inserted) {
                newLayers.addAll(resultShapes)
            }
            return project.copy(layers = newLayers) to resultShapes.map { it.id }.toCollection(LinkedHashSet())
        }

        companion object {
            fun create(
                context: Context,
                project: ProjectState,
                targetLayers: List<CanvasLayer>
            ): ShapeBuilderSession? {
                val valid = targetLayers.filter { isBooleanSupported(it) }
                if (valid.isEmpty()) return null

                val closedInputs = ArrayList<PlanarShapeBuilderMath.ClosedInputPoly>(valid.size)
                val closedLayerRefs = ArrayList<Pair<CanvasLayer, Int>>(valid.size)
                val openPolylines = ArrayList<List<PlanarShapeBuilderMath.Pt>>()
                val totalBounds = RectF()
                val tmpB = RectF()
                var hasAnyBounds = false

                for (layer in valid) {
                    val p = extractWorldVectorPath(context, layer)
                    if (p.isEmpty) continue
                    p.computeBounds(tmpB, true)
                    if (!hasAnyBounds) {
                        totalBounds.set(tmpB)
                        hasAnyBounds = true
                    } else {
                        totalBounds.union(tmpB)
                    }
                    val col = when (layer) {
                        is ShapeLayer -> layer.effectiveFillColor()
                        is TextLayer -> layer.effectiveFillColor()
                        is BezierLayer -> if (layer.fillEnabled) layer.color else layer.stroke.color
                        is ArrowLayer -> layer.color
                        else -> Color.WHITE
                    }
                    val isOpenBezier = layer is BezierLayer && !layer.closed && !layer.fillEnabled
                    if (isOpenBezier) {
                        val lines = flattenPathContours(p, flatStepPx = 0.55f)
                        for (ln in lines) {
                            if (ln.size >= 2) openPolylines.add(ln)
                        }
                    } else {
                        val rawRings = flattenPathContours(p, flatStepPx = 0.55f)
                        val rings = PlanarShapeBuilderMath.cleanAndFilterRings(rawRings, minArea = 1.0, minThickness = 0.2)
                        if (rings.isNotEmpty()) {
                            val ownerIdx = closedLayerRefs.size
                            closedLayerRefs.add(layer to col)
                            closedInputs.add(
                                PlanarShapeBuilderMath.ClosedInputPoly(
                                    ownerIndex = ownerIdx,
                                    color = col,
                                    rings = rings
                                )
                            )
                        }
                    }
                }

                if (closedInputs.isEmpty() || !hasAnyBounds) return null

                val faces = PlanarShapeBuilderMath.extractFaces(
                    closedPolys = closedInputs,
                    openPolylines = openPolylines,
                    weldEps = 0.22
                )
                if (faces.isEmpty()) return null

                val clip = Region(
                    floor(totalBounds.left - 32f).toInt(),
                    floor(totalBounds.top - 32f).toInt(),
                    ceil(totalBounds.right + 32f).toInt(),
                    ceil(totalBounds.bottom + 32f).toInt()
                )

                val participatingIds = valid.map { it.id }.toSet()
                val insertIdx = project.layers.indexOfLast { it.id in participatingIds }.coerceAtLeast(0)
                val session = ShapeBuilderSession(
                    participatingLayerIds = participatingIds,
                    insertIndex = insertIdx,
                    clipRegion = clip
                )

                for (face in faces) {
                    val outerClean = PlanarShapeBuilderMath.cleanupPolygonRing(face.outer)
                    if (PlanarShapeBuilderMath.isSliverOrDegenerateRing(outerClean, minArea = 1.5, minThickness = 0.25)) {
                        continue
                    }
                    val cleanHoles = PlanarShapeBuilderMath.cleanAndFilterRings(face.holes, minArea = 1.5, minThickness = 0.25)
                    val cleanFace = face.copy(outer = outerClean, holes = cleanHoles)
                    val ref = closedLayerRefs.getOrNull(face.topOwnerIndex) ?: closedLayerRefs.first()
                    val cellPath = buildPathFromExtractedFace(cleanFace)
                    val cb = RectF()
                    cellPath.computeBounds(cb, true)
                    if (cb.width() < 1f || cb.height() < 1f) continue
                    val faceRings = ArrayList<List<PlanarShapeBuilderMath.Pt>>(1 + cleanHoles.size).apply {
                        add(outerClean)
                        addAll(cleanHoles)
                    }
                    session.cells.add(
                        ShapeBuilderCell(
                            id = session.nextCellId++,
                            path = cellPath,
                            bounds = cb,
                            previewColor = ref.second,
                            templateLayer = ref.first,
                            rings = faceRings
                        )
                    )
                }

                if (session.cells.isEmpty()) return null
                session.rebuildRegions()
                return session
            }
        }
    }
}
