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
import com.tzerone.tzphotoedit.model.SavedShapeTemplate
import com.tzerone.tzphotoedit.model.ShapeTemplateCodec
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
import android.text.TextUtils
import com.tzerone.tzphotoedit.MainActivity
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.ui.dialogs.ArtboardDialogs

internal fun MainActivity.setupCanvasStageImpl() {
    binding.canvasStage.project = project
    binding.canvasStage.selectedLayerId = selectedLayerId
    binding.canvasStage.selectedLayerIds = selectedLayerIds
    binding.canvasStage.grid = project.grid
    binding.canvasStage.isDarkTheme = ThemeManager.isDark(this)

    binding.canvasStage.onViewportOrGridChanged = {
        syncGridOverlayState()
    }
    binding.canvasStage.onActiveSnapGuidesChanged = { gx, gy ->
        binding.gridOverlayView.setActiveSnapGuides(gx, gy)
    }
    binding.canvasStage.onGridChanged = { g ->
        project = project.copy(grid = g)
        binding.canvasStage.project = project
        syncFloatingGridBar()
        syncGridOverlayState()
        saveAutoSave()
    }
    binding.canvasStage.onGuideSelected = { _, _, _ ->
        syncFloatingGridBar()
    }

    binding.canvasStage.onEnteredGroupChanged = { _ ->
        if (isLayersDrawerInitialized) {
            layersDrawerController.refresh()
        }
    }
    binding.canvasStage.onLayerSelected = { id ->
        hideStylesPopup()
        if (!(isOptionExpandInitialized &&
                optionExpandController.isOpen() &&
                optionExpandController.activeToolId != null &&
                binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL)
        ) {
            val wasSameSingle = (id != null && selectedLayerId == id && selectedLayerIds.isEmpty())
            if (id == null) {
                dismissLayerQuickContextPopup()
                binding.canvasStage.activeEnteredGroupId = null
                selectedLayerIds = emptySet()
                selectedLayerId = null
                layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                syncUi()
            } else {
                selectedLayerIds = emptySet()
                layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                if (!wasSameSingle) {
                    selectLayer(id)
                    if (binding.layersDrawer.visibility == View.VISIBLE) {
                        binding.layersRecycler.post {
                            if (!isDestroyed && !isFinishing && isLayersDrawerInitialized) {
                                layersDrawerController.scrollToSelectedLayer(smooth = true)
                            }
                        }
                    }
                } else {
                    binding.canvasStage.selectedLayerId = id
                    binding.canvasStage.selectedLayerIds = emptySet()
                    binding.canvasStage.invalidate()
                }
            }
        }
    }
    binding.canvasStage.onMultiLayerSelected = { ids ->
        hideStylesPopup()
        if (!(isOptionExpandInitialized &&
                optionExpandController.isOpen() &&
                optionExpandController.activeToolId != null &&
                binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL)
        ) {
            if (ids == selectedLayerIds && !(ids.isEmpty() && selectedLayerId != null)) {
                binding.canvasStage.invalidate()
            } else {
                setMultiSelection(ids, updateDrawer = true)
                if (ids.isEmpty()) {
                    dismissLayerQuickContextPopup()
                } else if (binding.layersDrawer.visibility == View.VISIBLE) {
                    binding.layersRecycler.post {
                        if (!isDestroyed && !isFinishing && isLayersDrawerInitialized) {
                            layersDrawerController.scrollToSelectedLayer(smooth = true)
                        }
                    }
                }
            }
        }
    }
    binding.canvasStage.onMultiLayersMoved = { moves ->
        project = project.copy(
            layers = project.layers.map { l ->
                val pos = moves[l.id]
                if (pos != null) l.copyBase(x = pos.first, y = pos.second) else l
            }
        )
        binding.canvasStage.project = project
    }
    binding.canvasStage.onMultiLayersTransformed = { updatedLayers ->
        project = project.copy(layers = updatedLayers)
        binding.canvasStage.project = project
    }
    binding.canvasStage.onArtboardSelected = { abId ->
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        project = project.selectingArtboard(abId)
        syncUi()
        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
            optionExpandController.refreshActiveTool()
        }
    }
    binding.canvasStage.onArtboardMoved = { abId, nx, ny, containedIds ->
        project = project.movingArtboard(
            artboardId = abId,
            newX = nx,
            newY = ny,
            moveContainedLayers = true,
            precomputedContainedIds = containedIds
        )
        binding.canvasStage.project = project
    }
    binding.canvasStage.onArtboardBoundsChanged = { abId, nx, ny, nw, nh ->
        project = project.resizingArtboardBounds(abId, nx, ny, nw, nh)
        binding.canvasStage.project = project
    }
    binding.canvasStage.onBeforeTransform = {
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        if (isOptionExpandInitialized &&
            optionExpandController.isOpen() &&
            binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL
        ) {
            optionExpandController.flushPendingSnapshotBeforeExternalTransform()
        }
        history.push(project)
        syncHistoryButtons()
    }
    binding.canvasStage.onLayerTransform = { updatedLayer ->
        project = project.copy(
            layers = project.layers.map { if (it.id == updatedLayer.id) updatedLayer else it }
        )
        binding.canvasStage.project = project
    }
    binding.canvasStage.onTransformEnd = {
        saveAutoSave()
        layersDrawerController.refresh()
        if (!layersDrawerController.isDrawerOpen()) {
            layersDrawerController.prewarmThumbnails(project)
        }
        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
            optionExpandController.refreshActiveTool()
        }
    }
    binding.canvasStage.onDoubleTapText = { textLayer ->
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        openTextEditorFor(textLayer)
    }
    binding.canvasStage.onLayerLongPressContextMenu = { _, _ ->
        hideStylesPopup()
        binding.canvasStage.post { showLayerQuickContextPopup() }
    }
    binding.canvasStage.onZoomChanged = { pct, _ ->
        dismissLayerQuickContextPopup()
        binding.zoomIndicatorPill.text = "$pct%"
    }
    binding.btnZoomOut.setOnClickListener {
        hideStylesPopup()
        binding.canvasStage.zoomOut()
    }
    binding.zoomIndicatorPill.setOnClickListener {
        hideStylesPopup()
        binding.canvasStage.resetZoomToFit()
    }
    binding.btnZoomIn.setOnClickListener {
        hideStylesPopup()
        binding.canvasStage.zoomIn()
    }
}

