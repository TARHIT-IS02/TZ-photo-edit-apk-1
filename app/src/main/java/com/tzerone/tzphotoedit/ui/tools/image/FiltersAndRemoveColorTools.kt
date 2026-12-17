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

internal fun ToolPanelHost.buildImageFiltersToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val il = (getTargetLayers().firstOrNull { it is ImageLayer } ?: sel) as? ImageLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is ImageLayer) {
                    cur.copy(brightness = 0, contrast = 0, saturation = 0, hue = 0, details = 0, grain = 0)
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        addPixelLabSlider(left, "brightness", -100, 100, il.brightness, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(brightness = v) else cur }
        }
        addPixelLabSlider(left, "contrast", -80, 150, il.contrast, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(contrast = v) else cur }
        }
        addPixelLabSlider(left, "saturation", -100, 150, il.saturation, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(saturation = v) else cur }
        }
        addPixelLabSlider(left, "hue", -180, 180, il.hue, { "${it}°" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(hue = v) else cur }
        }
        addPixelLabSlider(left, "details", -100, 100, il.details, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(details = v) else cur }
        }
        addPixelLabSlider(left, "grain", 0, 100, il.grain, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(grain = v) else cur }
        }
    }
    return true
}

internal fun ToolPanelHost.buildRemoveColorToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val il = (getTargetLayers().firstOrNull { it is ImageLayer } ?: sel) as? ImageLayer ?: return true
    val d = isDark()
    var stopCanvasPickHook: (() -> Unit)? = null
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            stopCanvasPickHook?.invoke()
            updateTargetLayersLive { cur ->
                if (cur is ImageLayer) {
                    cur.copy(
                        removeColorEnabled = false,
                        removeColorTarget = Color.WHITE,
                        removeColorTolerance = 25,
                        removeColorSmoothEdges = 0,
                        removeColorAdditional = emptyList()
                    )
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        var selectedSlot = 0
        var pendingAddMode = false
        var canvasPicking = false

        lateinit var swEnable: SwitchMaterial
        lateinit var contentBox: LinearLayout
        lateinit var swatchRow: LinearLayout
        lateinit var pickingBanner: LinearLayout
        lateinit var tvPickStatus: TextView
        lateinit var pickLiveDot: View

        fun activePrimaryImage(): ImageLayer? =
            (getTargetLayers().firstOrNull { it is ImageLayer } ?: getSelectedLayer()) as? ImageLayer

        fun updatePickLiveDot(col: Int) {
            pickLiveDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(col)
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
        }

        fun currentTargets(layer: ImageLayer): List<Int> =
            listOf(layer.removeColorTarget) + layer.removeColorAdditional

        fun applyColorToSlot(pickedColor: Int) {
            val primary = activePrimaryImage() ?: return
            val addMode = pendingAddMode
            pendingAddMode = false
            val newSlotIndex = if (addMode) primary.removeColorAdditional.size + 1 else selectedSlot
            updateTargetLayersLive { layer ->
                if (layer !is ImageLayer) return@updateTargetLayersLive layer
                if (addMode) {
                    val nextExtra = layer.removeColorAdditional + pickedColor
                    layer.copy(removeColorEnabled = true, removeColorAdditional = nextExtra)
                } else if (selectedSlot <= 0) {
                    layer.copy(removeColorEnabled = true, removeColorTarget = pickedColor)
                } else {
                    val extraIdx = (selectedSlot - 1).coerceIn(0, (layer.removeColorAdditional.size - 1).coerceAtLeast(0))
                    if (layer.removeColorAdditional.isEmpty()) {
                        layer.copy(removeColorEnabled = true, removeColorTarget = pickedColor)
                    } else {
                        val nextExtra = layer.removeColorAdditional.toMutableList()
                        nextExtra[extraIdx] = pickedColor
                        layer.copy(removeColorEnabled = true, removeColorAdditional = nextExtra)
                    }
                }
            }
            selectedSlot = newSlotIndex
            if (!swEnable.isChecked) {
                swEnable.isChecked = true
            }
        }

        fun stopCanvasPick() {
            canvasPicking = false
            pendingAddMode = false
            if (canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER) {
                canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            }
            pickingBanner.visibility = View.GONE
        }
        stopCanvasPickHook = ::stopCanvasPick

        lateinit var renderSwatchesRef: () -> Unit

        fun startCanvasPick(isAddingNew: Boolean) {
            val cur = activePrimaryImage() ?: il
            val seedCol = currentTargets(cur).getOrNull(selectedSlot) ?: cur.removeColorTarget
            pendingAddMode = isAddingNew
            canvasPicking = true
            pickingBanner.visibility = View.VISIBLE
            updatePickLiveDot(seedCol)
            tvPickStatus.text = if (isAddingNew) {
                "Drag canvas to add erase color"
            } else {
                "Drag canvas to pick erase color"
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
            val (cx, cy) = canvasStage.getEyedropperCoords()
            canvasStage.setEyedropperPositionAndSample(cx, cy, notifyCallbacks = false)
        }

        fun renderSwatches() {
            swatchRow.removeAllViews()
            val cur = activePrimaryImage() ?: il
            val targets = currentTargets(cur)
            if (selectedSlot !in targets.indices) {
                selectedSlot = 0
            }

            // Eyedropper button to sample directly from canvas
            val btnEyedrop = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = ThemeManager.pillDrawable(context, d, active = canvasPicking, radiusDp = 8)
                setPadding(dp(9), dp(5), dp(9), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(32)
                ).apply { marginEnd = dp(6) }
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_eyedropper)
                    setColorFilter(ThemeManager.pillTextColor(d, canvasPicking))
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) }
                })
                addView(TextView(context).apply {
                    text = "Pick"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.pillTextColor(d, canvasPicking))
                })
                setOnClickListener {
                    if (canvasPicking) {
                        stopCanvasPick()
                    } else {
                        startCanvasPick(isAddingNew = false)
                    }
                    renderSwatches()
                }
            }
            swatchRow.addView(btnEyedrop)

            targets.forEachIndexed { idx, col ->
                val isSel = selectedSlot == idx
                val slotWrap = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        setMargins(dp(3), dp(1), dp(3), dp(1))
                    }
                }
                val dot = View(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(col)
                        setStroke(
                            dp(if (isSel) 3 else 1),
                            if (isSel) accentBlue() else Color.parseColor("#64748B")
                        )
                    }
                    setOnClickListener {
                        stopCanvasPick()
                        if (isSel) {
                            val prevSnapshot = getTargetLayers().filterIsInstance<ImageLayer>().associateBy { it.id }
                            if (prevSnapshot.isEmpty()) return@setOnClickListener
                            Dialogs.showColorPickerDialog(
                                context = context,
                                initialColor = col,
                                project = getProject(),
                                onLiveChange = { c ->
                                    selectedSlot = idx
                                    pendingAddMode = false
                                    applyColorToSlot(c)
                                },
                                onCancel = {
                                    updateTargetLayersLive { curLayer -> prevSnapshot[curLayer.id] ?: curLayer }
                                    renderSwatches()
                                }
                            ) { c ->
                                selectedSlot = idx
                                pendingAddMode = false
                                applyColorToSlot(c)
                                renderSwatches()
                            }
                        } else {
                            selectedSlot = idx
                            renderSwatches()
                        }
                    }
                }
                slotWrap.addView(dot)
                if (idx > 0 && isSel) {
                    val badge = TextView(context).apply {
                        text = "×"
                        textSize = 9.5f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(ThemeManager.dangerColor(d))
                        }
                        layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP or Gravity.END)
                        setOnClickListener {
                            stopCanvasPick()
                            val rmIdx = idx - 1
                            updateTargetLayersLive { curLayer ->
                                if (curLayer !is ImageLayer) return@updateTargetLayersLive curLayer
                                val nextExtra = curLayer.removeColorAdditional.toMutableList()
                                if (rmIdx in nextExtra.indices) {
                                    nextExtra.removeAt(rmIdx)
                                    curLayer.copy(removeColorAdditional = nextExtra)
                                } else curLayer
                            }
                            selectedSlot = (idx - 1).coerceAtLeast(0)
                            renderSwatches()
                        }
                    }
                    slotWrap.addView(badge)
                }
                swatchRow.addView(slotWrap)
            }

            // '+' action to add another color to erase
            val btnAddColor = TextView(context).apply {
                text = "+"
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textPrimary(d))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ThemeManager.cardElevatedBg(d))
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                    marginStart = dp(4)
                }
                setOnClickListener {
                    stopCanvasPick()
                    val prevSnapshot = getTargetLayers().filterIsInstance<ImageLayer>().associateBy { it.id }
                    val prevLayer = activePrimaryImage() ?: return@setOnClickListener
                    val baseExtra = prevLayer.removeColorAdditional
                    val seedColor = currentTargets(prevLayer).lastOrNull() ?: Color.WHITE
                    Dialogs.showColorPickerDialog(
                        context = context,
                        initialColor = seedColor,
                        project = getProject(),
                        onLiveChange = { c ->
                            selectedSlot = baseExtra.size + 1
                            updateTargetLayersLive { curLayer ->
                                if (curLayer is ImageLayer) {
                                    val orig = prevSnapshot[curLayer.id] ?: curLayer
                                    curLayer.copy(removeColorEnabled = true, removeColorAdditional = orig.removeColorAdditional + c)
                                } else curLayer
                            }
                        },
                        onCancel = {
                            selectedSlot = baseExtra.size
                            updateTargetLayersLive { curLayer -> prevSnapshot[curLayer.id] ?: curLayer }
                            renderSwatches()
                        }
                    ) { c ->
                        selectedSlot = baseExtra.size + 1
                        updateTargetLayersLive { curLayer ->
                            if (curLayer is ImageLayer) {
                                val orig = prevSnapshot[curLayer.id] ?: curLayer
                                curLayer.copy(removeColorEnabled = true, removeColorAdditional = orig.removeColorAdditional + c)
                            } else curLayer
                        }
                        if (!swEnable.isChecked) swEnable.isChecked = true
                        renderSwatches()
                    }
                }
            }
            swatchRow.addView(btnAddColor)
        }
        renderSwatchesRef = ::renderSwatches

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { bottomMargin = dp(4) }
            setPadding(dp(2), 0, dp(2), 0)
        }
        headerRow.addView(TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        })

        contentBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
            alpha = if (il.removeColorEnabled) 1f else 0.58f
        }

        swEnable = SwitchMaterial(context).apply {
            isChecked = il.removeColorEnabled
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
                contentBox.visibility = View.VISIBLE
                contentBox.alpha = if (checked) 1f else 0.58f
                if (!checked) {
                    stopCanvasPick()
                }
                updateTargetLayersLive { curLayer ->
                    if (curLayer is ImageLayer) curLayer.copy(removeColorEnabled = checked) else curLayer
                }
            }
        }
        headerRow.addView(swEnable)
        pinHeaderRow(left, headerRow)
        left.addView(contentBox)

        pickLiveDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                marginEnd = dp(6)
            }
        }
        updatePickLiveDot(il.removeColorTarget)
        tvPickStatus = TextView(context).apply {
            text = "Drag canvas to pick erase color"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCancelPick = TextView(context).apply {
            text = "Done"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.pillTextColor(d, active = false))
            background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            setOnClickListener {
                stopCanvasPick()
                renderSwatches()
            }
        }
        pickingBanner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(4), dp(2), dp(4), dp(4))
            addView(pickLiveDot)
            addView(tvPickStatus)
            addView(btnCancelPick)
        }
        contentBox.addView(pickingBanner)

        val hsSwatches = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        hsSwatches.addView(swatchRow)
        contentBox.addView(hsSwatches)

        addPixelLabSlider(contentBox, "tolerance", 1, 80, il.removeColorTolerance.coerceIn(1, 80), { "$it%" }) { v ->
            contentBox.alpha = 1f
            if (!swEnable.isChecked) swEnable.isChecked = true
            updateTargetLayersLive { curLayer ->
                if (curLayer is ImageLayer) curLayer.copy(removeColorEnabled = true, removeColorTolerance = v) else curLayer
            }
        }
        addPixelLabSlider(contentBox, "smooth edges", 0, 100, il.removeColorSmoothEdges.coerceIn(0, 100), { "$it%" }) { v ->
            contentBox.alpha = 1f
            if (!swEnable.isChecked) swEnable.isChecked = true
            updateTargetLayersLive { curLayer ->
                if (curLayer is ImageLayer) curLayer.copy(removeColorEnabled = true, removeColorSmoothEdges = v) else curLayer
            }
        }

        canvasStage.onEyedropperColor = { picked ->
            if (canvasPicking) {
                updatePickLiveDot(picked)
                tvPickStatus.text = "${PixelLoupeDrawer.formatHexRgb(picked)}  •  Release to erase"
            }
        }
        canvasStage.onEyedropperCommit = { picked ->
            if (canvasPicking) {
                applyColorToSlot(picked)
                stopCanvasPick()
                renderSwatchesRef()
            }
        }

        renderSwatches()
    }
    return true
}
