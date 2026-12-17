package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.QuotesActivity
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.TextCaseFormatter
import com.tzerone.tzphotoedit.engine.TextCaseMode
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanOp
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetPreset
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import java.io.File
import kotlin.math.roundToInt

interface BottomStripCallbacks {
    fun isUiAlive(): Boolean
    fun getActiveTab(): StudioTab
    fun getProject(): ProjectState
    fun getSelectedLayer(): CanvasLayer?
    fun selectLayer(id: String?)
    fun setActiveTab(tab: StudioTab)
    fun pushHistory(snapshot: ProjectState)
    fun setProjectAndSync(project: ProjectState, selectedId: String?)
    fun mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState)
    fun addLayer(layer: CanvasLayer)
    fun duplicateSelectedLayer()
    fun bringSelectedToFront()
    fun sendSelectedToBack()
    fun moveSelectedLayerUp() {}
    fun moveSelectedLayerDown() {}
    fun deleteSelectedLayer()
    fun rasterizeSelectedLayer()
    fun openTextEditorFor(layer: TextLayer)
    fun addNewText(initial: String)
    fun openQuotesActivity()
    fun openStickersDialog()
    fun openShapeCreator()
    fun startNewBezier()
    fun openAdvanceImageSize()
    fun openImportProjectPicker(onImported: (ProjectState) -> Unit)
    fun launchReselectImage(layerId: String)
    fun launchPickMultipleImages()
    fun launchPickBgImage()
    fun fitSelectedLayerToArtboard() {}
    fun toggleStylesPopup()
    fun hideStylesPopup()
    fun syncUi()
    fun getSelectedLayerIds(): Set<String> = emptySet()
    fun onSelectLayerIds(ids: Set<String>) {}
    fun openAddArtboardDialog() {}
    fun launchImportSvgFromGallery() {}
    fun launchImportSvgFromFiles() {}
    fun openPasteSvgDialog() {}
    fun openLayoutPresetsDialog() {}
    fun cropArtboardToBounds() {}
    fun toggleLockSelectedLayer() {}
    fun toggleHideSelectedLayer() {}
    fun deleteSelectedArtboard() {}
    fun mergeMultiSelectedLayers() {}
    fun convertSelectedTextToShapes() {}
    fun hasMultipleTabs(): Boolean = false
    fun hasUniversalClipboard(): Boolean = false
    fun universalCopySelectedLayer() {}
    fun universalPasteLayer() {}
}

/**
 * Renders the bottom contextual strip for THEMES / TEXT / SHAPES / BG / EFFECTS.
 * All file enumeration, JSON metadata parsing, and thumbnail rendering for THEMES run off the main thread.
 */
