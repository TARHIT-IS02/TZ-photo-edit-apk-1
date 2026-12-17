package com.tzerone.tzphotoedit

import android.Manifest
import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.LayerCopyHelper
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.SvgVectorCodec
import com.tzerone.tzphotoedit.engine.TextToShapeConverter
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.FontEntry
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedBackgroundPreset
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StickerRepository
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.showGridSnapSettingsDialogImpl
import com.tzerone.tzphotoedit.ui.BottomStripCallbacks
import com.tzerone.tzphotoedit.ui.BottomStripController
import com.tzerone.tzphotoedit.ui.BrushPickerController
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.LayersDrawerController
import com.tzerone.tzphotoedit.ui.OptionExpandController
import com.tzerone.tzphotoedit.ui.SettingsDialogController
import com.tzerone.tzphotoedit.ui.StickerDialog
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers
import com.tzerone.tzphotoedit.ui.dialogs.LayoutPresetDialog
import com.tzerone.tzphotoedit.ui.dialogs.StartupRecoveryDialog
import com.tzerone.tzphotoedit.ui.dialogs.SvgInputDialogs
import com.tzerone.tzphotoedit.undo.HistoryManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.google.android.material.snackbar.Snackbar
import com.tzerone.tzphotoedit.engine.BrushPackCodec
import com.tzerone.tzphotoedit.model.BrushPackRepository
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal fun MainActivity.setupTabsImpl() {
    binding.tabThemes.setOnClickListener { switchTab(StudioTab.THEMES) }
    binding.tabText.setOnClickListener { switchTab(StudioTab.TEXT) }
    binding.tabImage.setOnClickListener { switchTab(StudioTab.IMAGE) }
    binding.tabShapes.setOnClickListener { switchTab(StudioTab.SHAPES) }
    binding.tabBg.setOnClickListener { switchTab(StudioTab.BG) }
    binding.tabEffects.setOnClickListener { switchTab(StudioTab.EFFECTS) }

    binding.tabsBarScroll.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
        val newWidth = right - left
        if (newWidth > 0 && newWidth != lastFooterTabWidth) {
            lastFooterTabWidth = newWidth
            binding.tabsBarScroll.post {
                if (!isDestroyed && !isFinishing) rebuildFooterTabs()
            }
        }
    }
    rebuildFooterTabs()
}

internal fun MainActivity.footerTabForToolIdImpl(toolId: String): Pair<StudioTab, View>? = when (toolId) {
    "footer_themes" -> StudioTab.THEMES to binding.tabThemes
    "footer_text" -> StudioTab.TEXT to binding.tabText
    "footer_image" -> StudioTab.IMAGE to binding.tabImage
    "footer_shapes" -> StudioTab.SHAPES to binding.tabShapes
    "footer_bg" -> StudioTab.BG to binding.tabBg
    "footer_effects" -> StudioTab.EFFECTS to binding.tabEffects
    else -> null
}

internal fun MainActivity.rebuildFooterTabsImpl(settings: AppSettingsData = AppSettingsStore.get(this)) {
    if (!isBindingInitialized) return
    val entries = ToolsModifierStore.getTools(this, ToolArea.FOOTER)
    val orderedTabs = ArrayList<Triple<StudioTab, View, Boolean>>(entries.size)
    val seenIds = HashSet<String>(entries.size)
    for (entry in entries) {
        val pair = footerTabForToolId(entry.id) ?: continue
        seenIds.add(entry.id)
        val visible = isTabVisibleInFooter(pair.first, settings)
        orderedTabs.add(Triple(pair.first, pair.second, visible))
    }
    for (fallbackId in listOf(
        "footer_themes",
        "footer_text",
        "footer_image",
        "footer_shapes",
        "footer_bg",
        "footer_effects"
    )) {
        if (fallbackId !in seenIds) {
            footerTabForToolId(fallbackId)?.let { pair ->
                orderedTabs.add(Triple(pair.first, pair.second, isTabVisibleInFooter(pair.first, settings)))
            }
        }
    }

    val visibleCount = orderedTabs.count { it.third }.coerceAtLeast(1)
    val slotsInViewport = visibleCount.coerceAtMost(5)
    val availW = binding.tabsBarScroll.width.takeIf { it > 0 }
        ?: resources.displayMetrics.widthPixels
    val baseTabW = (availW / slotsInViewport).coerceAtLeast(dp(56))
    val remPx = availW % slotsInViewport

    binding.tabsBar.removeAllViews()
    var visibleIdx = 0
    for ((_, view, isVisible) in orderedTabs) {
        val w = if (isVisible) {
            val extra = if (visibleIdx < remPx) 1 else 0
            visibleIdx++
            baseTabW + extra
        } else {
            baseTabW
        }
        val lp = LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.MATCH_PARENT)
        view.visibility = if (isVisible) View.VISIBLE else View.GONE
        binding.tabsBar.addView(view, lp)
    }
    syncTabHighlight()
}

