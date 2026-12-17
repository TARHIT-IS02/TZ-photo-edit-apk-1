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

internal fun ToolPanelHost.buildGlobalEyedropperToolUi(body: LinearLayout): Boolean {
    val isBgEyedropper = (getTargetLayers().isEmpty() && getSelectedLayer() == null)
    val refLayer = if (isBgEyedropper) null else (getTargetLayers().firstOrNull() ?: getSelectedLayer())
    val allowGradTransfer = !isBgEyedropper && EyedropperStateLogic.supportsGradientTransfer(refLayer)
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            if (isBgEyedropper) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = EyedropperStateLogic.disableBackgroundColor(ab.background))
                })
            } else {
                updateTargetLayersLive { cur ->
                    EyedropperStateLogic.disableLayerColor(cur)
                }
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val enabledHint = when {
            isBgEyedropper -> "Drag canvas to pick and apply background color"
            allowGradTransfer -> "Drag onto shape/text to copy gradient or color"
            else -> "Drag canvas to pick color (tap Apply / ✓ to commit)"
        }

        fun applyPickedStyleToTarget(style: EyedropperStateLogic.SampledStyle) {
            if (isBgEyedropper) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = EyedropperStateLogic.applyPickedColorToBackground(ab.background, style.color))
                })
            } else {
                updateTargetLayersLive { cur ->
                    if (allowGradTransfer) {
                        EyedropperStateLogic.applyPickedStyleToLayer(cur, style)
                    } else {
                        EyedropperStateLogic.applyPickedColorToLayer(cur, style.color)
                    }
                }
            }
        }

        fun disableAppliedColor() {
            if (isBgEyedropper) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = EyedropperStateLogic.disableBackgroundColor(ab.background))
                })
            } else {
                updateTargetLayersLive { cur ->
                    EyedropperStateLogic.disableLayerColor(cur)
                }
            }
        }

        val initEnabled = EyedropperStateLogic.isTargetColorEnabled(
            isBackground = isBgEyedropper,
            background = getProject().activeArtboard().background,
            layer = refLayer
        )
        val targetInitialColor = EyedropperStateLogic.initialTargetColor(
            isBackground = isBgEyedropper,
            background = getProject().activeArtboard().background,
            layer = refLayer,
            fallbackColor = lastEyedropperColor
        )
        val targetInitialGrad = if (allowGradTransfer) EyedropperStateLogic.initialTargetGradient(refLayer) else null
        lastEyedropperColor = targetInitialColor
        var currentPickedStyle = EyedropperStateLogic.SampledStyle(targetInitialColor, targetInitialGrad)
        var userPickedInSession = false

        val enableRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            )
            setPadding(dp(2), 0, dp(2), 0)
        }
        val tvEnLabel = TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        }
        var dotStyleRef: EyedropperStateLogic.SampledStyle = currentPickedStyle
        var dotStrokeWidthDp = 1
        val previewDot = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG)
            private val s = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                val sw = dp(dotStrokeWidthDp).toFloat()
                val inset = sw * 0.6f
                val corner = dp(9).toFloat()
                val grad = if (allowGradTransfer) dotStyleRef.gradient else null
                if (grad != null && grad.stops.isNotEmpty()) {
                    p.shader = ShapePathBuilder.createShader(grad, inset, inset, width - inset * 2f, height - inset * 2f)
                } else {
                    p.shader = null
                    p.color = dotStyleRef.color
                }
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, p)
                p.shader = null
                s.strokeWidth = sw
                s.color = ThemeManager.borderColor(d)
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, s)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(10) }
        }

        fun formatStyleStatus(style: EyedropperStateLogic.SampledStyle, suffix: String): String {
            val g = if (allowGradTransfer) style.gradient else null
            return if (g != null) {
                "Gradient (${g.stops.size} stops)  •  $suffix"
            } else {
                "${PixelLoupeDrawer.formatHexRgb(style.color)}  •  $suffix"
            }
        }

        val tvHint = TextView(context).apply {
            text = if (initEnabled) {
                formatStyleStatus(currentPickedStyle, "Applied")
            } else {
                enabledHint
            }
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        lateinit var swEnable: SwitchMaterial
        val btnApplyPick = TextView(context).apply {
            text = "Apply"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9"))
                setStroke(dp(1), if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                if (swEnable.isChecked) {
                    applyPickedStyleToTarget(currentPickedStyle)
                } else {
                    disableAppliedColor()
                }
                commitCurrentTool()
            }
        }
        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false))
                setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
                cornerRadius = dp(12).toFloat()
            }
            visibility = View.VISIBLE
            alpha = if (initEnabled) 1f else 0.58f
            addView(previewDot)
            addView(tvHint)
            addView(btnApplyPick)
        }

        canvasStage.toolMode = if (initEnabled) {
            CanvasStageView.StageToolMode.EYEDROPPER
        } else {
            CanvasStageView.StageToolMode.NORMAL
        }
        swEnable = SwitchMaterial(context).apply {
            isChecked = initEnabled
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(28)
            )
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                controlsRow.visibility = View.VISIBLE
                controlsRow.alpha = if (checked) 1f else 0.58f
                if (checked) {
                    canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                    tvHint.text = if (userPickedInSession || initEnabled) {
                        formatStyleStatus(currentPickedStyle, "Applied")
                    } else {
                        enabledHint
                    }
                    applyPickedStyleToTarget(currentPickedStyle)
                } else {
                    canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
                    disableAppliedColor()
                }
            }
        }
        val proj = getProject()
        val pw = proj.width.coerceAtLeast(1)
        val ph = proj.height.coerceAtLeast(1)
        val (initX, initY) = canvasStage.getEyedropperCoords()
        var curX = initX.roundToInt().coerceIn(0, pw)
        var curY = initY.roundToInt().coerceIn(0, ph)

        val slidersCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
            alpha = if (initEnabled) 1f else 0.58f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        var syncFromCanvas = false
        val xCtrl = addPixelLabSlider(slidersCol, "X Position", 0, pw, curX, { "${it}px" }) { v ->
            if (syncFromCanvas) return@addPixelLabSlider
            curX = v
            userPickedInSession = true
            var latestStyle: EyedropperStateLogic.SampledStyle? = null
            val prevCb = canvasStage.onEyedropperStyleSampled
            canvasStage.onEyedropperStyleSampled = { st -> latestStyle = st }
            val picked = canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = true)
            canvasStage.onEyedropperStyleSampled = prevCb
            val resolved = (if (allowGradTransfer) latestStyle else null) ?: EyedropperStateLogic.SampledStyle(picked, null)
            currentPickedStyle = resolved
            lastEyedropperColor = resolved.color
            dotStyleRef = resolved
            dotStrokeWidthDp = 2
            previewDot.invalidate()
            tvHint.text = formatStyleStatus(resolved, "($curX, $curY)")
            applyPickedStyleToTarget(resolved)
        }
        val yCtrl = addPixelLabSlider(slidersCol, "Y Position", 0, ph, curY, { "${it}px" }) { v ->
            if (syncFromCanvas) return@addPixelLabSlider
            curY = v
            userPickedInSession = true
            var latestStyle: EyedropperStateLogic.SampledStyle? = null
            val prevCb = canvasStage.onEyedropperStyleSampled
            canvasStage.onEyedropperStyleSampled = { st -> latestStyle = st }
            val picked = canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = true)
            canvasStage.onEyedropperStyleSampled = prevCb
            val resolved = (if (allowGradTransfer) latestStyle else null) ?: EyedropperStateLogic.SampledStyle(picked, null)
            currentPickedStyle = resolved
            lastEyedropperColor = resolved.color
            dotStyleRef = resolved
            dotStrokeWidthDp = 2
            previewDot.invalidate()
            tvHint.text = formatStyleStatus(resolved, "($curX, $curY)")
            applyPickedStyleToTarget(resolved)
        }

        enableRow.addView(tvEnLabel)
        enableRow.addView(swEnable)
        pinHeaderRow(left, enableRow)
        left.addView(controlsRow)
        left.addView(slidersCol)

        canvasStage.onEyedropperSampled = { px, py, _ ->
            curX = px.roundToInt().coerceIn(0, pw)
            curY = py.roundToInt().coerceIn(0, ph)
            syncFromCanvas = true
            xCtrl.setValue(curX)
            yCtrl.setValue(curY)
            syncFromCanvas = false
        }
        canvasStage.onEyedropperStyleSampled = { pickedStyle ->
            val effectiveStyle = if (allowGradTransfer) pickedStyle else EyedropperStateLogic.SampledStyle(pickedStyle.color, null)
            userPickedInSession = true
            currentPickedStyle = effectiveStyle
            lastEyedropperColor = effectiveStyle.color
            if (!swEnable.isChecked) swEnable.isChecked = true
            slidersCol.alpha = 1f
            dotStyleRef = effectiveStyle
            dotStrokeWidthDp = 2
            previewDot.invalidate()
            tvHint.text = formatStyleStatus(effectiveStyle, "($curX, $curY)")
            applyPickedStyleToTarget(effectiveStyle)
        }
        canvasStage.onEyedropperStyleCommit = { pickedStyle ->
            val effectiveStyle = if (allowGradTransfer) pickedStyle else EyedropperStateLogic.SampledStyle(pickedStyle.color, null)
            userPickedInSession = true
            currentPickedStyle = effectiveStyle
            lastEyedropperColor = effectiveStyle.color
            if (!swEnable.isChecked) swEnable.isChecked = true
            slidersCol.alpha = 1f
            dotStyleRef = effectiveStyle
            dotStrokeWidthDp = 2
            previewDot.invalidate()
            tvHint.text = formatStyleStatus(effectiveStyle, "Applied")
            applyPickedStyleToTarget(effectiveStyle)
        }
    }
    return true
}

