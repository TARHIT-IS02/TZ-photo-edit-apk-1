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

internal fun LayersDrawerController.setupLayerFooterListeners() {
        binding.btnCloseLayers.setOnClickListener {
            closeDrawer()
        }

        binding.btnLayersNewFolder.setOnClickListener {
            handleNewFolderClick()
        }

        binding.btnLayersMultiSelect.setOnClickListener {
            if (!markToSelectEnabled) return@setOnClickListener
            if (multiSelectMode) {
                exitMultiSelectMode()
            } else {
                enterMultiSelectMode(initialLayerId = getSelectedId())
            }
        }

        binding.btnLayersSelectAll.setOnClickListener {
            val allIds = getProject().layers.map { it.id }
            if (allIds.isEmpty()) return@setOnClickListener
            if (checkedIds.size == allIds.size) {
                checkedIds.clear()
            } else {
                checkedIds.clear()
                checkedIds.addAll(allIds)
            }
            syncMultiSelectUi()
            onMultiSelectChanged(LinkedHashSet(checkedIds))
            refresh()
        }

        binding.btnBatchHide.setOnClickListener {
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            onMutateProject { proj ->
                val anyVisible = proj.layers.any { it.id in targetIds && !it.hidden }
                proj.copy(layers = proj.layers.map {
                    if (it.id in targetIds) it.copyBase(hidden = anyVisible) else it
                })
            }
        }

        binding.btnBatchLock.setOnClickListener {
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            onMutateProject { proj ->
                val anyUnlocked = proj.layers.any { it.id in targetIds && !it.locked }
                proj.copy(layers = proj.layers.map {
                    if (it.id in targetIds) it.copyBase(locked = anyUnlocked) else it
                })
            }
        }

        binding.btnBatchCopy.setOnClickListener {
            if (isDestroyed || isDragging) return@setOnClickListener
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            val baseTime = System.currentTimeMillis()
            val newSelectedIds = LinkedHashSet<String>()
            runCoalescedRefresh {
                onMutateProject { proj ->
                    val wsBounds = MultiSelectAndArtboardMath.computeWorkspaceBounds(proj)
                    val selectedInOrder = proj.layers.filter { it.id in targetIds }
                    if (selectedInOrder.isEmpty()) return@onMutateProject proj
                    val existingIds = proj.layers.mapTo(HashSet(proj.layers.size + selectedInOrder.size)) { it.id }
                    val clones = selectedInOrder.map { src ->
                        val cloneId = allocateUniqueId("copy", existingIds, baseTime)
                        newSelectedIds.add(cloneId)
                        LayerCopyHelper.duplicateAsUnlocked(
                            source = src,
                            newId = cloneId,
                            offsetX = 32f,
                            offsetY = 32f,
                            maxCenterX = wsBounds.right,
                            maxCenterY = wsBounds.bottom
                        )
                    }
                    proj.copy(layers = proj.layers + clones)
                }
                if (newSelectedIds.isNotEmpty()) {
                    if (multiSelectMode) {
                        checkedIds.clear()
                        checkedIds.addAll(newSelectedIds)
                        syncMultiSelectUi()
                        onMultiSelectChanged(LinkedHashSet(checkedIds))
                    } else if (newSelectedIds.size >= 2) {
                        onMultiSelectChanged(LinkedHashSet(newSelectedIds))
                    } else {
                        onSelectLayer(newSelectedIds.first())
                    }
                    deferredRefreshNeeded = true
                }
            }
            if (newSelectedIds.isNotEmpty()) {
                showSingleToast("Duplicated ${newSelectedIds.size} layer(s)")
            }
        }

        binding.btnBatchGroup.setOnClickListener {
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            val cur = getProject()
            val activeGrp = findSingleActiveContainerGroup(cur, targetIds)
            if (activeGrp != null) {
                val idsCopy = LinkedHashSet(targetIds)
                onMutateProject { p ->
                    MultiSelectAndArtboardMath.ungroupFolder(p, activeGrp.id)
                }
                if (multiSelectMode) {
                    checkedIds.clear()
                    checkedIds.addAll(idsCopy)
                    syncMultiSelectUi()
                    onMultiSelectChanged(LinkedHashSet(checkedIds))
                } else if (idsCopy.size >= 2) {
                    onMultiSelectChanged(idsCopy)
                } else {
                    onSelectLayer(idsCopy.firstOrNull())
                }
                Toast.makeText(context, "Ungrouped \"${activeGrp.name}\"", Toast.LENGTH_SHORT).show()
                refresh()
                return@setOnClickListener
            }

            if (targetIds.size < 2) {
                Toast.makeText(context, "Select 2 or more layers to group", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val groupCount = cur.layerGroups.count { it.kind == LayerContainerKind.GROUP }
            val defaultName = "Group ${groupCount + 1}"
            val commonParentFolder = cur.layers
                .filter { it.id in targetIds }
                .map { it.groupId }
                .distinct()
                .singleOrNull()
                ?.takeIf { gid -> cur.groupMap()[gid]?.kind == LayerContainerKind.FOLDER }
            showNamePromptDialog(
                title = "Group Selected Layers",
                initialValue = defaultName,
                hint = "Group name"
            ) { name, _ ->
                val groupId = "grp_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                val idsCopy = LinkedHashSet(targetIds)
                onMutateProject { p ->
                    MultiSelectAndArtboardMath.groupLayers(
                        project = p,
                        layerIds = idsCopy,
                        groupId = groupId,
                        groupName = name,
                        parentGroupId = commonParentFolder,
                        kind = LayerContainerKind.GROUP
                    )
                }
                if (multiSelectMode) {
                    exitMultiSelectMode(refreshList = false)
                }
                onSelectLayerGroup(groupId)
                Toast.makeText(context, "Grouped \"$name\"", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnBatchFolderMove.setOnClickListener { anchor ->
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            val cur = getProject()
            val hasFolders = cur.layerGroups.any { it.kind == LayerContainerKind.FOLDER }
            val anyGrouped = cur.layers.any { it.id in targetIds && it.groupId != null }
            val items = buildList {
                add(CompactDropdown.ActionItem("new_group", "New Folder from Selection"))
                if (hasFolders) {
                    add(CompactDropdown.ActionItem("move_into", "Move Into Existing Folder..."))
                }
                if (anyGrouped) {
                    add(CompactDropdown.ActionItem("extract", "Extract to Root"))
                }
            }
            CompactDropdown.showActionMenu(
                context = context,
                anchor = anchor,
                items = items,
                align = CompactDropdown.PopupAlign.CENTER
            ) { item, _ ->
                when (item.id) {
                    "new_group" -> {
                        val defaultName = "Folder ${cur.layerGroups.count { it.kind == LayerContainerKind.FOLDER } + 1}"
                        showNamePromptDialog("New Folder", defaultName, "Folder name") { name, _ ->
                            val groupId = "fld_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                            val idsCopy = LinkedHashSet(targetIds)
                            onMutateProject { p ->
                                MultiSelectAndArtboardMath.groupLayers(p, idsCopy, groupId, name, kind = LayerContainerKind.FOLDER)
                            }
                            if (multiSelectMode) {
                                exitMultiSelectMode(refreshList = false)
                            }
                            onSelectLayerGroup(groupId)
                            refresh()
                        }
                    }
                    "move_into" -> {
                        val idsCopy = LinkedHashSet(targetIds)
                        showTargetFolderPicker(
                            anchor = anchor,
                            title = "Move ${idsCopy.size} Layer(s) Into...",
                            excludeGroupIds = emptySet(),
                            includeRoot = anyGrouped
                        ) { targetGroupId ->
                            onMutateProject { p ->
                                MultiSelectAndArtboardMath.moveLayersToGroup(p, idsCopy, targetGroupId)
                            }
                            refresh()
                        }
                    }
                    "extract" -> {
                        val idsCopy = LinkedHashSet(targetIds)
                        onMutateProject { p ->
                            MultiSelectAndArtboardMath.moveLayersToGroup(p, idsCopy, null)
                        }
                        Toast.makeText(context, "Extracted layers to root", Toast.LENGTH_SHORT).show()
                        refresh()
                    }
                }
            }
        }

        binding.btnBatchUnfold.setOnClickListener {
            val cur = getProject()
            val targetIds = resolveFooterTargetIds(cur)
            if (targetIds.isEmpty()) return@setOnClickListener
            val anyNested = cur.layers.any { it.id in targetIds && it.groupId != null }
            if (!anyNested) return@setOnClickListener
            val idsCopy = LinkedHashSet(targetIds)
            onMutateProject { p ->
                MultiSelectAndArtboardMath.moveLayersToGroup(p, idsCopy, null)
            }
            onEnterLayerGroup(null)
            Toast.makeText(context, "Removed from folder", Toast.LENGTH_SHORT).show()
            refresh()
        }

        binding.btnBatchLink.setOnClickListener {
            val cur = getProject()
            val targetIds = resolveFooterTargetIds(cur)
            if (targetIds.isEmpty()) return@setOnClickListener
            val targetLayers = cur.layers.filter { it.id in targetIds }
            val existingLinkIds = targetLayers.mapNotNull { it.linkGroupId?.takeIf { s -> s.isNotBlank() } }.toSet()
            if (existingLinkIds.isNotEmpty()) {
                onMutateProject { p ->
                    p.copy(layers = p.layers.map { l ->
                        if (l.id in targetIds || (l.linkGroupId != null && l.linkGroupId in existingLinkIds)) {
                            l.copyBase(linkGroupId = null)
                        } else l
                    })
                }
                Toast.makeText(context, "Unlinked layers", Toast.LENGTH_SHORT).show()
            } else {
                if (targetLayers.size < 2) {
                    Toast.makeText(context, "Select 2 or more layers to link", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val newLinkId = "lnk_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                onMutateProject { p ->
                    p.copy(layers = p.layers.map { l ->
                        if (l.id in targetIds) l.copyBase(linkGroupId = newLinkId) else l
                    })
                }
                Toast.makeText(context, "Linked ${targetLayers.size} layers", Toast.LENGTH_SHORT).show()
            }
            syncMultiSelectUi()
            refresh()
        }

        binding.btnBatchFront.setOnClickListener {
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            onMutateProject { proj ->
                val unselected = proj.layers.filterNot { it.id in targetIds }
                val selected = proj.layers.filter { it.id in targetIds }
                proj.copy(layers = unselected + selected)
            }
        }

        binding.btnBatchBack.setOnClickListener {
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            onMutateProject { proj ->
                val selected = proj.layers.filter { it.id in targetIds }
                val unselected = proj.layers.filterNot { it.id in targetIds }
                proj.copy(layers = selected + unselected)
            }
        }

        binding.btnBatchUp.setOnClickListener {
            val curProj = getProject()
            val targetIds = resolveFooterTargetIds(curProj)
            if (targetIds.isEmpty()) return@setOnClickListener
            if (MultiSelectAndArtboardMath.stepLayersUp(curProj.layers, targetIds) == null) return@setOnClickListener
            onMutateProject { proj ->
                val reordered = MultiSelectAndArtboardMath.stepLayersUp(proj.layers, targetIds) ?: return@onMutateProject proj
                proj.copy(layers = reordered)
            }
        }

        binding.btnBatchDown.setOnClickListener {
            val curProj = getProject()
            val targetIds = resolveFooterTargetIds(curProj)
            if (targetIds.isEmpty()) return@setOnClickListener
            if (MultiSelectAndArtboardMath.stepLayersDown(curProj.layers, targetIds) == null) return@setOnClickListener
            onMutateProject { proj ->
                val reordered = MultiSelectAndArtboardMath.stepLayersDown(proj.layers, targetIds) ?: return@onMutateProject proj
                proj.copy(layers = reordered)
            }
        }

        binding.btnBatchAlign.setOnClickListener { anchor ->
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            val items = listOf(
                CompactDropdown.ActionItem("1", "Align Left"),
                CompactDropdown.ActionItem("2", "Center Horizontally"),
                CompactDropdown.ActionItem("3", "Align Right"),
                CompactDropdown.ActionItem("4", "Align Top"),
                CompactDropdown.ActionItem("5", "Center Vertically"),
                CompactDropdown.ActionItem("6", "Align Bottom")
            )
            CompactDropdown.showActionMenu(
                context = context,
                anchor = anchor,
                items = items,
                align = CompactDropdown.PopupAlign.END
            ) { item, _ ->
                item.id.toIntOrNull()?.let { applyBatchAlign(it, targetIds) }
            }
        }

        binding.btnBatchDelete.setOnClickListener {
            val targetIds = resolveFooterTargetIds(getProject())
            if (targetIds.isEmpty()) return@setOnClickListener
            confirmAndDeleteLayers(targetIds)
        }

        binding.btnBatchMerge.setOnClickListener { anchor ->
            if (isMerging) return@setOnClickListener
            val mergeIds = LinkedHashSet(resolveFooterTargetIds(getProject()))
            if (mergeIds.size < 2) {
                Toast.makeText(context, "Select 2 or more layers to merge", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val proj = getProject()
            val selectedLayers = proj.layers.filter { it.id in mergeIds }
            if (selectedLayers.size < 2) return@setOnClickListener

            fun runRasterMerge() {
                isMerging = true
                binding.btnBatchMerge.isEnabled = false
                val appCtx = context.applicationContext
                mergeExecutor.execute {
                    val mergedLayer = try {
                        PixelLabRenderer.mergeLayersToTightImage(appCtx, selectedLayers)
                    } catch (_: OutOfMemoryError) {
                        PixelLabRenderer.trimMemoryCritical()
                        null
                    } catch (_: Throwable) {
                        null
                    }

                    binding.layersDrawer.post {
                        if (isDestroyed) return@post
                        isMerging = false
                        syncMultiSelectUi()
                        if (mergedLayer == null) {
                            Toast.makeText(context, "Failed to merge layers", Toast.LENGTH_SHORT).show()
                            return@post
                        }
                        onMutateProject { p ->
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
                        if (multiSelectMode) {
                            exitMultiSelectMode(refreshList = false)
                        }
                        onSelectLayer(mergedLayer.id)
                    }
                }
            }

            val allVectorCapable = selectedLayers.all { VectorBooleanEngine.isBooleanSupported(it) }
            if (allVectorCapable) {
                val items = listOf(
                    CompactDropdown.ActionItem("unite", "Pathfinder Unite (Editable Shape)"),
                    CompactDropdown.ActionItem("subtract", "Pathfinder Subtract"),
                    CompactDropdown.ActionItem("builder", "Interactive Shape Builder"),
                    CompactDropdown.ActionItem("raster", "Flatten to Image Layer")
                )
                CompactDropdown.showActionMenu(
                    context = context,
                    anchor = anchor,
                    items = items,
                    align = CompactDropdown.PopupAlign.CENTER
                ) { item, _ ->
                    when (item.id) {
                        "unite" -> {
                            val res = VectorBooleanEngine.executeBooleanOp(context, proj, mergeIds, VectorBooleanOp.UNITE)
                            val newId = res?.second
                            if (res != null && newId != null) {
                                onMutateProject { res.first }
                                if (multiSelectMode) exitMultiSelectMode(refreshList = false)
                                onSelectLayer(newId)
                            } else {
                                Toast.makeText(context, "Could not unite selected layers", Toast.LENGTH_SHORT).show()
                            }
                        }
                        "subtract" -> {
                            val res = VectorBooleanEngine.executeBooleanOp(context, proj, mergeIds, VectorBooleanOp.SUBTRACT)
                            val newId = res?.second
                            if (res != null && newId != null) {
                                onMutateProject { res.first }
                                if (multiSelectMode) exitMultiSelectMode(refreshList = false)
                                onSelectLayer(newId)
                            } else {
                                Toast.makeText(context, "Resulting shape was empty", Toast.LENGTH_SHORT).show()
                            }
                        }
                        "builder" -> {
                            binding.layersDrawer.visibility = View.GONE
                            onDrawerVisibilityChanged?.invoke(false)
                            onLaunchShapeBuilder?.invoke(selectedLayers)
                        }
                        "raster" -> runRasterMerge()
                    }
                }
                return@setOnClickListener
            }

            runRasterMerge()
        }
    }
