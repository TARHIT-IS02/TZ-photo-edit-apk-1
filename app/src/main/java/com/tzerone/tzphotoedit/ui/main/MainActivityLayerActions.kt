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

internal fun MainActivity.duplicateSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    val ab = project.activeArtboard()
    val z = binding.canvasStage.zoom.coerceAtLeast(0.25f)
    val step = (24f / z).coerceIn(8f, 40f)
    val targetX = (sel.x + step).coerceIn(ab.x, ab.x + ab.width)
    val targetY = (sel.y + step).coerceIn(ab.y, ab.y + ab.height)
    val clone = LayerCopyHelper.duplicateAsUnlocked(
        source = sel,
        newId = "copy_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        offsetX = targetX - sel.x,
        offsetY = targetY - sel.y
    )
    addLayer(clone)
}

internal fun MainActivity.universalCopySelectedLayerImpl() {
    val sources = if (selectedLayerIds.size >= 2) {
        project.layers.filter { it.id in selectedLayerIds }
    } else {
        listOfNotNull(getSelectedLayer())
    }
    val supported = sources.filter {
        it is TextLayer || it is ImageLayer || it is ShapeLayer || it is BezierLayer || it is ArrowLayer
    }
    if (supported.isEmpty()) {
        Toast.makeText(this, "Select a Text, Image, or Shape layer to U Copy", Toast.LENGTH_SHORT).show()
        return
    }
    universalClipboardLayers.clear()
    for (layer in supported) {
        universalClipboardLayers.add(
            layer.copyBase(
                locked = false,
                linkGroupId = null
            )
        )
    }
    renderBottomOptionsStrip()
    val msg = if (supported.size == 1) {
        "Copied '${supported.first().name}' (U Copy)"
    } else {
        "Copied ${supported.size} layers (U Copy)"
    }
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.universalPasteLayerImpl() {
    if (universalClipboardLayers.isEmpty()) {
        Toast.makeText(this, "Universal Clipboard is empty — use U Copy first", Toast.LENGTH_SHORT).show()
        return
    }
    val ab = project.activeArtboard()
    val abCx = ab.x + ab.width * 0.5f
    val abCy = ab.y + ab.height * 0.5f
    val stamp = System.currentTimeMillis()

    // Compute group center so multi-layer universal paste preserves relative layout on the target artboard
    var minX = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for (src in universalClipboardLayers) {
        if (src.x < minX) minX = src.x
        if (src.x > maxX) maxX = src.x
        if (src.y < minY) minY = src.y
        if (src.y > maxY) maxY = src.y
    }
    val groupCx = (minX + maxX) * 0.5f
    val groupCy = (minY + maxY) * 0.5f
    val insideTarget = groupCx in ab.x..(ab.x + ab.width) && groupCy in ab.y..(ab.y + ab.height)
    val dx = if (insideTarget) 24f else (abCx - groupCx)
    val dy = if (insideTarget) 24f else (abCy - groupCy)

    val pasted = universalClipboardLayers.mapIndexed { idx, src ->
        val newId = "ucopy_${stamp}_${MediaImportHelper.nextSequenceId()}_$idx"
        val nx = (src.x + dx).coerceIn(ab.x + 12f, ab.x + ab.width - 12f)
        val ny = (src.y + dy).coerceIn(ab.y + 12f, ab.y + ab.height - 12f)
        src.copyBase(
            id = newId,
            x = nx,
            y = ny,
            locked = false,
            linkGroupId = null
        )
    }

    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers + pasted)
    }
    if (pasted.size == 1) {
        selectedLayerIds = emptySet()
        if (isLayersDrawerInitialized) {
            layersDrawerController.setExternalSelection(emptySet())
        }
        selectLayer(pasted.first().id)
    } else {
        val ids = pasted.mapTo(LinkedHashSet()) { it.id }
        setMultiSelection(ids, updateDrawer = true)
    }
    Toast.makeText(
        this,
        if (pasted.size == 1) "Pasted '${pasted.first().name}' (U Paste)" else "Pasted ${pasted.size} layers (U Paste)",
        Toast.LENGTH_SHORT
    ).show()
}

