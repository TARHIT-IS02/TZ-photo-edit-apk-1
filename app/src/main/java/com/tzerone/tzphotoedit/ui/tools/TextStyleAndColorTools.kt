package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.AssetTextStyle
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ReflectionConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextBackgroundConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateTextStyleAndColorTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?
): Boolean {
    when (toolId) {
        "text_styles" -> return buildTextStylesPresetToolUi(body, sel)
        "text_size" -> return buildTextSizeToolUi(body, sel)
        "text_padding", "layer_padding" -> return buildPaddingToolUi(body, sel)
        "text_color", "shape_color" -> {
            openFillSheet(body, isBackground = false)
            return true
        }

        "bg_color" -> {
            openFillSheet(body, isBackground = true)
            return true
        }

        "text_style" -> return buildTextStyleToolUi(body, sel)
        "text_curve" -> return buildTextCurveToolUi(body, sel)
        "text_bg" -> return buildTextBgToolUi(body, sel)
        "text_align" -> return buildTextAlignToolUi(body, sel)
        "text_spacing" -> return buildTextSpacingToolUi(body, sel)
        "text_reflection", "img_reflection" -> return buildReflectionToolUi(body, sel)
        "text_texture", "shape_texture" -> return buildTextureToolUi(body, sel)
    }
    return false
}