internal fun MainActivity.isTabVisibleInFooterImpl(tab: StudioTab, settings: AppSettingsData): Boolean {
    val footerVisibility = ToolsModifierStore.getTools(this, ToolArea.FOOTER).associate { it.id to it.visible }
    return when (tab) {
        StudioTab.THEMES -> footerVisibility["footer_themes"] ?: settings.footerShowTemplates
        StudioTab.TEXT -> footerVisibility["footer_text"] ?: settings.footerShowText
        StudioTab.IMAGE -> footerVisibility["footer_image"] ?: settings.footerShowImage
        StudioTab.SHAPES -> footerVisibility["footer_shapes"] ?: settings.footerShowShapes
        StudioTab.BG -> footerVisibility["footer_bg"] ?: settings.footerShowBg
        StudioTab.EFFECTS -> settings.effectsEnabled && (footerVisibility["footer_effects"] ?: settings.footerShowEffectsTab)
    }
}

internal fun MainActivity.fallbackVisibleFooterTabImpl(settings: AppSettingsData, preferred: StudioTab? = null): StudioTab {
    if (preferred != null && preferred != StudioTab.EFFECTS && isTabVisibleInFooter(preferred, settings)) {
        return preferred
    }
    for (entry in ToolsModifierStore.getTools(this, ToolArea.FOOTER)) {
        val tab = footerTabForToolId(entry.id)?.first ?: continue
        if (isTabVisibleInFooter(tab, settings)) return tab
    }
    val order = listOf(StudioTab.TEXT, StudioTab.THEMES, StudioTab.IMAGE, StudioTab.SHAPES, StudioTab.BG)
    return order.firstOrNull { isTabVisibleInFooter(it, settings) } ?: StudioTab.TEXT
}

internal fun MainActivity.switchTabImpl(tab: StudioTab) {
    val settings = AppSettingsStore.get(this)
    val resolvedTab = if (tab == StudioTab.EFFECTS && !settings.effectsEnabled) {
        Toast.makeText(this, "Effects drawer is disabled in Settings", Toast.LENGTH_SHORT).show()
        return
    } else tab
    if (resolvedTab != StudioTab.EFFECTS) {
        lastNonEffectsTab = resolvedTab
    }
    activeTab = resolvedTab
    hideStylesPopup()
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    syncTabHighlight()
    renderBottomOptionsStrip()
}

