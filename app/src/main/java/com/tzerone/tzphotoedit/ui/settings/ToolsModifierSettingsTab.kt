package com.tzerone.tzphotoedit.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.GridGuideMath
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SettingsBackupCodec
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun buildToolsModifierSettingsTab(
    ui: SettingsTabUiContext
): Pair<LinearLayout, () -> Unit> {
    val context = ui.context
    val callbacks = ui.callbacks
    val dp = ui.dp
    val makeSectionLabel = ui.makeSectionLabel
    val makeSectionCard = ui.makeSectionCard
    val addSwitchRow = ui.addSwitchRow
    val wrapInScrollPage = ui.wrapInScrollPage
    val makeActionButton = ui.makeActionButton
    val themeRefreshHooks = ui.themeRefreshHooks
    var tmCategory = SettingsDialogController.ToolCategory.FOOTER
    var tmSubEmpty = false
        fun currentToolArea(): ToolArea = when (tmCategory) {
            SettingsDialogController.ToolCategory.FOOTER -> ToolArea.FOOTER
            SettingsDialogController.ToolCategory.MAIN_TOOLS -> ToolArea.MAIN_TOOLS
            SettingsDialogController.ToolCategory.TEXT -> if (tmSubEmpty) ToolArea.TEXT_EMPTY else ToolArea.TEXT_SELECTED
            SettingsDialogController.ToolCategory.IMAGE -> if (tmSubEmpty) ToolArea.IMAGE_EMPTY else ToolArea.IMAGE_SELECTED
            SettingsDialogController.ToolCategory.SHAPES -> if (tmSubEmpty) ToolArea.SHAPES_EMPTY else ToolArea.SHAPES_SELECTED
            SettingsDialogController.ToolCategory.BACKGROUND -> ToolArea.BACKGROUND
            SettingsDialogController.ToolCategory.EFFECTS -> ToolArea.EFFECTS
        }

        val tmAdapter = ToolsModifierAdapter(context) {
            if (currentToolArea() == ToolArea.FOOTER) {
                val footerEntries = ToolsModifierStore.getTools(context, ToolArea.FOOTER).associateBy { it.id }
                val updated = AppSettingsStore.update(context) { s ->
                    s.copy(
                        footerShowTemplates = footerEntries["footer_themes"]?.visible ?: s.footerShowTemplates,
                        footerShowText = footerEntries["footer_text"]?.visible ?: s.footerShowText,
                        footerShowImage = footerEntries["footer_image"]?.visible ?: s.footerShowImage,
                        footerShowShapes = footerEntries["footer_shapes"]?.visible ?: s.footerShowShapes,
                        footerShowBg = footerEntries["footer_bg"]?.visible ?: s.footerShowBg,
                        footerShowEffectsTab = footerEntries["footer_effects"]?.visible ?: s.footerShowEffectsTab
                    )
                }
                callbacks.onSettingsChanged(updated)
            }
            callbacks.onToolsModifierChanged()
        }

        val pageToolsModifier = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = true
            clipToPadding = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }

        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val catRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        catScroll.addView(catRow)
        val catBtns = mutableMapOf<SettingsDialogController.ToolCategory, TextView>()
        val subRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val btnSubSelected = TextView(context)
        val btnSubEmpty = TextView(context)
        val tvDragHint = TextView(context).apply {
            text = "Hold (~0.5s) and drag any tool (or handle) directly to reorder."
            textSize = 11.5f
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }

        fun refreshToolsModifierList() {
            val d = ui.isDark()
            for ((cat, tv) in catBtns) {
                val active = cat == tmCategory
                tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 8)
                tv.setTextColor(ThemeManager.pillTextColor(d, active))
            }
            val showSub = tmCategory == SettingsDialogController.ToolCategory.TEXT || tmCategory == SettingsDialogController.ToolCategory.IMAGE || tmCategory == SettingsDialogController.ToolCategory.SHAPES
            subRow.visibility = if (showSub) View.VISIBLE else View.GONE
            if (showSub) {
                btnSubSelected.background = ThemeManager.pillDrawable(context, d, active = !tmSubEmpty, radiusDp = 8)
                btnSubSelected.setTextColor(ThemeManager.pillTextColor(d, !tmSubEmpty))
                btnSubEmpty.background = ThemeManager.pillDrawable(context, d, active = tmSubEmpty, radiusDp = 8)
                btnSubEmpty.setTextColor(ThemeManager.pillTextColor(d, tmSubEmpty))
            }
            val area = currentToolArea()
            tmAdapter.setDarkTheme(d)
            tmAdapter.submitArea(area, ToolsModifierStore.getTools(context, area))
        }

        SettingsDialogController.ToolCategory.values().forEachIndexed { idx, cat ->
            val tv = TextView(context).apply {
                text = cat.title
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < SettingsDialogController.ToolCategory.values().lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (tmCategory != cat) {
                        tmCategory = cat
                        refreshToolsModifierList()
                    }
                }
            }
            catBtns[cat] = tv
            catRow.addView(tv)
        }
        pageToolsModifier.addView(catScroll)

        fun setupSubPill(tv: TextView, label: String, emptyState: Boolean, endMarginDp: Int) {
            tv.apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (endMarginDp > 0) marginEnd = dp(endMarginDp)
                }
                setOnClickListener {
                    if (tmSubEmpty != emptyState) {
                        tmSubEmpty = emptyState
                        refreshToolsModifierList()
                    }
                }
            }
        }
        setupSubPill(btnSubSelected, "Layer Selected", false, 6)
        setupSubPill(btnSubEmpty, "No Layer Selected", true, 0)
        subRow.addView(btnSubSelected)
        subRow.addView(btnSubEmpty)
        pageToolsModifier.addView(subRow)
        pageToolsModifier.addView(tvDragHint)

        val rvToolsPadV = dp(6)
        val toolsCardRadius = dp(12).toFloat()

        val rvTools = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            adapter = tmAdapter
            clipChildren = true
            clipToPadding = false
            setPadding(dp(8), rvToolsPadV, dp(8), rvToolsPadV)
            overScrollMode = View.OVER_SCROLL_NEVER
            itemAnimator = null
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        tmAdapter.attachToRecyclerView(rvTools)

        val rvToolsCard = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = false
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    if (view.width > 0 && view.height > 0) {
                        outline.setRoundRect(0, 0, view.width, view.height, toolsCardRadius)
                    }
                }
            }
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(8) }
            addView(rvTools)
        }
        pageToolsModifier.addView(rvToolsCard)

        val btnResetOrder = makeActionButton("Reset to default order", false, 0) {
            val area = currentToolArea()
            com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers.showConfirmDialog(
                context = context,
                title = "Confirmation :",
                message = "Are you sure you want to reset the tool order and visibility for ${area.displayTitle} to default?",
                isNested = true
            ) {
                ToolsModifierStore.resetArea(context, area)
                if (area == ToolArea.FOOTER) {
                    val updated = AppSettingsStore.update(context) { s ->
                        s.copy(
                            footerShowTemplates = true,
                            footerShowText = true,
                            footerShowImage = true,
                            footerShowShapes = true,
                            footerShowBg = true,
                            footerShowEffectsTab = true
                        )
                    }
                    callbacks.onSettingsChanged(updated)
                }
                refreshToolsModifierList()
                callbacks.onToolsModifierChanged()
                Toast.makeText(context, "Restored default order for ${area.displayTitle}", Toast.LENGTH_SHORT).show()
            }
        }
        pageToolsModifier.addView(btnResetOrder)
        themeRefreshHooks.add { d ->
            tvDragHint.setTextColor(ThemeManager.textSecondary(d))
            rvToolsCard.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(d))
                cornerRadius = toolsCardRadius
            }
            rvToolsCard.foreground = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = toolsCardRadius
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
            refreshToolsModifierList()
        }

    return pageToolsModifier to { refreshToolsModifierList() }
}
