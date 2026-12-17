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

internal fun LayersDrawerController.applySelectionPayloadImpl(holder: LayersDrawerController.LayerViewHolder, node: LayerDrawerNode) {
    val item = holder.itemBinding
    adapter.resetRootViewState(item.root)
    val dark = ThemeManager.isDark(context)
    val project = getProject()
    val bg = (item.root.background as? GradientDrawable) ?: GradientDrawable().also {
        it.cornerRadius = dp(12).toFloat()
        item.root.background = it
    }
    bg.cornerRadius = dp(12).toFloat()

    when (node) {
        is LayerDrawerNode.GroupNode -> {
            val group = node.group
            val descendantLayerIds = project.collectLayerIdsInGroup(group.id)
            val canvasSel = getSelectedGroupLayerIds()
            val allMembersChecked = descendantLayerIds.isNotEmpty() && descendantLayerIds.all { it in checkedIds }
            val isCanvasGroupActive = !multiSelectMode &&
                descendantLayerIds.isNotEmpty() &&
                canvasSel.isNotEmpty() &&
                descendantLayerIds.any { it in canvasSel } &&
                descendantLayerIds.all { lid ->
                    val l = project.layers.firstOrNull { it.id == lid }
                    l == null || project.isLayerEffectivelyHidden(l) || project.isLayerEffectivelyLocked(l) || lid in canvasSel
                }
            val isHighlighted = if (multiSelectMode) allMembersChecked else isCanvasGroupActive
            val layerSelFill = if (dark) Color.parseColor("#2A2E38") else Color.parseColor("#EAF1FB")
            val selStroke = ThemeManager.accentPrimary(dark)
            bg.setColor(if (isHighlighted) layerSelFill else ThemeManager.cardBg(dark))
            bg.setStroke(
                if (isHighlighted) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
                if (isHighlighted) selStroke else ThemeManager.borderColor(dark)
            )
            item.layerPreview.setColorFilter(
                if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.accentBlue(dark)
            )
            item.layerCheck.visibility = if (multiSelectMode && markToSelectEnabled) View.VISIBLE else View.GONE
            item.layerCheck.setOnCheckedChangeListener(null)
            item.layerCheck.isChecked = allMembersChecked
            item.layerCheck.setOnCheckedChangeListener { _, checked ->
                val ids = getProject().collectLayerIdsInGroup(group.id)
                if (checked) checkedIds.addAll(ids) else checkedIds.removeAll(ids)
                syncMultiSelectUi()
                onMultiSelectChanged(LinkedHashSet(checkedIds))
                refresh()
            }
            val rowActionVis = if (multiSelectMode && markToSelectEnabled) View.GONE else View.VISIBLE
            item.btnLayerHide.visibility = rowActionVis
            item.btnLayerLock.visibility = rowActionVis
            item.btnLayerMenu.visibility = rowActionVis
            item.btnLayerDelete.visibility = rowActionVis
        }
        is LayerDrawerNode.LayerNode -> {
            val layer = node.layer
            val selectedId = getSelectedId()
            val canvasMulti = getSelectedGroupLayerIds()
            val isChecked = layer.id in checkedIds
            val isHighlighted = if (multiSelectMode) {
                isChecked
            } else {
                layer.id == selectedId || layer.id in canvasMulti
            }
            val layerSelFill = if (dark) Color.parseColor("#2A2E38") else Color.parseColor("#EAF1FB")
            val selStroke = ThemeManager.accentPrimary(dark)
            bg.setColor(if (isHighlighted) layerSelFill else ThemeManager.cardBg(dark))
            bg.setStroke(
                if (isHighlighted) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
                if (isHighlighted) selStroke else ThemeManager.borderColor(dark)
            )
            if (node.groupLinkPos != GroupTreePos.NONE) {
                val lineCol = if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.accentBlue(dark)
                item.groupTreeLineTop.setBackgroundColor(lineCol)
                item.groupTreeLineBot.setBackgroundColor(lineCol)
                item.groupTreeBranch.setBackgroundColor(lineCol)
            }
            val showCheck = multiSelectMode && markToSelectEnabled
            item.layerCheck.visibility = if (showCheck) View.VISIBLE else View.GONE
            item.layerCheck.setOnCheckedChangeListener(null)
            item.layerCheck.isChecked = isChecked
            item.layerCheck.setOnCheckedChangeListener { _, checked ->
                if (!markToSelectEnabled) return@setOnCheckedChangeListener
                if (checked) checkedIds.add(layer.id) else checkedIds.remove(layer.id)
                syncMultiSelectUi()
                onMultiSelectChanged(LinkedHashSet(checkedIds))
                refresh()
            }
            val rowActionVis = if (showCheck) View.GONE else View.VISIBLE
            item.btnLayerHide.visibility = rowActionVis
            item.btnLayerLock.visibility = rowActionVis
            item.btnLayerMenu.visibility = rowActionVis
            item.btnLayerDelete.visibility = rowActionVis
            val expectedKey = computeThumbKey(layer)
            if (item.layerPreview.tag != expectedKey || !hasUsableBitmap(item)) {
                item.layerPreview.clearColorFilter()
                item.layerPreview.setBackgroundColor(android.graphics.Color.parseColor("#64748B"))
                item.layerPreview.setPadding(dp(2), dp(2), dp(2), dp(2))
                bindLayerThumbnail(item, layer)
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")

internal fun LayersDrawerController.bindGroupRowImpl(
            holder: LayersDrawerController.LayerViewHolder,
            node: LayerDrawerNode.GroupNode,
            item: ItemLayerBinding,
            bg: GradientDrawable,
            project: ProjectState,
            dark: Boolean
        ) {
    val group = node.group
    val descendantLayerIds = project.collectLayerIdsInGroup(group.id)
    val canvasSel = getSelectedGroupLayerIds()
    val allMembersChecked = descendantLayerIds.isNotEmpty() && descendantLayerIds.all { it in checkedIds }
    val isCanvasGroupActive = !multiSelectMode &&
        descendantLayerIds.isNotEmpty() &&
        canvasSel.isNotEmpty() &&
        descendantLayerIds.any { it in canvasSel } &&
        descendantLayerIds.all { lid ->
            val l = project.layers.firstOrNull { it.id == lid }
            l == null || project.isLayerEffectivelyHidden(l) || project.isLayerEffectivelyLocked(l) || lid in canvasSel
        }
    val isHighlighted = if (multiSelectMode) allMembersChecked else isCanvasGroupActive

    val layerSelFill = if (dark) Color.parseColor("#2A2E38") else Color.parseColor("#EAF1FB")
    val selStroke = ThemeManager.accentPrimary(dark)
    bg.setColor(
        if (isHighlighted) layerSelFill
        else ThemeManager.cardBg(dark)
    )
    bg.setStroke(
        if (isHighlighted) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
        if (isHighlighted) selStroke else ThemeManager.borderColor(dark)
    )

    item.groupTreeRail.visibility = View.GONE
    item.dragHandle.visibility = View.GONE
    item.ivLayerLink.visibility = View.GONE
    item.ivFolderChevron.visibility = View.VISIBLE
    item.ivFolderChevron.setImageResource(
        if (group.expanded) R.drawable.ic_chevron_down else R.drawable.ic_chevron_right
    )
    item.ivFolderChevron.setColorFilter(ThemeManager.textSecondary(dark))
    item.ivFolderChevron.alpha = if (node.hasChildren) 1f else 0.35f
    item.ivFolderChevron.setOnClickListener {
        onUpdateProjectLive(
            getProject().copy(
                layerGroups = getProject().layerGroups.map {
                    if (it.id == group.id) it.copy(expanded = !it.expanded) else it
                }
            )
        )
        refresh()
    }

    val isGroup = (group.kind == LayerContainerKind.GROUP)
    val kindLabel = if (isGroup) "Group" else "Folder"
    item.layerPreview.tag = null
    item.layerPreview.setBackgroundColor(android.graphics.Color.TRANSPARENT)
    item.layerPreview.setPadding(dp(5), dp(5), dp(5), dp(5))
    item.layerPreview.setImageResource(if (isGroup) R.drawable.ic_group else R.drawable.ic_folder)
    item.layerPreview.setColorFilter(
        if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.accentBlue(dark)
    )
    item.layerPreview.alpha = if (node.effectivelyHidden) 0.45f else 1f

    item.layerName.text = group.name
    item.layerName.setTextColor(ThemeManager.textPrimary(dark))
    item.layerSubText.visibility = View.VISIBLE
    item.layerSubText.text = "$kindLabel • ${node.layerCount} ${if (node.layerCount == 1) "item" else "items"}"
    item.layerSubText.setTextColor(ThemeManager.textSecondary(dark))

    val showCheck = multiSelectMode && markToSelectEnabled
    item.layerCheck.visibility = if (showCheck) View.VISIBLE else View.GONE
    item.layerCheck.buttonTintList =
        android.content.res.ColorStateList.valueOf(ThemeManager.accentPrimary(dark))
    item.layerCheck.setOnCheckedChangeListener(null)
    item.layerCheck.isChecked = allMembersChecked
    item.layerCheck.setOnCheckedChangeListener { _, checked ->
        if (!markToSelectEnabled) return@setOnCheckedChangeListener
        val ids = getProject().collectLayerIdsInGroup(group.id)
        if (checked) checkedIds.addAll(ids) else checkedIds.removeAll(ids)
        syncMultiSelectUi()
        onMultiSelectChanged(LinkedHashSet(checkedIds))
        refresh()
    }

    val rowActionVis = if (showCheck) View.GONE else View.VISIBLE
    item.btnLayerHide.visibility = rowActionVis
    item.btnLayerLock.visibility = rowActionVis
    item.btnLayerMenu.visibility = rowActionVis
    item.btnLayerDelete.visibility = rowActionVis

    val grpHidden = group.hidden || node.effectivelyHidden
    val grpLocked = group.locked || node.effectivelyLocked
    item.btnLayerHide.setImageResource(if (grpHidden) R.drawable.ic_eye_off else R.drawable.ic_eye)
    item.btnLayerHide.setColorFilter(
        if (grpHidden) ThemeManager.dangerColor(dark) else ThemeManager.textSecondary(dark)
    )
    item.btnLayerLock.setImageResource(if (grpLocked) R.drawable.ic_lock else R.drawable.ic_unlock)
    item.btnLayerLock.setColorFilter(
        if (grpLocked) ThemeManager.accentPrimary(dark) else ThemeManager.iconInactive(dark)
    )
    item.btnLayerMenu.setColorFilter(ThemeManager.textSecondary(dark))
    item.btnLayerDelete.setColorFilter(ThemeManager.dangerColor(dark))
    item.btnLayerHide.alpha = if (group.hidden) 0.95f else if (node.effectivelyHidden) 0.72f else 1f
    item.btnLayerLock.alpha = if (group.locked) 1f else if (node.effectivelyLocked) 0.8f else 0.78f

    item.root.setOnClickListener(null)
    item.root.setOnLongClickListener(null)
    item.root.setOnTouchListener(null)
    item.root.isLongClickable = false
    item.dragHandle.setOnTouchListener(null)

    item.btnLayerHide.setOnClickListener {
        val willHide = !group.hidden
        val curProj = getProject()
        val ids = curProj.collectLayerIdsInGroup(group.id)
        onMutateProject { p ->
            p.copy(layerGroups = p.layerGroups.map {
                if (it.id == group.id) it.copy(hidden = willHide) else it
            })
        }
        if (willHide) {
            deselectLayerIds(ids)
        }
    }

    item.btnLayerLock.setOnClickListener {
        val willLock = !group.locked
        val curProj = getProject()
        val ids = curProj.collectLayerIdsInGroup(group.id)
        onMutateProject { p ->
            p.copy(layerGroups = p.layerGroups.map {
                if (it.id == group.id) it.copy(locked = willLock) else it
            })
        }
        if (willLock) {
            deselectLayerIds(ids)
        }
    }

    item.btnLayerDelete.setOnClickListener { anchor ->
        val isGroup = (group.kind == LayerContainerKind.GROUP)
        val opts = listOf(
            CompactDropdown.ActionItem(
                "ungroup",
                if (isGroup) "Ungroup (Keep Layers)" else "Remove Folder (Keep Layers)"
            ),
            CompactDropdown.ActionItem(
                "delete_all",
                if (isGroup) "Delete Group & Contents" else "Delete Folder & Contents"
            )
        )
        CompactDropdown.showActionMenu(
            context = context,
            anchor = anchor,
            items = opts,
            align = CompactDropdown.PopupAlign.END
        ) { picked, _ ->
            when (picked.id) {
                "ungroup" -> onMutateProject { p -> MultiSelectAndArtboardMath.ungroupFolder(p, group.id) }
                "delete_all" -> confirmAndDeleteGroupContents(group)
            }
        }
    }

    item.btnLayerMenu.setOnClickListener { anchor ->
        val isGroup = (group.kind == LayerContainerKind.GROUP)
        val kindLabel = if (isGroup) "Group" else "Folder"
        val menuItems = buildList {
            if (descendantLayerIds.isNotEmpty()) {
                add(CompactDropdown.ActionItem("select_group", "Select $kindLabel Contents"))
                add(CompactDropdown.ActionItem("enter_group", "Edit Child Layers (Enter $kindLabel)"))
            }
            add(CompactDropdown.ActionItem("rename", "Rename $kindLabel"))
            add(
                CompactDropdown.ActionItem(
                    "ungroup",
                    if (isGroup) "Ungroup (Keep Layers)" else "Remove Folder (Keep Layers)"
                )
            )
            add(CompactDropdown.ActionItem("move_parent", "Move $kindLabel Into..."))
            if (descendantLayerIds.isNotEmpty()) {
                add(CompactDropdown.ActionItem("forward", "Move $kindLabel to Front"))
                add(CompactDropdown.ActionItem("backward", "Move $kindLabel to Back"))
            }
            add(CompactDropdown.ActionItem("delete_all", "Delete $kindLabel & Contents"))
        }
        CompactDropdown.showActionMenu(
            context = context,
            anchor = anchor,
            items = menuItems,
            align = CompactDropdown.PopupAlign.END
        ) { picked, _ ->
            when (picked.id) {
                "select_group" -> onSelectLayerGroup(group.id)
                "enter_group" -> {
                    onEnterLayerGroup(group.id)
                    onUpdateProjectLive(
                        getProject().copy(
                            layerGroups = getProject().layerGroups.map {
                                if (it.id == group.id) it.copy(expanded = true) else it
                            }
                        )
                    )
                    refresh()
                    Toast.makeText(context, "Entered \"${group.name}\" — tap child layers on canvas", Toast.LENGTH_SHORT).show()
                }
                "rename" -> {
                    showNamePromptDialog("Rename $kindLabel", group.name, "$kindLabel name") { newName, _ ->
                        onMutateProject { p ->
                            p.copy(layerGroups = p.layerGroups.map {
                                if (it.id == group.id) it.copy(name = newName) else it
                            })
                        }
                    }
                }
                "ungroup" -> {
                    onMutateProject { p -> MultiSelectAndArtboardMath.ungroupFolder(p, group.id) }
                }
                "move_parent" -> {
                    val excluded = getProject().descendantGroupIds(group.id)
                    showTargetFolderPicker(
                        anchor = anchor,
                        title = "Move Folder Into...",
                        excludeGroupIds = excluded,
                        includeRoot = group.parentGroupId != null
                    ) { targetParent ->
                        onMutateProject { p ->
                            MultiSelectAndArtboardMath.moveGroupToParent(p, group.id, targetParent)
                        }
                    }
                }
                "forward" -> moveGroupZOrder(group.id, bringForward = true)
                "backward" -> moveGroupZOrder(group.id, bringForward = false)
                "delete_all" -> confirmAndDeleteGroupContents(group)
            }
        }
    }
}

@SuppressLint("ClickableViewAccessibility")
internal fun LayersDrawerController.bindLayerRowImpl(
            holder: LayersDrawerController.LayerViewHolder,
            node: LayerDrawerNode.LayerNode,
            item: ItemLayerBinding,
            bg: GradientDrawable,
            project: ProjectState,
            dark: Boolean
        ) {
    val layer = node.layer
    val selectedId = getSelectedId()
    val canvasMulti = getSelectedGroupLayerIds()
    val isChecked = layer.id in checkedIds
    val isHighlighted = if (multiSelectMode) {
        isChecked
    } else {
        layer.id == selectedId || layer.id in canvasMulti
    }

    item.ivFolderChevron.visibility = View.GONE
    when (node.groupLinkPos) {
        GroupTreePos.NONE -> {
            item.groupTreeRail.visibility = View.GONE
            item.layerSubText.visibility = View.GONE
        }
        else -> {
            item.groupTreeRail.visibility = View.VISIBLE
            val lineCol = if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.accentBlue(dark)
            item.groupTreeLineTop.setBackgroundColor(lineCol)
            item.groupTreeLineBot.setBackgroundColor(lineCol)
            item.groupTreeBranch.setBackgroundColor(lineCol)
            item.groupTreeLineTop.visibility = if (node.groupLinkPos == GroupTreePos.MIDDLE || node.groupLinkPos == GroupTreePos.BOTTOM) {
                View.VISIBLE
            } else View.INVISIBLE
            item.groupTreeLineBot.visibility = if (node.groupLinkPos == GroupTreePos.TOP || node.groupLinkPos == GroupTreePos.MIDDLE) {
                View.VISIBLE
            } else View.INVISIBLE
            item.groupTreeBranch.visibility = View.VISIBLE
            item.layerSubText.visibility = View.VISIBLE
            item.layerSubText.text = "Group • ${node.visualGroupName ?: "Group"}"
            item.layerSubText.setTextColor(ThemeManager.accentBlue(dark))
        }
    }

    item.layerName.text = when (layer) {
        is TextLayer -> layer.text.replace("\n", " ").ifBlank { "Text" }
        else -> layer.name
    }
    item.layerName.setTextColor(ThemeManager.textPrimary(dark))

    val layerSelFill = if (dark) Color.parseColor("#2A2E38") else Color.parseColor("#EAF1FB")
    val selStroke = ThemeManager.accentPrimary(dark)
    bg.setColor(if (isHighlighted) layerSelFill else ThemeManager.cardBg(dark))
    bg.setStroke(
        if (isHighlighted) dp(2).coerceAtLeast(2) else dp(1).coerceAtLeast(1),
        if (isHighlighted) selStroke else ThemeManager.borderColor(dark)
    )

    item.layerPreview.clearColorFilter()
    item.layerPreview.setBackgroundColor(android.graphics.Color.parseColor("#64748B"))
    item.layerPreview.setPadding(dp(2), dp(2), dp(2), dp(2))
    bindLayerThumbnail(item, layer)
    item.layerPreview.alpha = if (node.effectivelyHidden) 0.45f else 1f

    val isLinked = !layer.linkGroupId.isNullOrBlank()
    item.ivLayerLink.visibility = if (isLinked) View.VISIBLE else View.GONE
    if (isLinked) {
        item.ivLayerLink.setColorFilter(
            if (isHighlighted) ThemeManager.accentPrimary(dark) else ThemeManager.accentBlue(dark)
        )
    }

    item.dragHandle.setColorFilter(ThemeManager.iconInactive(dark))
    item.dragHandle.visibility = View.VISIBLE
    item.dragHandle.isClickable = false
    item.dragHandle.isFocusable = false
    item.dragHandle.setOnTouchListener(null)

    val showCheck = multiSelectMode && markToSelectEnabled
    item.layerCheck.visibility = if (showCheck) View.VISIBLE else View.GONE
    item.layerCheck.buttonTintList =
        android.content.res.ColorStateList.valueOf(ThemeManager.accentPrimary(dark))
    item.layerCheck.setOnCheckedChangeListener(null)
    item.layerCheck.isChecked = isChecked
    item.layerCheck.setOnCheckedChangeListener { _, checked ->
        if (!markToSelectEnabled) return@setOnCheckedChangeListener
        if (checked) checkedIds.add(layer.id) else checkedIds.remove(layer.id)
        syncMultiSelectUi()
        onMultiSelectChanged(LinkedHashSet(checkedIds))
        refresh()
    }

    val rowActionVis = if (showCheck) View.GONE else View.VISIBLE
    item.btnLayerHide.visibility = rowActionVis
    item.btnLayerLock.visibility = rowActionVis
    item.btnLayerMenu.visibility = rowActionVis
    item.btnLayerDelete.visibility = rowActionVis

    val effHidden = layer.hidden || node.effectivelyHidden
    val effLocked = layer.locked || node.effectivelyLocked
    item.btnLayerHide.setImageResource(if (effHidden) R.drawable.ic_eye_off else R.drawable.ic_eye)
    item.btnLayerHide.setColorFilter(
        if (effHidden) ThemeManager.dangerColor(dark) else ThemeManager.textSecondary(dark)
    )
    item.btnLayerLock.setImageResource(if (effLocked) R.drawable.ic_lock else R.drawable.ic_unlock)
    item.btnLayerLock.setColorFilter(
        if (effLocked) ThemeManager.accentPrimary(dark) else ThemeManager.iconInactive(dark)
    )
    item.btnLayerMenu.setColorFilter(ThemeManager.textSecondary(dark))
    item.btnLayerDelete.setColorFilter(ThemeManager.dangerColor(dark))
    item.btnLayerHide.alpha = if (layer.hidden) 0.95f else if (node.effectivelyHidden) 0.72f else 1f
    item.btnLayerLock.alpha = if (layer.locked) 1f else if (node.effectivelyLocked) 0.8f else 0.78f

    item.root.setOnClickListener(null)
    item.root.setOnLongClickListener(null)
    item.root.setOnTouchListener(null)
    item.root.isLongClickable = false

    item.btnLayerHide.setOnClickListener {
        val willHide = !layer.hidden
        onMutateProject { p ->
            p.copy(layers = p.layers.map {
                if (it.id == layer.id) it.copyBase(hidden = willHide) else it
            })
        }
        if (willHide) {
            deselectLayerIds(setOf(layer.id))
        }
    }

    item.btnLayerLock.setOnClickListener {
        val willLock = !layer.locked
        onMutateProject { p ->
            p.copy(layers = p.layers.map {
                if (it.id == layer.id) it.copyBase(locked = willLock) else it
            })
        }
        if (willLock) {
            deselectLayerIds(setOf(layer.id))
        }
    }

    item.btnLayerMenu.setOnClickListener { anchor ->
        val hasFolders = project.layerGroups.any { it.kind == LayerContainerKind.FOLDER }
        val menuItems = buildList {
            if (node.visualGroupId != null) {
                add(CompactDropdown.ActionItem("ungroup_inline", "Ungroup \"${node.visualGroupName ?: "Group"}\""))
                add(CompactDropdown.ActionItem("select_inline_group", "Select Linked Group"))
            }
            if (hasFolders) {
                add(CompactDropdown.ActionItem("move_folder", "Move to Folder..."))
            }
            if (layer.groupId != null) {
                add(CompactDropdown.ActionItem("extract", "Extract to Root"))
            }
            add(CompactDropdown.ActionItem("new_folder", "New Folder with Layer"))
            add(CompactDropdown.ActionItem("duplicate", "Duplicate"))
            add(CompactDropdown.ActionItem("front", "Bring to Front"))
            add(CompactDropdown.ActionItem("back", "Send to Back"))
        }
        CompactDropdown.showActionMenu(
            context = context,
            anchor = anchor,
            items = menuItems,
            align = CompactDropdown.PopupAlign.END
        ) { picked, _ ->
            when (picked.id) {
                "ungroup_inline" -> {
                    node.visualGroupId?.let { gid ->
                        onMutateProject { p -> MultiSelectAndArtboardMath.ungroupFolder(p, gid) }
                    }
                }
                "select_inline_group" -> {
                    node.visualGroupId?.let { gid -> onSelectLayerGroup(gid) }
                }
                "move_folder" -> {
                    showTargetFolderPicker(
                        anchor = anchor,
                        title = "Move Layer to Folder...",
                        excludeGroupIds = emptySet(),
                        includeRoot = layer.groupId != null
                    ) { targetGroup ->
                        onMutateProject { p ->
                            MultiSelectAndArtboardMath.moveLayersToGroup(p, setOf(layer.id), targetGroup)
                        }
                    }
                }
                "extract" -> {
                    onMutateProject { p ->
                        MultiSelectAndArtboardMath.moveLayersToGroup(p, setOf(layer.id), null)
                    }
                }
                "new_folder" -> {
                    showNamePromptDialog(
                        title = "New Folder",
                        initialValue = "Folder ${getProject().layerGroups.count { it.kind == LayerContainerKind.FOLDER } + 1}",
                        hint = "Folder name"
                    ) { name, _ ->
                        val grpId = "fld_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
                        onMutateProject { p ->
                            MultiSelectAndArtboardMath.groupLayers(p, setOf(layer.id), grpId, name, kind = LayerContainerKind.FOLDER)
                        }
                    }
                }
                "duplicate" -> {
                    if (!isDestroyed && !isDragging) {
                        val sourceId = layer.id
                        var createdCloneId: String? = null
                        runCoalescedRefresh {
                            onMutateProject { p ->
                                val freshSrc = p.layers.firstOrNull { it.id == sourceId } ?: return@onMutateProject p
                                val existingIds = p.layers.mapTo(HashSet(p.layers.size + 1)) { it.id }
                                val cloneId = allocateUniqueId("copy", existingIds, System.currentTimeMillis())
                                createdCloneId = cloneId
                                val ws = MultiSelectAndArtboardMath.computeWorkspaceBounds(p)
                                val clone = LayerCopyHelper.duplicateAsUnlocked(
                                    source = freshSrc,
                                    newId = cloneId,
                                    offsetX = 32f,
                                    offsetY = 32f,
                                    maxCenterX = ws.right,
                                    maxCenterY = ws.bottom
                                )
                                p.copy(layers = p.layers + clone)
                            }
                            createdCloneId?.let { cid ->
                                onSelectLayer(cid)
                                deferredRefreshNeeded = true
                            }
                        }
                    }
                }
                "front" -> {
                    onMutateProject { p ->
                        val t = p.layers.firstOrNull { it.id == layer.id } ?: return@onMutateProject p
                        p.copy(layers = p.layers.filterNot { it.id == layer.id } + t)
                    }
                }
                "back" -> {
                    onMutateProject { p ->
                        val t = p.layers.firstOrNull { it.id == layer.id } ?: return@onMutateProject p
                        p.copy(layers = listOf(t) + p.layers.filterNot { it.id == layer.id })
                    }
                }
            }
        }
    }

    item.btnLayerDelete.setOnClickListener {
        confirmAndDeleteLayers(setOf(layer.id))
    }
}
