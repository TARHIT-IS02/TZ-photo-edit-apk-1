package com.tzerone.tzphotoedit.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelLabModelsSerializationTest {

    @Test
    fun projectRoundTrip_preservesGlowEmbossBackgroundGradientThreeDColorAndDrawingShadow() {
        val customGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 45f,
            stops = listOf(
                GradientStop(0f, 0xFFFF3366.toInt()),
                GradientStop(1f, 0xFF112233.toInt())
            )
        )
        val gradShadow = ShadowConfig(
            enabled = true,
            color = 0xFF123456.toInt(),
            blur = 18f,
            offsetX = 4f,
            offsetY = -3f,
            outerGlow = true,
            opacity = 82,
            isGradient = true,
            gradient = customGrad
        )
        val tdShadow = ThreeDShadowConfig(
            enabled = true,
            color = 0xFF0F172A.toInt(),
            opacity = 74,
            blur = 22f,
            offsetY = 38f,
            expand = 65,
            isGradient = true,
            gradient = customGrad,
            floorRotation = -28f
        )
        val blurCfg = BlurConfig(
            enabled = true,
            mode = BlurMode.RADIAL,
            radius = 28,
            intensity = 84,
            centerX = 0.35f,
            centerY = 0.65f
        )

        val textLayer = TextLayer(
            id = "t1",
            name = "Title",
            x = 540f,
            y = 400f,
            text = "TZ Studio",
            shadow = gradShadow,
            innerShadow = ShadowConfig(enabled = true, color = 0xFF654321.toInt(), blur = 10f, offsetX = -2f, offsetY = 5f, outerGlow = true, opacity = 75),
            emboss = EmbossConfig(enabled = true, lightAngle = 120, intensity = 77, ambient = 22, hardness = 88, bevel = 31, simulateLighting = false),
            threeD = ThreeDConfig(enabled = true, depth = 16, darken = 52, angle = 110, colorAuto = false, color = 0xFF223344.toInt(), simulateLighting = true, lightAngle = 60, lightIntensity = 72),
            threeDShadow = tdShadow,
            background = TextBackgroundConfig(
                enabled = true,
                fillType = FillType.GRADIENT,
                color = 0xFF00AAFF.toInt(),
                gradient = customGrad,
                padLeft = 18f,
                padRight = 22f,
                padTop = 14f,
                padBottom = 28f,
                radius = 19f
            )
        )
        val shapeLayer = ShapeLayer(
            id = "s1",
            name = "Badge",
            x = 300f,
            y = 500f,
            shadow = gradShadow,
            innerShadow = ShadowConfig(enabled = true, color = 0xFF00BBAA.toInt(), outerGlow = true),
            emboss = EmbossConfig(enabled = true, lightAngle = 210, intensity = 64, ambient = 33, hardness = 72, bevel = 16, simulateLighting = true),
            threeD = ThreeDConfig(enabled = true, depth = 20, darken = 60, angle = 90, colorAuto = false, color = 0xFFFFAA00.toInt(), simulateLighting = false, lightAngle = 15, lightIntensity = 55),
            threeDShadow = tdShadow
        )
        val bezierLayer = BezierLayer(
            id = "b1",
            name = "Curve",
            x = 200f,
            y = 200f,
            anchors = listOf(BezierAnchor(10f, 20f), BezierAnchor(200f, 300f)),
            shadow = ShadowConfig(enabled = true, color = 0xFF00FF00.toInt(), blur = 14f, offsetX = 9f, offsetY = -7f, outerGlow = true, opacity = 66, isGradient = true, gradient = customGrad)
        )
        val arrowLayer = ArrowLayer(
            id = "a1",
            name = "Pointer",
            x = 400f,
            y = 700f,
            shadow = ShadowConfig(enabled = true, color = 0xFF0000FF.toInt(), blur = 20f, offsetX = -5f, offsetY = 11f, outerGlow = true, opacity = 91, isGradient = true, gradient = customGrad)
        )
        val imageLayer = ImageLayer(
            id = "i1",
            name = "Photo",
            x = 600f,
            y = 650f,
            width = 500f,
            height = 400f,
            uriString = "file:///tmp/photo.png",
            shadow = gradShadow,
            innerShadow = ShadowConfig(enabled = true, color = 0xFF444444.toInt(), outerGlow = true),
            blur = blurCfg,
            emboss = EmbossConfig(enabled = true, lightAngle = 95, intensity = 81, ambient = 40, hardness = 65, bevel = 24, simulateLighting = true),
            threeD = ThreeDConfig(enabled = true, depth = 14, darken = 48, angle = 35, colorAuto = false, color = 0xFF1E293B.toInt(), simulateLighting = true, lightAngle = 140, lightIntensity = 80),
            threeDShadow = tdShadow
        )
        val drawingLayer = DrawingLayer(
            id = "d1",
            name = "Sketch",
            x = 540f,
            y = 675f,
            width = 1080f,
            height = 1080f,
            sourceWidth = 1080f,
            sourceHeight = 1080f,
            strokes = emptyList(),
            shadow = ShadowConfig(enabled = true, color = 0xFFCC2244.toInt(), blur = 16f, offsetX = 7f, offsetY = 8f, outerGlow = true, opacity = 88)
        )

        val project = ProjectState(
            id = "proj_roundtrip",
            name = "RoundTrip",
            width = 1080,
            height = 1350,
            background = BackgroundState(
                type = BackgroundType.COLOR,
                color = 0xFF102030.toInt(),
                blur = BlurConfig(enabled = true, mode = BlurMode.ZOOM, radius = 32, intensity = 90, centerX = 0.25f, centerY = 0.75f)
            ),
            layers = listOf(textLayer, shapeLayer, bezierLayer, arrowLayer, imageLayer, drawingLayer)
        )

        val restored = ProjectState.fromJson(JSONObject(project.toJson().toString()))
        assertEquals(6, restored.layers.size)
        assertTrue(restored.background.blur.enabled)
        assertEquals(BlurMode.ZOOM, restored.background.blur.mode)
        assertEquals(32, restored.background.blur.radius)
        assertEquals(90, restored.background.blur.intensity)
        assertEquals(0.25f, restored.background.blur.centerX, 0.01f)
        assertEquals(0.75f, restored.background.blur.centerY, 0.01f)

        val rt = restored.layers[0] as TextLayer
        assertTrue(rt.shadow.outerGlow)
        assertTrue(rt.shadow.isGradient)
        assertEquals(0xFFFF3366.toInt(), rt.shadow.gradient.stops[0].color)
        assertTrue(rt.innerShadow.outerGlow)
        assertEquals(77, rt.emboss.intensity)
        assertEquals(22, rt.emboss.ambient)
        assertEquals(88, rt.emboss.hardness)
        assertFalse(rt.emboss.simulateLighting)
        assertEquals(60, rt.threeD.lightAngle)
        assertEquals(72, rt.threeD.lightIntensity)
        assertTrue(rt.threeDShadow.enabled)
        assertTrue(rt.threeDShadow.isGradient)
        assertEquals(65, rt.threeDShadow.expand)
        assertEquals(-28f, rt.threeDShadow.floorRotation, 0.01f)
        assertEquals(100, BlurConfig().intensity)
        assertEquals(FillType.GRADIENT, rt.background.fillType)
        assertEquals(GradientDirection.LINEAR_DIAG, rt.background.gradient.type)
        assertEquals(0xFFFF3366.toInt(), rt.background.gradient.stops[0].color)
        assertEquals(14f, rt.background.padTop, 0.01f)
        assertEquals(28f, rt.background.padBottom, 0.01f)

        val rs = restored.layers[1] as ShapeLayer
        assertTrue(rs.shadow.outerGlow)
        assertTrue(rs.shadow.isGradient)
        assertTrue(rs.innerShadow.outerGlow)
        assertEquals(64, rs.emboss.intensity)
        assertEquals(33, rs.emboss.ambient)
        assertEquals(72, rs.emboss.hardness)
        assertFalse(rs.threeD.colorAuto)
        assertFalse(rs.threeD.simulateLighting)
        assertEquals(55, rs.threeD.lightIntensity)
        assertEquals(0xFFFFAA00.toInt(), rs.threeD.color)
        assertTrue(rs.threeDShadow.enabled)

        val rb = restored.layers[2] as BezierLayer
        assertEquals(9f, rb.shadow.offsetX, 0.01f)
        assertEquals(-7f, rb.shadow.offsetY, 0.01f)
        assertTrue(rb.shadow.outerGlow)
        assertTrue(rb.shadow.isGradient)

        val ra = restored.layers[3] as ArrowLayer
        assertEquals(-5f, ra.shadow.offsetX, 0.01f)
        assertEquals(11f, ra.shadow.offsetY, 0.01f)
        assertTrue(ra.shadow.outerGlow)
        assertTrue(ra.shadow.isGradient)

        val ri = restored.layers[4] as ImageLayer
        assertTrue(ri.shadow.outerGlow)
        assertTrue(ri.shadow.isGradient)
        assertTrue(ri.innerShadow.outerGlow)
        assertTrue(ri.blur.enabled)
        assertEquals(BlurMode.RADIAL, ri.blur.mode)
        assertEquals(28, ri.blur.radius)
        assertEquals(0.35f, ri.blur.centerX, 0.01f)
        assertTrue(ri.emboss.enabled)
        assertEquals(95, ri.emboss.lightAngle)
        assertTrue(ri.threeD.enabled)
        assertEquals(14, ri.threeD.depth)
        assertEquals(140, ri.threeD.lightAngle)
        assertTrue(ri.threeDShadow.enabled)
        assertEquals(38f, ri.threeDShadow.offsetY, 0.01f)

        val rd = restored.layers[5] as DrawingLayer
        assertTrue(rd.shadow.enabled)
        assertEquals(0xFFCC2244.toInt(), rd.shadow.color)
        assertEquals(16f, rd.shadow.blur, 0.01f)
        assertEquals(7f, rd.shadow.offsetX, 0.01f)
        assertEquals(8f, rd.shadow.offsetY, 0.01f)
        assertTrue(rd.shadow.outerGlow)
        assertEquals(88, rd.shadow.opacity)
    }

    @Test
    fun savedTextStyle_fromTextLayerAndApplyTo_preservesThreeDShadowAndEffects() {
        val grad = GradientFill(
            type = GradientDirection.LINEAR_H,
            angle = 0f,
            stops = listOf(GradientStop(0f, 0xFF00AAFF.toInt()), GradientStop(1f, 0xFF1E3A8A.toInt()))
        )
        val source = TextLayer(
            id = "src_txt",
            name = "Styled",
            x = 200f,
            y = 300f,
            text = "PRO 3D",
            fontName = "Sans Bold",
            bold = true,
            shadow = ShadowConfig(enabled = true, blur = 12f, isGradient = true, gradient = grad, opacity = 85),
            emboss = EmbossConfig(enabled = true, lightAngle = 135, intensity = 82, ambient = 28, hardness = 76, bevel = 26, simulateLighting = true),
            threeD = ThreeDConfig(enabled = true, depth = 18, darken = 55, angle = 120, colorAuto = false, color = 0xFF0F172A.toInt(), simulateLighting = true, lightAngle = 50, lightIntensity = 78),
            threeDShadow = ThreeDShadowConfig(enabled = true, opacity = 70, blur = 20f, offsetY = 34f, expand = 60, isGradient = true, gradient = grad)
        )

        val saved = SavedTextStyle.fromTextLayer(source, id = "custom_1")
        assertTrue(saved.threeDShadow.enabled)
        assertTrue(saved.threeDShadow.isGradient)
        assertEquals(34f, saved.threeDShadow.offsetY, 0.01f)
        assertEquals(60, saved.threeDShadow.expand)

        val target = TextLayer(id = "dst_txt", name = "Target", x = 500f, y = 600f, text = "Hello")
        val applied = saved.applyTo(target)
        assertEquals("Hello", applied.text)
        assertEquals("Sans Bold", applied.fontName)
        assertTrue(applied.shadow.isGradient)
        assertTrue(applied.emboss.enabled)
        assertEquals(135, applied.emboss.lightAngle)
        assertTrue(applied.threeD.enabled)
        assertEquals(18, applied.threeD.depth)
        assertTrue(applied.threeDShadow.enabled)
        assertTrue(applied.threeDShadow.isGradient)
        assertEquals(70, applied.threeDShadow.opacity)
        assertEquals(0xFF00AAFF.toInt(), applied.threeDShadow.gradient.stops[0].color)
        assertEquals(source.colorEnabled, applied.colorEnabled)
    }

    @Test
    fun savedTextStyle_colorEnabled_roundTripsAndAppliesToTarget() {
        val disabledSource = TextLayer(
            id = "src_col_off",
            name = "Plain",
            x = 100f,
            y = 100f,
            text = "Plain",
            colorEnabled = false,
            color = 0xFF123456.toInt()
        )
        val enabledSource = disabledSource.copy(id = "src_col_on", colorEnabled = true)

        val savedOff = SavedTextStyle.fromTextLayer(disabledSource, id = "sty_off")
        val savedOn = SavedTextStyle.fromTextLayer(enabledSource, id = "sty_on")
        assertFalse(savedOff.colorEnabled)
        assertTrue(savedOn.colorEnabled)

        val exported = JsonPresetCodec.exportStylesJson(listOf(savedOff, savedOn))
        val reimported = JsonPresetCodec.importStylesJson(exported)
        assertEquals(2, reimported.size)
        assertFalse(reimported[0].colorEnabled)
        assertTrue(reimported[1].colorEnabled)

        val targetWithColorOff = TextLayer(id = "dst1", name = "Dst", x = 0f, y = 0f, text = "Hi", colorEnabled = false)
        assertTrue(reimported[1].applyTo(targetWithColorOff).colorEnabled)
        val targetWithColorOn = TextLayer(id = "dst2", name = "Dst2", x = 0f, y = 0f, text = "Hi", colorEnabled = true)
        assertFalse(reimported[0].applyTo(targetWithColorOn).colorEnabled)
    }

    @Test
    fun shadowSpreadAndInnerShadowGradient_roundTripAndLegacyDefaults() {
        val grad = GradientFill(
            type = GradientDirection.LINEAR_H,
            angle = 0f,
            stops = listOf(GradientStop(0f, 0xFFFF0080.toInt()), GradientStop(1f, 0xFF7928CA.toInt()))
        )
        val text = TextLayer(
            id = "sh_grad_test",
            name = "Glow",
            x = 320f,
            y = 320f,
            text = "Spread",
            shadow = ShadowConfig(enabled = true, blur = 22f, spread = 42, isGradient = true, gradient = grad),
            innerShadow = ShadowConfig(enabled = true, blur = 14f, spread = 35, isGradient = true, gradient = grad)
        )
        val json = ProjectState(
            id = "p_spread",
            name = "SpreadTest",
            width = 1080,
            height = 1080,
            layers = listOf(text)
        ).toJson()

        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers.first() as TextLayer
        assertEquals(42, restored.shadow.spread)
        assertTrue(restored.shadow.isGradient)
        assertEquals(35, restored.innerShadow.spread)
        assertTrue(restored.innerShadow.isGradient)
        assertEquals(0xFFFF0080.toInt(), restored.innerShadow.gradient.stops[0].color)

        // Legacy JSON missing new spread / inner-shadow gradient fields loads with safe defaults
        val layersArr = json.getJSONArray("layers")
        val layerObj = layersArr.getJSONObject(0)
        layerObj.remove("shSpread")
        layerObj.remove("ishSpread")
        layerObj.remove("ishIsGrad")
        layerObj.remove("ishGrad")
        val legacyRestored = ProjectState.fromJson(json).layers.first() as TextLayer
        assertEquals(0, legacyRestored.shadow.spread)
        assertEquals(0, legacyRestored.innerShadow.spread)
        assertFalse(legacyRestored.innerShadow.isGradient)
    }

    @Test
    fun reflectionExtendedFields_threeDShadowPreset_andAdvanceSize_roundTripWithLegacyFallbacks() {
        val textRefl = ReflectionConfig(
            enabled = true,
            offset = 0f,
            opacity = 68,
            stretch = 135,
            gradient = 82,
            gradientReverse = true
        )
        val imgRefl = ReflectionConfig(
            enabled = true,
            offset = 6f,
            opacity = 52,
            stretch = 90,
            gradient = 60,
            gradientReverse = false
        )
        val adv = AdvanceSizeSettings(
            width = 2400,
            height = 3000,
            dpi = 300f,
            resample = true,
            methodCode = "preserve",
            reduceNoisePct = 28,
            fitKey = "custom"
        )
        val text = TextLayer(
            id = "t_ref",
            name = "RefText",
            x = 400f,
            y = 400f,
            text = "REFLECT",
            threeDShadow = ThreeDShadowConfig(enabled = true, preset = ThreeDShadowPreset.EXTRUDED_PROJECTION),
            reflection = textRefl
        )
        val img = ImageLayer(
            id = "i_ref",
            name = "RefImg",
            x = 500f,
            y = 500f,
            width = 300f,
            height = 300f,
            uriString = "file:///tmp/cutout.png",
            threeDShadow = ThreeDShadowConfig(enabled = true, preset = ThreeDShadowPreset.ATTACHED),
            reflection = imgRefl
        )
        val proj = ProjectState(
            id = "p_adv",
            name = "AdvProj",
            width = 1080,
            height = 1080,
            layers = listOf(text, img),
            advanceSize = adv
        )

        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString()))

        val rt = restored.layers[0] as TextLayer
        assertTrue(rt.reflection.enabled)
        assertEquals(0f, rt.reflection.offset, 0.01f)
        assertEquals(68, rt.reflection.opacity)
        assertEquals(135, rt.reflection.stretch)
        assertEquals(82, rt.reflection.gradient)
        assertTrue(rt.reflection.gradientReverse)
        assertEquals(ThreeDShadowPreset.EXTRUDED_PROJECTION, rt.threeDShadow.preset)

        val ri = restored.layers[1] as ImageLayer
        assertTrue(ri.reflection.enabled)
        assertEquals(6f, ri.reflection.offset, 0.01f)
        assertEquals(52, ri.reflection.opacity)
        assertEquals(90, ri.reflection.stretch)
        assertEquals(60, ri.reflection.gradient)
        assertFalse(ri.reflection.gradientReverse)
        assertEquals(ThreeDShadowPreset.ATTACHED, ri.threeDShadow.preset)

        val radv = restored.advanceSize!!
        assertEquals(2400, radv.width)
        assertEquals(3000, radv.height)
        assertEquals(300f, radv.dpi, 0.01f)
        assertEquals("preserve", radv.methodCode)
        assertEquals(28, radv.reduceNoisePct)

        // Legacy fallback when new reflection/preset/advSize keys are missing
        val tObj = json.getJSONArray("layers").getJSONObject(0)
        tObj.remove("rfStr")
        tObj.remove("rfGrad")
        tObj.remove("rfRev")
        tObj.getJSONObject("tdSh").remove("preset")
        json.remove("advSize")
        val legacyProj = ProjectState.fromJson(json)
        val legacyText = legacyProj.layers[0] as TextLayer
        assertEquals(100, legacyText.reflection.stretch)
        assertEquals(75, legacyText.reflection.gradient)
        assertFalse(legacyText.reflection.gradientReverse)
        assertEquals(ThreeDShadowPreset.ATTACHED, legacyText.threeDShadow.preset)
        assertEquals(null, legacyProj.advanceSize)
    }

    @Test
    fun lineShapeAndTextBackgroundSize_roundTripWithLegacyDefaults() {
        val lineShape = ShapeLayer(
            id = "line_vec_1",
            name = "Line",
            x = 540f,
            y = 540f,
            width = 560f,
            height = 48f,
            shapeLabel = BoundedShapeLabel.LINE,
            cornerRadius = 100
        )
        val sizedBgText = TextLayer(
            id = "bg_sized_txt",
            name = "Boxed",
            x = 540f,
            y = 320f,
            text = "Sized",
            background = TextBackgroundConfig(
                enabled = true,
                padLeft = 16f,
                padRight = 16f,
                padTop = 10f,
                padBottom = 10f,
                radius = 12f,
                size = 165
            )
        )
        val proj = ProjectState(
            id = "p_vec_bg",
            name = "VecBg",
            width = 1080,
            height = 1080,
            layers = listOf(lineShape, sizedBgText)
        )

        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString()))
        val rShape = restored.layers[0] as ShapeLayer
        assertEquals(BoundedShapeLabel.LINE, rShape.shapeLabel)
        assertEquals(100, rShape.cornerRadius)

        val rText = restored.layers[1] as TextLayer
        assertEquals(165, rText.background.size)

        val tObj = json.getJSONArray("layers").getJSONObject(1)
        tObj.remove("bgSize")
        val legacy = ProjectState.fromJson(json).layers[1] as TextLayer
        assertEquals(100, legacy.background.size)
    }

    @Test
    fun shapeFillOpacityAndEnhancedStroke_roundTripAndLegacyDefaults() {
        val strokeGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 135f,
            stops = listOf(
                GradientStop(0f, 0xFF00E5FF.toInt()),
                GradientStop(1f, 0xFF6366F1.toInt())
            )
        )
        val styledShape = ShapeLayer(
            id = "shp_styled_1",
            name = "Round Square",
            x = 540f,
            y = 540f,
            width = 380f,
            height = 380f,
            shapeLabel = BoundedShapeLabel.RECT,
            cornerRadius = 28,
            fillOpacity = 42,
            stroke = StrokeConfig(
                enabled = true,
                color = 0xFFEF4444.toInt(),
                width = 18f,
                opacity = 85,
                fillType = FillType.GRADIENT,
                gradient = strokeGrad,
                blurRadius = 9f,
                joinStyle = 2
            )
        )
        val proj = ProjectState(
            id = "p_shape_stroke",
            name = "ShapeStroke",
            width = 1080,
            height = 1080,
            layers = listOf(styledShape)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers[0] as ShapeLayer
        assertEquals(42, restored.fillOpacity)
        assertTrue(restored.stroke.enabled)
        assertEquals(18f, restored.stroke.width, 0.01f)
        assertEquals(85, restored.stroke.opacity)
        assertEquals(FillType.GRADIENT, restored.stroke.fillType)
        assertEquals(0xFF00E5FF.toInt(), restored.stroke.gradient.stops[0].color)
        assertEquals(9f, restored.stroke.blurRadius, 0.01f)
        assertEquals(2, restored.stroke.joinStyle)

        val sObj = json.getJSONArray("layers").getJSONObject(0)
        sObj.remove("fillOp")
        sObj.remove("stFill")
        sObj.remove("stGrad")
        sObj.remove("stBlur")
        sObj.remove("stJoin")
        val legacy = ProjectState.fromJson(json).layers[0] as ShapeLayer
        assertEquals(100, legacy.fillOpacity)
        assertEquals(FillType.COLOR, legacy.stroke.fillType)
        assertEquals(0f, legacy.stroke.blurRadius, 0.01f)
        assertEquals(0, legacy.stroke.joinStyle)
    }

    @Test
    fun threeDViewMode_andThreeDShadowOffsetX_roundTripAndLegacyFloatingFallback() {
        val t = TextLayer(
            id = "td_mode_txt",
            name = "3D Oblique",
            x = 400f,
            y = 400f,
            text = "DEPTH",
            threeD = ThreeDConfig(enabled = true, depth = 18, viewMode = ThreeDViewMode.OBLIQUE),
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                preset = ThreeDShadowPreset.EXTRUDED_PROJECTION,
                offsetX = 24f,
                offsetY = 36f
            )
        )
        val proj = ProjectState(
            id = "p_td_view",
            name = "TDView",
            width = 1080,
            height = 1080,
            layers = listOf(t)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers[0] as TextLayer
        assertEquals(ThreeDViewMode.OBLIQUE, restored.threeD.viewMode)
        assertEquals(24f, restored.threeDShadow.offsetX, 0.01f)
        assertEquals(36f, restored.threeDShadow.offsetY, 0.01f)

        // Legacy FLOATING preset safely maps to ATTACHED, missing tdView defaults to PERSPECTIVE, missing dx defaults to 0f
        val tObj = json.getJSONArray("layers").getJSONObject(0)
        tObj.remove("tdView")
        tObj.getJSONObject("tdSh").put("preset", "FLOATING")
        tObj.getJSONObject("tdSh").remove("dx")
        val legacy = ProjectState.fromJson(json).layers[0] as TextLayer
        assertEquals(ThreeDViewMode.PERSPECTIVE, legacy.threeD.viewMode)
        assertEquals(ThreeDShadowPreset.ATTACHED, legacy.threeDShadow.preset)
        assertEquals(0f, legacy.threeDShadow.offsetX, 0.01f)
    }

    @Test
    fun threeDDepthGradient_andThreeDShadowHardness_roundTripWithDefaults() {
        val depthGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 120f,
            stops = listOf(
                GradientStop(0f, 0xFF06B6D4.toInt()),
                GradientStop(1f, 0xFF3B82F6.toInt())
            )
        )
        val tdTxt = TextLayer(
            id = "td_grad_txt",
            name = "3D Grad",
            x = 400f,
            y = 400f,
            text = "GRADIENT 3D",
            threeD = ThreeDConfig(
                enabled = true,
                depth = 20,
                colorAuto = false,
                fillType = FillType.GRADIENT,
                gradient = depthGrad
            ),
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                hardness = 90,
                blur = 0f,
                offsetX = 12f,
                offsetY = 18f
            )
        )
        val proj = ProjectState(
            id = "p_td_grad",
            name = "TDGrad",
            width = 1080,
            height = 1080,
            layers = listOf(tdTxt)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers[0] as TextLayer
        assertFalse(restored.threeD.colorAuto)
        assertEquals(FillType.GRADIENT, restored.threeD.fillType)
        assertEquals(0xFF06B6D4.toInt(), restored.threeD.gradient.stops[0].color)
        assertEquals(120f, restored.threeD.gradient.angle, 0.01f)
        assertEquals(ThreeDShadowPreset.ATTACHED, restored.threeDShadow.preset)
        assertEquals(90, restored.threeDShadow.hardness)
        assertEquals(0f, restored.threeDShadow.blur, 0.01f)

        val tObj = json.getJSONArray("layers").getJSONObject(0)
        tObj.remove("tdFillType")
        tObj.remove("tdGrad")
        tObj.getJSONObject("tdSh").remove("hard")
        val legacy = ProjectState.fromJson(json).layers[0] as TextLayer
        assertEquals(FillType.COLOR, legacy.threeD.fillType)
        assertEquals(65, legacy.threeDShadow.hardness)
    }

    @Test
    fun blurDefaultAndThreeDShadowStretchAndAutoColor_roundTripAndLegacyFallbacks() {
        assertEquals(BlurMode.NORMAL, BlurConfig().mode)
        assertTrue(ThreeDShadowConfig().colorAuto)
        assertEquals(100, ThreeDShadowConfig().stretch)
        assertEquals(236f, ThreeDShadowConfig().shadowAngle, 0.01f)

        val autoLayer = TextLayer(
            id = "auto_sh_txt",
            name = "AutoSh",
            x = 200f,
            y = 200f,
            text = "AUTO",
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                stretch = 210,
                colorAuto = true,
                shadowAngle = 310f
            )
        )
        val clampedLayer = TextLayer(
            id = "clamp_sh_txt",
            name = "ClampSh",
            x = 200f,
            y = 200f,
            text = "MANUAL",
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                color = 0xFFFF2244.toInt(),
                stretch = 999,
                colorAuto = false,
                shadowAngle = 45f
            )
        )
        val proj = ProjectState(
            id = "p_blur_stretch",
            name = "BlurStretch",
            width = 1080,
            height = 1080,
            background = BackgroundState(blur = BlurConfig(enabled = true)),
            layers = listOf(autoLayer, clampedLayer)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString()))
        assertEquals(BlurMode.NORMAL, restored.background.blur.mode)

        val rAuto = restored.layers[0] as TextLayer
        assertTrue(rAuto.threeDShadow.colorAuto)
        assertEquals(210, rAuto.threeDShadow.stretch)
        assertEquals(310f, rAuto.threeDShadow.shadowAngle, 0.01f)

        val rManual = restored.layers[1] as TextLayer
        assertFalse(rManual.threeDShadow.colorAuto)
        assertEquals(350, rManual.threeDShadow.stretch)
        assertEquals(45f, rManual.threeDShadow.shadowAngle, 0.01f)

        // Missing bgBlur.mode falls back to BlurMode.NORMAL
        json.getJSONObject("bgBlur").remove("mode")
        // Legacy tdSh missing cAuto + str + shAng: explicit color falls back to colorAuto=false; empty {} falls back to colorAuto=true & 236f
        val layersArr = json.getJSONArray("layers")
        val manualTdSh = layersArr.getJSONObject(1).getJSONObject("tdSh")
        manualTdSh.remove("cAuto")
        manualTdSh.remove("str")
        manualTdSh.remove("shAng")

        val emptyLayerObj = layersArr.getJSONObject(0)
        emptyLayerObj.put("tdSh", JSONObject())

        val legacyRestored = ProjectState.fromJson(json)
        assertEquals(BlurMode.NORMAL, legacyRestored.background.blur.mode)
        val lEmpty = legacyRestored.layers[0] as TextLayer
        assertTrue(lEmpty.threeDShadow.colorAuto)
        assertEquals(100, lEmpty.threeDShadow.stretch)
        assertEquals(236f, lEmpty.threeDShadow.shadowAngle, 0.01f)
        val lExplicit = legacyRestored.layers[1] as TextLayer
        assertFalse(lExplicit.threeDShadow.colorAuto)
        assertEquals(100, lExplicit.threeDShadow.stretch)
        assertEquals(236f, lExplicit.threeDShadow.shadowAngle, 0.01f)
    }

    @Test
    fun imageLayerRemoveColorExtended_roundTripAndLegacyDefaults() {
        val img = ImageLayer(
            id = "img_rc_ext",
            name = "Cutout Photo",
            x = 500f,
            y = 500f,
            width = 400f,
            height = 400f,
            uriString = "file:///tmp/photo.png",
            removeColorEnabled = true,
            removeColorTarget = 0xFF00FF00.toInt(),
            removeColorTolerance = 28,
            removeColorSmoothEdges = 64,
            removeColorAdditional = listOf(0xFF102030.toInt(), 0xFFAABBCC.toInt()),
            details = 42,
            grain = 27
        )
        val proj = ProjectState(
            id = "p_rc_ext",
            name = "EraseColorExt",
            width = 1080,
            height = 1080,
            layers = listOf(img)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers.first() as ImageLayer
        assertTrue(restored.removeColorEnabled)
        assertEquals(0xFF00FF00.toInt(), restored.removeColorTarget)
        assertEquals(28, restored.removeColorTolerance)
        assertEquals(64, restored.removeColorSmoothEdges)
        assertEquals(listOf(0xFF102030.toInt(), 0xFFAABBCC.toInt()), restored.removeColorAdditional)
        assertEquals(42, restored.details)
        assertEquals(27, restored.grain)

        val imgObj = json.getJSONArray("layers").getJSONObject(0)
        imgObj.remove("rcSmooth")
        imgObj.remove("rcExtraCols")
        imgObj.remove("det")
        imgObj.remove("grn")
        val legacy = ProjectState.fromJson(json).layers.first() as ImageLayer
        assertEquals(0, legacy.removeColorSmoothEdges)
        assertTrue(legacy.removeColorAdditional.isEmpty())
        assertEquals(0, legacy.details)
        assertEquals(0, legacy.grain)
    }

    @Test
    fun newLightingColorGradingAndBlendModes_roundTripAcrossAllLayerTypesAndEffects() {
        val fxGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 60f,
            stops = listOf(GradientStop(0f, 0xFF38BDF8.toInt()), GradientStop(1f, 0xFFF472B6.toInt()))
        )
        val shining = ShiningConfig(
            enabled = true,
            style = ShiningStyle.STARBURST,
            colorAuto = false,
            fillType = FillType.GRADIENT,
            color = 0xFFFEF08A.toInt(),
            gradient = fxGrad,
            angle = 125,
            intensity = 90,
            width = 48,
            softness = 36,
            position = 62,
            specularBoost = 82,
            opacity = 88
        )
        val glow = GlowConfig(
            enabled = true,
            mode = GlowMode.BOTH,
            colorAuto = false,
            fillType = FillType.GRADIENT,
            color = 0xFF22D3EE.toInt(),
            gradient = fxGrad,
            radius = 34f,
            spread = 28,
            intensity = 84,
            opacity = 92
        )
        val relight = RelightConfig(
            enabled = true,
            keyColor = 0xFFFFB74D.toInt(),
            keyAngle = 310,
            keyIntensity = 86,
            fillColor = 0xFF38BDF8.toInt(),
            fillAngle = 140,
            fillIntensity = 64,
            ambientColor = 0xFF1E1B4B.toInt(),
            ambientStrength = 38,
            falloff = 44,
            colorMatch = 52,
            opacity = 91
        )
        val rimLight = RimLightConfig(
            enabled = true,
            colorAuto = false,
            fillType = FillType.GRADIENT,
            color = 0xFF00E5FF.toInt(),
            gradient = fxGrad,
            angle = 215,
            width = 32,
            softness = 26,
            coverage = 68,
            intensity = 94,
            outerHalo = 40,
            opacity = 89
        )
        val colorGrading = ColorGradingConfig(
            enabled = true,
            shadowHue = 205,
            shadowSat = 42,
            shadowLum = -18,
            midtoneHue = 32,
            midtoneSat = 26,
            midtoneLum = 12,
            highlightHue = 48,
            highlightSat = 48,
            highlightLum = 22,
            balance = 16,
            blending = 64,
            temperature = 28,
            tint = -14,
            vibrance = 34,
            fade = 18
        )
        assertTrue(colorGrading.hasEffectiveAdjustments())
        assertFalse(ColorGradingConfig(enabled = true).hasEffectiveAdjustments())

        val textLayer = TextLayer(
            id = "t_fx",
            name = "Lit Text",
            x = 200f,
            y = 200f,
            text = "GLOW",
            blendMode = LayerBlendMode.SCREEN,
            shining = shining,
            glow = glow,
            relight = relight,
            rimLight = rimLight,
            colorGrading = colorGrading
        )
        val shapeLayer = ShapeLayer(
            id = "s_fx",
            name = "Lit Shape",
            x = 400f,
            y = 400f,
            blendMode = LayerBlendMode.OVERLAY,
            shining = shining,
            glow = glow,
            relight = relight,
            rimLight = rimLight,
            colorGrading = colorGrading
        )
        val imgLayer = ImageLayer(
            id = "i_fx",
            name = "Lit Img",
            x = 600f,
            y = 600f,
            width = 400f,
            height = 400f,
            uriString = "file:///tmp/lit.png",
            blendMode = LayerBlendMode.SOFT_LIGHT,
            shining = shining,
            glow = glow,
            relight = relight,
            rimLight = rimLight,
            colorGrading = colorGrading
        )
        val drawLayer = DrawingLayer(
            id = "d_fx",
            name = "Blend Draw",
            x = 500f,
            y = 500f,
            width = 500f,
            height = 500f,
            sourceWidth = 500f,
            sourceHeight = 500f,
            strokes = emptyList(),
            blendMode = LayerBlendMode.MULTIPLY
        )
        val bezLayer = BezierLayer(id = "b_fx", name = "Blend Bez", x = 100f, y = 100f, blendMode = LayerBlendMode.COLOR_DODGE)
        val arrLayer = ArrowLayer(id = "a_fx", name = "Blend Arr", x = 120f, y = 120f, blendMode = LayerBlendMode.DIFFERENCE)

        val proj = ProjectState(
            id = "p_all_fx",
            name = "AllFx",
            width = 1080,
            height = 1080,
            effects = EffectsState(colorGrading = colorGrading),
            layers = listOf(textLayer, shapeLayer, imgLayer, drawLayer, bezLayer, arrLayer)
        )

        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString()))

        assertTrue(restored.effects.colorGrading.enabled)
        assertEquals(205, restored.effects.colorGrading.shadowHue)
        assertEquals(18, restored.effects.colorGrading.fade)
        assertEquals(28, restored.effects.colorGrading.temperature)

        val rt = restored.layers[0] as TextLayer
        assertEquals(LayerBlendMode.SCREEN, rt.blendMode)
        assertEquals(ShiningStyle.STARBURST, rt.shining.style)
        assertEquals(FillType.GRADIENT, rt.shining.fillType)
        assertEquals(82, rt.shining.specularBoost)
        assertEquals(GlowMode.BOTH, rt.glow.mode)
        assertEquals(34f, rt.glow.radius, 0.01f)
        assertEquals(310, rt.relight.keyAngle)
        assertEquals(52, rt.relight.colorMatch)
        assertEquals(215, rt.rimLight.angle)
        assertEquals(40, rt.rimLight.outerHalo)
        assertEquals(34, rt.colorGrading.vibrance)

        val rs = restored.layers[1] as ShapeLayer
        assertEquals(LayerBlendMode.OVERLAY, rs.blendMode)
        assertEquals(ShiningStyle.STARBURST, rs.shining.style)
        assertEquals(GlowMode.BOTH, rs.glow.mode)
        assertEquals(64, rs.relight.fillIntensity)
        assertEquals(68, rs.rimLight.coverage)
        assertEquals(16, rs.colorGrading.balance)

        val ri = restored.layers[2] as ImageLayer
        assertEquals(LayerBlendMode.SOFT_LIGHT, ri.blendMode)
        assertTrue(ri.shining.enabled)
        assertTrue(ri.glow.enabled)
        assertTrue(ri.relight.enabled)
        assertTrue(ri.rimLight.enabled)
        assertTrue(ri.colorGrading.enabled)

        assertEquals(LayerBlendMode.MULTIPLY, (restored.layers[3] as DrawingLayer).blendMode)
        assertEquals(LayerBlendMode.COLOR_DODGE, (restored.layers[4] as BezierLayer).blendMode)
        assertEquals(LayerBlendMode.DIFFERENCE, (restored.layers[5] as ArrowLayer).blendMode)

        // SavedTextStyle + JsonPresetCodec round-trip
        val savedStyle = SavedTextStyle.fromTextLayer(rt, id = "lit_style_1")
        val codecJson = JsonPresetCodec.exportStylesJson(listOf(savedStyle))
        val importedStyle = JsonPresetCodec.importStylesJson(codecJson).single()
        val appliedText = importedStyle.applyTo(TextLayer(id = "dst_lit", name = "Dst", x = 0f, y = 0f, text = "Target"))
        assertEquals(LayerBlendMode.SCREEN, appliedText.blendMode)
        assertEquals(ShiningStyle.STARBURST, appliedText.shining.style)
        assertEquals(GlowMode.BOTH, appliedText.glow.mode)
        assertEquals(310, appliedText.relight.keyAngle)
        assertEquals(215, appliedText.rimLight.angle)
        assertEquals(205, appliedText.colorGrading.shadowHue)

        // Missing new JSON keys on legacy files safely default cleanly
        val firstObj = json.getJSONArray("layers").getJSONObject(0)
        firstObj.remove("blend")
        firstObj.remove("shin")
        firstObj.remove("glow")
        firstObj.remove("rlgt")
        firstObj.remove("rimL")
        firstObj.remove("cg")
        json.getJSONObject("effects").remove("cg")
        val legacyProj = ProjectState.fromJson(json)
        assertFalse(legacyProj.effects.colorGrading.enabled)
        val legacyText = legacyProj.layers[0] as TextLayer
        assertEquals(LayerBlendMode.NORMAL, legacyText.blendMode)
        assertFalse(legacyText.shining.enabled)
        assertFalse(legacyText.glow.enabled)
        assertFalse(legacyText.relight.enabled)
        assertFalse(legacyText.rimLight.enabled)
        assertFalse(legacyText.colorGrading.enabled)
        assertFalse(legacyText.gradientCrop.enabled)
        assertFalse(legacyText.realisticShadow.enabled)
    }

    @Test
    fun gradientCropAndRealisticShadow_roundTripPreservesAllFields() {
        val gradCropCfg = GradientCropConfig(
            enabled = true,
            mode = GradCropMode.MIRRORED,
            angleDeg = 135f,
            inverted = true,
            startPos = 18,
            endPos = 82,
            feather = 36,
            curve = GradCropCurve.CUSTOM,
            bezierX1 = 0.20f,
            bezierY1 = 0.85f,
            bezierX2 = 0.72f,
            bezierY2 = 0.14f,
            startOpacity = 95,
            endOpacity = 8,
            hardness = 35,
            dither = true,
            radialCenterX = 0.42f,
            radialCenterY = 0.58f,
            radialInnerRadius = 22,
            radialOuterRadius = 76,
            radialEllipseRatio = 145,
            radialRotationDeg = -25f,
            edgeTop = 30,
            edgeBottom = 45,
            edgeLeft = 15,
            edgeRight = 60,
            strength = 88
        )
        val realShadowCfg = RealisticShadowConfig(
            enabled = true,
            mode = RealisticShadowMode.MANUAL,
            preset = RealisticShadowPreset.LONG_CAST,
            intensity = 84,
            softness = 48,
            angleDeg = 128,
            spread = 38,
            elevation = 24,
            contactStrength = 76,
            ambientStrength = 52,
            perspective = 64,
            groundOffset = 14,
            autoTint = false,
            color = 0xFF1A2238.toInt(),
            blendMode = RealisticShadowBlendMode.DARKEN,
            variationSeed = 777,
            analysisEpoch = 3
        )

        val t = TextLayer(id = "gc_t", name = "GC Text", x = 100f, y = 100f, text = "Fade", gradientCrop = gradCropCfg, realisticShadow = realShadowCfg)
        val s = ShapeLayer(id = "gc_s", name = "GC Shape", x = 200f, y = 200f, gradientCrop = gradCropCfg, realisticShadow = realShadowCfg)
        val i = ImageLayer(id = "gc_i", name = "GC Img", x = 300f, y = 300f, width = 400f, height = 300f, uriString = "file:///tmp/a.png", gradientCrop = gradCropCfg, realisticShadow = realShadowCfg)

        val proj = ProjectState(id = "gc_rs", name = "GC+RS", width = 1080, height = 1080, layers = listOf(t, s, i))
        val restored = ProjectState.fromJson(JSONObject(proj.toJson().toString()))

        for (layer in restored.layers) {
            val gc = when (layer) {
                is TextLayer -> layer.gradientCrop
                is ShapeLayer -> layer.gradientCrop
                is ImageLayer -> layer.gradientCrop
                else -> error("Unexpected layer")
            }
            val rs = when (layer) {
                is TextLayer -> layer.realisticShadow
                is ShapeLayer -> layer.realisticShadow
                is ImageLayer -> layer.realisticShadow
                else -> error("Unexpected layer")
            }
            assertTrue(gc.enabled)
            assertEquals(GradCropMode.MIRRORED, gc.mode)
            assertEquals(135f, gc.angleDeg, 0.01f)
            assertTrue(gc.inverted)
            assertEquals(18, gc.startPos)
            assertEquals(82, gc.endPos)
            assertEquals(36, gc.feather)
            assertEquals(GradCropCurve.CUSTOM, gc.curve)
            assertEquals(0.20f, gc.bezierX1, 0.01f)
            assertEquals(0.85f, gc.bezierY1, 0.01f)
            assertEquals(22, gc.radialInnerRadius)
            assertEquals(145, gc.radialEllipseRatio)
            assertEquals(45, gc.edgeBottom)
            assertEquals(88, gc.strength)

            assertTrue(rs.enabled)
            assertEquals(RealisticShadowMode.MANUAL, rs.mode)
            assertEquals(RealisticShadowPreset.LONG_CAST, rs.preset)
            assertEquals(84, rs.intensity)
            assertEquals(128, rs.angleDeg)
            assertEquals(64, rs.perspective)
            assertEquals(14, rs.groundOffset)
            assertFalse(rs.autoTint)
            assertEquals(0xFF1A2238.toInt(), rs.color)
            assertEquals(RealisticShadowBlendMode.DARKEN, rs.blendMode)
            assertEquals(777, rs.variationSeed)
            assertEquals(3, rs.analysisEpoch)
        }
    }
}