internal fun MainActivity.bringSelectedToFrontImpl() {
    val selId = selectedLayerId ?: return
    mutateProject(pushToHistory = true) { p ->
        val target = p.layers.firstOrNull { it.id == selId } ?: return@mutateProject p
        p.copy(layers = p.layers.filterNot { it.id == selId } + target)
    }
}

internal fun MainActivity.sendSelectedToBackImpl() {
    val selId = selectedLayerId ?: return
    mutateProject(pushToHistory = true) { p ->
        val target = p.layers.firstOrNull { it.id == selId } ?: return@mutateProject p
        p.copy(layers = listOf(target) + p.layers.filterNot { it.id == selId })
    }
}

internal fun MainActivity.moveSelectedLayerUpImpl() {
    val ids = if (selectedLayerIds.size >= 2) {
        selectedLayerIds.toSet()
    } else {
        val selId = selectedLayerId ?: return
        setOf(selId)
    }
    if (MultiSelectAndArtboardMath.stepLayersUp(project.layers, ids) == null) return
    mutateProject(pushToHistory = true) { p ->
        val reordered = MultiSelectAndArtboardMath.stepLayersUp(p.layers, ids) ?: return@mutateProject p
        p.copy(layers = reordered)
    }
}

internal fun MainActivity.moveSelectedLayerDownImpl() {
    val ids = if (selectedLayerIds.size >= 2) {
        selectedLayerIds.toSet()
    } else {
        val selId = selectedLayerId ?: return
        setOf(selId)
    }
    if (MultiSelectAndArtboardMath.stepLayersDown(project.layers, ids) == null) return
    mutateProject(pushToHistory = true) { p ->
        val reordered = MultiSelectAndArtboardMath.stepLayersDown(p.layers, ids) ?: return@mutateProject p
        p.copy(layers = reordered)
    }
}

internal fun MainActivity.fitSelectedLayerToArtboardImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val ab = project.activeArtboard()
    val abW = ab.width.toFloat().coerceAtLeast(1f)
    val abH = ab.height.toFloat().coerceAtLeast(1f)
    val abCx = ab.x + abW / 2f
    val abCy = ab.y + abH / 2f

    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds.toSet()
    } else {
        val selId = selectedLayerId ?: return
        setOf(selId)
    }
    val gMap = project.groupMap()
    val targets = project.layers.filter { it.id in targetIds && !project.isLayerEffectivelyLocked(it, gMap) }
    if (targets.isEmpty()) return

    fun scaleLayerUniform(layer: CanvasLayer, scale: Float, newX: Float, newY: Float): CanvasLayer {
        val safeW = (layer.width * scale).coerceAtLeast(1f)
        val safeH = (layer.height * scale).coerceAtLeast(1f)
        return if (layer is TextLayer) {
            val scaledFont = (layer.fontSize * scale).coerceIn(6f, 2400f)
            val updated = layer.copy(
                x = newX,
                y = newY,
                width = safeW,
                height = safeH,
                fontSize = scaledFont
            )
            if (layer.curve == 0) {
                PixelLabRenderer.remeasureTextLayer(updated, layer, this)
                    .copy(x = newX, y = newY)
            } else {
                updated
            }
        } else {
            layer.copyBase(x = newX, y = newY, width = safeW, height = safeH)
        }
    }

    if (targets.size == 1) {
        val target = targets.first()
        val tw = target.width.coerceAtLeast(1f)
        val th = target.height.coerceAtLeast(1f)
        val scale = min(abW / tw, abH / th)
        if (!scale.isFinite() || scale <= 0f) return
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l.id == target.id) scaleLayerUniform(l, scale, abCx, abCy) else l
            })
        }
    } else {
        val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(targets) ?: return
        if (union.width <= 0.01f || union.height <= 0.01f) return
        val scale = min(abW / union.width, abH / union.height)
        if (!scale.isFinite() || scale <= 0f) return
        val uCx = union.centerX
        val uCy = union.centerY
        val unlockedIds = targets.mapTo(HashSet()) { it.id }
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l.id in unlockedIds) {
                    val nx = abCx + (l.x - uCx) * scale
                    val ny = abCy + (l.y - uCy) * scale
                    scaleLayerUniform(l, scale, nx, ny)
                } else l
            })
        }
    }
}

