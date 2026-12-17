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

internal fun MainActivity.openProjectsManagerDialogImpl() {
    Dialogs.showProjectsDialog(
        context = this,
        onRequestImportProject = { onImported -> openImportProjectPicker(onImported) },
        onDisplayedProjectsChanged = {
            bottomStripController.invalidateThemesCache()
            if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                renderBottomOptionsStrip()
            }
        }
    ) { loaded ->
        if (isDestroyed || isFinishing) return@showProjectsDialog
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
        applyLoadedProject(
            nextProject = loaded,
            selectedId = loaded.layers.firstOrNull()?.id,
            pushHistory = true
        )
    }
}

internal fun MainActivity.openAutoSaveHistoryDialogImpl() {
    Dialogs.showAutoSaveHistoryDialog(
        context = this,
        onRestoreProject = { restored ->
            if (isDestroyed || isFinishing) return@showAutoSaveHistoryDialog
            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
            applyLoadedProject(
                nextProject = restored,
                selectedId = restored.layers.lastOrNull()?.id,
                pushHistory = true
            )
        },
        onSwitchToProjects = {
            if (!isDestroyed && !isFinishing) openProjectsManagerDialog()
        }
    )
}

internal fun MainActivity.openAddArtboardDialogImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val ab = project.activeArtboard()
    Dialogs.showAddArtboardDialog(this, ab.width, ab.height) { w, h ->
        mutateProject(pushToHistory = true) { p ->
            p.addingArtboard(w, h)
        }
        binding.canvasStage.fitToScreen()
        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
            optionExpandController.refreshActiveTool()
        }
    }
}

internal fun MainActivity.preferredTabForLayerImpl(layer: CanvasLayer): StudioTab = when (layer) {
    is TextLayer -> StudioTab.TEXT
    is ImageLayer, is DrawingLayer -> StudioTab.IMAGE
    is ShapeLayer, is BezierLayer, is ArrowLayer -> StudioTab.SHAPES
}

internal fun MainActivity.routeTabForLayerSelectionImpl(layer: CanvasLayer, @Suppress("UNUSED_PARAMETER") forceSwitch: Boolean = false) {
    val preferred = preferredTabForLayer(layer)
    if (activeTab != preferred) {
        activeTab = preferred
        lastNonEffectsTab = preferred
    }
}

internal fun MainActivity.setMultiSelectionImpl(ids: Set<String>, updateDrawer: Boolean) {
    val validIds = project.layers.mapTo(HashSet()) { it.id }
    val clean = ids.filterTo(LinkedHashSet()) { it in validIds }
    selectedLayerIds = clean
    if (clean.isNotEmpty()) {
        if (selectedLayerId == null || selectedLayerId !in clean) {
            selectedLayerId = clean.firstOrNull()
        }
        val sel = getSelectedLayer()
        if (sel != null) {
            routeTabForLayerSelection(sel)
        }
    }
    if (updateDrawer && isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(clean, refreshList = false)
    }
    syncUi()
}

internal fun MainActivity.openShapeCreatorImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val prevProject = project
    val prevSelectedId = selectedLayerId
    val ab = project.activeArtboard()
    val side = (min(ab.width, ab.height) * 0.36f).coerceIn(160f, 440f)
    val shapeLayer = ShapeLayer(
        id = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name = "Square",
        x = ab.x + ab.width / 2f,
        y = ab.y + ab.height / 2f,
        width = side,
        height = side,
        shapeLabel = BoundedShapeLabel.RECT,
        color = Color.WHITE,
        fillOpacity = 100
    )
    activeTab = StudioTab.SHAPES
    lastNonEffectsTab = StudioTab.SHAPES
    selectedLayerIds = emptySet()
    selectedLayerId = shapeLayer.id
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
    }
    applyProjectLive(project.copy(layers = project.layers + shapeLayer))
    syncUi()
    optionExpandController.openTool(
        toolId = "pick_shape",
        title = "Shapes",
        snapshotOverride = prevProject,
        selectedIdOverride = prevSelectedId
    )
}

internal fun MainActivity.addNewTextImpl(initial: String) {
    val ab = project.activeArtboard()
    val tl = TextLayer(
        id = "txt_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name = initial.take(18),
        x = ab.x + ab.width / 2f,
        y = ab.y + ab.height / 2f,
        text = initial
    )
    val (nw, nh) = PixelLabRenderer.measureTextBounds(tl, this)
    addLayer(tl.copy(width = nw, height = nh))
}