internal fun MainActivity.syncTabHighlightImpl() {
    val dark = ThemeManager.isDark(this)
    val activeColor = ThemeManager.tabActiveColor(dark)
    val inactiveColor = ThemeManager.tabInactiveColor(dark)
    val items = listOf(
        Triple(StudioTab.THEMES, binding.ivTabThemes, binding.tvTabThemes),
        Triple(StudioTab.TEXT, binding.ivTabText, binding.tvTabText),
        Triple(StudioTab.IMAGE, binding.ivTabImage, binding.tvTabImage),
        Triple(StudioTab.SHAPES, binding.ivTabShapes, binding.tvTabShapes),
        Triple(StudioTab.BG, binding.ivTabBg, binding.tvTabBg),
        Triple(StudioTab.EFFECTS, binding.ivTabEffects, binding.tvTabEffects)
    )
    for ((tab, iv, tv) in items) {
        val selected = tab == activeTab
        val tint = if (selected) activeColor else inactiveColor
        iv.alpha = 1f
        tv.alpha = 1f
        iv.setColorFilter(tint)
        tv.setTextColor(tint)
        tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
}

internal fun MainActivity.getBorderlessBgResImpl(): Int {
    cachedBorderlessBgRes?.let { return it }
    val outVal = TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outVal, true)
    return outVal.resourceId.also { cachedBorderlessBgRes = it }
}

internal fun MainActivity.renderBottomOptionsStripImpl() {
    if (isBottomStripInitialized) {
        bottomStripController.render()
    }
}

internal fun MainActivity.openStickersDialogImpl() {
    StickerDialog.show(
        context = this,
        onRequestAddStickers = { onAdded ->
            pendingStickerRefresh = onAdded
            pickCustomStickersLauncher.launch(Unit)
        },
        onStickerSelected = { file, label ->
            val path = file.absolutePath
            val dims = MediaImportHelper.readBitmapDimensions(path)
            val ab = project.activeArtboard()
            val maxSide = (min(ab.width, ab.height) * 0.42f).coerceIn(180f, 440f)
            val scale = min(
                maxSide / dims.first.coerceAtLeast(1),
                maxSide / dims.second.coerceAtLeast(1)
            ).coerceAtMost(1f)
            val w = (dims.first * scale).coerceAtLeast(72f)
            val h = (dims.second * scale).coerceAtLeast(72f)
            activeTab = StudioTab.IMAGE
            lastNonEffectsTab = StudioTab.IMAGE
            addLayer(
                ImageLayer(
                    id = "sticker_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                    name = label.ifBlank { "Sticker" },
                    x = ab.x + ab.width / 2f,
                    y = ab.y + ab.height / 2f,
                    width = w,
                    height = h,
                    uriString = path
                )
            )
        }
    )
}

internal fun MainActivity.startNewBezierImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val prevProject = project
    val prevSelectedId = selectedLayerId
    val ab = project.activeArtboard()
    val bz = BezierLayer(
        id = "bezier_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name = "Bezier Curve",
        x = ab.x + ab.width / 2f,
        y = ab.y + ab.height / 2f,
        width = ab.width * 0.7f,
        height = ab.height * 0.7f
    )
    selectedLayerIds = emptySet()
    selectedLayerId = bz.id
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
    }
    applyProjectLive(project.copy(layers = project.layers + bz))
    syncUi()
    optionExpandController.openTool(
        toolId = "bezier_edit",
        title = "Bezier (Tap to add points)",
        snapshotOverride = prevProject,
        selectedIdOverride = prevSelectedId
    )
}

internal fun MainActivity.openTextEditorForImpl(layer: TextLayer) {
    dismissLayerQuickContextPopup()
    Dialogs.showTextEditorDialog(this, layer.text) { newText ->
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l is TextLayer && l.id == layer.id) {
                    val updated = l.copy(text = newText, name = newText.take(18))
                    PixelLabRenderer.remeasureTextLayer(updated, l, this)
                } else l
            })
        }
    }
}

internal fun MainActivity.openAdvanceImageSizeImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    AdvanceDialogs.showAdvanceImageSizeDialog(this, project) { updated ->
        mutateProject(pushToHistory = true) {
            if (updated.artboards.isNotEmpty()) {
                updated.resizingArtboard(updated.activeArtboard().id, updated.width, updated.height)
            } else {
                updated
            }
        }
        binding.canvasStage.fitToScreen()
    }
}

