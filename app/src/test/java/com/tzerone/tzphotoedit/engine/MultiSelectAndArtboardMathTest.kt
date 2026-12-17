package com.tzerone.tzphotoedit.engine

import android.graphics.Color
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiSelectAndArtboardMathTest {

    @Test
    fun marqueeSelection_intersectsVisibleUnlockedLayersOnly() {
        val layers = listOf(
            ShapeLayer(id = "s1", name = "One", x = 200f, y = 200f, width = 120f, height = 120f),
            TextLayer(id = "t1", name = "Two", x = 350f, y = 220f, width = 100f, height = 80f, text = "Hi"),
            ShapeLayer(id = "s_hidden", name = "Hidden", x = 220f, y = 220f, width = 80f, height = 80f, hidden = true),
            ShapeLayer(id = "s_locked", name = "Locked", x = 220f, y = 220f, width = 80f, height = 80f, locked = true),
            ShapeLayer(id = "s_far", name = "Far", x = 1000f, y = 1000f, width = 80f, height = 80f)
        )

        // Normalized even when dragged right-to-left / bottom-to-top
        val selected = MultiSelectAndArtboardMath.selectIntersectingLayers(
            layers = layers,
            marqueeLeft = 420f,
            marqueeTop = 300f,
            marqueeRight = 150f,
            marqueeBottom = 150f
        )

        assertEquals(setOf("s1", "t1"), selected)
        assertFalse("s_hidden" in selected)
        assertFalse("s_locked" in selected)
        assertFalse("s_far" in selected)
    }

    @Test
    fun rotatedLayerAabb_expandsForRotation() {
        val rect = ShapeLayer(
            id = "r1",
            name = "Rect",
            x = 500f,
            y = 500f,
            width = 200f,
            height = 100f,
            rotation = 90f
        )
        val aabb = MultiSelectAndArtboardMath.computeLayerAabb(rect)
        assertEquals(450f, aabb.left, 0.5f)
        assertEquals(550f, aabb.right, 0.5f)
        assertEquals(400f, aabb.top, 0.5f)
        assertEquals(600f, aabb.bottom, 0.5f)
    }

    @Test
    fun pathCommands_roundTripsMoveLineQuadCubicClose() {
        val tokens = listOf(
            MultiSelectAndArtboardMath.PathToken.MoveTo(0.1f, 0.2f),
            MultiSelectAndArtboardMath.PathToken.LineTo(0.8f, 0.2f),
            MultiSelectAndArtboardMath.PathToken.QuadTo(0.95f, 0.5f, 0.8f, 0.8f),
            MultiSelectAndArtboardMath.PathToken.CubicTo(0.6f, 0.9f, 0.3f, 0.9f, 0.1f, 0.8f),
            MultiSelectAndArtboardMath.PathToken.Close
        )
        val encoded = MultiSelectAndArtboardMath.formatPathCommands(tokens)
        val parsed = MultiSelectAndArtboardMath.parsePathCommands(encoded)
        assertEquals(tokens, parsed)
    }

    @Test
    fun multiArtboardProject_addMoveResizeDeleteAndJsonRoundTrip() {
        val base = ProjectState(
            id = "p1",
            name = "Multi Canvas",
            width = 1080,
            height = 1080,
            background = BackgroundState(type = BackgroundType.COLOR, color = Color.BLACK),
            layers = listOf(
                ShapeLayer(id = "l1", name = "InFirst", x = 540f, y = 540f, width = 100f, height = 100f)
            )
        )

        val two = base.addingArtboard(1920, 1080, name = "Banner")
        assertEquals(2, two.effectiveArtboards().size)
        val ab1 = two.effectiveArtboards()[0]
        val ab2 = two.effectiveArtboards()[1]
        assertTrue(ab2.x > ab1.x + ab1.width)
        assertEquals(ab2.id, two.activeArtboard().id)

        // Add third and fourth, verify wrapping onto row 2 at 5th
        val five = two.addingArtboard(1080, 1350)
            .addingArtboard(1080, 1920)
            .addingArtboard(800, 800)
        assertEquals(5, five.effectiveArtboards().size)
        val ab5 = five.effectiveArtboards()[4]
        assertEquals(ab1.x, ab5.x, 0.01f)
        assertTrue(ab5.y > ab1.y + ab1.height)

        // Hit testing finds artboards accurately
        assertEquals(ab1.id, MultiSelectAndArtboardMath.findArtboardAt(five.effectiveArtboards(), 540f, 540f)?.id)
        assertEquals(ab2.id, MultiSelectAndArtboardMath.findArtboardAt(five.effectiveArtboards(), ab2.x + 100f, ab2.y + 100f)?.id)
        assertNull(MultiSelectAndArtboardMath.findArtboardAt(five.effectiveArtboards(), -500f, -500f))

        // Moving artboard 1 shifts its contained layer l1 too
        val moved = two.movingArtboard(ab1.id, 100f, 200f, moveContainedLayers = true)
        val movedL1 = moved.layers.first { it.id == "l1" }
        assertEquals(640f, movedL1.x, 0.01f)
        assertEquals(740f, movedL1.y, 0.01f)

        // Resizing and JSON round-trip preserves artboards and custom path shape
        val customLayer = ShapeLayer(
            id = "cp1",
            name = "United",
            x = 500f,
            y = 500f,
            width = 240f,
            height = 180f,
            shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
            customVectorPath = SerializedVectorPath(commands = "M 0.0 0.0 L 1.0 0.0 L 1.0 1.0 Z", fillEvenOdd = true)
        )
        val resized = moved.resizingArtboard(ab2.id, 1280, 720)
            .copy(layers = moved.layers + customLayer)
        val json = resized.toJson()
        val decoded = ProjectState.fromJson(json)
        assertEquals(2, decoded.effectiveArtboards().size)
        assertEquals(1280, decoded.effectiveArtboards()[1].width)
        assertEquals(720, decoded.effectiveArtboards()[1].height)
        val restoredCustom = decoded.layers.firstOrNull { it.id == "cp1" } as? ShapeLayer
        assertNotNull(restoredCustom)
        assertEquals(BoundedShapeLabel.CUSTOM_PATH, restoredCustom?.shapeLabel)
        assertEquals("M 0.0 0.0 L 1.0 0.0 L 1.0 1.0 Z", restoredCustom?.customVectorPath?.commands)
        assertTrue(restoredCustom?.customVectorPath?.fillEvenOdd == true)

        // Deleting an artboard reduces count down to 1, but never below 1
        val deleted = decoded.deletingArtboard(ab2.id)
        assertEquals(1, deleted.effectiveArtboards().size)
        assertEquals(1, deleted.deletingArtboard(ab1.id).effectiveArtboards().size)
    }

    @Test
    fun appSettings_dragAndMarkToSelectDefaultsAndJsonRoundTrip() {
        val original = AppSettingsData(dragToSelectEnabled = true, markToSelectEnabled = false, snapEnabled = false)
        val parsed = AppSettingsData.fromJson(original.toJson())
        assertTrue(parsed.dragToSelectEnabled)
        assertFalse(parsed.markToSelectEnabled)
        assertFalse(parsed.snapEnabled)
        assertTrue(AppSettingsData().dragToSelectEnabled)
        assertTrue(AppSettingsData().markToSelectEnabled)
    }

    @Test
    fun artboardCornerHitAndResize_anchorsOppositeCorner() {
        val ab = ArtboardState(id = "ab1", name = "Main", x = 100f, y = 200f, width = 1000, height = 800)
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP_LEFT,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 108f, 206f, 24f)
        )
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_RIGHT,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 1095f, 995f, 24f)
        )
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 600f, 204f, 24f)
        )
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 600f, 996f, 24f)
        )
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.LEFT,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 104f, 600f, 24f)
        )
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.RIGHT,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 1096f, 600f, 24f)
        )
        // Elongated side pill handle responds cleanly within 1.45x hitRadius along the edge
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 630f, 204f, 24f)
        )
        assertEquals(
            MultiSelectAndArtboardMath.ArtboardResizeCorner.LEFT,
            MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 104f, 630f, 24f)
        )
        assertNull(MultiSelectAndArtboardMath.hitTestArtboardCorner(ab, 500f, 500f, 24f))

        // Dragging top-left inward keeps bottom-right anchored at (1100, 1000)
        val tlRes = MultiSelectAndArtboardMath.resizeArtboardBounds(
            origX = ab.x,
            origY = ab.y,
            origW = ab.width,
            origH = ab.height,
            corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.TOP_LEFT,
            worldX = 300f,
            worldY = 400f
        )
        assertEquals(300f, tlRes.x, 0.01f)
        assertEquals(400f, tlRes.y, 0.01f)
        assertEquals(800, tlRes.width)
        assertEquals(600, tlRes.height)

        // Dragging single-side handles changes only the dragged axis
        val leftRes = MultiSelectAndArtboardMath.resizeArtboardBounds(
            origX = ab.x,
            origY = ab.y,
            origW = ab.width,
            origH = ab.height,
            corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.LEFT,
            worldX = 250f,
            worldY = 999f
        )
        assertEquals(250f, leftRes.x, 0.01f)
        assertEquals(200f, leftRes.y, 0.01f)
        assertEquals(850, leftRes.width)
        assertEquals(800, leftRes.height)

        val bottomRes = MultiSelectAndArtboardMath.resizeArtboardBounds(
            origX = ab.x,
            origY = ab.y,
            origW = ab.width,
            origH = ab.height,
            corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM,
            worldX = 999f,
            worldY = 1200f
        )
        assertEquals(100f, bottomRes.x, 0.01f)
        assertEquals(200f, bottomRes.y, 0.01f)
        assertEquals(1000, bottomRes.width)
        assertEquals(1000, bottomRes.height)

        // Dragging bottom-right below minSize clamps cleanly to 64x64
        val brClamp = MultiSelectAndArtboardMath.resizeArtboardBounds(
            origX = ab.x,
            origY = ab.y,
            origW = ab.width,
            origH = ab.height,
            corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_RIGHT,
            worldX = 110f,
            worldY = 210f
        )
        assertEquals(100f, brClamp.x, 0.01f)
        assertEquals(200f, brClamp.y, 0.01f)
        assertEquals(64, brClamp.width)
        assertEquals(64, brClamp.height)

        val proj = ProjectState(id = "p_resize", width = 1000, height = 800, artboards = listOf(ab), activeArtboardId = ab.id)
        val resizedProj = proj.resizingArtboardBounds(ab.id, tlRes.x, tlRes.y, tlRes.width, tlRes.height)
        assertEquals(300f, resizedProj.activeArtboard().x, 0.01f)
        assertEquals(400f, resizedProj.activeArtboard().y, 0.01f)
        assertEquals(800, resizedProj.width)
        assertEquals(600, resizedProj.height)
    }

    @Test
    fun groupScaleAndRotateTransform_preservesRelativeGeometry() {
        val origins = listOf(
            MultiSelectAndArtboardMath.LayerOriginSnapshot("a", 100f, 100f, 80f, 40f, 0f, 24f),
            MultiSelectAndArtboardMath.LayerOriginSnapshot("b", 200f, 200f, 120f, 60f, 30f, 0f)
        )

        val scaled = MultiSelectAndArtboardMath.computeGroupScaleTransform(
            origins = origins,
            anchorX = 100f,
            anchorY = 100f,
            scaleFactor = 2f
        )
        assertEquals(100f, scaled.getValue("a").x, 0.01f)
        assertEquals(160f, scaled.getValue("a").width, 0.01f)
        assertEquals(48f, scaled.getValue("a").fontSize, 0.01f)
        assertEquals(300f, scaled.getValue("b").x, 0.01f)
        assertEquals(300f, scaled.getValue("b").y, 0.01f)
        assertEquals(240f, scaled.getValue("b").width, 0.01f)

        val axisScaled = MultiSelectAndArtboardMath.computeGroupAxisScaleTransform(
            origins = origins,
            anchorX = 100f,
            anchorY = 100f,
            scaleX = 2f,
            scaleY = 0.5f
        )
        assertEquals(100f, axisScaled.getValue("a").x, 0.01f)
        assertEquals(160f, axisScaled.getValue("a").width, 0.01f)
        assertEquals(20f, axisScaled.getValue("a").height, 0.01f)
        assertEquals(300f, axisScaled.getValue("b").x, 0.01f)
        assertEquals(150f, axisScaled.getValue("b").y, 0.01f)
        assertEquals(240f, axisScaled.getValue("b").width, 0.01f)
        assertEquals(30f, axisScaled.getValue("b").height, 0.01f)

        val rotated = MultiSelectAndArtboardMath.computeGroupRotateTransform(
            origins = origins,
            pivotX = 150f,
            pivotY = 150f,
            deltaDeg = 90f
        )
        assertEquals(200f, rotated.getValue("a").x, 0.05f)
        assertEquals(100f, rotated.getValue("a").y, 0.05f)
        assertEquals(90f, rotated.getValue("a").rotation, 0.05f)
        assertEquals(100f, rotated.getValue("b").x, 0.05f)
        assertEquals(200f, rotated.getValue("b").y, 0.05f)
        assertEquals(120f, rotated.getValue("b").rotation, 0.05f)
    }

    @Test
    fun artboardSnapDelta_andFigmaLayoutPresets_workAccurately() {
        val absList = listOf(
            ArtboardState(id = "ab1", name = "Ref", x = 0f, y = 0f, width = 1000, height = 1000),
            ArtboardState(id = "ab2", name = "Dragged", x = 1100f, y = 12f, width = 800, height = 1000)
        )
        val snapRes = MultiSelectAndArtboardMath.computeArtboardSnapDelta(
            draggedId = "ab2",
            rawX = 1008f,
            rawY = 12f,
            draggedW = 800,
            draggedH = 1000,
            allArtboards = absList,
            thresholdWorld = 24f
        )
        assertEquals(1000f, snapRes.snappedX, 0.01f)
        assertEquals(0f, snapRes.snappedY, 0.01f)
        assertEquals(1000f, snapRes.guideX ?: -1f, 0.01f)
        assertEquals(0f, snapRes.guideY ?: -1f, 0.01f)

        val presets = figmaLayoutPresets
        assertTrue(presets.any { it.category == MultiSelectAndArtboardMath.FigmaLayoutCategory.PHONE })
        assertTrue(presets.any { it.category == MultiSelectAndArtboardMath.FigmaLayoutCategory.TABLET })
        assertTrue(presets.any { it.category == MultiSelectAndArtboardMath.FigmaLayoutCategory.DESKTOP })
        assertTrue(presets.any { it.category == MultiSelectAndArtboardMath.FigmaLayoutCategory.SOCIAL_APP })
        assertTrue(presets.any { it.category == MultiSelectAndArtboardMath.FigmaLayoutCategory.MULTI_FRAME && it.frames.size >= 2 })
    }

    @Test
    fun appSettings_exportDefaultsFooterAndEffectsFlags_roundTripJson() {
        val orig = AppSettingsData(
            artboardSnapEnabled = false,
            exportDefaultPreset = "VERY_HIGH",
            exportDefaultFormat = "SVG",
            footerShowTemplates = false,
            footerShowImage = true,
            footerShowShapes = true,
            footerShowEffectsTab = true,
            effectsEnabled = false
        )
        val decoded = AppSettingsData.fromJson(originalJson(orig))
        assertEquals(orig, decoded)
        assertTrue(AppSettingsData().artboardSnapEnabled)
        assertTrue(AppSettingsData().footerShowImage)
        assertTrue(AppSettingsData().footerShowShapes)
        assertTrue(AppSettingsData().footerShowEffectsTab)
        assertTrue(AppSettingsData().effectsEnabled)
    }

    private fun originalJson(orig: AppSettingsData) = orig.toJson()

    @Test
    fun artboardResizeSnap_matchesSiblingEdgesAndDimensionsWhenGrowingAndShrinking() {
        val absList = listOf(
            ArtboardState(id = "ab1", name = "Ref", x = 0f, y = 0f, width = 1000, height = 800),
            ArtboardState(id = "ab2", name = "Target", x = 1100f, y = 0f, width = 700, height = 600)
        )
        // Growing ab2's right edge near 1100 + 1000 = 2100 matches Ref's width (1000)
        val growSnap = MultiSelectAndArtboardMath.computeArtboardResizeSnap(
            resizedId = "ab2",
            origX = 1100f,
            origY = 0f,
            origW = 700,
            origH = 600,
            corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_RIGHT,
            worldX = 2090f,
            worldY = 792f,
            allArtboards = absList,
            thresholdWorld = 24f
        )
        assertEquals(1000, growSnap.width)
        assertEquals(800, growSnap.height)
        assertTrue(growSnap.matchedWidth)

        // Shrinking Ref from 1000x800 down near ab2's size 700x600 snaps cleanly to 700x600
        val shrinkSnap = MultiSelectAndArtboardMath.computeArtboardResizeSnap(
            resizedId = "ab1",
            origX = 0f,
            origY = 0f,
            origW = 1000,
            origH = 800,
            corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.BOTTOM_RIGHT,
            worldX = 710f,
            worldY = 592f,
            allArtboards = absList,
            thresholdWorld = 24f
        )
        assertEquals(700, shrinkSnap.width)
        assertEquals(600, shrinkSnap.height)
        assertTrue(shrinkSnap.matchedWidth)
        assertTrue(shrinkSnap.matchedHeight)

        // Edge-only RIGHT resize snaps width to sibling (1000) without mutating height (600)
        val edgeSnapRight = MultiSelectAndArtboardMath.computeArtboardResizeSnap(
            resizedId = "ab2",
            origX = 1100f,
            origY = 0f,
            origW = 700,
            origH = 600,
            corner = MultiSelectAndArtboardMath.ArtboardResizeCorner.RIGHT,
            worldX = 2092f,
            worldY = 999f,
            allArtboards = absList,
            thresholdWorld = 24f
        )
        assertEquals(1000, edgeSnapRight.width)
        assertEquals(600, edgeSnapRight.height)
        assertTrue(edgeSnapRight.matchedWidth)
        assertFalse(edgeSnapRight.matchedHeight)
    }

    @Test
    fun layerGroups_buildTreeGroupUngroupMoveCycleGuardAndCanvasTap() {
        val l1 = ShapeLayer(id = "s1", name = "Rect", x = 100f, y = 100f)
        val l2 = ShapeLayer(id = "s2", name = "Circle", x = 220f, y = 120f)
        val l3 = ShapeLayer(id = "s3", name = "Star", x = 500f, y = 500f)
        val base = ProjectState(id = "p_grp", layers = listOf(l1, l2, l3))

        val grouped = MultiSelectAndArtboardMath.groupLayers(base, setOf("s1", "s2"), "g1", "Badge")
        assertEquals(1, grouped.layerGroups.size)
        assertEquals("g1", grouped.layers.first { it.id == "s1" }.groupId)
        assertEquals("g1", grouped.layers.first { it.id == "s2" }.groupId)
        assertNull(grouped.layers.first { it.id == "s3" }.groupId)

        // Tapping grouped child without entering group selects the whole group on canvas
        val (tapIds, tapSingle) = MultiSelectAndArtboardMath.resolveCanvasTapSelection(grouped, "s1", null)
        assertEquals(setOf("s1", "s2"), tapIds)
        assertNull(tapSingle)

        // Entering group selects child individually
        val (enteredIds, enteredSingle) = MultiSelectAndArtboardMath.resolveCanvasTapSelection(grouped, "s1", "g1")
        assertTrue(enteredIds.isEmpty())
        assertEquals("s1", enteredSingle)

        // Drawer tree emits Star, then Badge folder, then Circle & Rect when expanded
        val nodes = MultiSelectAndArtboardMath.buildLayerDrawerNodes(grouped)
        assertEquals(4, nodes.size)
        assertTrue(nodes[1] is LayerDrawerNode.GroupNode)

        // Nested folder cycle prevention
        val withSub = MultiSelectAndArtboardMath.createEmptyFolder(grouped, "g_sub", "Inner", parentGroupId = "g1")
        val cycleAttempt = MultiSelectAndArtboardMath.moveGroupToParent(withSub, "g1", "g_sub")
        assertNull(cycleAttempt.layerGroups.first { it.id == "g1" }.parentGroupId)

        // Ungrouping dissolves folder and clears children's groupId
        val ungrouped = MultiSelectAndArtboardMath.ungroupFolder(grouped, "g1")
        assertTrue(ungrouped.layerGroups.isEmpty())
        assertNull(ungrouped.layers.first { it.id == "s1" }.groupId)
    }

    @Test
    fun layoutPreviewBoxes_fitMultiFramePacksInsidePreviewBoundsWithoutClipping() {
        val multiPresets = figmaLayoutPresets.filter { it.frames.size > 1 }
        assertTrue(multiPresets.isNotEmpty())
        val maxWrapW = 48f
        val maxWrapH = 36f
        val gap = 3f
        for (preset in multiPresets) {
            val boxes = MultiSelectAndArtboardMath.computeLayoutPreviewBoxes(
                frames = preset.frames,
                maxTotalWidthDp = maxWrapW,
                maxTotalHeightDp = maxWrapH,
                gapDp = gap
            )
            assertEquals(preset.frames.size, boxes.size)
            val totalWidth = boxes.sumOf { it.widthDp.toDouble() }.toFloat() + gap * (boxes.size - 1)
            val maxHeight = boxes.maxOf { it.heightDp }
            assertTrue("Preset ${preset.id} width $totalWidth exceeded $maxWrapW", totalWidth <= maxWrapW + 0.1f)
            assertTrue("Preset ${preset.id} height $maxHeight exceeded $maxWrapH", maxHeight <= maxWrapH + 0.1f)
            assertTrue(boxes.all { it.widthDp >= 5f && it.heightDp >= 5f })
        }
    }

    @Test
    fun artboardTitleHitTest_andAboveElementPopupPosition_workAccurately() {
        val rects = listOf(
            "ab1" to MultiSelectAndArtboardMath.BoundsRect(40f, 100f, 220f, 140f),
            "ab2" to MultiSelectAndArtboardMath.BoundsRect(300f, 100f, 480f, 140f)
        )
        assertEquals("ab1", MultiSelectAndArtboardMath.findArtboardTitleAt(rects, 110f, 120f, padPx = 8f))
        assertEquals("ab2", MultiSelectAndArtboardMath.findArtboardTitleAt(rects, 296f, 144f, padPx = 8f))
        assertNull(MultiSelectAndArtboardMath.findArtboardTitleAt(rects, 260f, 200f, padPx = 8f))

        // Element cleanly below top edge: popup centered horizontally above element
        val centeredAbove = MultiSelectAndArtboardMath.computeAboveElementPopupPosition(
            elementBounds = MultiSelectAndArtboardMath.BoundsRect(300f, 400f, 500f, 600f),
            popupWidth = 160f,
            popupHeight = 60f,
            viewportWidth = 1080f,
            viewportHeight = 1920f,
            gapPx = 12f,
            edgeMarginPx = 16f
        )
        assertEquals(320f, centeredAbove.x, 0.01f)
        assertEquals(328f, centeredAbove.y, 0.01f)

        // Element near top edge: falls back below element
        val fallbackBelow = MultiSelectAndArtboardMath.computeAboveElementPopupPosition(
            elementBounds = MultiSelectAndArtboardMath.BoundsRect(10f, 20f, 110f, 120f),
            popupWidth = 160f,
            popupHeight = 60f,
            viewportWidth = 1080f,
            viewportHeight = 1920f,
            gapPx = 12f,
            edgeMarginPx = 16f
        )
        assertEquals(16f, fallbackBelow.x, 0.01f)
        assertEquals(132f, fallbackBelow.y, 0.01f)
    }

    @Test
    fun pruneEmptyFolders_removesEmptyNestedFoldersRecursively() {
        val fOuter = com.tzerone.tzphotoedit.model.LayerGroup(
            id = "f_outer", name = "Outer", kind = com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
        )
        val fInner = com.tzerone.tzphotoedit.model.LayerGroup(
            id = "f_inner", name = "Inner", parentGroupId = "f_outer", kind = com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
        )
        val fPopulated = com.tzerone.tzphotoedit.model.LayerGroup(
            id = "f_pop", name = "Populated", kind = com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
        )
        val keptLayer = ShapeLayer(id = "s_keep", name = "Keep", x = 100f, y = 100f, width = 50f, height = 50f, groupId = "f_pop")
        val pruned = MultiSelectAndArtboardMath.pruneEmptyFolders(
            ProjectState(
                id = "p_prune",
                layers = listOf(keptLayer),
                layerGroups = listOf(fOuter, fInner, fPopulated)
            )
        )
        assertEquals(listOf("f_pop"), pruned.layerGroups.map { it.id })
    }

    @Test
    fun buildLayerDrawerNodes_distinguishesFolderHeadersAndInlineGroupTreeConnectors() {
        val folder = com.tzerone.tzphotoedit.model.LayerGroup(
            id = "fld_1", name = "Folder 1", kind = com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
        )
        val group = com.tzerone.tzphotoedit.model.LayerGroup(
            id = "grp_1", name = "Word", kind = com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
        )
        val lFolder = ShapeLayer(id = "lf", name = "InFolder", x = 10f, y = 10f, width = 20f, height = 20f, groupId = "fld_1")
        val g1 = ShapeLayer(id = "g1", name = "A", x = 20f, y = 20f, width = 20f, height = 20f, groupId = "grp_1")
        val g2 = ShapeLayer(id = "g2", name = "B", x = 40f, y = 20f, width = 20f, height = 20f, groupId = "grp_1")
        val g3 = ShapeLayer(id = "g3", name = "C", x = 60f, y = 20f, width = 20f, height = 20f, groupId = "grp_1")
        val proj = ProjectState(
            id = "p_tree",
            layers = listOf(lFolder, g1, g2, g3),
            layerGroups = listOf(folder, group)
        )
        val nodes = MultiSelectAndArtboardMath.buildLayerDrawerNodes(proj)
        assertTrue(nodes.any {
            it is LayerDrawerNode.GroupNode &&
                it.group.id == "fld_1" &&
                it.group.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
        })
        assertTrue(nodes.any {
            it is LayerDrawerNode.GroupNode &&
                it.group.id == "grp_1" &&
                it.group.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
        })

        val groupItemNodes = nodes.filterIsInstance<LayerDrawerNode.LayerNode>()
            .filter { it.layer.groupId == "grp_1" }
        assertEquals(3, groupItemNodes.size)
        assertEquals(1, groupItemNodes[0].depth)
        assertEquals(MultiSelectAndArtboardMath.GroupTreePos.TOP, groupItemNodes[0].groupLinkPos)
        assertEquals(MultiSelectAndArtboardMath.GroupTreePos.MIDDLE, groupItemNodes[1].groupLinkPos)
        assertEquals(MultiSelectAndArtboardMath.GroupTreePos.BOTTOM, groupItemNodes[2].groupLinkPos)
    }

    @Test
    fun exportDimensions_originalAndPresets_preserveResolutionAndAspect() {
        // 1. Background image matching aspect (e.g. 6000x4000 imported onto 4096x2731 canvas) exports exact 6000x4000
        val bgExact = MultiSelectAndArtboardMath.computeOriginalExportDimensions(
            abW = 4096,
            abH = 2731,
            bgImageW = 6000,
            bgImageH = 4000
        )
        assertEquals(6000 to 4000, bgExact)

        // 2. Rotated 90deg background swaps source width & height cleanly
        val bgRot = MultiSelectAndArtboardMath.computeOriginalExportDimensions(
            abW = 2731,
            abH = 4096,
            bgImageW = 6000,
            bgImageH = 4000,
            bgRotationDeg = 90
        )
        assertEquals(4000 to 6000, bgRot)

        // 3. Imported high-res image layer on blank/transparent canvas scales up cleanly to preserve photo detail
        val layerOrig = MultiSelectAndArtboardMath.computeOriginalExportDimensions(
            abW = 1280,
            abH = 960,
            primaryImgW = 4000,
            primaryImgH = 3000
        )
        assertEquals(4000 to 3000, layerOrig)

        // 4. Pure vector/text artboard with no raster images returns artboard dimensions
        val plain = MultiSelectAndArtboardMath.computeOriginalExportDimensions(abW = 1920, abH = 1080)
        assertEquals(1920 to 1080, plain)

        // 5. High-res presets (2K, 4K, 8K) preserve aspect and clamp safely <= 8192
        assertEquals(2048 to 1152, MultiSelectAndArtboardMath.computePresetExportDimensions(1920, 1080, 2048))
        assertEquals(3840 to 2160, MultiSelectAndArtboardMath.computePresetExportDimensions(1920, 1080, 3840))
        assertEquals(7680 to 4320, MultiSelectAndArtboardMath.computePresetExportDimensions(1920, 1080, 7680))
    }

    @Test
    fun calculateInSampleSize_preservesFullResolutionNearTargetCap() {
        assertEquals(1, MultiSelectAndArtboardMath.calculateInSampleSize(4000, 3000, 3840))
        assertEquals(1, MultiSelectAndArtboardMath.calculateInSampleSize(4000, 3000, 2048))
        assertEquals(2, MultiSelectAndArtboardMath.calculateInSampleSize(8000, 6000, 3840))
        assertEquals(2, MultiSelectAndArtboardMath.calculateInSampleSize(7680, 4320, 3840))
        assertEquals(1, MultiSelectAndArtboardMath.calculateInSampleSize(7680, 4320, 7680))
    }

    @Test
    fun movingArtboard_withPrecomputedContainedIds_keepsMovingLayersAcrossDragTicks() {
        val ab1 = ArtboardState(id = "ab1", name = "Main", x = 0f, y = 0f, width = 1000, height = 1000)
        val ab2 = ArtboardState(id = "ab2", name = "Side", x = 1200f, y = 0f, width = 1000, height = 1000)
        val innerLayer = ShapeLayer(id = "in1", name = "Inner", x = 500f, y = 500f, width = 200f, height = 200f)
        val outerLayer = ShapeLayer(id = "out1", name = "Outer", x = 1700f, y = 500f, width = 200f, height = 200f)
        val initial = ProjectState(
            id = "p_ab_move",
            width = 1000,
            height = 1000,
            artboards = listOf(ab1, ab2),
            activeArtboardId = ab1.id,
            layers = listOf(innerLayer, outerLayer)
        )
        val snapshotIds = MultiSelectAndArtboardMath.findContainedLayerIds(ab1, initial.layers)
        assertEquals(setOf("in1"), snapshotIds)

        val step1 = initial.movingArtboard("ab1", 150f, 80f, moveContainedLayers = true, precomputedContainedIds = snapshotIds)
        val step2 = step1.movingArtboard("ab1", 320f, -40f, moveContainedLayers = true, precomputedContainedIds = snapshotIds)
        val noOp = step2.movingArtboard("ab1", 320f, -40f, moveContainedLayers = true, precomputedContainedIds = snapshotIds)

        val movedIn = noOp.layers.first { it.id == "in1" }
        val keptOut = noOp.layers.first { it.id == "out1" }
        assertEquals(820f, movedIn.x, 0.01f)
        assertEquals(460f, movedIn.y, 0.01f)
        assertEquals(1700f, keptOut.x, 0.01f)
        assertEquals(500f, keptOut.y, 0.01f)
    }

    @Test
    fun snapGroupRotationDelta_snaps90DegAndTiltedLinesToCardinalAxes() {
        val snapPlus90 = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = 86f,
            originRotations = listOf(12f, -35f)
        )
        assertTrue(snapPlus90.snapped)
        assertEquals(90f, snapPlus90.deltaDeg, 0.01f)
        assertEquals(90f, snapPlus90.snappedDisplayDeg ?: Float.NaN, 0.01f)

        val snapMinus90 = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = -93f,
            originRotations = listOf(15f, 40f)
        )
        assertTrue(snapMinus90.snapped)
        assertEquals(-90f, snapMinus90.deltaDeg, 0.01f)

        val snap180 = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = 176f,
            originRotations = listOf(0f, 30f)
        )
        assertTrue(snap180.snapped)
        assertEquals(180f, snap180.deltaDeg, 0.01f)

        // Tilted parallel/orthogonal lines at 22 deg and 112 deg rotated -20 deg snap square to world cardinal 0/90 axes
        val snapTiltedLines = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = -20f,
            originRotations = listOf(22f, 112f)
        )
        assertTrue(snapTiltedLines.snapped)
        assertEquals(-22f, snapTiltedLines.deltaDeg, 0.01f)
        assertEquals(0f, snapTiltedLines.snappedDisplayDeg ?: Float.NaN, 0.01f)

        // 45-degree diagonals snap cleanly for arbitrary multi-selection orientations
        val snapPlus45 = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = 42.2f,
            originRotations = listOf(12f, -35f)
        )
        assertTrue(snapPlus45.snapped)
        assertEquals(45f, snapPlus45.deltaDeg, 0.01f)
        assertEquals(45f, snapPlus45.snappedDisplayDeg ?: Float.NaN, 0.01f)

        val snapMinus135 = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = -132.5f,
            originRotations = listOf(15f, 40f)
        )
        assertTrue(snapMinus135.snapped)
        assertEquals(-135f, snapMinus135.deltaDeg, 0.01f)

        // Smooth pull zone outside lock threshold eases out gradually without jumping
        val pullOut = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = 52.0f,
            originRotations = listOf(12f, -35f)
        )
        assertFalse(pullOut.snapped)
        assertNull(pullOut.snappedDisplayDeg)
        assertTrue(pullOut.deltaDeg > 45f && pullOut.deltaDeg < 52.0f)

        // Free rotation well between snap points
        val freeRotate = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = 22.5f,
            originRotations = listOf(12f, -35f)
        )
        assertFalse(freeRotate.snapped)
        assertEquals(22.5f, freeRotate.deltaDeg, 0.01f)

        // With snapping disabled, raw delta passes through unmodified
        val unSnapped = MultiSelectAndArtboardMath.snapGroupRotationDelta(
            rawDeltaDeg = 86f,
            originRotations = listOf(0f, 90f),
            snapEnabled = false
        )
        assertFalse(unSnapped.snapped)
        assertEquals(86f, unSnapped.deltaDeg, 0.01f)
        assertNull(unSnapped.snappedDisplayDeg)
    }

    @Test
    fun isPointWithinMultiSelectZone_protectsSelectionInsideAndNearUnionBounds() {
        val bounds = MultiSelectAndArtboardMath.BoundsRect(100f, 200f, 400f, 500f)

        // Inside gap of multi-selected bounds
        assertTrue(MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(250f, 350f, bounds, 20f))
        // Immediately outside union bounds within safety margin (prevents accidental deselect)
        assertTrue(MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(85f, 200f, bounds, 20f))
        assertTrue(MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(418f, 515f, bounds, 20f))
        // Clearly outside bounds + margin
        assertFalse(MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(70f, 200f, bounds, 20f))
        assertFalse(MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(250f, 530f, bounds, 20f))
        // Null bounds must return false safely
        assertFalse(MultiSelectAndArtboardMath.isPointWithinMultiSelectZone(250f, 350f, null, 20f))
    }

    @Test
    fun paddedLayerAndOffCanvasLayer_computeOuterWorldAabbAndMarqueeIntersection() {
        val paddedOutside = ShapeLayer(
            id = "s_out_pad",
            name = "Outside Padded",
            x = -250f,
            y = 120f,
            width = 120f,
            height = 80f,
            boxPadding = com.tzerone.tzphotoedit.model.LayerPaddingConfig(
                enabled = true,
                locked = false,
                top = 20f,
                bottom = 30f,
                left = 40f,
                right = 50f
            )
        )
        // Outer local bounds: [-100..110, -60..70] around (-250, 120) -> [-350..-140, 60..190]
        val aabb = MultiSelectAndArtboardMath.computeLayerAabb(paddedOutside)
        assertEquals(-350f, aabb.left, 0.5f)
        assertEquals(-140f, aabb.right, 0.5f)
        assertEquals(60f, aabb.top, 0.5f)
        assertEquals(190f, aabb.bottom, 0.5f)

        // Marquee touching ONLY the padded right extension [-165..-145] outside inner [-310..-190] intersects
        val hitPaddedExt = MultiSelectAndArtboardMath.selectIntersectingLayers(
            layers = listOf(paddedOutside),
            marqueeLeft = -165f,
            marqueeTop = 100f,
            marqueeRight = -145f,
            marqueeBottom = 130f
        )
        assertEquals(setOf("s_out_pad"), hitPaddedExt)
    }
}
