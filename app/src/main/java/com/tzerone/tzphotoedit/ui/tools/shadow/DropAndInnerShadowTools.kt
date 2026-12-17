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

internal fun ToolPanelHost.buildStrokeToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is BezierLayer || it is ArrowLayer || it is ImageLayer
    } ?: sel
    val st = when (refLayer) {
        is TextLayer -> refLayer.stroke
        is ShapeLayer -> refLayer.stroke
        is BezierLayer -> refLayer.stroke
        is ArrowLayer -> refLayer.stroke
        is ImageLayer -> refLayer.stroke
        else -> return true
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateStroke { StrokeConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addUnifiedColorSection(
            parent = left,
            sectionKey = activeToolId ?: "stroke",
            showEnableToggle = true,
            initialEnabled = st.enabled,
            supportsGradient = true,
            initialGradientMode = (st.fillType == FillType.GRADIENT),
            allowImportExport = false,
            currentColor = {
                when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
                    is TextLayer -> cur.stroke.color
                    is ShapeLayer -> cur.stroke.color
                    is BezierLayer -> cur.stroke.color
                    is ArrowLayer -> cur.stroke.color
                    is ImageLayer -> cur.stroke.color
                    else -> st.color
                }
            },
            currentGradient = {
                when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
                    is TextLayer -> cur.stroke.gradient
                    is ShapeLayer -> cur.stroke.gradient
                    is BezierLayer -> cur.stroke.gradient
                    is ArrowLayer -> cur.stroke.gradient
                    is ImageLayer -> cur.stroke.gradient
                    else -> st.gradient
                }
            },
            onToggleEnabled = { en ->
                updateStroke { it.copy(enabled = en) }
            },
            onPickColor = { c ->
                updateStroke { it.copy(enabled = true, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateStroke { it.copy(enabled = true, fillType = FillType.GRADIENT, gradient = g) }
            }
        )
        addPixelLabSlider(content, "stroke width", 1, 150, st.width.toInt().coerceIn(1, 150), { "${it}px" }) { v ->
            updateStroke { it.copy(enabled = true, width = v.toFloat()) }
        }
        addPixelLabSlider(content, "opacity", 0, 100, st.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateStroke { it.copy(enabled = true, opacity = v) }
        }
        addPixelLabSlider(content, "blur radius", 0, 60, st.blurRadius.roundToInt().coerceIn(0, 60), { "$it" }) { v ->
            updateStroke { it.copy(enabled = true, blurRadius = v.toFloat()) }
        }
        val d = ThemeManager.isDark(context)
        fun currentStroke(): StrokeConfig {
            return when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
                is TextLayer -> cur.stroke
                is ShapeLayer -> cur.stroke
                is BezierLayer -> cur.stroke
                is ArrowLayer -> cur.stroke
                is ImageLayer -> cur.stroke
                else -> st
            }
        }
        fun addStrokeChoiceRow(title: String, items: List<String>, activeProvider: () -> Int, onSelect: (Int) -> Unit) {
            content.addView(TextView(context).apply {
                text = title
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(d))
                setPadding(dp(2), dp(8), dp(2), dp(3))
            })
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, dp(1), 0, dp(3))
            }
            val btns = ArrayList<TextView>(items.size)
            fun syncRow() {
                val activeIdx = activeProvider().coerceIn(0, items.lastIndex)
                val activeFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
                val activeStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
                val offFill = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
                val offStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
                for (i in btns.indices) {
                    val act = i == activeIdx
                    val normalBg = GradientDrawable().apply {
                        setColor(if (act) activeFill else offFill)
                        cornerRadius = dp(11).toFloat()
                        setStroke(dp(1), if (act) activeStroke else offStroke)
                    }
                    val pressedBg = GradientDrawable().apply {
                        setColor(if (d) Color.parseColor("#46464E") else Color.parseColor("#CEE4E0"))
                        cornerRadius = dp(11).toFloat()
                        setStroke(dp(1), if (d) Color.parseColor("#9A9AA4") else Color.parseColor("#4E8F85"))
                    }
                    btns[i].background = android.graphics.drawable.StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_pressed), pressedBg)
                        addState(intArrayOf(), normalBg)
                    }
                    btns[i].setTextColor(
                        if (d) Color.WHITE else ThemeManager.textPrimary(false)
                    )
                }
            }
            for (i in items.indices) {
                val btn = TextView(context).apply {
                    text = items[i]
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    isClickable = true
                    isFocusable = true
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                        setMargins(dp(3), 0, dp(3), 0)
                    }
                    setOnClickListener {
                        onSelect(i)
                        syncRow()
                    }
                }
                btns.add(btn)
                row.addView(btn)
            }
            syncRow()
            content.addView(row)
        }
        addStrokeChoiceRow("cap :", listOf("Butt", "Round", "Square"), { currentStroke().resolvedCapStyle() }) { capIdx ->
            updateStroke { it.copy(enabled = true, capStyle = capIdx) }
        }
        addStrokeChoiceRow("join :", listOf("Round", "Bevel", "Miter"), { currentStroke().joinStyle }) { joinIdx ->
            updateStroke { it.copy(enabled = true, joinStyle = joinIdx) }
        }
        addPixelLabSlider(content, "miter limit", 1, 20, st.miterLimit.roundToInt().coerceIn(1, 20), { "$it" }) { v ->
            updateStroke { it.copy(enabled = true, miterLimit = v.toFloat()) }
        }
        val dashPresets = listOf(
            emptyList(),
            listOf(18f, 10f),
            listOf(4f, 10f),
            listOf(18f, 8f, 4f, 8f)
        )
        addStrokeChoiceRow("dash :", listOf("Solid", "Dash", "Dot", "Dash-Dot"), {
            val pat = currentStroke().dashPattern
            when {
                pat.isEmpty() -> 0
                pat.size >= 4 -> 3
                pat.firstOrNull()?.let { it <= 6f } == true -> 2
                else -> 1
            }
        }) { idx ->
            updateStroke { cur ->
                val raw = dashPresets[idx]
                val sw = cur.width.coerceAtLeast(2f)
                val scaled = if (raw.isEmpty()) emptyList() else raw.map { (it / 6f) * sw }
                cur.copy(enabled = true, dashPattern = scaled)
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildDropShadowToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is BezierLayer || it is ArrowLayer || it is ImageLayer
    } ?: sel
    val sh = when (refLayer) {
        is TextLayer -> refLayer.shadow
        is ShapeLayer -> refLayer.shadow
        is BezierLayer -> refLayer.shadow
        is ArrowLayer -> refLayer.shadow
        is ImageLayer -> refLayer.shadow
        else -> return true
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateShadow { ShadowConfig(enabled = false) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            refreshActiveTool()
        }
    ) { left ->
        val content = addUnifiedColorSection(
            parent = left,
            sectionKey = activeToolId ?: "shadow",
            showEnableToggle = true,
            initialEnabled = sh.enabled,
            supportsGradient = true,
            initialGradientMode = sh.isGradient,
            allowImportExport = false,
            currentColor = {
                when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
                    is TextLayer -> cur.shadow.color
                    is ShapeLayer -> cur.shadow.color
                    is BezierLayer -> cur.shadow.color
                    is ArrowLayer -> cur.shadow.color
                    is ImageLayer -> cur.shadow.color
                    else -> sh.color
                }
            },
            currentGradient = {
                when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
                    is TextLayer -> cur.shadow.gradient
                    is ShapeLayer -> cur.shadow.gradient
                    is BezierLayer -> cur.shadow.gradient
                    is ArrowLayer -> cur.shadow.gradient
                    is ImageLayer -> cur.shadow.gradient
                    else -> sh.gradient
                }
            },
            onToggleEnabled = { en ->
                updateShadow { it.copy(enabled = en) }
                canvasStage.toolMode = if (en) {
                    CanvasStageView.StageToolMode.SHADOW_OFFSET
                } else {
                    CanvasStageView.StageToolMode.NORMAL
                }
            },
            onPickColor = { c ->
                updateShadow { it.copy(enabled = true, isGradient = false, color = c) }
                canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
            },
            onPickGradient = { g ->
                updateShadow { it.copy(enabled = true, isGradient = true, gradient = g) }
                canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
            }
        )
        addPixelLabSlider(content, "opacity", 0, 100, sh.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateShadow { it.copy(enabled = true, opacity = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        addPixelLabSlider(content, "blur radius", 0, 120, sh.blur.toInt().coerceIn(0, 120), { "$it" }) { v ->
            updateShadow { it.copy(enabled = true, blur = v.toFloat()) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        addPixelLabSlider(content, "spread", 0, 100, sh.spread.coerceIn(0, 100), { "$it%" }) { v ->
            updateShadow { it.copy(enabled = true, spread = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }

        val initPolar = ShadowPolarMath.toPolar(sh.offsetX, sh.offsetY)
        var curAngle = initPolar.angleDeg
        var curDist = initPolar.distancePx
        var curOx = sh.offsetX
        var curOy = sh.offsetY
        lateinit var angleCtrl: SliderControl
        lateinit var distCtrl: SliderControl
        lateinit var oxCtrl: SliderControl
        lateinit var oyCtrl: SliderControl

        angleCtrl = addPixelLabSlider(content, "angle", 0, 360, curAngle, { "${it}°" }) { ang ->
            curAngle = ang
            val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
            curOx = cart.offsetX.coerceIn(-500f, 500f)
            curOy = cart.offsetY.coerceIn(-500f, 500f)
            oxCtrl.setValue(curOx.roundToInt())
            oyCtrl.setValue(curOy.roundToInt())
            updateShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        distCtrl = addPixelLabSlider(content, "distance", 0, 700, curDist.roundToInt().coerceIn(0, 700), { "${it}px" }) { d ->
            curDist = d.toFloat()
            val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
            curOx = cart.offsetX.coerceIn(-500f, 500f)
            curOy = cart.offsetY.coerceIn(-500f, 500f)
            oxCtrl.setValue(curOx.roundToInt())
            oyCtrl.setValue(curOy.roundToInt())
            updateShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        oxCtrl = addPixelLabSlider(content, "offset x", -500, 500, sh.offsetX.roundToInt().coerceIn(-500, 500), { "$it" }) { v ->
            curOx = v.toFloat()
            val polar = ShadowPolarMath.toPolar(curOx, curOy)
            curAngle = polar.angleDeg
            curDist = polar.distancePx
            angleCtrl.setValue(curAngle)
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
            updateShadow { it.copy(enabled = true, offsetX = curOx) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        oyCtrl = addPixelLabSlider(content, "offset y", -500, 500, sh.offsetY.roundToInt().coerceIn(-500, 500), { "$it" }) { v ->
            curOy = v.toFloat()
            val polar = ShadowPolarMath.toPolar(curOx, curOy)
            curAngle = polar.angleDeg
            curDist = polar.distancePx
            angleCtrl.setValue(curAngle)
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
            updateShadow { it.copy(enabled = true, offsetY = curOy) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        canvasStage.onShadowOffsetChanged = { ox, oy ->
            curOx = ox
            curOy = oy
            val polar = ShadowPolarMath.toPolar(ox, oy)
            curAngle = polar.angleDeg
            curDist = polar.distancePx
            oxCtrl.setValue(ox.roundToInt())
            oyCtrl.setValue(oy.roundToInt())
            angleCtrl.setValue(curAngle)
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
        }
    }
    return true
}

internal fun ToolPanelHost.buildInnerShadowToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val sh = when (refLayer) {
        is TextLayer -> refLayer.innerShadow
        is ShapeLayer -> refLayer.innerShadow
        is ImageLayer -> refLayer.innerShadow
        else -> return true
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateInnerShadow { ShadowConfig(enabled = false) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            refreshActiveTool()
        }
    ) { left ->
        val content = addUnifiedColorSection(
            parent = left,
            sectionKey = activeToolId ?: "inner_shadow",
            showEnableToggle = true,
            initialEnabled = sh.enabled,
            supportsGradient = true,
            initialGradientMode = sh.isGradient,
            allowImportExport = false,
            currentColor = {
                when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
                    is TextLayer -> cur.innerShadow.color
                    is ShapeLayer -> cur.innerShadow.color
                    is ImageLayer -> cur.innerShadow.color
                    else -> sh.color
                }
            },
            currentGradient = {
                when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
                    is TextLayer -> cur.innerShadow.gradient
                    is ShapeLayer -> cur.innerShadow.gradient
                    is ImageLayer -> cur.innerShadow.gradient
                    else -> sh.gradient
                }
            },
            onToggleEnabled = { en ->
                updateInnerShadow { it.copy(enabled = en) }
                canvasStage.toolMode = if (en) {
                    CanvasStageView.StageToolMode.SHADOW_OFFSET
                } else {
                    CanvasStageView.StageToolMode.NORMAL
                }
            },
            onPickColor = { c ->
                updateInnerShadow { it.copy(enabled = true, isGradient = false, color = c) }
                canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
            },
            onPickGradient = { g ->
                updateInnerShadow { it.copy(enabled = true, isGradient = true, gradient = g) }
                canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
            }
        )
        addPixelLabSlider(content, "opacity", 0, 100, sh.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateInnerShadow { it.copy(enabled = true, opacity = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        addPixelLabSlider(content, "blur radius", 0, 120, sh.blur.toInt().coerceIn(0, 120), { "$it" }) { v ->
            updateInnerShadow { it.copy(enabled = true, blur = v.toFloat()) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        addPixelLabSlider(content, "choke / spread", 0, 100, sh.spread.coerceIn(0, 100), { "$it%" }) { v ->
            updateInnerShadow { it.copy(enabled = true, spread = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }

        val initPolar = ShadowPolarMath.toPolar(sh.offsetX, sh.offsetY)
        var curAngle = initPolar.angleDeg
        var curDist = initPolar.distancePx
        var curOx = sh.offsetX
        var curOy = sh.offsetY
        lateinit var angleCtrl: SliderControl
        lateinit var distCtrl: SliderControl
        lateinit var oxCtrl: SliderControl
        lateinit var oyCtrl: SliderControl

        angleCtrl = addPixelLabSlider(content, "angle", 0, 360, curAngle, { "${it}°" }) { ang ->
            curAngle = ang
            val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
            curOx = cart.offsetX.coerceIn(-500f, 500f)
            curOy = cart.offsetY.coerceIn(-500f, 500f)
            oxCtrl.setValue(curOx.roundToInt())
            oyCtrl.setValue(curOy.roundToInt())
            updateInnerShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        distCtrl = addPixelLabSlider(content, "distance", 0, 700, curDist.roundToInt().coerceIn(0, 700), { "${it}px" }) { d ->
            curDist = d.toFloat()
            val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
            curOx = cart.offsetX.coerceIn(-500f, 500f)
            curOy = cart.offsetY.coerceIn(-500f, 500f)
            oxCtrl.setValue(curOx.roundToInt())
            oyCtrl.setValue(curOy.roundToInt())
            updateInnerShadow { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        oxCtrl = addPixelLabSlider(content, "offset x", -500, 500, sh.offsetX.roundToInt().coerceIn(-500, 500), { "$it" }) { v ->
            curOx = v.toFloat()
            val polar = ShadowPolarMath.toPolar(curOx, curOy)
            curAngle = polar.angleDeg
            curDist = polar.distancePx
            angleCtrl.setValue(curAngle)
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
            updateInnerShadow { it.copy(enabled = true, offsetX = curOx) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        oyCtrl = addPixelLabSlider(content, "offset y", -500, 500, sh.offsetY.roundToInt().coerceIn(-500, 500), { "$it" }) { v ->
            curOy = v.toFloat()
            val polar = ShadowPolarMath.toPolar(curOx, curOy)
            curAngle = polar.angleDeg
            curDist = polar.distancePx
            angleCtrl.setValue(curAngle)
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
            updateInnerShadow { it.copy(enabled = true, offsetY = curOy) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHADOW_OFFSET
        }
        canvasStage.onShadowOffsetChanged = { ox, oy ->
            curOx = ox
            curOy = oy
            val polar = ShadowPolarMath.toPolar(ox, oy)
            curAngle = polar.angleDeg
            curDist = polar.distancePx
            oxCtrl.setValue(ox.roundToInt())
            oyCtrl.setValue(oy.roundToInt())
            angleCtrl.setValue(curAngle)
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
        }
    }
    return true
}
