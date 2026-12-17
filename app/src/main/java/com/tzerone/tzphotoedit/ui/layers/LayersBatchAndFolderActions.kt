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

internal fun LayersDrawerController.findSingleActiveContainerGroupImpl(
        project: ProjectState,
        targetIds: Set<String>
    ): LayerGroup? {
    if (targetIds.isEmpty()) return null
    val gMap = project.groupMap()
    val selectedLayers = project.layers.filter { it.id in targetIds }
    if (selectedLayers.isEmpty()) return null
    val distinctGroupIds = selectedLayers.map { it.groupId }.distinct()
    if (distinctGroupIds.size != 1) return null
    val gid = distinctGroupIds.first() ?: return null
    return gMap[gid]?.takeIf { it.kind == LayerContainerKind.GROUP }
}

internal fun LayersDrawerController.resolveFooterTargetIdsImpl(project: ProjectState = getProject()): Set<String> {
    val existingIds = project.layers.mapTo(HashSet()) { it.id }
    if (multiSelectMode && markToSelectEnabled) {
        checkedIds.retainAll(existingIds)
        return LinkedHashSet(checkedIds)
    }
    val groupSel = getSelectedGroupLayerIds().filterTo(LinkedHashSet()) { it in existingIds }
    if (groupSel.isNotEmpty()) return groupSel
    val singleId = getSelectedId()?.takeIf { it in existingIds }
    return if (singleId != null) setOf(singleId) else emptySet()
}

internal fun LayersDrawerController.confirmAndDeleteLayersImpl(targetIds: Set<String>) {
    val deleteSet = HashSet(targetIds)
    if (deleteSet.isEmpty()) return
    val proj = getProject()
    val matchingLayers = proj.layers.filter { it.id in deleteSet }
    if (matchingLayers.isEmpty()) return

    val performDelete = {
        val prevSelected = getSelectedId()
        onMutateProject { p ->
            MultiSelectAndArtboardMath.pruneEmptyFolders(
                p.copy(layers = p.layers.filterNot { it.id in deleteSet })
            )
        }
        checkedIds.removeAll(deleteSet)
        if (prevSelected != null && prevSelected in deleteSet) {
            onSelectLayer(null)
        }
        if (multiSelectMode && getProject().layers.isEmpty()) {
            exitMultiSelectMode()
        } else {
            if (multiSelectMode) {
                onMultiSelectChanged(LinkedHashSet(checkedIds))
            }
            syncMultiSelectUi()
            refresh()
        }
    }

    if (AppSettingsStore.get(context).confirmBeforeDeleteLayer) {
        val title = if (matchingLayers.size == 1) "Delete Layer" else "Delete Layers"
        val msg = if (matchingLayers.size == 1) {
            "Are you sure you want to delete \"${matchingLayers.first().name.ifBlank { "this layer" }}\"?"
        } else {
            "Are you sure you want to delete ${matchingLayers.size} selected layers?"
        }
        Dialogs.showConfirmDialog(context = context, title = title, message = msg) {
            performDelete()
        }
    } else {
        performDelete()
    }
}

internal fun LayersDrawerController.confirmAndDeleteGroupContentsImpl(group: LayerGroup) {
    val ids = getProject().collectLayerIdsInGroup(group.id)
    val performDelete = {
        val prevSelected = getSelectedId()
        onMutateProject { p ->
            MultiSelectAndArtboardMath.deleteGroup(p, group.id, deleteContents = true)
        }
        checkedIds.removeAll(ids)
        if (prevSelected != null && prevSelected in ids) {
            onSelectLayer(null)
        }
        if (multiSelectMode && getProject().layers.isEmpty()) {
            exitMultiSelectMode()
        } else {
            if (multiSelectMode) {
                onMultiSelectChanged(LinkedHashSet(checkedIds))
            }
            syncMultiSelectUi()
            refresh()
        }
    }

    if (AppSettingsStore.get(context).confirmBeforeDeleteLayer) {
        val countText = if (ids.isEmpty()) "empty folder" else "${ids.size} item(s)"
        Dialogs.showConfirmDialog(
            context = context,
            title = "Delete Folder",
            message = "Are you sure you want to delete \"${group.name}\" ($countText)?"
        ) {
            performDelete()
        }
    } else {
        performDelete()
    }
}

