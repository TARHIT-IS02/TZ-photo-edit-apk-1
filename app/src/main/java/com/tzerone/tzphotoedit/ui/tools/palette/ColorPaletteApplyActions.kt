package com.tzerone.tzphotoedit.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.palette.ColorPaletteCardFactory
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.applyPaletteSolidColor(currentApplyTarget: PaletteApplyTarget, color: Int) {
        when (currentApplyTarget) {
            PaletteApplyTarget.CANVAS_BG -> {
                val curProj = getProject()
                updateProjectLive(curProj.withActiveArtboardUpdated { ab ->
                    ab.copy(background = EyedropperStateLogic.applyPickedColorToBackground(ab.background, color))
                })
            }
            PaletteApplyTarget.STROKE -> {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> {
                            val nextStroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.COLOR,
                                color = color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                            PixelLabRenderer.remeasureTextLayer(cur.copy(stroke = nextStroke), cur, context)
                        }
                        is ShapeLayer -> cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.COLOR,
                                color = color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                        )
                        is BezierLayer -> cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.COLOR,
                                color = color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                        )
                        is ArrowLayer -> {
                            val nextStroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.COLOR,
                                color = color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                            cur.copy(
                                stroke = nextStroke,
                                height = ShapePathBuilder.computeArrowBoundsHeight(
                                    cur.stemWidth, cur.headSize, cur.startStyle, cur.endStyle,
                                    nextStroke.width
                                )
                            )
                        }
                        is ImageLayer -> cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.COLOR,
                                color = color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                        )
                        else -> cur
                    }
                }
            }
            PaletteApplyTarget.SHADOW -> {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(shadow = cur.shadow.copy(enabled = true, isGradient = false, color = color))
                        is ShapeLayer -> cur.copy(shadow = cur.shadow.copy(enabled = true, isGradient = false, color = color))
                        is BezierLayer -> cur.copy(shadow = cur.shadow.copy(enabled = true, isGradient = false, color = color))
                        is ArrowLayer -> cur.copy(shadow = cur.shadow.copy(enabled = true, isGradient = false, color = color))
                        is ImageLayer -> cur.copy(shadow = cur.shadow.copy(enabled = true, isGradient = false, color = color))
                        else -> cur
                    }
                }
            }
            PaletteApplyTarget.FILL -> {
                updateTargetLayersLive { cur ->
                    EyedropperStateLogic.applyPickedColorToLayer(cur, color)
                }
            }
        }
        JsonPresetCodec.saveCustomColor(context, color)
    }


internal fun ToolPanelHost.applyPaletteGradient(currentApplyTarget: PaletteApplyTarget, g: GradientFill) {
        val captured = ColorPaletteAnalyzer.normalizeGradientAlignment(g)
        val firstStop = captured.stops.firstOrNull()?.color
        when (currentApplyTarget) {
            PaletteApplyTarget.CANVAS_BG -> {
                val curProj = getProject()
                updateProjectLive(curProj.withActiveArtboardUpdated { ab ->
                    ab.copy(
                        background = ab.background.copy(
                            type = BackgroundType.GRADIENT,
                            gradient = captured,
                            color = firstStop ?: ab.background.color
                        )
                    )
                })
            }
            PaletteApplyTarget.STROKE -> {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> {
                            val nextStroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.GRADIENT,
                                gradient = captured,
                                color = firstStop ?: cur.stroke.color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                            PixelLabRenderer.remeasureTextLayer(cur.copy(stroke = nextStroke), cur, context)
                        }
                        is ShapeLayer -> cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.GRADIENT,
                                gradient = captured,
                                color = firstStop ?: cur.stroke.color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                        )
                        is BezierLayer -> cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.GRADIENT,
                                gradient = captured,
                                color = firstStop ?: cur.stroke.color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                        )
                        is ArrowLayer -> {
                            val nextStroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.GRADIENT,
                                gradient = captured,
                                color = firstStop ?: cur.stroke.color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                            cur.copy(
                                stroke = nextStroke,
                                height = ShapePathBuilder.computeArrowBoundsHeight(
                                    cur.stemWidth, cur.headSize, cur.startStyle, cur.endStyle,
                                    nextStroke.width
                                )
                            )
                        }
                        is ImageLayer -> cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = true,
                                fillType = FillType.GRADIENT,
                                gradient = captured,
                                color = firstStop ?: cur.stroke.color,
                                width = if (cur.stroke.width <= 0f) 4f else cur.stroke.width
                            )
                        )
                        else -> cur
                    }
                }
            }
            PaletteApplyTarget.SHADOW -> {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(
                            shadow = cur.shadow.copy(
                                enabled = true,
                                isGradient = true,
                                gradient = captured,
                                color = firstStop ?: cur.shadow.color
                            )
                        )
                        is ShapeLayer -> cur.copy(
                            shadow = cur.shadow.copy(
                                enabled = true,
                                isGradient = true,
                                gradient = captured,
                                color = firstStop ?: cur.shadow.color
                            )
                        )
                        is BezierLayer -> cur.copy(
                            shadow = cur.shadow.copy(
                                enabled = true,
                                isGradient = true,
                                gradient = captured,
                                color = firstStop ?: cur.shadow.color
                            )
                        )
                        is ArrowLayer -> cur.copy(
                            shadow = cur.shadow.copy(
                                enabled = true,
                                isGradient = true,
                                gradient = captured,
                                color = firstStop ?: cur.shadow.color
                            )
                        )
                        is ImageLayer -> cur.copy(
                            shadow = cur.shadow.copy(
                                enabled = true,
                                isGradient = true,
                                gradient = captured,
                                color = firstStop ?: cur.shadow.color
                            )
                        )
                        else -> cur
                    }
                }
            }
            PaletteApplyTarget.FILL -> {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(
                            colorEnabled = true,
                            fillType = FillType.GRADIENT,
                            gradient = captured,
                            textureUri = null,
                            color = firstStop ?: cur.color
                        )
                        is ShapeLayer -> cur.copy(
                            colorEnabled = true,
                            fillType = FillType.GRADIENT,
                            gradient = captured,
                            textureUri = null,
                            color = firstStop ?: cur.color,
                            fillOpacity = if (cur.fillOpacity <= 0) 100 else cur.fillOpacity
                        )
                        is ArrowLayer -> cur.copy(
                            fillType = FillType.GRADIENT,
                            gradient = captured,
                            color = firstStop ?: cur.color
                        )
                        is BezierLayer -> cur.copy(
                            fillEnabled = true,
                            fillType = FillType.GRADIENT,
                            gradient = captured,
                            color = firstStop ?: cur.color,
                            stroke = cur.stroke.copy(color = firstStop ?: cur.stroke.color)
                        )
                        is ImageLayer -> cur.copy(
                            colorOverlayEnabled = true,
                            colorOverlayFillType = FillType.GRADIENT,
                            colorOverlayGradient = captured,
                            colorOverlay = firstStop ?: cur.colorOverlay
                        )
                        else -> cur
                    }
                }
            }
        }
        JsonPresetCodec.saveCustomGradient(context, captured)
}
