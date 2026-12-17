package com.tzerone.tzphotoedit.engine

import android.graphics.Color
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SvgVectorCodecTest {

    @Test
    fun parseSvgToShapeLayers_parsesPathAndPrimitivesIntoEditableShapes() {
        val svg = """
            <svg viewBox="0 0 100 100" width="100" height="100">
              <rect x="10" y="10" width="30" height="30" rx="4" fill="#FF3B30" />
              <circle cx="70" cy="70" r="20" fill="#007AFF" stroke="#111111" stroke-width="2" />
              <path d="M 10 80 L 40 80 L 25 55 Z" fill="green" />
            </svg>
        """.trimIndent()

        val layers = SvgVectorCodec.parseSvgToShapeLayers(
            svgMarkup = svg,
            targetCenterX = 640f,
            targetCenterY = 640f,
            maxDimension = 400f
        )

        assertEquals(3, layers.size)
        for (layer in layers) {
            assertEquals(BoundedShapeLabel.CUSTOM_PATH, layer.shapeLabel)
            assertTrue(layer.customVectorPath?.commands?.isNotBlank() == true)
            assertTrue(VectorBooleanEngine.isBooleanSupported(layer))
        }
        assertEquals(0xFFFF3B30.toInt(), layers[0].color)
        assertTrue(layers[1].stroke.enabled)
    }

    @Test
    fun parseSvgToShapeLayers_handlesBarePathAndRejectsInvalidMarkup() {
        val barePath = """<path fill="#10B981" d="M 0 0 L 100 0 L 100 100 L 0 100 Z" />"""
        val layers = SvgVectorCodec.parseSvgToShapeLayers(barePath, 300f, 300f, 200f)
        assertEquals(1, layers.size)
        assertEquals(200f, layers[0].width, 1f)

        assertTrue(SvgVectorCodec.parseSvgToShapeLayers("not an svg", 0f, 0f, 200f).isEmpty())
        assertTrue(SvgVectorCodec.parseSvgToShapeLayers("", 0f, 0f, 200f).isEmpty())
    }

    @Test
    fun checkSvgExportEligibility_blocksPlainRasterArtboardsAndAllowsVectors() {
        val ab = ArtboardState(id = "ab1", name = "Main", x = 0f, y = 0f, width = 1080, height = 1080)
        val rasterOnly = ProjectState(
            id = "p_raster",
            width = 1080,
            height = 1080,
            artboards = listOf(ab),
            activeArtboardId = ab.id,
            layers = listOf(
                ImageLayer(
                    id = "img1",
                    name = "Photo",
                    x = 540f,
                    y = 540f,
                    width = 600f,
                    height = 600f,
                    uriString = "/tmp/photo.jpg"
                )
            )
        )
        val rasterRes = SvgVectorCodec.checkSvgExportEligibility(rasterOnly, rasterOnly.effectiveArtboards())
        assertFalse(rasterRes.eligible)
        assertTrue(rasterRes.reasonMessage.isNotBlank())

        val rasterBgOnly = ProjectState(
            id = "p_bg_img",
            width = 1080,
            height = 1080,
            artboards = listOf(ab.copy(background = BackgroundState(type = BackgroundType.IMAGE, imageUri = "/tmp/bg.png"))),
            activeArtboardId = ab.id,
            layers = emptyList()
        )
        assertFalse(SvgVectorCodec.checkSvgExportEligibility(rasterBgOnly, rasterBgOnly.effectiveArtboards()).eligible)

        val vectorAndText = rasterOnly.copy(
            layers = listOf(
                ShapeLayer(id = "s1", name = "Rect", x = 540f, y = 540f, width = 200f, height = 200f, color = 0xFF00FFFF.toInt()),
                TextLayer(id = "t1", name = "Title", x = 540f, y = 300f, text = "TZ Photo Edit")
            )
        )
        assertTrue(SvgVectorCodec.checkSvgExportEligibility(vectorAndText, listOf(ab)).eligible)

        val svgXml = SvgVectorCodec.generateSvgForArtboard(vectorAndText, ab, 1080, 1080)
        assertTrue(svgXml.contains("<svg"))
        assertTrue(svgXml.contains("<path"))
        assertTrue(svgXml.contains("TZ Photo Edit"))
        assertTrue(svgXml.contains("</svg>"))
    }

    @Test
    fun vectorBooleanEngine_allowsShapesAndText_rejectsImagesAndDrawings() {
        assertTrue(VectorBooleanEngine.isBooleanSupported(ShapeLayer(id = "s", name = "Shape", x = 10f, y = 10f)))
        assertTrue(VectorBooleanEngine.isBooleanSupported(TextLayer(id = "t", name = "Text", x = 10f, y = 10f, text = "Hi")))
        assertTrue(VectorBooleanEngine.isBooleanSupported(BezierLayer(id = "b", name = "Bezier", x = 10f, y = 10f)))
        assertTrue(VectorBooleanEngine.isBooleanSupported(ArrowLayer(id = "a", name = "Arrow", x = 10f, y = 10f)))
        assertFalse(VectorBooleanEngine.isBooleanSupported(ImageLayer(id = "i", name = "Image", x = 10f, y = 10f, width = 100f, height = 100f, uriString = "/tmp/a.png")))
        assertFalse(VectorBooleanEngine.isBooleanSupported(DrawingLayer(id = "d", name = "Draw", x = 10f, y = 10f, width = 100f, height = 100f, sourceWidth = 100f, sourceHeight = 100f, strokes = emptyList())))
    }
}