internal fun MainActivity.addLayerImpl(layer: CanvasLayer) {
    if (isOptionExpandInitialized &&
        optionExpandController.isOpen() &&
        !optionExpandController.isCommittingTool
    ) {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    }
    history.push(project)
    project = project.copy(layers = project.layers + layer)
    selectedLayerIds = emptySet()
    selectedLayerId = layer.id
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
    }
    routeTabForLayerSelection(layer, forceSwitch = true)
    syncUi()
    hasUnsavedAutoSaveChanges = true
    saveAutoSave(immediate = true)
}

internal fun MainActivity.selectLayerImpl(id: String?) {
    selectedLayerId = id
    val sel = getSelectedLayer()
    if (sel != null) {
        routeTabForLayerSelection(sel)
    }
    syncUi()
}

internal fun MainActivity.getSelectedLayerImpl(): CanvasLayer? {
    return project.layers.firstOrNull { it.id == selectedLayerId }
}

internal fun MainActivity.mutateProjectImpl(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState) {
    if (pushToHistory) {
        history.push(project)
    }
    project = transform(project)
    syncUi()
    hasUnsavedAutoSaveChanges = true
    saveAutoSave()
}

internal fun MainActivity.applyLoadedProjectImpl(
        nextProject: ProjectState,
        selectedId: String?,
        pushHistory: Boolean,
        resetToTextTab: Boolean = false
    ) {
    if (pushHistory) {
        history.push(project)
    }
    PixelLabRenderer.clearCache()
    project = nextProject
    selectedLayerIds = emptySet()
    selectedLayerId = selectedId
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
    }
    if (resetToTextTab) {
        activeTab = StudioTab.TEXT
        lastNonEffectsTab = StudioTab.TEXT
    } else if (selectedId != null) {
        val selLayer = nextProject.layers.firstOrNull { it.id == selectedId }
        val targetTab = when (selLayer) {
            is ShapeLayer, is BezierLayer, is ArrowLayer -> StudioTab.SHAPES
            is ImageLayer, is DrawingLayer -> StudioTab.IMAGE
            is TextLayer -> StudioTab.TEXT
            else -> null
        }
        if (targetTab != null && isTabVisibleInFooter(targetTab, AppSettingsStore.get(this))) {
            activeTab = targetTab
            lastNonEffectsTab = targetTab
        }
    }
    binding.canvasStage.resetViewportAndTransientState(fitToCanvas = true)
    binding.canvasStage.grid = project.grid
    syncHandToolUi()
    if (isLayersDrawerInitialized) {
        layersDrawerController.invalidateAllPreviews(clearCache = true, refreshNow = false)
    }
    if (isBottomStripInitialized) {
        bottomStripController.invalidateThemesCache()
    }
    syncUi()
    hasUnsavedAutoSaveChanges = true
    saveAutoSave()
}

internal fun MainActivity.applyProjectLiveImpl(updated: ProjectState) {
    project = updated
    binding.canvasStage.project = project
    if (isLayersDrawerInitialized && layersDrawerController.isDrawerOpen()) {
        mainHandler.removeCallbacks(liveDrawerRefreshRunnable)
        mainHandler.postDelayed(liveDrawerRefreshRunnable, 90L)
    }
    hasUnsavedAutoSaveChanges = true
    saveAutoSave()
}

internal fun MainActivity.syncHandToolUiImpl() {
    val active = binding.canvasStage.zoomModeEnabled
    val dark = ThemeManager.isDark(this)
    if (active) {
        val blue = ThemeManager.accentBlue(dark)
        val blueFill = Color.argb(if (dark) 62 else 34, Color.red(blue), Color.green(blue), Color.blue(blue))
        binding.btnHandTool.background = GradientDrawable().apply {
            setColor(blueFill)
            cornerRadius = dp(8).toFloat()
            setStroke(dp(1), blue)
        }
        binding.btnHandTool.setColorFilter(blue)
        binding.btnHandTool.alpha = 1f
    } else {
        val borderlessRes = getBorderlessBgRes()
        if (borderlessRes != 0) {
            binding.btnHandTool.setBackgroundResource(borderlessRes)
        } else {
            binding.btnHandTool.background = null
        }
        binding.btnHandTool.setColorFilter(ThemeManager.textPrimary(dark))
        binding.btnHandTool.alpha = 1f
    }
}

