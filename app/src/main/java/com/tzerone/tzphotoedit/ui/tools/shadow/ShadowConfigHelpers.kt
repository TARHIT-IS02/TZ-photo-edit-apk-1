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

internal fun ToolPanelHost.updateInnerShadow(transform: (ShadowConfig) -> ShadowConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(innerShadow = transform(cur.innerShadow))
            is ShapeLayer -> cur.copy(innerShadow = transform(cur.innerShadow))
            is ImageLayer -> cur.copy(innerShadow = transform(cur.innerShadow))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateStroke(transform: (StrokeConfig) -> StrokeConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> {
                val next = cur.copy(stroke = transform(cur.stroke))
                PixelLabRenderer.remeasureTextLayer(next, cur, context)
            }
            is ShapeLayer -> cur.copy(stroke = transform(cur.stroke))
            is BezierLayer -> cur.copy(stroke = transform(cur.stroke))
            is ArrowLayer -> {
                val nextStroke = transform(cur.stroke)
                cur.copy(
                    stroke = nextStroke,
                    height = ShapePathBuilder.computeArrowBoundsHeight(
                        cur.stemWidth, cur.headSize, cur.startStyle, cur.endStyle,
                        if (nextStroke.enabled) nextStroke.width else 0f
                    )
                )
            }
            is ImageLayer -> cur.copy(stroke = transform(cur.stroke))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateShadow(transform: (ShadowConfig) -> ShadowConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(shadow = transform(cur.shadow))
            is ShapeLayer -> cur.copy(shadow = transform(cur.shadow))
            is BezierLayer -> cur.copy(shadow = transform(cur.shadow))
            is ArrowLayer -> cur.copy(shadow = transform(cur.shadow))
            is ImageLayer -> cur.copy(shadow = transform(cur.shadow))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateThreeDShadow(transform: (ThreeDShadowConfig) -> ThreeDShadowConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(threeDShadow = transform(cur.threeDShadow))
            is ShapeLayer -> cur.copy(threeDShadow = transform(cur.threeDShadow))
            is ImageLayer -> cur.copy(threeDShadow = transform(cur.threeDShadow))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateEmboss(transform: (EmbossConfig) -> EmbossConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(emboss = transform(cur.emboss))
            is ShapeLayer -> cur.copy(emboss = transform(cur.emboss))
            is ImageLayer -> cur.copy(emboss = transform(cur.emboss))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateThreeD(transform: (ThreeDConfig) -> ThreeDConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(threeD = transform(cur.threeD))
            is ShapeLayer -> cur.copy(threeD = transform(cur.threeD))
            is ImageLayer -> cur.copy(threeD = transform(cur.threeD))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateShining(transform: (ShiningConfig) -> ShiningConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(shining = transform(cur.shining))
            is ShapeLayer -> cur.copy(shining = transform(cur.shining))
            is ImageLayer -> cur.copy(shining = transform(cur.shining))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateGlow(transform: (GlowConfig) -> GlowConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(glow = transform(cur.glow))
            is ShapeLayer -> cur.copy(glow = transform(cur.glow))
            is ImageLayer -> cur.copy(glow = transform(cur.glow))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateRelight(transform: (RelightConfig) -> RelightConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(relight = transform(cur.relight))
            is ShapeLayer -> cur.copy(relight = transform(cur.relight))
            is ImageLayer -> cur.copy(relight = transform(cur.relight))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateRimLight(transform: (RimLightConfig) -> RimLightConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(rimLight = transform(cur.rimLight))
            is ShapeLayer -> cur.copy(rimLight = transform(cur.rimLight))
            is ImageLayer -> cur.copy(rimLight = transform(cur.rimLight))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.updateLayerColorGrading(transform: (ColorGradingConfig) -> ColorGradingConfig) {
    updateTargetLayersLive { cur ->
        when (cur) {
            is TextLayer -> cur.copy(colorGrading = transform(cur.colorGrading))
            is ShapeLayer -> cur.copy(colorGrading = transform(cur.colorGrading))
            is ImageLayer -> cur.copy(colorGrading = transform(cur.colorGrading))
            else -> cur
        }
    }
}

internal fun ToolPanelHost.seededLuminousColorFromLayer(curLayer: CanvasLayer?, fallback: Int): Int {
    val raw = when (curLayer) {
        is TextLayer -> if (curLayer.effectiveFillType() == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
            curLayer.gradient.stops.first().color
        } else {
            curLayer.effectiveFillColor()
        }
        is ShapeLayer -> if (curLayer.effectiveFillType() == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
            curLayer.gradient.stops.first().color
        } else {
            curLayer.effectiveFillColor()
        }
        is ImageLayer -> if (curLayer.colorOverlayEnabled) {
            if (curLayer.colorOverlayFillType == FillType.GRADIENT && curLayer.colorOverlayGradient.stops.isNotEmpty()) {
                curLayer.colorOverlayGradient.stops.first().color
            } else {
                curLayer.colorOverlay
            }
        } else {
            RenderPools.loadBitmap(context, curLayer.uriString)?.let { RenderPools.getOrSampleDominantColor(it) }
                ?: fallback
        }
        else -> fallback
    }
    return ShadowAndEmbossRenderer.deriveAutoLuminousColor(raw)
}

internal fun ToolPanelHost.seededLuminousGradientFromLayer(curLayer: CanvasLayer?, fallback: GradientFill): GradientFill {
    val baseGrad = when (curLayer) {
        is TextLayer -> if (curLayer.textureUri == null && curLayer.effectiveFillType() == FillType.GRADIENT) curLayer.gradient else null
        is ShapeLayer -> if (curLayer.textureUri == null && curLayer.effectiveFillType() == FillType.GRADIENT) curLayer.gradient else null
        is ImageLayer -> if (curLayer.colorOverlayEnabled && curLayer.colorOverlayFillType == FillType.GRADIENT) {
            curLayer.colorOverlayGradient
        } else null
        else -> null
    }
    return if (baseGrad != null) {
        ShadowAndEmbossRenderer.deriveAutoLuminousGradient(baseGrad)
    } else {
        fallback
    }
}

