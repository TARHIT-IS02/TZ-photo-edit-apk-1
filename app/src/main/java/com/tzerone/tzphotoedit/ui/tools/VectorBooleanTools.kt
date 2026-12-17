package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.ShaperEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanOp
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.max
import kotlin.math.roundToInt

private fun resolveVectorTargets(
    proj: ProjectState,
    sel: CanvasLayer?,
    selectedIds: Set<String>
): List<CanvasLayer> {
    if (selectedIds.size >= 2) {
        val multi = proj.layers.filter { it.id in selectedIds && VectorBooleanEngine.isBooleanSupported(it) }
        if (multi.isNotEmpty()) return multi
    }
    if (sel != null && VectorBooleanEngine.isBooleanSupported(sel)) {
        return VectorBooleanEngine.findOverlappingGroupForLayer(proj, sel)
    }
    return emptyList()
}

internal fun ToolPanelHost.populateVectorBooleanAndArtboardTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    when (toolId) {
        "shape_boolean" -> {
            buildPopupShell(
                body = body,
                centerVertically = true,
                showActionCol = true,
                onReset = null
            ) { left ->
                val d = isDark()
                val targets = resolveVectorTargets(getProject(), getSelectedLayer(), getSelectedLayerIds())

                val tvStatus = TextView(context).apply {
                    text = if (targets.size >= 2) {
                        "${targets.size} layers ready (Pathfinder)"
                    } else {
                        "Overlap or multi-select 2+ layers"
                    }
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(0), dp(2), dp(8))
                }
                left.addView(tvStatus)

                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    setPadding(0, dp(2), 0, dp(2))
                }

                fun addBoolCard(iconRes: Int, label: String, onClick: () -> Unit) {
                    val card = createProBoxyCard(
                        iconRes = iconRes,
                        label = label,
                        active = false,
                        widthDp = 72,
                        heightDp = 64,
                        onClick = onClick
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                            setMargins(dp(4), dp(2), dp(4), dp(2))
                        }
                    }
                    row.addView(card)
                }

                fun runOp(op: VectorBooleanOp) {
                    val curProj = getProject()
                    val curTargets = resolveVectorTargets(curProj, getSelectedLayer(), getSelectedLayerIds())
                    if (curTargets.size < 2) {
                        Toast.makeText(
                            context,
                            "Select or overlap at least 2 layers",
                            Toast.LENGTH_SHORT
                        ).show()
                        return
                    }
                    val ids = curTargets.mapTo(LinkedHashSet()) { it.id }
                    val res = VectorBooleanEngine.executeBooleanOp(context, curProj, ids, op)
                    val newId = res?.second
                    if (res == null || newId == null) {
                        Toast.makeText(
                            context,
                            "No overlapping area to create ${op.label}",
                            Toast.LENGTH_SHORT
                        ).show()
                        return
                    }
                    updateProjectLive(res.first)
                    onSelectLayerIds(setOf(newId))
                    onRestoreSelection(newId)
                    Toast.makeText(context, "${op.label} applied (editable shape)", Toast.LENGTH_SHORT).show()
                    refreshActiveTool()
                }

                addBoolCard(R.drawable.ic_boolean_unite, "Unite") { runOp(VectorBooleanOp.UNITE) }
                addBoolCard(R.drawable.ic_boolean_subtract, "Subtract") { runOp(VectorBooleanOp.SUBTRACT) }
                addBoolCard(R.drawable.ic_boolean_intersect, "Intersect") { runOp(VectorBooleanOp.INTERSECT) }
                addBoolCard(R.drawable.ic_boolean_exclude, "Exclude") { runOp(VectorBooleanOp.EXCLUDE) }

                left.addView(row)
            }
            return true
        }


        "shape_shaper" -> {
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHAPER
            canvasStage.onShaperStrokeFinished = { pts ->
                val curProj = getProject()
                val res = ShaperEngine.executeShaperStroke(
                    context = context,
                    project = curProj,
                    rawPoints = pts,
                    defaultFillColor = canvasStage.shaperActiveFillColor
                )
                if (res != null) {
                    updateProjectLive(res.project)
                    if (res.selectedLayerIds.isNotEmpty()) {
                        onSelectLayerIds(res.selectedLayerIds)
                        onRestoreSelection(res.selectedLayerIds.first())
                    } else {
                        onSelectLayerIds(emptySet())
                        onRestoreSelection(null)
                    }
                    if (!res.isShapeCreation) {
                        Toast.makeText(context, res.statusMessage, Toast.LENGTH_SHORT).show()
                    }
                }
            }

            buildPopupShell(
                body = body,
                centerVertically = true,
                showActionCol = true,
                onReset = {
                    canvasStage.shaperActiveFillColor = Color.WHITE
                    refreshActiveTool()
                }
            ) { left ->
                val d = isDark()
                left.addView(TextView(context).apply {
                    text = "Draw freehand to create shapes"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(4), 0, dp(4), dp(6))
                })

                val hs = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                bindScrollMemory("shaper_cards", hs)

                val cardsRow = object : LinearLayout(context) {
                    override fun dispatchSetPressed(pressed: Boolean) {}
                }.apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isSoundEffectsEnabled = false
                    setPadding(0, dp(2), 0, dp(2))
                }

                // Boxy Fill Color card with live color swatch indicator
                val fillSwatchDot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                        bottomMargin = dp(5)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(canvasStage.shaperActiveFillColor)
                        setStroke(dp(2), ThemeManager.borderColor(d))
                    }
                }
                val fillColorCard = createProBoxyCard(
                    iconRes = R.drawable.ic_color_fill,
                    label = "Fill Color",
                    active = false,
                    widthDp = 78,
                    heightDp = 68
                ) {
                    Dialogs.showColorPickerDialog(
                        context = context,
                        initialColor = canvasStage.shaperActiveFillColor,
                        project = getProject(),
                        allowImportExport = false
                    ) { picked ->
                        canvasStage.shaperActiveFillColor = picked
                        (fillSwatchDot.background as? GradientDrawable)?.setColor(picked)
                    }
                }
                // Replace default icon view with live color swatch dot inside the boxy card
                fillColorCard.removeViewAt(0)
                fillColorCard.addView(fillSwatchDot, 0)
                cardsRow.addView(fillColorCard)

                // Structured boxy icon-cards for supported Shaper gestures
                val shapeGuideCards = listOf(
                    R.drawable.ic_mask_circle to "Circle",
                    R.drawable.ic_mask_square to "Square",
                    R.drawable.ic_mask_rect to "Rectangle",
                    R.drawable.ic_mask_triangle to "Triangle",
                    R.drawable.ic_mask_star to "Star"
                )
                val guideBgColor = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
                val guideStrokeColor = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
                for ((iconRes, label) in shapeGuideCards) {
                    val card = createProBoxyCard(
                        iconRes = iconRes,
                        label = label,
                        active = false,
                        widthDp = 74,
                        heightDp = 68
                    ) {}
                    card.setOnClickListener(null)
                    card.isClickable = false
                    card.isFocusable = false
                    card.isDuplicateParentStateEnabled = false
                    card.isSoundEffectsEnabled = false
                    card.background = GradientDrawable().apply {
                        setColor(guideBgColor)
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(1), guideStrokeColor)
                    }
                    cardsRow.addView(card)
                }

                hs.addView(cardsRow)
                left.addView(hs)
            }
            return true
        }

        "shape_builder" -> {
            val targets = resolveVectorTargets(proj, sel, getSelectedLayerIds())
            if (canvasStage.getShapeBuilderSession() == null) {
                if (targets.isEmpty() || !canvasStage.initShapeBuilder(targets)) {
                    Toast.makeText(
                        context,
                        "Select a closed shape or overlapping vector layers first",
                        Toast.LENGTH_SHORT
                    ).show()
                    cancelCurrentTool()
                    return true
                }
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHAPE_BUILDER

            buildPopupShell(
                body = body,
                centerVertically = true,
                showActionCol = true,
                onReset = null
            ) { left ->
                val d = isDark()
                val tvHint = TextView(context).apply {
                    text = "Tap or drag across regions to merge"
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(0), dp(2), dp(8))
                }
                left.addView(tvHint)

                val controlsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    setPadding(0, dp(2), 0, dp(2))
                }

                fun makeModeCard(
                    iconRes: Int,
                    label: String,
                    active: Boolean,
                    onClick: () -> Unit
                ): LinearLayout {
                    return createProBoxyCard(
                        iconRes = iconRes,
                        label = label,
                        active = active,
                        widthDp = 72,
                        heightDp = 64,
                        onClick = onClick
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                            setMargins(dp(4), dp(2), dp(4), dp(2))
                        }
                    }
                }

                lateinit var mergeBtn: LinearLayout
                lateinit var subBtn: LinearLayout
                lateinit var cutBtn: LinearLayout
                lateinit var colorSwatchView: View
                lateinit var colorBtn: LinearLayout

                fun syncSbUi() {
                    val mode = canvasStage.getShapeBuilderMode()
                    styleProBoxyCard(mergeBtn, mode == ShapeBuilderMode.MERGE)
                    styleProBoxyCard(subBtn, mode == ShapeBuilderMode.SUBTRACT)
                    styleProBoxyCard(cutBtn, mode == ShapeBuilderMode.CUT)
                    val curColor = canvasStage.getShapeBuilderColor()
                    colorSwatchView.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(curColor)
                        setStroke(dp(2), if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B"))
                    }
                    tvHint.text = when (mode) {
                        ShapeBuilderMode.MERGE -> "Tap or drag across regions to merge"
                        ShapeBuilderMode.SUBTRACT -> "Tap or drag regions to subtract"
                        ShapeBuilderMode.CUT -> "Drag between two points for a straight cut line"
                    }
                }

                mergeBtn = makeModeCard(R.drawable.ic_merge_layers, "Merge", true) {
                    canvasStage.setShapeBuilderMode(ShapeBuilderMode.MERGE)
                    syncSbUi()
                }
                subBtn = makeModeCard(R.drawable.ic_boolean_subtract, "Subtract", false) {
                    canvasStage.setShapeBuilderMode(ShapeBuilderMode.SUBTRACT)
                    syncSbUi()
                }
                cutBtn = makeModeCard(R.drawable.ic_cut_scissors, "Cut", false) {
                    canvasStage.setShapeBuilderCutStraight(true)
                    canvasStage.setShapeBuilderMode(ShapeBuilderMode.CUT)
                    syncSbUi()
                }
                colorSwatchView = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { bottomMargin = dp(5) }
                }
                colorBtn = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    isClickable = true
                    isFocusable = true
                    setPadding(dp(8), dp(9), dp(8), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                        setMargins(dp(4), dp(2), dp(4), dp(2))
                    }
                    addView(colorSwatchView)
                    addView(TextView(context).apply {
                        text = "Color"
                        textSize = 11.2f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        isSingleLine = true
                        includeFontPadding = false
                        setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
                    })
                    setOnClickListener {
                        com.tzerone.tzphotoedit.ui.Dialogs.showColorPickerDialog(
                            context = context,
                            initialColor = canvasStage.getShapeBuilderColor(),
                            project = getProject(),
                            onConfirm = { picked ->
                                canvasStage.setShapeBuilderColor(picked)
                                syncSbUi()
                            }
                        )
                    }
                }
                styleProBoxyCard(colorBtn, active = false)

                controlsRow.addView(mergeBtn)
                controlsRow.addView(subBtn)
                controlsRow.addView(cutBtn)
                controlsRow.addView(colorBtn)
                left.addView(controlsRow)

                canvasStage.onShapeBuilderStateChanged = {
                    left.post {
                        if (left.isAttachedToWindow) syncSbUi()
                    }
                }
                syncSbUi()
            }
            return true
        }

        "bg_select_artboard" -> {
            canvasStage.toolMode = CanvasStageView.StageToolMode.SELECT_ARTBOARD
            buildPopupShell(body, centerVertically = false) { left ->
                val d = isDark()
                val curProj = getProject()
                val artboards = curProj.effectiveArtboards()
                val activeAb = curProj.activeArtboard()

                fun makeBoxyOption(
                    label: String,
                    active: Boolean = false,
                    tintColor: Int = if (active) ThemeManager.pillTextColor(d, true) else accentBlue(),
                    borderColor: Int? = null,
                    iconRes: Int? = null,
                    customIcon: View? = null,
                    onClick: () -> Unit
                ): LinearLayout {
                    return LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = if (borderColor != null) {
                            GradientDrawable().apply {
                                setColor(ThemeManager.cardElevatedBg(d))
                                cornerRadius = dp(8).toFloat()
                                setStroke(dp(1), borderColor)
                            }
                        } else {
                            cardPillDrawable(active)
                        }
                        setPadding(dp(10), dp(7), dp(11), dp(7))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                        if (customIcon != null) {
                            addView(customIcon)
                        } else if (iconRes != null) {
                            addView(ImageView(context).apply {
                                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                                    marginEnd = dp(6)
                                }
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                setImageResource(iconRes)
                                setColorFilter(tintColor)
                            })
                        }
                        addView(TextView(context).apply {
                            text = label
                            textSize = 11.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(tintColor)
                            gravity = Gravity.CENTER
                            isSingleLine = true
                        })
                        setOnClickListener { onClick() }
                    }
                }

                fun makeProportionalFrameIcon(w: Int, h: Int, strokeColor: Int): View {
                    val safeW = max(1, w).toFloat()
                    val safeH = max(1, h).toFloat()
                    val maxPx = dp(15).toFloat()
                    val scale = maxPx / max(safeW, safeH)
                    val boxW = max(dp(7), (safeW * scale).roundToInt())
                    val boxH = max(dp(7), (safeH * scale).roundToInt())
                    val container = LinearLayout(context).apply {
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                            marginEnd = dp(6)
                        }
                    }
                    container.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(boxW, boxH)
                        background = GradientDrawable().apply {
                            setColor(0x00000000)
                            cornerRadius = dp(2).toFloat()
                            setStroke(dp(1.5f.roundToInt().coerceAtLeast(1)), strokeColor)
                        }
                    })
                    return container
                }

                // Row 1: Artboard selector boxy cards + Add button
                val abScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                bindScrollMemory("artboard_selector", abScroll)
                val abRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(4))
                }
                for (ab in artboards) {
                    val isSel = ab.id == activeAb.id
                    val fg = if (isSel) ThemeManager.pillTextColor(d, true) else accentBlue()
                    abRow.addView(
                        makeBoxyOption(
                            label = "${ab.name} (${ab.width}×${ab.height})",
                            active = isSel,
                            tintColor = fg,
                            customIcon = makeProportionalFrameIcon(ab.width, ab.height, fg)
                        ) {
                            canvasStage.suppressNextAutoFit = true
                            updateProjectLive(getProject().selectingArtboard(ab.id))
                            refreshActiveTool()
                        }
                    )
                }
                abRow.addView(
                    makeBoxyOption(
                        label = "Add Artboard",
                        active = false,
                        tintColor = ThemeManager.accentPrimary(d),
                        iconRes = R.drawable.ic_plus_simple
                    ) {
                        onOpenAddArtboardDialog()
                    }
                )
                val unlocked = canvasStage.artboardTransformUnlocked
                abRow.addView(
                    makeBoxyOption(
                        label = if (unlocked) "Move & Resize: ON" else "Move & Resize: OFF",
                        active = unlocked,
                        tintColor = if (unlocked) ThemeManager.pillTextColor(d, true) else ThemeManager.textSecondary(d),
                        iconRes = if (unlocked) R.drawable.ic_unlock else R.drawable.ic_lock
                    ) {
                        canvasStage.artboardTransformUnlocked = !canvasStage.artboardTransformUnlocked
                        refreshActiveTool()
                    }
                )
                abScroll.addView(abRow)
                left.addView(abScroll)

                // Row 2: Aspect ratio / size adjustments + Duplicate / Delete
                val ratioScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                bindScrollMemory("artboard_ratios", ratioScroll)
                val ratioRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(2), 0, dp(4))
                }

                fun addRatioBox(label: String, targetW: Int, targetH: Int, iconRes: Int? = null, useProportional: Boolean = false) {
                    val matches = activeAb.width == targetW && activeAb.height == targetH
                    val fg = if (matches) ThemeManager.pillTextColor(d, true) else accentBlue()
                    ratioRow.addView(
                        makeBoxyOption(
                            label = label,
                            active = matches,
                            tintColor = fg,
                            iconRes = if (useProportional) null else iconRes,
                            customIcon = if (useProportional) makeProportionalFrameIcon(targetW, targetH, fg) else null
                        ) {
                            updateProjectLive(getProject().resizingArtboard(activeAb.id, targetW, targetH))
                            canvasStage.fitToScreen()
                            refreshActiveTool()
                        }
                    )
                }

                val baseLong = max(activeAb.width, activeAb.height).coerceIn(1080, 1920)
                addRatioBox("1:1", 1080, 1080, R.drawable.ic_aspect_1_1)
                addRatioBox("4:5", 1080, 1350, useProportional = true)
                addRatioBox("16:9", 1920, 1080, R.drawable.ic_aspect_16_9)
                addRatioBox("9:16", 1080, 1920, R.drawable.ic_aspect_9_16)
                addRatioBox("3:4", (baseLong * 0.75f).roundToInt(), baseLong, R.drawable.ic_aspect_3_4)
                addRatioBox("4:3", baseLong, (baseLong * 0.75f).roundToInt(), R.drawable.ic_aspect_4_3)

                ratioRow.addView(
                    makeBoxyOption(
                        label = "Custom Size",
                        iconRes = R.drawable.ic_image_size
                    ) {
                        val cur = getProject().activeArtboard()
                        Dialogs.showImageSizeDialog(context, cur.width, cur.height) { nw, nh ->
                            updateProjectLive(getProject().resizingArtboard(cur.id, nw, nh))
                            canvasStage.fitToScreen()
                            refreshActiveTool()
                        }
                    }
                )

                ratioRow.addView(
                    makeBoxyOption(
                        label = "Duplicate",
                        iconRes = R.drawable.ic_copy
                    ) {
                        val cur = getProject()
                        val ab = cur.activeArtboard()
                        updateProjectLive(
                            cur.addingArtboard(
                                width = ab.width,
                                height = ab.height,
                                name = "${ab.name} Copy",
                                bg = ab.background
                            )
                        )
                        canvasStage.fitToScreen()
                        refreshActiveTool()
                    }
                )

                if (artboards.size > 1) {
                    val danger = ThemeManager.dangerColor(d)
                    ratioRow.addView(
                        makeBoxyOption(
                            label = "Delete",
                            tintColor = danger,
                            borderColor = danger,
                            iconRes = R.drawable.ic_delete
                        ) {
                            val cur = getProject()
                            val ab = cur.activeArtboard()
                            updateProjectLive(cur.deletingArtboard(ab.id))
                            canvasStage.fitToScreen()
                            refreshActiveTool()
                        }
                    )
                }

                ratioScroll.addView(ratioRow)
                left.addView(ratioScroll)

                left.addView(TextView(context).apply {
                    text = if (unlocked) {
                        "Unlocked: Drag artboard to move, or drag corners to resize with snap"
                    } else {
                        "Locked: Tap Move & Resize ON to move or resize artboard"
                    }
                    textSize = 11f
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(2), dp(2), 0)
                })
            }
            return true
        }
    }
    return false
}
