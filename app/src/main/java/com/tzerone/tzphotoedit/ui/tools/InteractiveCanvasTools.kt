package com.tzerone.tzphotoedit.ui.tools

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.WarpEngine
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MaskOverlayShape
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShapeMaskConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.ColorAndGradientDialogs
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateInteractiveCanvasTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?
): Boolean {
    when (toolId) {
        "layer_mask", "layer_masking" -> return buildLayerMaskToolUi(toolId, body, sel)
        "layer_perspective" -> return buildPerspectiveToolUi(body, sel)
        "bezier_edit" -> return buildBezierEditToolUi(body, sel)
        "shape_edit_points" -> return buildShapeEditPointsToolUi(body, sel)
        "img_eraser" -> return buildImageEraserToolUi(body, sel)
        "eyedropper" -> return buildGlobalEyedropperToolUi(body)
        "img_eyedropper_pos", "shape_eyedropper", "bg_eyedropper" -> return buildScopedEyedropperToolUi(toolId, body, sel)
        "draw", "draw_eraser" -> {
            buildDrawToolUi(body, isEraserMode = drawEraserMode)
            return true
        }

        "img_warp" -> {
            if (sel !is ImageLayer) return true
            buildWarpToolUi(body)
            return true
        }

        "img_auto_bg" -> {
            if (sel !is ImageLayer) return true
            buildAutoBgRemoverToolUi(body)
            return true
        }

        "img_cutout" -> {
            if (sel !is ImageLayer) return true
            buildCutoutToolUi(body)
            return true
        }

        "img_retouch" -> {
            if (sel !is ImageLayer) return true
            buildRetouchToolUi(body)
            return true
        }

        "img_retouch_opacity" -> {
            if (sel !is ImageLayer) return true
            buildPopupShell(
                body = body,
                onReset = {
                    canvasStage.retouchOpacity = 100
                    refreshActiveTool()
                }
            ) { left ->
                addPixelLabSlider(
                    parent = left,
                    label = "Retouch Opacity",
                    min = 1,
                    max = 100,
                    current = canvasStage.retouchOpacity.coerceIn(1, 100),
                    formatValue = { "$it%" }
                ) { v ->
                    canvasStage.retouchOpacity = v.coerceIn(1, 100)
                }
                addPillButtonRow(
                    left,
                    listOf(
                        "Open Retouch Brush" to {
                            retouchControlMode = "opacity"
                            openTool("img_retouch", "Retouch")
                        }
                    )
                )
            }
            return true
        }
    }
    return false
}