internal fun MainActivity.openGridSnapSettingsImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val curSettings = AppSettingsStore.get(this)
    AdvanceDialogs.showGridSnapSettingsDialogImpl(
        context = this,
        initialGrid = project.grid,
        project = project,
        selectedGuideIsHorizontal = binding.canvasStage.selectedGuideIsHorizontal,
        selectedGuideIndex = binding.canvasStage.selectedGuideIndex,
        initialAdvancedGrid = curSettings.advancedGridTool,
        onAdvancedGridChange = { en ->
            binding.canvasStage.advancedGridTool = en
            syncGridOverlayState()
        },
        onLiveChange = { g ->
            binding.canvasStage.grid = g
            project = project.copy(grid = g)
            syncFloatingGridBar()
        },
        onConfirm = { g ->
            AppSettingsStore.update(this) {
                it.copy(
                    snapEnabled = g.snap,
                    artboardSnapEnabled = g.artboardSnap,
                    advancedGridTool = binding.canvasStage.advancedGridTool
                )
            }
            mutateProject(pushToHistory = true) { p -> p.copy(grid = g) }
            syncFloatingGridBar()
        }
    )
}

internal fun MainActivity.setupFloatingGridBarImpl() {
    binding.btnGridMagnet.setOnClickListener {
        val nextSnap = !project.grid.snap
        val next = project.grid.copy(snap = nextSnap)
        AppSettingsStore.update(this) { it.copy(snapEnabled = nextSnap) }
        project = project.copy(grid = next)
        binding.canvasStage.project = project
        binding.canvasStage.grid = next
        syncFloatingGridBar()
        saveAutoSave()
    }
    binding.btnGridEditToggle.setOnClickListener {
        binding.canvasStage.gridEditMode = !binding.canvasStage.gridEditMode
        syncFloatingGridBar()
    }
    binding.btnGridAddH.setOnClickListener {
        binding.canvasStage.addGuide(horizontal = true)
        syncFloatingGridBar()
    }
    binding.btnGridSubH.setOnClickListener {
        binding.canvasStage.removeGuide(horizontal = true)
        syncFloatingGridBar()
    }
    binding.btnGridClearH.setOnClickListener {
        binding.canvasStage.clearAxisGuides(horizontal = true)
        syncFloatingGridBar()
    }
    binding.btnGridAddV.setOnClickListener {
        binding.canvasStage.addGuide(horizontal = false)
        syncFloatingGridBar()
    }
    binding.btnGridSubV.setOnClickListener {
        binding.canvasStage.removeGuide(horizontal = false)
        syncFloatingGridBar()
    }
    binding.btnGridClearV.setOnClickListener {
        binding.canvasStage.clearAxisGuides(horizontal = false)
        syncFloatingGridBar()
    }
    binding.btnGridPos.setOnClickListener {
        showGuidePositionDialog()
    }
    binding.btnGridDelGuide.setOnClickListener {
        val res = binding.canvasStage.deleteSelectedGuide()
        if (res == null) {
            Toast.makeText(this, "Tap a guide line to select it first", Toast.LENGTH_SHORT).show()
        }
    }
    binding.btnGridCount.setOnClickListener {
        showGuideCountDialog()
    }
    binding.btnGridSettings.setOnClickListener {
        openGridSnapSettings()
    }
    syncFloatingGridBar()
}