internal fun LayersDrawerController.computeDepthForGroupImpl(project: ProjectState, groupId: String?): Int {
    if (groupId == null) return 0
    val gMap = project.groupMap()
    var depth = 0
    var cur: String? = groupId
    val seen = HashSet<String>()
    while (cur != null && seen.add(cur)) {
        val g = gMap[cur] ?: break
        depth++
        cur = g.parentGroupId
    }
    return depth
}

internal fun LayersDrawerController.applyDragReorderToProjectImpl(
        cur: ProjectState,
        movedLayerId: String,
        fromPos: Int,
        toPos: Int
    ): ProjectState {
    val movedOrig = cur.layers.firstOrNull { it.id == movedLayerId } ?: return cur
    if (adapter.items.isEmpty()) return cur
    val safeToPos = toPos.coerceIn(0, adapter.items.lastIndex)
    val gMap = cur.groupMap()
    val above = adapter.items.getOrNull(safeToPos - 1)
    val below = adapter.items.getOrNull(safeToPos + 1)

    val targetGroupId: String? = when (above) {
        is LayerDrawerNode.GroupNode -> {
            if (above.group.expanded) above.group.id else above.group.parentGroupId
        }
        is LayerDrawerNode.LayerNode -> {
            val aboveGid = above.layer.groupId
            val aboveGrp = aboveGid?.let { gMap[it] }
            if (aboveGrp != null && aboveGrp.kind == LayerContainerKind.GROUP) {
                val belowSameGroup = (below as? LayerDrawerNode.LayerNode)?.layer?.groupId == aboveGid
                if (belowSameGroup) aboveGid else aboveGrp.parentGroupId
            } else {
                aboveGid
            }
        }
        null -> null
    }

    val updatedMoved = movedOrig.copyBase(groupId = targetGroupId)
    val remaining = cur.layers.filterNot { it.id == movedLayerId }.toMutableList()
    val zRemaining = HashMap<String, Int>(remaining.size)
    remaining.forEachIndexed { idx, l -> zRemaining[l.id] = idx }

    var nextBelowLayerId: String? = null
    for (i in (safeToPos + 1) until adapter.items.size) {
        val n = adapter.items[i]
        if (n is LayerDrawerNode.LayerNode && n.layer.id != movedLayerId) {
            nextBelowLayerId = n.layer.id
            break
        } else if (n is LayerDrawerNode.GroupNode && !n.group.expanded) {
            val ids = cur.collectLayerIdsInGroup(n.group.id)
            val maxChild = remaining.withIndex()
                .filter { it.value.id in ids }
                .maxByOrNull { it.index }
            if (maxChild != null) {
                nextBelowLayerId = maxChild.value.id
                break
            }
        }
    }

    var prevAboveLayerId: String? = null
    for (i in (safeToPos - 1) downTo 0) {
        val n = adapter.items[i]
        if (n is LayerDrawerNode.LayerNode && n.layer.id != movedLayerId) {
            prevAboveLayerId = n.layer.id
            break
        } else if (n is LayerDrawerNode.GroupNode && !n.group.expanded) {
            val ids = cur.collectLayerIdsInGroup(n.group.id)
            val minChild = remaining.withIndex()
                .filter { it.value.id in ids }
                .minByOrNull { it.index }
            if (minChild != null) {
                prevAboveLayerId = minChild.value.id
                break
            }
        }
    }

    val insertIdx = when {
        nextBelowLayerId != null -> {
            val idx = zRemaining[nextBelowLayerId]
            if (idx != null) (idx + 1).coerceIn(0, remaining.size) else remaining.size
        }
        prevAboveLayerId != null -> {
            val idx = zRemaining[prevAboveLayerId]
            idx?.coerceIn(0, remaining.size) ?: 0
        }
        toPos < fromPos -> remaining.size
        else -> 0
    }
    remaining.add(insertIdx, updatedMoved)
    return cur.copy(layers = remaining)
}

