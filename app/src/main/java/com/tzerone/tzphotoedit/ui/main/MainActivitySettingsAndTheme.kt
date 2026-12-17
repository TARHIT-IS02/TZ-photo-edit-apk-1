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

internal fun MainActivity.openSettingsDialogImpl() {
    SettingsDialogController.show(
        context = this,
        callbacks = SettingsDialogController.HostCallbacks(
            getProject = { project },
            onApplyTheme = {
                bottomStripController.invalidateThemesCache()
                applyAppTheme()
            },
            onSettingsChanged = { updated ->
                applyAppSettings(updated)
            },
            onUpdateGrid = { nextGrid, pushHistory ->
                if (pushHistory) {
                    history.push(project)
                }
                project = project.copy(grid = nextGrid)
                binding.canvasStage.project = project
                binding.canvasStage.grid = nextGrid
                if (!nextGrid.enabled) {
                    binding.canvasStage.gridEditMode = false
                }
                syncFloatingGridBar()
                syncGridOverlayState()
                syncHistoryButtons()
                saveAutoSave()
            },
            onToolsModifierChanged = {
                rebuildFooterTabs(AppSettingsStore.get(this))
                applyMainToolsLayout()
                if (!optionExpandController.isOpen()) {
                    renderBottomOptionsStrip()
                }
            },
            onOpenGridSnapSetup = {
                openGridSnapSettings()
            },
            onFitCanvasZoom = {
                binding.canvasStage.resetZoomToFit()
            },
            onOpenAutoSaveHistory = {
                openAutoSaveHistoryDialog()
            },
            onRequestStorageFolder = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (AppStorageManager.hasDirectRootStorageAccess(this)) {
                        Toast.makeText(this, "Active folder: ${AppStorageManager.getDisplayRootPath(this)}", Toast.LENGTH_LONG).show()
                    } else {
                        waitingForStorageGrant = true
                        runCatching { startActivity(AppStorageManager.buildManageStorageIntent(this)) }
                    }
                } else {
                    if (AppStorageManager.hasDirectRootStorageAccess(this)) {
                        Toast.makeText(this, "Active folder: ${AppStorageManager.getDisplayRootPath(this)}", Toast.LENGTH_LONG).show()
                    } else {
                        requestLegacyStoragePermLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_EXTERNAL_STORAGE,
                                Manifest.permission.WRITE_EXTERNAL_STORAGE
                            )
                        )
                    }
                }
            },
            onRequestExportJson = { name, content ->
                requestExportJson(name, content)
            },
            onRequestImportJson = { cb ->
                requestImportJson(cb)
            },
            onResetAllConfirmed = {
                val defaultSettings = AppSettingsStore.get(this)
                val defaultGrid = GridState(
                    snap = defaultSettings.snapEnabled,
                    artboardSnap = defaultSettings.artboardSnapEnabled
                )
                project = project.copy(grid = defaultGrid)
                binding.canvasStage.project = project
                binding.canvasStage.grid = defaultGrid
                binding.canvasStage.gridEditMode = false
                binding.canvasStage.resetZoomToFit()
                applyAppSettings(defaultSettings)
                bottomStripController.invalidateThemesCache()
                applyAppTheme()
                syncUi()
                saveAutoSave()
            }
        )
    )
}

internal fun MainActivity.promptStoragePermissionIfNeededImpl() {
    val prefs = getSharedPreferences("tz_storage_prefs", Context.MODE_PRIVATE)
    if (AppStorageManager.hasDirectRootStorageAccess(this)) return
    if (prefs.getBoolean("prompted_storage_v1", false)) return
    prefs.edit().putBoolean("prompted_storage_v1", true).apply()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val dark = ThemeManager.isDark(this)
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = this,
            title = "Enable TZ Photo Edit Storage",
            footerActions = listOf(
                ThemeManager.PopupFooterAction("NOT NOW", ThemeManager.textSecondary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("GRANT ACCESS", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                    waitingForStorageGrant = true
                    runCatching { startActivity(AppStorageManager.buildManageStorageIntent(this)) }
                }
            )
        ) { body, _ ->
            body.addView(TextView(this).apply {
                text = "Allow file access so TZ Photo Edit can create and manage your dedicated " +
                    "\"TZ Photo Edit\" folder (My Projects, My Text Styles, Colors, Gradients, ZIP, Auto Save) " +
                    "directly in Internal Storage."
                textSize = 13.5f
                setLineSpacing(0f, 1.25f)
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(dp(2), dp(6), dp(2), dp(6))
            })
        }
        scaffold.dialog.show()
    } else {
        val needsRead = androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) != PackageManager.PERMISSION_GRANTED
        val needsWrite = androidx.core.content.ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) != PackageManager.PERMISSION_GRANTED
        if (needsRead || needsWrite) {
            requestLegacyStoragePermLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }
}

