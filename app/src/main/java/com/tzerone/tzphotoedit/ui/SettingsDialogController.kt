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

object SettingsDialogController {

    data class HostCallbacks(
        val getProject: () -> ProjectState,
        val onApplyTheme: () -> Unit,
        val onSettingsChanged: (AppSettingsData) -> Unit,
        val onUpdateGrid: (GridState, pushToHistory: Boolean) -> Unit,
        val onToolsModifierChanged: () -> Unit,
        val onOpenGridSnapSetup: () -> Unit,
        val onFitCanvasZoom: () -> Unit,
        val onOpenAutoSaveHistory: () -> Unit,
        val onRequestStorageFolder: () -> Unit,
        val onRequestExportJson: (suggestedName: String, content: String) -> Unit,
        val onRequestImportJson: ((String) -> Unit) -> Unit,
        val onResetAllConfirmed: () -> Unit
    )

    internal enum class SettingsTab(val title: String) {
        APPEARANCE("Appearance"),
        TOOLS_MODIFIER("Tools Modifier"),
        GRID_SNAP("Grid & Snap"),
        ADVANCED("Advanced Tools"),
        BACKUP("Backup & Reset")
    }

    internal enum class ToolCategory(val title: String) {
        FOOTER("Footer"),
        MAIN_TOOLS("Main Tools"),
        TEXT("Text"),
        IMAGE("Image"),
        SHAPES("Shapes"),
        BACKGROUND("Background"),
        EFFECTS("Effects")
    }

