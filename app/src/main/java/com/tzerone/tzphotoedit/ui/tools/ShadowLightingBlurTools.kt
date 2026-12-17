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

internal fun ToolPanelHost.populateShadowLightingBlurTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?
): Boolean {
    when (toolId) {
        "text_stroke", "shape_stroke" -> return buildStrokeToolUi(body, sel)
        "text_shadow", "shape_shadow" -> return buildDropShadowToolUi(body, sel)
        "text_inner_shadow", "shape_inner_shadow" -> return buildInnerShadowToolUi(body, sel)
        "text_3d_shadow", "shape_3d_shadow", "img_3d_shadow" -> {
            buildThreeDShadowToolUi(body, sel)
            return true
        }

        "text_3d", "shape_3d", "img_3d" -> return buildThreeDTransformToolUi(body, sel)
        "text_emboss", "shape_emboss", "img_emboss" -> return buildEmbossToolUi(body, sel)
        "img_blur" -> {
            buildBlurToolUi(body, isBackground = false)
            return true
        }

        "bg_blur" -> {
            buildBlurToolUi(body, isBackground = true)
            return true
        }

        "layer_shining" -> return buildShiningToolUi(body, sel)
        "layer_glow" -> return buildGlowToolUi(body, sel)
        "layer_relight" -> {
            buildRelightToolUi(body, sel)
            return true
        }

        "layer_rim_light" -> return buildRimLightToolUi(body, sel)
        "layer_color_grading" -> {
            val valid = getTargetLayers().any { it is TextLayer || it is ShapeLayer || it is ImageLayer } ||
                sel is TextLayer || sel is ShapeLayer || sel is ImageLayer
            if (!valid) return true
            buildColorGradingToolUi(body, isGlobalEffects = false)
            return true
        }

        "fx_color_grading" -> {
            buildColorGradingToolUi(body, isGlobalEffects = true)
            return true
        }

        "layer_blend" -> return buildLayerBlendToolUi(body, sel)
    }
    return false
}

