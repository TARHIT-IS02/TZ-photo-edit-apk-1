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

internal fun ToolPanelHost.buildThreeDTransformToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val td = when (refLayer) {
        is TextLayer -> refLayer.threeD
        is ShapeLayer -> refLayer.threeD
        is ImageLayer -> refLayer.threeD
        else -> return true
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateThreeD { ThreeDConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, td.enabled) { en ->
            updateThreeD { it.copy(enabled = en) }
        }
        val viewModeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }
        val viewModes = listOf(
            ThreeDViewMode.PERSPECTIVE to "Perspective",
            ThreeDViewMode.OBLIQUE to "Oblique"
        )
        fun currentViewMode(): ThreeDViewMode = when (val cur = getTargetLayers().firstOrNull {
            it is TextLayer || it is ShapeLayer || it is ImageLayer
        } ?: getSelectedLayer()) {
            is TextLayer -> cur.threeD.viewMode
            is ShapeLayer -> cur.threeD.viewMode
            is ImageLayer -> cur.threeD.viewMode
            else -> td.viewMode
        }
        fun rebuildViewModePills() {
            viewModeRow.removeAllViews()
            val activeView = currentViewMode()
            for ((modeVal, label) in viewModes) {
                val isAct = modeVal == activeView
                viewModeRow.addView(TextView(context).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.pillTextColor(isDark(), isAct))
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(isAct)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                    setOnClickListener {
                        updateThreeD { it.copy(enabled = true, viewMode = modeVal) }
                        rebuildViewModePills()
                    }
                })
            }
        }
        rebuildViewModePills()
        content.addView(viewModeRow)

        addPixelLabSlider(content, "depth", 1, 100, td.depth.coerceIn(1, 100), { "$it" }) { v ->
            updateThreeD { it.copy(enabled = true, depth = v) }
        }
        addPixelLabSlider(content, "angle", 0, 360, ((td.angle % 360) + 360) % 360, { "${it}°" }) { v ->
            updateThreeD { it.copy(enabled = true, angle = v) }
        }
        addPixelLabSlider(content, "darken", 0, 100, td.darken.coerceIn(0, 100), { "$it%" }) { v ->
            updateThreeD { it.copy(enabled = true, darken = v) }
        }

        addLightAngleControl(
            parent = content,
            initialAngle = td.lightAngle,
            initialSim = td.simulateLighting,
            showSimToggle = true,
            initialLightIntensity = td.lightIntensity,
            onSimToggle = { sim ->
                updateThreeD { it.copy(enabled = true, simulateLighting = sim) }
            },
            onAngleChanged = { ang ->
                updateThreeD { it.copy(enabled = true, lightAngle = ang) }
            },
            onIntensityChanged = { intens ->
                updateThreeD { it.copy(enabled = true, lightIntensity = intens) }
            }
        )

        fun currentThreeD(): ThreeDConfig = when (val cur = getTargetLayers().firstOrNull {
            it is TextLayer || it is ShapeLayer || it is ImageLayer
        } ?: getSelectedLayer()) {
            is TextLayer -> cur.threeD
            is ShapeLayer -> cur.threeD
            is ImageLayer -> cur.threeD
            else -> td
        }

        fun seededColorFromLayer(curLayer: CanvasLayer?, darkenPct: Int): Int {
            val raw = when (curLayer) {
                is TextLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                    curLayer.gradient.stops.first().color
                } else {
                    curLayer.color
                }
                is ShapeLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                    curLayer.gradient.stops.first().color
                } else {
                    curLayer.color
                }
                is ImageLayer -> if (curLayer.colorOverlayEnabled) {
                    if (curLayer.colorOverlayFillType == FillType.GRADIENT && curLayer.colorOverlayGradient.stops.isNotEmpty()) {
                        curLayer.colorOverlayGradient.stops.first().color
                    } else {
                        curLayer.colorOverlay
                    }
                } else {
                    RenderPools.loadBitmap(context, curLayer.uriString)?.let { RenderPools.getOrSampleDominantColor(it) }
                        ?: Color.parseColor("#1E293B")
                }
                else -> Color.parseColor("#1E293B")
            }
            return RenderPools.darkenColor(raw, darkenPct / 100f)
        }

        fun seededGradientFromLayer(curLayer: CanvasLayer?, darkenPct: Int, fallback: GradientFill): GradientFill {
            val baseGrad = when (curLayer) {
                is TextLayer -> if (curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
                is ShapeLayer -> if (curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
                is ImageLayer -> if (curLayer.colorOverlayEnabled && curLayer.colorOverlayFillType == FillType.GRADIENT) {
                    curLayer.colorOverlayGradient
                } else null
                else -> null
            }
            return if (baseGrad != null) {
                RenderPools.darkenGradient(baseGrad, darkenPct)
            } else {
                fallback
            }
        }

        addAutoColorGradientSection(
            parent = content,
            sectionKey = "${activeToolId}_depth",
            modeHeading = "Depth Color",
            showEnableToggle = false,
            isAutoMode = { currentThreeD().colorAuto },
            isGradientMode = { currentThreeD().fillType == FillType.GRADIENT },
            currentColor = { currentThreeD().color },
            currentGradient = { currentThreeD().gradient },
            onSelectAuto = {
                updateThreeD { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curTd = currentThreeD()
                val nextColor = if (curTd.colorAuto) seededColorFromLayer(curLayer, curTd.darken) else curTd.color
                updateThreeD {
                    it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor)
                }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curTd = currentThreeD()
                val nextGrad = if (curTd.colorAuto) seededGradientFromLayer(curLayer, curTd.darken, curTd.gradient) else curTd.gradient
                updateThreeD {
                    it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad)
                }
            },
            onPickColor = { c ->
                updateThreeD { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateThreeD { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
            }
        )

        if (refLayer is ImageLayer) {
            addPillButtonRow(
                content,
                listOf(
                    "3D Rotate" to { openTool("3d_rotate", "3D Rotate") },
                    "3D Shadow" to { openTool("img_3d_shadow", "3D Shadow") }
                )
            )
        }
    }
    return true
}
