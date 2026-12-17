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

internal fun ToolPanelHost.buildDrawToolUi(body: LinearLayout, isEraserMode: Boolean) {
    val brush = canvasStage.brushConfig
    val proj = getProject()
    brush.eraser = isEraserMode
    canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW

    buildPopupShell(
        body = body,
        centerVertically = isEraserMode,
        onReset = {
            canvasStage.clearPendingDrawing()
            canvasStage.hideBrushCenterPreview()
        }
    ) { left ->
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }

        val d = isDark()
        val cardBgCol = ThemeManager.cardBg(d)
        val borderCol = ThemeManager.borderColor(d)
        val txtPri = ThemeManager.textPrimary(d)

        val curPreset = BrushEngine.presetOf(brush.presetId)
        val previewTint = if (isEraserMode) Color.parseColor("#EF4444") else brush.color

        val modeBadge = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = if (isEraserMode) "Switch to Paint" else "Switch to Eraser"
            background = GradientDrawable().apply {
                setColor(if (isEraserMode) Color.parseColor("#EF4444") else ThemeManager.accentPrimary(d))
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), Color.argb(95, 255, 255, 255))
            }
            setPadding(dp(9), dp(5), dp(10), dp(5))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).apply {
                marginEnd = dp(6)
            }
            addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
                setImageResource(if (isEraserMode) R.drawable.ic_eraser else R.drawable.ic_draw)
                setColorFilter(Color.WHITE)
            })
            addView(TextView(context).apply {
                text = if (isEraserMode) "Eraser" else "Paint"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                isSingleLine = true
            })
            setOnClickListener {
                cancelHideBrushPreview()
                canvasStage.hideBrushCenterPreview()
                canvasStage.onEyedropperColor = null
                canvasStage.onEyedropperCommit = null
                drawEraserMode = !isEraserMode
                canvasStage.brushConfig.eraser = drawEraserMode
                canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                refreshActiveTool()
                animateBodyFade()
            }
        }
        topRow.addView(modeBadge)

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
            setImageBitmap(BrushEngine.drawBrushStrokePreview(dp(44), dp(22), curPreset, previewTint, brush.hardness))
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

        fun updatePaintVisuals() {
            val activePreset = BrushEngine.presetOf(brush.presetId)
            val pTint = if (isEraserMode) Color.parseColor("#EF4444") else brush.color
            ivPresetPreview.setImageBitmap(
                BrushEngine.drawBrushStrokePreview(dp(44), dp(22), activePreset, pTint, brush.hardness)
            )
            tvPresetName.text = activePreset.name
        }

        fun showLiveDrawPreview(label: String = "${brush.width.roundToInt()} px") {
            cancelHideBrushPreview()
            canvasStage.showBrushCenterPreview(brush.width, label)
            scheduleHideBrushPreview()
        }

        presetBtn.setOnClickListener {
            val activeTint = if (isEraserMode) Color.parseColor("#EF4444") else brush.color
            AdvanceDialogs.showBrushPickerDialog(context, brush.presetId, activeTint) { picked ->
                brush.presetId = picked.id
                brush.hardness = picked.defaultHardness
                brush.eraser = isEraserMode
                hardnessCtrl.setValue(picked.defaultHardness)
                canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                updatePaintVisuals()
            }
        }

        var syncSwatchesAction: (() -> Unit)? = null

        var syncColorSwatch: (() -> Unit)? = null
        if (!isEraserMode) {
            val btnColor = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) }
                ThemeManager.styleOutlineCircleView(this)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(brush.color)
                    setStroke(dp(2), if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B"))
                }
            }
            syncColorSwatch = {
                (btnColor.background as? GradientDrawable)?.setColor(brush.color)
                updatePaintVisuals()
                syncSwatchesAction?.invoke()
            }
            btnColor.setOnClickListener {
                val prevCol = brush.color
                ColorAndGradientDialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = proj,
                    onLiveChange = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                    },
                    onCancel = {
                        brush.color = prevCol
                        syncColorSwatch?.invoke()
                    }
                ) { c ->
                    brush.color = c
                    brush.eraser = false
                    syncColorSwatch?.invoke()
                }
            }
            topRow.addView(btnColor)

            val btnEye = android.widget.ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(6) }
                ThemeManager.styleOutlineCircleView(this)
                setImageResource(R.drawable.ic_eyedropper)
                setPadding(dp(7), dp(7), dp(7), dp(7))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            fun styleEyeBtn(eyeOn: Boolean) {
                btnEye.background = ThemeManager.circleButtonDrawable(context, d, eyeOn)
                btnEye.setColorFilter(if (eyeOn) tealColor() else txtPri)
            }
            styleEyeBtn(canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER)
            btnEye.setOnClickListener {
                if (canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER) {
                    canvasStage.onEyedropperColor = null
                    canvasStage.onEyedropperCommit = null
                    canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                    styleEyeBtn(false)
                } else {
                    canvasStage.onEyedropperColor = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                    }
                    canvasStage.onEyedropperCommit = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                        canvasStage.onEyedropperColor = null
                        canvasStage.onEyedropperCommit = null
                        canvasStage.toolMode = CanvasStageView.StageToolMode.DRAW
                        styleEyeBtn(false)
                    }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                    styleEyeBtn(true)
                }
            }
            topRow.addView(btnEye)
        }

        val btnUndo = TextView(context).apply {
            text = "Undo"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), borderCol)
            }
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34))
            setOnClickListener { canvasStage.undoPendingStroke() }
        }
        topRow.addView(btnUndo)
        left.addView(topRow)

        if (!isEraserMode) {
            addUnifiedColorSection(
                parent = left,
                sectionKey = "draw_color",
                showEnableToggle = false,
                title = "Paint Color",
                supportsGradient = false,
                currentColor = { brush.color },
                onPickColor = { c ->
                    brush.color = c
                    brush.eraser = false
                    syncColorSwatch?.invoke()
                },
                onProvideSwatchRefresher = { refresher ->
                    syncSwatchesAction = refresher
                }
            )
        }

        addPixelLabSlider(
            parent = left,
            label = "size",
            min = 1,
            max = 400,
            current = brush.width.roundToInt().coerceIn(1, 400),
            formatValue = { "${it}px" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.width = v.toFloat()
            showLiveDrawPreview()
        }
        hardnessCtrl = addPixelLabSlider(
            parent = left,
            label = "hardness",
            min = 0,
            max = 100,
            current = brush.hardness,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.hardness = v
            updatePaintVisuals()
            showLiveDrawPreview("Hardness $v%")
        }
        addPixelLabSlider(
            parent = left,
            label = "opacity",
            min = 1,
            max = 100,
            current = brush.opacity,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.opacity = v
            showLiveDrawPreview("Opacity $v%")
        }
        addPixelLabSlider(
            parent = left,
            label = "flow",
            min = 1,
            max = 100,
            current = brush.flow,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.flow = v
            showLiveDrawPreview("Flow $v%")
        }
    }
}
