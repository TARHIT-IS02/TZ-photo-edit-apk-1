package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerTransformMathTest {

    @Test
    fun rotatedHalfExtents_zeroAndNinetyDegrees() {
        val (hw0, hh0) = LayerTransformMath.rotatedHalfExtents(200f, 100f, 0f)
        assertEquals(100f, hw0, 0.01f)
        assertEquals(50f, hh0, 0.01f)

        val (hw90, hh90) = LayerTransformMath.rotatedHalfExtents(200f, 100f, 90f)
        assertEquals(50f, hw90, 0.01f)
        assertEquals(100f, hh90, 0.01f)
    }

    @Test
    fun alignLayerToCanvasBounds_respectsRotatedExtents() {
        val left = LayerTransformMath.alignLayerToCanvasBounds(
            curX = 500f,
            curY = 400f,
            width = 200f,
            height = 100f,
            rotationDeg = 90f,
            canvasWidth = 1080,
            canvasHeight = 1080,
            target = LayerTransformMath.AlignTarget.LEFT
        )
        assertEquals(50f, left.first, 0.01f)
        assertEquals(400f, left.second, 0.01f)

        val bottom = LayerTransformMath.alignLayerToCanvasBounds(
            curX = 500f,
            curY = 400f,
            width = 200f,
            height = 100f,
            rotationDeg = 90f,
            canvasWidth = 1080,
            canvasHeight = 1080,
            target = LayerTransformMath.AlignTarget.BOTTOM
        )
        assertEquals(500f, bottom.first, 0.01f)
        assertEquals(980f, bottom.second, 0.01f)

        val centerH = LayerTransformMath.alignLayerToCanvasBounds(
            curX = 120f,
            curY = 300f,
            width = 200f,
            height = 100f,
            rotationDeg = 45f,
            canvasWidth = 1080,
            canvasHeight = 1920,
            target = LayerTransformMath.AlignTarget.CENTER_H
        )
        assertEquals(540f, centerH.first, 0.01f)
        assertEquals(300f, centerH.second, 0.01f)
    }

    @Test
    fun resizeFromWidthAndHeightPct_maintainsLockedRatioAndClamps() {
        val fromW = LayerTransformMath.resizeFromWidthPct(
            widthPct = 50,
            curHeightPx = 100f,
            canvasWidth = 1000,
            canvasHeight = 1000,
            maintainRatio = true,
            lockedAspect = 2f
        )
        assertEquals(500f, fromW.widthPx, 0.01f)
        assertEquals(250f, fromW.heightPx, 0.01f)
        assertEquals(50, fromW.widthPct)
        assertEquals(25, fromW.heightPct)

        val fromHFree = LayerTransformMath.resizeFromHeightPct(
            heightPct = 400,
            curWidthPx = 300f,
            canvasWidth = 1000,
            canvasHeight = 500,
            maintainRatio = false,
            lockedAspect = 2f,
            maxPct = 300
        )
        assertEquals(300f, fromHFree.widthPx, 0.01f)
        assertEquals(1500f, fromHFree.heightPx, 0.01f)
        assertEquals(300, fromHFree.heightPct)
    }

    @Test
    fun snapAngleMagnetic_snapsWithinThresholdAndLeavesOthersUnchanged() {
        assertEquals(90f, LayerTransformMath.snapAngleMagnetic(87.2f), 0.001f)
        assertEquals(-45f, LayerTransformMath.snapAngleMagnetic(-48.9f), 0.001f)
        assertEquals(17f, LayerTransformMath.snapAngleMagnetic(17f), 0.001f)
    }

    @Test
    fun snapRotationAngle45_snapsAll45IncrementsWithSmoothPullAndRespectsToggle() {
        val cardinalAndDiagonalInputs = listOf(
            2.4f to 0f,
            -3.1f to 0f,
            42.3f to 45f,
            -47.5f to -45f,
            93.8f to 90f,
            -86.4f to -90f,
            131.5f to 135f,
            -138.2f to -135f,
            176.8f to 180f,
            -177.2f to -180f
        )
        for ((input, expected) in cardinalAndDiagonalInputs) {
            val res = LayerTransformMath.snapRotationAngle45(input, snapEnabled = true)
            assertEquals(true, res.snapped)
            assertEquals(expected, res.angleDeg, 0.01f)
            assertEquals(expected, res.snappedDisplayDeg ?: Float.NaN, 0.01f)
        }

        // Smooth pull transition zone between lock (5°) and pull (9°) eases gradually with no sudden jump
        val pullStart = LayerTransformMath.snapRotationAngle45(5.1f, snapEnabled = true)
        val pullMid = LayerTransformMath.snapRotationAngle45(7.0f, snapEnabled = true)
        assertEquals(false, pullStart.snapped)
        assertEquals(null, pullStart.snappedDisplayDeg)
        assertEquals(true, pullStart.angleDeg < 0.25f)
        assertEquals(true, pullMid.angleDeg > pullStart.angleDeg && pullMid.angleDeg < 7.0f)

        // Intermediate angles between 45° increments remain completely free 1:1
        val freeMid = LayerTransformMath.snapRotationAngle45(22.5f, snapEnabled = true)
        assertEquals(false, freeMid.snapped)
        assertEquals(22.5f, freeMid.angleDeg, 0.001f)

        // When toggled off, near-target angles do not snap
        val disabled = LayerTransformMath.snapRotationAngle45(44.0f, snapEnabled = false)
        assertEquals(false, disabled.snapped)
        assertEquals(44.0f, disabled.angleDeg, 0.001f)
        assertEquals(null, disabled.snappedDisplayDeg)
    }

    @Test
    fun snapAxisCrisp_isExactOneToOneOutsideThresholdAndCrispInside() {
        // Outside center threshold (grid off): zero rubber-band distortion
        val freeMove = LayerTransformMath.snapAxisCrisp(
            center = 505f,
            halfExtent = 120f,
            total = 1280f,
            snapEnabled = true,
            gridEnabled = false,
            showGuides = false,
            guidesNorm = emptyList(),
            showPixelGrid = false,
            gridStep = 64,
            baseScale = 0.5f,
            magneticFieldPx = 18
        )
        assertEquals(505f, freeMove.snappedCenter, 0.001f)
        assertEquals(null, freeMove.guideCoord)

        // Inside threshold near center (640): snaps cleanly
        val nearCenter = LayerTransformMath.snapAxisCrisp(
            center = 635f,
            halfExtent = 120f,
            total = 1280f,
            snapEnabled = true,
            gridEnabled = false,
            showGuides = false,
            guidesNorm = emptyList(),
            showPixelGrid = false,
            gridStep = 64,
            baseScale = 0.5f,
            magneticFieldPx = 18
        )
        assertEquals(640f, nearCenter.snappedCenter, 0.001f)
        assertEquals(640f, nearCenter.guideCoord!!, 0.001f)

        // With grid + pixel grid ON, left edge snaps cleanly to nearest 100px step
        val onGrid = LayerTransformMath.snapAxisCrisp(
            center = 358f,
            halfExtent = 60f,
            total = 1000f,
            snapEnabled = true,
            gridEnabled = true,
            showGuides = false,
            guidesNorm = emptyList(),
            showPixelGrid = true,
            gridStep = 100,
            baseScale = 1f,
            magneticFieldPx = 18
        )
        assertEquals(360f, onGrid.snappedCenter, 0.001f)
        assertEquals(300f, onGrid.guideCoord!!, 0.001f)
    }

    @Test
    fun resolveSelectionHandleHit_protectsCenterMoveOnSmallAndZoomedOutLayers() {
        // Small 80x80 image zoomed out 0.5x: center tap MUST return NONE (MOVE), not RESIZE/ROTATE
        val centerHit = LayerTransformMath.resolveSelectionHandleHit(
            isTextLayer = false,
            localX = 0f,
            localY = 0f,
            layerWidth = 80f,
            layerHeight = 80f,
            baseScale = 0.5f
        )
        assertEquals(LayerTransformMath.StageHandleHit.NONE, centerHit)

        // Bottom-right corner handle resizes cleanly (40, 40)
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_CORNER,
            LayerTransformMath.resolveSelectionHandleHit(true, 48f, 48f, 80f, 80f, 0.5f)
        )

        // Edge handles for Left, Right, Top, Bottom work cleanly on all layers
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_LEFT,
            LayerTransformMath.resolveSelectionHandleHit(true, -52f, 0f, 80f, 80f, 0.5f)
        )
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_RIGHT,
            LayerTransformMath.resolveSelectionHandleHit(true, 52f, 0f, 80f, 80f, 0.5f)
        )
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_TOP,
            LayerTransformMath.resolveSelectionHandleHit(false, 0f, -52f, 80f, 80f, 0.5f)
        )
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_BOTTOM,
            LayerTransformMath.resolveSelectionHandleHit(false, 0f, 52f, 80f, 80f, 0.5f)
        )

        // Bottom-left curved rotation arc rotates cleanly
        val rotateHit = LayerTransformMath.resolveSelectionHandleHit(
            isTextLayer = true,
            localX = -72f,
            localY = 72f,
            layerWidth = 80f,
            layerHeight = 80f,
            baseScale = 0.5f
        )
        assertEquals(LayerTransformMath.StageHandleHit.ROTATE, rotateHit)

        // Expanded touch padding outside larger layer boundaries (400x400 @ 1.0x -> invScale = 1.0)
        // Bottom-right corner center = (200, 200), cornerHitR = 44f
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_CORNER,
            LayerTransformMath.resolveSelectionHandleHit(false, 236f, 200f, 400f, 400f, 1f)
        )
        // Edge midpoint center = (200, 0), edgeHitR = 40f
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_RIGHT,
            LayerTransformMath.resolveSelectionHandleHit(false, 232f, 0f, 400f, 400f, 1f)
        )
        // Rotate arc center = (-216, 216), rotateHitR = 46f
        assertEquals(
            LayerTransformMath.StageHandleHit.ROTATE,
            LayerTransformMath.resolveSelectionHandleHit(false, -236f, 232f, 400f, 400f, 1f)
        )
        // Interior taps well inside the 400x400 layer body must stay NONE so light taps never resize/rotate
        assertEquals(
            LayerTransformMath.StageHandleHit.NONE,
            LayerTransformMath.resolveSelectionHandleHit(false, 115f, 115f, 400f, 400f, 1f)
        )
        assertEquals(
            LayerTransformMath.StageHandleHit.NONE,
            LayerTransformMath.resolveSelectionHandleHit(false, 140f, 0f, 400f, 400f, 1f)
        )
    }

    @Test
    fun resolveSelectionHandleHit_protectsThinAndZoomedOutLayerBodyMoves() {
        // Thin horizontal shape/line 300x20 zoomed out (0.5x) on high-DPI screen (densityScale = 1.5x):
        // tapping inside body at y=7f must stay NONE (MOVE), not RESIZE_BOTTOM!
        assertEquals(
            LayerTransformMath.StageHandleHit.NONE,
            LayerTransformMath.resolveSelectionHandleHit(false, 0f, 7f, 300f, 20f, 0.5f, 1.5f)
        )
        assertEquals(
            LayerTransformMath.StageHandleHit.NONE,
            LayerTransformMath.resolveSelectionHandleHit(false, 95f, -6f, 300f, 20f, 0.5f, 1.5f)
        )
        // Tapping outside the thin shape on bottom resize pill hits RESIZE_BOTTOM
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_BOTTOM,
            LayerTransformMath.resolveSelectionHandleHit(false, 0f, 18f, 300f, 20f, 0.5f, 1.5f)
        )
        // Very small 48x48 layer heavily zoomed out (0.25x, densityScale=1.5x) still allows interior move
        assertEquals(
            LayerTransformMath.StageHandleHit.NONE,
            LayerTransformMath.resolveSelectionHandleHit(true, 10f, -10f, 48f, 48f, 0.25f, 1.5f)
        )
    }

    @Test
    fun computeSlopBoundaryViewPoint_anchorsAtExactSlopRadius() {
        // Diagonal 3-4-5 vector of length 50 with slop=20 -> exact point at distance 20: (100+12, 200+16)
        val (ax, ay) = LayerTransformMath.computeSlopBoundaryViewPoint(100f, 200f, 130f, 240f, 20f)
        assertEquals(112f, ax, 0.01f)
        assertEquals(216f, ay, 0.01f)

        // When drag distance is smaller than slop, returns current point without overshoot
        val (cx, cy) = LayerTransformMath.computeSlopBoundaryViewPoint(100f, 200f, 103f, 204f, 20f)
        assertEquals(103f, cx, 0.01f)
        assertEquals(204f, cy, 0.01f)
    }

    @Test
    fun snapMoveWithSmartGuides_snapsToOtherElementEdgesAndProducesExtensionGuide() {
        val other = LayerTransformMath.LayerBounds(
            id = "shape_1",
            left = 100f,
            centerX = 200f,
            right = 300f,
            top = 100f,
            centerY = 150f,
            bottom = 200f
        )
        // Moving element halfW=50, halfH=40 -> left edge at 296 is within snap threshold of other.right (300)
        val res = LayerTransformMath.snapMoveWithSmartGuides(
            centerX = 346f,
            centerY = 400f,
            halfW = 50f,
            halfH = 40f,
            canvasWidth = 1080f,
            canvasHeight = 1080f,
            otherBounds = listOf(other),
            snapEnabled = true,
            gridEnabled = false,
            showGuides = false,
            vGuidesNorm = emptyList(),
            hGuidesNorm = emptyList(),
            showPixelGrid = false,
            gridStep = 64,
            baseScale = 1f,
            magneticFieldPx = 18
        )
        assertEquals(350f, res.snappedX, 0.01f)
        assertEquals(400f, res.snappedY, 0.01f)
        assertEquals(1, res.guides.size)
        val guide = res.guides[0]
        assertEquals(false, guide.isHorizontal)
        assertEquals(300f, guide.coord, 0.01f)
        assertEquals(100f, guide.startSpan, 0.01f)
        assertEquals(440f, guide.endSpan, 0.01f)
    }

    @Test
    fun snapEdgeCoordinate_snapsResizedEdgeToOtherElementEdge() {
        val other = LayerTransformMath.LayerBounds(
            id = "txt_1",
            left = 120f,
            centerX = 270f,
            right = 420f,
            top = 80f,
            centerY = 120f,
            bottom = 160f
        )
        val edgeSnap = LayerTransformMath.snapEdgeCoordinate(
            rawCoord = 424f,
            draggedCrossStart = 300f,
            draggedCrossEnd = 450f,
            isHorizontalAxisCoord = true,
            canvasWidth = 1080f,
            canvasHeight = 1080f,
            otherBounds = listOf(other),
            snapEnabled = true,
            gridEnabled = false,
            showGuides = false,
            guidesNorm = emptyList(),
            showPixelGrid = false,
            gridStep = 64,
            baseScale = 1f,
            magneticFieldPx = 18
        )
        assertEquals(true, edgeSnap.snapped)
        assertEquals(420f, edgeSnap.snappedCoord, 0.01f)
        assertEquals(1, edgeSnap.guides.size)
        assertEquals(80f, edgeSnap.guides[0].startSpan, 0.01f)
        assertEquals(450f, edgeSnap.guides[0].endSpan, 0.01f)
    }

    @Test
    fun isPointInExpandedQuad_handlesStretchedPerspectiveAndMargin() {
        // Quad stretched asymmetrically beyond nominal box and off negative artboard coordinates
        val stretchedQuad = floatArrayOf(
            -120f, 40f,
            320f, 10f,
            480f, 260f,
            -40f, 340f
        )
        assertTrue(LayerTransformMath.isPointInExpandedQuad(-80f, 100f, stretchedQuad, margin = 0f))
        assertTrue(LayerTransformMath.isPointInExpandedQuad(400f, 240f, stretchedQuad, margin = 0f))
        // Slightly outside top edge within 16px hit margin
        assertTrue(LayerTransformMath.isPointInExpandedQuad(100f, 15f, stretchedQuad, margin = 16f))
        // Well outside quad beyond margin
        assertFalse(LayerTransformMath.isPointInExpandedQuad(600f, 260f, stretchedQuad, margin = 16f))
        assertFalse(LayerTransformMath.isPointInExpandedQuad(-200f, 40f, stretchedQuad, margin = 16f))
        // Concave arrowhead quad check
        val concaveQuad = floatArrayOf(
            0f, 0f,
            200f, 0f,
            80f, 80f,
            0f, 200f
        )
        assertTrue(LayerTransformMath.isPointInExpandedQuad(40f, 40f, concaveQuad, margin = 0f))
        assertFalse(LayerTransformMath.isPointInExpandedQuad(140f, 140f, concaveQuad, margin = 4f))
    }

    @Test
    fun snapMoveWithSmartGuides_prefersNearestSubjectInDenseLayouts() {
        val farBelow = LayerTransformMath.LayerBounds(
            id = "far_obj",
            left = 200f,
            centerX = 250f,
            right = 300f,
            top = 900f,
            centerY = 950f,
            bottom = 1000f
        )
        val nearNeighbor = LayerTransformMath.LayerBounds(
            id = "near_obj",
            left = 202f,
            centerX = 252f,
            right = 302f,
            top = 120f,
            centerY = 170f,
            bottom = 220f
        )
        // Moving element at y=170 (left=201f) is ~1px from near_obj and ~1px from far_obj;
        // spatial proximity in Y must prioritize near_obj (202f) cleanly.
        val res = LayerTransformMath.snapMoveWithSmartGuides(
            centerX = 251f,
            centerY = 170f,
            halfW = 50f,
            halfH = 40f,
            canvasWidth = 1080f,
            canvasHeight = 1080f,
            otherBounds = listOf(farBelow, nearNeighbor),
            snapEnabled = true,
            gridEnabled = false,
            showGuides = false,
            vGuidesNorm = emptyList(),
            hGuidesNorm = emptyList(),
            showPixelGrid = false,
            gridStep = 64,
            baseScale = 1f,
            magneticFieldPx = 18
        )
        assertEquals(252f, res.snappedX, 0.01f)
    }

    @Test
    fun snapResizeDimensions_matchesNeighborWidthHeightWithinThresholdAndReleasesOutside() {
        val targetObj = LayerTransformMath.LayerBounds(
            id = "card",
            left = 100f,
            centerX = 250f,
            right = 400f, // width = 300
            top = 100f,
            centerY = 200f,
            bottom = 300f // height = 200
        )
        val matched = LayerTransformMath.snapResizeDimensions(
            rawW = 304f,
            rawH = 196f,
            centerX = 650f,
            centerY = 200f,
            otherBounds = listOf(targetObj),
            snapEnabled = true,
            gridEnabled = false,
            baseScale = 1f,
            magneticFieldPx = 18
        )
        assertTrue(matched.matchedWidth)
        assertTrue(matched.matchedHeight)
        assertEquals(300f, matched.snappedW, 0.01f)
        assertEquals(200f, matched.snappedH, 0.01f)

        val free = LayerTransformMath.snapResizeDimensions(
            rawW = 340f,
            rawH = 240f,
            centerX = 650f,
            centerY = 200f,
            otherBounds = listOf(targetObj),
            snapEnabled = true,
            gridEnabled = false,
            baseScale = 1f,
            magneticFieldPx = 18
        )
        assertFalse(free.matchedWidth)
        assertFalse(free.matchedHeight)
        assertEquals(340f, free.snappedW, 0.01f)
        assertEquals(240f, free.snappedH, 0.01f)
    }

    @Test
    fun tightStrokeAndTrimmedWorldBounds_fitActualContentWithoutBloat() {
        val stroke = com.tzerone.tzphotoedit.model.DrawingStroke(
            points = listOf(
                com.tzerone.tzphotoedit.model.DrawPoint(100f, 200f),
                com.tzerone.tzphotoedit.model.DrawPoint(220f, 240f)
            ),
            color = 0xFF000000.toInt(),
            width = 20f
        )
        val tight = LayerTransformMath.computeTightStrokeBounds(listOf(stroke), minBoxSize = 24f)
        assertEquals(88f, tight[0], 0.5f)
        assertEquals(188f, tight[1], 0.5f)
        assertEquals(144f, tight[2], 0.5f)
        assertEquals(64f, tight[3], 0.5f)

        val trimmed = LayerTransformMath.computeTrimmedWorldBounds(
            layerX = 500f,
            layerY = 400f,
            rotationDeg = 0f,
            worldLeft = -100f,
            worldTop = -100f,
            worldW = 200f,
            worldH = 200f,
            bmpW = 200,
            bmpH = 200,
            trimMinX = 50,
            trimMinY = 60,
            trimMaxX = 149,
            trimMaxY = 159
        )
        assertEquals(500f, trimmed[0], 0.5f)
        assertEquals(410f, trimmed[1], 0.5f)
        assertEquals(100f, trimmed[2], 0.5f)
        assertEquals(100f, trimmed[3], 0.5f)
    }

    @Test
    fun snapMultiSelectMove_snapsUnionBoundsToArtboardCenterAndGrid() {
        val snapToCenter = LayerTransformMath.snapMultiSelectMove(
            unionLeft = 440f,
            unionTop = 300f,
            unionRight = 640f,
            unionBottom = 500f,
            rawDx = -4f, // moved center = 536 (within field of 540)
            rawDy = 20f,
            artboardX = 0f,
            artboardY = 0f,
            artboardWidth = 1080f,
            artboardHeight = 1080f,
            otherBounds = emptyList(),
            advancedGridTool = false,
            snapEnabled = true,
            artboardSnap = true,
            gridEnabled = false,
            gridSize = 50,
            showGuides = false,
            vGuidesNorm = emptyList(),
            hGuidesNorm = emptyList(),
            showPixelGrid = false,
            baseScale = 1f,
            magneticFieldPx = 18,
            snapStrengthPct = 100
        )
        assertEquals(0f, snapToCenter.snappedDx, 0.05f)
        assertEquals(20f, snapToCenter.snappedDy, 0.05f)
        assertTrue(snapToCenter.guides.any { !it.isHorizontal && kotlin.math.abs(it.coord - 540f) < 0.1f })

        // Multi-artboard offset (Artboard 2 starts at x = 1200)
        val snapArtboard2 = LayerTransformMath.snapMultiSelectMove(
            unionLeft = 1200f,
            unionTop = 100f,
            unionRight = 1400f,
            unionBottom = 300f,
            rawDx = 4f, // moved left = 1204 (within field of ab2 left edge 1200)
            rawDy = 0f,
            artboardX = 1200f,
            artboardY = 0f,
            artboardWidth = 1080f,
            artboardHeight = 1080f,
            otherBounds = emptyList(),
            advancedGridTool = true,
            snapEnabled = true,
            artboardSnap = true,
            gridEnabled = true,
            gridSize = 54,
            showGuides = false,
            vGuidesNorm = emptyList(),
            hGuidesNorm = emptyList(),
            showPixelGrid = true,
            baseScale = 1f,
            magneticFieldPx = 18,
            snapStrengthPct = 100
        )
        assertEquals(0f, snapArtboard2.snappedDx, 0.05f)
        assertEquals(0f, snapArtboard2.advGuideX!!, 0.05f)
    }

    @Test
    fun snapCornerResize_magnetsAtArtboardEdgeAllowsOutsideAndAlignsShapeGrid() {
        // 1:1 image resizing near 1080 right artboard edge snaps magnetically to 1080
        val imgSnapEdge = LayerTransformMath.snapCornerResize(
            rawW = 975f,
            rawH = 975f,
            origAspect = 1f,
            isShapeLayer = false,
            isHorizRot = true,
            isVertRot = false,
            anchorCanvasX = 100f,
            anchorCanvasY = 100f,
            rawCornerCanvasX = 1075f,
            rawCornerCanvasY = 1075f,
            artboardX = 0f,
            artboardY = 0f,
            artboardWidth = 1080f,
            artboardHeight = 1080f,
            otherBounds = emptyList(),
            snapEnabled = false,
            artboardSnap = true,
            gridEnabled = false,
            showGuides = false,
            vGuidesNorm = emptyList(),
            hGuidesNorm = emptyList(),
            showPixelGrid = false,
            gridStep = 50,
            baseScale = 1f,
            magneticFieldPx = 18,
            minW = 36f,
            minH = 28f
        )
        assertTrue(imgSnapEdge.edgeSnapped)
        assertEquals(980f, imgSnapEdge.width, 0.05f)
        assertEquals(980f, imgSnapEdge.height, 0.05f)

        // Pulling well outside the artboard is NOT clamped inside 1080
        val imgOutside = LayerTransformMath.snapCornerResize(
            rawW = 1220f,
            rawH = 1220f,
            origAspect = 1f,
            isShapeLayer = false,
            isHorizRot = true,
            isVertRot = false,
            anchorCanvasX = 100f,
            anchorCanvasY = 100f,
            rawCornerCanvasX = 1320f,
            rawCornerCanvasY = 1320f,
            artboardX = 0f,
            artboardY = 0f,
            artboardWidth = 1080f,
            artboardHeight = 1080f,
            otherBounds = emptyList(),
            snapEnabled = true,
            artboardSnap = true,
            gridEnabled = false,
            showGuides = false,
            vGuidesNorm = emptyList(),
            hGuidesNorm = emptyList(),
            showPixelGrid = false,
            gridStep = 50,
            baseScale = 1f,
            magneticFieldPx = 18,
            minW = 36f,
            minH = 28f
        )
        assertFalse(imgOutside.edgeSnapped)
        assertEquals(1220f, imgOutside.width, 0.05f)
        assertEquals(1220f, imgOutside.height, 0.05f)

        // Shape resizing on grid snaps both X and Y cleanly onto grid intersection
        val linesX = SnapEngine.computeAlignedAxisLines(1080f, 54f) // cell = 54
        val targetGX = linesX[5] // 270
        val targetGY = linesX[7] // 378
        val shapeGridSnap = LayerTransformMath.snapCornerResize(
            rawW = 172f,
            rawH = 275f,
            origAspect = 1f,
            isShapeLayer = true,
            isHorizRot = true,
            isVertRot = false,
            anchorCanvasX = linesX[2], // 108
            anchorCanvasY = linesX[2], // 108
            rawCornerCanvasX = targetGX + 3f,
            rawCornerCanvasY = targetGY - 2f,
            artboardX = 0f,
            artboardY = 0f,
            artboardWidth = 1080f,
            artboardHeight = 1080f,
            otherBounds = emptyList(),
            snapEnabled = true,
            artboardSnap = true,
            gridEnabled = true,
            showGuides = false,
            vGuidesNorm = emptyList(),
            hGuidesNorm = emptyList(),
            showPixelGrid = true,
            gridStep = 54,
            baseScale = 1f,
            magneticFieldPx = 18,
            minW = 36f,
            minH = 28f
        )
        assertTrue(shapeGridSnap.edgeSnapped)
        assertEquals(targetGX - linesX[2], shapeGridSnap.width, 0.05f)
        assertEquals(targetGY - linesX[2], shapeGridSnap.height, 0.05f)
    }

    @Test
    fun outerPaddedBounds_expandSelectionHandlesToOuterBoundaryAndScaleProportionally() {
        val paddedShape = com.tzerone.tzphotoedit.model.ShapeLayer(
            id = "s_pad",
            name = "Padded Card",
            x = 500f,
            y = 500f,
            width = 200f,
            height = 100f,
            boxPadding = com.tzerone.tzphotoedit.model.LayerPaddingConfig(
                enabled = true,
                locked = false,
                top = 20f,
                bottom = 40f,
                left = 30f,
                right = 50f
            )
        )
        val vb = LayerTransformMath.computeLayerLocalVisualBounds(paddedShape)
        assertEquals(-130f, vb.left, 0.01f)
        assertEquals(150f, vb.right, 0.01f)
        assertEquals(-70f, vb.top, 0.01f)
        assertEquals(90f, vb.bottom, 0.01f)
        assertEquals(280f, vb.width, 0.01f)
        assertEquals(160f, vb.height, 0.01f)

        // Inner boundary right edge at x=100 must now count as interior MOVE (NONE), not resize
        assertEquals(
            LayerTransformMath.StageHandleHit.NONE,
            LayerTransformMath.resolveSelectionHandleHit(
                isTextLayer = false,
                localX = 95f,
                localY = 0f,
                boxBounds = vb,
                baseScale = 1f
            )
        )
        // Outer right edge handle at x=150 triggers RESIZE_RIGHT
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_RIGHT,
            LayerTransformMath.resolveSelectionHandleHit(
                isTextLayer = false,
                localX = 152f,
                localY = 10f,
                boxBounds = vb,
                baseScale = 1f
            )
        )
        // Outer bottom-right corner handle at (150, 90) triggers RESIZE_CORNER
        assertEquals(
            LayerTransformMath.StageHandleHit.RESIZE_CORNER,
            LayerTransformMath.resolveSelectionHandleHit(
                isTextLayer = false,
                localX = 152f,
                localY = 92f,
                boxBounds = vb,
                baseScale = 1f
            )
        )
        // Outer bottom-left rotate handle outside (-130, 90) triggers ROTATE
        assertEquals(
            LayerTransformMath.StageHandleHit.ROTATE,
            LayerTransformMath.resolveSelectionHandleHit(
                isTextLayer = false,
                localX = -146f,
                localY = 106f,
                boxBounds = vb,
                baseScale = 1f
            )
        )

        val scaledPad = LayerTransformMath.scalePaddingConfig(paddedShape.boxPadding, scaleX = 2f, scaleY = 1.5f)
        assertEquals(30f, scaledPad.top, 0.01f)
        assertEquals(60f, scaledPad.bottom, 0.01f)
        assertEquals(60f, scaledPad.left, 0.01f)
        assertEquals(100f, scaledPad.right, 0.01f)
    }
}
