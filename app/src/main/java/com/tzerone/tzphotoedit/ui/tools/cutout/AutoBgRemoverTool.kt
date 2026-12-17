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
import com.tzerone.tzphotoedit.view.runAutoBgRemovalImpl
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildAutoBgRemoverToolUi(body: LinearLayout) {
    val d = isDark()
    val accent = tealColor()

    if (canvasStage.cutoutMode != CutoutEngine.CutoutMode.BRUSH_ERASE &&
        canvasStage.cutoutMode != CutoutEngine.CutoutMode.BRUSH_RESTORE
    ) {
        canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_ERASE
    }
    canvasStage.cutoutLiveBgRemoval = true
    canvasStage.setCutoutRubylithOverlay(true)

    var showRefineSliders = true

    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetCutout()
            canvasStage.cutoutLiveBgRemoval = true
            canvasStage.setCutoutRubylithOverlay(true)
            canvasStage.hideBrushCenterPreview()
            refreshActiveTool()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(8), dp(4))

        fun styleBoxBtn(btn: LinearLayout, active: Boolean, danger: Boolean = false) {
            val iv = btn.getChildAt(0) as? ImageView
            val tv = btn.getChildAt(1) as? TextView
            val activeCol = if (danger) Color.parseColor("#EF4444") else accent
            val fill = if (d) {
                if (active) Color.parseColor("#24242B") else Color.parseColor("#1A1A20")
            } else {
                if (active) ThemeManager.accentSoftBg(false) else ThemeManager.cardElevatedBg(false)
            }
            val strokeCol = when {
                active -> activeCol
                d -> Color.parseColor("#2E2E36")
                else -> ThemeManager.borderColor(false)
            }
            val fg = when {
                active && danger -> Color.parseColor("#F87171")
                active -> if (d) Color.WHITE else activeCol
                d -> Color.parseColor("#E5E7EB")
                else -> ThemeManager.textPrimary(false)
            }
            iv?.setColorFilter(fg)
            tv?.setTextColor(fg)
            btn.background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), strokeCol)
            }
        }

        fun makeBoxBtn(iconRes: Int, label: String, minWidthDp: Int = 72, onClick: () -> Unit): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    dp(maxOf(minWidthDp, 72)),
                    dp(64)
                ).apply {
                    marginEnd = dp(8)
                }
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                        bottomMargin = dp(4)
                    }
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    includeFontPadding = false
                })
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
        }

        val actionScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        lateinit var btnAutoRemove: LinearLayout
        lateinit var btnErase: LinearLayout
        lateinit var btnRestore: LinearLayout
        lateinit var btnMask: LinearLayout
        lateinit var btnInvert: LinearLayout
        lateinit var btnRefine: LinearLayout

        val sliderWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun syncButtons() {
            val running = canvasStage.isAutoBgRunning
            btnAutoRemove.isEnabled = !running
            btnAutoRemove.alpha = if (running) 0.55f else 1f
            (btnAutoRemove.getChildAt(1) as? TextView)?.text = if (running) "Working..." else "Auto Remove"
            styleBoxBtn(btnAutoRemove, running)
            styleBoxBtn(btnErase, !showRefineSliders && canvasStage.cutoutMode == CutoutEngine.CutoutMode.BRUSH_ERASE, danger = true)
            styleBoxBtn(btnRestore, !showRefineSliders && canvasStage.cutoutMode == CutoutEngine.CutoutMode.BRUSH_RESTORE)
            val maskOn = canvasStage.cutoutOverlayVisible
            (btnMask.getChildAt(1) as? TextView)?.text = if (maskOn) "Mask: ON" else "Mask: OFF"
            styleBoxBtn(btnMask, maskOn)
            styleBoxBtn(btnInvert, false)
            styleBoxBtn(btnRefine, showRefineSliders)
        }

        fun renderSliders() {
            sliderWrap.removeAllViews()
            if (!showRefineSliders) {
                addPixelLabSlider(
                    parent = sliderWrap,
                    label = "Brush Size",
                    min = 6,
                    max = 150,
                    current = canvasStage.cutoutBrushRadius.roundToInt().coerceIn(6, 150),
                    formatValue = { "${it}px" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    canvasStage.cutoutBrushRadius = v.toFloat()
                    cancelHideBrushPreview()
                    canvasStage.showBrushCenterPreview(v * 2f, "$v px")
                    scheduleHideBrushPreview()
                }
                addPixelLabSlider(
                    parent = sliderWrap,
                    label = "Hardness",
                    min = 10,
                    max = 100,
                    current = canvasStage.cutoutBrushHardness.coerceIn(10, 100),
                    formatValue = { "$it%" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    canvasStage.cutoutBrushHardness = v.coerceIn(10, 100)
                    cancelHideBrushPreview()
                    canvasStage.showBrushCenterPreview(canvasStage.cutoutBrushRadius * 2f, "Hardness $v%")
                    scheduleHideBrushPreview()
                }
            } else {
                addPixelLabSlider(
                    parent = sliderWrap,
                    label = "Feather",
                    min = 0,
                    max = 40,
                    current = canvasStage.cutoutFeather.coerceIn(0, 40),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(featherPx = v)
                }
                addPixelLabSlider(
                    parent = sliderWrap,
                    label = "Expand",
                    min = -25,
                    max = 25,
                    current = canvasStage.cutoutExpand.coerceIn(-25, 25),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(expandPx = v)
                }
                addPixelLabSlider(
                    parent = sliderWrap,
                    label = "Smooth",
                    min = 0,
                    max = 25,
                    current = canvasStage.cutoutSmooth.coerceIn(0, 25),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(smoothPx = v)
                }
                addPixelLabSlider(
                    parent = sliderWrap,
                    label = "Contrast",
                    min = 0,
                    max = 100,
                    current = canvasStage.cutoutContrast.coerceIn(0, 100),
                    formatValue = { "$it%" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(contrastPct = v)
                }
            }
        }

        fun triggerAutoDetect() {
            if (!canvasStage.hasCutoutSession()) {
                Toast.makeText(context, "Preparing image...", Toast.LENGTH_SHORT).show()
                return
            }
            if (canvasStage.isAutoBgRunning) return
            canvasStage.cutoutLiveBgRemoval = true
            canvasStage.setCutoutRubylithOverlay(true)
            canvasStage.cutoutOverlayVisible = true
            canvasStage.runAutoBgRemovalImpl(
                applyTransparentNow = true,
                onStart = {
                    syncButtons()
                    canvasStage.invalidate()
                },
                onComplete = { success, _ ->
                    if (!body.isAttachedToWindow) return@runAutoBgRemovalImpl
                    if (!success) {
                        Toast.makeText(context, "Subject detection failed — refine manually", Toast.LENGTH_SHORT).show()
                    }
                    if (success && canvasStage.cutoutFeather == 0 && canvasStage.cutoutSmooth == 0) {
                        canvasStage.updateCutoutModifiers(featherPx = 1, smoothPx = 1)
                        renderSliders()
                    }
                    syncButtons()
                }
            )
        }

        btnAutoRemove = makeBoxBtn(R.drawable.ic_auto_select, "Auto Remove", minWidthDp = 68) {
            triggerAutoDetect()
        }
        btnErase = makeBoxBtn(R.drawable.ic_eraser, "Erase", minWidthDp = 56) {
            canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_ERASE
            if (showRefineSliders) {
                showRefineSliders = false
                renderSliders()
            }
            syncButtons()
        }
        btnRestore = makeBoxBtn(R.drawable.ic_draw, "Restore", minWidthDp = 58) {
            canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_RESTORE
            if (showRefineSliders) {
                showRefineSliders = false
                renderSliders()
            }
            syncButtons()
        }
        btnMask = makeBoxBtn(R.drawable.ic_eye, "Mask: ON", minWidthDp = 62) {
            canvasStage.cutoutOverlayVisible = !canvasStage.cutoutOverlayVisible
            syncButtons()
        }
        btnInvert = makeBoxBtn(R.drawable.ic_invert, "Invert", minWidthDp = 54) {
            canvasStage.invertCutoutSelection()
            syncButtons()
        }
        btnRefine = makeBoxBtn(R.drawable.ic_effects, "Refine", minWidthDp = 56) {
            showRefineSliders = !showRefineSliders
            renderSliders()
            syncButtons()
        }


        actionRow.addView(btnAutoRemove)
        actionRow.addView(btnRefine)
        actionRow.addView(btnMask)
        actionRow.addView(btnInvert)
        actionRow.addView(btnErase)
        actionRow.addView(btnRestore)
        actionScroll.addView(actionRow)
        leftCol.addView(actionScroll)
        bindScrollMemory("auto_bg_actions", actionScroll)

        leftCol.addView(sliderWrap)
        syncButtons()
        renderSliders()

        val tryStartAutoDetect = {
            if (body.isAttachedToWindow &&
                canvasStage.hasCutoutSession() &&
                !canvasStage.hasCutoutImageChanges() &&
                !canvasStage.hasCutoutSelection() &&
                !canvasStage.isAutoBgRunning
            ) {
                triggerAutoDetect()
            }
        }
        if (canvasStage.hasCutoutSession()) {
            body.post { tryStartAutoDetect() }
        } else {
            canvasStage.onCutoutSessionReady = {
                tryStartAutoDetect()
            }
        }
    }
}
