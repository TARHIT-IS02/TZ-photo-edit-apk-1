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
import com.tzerone.tzphotoedit.engine.previewingShapeMaskLayerId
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

internal fun ToolPanelHost.buildLayerMaskToolUi(toolId: String, body: LinearLayout, sel: CanvasLayer?): Boolean {
    fun readShapeMask(layer: CanvasLayer?): ShapeMaskConfig? = when (layer) {
        is TextLayer -> layer.shapeMask
        is ShapeLayer -> layer.shapeMask
        is ImageLayer -> layer.shapeMask
        else -> null
    }
    fun readPathMask(layer: CanvasLayer?): Pair<Boolean, Boolean>? = when (layer) {
        is TextLayer -> layer.maskEnabled to layer.maskInvert
        is ShapeLayer -> layer.maskEnabled to layer.maskInvert
        is ImageLayer -> layer.maskEnabled to layer.maskInvert
        else -> null
    }
    val initialShapeMask = readShapeMask(sel) ?: return true
    val initialPathMask = readPathMask(sel) ?: return true
    val targetId = sel?.id ?: return true
    var activeMode = if (toolId == "layer_mask" && initialPathMask.first && !initialShapeMask.enabled) {
        "path"
    } else {
        "shape"
    }
    var redPreviewActive = true

    fun syncCanvasMaskMode() {
        val curShape = readShapeMask(getSelectedLayer()) ?: initialShapeMask
        if (activeMode == "shape") {
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHAPE_MASK
            previewingShapeMaskLayerId =
                if (redPreviewActive && curShape.enabled) targetId else null
        } else {
            canvasStage.toolMode = CanvasStageView.StageToolMode.MASK
            previewingShapeMaskLayerId = null
        }
        canvasStage.invalidate()
    }

    fun applyShapeMask(transform: (ShapeMaskConfig) -> ShapeMaskConfig) {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> cur.copy(shapeMask = transform(cur.shapeMask))
                is ShapeLayer -> cur.copy(shapeMask = transform(cur.shapeMask))
                is ImageLayer -> cur.copy(shapeMask = transform(cur.shapeMask))
                else -> cur
            }
        }
        val latest = readShapeMask(getSelectedLayer())
        previewingShapeMaskLayerId =
            if (activeMode == "shape" && redPreviewActive && latest?.enabled == true) targetId else null
        canvasStage.invalidate()
    }

    fun shapeIcon(shape: MaskOverlayShape): Int = when (shape) {
        MaskOverlayShape.RECTANGLE -> R.drawable.ic_mask_rect
        MaskOverlayShape.SQUARE -> R.drawable.ic_mask_square
        MaskOverlayShape.CIRCLE -> R.drawable.ic_mask_circle
        MaskOverlayShape.OVAL -> R.drawable.ic_mask_oval
        MaskOverlayShape.TRIANGLE -> R.drawable.ic_mask_triangle
        MaskOverlayShape.DIAMOND -> R.drawable.ic_mask_diamond
        MaskOverlayShape.HEXAGON -> R.drawable.ic_mask_hexagon
        MaskOverlayShape.STAR -> R.drawable.ic_mask_star
        MaskOverlayShape.HEART -> R.drawable.ic_mask_heart
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            if (activeMode == "shape") {
                previewingShapeMaskLayerId = null
                applyShapeMask { ShapeMaskConfig() }
            } else {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(maskEnabled = false, maskInvert = false, maskPoints = emptyList())
                        is ShapeLayer -> cur.copy(maskEnabled = false, maskInvert = false, maskPoints = emptyList())
                        is ImageLayer -> cur.copy(maskEnabled = false, maskInvert = false, maskPoints = emptyList())
                        else -> cur
                    }
                }
            }
            refreshActiveTool()
        }
    ) { left ->
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }

        val shapePane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val pathPane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        lateinit var btnShapeTab: LinearLayout
        lateinit var btnPathTab: LinearLayout

        fun applyTabState() {
            val isShape = activeMode == "shape"
            styleProBoxyCard(btnShapeTab, isShape)
            styleProBoxyCard(btnPathTab, !isShape)
            shapePane.visibility = if (isShape) View.VISIBLE else View.GONE
            pathPane.visibility = if (isShape) View.GONE else View.VISIBLE
            syncCanvasMaskMode()
            refreshPanelScroll(left)
        }

        btnShapeTab = createProBoxyCard(
            iconRes = R.drawable.ic_marquee_rect,
            label = "Shape Mask",
            active = activeMode == "shape",
            widthDp = 0,
            heightDp = 56
        ) {
            if (activeMode != "shape") {
                activeMode = "shape"
                applyTabState()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                marginEnd = dp(4)
            }
        }

        btnPathTab = createProBoxyCard(
            iconRes = R.drawable.ic_polygon_lasso,
            label = "Path Mask",
            active = activeMode == "path",
            widthDp = 0,
            heightDp = 56
        ) {
            if (activeMode != "path") {
                activeMode = "path"
                applyTabState()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                marginStart = dp(4)
            }
        }

        tabRow.addView(btnShapeTab)
        tabRow.addView(btnPathTab)
        left.addView(tabRow)
        left.addView(shapePane)
        left.addView(pathPane)

        // --- Shape Mask pane ---
        val shapeContent = addEnabledSection(shapePane, initialShapeMask.enabled) { checked ->
            applyShapeMask { it.copy(enabled = checked) }
        }

        shapeContent.addView(TextView(context).apply {
            text = "Drag inside mask to move • Drag red corners to resize"
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(isDark()))
            setPadding(dp(4), dp(2), dp(4), dp(6))
        })

        val shapeHs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        bindScrollMemory("shape_mask_shapes", shapeHs)
        val shapeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(2), 0, dp(6))
        }
        val slidersBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        lateinit var rebuildSliders: () -> Unit

        val shapeCardMap = LinkedHashMap<MaskOverlayShape, LinearLayout>()
        fun syncShapeCards() {
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            for ((shape, card) in shapeCardMap) {
                styleProBoxyCard(card, cur.shape == shape)
            }
        }
        for (shape in MaskOverlayShape.values()) {
            val card = createProBoxyCard(
                iconRes = shapeIcon(shape),
                label = shape.label,
                active = initialShapeMask.shape == shape,
                widthDp = 76,
                heightDp = 68
            ) {
                applyShapeMask { it.copy(enabled = true, shape = shape) }
                syncShapeCards()
                rebuildSliders()
            }
            shapeCardMap[shape] = card
            shapeRow.addView(card)
        }

        lateinit var previewActionCard: LinearLayout
        lateinit var invertActionCard: LinearLayout
        fun syncActionCards() {
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            (previewActionCard.getChildAt(1) as? TextView)?.text =
                if (redPreviewActive) "Red Preview" else "Live Cutout"
            styleProBoxyCard(previewActionCard, redPreviewActive)
            (invertActionCard.getChildAt(1) as? TextView)?.text =
                if (cur.invert) "Inverted" else "Invert"
            styleProBoxyCard(invertActionCard, cur.invert)
        }

        previewActionCard = createProBoxyCard(
            iconRes = R.drawable.ic_eye,
            label = if (redPreviewActive) "Red Preview" else "Live Cutout",
            active = redPreviewActive,
            widthDp = 72,
            heightDp = 58
        ) {
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            redPreviewActive = !redPreviewActive
            previewingShapeMaskLayerId =
                if (activeMode == "shape" && redPreviewActive && cur.enabled) targetId else null
            canvasStage.invalidate()
            syncActionCards()
        }
        invertActionCard = createProBoxyCard(
            iconRes = R.drawable.ic_invert,
            label = if (initialShapeMask.invert) "Inverted" else "Invert",
            active = initialShapeMask.invert,
            widthDp = 78,
            heightDp = 66
        ) {
            applyShapeMask { it.copy(enabled = true, invert = !it.invert) }
            syncActionCards()
        }
        val centerActionCard = createProBoxyCard(
            iconRes = R.drawable.ic_fit_screen,
            label = "Center",
            active = false,
            widthDp = 76,
            heightDp = 66
        ) {
            applyShapeMask { it.copy(centerX = 0.5f, centerY = 0.5f, widthRatio = 0.72f, heightRatio = 0.72f) }
            rebuildSliders()
        }
        previewActionCard.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        invertActionCard.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        centerActionCard.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        actionRow.addView(previewActionCard)
        actionRow.addView(invertActionCard)
        actionRow.addView(centerActionCard)

        rebuildSliders = {
            slidersBox.removeAllViews()
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            if (cur.supportsCornerRadius()) {
                addPixelLabSlider(
                    parent = slidersBox,
                    label = "Corner Radius",
                    min = 0,
                    max = 100,
                    current = cur.cornerRadius.coerceIn(0, 100),
                    formatValue = { "$it%" }
                ) { v ->
                    applyShapeMask { it.copy(enabled = true, cornerRadius = v.coerceIn(0, 100)) }
                }
            }
            val isUniform = cur.shape == MaskOverlayShape.SQUARE || cur.shape == MaskOverlayShape.CIRCLE
            if (isUniform) {
                val sizePct = (kotlin.math.min(cur.widthRatio, cur.heightRatio) * 100f).roundToInt().coerceIn(8, 200)
                addPixelLabSlider(
                    parent = slidersBox,
                    label = "Size",
                    min = 8,
                    max = 200,
                    current = sizePct,
                    formatValue = { "$it%" }
                ) { v ->
                    val r = v / 100f
                    applyShapeMask { it.copy(enabled = true, widthRatio = r, heightRatio = r) }
                }
            } else {
                addPixelLabSlider(
                    parent = slidersBox,
                    label = "Width",
                    min = 8,
                    max = 200,
                    current = (cur.widthRatio * 100f).roundToInt().coerceIn(8, 200),
                    formatValue = { "$it%" }
                ) { v ->
                    applyShapeMask { it.copy(enabled = true, widthRatio = v / 100f) }
                }
                addPixelLabSlider(
                    parent = slidersBox,
                    label = "Height",
                    min = 8,
                    max = 200,
                    current = (cur.heightRatio * 100f).roundToInt().coerceIn(8, 200),
                    formatValue = { "$it%" }
                ) { v ->
                    applyShapeMask { it.copy(enabled = true, heightRatio = v / 100f) }
                }
            }
            addPixelLabSlider(
                parent = slidersBox,
                label = "Position X",
                min = -50,
                max = 150,
                current = (cur.centerX * 100f).roundToInt().coerceIn(-50, 150),
                formatValue = { "$it%" }
            ) { v ->
                applyShapeMask { it.copy(enabled = true, centerX = v / 100f) }
            }
            addPixelLabSlider(
                parent = slidersBox,
                label = "Position Y",
                min = -50,
                max = 150,
                current = (cur.centerY * 100f).roundToInt().coerceIn(-50, 150),
                formatValue = { "$it%" }
            ) { v ->
                applyShapeMask { it.copy(enabled = true, centerY = v / 100f) }
            }
            refreshPanelScroll(left)
        }

        rebuildSliders()
        shapeHs.addView(shapeRow)
        shapeContent.addView(shapeHs)
        shapeContent.addView(actionRow)
        shapeContent.addView(slidersBox)

        // --- Path Mask pane ---
        val pathContent = addEnabledSection(pathPane, initialPathMask.first) { checked ->
            updateTargetLayersLive { cur ->
                when (cur) {
                    is TextLayer -> cur.copy(maskEnabled = checked)
                    is ShapeLayer -> cur.copy(maskEnabled = checked)
                    is ImageLayer -> cur.copy(maskEnabled = checked)
                    else -> cur
                }
            }
        }
        pathContent.addView(TextView(context).apply {
            text = "Tap on canvas to place custom path mask points"
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(isDark()))
            setPadding(dp(4), dp(2), dp(4), dp(6))
        })

        val pathBtnWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun rebuildPathButtons() {
            pathBtnWrap.removeAllViews()
            val curInv = readPathMask(getSelectedLayer())?.second ?: initialPathMask.second
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            fun addPathBox(iconRes: Int, label: String, active: Boolean = false, onClick: () -> Unit) {
                val card = createProBoxyCard(
                    iconRes = iconRes,
                    label = label,
                    active = active,
                    widthDp = 72,
                    heightDp = 60,
                    onClick = onClick
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                        setMargins(dp(3), dp(2), dp(3), dp(2))
                    }
                }
                row.addView(card)
            }
            addPathBox(
                iconRes = if (curInv) R.drawable.ic_invert else R.drawable.ic_mask,
                label = if (curInv) "Mode: Out" else "Mode: In",
                active = curInv
            ) {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(maskInvert = !cur.maskInvert)
                        is ShapeLayer -> cur.copy(maskInvert = !cur.maskInvert)
                        is ImageLayer -> cur.copy(maskInvert = !cur.maskInvert)
                        else -> cur
                    }
                }
                rebuildPathButtons()
            }
            addPathBox(R.drawable.ic_undo, "Undo Point") {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(maskPoints = cur.maskPoints.dropLast(1))
                        is ShapeLayer -> cur.copy(maskPoints = cur.maskPoints.dropLast(1))
                        is ImageLayer -> cur.copy(maskPoints = cur.maskPoints.dropLast(1))
                        else -> cur
                    }
                }
            }
            addPathBox(R.drawable.ic_delete, "Clear Mask") {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(maskEnabled = false, maskPoints = emptyList())
                        is ShapeLayer -> cur.copy(maskEnabled = false, maskPoints = emptyList())
                        is ImageLayer -> cur.copy(maskEnabled = false, maskPoints = emptyList())
                        else -> cur
                    }
                }
                refreshActiveTool()
            }
            pathBtnWrap.addView(row)
        }
        rebuildPathButtons()
        pathContent.addView(pathBtnWrap)

        canvasStage.onShapeMaskChanged = {
            if (body.isAttachedToWindow) {
                previewingShapeMaskLayerId =
                    if (activeMode == "shape" && redPreviewActive && it.enabled) targetId else null
            }
        }

        applyTabState()
    }
    return true
}