class BottomStripController(
    private val context: Context,
    private val binding: ActivityMainBinding,
    private val optionExpandController: OptionExpandController,
    private val callbacks: BottomStripCallbacks
) {

    private var lastThemesStripSignature: String? = null
    private var lastNonThemeStripSignature: String? = null
    private var themesLoadGeneration: Int = 0
    private var cachedSelectableBgRes: Int? = null
    private val themeNameCache = HashMap<String, Pair<Long, String>>()
    private var lastBottomStripKey: String? = null
    private val bottomStripScrollMap = HashMap<String, Int>()
    private var lastQuickCaseLayerId: String? = null
    private var lastQuickCaseMode: TextCaseMode? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

    private fun getSelectableBgRes(): Int {
        cachedSelectableBgRes?.let { return it }
        val outVal = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackground, outVal, true)
        return outVal.resourceId.also { cachedSelectableBgRes = it }
    }

    fun invalidateThemesCache() {
        lastThemesStripSignature = null
    }

    fun render() {
        val strip = binding.optionsStrip
        val activeTab = callbacks.getActiveTab()
        val sel = callbacks.getSelectedLayer()
        val dark = ThemeManager.isDark(context)
        val iconColor = ThemeManager.iconInactive(dark)
        val activeColor = ThemeManager.iconActive(dark)
        val activeBubbleColor = ThemeManager.selectedStripBubble(dark)
        val dividerColor = ThemeManager.dividerColor(dark)

        val stripKey = "${activeTab.name}_${sel?.let { it::class.simpleName } ?: "NONE"}"
        val activeToolId = optionExpandController.activeToolId

        val selectedIds = callbacks.getSelectedLayerIds()
        val curProjForSig = callbacks.getProject()
        val selectedLayersForSig = if (selectedIds.size >= 2) {
            curProjForSig.layers.filter { it.id in selectedIds }
        } else {
            emptyList()
        }
        val hasRasterInMulti = selectedLayersForSig.any { it is ImageLayer || it is DrawingLayer } ||
            (sel is ImageLayer || sel is DrawingLayer)
        val booleanMultiCount = selectedLayersForSig.count {
            VectorBooleanEngine.isBooleanSupported(it)
        }
        val canVectorBooleanSingle = sel != null &&
            VectorBooleanEngine.isBooleanSupported(sel) &&
            VectorBooleanEngine.findOverlappingGroupForLayer(curProjForSig, sel).size >= 2
        val activeAbCount = curProjForSig.effectiveArtboards().size

        if (activeTab == StudioTab.THEMES) {
            lastNonThemeStripSignature = null
        } else {
            lastThemesStripSignature = null
            val shapeHasRadius = (sel as? ShapeLayer)?.shapeLabel == BoundedShapeLabel.RECT
            val tmRev = ToolsModifierStore.revision
            val multiTabsSig = callbacks.hasMultipleTabs()
            val hasUClipSig = callbacks.hasUniversalClipboard()
            val nonThemeSig = "$stripKey|$dark|$activeToolId|$shapeHasRadius|$tmRev|${selectedIds.size}|$hasRasterInMulti|$booleanMultiCount|$canVectorBooleanSingle|$activeAbCount|${sel?.locked}|${sel?.hidden}|$multiTabsSig|$hasUClipSig"
            if (nonThemeSig == lastNonThemeStripSignature && strip.childCount > 0) {
                lastBottomStripKey = stripKey
                return
            }
            lastNonThemeStripSignature = nonThemeSig
        }

        val gen = ++themesLoadGeneration
        val prevKey = lastBottomStripKey
        if (prevKey != null && strip.childCount > 0) {
            bottomStripScrollMap[prevKey] = binding.optionsStripScroll.scrollX
        }
        lastBottomStripKey = stripKey

        if (activeTab != StudioTab.THEMES) {
            strip.removeAllViews()
        }

        val selectableBgRes = getSelectableBgRes()

        fun addStripAction(
            iconRes: Int,
            label: String,
            toolKey: String? = null,
            selected: Boolean = false,
            action: () -> Unit
        ) {
            val isSelected = selected || (toolKey != null && optionExpandController.activeToolId == toolKey)
            val btn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
                minimumWidth = dp(64)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                if (selectableBgRes != 0) {
                    setBackgroundResource(selectableBgRes)
                }
                setOnClickListener {
                    if (toolKey != null && toolKey == optionExpandController.activeToolId) {
                        return@setOnClickListener
                    }
                    if (optionExpandController.isOpen() && toolKey == null) {
                        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                    }
                    action()
                    if (!optionExpandController.isOpen()) {
                        render()
                    }
                }
            }
            val iconHolder = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                if (isSelected) {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(activeBubbleColor)
                    }
                }
            }
            val iv = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                scaleType = ImageView.ScaleType.FIT_CENTER
                alpha = 1f
                setImageResource(iconRes)
                setColorFilter(if (isSelected) activeColor else iconColor)
            }
            iconHolder.addView(iv)
            val tv = TextView(context).apply {
                text = label
                textSize = 10.5f
                isSingleLine = true
                maxLines = 1
                ellipsize = null
                alpha = 1f
                typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, dp(2), 0, 0)
                setTextColor(if (isSelected) activeColor else iconColor)
            }
            btn.addView(iconHolder)
            btn.addView(tv)
            strip.addView(btn)
        }

        fun addStripDivider() {
            strip.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(1), dp(46)).apply {
                    setMargins(dp(2), dp(8), dp(2), dp(8))
                }
                setBackgroundColor(dividerColor)
            })
        }

        fun addMultiSelectDivider() {
            strip.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(1), dp(46)).apply {
                    setMargins(dp(4), dp(8), dp(4), dp(8))
                }
                setBackgroundColor(dividerColor)
            })
        }

        fun injectMultiSelectLeftEngineTools() {
            if (selectedIds.size < 2) return
            val selectedLayers = curProjForSig.layers.filter { it.id in selectedIds }
            val hasImageSelected = sel is ImageLayer ||
                sel is DrawingLayer ||
                selectedLayers.any { it is ImageLayer || it is DrawingLayer }
            val allVectorCapable = selectedLayers.size >= 2 &&
                selectedLayers.all { VectorBooleanEngine.isBooleanSupported(it) }

            if (!hasImageSelected && allVectorCapable) {
                addStripAction(R.drawable.ic_boolean_intersect, "pathfinder", toolKey = "shape_boolean") {
                    callbacks.hideStylesPopup()
                    optionExpandController.openTool("shape_boolean", "Pathfinder")
                }
                addStripAction(R.drawable.ic_shape_builder, "shape builder", toolKey = "shape_builder") {
                    callbacks.hideStylesPopup()
                    optionExpandController.openTool("shape_builder", "Shape Builder")
                }
            }
            addStripAction(R.drawable.ic_merge_layers, "merge") {
                callbacks.hideStylesPopup()
                callbacks.mergeMultiSelectedLayers()
            }
            addMultiSelectDivider()
        }

        fun addSavedProjectTile(projFile: File) {
            val btn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
                minimumWidth = dp(64)
                setPadding(dp(6), dp(3), dp(6), dp(3))
                if (selectableBgRes != 0) setBackgroundResource(selectableBgRes)
                setOnClickListener {
                    val displayTitle = themeNameCache[projFile.absolutePath]?.second ?: projFile.nameWithoutExtension
                    Dialogs.showConfirmDialog(
                        context = context,
                        title = "Confirmation :",
                        message = "Are you sure you want to apply \"$displayTitle\" ? Your current canvas edits will be replaced."
                    ) {
                        val appCtx = context.applicationContext
                        RenderCacheManager.ioExecutor.execute {
                            try {
                                val loaded = runCatching {
                                    AppStorageManager.readProjectStateFromFile(appCtx, projFile, extractAssetsToLocalDir = true)
                                }.getOrNull()
                                RenderCacheManager.postMain {
                                    if (!callbacks.isUiAlive()) return@postMain
                                    if (loaded != null) {
                                        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                                        callbacks.pushHistory(callbacks.getProject())
                                        callbacks.setProjectAndSync(loaded, loaded.layers.firstOrNull()?.id)
                                    } else {
                                        Toast.makeText(appCtx, "Failed to open project", Toast.LENGTH_SHORT).show()
                                    }
                                }
                        
                            } catch (_: OutOfMemoryError) {
                                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                            } catch (_: Throwable) {}
                        }
                    }
                }
            }
            val ivThumb = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(dark))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), ThemeManager.borderColor(dark))
                }
                clipToOutline = true
            }
            val cachedEntry = themeNameCache[projFile.absolutePath]
            val cachedName = cachedEntry?.takeIf { it.first == projFile.lastModified() }?.second
            val tvName = TextView(context).apply {
                text = cachedName ?: projFile.nameWithoutExtension
                textSize = 10f
                isSingleLine = true
                maxLines = 1
                maxWidth = dp(62)
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
                setTextColor(iconColor)
            }
            val cachedThumb = AppStorageManager.getCachedThumbnail(projFile)
            if (cachedThumb != null) {
                ivThumb.setImageBitmap(cachedThumb)
            }
            if (cachedThumb == null || cachedName == null) {
                val fileMod = projFile.lastModified()
                val fileKey = projFile.absolutePath
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val resolvedName = if (cachedName == null) {
                            AppStorageManager.readProjectMetaFromFile(projFile)
                                ?.first?.substringBefore('\u0000')
                                ?.ifBlank { projFile.nameWithoutExtension }
                                ?: projFile.nameWithoutExtension
                        } else null
                        val thumb = if (cachedThumb == null) {
                            Dialogs.loadProjectThumbnail(appCtx, projFile)
                        } else null
                        RenderCacheManager.postMain {
                            if (!callbacks.isUiAlive() || gen != themesLoadGeneration) return@postMain
                            if (resolvedName != null) {
                                themeNameCache[fileKey] = fileMod to resolvedName
                                tvName.text = resolvedName
                            }
                            if (thumb != null) {
                                ivThumb.setImageBitmap(thumb)
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            }
            btn.addView(ivThumb)
            btn.addView(tvName)
            strip.addView(btn)
        }

        fun addPresetButtons(assetPresets: List<AssetPreset>) {
            for (preset in assetPresets) {
                val btn = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.MATCH_PARENT
                    )
                    minimumWidth = dp(64)
                    setPadding(dp(6), dp(3), dp(6), dp(3))
                    if (selectableBgRes != 0) setBackgroundResource(selectableBgRes)
                    setOnClickListener {
                        Dialogs.showConfirmDialog(
                            context = context,
                            title = "Confirmation :",
                            message = "Are you sure you want to apply the template \"${preset.name}\" ? Your current canvas edits will be replaced."
                        ) {
                            optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                            val curProj = callbacks.getProject()
                            val ab = curProj.activeArtboard()
                            val syncedLayers = if (ab.x == 0f && ab.y == 0f) {
                                preset.project.layers
                            } else {
                                preset.project.layers.map { l -> l.copyBase(x = l.x + ab.x, y = l.y + ab.y) }
                            }
                            val nextProj = curProj.resizingArtboard(ab.id, preset.project.width, preset.project.height)
                                .withActiveArtboardUpdated { curAb ->
                                    curAb.copy(background = preset.project.background)
                                }
                                .copy(
                                    effects = preset.project.effects,
                                    layers = syncedLayers
                                )
                            callbacks.pushHistory(curProj)
                            callbacks.setProjectAndSync(
                                nextProj,
                                nextProj.layers.firstOrNull()?.id
                            )
                        }
                    }
                }
                val thumbUri = preset.thumbUri
                val cachedThumb = thumbUri?.let { AppStorageManager.getCachedPresetThumb(it) }
                if (thumbUri != null) {
                    val ivPreset = ImageView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        background = GradientDrawable().apply {
                            setColor(ThemeManager.panelSecondaryBg(dark))
                            cornerRadius = dp(8).toFloat()
                            setStroke(dp(1), ThemeManager.borderColor(dark))
                        }
                        clipToOutline = true
                        if (cachedThumb != null) {
                            setImageBitmap(cachedThumb)
                        }
                    }
                    if (cachedThumb == null) {
                        val appCtx = context.applicationContext
                        RenderCacheManager.ioExecutor.execute {
                            try {
                                val bmp = PixelLabRenderer.loadBitmap(appCtx, thumbUri)?.also {
                                    AppStorageManager.putCachedPresetThumb(thumbUri, it)
                                }
                                if (bmp != null) {
                                    RenderCacheManager.postMain {
                                        if (!callbacks.isUiAlive() || gen != themesLoadGeneration) return@postMain
                                        ivPreset.setImageBitmap(bmp)
                                    }
                                }
                        
                            } catch (_: OutOfMemoryError) {
                                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                            } catch (_: Throwable) {}
                        }
                    }
                    btn.addView(ivPreset)
                }
                btn.addView(TextView(context).apply {
                    text = preset.name
                    textSize = 10f
                    isSingleLine = true
                    maxLines = 1
                    maxWidth = dp(62)
                    ellipsize = TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                    setTextColor(iconColor)
                })
                strip.addView(btn)
            }
        }

        when (activeTab) {
            StudioTab.THEMES -> {
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val savedProjects = AppStorageManager.getDisplayedBottomBarProjects(appCtx).take(AppStorageManager.MAX_BOTTOM_BAR_PROJECTS)
                        val sig = "$dark|$activeToolId|" + savedProjects.joinToString(";") { "${it.absolutePath}:${it.lastModified()}" }
                        val assetPresets = AssetRepository.loadPresets(appCtx)
                        for (preset in assetPresets) {
                            val uri = preset.thumbUri ?: continue
                            if (AppStorageManager.getCachedPresetThumb(uri) == null) {
                                PixelLabRenderer.loadBitmap(appCtx, uri)?.let {
                                    AppStorageManager.putCachedPresetThumb(uri, it)
                                }
                            }
                        }
                        RenderCacheManager.postMain {
                            if (!callbacks.isUiAlive() || gen != themesLoadGeneration || callbacks.getActiveTab() != StudioTab.THEMES) {
                                return@postMain
                            }
                            if (sig == lastThemesStripSignature && strip.childCount > 0) {
                                return@postMain
                            }
                            lastThemesStripSignature = sig
                            strip.removeAllViews()

                            addStripAction(R.drawable.ic_folder, "my projects") {
                                Dialogs.showProjectsDialog(
                                    context = context,
                                    onRequestImportProject = { onImported -> callbacks.openImportProjectPicker(onImported) },
                                    onDisplayedProjectsChanged = {
                                        lastThemesStripSignature = null
                                        render()
                                    }
                                ) { loaded ->
                                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                                    callbacks.pushHistory(callbacks.getProject())
                                    lastThemesStripSignature = null
                                    callbacks.setProjectAndSync(loaded, loaded.layers.firstOrNull()?.id)
                                }
                            }
                            addStripDivider()
                            for (projFile in savedProjects) {
                                addSavedProjectTile(projFile)
                            }
                            if (savedProjects.isNotEmpty()) {
                                addStripDivider()
                            }
                            addPresetButtons(assetPresets)
                            strip.requestLayout()
                            val restoreX = bottomStripScrollMap[stripKey] ?: 0
                            if (restoreX > 0) {
                                binding.optionsStripScroll.post {
                                    if (!callbacks.isUiAlive() || !binding.optionsStripScroll.isAttachedToWindow) return@post
                                    val maxScroll = (strip.width - binding.optionsStripScroll.width).coerceAtLeast(0)
                                    binding.optionsStripScroll.scrollTo(restoreX.coerceIn(0, maxScroll), 0)
                                }
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
                return
            }

            StudioTab.TEXT -> {
                injectMultiSelectLeftEngineTools()
                val isMulti = selectedIds.size >= 2
                val textTargets = if (isMulti) {
                    selectedLayersForSig.filterIsInstance<TextLayer>()
                } else {
                    listOfNotNull(sel as? TextLayer)
                }
                val hasText = textTargets.isNotEmpty()
                val area = if (hasText) ToolArea.TEXT_SELECTED else ToolArea.TEXT_EMPTY
                val tools = ToolsModifierStore.getVisibleTools(context, area)
                val hideStylesIfNeeded = area == ToolArea.TEXT_SELECTED
                tools.forEachIndexed { _, entry ->
                    fun maybeHideStyles() {
                        if (hideStylesIfNeeded) callbacks.hideStylesPopup()
                    }
                    when (entry.id) {
                        "text_add" -> addStripAction(R.drawable.ic_text, entry.label) { callbacks.addNewText("New Text") }
                        "text_quotes" -> addStripAction(R.drawable.ic_quotes, entry.label) { callbacks.openQuotesActivity() }
                        "text_styles" -> addStripAction(R.drawable.ic_styles, entry.label, toolKey = "text_styles") { callbacks.toggleStylesPopup() }
                        "text_edit" -> if (!isMulti) {
                            addStripAction(R.drawable.ic_edit, entry.label) {
                                maybeHideStyles()
                                val cur = callbacks.getSelectedLayer() as? TextLayer ?: return@addStripAction
                                callbacks.openTextEditorFor(cur)
                            }
                        }
                        "text_case" -> addStripAction(R.drawable.ic_text_case, entry.label) {
                            maybeHideStyles()
                            val cur = textTargets.firstOrNull() ?: return@addStripAction
                            val targetIds = textTargets.mapTo(HashSet()) { it.id }
                            val nextMode = if (lastQuickCaseLayerId == cur.id) {
                                when (lastQuickCaseMode) {
                                    TextCaseMode.UPPERCASE -> TextCaseMode.LOWERCASE
                                    TextCaseMode.LOWERCASE -> TextCaseMode.SENTENCE
                                    else -> TextCaseMode.UPPERCASE
                                }
                            } else {
                                when {
                                    cur.text == TextCaseFormatter.format(cur.text, TextCaseMode.UPPERCASE) &&
                                        cur.text != TextCaseFormatter.format(cur.text, TextCaseMode.LOWERCASE) -> TextCaseMode.LOWERCASE
                                    cur.text == TextCaseFormatter.format(cur.text, TextCaseMode.LOWERCASE) &&
                                        cur.text != TextCaseFormatter.format(cur.text, TextCaseMode.UPPERCASE) -> TextCaseMode.SENTENCE
                                    else -> TextCaseMode.UPPERCASE
                                }
                            }
                            lastQuickCaseLayerId = cur.id
                            lastQuickCaseMode = nextMode
                            callbacks.mutateProject(true) { p ->
                                p.copy(layers = p.layers.map { l ->
                                    if (l is TextLayer && l.id in targetIds) {
                                        val nextText = TextCaseFormatter.format(l.text, nextMode)
                                        val updated = l.copy(text = nextText)
                                        PixelLabRenderer.remeasureTextLayer(updated, l, context)
                                    } else l
                                })
                            }
                        }
                        "copy" -> {
                            addStripAction(R.drawable.ic_copy, entry.label) { maybeHideStyles(); callbacks.duplicateSelectedLayer() }
                            if (callbacks.hasMultipleTabs()) {
                                addStripAction(R.drawable.ic_copy, "U Copy") { maybeHideStyles(); callbacks.universalCopySelectedLayer() }
                                addStripAction(R.drawable.ic_paste, "U Paste") { maybeHideStyles(); callbacks.universalPasteLayer() }
                            }
                        }
                        "delete" -> addStripAction(R.drawable.ic_delete, entry.label) { maybeHideStyles(); callbacks.deleteSelectedLayer() }
                        "to_front" -> addStripAction(R.drawable.ic_to_front, entry.label) { maybeHideStyles(); callbacks.bringSelectedToFront() }
                        "to_back" -> addStripAction(R.drawable.ic_to_back, entry.label) { maybeHideStyles(); callbacks.sendSelectedToBack() }
                        "layer_up" -> addStripAction(R.drawable.ic_chevron_up, entry.label) { maybeHideStyles(); callbacks.moveSelectedLayerUp() }
                        "layer_down" -> addStripAction(R.drawable.ic_chevron_down, entry.label) { maybeHideStyles(); callbacks.moveSelectedLayerDown() }
                        "position" -> addStripAction(R.drawable.ic_position, entry.label, toolKey = "position") { maybeHideStyles(); optionExpandController.openTool("position", "Position") }
                        "rel_position" -> addStripAction(R.drawable.ic_rel_position, entry.label, toolKey = "rel_position") { maybeHideStyles(); optionExpandController.openTool("rel_position", "Relative Position") }
                        "fit_size" -> addStripAction(R.drawable.ic_fit_screen, entry.label) { maybeHideStyles(); callbacks.fitSelectedLayerToArtboard() }
                        "shape_boolean" -> if (!isMulti) {
                            addStripAction(R.drawable.ic_boolean_intersect, entry.label, toolKey = "shape_boolean") { maybeHideStyles(); optionExpandController.openTool("shape_boolean", "Pathfinder") }
                        }
                        "shape_builder" -> if (!isMulti) {
                            addStripAction(R.drawable.ic_shape_builder, entry.label, toolKey = "shape_builder") { maybeHideStyles(); optionExpandController.openTool("shape_builder", "Shape Builder") }
                        }
                        "text_align" -> addStripAction(R.drawable.ic_align, entry.label, toolKey = "text_align") { maybeHideStyles(); optionExpandController.openTool("text_align", "Align") }
                        "text_spacing" -> addStripAction(R.drawable.ic_spacing, entry.label, toolKey = "text_spacing") { maybeHideStyles(); optionExpandController.openTool("text_spacing", "Spacing") }
                        "text_padding" -> addStripAction(R.drawable.ic_padding, entry.label, toolKey = "text_padding") { maybeHideStyles(); optionExpandController.openTool("text_padding", "Padding") }
                        "text_font" -> addStripAction(R.drawable.ic_font, entry.label) {
                            maybeHideStyles()
                            val cur = textTargets.firstOrNull() ?: return@addStripAction
                            val targetIds = textTargets.mapTo(HashSet()) { it.id }
                            Dialogs.showFontPickerDialog(context, cur.fontName, cur.text) { chosen ->
                                if (!callbacks.isUiAlive()) return@showFontPickerDialog
                                callbacks.mutateProject(true) { p ->
                                    p.copy(layers = p.layers.map { l ->
                                        if (l is TextLayer && l.id in targetIds) {
                                            val updated = l.copy(fontName = chosen)
                                            PixelLabRenderer.remeasureTextLayer(updated, l, context)
                                        } else l
                                    })
                                }
                            }
                        }
                        "text_style" -> addStripAction(R.drawable.ic_bold, entry.label, toolKey = "text_style") { maybeHideStyles(); optionExpandController.openTool("text_style", "Font Style") }
                        "text_size" -> addStripAction(R.drawable.ic_size, entry.label, toolKey = "text_size") { maybeHideStyles(); optionExpandController.openTool("text_size", "Text Size") }
                        "text_color" -> addStripAction(R.drawable.ic_color_fill, entry.label, toolKey = "text_color") { maybeHideStyles(); optionExpandController.openTool("text_color", "Text Color") }
                        "eyedropper" -> addStripAction(R.drawable.ic_eyedropper, entry.label, toolKey = "eyedropper") { maybeHideStyles(); optionExpandController.openTool("eyedropper", "Eyedropper") }
                        "color_palette" -> addStripAction(R.drawable.ic_color_palette, entry.label, toolKey = "color_palette") { maybeHideStyles(); optionExpandController.openTool("color_palette", "Color Palette") }
                        "grad_crop" -> addStripAction(R.drawable.ic_grad_crop, entry.label, toolKey = "grad_crop") { maybeHideStyles(); optionExpandController.openTool("grad_crop", "Grad Crop") }
                        "text_curve" -> addStripAction(R.drawable.ic_curve, entry.label, toolKey = "text_curve") { maybeHideStyles(); optionExpandController.openTool("text_curve", "Curve") }
                        "text_bg" -> addStripAction(R.drawable.ic_text_bg, entry.label, toolKey = "text_bg") { maybeHideStyles(); optionExpandController.openTool("text_bg", "Text Background") }
                        "text_texture" -> addStripAction(R.drawable.ic_texture, entry.label, toolKey = "text_texture") { maybeHideStyles(); optionExpandController.openTool("text_texture", "Texture") }
                        "opacity" -> addStripAction(R.drawable.ic_opacity, entry.label, toolKey = "opacity") { maybeHideStyles(); optionExpandController.openTool("opacity", "Opacity") }
                        "text_stroke" -> addStripAction(R.drawable.ic_stroke, entry.label, toolKey = "text_stroke") { maybeHideStyles(); optionExpandController.openTool("text_stroke", "Stroke") }
                        "text_shadow" -> addStripAction(R.drawable.ic_shadow, entry.label, toolKey = "text_shadow") { maybeHideStyles(); optionExpandController.openTool("text_shadow", "Shadow") }
                        "realistic_shadow" -> addStripAction(R.drawable.ic_realistic_shadow, entry.label, toolKey = "realistic_shadow") { maybeHideStyles(); optionExpandController.openTool("realistic_shadow", "Realistic Shadow") }
                        "text_inner_shadow" -> addStripAction(R.drawable.ic_inner_shadow, entry.label, toolKey = "text_inner_shadow") { maybeHideStyles(); optionExpandController.openTool("text_inner_shadow", "Inner Shadow") }
                        "text_emboss" -> addStripAction(R.drawable.ic_emboss, entry.label, toolKey = "text_emboss") { maybeHideStyles(); optionExpandController.openTool("text_emboss", "Emboss") }
                        "text_reflection" -> addStripAction(R.drawable.ic_reflection, entry.label, toolKey = "text_reflection") { maybeHideStyles(); optionExpandController.openTool("text_reflection", "Reflection") }
                        "layer_shining" -> addStripAction(R.drawable.ic_shining, entry.label, toolKey = "layer_shining") { maybeHideStyles(); optionExpandController.openTool("layer_shining", "Shining") }
                        "layer_glow" -> addStripAction(R.drawable.ic_glow, entry.label, toolKey = "layer_glow") { maybeHideStyles(); optionExpandController.openTool("layer_glow", "Glow") }
                        "layer_relight" -> addStripAction(R.drawable.ic_relight, entry.label, toolKey = "layer_relight") { maybeHideStyles(); optionExpandController.openTool("layer_relight", "Relight") }

                        "layer_blend" -> addStripAction(R.drawable.ic_blend_mode, entry.label, toolKey = "layer_blend") { maybeHideStyles(); optionExpandController.openTool("layer_blend", "Blend Mode") }
                        "rotate" -> addStripAction(R.drawable.ic_rotate, entry.label, toolKey = "rotate") { maybeHideStyles(); optionExpandController.openTool("rotate", "Rotate") }
                        "layer_perspective" -> if (!isMulti) addStripAction(R.drawable.ic_perspective, entry.label, toolKey = "layer_perspective") { maybeHideStyles(); optionExpandController.openTool("layer_perspective", "Perspective") }
                        "3d_rotate" -> addStripAction(R.drawable.ic_3d_rotate, entry.label, toolKey = "3d_rotate") { maybeHideStyles(); optionExpandController.openTool("3d_rotate", "3D Rotate") }
                        "text_3d" -> addStripAction(R.drawable.ic_3d, entry.label, toolKey = "text_3d") { maybeHideStyles(); optionExpandController.openTool("text_3d", "3D Text") }
                        "text_3d_shadow" -> addStripAction(R.drawable.ic_3d_shadow, entry.label, toolKey = "text_3d_shadow") { maybeHideStyles(); optionExpandController.openTool("text_3d_shadow", "3D Shadow") }
                        "layer_mask" -> if (!isMulti) addStripAction(R.drawable.ic_mask, entry.label, toolKey = "layer_mask") { maybeHideStyles(); optionExpandController.openTool("layer_mask", "Mask") }
                        "text_to_shape" -> if (!isMulti) addStripAction(R.drawable.ic_text_to_shape, entry.label) { maybeHideStyles(); callbacks.convertSelectedTextToShapes() }
                        "to_image" -> if (!isMulti) addStripAction(R.drawable.ic_image, entry.label) { maybeHideStyles(); callbacks.rasterizeSelectedLayer() }
                    }
                }
                if (area == ToolArea.TEXT_EMPTY && callbacks.hasMultipleTabs()) {
                    addStripAction(R.drawable.ic_paste, "U Paste") { callbacks.universalPasteLayer() }
                }
            }

            StudioTab.IMAGE -> {
                injectMultiSelectLeftEngineTools()
                val isMulti = selectedIds.size >= 2
                val anyImg = sel is ImageLayer || (isMulti && selectedLayersForSig.any { it is ImageLayer })
                val anyImgOrDraw = anyImg || sel is DrawingLayer || (isMulti && selectedLayersForSig.any { it is DrawingLayer })
                if (anyImgOrDraw) {
                    val tools = ToolsModifierStore.getVisibleTools(context, ToolArea.IMAGE_SELECTED)
                    val isSingleImg = !isMulti && sel is ImageLayer
                    for (entry in tools) {
                        when (entry.id) {
                            "img_reselect" -> if (isSingleImg) addStripAction(R.drawable.ic_reselect, entry.label) {
                                val cur = callbacks.getSelectedLayer() as? ImageLayer ?: return@addStripAction
                                callbacks.launchReselectImage(cur.id)
                            }
                            "img_crop" -> if (isSingleImg) addStripAction(R.drawable.ic_crop_tool, entry.label, toolKey = "img_crop") { optionExpandController.openTool("img_crop", "Crop & Flip") }
                            "copy" -> {
                                addStripAction(R.drawable.ic_copy, entry.label) { callbacks.duplicateSelectedLayer() }
                                if (callbacks.hasMultipleTabs()) {
                                    addStripAction(R.drawable.ic_copy, "U Copy") { callbacks.universalCopySelectedLayer() }
                                    addStripAction(R.drawable.ic_paste, "U Paste") { callbacks.universalPasteLayer() }
                                }
                            }
                            "delete" -> addStripAction(R.drawable.ic_delete, entry.label) { callbacks.deleteSelectedLayer() }
                            "to_front" -> addStripAction(R.drawable.ic_to_front, entry.label) { callbacks.bringSelectedToFront() }
                            "to_back" -> addStripAction(R.drawable.ic_to_back, entry.label) { callbacks.sendSelectedToBack() }
                            "layer_up" -> addStripAction(R.drawable.ic_chevron_up, entry.label) { callbacks.moveSelectedLayerUp() }
                            "layer_down" -> addStripAction(R.drawable.ic_chevron_down, entry.label) { callbacks.moveSelectedLayerDown() }
                            "position" -> addStripAction(R.drawable.ic_position, entry.label, toolKey = "position") { optionExpandController.openTool("position", "Position") }
                            "rel_position" -> addStripAction(R.drawable.ic_rel_position, entry.label, toolKey = "rel_position") { optionExpandController.openTool("rel_position", "Relative Position") }
                            "rel_size" -> addStripAction(R.drawable.ic_rel_size, entry.label, toolKey = "rel_size") { optionExpandController.openTool("rel_size", "Relative Size") }
                            "fit_size" -> addStripAction(R.drawable.ic_fit_screen, entry.label) { callbacks.fitSelectedLayerToArtboard() }
                            "layer_padding" -> if (anyImg) addStripAction(R.drawable.ic_padding, entry.label, toolKey = "layer_padding") { optionExpandController.openTool("layer_padding", "Padding") }
                            "layer_radius" -> if (anyImg) addStripAction(R.drawable.ic_radius, entry.label, toolKey = "layer_radius") { optionExpandController.openTool("layer_radius", "Corner Radius") }
                            "opacity" -> addStripAction(R.drawable.ic_opacity, entry.label, toolKey = "opacity") { optionExpandController.openTool("opacity", "Opacity") }
                            "img_blur" -> if (anyImg) addStripAction(R.drawable.ic_blur, entry.label, toolKey = "img_blur") { optionExpandController.openTool("img_blur", "Blur") }
                            "shape_stroke" -> if (anyImg) addStripAction(R.drawable.ic_stroke, entry.label, toolKey = "shape_stroke") { optionExpandController.openTool("shape_stroke", "Stroke") }
                            "shape_shadow" -> if (anyImg) addStripAction(R.drawable.ic_shadow, entry.label, toolKey = "shape_shadow") { optionExpandController.openTool("shape_shadow", "Shadow") }
                            "realistic_shadow" -> if (anyImg) addStripAction(R.drawable.ic_realistic_shadow, entry.label, toolKey = "realistic_shadow") { optionExpandController.openTool("realistic_shadow", "Realistic Shadow") }
                            "shape_inner_shadow" -> if (anyImg) addStripAction(R.drawable.ic_inner_shadow, entry.label, toolKey = "shape_inner_shadow") { optionExpandController.openTool("shape_inner_shadow", "Inner Shadow") }
                            "img_emboss" -> if (anyImg) addStripAction(R.drawable.ic_emboss, entry.label, toolKey = "img_emboss") { optionExpandController.openTool("img_emboss", "Emboss") }
                            "img_reflection" -> if (anyImg) addStripAction(R.drawable.ic_reflection, entry.label, toolKey = "img_reflection") { optionExpandController.openTool("img_reflection", "Reflection") }
                            "layer_shining" -> if (anyImg) addStripAction(R.drawable.ic_shining, entry.label, toolKey = "layer_shining") { optionExpandController.openTool("layer_shining", "Shining") }
                            "layer_glow" -> if (anyImg) addStripAction(R.drawable.ic_glow, entry.label, toolKey = "layer_glow") { optionExpandController.openTool("layer_glow", "Glow") }
                            "layer_relight" -> if (anyImg) addStripAction(R.drawable.ic_relight, entry.label, toolKey = "layer_relight") { optionExpandController.openTool("layer_relight", "Relight") }
                            "layer_rim_light" -> if (anyImg) addStripAction(R.drawable.ic_rim_light, entry.label, toolKey = "layer_rim_light") { optionExpandController.openTool("layer_rim_light", "Rim Light") }
                            "layer_color_grading" -> if (anyImg) addStripAction(R.drawable.ic_color_grading, entry.label, toolKey = "layer_color_grading") { optionExpandController.openTool("layer_color_grading", "Color Grading") }
                            "layer_blend" -> addStripAction(R.drawable.ic_blend_mode, entry.label, toolKey = "layer_blend") { optionExpandController.openTool("layer_blend", "Blend Mode") }
                            "shape_color" -> addStripAction(R.drawable.ic_color_fill, entry.label, toolKey = "shape_color") { optionExpandController.openTool("shape_color", "Color") }
                            "img_eyedropper_pos" -> if (anyImg) addStripAction(R.drawable.ic_eyedropper, entry.label, toolKey = "img_eyedropper_pos") { optionExpandController.openTool("img_eyedropper_pos", "Eyedropper") }
                            "color_palette" -> if (anyImgOrDraw) addStripAction(R.drawable.ic_color_palette, entry.label, toolKey = "color_palette") { optionExpandController.openTool("color_palette", "Color Palette") }
                            "grad_crop" -> if (anyImg) addStripAction(R.drawable.ic_grad_crop, entry.label, toolKey = "grad_crop") { optionExpandController.openTool("grad_crop", "Grad Crop") }
                            "img_filters" -> if (anyImg) addStripAction(R.drawable.ic_filters, entry.label, toolKey = "img_filters") { optionExpandController.openTool("img_filters", "Color Filters") }
                            "img_auto_bg" -> if (isSingleImg) addStripAction(R.drawable.ic_auto_select, entry.label, toolKey = "img_auto_bg") { optionExpandController.openTool("img_auto_bg", "Auto BG Remover") }
                            "img_cutout" -> if (isSingleImg) addStripAction(R.drawable.ic_cutout, entry.label, toolKey = "img_cutout") { optionExpandController.openTool("img_cutout", "Cutout") }
                            "img_eraser" -> if (isSingleImg) addStripAction(R.drawable.ic_eraser, entry.label, toolKey = "img_eraser") { optionExpandController.openTool("img_eraser", "Bitmap Eraser") }
                            "img_remove_color" -> if (anyImg) addStripAction(R.drawable.ic_erase_color, entry.label, toolKey = "img_remove_color") { optionExpandController.openTool("img_remove_color", "Erase Color") }
                            "img_retouch" -> if (isSingleImg) addStripAction(R.drawable.ic_retouch, entry.label, toolKey = "img_retouch") { optionExpandController.openTool("img_retouch", "Retouch") }
                            "img_retouch_opacity" -> if (isSingleImg) addStripAction(R.drawable.ic_retouch_opacity, entry.label, toolKey = "img_retouch_opacity") { optionExpandController.openTool("img_retouch_opacity", "Retouch Opacity") }
                            "img_warp" -> if (isSingleImg) addStripAction(R.drawable.ic_warp, entry.label, toolKey = "img_warp") { optionExpandController.openTool("img_warp", "Warp") }
                            "rotate" -> addStripAction(R.drawable.ic_rotate, entry.label, toolKey = "rotate") { optionExpandController.openTool("rotate", "Rotate") }
                            "layer_mask" -> if (isSingleImg) addStripAction(R.drawable.ic_mask, entry.label, toolKey = "layer_mask") { optionExpandController.openTool("layer_mask", "Mask") }
                            "layer_perspective" -> if (isSingleImg) addStripAction(R.drawable.ic_perspective, entry.label, toolKey = "layer_perspective") { optionExpandController.openTool("layer_perspective", "Perspective") }
                            "3d_rotate" -> addStripAction(R.drawable.ic_3d_rotate, entry.label, toolKey = "3d_rotate") { optionExpandController.openTool("3d_rotate", "3D Rotate") }
                            "img_3d" -> if (anyImg) addStripAction(R.drawable.ic_3d, entry.label, toolKey = "img_3d") { optionExpandController.openTool("img_3d", "Image to 3D") }
                            "img_3d_shadow" -> if (anyImg) addStripAction(R.drawable.ic_3d_shadow, entry.label, toolKey = "img_3d_shadow") { optionExpandController.openTool("img_3d_shadow", "3D Shadow") }
                        }
                    }
                    if (!isSingleImg && !isMulti && sel is DrawingLayer) {
                        addStripAction(R.drawable.ic_image, "to image") { callbacks.rasterizeSelectedLayer() }
                    }
                } else {
                    val tools = ToolsModifierStore.getVisibleTools(context, ToolArea.IMAGE_EMPTY)
                    for (entry in tools) {
                        when (entry.id) {
                            "img_import" -> addStripAction(R.drawable.ic_import_image, entry.label) { callbacks.launchPickMultipleImages() }
                            "img_stickers" -> addStripAction(R.drawable.ic_stickers, entry.label) { callbacks.openStickersDialog() }
                            "draw" -> addStripAction(R.drawable.ic_draw, entry.label, toolKey = "draw") { optionExpandController.openTool("draw", "Paint") }
                        }
                    }
                    if (callbacks.hasMultipleTabs()) {
                        addStripAction(R.drawable.ic_paste, "U Paste") { callbacks.universalPasteLayer() }
                    }
                }
            }

            StudioTab.SHAPES -> {
                injectMultiSelectLeftEngineTools()
                val isMulti = selectedIds.size >= 2
                val anyShape = sel is ShapeLayer || (isMulti && selectedLayersForSig.any { it is ShapeLayer })
                val anyImgInSelection = sel is ImageLayer || (isMulti && selectedLayersForSig.any { it is ImageLayer })
                val anyVector = anyShape || sel is BezierLayer || sel is ArrowLayer ||
                    (isMulti && selectedLayersForSig.any { it is BezierLayer || it is ArrowLayer })
                val anyRect = (sel as? ShapeLayer)?.shapeLabel == BoundedShapeLabel.RECT ||
                    (isMulti && selectedLayersForSig.any { (it as? ShapeLayer)?.shapeLabel == BoundedShapeLabel.RECT })
                if (anyVector) {
                    val tools = ToolsModifierStore.getVisibleTools(context, ToolArea.SHAPES_SELECTED)
                    for (entry in tools) {
                        when (entry.id) {
                            "shape_styles" -> addStripAction(R.drawable.ic_styles, entry.label, toolKey = "shape_styles") { callbacks.toggleStylesPopup() }
                            "pick_shape" -> if (!isMulti) when (sel) {
                                is ShapeLayer -> addStripAction(R.drawable.ic_edit, entry.label, toolKey = "pick_shape") { optionExpandController.openTool("pick_shape", "Shapes") }
                                is BezierLayer -> addStripAction(R.drawable.ic_bezier, "edit bezier", toolKey = "bezier_edit") { optionExpandController.openTool("bezier_edit", "Bezier") }
                                is ArrowLayer -> addStripAction(R.drawable.ic_arrow_tool, "edit arrow", toolKey = "arrow_edit") { optionExpandController.openTool("arrow_edit", "Arrow Style") }
                                else -> Unit
                            }
                            "shape_edit_points" -> if (!isMulti && sel is ShapeLayer) {
                                addStripAction(R.drawable.ic_bezier, entry.label, toolKey = "shape_edit_points") {
                                    optionExpandController.openTool("shape_edit_points", "Edit Points")
                                }
                            }
                            "copy" -> {
                                addStripAction(R.drawable.ic_copy, entry.label) { callbacks.duplicateSelectedLayer() }
                                if (callbacks.hasMultipleTabs()) {
                                    addStripAction(R.drawable.ic_copy, "U Copy") { callbacks.universalCopySelectedLayer() }
                                    addStripAction(R.drawable.ic_paste, "U Paste") { callbacks.universalPasteLayer() }
                                }
                            }
                            "delete" -> addStripAction(R.drawable.ic_delete, entry.label) { callbacks.deleteSelectedLayer() }
                            "to_front" -> addStripAction(R.drawable.ic_to_front, entry.label) { callbacks.bringSelectedToFront() }
                            "to_back" -> addStripAction(R.drawable.ic_to_back, entry.label) { callbacks.sendSelectedToBack() }
                            "layer_up" -> addStripAction(R.drawable.ic_chevron_up, entry.label) { callbacks.moveSelectedLayerUp() }
                            "layer_down" -> addStripAction(R.drawable.ic_chevron_down, entry.label) { callbacks.moveSelectedLayerDown() }
                            "position" -> addStripAction(R.drawable.ic_position, entry.label, toolKey = "position") { optionExpandController.openTool("position", "Position") }
                            "rel_position" -> addStripAction(R.drawable.ic_rel_position, entry.label, toolKey = "rel_position") { optionExpandController.openTool("rel_position", "Relative Position") }
                            "rel_size" -> addStripAction(R.drawable.ic_rel_size, entry.label, toolKey = "rel_size") { optionExpandController.openTool("rel_size", "Relative Size") }
                            "fit_size" -> addStripAction(R.drawable.ic_fit_screen, entry.label) { callbacks.fitSelectedLayerToArtboard() }
                            "layer_padding" -> if (anyShape) addStripAction(R.drawable.ic_padding, entry.label, toolKey = "layer_padding") { optionExpandController.openTool("layer_padding", "Padding") }
                            "layer_radius" -> if (anyRect) {
                                addStripAction(R.drawable.ic_radius, entry.label, toolKey = "layer_radius") { optionExpandController.openTool("layer_radius", "Corner Radius") }
                            }
                            "shape_boolean" -> if (!isMulti && sel != null && VectorBooleanEngine.isBooleanSupported(sel)) {
                                addStripAction(R.drawable.ic_boolean_intersect, entry.label, toolKey = "shape_boolean") { optionExpandController.openTool("shape_boolean", "Pathfinder") }
                            }
                            "shape_builder" -> if (!isMulti && sel != null && VectorBooleanEngine.isBooleanSupported(sel)) {
                                addStripAction(R.drawable.ic_shape_builder, entry.label, toolKey = "shape_builder") { optionExpandController.openTool("shape_builder", "Shape Builder") }
                            }
                            "shape_shaper" -> addStripAction(R.drawable.ic_shaper, entry.label, toolKey = "shape_shaper") { optionExpandController.openTool("shape_shaper", "Shaper") }
                            "shape_color" -> addStripAction(R.drawable.ic_color_fill, entry.label, toolKey = "shape_color") { optionExpandController.openTool("shape_color", "Color") }
                            "shape_eyedropper" -> addStripAction(R.drawable.ic_eyedropper, entry.label, toolKey = "shape_eyedropper") { optionExpandController.openTool("shape_eyedropper", "Eyedropper") }
                            "color_palette" -> addStripAction(R.drawable.ic_color_palette, entry.label, toolKey = "color_palette") { optionExpandController.openTool("color_palette", "Color Palette") }
                            "grad_crop" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_grad_crop, entry.label, toolKey = "grad_crop") { optionExpandController.openTool("grad_crop", "Grad Crop") }
                            "shape_texture" -> if (anyShape) addStripAction(R.drawable.ic_texture, entry.label, toolKey = "shape_texture") { optionExpandController.openTool("shape_texture", "Texture") }
                            "opacity" -> addStripAction(R.drawable.ic_opacity, entry.label, toolKey = "opacity") { optionExpandController.openTool("opacity", "Opacity") }
                            "img_blur" -> if (anyImgInSelection) addStripAction(R.drawable.ic_blur, entry.label, toolKey = "img_blur") { optionExpandController.openTool("img_blur", "Blur") }
                            "shape_stroke" -> addStripAction(R.drawable.ic_stroke, entry.label, toolKey = "shape_stroke") { optionExpandController.openTool("shape_stroke", "Stroke") }
                            "shape_shadow" -> addStripAction(R.drawable.ic_shadow, entry.label, toolKey = "shape_shadow") { optionExpandController.openTool("shape_shadow", "Shadow") }
                            "realistic_shadow" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_realistic_shadow, entry.label, toolKey = "realistic_shadow") { optionExpandController.openTool("realistic_shadow", "Realistic Shadow") }
                            "shape_inner_shadow" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_inner_shadow, entry.label, toolKey = "shape_inner_shadow") { optionExpandController.openTool("shape_inner_shadow", "Inner Shadow") }
                            "img_emboss" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_emboss, entry.label, toolKey = "img_emboss") { optionExpandController.openTool("img_emboss", "Emboss") }
                            "img_reflection" -> if (anyImgInSelection) addStripAction(R.drawable.ic_reflection, entry.label, toolKey = "img_reflection") { optionExpandController.openTool("img_reflection", "Reflection") }
                            "layer_shining" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_shining, entry.label, toolKey = "layer_shining") { optionExpandController.openTool("layer_shining", "Shining") }
                            "layer_glow" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_glow, entry.label, toolKey = "layer_glow") { optionExpandController.openTool("layer_glow", "Glow") }
                            "layer_relight" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_relight, entry.label, toolKey = "layer_relight") { optionExpandController.openTool("layer_relight", "Relight") }
                            "layer_rim_light" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_rim_light, entry.label, toolKey = "layer_rim_light") { optionExpandController.openTool("layer_rim_light", "Rim Light") }

                            "layer_blend" -> addStripAction(R.drawable.ic_blend_mode, entry.label, toolKey = "layer_blend") { optionExpandController.openTool("layer_blend", "Blend Mode") }
                            "rotate" -> addStripAction(R.drawable.ic_rotate, entry.label, toolKey = "rotate") { optionExpandController.openTool("rotate", "Rotate") }
                            "layer_mask" -> if (!isMulti && sel is ShapeLayer) addStripAction(R.drawable.ic_mask, entry.label, toolKey = "layer_mask") { optionExpandController.openTool("layer_mask", "Mask") }
                            "layer_perspective" -> if (!isMulti && sel is ShapeLayer) addStripAction(R.drawable.ic_perspective, entry.label, toolKey = "layer_perspective") { optionExpandController.openTool("layer_perspective", "Perspective") }
                            "3d_rotate" -> addStripAction(R.drawable.ic_3d_rotate, entry.label, toolKey = "3d_rotate") { optionExpandController.openTool("3d_rotate", "3D Rotate") }
                            "img_3d" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_3d, entry.label, toolKey = "img_3d") { optionExpandController.openTool("img_3d", "3D Shape") }
                            "img_3d_shadow" -> if (anyShape || anyImgInSelection) addStripAction(R.drawable.ic_3d_shadow, entry.label, toolKey = "img_3d_shadow") { optionExpandController.openTool("img_3d_shadow", "3D Shadow") }
                            "to_image" -> if (!isMulti) addStripAction(R.drawable.ic_image, entry.label) { callbacks.rasterizeSelectedLayer() }
                        }
                    }
                } else {
                    val tools = ToolsModifierStore.getVisibleTools(context, ToolArea.SHAPES_EMPTY)
                    for (entry in tools) {
                        when (entry.id) {
                            "shape_styles" -> addStripAction(R.drawable.ic_styles, entry.label, toolKey = "shape_styles") { callbacks.toggleStylesPopup() }
                            "img_shapes" -> addStripAction(R.drawable.ic_shapes, entry.label) { callbacks.openShapeCreator() }
                            "shape_shaper" -> addStripAction(R.drawable.ic_shaper, entry.label, toolKey = "shape_shaper") { optionExpandController.openTool("shape_shaper", "Shaper") }
                            "shape_input_svg" -> addStripAction(R.drawable.ic_svg, entry.label) { callbacks.launchImportSvgFromGallery() }
                            "shape_import_files" -> addStripAction(R.drawable.ic_import_file, entry.label) { callbacks.launchImportSvgFromFiles() }
                            "shape_paste_svg" -> addStripAction(R.drawable.ic_paste, entry.label) { callbacks.openPasteSvgDialog() }
                            "img_bezier" -> addStripAction(R.drawable.ic_bezier, entry.label) { callbacks.startNewBezier() }
                            "img_arrow" -> addStripAction(R.drawable.ic_arrow_tool, entry.label) {
                                val proj = callbacks.getProject()
                                val ab = proj.activeArtboard()
                                callbacks.addLayer(
                                    ArrowLayer(
                                        id = "arrow_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                                        name = "Arrow",
                                        x = ab.x + ab.width / 2f,
                                        y = ab.y + ab.height / 2f
                                    )
                                )
                            }
                        }
                    }
                    if (callbacks.hasMultipleTabs()) {
                        addStripAction(R.drawable.ic_paste, "U Paste") { callbacks.universalPasteLayer() }
                    }
                }
            }

            StudioTab.BG -> {
                val tools = ToolsModifierStore.getVisibleTools(context, ToolArea.BACKGROUND)
                for (entry in tools) {
                    when (entry.id) {
                        "bg_color" -> addStripAction(R.drawable.ic_color_fill, entry.label, toolKey = "bg_color") { optionExpandController.openTool("bg_color", "Background Color") }
                        "bg_eyedropper" -> addStripAction(R.drawable.ic_eyedropper, entry.label, toolKey = "bg_eyedropper") { optionExpandController.openTool("bg_eyedropper", "Eyedropper") }
                        "bg_transparent" -> addStripAction(R.drawable.ic_transparent, entry.label) {
                            callbacks.mutateProject(true) { p ->
                                p.withActiveArtboardUpdated { ab ->
                                    ab.copy(background = ab.background.copy(type = BackgroundType.TRANSPARENT))
                                }.copy(effects = p.effects.copy(vignetteEnabled = false))
                            }
                        }
                        "bg_gallery" -> addStripAction(R.drawable.ic_image, entry.label) { callbacks.launchPickBgImage() }
                        "bg_image_size" -> addStripAction(R.drawable.ic_image_size, entry.label) {
                            val proj = callbacks.getProject()
                            val ab = proj.activeArtboard()
                            Dialogs.showImageSizeDialog(context, ab.width, ab.height) { nw, nh ->
                                callbacks.mutateProject(true) { p -> p.resizingArtboard(ab.id, nw, nh) }
                            }
                        }
                        "bg_advance_size" -> addStripAction(R.drawable.ic_advance_image_size, entry.label) { callbacks.openAdvanceImageSize() }
                        "bg_crop" -> addStripAction(R.drawable.ic_crop_tool, entry.label, toolKey = "bg_crop") { optionExpandController.openTool("bg_crop", "Background Image") }
                        "bg_presets" -> addStripAction(R.drawable.ic_bg_presets, entry.label, toolKey = "bg_presets") { optionExpandController.openTool("bg_presets", "Background Presets") }
                        "bg_blur" -> addStripAction(R.drawable.ic_blur, entry.label, toolKey = "bg_blur") { optionExpandController.openTool("bg_blur", "BG Blur") }
                        "bg_rotate" -> addStripAction(R.drawable.ic_rotate_bg, entry.label) {
                            callbacks.mutateProject(true) { p ->
                                val ab = p.activeArtboard()
                                p.resizingArtboard(ab.id, ab.height, ab.width)
                            }
                        }
                        "bg_radius" -> addStripAction(R.drawable.ic_radius, entry.label, toolKey = "bg_radius") { optionExpandController.openTool("bg_radius", "Corner Radius") }
                        "bg_add_artboard" -> addStripAction(R.drawable.ic_add_artboard, entry.label) { callbacks.openAddArtboardDialog() }
                        "bg_select_artboard" -> addStripAction(R.drawable.ic_select_artboard, entry.label, toolKey = "bg_select_artboard") {
                            optionExpandController.openTool("bg_select_artboard", "Select Artboard")
                        }
                        "bg_layout" -> addStripAction(R.drawable.ic_layout, entry.label) {
                            callbacks.openLayoutPresetsDialog()
                        }
                        "bg_artboard_crop" -> addStripAction(R.drawable.ic_artboard_crop, entry.label) {
                            callbacks.cropArtboardToBounds()
                        }
                        "bg_delete_artboard" -> addStripAction(R.drawable.ic_delete, entry.label) {
                            callbacks.deleteSelectedArtboard()
                        }
                    }
                }
            }

            StudioTab.EFFECTS -> {
                val tools = ToolsModifierStore.getVisibleTools(context, ToolArea.EFFECTS)
                for (entry in tools) {
                    when (entry.id) {
                        "fx_vignette" -> addStripAction(R.drawable.ic_vignette, entry.label, toolKey = "fx_vignette") { optionExpandController.openTool("fx_vignette", "Vignette") }
                        "fx_noise" -> addStripAction(R.drawable.ic_noise, entry.label, toolKey = "fx_noise") { optionExpandController.openTool("fx_noise", "Noise") }
                        "fx_stripes" -> addStripAction(R.drawable.ic_stripes, entry.label, toolKey = "fx_stripes") { optionExpandController.openTool("fx_stripes", "Stripes") }
                        "fx_brightness" -> addStripAction(R.drawable.ic_brightness, entry.label, toolKey = "fx_brightness") { optionExpandController.openTool("fx_brightness", "Brightness") }
                        "fx_contrast" -> addStripAction(R.drawable.ic_contrast, entry.label, toolKey = "fx_contrast") { optionExpandController.openTool("fx_contrast", "Contrast") }
                        "fx_hue" -> addStripAction(R.drawable.ic_hue, entry.label, toolKey = "fx_hue") { optionExpandController.openTool("fx_hue", "Hue") }
                        "fx_saturation" -> addStripAction(R.drawable.ic_saturation, entry.label, toolKey = "fx_saturation") { optionExpandController.openTool("fx_saturation", "Saturation") }
                        "fx_color_grading" -> addStripAction(R.drawable.ic_color_grading, entry.label, toolKey = "fx_color_grading") { optionExpandController.openTool("fx_color_grading", "Color Grading") }
                    }
                }
            }
        }

        val restoreX = bottomStripScrollMap[stripKey] ?: 0
        binding.optionsStripScroll.post {
            if (!callbacks.isUiAlive() || !binding.optionsStripScroll.isAttachedToWindow) return@post
            val maxScroll = (strip.width - binding.optionsStripScroll.width).coerceAtLeast(0)
            binding.optionsStripScroll.scrollTo(restoreX.coerceIn(0, maxScroll), 0)
        }
    }
}
