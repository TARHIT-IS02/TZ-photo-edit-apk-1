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

internal fun ToolPanelHost.buildPerspectiveToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val en = when (sel) {
        is TextLayer -> sel.perspectiveEnabled
        is ShapeLayer -> sel.perspectiveEnabled
        is ImageLayer -> sel.perspectiveEnabled
        else -> return true
    }
    val defaultPerspPts = listOf(
        DrawPoint(0f, 0f),
        DrawPoint(1f, 0f),
        DrawPoint(1f, 1f),
        DrawPoint(0f, 1f)
    )
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateTargetLayersLive { cur ->
                when (cur) {
                    is TextLayer -> cur.copy(perspectiveEnabled = false, perspectivePoints = defaultPerspPts)
                    is ShapeLayer -> cur.copy(perspectiveEnabled = false, perspectivePoints = defaultPerspPts)
                    is ImageLayer -> cur.copy(perspectiveEnabled = false, perspectivePoints = defaultPerspPts)
                    else -> cur
                }
            }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, en) { checked ->
            updateTargetLayersLive { cur ->
                when (cur) {
                    is TextLayer -> cur.copy(perspectiveEnabled = checked)
                    is ShapeLayer -> cur.copy(perspectiveEnabled = checked)
                    is ImageLayer -> cur.copy(perspectiveEnabled = checked)
                    else -> cur
                }
            }
        }
        addPillButtonRow(
            content,
            listOf(
                "Reset Corners" to {
                    updateTargetLayersLive { cur ->
                        when (cur) {
                            is TextLayer -> cur.copy(perspectiveEnabled = false, perspectivePoints = defaultPerspPts)
                            is ShapeLayer -> cur.copy(perspectiveEnabled = false, perspectivePoints = defaultPerspPts)
                            is ImageLayer -> cur.copy(perspectiveEnabled = false, perspectivePoints = defaultPerspPts)
                            else -> cur
                        }
                    }
                    refreshActiveTool()
                }
            )
        )
    }
    return true
}
