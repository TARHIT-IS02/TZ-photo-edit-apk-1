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

class MainActivity : AppCompatActivity() {

    internal lateinit var binding: ActivityMainBinding
    internal val isBindingInitialized: Boolean get() = ::binding.isInitialized
    internal val isLayersDrawerInitialized: Boolean get() = ::layersDrawerController.isInitialized
    internal val isOptionExpandInitialized: Boolean get() = ::optionExpandController.isInitialized
    internal val isBottomStripInitialized: Boolean get() = ::bottomStripController.isInitialized
    internal var history = HistoryManager()
    internal val documentTabs = ArrayList<DocumentTabSession>()
    internal var activeDocumentTabId: String? = null
    internal val universalClipboardLayers = ArrayList<CanvasLayer>()

    internal var project: ProjectState = ProjectState(id = "proj_init")
    internal var selectedLayerId: String? = project.layers.firstOrNull()?.id
    internal var selectedLayerIds: Set<String> = emptySet()
    internal var activeTab: StudioTab = StudioTab.TEXT
    internal var lastNonEffectsTab: StudioTab = StudioTab.TEXT
    @set:JvmName("setIsFullscreenFlag")
    internal var isFullscreen: Boolean = false

    internal lateinit var layersDrawerController: LayersDrawerController
    internal lateinit var optionExpandController: OptionExpandController
    internal lateinit var bottomStripController: BottomStripController

    internal var reselectingImageLayerId: String? = null
    internal var pendingExportJson: String? = null
    internal var pendingImportCallback: ((String) -> Unit)? = null
    internal var pendingProjectImportCallback: ((ProjectState) -> Unit)? = null
    internal var cachedBorderlessBgRes: Int? = null
    internal var pendingStickerRefresh: (() -> Unit)? = null
    internal var pendingPaletteImageCallback: ((String) -> Unit)? = null
    internal var activeLayerQuickPopup: PopupWindow? = null
    internal var lastFooterTabWidth: Int = -1
    internal var artboardCropGen: Int = 0

