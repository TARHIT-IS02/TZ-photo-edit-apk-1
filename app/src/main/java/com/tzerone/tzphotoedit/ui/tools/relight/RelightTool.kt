package com.tzerone.tzphotoedit.ui.tools.relight

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.RelightConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.SliderControl
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.addEnabledSection
import com.tzerone.tzphotoedit.ui.tools.addPixelLabSlider
import com.tzerone.tzphotoedit.ui.tools.buildPopupShell
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.isDark
import com.tzerone.tzphotoedit.model.JsonPresetCodec

internal data class RelightPreset(val title: String, val config: RelightConfig)

internal object RelightPresetCatalog {
    val presets: List<RelightPreset> = listOf(
        RelightPreset(
            "Golden Rim",
            RelightConfig(
                enabled = true,
                keyColor = Color.parseColor("#FFB347"), keyAngle = 35, keyIntensity = 88,
                fillColor = Color.parseColor("#38BDF8"), fillAngle = 215, fillIntensity = 52,
                ambientColor = Color.parseColor("#1E1B4B"), ambientStrength = 26,
                falloff = 52, colorMatch = 62, opacity = 92
            )
        ),
        RelightPreset(
            "Cyberpunk",
            RelightConfig(
                enabled = true,
                keyColor = Color.parseColor("#EC4899"), keyAngle = 315, keyIntensity = 94,
                fillColor = Color.parseColor("#06B6D4"), fillAngle = 135, fillIntensity = 90,
                ambientColor = Color.parseColor("#312E81"), ambientStrength = 34,
                falloff = 44, colorMatch = 50, opacity = 94
            )
        ),
        RelightPreset(
            "Warm Studio",
            RelightConfig(
                enabled = true,
                keyColor = Color.parseColor("#FDE68A"), keyAngle = 45, keyIntensity = 84,
                fillColor = Color.parseColor("#FB923C"), fillAngle = 225, fillIntensity = 54,
                ambientColor = Color.parseColor("#451A03"), ambientStrength = 22,
                falloff = 58, colorMatch = 68, opacity = 90
            )
        ),
        RelightPreset(
            "Sunset",
            RelightConfig(
                enabled = true,
                keyColor = Color.parseColor("#FF6B6B"), keyAngle = 25, keyIntensity = 90,
                fillColor = Color.parseColor("#F59E0B"), fillAngle = 200, fillIntensity = 70,
                ambientColor = Color.parseColor("#4C1D95"), ambientStrength = 30,
                falloff = 48, colorMatch = 58, opacity = 90
            )
        ),
        RelightPreset(
            "Cool Cinema",
            RelightConfig(
                enabled = true,
                keyColor = Color.parseColor("#7DD3FC"), keyAngle = 320, keyIntensity = 86,
                fillColor = Color.parseColor("#94A3B8"), fillAngle = 140, fillIntensity = 50,
                ambientColor = Color.parseColor("#0F172A"), ambientStrength = 36,
                falloff = 54, colorMatch = 65, opacity = 90
            )
        ),
        RelightPreset(
            "Neon Split",
            RelightConfig(
                enabled = true,
                keyColor = Color.parseColor("#A855F7"), keyAngle = 0, keyIntensity = 92,
                fillColor = Color.parseColor("#22D3EE"), fillAngle = 180, fillIntensity = 88,
                ambientColor = Color.parseColor("#1E1B4B"), ambientStrength = 28,
                falloff = 42, colorMatch = 46, opacity = 94
            )
        ),
        RelightPreset(
            "Soft Key",
            RelightConfig(
                enabled = true,
                keyColor = Color.parseColor("#FFFBEB"), keyAngle = 310, keyIntensity = 78,
                fillColor = Color.parseColor("#E0F2FE"), fillAngle = 130, fillIntensity = 42,
                ambientColor = Color.parseColor("#334155"), ambientStrength = 18,
                falloff = 35, colorMatch = 72, opacity = 86
            )
        )
    )
}