internal fun MainActivity.syncHistoryButtonsImpl() {
    val inCutout = isOptionExpandInitialized &&
        (optionExpandController.activeToolId == "img_cutout" || optionExpandController.activeToolId == "img_auto_bg")
    val inShapeBuilder = isOptionExpandInitialized && optionExpandController.activeToolId == "shape_builder"
    val canUndo = when {
        inCutout -> binding.canvasStage.canUndoCutout() || history.canUndo()
        inShapeBuilder -> binding.canvasStage.canUndoShapeBuilder() || history.canUndo()
        else -> history.canUndo()
    }
    val canRedo = if (inCutout) {
        binding.canvasStage.canRedoCutout() || history.canRedo()
    } else {
        history.canRedo()
    }
    binding.btnUndo.isEnabled = canUndo
    binding.btnUndo.alpha = if (canUndo) 1f else 0.4f
    binding.btnRedo.isEnabled = canRedo
    binding.btnRedo.alpha = if (canRedo) 1f else 0.4f
}

internal fun MainActivity.syncUiImpl() {
    binding.canvasStage.project = project
    binding.canvasStage.selectedLayerId = selectedLayerId
    binding.canvasStage.selectedLayerIds = selectedLayerIds
    binding.canvasStage.grid = project.grid
    syncFloatingGridBar()
    syncGridOverlayState()
    syncHistoryButtons()

    syncTabHighlight()
    if (!optionExpandController.isOpen()) {
        renderBottomOptionsStrip()
    }
    layersDrawerController.refresh()
    if (!layersDrawerController.isDrawerOpen()) {
        layersDrawerController.prewarmThumbnails(project)
    }
}

internal fun MainActivity.applyBackgroundImageToArtboardWithDimsImpl(path: String, dims: Pair<Int, Int>) {
    val rawW = dims.first.coerceAtLeast(1)
    val rawH = dims.second.coerceAtLeast(1)
    val maxCanvasSide = 8192f
    val scale = min(maxCanvasSide / rawW, maxCanvasSide / rawH).coerceAtMost(1f)
    val artW = (rawW * scale).roundToInt().coerceIn(64, 8192)
    val artH = (rawH * scale).roundToInt().coerceIn(64, 8192)

    mutateProject(pushToHistory = true) { p ->
        val ab = p.activeArtboard()
        val oldW = ab.width.toFloat().coerceAtLeast(1f)
        val oldH = ab.height.toFloat().coerceAtLeast(1f)
        val containedIds = com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
            .findContainedLayerIds(ab, p.layers)
        val scaledLayers = if (ab.width != artW || ab.height != artH) {
            p.layers.map { l ->
                if (l.id in containedIds) {
                    l.copyBase(
                        x = ab.x + ((l.x - ab.x) / oldW) * artW,
                        y = ab.y + ((l.y - ab.y) / oldH) * artH
                    )
                } else l
            }
        } else {
            p.layers
        }
        p.copy(layers = scaledLayers)
            .resizingArtboard(ab.id, artW, artH)
            .withActiveArtboardUpdated { curAb ->
                curAb.copy(
                    background = curAb.background.copy(
                        type = BackgroundType.IMAGE,
                        imageUri = path,
                        imageRotation = 0,
                        flipH = false,
                        flipV = false,
                        cropOriginalUri = null,
                        cropLeft = 0f,
                        cropTop = 0f,
                        cropRight = 1f,
                        cropBottom = 1f,
                        cropStraightenAngle = 0f,
                        cropFlipH = false,
                        cropFlipV = false,
                        cropImageRotation = 0
                    )
                )
            }
    }
    binding.canvasStage.fitToScreen()
}

internal fun MainActivity.saveAutoSaveImpl(immediate: Boolean = false) {
    if (recoveryPromptPending) return
    mainHandler.removeCallbacks(autosaveRunnable)
    if (immediate) {
        hasUnsavedAutoSaveChanges = false
        val snapshotProject = project
        val appCtx = applicationContext
        val dispatched = runCatching {
            autosaveExecutor.execute {
                try {
                    AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotProject, forceHistory = true)
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
            true
        }.getOrDefault(false)
        if (!dispatched) {
            AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotProject, forceHistory = true)
        }
    } else {
        hasUnsavedAutoSaveChanges = true
        mainHandler.postDelayed(autosaveRunnable, 400L)
    }
}

