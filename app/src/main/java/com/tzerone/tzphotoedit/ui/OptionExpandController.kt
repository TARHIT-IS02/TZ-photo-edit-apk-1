package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.updateLayoutParams
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.BezierSessionGuard
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.GradientCropPreviewSession
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.previewingShapeMaskLayerId
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.applyCanvasCropAsync
import com.tzerone.tzphotoedit.ui.tools.applyImageLayerCropAsync
import com.tzerone.tzphotoedit.ui.tools.buildGradCropToolUi
import com.tzerone.tzphotoedit.ui.tools.buildRealisticShadowToolUi
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.populateColorPaletteTool
import com.tzerone.tzphotoedit.ui.tools.populateImageAndBgTool
import com.tzerone.tzphotoedit.ui.tools.populateInteractiveCanvasTool
import com.tzerone.tzphotoedit.ui.tools.populateShadowLightingBlurTool
import com.tzerone.tzphotoedit.ui.tools.populateTextStyleAndColorTool
import com.tzerone.tzphotoedit.ui.tools.populateTransformAndArrangeTool
import com.tzerone.tzphotoedit.ui.tools.populateVectorBooleanAndArtboardTool
import com.tzerone.tzphotoedit.view.CanvasStageView

class OptionExpandController(
    internal val context: Context,
    internal val binding: ActivityMainBinding,
    internal val canvasStage: CanvasStageView,
    internal val getProject: () -> ProjectState,
    internal val getSelectedLayer: () -> CanvasLayer?,
    internal val pushHistory: (ProjectState) -> Unit,
    internal val updateProjectLive: (ProjectState) -> Unit,
    internal val updateSelectedLayerLive: (CanvasLayer) -> Unit,
    internal val addLayer: (CanvasLayer) -> Unit,
    internal val onPickBgImage: () -> Unit,
    internal val onPickBgPresetImage: () -> Unit,
    internal val onPickTextureImage: () -> Unit,
    @Suppress("UNUSED_PARAMETER") private val onRequestImportJson: ((String) -> Unit) -> Unit,
    @Suppress("UNUSED_PARAMETER") private val onRequestExportJson: (String, String) -> Unit,
    internal val onToolClosed: () -> Unit,
    internal val onRestoreSelection: (String?) -> Unit,
    internal val addLayerKeepSelection: ((CanvasLayer) -> Unit)? = null,
    internal val getSelectedLayerIds: () -> Set<String> = { emptySet() },
    internal val onSelectLayerIds: (Set<String>) -> Unit = {},
    internal val onOpenAddArtboardDialog: () -> Unit = {},
    internal val onPickPaletteAnalyzeImage: ((String) -> Unit) -> Unit = {}
) {

    var activeToolId: String? = null
        private set

    var isCommittingTool: Boolean = false
        internal set

    internal var isDestroyedFlag: Boolean = false

    var onFloatingToolVisibilityChanged: ((Boolean) -> Unit)? = null
    var onCutoutHistoryChanged: (() -> Unit)? = null
    var onToolOpened: (() -> Unit)? = null

    internal var snapshotBeforeEdit: ProjectState? = null
    internal var snapshotSelectedId: String? = null
    internal var snapshotSelectedIds: Set<String> = emptySet()
    internal var lastEyedropperColor: Int = Color.WHITE
    internal var animGen: Int = 0
    internal var toolSessionGen: Int = 0
    internal var cropFeatureEnabled: Boolean = true
    internal var cropStraightenBarOpen: Boolean = false
    internal var warpControlMode: String = "size"
    internal var cutoutSubPanel: String = "op"
    internal var cutoutModifyTab: String = "feather"
    internal var retouchControlMode: String = "size"
    internal var drawEraserMode: Boolean = false
    internal var cutoutOpSyncHook: (() -> Unit)? = null
    internal var hidePreviewToken: Runnable? = null
    internal val stripScrollPositions = mutableMapOf<String, Int>()

    internal val toolHost: ToolPanelHost = object : ToolPanelHost {
        override val context: Context get() = this@OptionExpandController.context
        override val canvasStage: CanvasStageView get() = this@OptionExpandController.canvasStage
        override val activeToolId: String? get() = this@OptionExpandController.activeToolId
        override val snapshotBeforeEdit: ProjectState? get() = this@OptionExpandController.snapshotBeforeEdit
        override var lastEyedropperColor: Int
            get() = this@OptionExpandController.lastEyedropperColor
            set(value) { this@OptionExpandController.lastEyedropperColor = value }
        override var cropFeatureEnabled: Boolean
            get() = this@OptionExpandController.cropFeatureEnabled
            set(value) { this@OptionExpandController.cropFeatureEnabled = value }
        override var cropStraightenBarOpen: Boolean
            get() = this@OptionExpandController.cropStraightenBarOpen
            set(value) { this@OptionExpandController.cropStraightenBarOpen = value }
        override var warpControlMode: String
            get() = this@OptionExpandController.warpControlMode
            set(value) { this@OptionExpandController.warpControlMode = value }
        override var cutoutSubPanel: String
            get() = this@OptionExpandController.cutoutSubPanel
            set(value) { this@OptionExpandController.cutoutSubPanel = value }
        override var cutoutModifyTab: String
            get() = this@OptionExpandController.cutoutModifyTab
            set(value) { this@OptionExpandController.cutoutModifyTab = value }
        override var retouchControlMode: String
            get() = this@OptionExpandController.retouchControlMode
            set(value) { this@OptionExpandController.retouchControlMode = value }
        override var drawEraserMode: Boolean
            get() = this@OptionExpandController.drawEraserMode
            set(value) { this@OptionExpandController.drawEraserMode = value }
        override var cutoutOpSyncHook: (() -> Unit)?
            get() = this@OptionExpandController.cutoutOpSyncHook
            set(value) { this@OptionExpandController.cutoutOpSyncHook = value }

        override fun getProject(): ProjectState = this@OptionExpandController.getProject()
        override fun getSelectedLayer(): CanvasLayer? = this@OptionExpandController.getSelectedLayer()
        override fun getSelectedLayerIds(): Set<String> = this@OptionExpandController.getSelectedLayerIds()
        override fun getTargetLayers(): List<CanvasLayer> {
            val ids = this@OptionExpandController.getSelectedLayerIds()
            val proj = this@OptionExpandController.getProject()
            if (ids.size >= 2) {
                val gMap = proj.groupMap()
                val multi = proj.layers.filter { it.id in ids && !proj.isLayerEffectivelyLocked(it, gMap) }
                if (multi.isNotEmpty()) return multi
            }
            return listOfNotNull(this@OptionExpandController.getSelectedLayer())
        }
        override fun onSelectLayerIds(ids: Set<String>) = this@OptionExpandController.onSelectLayerIds(ids)
        override fun onOpenAddArtboardDialog() = this@OptionExpandController.onOpenAddArtboardDialog()
        override fun pushHistory(state: ProjectState) = this@OptionExpandController.pushHistory(state)
        override fun updateProjectLive(state: ProjectState) = this@OptionExpandController.updateProjectLive(state)
        override fun updateSelectedLayerLive(layer: CanvasLayer) = this@OptionExpandController.updateSelectedLayerLive(layer)
        override fun updateTargetLayersLive(transform: (CanvasLayer) -> CanvasLayer) {
            val ids = this@OptionExpandController.getSelectedLayerIds()
            val proj = this@OptionExpandController.getProject()
            if (ids.size >= 2) {
                val gMap = proj.groupMap()
                updateProjectLive(
                    proj.copy(
                        layers = proj.layers.map { l ->
                            if (l.id in ids && !proj.isLayerEffectivelyLocked(l, gMap)) transform(l) else l
                        }
                    )
                )
            } else {
                val cur = this@OptionExpandController.getSelectedLayer() ?: return
                this@OptionExpandController.updateSelectedLayerLive(transform(cur))
            }
        }
        override fun addLayer(layer: CanvasLayer) = this@OptionExpandController.addLayer(layer)
        override fun addLayerKeepSelection(layer: CanvasLayer) {
            val cb = this@OptionExpandController.addLayerKeepSelection
            if (cb != null) {
                cb.invoke(layer)
            } else {
                val cur = getProject()
                pushHistory(cur)
                updateProjectLive(cur.copy(layers = cur.layers + layer))
            }
        }
        override fun onPickBgImage() = this@OptionExpandController.onPickBgImage()
        override fun onPickBgPresetImage() = this@OptionExpandController.onPickBgPresetImage()
        override fun onPickTextureImage() = this@OptionExpandController.onPickTextureImage()
        override fun onPickPaletteAnalyzeImage(onPicked: (String) -> Unit) =
            this@OptionExpandController.onPickPaletteAnalyzeImage(onPicked)
        override fun onRestoreSelection(id: String?) = this@OptionExpandController.onRestoreSelection(id)
        override fun openTool(
            toolId: String,
            title: String,
            snapshotOverride: ProjectState?,
            selectedIdOverride: String?
        ) = this@OptionExpandController.openTool(toolId, title, snapshotOverride, selectedIdOverride)
        override fun refreshActiveTool() = this@OptionExpandController.refreshActiveTool()
        override fun commitCurrentTool() = this@OptionExpandController.commitCurrentTool()
        override fun cancelCurrentTool() = this@OptionExpandController.cancelCurrentTool()
        override fun syncCutoutHudVisuals() = this@OptionExpandController.syncCutoutHudVisuals()
        override fun cancelHideBrushPreview() = this@OptionExpandController.cancelHideBrushPreview()
        override fun scheduleHideBrushPreview() = this@OptionExpandController.scheduleHideBrushPreview()
        override fun bindScrollMemory(key: String, hs: HorizontalScrollView) =
            this@OptionExpandController.bindScrollMemory(key, hs)
        override fun getPanelView(): View = binding.optionExpandPanel
        override fun getCutoutMenuScroll() = binding.floatingCutoutMenu
        override fun getCutoutMenuCard() = binding.floatingCutoutMenuCard
        override fun animateBodyFade() {
            binding.optionExpandBody.animate().cancel()
            binding.optionExpandBody.visibility = View.VISIBLE
            binding.optionExpandBody.alpha = 1f
            binding.optionExpandBody.translationX = 0f
            binding.optionExpandBody.translationY = 0f
            binding.optionExpandBody.scaleX = 1f
            binding.optionExpandBody.scaleY = 1f
        }
    }

    internal fun bindScrollMemory(key: String, hs: HorizontalScrollView) {
        hs.post { hs.scrollTo(stripScrollPositions[key] ?: 0, 0) }
        hs.setOnScrollChangeListener { _, scrollX, _, _, _ ->
            stripScrollPositions[key] = scrollX
        }
    }

    internal fun isDark(): Boolean = ThemeManager.isDark(context)
    internal fun dp(v: Int): Int = toolHost.dp(v)
    internal fun isDrawTool(id: String?): Boolean = id == "draw" || id == "draw_eraser"
    internal fun isCutoutFamilyTool(id: String?): Boolean = id == "img_cutout" || id == "img_auto_bg"

    internal fun cancelHideBrushPreview() {
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        hidePreviewToken = null
    }

    internal fun scheduleHideBrushPreview() {
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        val r = Runnable {
            canvasStage.hideBrushCenterPreview()
        }
        hidePreviewToken = r
        binding.optionExpandPanel.postDelayed(r, 650L)
    }

    fun isLayerBoundNormalToolOpen(): Boolean {
        val id = activeToolId ?: return false
        if (!isOpen()) return false
        if (canvasStage.toolMode != CanvasStageView.StageToolMode.NORMAL) return false
        return !id.startsWith("bg_") && !id.startsWith("fx_") && !isDrawTool(id)
    }

    fun flushPendingSnapshotBeforeExternalTransform() {
        val prev = snapshotBeforeEdit ?: return
        if (prev != getProject()) {
            pushHistory(prev)
        }
        snapshotBeforeEdit = null
        snapshotSelectedId = null
        snapshotSelectedIds = emptySet()
    }

    fun discardOrFinishForExternalAction(commitLiveEdits: Boolean) = discardOrFinishForExternalActionImpl(commitLiveEdits)
    internal fun cancelCurrentTool() = cancelCurrentToolImpl()
    internal fun performCancelCurrentTool() = performCancelCurrentToolImpl()
    internal fun commitCurrentTool() = commitCurrentToolImpl()
    fun isOpen(): Boolean = binding.optionExpandPanel.visibility == View.VISIBLE

    internal fun syncCanvasSelectionLock() {
        canvasStage.lockLayerSelectionOnCanvas =
            activeToolId != null && binding.optionExpandPanel.visibility == View.VISIBLE
    }

    fun refreshActiveTool() {
        val id = activeToolId ?: return
        if (!isOpen()) return
        binding.optionExpandBody.animate().cancel()
        binding.optionExpandBody.visibility = View.VISIBLE
        binding.optionExpandBody.alpha = 1f
        binding.optionExpandBody.translationX = 0f
        binding.optionExpandBody.translationY = 0f
        binding.optionExpandBody.scaleX = 1f
        binding.optionExpandBody.scaleY = 1f
        binding.optionExpandBody.removeAllViews()
        syncFloatingBars(id)
        populateTool(id)
        binding.optionExpandBody.requestLayout()
        binding.optionExpandPanel.requestLayout()
    }

    fun applyTheme() {
        if (isOpen()) {
            refreshActiveTool()
        } else {
            syncFloatingBars(null)
        }
    }

    internal fun syncFloatingBars(toolId: String?) {
        val dark = isDark()

        if (toolId == "img_cutout") {
            binding.floatingCutoutMenuCard.background = ThemeManager.floatingBarDrawable(context, dark, radiusDp = 12)
            binding.floatingCutoutMenu.visibility = View.GONE
            binding.floatingCutoutHudCard.background = ThemeManager.floatingBarDrawable(context, dark, radiusDp = 14)
            binding.hudClearDivider.setBackgroundColor(ThemeManager.dividerColor(dark))
            syncCutoutHudVisuals()

            binding.btnHudClosePoly.setOnClickListener {
                if (canvasStage.closePolygonCutoutSelection()) {
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                }
            }
            binding.btnHudKeepIn.setOnClickListener {
                if (canvasStage.keepInsideCutout()) {
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                }
            }
            binding.btnHudEraseIn.setOnClickListener {
                if (canvasStage.eraseInsideCutout()) {
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                }
            }
            binding.btnHudCopyLayer.setOnClickListener {
                val extracted = canvasStage.extractCutoutAsNewImageLayer()
                if (extracted != null) {
                    toolHost.addLayerKeepSelection(extracted)
                    Toast.makeText(context, "Copied selection to new layer", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Make a selection first", Toast.LENGTH_SHORT).show()
                }
            }
            binding.btnHudCutLayer.setOnClickListener {
                val extracted = canvasStage.cutToNewImageLayer()
                if (extracted != null) {
                    toolHost.addLayerKeepSelection(extracted)
                    syncCutoutHudVisuals()
                    onCutoutHistoryChanged?.invoke()
                    Toast.makeText(context, "Cut selection to new layer", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, "Make a selection first", Toast.LENGTH_SHORT).show()
                }
            }
            binding.btnHudInvert.setOnClickListener {
                canvasStage.invertCutoutSelection()
                syncCutoutHudVisuals()
                onCutoutHistoryChanged?.invoke()
            }
            binding.btnHudClear.setOnClickListener {
                canvasStage.clearCutoutSelection()
                syncCutoutHudVisuals()
                onCutoutHistoryChanged?.invoke()
            }
        } else {
            binding.floatingCutoutMenu.visibility = View.GONE
            binding.floatingCutoutMenuCard.removeAllViews()
            binding.floatingCutoutHud.visibility = View.GONE
            binding.btnHudClosePoly.visibility = View.GONE
        }
    }

    internal fun syncCutoutHudVisuals() {
        val dark = isDark()
        val isCutoutActive = activeToolId == "img_cutout"
        val hasMask = canvasStage.hasCutoutSelection()
        val polyCount = canvasStage.cutoutPolyPointCount()
        val accent = ThemeManager.accentPrimary(dark)
        val danger = ThemeManager.dangerColor(dark)
        val textPri = ThemeManager.textPrimary(dark)
        val textMuted = ThemeManager.textSecondary(dark)

        // Visibility rule: #selHud only shows during cutout when mask exists OR polygon points exist
        val showHud = isCutoutActive && (hasMask || polyCount > 0)
        if (showHud) {
            if (binding.floatingCutoutHud.visibility != View.VISIBLE) {
                binding.floatingCutoutHud.animate().cancel()
                binding.floatingCutoutHud.alpha = 0f
                binding.floatingCutoutHud.translationX = -dp(10).toFloat()
                binding.floatingCutoutHud.translationY = 0f
                binding.floatingCutoutHud.visibility = View.VISIBLE
                binding.floatingCutoutHud.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(90L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        } else {
            binding.floatingCutoutHud.animate().cancel()
            binding.floatingCutoutHud.visibility = View.GONE
        }

        fun styleHudIcon(
            btn: ImageButton,
            enabled: Boolean,
            primaryAccent: Boolean = false,
            dangerTint: Boolean = false
        ) {
            btn.isEnabled = enabled
            btn.alpha = if (enabled) 1f else 0.35f
            if (primaryAccent && enabled) {
                btn.background = GradientDrawable().apply {
                    setColor(accent)
                    cornerRadius = dp(10).toFloat()
                }
                btn.setColorFilter(Color.WHITE)
            } else {
                btn.background = null
                btn.setColorFilter(
                    when {
                        !enabled -> textMuted
                        dangerTint -> danger
                        else -> textPri
                    }
                )
            }
        }

        val showClosePoly = isCutoutActive &&
            canvasStage.cutoutMode == CutoutEngine.CutoutMode.POLYGON &&
            polyCount >= 3
        binding.btnHudClosePoly.visibility = if (showClosePoly) View.VISIBLE else View.GONE
        if (showClosePoly) {
            binding.btnHudClosePoly.isEnabled = true
            binding.btnHudClosePoly.setTextColor(Color.WHITE)
            binding.btnHudClosePoly.background = GradientDrawable().apply {
                setColor(accent)
                cornerRadius = dp(999).toFloat()
            }
        }

        val canOperateOnShape = hasMask ||
            (canvasStage.cutoutMode == CutoutEngine.CutoutMode.POLYGON && polyCount >= 3)
        styleHudIcon(binding.btnHudInvert, enabled = canOperateOnShape)
        styleHudIcon(binding.btnHudEraseIn, enabled = canOperateOnShape, dangerTint = true)
        styleHudIcon(binding.btnHudKeepIn, enabled = canOperateOnShape, primaryAccent = true)
        styleHudIcon(binding.btnHudCopyLayer, enabled = canOperateOnShape)
        styleHudIcon(binding.btnHudCutLayer, enabled = canOperateOnShape)
        styleHudIcon(binding.btnHudClear, enabled = hasMask || polyCount > 0, dangerTint = true)
    }

    fun destroy() {
        isDestroyedFlag = true
        animGen++
        toolSessionGen++
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        hidePreviewToken = null
        binding.optionExpandPanel.animate().cancel()
        binding.optionExpandBody.animate().cancel()
        binding.bottomControls.animate().cancel()
        binding.floatingCutoutMenu.animate().cancel()
        binding.floatingCutoutMenu.visibility = View.GONE
        binding.floatingCutoutMenuCard.removeAllViews()
        binding.floatingCutoutHud.animate().cancel()
        canvasStage.onCutoutSessionReady = null
        canvasStage.clearPendingDrawing()
        RenderCacheManager.endInteractiveDragImmediate()
    }

    fun closePanel(immediate: Boolean = false) {
        RenderCacheManager.endInteractiveDragImmediate()
        ++toolSessionGen
        hidePreviewToken?.let { binding.optionExpandPanel.removeCallbacks(it) }
        hidePreviewToken = null
        cutoutOpSyncHook = null
        canvasStage.hideBrushCenterPreview()
        canvasStage.clearCropState()
        canvasStage.clearWarpState()
        canvasStage.clearCutoutState()
        canvasStage.clearRetouchState()
        canvasStage.clearShapeBuilderState()
        canvasStage.onCutoutStateChanged = null
        canvasStage.onCutoutSessionReady = null
        canvasStage.onPolygonPointsChanged = null
        canvasStage.onShapeBuilderStateChanged = null
        previewingShapeMaskLayerId = null
        GradientCropPreviewSession.maskPreviewLayerId = null
        canvasStage.onShapeMaskChanged = null
        canvasStage.onGradCropChanged = null
        canvasStage.onRealisticShadowLightChanged = null
        canvasStage.shadowDragTarget = CanvasStageView.ShadowDragTarget.NONE
        canvasStage.onShadowOffsetChanged = null
        canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
        canvasStage.activeTextToolEditing = false
        canvasStage.onEyedropperColor = null
        canvasStage.onEyedropperCommit = null
        canvasStage.onEyedropperSampled = null
        canvasStage.onEyedropperStyleSampled = null
        canvasStage.onEyedropperStyleCommit = null
        activeToolId = null
        syncCanvasSelectionLock()
        snapshotBeforeEdit = null
        cropFeatureEnabled = true
        cropStraightenBarOpen = false
        drawEraserMode = false
        syncFloatingBars(null)
        onCutoutHistoryChanged?.invoke()
        onFloatingToolVisibilityChanged?.invoke(false)
        ++animGen
        binding.optionExpandPanel.animate().cancel()
        binding.optionExpandBody.animate().cancel()
        binding.bottomControls.animate().cancel()
        binding.bottomControls.setLayerType(View.LAYER_TYPE_NONE, null)

        binding.optionExpandBody.removeAllViews()
        binding.optionExpandPanel.visibility = View.GONE
        binding.optionExpandPanel.translationY = 0f
        binding.optionExpandPanel.alpha = 1f
        binding.bottomControls.visibility = View.VISIBLE
        binding.bottomControls.translationY = 0f
        binding.bottomControls.alpha = 1f
        onToolClosed()
    }

    fun openTool(
        toolId: String,
        @Suppress("UNUSED_PARAMETER") title: String,
        snapshotOverride: ProjectState? = null,
        selectedIdOverride: String? = null
    ) {
        if (isDestroyedFlag) return
        onToolOpened?.invoke()
        if (toolId == "img_crop" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_warp" && getSelectedLayer() !is ImageLayer) return
        if (isCutoutFamilyTool(toolId) && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_retouch" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_retouch_opacity" && getSelectedLayer() !is ImageLayer) return
        if (toolId == "img_eyedropper_pos" &&
            toolHost.getTargetLayers().none { it is ImageLayer } &&
            getSelectedLayer() !is ImageLayer
        ) return

        val wasOpen = isOpen() && activeToolId != null
        val normalizedToolId = if (isDrawTool(toolId)) "draw" else toolId
        val sameCropTool = wasOpen && activeToolId == normalizedToolId && (normalizedToolId == "img_crop" || normalizedToolId == "bg_crop")
        val sameWarpTool = wasOpen && activeToolId == "img_warp" && normalizedToolId == "img_warp"
        val sameCutoutTool = wasOpen && isCutoutFamilyTool(activeToolId) && isCutoutFamilyTool(normalizedToolId)
        val sameRetouchTool = wasOpen && activeToolId == "img_retouch" && normalizedToolId == "img_retouch"
        val sameDrawTool = wasOpen && activeToolId == "draw" && normalizedToolId == "draw"
        if (!sameDrawTool) {
            drawEraserMode = (toolId == "draw_eraser")
        }
        if (!wasOpen) {
            snapshotBeforeEdit = snapshotOverride ?: getProject()
            snapshotSelectedId = selectedIdOverride ?: getSelectedLayer()?.id
            snapshotSelectedIds = LinkedHashSet(getSelectedLayerIds())
        }

        binding.optionExpandPanel.animate().cancel()
        binding.optionExpandBody.animate().cancel()
        binding.bottomControls.animate().cancel()

        val baseHeight = binding.bottomControls.height.takeIf { it >= dp(140) } ?: dp(146)
        binding.optionExpandPanel.updateLayoutParams { height = baseHeight }

        val openGen = ++toolSessionGen
        if (toolId == "img_crop" || toolId == "bg_crop") {
            canvasStage.clearWarpState()
            canvasStage.clearCutoutState()
            canvasStage.clearRetouchState()
            if (!sameCropTool) {
                cropFeatureEnabled = true
                cropStraightenBarOpen = false
                canvasStage.initCrop(
                    if (toolId == "img_crop") CanvasStageView.CropTarget.IMAGE_LAYER
                    else CanvasStageView.CropTarget.CANVAS
                )
            }
        } else if (toolId == "img_warp") {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearCutoutState()
            canvasStage.clearRetouchState()
            if (!sameWarpTool) {
                val img = getSelectedLayer() as? ImageLayer ?: return
                warpControlMode = "size"
                canvasStage.initWarpAsync(img) { ok ->
                    if (isDestroyedFlag || toolSessionGen != openGen || activeToolId != "img_warp") return@initWarpAsync
                    if (!ok) {
                        Toast.makeText(context, "Unable to decode image for Warp", Toast.LENGTH_SHORT).show()
                        performCancelCurrentTool()
                    }
                }
            }
        } else if (isCutoutFamilyTool(toolId)) {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearWarpState()
            canvasStage.clearRetouchState()
            if (!sameCutoutTool) {
                val img = getSelectedLayer() as? ImageLayer ?: return
                canvasStage.initCutoutAsync(img) { ok ->
                    if (isDestroyedFlag || toolSessionGen != openGen || !isCutoutFamilyTool(activeToolId)) {
                        return@initCutoutAsync
                    }
                    if (!ok) {
                        Toast.makeText(context, "Unable to decode image for Cutout", Toast.LENGTH_SHORT).show()
                        performCancelCurrentTool()
                        return@initCutoutAsync
                    }
                    if (activeToolId == "img_auto_bg") {
                        canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_ERASE
                        canvasStage.cutoutLiveBgRemoval = true
                        canvasStage.setCutoutRubylithOverlay(true)
                    } else {
                        canvasStage.setCutoutRubylithOverlay(false)
                    }
                }
            }
            if (toolId == "img_auto_bg") {
                canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_ERASE
                canvasStage.cutoutLiveBgRemoval = true
                canvasStage.setCutoutRubylithOverlay(true)
                cutoutSubPanel = "op"
            } else {
                canvasStage.setCutoutRubylithOverlay(false)
                cutoutSubPanel = when (canvasStage.cutoutMode) {
                    CutoutEngine.CutoutMode.QUICK_SELECT,
                    CutoutEngine.CutoutMode.BRUSH_ERASE,
                    CutoutEngine.CutoutMode.BRUSH_RESTORE,
                    CutoutEngine.CutoutMode.COLOR_RANGE,
                    CutoutEngine.CutoutMode.AUTO_SELECT -> "param"
                    else -> "op"
                }
            }
        } else if (toolId == "img_retouch") {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearWarpState()
            canvasStage.clearCutoutState()
            if (!sameRetouchTool) {
                val img = getSelectedLayer() as? ImageLayer ?: return
                retouchControlMode = "size"
                canvasStage.initRetouchAsync(img) { ok ->
                    if (isDestroyedFlag || toolSessionGen != openGen || activeToolId != "img_retouch") return@initRetouchAsync
                    if (!ok) {
                        Toast.makeText(context, "Unable to decode image for Retouch", Toast.LENGTH_SHORT).show()
                        performCancelCurrentTool()
                    }
                }
            }
        } else {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.clearCropState()
            canvasStage.clearWarpState()
            canvasStage.clearCutoutState()
            canvasStage.clearRetouchState()
        }

        if (toolId == "bezier_edit") {
            val bl = getSelectedLayer() as? BezierLayer
            canvasStage.bezierActionMode = if (bl == null || bl.anchors.isEmpty()) 0 else 1
        } else if (toolId == "shape_edit_points") {
            canvasStage.bezierActionMode = 1
            canvasStage.activeShapeSubpathIdx = 0
            canvasStage.activeVertexIndex = -1
        }

        activeToolId = normalizedToolId
        cancelHideBrushPreview()
        canvasStage.hideBrushCenterPreview()
        canvasStage.onCutoutStateChanged = null
        canvasStage.onCutoutSessionReady = null
        canvasStage.onPolygonPointsChanged = null
        canvasStage.onShapeBuilderStateChanged = null
        canvasStage.clearShapeBuilderState()
        canvasStage.activeTextToolEditing = normalizedToolId.startsWith("text_")
        binding.optionExpandBody.visibility = View.VISIBLE
        binding.optionExpandBody.alpha = 1f
        binding.optionExpandBody.translationX = 0f
        binding.optionExpandBody.translationY = 0f
        binding.optionExpandBody.scaleX = 1f
        binding.optionExpandBody.scaleY = 1f
        binding.optionExpandBody.setPadding(0, 0, 0, 0)
        binding.optionExpandBody.removeAllViews()

        ++animGen
        binding.bottomControls.setLayerType(View.LAYER_TYPE_NONE, null)
        binding.optionExpandPanel.visibility = View.VISIBLE
        binding.optionExpandPanel.translationY = 0f
        binding.optionExpandPanel.alpha = 1f
        binding.bottomControls.visibility = View.INVISIBLE
        binding.bottomControls.translationY = 0f
        binding.bottomControls.alpha = 1f

        if (normalizedToolId == "draw") {
            canvasStage.brushConfig.eraser = drawEraserMode
        }
        GradientCropPreviewSession.maskPreviewLayerId = null
        canvasStage.onGradCropChanged = null
        canvasStage.onRealisticShadowLightChanged = null
        canvasStage.onShadowOffsetChanged = null
        canvasStage.onEyedropperColor = null
        canvasStage.onEyedropperCommit = null
        canvasStage.onEyedropperSampled = null
        canvasStage.onEyedropperStyleSampled = null
        canvasStage.onEyedropperStyleCommit = null
        canvasStage.shadowDragTarget = when (toolId) {
            "text_shadow", "shape_shadow" -> CanvasStageView.ShadowDragTarget.DROP_SHADOW
            "text_inner_shadow", "shape_inner_shadow" -> CanvasStageView.ShadowDragTarget.INNER_SHADOW
            else -> CanvasStageView.ShadowDragTarget.NONE
        }

        val initShadowEnabled = when (toolId) {
            "text_shadow", "shape_shadow" -> toolHost.getTargetLayers().any {
                when (it) {
                    is TextLayer -> it.shadow.enabled
                    is ShapeLayer -> it.shadow.enabled
                    is BezierLayer -> it.shadow.enabled
                    is ArrowLayer -> it.shadow.enabled
                    is ImageLayer -> it.shadow.enabled
                    else -> false
                }
            }
            "text_inner_shadow", "shape_inner_shadow" -> toolHost.getTargetLayers().any {
                when (it) {
                    is TextLayer -> it.innerShadow.enabled
                    is ShapeLayer -> it.innerShadow.enabled
                    is ImageLayer -> it.innerShadow.enabled
                    else -> false
                }
            }
            else -> false
        }

        val initRealisticShadowEnabled = if (toolId == "realistic_shadow") {
            toolHost.getTargetLayers().any {
                when (it) {
                    is TextLayer -> it.realisticShadow.enabled
                    is ShapeLayer -> it.realisticShadow.enabled
                    is ImageLayer -> it.realisticShadow.enabled
                    else -> false
                }
            }
        } else false

        canvasStage.toolMode = when (toolId) {
            "draw", "draw_eraser" -> CanvasStageView.StageToolMode.DRAW
            "layer_perspective" -> CanvasStageView.StageToolMode.PERSPECTIVE
            "layer_mask", "layer_masking" -> {
                val curSel = getSelectedLayer()
                val hasPathOnly = when (curSel) {
                    is TextLayer -> curSel.maskEnabled && !curSel.shapeMask.enabled
                    is ShapeLayer -> curSel.maskEnabled && !curSel.shapeMask.enabled
                    is ImageLayer -> curSel.maskEnabled && !curSel.shapeMask.enabled
                    else -> false
                }
                if (toolId == "layer_mask" && hasPathOnly) {
                    CanvasStageView.StageToolMode.MASK
                } else {
                    CanvasStageView.StageToolMode.SHAPE_MASK
                }
            }
            "grad_crop" -> CanvasStageView.StageToolMode.GRAD_CROP
            "realistic_shadow" ->
                if (initRealisticShadowEnabled) CanvasStageView.StageToolMode.REALISTIC_SHADOW
                else CanvasStageView.StageToolMode.NORMAL
            "bezier_edit", "shape_edit_points" -> CanvasStageView.StageToolMode.BEZIER
            "img_eraser" -> CanvasStageView.StageToolMode.BITMAP_ERASER
            "img_warp" -> CanvasStageView.StageToolMode.WARP
            "img_cutout", "img_auto_bg" -> CanvasStageView.StageToolMode.CUTOUT
            "img_retouch" -> CanvasStageView.StageToolMode.RETOUCH
            "img_eyedropper_pos", "shape_eyedropper", "eyedropper", "bg_eyedropper" -> CanvasStageView.StageToolMode.NORMAL
            "text_shadow", "shape_shadow", "text_inner_shadow", "shape_inner_shadow" ->
                if (initShadowEnabled) CanvasStageView.StageToolMode.SHADOW_OFFSET else CanvasStageView.StageToolMode.NORMAL
            "img_crop", "bg_crop" -> if (cropFeatureEnabled) CanvasStageView.StageToolMode.CROP else CanvasStageView.StageToolMode.NORMAL
            "shape_builder" -> CanvasStageView.StageToolMode.SHAPE_BUILDER
            "shape_shaper" -> CanvasStageView.StageToolMode.SHAPER
            "bg_select_artboard" -> CanvasStageView.StageToolMode.SELECT_ARTBOARD
            else -> CanvasStageView.StageToolMode.NORMAL
        }
        syncCanvasSelectionLock()

        if (isCutoutFamilyTool(toolId)) {
            canvasStage.onCutoutStateChanged = { _, _ ->
                syncCutoutHudVisuals()
                onCutoutHistoryChanged?.invoke()
            }
            canvasStage.onPolygonPointsChanged = { _ -> syncCutoutHudVisuals() }
        } else {
            canvasStage.onCutoutStateChanged = null
            canvasStage.onPolygonPointsChanged = null
        }

        syncFloatingBars(toolId)
        onCutoutHistoryChanged?.invoke()
        onFloatingToolVisibilityChanged?.invoke(true)
        populateTool(toolId)
        binding.optionExpandBody.requestLayout()
        binding.optionExpandPanel.requestLayout()
    }

    internal fun populateTool(toolId: String) {
        val body = binding.optionExpandBody
        val sel = toolHost.getTargetLayers().firstOrNull() ?: getSelectedLayer()
        val proj = getProject()

        try {
            if (toolId == "grad_crop") {
                toolHost.buildGradCropToolUi(body, sel)
                return
            }
            if (toolId == "realistic_shadow") {
                toolHost.buildRealisticShadowToolUi(body, sel)
                return
            }
            if (toolHost.populateColorPaletteTool(toolId, body, sel, proj)) return
            if (toolHost.populateVectorBooleanAndArtboardTool(toolId, body, sel, proj)) return
            if (toolHost.populateTextStyleAndColorTool(toolId, body, sel)) return
            if (toolHost.populateTransformAndArrangeTool(toolId, body, sel, proj)) return
            if (toolHost.populateShadowLightingBlurTool(toolId, body, sel)) return
            if (toolHost.populateImageAndBgTool(toolId, body, sel, proj)) return
            toolHost.populateInteractiveCanvasTool(toolId, body, sel)
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            }
            body.removeAllViews()
            runCatching { performCancelCurrentTool() }
            if (!isDestroyedFlag) {
                Toast.makeText(context, "Unable to open this tool right now", Toast.LENGTH_SHORT).show()
            }
        }
    }
}
