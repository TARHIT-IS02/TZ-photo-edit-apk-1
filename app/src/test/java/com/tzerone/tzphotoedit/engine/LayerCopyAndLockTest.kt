package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerCopyAndLockTest {

    @Test
    fun duplicateAsUnlocked_clearsLockFlagAcrossAllLayerTypes() {
        val lockedText = TextLayer(id = "t1", name = "Headline", x = 100f, y = 200f, locked = true, text = "Vector")
        val lockedShape = ShapeLayer(id = "s1", name = "Badge", x = 300f, y = 400f, locked = true)
        val lockedImage = ImageLayer(id = "i1", name = "Photo", x = 500f, y = 600f, width = 240f, height = 180f, locked = true)
        val lockedBezier = BezierLayer(
            id = "b1",
            name = "Path",
            x = 200f,
            y = 250f,
            locked = true,
            anchors = listOf(BezierAnchor(0.1f, 0.1f), BezierAnchor(0.9f, 0.9f))
        )
        val lockedArrow = ArrowLayer(id = "a1", name = "Arrow", x = 150f, y = 150f, locked = true)
        val lockedDrawing = DrawingLayer(
            id = "d1",
            name = "Sketch",
            x = 640f,
            y = 640f,
            width = 1280f,
            height = 1280f,
            locked = true,
            sourceWidth = 1280f,
            sourceHeight = 1280f,
            strokes = listOf(DrawingStroke(listOf(DrawPoint(0.2f, 0.2f), DrawPoint(0.8f, 0.8f)), color = -1, width = 12f))
        )

        val layers = listOf(lockedText, lockedShape, lockedImage, lockedBezier, lockedArrow, lockedDrawing)
        layers.forEachIndexed { idx, src ->
            val cloned = LayerCopyHelper.duplicateAsUnlocked(
                source = src,
                newId = "clone_$idx",
                offsetX = 40f,
                offsetY = 40f
            )
            assertFalse("Clone of ${src::class.simpleName} must be unlocked", cloned.locked)
            assertTrue("Original ${src::class.simpleName} remains locked", src.locked)
            assertEquals("${src.name} Copy", cloned.name)
            assertEquals(src.x + 40f, cloned.x, 0.01f)
            assertEquals(src.y + 40f, cloned.y, 0.01f)
            assertEquals(src.hidden, cloned.hidden)
        }
    }

    @Test
    fun duplicateAsUnlocked_clampsCenterWhenMaxBoundsProvided() {
        val lockedText = TextLayer(id = "t_edge", name = "Edge", x = 1270f, y = 1265f, locked = true)
        val cloned = LayerCopyHelper.duplicateAsUnlocked(
            source = lockedText,
            newId = "clone_edge",
            offsetX = 32f,
            offsetY = 32f,
            maxCenterX = 1280f,
            maxCenterY = 1280f
        )
        assertFalse(cloned.locked)
        assertEquals(1280f, cloned.x, 0.01f)
        assertEquals(1280f, cloned.y, 0.01f)
    }

    @Test
    fun artboardSelectionGuards_blockLockedAndHiddenLayers() {
        assertTrue(LayerTransformMath.isLayerSelectableOnArtboard(hidden = false, locked = false))
        assertFalse(LayerTransformMath.isLayerSelectableOnArtboard(hidden = false, locked = true))
        assertFalse(LayerTransformMath.isLayerSelectableOnArtboard(hidden = true, locked = false))
        assertFalse(LayerTransformMath.isLayerSelectableOnArtboard(hidden = true, locked = true))

        assertTrue(LayerTransformMath.shouldShowArtboardSelection(hidden = false, locked = false))
        assertFalse(LayerTransformMath.shouldShowArtboardSelection(hidden = false, locked = true))
        assertFalse(LayerTransformMath.shouldShowArtboardSelection(hidden = true, locked = false))
    }
}