internal fun MainActivity.deleteSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    if (AppSettingsStore.get(this).confirmBeforeDeleteLayer) {
        Dialogs.showConfirmDialog(
            context = this,
            title = "Delete Layer",
            message = "Are you sure you want to delete \"${sel.name.ifBlank { "this layer" }}\"?"
        ) {
            performDeleteLayer(sel.id)
        }
    } else {
        performDeleteLayer(sel.id)
    }
}

internal fun MainActivity.performDeleteLayerImpl(selId: String) {
    mutateProject(pushToHistory = true) { p ->
        MultiSelectAndArtboardMath.pruneEmptyFolders(
            p.copy(layers = p.layers.filterNot { it.id == selId })
        )
    }
    val remainingMulti = selectedLayerIds - selId
    selectedLayerIds = if (remainingMulti.size >= 2) remainingMulti else emptySet()
    selectedLayerId = if (remainingMulti.size == 1) remainingMulti.firstOrNull() else null
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
    }
    syncUi()
}

internal fun MainActivity.duplicateMultiSelectedLayersImpl() {
    val gMap = project.groupMap()
    val targets = project.layers.filter {
        it.id in selectedLayerIds && !project.isLayerEffectivelyLocked(it, gMap)
    }
    if (targets.isEmpty()) {
        duplicateSelectedLayer()
        return
    }
    val baseTs = System.currentTimeMillis()
    val copies = targets.mapIndexed { idx, src ->
        LayerCopyHelper.duplicateAsUnlocked(
            source = src,
            newId = "copy_${baseTs}_${idx}_${MediaImportHelper.nextSequenceId()}",
            offsetX = 40f,
            offsetY = 40f
        )
    }
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers + copies)
    }
    val newIds = copies.mapTo(LinkedHashSet()) { it.id }
    if (newIds.size >= 2) {
        setMultiSelection(newIds, updateDrawer = true)
    } else if (newIds.size == 1) {
        selectedLayerIds = emptySet()
        selectLayer(newIds.first())
    }
}

internal fun MainActivity.deleteMultiSelectedLayersImpl() {
    val targetIds = selectedLayerIds.toHashSet()
    if (targetIds.isEmpty()) {
        deleteSelectedLayer()
        return
    }
    val runDelete = {
        mutateProject(pushToHistory = true) { p ->
            MultiSelectAndArtboardMath.pruneEmptyFolders(
                p.copy(layers = p.layers.filterNot { it.id in targetIds })
            )
        }
        selectedLayerIds = emptySet()
        selectedLayerId = null
        if (isLayersDrawerInitialized) {
            layersDrawerController.setExternalSelection(emptySet())
        }
        syncUi()
    }
    if (AppSettingsStore.get(this).confirmBeforeDeleteLayer) {
        Dialogs.showConfirmDialog(
            context = this,
            title = "Delete Layers",
            message = "Are you sure you want to delete ${targetIds.size} selected layers?"
        ) { runDelete() }
    } else {
        runDelete()
    }
}