internal fun MainActivity.rasterizeSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    if (sel is ImageLayer) return
    val appCtx = applicationContext
    RenderCacheManager.renderExecutor.execute {
        try {
            val rast = try {
                PixelLabRenderer.rasterizeLayerToImageLayer(appCtx, sel)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
                null
            } catch (_: Throwable) {
                null
            }
            RenderCacheManager.postMain {
                if (isDestroyed || isFinishing) return@postMain
                if (rast == null) {
                    Toast.makeText(this, "Unable to rasterize layer", Toast.LENGTH_SHORT).show()
                    return@postMain
                }
                mutateProject(pushToHistory = true) { p ->
                    p.copy(layers = p.layers.map { if (it.id == sel.id) rast else it })
                }
                selectLayer(rast.id)
                Toast.makeText(this, "Converted to Image layer", Toast.LENGTH_SHORT).show()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun MainActivity.hudCardBackgroundImpl(dark: Boolean): GradientDrawable {
    return GradientDrawable().apply {
        setColor(if (dark) Color.parseColor("#EB1E1E22") else Color.WHITE)
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), if (dark) Color.parseColor("#37363B") else Color.parseColor("#CBD5E1"))
    }
}

internal fun MainActivity.syncLayersButtonUiImpl() {
    if (!isBindingInitialized) return
    val dark = ThemeManager.isDark(this)
    val drawerOpen = binding.layersDrawer.visibility == View.VISIBLE
    if (drawerOpen) {
        binding.btnLayers.background = GradientDrawable().apply {
            setColor(Color.parseColor("#1D85F7"))
            cornerRadius = dp(12).toFloat()
        }
        binding.btnLayers.setColorFilter(Color.WHITE)
    } else {
        binding.btnLayers.background = hudCardBackground(dark)
        binding.btnLayers.setColorFilter(ThemeManager.textPrimary(dark))
    }
}

@Suppress("DEPRECATION")
internal fun MainActivity.applyAppThemeImpl() {
    val dark = ThemeManager.isDark(this)
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        window.statusBarColor = ThemeManager.statusBarBg(dark)
        window.navigationBarColor = ThemeManager.statusBarBg(dark)
    }
    binding.root.setBackgroundColor(ThemeManager.workspaceBg(dark))
    binding.statusBarSpacer.setBackgroundColor(ThemeManager.statusBarBg(dark))
    binding.navBarSpacer.setBackgroundColor(ThemeManager.statusBarBg(dark))
    binding.topBar.setBackgroundColor(ThemeManager.headerBg(dark))
    binding.tvHeaderTitle.setTextColor(Color.WHITE)
    binding.btnSave.setColorFilter(Color.WHITE)
    binding.btnMore.setColorFilter(Color.WHITE)

    // Floating HUD Cards
    val hudIconTint = ThemeManager.textPrimary(dark)
    binding.zoomControlPill.background = hudCardBackground(dark)
    binding.btnZoomOut.setColorFilter(hudIconTint)
    binding.zoomIndicatorPill.setTextColor(hudIconTint)
    binding.btnZoomIn.setColorFilter(hudIconTint)

    binding.historyHudPill.background = hudCardBackground(dark)
    binding.btnUndo.setColorFilter(hudIconTint)
    binding.btnRedo.setColorFilter(hudIconTint)
    binding.historyHudDivider.setBackgroundColor(ThemeManager.dividerColor(dark))

    binding.canvasToolsHudPill.background = hudCardBackground(dark)
    binding.canvasToolsHudDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
    syncLayersButtonUi()

    binding.canvasStage.isDarkTheme = dark

    binding.bottomControls.setBackgroundColor(ThemeManager.panelBg(dark))
    binding.optionsStripScroll.setBackgroundColor(ThemeManager.panelBg(dark))
    binding.bottomControlsDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
    binding.optionExpandPanel.setBackgroundColor(ThemeManager.sheetBg(dark))
    binding.optionExpandDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
    binding.tabsTopDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
    binding.tabsBar.setBackgroundColor(ThemeManager.tabsBarBg(dark))

    // Layers Drawer (Floating Panel with rounded left corners, strict outline clipping, sticky header & footer)
    val drawerRadius = dp(16).toFloat()
    val drawerRadii = floatArrayOf(drawerRadius, drawerRadius, 0f, 0f, 0f, 0f, drawerRadius, drawerRadius)
    binding.layersDrawer.background = GradientDrawable().apply {
        setColor(ThemeManager.panelBg(dark))
        cornerRadii = drawerRadii
    }
    binding.layersDrawer.foreground = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        cornerRadii = drawerRadii
        setStroke(dp(1), ThemeManager.borderColor(dark))
    }
    binding.layersDrawer.setPadding(0, 0, 0, 0)
    binding.layersDrawer.outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            if (view.width > 0 && view.height > 0) {
                outline.setRoundRect(0, 0, view.width + dp(16), view.height, drawerRadius)
            }
        }
    }
    binding.layersDrawer.clipToOutline = true
    binding.layersHeaderBar.setBackgroundColor(ThemeManager.cardBg(dark))
    binding.layersHeaderBar.elevation = 0f
    binding.layersHeaderBar.stateListAnimator = null
    binding.layersHeaderBar.outlineProvider = null
    binding.layersHeaderDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
    binding.layersTitle.setTextColor(ThemeManager.textPrimary(dark))
    binding.btnLayersNewFolder.setColorFilter(ThemeManager.accentPrimary(dark))
    binding.btnLayersSelectAll.setTextColor(ThemeManager.accentPrimary(dark))
    binding.btnLayersMultiSelect.setTextColor(ThemeManager.accentPrimary(dark))
    binding.btnCloseLayers.setColorFilter(ThemeManager.textPrimary(dark))
    binding.layersBatchBar.setBackgroundColor(ThemeManager.cardBg(dark))
    binding.layersBatchBar.elevation = 0f
    binding.layersBatchBar.stateListAnimator = null
    binding.layersBatchBar.outlineProvider = null
    if (binding.layersBatchBar.childCount > 0) {
        binding.layersBatchBar.getChildAt(0)?.setBackgroundColor(ThemeManager.dividerColor(dark))
    }
    val batchTint = ThemeManager.textPrimary(dark)
    binding.ivBatchHide.setColorFilter(batchTint)
    binding.tvBatchHide.setTextColor(batchTint)
    binding.ivBatchLock.setColorFilter(batchTint)
    binding.tvBatchLock.setTextColor(batchTint)
    for (btn in listOf(
        binding.btnBatchCopy,
        binding.btnBatchFolderMove,
        binding.btnBatchUnfold,
        binding.btnBatchFront,
        binding.btnBatchBack,
        binding.btnBatchUp,
        binding.btnBatchDown,
        binding.btnBatchAlign
    )) {
        (btn.getChildAt(0) as? ImageView)?.setColorFilter(batchTint)
        (btn.getChildAt(1) as? TextView)?.setTextColor(batchTint)
    }
    binding.ivBatchGroup.setColorFilter(ThemeManager.accentBlue(dark))
    binding.tvBatchGroup.setTextColor(ThemeManager.accentBlue(dark))
    binding.ivBatchLink.setColorFilter(ThemeManager.accentBlue(dark))
    binding.tvBatchLink.setTextColor(ThemeManager.accentBlue(dark))
    (binding.btnBatchMerge.getChildAt(0) as? ImageView)?.setColorFilter(ThemeManager.accentBlue(dark))
    (binding.btnBatchMerge.getChildAt(1) as? TextView)?.setTextColor(ThemeManager.accentBlue(dark))
    (binding.btnBatchDelete.getChildAt(0) as? ImageView)?.setColorFilter(ThemeManager.dangerColor(dark))
    (binding.btnBatchDelete.getChildAt(1) as? TextView)?.setTextColor(ThemeManager.dangerColor(dark))

    // Styles Popup
    binding.stylesPopup.background = ThemeManager.dialogCardDrawable(this, dark, 14)
    if (binding.stylesPopup.childCount >= 3) {
        binding.stylesPopup.getChildAt(1)?.setBackgroundColor(ThemeManager.dividerColor(dark))
    }
    for (pBtn in listOf(binding.btnPopupBrowse, binding.btnPopupSave)) {
        (pBtn.getChildAt(0) as? ImageView)?.setColorFilter(ThemeManager.iconInactive(dark))
        (pBtn.getChildAt(1) as? TextView)?.setTextColor(ThemeManager.textPrimary(dark))
    }

    syncTabHighlight()
    syncHandToolUi()
    syncFloatingGridBar()
    syncGridOverlayState()
    if (isLayersDrawerInitialized) {
        layersDrawerController.refreshTheme()
    }
    if (isOptionExpandInitialized) {
        optionExpandController.applyTheme()
    renderDocumentTabsBar()
        if (!optionExpandController.isOpen()) {
            renderBottomOptionsStrip()
        }
    }
}