internal fun MainActivity.setupTopBarImpl() {
    binding.btnHeaderAdd.setOnClickListener { anchor ->
        hideStylesPopup()
        val items = listOf(
            CompactDropdown.ActionItem("new_tab", "New Tab"),
            CompactDropdown.ActionItem("open_files", "Open Files"),
            CompactDropdown.ActionItem("import_image", "Import Image")
        )
        CompactDropdown.showActionMenu(
            context = this,
            anchor = anchor,
            items = items,
            align = CompactDropdown.PopupAlign.END
        ) { item, _ ->
            when (item.id) {
                "new_tab" -> showNewTabDialog()
                "open_files" -> openUniversalDesignFilesPicker()
                "import_image" -> {
                    reselectingImageLayerId = null
                    pickMultipleLayerImagesLauncher.launch(Unit)
                }
            }
        }
    }

    binding.btnSave.setOnClickListener { anchor ->
        hideStylesPopup()
        val items = buildList {
            add(CompactDropdown.ActionItem("1", getString(R.string.save_project)))
            add(CompactDropdown.ActionItem("save_file", "Save as File"))
            add(CompactDropdown.ActionItem("2", getString(R.string.save_image)))
            if (project.effectiveArtboards().size > 1) {
                add(CompactDropdown.ActionItem("5", "Export All Artboards (Images)"))
                add(CompactDropdown.ActionItem("6", "Export All as ZIP"))
            }
        }
        CompactDropdown.showActionMenu(
            context = this,
            anchor = anchor,
            items = items,
            align = CompactDropdown.PopupAlign.END
        ) { item, _ ->
            when (item.id) {
                "1" -> Dialogs.showSaveProjectDialog(this, project) { name ->
                    project = project.copy(name = name)
                    renderDocumentTabsBar()
                    bottomStripController.invalidateThemesCache()
                    if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                        renderBottomOptionsStrip()
                    }
                }
                "save_file" -> Dialogs.showSaveAsFileDialog(this, project)
                "2" -> Dialogs.showExportDialog(this, project, initialExportScope = 0) { adv ->
                    project = project.copy(advanceSize = adv)
                }
                "5" -> Dialogs.showExportDialog(this, project, initialExportScope = 1) { adv ->
                    project = project.copy(advanceSize = adv)
                }
                "6" -> Dialogs.showExportDialog(this, project, initialExportScope = 2) { adv ->
                    project = project.copy(advanceSize = adv)
                }
            }
        }
    }

    syncHandToolUi()
    binding.btnHandTool.setOnClickListener {
        hideStylesPopup()
        val next = !binding.canvasStage.zoomModeEnabled
        binding.canvasStage.zoomModeEnabled = next
        syncHandToolUi()
    }

    binding.btnMore.setOnClickListener { anchor ->
        hideStylesPopup()
        val items = listOf(
            CompactDropdown.ActionItem("10", "Settings"),
            CompactDropdown.ActionItem("theme", "Dark Mode", isSwitch = true, isChecked = ThemeManager.isDark(this)),
            CompactDropdown.ActionItem("1", "Image Size"),
            CompactDropdown.ActionItem("2", "Advance Image Size"),
            CompactDropdown.ActionItem("3", "Grid & Snap"),
            CompactDropdown.ActionItem("5", getString(R.string.save_project)),
            CompactDropdown.ActionItem("6", getString(R.string.my_projects)),
            CompactDropdown.ActionItem("11", getString(R.string.auto_save_history)),
            CompactDropdown.ActionItem("7", "Fullscreen"),
            CompactDropdown.ActionItem("8", "Reset Canvas")
        )
        CompactDropdown.showActionMenu(
            context = this,
            anchor = anchor,
            items = items,
            align = CompactDropdown.PopupAlign.END
        ) { item, nextChecked ->
            when (item.id) {
                "10" -> openSettingsDialog()
                "theme" -> {
                    ThemeManager.setDark(this, nextChecked)
                    bottomStripController.invalidateThemesCache()
                    applyAppTheme()
                }
                "1" -> {
                    val ab = project.activeArtboard()
                    Dialogs.showImageSizeDialog(this, ab.width, ab.height) { nw, nh ->
                        mutateProject(pushToHistory = true) { p ->
                            p.resizingArtboard(p.activeArtboard().id, nw, nh)
                        }
                        binding.canvasStage.fitToScreen()
                    }
                }
                "2" -> openAdvanceImageSize()
                "3" -> openGridSnapSettings()
                "5" -> Dialogs.showSaveProjectDialog(this, project) { name ->
                    project = project.copy(name = name)
                    bottomStripController.invalidateThemesCache()
                    if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                        renderBottomOptionsStrip()
                    }
                }
                "6" -> openProjectsManagerDialog()
                "11" -> openAutoSaveHistoryDialog()
                "7" -> setFullscreen(true)
                "8" -> {
                    Dialogs.showConfirmDialog(
                        context = this,
                        title = "Confirmation :",
                        message = "Are you sure you want to reset the canvas? All unsaved edits will be lost."
                    ) {
                        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                        val resetSettings = AppSettingsStore.get(this)
                        val defaultProj = createDefaultPresetProject().let {
                            it.copy(
                                grid = it.grid.copy(
                                    snap = resetSettings.snapEnabled,
                                    artboardSnap = resetSettings.artboardSnapEnabled
                                )
                            )
                        }
                        binding.layersDrawer.visibility = View.GONE
                        applyLoadedProject(
                            nextProject = defaultProj,
                            selectedId = defaultProj.layers.firstOrNull()?.id,
                            pushHistory = true,
                            resetToTextTab = true
                        )
                        syncLayersButtonUi()
                        saveAutoSave(immediate = true)
                    }
                }
            }
        }
    }

    binding.btnUndo.setOnClickListener {
        hideStylesPopup()
        if ((optionExpandController.activeToolId == "img_cutout" || optionExpandController.activeToolId == "img_auto_bg") && binding.canvasStage.canUndoCutout()) {
            if (binding.canvasStage.undoCutoutStep()) {
                syncHistoryButtons()
                return@setOnClickListener
            }
        }
        if (optionExpandController.activeToolId == "shape_builder" && binding.canvasStage.canUndoShapeBuilder()) {
            if (binding.canvasStage.undoShapeBuilder()) {
                optionExpandController.refreshActiveTool()
                syncHistoryButtons()
                return@setOnClickListener
            }
        }
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val prev = history.undo(project)
        if (prev != null) {
            val projectChanged = prev.id != project.id
            if (projectChanged) {
                PixelLabRenderer.clearCache()
            }
            project = prev
            if (project.layers.none { it.id == selectedLayerId }) {
                selectedLayerId = project.layers.lastOrNull()?.id
            }
            val validIds = project.layers.mapTo(HashSet()) { it.id }
            selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
            if (isLayersDrawerInitialized) {
                layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
            }
            if (projectChanged) {
                binding.canvasStage.resetViewportAndTransientState(fitToCanvas = true)
                syncHandToolUi()
            }
            syncUi()
            saveAutoSave()
        } else {
            Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show()
        }
    }

    binding.btnRedo.setOnClickListener {
        hideStylesPopup()
        if ((optionExpandController.activeToolId == "img_cutout" || optionExpandController.activeToolId == "img_auto_bg") && binding.canvasStage.canRedoCutout()) {
            if (binding.canvasStage.redoCutoutStep()) {
                syncHistoryButtons()
                return@setOnClickListener
            }
        }
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val next = history.redo(project)
        if (next != null) {
            val projectChanged = next.id != project.id
            if (projectChanged) {
                PixelLabRenderer.clearCache()
            }
            project = next
            if (project.layers.none { it.id == selectedLayerId }) {
                selectedLayerId = project.layers.lastOrNull()?.id
            }
            val validIds = project.layers.mapTo(HashSet()) { it.id }
            selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
            if (isLayersDrawerInitialized) {
                layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
            }
            if (projectChanged) {
                binding.canvasStage.resetViewportAndTransientState(fitToCanvas = true)
                syncHandToolUi()
            }
            syncUi()
            saveAutoSave()
        } else {
            Toast.makeText(this, "Nothing to redo", Toast.LENGTH_SHORT).show()
        }
    }

    binding.btnGrid.setOnClickListener {
        hideStylesPopup()
        val nextGrid = project.grid.copy(enabled = !project.grid.enabled)
        project = project.copy(grid = nextGrid)
        binding.canvasStage.project = project
        binding.canvasStage.grid = nextGrid
        if (!nextGrid.enabled) {
            binding.canvasStage.gridEditMode = false
        }
        syncFloatingGridBar()
        saveAutoSave()
    }

    binding.btnExitFullscreen.setOnClickListener {
        setFullscreen(false)
    }

    binding.btnLayers.setOnClickListener {
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        layersDrawerController.toggleDrawer()
    }
}

