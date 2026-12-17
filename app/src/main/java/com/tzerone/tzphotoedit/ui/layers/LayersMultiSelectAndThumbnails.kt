package com.tzerone.tzphotoedit.ui

import android.annotation.SuppressLint
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.databinding.ItemLayerBinding
import com.tzerone.tzphotoedit.engine.LayerCopyHelper
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.GroupTreePos
import com.tzerone.tzphotoedit.engine.LayerDrawerNode
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanOp
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal fun LayersDrawerController.enterMultiSelectModeImpl(initialLayerId: String?) {
    if (!markToSelectEnabled) return
    multiSelectMode = true
    checkedIds.clear()
    val canvasMulti = getSelectedGroupLayerIds()
    if (canvasMulti.size >= 2) {
        checkedIds.addAll(canvasMulti)
    } else if (initialLayerId != null) {
        checkedIds.add(initialLayerId)
    }
    syncMultiSelectUi()
    onMultiSelectChanged(LinkedHashSet(checkedIds))
    refresh()
}

internal fun LayersDrawerController.exitMultiSelectModeImpl(refreshList: Boolean = true) {
    multiSelectMode = false
    checkedIds.clear()
    syncMultiSelectUi()
    onMultiSelectChanged(emptySet())
    if (refreshList) refresh()
}

internal fun LayersDrawerController.setExternalSelectionImpl(ids: Set<String>, refreshList: Boolean = true) {
    if (ids.isEmpty()) {
        if (multiSelectMode) {
            multiSelectMode = false
            checkedIds.clear()
            syncMultiSelectUi()
        }
        if (refreshList) refresh()
        return
    }
    if (multiSelectMode) {
        checkedIds.clear()
        checkedIds.addAll(ids)
        syncMultiSelectUi()
    }
    if (refreshList) {
        refresh()
        if (binding.layersDrawer.visibility == View.VISIBLE && !isDragging) {
            binding.layersRecycler.post { scrollToSelectedLayer(smooth = true) }
        }
    }
}

internal fun LayersDrawerController.getCheckedLayerIdsImpl(): Set<String> = if (multiSelectMode) LinkedHashSet(checkedIds) else emptySet()

internal fun LayersDrawerController.deselectLayerIds(targetIds: Set<String>) {
    if (targetIds.isEmpty()) return
    val groupIds = getSelectedGroupLayerIds()
    val activeMulti = if (multiSelectMode) LinkedHashSet(checkedIds) else LinkedHashSet(groupIds)
    if (activeMulti.any { it in targetIds }) {
        val remaining = activeMulti.filterTo(LinkedHashSet()) { it !in targetIds }
        if (remaining.size >= 2) {
            if (multiSelectMode) {
                checkedIds.clear()
                checkedIds.addAll(remaining)
                syncMultiSelectUi()
            }
            onMultiSelectChanged(remaining)
        } else {
            if (multiSelectMode) {
                multiSelectMode = false
                checkedIds.clear()
                syncMultiSelectUi()
            }
            onSelectLayer(remaining.firstOrNull())
        }
    } else if (getSelectedId() in targetIds) {
        onSelectLayer(null)
    }
}