internal fun MainActivity.applyMainToolsLayoutImpl() {
    if (!isBindingInitialized || isFullscreen) return
    val entries = ToolsModifierStore.getTools(this, ToolArea.MAIN_TOOLS)
    val visMap = entries.associate { it.id to it.visible }
    val orderMap = entries.mapIndexed { i, e -> e.id to i }.toMap()

    val showUndo = visMap["main_undo"] ?: true
    val showRedo = visMap["main_redo"] ?: true
    val showGrid = visMap["main_grid"] ?: true
    val showHand = visMap["main_hand_tool"] ?: true
    val showLayers = visMap["main_layers"] ?: true
    val showZoom = visMap["main_zoom_pill"] ?: true

    binding.btnUndo.visibility = if (showUndo) View.VISIBLE else View.GONE
    binding.btnRedo.visibility = if (showRedo) View.VISIBLE else View.GONE
    binding.historyHudDivider.visibility = if (showUndo && showRedo) View.VISIBLE else View.GONE
    binding.historyHudPill.visibility = if (showUndo || showRedo) View.VISIBLE else View.GONE

    val undoIdx = orderMap["main_undo"] ?: 0
    val redoIdx = orderMap["main_redo"] ?: 1
    binding.historyHudPill.removeAllViews()
    if (undoIdx <= redoIdx) {
        binding.historyHudPill.addView(binding.btnUndo)
        binding.historyHudPill.addView(binding.historyHudDivider)
        binding.historyHudPill.addView(binding.btnRedo)
    } else {
        binding.historyHudPill.addView(binding.btnRedo)
        binding.historyHudPill.addView(binding.historyHudDivider)
        binding.historyHudPill.addView(binding.btnUndo)
    }

    binding.btnGrid.visibility = if (showGrid) View.VISIBLE else View.GONE
    binding.btnHandTool.visibility = if (showHand) View.VISIBLE else View.GONE
    binding.canvasToolsHudDivider.visibility = if (showGrid && showHand) View.VISIBLE else View.GONE
    binding.canvasToolsHudPill.visibility = if (showGrid || showHand) View.VISIBLE else View.GONE

    val gridIdx = orderMap["main_grid"] ?: 2
    val handIdx = orderMap["main_hand_tool"] ?: 3
    binding.canvasToolsHudPill.removeAllViews()
    if (gridIdx <= handIdx) {
        binding.canvasToolsHudPill.addView(binding.btnGrid)
        binding.canvasToolsHudPill.addView(binding.canvasToolsHudDivider)
        binding.canvasToolsHudPill.addView(binding.btnHandTool)
    } else {
        binding.canvasToolsHudPill.addView(binding.btnHandTool)
        binding.canvasToolsHudPill.addView(binding.canvasToolsHudDivider)
        binding.canvasToolsHudPill.addView(binding.btnGrid)
    }

    binding.btnLayers.visibility = if (showLayers) View.VISIBLE else View.GONE
    binding.zoomControlPill.visibility = if (showZoom) View.VISIBLE else View.GONE
    binding.zoomControlPill.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
        gravity = Gravity.TOP or Gravity.LEFT
        leftMargin = dp(12)
        rightMargin = 0
    }
    binding.btnLayers.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
        gravity = Gravity.TOP or Gravity.RIGHT
        leftMargin = 0
        rightMargin = dp(12)
    }
}