    internal class PickSingleRasterImageContract : ActivityResultContract<Unit, Uri?>() {
        private val photoPicker = ActivityResultContracts.PickVisualMedia()
        override fun createIntent(context: Context, input: Unit): Intent {
            return if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                photoPicker.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_MIME_TYPES, MediaImportHelper.RASTER_MIME_TYPES)
                }
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            return intent.data
        }
    }

    internal class PickMultipleRasterImagesContract(maxItems: Int = 20) : ActivityResultContract<Unit, List<Uri>>() {
        private val photoPickerMulti = ActivityResultContracts.PickMultipleVisualMedia(maxItems)
        override fun createIntent(context: Context, input: Unit): Intent {
            return if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                photoPickerMulti.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_MIME_TYPES, MediaImportHelper.RASTER_MIME_TYPES)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
            if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
            val out = LinkedHashSet<Uri>()
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { out.add(it) }
                }
            }
            intent.data?.let { out.add(it) }
            return out.toList()
        }
    }

    internal class PickSvgFromGalleryContract : ActivityResultContract<Unit, Uri?>() {
        override fun createIntent(context: Context, input: Unit): Intent {
            return Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/svg+xml"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/svg+xml"))
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            return intent.data
        }
    }
    internal var pendingFontImportCallback: ((List<FontEntry>) -> Unit)? = null
    internal var pendingBrushImportCallback: ((List<Pair<String, ByteArray>>) -> Unit)? = null
    internal var pendingExportBrushBytes: ByteArray? = null
    internal var pendingExportBrushName: String = "brushes.brushpack"
    internal var pendingExportBrushMime: String = "application/octet-stream"
    internal var pendingExportBrushCallback: ((Boolean) -> Unit)? = null
    internal var waitingForStorageGrant: Boolean = false
    internal var recoveryPromptPending: Boolean = false
    internal var hasUnsavedAutoSaveChanges: Boolean = false

    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val liveDrawerRefreshRunnable = Runnable {
        if (isDestroyed || isFinishing) return@Runnable
        if (::layersDrawerController.isInitialized && layersDrawerController.isDrawerOpen()) {
            layersDrawerController.refresh()
        }
    }
    internal val autosaveExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    internal val autosaveRunnable = Runnable {
        if (recoveryPromptPending) return@Runnable
        val snapshotProject = project
        val appCtx = applicationContext
        hasUnsavedAutoSaveChanges = false
        runCatching {
            autosaveExecutor.execute {
                try {
                    AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotProject, forceHistory = false)
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }
    }
    internal val periodicAutosaveRunnable = object : Runnable {
        override fun run() {
            if (isDestroyed || isFinishing) return
            if (!recoveryPromptPending && (hasUnsavedAutoSaveChanges || AppStorageManager.hasPendingAutoSaveHistory())) {
                val snapshotProject = project
                val appCtx = applicationContext
                hasUnsavedAutoSaveChanges = false
                runCatching {
                    autosaveExecutor.execute {
                        try {
                            AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotProject, forceHistory = false)
                    
                        } catch (_: OutOfMemoryError) {
                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                        } catch (_: Throwable) {}
                    }
                }
            }
            mainHandler.postDelayed(this, PERIODIC_AUTOSAVE_INTERVAL_MS)
        }
    }

    internal fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    internal val requestLegacyStoragePermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            AppStorageManager.invalidateRootDirCache()
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    AppStorageManager.ensureAllFolders(appCtx)
                    AppStorageManager.migrateLegacyFilesIfNeeded(appCtx)
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        if (::bottomStripController.isInitialized) {
                            bottomStripController.invalidateThemesCache()
                        }
                        if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                            renderBottomOptionsStrip()
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }

    internal val importProjectLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val cb = pendingProjectImportCallback
            pendingProjectImportCallback = null
            if (uri != null) {
                val appCtx = applicationContext
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val result = runCatching {
                            val streamed = streamUriToTempFile(appCtx, uri, 64L * 1024L * 1024L)
                            try {
                                AppStorageManager.importProjectFromFile(appCtx, streamed.file, streamed.displayName)
                            } finally {
                                streamed.file.delete()
                            }
                        }
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            result.onSuccess { imported ->
                                if (::bottomStripController.isInitialized) {
                                    bottomStripController.invalidateThemesCache()
                                }
                                if (cb != null) {
                                    cb(imported)
                                } else {
                                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                                    val preferredId = imported.layers.lastOrNull {
                                        it is ShapeLayer || it is BezierLayer || it is ArrowLayer
                                    }?.id ?: imported.layers.lastOrNull()?.id
                                    applyLoadedProject(
                                        nextProject = imported,
                                        selectedId = preferredId,
                                        pushHistory = true
                                    )
                                }
                                Toast.makeText(this, "Imported project: ${imported.name}", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                Toast.makeText(this, it.message?.takeIf { m -> m.isNotBlank() } ?: "Invalid .tz / .psd project file", Toast.LENGTH_SHORT).show()
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            }
        }


    internal val exportJsonLauncher = createExportJsonLauncher()
    internal val importJsonLauncher = createImportJsonLauncher()
    internal val importCustomFontsLauncher = createImportCustomFontsLauncher()
    internal val importBrushFilesLauncher = createImportBrushFilesLauncher()
    internal val exportBrushFileLauncher = createExportBrushFileLauncher()
    internal val pickLayerImageLauncher = createPickLayerImageLauncher()
    internal val pickMultipleLayerImagesLauncher = createPickMultipleLayerImagesLauncher()
    internal val importSvgGalleryLauncher = createImportSvgGalleryLauncher()
    internal val importSvgFilesLauncher = createImportSvgFilesLauncher()
    internal val openUniversalFilesLauncher = createOpenUniversalFilesLauncher()
    internal val pickCustomStickersLauncher = createPickCustomStickersLauncher()
    internal val pickBgImageLauncher = createPickBgImageLauncher()
    internal val pickBgPresetImageLauncher = createPickBgPresetImageLauncher()
    internal val quotesLauncher = createQuotesLauncher()
    internal val pickTextureLauncher = createPickTextureLauncher()
    internal val pickPaletteAnalyzeLauncher = createPickPaletteAnalyzeLauncher()

    internal fun openImportProjectPicker(onImported: (ProjectState) -> Unit) = openImportProjectPickerImpl(onImported)
    internal fun requestExportJson(suggestedName: String, content: String) = requestExportJsonImpl(suggestedName, content)
    internal fun requestImportJson(onLoaded: (String) -> Unit) = requestImportJsonImpl(onLoaded)
    internal fun requestImportCustomFonts(onImported: (List<FontEntry>) -> Unit) = requestImportCustomFontsImpl(onImported)
    internal fun queryUriDisplayName(context: Context, uri: Uri): String? = queryUriDisplayNameImpl(context, uri)
    internal fun writeBrushShareCacheFile(context: Context, fileName: String, bytes: ByteArray): File? = writeBrushShareCacheFileImpl(context, fileName, bytes)
    internal fun shareBrushCacheFile(file: File, mimeType: String, title: String) = shareBrushCacheFileImpl(file, mimeType, title)
    internal fun requestImportBrushFiles(onLoaded: (List<Pair<String, ByteArray>>) -> Unit) = requestImportBrushFilesImpl(onLoaded)
    internal fun requestExportBrushFile(
        suggestedFileName: String,
        mimeType: String,
        bytes: ByteArray,
        onSaved: (Boolean) -> Unit
    ) = requestExportBrushFileImpl(suggestedFileName, mimeType, bytes, onSaved)
    internal fun requestShareBrushBytes(fileName: String, mimeType: String, bytes: ByteArray) = requestShareBrushBytesImpl(fileName, mimeType, bytes)
    internal fun handleImportedSvgUri(uri: Uri) = handleImportedSvgUriImpl(uri)
    internal fun openUniversalDesignFilesPicker() = openUniversalDesignFilesPickerImpl()
    internal fun openUniversalDesignUri(uri: Uri) = openUniversalDesignUriImpl(uri)
    internal fun importSvgMarkupToCanvas(rawSvg: String, errorMsg: String = "Invalid or empty SVG markup") = importSvgMarkupToCanvasImpl(rawSvg, errorMsg)
    internal fun applyImportedSvgResult(parsed: SvgVectorCodec.ParsedSvgResult) = applyImportedSvgResultImpl(parsed)
    internal fun openPasteSvgDialog() = openPasteSvgDialogImpl()
    internal fun openLayoutPresetsDialog() = openLayoutPresetsDialogImpl()
    internal fun importMultipleLayerImages(uris: List<Uri>) = importMultipleLayerImagesImpl(uris)
    internal fun applyPickedQuote(quote: String) = applyPickedQuoteImpl(quote)
    internal fun requestHighRefreshRate() {
        val display = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { display }.getOrNull()
        } else {
            null
        }) ?: androidx.core.hardware.display.DisplayManagerCompat.getInstance(this)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return
        val supported = display.supportedModes
        val active = display.mode
        val bestMode = supported
            .filter { it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight }
            .maxByOrNull { it.refreshRate }
        if (bestMode != null) {
            window.attributes = window.attributes.apply {
                if (bestMode.modeId != active.modeId) {
                    preferredDisplayModeId = bestMode.modeId
                }
                preferredRefreshRate = bestMode.refreshRate
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
        }
        requestHighRefreshRate()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupWindowInsets()

        AppStorageManager.JsonBridge.requestSystemImportJson = { cb -> requestImportJson(cb) }
        AppStorageManager.JsonBridge.requestSystemExportJson = { name, json -> requestExportJson(name, json) }
        AppStorageManager.FontBridge.requestSystemImportFonts = { cb -> requestImportCustomFonts(cb) }
        AppStorageManager.BrushBridge.requestImportBrushFiles = { cb -> requestImportBrushFiles(cb) }
        AppStorageManager.BrushBridge.requestExportBrushFile = { name, mime, bytes, cb ->
            requestExportBrushFile(name, mime, bytes, cb)
        }
        AppStorageManager.BrushBridge.requestShareBrushFile = { name, mime, bytes ->
            requestShareBrushBytes(name, mime, bytes)
        }
        val appCtxInit = applicationContext
        runCatching {
            RenderCacheManager.ioExecutor.execute {
                runCatching { BrushPackRepository.ensureLoaded(appCtxInit) }
                runCatching { AssetRepository.loadQuotes(appCtxInit, "en") }
            }
        }
        AssetRepository.prewarmFontsAsync(appCtxInit, 40)

        val launchHasShare = savedInstanceState == null && isIncomingShareIntent(intent)
        val hasRecoverableFile = savedInstanceState == null &&
            !launchHasShare &&
            AppStorageManager.hasLatestAutosaveFile(this)
        if (hasRecoverableFile) {
            recoveryPromptPending = true
        }
        val initSettings = AppSettingsStore.get(this)
        project = createDefaultPresetProject().let {
            it.copy(
                grid = it.grid.copy(
                    snap = initSettings.snapEnabled,
                    artboardSnap = initSettings.artboardSnapEnabled
                )
            )
        }
        selectedLayerId = project.layers.firstOrNull()?.id
        if (savedInstanceState != null) {
            savedInstanceState.getString(STATE_ACTIVE_TAB)?.let { tabName ->
                runCatching { StudioTab.valueOf(tabName) }.getOrNull()?.let { activeTab = it }
            }
            val savedSel = savedInstanceState.getString(STATE_SELECTED_LAYER_ID)
            if (savedSel != null && project.layers.any { it.id == savedSel }) {
                selectedLayerId = savedSel
            }
        }

        layersDrawerController = LayersDrawerController(
            context = this,
            binding = binding,
            getProject = { project },
            getSelectedId = { selectedLayerId },
            onSelectLayer = { id ->
                if (optionExpandController.isOpen()) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                binding.canvasStage.activeEnteredGroupId =
                    project.layers.firstOrNull { it.id == id }?.groupId
                selectedLayerIds = emptySet()
                selectLayer(id)
            },
            onMutateProject = { transform -> mutateProject(pushToHistory = true, transform = transform) },
            onUpdateProjectLive = { updated -> applyProjectLive(updated) },
            onPushHistory = { snapshot ->
                history.push(snapshot)
                syncHistoryButtons()
            },
            onMultiSelectChanged = { ids ->
                setMultiSelection(ids, updateDrawer = false)
            },
            onLaunchShapeBuilder = { layers ->
                if (layers.isNotEmpty()) {
                    setMultiSelection(layers.mapTo(LinkedHashSet()) { it.id }, updateDrawer = false)
                    optionExpandController.openTool("shape_builder", "Shape Builder")
                }
            },
            onSelectLayerGroup = { groupId ->
                if (optionExpandController.isOpen()) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                val gMap = project.groupMap()
                val ids = project.collectLayerIdsInGroup(groupId).filterTo(LinkedHashSet()) { lid ->
                    val l = project.layers.firstOrNull { it.id == lid }
                    l != null && !project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)
                }
                binding.canvasStage.activeEnteredGroupId = null
                if (ids.size >= 2) {
                    setMultiSelection(ids, updateDrawer = false)
                } else if (ids.size == 1) {
                    selectedLayerIds = emptySet()
                    selectLayer(ids.first())
                } else {
                    Toast.makeText(this, "Folder has no unlocked visible layers", Toast.LENGTH_SHORT).show()
                }
            },
            onEnterLayerGroup = { gid ->
                binding.canvasStage.activeEnteredGroupId = gid
            },
            getSelectedGroupLayerIds = { selectedLayerIds }
        ).also { controller ->
            controller.onDrawerVisibilityChanged = { syncLayersButtonUi() }
            controller.setMarkToSelectEnabled(AppSettingsStore.get(this).markToSelectEnabled)
        }

        optionExpandController = OptionExpandController(
            context = this,
            binding = binding,
            canvasStage = binding.canvasStage,
            getProject = { project },
            getSelectedLayer = { getSelectedLayer() },
            pushHistory = { snapshot ->
                history.push(snapshot)
                syncHistoryButtons()
            },
            updateProjectLive = { updated -> applyProjectLive(updated) },
            updateSelectedLayerLive = { updatedLayer ->
                applyProjectLive(
                    project.copy(layers = project.layers.map { if (it.id == updatedLayer.id) updatedLayer else it })
                )
            },
            addLayer = { layer -> addLayer(layer) },
            onPickBgImage = { pickBgImageLauncher.launch(Unit) },
            onPickBgPresetImage = { pickBgPresetImageLauncher.launch(Unit) },
            onPickTextureImage = { pickTextureLauncher.launch(Unit) },
            onRequestImportJson = { cb -> requestImportJson(cb) },
            onRequestExportJson = { name, json -> requestExportJson(name, json) },
            onToolClosed = {
                renderBottomOptionsStrip()
                if (::layersDrawerController.isInitialized) {
                    mainHandler.removeCallbacks(liveDrawerRefreshRunnable)
                    if (layersDrawerController.isDrawerOpen()) {
                        layersDrawerController.refresh()
                    } else {
                        layersDrawerController.prewarmThumbnails(project)
                    }
                }
            },
            onRestoreSelection = { prevSelId ->
                selectedLayerId = prevSelId
                syncUi()
            },
            addLayerKeepSelection = { layer ->
                mutateProject(pushToHistory = true) { p -> p.copy(layers = p.layers + layer) }
            },
            getSelectedLayerIds = { selectedLayerIds },
            onSelectLayerIds = { ids -> setMultiSelection(ids, updateDrawer = true) },
            onOpenAddArtboardDialog = { openAddArtboardDialog() },
            onPickPaletteAnalyzeImage = { cb ->
                pendingPaletteImageCallback = cb
                pickPaletteAnalyzeLauncher.launch(Unit)
            }
        )
        optionExpandController.onFloatingToolVisibilityChanged = {
            syncFloatingGridBar()
        }
        optionExpandController.onCutoutHistoryChanged = {
            syncHistoryButtons()
        }
        optionExpandController.onToolOpened = {
            dismissLayerQuickContextPopup()
        }

        bottomStripController = BottomStripController(
            context = this,
            binding = binding,
            optionExpandController = optionExpandController,
            callbacks = object : BottomStripCallbacks {
                override fun isUiAlive(): Boolean = !isDestroyed && !isFinishing
                override fun getActiveTab(): StudioTab = activeTab
                override fun getProject(): ProjectState = project
                override fun getSelectedLayer(): CanvasLayer? = this@MainActivity.getSelectedLayer()
                override fun getSelectedLayerIds(): Set<String> = selectedLayerIds
                override fun onSelectLayerIds(ids: Set<String>) = this@MainActivity.setMultiSelection(ids, updateDrawer = true)
                override fun selectLayer(id: String?) = this@MainActivity.selectLayer(id)
                override fun setActiveTab(tab: StudioTab) { activeTab = tab }
                override fun pushHistory(snapshot: ProjectState) { history.push(snapshot) }
                override fun setProjectAndSync(project: ProjectState, selectedId: String?) {
                    applyLoadedProject(
                        nextProject = project,
                        selectedId = selectedId,
                        pushHistory = false
                    )
                }
                override fun mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState) {
                    this@MainActivity.mutateProject(pushToHistory, transform)
                }
                override fun addLayer(layer: CanvasLayer) = this@MainActivity.addLayer(layer)
                override fun duplicateSelectedLayer() {
                    if (selectedLayerIds.size >= 2) {
                        this@MainActivity.duplicateMultiSelectedLayers()
                    } else {
                        this@MainActivity.duplicateSelectedLayer()
                    }
                }
                override fun hasMultipleTabs(): Boolean = documentTabs.size >= 2
                override fun hasUniversalClipboard(): Boolean = universalClipboardLayers.isNotEmpty()
                override fun universalCopySelectedLayer() = this@MainActivity.universalCopySelectedLayer()
                override fun universalPasteLayer() = this@MainActivity.universalPasteLayer()
                override fun bringSelectedToFront() {
                    if (selectedLayerIds.size >= 2) {
                        val ids = selectedLayerIds
                        this@MainActivity.mutateProject(pushToHistory = true) { p ->
                            val unselected = p.layers.filterNot { it.id in ids }
                            val selected = p.layers.filter { it.id in ids }
                            p.copy(layers = unselected + selected)
                        }
                    } else {
                        this@MainActivity.bringSelectedToFront()
                    }
                }
                override fun sendSelectedToBack() {
                    if (selectedLayerIds.size >= 2) {
                        val ids = selectedLayerIds
                        this@MainActivity.mutateProject(pushToHistory = true) { p ->
                            val selected = p.layers.filter { it.id in ids }
                            val unselected = p.layers.filterNot { it.id in ids }
                            p.copy(layers = selected + unselected)
                        }
                    } else {
                        this@MainActivity.sendSelectedToBack()
                    }
                }
                override fun moveSelectedLayerUp() = this@MainActivity.moveSelectedLayerUp()
                override fun moveSelectedLayerDown() = this@MainActivity.moveSelectedLayerDown()
                override fun deleteSelectedLayer() {
                    if (selectedLayerIds.size >= 2) {
                        this@MainActivity.deleteMultiSelectedLayers()
                    } else {
                        this@MainActivity.deleteSelectedLayer()
                    }
                }
                override fun rasterizeSelectedLayer() = this@MainActivity.rasterizeSelectedLayer()
                override fun openTextEditorFor(layer: TextLayer) = this@MainActivity.openTextEditorFor(layer)
                override fun addNewText(initial: String) = this@MainActivity.addNewText(initial)
                override fun openQuotesActivity() = com.tzerone.tzphotoedit.ui.dialogs.QuotesPopupDialog.showQuotesDialog(this@MainActivity) { quote -> applyPickedQuote(quote) }
                override fun openStickersDialog() = this@MainActivity.openStickersDialog()
                override fun openShapeCreator() = this@MainActivity.openShapeCreator()
                override fun startNewBezier() = this@MainActivity.startNewBezier()
                override fun openAdvanceImageSize() = this@MainActivity.openAdvanceImageSize()
                override fun openImportProjectPicker(onImported: (ProjectState) -> Unit) =
                    this@MainActivity.openImportProjectPicker(onImported)
                override fun launchReselectImage(layerId: String) {
                    reselectingImageLayerId = layerId
                    pickLayerImageLauncher.launch(Unit)
                }
                override fun launchPickMultipleImages() {
                    reselectingImageLayerId = null
                    pickMultipleLayerImagesLauncher.launch(Unit)
                }
                override fun launchPickBgImage() = pickBgImageLauncher.launch(Unit)
                override fun fitSelectedLayerToArtboard() = this@MainActivity.fitSelectedLayerToArtboard()
                override fun openAddArtboardDialog() = this@MainActivity.openAddArtboardDialog()
                override fun launchImportSvgFromGallery() {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                    importSvgGalleryLauncher.launch(Unit)
                }
                override fun launchImportSvgFromFiles() {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                    importSvgFilesLauncher.launch(
                        arrayOf("image/svg+xml", "text/xml", "application/xml", "text/plain", "*/*")
                    )
                }
                override fun openPasteSvgDialog() = this@MainActivity.openPasteSvgDialog()
                override fun openLayoutPresetsDialog() = this@MainActivity.openLayoutPresetsDialog()
                override fun cropArtboardToBounds() = this@MainActivity.confirmAndCropToActiveArtboard()
                override fun toggleLockSelectedLayer() = this@MainActivity.toggleLockSelectedLayer()
                override fun toggleHideSelectedLayer() = this@MainActivity.toggleHideSelectedLayer()
                override fun deleteSelectedArtboard() = this@MainActivity.deleteSelectedArtboard()
                override fun toggleStylesPopup() = this@MainActivity.toggleStylesPopup()
                override fun hideStylesPopup() = this@MainActivity.hideStylesPopup()
                override fun syncUi() = this@MainActivity.syncUi()
                override fun mergeMultiSelectedLayers() = this@MainActivity.mergeMultiSelectedLayers()
                override fun convertSelectedTextToShapes() = this@MainActivity.convertSelectedTextToShapes()
            }
        )

        setupCanvasStage()
        setupTopBar()
        ensureInitialDocumentTab()
        setupFloatingGridBar()
        setupStylesPopup()
        setupTabs()

        applyAppSettings(AppSettingsStore.get(this))
        applyAppTheme()
        syncUi()

        RenderCacheManager.ioExecutor.execute {
            runCatching {
                AppStorageManager.ensureAllFolders(applicationContext)
                AppStorageManager.migrateLegacyFilesIfNeeded(applicationContext)
            }
            val asyncCandidate = if (hasRecoverableFile) loadRecoverableAutoSaveCandidate() else null
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (asyncCandidate != null && !hasUnsavedAutoSaveChanges) {
                    showStartupRecoveryDialog(asyncCandidate)
                } else {
                    recoveryPromptPending = false
                    promptStoragePermissionIfNeeded()
                }
            }
        }
        if (launchHasShare) {
            handleIncomingShareIntent(intent)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    activeLayerQuickPopup?.isShowing == true -> dismissLayerQuickContextPopup()
                    binding.stylesPopup.visibility == View.VISIBLE -> hideStylesPopup()
                    isFullscreen -> setFullscreen(false)
                    ::layersDrawerController.isInitialized && layersDrawerController.isDrawerOpen() ->
                        layersDrawerController.closeDrawer()
                    ::optionExpandController.isInitialized && optionExpandController.isOpen() ->
                        optionExpandController.cancelCurrentTool()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        val appCtx = applicationContext
        runCatching {
            RenderCacheManager.ioExecutor.execute {
                runCatching { AssetRepository.loadFonts(appCtx) }
                mainHandler.post {
                    if (!isDestroyed && !isFinishing) {
                        PixelLabRenderer.invalidateFontCaches()
                        binding.canvasStage.invalidate()
                        if (::layersDrawerController.isInitialized) {
                            layersDrawerController.invalidateAllPreviews(clearCache = true, refreshNow = true)
                        }
                    }
                }
                runCatching {
                    val presets = AssetRepository.loadPresets(appCtx)
                    for (preset in presets) {
                        val uri = preset.thumbUri ?: continue
                        if (AppStorageManager.getCachedPresetThumb(uri) == null) {
                            PixelLabRenderer.loadBitmap(appCtx, uri)?.let {
                                AppStorageManager.putCachedPresetThumb(uri, it)
                            }
                        }
                    }
                }
                runCatching {
                    com.tzerone.tzphotoedit.ui.dialogs.StylesBrowserDialog.prewarmAll(appCtx)
                }
            }
        }
    }

    internal fun createDefaultPresetProject(): ProjectState {
        return runCatching {
            AssetRepository.loadDefaultPreset(this)
        }.getOrNull() ?: createInitialProject()
    }

    internal fun createInitialProject(): ProjectState {
        val defaultText = TextLayer(
            id = "txt_default",
            name = "New Text",
            x = 640f,
            y = 640f,
            text = "New Text",
            fontSize = 112f
        )
        val (w, h) = PixelLabRenderer.measureTextBounds(defaultText)
        return ProjectState(
            id = "proj_default",
            name = "Untitled Design",
            width = 1280,
            height = 1280,
            layers = listOf(defaultText.copy(width = w, height = h))
        )
    }

    internal fun setupCanvasStage() = setupCanvasStageImpl()
    internal fun setupTopBar() = setupTopBarImpl()
    internal fun setupStylesPopup() = setupStylesPopupImpl()
    internal fun toggleStylesPopup() = toggleStylesPopupImpl()
    internal fun hideStylesPopup() = hideStylesPopupImpl()
    internal fun applySavedTextStyle(s: SavedTextStyle) = applySavedTextStyleImpl(s)
    internal fun applyTemplateTextLayer(template: TextLayer) = applyTemplateTextLayerImpl(template)
    internal fun applySavedShapeTemplate(t: SavedShapeTemplate) = applySavedShapeTemplateImpl(t)
    internal fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val sysBars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            if (!isFullscreen) {
                binding.statusBarSpacer.visibility = if (sysBars.top > 0) View.VISIBLE else View.GONE
                binding.statusBarSpacer.updateLayoutParams { height = sysBars.top }
                binding.navBarSpacer.visibility = if (sysBars.bottom > 0) View.VISIBLE else View.GONE
                binding.navBarSpacer.updateLayoutParams { height = sysBars.bottom }
            }
            binding.root.setPadding(sysBars.left, 0, sysBars.right, 0)
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)
    }

    internal fun setFullscreen(full: Boolean) {
        isFullscreen = full
        binding.topBar.visibility = if (full) View.GONE else View.VISIBLE
        binding.bottomDockContainer.visibility = if (full) View.GONE else View.VISIBLE
        binding.bottomControls.visibility = if (full) View.GONE else View.VISIBLE
        binding.statusBarSpacer.visibility = if (full) View.GONE else View.VISIBLE
        binding.navBarSpacer.visibility = if (full) View.GONE else View.VISIBLE
        binding.zoomControlPill.visibility = if (full) View.GONE else View.VISIBLE
        binding.btnLayers.visibility = if (full) View.GONE else View.VISIBLE
        binding.historyHudPill.visibility = if (full) View.GONE else View.VISIBLE
        binding.canvasToolsHudPill.visibility = if (full) View.GONE else View.VISIBLE
        binding.btnExitFullscreen.visibility = if (full) View.VISIBLE else View.GONE
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (full) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            hideStylesPopup()
            optionExpandController.closePanel(immediate = true)
            binding.layersDrawer.visibility = View.GONE
        } else {
            binding.bottomDockContainer.visibility = View.VISIBLE
            binding.bottomControls.visibility = View.VISIBLE
            binding.bottomControls.translationY = 0f
            binding.bottomControls.alpha = 1f
            applyMainToolsLayout()
            controller.show(WindowInsetsCompat.Type.systemBars())
            ViewCompat.requestApplyInsets(binding.root)
        }
        renderDocumentTabsBar()
        syncLayersButtonUi()
        syncFloatingGridBar()
    }

    internal fun duplicateSelectedLayer() = duplicateSelectedLayerImpl()
    internal fun bringSelectedToFront() = bringSelectedToFrontImpl()
    internal fun sendSelectedToBack() = sendSelectedToBackImpl()
    internal fun moveSelectedLayerUp() = moveSelectedLayerUpImpl()
    internal fun moveSelectedLayerDown() = moveSelectedLayerDownImpl()
    internal fun fitSelectedLayerToArtboard() = fitSelectedLayerToArtboardImpl()
    internal fun deleteSelectedLayer() = deleteSelectedLayerImpl()
    internal fun performDeleteLayer(selId: String) = performDeleteLayerImpl(selId)
    internal fun duplicateMultiSelectedLayers() = duplicateMultiSelectedLayersImpl()
    internal fun deleteMultiSelectedLayers() = deleteMultiSelectedLayersImpl()
    internal fun mergeMultiSelectedLayers() = mergeMultiSelectedLayersImpl()
    internal fun toggleLockSelectedLayer() = toggleLockSelectedLayerImpl()
    internal fun toggleHideSelectedLayer() = toggleHideSelectedLayerImpl()
    internal fun deleteSelectedArtboard() = deleteSelectedArtboardImpl()
    internal fun confirmAndCropToActiveArtboard() = confirmAndCropToActiveArtboardImpl()
    internal fun executeArtboardCrop() = executeArtboardCropImpl()
    internal fun dismissLayerQuickContextPopup() = dismissLayerQuickContextPopupImpl()
    internal fun showLayerQuickContextPopup() = showLayerQuickContextPopupImpl()
    internal fun setupTabs() = setupTabsImpl()
    internal fun footerTabForToolId(toolId: String): Pair<StudioTab, View>? = footerTabForToolIdImpl(toolId)
    internal fun rebuildFooterTabs(settings: AppSettingsData = AppSettingsStore.get(this)) = rebuildFooterTabsImpl(settings)
    internal fun isTabVisibleInFooter(tab: StudioTab, settings: AppSettingsData): Boolean = isTabVisibleInFooterImpl(tab, settings)
    internal fun fallbackVisibleFooterTab(settings: AppSettingsData, preferred: StudioTab? = null): StudioTab = fallbackVisibleFooterTabImpl(settings, preferred)
    internal fun switchTab(tab: StudioTab) = switchTabImpl(tab)
    internal fun syncTabHighlight() = syncTabHighlightImpl()
    internal fun getBorderlessBgRes(): Int = getBorderlessBgResImpl()
    internal fun renderBottomOptionsStrip() = renderBottomOptionsStripImpl()
    internal fun openStickersDialog() = openStickersDialogImpl()
    internal fun startNewBezier() = startNewBezierImpl()
    internal fun openTextEditorFor(layer: TextLayer) = openTextEditorForImpl(layer)
    internal fun openAdvanceImageSize() = openAdvanceImageSizeImpl()
    internal fun openGridSnapSettings() = openGridSnapSettingsImpl()
    internal fun setupFloatingGridBar() = setupFloatingGridBarImpl()
    internal fun syncFloatingGridBar() = syncFloatingGridBarImpl()
    internal fun showGuidePositionDialog() = showGuidePositionDialogImpl()
    internal fun showGuideCountDialog() = showGuideCountDialogImpl()
    internal fun applyAppSettings(settings: AppSettingsData) = applyAppSettingsImpl(settings)
    internal fun syncGridOverlayState() = syncGridOverlayStateImpl()
    internal fun openSettingsDialog() = openSettingsDialogImpl()
    internal fun promptStoragePermissionIfNeeded() = promptStoragePermissionIfNeededImpl()
    internal fun rasterizeSelectedLayer() = rasterizeSelectedLayerImpl()
    internal fun hudCardBackground(dark: Boolean): GradientDrawable = hudCardBackgroundImpl(dark)
    internal fun syncLayersButtonUi() = syncLayersButtonUiImpl()
    internal fun applyAppTheme() = applyAppThemeImpl()
    internal fun openProjectsManagerDialog() = openProjectsManagerDialogImpl()
    internal fun openAutoSaveHistoryDialog() = openAutoSaveHistoryDialogImpl()
    internal fun openAddArtboardDialog() = openAddArtboardDialogImpl()
    internal fun preferredTabForLayer(layer: CanvasLayer): StudioTab = preferredTabForLayerImpl(layer)
    internal fun routeTabForLayerSelection(layer: CanvasLayer, @Suppress("UNUSED_PARAMETER") forceSwitch: Boolean = false) = routeTabForLayerSelectionImpl(layer, forceSwitch)
    internal fun setMultiSelection(ids: Set<String>, updateDrawer: Boolean) = setMultiSelectionImpl(ids, updateDrawer)
    internal fun openShapeCreator() = openShapeCreatorImpl()
    internal fun addNewText(initial: String) = addNewTextImpl(initial)
    internal fun addLayer(layer: CanvasLayer) = addLayerImpl(layer)
    internal fun universalCopySelectedLayer() = universalCopySelectedLayerImpl()
    internal fun universalPasteLayer() = universalPasteLayerImpl()
    internal fun selectLayer(id: String?) = selectLayerImpl(id)
    internal fun getSelectedLayer(): CanvasLayer? = getSelectedLayerImpl()
    internal fun mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState) = mutateProjectImpl(pushToHistory, transform)
    internal fun applyLoadedProject(
        nextProject: ProjectState,
        selectedId: String?,
        pushHistory: Boolean,
        resetToTextTab: Boolean = false
    ) = applyLoadedProjectImpl(nextProject, selectedId, pushHistory, resetToTextTab)
    internal fun applyProjectLive(updated: ProjectState) = applyProjectLiveImpl(updated)
    internal fun syncHandToolUi() = syncHandToolUiImpl()
    internal fun syncHistoryButtons() = syncHistoryButtonsImpl()
    internal fun syncUi() = syncUiImpl()
    internal fun applyBackgroundImageToArtboardWithDims(path: String, dims: Pair<Int, Int>) = applyBackgroundImageToArtboardWithDimsImpl(path, dims)
    internal fun saveAutoSave(immediate: Boolean = false) = saveAutoSaveImpl(immediate)
    internal fun applyMainToolsLayout() = applyMainToolsLayoutImpl()
    internal fun convertSelectedTextToShapes() = convertSelectedTextToShapesImpl()
    internal fun isIncomingShareIntent(intent: Intent?): Boolean = isIncomingShareIntentImpl(intent)
    internal fun extractSharedImageUris(intent: Intent): List<Uri> = extractSharedImageUrisImpl(intent)
    internal fun handleIncomingShareIntent(intent: Intent?) = handleIncomingShareIntentImpl(intent)
    internal fun importSharedImagesAsArtboards(uris: List<Uri>) = importSharedImagesAsArtboardsImpl(uris)
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ThemeManager.getThemeMode(this) == ThemeManager.ThemeMode.SYSTEM) {
            if (::bottomStripController.isInitialized) {
                bottomStripController.invalidateThemesCache()
            }
            applyAppTheme()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_TAB, activeTab.name)
        outState.putString(STATE_SELECTED_LAYER_ID, selectedLayerId)
    }

    override fun onResume() {
        super.onResume()
        requestHighRefreshRate()
        mainHandler.removeCallbacks(periodicAutosaveRunnable)
        mainHandler.postDelayed(periodicAutosaveRunnable, PERIODIC_AUTOSAVE_INTERVAL_MS)
        if (waitingForStorageGrant) {
            waitingForStorageGrant = false
            AppStorageManager.invalidateRootDirCache()
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    AppStorageManager.ensureAllFolders(appCtx)
                    AppStorageManager.migrateLegacyFilesIfNeeded(appCtx)
                    AssetRepository.syncCustomFontsIfChanged(appCtx)
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        if (::bottomStripController.isInitialized) {
                            bottomStripController.invalidateThemesCache()
                        }
                        if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                            renderBottomOptionsStrip()
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        } else {
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    AppStorageManager.ensureAllFolders(appCtx)
                    AssetRepository.syncCustomFontsIfChanged(appCtx)
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isIncomingShareIntent(intent)) {
            handleIncomingShareIntent(intent)
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(periodicAutosaveRunnable)
        mainHandler.removeCallbacks(autosaveRunnable)
        if (hasUnsavedAutoSaveChanges) {
            saveAutoSave(immediate = true)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        PixelLabRenderer.trimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        PixelLabRenderer.clearCache()
    }

    override fun onDestroy() {
        activeLayerQuickPopup?.dismiss()
        activeLayerQuickPopup = null
        AppStorageManager.JsonBridge.requestSystemImportJson = null
        AppStorageManager.JsonBridge.requestSystemExportJson = null
        AppStorageManager.FontBridge.requestSystemImportFonts = null
        AppStorageManager.BrushBridge.requestImportBrushFiles = null
        AppStorageManager.BrushBridge.requestExportBrushFile = null
        AppStorageManager.BrushBridge.requestShareBrushFile = null
        mainHandler.removeCallbacks(periodicAutosaveRunnable)
        mainHandler.removeCallbacks(autosaveRunnable)
        mainHandler.removeCallbacksAndMessages(null)
        autosaveExecutor.shutdown()
        RenderCacheManager.endInteractiveDragImmediate()
        if (::optionExpandController.isInitialized) {
            optionExpandController.destroy()
        }
        if (::layersDrawerController.isInitialized) {
            layersDrawerController.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val STATE_ACTIVE_TAB = "tz_state_active_tab"
        private const val STATE_SELECTED_LAYER_ID = "tz_state_selected_layer_id"
        private const val PERIODIC_AUTOSAVE_INTERVAL_MS = 5_000L
    }

    internal fun showStartupRecoveryDialog(candidate: RecoverableAutoSave) = showStartupRecoveryDialogImpl(candidate)
}
