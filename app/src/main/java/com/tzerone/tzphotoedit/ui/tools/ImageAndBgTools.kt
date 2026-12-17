package com.tzerone.tzphotoedit.ui.tools

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedBackgroundPreset
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ToolPanelHost.populateImageAndBgTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    when (toolId) {
        "img_crop" -> {
            buildCropToolUi(body, isImageLayer = true)
            return true
        }

        "bg_crop" -> {
            buildCropToolUi(body, isImageLayer = false)
            return true
        }

        "img_filters" -> return buildImageFiltersToolUi(body, sel)
        "img_remove_color" -> return buildRemoveColorToolUi(body, sel)
        "bg_presets" -> return buildBgPresetsToolUi(body)
        "fx_vignette" -> return buildFxVignetteToolUi(body, proj)
        "fx_noise" -> return buildFxNoiseToolUi(body, proj)
        "fx_stripes" -> return buildFxStripesToolUi(body, proj)
        "fx_brightness" -> return buildFxBrightnessToolUi(body, proj)
        "fx_contrast" -> return buildFxContrastToolUi(body, proj)
        "fx_hue" -> return buildFxHueToolUi(body, proj)
        "fx_saturation" -> return buildFxSaturationToolUi(body, proj)
    }
    return false
}