internal fun LayersDrawerController.syncMultiSelectUiImpl() {
    val project = getProject()
    val existingIds = project.layers.mapTo(HashSet()) { it.id }
    checkedIds.retainAll(existingIds)

    binding.layersHeaderBar.visibility = View.VISIBLE
    binding.layersBatchBar.visibility = View.VISIBLE
    val singleActionButtons = listOf(
        binding.btnBatchHide,
        binding.btnBatchLock,
        binding.btnBatchCopy,
        binding.btnBatchFolderMove,
        binding.btnBatchDelete,
        binding.btnBatchFront,
        binding.btnBatchBack,
        binding.btnBatchUp,
        binding.btnBatchDown,
        binding.btnBatchAlign
    )

    val singleTargets = if (!multiSelectMode || !markToSelectEnabled) {
        resolveFooterTargetIds(project)
    } else {
        checkedIds
    }
    val selectedLayers = project.layers.filter { it.id in singleTargets }
    val hasSelection = selectedLayers.isNotEmpty()
    val allHidden = hasSelection && selectedLayers.all { it.hidden }
    val allLocked = hasSelection && selectedLayers.all { it.locked }
    val anyNested = hasSelection && selectedLayers.any { it.groupId != null }
    val anyLinked = hasSelection && selectedLayers.any { !it.linkGroupId.isNullOrBlank() }
    val activeContainerGroup = findSingleActiveContainerGroup(project, singleTargets)
    val multiCount = selectedLayers.size

    if (!multiSelectMode || !markToSelectEnabled) {
        binding.layersTitle.text = "Layers"
        binding.btnLayersSelectAll.visibility = View.GONE
        binding.btnLayersMultiSelect.visibility = if (markToSelectEnabled) View.VISIBLE else View.GONE
        binding.btnLayersMultiSelect.text = "Select"
    } else {
        binding.btnLayersMultiSelect.visibility = View.VISIBLE
        binding.layersTitle.text = "$multiCount selected"
        binding.btnLayersSelectAll.visibility = if (project.layers.isNotEmpty()) View.VISIBLE else View.GONE
        binding.btnLayersSelectAll.text = if (project.layers.isNotEmpty() && multiCount == project.layers.size) "None" else "All"
        binding.btnLayersMultiSelect.text = "Done"
    }

    binding.tvBatchHide.text = if (allHidden) "Show" else "Hide"
    binding.ivBatchHide.setImageResource(if (allHidden) R.drawable.ic_eye else R.drawable.ic_eye_off)
    binding.tvBatchLock.text = if (allLocked) "Unlock" else "Lock"
    binding.ivBatchLock.setImageResource(if (allLocked) R.drawable.ic_unlock else R.drawable.ic_lock)

    val singleAlpha = if (hasSelection) 1f else 0.38f
    for (btn in singleActionButtons) {
        btn.alpha = singleAlpha
        btn.isEnabled = hasSelection
    }

    binding.btnBatchUnfold.isEnabled = anyNested
    binding.btnBatchUnfold.alpha = if (anyNested) 1f else 0.38f

    if (anyLinked) {
        binding.ivBatchLink.setImageResource(R.drawable.ic_link_off)
        binding.tvBatchLink.text = "Unlink"
        binding.btnBatchLink.isEnabled = true
        binding.btnBatchLink.alpha = 1f
    } else {
        binding.ivBatchLink.setImageResource(R.drawable.ic_link)
        binding.tvBatchLink.text = "Link"
        val canLink = multiCount >= 2
        binding.btnBatchLink.isEnabled = canLink
        binding.btnBatchLink.alpha = if (canLink) 1f else 0.38f
    }

    if (activeContainerGroup != null) {
        binding.ivBatchGroup.setImageResource(R.drawable.ic_ungroup)
        binding.tvBatchGroup.text = "Ungroup"
        binding.btnBatchGroup.isEnabled = true
        binding.btnBatchGroup.alpha = 1f
    } else {
        binding.ivBatchGroup.setImageResource(R.drawable.ic_group)
        binding.tvBatchGroup.text = "Group"
        val canGroup = multiCount >= 2
        binding.btnBatchGroup.isEnabled = canGroup
        binding.btnBatchGroup.alpha = if (canGroup) 1f else 0.38f
    }

    binding.btnBatchMerge.alpha = if (multiCount >= 2 && !isMerging) 1f else 0.38f
    binding.btnBatchMerge.isEnabled = multiCount >= 2 && !isMerging
}


internal fun LayersDrawerController.fileVersionSigImpl(path: String?): String {
    if (path.isNullOrBlank() || !path.startsWith("/")) return ""
    val f = File(path)
    return if (f.exists()) "${f.lastModified()}_${f.length()}" else "missing"
}