internal fun MainActivity.syncFloatingGridBarImpl() {
    val dark = ThemeManager.isDark(this)
    val gridOn = project.grid.enabled
    binding.btnGrid.alpha = 1f
    val blue = ThemeManager.accentBlue(dark)
    val blueFill = Color.argb(if (dark) 62 else 34, Color.red(blue), Color.green(blue), Color.blue(blue))
    fun makeGridBlueActiveDrawable() = GradientDrawable().apply {
        setColor(blueFill)
        cornerRadius = dp(8).toFloat()
        setStroke(dp(1), blue)
    }

    if (gridOn) {
        binding.btnGrid.background = makeGridBlueActiveDrawable()
        binding.btnGrid.setColorFilter(blue)
    } else {
        val borderlessRes = getBorderlessBgRes()
        if (borderlessRes != 0) {
            binding.btnGrid.setBackgroundResource(borderlessRes)
        } else {
            binding.btnGrid.background = null
        }
        binding.btnGrid.setColorFilter(ThemeManager.textPrimary(dark))
    }
    val showBar = gridOn && !isFullscreen && (!optionExpandController.isOpen() || optionExpandController.activeToolId == "pick_shape")
    binding.floatingGridBar.visibility = if (showBar) View.VISIBLE else View.GONE
    if (!showBar) return

    binding.floatingGridBarCard.background = ThemeManager.floatingBarDrawable(this, dark, 14)
    binding.gridEditDivider.setBackgroundColor(ThemeManager.dividerColor(dark))

    val snapOn = project.grid.snap
    val editOn = binding.canvasStage.gridEditMode
    val txtPri = ThemeManager.textPrimary(dark)
    val danger = ThemeManager.dangerColor(dark)

    binding.btnGridMagnet.background = if (snapOn) makeGridBlueActiveDrawable() else null
    binding.btnGridMagnet.setColorFilter(if (snapOn) blue else txtPri)

    binding.btnGridEditToggle.background = if (editOn) makeGridBlueActiveDrawable() else null
    binding.btnGridEditToggle.setColorFilter(if (editOn) blue else txtPri)

    binding.gridEditDivider.visibility = if (editOn) View.VISIBLE else View.GONE
    binding.gridEditControlsGroup.visibility = if (editOn) View.VISIBLE else View.GONE

    if (editOn) {
        fun boxBg() = ThemeManager.pillDrawable(this, dark, active = false, radiusDp = 8)
        val hasH = project.grid.hGuides.isNotEmpty()
        val hasV = project.grid.vGuides.isNotEmpty()

        binding.btnGridAddH.background = boxBg()
        binding.btnGridAddH.setTextColor(txtPri)
        binding.btnGridSubH.background = boxBg()
        binding.btnGridSubH.setTextColor(txtPri)
        binding.btnGridSubH.alpha = if (hasH) 1f else 0.45f
        binding.btnGridClearH.background = boxBg()
        binding.btnGridClearH.setTextColor(danger)
        binding.btnGridClearH.alpha = if (hasH) 1f else 0.45f

        binding.btnGridAddV.background = boxBg()
        binding.btnGridAddV.setTextColor(txtPri)
        binding.btnGridSubV.background = boxBg()
        binding.btnGridSubV.setTextColor(txtPri)
        binding.btnGridSubV.alpha = if (hasV) 1f else 0.45f
        binding.btnGridClearV.background = boxBg()
        binding.btnGridClearV.setTextColor(danger)
        binding.btnGridClearV.alpha = if (hasV) 1f else 0.45f

        binding.btnGridPos.background = boxBg()
        binding.btnGridPos.setTextColor(txtPri)
        binding.btnGridDelGuide.background = boxBg()
        binding.btnGridDelGuide.setColorFilter(danger)
        binding.btnGridDelGuide.alpha = if (binding.canvasStage.selectedGuideIndex >= 0) 1f else 0.45f
        binding.btnGridCount.background = boxBg()
        binding.btnGridCount.setTextColor(txtPri)
        binding.btnGridSettings.background = boxBg()
        binding.btnGridSettings.setColorFilter(txtPri)
    }
}

