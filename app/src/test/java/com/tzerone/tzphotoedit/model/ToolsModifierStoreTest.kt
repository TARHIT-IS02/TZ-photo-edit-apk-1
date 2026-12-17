package com.tzerone.tzphotoedit.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsModifierStoreTest {

    @Test
    fun partA_exactCanonicalToolOrders_matchSpecification() {
        assertEquals(
            listOf("+ text", "quotes"),
            ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_EMPTY).map { it.label }
        )

        assertEquals(
            listOf(
                "styles", "edit", "delete", "copy", "font",
                "to front", "to back", "layer up", "layer down",
                "position", "relative position", "fit size", "rotate",
                "size", "align", "style", "case", "spacing", "padding", "curve", "background", "texture",
                "color", "eyedropper", "color palette", "Grad Crop", "opacity",
                "stroke", "shadow", "Realistic Shadow", "inner shadow", "emboss", "reflection",
                "shining", "glow", "relight", "blend",
                "mask", "perspective", "3d rotate", "3d text", "3d shadow",
                "pathfinder", "shape builder", "to shape", "to image"
            ),
            ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_SELECTED).map { it.label }
        )

        assertEquals(
            listOf("import", "stickers", "paint"),
            ToolsModifierStore.defaultToolsFor(ToolArea.IMAGE_EMPTY).map { it.label }
        )

        assertEquals(
            listOf(
                "reselect", "delete", "copy", "crop",
                "to front", "to back", "layer up", "layer down",
                "position", "relative position", "relative size", "fit size", "rotate", "padding", "radius",
                "color", "eyedropper", "color palette", "filters", "color grade", "opacity", "blur", "Grad Crop",
                "auto bg remover", "cutout", "eraser", "erase color", "retouch", "retouch opacity", "warp", "mask",
                "stroke", "shadow", "Realistic Shadow", "inner shadow", "emboss", "reflection",
                "shining", "glow", "relight", "rim light", "blend",
                "perspective", "3d rotate", "3d image", "3d shadow"
            ),
            ToolsModifierStore.defaultToolsFor(ToolArea.IMAGE_SELECTED).map { it.label }
        )

        assertEquals(
            listOf("styles", "shapes", "shaper", "input svg", "import files", "paste svg", "bezier", "arrow"),
            ToolsModifierStore.defaultToolsFor(ToolArea.SHAPES_EMPTY).map { it.label }
        )

        assertEquals(
            listOf(
                "styles", "edit", "edit points", "delete", "copy",
                "to front", "to back", "layer up", "layer down",
                "position", "relative position", "relative size", "fit size", "rotate", "padding", "radius",
                "color", "eyedropper", "color palette", "texture", "stroke", "Grad Crop", "opacity",
                "pathfinder", "shape builder", "shaper",
                "blur", "shadow", "Realistic Shadow", "inner shadow", "emboss", "reflection",
                "shining", "glow", "relight", "rim light", "blend",
                "mask", "perspective", "3d rotate", "3d shape", "3d shadow",
                "to image"
            ),
            ToolsModifierStore.defaultToolsFor(ToolArea.SHAPES_SELECTED).map { it.label }
        )

        assertEquals(
            listOf(
                "color", "eyedropper", "transparent", "from gallery",
                "image size", "advance size", "crop", "preset bg",
                "bg blur", "rotate bg", "radius",
                "add artboard", "select artboard", "layout", "crop artboard", "Delete Artboard"
            ),
            ToolsModifierStore.defaultToolsFor(ToolArea.BACKGROUND).map { it.label }
        )

        assertEquals(
            listOf("vignette", "noise", "stripes", "brightness", "contrast", "hue", "saturation", "color grade"),
            ToolsModifierStore.defaultToolsFor(ToolArea.EFFECTS).map { it.label }
        )
    }

    @Test
    fun partA_sharedOrderAndPlacementRules_holdForTextImageShapesAndBg() {
        val textLabels = ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_SELECTED).map { it.label }
        val imgLabels = ToolsModifierStore.defaultToolsFor(ToolArea.IMAGE_SELECTED).map { it.label }
        val shapesLabels = ToolsModifierStore.defaultToolsFor(ToolArea.SHAPES_SELECTED).map { it.label }
        val bgLabels = ToolsModifierStore.defaultToolsFor(ToolArea.BACKGROUND).map { it.label }

        val arrange = listOf("to front", "to back", "layer up", "layer down", "position", "relative position")
        val fxText = listOf(
            "stroke", "shadow", "inner shadow", "emboss", "reflection",
            "shining", "glow", "relight", "blend"
        )
        val fxShape = listOf(
            "stroke", "shadow", "inner shadow", "emboss", "reflection",
            "shining", "glow", "relight", "rim light", "blend"
        )
        val fxImage = listOf(
            "color grade", "stroke", "shadow", "inner shadow", "emboss", "reflection",
            "shining", "glow", "relight", "rim light", "blend"
        )

        assertEquals(arrange, textLabels.filter { it in arrange })
        assertEquals(arrange, imgLabels.filter { it in arrange })
        assertEquals(arrange, shapesLabels.filter { it in arrange })
        assertEquals(fxText, textLabels.filter { it in fxImage })
        assertEquals(fxImage, imgLabels.filter { it in fxImage })
        assertEquals(fxShape, shapesLabels.filter { it in fxImage })

        // In Shapes selected: position -> relative position -> relative size -> fit size -> rotate -> padding -> radius
        val relSizeIdx = shapesLabels.indexOf("relative size")
        assertTrue(relSizeIdx >= 0)
        assertEquals(relSizeIdx + 1, shapesLabels.indexOf("fit size"))
        assertEquals(relSizeIdx + 2, shapesLabels.indexOf("rotate"))
        assertEquals(relSizeIdx + 3, shapesLabels.indexOf("padding"))
        assertEquals(relSizeIdx + 4, shapesLabels.indexOf("radius"))
        assertEquals(shapesLabels.indexOf("pathfinder") + 1, shapesLabels.indexOf("shape builder"))

        // Text: size -> align -> style -> case -> spacing -> padding
        val sizeIdx = textLabels.indexOf("size")
        assertEquals(sizeIdx + 1, textLabels.indexOf("align"))
        assertEquals(sizeIdx + 2, textLabels.indexOf("style"))
        assertEquals(sizeIdx + 3, textLabels.indexOf("case"))
        assertEquals(sizeIdx + 4, textLabels.indexOf("spacing"))
        assertEquals(sizeIdx + 5, textLabels.indexOf("padding"))

        // Color & palette grouping
        val imgColorIdx = imgLabels.indexOf("color")
        assertEquals(imgColorIdx + 1, imgLabels.indexOf("eyedropper"))
        assertEquals(imgColorIdx + 2, imgLabels.indexOf("color palette"))
        assertEquals(imgColorIdx + 3, imgLabels.indexOf("filters"))
        assertEquals(textLabels.indexOf("eyedropper") + 1, textLabels.indexOf("color palette"))
        assertEquals(textLabels.indexOf("color palette") + 1, textLabels.indexOf("Grad Crop"))
        assertEquals(shapesLabels.indexOf("eyedropper") + 1, shapesLabels.indexOf("color palette"))
        assertEquals(textLabels.indexOf("shadow") + 1, textLabels.indexOf("Realistic Shadow"))
        assertEquals(imgLabels.indexOf("shadow") + 1, imgLabels.indexOf("Realistic Shadow"))
        assertEquals(shapesLabels.indexOf("shadow") + 1, shapesLabels.indexOf("Realistic Shadow"))

        // Retouch opacity sits right next to retouch
        assertEquals(imgLabels.indexOf("retouch") + 1, imgLabels.indexOf("retouch opacity"))

        // Background: radius -> add artboard -> select artboard -> layout -> Delete Artboard
        assertEquals(bgLabels.indexOf("color") + 1, bgLabels.indexOf("eyedropper"))
        val radIdx = bgLabels.indexOf("radius")
        assertTrue(radIdx >= 0)
        assertEquals(radIdx + 1, bgLabels.indexOf("add artboard"))
        assertEquals(radIdx + 2, bgLabels.indexOf("select artboard"))
        assertEquals(radIdx + 3, bgLabels.indexOf("layout"))
        assertEquals(radIdx + 4, bgLabels.indexOf("crop artboard"))
        assertEquals(radIdx + 5, bgLabels.indexOf("Delete Artboard"))
        assertEquals("Delete Artboard", bgLabels.last())
        val duplicatedEffects = setOf("noise", "stripes", "brightness", "contrast", "hue", "saturation")
        assertTrue(bgLabels.none { it in duplicatedEffects })
    }

    @Test
    fun stylesAndEditTextTools_areUnlockedForReorderingAndVisibility() {
        val textSelected = ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_SELECTED)
        assertEquals("text_styles", textSelected[0].id)
        assertEquals("text_edit", textSelected[1].id)
        assertEquals("delete", textSelected[2].id)
        assertEquals("copy", textSelected[3].id)
        assertEquals("text_font", textSelected[4].id)
        val stylesItem = textSelected.first { it.id == "text_styles" }
        val editItem = textSelected.first { it.id == "text_edit" }
        assertFalse(stylesItem.locked)
        assertTrue(stylesItem.visible)
        assertFalse(editItem.locked)
        assertTrue(editItem.visible)

        val afterHide = ToolsModifierStore.setToolVisible(
            ToolsModifierStore.setToolVisible(textSelected, "text_styles", false),
            "text_edit",
            false
        )
        assertFalse(afterHide.first { it.id == "text_styles" }.visible)
        assertFalse(afterHide.first { it.id == "text_edit" }.visible)

        val movedStyles = ToolsModifierStore.moveToolItem(ToolArea.TEXT_SELECTED, textSelected, 0, 5)
        assertEquals("text_styles", movedStyles[5].id)
    }

    @Test
    fun reconcileAreaTools_dropsUnknown_appendsMissing_andPreservesCustomVisibility() {
        val incoming = listOf(
            ToolEntry("copy", "copy", visible = false),
            ToolEntry("nonexistent_tool", "nonexistent", visible = true),
            ToolEntry("text_edit", "edit", visible = false),
            ToolEntry("text_styles", "styles", visible = false),
            ToolEntry("copy", "copy", visible = true) // duplicate should be ignored
        )

        val reconciled = ToolsModifierStore.reconcileAreaTools(ToolArea.TEXT_SELECTED, incoming)
        val defaults = ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_SELECTED)

        assertEquals(defaults.size, reconciled.size)
        assertEquals("copy", reconciled[0].id)
        assertFalse(reconciled[0].visible)
        assertEquals("text_edit", reconciled[1].id)
        assertFalse(reconciled[1].visible)
        assertEquals("text_styles", reconciled[2].id)
        assertFalse(reconciled[2].visible)
        assertTrue(reconciled.none { it.id == "nonexistent_tool" })
        assertEquals(defaults.map { it.id }.toSet(), reconciled.map { it.id }.toSet())
    }

    @Test
    fun encodeAndDecodeJson_roundTripsCustomOrderAndVisibility() {
        val bgDefaults = ToolsModifierStore.defaultToolsFor(ToolArea.BACKGROUND)
        val radFromIdx = bgDefaults.indexOfFirst { it.id == "bg_radius" }
        val customBg = ToolsModifierStore.moveToolItem(
            ToolArea.BACKGROUND,
            bgDefaults,
            radFromIdx,
            2
        ).let { ToolsModifierStore.setToolVisible(it, "bg_blur", false) }

        val inputMap = mapOf(ToolArea.BACKGROUND to customBg)
        val json = ToolsModifierStore.encodeToJson(inputMap)
        val decoded = ToolsModifierStore.decodeFromJson(JSONObject(json.toString()))

        val restoredBg = decoded.getValue(ToolArea.BACKGROUND)
        assertEquals(customBg.map { it.id }, restoredBg.map { it.id })
        assertEquals(customBg.map { it.visible }, restoredBg.map { it.visible })
        assertEquals(
            ToolsModifierStore.defaultToolsFor(ToolArea.EFFECTS).map { it.id },
            decoded.getValue(ToolArea.EFFECTS).map { it.id }
        )
    }

    @Test
    fun images_excludePathfinderShapeBuilderAndShapeConversion_whileShapesAndTextSupportThem() {
        val imageTools = ToolsModifierStore.defaultToolsFor(ToolArea.IMAGE_SELECTED)
        assertEquals(listOf("img_reselect", "delete", "copy", "img_crop"), imageTools.take(4).map { it.id })
        assertTrue(imageTools.none { it.id == "shape_boolean" || it.id == "shape_builder" || it.id == "to_shape" || it.id == "to_image" })

        val shapeTools = ToolsModifierStore.defaultToolsFor(ToolArea.SHAPES_SELECTED)
        assertEquals(listOf("shape_styles", "pick_shape", "shape_edit_points", "delete", "copy"), shapeTools.take(5).map { it.id })
        assertTrue(shapeTools.any { it.id == "shape_shaper" })
        assertTrue(shapeTools.any { it.id == "shape_boolean" })
        assertTrue(shapeTools.any { it.id == "shape_builder" })

        val textTools = ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_SELECTED)
        assertEquals(
            listOf("text_styles", "text_edit", "delete", "copy", "text_font", "to_front", "to_back", "layer_up"),
            textTools.take(8).map { it.id }
        )
        assertTrue(textTools.any { it.id == "shape_boolean" })
        assertTrue(textTools.any { it.id == "shape_builder" })

        assertTrue(com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isBooleanSupported(ShapeLayer(id = "s", name = "S", x = 10f, y = 10f)))
        assertTrue(com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isBooleanSupported(TextLayer(id = "t", name = "T", x = 10f, y = 10f, text = "Hi")))
        assertTrue(com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isBooleanSupported(BezierLayer(id = "b", name = "B", x = 10f, y = 10f)))
        assertTrue(com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isBooleanSupported(ArrowLayer(id = "a", name = "A", x = 10f, y = 10f)))
        assertFalse(com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isBooleanSupported(ImageLayer(id = "i", name = "I", x = 10f, y = 10f, width = 100f, height = 100f)))
        assertFalse(com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isBooleanSupported(DrawingLayer(id = "d", name = "D", x = 10f, y = 10f, width = 100f, height = 100f, sourceWidth = 100f, sourceHeight = 100f, strokes = emptyList())))
    }

    @Test
    fun mainTools_andTextToShape_defaultsAndRoundTripWork() {
        val mainDefaults = ToolsModifierStore.defaultToolsFor(ToolArea.MAIN_TOOLS)
        assertEquals(
            listOf("main_undo", "main_redo", "main_grid", "main_hand_tool", "main_layers", "main_zoom_pill"),
            mainDefaults.map { it.id }
        )
        assertTrue(mainDefaults.all { it.visible && !it.locked })

        val reordered = ToolsModifierStore.moveToolItem(ToolArea.MAIN_TOOLS, mainDefaults, 5, 0)
            .let { ToolsModifierStore.setToolVisible(it, "main_grid", false) }
        val json = ToolsModifierStore.encodeToJson(mapOf(ToolArea.MAIN_TOOLS to reordered))
        val decoded = ToolsModifierStore.decodeFromJson(JSONObject(json.toString()))
        val restoredMain = decoded.getValue(ToolArea.MAIN_TOOLS)
        assertEquals("main_zoom_pill", restoredMain.first().id)
        assertFalse(restoredMain.first { it.id == "main_grid" }.visible)

        val textTools = ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_SELECTED)
        assertTrue(textTools.any { it.id == "text_to_shape" && it.label == "to shape" })
    }

    @Test
    fun reconcileAreaTools_rev15Anchors_insertLightingGradingAndBlendAfterReflectionAndSaturation() {
        val legacyText = ToolsModifierStore.defaultToolsFor(ToolArea.TEXT_SELECTED).filterNot {
            it.id in setOf("layer_shining", "layer_glow", "layer_relight", "layer_blend")
        }
        val reconciledText = ToolsModifierStore.reconcileAreaTools(ToolArea.TEXT_SELECTED, legacyText).map { it.id }
        val reflIdx = reconciledText.indexOf("text_reflection")
        assertEquals(
            listOf("layer_shining", "layer_glow", "layer_relight", "layer_blend"),
            reconciledText.subList(reflIdx + 1, reflIdx + 5)
        )

        val legacyFx = ToolsModifierStore.defaultToolsFor(ToolArea.EFFECTS).filterNot { it.id == "fx_color_grading" }
        val reconciledFx = ToolsModifierStore.reconcileAreaTools(ToolArea.EFFECTS, legacyFx).map { it.id }
        assertEquals(reconciledFx.indexOf("fx_saturation") + 1, reconciledFx.indexOf("fx_color_grading"))

        val legacyShapes = ToolsModifierStore.defaultToolsFor(ToolArea.SHAPES_SELECTED).filterNot { it.id == "color_palette" }
        val reconciledShapes = ToolsModifierStore.reconcileAreaTools(ToolArea.SHAPES_SELECTED, legacyShapes).map { it.id }
        assertEquals(reconciledShapes.indexOf("shape_eyedropper") + 1, reconciledShapes.indexOf("color_palette"))
    }
}