internal fun ToolPanelHost.buildRelightToolUi(body: LinearLayout, sel: CanvasLayer?) {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val rl = when (refLayer) {
        is TextLayer -> refLayer.relight
        is ShapeLayer -> refLayer.relight
        is ImageLayer -> refLayer.relight
        else -> return
    }

    fun updateRelightLocal(transform: (RelightConfig) -> RelightConfig) {
        updateTargetLayersLive { layer ->
            when (layer) {
                is TextLayer -> layer.copy(relight = transform(layer.relight))
                is ShapeLayer -> layer.copy(relight = transform(layer.relight))
                is ImageLayer -> layer.copy(relight = transform(layer.relight))
                else -> layer
            }
        }
    }

    fun currentRelight(): RelightConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.relight
        is ShapeLayer -> cur.relight
        is ImageLayer -> cur.relight
        else -> rl
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateRelightLocal { RelightConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val content = addEnabledSection(left, rl.enabled) { en ->
            updateRelightLocal { it.copy(enabled = en) }
        }

        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(8))
        }
        bindScrollMemory("relight_presets_strip", presetScroll)
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        presetScroll.addView(presetRow)
        content.addView(presetScroll)

        lateinit var keyAngleCtrl: SliderControl
        lateinit var keyIntCtrl: SliderControl
        lateinit var fillAngleCtrl: SliderControl
        lateinit var fillIntCtrl: SliderControl
        lateinit var ambStrCtrl: SliderControl
        lateinit var falloffCtrl: SliderControl
        lateinit var matchCtrl: SliderControl
        lateinit var opCtrl: SliderControl
        lateinit var syncRelightUi: () -> Unit

        fun makeBoxyLightSwatchCard(title: String, colorProvider: () -> Int, onApplyColor: (Int) -> Unit): Pair<LinearLayout, View> {
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(d))
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
                setPadding(dp(10), dp(10), dp(10), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    dp(50),
                    1f
                ).apply { setMargins(dp(3), dp(2), dp(3), dp(6)) }
            }
            val dot = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(7) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(colorProvider())
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
            }
            val tv = TextView(context).apply {
                text = title
                textSize = 11.8f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(d))
                isSingleLine = true
            }
            card.addView(dot)
            card.addView(tv)
            card.setOnClickListener {
                val prevCol = colorProvider()
                Dialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = getProject(),
                    onLiveChange = { c ->
                        onApplyColor(c)
                        (dot.background as? GradientDrawable)?.setColor(c)
                    },
                    onCancel = {
                        onApplyColor(prevCol)
                        (dot.background as? GradientDrawable)?.setColor(prevCol)
                    },
                    onConfirm = { picked ->
                        JsonPresetCodec.saveCustomColor(context, picked)
                        onApplyColor(picked)
                        (dot.background as? GradientDrawable)?.setColor(picked)
                    }
                )
            }
            return card to dot
        }

        val lightsColorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        val (keyCard, keyDot) = makeBoxyLightSwatchCard("Key", { currentRelight().keyColor }) { c ->
            updateRelightLocal { it.copy(enabled = true, keyColor = c) }
        }
        val (fillCard, fillDot) = makeBoxyLightSwatchCard("Fill", { currentRelight().fillColor }) { c ->
            updateRelightLocal { it.copy(enabled = true, fillColor = c) }
        }
        val (ambCard, ambDot) = makeBoxyLightSwatchCard("Amb", { currentRelight().ambientColor }) { c ->
            updateRelightLocal { it.copy(enabled = true, ambientColor = c) }
        }
        lightsColorRow.addView(keyCard)
        lightsColorRow.addView(fillCard)
        lightsColorRow.addView(ambCard)
        content.addView(lightsColorRow)

        keyAngleCtrl = addPixelLabSlider(content, "key angle", 0, 360, ((rl.keyAngle % 360) + 360) % 360, { "${it}°" }) { v ->
            updateRelightLocal { it.copy(enabled = true, keyAngle = v) }
        }
        keyIntCtrl = addPixelLabSlider(content, "key intensity", 0, 100, rl.keyIntensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRelightLocal { it.copy(enabled = true, keyIntensity = v) }
        }
        fillAngleCtrl = addPixelLabSlider(content, "fill angle", 0, 360, ((rl.fillAngle % 360) + 360) % 360, { "${it}°" }) { v ->
            updateRelightLocal { it.copy(enabled = true, fillAngle = v) }
        }
        fillIntCtrl = addPixelLabSlider(content, "fill intensity", 0, 100, rl.fillIntensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRelightLocal { it.copy(enabled = true, fillIntensity = v) }
        }
        ambStrCtrl = addPixelLabSlider(content, "ambient strength", 0, 100, rl.ambientStrength.coerceIn(0, 100), { "$it%" }) { v ->
            updateRelightLocal { it.copy(enabled = true, ambientStrength = v) }
        }
        falloffCtrl = addPixelLabSlider(content, "falloff", 0, 100, rl.falloff.coerceIn(0, 100), { "$it%" }) { v ->
            updateRelightLocal { it.copy(enabled = true, falloff = v) }
        }
        matchCtrl = addPixelLabSlider(content, "color match", 0, 100, rl.colorMatch.coerceIn(0, 100), { "$it%" }) { v ->
            updateRelightLocal { it.copy(enabled = true, colorMatch = v) }
        }
        opCtrl = addPixelLabSlider(content, "opacity", 0, 100, rl.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRelightLocal { it.copy(enabled = true, opacity = v) }
        }

        syncRelightUi = {
            val cur = currentRelight()
            (keyDot.background as? GradientDrawable)?.setColor(cur.keyColor)
            (fillDot.background as? GradientDrawable)?.setColor(cur.fillColor)
            (ambDot.background as? GradientDrawable)?.setColor(cur.ambientColor)
            keyAngleCtrl.setValue(((cur.keyAngle % 360) + 360) % 360)
            keyIntCtrl.setValue(cur.keyIntensity.coerceIn(0, 100))
            fillAngleCtrl.setValue(((cur.fillAngle % 360) + 360) % 360)
            fillIntCtrl.setValue(cur.fillIntensity.coerceIn(0, 100))
            ambStrCtrl.setValue(cur.ambientStrength.coerceIn(0, 100))
            falloffCtrl.setValue(cur.falloff.coerceIn(0, 100))
            matchCtrl.setValue(cur.colorMatch.coerceIn(0, 100))
            opCtrl.setValue(cur.opacity.coerceIn(0, 100))
        }

        fun rebuildPresets() {
            presetRow.removeAllViews()
            val cur = currentRelight()
            val activeBg = ThemeManager.accentSoftBg(d)
            val activeStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
            for (pr in RelightPresetCatalog.presets) {
                val active = cur.enabled &&
                    cur.keyColor == pr.config.keyColor &&
                    cur.fillColor == pr.config.fillColor &&
                    cur.keyAngle == pr.config.keyAngle
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        dp(92),
                        dp(64)
                    ).apply { setMargins(dp(3), dp(2), dp(4), dp(2)) }
                    background = GradientDrawable().apply {
                        setColor(if (active) activeBg else ThemeManager.panelSecondaryBg(d))
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(1), if (active) activeStroke else ThemeManager.borderColor(d))
                    }
                    val previewStrip = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(14)).apply { bottomMargin = dp(6) }
                        background = GradientDrawable(
                            GradientDrawable.Orientation.LEFT_RIGHT,
                            intArrayOf(pr.config.keyColor, pr.config.fillColor)
                        ).apply {
                            cornerRadius = dp(7).toFloat()
                            setStroke(dp(1), ThemeManager.borderColor(d))
                        }
                    }
                    addView(previewStrip)
                    addView(TextView(context).apply {
                        text = pr.title
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        isSingleLine = true
                        setTextColor(ThemeManager.pillTextColor(d, active))
                    })
                    setOnClickListener {
                        updateRelightLocal { pr.config }
                        syncRelightUi()
                        rebuildPresets()
                    }
                }
                presetRow.addView(card)
            }
        }
        rebuildPresets()
    }
}
