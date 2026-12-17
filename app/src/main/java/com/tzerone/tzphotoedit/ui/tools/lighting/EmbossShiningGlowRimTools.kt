package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.ShadowPolarMath
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.engine.render.ShadowAndEmbossRenderer
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BlurConfig
import com.tzerone.tzphotoedit.model.BlurMode
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ColorGradingConfig
import com.tzerone.tzphotoedit.model.EmbossConfig
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowConfig
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.model.RelightConfig
import com.tzerone.tzphotoedit.ui.tools.relight.buildRelightToolUi
import com.tzerone.tzphotoedit.ui.tools.shadow3d.buildThreeDShadowToolUi
import com.tzerone.tzphotoedit.model.RimLightConfig
import com.tzerone.tzphotoedit.model.ShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShiningConfig
import com.tzerone.tzphotoedit.model.ShiningStyle
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ThreeDConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ToolPanelHost.buildEmbossToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val em = when (refLayer) {
        is TextLayer -> refLayer.emboss
        is ShapeLayer -> refLayer.emboss
        is ImageLayer -> refLayer.emboss
        else -> return true
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateEmboss { EmbossConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, em.enabled) { en ->
            updateEmboss { it.copy(enabled = en) }
        }
        addLightAngleControl(
            parent = content,
            initialAngle = em.lightAngle,
            initialSim = em.simulateLighting,
            showSimToggle = true,
            onSimToggle = { sim ->
                updateEmboss { it.copy(enabled = true, simulateLighting = sim) }
            },
            onAngleChanged = { ang ->
                updateEmboss { it.copy(enabled = true, lightAngle = ang) }
            }
        )
        addPixelLabSlider(content, "intensity", 0, 100, em.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateEmboss { it.copy(enabled = true, intensity = v) }
        }
        addPixelLabSlider(content, "ambient light", 0, 100, em.ambient.coerceIn(0, 100), { "$it%" }) { v ->
            updateEmboss { it.copy(enabled = true, ambient = v) }
        }
        addPixelLabSlider(content, "specular", 0, 100, em.hardness.coerceIn(0, 100), { "$it%" }) { v ->
            updateEmboss { it.copy(enabled = true, hardness = v) }
        }
        addPixelLabSlider(content, "bevel", 1, 100, em.bevel.coerceIn(1, 100), { "$it" }) { v ->
            updateEmboss { it.copy(enabled = true, bevel = v) }
        }
    }
    return true
}

internal fun ToolPanelHost.buildShiningToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val sh = when (refLayer) {
        is TextLayer -> refLayer.shining
        is ShapeLayer -> refLayer.shining
        is ImageLayer -> refLayer.shining
        else -> return true
    }
    fun currentShining(): ShiningConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.shining
        is ShapeLayer -> cur.shining
        is ImageLayer -> cur.shining
        else -> sh
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateShining { ShiningConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, sh.enabled) { en ->
            updateShining { it.copy(enabled = en) }
        }
        val styleScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(6))
        }
        bindScrollMemory("shining_styles_strip", styleScroll)
        val styleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun rebuildStylePills() {
            styleRow.removeAllViews()
            val activeStyle = currentShining().style
            for (st in ShiningStyle.entries) {
                val isAct = st == activeStyle
                val iconRes = when (st) {
                    ShiningStyle.SWEEP -> R.drawable.ic_shining
                    ShiningStyle.DUAL_BEAM -> R.drawable.ic_relight
                    ShiningStyle.TOP_EDGE_GLEAM -> R.drawable.ic_brightness
                    ShiningStyle.BOTTOM_EDGE_GLEAM -> R.drawable.ic_align_edge_bottom
                    ShiningStyle.EDGE_DUAL_STREAK -> R.drawable.ic_contrast
                    ShiningStyle.ANAMORPHIC_FLARE -> R.drawable.ic_effects
                    ShiningStyle.STARBURST -> R.drawable.ic_glow
                    ShiningStyle.SATIN_SHEEN -> R.drawable.ic_rim_light
                }
                styleRow.addView(
                    createProBoxyCard(
                        iconRes = iconRes,
                        label = st.label,
                        active = isAct,
                        widthDp = 92,
                        heightDp = 70
                    ) {
                        updateShining { it.copy(enabled = true, style = st) }
                        rebuildStylePills()
                    }
                )
            }
        }
        rebuildStylePills()
        styleScroll.addView(styleRow)
        content.addView(styleScroll)

        addAutoColorGradientSection(
            parent = content,
            sectionKey = "layer_shining_color",
            modeHeading = "Shining Color",
            showEnableToggle = false,
            isAutoMode = { currentShining().colorAuto },
            isGradientMode = { currentShining().fillType == FillType.GRADIENT },
            currentColor = { currentShining().color },
            currentGradient = { currentShining().gradient },
            onSelectAuto = {
                updateShining { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curSh = currentShining()
                val nextColor = if (curSh.colorAuto) seededLuminousColorFromLayer(curLayer, curSh.color) else curSh.color
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor) }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curSh = currentShining()
                val nextGrad = if (curSh.colorAuto) seededLuminousGradientFromLayer(curLayer, curSh.gradient) else curSh.gradient
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad) }
            },
            onPickColor = { c ->
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
            }
        )

        addLightAngleControl(
            parent = content,
            initialAngle = sh.angle,
            initialSim = false,
            showSimToggle = false,
            onAngleChanged = { ang ->
                updateShining { it.copy(enabled = true, angle = ang) }
            }
        )
        addPixelLabSlider(content, "intensity", 0, 100, sh.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, intensity = v) }
        }
        addPixelLabSlider(content, "beam width", 8, 100, sh.width.coerceIn(8, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, width = v) }
        }
        addPixelLabSlider(content, "softness", 0, 100, sh.softness.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, softness = v) }
        }
        addPixelLabSlider(content, "position", 0, 100, sh.position.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, position = v) }
        }
        addPixelLabSlider(content, "specular glint", 0, 100, sh.specularBoost.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, specularBoost = v) }
        }
        addPixelLabSlider(content, "opacity", 0, 100, sh.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, opacity = v) }
        }
    }
    return true
}