internal fun MainActivity.mergeMultiSelectedLayersImpl() {
    val mergeIds = LinkedHashSet(selectedLayerIds)
    if (mergeIds.size < 2) {
        Toast.makeText(this, "Select 2 or more layers to merge", Toast.LENGTH_SHORT).show()
        return
    }
    val curProject = project
    val selectedLayers = curProject.layers.filter { it.id in mergeIds }
    if (selectedLayers.size < 2) return
    val appCtx = applicationContext
    RenderCacheManager.renderExecutor.execute {
        try {
            val mergedLayer = try {
                PixelLabRenderer.mergeLayersToTightImage(appCtx, selectedLayers)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
                null
            } catch (_: Throwable) {
                null
            }

            RenderCacheManager.postMain {
                if (isDestroyed || isFinishing) return@postMain
                if (mergedLayer == null) {
                    Toast.makeText(this, "Failed to merge layers", Toast.LENGTH_SHORT).show()
                    return@postMain
                }
                mutateProject(pushToHistory = true) { p ->
                    val topIdx = p.layers.indexOfLast { it.id in mergeIds }
                    val beforeCount = if (topIdx >= 0) {
                        p.layers.subList(0, topIdx + 1).count { it.id !in mergeIds }
                    } else {
                        p.layers.count { it.id !in mergeIds }
                    }
                    val remaining = p.layers.filterNot { it.id in mergeIds }.toMutableList()
                    remaining.add(beforeCount.coerceIn(0, remaining.size), mergedLayer)
                    MultiSelectAndArtboardMath.pruneEmptyFolders(p.copy(layers = remaining))
                }
                selectedLayerIds = emptySet()
                if (isLayersDrawerInitialized) {
                    layersDrawerController.setExternalSelection(emptySet())
                }
                selectLayer(mergedLayer.id)
                Toast.makeText(this, "Merged ${selectedLayers.size} layers", Toast.LENGTH_SHORT).show()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun MainActivity.toggleLockSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    dismissLayerQuickContextPopup()
    val willLock = !sel.locked
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map {
            if (it.id == sel.id) it.copyBase(locked = willLock) else it
        })
    }
    if (willLock && selectedLayerId == sel.id) {
        selectedLayerId = null
        syncUi()
    }
    Toast.makeText(this, if (willLock) "Layer locked" else "Layer unlocked", Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.toggleHideSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    dismissLayerQuickContextPopup()
    val willHide = !sel.hidden
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map {
            if (it.id == sel.id) it.copyBase(hidden = willHide) else it
        })
    }
    if (willHide && selectedLayerId == sel.id) {
        selectedLayerId = null
        syncUi()
    }
    Toast.makeText(this, if (willHide) "Layer hidden" else "Layer visible", Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.deleteSelectedArtboardImpl() {
    val artboards = project.effectiveArtboards()
    if (artboards.size <= 1) {
        Toast.makeText(this, "Cannot delete the last remaining artboard", Toast.LENGTH_SHORT).show()
        return
    }
    val activeAb = project.activeArtboard()
    dismissLayerQuickContextPopup()
    mutateProject(pushToHistory = true) { p -> p.deletingArtboard(activeAb.id) }
    if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
        optionExpandController.refreshActiveTool()
    }
}

internal fun MainActivity.confirmAndCropToActiveArtboardImpl() {
    val activeAb = project.activeArtboard()
    val msg = "Crop all elements to match \"${activeAb.name}\" (${activeAb.width}×${activeAb.height})?\n\n" +
        "• Elements completely outside the artboard will be removed.\n" +
        "• Partially outside elements will be cropped cleanly to the artboard edge while preserving their original type (Text, Image, Shape)."
    Dialogs.showConfirmDialog(
        context = this,
        title = "Crop to Artboard",
        message = msg,
        confirmLabel = "CROP",
        cancelLabel = "CANCEL"
    ) {
        executeArtboardCrop()
    }
}

internal fun MainActivity.executeArtboardCropImpl() {
    val cropGen = ++artboardCropGen
    val projSnap = project
    val ab = projSnap.activeArtboard()
    val abL = ab.x
    val abT = ab.y
    val abR = ab.x + ab.width.toFloat().coerceAtLeast(1f)
    val abB = ab.y + ab.height.toFloat().coerceAtLeast(1f)
    val allArtboards = projSnap.effectiveArtboards()
    val otherArtboards = allArtboards.filter { it.id != ab.id }
    val appCtx = applicationContext
    val mediaDir = java.io.File(filesDir, "media")

    fun layerWorldAabb(layer: CanvasLayer): FloatArray {
        val hw = layer.width.coerceAtLeast(1f) * 0.5f
        val hh = layer.height.coerceAtLeast(1f) * 0.5f
        val rad = Math.toRadians(layer.rotation.toDouble())
        val cosR = kotlin.math.cos(rad).toFloat()
        val sinR = kotlin.math.sin(rad).toFloat()
        val ex = kotlin.math.abs(hw * cosR) + kotlin.math.abs(hh * sinR)
        val ey = kotlin.math.abs(hw * sinR) + kotlin.math.abs(hh * cosR)
        return floatArrayOf(layer.x - ex, layer.y - ey, layer.x + ex, layer.y + ey)
    }

    fun overlapsRect(aabb: FloatArray, l: Float, t: Float, r: Float, b: Float): Boolean {
        return aabb[2] > l + 0.5f && aabb[0] < r - 0.5f && aabb[3] > t + 0.5f && aabb[1] < b - 0.5f
    }

    RenderCacheManager.ioExecutor.execute {
        try {
            if (cropGen != artboardCropGen) return@execute
            var removedCount = 0
            var croppedCount = 0
            val removedIds = HashSet<String>()
            val invalidatedLayers = ArrayList<Pair<String, String>>()

            val nextLayers = ArrayList<CanvasLayer>(projSnap.layers.size)
            for (layer in projSnap.layers) {
                if (cropGen != artboardCropGen) return@execute
                val aabb = layerWorldAabb(layer)
                val hitsActive = overlapsRect(aabb, abL, abT, abR, abB)
                if (!hitsActive) {
                    val hitsOther = otherArtboards.any { o ->
                        overlapsRect(aabb, o.x, o.y, o.x + o.width, o.y + o.height)
                    }
                    if (hitsOther) {
                        nextLayers.add(layer)
                    } else {
                        removedIds.add(layer.id)
                        removedCount++
                    }
                    continue
                }

                val completelyInside =
                    aabb[0] >= abL - 0.5f && aabb[1] >= abT - 0.5f &&
                        aabb[2] <= abR + 0.5f && aabb[3] <= abB + 0.5f
                if (completelyInside) {
                    nextLayers.add(layer)
                    continue
                }

                val safeW = layer.width.coerceAtLeast(1f)
                val safeH = layer.height.coerceAtLeast(1f)
                val normRot = ((layer.rotation % 360f) + 360f) % 360f
                val isAxisAligned = normRot < 0.1f || normRot > 359.9f

                val croppedLayer: CanvasLayer = when (layer) {
                    is TextLayer, is ShapeLayer, is ImageLayer -> {
                        if (isAxisAligned) {
                            val lL = layer.x - safeW * 0.5f
                            val lT = layer.y - safeH * 0.5f
                            val lR = layer.x + safeW * 0.5f
                            val lB = layer.y + safeH * 0.5f
                            val ixL = kotlin.math.max(lL, abL)
                            val ixT = kotlin.math.max(lT, abT)
                            val ixR = kotlin.math.min(lR, abR)
                            val ixB = kotlin.math.min(lB, abB)
                            val ixW = (ixR - ixL).coerceAtLeast(1f)
                            val ixH = (ixB - ixT).coerceAtLeast(1f)
                            val newMask = com.tzerone.tzphotoedit.model.ShapeMaskConfig(
                                enabled = true,
                                shape = com.tzerone.tzphotoedit.model.MaskOverlayShape.RECTANGLE,
                                centerX = (((ixL + ixR) * 0.5f) - lL) / safeW,
                                centerY = (((ixT + ixB) * 0.5f) - lT) / safeH,
                                widthRatio = (ixW / safeW).coerceIn(0.01f, 2f),
                                heightRatio = (ixH / safeH).coerceIn(0.01f, 2f),
                                cornerRadius = 0,
                                invert = false
                            )
                            croppedCount++
                            when (layer) {
                                is TextLayer -> layer.copy(shapeMask = newMask)
                                is ShapeLayer -> layer.copy(shapeMask = newMask)
                                is ImageLayer -> {
                                    // Physically crop axis-aligned image bitmap off UI thread so its bounding box & handles match exact cropped area
                                    val croppedFilePath = runCatching {
                                        val srcBmp = PixelLabRenderer.loadBitmap(appCtx, layer.uriString)
                                            ?.takeIf { !it.isRecycled }
                                            ?: return@runCatching null
                                        val u0 = ((ixL - lL) / safeW).coerceIn(0f, 1f)
                                        val v0 = ((ixT - lT) / safeH).coerceIn(0f, 1f)
                                        val u1 = ((ixR - lL) / safeW).coerceIn(u0, 1f)
                                        val v1 = ((ixB - lT) / safeH).coerceIn(v0, 1f)
                                        val effU0 = if (layer.flipH) 1f - u1 else u0
                                        val effU1 = if (layer.flipH) 1f - u0 else u1
                                        val effV0 = if (layer.flipV) 1f - v1 else v0
                                        val effV1 = if (layer.flipV) 1f - v0 else v1
                                        val pxL = (effU0 * srcBmp.width).roundToInt().coerceIn(0, (srcBmp.width - 1).coerceAtLeast(0))
                                        val pxT = (effV0 * srcBmp.height).roundToInt().coerceIn(0, (srcBmp.height - 1).coerceAtLeast(0))
                                        val pxR = (effU1 * srcBmp.width).roundToInt().coerceIn(pxL + 1, srcBmp.width.coerceAtLeast(1))
                                        val pxB = (effV1 * srcBmp.height).roundToInt().coerceIn(pxT + 1, srcBmp.height.coerceAtLeast(1))
                                        val subBmp = android.graphics.Bitmap.createBitmap(srcBmp, pxL, pxT, pxR - pxL, pxB - pxT)
                                        mediaDir.mkdirs()
                                        val outFile = java.io.File(
                                            mediaDir,
                                            "artcrop_${System.currentTimeMillis()}_${com.tzerone.tzphotoedit.model.MediaImportHelper.nextSequenceId()}.png"
                                        )
                                        java.io.FileOutputStream(outFile).use { fos ->
                                            subBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                                        }
                                        if (subBmp !== srcBmp && !subBmp.isRecycled) subBmp.recycle()
                                        outFile.absolutePath
                                    }.getOrNull()
                                    if (croppedFilePath != null) {
                                        invalidatedLayers.add(layer.id to layer.uriString)
                                        layer.copy(
                                            uriString = croppedFilePath,
                                            x = (ixL + ixR) * 0.5f,
                                            y = (ixT + ixB) * 0.5f,
                                            width = ixW,
                                            height = ixH,
                                            shapeMask = com.tzerone.tzphotoedit.model.ShapeMaskConfig()
                                        )
                                    } else {
                                        layer.copy(shapeMask = newMask)
                                    }
                                }
                                else -> layer
                            }
                        } else {
                            // Transform the 4 artboard corners into rotated layer normalized local space
                            val rad = Math.toRadians(-layer.rotation.toDouble())
                            val cosR = kotlin.math.cos(rad).toFloat()
                            val sinR = kotlin.math.sin(rad).toFloat()
                            val abCorners = arrayOf(
                                abL to abT,
                                abR to abT,
                                abR to abB,
                                abL to abB
                            )
                            val localPts = abCorners.map { (wx, wy) ->
                                val dx = wx - layer.x
                                val dy = wy - layer.y
                                val lx = dx * cosR - dy * sinR
                                val ly = dx * sinR + dy * cosR
                                com.tzerone.tzphotoedit.model.DrawPoint(
                                    x = lx / safeW + 0.5f,
                                    y = ly / safeH + 0.5f
                                )
                            }
                            croppedCount++
                            when (layer) {
                                is TextLayer -> layer.copy(maskEnabled = true, maskInvert = false, maskPoints = localPts)
                                is ShapeLayer -> layer.copy(maskEnabled = true, maskInvert = false, maskPoints = localPts)
                                is ImageLayer -> layer.copy(maskEnabled = true, maskInvert = false, maskPoints = localPts)
                                else -> layer
                            }
                        }
                    }
                    else -> layer
                }
                nextLayers.add(croppedLayer)
            }

            mainHandler.post {
                if (isDestroyed || isFinishing || cropGen != artboardCropGen) return@post
                if (removedCount == 0 && croppedCount == 0) {
                    Toast.makeText(this@executeArtboardCropImpl, "Everything is already inside the artboard", Toast.LENGTH_SHORT).show()
                    return@post
                }

                for ((lid, oldUri) in invalidatedLayers) {
                    PixelLabRenderer.invalidateLayer(lid, oldUri)
                }
                dismissLayerQuickContextPopup()
                mutateProject(pushToHistory = true) { p ->
                    if (p === projSnap) {
                        p.copy(layers = nextLayers)
                    } else {
                        val byId = nextLayers.associateBy { it.id }
                        p.copy(layers = p.layers.mapNotNull { cur ->
                            if (cur.id in removedIds) null else byId[cur.id] ?: cur
                        })
                    }
                }
                if (removedIds.isNotEmpty()) {
                    selectedLayerIds = selectedLayerIds - removedIds
                    if (selectedLayerId in removedIds) {
                        selectedLayerId = selectedLayerIds.firstOrNull()
                    }
                    binding.canvasStage.selectedLayerId = selectedLayerId
                    binding.canvasStage.selectedLayerIds = LinkedHashSet(selectedLayerIds)
                    if (isLayersDrawerInitialized) {
                        layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
                    }
                    syncUi()
                }
                val summary = buildString {
                    if (croppedCount > 0) append("Cropped $croppedCount element(s)")
                    if (croppedCount > 0 && removedCount > 0) append(" • ")
                    if (removedCount > 0) append("Removed $removedCount outside")
                }
                Toast.makeText(this@executeArtboardCropImpl, summary, Toast.LENGTH_SHORT).show()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun MainActivity.dismissLayerQuickContextPopupImpl() {
    val popup = activeLayerQuickPopup ?: return
    popup.dismiss()
    activeLayerQuickPopup = null
}

internal fun MainActivity.showLayerQuickContextPopupImpl() {
    if (isDestroyed || isFinishing || isFullscreen) return
    dismissLayerQuickContextPopup()
    if (binding.canvasStage.toolMode != CanvasStageView.StageToolMode.NORMAL) return
    if (optionExpandController.isOpen()) return
    if (binding.layersDrawer.visibility == View.VISIBLE) return

    val viewBounds = binding.canvasStage.computeSelectionViewBoundsRect() ?: return

    val isMulti = selectedLayerIds.size >= 2
    val singleSel = getSelectedLayer()
    if (!isMulti && singleSel == null) return

    val targetIds = if (isMulti) LinkedHashSet(selectedLayerIds) else setOfNotNull(singleSel?.id)
    val gMap = project.groupMap()
    val selectedLayers = project.layers.filter { it.id in targetIds }
    val commonContainerGroup = run {
        val gids = selectedLayers.map { it.groupId }.distinct()
        if (gids.size == 1) {
            gids.first()?.let { gid ->
                gMap[gid]?.takeIf {
                    it.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
                }
            }
        } else null
    }

    val dark = ThemeManager.isDark(this)
    val borderlessRes = getBorderlessBgRes()

    fun makeVerticalDivider() = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(20)).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }
        setBackgroundColor(ThemeManager.dividerColor(dark))
    }

    val card = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ThemeManager.floatingBarDrawable(this@showLayerQuickContextPopupImpl, dark, radiusDp = 12)
        elevation = dp(10).toFloat()
        setPadding(dp(6), dp(4), dp(6), dp(4))
    }

    val btnCopy = ImageButton(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
        if (borderlessRes != 0) setBackgroundResource(borderlessRes)
        setImageResource(R.drawable.ic_copy)
        setColorFilter(ThemeManager.textPrimary(dark))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(8), dp(8))
        contentDescription = "Copy"
    }

    val btnGroupOrUngroup: ImageButton? = when {
        commonContainerGroup != null -> ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
            if (borderlessRes != 0) setBackgroundResource(borderlessRes)
            setImageResource(R.drawable.ic_ungroup)
            setColorFilter(ThemeManager.accentBlue(dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Ungroup"
        }
        isMulti -> ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
            if (borderlessRes != 0) setBackgroundResource(borderlessRes)
            setImageResource(R.drawable.ic_group)
            setColorFilter(ThemeManager.accentBlue(dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Group"
        }
        else -> null
    }

    val btnDelete = ImageButton(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
        if (borderlessRes != 0) setBackgroundResource(borderlessRes)
        setImageResource(R.drawable.ic_delete)
        setColorFilter(ThemeManager.dangerColor(dark))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(8), dp(8))
        contentDescription = "Delete"
    }

    card.addView(btnCopy)
    if (btnGroupOrUngroup != null) {
        card.addView(makeVerticalDivider())
        card.addView(btnGroupOrUngroup)
    }
    card.addView(makeVerticalDivider())
    card.addView(btnDelete)

    card.measure(
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    )
    val popW = card.measuredWidth.coerceAtLeast(dp(96))
    val popH = card.measuredHeight.coerceAtLeast(dp(44))

    val popup = PopupWindow(card, popW, popH, false).apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        isOutsideTouchable = false
        elevation = dp(10).toFloat()
        setOnDismissListener {
            if (activeLayerQuickPopup === this) activeLayerQuickPopup = null
        }
    }
    activeLayerQuickPopup = popup

    btnCopy.setOnClickListener {
        popup.dismiss()
        if (selectedLayerIds.size >= 2) {
            duplicateMultiSelectedLayers()
        } else {
            duplicateSelectedLayer()
        }
    }
    btnGroupOrUngroup?.setOnClickListener {
        popup.dismiss()
        if (commonContainerGroup != null) {
            val memberIds = project.collectLayerIdsInGroup(commonContainerGroup.id)
            mutateProject(pushToHistory = true) { p ->
                MultiSelectAndArtboardMath.ungroupFolder(p, commonContainerGroup.id)
            }
            val survivingIds = memberIds.filterTo(LinkedHashSet()) { id -> project.layers.any { it.id == id } }
            if (survivingIds.size >= 2) {
                setMultiSelection(survivingIds, updateDrawer = true)
            } else {
                selectedLayerIds = emptySet()
                if (isLayersDrawerInitialized) {
                    layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                }
                selectLayer(survivingIds.firstOrNull())
            }
            Toast.makeText(this, "Ungrouped \"${commonContainerGroup.name}\"", Toast.LENGTH_SHORT).show()
        } else if (targetIds.size >= 2) {
            val groupCount = project.layerGroups.count {
                it.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
            }
            val groupName = "Group ${groupCount + 1}"
            val groupId = "grp_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
            val commonParentFolder = selectedLayers
                .map { it.groupId }
                .distinct()
                .singleOrNull()
                ?.takeIf { gid ->
                    gMap[gid]?.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
                }
            mutateProject(pushToHistory = true) { p ->
                MultiSelectAndArtboardMath.groupLayers(
                    project = p,
                    layerIds = targetIds,
                    groupId = groupId,
                    groupName = groupName,
                    parentGroupId = commonParentFolder,
                    kind = com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
                )
            }
            val groupedIds = project.collectLayerIdsInGroup(groupId)
            if (groupedIds.size >= 2) {
                setMultiSelection(groupedIds, updateDrawer = true)
            }
            Toast.makeText(this, "Grouped \"$groupName\"", Toast.LENGTH_SHORT).show()
        }
    }
    btnDelete.setOnClickListener {
        popup.dismiss()
        if (selectedLayerIds.size >= 2) {
            deleteMultiSelectedLayers()
        } else {
            deleteSelectedLayer()
        }
    }

    val stageLoc = IntArray(2)
    binding.canvasStage.getLocationInWindow(stageLoc)
    val rootW = (binding.root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
    val rootH = (binding.root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
    val margin = dp(10).toFloat()
    val minTop = (stageLoc[1] + dp(8)).toFloat()
    val elemBounds = MultiSelectAndArtboardMath.BoundsRect(
        left = stageLoc[0] + viewBounds.left,
        top = stageLoc[1] + viewBounds.top - (minTop - margin),
        right = stageLoc[0] + viewBounds.right,
        bottom = stageLoc[1] + viewBounds.bottom - (minTop - margin)
    )
    val rawOffset = MultiSelectAndArtboardMath.computeAboveElementPopupPosition(
        elementBounds = elemBounds,
        popupWidth = popW.toFloat(),
        popupHeight = popH.toFloat(),
        viewportWidth = rootW,
        viewportHeight = (rootH - (minTop - margin)).coerceAtLeast(popH.toFloat() + margin * 2f),
        gapPx = dp(8).toFloat(),
        edgeMarginPx = margin
    )
    val popX = rawOffset.x.roundToInt()
    val popY = (rawOffset.y + (minTop - margin)).roundToInt()
    if (isDestroyed || isFinishing || !binding.canvasStage.isAttachedToWindow) return
    popup.showAtLocation(binding.canvasStage, Gravity.NO_GRAVITY, popX, popY)
}