internal fun LayersDrawerController.handleNewFolderClickImpl() {
    val cur = getProject()
    if (cur.layers.isEmpty()) {
        Toast.makeText(context, "Add a layer before creating a folder", Toast.LENGTH_SHORT).show()
        return
    }
    val selectedMulti = if (multiSelectMode) LinkedHashSet(checkedIds) else LinkedHashSet(getSelectedGroupLayerIds())
    val singleSel = getSelectedId()
    val preselectedIds = when {
        selectedMulti.isNotEmpty() -> selectedMulti
        singleSel != null -> setOf(singleSel)
        else -> setOf(cur.layers.last().id)
    }
    val defaultName = "Folder ${cur.layerGroups.count { it.kind == LayerContainerKind.FOLDER } + 1}"
    showNamePromptDialog(
        title = "New Folder",
        initialValue = defaultName,
        hint = "Folder name",
        includeSwitchLabel = "Put ${preselectedIds.size} selected layer(s) inside",
        includeSwitchDefault = true
    ) { name, includeSelected ->
        val targetIds = if (includeSelected) preselectedIds else setOf(preselectedIds.first())
        val groupId = "fld_${System.currentTimeMillis()}_${copySeq.incrementAndGet()}"
        onMutateProject { p ->
            MultiSelectAndArtboardMath.groupLayers(p, targetIds, groupId, name, kind = LayerContainerKind.FOLDER)
        }
        if (multiSelectMode) {
            exitMultiSelectMode(refreshList = false)
        }
        onSelectLayerGroup(groupId)
        refresh()
    }
}

internal fun LayersDrawerController.showNamePromptDialogImpl(
        title: String,
        initialValue: String,
        hint: String,
        includeSwitchLabel: String? = null,
        includeSwitchDefault: Boolean = false,
        onConfirm: (name: String, switchChecked: Boolean) -> Unit
    ) {
    val dark = ThemeManager.isDark(context)
    val edit = EditText(context).apply {
        setText(initialValue)
        this.hint = hint
        isSingleLine = true
        setSelection(text.length)
        DialogUiHelpers.styleEditText(context, this, dark)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    var switchVal = includeSwitchDefault
    val bodyBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2), dp(4), dp(2), dp(4))
        addView(edit)
        if (!includeSwitchLabel.isNullOrBlank()) {
            val swRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(2))
                addView(TextView(context).apply {
                    text = includeSwitchLabel
                    textSize = 13f
                    setTextColor(ThemeManager.textPrimary(dark))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(8)
                    }
                })
                addView(TzStretchSwitch(context).apply {
                    applyTheme(dark)
                    setCheckedSilently(includeSwitchDefault)
                    onCheckedChangeListener = { _, checked -> switchVal = checked }
                })
            }
            addView(swRow)
        }
    }
    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = title,
        isNested = true,
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", ThemeManager.textSecondary(dark)) { d -> d.dismiss() },
            ThemeManager.PopupFooterAction("SAVE", ThemeManager.accentPrimary(dark)) { d ->
                val entered = edit.text?.toString()?.trim().orEmpty().ifBlank { initialValue }
                d.dismiss()
                onConfirm(entered, switchVal)
            }
        )
    ) { body, _ ->
        body.addView(bodyBox)
    }
    scaffold.dialog.show()
}