internal fun ToolPanelHost.buildGlowToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val gl = when (refLayer) {
        is TextLayer -> refLayer.glow
        is ShapeLayer -> refLayer.glow
        is ImageLayer -> refLayer.glow
        else -> return true
    }
    fun currentGlow(): GlowConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.glow
        is ShapeLayer -> cur.glow
        is ImageLayer -> cur.glow
        else -> gl
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateGlow { GlowConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, gl.enabled) { en ->
            updateGlow { it.copy(enabled = en) }
        }
        val modeScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        bindScrollMemory("layer_glow_modes", modeScroll)
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }
        fun rebuildGlowModePills() {
            modeRow.removeAllViews()
            val activeMode = currentGlow().mode
            for (gm in GlowMode.entries) {
                val isAct = gm == activeMode
                val iconRes = when (gm) {
                    GlowMode.OUTER -> R.drawable.ic_glow
                    GlowMode.INNER -> R.drawable.ic_inner_shadow
                    GlowMode.BOTH -> R.drawable.ic_shining
                }
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = iconRes,
                        label = gm.label,
                        active = isAct,
                        widthDp = 88,
                        heightDp = 70
                    ) {
                        updateGlow { it.copy(enabled = true, mode = gm) }
                        rebuildGlowModePills()
                    }
                )
            }
        }
        rebuildGlowModePills()
        modeScroll.addView(modeRow)
        content.addView(modeScroll)

        addAutoColorGradientSection(
            parent = content,
            sectionKey = "layer_glow_color",
            modeHeading = "Glow Color",
            showEnableToggle = false,
            isAutoMode = { currentGlow().colorAuto },
            isGradientMode = { currentGlow().fillType == FillType.GRADIENT },
            currentColor = { currentGlow().color },
            currentGradient = { currentGlow().gradient },
            onSelectAuto = {
                updateGlow { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curGl = currentGlow()
                val nextColor = if (curGl.colorAuto) seededLuminousColorFromLayer(curLayer, curGl.color) else curGl.color
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor) }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curGl = currentGlow()
                val nextGrad = if (curGl.colorAuto) seededLuminousGradientFromLayer(curLayer, curGl.gradient) else curGl.gradient
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad) }
            },
            onPickColor = { c ->
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
            }
        )

        addPixelLabSlider(content, "radius", 1, 120, gl.radius.roundToInt().coerceIn(1, 120), { "${it}px" }) { v ->
            updateGlow { it.copy(enabled = true, radius = v.toFloat()) }
        }
        addPixelLabSlider(content, "spread", 0, 100, gl.spread.coerceIn(0, 100), { "$it%" }) { v ->
            updateGlow { it.copy(enabled = true, spread = v) }
        }
        addPixelLabSlider(content, "intensity", 0, 100, gl.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateGlow { it.copy(enabled = true, intensity = v) }
        }
        addPixelLabSlider(content, "opacity", 0, 100, gl.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateGlow { it.copy(enabled = true, opacity = v) }
        }
    }
    return true
}

internal fun ToolPanelHost.buildRimLightToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val rim = when (refLayer) {
        is TextLayer -> refLayer.rimLight
        is ShapeLayer -> refLayer.rimLight
        is ImageLayer -> refLayer.rimLight
        else -> return true
    }
    fun currentRim(): RimLightConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.rimLight
        is ShapeLayer -> cur.rimLight
        is ImageLayer -> cur.rimLight
        else -> rim
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateRimLight { RimLightConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, rim.enabled) { en ->
            updateRimLight { it.copy(enabled = en) }
        }
        addAutoColorGradientSection(
            parent = content,
            sectionKey = "layer_rim_light_color",
            modeHeading = "Rim Color",
            showEnableToggle = false,
            isAutoMode = { currentRim().colorAuto },
            isGradientMode = { currentRim().fillType == FillType.GRADIENT },
            currentColor = { currentRim().color },
            currentGradient = { currentRim().gradient },
            onSelectAuto = {
                updateRimLight { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curRim = currentRim()
                val nextColor = if (curRim.colorAuto) seededLuminousColorFromLayer(curLayer, curRim.color) else curRim.color
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor) }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curRim = currentRim()
                val nextGrad = if (curRim.colorAuto) seededLuminousGradientFromLayer(curLayer, curRim.gradient) else curRim.gradient
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad) }
            },
            onPickColor = { c ->
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
            }
        )
        addLightAngleControl(
            parent = content,
            initialAngle = rim.angle,
            initialSim = false,
            showSimToggle = false,
            onAngleChanged = { ang ->
                updateRimLight { it.copy(enabled = true, angle = ang) }
            }
        )
        addPixelLabSlider(content, "rim width", 4, 100, rim.width.coerceIn(4, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, width = v) }
        }
        addPixelLabSlider(content, "softness", 0, 100, rim.softness.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, softness = v) }
        }
        addPixelLabSlider(content, "coverage", 15, 100, rim.coverage.coerceIn(15, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, coverage = v) }
        }
        addPixelLabSlider(content, "intensity", 0, 100, rim.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, intensity = v) }
        }
        addPixelLabSlider(content, "outer halo", 0, 100, rim.outerHalo.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, outerHalo = v) }
        }
        addPixelLabSlider(content, "opacity", 0, 100, rim.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, opacity = v) }
        }
    }
    return true
}