    fun show(context: Context, callbacks: HostCallbacks) {
        (context as? Activity)?.let { act ->
            if (act.isFinishing || act.isDestroyed) return
        }
        val initialDark = ThemeManager.isDark(context)
        val dm = context.resources.displayMetrics
        fun dp(v: Int): Int = (v * dm.density).roundToInt()

        val fixedDialogHeight = ThemeManager.standardPopupDialogHeight(context)
        val cornerRad = dp(14).toFloat()

        val rootCard = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(initialDark))
                cornerRadius = cornerRad
                if (initialDark) setStroke(dp(1), ThemeManager.dividerColor(true))
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    if (view.width > 0 && view.height > 0) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                    }
                }
            }
        }

        val outer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        rootCard.addView(outer)

        val tvHeaderTitle = TextView(context).apply {
            text = "Settings"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(16), dp(13), dp(16), dp(4))
        }
        outer.addView(tvHeaderTitle)

        // Scrollable underline tab bar
        val tabScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            isHorizontalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(18))
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(10), 0, dp(10), 0)
        }
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tabScroll.addView(tabRow)
        outer.addView(tabScroll)

        val tabBarDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        outer.addView(tabBarDivider)

        val contentStack = FrameLayout(context).apply {
            clipChildren = true
            clipToPadding = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        outer.addView(contentStack)

        val footerDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        outer.addView(footerDivider)

        val selectableBorderlessBg = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
            )
            setPadding(dp(16), 0, dp(16), 0)
        }
        footer.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        val btnDone = TextView(context).apply {
            text = "DONE"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(8), dp(10), dp(8))
            if (selectableBorderlessBg != 0) setBackgroundResource(selectableBorderlessBg)
        }
        footer.addView(btnDone)
        outer.addView(footer)

        var activeTab = SettingsTab.APPEARANCE
        var tmCategory = ToolCategory.FOOTER
        var tmSubEmpty = false // false = Selected, true = Empty

        data class TabUi(
            val tab: SettingsTab,
            val wrap: LinearLayout,
            val tv: TextView,
            val indicator: View
        )
        val tabUis = mutableListOf<TabUi>()
        val pageViews = LinkedHashMap<SettingsTab, View>()
        val themeRefreshHooks = mutableListOf<(Boolean) -> Unit>()
        var syncControlsFromStateHook: (() -> Unit)? = null

        fun makeSectionLabel(textStr: String): TextView {
            return TextView(context).apply {
                text = textStr
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setPadding(dp(2), dp(6), dp(2), dp(6))
            }.also { tv ->
                themeRefreshHooks.add { d -> tv.setTextColor(ThemeManager.textSecondary(d)) }
            }
        }

        fun makeSectionCard(): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(4), dp(12), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }.also { card ->
                themeRefreshHooks.add { d ->
                    card.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 12)
                }
            }
        }

        fun addSwitchRow(
            card: LinearLayout,
            titleText: String,
            descText: String,
            initialChecked: Boolean,
            addDivider: Boolean,
            onToggle: (Boolean) -> Unit
        ): TzStretchSwitch {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(10), dp(2), dp(10))
            }
            val col = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
            }
            val tvTitle = TextView(context).apply {
                text = titleText
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
            }
            val tvDesc = TextView(context).apply {
                text = descText
                textSize = 11f
                setPadding(0, dp(2), 0, 0)
            }
            col.addView(tvTitle)
            col.addView(tvDesc)

            val sw = TzStretchSwitch(context).apply {
                setCheckedSilently(initialChecked)
                onCheckedChangeListener = { _, checked -> onToggle(checked) }
            }
            row.setOnClickListener { sw.toggle() }
            row.addView(col)
            row.addView(sw)
            card.addView(row)

            val div = if (addDivider) {
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                }.also { card.addView(it) }
            } else null

            themeRefreshHooks.add { d ->
                tvTitle.setTextColor(ThemeManager.textPrimary(d))
                tvDesc.setTextColor(ThemeManager.textSecondary(d))
                sw.applyTheme(d)
                div?.setBackgroundColor(ThemeManager.dividerColor(d))
            }
            return sw
        }

        fun makeActionButton(
            label: String,
            isDanger: Boolean = false,
            bottomMarginDp: Int = 8,
            onClick: () -> Unit
        ): TextView {
            return TextView(context).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(bottomMarginDp) }
                setOnClickListener { onClick() }
            }.also { tv ->
                themeRefreshHooks.add { d ->
                    tv.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 10)
                    tv.setTextColor(if (isDanger) ThemeManager.dangerColor(d) else ThemeManager.textPrimary(d))
                }
            }
        }

        fun wrapInScrollPage(build: (LinearLayout) -> Unit): ScrollView {
            val sv = ScrollView(context).apply {
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val inner = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(14))
            }
            build(inner)
            sv.addView(inner)
            return sv
        }

        // =========================================================================
        // TAB 1: APPEARANCE
        // =========================================================================
        data class ThemeBoxRefs(
            val mode: ThemeManager.ThemeMode,
            val card: LinearLayout,
            val swatchFrame: LinearLayout,
            val icon: ImageView,
            val title: TextView,
            val subtitle: TextView
        )
        val themeBoxes = mutableListOf<ThemeBoxRefs>()

        val pageAppearance = wrapInScrollPage { root ->
            (root as? LinearLayout)?.setPadding(dp(16), dp(8), dp(16), dp(8))
            root.addView(makeSectionLabel("APPEARANCE THEME"))
            val themeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            fun buildThemeBox(
                mode: ThemeManager.ThemeMode,
                iconRes: Int,
                titleText: String,
                marginEndDp: Int
            ): ThemeBoxRefs {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                    }
                }
                val swatch = LinearLayout(context).apply {
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(34)).apply {
                        bottomMargin = dp(6)
                    }
                }
                val iv = ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                    setImageResource(iconRes)
                }
                swatch.addView(iv)
                val tvTitle = TextView(context).apply {
                    text = titleText
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                }
                val tvSub = TextView(context).apply {
                    textSize = 10f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                }
                card.addView(swatch)
                card.addView(tvTitle)
                card.addView(tvSub)
                themeRow.addView(card)
                return ThemeBoxRefs(mode, card, swatch, iv, tvTitle, tvSub)
            }

            themeBoxes.add(buildThemeBox(ThemeManager.ThemeMode.LIGHT, R.drawable.ic_brightness, "Light", 8))
            themeBoxes.add(buildThemeBox(ThemeManager.ThemeMode.DARK, R.drawable.ic_dark_mode, "Dark", 8))
            themeBoxes.add(buildThemeBox(ThemeManager.ThemeMode.SYSTEM, R.drawable.ic_theme_system, "System", 0))
            root.addView(themeRow)

            fun makeActionRowCard(
                sectionTitle: String,
                iconRes: Int,
                titleText: String,
                subtitleText: String,
                accentTint: Boolean,
                bottomMarginDp: Int = 12,
                onClick: (() -> Unit)? = null
            ): Pair<LinearLayout, (Boolean) -> Unit> {
                root.addView(makeSectionLabel(sectionTitle))
                val card = makeSectionCard().apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = dp(bottomMarginDp)
                }
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(9), dp(2), dp(9))
                }
                val iconBox = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(11) }
                    addView(ImageView(context).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        setImageResource(iconRes)
                    })
                }
                val textCol = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                }
                val tvTitle = TextView(context).apply {
                    text = titleText
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                }
                val tvSub = TextView(context).apply {
                    text = subtitleText
                    textSize = 11.5f
                    setLineSpacing(0f, 1.2f)
                    setPadding(0, dp(2), 0, 0)
                }
                textCol.addView(tvTitle)
                textCol.addView(tvSub)
                row.addView(iconBox)
                row.addView(textCol)

                var tvChevron: TextView? = null
                if (onClick != null) {
                    tvChevron = TextView(context).apply {
                        text = "›"
                        textSize = 20f
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(4), 0, dp(4), 0)
                    }
                    row.addView(tvChevron)
                    card.setOnClickListener { onClick() }
                }
                card.addView(row)
                root.addView(card)

                val refreshHook: (Boolean) -> Unit = { d ->
                    val accent = ThemeManager.accentPrimary(d)
                    val blueAccent = ThemeManager.accentBlue(d)
                    val txtPri = ThemeManager.textPrimary(d)
                    val txtSec = ThemeManager.textSecondary(d)
                    iconBox.background = GradientDrawable().apply {
                        setColor(ThemeManager.panelSecondaryBg(d))
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(1), ThemeManager.borderColor(d))
                    }
                    (iconBox.getChildAt(0) as? ImageView)?.setColorFilter(if (accentTint) accent else blueAccent)
                    tvTitle.setTextColor(txtPri)
                    tvSub.setTextColor(txtSec)
                    tvChevron?.setTextColor(txtSec)
                }
                return card to refreshHook
            }

            // 1. App Guide section
            val (_, refreshAppGuideHook) = makeActionRowCard(
                sectionTitle = "APP GUIDE",
                iconRes = R.drawable.ic_help_circle,
                titleText = "App Guide",
                subtitleText = "Complete reference for every tool, slider, effect & shortcut",
                accentTint = true,
                bottomMarginDp = 8
            ) {
                showAppGuideDialog(context, initialCategoryIndex = 0)
            }

            // 2. Credits section (directly below App Guide)
            val (_, refreshCreditsHook) = makeActionRowCard(
                sectionTitle = "CREDITS",
                iconRes = R.drawable.ic_info,
                titleText = "Credits",
                subtitleText = "About TZ Photo Edit, developer & social links",
                accentTint = true,
                bottomMarginDp = 4
            ) {
                showNativeCreditDialog(context)
            }

            themeRefreshHooks.add { d ->
                val activeMode = ThemeManager.getThemeMode(context)
                val sysNight = ThemeManager.isSystemNight(context)
                val accent = ThemeManager.accentPrimary(d)
                val txtPri = ThemeManager.textPrimary(d)
                val txtSec = ThemeManager.textSecondary(d)
                for (box in themeBoxes) {
                    val isSel = box.mode == activeMode
                    box.card.background = ThemeManager.pillDrawable(context, d, active = isSel, radiusDp = 12)
                    box.title.setTextColor(if (isSel) accent else txtPri)
                    box.subtitle.text = when (box.mode) {
                        ThemeManager.ThemeMode.LIGHT -> if (isSel) "Active" else "Bright UI"
                        ThemeManager.ThemeMode.DARK -> if (isSel) "Active" else "Studio Dark"
                        ThemeManager.ThemeMode.SYSTEM -> if (sysNight) "Auto (Dark)" else "Auto (Light)"
                    }
                    box.subtitle.setTextColor(if (isSel) accent else txtSec)
                    val swatchBg = when (box.mode) {
                        ThemeManager.ThemeMode.LIGHT -> ThemeManager.cardBg(false)
                        ThemeManager.ThemeMode.DARK -> ThemeManager.tabsBarBg(true)
                        ThemeManager.ThemeMode.SYSTEM -> ThemeManager.panelSecondaryBg(sysNight)
                    }
                    val iconTint = when (box.mode) {
                        ThemeManager.ThemeMode.LIGHT -> ThemeManager.accentBlue(false)
                        ThemeManager.ThemeMode.DARK -> ThemeManager.accentBlue(true)
                        ThemeManager.ThemeMode.SYSTEM -> accent
                    }
                    box.swatchFrame.background = GradientDrawable().apply {
                        setColor(swatchBg)
                        cornerRadius = dp(8).toFloat()
                        setStroke(dp(1), if (isSel) accent else ThemeManager.borderColor(d))
                    }
                    box.icon.setColorFilter(iconTint)
                }

                refreshAppGuideHook(d)
                refreshCreditsHook(d)
            }

        }
        pageViews[SettingsTab.APPEARANCE] = pageAppearance

        // =========================================================================
        // TAB 2: TOOLS MODIFIER
        val settingsTabUi = SettingsTabUiContext(
            context = context,
            callbacks = callbacks,
            dp = ::dp,
            isDark = { ThemeManager.isDark(context) },
            makeSectionLabel = ::makeSectionLabel,
            makeSectionCard = ::makeSectionCard,
            addSwitchRow = ::addSwitchRow,
            makeActionButton = ::makeActionButton,
            wrapInScrollPage = ::wrapInScrollPage,
            getShowSwitchThumbLabels = { false },
            getShowAllCategories = { false },
            setShowAllCategories = { _ -> },
            themeRefreshHooks = themeRefreshHooks
        )
        val (pageToolsModifier, refreshToolsModifierList) = buildToolsModifierSettingsTab(settingsTabUi)
        pageViews[SettingsTab.TOOLS_MODIFIER] = pageToolsModifier
        val (pageGridSnap, syncGridSnapTab) = buildGridSnapSettingsTab(settingsTabUi) { d ->
            // theme callback handled by refreshDialogTheme
        }
        pageViews[SettingsTab.GRID_SNAP] = pageGridSnap

        // =========================================================================
        // TAB 4: ADVANCED TOOLS
        // =========================================================================
        lateinit var swDragToSelect: TzStretchSwitch
        lateinit var swMarkToSelect: TzStretchSwitch
        lateinit var swHighContrastAnts: TzStretchSwitch
        lateinit var swConfirmDelete: TzStretchSwitch
        lateinit var btnStorageFolder: TextView
        lateinit var btnAutoSaveHistory: TextView

        val pageAdvanced = wrapInScrollPage { root ->
            val curAppSettings = AppSettingsStore.get(context)
            root.addView(makeSectionLabel("CANVAS SELECTION"))
            val selectionCard = makeSectionCard()
            swDragToSelect = addSwitchRow(
                selectionCard,
                "Drag-to-Select (Marquee)",
                "Drag on empty canvas space to draw a selection box around multiple items",
                curAppSettings.dragToSelectEnabled,
                addDivider = true
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(dragToSelectEnabled = checked) }
                callbacks.onSettingsChanged(updated)
            }
            swMarkToSelect = addSwitchRow(
                selectionCard,
                "Mark to Select",
                "Show multi-select checkboxes and Select toggle inside the Layers panel",
                curAppSettings.markToSelectEnabled,
                addDivider = false
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(markToSelectEnabled = checked) }
                callbacks.onSettingsChanged(updated)
            }
            root.addView(selectionCard)

            root.addView(makeSectionLabel("CUTOUT & LAYER SAFETY"))
            val safetyCard = makeSectionCard()
            swHighContrastAnts = addSwitchRow(
                safetyCard,
                "High-Contrast Cutout Marching Ants",
                "Highlight selection outlines sharply over busy images",
                curAppSettings.cutoutHighContrastAnts,
                addDivider = true
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(cutoutHighContrastAnts = checked) }
                callbacks.onSettingsChanged(updated)
            }
            swConfirmDelete = addSwitchRow(
                safetyCard,
                "Confirm Before Deleting Layer",
                "Ask confirmation before deleting any canvas layer",
                curAppSettings.confirmBeforeDeleteLayer,
                addDivider = false
            ) { checked ->
                val updated = AppSettingsStore.update(context) { it.copy(confirmBeforeDeleteLayer = checked) }
                callbacks.onSettingsChanged(updated)
            }
            root.addView(safetyCard)

            root.addView(makeSectionLabel("STORAGE & HISTORY"))
            val hasFullAccess = AppStorageManager.hasDirectRootStorageAccess(context)
            btnStorageFolder = makeActionButton(
                if (hasFullAccess) "Storage Folder: TZ Photo Edit (Active)" else "Storage Folder: Grant Internal Storage Access"
            ) {
                callbacks.onRequestStorageFolder()
            }
            btnAutoSaveHistory = makeActionButton(context.getString(R.string.auto_save_history), bottomMarginDp = 0) {
                // Handled below to dismiss settings first
            }
            btnAutoSaveHistory.tag = "open_autosave_history"
            root.addView(btnStorageFolder)
            root.addView(btnAutoSaveHistory)
        }
        pageViews[SettingsTab.ADVANCED] = pageAdvanced

        val pageBackup = buildBackupResetSettingsTab(settingsTabUi) { syncControlsFromStateHook?.invoke() }
        pageViews[SettingsTab.BACKUP] = pageBackup

        // Mount tabs & pages
        for (tab in SettingsTab.values()) {
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(10), dp(10), dp(10), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(4) }
            }
            val tv = TextView(context).apply {
                text = tab.title
                textSize = 13f
                isSingleLine = true
                setPadding(dp(2), 0, dp(2), dp(8))
            }
            val indicator = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(3)
                )
            }
            wrap.addView(tv)
            wrap.addView(indicator)
            tabRow.addView(wrap)
            tabUis.add(TabUi(tab, wrap, tv, indicator))

            pageViews[tab]?.let { pv ->
                pv.visibility = if (tab == activeTab) View.VISIBLE else View.GONE
                contentStack.addView(pv)
            }
        }

        val popupW = ThemeManager.standardPopupWidth(context)
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(rootCard, ViewGroup.LayoutParams(popupW, fixedDialogHeight))
            setCanceledOnTouchOutside(true)
        }
        btnDone.setOnClickListener { dlg.dismiss() }

        dlg.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(R.style.TzDialogWindowAnim)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.CENTER)
            setDimAmount(if (initialDark) 0.62f else 0.45f)
            setLayout(popupW, fixedDialogHeight)
        }
        dlg.show()

        fun refreshTabStrip(d: Boolean) {
            val accent = ThemeManager.accentPrimary(d)
            val txtSec = ThemeManager.textSecondary(d)
            for (item in tabUis) {
                val isSel = item.tab == activeTab
                item.tv.setTextColor(if (isSel) accent else txtSec)
                item.tv.typeface = if (isSel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                item.indicator.setBackgroundColor(if (isSel) accent else 0x00000000)
            }
        }

        fun refreshDialogTheme(d: Boolean) {
            dlg.window?.apply {
                setDimAmount(if (d) 0.62f else 0.45f)
                setLayout(ThemeManager.standardPopupWidth(context), fixedDialogHeight)
            }
            rootCard.background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(d))
                cornerRadius = cornerRad
                if (d) setStroke(dp(1), ThemeManager.dividerColor(true))
            }
            tvHeaderTitle.setBackgroundColor(ThemeManager.panelSecondaryBg(d))
            tvHeaderTitle.setTextColor(ThemeManager.textPrimary(d))
            tabScroll.setBackgroundColor(ThemeManager.panelSecondaryBg(d))
            tabBarDivider.setBackgroundColor(ThemeManager.dividerColor(d))
            footerDivider.setBackgroundColor(ThemeManager.dividerColor(d))
            footer.setBackgroundColor(ThemeManager.cardBg(d))
            btnDone.setTextColor(ThemeManager.accentPrimary(d))
            refreshTabStrip(d)
            for (hook in themeRefreshHooks) {
                hook(d)
            }
        }

        syncControlsFromStateHook = {
            val s = AppSettingsStore.get(context)
            val g = callbacks.getProject().grid
            settingsTabUi.syncingGridUi = true
            syncGridSnapTab(s, g)
            swDragToSelect.setCheckedSilently(s.dragToSelectEnabled)
            swMarkToSelect.setCheckedSilently(s.markToSelectEnabled)
            swHighContrastAnts.setCheckedSilently(s.cutoutHighContrastAnts)
            swConfirmDelete.setCheckedSilently(s.confirmBeforeDeleteLayer)
            settingsTabUi.syncingGridUi = false
            refreshDialogTheme(ThemeManager.isDark(context))
        }

        for (item in tabUis) {
            item.wrap.setOnClickListener {
                if (activeTab == item.tab) return@setOnClickListener
                pageViews[activeTab]?.visibility = View.GONE
                activeTab = item.tab
                pageViews[activeTab]?.visibility = View.VISIBLE
                refreshTabStrip(ThemeManager.isDark(context))
                if (activeTab == SettingsTab.TOOLS_MODIFIER) {
                    refreshToolsModifierList()
                }
            }
        }

        for (box in themeBoxes) {
            box.card.setOnClickListener {
                ThemeManager.setThemeMode(context, box.mode)
                callbacks.onApplyTheme()
                refreshDialogTheme(ThemeManager.isDark(context))
            }
        }

        pageGridSnap.findViewWithTag<View>("open_grid_setup")?.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenGridSnapSetup()
        }
        pageAdvanced.findViewWithTag<View>("open_autosave_history")?.setOnClickListener {
            dlg.dismiss()
            callbacks.onOpenAutoSaveHistory()
        }
        pageBackup.findViewWithTag<View>("reset_all_settings")?.setOnClickListener {
            val d = ThemeManager.isDark(context)
            val scaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = context,
                title = "Reset All Settings",
                isNested = true,
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(d)) { cd ->
                        cd.dismiss()
                    },
                    ThemeManager.PopupFooterAction("OK", ThemeManager.dangerColor(d)) { cd ->
                        cd.dismiss()
                        ThemeManager.resetToDefault(context)
                        AppSettingsStore.reset(context)
                        ToolsModifierStore.resetAll(context)
                        callbacks.onResetAllConfirmed()
                        syncControlsFromStateHook?.invoke()
                        Toast.makeText(context, "All settings reset to defaults", Toast.LENGTH_SHORT).show()
                    }
                )
            ) { body, _ ->
                body.addView(TextView(context).apply {
                    text = "Restore theme, toolbar order, grid & snap settings, and workspace preferences to defaults?"
                    textSize = 13.5f
                    setLineSpacing(0f, 1.25f)
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(4), dp(2), dp(4))
                })
            }
            scaffold.dialog.show()
        }

        refreshDialogTheme(initialDark)
    }

    internal fun showAppGuideDialog(context: Context, initialCategoryIndex: Int = 0) = showAppGuideDialogImpl(context, initialCategoryIndex)
    internal enum class CreditVectorKind {
        CLOSE_X,
        SMARTPHONE,
        PERSON,
        FACEBOOK,
        INSTAGRAM,
        YOUTUBE,
        TELEGRAM
    }

    internal fun showNativeCreditDialog(context: Context) = showNativeCreditDialogImpl(context)
    internal class CreditVectorView(
        context: Context,
        private val kind: CreditVectorKind,
        private val baseColor: Int,
        private val highlightColor: Int = baseColor,
        private val useInstagramGradientOnHighlight: Boolean = false
    ) : View(context) {

        private var activeColor: Int = baseColor
        private var highlighted: Boolean = false
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val rawPath: Path? = when (kind) {
            CreditVectorKind.FACEBOOK -> parseSvgPathData(
                "M 24 12.073 c 0 -6.627 -5.373 -12 -12 -12 s -12 5.373 -12 12 c 0 5.99 4.388 10.954 10.125 11.854 v -8.385 H 7.078 v -3.47 h 3.047 V 9.43 c 0 -3.007 1.792 -4.669 4.533 -4.669 c 1.312 0 2.686 0.235 2.686 0.235 v 2.953 H 15.83 c -1.491 0 -1.956 0.925 -1.956 1.874 v 2.25 h 3.328 l -0.532 3.47 h -2.796 v 8.385 C 19.612 23.027 24 18.062 24 12.073 z"
            )
            CreditVectorKind.INSTAGRAM -> parseSvgPathData(
                "M 12 2.163 c 3.204 0 3.584 0.012 4.85 0.07 c 3.252 0.148 4.771 1.691 4.919 4.919 c 0.058 1.265 0.069 1.645 0.069 4.849 c 0 3.205 -0.012 3.584 -0.069 4.849 c -0.149 3.225 -1.664 4.771 -4.919 4.919 c -1.266 0.058 -1.644 0.07 -4.85 0.07 c -3.204 0 -3.584 -0.012 -4.849 -0.07 c -3.26 -0.149 -4.771 -1.699 -4.919 -4.92 c -0.058 -1.265 -0.07 -1.644 -0.07 -4.849 c 0 -3.204 0.013 -3.583 0.07 -4.849 c 0.149 -3.227 1.664 -4.771 4.919 -4.919 c 1.266 -0.057 1.645 -0.069 4.849 -0.069 z m 0 -2.163 c -3.259 0 -3.667 0.014 -4.947 0.072 c -4.358 0.2 -6.78 2.618 -6.98 6.98 c -0.059 1.281 -0.073 1.689 -0.073 4.948 c 0 3.259 0.014 3.668 0.072 4.948 c 0.2 4.358 2.618 6.78 6.98 6.98 c 1.281 0.058 1.689 0.072 4.948 0.072 c 3.259 0 3.668 -0.014 4.948 -0.072 c 4.354 -0.2 6.782 -2.618 6.979 -6.98 c 0.059 -1.28 0.073 -1.689 0.073 -4.948 c 0 -3.259 -0.014 -3.667 -0.072 -4.947 c -0.196 -4.354 -2.617 -6.78 -6.979 -6.98 c -1.281 -0.059 -1.69 -0.073 -4.949 -0.073 z m 0 5.838 c -3.403 0 -6.162 2.759 -6.162 6.162 s 2.759 6.163 6.162 6.163 s 6.162 -2.759 6.162 -6.163 c 0 -3.403 -2.759 -6.162 -6.162 -6.162 z m 0 10.162 c -2.209 0 -4 -1.79 -4 -4 c 0 -2.209 1.791 -4 4 -4 s 4 1.791 4 4 c 0 2.21 -1.791 4 -4 4 z m 6.406 -11.845 c -0.796 0 -1.441 0.645 -1.441 1.44 s 0.645 1.44 1.441 1.44 c 0.795 0 1.439 -0.645 1.439 -1.44 s -0.644 -1.44 -1.439 -1.44 z"
            )
            CreditVectorKind.YOUTUBE -> parseSvgPathData(
                "M 23.498 6.186 a 3.016 3.016 0 0 0 -2.122 -2.136 C 19.505 3.545 12 3.545 12 3.545 s -7.505 0 -9.377 0.505 A 3.017 3.017 0 0 0 0.502 6.186 C 0 8.07 0 12 0 12 s 0 3.93 0.502 5.814 a 3.016 3.016 0 0 0 2.122 2.136 c 1.871 0.505 9.376 0.505 9.376 0.505 s 7.505 0 9.377 -0.505 a 3.015 3.015 0 0 0 2.122 -2.136 C 24 15.93 24 12 24 12 s 0 -3.93 -0.502 -5.814 z M 9.545 15.568 V 8.432 L 15.818 12 l -6.273 3.568 z"
            ).apply { fillType = Path.FillType.EVEN_ODD }
            CreditVectorKind.TELEGRAM -> parseSvgPathData(
                "M 11.944 0 A 12 12 0 0 0 0 12 a 12 12 0 0 0 12 12 a 12 12 0 0 0 12 -12 A 12 12 0 0 0 12 0 a 12 12 0 0 0 -0.056 0 z m 5.262 7.172 c 0.189 0.04 0.288 0.197 0.234 0.398 l -2.023 9.531 c -0.057 0.26 -0.264 0.384 -0.525 0.268 l -3.23 -1.423 l -1.558 1.501 c -0.173 0.167 -0.323 0.235 -0.55 0.235 l 0.23 -3.27 l 5.952 -5.378 c 0.26 -0.233 -0.057 -0.362 -0.404 -0.132 l -7.362 4.636 l -3.172 -0.991 c -0.26 -0.08 -0.268 -0.264 0 -0.374 l 12.414 -4.783 c 0.175 -0.067 0.356 -0.035 0.498 0.022 z"
            ).apply { fillType = Path.FillType.EVEN_ODD }
            else -> null
        }
        private val scaledPath = Path()
        private val scaleMatrix = Matrix()
        private var igShader: LinearGradient? = null

        fun setHighlighted(on: Boolean) {
            highlighted = on
            activeColor = if (on) highlightColor else baseColor
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            val s = minOf(w, h) / 24f
            val dx = (w - 24f * s) * 0.5f
            val dy = (h - 24f * s) * 0.5f
            rawPath?.let { rp ->
                scaleMatrix.reset()
                scaleMatrix.setScale(s, s)
                scaleMatrix.postTranslate(dx, dy)
                rp.transform(scaleMatrix, scaledPath)
                scaledPath.fillType = rp.fillType
            }
            if (useInstagramGradientOnHighlight) {
                igShader = LinearGradient(
                    0f, h.toFloat(), w.toFloat(), 0f,
                    intArrayOf(
                        Color.parseColor("#F58529"),
                        Color.parseColor("#DD2A7B"),
                        Color.parseColor("#8134AF"),
                        Color.parseColor("#515BD4")
                    ),
                    floatArrayOf(0f, 0.38f, 0.70f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }

        override fun onDraw(canvas: Canvas) {
            if (width <= 0 || height <= 0) return
            val s = minOf(width, height) / 24f
            val ox = (width - 24f * s) * 0.5f
            val oy = (height - 24f * s) * 0.5f
            fun sx(v: Float) = ox + v * s
            fun sy(v: Float) = oy + v * s

            when (kind) {
                CreditVectorKind.CLOSE_X -> {
                    strokePaint.color = activeColor
                    strokePaint.strokeWidth = 2.2f * s
                    canvas.drawLine(sx(18f), sy(6f), sx(6f), sy(18f), strokePaint)
                    canvas.drawLine(sx(6f), sy(6f), sx(18f), sy(18f), strokePaint)
                }
                CreditVectorKind.SMARTPHONE -> {
                    strokePaint.color = activeColor
                    strokePaint.strokeWidth = 1.8f * s
                    canvas.drawRoundRect(
                        RectF(sx(5f), sy(2f), sx(19f), sy(22f)),
                        2f * s, 2f * s, strokePaint
                    )
                    canvas.drawLine(sx(12f), sy(18f), sx(12.01f), sy(18f), strokePaint)
                }
                CreditVectorKind.PERSON -> {
                    strokePaint.color = activeColor
                    strokePaint.strokeWidth = 1.8f * s
                    canvas.drawCircle(sx(12f), sy(7f), 4f * s, strokePaint)
                    val bodyPath = Path().apply {
                        moveTo(sx(20f), sy(21f))
                        lineTo(sx(20f), sy(19f))
                        arcTo(RectF(sx(12f), sy(15f), sx(20f), sy(23f)), 0f, -90f, false)
                        lineTo(sx(8f), sy(15f))
                        arcTo(RectF(sx(4f), sy(15f), sx(12f), sy(23f)), -90f, -90f, false)
                        lineTo(sx(4f), sy(21f))
                    }
                    canvas.drawPath(bodyPath, strokePaint)
                }
                CreditVectorKind.FACEBOOK,
                CreditVectorKind.INSTAGRAM,
                CreditVectorKind.YOUTUBE,
                CreditVectorKind.TELEGRAM -> {
                    fillPaint.shader = if (highlighted && useInstagramGradientOnHighlight) igShader else null
                    fillPaint.color = activeColor
                    canvas.drawPath(scaledPath, fillPaint)
                }
            }
        }
    }

    internal fun parseSvgPathData(data: String): Path = parseSvgPathDataImpl(data)
    internal fun appendSvgArc(
        path: Path,
        x0: Float,
        y0: Float,
        x: Float,
        y: Float,
        rxIn: Float,
        ryIn: Float,
        phiDeg: Float,
        largeArc: Boolean,
        sweep: Boolean
    ) = appendSvgArcImpl(path, x0, y0, x, y, rxIn, ryIn, phiDeg, largeArc, sweep)
}