internal fun ToolPanelHost.buildScopedEyedropperToolUi(toolId: String, body: LinearLayout, sel: CanvasLayer?): Boolean {
    val isBgMode = toolId == "bg_eyedropper"
    val isImageOnly = toolId == "img_eyedropper_pos"
    val refLayer = when {
        isBgMode -> null
        isImageOnly -> (getTargetLayers().firstOrNull { it is ImageLayer } ?: sel) as? ImageLayer ?: return true
        else -> getTargetLayers().firstOrNull() ?: sel ?: return true
    }
    val allowGradTransfer = !isBgMode && !isImageOnly && EyedropperStateLogic.supportsGradientTransfer(refLayer)

    fun applyStyleToTarget(style: EyedropperStateLogic.SampledStyle) {
        if (isBgMode) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = EyedropperStateLogic.applyPickedColorToBackground(ab.background, style.color))
            })
        } else {
            updateTargetLayersLive { cur ->
                if (isImageOnly && cur !is ImageLayer) {
                    cur
                } else if (allowGradTransfer) {
                    EyedropperStateLogic.applyPickedStyleToLayer(cur, style)
                } else {
                    EyedropperStateLogic.applyPickedColorToLayer(cur, style.color)
                }
            }
        }
    }

    fun disableTargetColor() {
        if (isBgMode) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = EyedropperStateLogic.disableBackgroundColor(ab.background))
            })
        } else {
            updateTargetLayersLive { cur ->
                if (isImageOnly && cur !is ImageLayer) cur
                else EyedropperStateLogic.disableLayerColor(cur)
            }
        }
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            val proj = getProject()
            canvasStage.setEyedropperPositionAndSample(
                proj.width * 0.5f,
                proj.height * 0.5f,
                notifyCallbacks = false
            )
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            disableTargetColor()
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val proj = getProject()
        val pw = proj.width.coerceAtLeast(1)
        val ph = proj.height.coerceAtLeast(1)
        val (initX, initY) = canvasStage.getEyedropperCoords()
        var curX = initX.roundToInt().coerceIn(0, pw)
        var curY = initY.roundToInt().coerceIn(0, ph)
        val initEnabled = EyedropperStateLogic.isTargetColorEnabled(
            isBackground = isBgMode,
            background = proj.activeArtboard().background,
            layer = refLayer
        )
        var sampledStyle = EyedropperStateLogic.SampledStyle(
            color = EyedropperStateLogic.initialTargetColor(
                isBackground = isBgMode,
                background = proj.activeArtboard().background,
                layer = refLayer,
                fallbackColor = lastEyedropperColor
            ),
            gradient = if (allowGradTransfer) EyedropperStateLogic.initialTargetGradient(refLayer) else null
        )
        var hasPickedInSession = false

        fun applyImageOrShapeStyle(style: EyedropperStateLogic.SampledStyle) = applyStyleToTarget(style)
        fun disableImageColor() = disableTargetColor()

        val enableRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            )
            setPadding(dp(2), 0, dp(2), 0)
        }
        enableRow.addView(TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        })

        val controlsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
            alpha = if (initEnabled) 1f else 0.58f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(6) }
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false))
                setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
                cornerRadius = dp(12).toFloat()
            }
        }
        var dotStyleRef: EyedropperStateLogic.SampledStyle = sampledStyle
        val previewDot = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG)
            private val s = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                val sw = dp(1).toFloat()
                val inset = sw * 0.6f
                val corner = dp(9).toFloat()
                val grad = if (allowGradTransfer) dotStyleRef.gradient else null
                if (grad != null && grad.stops.isNotEmpty()) {
                    p.shader = ShapePathBuilder.createShader(grad, inset, inset, width - inset * 2f, height - inset * 2f)
                } else {
                    p.shader = null
                    p.color = dotStyleRef.color
                }
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, p)
                p.shader = null
                s.strokeWidth = sw
                s.color = ThemeManager.borderColor(d)
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, s)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginEnd = dp(10) }
        }
        fun formatInfo(style: EyedropperStateLogic.SampledStyle, xPx: Int, yPx: Int): String {
            val g = if (allowGradTransfer) style.gradient else null
            return if (g != null) {
                "Gradient (${g.stops.size} stops)  •  ($xPx, $yPx)"
            } else {
                "${PixelLoupeDrawer.formatHexRgb(style.color)}  •  ($xPx, $yPx)"
            }
        }
        val tvInfo = TextView(context).apply {
            text = formatInfo(sampledStyle, curX, curY)
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        }
        lateinit var swEnable: SwitchMaterial
        val btnApplyNow = TextView(context).apply {
            text = "Apply"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9"))
                setStroke(dp(1), if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(14), dp(7), dp(14), dp(7))
            setOnClickListener {
                if (swEnable.isChecked) {
                    applyImageOrShapeStyle(sampledStyle)
                } else {
                    disableImageColor()
                }
                commitCurrentTool()
            }
        }
        topRow.addView(previewDot)
        topRow.addView(tvInfo)
        topRow.addView(btnApplyNow)
        controlsCol.addView(topRow)

        fun refreshPreviewUi(style: EyedropperStateLogic.SampledStyle, xPx: Int, yPx: Int) {
            val effectiveStyle = if (allowGradTransfer) style else EyedropperStateLogic.SampledStyle(style.color, null)
            sampledStyle = effectiveStyle
            lastEyedropperColor = effectiveStyle.color
            dotStyleRef = effectiveStyle
            previewDot.invalidate()
            tvInfo.text = formatInfo(effectiveStyle, xPx, yPx)
        }

        var syncFromCanvas = false
        val xCtrl = addPixelLabSlider(controlsCol, "X Position", 0, pw, curX, { "${it}px" }) { v ->
            if (syncFromCanvas) return@addPixelLabSlider
            curX = v
            hasPickedInSession = true
            var latestStyle: EyedropperStateLogic.SampledStyle? = null
            val prevCb = canvasStage.onEyedropperStyleSampled
            canvasStage.onEyedropperStyleSampled = { st -> latestStyle = st }
            val picked = canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = true)
            canvasStage.onEyedropperStyleSampled = prevCb
            val resolved = (if (allowGradTransfer) latestStyle else null) ?: EyedropperStateLogic.SampledStyle(picked, null)
            refreshPreviewUi(resolved, curX, curY)
            applyImageOrShapeStyle(resolved)
        }
        val yCtrl = addPixelLabSlider(controlsCol, "Y Position", 0, ph, curY, { "${it}px" }) { v ->
            if (syncFromCanvas) return@addPixelLabSlider
            curY = v
            hasPickedInSession = true
            var latestStyle: EyedropperStateLogic.SampledStyle? = null
            val prevCb = canvasStage.onEyedropperStyleSampled
            canvasStage.onEyedropperStyleSampled = { st -> latestStyle = st }
            val picked = canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = true)
            canvasStage.onEyedropperStyleSampled = prevCb
            val resolved = (if (allowGradTransfer) latestStyle else null) ?: EyedropperStateLogic.SampledStyle(picked, null)
            refreshPreviewUi(resolved, curX, curY)
            applyImageOrShapeStyle(resolved)
        }

        canvasStage.toolMode = if (initEnabled) {
            CanvasStageView.StageToolMode.EYEDROPPER
        } else {
            CanvasStageView.StageToolMode.NORMAL
        }
        if (initEnabled) {
            canvasStage.setEyedropperPositionAndSample(curX.toFloat(), curY.toFloat(), notifyCallbacks = false)
        }
        swEnable = SwitchMaterial(context).apply {
            isChecked = initEnabled
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(28)
            )
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                controlsCol.visibility = View.VISIBLE
                controlsCol.alpha = if (checked) 1f else 0.58f
                if (checked) {
                    canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                    val picked = canvasStage.setEyedropperPositionAndSample(
                        curX.toFloat(),
                        curY.toFloat(),
                        notifyCallbacks = false
                    )
                    val displayStyle = if (hasPickedInSession) {
                        EyedropperStateLogic.SampledStyle(picked, if (allowGradTransfer) sampledStyle.gradient else null)
                    } else {
                        sampledStyle
                    }
                    refreshPreviewUi(displayStyle, curX, curY)
                    applyImageOrShapeStyle(displayStyle)
                } else {
                    canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
                    disableImageColor()
                }
            }
        }
        enableRow.addView(swEnable)
        pinHeaderRow(left, enableRow)
        left.addView(controlsCol)

        canvasStage.onEyedropperSampled = { px, py, picked ->
            curX = px.roundToInt().coerceIn(0, pw)
            curY = py.roundToInt().coerceIn(0, ph)
            hasPickedInSession = true
            if (!swEnable.isChecked) swEnable.isChecked = true
            syncFromCanvas = true
            xCtrl.setValue(curX)
            yCtrl.setValue(curY)
            syncFromCanvas = false
            if (!allowGradTransfer) {
                val solid = EyedropperStateLogic.SampledStyle(picked, null)
                refreshPreviewUi(solid, curX, curY)
                applyImageOrShapeStyle(solid)
            }
        }
        canvasStage.onEyedropperStyleSampled = { st ->
            if (allowGradTransfer) {
                hasPickedInSession = true
                if (!swEnable.isChecked) swEnable.isChecked = true
                refreshPreviewUi(st, curX, curY)
                applyImageOrShapeStyle(st)
            }
        }
        canvasStage.onEyedropperCommit = { picked ->
            hasPickedInSession = true
            if (!swEnable.isChecked) swEnable.isChecked = true
            com.tzerone.tzphotoedit.model.JsonPresetCodec.saveCustomColor(context, picked)
            if (!allowGradTransfer) {
                val solid = EyedropperStateLogic.SampledStyle(picked, null)
                refreshPreviewUi(solid, curX, curY)
                applyImageOrShapeStyle(solid)
            }
        }
        canvasStage.onEyedropperStyleCommit = { st ->
            if (allowGradTransfer) {
                hasPickedInSession = true
                if (!swEnable.isChecked) swEnable.isChecked = true
                st.gradient?.let { grad ->
                    com.tzerone.tzphotoedit.model.JsonPresetCodec.saveCustomGradient(context, grad)
                }
                refreshPreviewUi(st, curX, curY)
                applyImageOrShapeStyle(st)
            }
        }
    }
    return true
}
