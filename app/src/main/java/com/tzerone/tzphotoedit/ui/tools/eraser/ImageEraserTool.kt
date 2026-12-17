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

internal fun ToolPanelHost.buildImageEraserToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    if (sel !is ImageLayer) return true
    val eraserCfg = canvasStage.imageEraserConfig
    eraserCfg.eraser = true
    canvasStage.toolMode = CanvasStageView.StageToolMode.BITMAP_ERASER

    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = {
            (getSelectedLayer() as? ImageLayer)?.let {
                updateSelectedLayerLive(it.copy(eraserStrokes = emptyList()))
            }
            canvasStage.hideBrushCenterPreview()
        }
    ) { left ->
        val d = isDark()
        val cardBgCol = ThemeManager.cardBg(d)
        val borderCol = ThemeManager.borderColor(d)
        val txtPri = ThemeManager.textPrimary(d)
        val previewTint = Color.parseColor("#EF4444")
        val curPreset = BrushEngine.presetOf(eraserCfg.presetId)

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }

        val presetBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), borderCol)
            }
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                marginEnd = dp(6)
            }
        }
        val ivPresetPreview = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(22)).apply { marginEnd = dp(6) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(BrushEngine.drawBrushStrokePreview(dp(44), dp(22), curPreset, previewTint, eraserCfg.hardness))
        }
        val tvPresetName = TextView(context).apply {
            text = curPreset.name
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            isSingleLine = true
        }
        presetBtn.addView(ivPresetPreview)
        presetBtn.addView(tvPresetName)
        topRow.addView(presetBtn)

        lateinit var hardnessCtrl: SliderControl

        fun updateEraserVisuals() {
            val activePreset = BrushEngine.presetOf(eraserCfg.presetId)
            ivPresetPreview.setImageBitmap(
                BrushEngine.drawBrushStrokePreview(dp(44), dp(22), activePreset, previewTint, eraserCfg.hardness)
            )
            tvPresetName.text = activePreset.name
        }

        fun showLiveEraserPreview(label: String = "${eraserCfg.width.roundToInt()} px") {
            cancelHideBrushPreview()
            canvasStage.showBrushCenterPreview(eraserCfg.width, label)
            scheduleHideBrushPreview()
        }

        presetBtn.setOnClickListener {
            AdvanceDialogs.showBrushPickerDialog(context, eraserCfg.presetId, previewTint) { picked ->
                eraserCfg.presetId = picked.id
                eraserCfg.hardness = picked.defaultHardness
                eraserCfg.eraser = true
                hardnessCtrl.setValue(picked.defaultHardness)
                canvasStage.toolMode = CanvasStageView.StageToolMode.BITMAP_ERASER
                updateEraserVisuals()
            }
        }

        val btnUndo = TextView(context).apply {
            text = "Undo Erase"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), borderCol)
            }
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(6), dp(9), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(eraserStrokes = it.eraserStrokes.dropLast(1)))
                }
            }
        }
        topRow.addView(btnUndo)

        val btnReset = TextView(context).apply {
            text = "Reset"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.dangerColor(d))
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), borderCol)
            }
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(6), dp(9), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
            setOnClickListener {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(eraserStrokes = emptyList()))
                }
            }
        }
        topRow.addView(btnReset)
        left.addView(topRow)

        addPixelLabSlider(
            parent = left,
            label = "size",
            min = 1,
            max = 400,
            current = eraserCfg.width.roundToInt().coerceIn(1, 400),
            formatValue = { "${it}px" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.width = v.toFloat()
            showLiveEraserPreview()
        }
        hardnessCtrl = addPixelLabSlider(
            parent = left,
            label = "hardness",
            min = 0,
            max = 100,
            current = eraserCfg.hardness,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.hardness = v
            updateEraserVisuals()
            showLiveEraserPreview("Hardness $v%")
        }
        addPixelLabSlider(
            parent = left,
            label = "opacity",
            min = 1,
            max = 100,
            current = eraserCfg.opacity,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.opacity = v
            showLiveEraserPreview("Opacity $v%")
        }
        addPixelLabSlider(
            parent = left,
            label = "flow",
            min = 1,
            max = 100,
            current = eraserCfg.flow,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.flow = v
            showLiveEraserPreview("Flow $v%")
        }
    }
    return true
}
