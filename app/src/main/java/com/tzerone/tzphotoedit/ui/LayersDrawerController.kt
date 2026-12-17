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

class LayersDrawerController(
    internal val context: Context,
    internal val binding: ActivityMainBinding,
    internal val getProject: () -> ProjectState,
    internal val getSelectedId: () -> String?,
    internal val onSelectLayer: (String?) -> Unit,
    internal val onMutateProject: ((ProjectState) -> ProjectState) -> Unit,
    internal val onUpdateProjectLive: (ProjectState) -> Unit,
    internal val onPushHistory: (ProjectState) -> Unit,
    internal val onMultiSelectChanged: (Set<String>) -> Unit = {},
    internal val onLaunchShapeBuilder: ((List<CanvasLayer>) -> Unit)? = null,
    internal val onSelectLayerGroup: (String) -> Unit = {},
    internal val onEnterLayerGroup: (String?) -> Unit = {},
    internal val getSelectedGroupLayerIds: () -> Set<String> = { emptySet() }
) {
    internal var multiSelectMode = false
    internal val checkedIds = LinkedHashSet<String>()
    internal val previewCache = object : LruCache<String, Bitmap>(48) {}
    internal val copySeq = AtomicInteger(0)

    internal var isDragging = false
    internal var projectBeforeDrag: ProjectState? = null
    internal var dragStartPos = -1
    internal var draggedLayerId: String? = null
    internal var activeDragHolder: RecyclerView.ViewHolder? = null
    internal val mergeExecutor = Executors.newSingleThreadExecutor()
    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val inFlightThumbKeys = Collections.synchronizedSet(HashSet<String>())
    @Volatile
    internal var thumbEpoch = 0
    @Volatile
    internal var prewarmGen = 0
    @Volatile
    internal var isMerging = false
    @Volatile
    internal var isDestroyed = false
    internal var markToSelectEnabled = true
    internal var suppressRefreshDepth = 0
    internal var deferredRefreshNeeded = false
    internal var activeToast: Toast? = null
    internal lateinit var adapter: LayerAdapter
    internal val isAdapterInitialized: Boolean get() = ::adapter.isInitialized
    private lateinit var itemTouchHelper: ItemTouchHelper
    private lateinit var reorderTouchHelper: SmoothReorderTouchHelper
    var onDrawerVisibilityChanged: ((Boolean) -> Unit)? = null

    internal fun showSingleToast(msg: String) {
        if (isDestroyed) return
        activeToast?.cancel()
        activeToast = Toast.makeText(context, msg, Toast.LENGTH_SHORT).also { it.show() }
    }

    internal inline fun runCoalescedRefresh(block: () -> Unit) {
        suppressRefreshDepth++
        try {
            block()
        } finally {
            suppressRefreshDepth = (suppressRefreshDepth - 1).coerceAtLeast(0)
            if (suppressRefreshDepth == 0 && deferredRefreshNeeded) {
                deferredRefreshNeeded = false
                refresh()
            }
        }
    }

    internal fun allocateUniqueId(prefix: String, existingIds: MutableSet<String>, baseTime: Long): String {
        var candidate: String
        do {
            candidate = "${prefix}_${baseTime}_${copySeq.incrementAndGet()}"
        } while (!existingIds.add(candidate))
        return candidate
    }

    internal fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

    internal fun draggableLayerCount(): Int = adapter.items.count { it is LayerDrawerNode.LayerNode }

    init {
        adapter = LayerAdapter()
        binding.layersRecycler.layoutManager = object : LinearLayoutManager(context) {
            override fun supportsPredictiveItemAnimations(): Boolean = false
            override fun onLayoutChildren(recycler: RecyclerView.Recycler?, state: RecyclerView.State?) {
                try {
                    super.onLayoutChildren(recycler, state)
                } catch (_: IndexOutOfBoundsException) {
                    // Guard against transient RecyclerView inconsistency during rapid drag/batch updates.
                }
            }
        }
        binding.layersRecycler.adapter = adapter
        binding.layersRecycler.setHasFixedSize(false)
        binding.layersRecycler.setItemViewCacheSize(20)
        binding.layersDrawer.clipChildren = true
        binding.layersDrawer.clipToPadding = false
        binding.layersRecycler.clipChildren = true
        binding.layersRecycler.clipToPadding = false
        binding.layersRecycler.setPadding(dp(12), dp(8), dp(12), dp(8))
        binding.layersRecycler.overScrollMode = View.OVER_SCROLL_NEVER
        (binding.layersRecycler.itemAnimator as? SimpleItemAnimator)?.apply {
            supportsChangeAnimations = false
            addDuration = 0L
            removeDuration = 0L
            changeDuration = 0L
        }
        binding.layersRecycler.itemAnimator?.moveDuration = 110L

        val touchCallback = object : ItemTouchHelper.SimpleCallback(
            ItemTouchHelper.UP or ItemTouchHelper.DOWN,
            0
        ) {
            private fun restoreIdleRowVisuals(viewHolder: RecyclerView.ViewHolder) {
                val v = viewHolder.itemView
                v.animate().cancel()
                v.scaleX = 1f
                v.scaleY = 1f
                v.translationX = 0f
                v.translationY = 0f
                v.translationZ = 0f
                v.elevation = 0f
                v.alpha = 1f
                v.isPressed = false
                v.jumpDrawablesToCurrentState()
                adapter.restoreRowVisualState(viewHolder)
            }

            override fun isLongPressDragEnabled(): Boolean = false

            override fun isItemViewSwipeEnabled(): Boolean = false

            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int {
                val pos = viewHolder.bindingAdapterPosition
                val node = adapter.items.getOrNull(pos) ?: return makeMovementFlags(0, 0)
                if (node !is LayerDrawerNode.LayerNode || draggableLayerCount() <= 1) {
                    return makeMovementFlags(0, 0)
                }
                return makeMovementFlags(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0)
            }

            override fun canDropOver(
                recyclerView: RecyclerView,
                current: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val to = target.bindingAdapterPosition
                return to in adapter.items.indices
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION || from == to) {
                    return false
                }
                if (adapter.items.getOrNull(from) !is LayerDrawerNode.LayerNode) return false
                adapter.moveItem(from, to)
                return true
            }

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit

            override fun interpolateOutOfBoundsScroll(
                recyclerView: RecyclerView,
                viewSize: Int,
                viewSizeOutOfBounds: Int,
                totalSize: Int,
                msSinceStartScroll: Long
            ): Int {
                val dir = if (viewSizeOutOfBounds > 0) 1 else -1
                if (!recyclerView.canScrollVertically(dir)) return 0
                return super.interpolateOutOfBoundsScroll(
                    recyclerView,
                    viewSize,
                    viewSizeOutOfBounds,
                    totalSize,
                    msSinceStartScroll
                )
            }

            override fun onChildDraw(
                c: android.graphics.Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val pos = viewHolder.bindingAdapterPosition
                val lastIdx = adapter.items.lastIndex
                val atTopBoundary = pos == 0 && !recyclerView.canScrollVertically(-1)
                val atBottomBoundary = pos == lastIdx && lastIdx >= 0 && !recyclerView.canScrollVertically(1)
                if (!isCurrentlyActive) {
                    val safeDy = when {
                        atTopBoundary && dY < 0f -> 0f
                        atBottomBoundary && dY > 0f -> 0f
                        else -> dY
                    }
                    super.onChildDraw(c, recyclerView, viewHolder, 0f, safeDy, actionState, false)
                    return
                }
                val itemView = viewHolder.itemView
                val firstChild = if (recyclerView.childCount > 0) recyclerView.getChildAt(0) else null
                val topBound = if (!recyclerView.canScrollVertically(-1) && firstChild != null && firstChild !== itemView) {
                    maxOf(recyclerView.paddingTop.toFloat(), firstChild.top.toFloat())
                } else {
                    recyclerView.paddingTop.toFloat()
                }
                val lastChild = if (recyclerView.childCount > 0) {
                    recyclerView.getChildAt(recyclerView.childCount - 1)
                } else null
                val bottomBound = if (!recyclerView.canScrollVertically(1) && lastChild != null && lastChild !== itemView) {
                    min((recyclerView.height - recyclerView.paddingBottom).toFloat(), lastChild.bottom.toFloat())
                } else {
                    (recyclerView.height - recyclerView.paddingBottom).toFloat()
                }
                var clampedDy = SmoothReorderTouchHelper.computeClampedDragDy(
                    itemTop = itemView.top,
                    itemBottom = itemView.bottom,
                    requestedDy = dY,
                    topBound = topBound,
                    bottomBound = bottomBound
                )
                if (atTopBoundary && clampedDy < 0f) clampedDy = 0f
                if (atBottomBoundary && clampedDy > 0f) clampedDy = 0f
                super.onChildDraw(c, recyclerView, viewHolder, 0f, clampedDy, actionState, true)
            }

            override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                super.onSelectedChanged(viewHolder, actionState)
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG && viewHolder != null) {
                    activeDragHolder?.let { prev ->
                        if (prev !== viewHolder) restoreIdleRowVisuals(prev)
                    }
                    activeDragHolder = viewHolder
                    val pos = viewHolder.bindingAdapterPosition
                    if (!isDragging) {
                        isDragging = true
                        projectBeforeDrag = getProject()
                        dragStartPos = pos
                        draggedLayerId = (adapter.items.getOrNull(pos) as? LayerDrawerNode.LayerNode)?.layer?.id
                    }
                    val v = viewHolder.itemView
                    val dark = ThemeManager.isDark(context)
                    v.animate().cancel()
                    v.isPressed = false
                    v.jumpDrawablesToCurrentState()
                    v.elevation = dp(4).toFloat()
                    (v.background as? GradientDrawable)?.let { bg ->
                        val layerSelFill = if (dark) Color.parseColor("#2A2E38") else Color.parseColor("#EAF1FB")
                        bg.setColor(layerSelFill)
                        bg.setStroke(dp(2).coerceAtLeast(2), ThemeManager.accentPrimary(dark))
                    }
                    v.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationZ(dp(2).toFloat())
                        .alpha(0.98f)
                        .setDuration(75L)
                        .start()
                } else if (actionState == ItemTouchHelper.ACTION_STATE_IDLE) {
                    binding.layersRecycler.parent?.requestDisallowInterceptTouchEvent(false)
                    activeDragHolder?.let { restoreIdleRowVisuals(it) }
                    activeDragHolder = null
                }
            }

            override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                super.clearView(recyclerView, viewHolder)
                binding.layersRecycler.parent?.requestDisallowInterceptTouchEvent(false)
                restoreIdleRowVisuals(viewHolder)
                if (activeDragHolder === viewHolder) {
                    activeDragHolder = null
                }
                if (isDragging) {
                    isDragging = false
                    val before = projectBeforeDrag
                    val startPos = dragStartPos
                    val movedId = draggedLayerId
                    projectBeforeDrag = null
                    dragStartPos = -1
                    draggedLayerId = null
                    val finalPos = viewHolder.bindingAdapterPosition.takeIf { it != RecyclerView.NO_POSITION }
                        ?: adapter.items.indexOfFirst { it is LayerDrawerNode.LayerNode && it.layer.id == movedId }
                    if (before != null && movedId != null && startPos >= 0 && finalPos >= 0 && startPos != finalPos) {
                        val reordered = MultiSelectAndArtboardMath.pruneEmptyFolders(
                            applyDragReorderToProject(before, movedId, startPos, finalPos)
                        )
                        if (reordered.layers != before.layers || reordered.layerGroups != before.layerGroups) {
                            onPushHistory(before)
                            onUpdateProjectLive(reordered)
                            val movedLayer = reordered.layers.firstOrNull { it.id == movedId }
                            onEnterLayerGroup(movedLayer?.groupId)
                        }
                    }
                    binding.layersRecycler.post {
                        if (!isDestroyed && !isDragging) refresh()
                    }
                }
            }
        }
        binding.layersRecycler.overScrollMode = View.OVER_SCROLL_NEVER
        itemTouchHelper = ItemTouchHelper(touchCallback)
        itemTouchHelper.attachToRecyclerView(binding.layersRecycler)

        reorderTouchHelper = SmoothReorderTouchHelper(
            context = context,
            recyclerView = binding.layersRecycler,
            itemTouchHelper = itemTouchHelper,
            holdDelayMs = 500L,
            canDrag = { vh ->
                val pos = vh.bindingAdapterPosition
                adapter.items.getOrNull(pos) is LayerDrawerNode.LayerNode && draggableLayerCount() > 1
            },
            getDragHandleView = { vh -> (vh as? LayerViewHolder)?.itemBinding?.dragHandle },
            isTouchOnExcludedChild = { vh, e ->
                val item = (vh as? LayerViewHolder)?.itemBinding ?: return@SmoothReorderTouchHelper false
                val row = item.root
                if (multiSelectMode && markToSelectEnabled) {
                    return@SmoothReorderTouchHelper SmoothReorderTouchHelper.isPointInsideDescendant(row, item.ivFolderChevron, e.x, e.y) ||
                        SmoothReorderTouchHelper.isPointInsideDescendant(row, item.layerCheck, e.x, e.y)
                }
                SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerHide, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerLock, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerMenu, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.btnLayerDelete, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.ivFolderChevron, e.x, e.y) ||
                    SmoothReorderTouchHelper.isPointInsideDescendant(row, item.layerCheck, e.x, e.y)
            },
            onSingleTap = { vh ->
                val pos = vh.bindingAdapterPosition
                when (val node = adapter.items.getOrNull(pos)) {
                    is LayerDrawerNode.GroupNode -> {
                        val ids = getProject().collectLayerIdsInGroup(node.group.id)
                        if (multiSelectMode && markToSelectEnabled) {
                            if (ids.isNotEmpty()) {
                                if (ids.all { it in checkedIds }) {
                                    checkedIds.removeAll(ids)
                                } else {
                                    checkedIds.addAll(ids)
                                }
                                syncMultiSelectUi()
                                onMultiSelectChanged(LinkedHashSet(checkedIds))
                                refresh()
                            } else {
                                onUpdateProjectLive(
                                    getProject().copy(
                                        layerGroups = getProject().layerGroups.map {
                                            if (it.id == node.group.id) it.copy(expanded = !it.expanded) else it
                                        }
                                    )
                                )
                                refresh()
                            }
                        } else if (ids.isNotEmpty()) {
                            onSelectLayerGroup(node.group.id)
                        } else {
                            onUpdateProjectLive(
                                getProject().copy(
                                    layerGroups = getProject().layerGroups.map {
                                        if (it.id == node.group.id) it.copy(expanded = !it.expanded) else it
                                    }
                                )
                            )
                            refresh()
                        }
                    }
                    is LayerDrawerNode.LayerNode -> {
                        if (multiSelectMode && markToSelectEnabled) {
                            if (!checkedIds.add(node.layer.id)) {
                                checkedIds.remove(node.layer.id)
                            }
                            syncMultiSelectUi()
                            onMultiSelectChanged(LinkedHashSet(checkedIds))
                            refresh()
                        } else {
                            onEnterLayerGroup(node.layer.groupId)
                            onSelectLayer(node.layer.id)
                        }
                    }
                    null -> Unit
                }
            },
            onDoubleTap = { vh ->
                if (!markToSelectEnabled) return@SmoothReorderTouchHelper
                val pos = vh.bindingAdapterPosition
                when (val node = adapter.items.getOrNull(pos)) {
                    is LayerDrawerNode.GroupNode -> {
                        val ids = getProject().collectLayerIdsInGroup(node.group.id)
                        if (ids.isEmpty()) return@SmoothReorderTouchHelper
                        if (!multiSelectMode) {
                            enterMultiSelectMode(initialLayerId = null)
                            checkedIds.clear()
                            checkedIds.addAll(ids)
                        } else if (ids.all { it in checkedIds }) {
                            checkedIds.removeAll(ids)
                        } else {
                            checkedIds.addAll(ids)
                        }
                        syncMultiSelectUi()
                        onMultiSelectChanged(LinkedHashSet(checkedIds))
                        refresh()
                    }
                    is LayerDrawerNode.LayerNode -> {
                        if (!multiSelectMode) {
                            enterMultiSelectMode(initialLayerId = node.layer.id)
                        } else {
                            if (!checkedIds.add(node.layer.id)) {
                                checkedIds.remove(node.layer.id)
                            }
                            syncMultiSelectUi()
                            onMultiSelectChanged(LinkedHashSet(checkedIds))
                            refresh()
                        }
                    }
                    null -> Unit
                }
            }
        ).also { it.attach() }

        setupLayerFooterListeners()
    }

    internal fun findSingleActiveContainerGroup(
        project: ProjectState,
        targetIds: Set<String>
    ): LayerGroup? = findSingleActiveContainerGroupImpl(project, targetIds)
    internal fun resolveFooterTargetIds(project: ProjectState = getProject()): Set<String> = resolveFooterTargetIdsImpl(project)
    internal fun confirmAndDeleteLayers(targetIds: Set<String>) = confirmAndDeleteLayersImpl(targetIds)
    internal fun confirmAndDeleteGroupContents(group: LayerGroup) = confirmAndDeleteGroupContentsImpl(group)
    internal fun computeDepthForGroup(project: ProjectState, groupId: String?): Int = computeDepthForGroupImpl(project, groupId)
    internal fun applyDragReorderToProject(
        cur: ProjectState,
        movedLayerId: String,
        fromPos: Int,
        toPos: Int
    ): ProjectState = applyDragReorderToProjectImpl(cur, movedLayerId, fromPos, toPos)
    internal fun handleNewFolderClick() = handleNewFolderClickImpl()
    internal fun showNamePromptDialog(
        title: String,
        initialValue: String,
        hint: String,
        includeSwitchLabel: String? = null,
        includeSwitchDefault: Boolean = false,
        onConfirm: (name: String, switchChecked: Boolean) -> Unit
    ) = showNamePromptDialogImpl(title, initialValue, hint, includeSwitchLabel, includeSwitchDefault, onConfirm)
    internal fun showTargetFolderPicker(
        anchor: View,
        title: String,
        excludeGroupIds: Set<String>,
        includeRoot: Boolean,
        onChosen: (String?) -> Unit
    ) = showTargetFolderPickerImpl(anchor, title, excludeGroupIds, includeRoot, onChosen)
    internal fun moveGroupZOrder(groupId: String, bringForward: Boolean) = moveGroupZOrderImpl(groupId, bringForward)
    internal fun applyBatchAlign(mode: Int, targetIds: Set<String>) = applyBatchAlignImpl(mode, targetIds)
    fun setMarkToSelectEnabled(enabled: Boolean) {
        if (markToSelectEnabled == enabled) return
        markToSelectEnabled = enabled
        if (!enabled && multiSelectMode) {
            exitMultiSelectMode(refreshList = false)
        }
        syncMultiSelectUi()
        refresh()
    }

    internal fun enterMultiSelectMode(initialLayerId: String?) = enterMultiSelectModeImpl(initialLayerId)
    internal fun exitMultiSelectMode(refreshList: Boolean = true) = exitMultiSelectModeImpl(refreshList)
    fun setExternalSelection(ids: Set<String>, refreshList: Boolean = true) = setExternalSelectionImpl(ids, refreshList)
    fun getCheckedLayerIds(): Set<String> = getCheckedLayerIdsImpl()
    internal fun syncMultiSelectUi() = syncMultiSelectUiImpl()
    fun destroy() {
        isDestroyed = true
        if (::reorderTouchHelper.isInitialized) {
            reorderTouchHelper.detach()
        }
        activeToast?.cancel()
        activeToast = null
        mainHandler.removeCallbacksAndMessages(null)
        inFlightThumbKeys.clear()
        mergeExecutor.shutdownNow()
        previewCache.evictAll()
    }

    fun isDrawerOpen(): Boolean = binding.layersDrawer.visibility == View.VISIBLE

    fun closeDrawer() {
        if (binding.layersDrawer.visibility == View.VISIBLE) {
            binding.layersDrawer.visibility = View.GONE
            onDrawerVisibilityChanged?.invoke(false)
            if (!multiSelectMode) {
                val proj = getProject()
                val selId = getSelectedId()
                if (selId != null) {
                    val gMap = proj.groupMap()
                    val selLayer = proj.layers.firstOrNull { it.id == selId }
                    if (selLayer == null ||
                        proj.isLayerEffectivelyHidden(selLayer, gMap) ||
                        proj.isLayerEffectivelyLocked(selLayer, gMap)
                    ) {
                        onSelectLayer(null)
                    }
                }
            }
        }
    }

    fun toggleDrawer() {
        val visible = binding.layersDrawer.visibility == View.VISIBLE
        if (visible) {
            closeDrawer()
        } else {
            binding.layersDrawer.visibility = View.VISIBLE
            onDrawerVisibilityChanged?.invoke(true)
            syncMultiSelectUi()
            refresh()
            binding.layersRecycler.post {
                if (!isDestroyed) {
                    scrollToSelectedLayer(smooth = false)
                    ensureVisibleThumbnailsBound()
                }
            }
        }
    }

    fun scrollToSelectedLayer(smooth: Boolean = false) {
        if (binding.layersDrawer.visibility != View.VISIBLE || isDragging) return
        val targetId = getSelectedId() ?: getSelectedGroupLayerIds().firstOrNull() ?: return
        val pos = adapter.items.indexOfFirst { it is LayerDrawerNode.LayerNode && it.layer.id == targetId }
        if (pos !in adapter.items.indices) return
        val lm = binding.layersRecycler.layoutManager as? LinearLayoutManager ?: return
        val rv = binding.layersRecycler
        val rvHeight = rv.height - rv.paddingTop - rv.paddingBottom
        if (!rv.isLaidOut || rvHeight <= 0) {
            rv.post {
                if (!isDestroyed && binding.layersDrawer.visibility == View.VISIBLE && !isDragging) {
                    scrollToSelectedLayer(smooth = smooth)
                }
            }
            return
        }

        val visibleTop = rv.paddingTop
        val visibleBottom = rv.height - rv.paddingBottom
        val existingChild = lm.findViewByPosition(pos)
        if (existingChild != null) {
            if (existingChild.top >= visibleTop && existingChild.bottom <= visibleBottom) {
                return
            }
            val currentOffset = rv.computeVerticalScrollOffset()
            val maxOffset = max(0, rv.computeVerticalScrollRange() - rv.computeVerticalScrollExtent())
            val delta = SmoothReorderTouchHelper.computeClampedVisibleDelta(
                childTop = existingChild.top,
                childBottom = existingChild.bottom,
                visibleTop = visibleTop,
                visibleBottom = visibleBottom,
                currentScrollOffset = currentOffset,
                maxScrollOffset = maxOffset,
                marginPx = dp(8)
            )
            if (delta != 0) {
                if (smooth) rv.smoothScrollBy(0, delta) else rv.scrollBy(0, delta)
            }
            return
        }

        val rowHeight = rv.getChildAt(0)?.height ?: dp(64)
        val targetOffset = SmoothReorderTouchHelper.computeBottomFlushOffset(
            rvHeight = rvHeight,
            rowHeight = rowHeight,
            pos = pos,
            itemCount = adapter.itemCount
        )
        val firstVis = lm.findFirstVisibleItemPosition().coerceAtLeast(0)
        if (smooth && abs(pos - firstVis) <= 14) {
            val scroller = object : LinearSmoothScroller(context) {
                override fun calculateDtToFit(
                    viewStart: Int,
                    viewEnd: Int,
                    boxStart: Int,
                    boxEnd: Int,
                    snapPreference: Int
                ): Int {
                    val desiredStart = boxStart + targetOffset
                    return desiredStart - viewStart
                }

                override fun calculateTimeForScrolling(dx: Int): Int {
                    return super.calculateTimeForScrolling(dx).coerceIn(60, 220)
                }
            }
            scroller.targetPosition = pos
            lm.startSmoothScroll(scroller)
        } else {
            lm.scrollToPositionWithOffset(pos, targetOffset)
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    fun refreshTheme() {
        syncMultiSelectUi()
        if (binding.layersDrawer.visibility == View.VISIBLE && !isDragging) {
            refresh()
        } else if (!isDestroyed) {
            if (binding.layersRecycler.isComputingLayout) {
                binding.layersRecycler.post {
                    if (!isDestroyed) adapter.notifyDataSetChanged()
                }
            } else {
                adapter.notifyDataSetChanged()
            }
        }
    }

    internal var pendingRefreshPosted = false

    fun refresh() {
        if (isDestroyed || binding.layersDrawer.visibility != View.VISIBLE || isDragging) return
        if (suppressRefreshDepth > 0) {
            deferredRefreshNeeded = true
            return
        }
        if (binding.layersRecycler.isComputingLayout || binding.layersRecycler.isInLayout) {
            if (!pendingRefreshPosted) {
                pendingRefreshPosted = true
                binding.layersRecycler.post {
                    pendingRefreshPosted = false
                    refresh()
                }
            }
            return
        }
        val project = getProject()
        // Prune stale checkedIds that no longer exist in the project
        if (checkedIds.isNotEmpty()) {
            val validIds = project.layers.mapTo(HashSet(project.layers.size)) { it.id }
            checkedIds.retainAll(validIds)
        }
        syncMultiSelectUi()
        val dark = ThemeManager.isDark(context)
        val rawNodes = MultiSelectAndArtboardMath.buildLayerDrawerNodes(project)
        val seenKeys = HashSet<String>(rawNodes.size)
        val nodes = rawNodes.filter { node ->
            val k = when (node) {
                is LayerDrawerNode.GroupNode -> "G:${node.group.id}"
                is LayerDrawerNode.LayerNode -> "L:${node.layer.id}"
            }
            seenKeys.add(k)
        }
        adapter.submitList(
            newList = nodes,
            selectedId = getSelectedId(),
            selectedGroupIdsSnapshot = getSelectedGroupLayerIds(),
            isMultiSelect = multiSelectMode,
            checkedSnapshot = checkedIds,
            dark = dark
        )
    }

    internal fun fileVersionSig(path: String?): String = fileVersionSigImpl(path)
    internal fun computeThumbKey(layer: CanvasLayer): String = computeThumbKeyImpl(layer)
    fun invalidateAllPreviews(clearCache: Boolean = true, refreshNow: Boolean = true) = invalidateAllPreviewsImpl(clearCache, refreshNow)
    fun prewarmThumbnails(project: ProjectState) = prewarmThumbnailsImpl(project)
    internal fun ensureVisibleThumbnailsBound() = ensureVisibleThumbnailsBoundImpl()
    internal fun hasUsableBitmap(item: ItemLayerBinding): Boolean = hasUsableBitmapImpl(item)
    internal fun applyReadyThumbnailToViewsAndAdapter(key: String, bmp: Bitmap) = applyReadyThumbnailToViewsAndAdapterImpl(key, bmp)
    internal fun bindLayerThumbnail(item: ItemLayerBinding, layer: CanvasLayer) = bindLayerThumbnailImpl(item, layer)

    inner class LayerViewHolder(val itemBinding: ItemLayerBinding) :
        RecyclerView.ViewHolder(itemBinding.root)

    inner class LayerAdapter : RecyclerView.Adapter<LayerViewHolder>() {
        val items = ArrayList<LayerDrawerNode>()
        private val stableIdMap = HashMap<String, Long>()
        private var nextStableId = 1L
        private var boundSelectedId: String? = null
        private var boundCanvasGroupIds: Set<String> = emptySet()
        private var boundMultiSelect: Boolean = false
        private var boundCheckedIds: Set<String> = emptySet()
        private var boundDark: Boolean? = null

        init {
            setHasStableIds(true)
        }

        internal fun nodeKey(node: LayerDrawerNode): String = when (node) {
            is LayerDrawerNode.GroupNode -> "G:${node.group.id}"
            is LayerDrawerNode.LayerNode -> "L:${node.layer.id}"
        }

        private val payloadSelectionStyle = "SELECTION_STYLE"
        private val payloadThumbReady = "THUMB_READY"

        fun notifyThumbReady(position: Int) {
            if (isDestroyed || position !in items.indices) return
            if (binding.layersRecycler.isComputingLayout || binding.layersRecycler.isInLayout) {
                binding.layersRecycler.post {
                    if (!isDestroyed && position in items.indices) {
                        notifyItemChanged(position, payloadThumbReady)
                    }
                }
            } else {
                notifyItemChanged(position, payloadThumbReady)
            }
        }

        override fun getItemId(position: Int): Long {
            val node = items.getOrNull(position) ?: return RecyclerView.NO_ID
            val key = nodeKey(node)
            return stableIdMap.getOrPut(key) { nextStableId++ }
        }

        @SuppressLint("NotifyDataSetChanged")
        fun submitList(
            newList: List<LayerDrawerNode>,
            selectedId: String?,
            selectedGroupIdsSnapshot: Set<String>,
            isMultiSelect: Boolean,
            checkedSnapshot: Set<String>,
            dark: Boolean
        ) {
            val oldItems = ArrayList(items)
            val oldSelectedId = boundSelectedId
            val oldCanvasGroupIds = boundCanvasGroupIds
            val oldMultiSelect = boundMultiSelect
            val oldCheckedIds = boundCheckedIds
            val oldDark = boundDark
            val nextCheckedCopy = HashSet(checkedSnapshot)
            val nextCanvasGroupCopy = HashSet(selectedGroupIdsSnapshot)

            val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize(): Int = oldItems.size
                override fun getNewListSize(): Int = newList.size

                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    return nodeKey(oldItems[oldItemPosition]) == nodeKey(newList[newItemPosition])
                }

                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    if (oldDark != dark || oldMultiSelect != isMultiSelect) return false
                    if (oldCanvasGroupIds != nextCanvasGroupCopy) return false
                    if (oldSelectedId != selectedId) return false
                    if (isMultiSelect && oldCheckedIds != nextCheckedCopy) return false
                    return oldItems[oldItemPosition] == newList[newItemPosition]
                }

                override fun getChangePayload(oldItemPosition: Int, newItemPosition: Int): Any? {
                    if (oldDark == dark && oldItems[oldItemPosition] == newList[newItemPosition]) {
                        return payloadSelectionStyle
                    }
                    return null
                }
            })

            items.clear()
            items.addAll(newList)
            boundSelectedId = selectedId
            boundCanvasGroupIds = nextCanvasGroupCopy
            boundMultiSelect = isMultiSelect
            boundCheckedIds = nextCheckedCopy
            boundDark = dark
            try {
                if (oldItems.size != newList.size) {
                    binding.layersRecycler.itemAnimator?.endAnimations()
                }
                diff.dispatchUpdatesTo(this)
            } catch (_: Exception) {
                if (!binding.layersRecycler.isComputingLayout) {
                    notifyDataSetChanged()
                } else {
                    binding.layersRecycler.post {
                        if (!isDestroyed) notifyDataSetChanged()
                    }
                }
            }
        }

        fun restoreRowVisualState(holder: RecyclerView.ViewHolder) {
            val vh = holder as? LayerViewHolder ?: return
            val pos = vh.bindingAdapterPosition
            val node = items.getOrNull(pos) ?: return
            applySelectionPayload(vh, node)
        }

        fun moveItem(from: Int, to: Int) {
            if (from !in items.indices || to !in items.indices || from == to) return
            if (binding.layersRecycler.isComputingLayout) return
            if (from < to) {
                for (i in from until to) {
                    Collections.swap(items, i, i + 1)
                }
            } else {
                for (i in from downTo to + 1) {
                    Collections.swap(items, i, i - 1)
                }
            }
            notifyItemMoved(from, to)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LayerViewHolder {
            val vb = ItemLayerBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return LayerViewHolder(vb)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: LayerViewHolder, position: Int, payloads: MutableList<Any>) {
            if (payloads.isNotEmpty() && payloads.all { it == payloadSelectionStyle || it == payloadThumbReady }) {
                val node = items.getOrNull(position) ?: return
                if (payloadThumbReady in payloads && node is LayerDrawerNode.LayerNode) {
                    holder.itemBinding.layerPreview.clearColorFilter()
                    holder.itemBinding.layerPreview.setBackgroundColor(android.graphics.Color.parseColor("#64748B"))
                    holder.itemBinding.layerPreview.setPadding(dp(2), dp(2), dp(2), dp(2))
                    bindLayerThumbnail(holder.itemBinding, node.layer)
                }
                if (payloadSelectionStyle in payloads) {
                    applySelectionPayload(holder, node)
                }
                return
            }
            super.onBindViewHolder(holder, position, payloads)
        }

        internal fun resetRootViewState(root: View) {
            root.animate().cancel()
            root.scaleX = 1f
            root.scaleY = 1f
            root.translationX = 0f
            root.translationY = 0f
            root.translationZ = 0f
            root.elevation = 0f
            root.alpha = 1f
            root.isPressed = false
            root.jumpDrawablesToCurrentState()
        }

        internal fun applySelectionPayload(holder: LayerViewHolder, node: LayerDrawerNode) = applySelectionPayloadImpl(holder, node)
        override fun onBindViewHolder(holder: LayerViewHolder, position: Int) {
            val node = items[position]
            val item = holder.itemBinding
            resetRootViewState(item.root)
            val dark = ThemeManager.isDark(context)
            val project = getProject()

            val indentPx = dp(6 + (node.depth.coerceAtMost(4) * 14))
            item.root.setPaddingRelative(indentPx, 0, dp(6), 0)

            val bg = (item.root.background as? GradientDrawable) ?: GradientDrawable().also {
                it.cornerRadius = dp(12).toFloat()
                item.root.background = it
            }
            bg.cornerRadius = dp(12).toFloat()

            when (node) {
                is LayerDrawerNode.GroupNode -> bindGroupRow(holder, node, item, bg, project, dark)
                is LayerDrawerNode.LayerNode -> bindLayerRow(holder, node, item, bg, project, dark)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        internal fun bindGroupRow(
            holder: LayerViewHolder,
            node: LayerDrawerNode.GroupNode,
            item: ItemLayerBinding,
            bg: GradientDrawable,
            project: ProjectState,
            dark: Boolean
        ) = bindGroupRowImpl(holder, node, item, bg, project, dark)
        internal fun bindLayerRow(
            holder: LayerViewHolder,
            node: LayerDrawerNode.LayerNode,
            item: ItemLayerBinding,
            bg: GradientDrawable,
            project: ProjectState,
            dark: Boolean
        ) = bindLayerRowImpl(holder, node, item, bg, project, dark)
    }
}