internal fun MainActivity.setupStylesPopupImpl() {
    binding.btnPopupBrowse.setOnClickListener {
        hideStylesPopup()
        if (activeTab == StudioTab.SHAPES) {
            Dialogs.showShapeTemplatesDialog(
                context = this,
                project = project,
                onApplyTemplate = { tpl ->
                    applySavedShapeTemplate(tpl)
                },
                onRequestImportTemplates = { fixedDialogHeight, onImported ->
                    Dialogs.showImportJsonSourceDialog(
                        context = this,
                        title = "Import Shape Templates JSON",
                        folderType = AppStorageManager.JsonFolderType.SHAPE_TEMPLATES,
                        isNested = true,
                        fixedHeight = fixedDialogHeight
                    ) { raw ->
                        runCatching {
                            val imported = ShapeTemplateCodec.importTemplatesJson(raw)
                            if (imported.isEmpty()) {
                                Toast.makeText(this, "No valid shape templates found in JSON", Toast.LENGTH_SHORT).show()
                            } else {
                                onImported(imported)
                            }
                        }.onFailure {
                            Toast.makeText(this, "Invalid shape templates JSON file", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onRequestExportTemplates = { allMyTemplates, preselectedIds, fixedDialogHeight ->
                    Dialogs.showExportShapeTemplatesSelectionDialog(
                        context = this,
                        templates = allMyTemplates,
                        preselectedIds = preselectedIds,
                        isNested = true,
                        fixedHeight = fixedDialogHeight
                    )
                }
            )
            return@setOnClickListener
        }
        Dialogs.showStylesDialog(
            context = this,
            project = project,
            onApplySavedStyle = { savedStyle ->
                applySavedTextStyle(savedStyle)
            },
            onApplyAssetStyle = { assetStyle ->
                applyTemplateTextLayer(assetStyle.template)
            },
            onRequestImportStyles = { fixedDialogHeight, onImported ->
                Dialogs.showImportJsonSourceDialog(
                    context = this,
                    title = "Import Text Styles JSON",
                    folderType = AppStorageManager.JsonFolderType.TEXT_STYLES,
                    isNested = true,
                    fixedHeight = fixedDialogHeight
                ) { raw ->
                    runCatching {
                        val imported = JsonPresetCodec.importStylesJson(raw)
                        if (imported.isEmpty()) {
                            Toast.makeText(this, "No valid styles found in JSON", Toast.LENGTH_SHORT).show()
                        } else {
                            onImported(imported)
                        }
                    }.onFailure {
                        Toast.makeText(this, "Invalid styles JSON file", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onRequestExportStyles = { allMyStyles, preselectedIds, fixedDialogHeight ->
                Dialogs.showExportTextStylesSelectionDialog(
                    context = this,
                    styles = allMyStyles,
                    preselectedIds = preselectedIds,
                    isNested = true,
                    fixedHeight = fixedDialogHeight
                )
            }
        )
    }

    binding.btnPopupSave.setOnClickListener {
        hideStylesPopup()
        if (activeTab == StudioTab.SHAPES) {
            val gMap = project.groupMap()
            val multiShapes = if (selectedLayerIds.size >= 2) {
                project.layers.filterIsInstance<ShapeLayer>().filter { it.id in selectedLayerIds }
            } else emptyList()

            val shapesToSave: List<ShapeLayer>
            val groupTitle: String
            if (multiShapes.size >= 2) {
                shapesToSave = multiShapes
                val commonGid = multiShapes.firstOrNull()?.groupId?.takeIf { gid ->
                    multiShapes.all { it.groupId == gid } && gMap[gid]?.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
                }
                groupTitle = commonGid?.let { gMap[it]?.name } ?: "Grouped Shapes (${multiShapes.size})"
            } else {
                val sel = getSelectedLayer() as? ShapeLayer
                if (sel == null) {
                    Toast.makeText(this, "Select a shape or grouped shapes first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                var topGroup: com.tzerone.tzphotoedit.model.LayerGroup? = null
                var curGid = sel.groupId
                val seenG = HashSet<String>()
                while (curGid != null && seenG.add(curGid)) {
                    val g = gMap[curGid] ?: break
                    if (g.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP) {
                        topGroup = g
                        curGid = g.parentGroupId
                    } else {
                        break
                    }
                }
                val grpMemberIds = topGroup?.let { project.collectLayerIdsInGroup(it.id) }.orEmpty()
                val grpShapes = if (grpMemberIds.size >= 2) {
                    project.layers.filterIsInstance<ShapeLayer>().filter { it.id in grpMemberIds }
                } else emptyList()
                if (grpShapes.size >= 2) {
                    shapesToSave = grpShapes
                    groupTitle = topGroup?.name?.ifBlank { "Grouped Shapes (${grpShapes.size})" }
                        ?: "Grouped Shapes (${grpShapes.size})"
                } else {
                    shapesToSave = listOf(sel)
                    groupTitle = sel.name
                }
            }

            val confirmMsg = if (shapesToSave.size >= 2) {
                "Save the grouped shapes (${shapesToSave.size} shapes) as a new template ?"
            } else {
                "Save the current shape as a new template ?"
            }
            Dialogs.showConfirmDialog(
                context = this,
                title = "Confirmation :",
                message = confirmMsg
            ) {
                val tpl = if (shapesToSave.size >= 2) {
                    SavedShapeTemplate.fromGroupedShapes(shapesToSave, groupName = groupTitle)
                } else {
                    SavedShapeTemplate.fromShapeLayer(shapesToSave.first())
                }
                ShapeTemplateCodec.appendMyTemplate(this, tpl)
                com.tzerone.tzphotoedit.ui.dialogs.ShapeTemplateBrowserDialog.invalidateCache()
                Toast.makeText(this, "Saved to My Shape Templates!", Toast.LENGTH_SHORT).show()
            }
            return@setOnClickListener
        }
        val sel = getSelectedLayer() as? TextLayer ?: return@setOnClickListener
        Dialogs.showConfirmDialog(
            context = this,
            title = "Confirmation :",
            message = "Save the current text as a new style ?"
        ) {
            val style = SavedTextStyle.fromTextLayer(sel)
            JsonPresetCodec.appendMyStyle(this, style)
            Toast.makeText(this, "Saved to My Styles!", Toast.LENGTH_SHORT).show()
        }
    }
}

internal fun MainActivity.toggleStylesPopupImpl() {
    if (binding.stylesPopup.visibility == View.VISIBLE) {
        hideStylesPopup()
    } else {
        binding.stylesPopup.animate().cancel()
        binding.stylesPopup.clearAnimation()
        binding.stylesPopup.visibility = View.VISIBLE
        binding.stylesPopup.alpha = 0f
        binding.stylesPopup.translationY = dp(8).toFloat()
        binding.stylesPopup.scaleX = 0.94f
        binding.stylesPopup.scaleY = 0.94f
        binding.stylesPopup.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(170L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
            .withLayer()
            .start()
    }
}

internal fun MainActivity.hideStylesPopupImpl() {
    activeLayerQuickPopup?.dismiss()
    activeLayerQuickPopup = null
    if (binding.stylesPopup.visibility == View.VISIBLE) {
        binding.stylesPopup.animate().cancel()
        binding.stylesPopup.clearAnimation()
        binding.stylesPopup.animate()
            .alpha(0f)
            .translationY(dp(6).toFloat())
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(115L)
            .withLayer()
            .withEndAction {
                if (isDestroyed || isFinishing) return@withEndAction
                binding.stylesPopup.visibility = View.GONE
                binding.stylesPopup.alpha = 1f
                binding.stylesPopup.translationY = 0f
                binding.stylesPopup.scaleX = 1f
                binding.stylesPopup.scaleY = 1f
            }
            .start()
    }
}

internal fun MainActivity.applySavedTextStyleImpl(s: SavedTextStyle) {
    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds
    } else {
        setOfNotNull((getSelectedLayer() as? TextLayer)?.id)
    }
    if (targetIds.isEmpty()) return
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map { l ->
            if (l is TextLayer && l.id in targetIds) {
                val applied = s.applyTo(l)
                PixelLabRenderer.remeasureTextLayer(applied, l, this)
            } else l
        })
    }
}

internal fun MainActivity.applySavedShapeTemplateImpl(t: SavedShapeTemplate) {
    if (t.isGroupedTemplate) {
        val ab = project.activeArtboard()
        val cx = ab.x + ab.width / 2f
        val cy = ab.y + ab.height / 2f
        val (newGroup, createdLayers) = t.toNewGroupedLayers(cx, cy)
        val createdIds = createdLayers.mapTo(LinkedHashSet()) { it.id }
        mutateProject(pushToHistory = true) { p ->
            p.copy(
                layerGroups = p.layerGroups + newGroup,
                layers = p.layers + createdLayers
            )
        }
        selectedLayerIds = createdIds
        selectedLayerId = createdLayers.firstOrNull()?.id
        syncUi()
        return
    }
    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds
    } else {
        setOfNotNull((getSelectedLayer() as? ShapeLayer)?.id)
    }
    if (targetIds.isEmpty()) {
        val ab = project.activeArtboard()
        val newLayer = t.toNewShapeLayer(ab.x + ab.width / 2f, ab.y + ab.height / 2f)
        addLayer(newLayer)
        return
    }
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map { l ->
            if (l is ShapeLayer && l.id in targetIds) {
                t.applyTo(l)
            } else l
        })
    }
}

internal fun MainActivity.applyTemplateTextLayerImpl(template: TextLayer) {
    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds
    } else {
        setOfNotNull((getSelectedLayer() as? TextLayer)?.id)
    }
    if (targetIds.isEmpty()) return
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map { l ->
            if (l is TextLayer && l.id in targetIds) {
                val applied = l.copy(
                    fontName = template.fontName,
                    bold = template.bold,
                    italic = template.italic,
                    underline = template.underline,
                    strikethrough = template.strikethrough,
                    letterSpacing = template.letterSpacing,
                    fillType = template.fillType,
                    colorEnabled = template.colorEnabled,
                    color = template.color,
                    gradient = template.gradient,
                    textureUri = template.textureUri,
                    stroke = template.stroke,
                    shadow = template.shadow,
                    innerShadow = template.innerShadow,
                    emboss = template.emboss,
                    background = template.background,
                    threeD = template.threeD,
                    threeDShadow = template.threeDShadow,
                    reflection = template.reflection,
                    blendMode = template.blendMode,
                    shining = template.shining,
                    glow = template.glow,
                    relight = template.relight,
                    rimLight = template.rimLight,
                    colorGrading = template.colorGrading
                )
                PixelLabRenderer.remeasureTextLayer(applied, l, this)
            } else l
        })
    }
}


internal data class DocumentTabSession(
    val tabId: String,
    var project: ProjectState,
    var selectedLayerId: String?,
    var selectedLayerIds: Set<String>,
    var history: HistoryManager,
    var zoom: Float? = null,
    var panX: Float? = null,
    var panY: Float? = null
)

internal fun MainActivity.ensureInitialDocumentTab() {
    if (documentTabs.isEmpty()) {
        val tabId = "tab_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        documentTabs.add(
            DocumentTabSession(
                tabId = tabId,
                project = project,
                selectedLayerId = selectedLayerId,
                selectedLayerIds = selectedLayerIds,
                history = history
            )
        )
        activeDocumentTabId = tabId
    }
    renderDocumentTabsBar()
}

internal fun MainActivity.syncActiveTabState() {
    val activeId = activeDocumentTabId ?: return
    val idx = documentTabs.indexOfFirst { it.tabId == activeId }
    if (idx < 0) return
    val tab = documentTabs[idx]
    tab.project = project
    tab.selectedLayerId = selectedLayerId
    tab.selectedLayerIds = selectedLayerIds
    tab.history = history
    if (isBindingInitialized) {
        tab.zoom = binding.canvasStage.zoom
        tab.panX = binding.canvasStage.panX
        tab.panY = binding.canvasStage.panY
    }
}

internal fun MainActivity.openProjectInNewTab(
    nextProject: ProjectState,
    selectedId: String? = nextProject.layers.lastOrNull()?.id,
    replaceIfBlankInitial: Boolean = false
) {
    ensureInitialDocumentTab()
    syncActiveTabState()

    val canReplaceBlank = replaceIfBlankInitial &&
        documentTabs.size == 1 &&
        project.id == "proj_default" &&
        !history.canUndo() &&
        project.layers.size <= 1 &&
        (project.layers.isEmpty() || project.layers.first().name == "New Text" || project.layers.first().id == "txt_default")

    if (canReplaceBlank) {
        val cur = documentTabs[0]
        cur.project = nextProject
        cur.selectedLayerId = selectedId
        cur.selectedLayerIds = emptySet()
        cur.history = HistoryManager()
        cur.zoom = null
        cur.panX = null
        cur.panY = null
        history = cur.history
    } else {
        val newTabId = "tab_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        val newHistory = HistoryManager()
        documentTabs.add(
            DocumentTabSession(
                tabId = newTabId,
                project = nextProject,
                selectedLayerId = selectedId,
                selectedLayerIds = emptySet(),
                history = newHistory
            )
        )
        activeDocumentTabId = newTabId
        history = newHistory
    }

    if (isOptionExpandInitialized) {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
    }
    applyLoadedProject(
        nextProject = nextProject,
        selectedId = selectedId,
        pushHistory = false
    )
    renderDocumentTabsBar()
}

internal fun MainActivity.switchToDocumentTab(tabId: String) {
    if (tabId == activeDocumentTabId) return
    val target = documentTabs.firstOrNull { it.tabId == tabId } ?: return

    if (isOptionExpandInitialized) {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
    }
    syncActiveTabState()

    activeDocumentTabId = target.tabId
    history = target.history
    applyLoadedProject(
        nextProject = target.project,
        selectedId = target.selectedLayerId,
        pushHistory = false
    )
    if (target.selectedLayerIds.isNotEmpty()) {
        setMultiSelection(target.selectedLayerIds, updateDrawer = true)
    }
    if (target.zoom != null && target.panX != null && target.panY != null) {
        binding.canvasStage.zoom = target.zoom!!
        binding.canvasStage.panX = target.panX!!
        binding.canvasStage.panY = target.panY!!
        binding.canvasStage.invalidate()
        binding.zoomIndicatorPill.text = "${kotlin.math.round(target.zoom!! * 100f).toInt()}%"
    }
    renderDocumentTabsBar()
}

internal fun MainActivity.confirmAndCloseDocumentTab(tabId: String) {
    if (documentTabs.size <= 1) {
        Toast.makeText(this, "At least one tab must remain open", Toast.LENGTH_SHORT).show()
        return
    }
    val idx = documentTabs.indexOfFirst { it.tabId == tabId }
    if (idx < 0) return
    val tab = documentTabs[idx]
    val tabTitle = tab.project.name.ifBlank { "Untitled Design" }
    val dark = ThemeManager.isDark(this)

    val msgView = TextView(this).apply {
        text = "Close \"$tabTitle\"? Any unsaved changes in this tab will be lost."
        textSize = 14f
        setTextColor(ThemeManager.textSecondary(dark))
        setPadding(dp(4), dp(4), dp(4), dp(8))
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = this,
        title = "Close Tab",
        scrollableBody = false,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("Cancel", ThemeManager.textSecondary(dark)) { d ->
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("Close", Color.parseColor("#EF4444")) { d ->
                d.dismiss()
                performCloseDocumentTab(tabId)
            }
        )
    ) { body, _ ->
        body.addView(msgView)
    }
    scaffold.dialog.show()
}

private fun MainActivity.performCloseDocumentTab(tabId: String) {
    if (documentTabs.size <= 1) return
    val idx = documentTabs.indexOfFirst { it.tabId == tabId }
    if (idx < 0) return
    val wasActive = (tabId == activeDocumentTabId)
    documentTabs.removeAt(idx)
    if (wasActive) {
        val nextIdx = idx.coerceAtMost(documentTabs.lastIndex).coerceAtLeast(0)
        val nextTab = documentTabs[nextIdx]
        activeDocumentTabId = null
        switchToDocumentTab(nextTab.tabId)
    } else {
        renderDocumentTabsBar()
        renderBottomOptionsStrip()
    }
}

internal fun MainActivity.showNewTabDialog() {
    ensureInitialDocumentTab()
    val ab = project.activeArtboard()
    val nextNum = documentTabs.size + 1
    ArtboardDialogs.showNewTabDialog(
        context = this,
        defaultName = "Untitled $nextNum",
        fitWidth = ab.width,
        fitHeight = ab.height
    ) { name, w, h ->
        val stamp = System.currentTimeMillis()
        val defaultProj = createDefaultPresetProject()
        val defaultBg = defaultProj.activeArtboard().background
        val newAb = ArtboardState(
            id = "ab_main",
            name = name,
            x = 0f,
            y = 0f,
            width = w,
            height = h,
            background = defaultBg
        )
        val newProj = ProjectState(
            id = "proj_tab_${stamp}_${MediaImportHelper.nextSequenceId()}",
            name = name,
            width = w,
            height = h,
            background = defaultBg,
            effects = defaultProj.effects,
            layers = emptyList(),
            artboards = listOf(newAb),
            activeArtboardId = newAb.id
        )
        openProjectInNewTab(newProj, selectedId = null, replaceIfBlankInitial = false)
    }
}

internal fun MainActivity.renderDocumentTabsBar() {
    if (!isBindingInitialized) return
    val bar = binding.documentTabsBar
    val container = binding.documentTabsContainer

    if (documentTabs.size < 2 || isFullscreen) {
        bar.visibility = View.GONE
        return
    }

    val dark = ThemeManager.isDark(this)
    bar.visibility = View.VISIBLE
    val barBgDrawable = GradientDrawable().apply {
        setColor(ThemeManager.panelBg(dark))
    }
    val borderStrokePx = dp(1).coerceAtLeast(1)
    val borderDrawable = GradientDrawable().apply {
        setColor(ThemeManager.borderColor(dark))
    }
    bar.background = android.graphics.drawable.LayerDrawable(arrayOf(borderDrawable, barBgDrawable)).apply {
        setLayerInset(1, 0, borderStrokePx, 0, borderStrokePx)
    }
    container.removeAllViews()

    val activeBg = if (dark) Color.parseColor("#1E3A5F") else ThemeManager.accentSoftBg(false)
    val activeBorder = if (dark) Color.parseColor("#2563EB") else ThemeManager.accentPrimary(false)
    val inactiveBg = ThemeManager.cardElevatedBg(dark)
    val inactiveBorder = ThemeManager.borderColor(dark)
    val activeText = if (dark) Color.WHITE else Color.parseColor("#0F172A")
    val inactiveText = ThemeManager.textSecondary(dark)

    var activeChip: View? = null
    for (tab in documentTabs) {
        val isActive = tab.tabId == activeDocumentTabId
        val title = if (isActive) project.name else tab.project.name
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                setColor(if (isActive) activeBg else inactiveBg)
                cornerRadius = dp(8).toFloat()
                setStroke((dp(1) * (if (isActive) 1.5f else 1f)).toInt().coerceAtLeast(1), if (isActive) activeBorder else inactiveBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(30)
            ).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { switchToDocumentTab(tab.tabId) }
        }

        val tv = TextView(this).apply {
            text = title.ifBlank { "Untitled" }
            textSize = 12f
            typeface = if (isActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (isActive) activeText else inactiveText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(136)
            setPadding(0, 0, dp(6), 0)
        }
        chip.addView(tv)

        val btnClose = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(if (isActive) activeText else inactiveText)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            contentDescription = "Close Tab"
            setOnClickListener { confirmAndCloseDocumentTab(tab.tabId) }
        }
        chip.addView(btnClose)

        if (isActive) activeChip = chip
        container.addView(chip)
    }

    activeChip?.let { target ->
        bar.post {
            val scrollX = (target.left - dp(16)).coerceAtLeast(0)
            bar.smoothScrollTo(scrollX, 0)
        }
    }
}
