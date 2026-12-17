package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.TextLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EyedropperStateLogicTest {

    private val blue = 0xFF2563EB.toInt()
    private val green = 0xFF16A34A.toInt()
    private val fallback = 0xFFFFFFFF.toInt()

    @Test
    fun textLayer_applyEnablesAndSetsColor_disableClearsColorEnabled() {
        val text = TextLayer(id = "t1", name = "T", x = 0f, y = 0f, colorEnabled = false, color = 0xFFFFFFFF.toInt())
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), text))
        assertEquals(fallback, EyedropperStateLogic.initialTargetColor(false, BackgroundState(), text, fallback))

        val applied = EyedropperStateLogic.applyPickedColorToLayer(text, blue) as TextLayer
        assertTrue(applied.colorEnabled)
        assertEquals(FillType.COLOR, applied.fillType)
        assertEquals(blue, applied.color)
        assertTrue(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), applied))
        assertEquals(blue, EyedropperStateLogic.initialTargetColor(false, BackgroundState(), applied, fallback))

        val disabled = EyedropperStateLogic.disableLayerColor(applied) as TextLayer
        assertFalse(disabled.colorEnabled)
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), disabled))
    }

    @Test
    fun imageLayer_applyEnablesTint_disableClearsTintOverlay() {
        val img = ImageLayer(
            id = "i1",
            name = "Img",
            x = 0f,
            y = 0f,
            width = 100f,
            height = 100f,
            colorOverlayEnabled = false,
            colorOverlay = blue
        )
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), img))

        val applied = EyedropperStateLogic.applyPickedColorToLayer(img, green) as ImageLayer
        assertTrue(applied.colorOverlayEnabled)
        assertEquals(FillType.COLOR, applied.colorOverlayFillType)
        assertEquals(green, applied.colorOverlay)
        assertTrue(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), applied))
        assertEquals(green, EyedropperStateLogic.initialTargetColor(false, BackgroundState(), applied, fallback))

        val disabled = EyedropperStateLogic.disableLayerColor(applied) as ImageLayer
        assertFalse(disabled.colorOverlayEnabled)
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), disabled))
    }

    @Test
    fun backgroundState_applySetsColorType_disableSetsTransparent() {
        val bg = BackgroundState(type = BackgroundType.TRANSPARENT, color = 0)
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(true, bg, null))

        val applied = EyedropperStateLogic.applyPickedColorToBackground(bg, blue)
        assertEquals(BackgroundType.COLOR, applied.type)
        assertEquals(blue, applied.color)
        assertTrue(EyedropperStateLogic.isTargetColorEnabled(true, applied, null))
        assertEquals(blue, EyedropperStateLogic.initialTargetColor(true, applied, null, fallback))

        val disabled = EyedropperStateLogic.disableBackgroundColor(applied)
        assertEquals(BackgroundType.TRANSPARENT, disabled.type)
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(true, disabled, null))
    }

    @Test
    fun shapeArrowBezier_applyAndDisableWorkConsistently() {
        val shape = ShapeLayer(id = "s1", name = "S", x = 0f, y = 0f, color = fallback, colorEnabled = false, fillOpacity = 100)
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), shape))
        assertEquals(fallback, EyedropperStateLogic.initialTargetColor(false, BackgroundState(), shape, fallback))
        assertEquals(fallback, shape.effectiveFillColor())

        val shapeApplied = EyedropperStateLogic.applyPickedColorToLayer(shape, blue) as ShapeLayer
        assertTrue(shapeApplied.colorEnabled)
        assertEquals(100, shapeApplied.fillOpacity)
        assertEquals(blue, shapeApplied.color)
        assertEquals(blue, shapeApplied.effectiveFillColor())
        assertTrue(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), shapeApplied))

        val shapeDisabled = EyedropperStateLogic.disableLayerColor(shapeApplied) as ShapeLayer
        assertFalse(shapeDisabled.colorEnabled)
        assertEquals(100, shapeDisabled.fillOpacity)
        assertEquals(fallback, shapeDisabled.effectiveFillColor())
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), shapeDisabled))

        val arrow = ArrowLayer(id = "a1", name = "A", x = 0f, y = 0f, color = 0)
        val arrowApplied = EyedropperStateLogic.applyPickedColorToLayer(arrow, green) as ArrowLayer
        assertTrue(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), arrowApplied))
        val arrowDisabled = EyedropperStateLogic.disableLayerColor(arrowApplied) as ArrowLayer
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), arrowDisabled))

        val bezier = BezierLayer(id = "b1", name = "B", x = 0f, y = 0f, color = 0, stroke = StrokeConfig(color = 0))
        val bezierApplied = EyedropperStateLogic.applyPickedColorToLayer(bezier, blue) as BezierLayer
        assertEquals(blue, bezierApplied.color)
        assertEquals(blue, bezierApplied.stroke.color)
        val bezierDisabled = EyedropperStateLogic.disableLayerColor(bezierApplied) as BezierLayer
        assertFalse(EyedropperStateLogic.isTargetColorEnabled(false, BackgroundState(), bezierDisabled))
    }

    @Test
    fun gradientTransfer_supportedOnShapesAndTextOnly_neverAppliedToImageLayer() {
        val grad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 135f,
            stops = listOf(GradientStop(0f, blue), GradientStop(1f, green)),
            startX = 0.1f, startY = 0.1f, endX = 0.9f, endY = 0.9f
        )
        val style = EyedropperStateLogic.SampledStyle(color = blue, gradient = grad)

        val text = TextLayer(id = "t_g", name = "TG", x = 0f, y = 0f, textureUri = "some_tex")
        assertTrue(EyedropperStateLogic.supportsGradientTransfer(text))
        val textApplied = EyedropperStateLogic.applyPickedStyleToLayer(text, style) as TextLayer
        assertTrue(textApplied.colorEnabled)
        assertEquals(FillType.GRADIENT, textApplied.fillType)
        assertEquals(grad, textApplied.gradient)
        assertNull(textApplied.textureUri)

        val shape = ShapeLayer(id = "s_g", name = "SG", x = 0f, y = 0f)
        assertTrue(EyedropperStateLogic.supportsGradientTransfer(shape))
        val shapeApplied = EyedropperStateLogic.applyPickedStyleToLayer(shape, style) as ShapeLayer
        assertTrue(shapeApplied.colorEnabled)
        assertEquals(FillType.GRADIENT, shapeApplied.fillType)
        assertEquals(grad, shapeApplied.gradient)

        val img = ImageLayer(id = "i_g", name = "IG", x = 0f, y = 0f, width = 100f, height = 100f)
        assertFalse(EyedropperStateLogic.supportsGradientTransfer(img))
        val imgApplied = EyedropperStateLogic.applyPickedStyleToLayer(img, style) as ImageLayer
        assertTrue(imgApplied.colorOverlayEnabled)
        assertEquals(FillType.COLOR, imgApplied.colorOverlayFillType)
        assertEquals(blue, imgApplied.colorOverlay)
    }

    @Test
    fun commitDialogChoice_routesToApplyWhenEnabledAndDisableWhenOff() {
        var appliedColor: Int? = null
        var disabledCalled = false

        EyedropperStateLogic.commitDialogChoice(
            isEnabled = true,
            sampledColor = blue,
            onApplyColor = { appliedColor = it },
            onDisable = { disabledCalled = true }
        )
        assertEquals(blue, appliedColor)
        assertFalse(disabledCalled)

        appliedColor = null
        EyedropperStateLogic.commitDialogChoice(
            isEnabled = false,
            sampledColor = blue,
            onApplyColor = { appliedColor = it },
            onDisable = { disabledCalled = true }
        )
        assertEquals(null, appliedColor)
        assertTrue(disabledCalled)
    }
}
