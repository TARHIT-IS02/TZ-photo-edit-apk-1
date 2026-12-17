package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer

/**
 * Pure state-transition helpers for Eyedropper & color/gradient transfer consistency
 * across Text, Image, Background, Shape, Arrow, and Bezier targets.
 *
 * Gradient sampling & transfer is scoped strictly to Shapes and Text (never Images or Background).
 */
object EyedropperStateLogic {

    /** Default active color (red) applied whenever color is toggled ON so it stands out clearly. */
    const val DEFAULT_ENABLE_COLOR: Int = 0xFFFF0000.toInt()

    data class SampledStyle(
        val color: Int,
        val gradient: GradientFill? = null
    )

    fun supportsGradientTransfer(layer: CanvasLayer?): Boolean {
        return layer is TextLayer || layer is ShapeLayer || layer is ArrowLayer || layer is BezierLayer
    }

    fun isTargetColorEnabled(
        isBackground: Boolean,
        background: BackgroundState,
        layer: CanvasLayer?
    ): Boolean {
        if (isBackground) {
            return background.type == BackgroundType.COLOR || background.type == BackgroundType.GRADIENT
        }
        return when (layer) {
            is TextLayer -> layer.colorEnabled
            is ImageLayer -> layer.colorOverlayEnabled
            is ShapeLayer -> layer.colorEnabled
            is ArrowLayer -> ((layer.color ushr 24) and 0xFF) > 0
            is BezierLayer -> ((layer.color ushr 24) and 0xFF) > 0
            else -> false
        }
    }

    fun initialTargetColor(
        isBackground: Boolean,
        background: BackgroundState,
        layer: CanvasLayer?,
        fallbackColor: Int
    ): Int {
        if (isBackground) {
            return if (background.type == BackgroundType.COLOR) background.color else fallbackColor
        }
        return when (layer) {
            is TextLayer -> if (layer.colorEnabled) layer.effectiveFillColor() else fallbackColor
            is ImageLayer -> if (layer.colorOverlayEnabled) layer.colorOverlay else fallbackColor
            is ShapeLayer -> if (layer.colorEnabled) layer.effectiveFillColor() else fallbackColor
            is ArrowLayer -> if (((layer.color ushr 24) and 0xFF) > 0) layer.color else fallbackColor
            is BezierLayer -> if (((layer.color ushr 24) and 0xFF) > 0) layer.color else fallbackColor
            else -> fallbackColor
        }
    }

    fun initialTargetGradient(layer: CanvasLayer?): GradientFill? {
        return when (layer) {
            is TextLayer -> if (layer.colorEnabled && layer.fillType == FillType.GRADIENT && layer.textureUri == null) layer.gradient else null
            is ShapeLayer -> if (layer.colorEnabled && layer.fillType == FillType.GRADIENT && layer.textureUri == null) layer.gradient else null
            is ArrowLayer -> if (layer.fillType == FillType.GRADIENT) layer.gradient else null
            is BezierLayer -> if (layer.fillEnabled && layer.fillType == FillType.GRADIENT) layer.gradient else null
            else -> null
        }
    }

    fun applyPickedColorToBackground(background: BackgroundState, pickedColor: Int): BackgroundState {
        return background.copy(type = BackgroundType.COLOR, color = pickedColor)
    }

    fun disableBackgroundColor(background: BackgroundState): BackgroundState {
        return background.copy(type = BackgroundType.TRANSPARENT)
    }

    fun applyPickedStyleToLayer(layer: CanvasLayer, style: SampledStyle): CanvasLayer {
        val grad = style.gradient
        if (grad != null && supportsGradientTransfer(layer)) {
            val leadColor = grad.stops.firstOrNull()?.color ?: style.color
            return when (layer) {
                is TextLayer -> layer.copy(
                    colorEnabled = true,
                    fillType = FillType.GRADIENT,
                    gradient = grad,
                    textureUri = null,
                    color = leadColor
                )
                is ShapeLayer -> layer.copy(
                    colorEnabled = true,
                    fillType = FillType.GRADIENT,
                    gradient = grad,
                    textureUri = null,
                    color = leadColor,
                    fillOpacity = if (layer.fillOpacity <= 0) 100 else layer.fillOpacity
                )
                is ArrowLayer -> layer.copy(
                    fillType = FillType.GRADIENT,
                    gradient = grad,
                    color = leadColor
                )
                is BezierLayer -> layer.copy(
                    fillEnabled = true,
                    fillType = FillType.GRADIENT,
                    gradient = grad,
                    color = leadColor,
                    stroke = layer.stroke.copy(color = leadColor)
                )
                else -> applyPickedColorToLayer(layer, style.color)
            }
        }
        return applyPickedColorToLayer(layer, style.color)
    }

    fun applyPickedColorToLayer(layer: CanvasLayer, pickedColor: Int): CanvasLayer {
        return when (layer) {
            is TextLayer -> layer.copy(
                colorEnabled = true,
                fillType = FillType.COLOR,
                color = pickedColor
            )
            is ImageLayer -> layer.copy(
                colorOverlayEnabled = true,
                colorOverlayFillType = FillType.COLOR,
                colorOverlay = pickedColor
            )
            is ShapeLayer -> layer.copy(
                colorEnabled = true,
                fillType = FillType.COLOR,
                color = pickedColor,
                fillOpacity = if (layer.fillOpacity <= 0) 100 else layer.fillOpacity
            )
            is ArrowLayer -> layer.copy(
                fillType = FillType.COLOR,
                color = pickedColor
            )
            is BezierLayer -> layer.copy(
                fillType = FillType.COLOR,
                color = pickedColor,
                stroke = layer.stroke.copy(color = pickedColor)
            )
            else -> layer
        }
    }

    fun disableLayerColor(layer: CanvasLayer): CanvasLayer {
        return when (layer) {
            is TextLayer -> layer.copy(colorEnabled = false)
            is ImageLayer -> layer.copy(colorOverlayEnabled = false)
            is ShapeLayer -> layer.copy(colorEnabled = false)
            is ArrowLayer -> layer.copy(color = 0)
            is BezierLayer -> layer.copy(color = 0)
            else -> layer
        }
    }

    fun commitDialogChoice(
        isEnabled: Boolean,
        sampledColor: Int,
        onApplyColor: (Int) -> Unit,
        onDisable: (() -> Unit)?
    ) {
        if (isEnabled) {
            onApplyColor(sampledColor)
        } else {
            onDisable?.invoke()
        }
    }
}
