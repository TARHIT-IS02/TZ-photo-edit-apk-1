package com.tzerone.tzphotoedit.model

import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapeTemplateCodecTest {

    @Test
    fun roundTripSingleTemplateJson_preservesAppearanceAndGeometry() {
        val layer = ShapeLayer(
            id = "shp_src",
            name = "Gold Badge",
            x = 500f,
            y = 400f,
            width = 320f,
            height = 180f,
            shapeLabel = BoundedShapeLabel.HEX,
            fillType = FillType.COLOR,
            colorEnabled = true,
            color = Color.parseColor("#FFD4AF37"),
            cornerRadius = 24,
            stroke = StrokeConfig(enabled = true, width = 8f, color = Color.WHITE),
            shadow = ShadowConfig(enabled = true, blur = 14f, offsetX = 4f, offsetY = 6f, color = Color.BLACK)
        )
        val tpl = SavedShapeTemplate.fromShapeLayer(layer)
        val json = ShapeTemplateCodec.exportSingleTemplateJson(tpl)
        val imported = ShapeTemplateCodec.importTemplatesJson(json)
        assertEquals(1, imported.size)
        val parsed = imported.first()
        assertEquals(BoundedShapeLabel.HEX, parsed.shapeLabel)
        assertEquals(320f, parsed.width, 0.01f)
        assertEquals(180f, parsed.height, 0.01f)
        assertEquals(Color.parseColor("#FFD4AF37"), parsed.color)
        assertTrue(parsed.stroke.enabled)
        assertEquals(8f, parsed.stroke.width, 0.01f)
        assertTrue(parsed.shadow.enabled)
    }

    @Test
    fun groupedShapeTemplate_roundTripsAndRestoresGroup() {
        val s1 = ShapeLayer(
            id = "s1",
            name = "Base",
            x = 300f,
            y = 400f,
            width = 200f,
            height = 120f,
            shapeLabel = BoundedShapeLabel.RECT,
            colorEnabled = true,
            color = Color.RED
        )
        val s2 = ShapeLayer(
            id = "s2",
            name = "Badge",
            x = 360f,
            y = 380f,
            width = 80f,
            height = 80f,
            rotation = 15f,
            shapeLabel = BoundedShapeLabel.STAR,
            colorEnabled = true,
            color = Color.YELLOW
        )
        val tpl = SavedShapeTemplate.fromGroupedShapes(listOf(s1, s2), groupName = "Promo Badge")
        assertTrue(tpl.isGroupedTemplate)
        assertEquals(2, tpl.groupShapes.size)

        val json = ShapeTemplateCodec.exportSingleTemplateJson(tpl)
        val imported = ShapeTemplateCodec.importTemplatesJson(json)
        assertEquals(1, imported.size)
        val parsed = imported.first()
        assertTrue(parsed.isGroupedTemplate)
        assertEquals("Promo Badge", parsed.name)
        assertEquals(2, parsed.groupShapes.size)

        val (grp, restored) = parsed.toNewGroupedLayers(640f, 640f)
        assertEquals(LayerContainerKind.GROUP, grp.kind)
        assertEquals("Promo Badge", grp.name)
        assertEquals(2, restored.size)
        assertTrue(restored.all { it.groupId == grp.id })
        assertEquals(Color.RED, restored[0].color)
        assertEquals(Color.YELLOW, restored[1].color)
        assertEquals(15f, restored[1].rotation, 0.01f)
    }

    @Test
    fun applyTo_preservesTargetLayerPositionAndId() {
        val tpl = ShapeTemplateCodec.referenceDefaultTemplates.first()
        val target = ShapeLayer(id = "target_1", name = "My Shape", x = 123f, y = 456f)
        val applied = tpl.applyTo(target)
        assertEquals("target_1", applied.id)
        assertEquals(123f, applied.x, 0.01f)
        assertEquals(456f, applied.y, 0.01f)
        assertEquals(tpl.shapeLabel, applied.shapeLabel)
        assertEquals(tpl.color, applied.color)
    }

    @Test
    fun referenceDefaultTemplates_limitedToFourAndValid() {
        val defaults = ShapeTemplateCodec.referenceDefaultTemplates
        assertEquals(4, defaults.size)
        for (d in defaults) {
            val layer = d.toNewShapeLayer(640f, 640f)
            assertNotNull(layer)
            assertTrue(layer.width > 0f && layer.height > 0f)
            assertTrue(layer.opacity in 0..100)
        }
    }
}