internal fun LayersDrawerController.computeThumbKeyImpl(layer: CanvasLayer): String {
    val visualNorm = when (layer) {
        is com.tzerone.tzphotoedit.model.TextLayer ->
            layer.copy(id = "", name = "", groupId = null, linkGroupId = null, x = 0f, y = 0f, hidden = false, locked = false)
        is com.tzerone.tzphotoedit.model.ShapeLayer ->
            layer.copy(id = "", name = "", groupId = null, linkGroupId = null, x = 0f, y = 0f, hidden = false, locked = false)
        is com.tzerone.tzphotoedit.model.ImageLayer ->
            layer.copy(id = "", name = "", groupId = null, linkGroupId = null, x = 0f, y = 0f, hidden = false, locked = false)
        is com.tzerone.tzphotoedit.model.DrawingLayer ->
            layer.copy(id = "", name = "", groupId = null, linkGroupId = null, x = 0f, y = 0f, hidden = false, locked = false)
        is com.tzerone.tzphotoedit.model.BezierLayer ->
            layer.copy(id = "", name = "", groupId = null, linkGroupId = null, x = 0f, y = 0f, hidden = false, locked = false)
        is com.tzerone.tzphotoedit.model.ArrowLayer ->
            layer.copy(id = "", name = "", groupId = null, linkGroupId = null, x = 0f, y = 0f, hidden = false, locked = false)
    }
    val mediaSig = when (layer) {
        is ImageLayer -> fileVersionSig(layer.uriString) + "|" + fileVersionSig(layer.cropOriginalUri)
        is com.tzerone.tzphotoedit.model.ShapeLayer -> fileVersionSig(layer.textureUri)
        is TextLayer -> fileVersionSig(layer.textureUri)
        else -> ""
    }
    return "thumb_${thumbEpoch}_${visualNorm.hashCode()}_$mediaSig"
}

internal fun LayersDrawerController.invalidateAllPreviewsImpl(clearCache: Boolean = true, refreshNow: Boolean = true) {
    if (isDestroyed) return
    thumbEpoch++
    prewarmGen++
    inFlightThumbKeys.clear()
    if (clearCache) {
        synchronized(previewCache) { previewCache.evictAll() }
    }
    if (refreshNow) {
        if (isDrawerOpen() && !isDragging) {
            refresh()
            binding.layersRecycler.post {
                if (!isDestroyed) ensureVisibleThumbnailsBound()
            }
        }
        prewarmThumbnails(getProject())
    }
}

