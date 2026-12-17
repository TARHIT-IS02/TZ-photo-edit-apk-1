package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RadiusToolMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.ArrowHeadStyle
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateTransformAndArrangeTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    when (toolId) {
        "position" -> return buildPositionToolUi(body, sel)
        "rel_position" -> return buildRelPositionToolUi(body, sel)
        "rel_size" -> return buildRelSizeToolUi(body, sel, proj)
        "opacity" -> return buildOpacityToolUi(body, sel)
        "rotate" -> return buildRotateToolUi(body, sel)
        "3d_rotate" -> return buildThreeDRotateToolUi(body, sel)
        "layer_radius" -> {
            openRadiusSheet(body, isBackground = false)
            return true
        }

        "bg_radius" -> {
            openRadiusSheet(body, isBackground = true)
            return true
        }

        "pick_shape" -> return buildPickShapeToolUi(body, sel, proj)
        "arrow_edit" -> return buildArrowEditToolUi(body, sel)
    }
    return false
}