internal fun MainActivity.showGuidePositionDialogImpl() {
    val curPos = binding.canvasStage.getSelectedGuidePosition()
    if (curPos == null) {
        Toast.makeText(this, "Tap a guide line on canvas first", Toast.LENGTH_SHORT).show()
        return
    }
    val dark = ThemeManager.isDark(this)
    val initPct = (curPos * 100f).roundToInt().coerceIn(1, 99)
    var curPct = initPct
    var committed = false

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(8))
    }
    val tvVal = TextView(this).apply {
        val axis = if (binding.canvasStage.selectedGuideIsHorizontal) "Horizontal Guide" else "Vertical Guide"
        text = "$axis : $curPct%"
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(dark))
        setPadding(0, 0, 0, dp(8))
    }
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val sb = SeekBar(this).apply {
        max = 98
        progress = curPct - 1
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        ThemeManager.applySeekBarTheme(this, dark)
    }
    fun applyPct(p: Int) {
        curPct = p.coerceIn(1, 99)
        val axis = if (binding.canvasStage.selectedGuideIsHorizontal) "Horizontal Guide" else "Vertical Guide"
        tvVal.text = "$axis : $curPct%"
        sb.progress = curPct - 1
        binding.canvasStage.setSelectedGuidePosition(curPct / 100f)
    }
    val btnMinus = TextView(this).apply {
        text = "−"
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(dark))
        gravity = Gravity.CENTER
        background = ThemeManager.circleButtonDrawable(this@showGuidePositionDialogImpl, dark)
        ThemeManager.styleOutlineCircleView(this)
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        setOnClickListener { applyPct(curPct - 1) }
    }
    val btnPlus = TextView(this).apply {
        text = "+"
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(dark))
        gravity = Gravity.CENTER
        background = ThemeManager.circleButtonDrawable(this@showGuidePositionDialogImpl, dark)
        ThemeManager.styleOutlineCircleView(this)
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        setOnClickListener { applyPct(curPct + 1) }
    }
    sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            if (fromUser) applyPct(p + 1)
        }
        override fun onStartTrackingTouch(s: SeekBar?) = Unit
        override fun onStopTrackingTouch(s: SeekBar?) = Unit
    })
    row.addView(btnMinus)
    row.addView(sb)
    row.addView(btnPlus)
    root.addView(tvVal)
    root.addView(row)

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = this,
        title = "Guide Position",
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                binding.canvasStage.setSelectedGuidePosition(curPos)
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                committed = true
                d.dismiss()
            }
        )
    ) { body, _ ->
        root.setPadding(dp(2), dp(4), dp(2), dp(4))
        body.addView(root)
    }
    scaffold.dialog.setOnDismissListener {
        if (!committed) binding.canvasStage.setSelectedGuidePosition(curPos)
    }
    scaffold.dialog.show()
}