internal fun LayersDrawerController.showTargetFolderPickerImpl(
        anchor: View,
        title: String,
        excludeGroupIds: Set<String>,
        includeRoot: Boolean,
        onChosen: (String?) -> Unit
    ) {
    val proj = getProject()
    val items = ArrayList<CompactDropdown.ActionItem>()
    if (includeRoot) {
        items.add(CompactDropdown.ActionItem("__ROOT__", "Root (Outside Folders)"))
    }
    val nodes = MultiSelectAndArtboardMath.buildLayerDrawerNodes(
        proj.copy(layerGroups = proj.layerGroups.map { it.copy(expanded = true) })
    )
    for (n in nodes) {
        if (n is LayerDrawerNode.GroupNode &&
            n.group.kind == LayerContainerKind.FOLDER &&
            n.group.id !in excludeGroupIds
        ) {
            val prefix = if (n.depth > 0) "  ".repeat(n.depth) + "↳ " else ""
            items.add(CompactDropdown.ActionItem(n.group.id, "$prefix${n.group.name}"))
        }
    }
    if (items.isEmpty()) {
        Toast.makeText(context, "No other folders available", Toast.LENGTH_SHORT).show()
        return
    }
    CompactDropdown.showActionMenu(
        context = context,
        anchor = anchor,
        items = items,
        align = CompactDropdown.PopupAlign.END
    ) { picked, _ ->
        onChosen(if (picked.id == "__ROOT__") null else picked.id)
    }
}

internal fun LayersDrawerController.moveGroupZOrderImpl(groupId: String, bringForward: Boolean) {
    onMutateProject { proj ->
        val groupLayerIds = proj.collectLayerIdsInGroup(groupId)
        if (groupLayerIds.isEmpty()) return@onMutateProject proj
        val block = proj.layers.filter { it.id in groupLayerIds }
        val others = proj.layers.filterNot { it.id in groupLayerIds }
        val minIdx = proj.layers.indexOfFirst { it.id in groupLayerIds }
        val maxIdx = proj.layers.indexOfLast { it.id in groupLayerIds }
        val nextLayers = if (bringForward) {
            if (maxIdx >= proj.layers.lastIndex) proj.layers else others + block
        } else {
            if (minIdx <= 0) proj.layers else block + others
        }
        proj.copy(layers = nextLayers)
    }
}

internal fun LayersDrawerController.applyBatchAlignImpl(mode: Int, targetIds: Set<String>) {
    if (targetIds.isEmpty()) return
    onMutateProject { proj ->
        val targets = proj.layers.filter { it.id in targetIds }
        if (targets.isEmpty()) return@onMutateProject proj

        val minLeft: Float
        val maxRight: Float
        val minTop: Float
        val maxBottom: Float
        if (targets.size == 1) {
            val single = targets.first()
            val ab = proj.effectiveArtboards().firstOrNull {
                single.id in MultiSelectAndArtboardMath.findContainedLayerIds(it, listOf(single))
            } ?: proj.activeArtboard()
            minLeft = ab.x
            maxRight = ab.x + ab.width.toFloat()
            minTop = ab.y
            maxBottom = ab.y + ab.height.toFloat()
        } else {
            minLeft = targets.minOf { it.x - it.width / 2f }
            maxRight = targets.maxOf { it.x + it.width / 2f }
            minTop = targets.minOf { it.y - it.height / 2f }
            maxBottom = targets.maxOf { it.y + it.height / 2f }
        }
        val centerX = (minLeft + maxRight) / 2f
        val centerY = (minTop + maxBottom) / 2f

        proj.copy(layers = proj.layers.map { l ->
            if (l.id !in targetIds) l else {
                when (mode) {
                    1 -> l.copyBase(x = minLeft + l.width / 2f)
                    2 -> l.copyBase(x = centerX)
                    3 -> l.copyBase(x = maxRight - l.width / 2f)
                    4 -> l.copyBase(y = minTop + l.height / 2f)
                    5 -> l.copyBase(y = centerY)
                    6 -> l.copyBase(y = maxBottom - l.height / 2f)
                    else -> l
                }
            }
        })
    }
}