internal fun MainActivity.convertSelectedTextToShapesImpl() {
    val sel = getSelectedLayer() as? TextLayer ?: run {
        Toast.makeText(this, "Select a Text layer first", Toast.LENGTH_SHORT).show()
        return
    }
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val result = TextToShapeConverter.convertTextLayer(this, sel)
    if (result.shapes.isEmpty()) {
        Toast.makeText(this, "Unable to extract vector shapes from this text", Toast.LENGTH_SHORT).show()
        return
    }
    mutateProject(pushToHistory = true) { p ->
        val idx = p.layers.indexOfFirst { it.id == sel.id }
        val nextLayers = if (idx >= 0) {
            ArrayList<CanvasLayer>(p.layers.size + result.shapes.size).apply {
                addAll(p.layers.subList(0, idx))
                addAll(result.shapes)
                addAll(p.layers.subList(idx + 1, p.layers.size))
            }
        } else {
            p.layers + result.shapes
        }
        MultiSelectAndArtboardMath.pruneEmptyFolders(
            p.copy(
                layers = nextLayers,
                layerGroups = p.layerGroups + result.groups
            )
        )
    }
    if (isTabVisibleInFooter(StudioTab.SHAPES, AppSettingsStore.get(this))) {
        activeTab = StudioTab.SHAPES
        lastNonEffectsTab = StudioTab.SHAPES
    }
    val firstShape = result.shapes.first()
    selectedLayerIds = emptySet()
    binding.canvasStage.activeEnteredGroupId = firstShape.groupId
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(emptySet())
    }
    selectLayer(firstShape.id)
    Toast.makeText(this, "Converted to ${result.shapes.size} vector shape(s)", Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.isIncomingShareIntentImpl(intent: Intent?): Boolean {
    val action = intent?.action ?: return false
    return action == Intent.ACTION_SEND || action == Intent.ACTION_SEND_MULTIPLE || action == Intent.ACTION_VIEW
}

internal fun MainActivity.extractSharedImageUrisImpl(intent: Intent): List<Uri> {
    val out = ArrayList<Uri>()
    val seen = HashSet<String>()
    fun addUnique(uri: Uri?) {
        if (uri != null && seen.add(uri.toString())) {
            out.add(uri)
        }
    }
    when (intent.action) {
        Intent.ACTION_SEND -> {
            addUnique(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        }
        Intent.ACTION_SEND_MULTIPLE -> {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                ?.forEach { addUnique(it) }
        }
        Intent.ACTION_VIEW -> {
            addUnique(intent.data)
        }
    }
    if (out.isEmpty()) {
        intent.clipData?.let { cd ->
            for (i in 0 until cd.itemCount) {
                addUnique(cd.getItemAt(i).uri)
            }
        }
    }
    return out
}

internal fun MainActivity.handleIncomingShareIntentImpl(intent: Intent?) {
    if (intent == null || !isIncomingShareIntent(intent)) return
    val uris = extractSharedImageUris(intent)
    if (uris.isEmpty()) {
        Toast.makeText(this, "No image received from share", Toast.LENGTH_SHORT).show()
        return
    }
    recoveryPromptPending = false
    if (isOptionExpandInitialized) {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    }
    val asArtboard = intent.component?.className?.endsWith("ShareImportAsArtboardAlias") == true
    if (asArtboard) {
        importSharedImagesAsArtboards(uris)
    } else {
        val single = uris.singleOrNull()
        if (single != null) {
            openUniversalDesignUri(single)
        } else {
            importMultipleLayerImages(uris)
        }
    }
}

internal fun MainActivity.importSharedImagesAsArtboardsImpl(uris: List<Uri>) {
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val entries = ArrayList<Triple<String, Pair<Int, Int>, String>>(uris.size)
            for (uri in uris) {
                val localPath = MediaImportHelper.copyUriToLocalCache(appCtx, uri, "ab_share") ?: continue
                val dims = MediaImportHelper.readBitmapDimensions(localPath)
                val title = MediaImportHelper.resolveUriDisplayName(appCtx, uri)?.take(24) ?: "Shared Artboard"
                entries.add(Triple(localPath, dims, title))
            }
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (entries.isEmpty()) {
                    Toast.makeText(this, "Failed to import shared image as artboard", Toast.LENGTH_SHORT).show()
                    return@post
                }
                mutateProject(pushToHistory = true) { p ->
                    var next = p
                    for ((path, dims, title) in entries) {
                        val rawW = dims.first.coerceAtLeast(1)
                        val rawH = dims.second.coerceAtLeast(1)
                        val scale = min(8192f / rawW, 8192f / rawH).coerceAtMost(1f)
                        val artW = (rawW * scale).roundToInt().coerceIn(64, 8192)
                        val artH = (rawH * scale).roundToInt().coerceIn(64, 8192)
                        val abBg = com.tzerone.tzphotoedit.model.BackgroundState(
                            type = BackgroundType.IMAGE,
                            imageUri = path,
                            imageRotation = 0,
                            flipH = false,
                            flipV = false
                        )
                        next = next.addingArtboard(artW, artH, name = title, bg = abBg)
                    }
                    next
                }
                binding.canvasStage.fitToScreen()
                if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                    optionExpandController.refreshActiveTool()
                }
                val msg = if (entries.size == 1) {
                    "Imported shared image as Artboard"
                } else {
                    "Created ${entries.size} artboards from shared images"
                }
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