internal fun MainActivity.showGuideCountDialogImpl() {
    val dark = ThemeManager.isDark(this)
    val maxGuides = 500
    var hCount = project.grid.hGuides.size.coerceIn(0, maxGuides)
    var vCount = project.grid.vGuides.size.coerceIn(0, maxGuides)

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(10), dp(18), dp(6))
    }

    fun makeStepper(label: String, initial: Int, onChange: (Int) -> Unit): Pair<LinearLayout, (Int) -> Unit> {
        var count = initial.coerceIn(0, maxGuides)
        var syncing = false
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val tv = TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val etCount = EditText(this).apply {
            setText(count.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = ThemeManager.pillDrawable(this@showGuideCountDialogImpl, dark, active = false, radiusDp = 8)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(32)).apply {
                marginEnd = dp(6)
            }
        }
        val sb = SeekBar(this).apply {
            max = maxGuides
            progress = count
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            ThemeManager.applySeekBarTheme(this, dark)
        }
        fun update(v: Int, syncText: Boolean = true) {
            count = v.coerceIn(0, maxGuides)
            syncing = true
            sb.progress = count
            if (syncText && etCount.text?.toString() != count.toString()) {
                etCount.setText(count.toString())
                etCount.setSelection(etCount.text.length)
            }
            syncing = false
            onChange(count)
        }
        val btnClearAxis = TextView(this).apply {
            text = "×"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.dangerColor(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.pillDrawable(this@showGuideCountDialogImpl, dark, active = false, radiusDp = 8)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { update(0) }
        }
        topRow.addView(tv)
        topRow.addView(etCount)
        topRow.addView(btnClearAxis)

        etCount.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val parsed = s?.toString()?.trim()?.toIntOrNull() ?: return
                val clamped = parsed.coerceIn(0, maxGuides)
                if (clamped != parsed) {
                    update(clamped, syncText = true)
                } else {
                    update(clamped, syncText = false)
                }
            }
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnMinus = TextView(this).apply {
            text = "−"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(this@showGuideCountDialogImpl, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { update(count - 1) }
        }
        val btnPlus = TextView(this).apply {
            text = "+"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(this@showGuideCountDialogImpl, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { update(count + 1) }
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && !syncing) update(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        row.addView(btnMinus)
        row.addView(sb)
        row.addView(btnPlus)
        col.addView(topRow)
        col.addView(row)
        return col to { v: Int -> update(v, syncText = true) }
    }

    val (hView, setH) = makeStepper("Horizontal Guides", hCount) { hCount = it }
    val (vView, setV) = makeStepper("Vertical Guides", vCount) { vCount = it }
    root.addView(hView)
    root.addView(vView)

    val quickRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(4), 0, 0)
    }
    fun addQuick(lbl: String, h: Int, v: Int, isLast: Boolean = false) {
        quickRow.addView(TextView(this).apply {
            text = lbl
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (h == 0 && v == 0) ThemeManager.dangerColor(dark) else ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(this@showGuideCountDialogImpl, dark, active = false, radiusDp = 8)
            setPadding(dp(4), dp(7), dp(4), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (!isLast) marginEnd = dp(5)
            }
            setOnClickListener {
                setH(h)
                setV(v)
            }
        })
    }
    addQuick("2×2", 2, 2)
    addQuick("3×3", 3, 3)
    addQuick("4×4", 4, 4)
    addQuick("5×5", 5, 5)
    addQuick("Clear", 0, 0, isLast = true)
    root.addView(quickRow)

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = this,
        title = "Guide Count",
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
                binding.canvasStage.applyGuideCount(hCount, vCount)
            }
        )
    ) { body, _ ->
        root.setPadding(dp(2), dp(4), dp(2), dp(4))
        body.addView(root)
    }
    scaffold.dialog.show()
}

internal var cachedAdvancedGridTool: Boolean? = null

internal fun MainActivity.applyAppSettingsImpl(settings: AppSettingsData) {
    cachedAdvancedGridTool = settings.advancedGridTool
    binding.canvasStage.advancedGridTool = settings.advancedGridTool
    binding.canvasStage.cutoutHighContrastAnts = settings.cutoutHighContrastAnts
    binding.canvasStage.dragToSelectEnabled = settings.dragToSelectEnabled
    binding.canvasStage.rotationSnapEnabled = settings.rotationSnapEnabled
    if (isLayersDrawerInitialized) {
        layersDrawerController.setMarkToSelectEnabled(settings.markToSelectEnabled)
    }
    rebuildFooterTabs(settings)
    applyMainToolsLayout()

    if (!isTabVisibleInFooter(activeTab, settings)) {
        activeTab = fallbackVisibleFooterTab(settings, preferred = lastNonEffectsTab)
        lastNonEffectsTab = activeTab
        syncTabHighlight()
        if (isOptionExpandInitialized && !optionExpandController.isOpen()) {
            renderBottomOptionsStrip()
        }
    }
    syncGridOverlayState()
}

internal fun MainActivity.syncGridOverlayStateImpl() {
    if (!isBindingInitialized) return
    if (!project.grid.enabled && binding.gridOverlayView.visibility != View.VISIBLE) return
    val advancedGrid = cachedAdvancedGridTool ?: AppSettingsStore.get(this).advancedGridTool.also {
        cachedAdvancedGridTool = it
    }
    val metrics = binding.canvasStage.getViewportMetrics()
    val dark = ThemeManager.isDark(this)
    binding.gridOverlayView.updateState(
        grid = project.grid,
        advancedGridTool = advancedGrid,
        stageLeft = metrics[0],
        stageTop = metrics[1],
        baseScale = metrics[2],
        artboardWidth = metrics[3],
        artboardHeight = metrics[4],
        guideHighlightColor = ThemeManager.accentPrimary(dark)
    )
}