internal fun LayersDrawerController.prewarmThumbnailsImpl(project: ProjectState) {
    if (isDestroyed || project.layers.isEmpty()) return
    val appCtx = context.applicationContext
    val gen = prewarmGen
    val layersToWarm = project.layers.asReversed().take(36)
    for (layer in layersToWarm) {
        val key = computeThumbKey(layer)
        val cached = synchronized(previewCache) { previewCache.get(key) }
        if (cached != null && !cached.isRecycled) continue
        if (!inFlightThumbKeys.add(key)) continue
        val dispatched = runCatching {
            RenderCacheManager.renderExecutor.execute {
                try {
                    if (isDestroyed || gen != prewarmGen) {
                        inFlightThumbKeys.remove(key)
                        return@execute
                    }
                    val bmp = runCatching {
                        PixelLabRenderer.renderLayerPreviewBitmap(appCtx, layer, 96)
                    }.getOrNull()
                    if (bmp != null && !bmp.isRecycled) {
                        synchronized(previewCache) { previewCache.put(key, bmp) }
                    }
                    inFlightThumbKeys.remove(key)
                    if (bmp != null && !bmp.isRecycled) {
                        mainHandler.post {
                            if (!isDestroyed && !bmp.isRecycled) {
                                applyReadyThumbnailToViewsAndAdapter(key, bmp)
                            }
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
            true
        }.getOrDefault(false)
        if (!dispatched) {
            inFlightThumbKeys.remove(key)
        }
    }
}

internal fun LayersDrawerController.ensureVisibleThumbnailsBoundImpl() {
    if (isDestroyed || !binding.layersRecycler.isAttachedToWindow) return
    for (i in 0 until binding.layersRecycler.childCount) {
        val child = binding.layersRecycler.getChildAt(i) ?: continue
        val vh = runCatching { binding.layersRecycler.getChildViewHolder(child) }.getOrNull() as? LayersDrawerController.LayerViewHolder ?: continue
        val pos = vh.bindingAdapterPosition
        val node = adapter.items.getOrNull(pos) as? LayerDrawerNode.LayerNode ?: continue
        if (vh.itemBinding.layerPreview.tag != computeThumbKey(node.layer) || !hasUsableBitmap(vh.itemBinding)) {
            vh.itemBinding.layerPreview.clearColorFilter()
            bindLayerThumbnail(vh.itemBinding, node.layer)
        }
    }
}

internal fun LayersDrawerController.hasUsableBitmapImpl(item: ItemLayerBinding): Boolean {
    val d = item.layerPreview.drawable ?: return false
    val bd = d as? android.graphics.drawable.BitmapDrawable ?: return true
    val bmp = bd.bitmap
    return bmp != null && !bmp.isRecycled
}

internal fun LayersDrawerController.applyReadyThumbnailToViewsAndAdapterImpl(key: String, bmp: Bitmap) {
    if (isDestroyed || bmp.isRecycled || !isAdapterInitialized) return
    val visiblePositions = HashSet<Int>()
    if (binding.layersRecycler.isAttachedToWindow) {
        for (i in 0 until binding.layersRecycler.childCount) {
            val child = binding.layersRecycler.getChildAt(i) ?: continue
            val vh = runCatching { binding.layersRecycler.getChildViewHolder(child) }.getOrNull() as? LayersDrawerController.LayerViewHolder ?: continue
            val pos = vh.bindingAdapterPosition
            if (pos in adapter.items.indices) {
                val node = adapter.items[pos] as? LayerDrawerNode.LayerNode
                if (node != null && computeThumbKey(node.layer) == key) {
                    visiblePositions.add(pos)
                    vh.itemBinding.layerPreview.tag = key
                    vh.itemBinding.layerPreview.clearColorFilter()
                    vh.itemBinding.layerPreview.setImageBitmap(bmp)
                } else if (vh.itemBinding.layerPreview.tag == key) {
                    vh.itemBinding.layerPreview.clearColorFilter()
                    vh.itemBinding.layerPreview.setImageBitmap(bmp)
                }
            } else if (vh.itemBinding.layerPreview.tag == key) {
                vh.itemBinding.layerPreview.clearColorFilter()
                vh.itemBinding.layerPreview.setImageBitmap(bmp)
            }
        }
    }
    val offscreenPositions = ArrayList<Int>()
    for (pos in adapter.items.indices) {
        if (pos in visiblePositions) continue
        val node = adapter.items[pos] as? LayerDrawerNode.LayerNode ?: continue
        if (computeThumbKey(node.layer) == key) {
            offscreenPositions.add(pos)
        }
    }
    if (offscreenPositions.isNotEmpty()) {
        val notifyOffscreen = {
            if (!isDestroyed) {
                for (pos in offscreenPositions) {
                    val node = adapter.items.getOrNull(pos) as? LayerDrawerNode.LayerNode ?: continue
                    if (computeThumbKey(node.layer) == key) {
                        adapter.notifyThumbReady(pos)
                    }
                }
            }
        }
        if (binding.layersRecycler.isComputingLayout || binding.layersRecycler.isInLayout) {
            binding.layersRecycler.post(notifyOffscreen)
        } else {
            notifyOffscreen()
        }
    }
}

internal fun LayersDrawerController.bindLayerThumbnailImpl(item: ItemLayerBinding, layer: CanvasLayer) {
    val key = computeThumbKey(layer)
    val prevTag = item.layerPreview.tag as? String
    item.layerPreview.tag = key
    val cached = synchronized(previewCache) { previewCache.get(key) }
    if (cached != null && !cached.isRecycled) {
        item.layerPreview.clearColorFilter()
        item.layerPreview.setImageBitmap(cached)
        return
    }
    if (prevTag != key || !hasUsableBitmap(item)) {
        item.layerPreview.setImageDrawable(null)
    }
    if (isDestroyed) return
    if (!inFlightThumbKeys.add(key)) {
        val justCached = synchronized(previewCache) { previewCache.get(key) }
        if (justCached != null && !justCached.isRecycled && item.layerPreview.tag == key) {
            item.layerPreview.clearColorFilter()
            item.layerPreview.setImageBitmap(justCached)
        }
        return
    }

    val appCtx = context.applicationContext
    val dispatched = runCatching {
        RenderCacheManager.renderExecutor.execute {
            try {
                val bmp = runCatching {
                    PixelLabRenderer.renderLayerPreviewBitmap(appCtx, layer, 96)
                }.getOrNull()
                if (bmp != null && !bmp.isRecycled) {
                    synchronized(previewCache) { previewCache.put(key, bmp) }
                }
                inFlightThumbKeys.remove(key)
                if (bmp != null && !bmp.isRecycled) {
                    mainHandler.post {
                        if (isDestroyed || bmp.isRecycled) return@post
                        if (item.layerPreview.tag == key) {
                            item.layerPreview.clearColorFilter()
                            item.layerPreview.setImageBitmap(bmp)
                        }
                        applyReadyThumbnailToViewsAndAdapter(key, bmp)
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
        true
    }.getOrDefault(false)
    if (!dispatched) {
        inFlightThumbKeys.remove(key)
    }
}
