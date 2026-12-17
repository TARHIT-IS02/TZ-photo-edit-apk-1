package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Unified touch coordinator for smooth 120 FPS hold-and-drag reordering in RecyclerViews.
 *
 * Unlike child-view OnTouchListeners that mistakenly call `v.parent?.requestDisallowInterceptTouchEvent(true)`
 * (which disables intercept on the RecyclerView itself and forces a hold-wait-lift-then-move flow),
 * this listener observes pointer events at the RecyclerView level AFTER ItemTouchHelper has tracked
 * ACTION_DOWN, so calling `itemTouchHelper.startDrag(holder)` immediately engages continuous
 * same-gesture dragging with zero pointer lift required.
 */
class SmoothReorderTouchHelper(
    context: Context,
    private val recyclerView: RecyclerView,
    private val itemTouchHelper: ItemTouchHelper,
    private val holdDelayMs: Long = 500L,
    private val doubleTapTimeoutMs: Long = 240L,
    private val canDrag: (RecyclerView.ViewHolder) -> Boolean,
    private val getDragHandleView: (RecyclerView.ViewHolder) -> View? = { null },
    private val isTouchOnExcludedChild: (RecyclerView.ViewHolder, MotionEvent) -> Boolean = { _, _ -> false },
    private val onSingleTap: ((RecyclerView.ViewHolder) -> Unit)? = null,
    private val onDoubleTap: ((RecyclerView.ViewHolder) -> Unit)? = null
) : RecyclerView.OnItemTouchListener {

    private val handler = Handler(Looper.getMainLooper())
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop * 1.35f

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var downHolder: RecyclerView.ViewHolder? = null
    private var dragStarted = false
    private var movedOutOfSlop = false
    private var lastTapHolderPos = RecyclerView.NO_POSITION
    private var lastTapUpMs = 0L
    private var pendingHoldRunnable: Runnable? = null
    private var pendingSingleTapRunnable: Runnable? = null

    fun attach() {
        recyclerView.addOnItemTouchListener(this)
    }

    fun detach() {
        resetPendingInteractions()
        recyclerView.removeOnItemTouchListener(this)
    }

    fun resetPendingInteractions() {
        cancelHold()
        cancelPendingSingleTap()
        clearPressedVisuals(downHolder)
        downHolder = null
        dragStarted = false
        movedOutOfSlop = false
        activePointerId = MotionEvent.INVALID_POINTER_ID
        lastTapHolderPos = RecyclerView.NO_POSITION
        lastTapUpMs = 0L
        recyclerView.parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun cancelHold() {
        pendingHoldRunnable?.let { handler.removeCallbacks(it) }
        pendingHoldRunnable = null
    }

    private fun clearPressedVisuals(holder: RecyclerView.ViewHolder?) {
        val v = holder?.itemView ?: return
        v.isPressed = false
        v.jumpDrawablesToCurrentState()
    }

    override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelHold()
                clearPressedVisuals(downHolder)
                activePointerId = e.getPointerId(0)
                downX = e.x
                downY = e.y
                dragStarted = false
                movedOutOfSlop = false
                downHolder = null

                val child = rv.findChildViewUnder(e.x, e.y) ?: return false
                val vh = rv.getChildViewHolder(child) ?: return false
                if (isTouchOnExcludedChild(vh, e)) {
                    return false
                }
                downHolder = vh

                val draggable = canDrag(vh)
                if (draggable) {
                    val handleView = getDragHandleView(vh)
                    if (handleView != null && isPointInsideDescendant(vh.itemView, handleView, e.x, e.y)) {
                        dragStarted = true
                        cancelPendingSingleTap()
                        clearPressedVisuals(vh)
                        vh.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        rv.parent?.requestDisallowInterceptTouchEvent(true)
                        itemTouchHelper.startDrag(vh)
                        return false
                    }
                    val holdTask = Runnable {
                        val h = downHolder
                        if (!movedOutOfSlop && !dragStarted && h != null &&
                            h.bindingAdapterPosition != RecyclerView.NO_POSITION &&
                            canDrag(h)
                        ) {
                            dragStarted = true
                            cancelPendingSingleTap()
                            clearPressedVisuals(h)
                            h.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            rv.parent?.requestDisallowInterceptTouchEvent(true)
                            itemTouchHelper.startDrag(h)
                        }
                    }
                    pendingHoldRunnable = holdTask
                    handler.postDelayed(holdTask, holdDelayMs)
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                movedOutOfSlop = true
                cancelHold()
                cancelPendingSingleTap()
                clearPressedVisuals(downHolder)
            }

            MotionEvent.ACTION_MOVE -> {
                val pIdx = if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                    e.findPointerIndex(activePointerId)
                } else 0
                if (pIdx >= 0 && !dragStarted && !movedOutOfSlop) {
                    val dx = abs(e.getX(pIdx) - downX)
                    val dy = abs(e.getY(pIdx) - downY)
                    if (dx > touchSlop || dy > touchSlop) {
                        movedOutOfSlop = true
                        cancelHold()
                        cancelPendingSingleTap()
                        clearPressedVisuals(downHolder)
                    }
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val liftedIdx = e.actionIndex
                if (e.getPointerId(liftedIdx) == activePointerId) {
                    cancelHold()
                    clearPressedVisuals(downHolder)
                    rv.parent?.requestDisallowInterceptTouchEvent(false)
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
            }

            MotionEvent.ACTION_UP -> {
                cancelHold()
                rv.parent?.requestDisallowInterceptTouchEvent(false)
                val vh = downHolder
                clearPressedVisuals(vh)
                val wasTap = !dragStarted && !movedOutOfSlop && vh != null &&
                    vh.bindingAdapterPosition != RecyclerView.NO_POSITION
                downHolder = null
                activePointerId = MotionEvent.INVALID_POINTER_ID
                if (wasTap) {
                    handleTapUp(vh)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                cancelHold()
                cancelPendingSingleTap()
                rv.parent?.requestDisallowInterceptTouchEvent(false)
                clearPressedVisuals(downHolder)
                downHolder = null
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
        return false
    }

    override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) = Unit

    override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (disallowIntercept && !dragStarted) {
            cancelHold()
            clearPressedVisuals(downHolder)
        }
    }

    private var pendingSingleTapPos: Int = RecyclerView.NO_POSITION

    private fun cancelPendingSingleTap() {
        pendingSingleTapRunnable?.let { handler.removeCallbacks(it) }
        pendingSingleTapRunnable = null
        pendingSingleTapPos = RecyclerView.NO_POSITION
    }

    private fun handleTapUp(vh: RecyclerView.ViewHolder) {
        val singleCb = onSingleTap
        val doubleCb = onDoubleTap
        if (singleCb == null && doubleCb == null) return

        val pos = vh.bindingAdapterPosition
        if (pos == RecyclerView.NO_POSITION) return
        val now = android.os.SystemClock.uptimeMillis()

        if (doubleCb != null && lastTapHolderPos == pos && (now - lastTapUpMs) <= doubleTapTimeoutMs) {
            cancelPendingSingleTap()
            lastTapHolderPos = RecyclerView.NO_POSITION
            lastTapUpMs = 0L
            vh.itemView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            doubleCb(vh)
            return
        }

        if (pendingSingleTapRunnable != null && pendingSingleTapPos != pos) {
            val prevRunnable = pendingSingleTapRunnable
            cancelPendingSingleTap()
            prevRunnable?.run()
        }

        lastTapHolderPos = pos
        lastTapUpMs = now

        if (singleCb != null) {
            if (doubleCb == null) {
                singleCb(vh)
            } else {
                cancelPendingSingleTap()
                pendingSingleTapPos = pos
                val tapTask = Runnable {
                    pendingSingleTapRunnable = null
                    pendingSingleTapPos = RecyclerView.NO_POSITION
                    if (vh.bindingAdapterPosition != RecyclerView.NO_POSITION) {
                        singleCb(vh)
                    }
                }
                pendingSingleTapRunnable = tapTask
                handler.postDelayed(tapTask, doubleTapTimeoutMs)
            }
        }
    }

    companion object {
        fun isPointInsideDescendant(
            rowView: View,
            target: View,
            rvX: Float,
            rvY: Float
        ): Boolean {
            if (target.visibility != View.VISIBLE) return false
            val localX = rvX - rowView.left
            val localY = rvY - rowView.top
            var cur: View? = target
            var left = 0f
            var top = 0f
            while (cur != null && cur !== rowView) {
                left += cur.left + cur.translationX
                top += cur.top + cur.translationY
                val p = cur.parent
                cur = if (p is View) p else null
            }
            if (cur !== rowView) return false
            val slop = target.resources.displayMetrics.density * 6f
            return localX >= (left - slop) &&
                localX <= (left + target.width + slop) &&
                localY >= (top - slop) &&
                localY <= (top + target.height + slop)
        }

        /**
         * Clamps vertical drag displacement `dY` so the dragged row strictly respects
         * `[topBound, bottomBound]` without crossing above the top item / header or below the footer.
         */
        fun computeClampedDragDy(
            itemTop: Int,
            itemBottom: Int,
            requestedDy: Float,
            topBound: Float,
            bottomBound: Float
        ): Float {
            val minDy = topBound - itemTop
            val maxDy = max(minDy, bottomBound - itemBottom)
            return requestedDy.coerceIn(minDy, maxDy)
        }

        /**
         * Computes a bottom-flush-safe RecyclerView scroll offset for bringing item [pos] into view
         * so items near the bottom remain anchored naturally at the bottom rather than floating upward.
         */
        fun computeBottomFlushOffset(
            rvHeight: Int,
            rowHeight: Int,
            pos: Int,
            itemCount: Int
        ): Int {
            if (rvHeight <= 0 || itemCount <= 0) return 0
            val safeRowH = max(1, rowHeight)
            val centeredOffset = ((rvHeight - safeRowH) / 2).coerceAtLeast(0)
            val itemsAfterHeight = (itemCount - 1 - pos.coerceIn(0, itemCount - 1)) * safeRowH
            val bottomFlushOffset = (rvHeight - safeRowH - itemsAfterHeight).coerceAtLeast(0)
            return max(centeredOffset, bottomFlushOffset)
        }

        /**
         * Computes clamped visible delta Y for `smoothScrollBy` when a row child exists or is adjacent,
         * keeping scroll strictly within `[0 .. maxScrollOffset]` so trailing items stay flush at bottom.
         */
        fun computeClampedVisibleDelta(
            childTop: Int,
            childBottom: Int,
            visibleTop: Int,
            visibleBottom: Int,
            currentScrollOffset: Int,
            maxScrollOffset: Int,
            marginPx: Int = 8
        ): Int {
            if (childTop >= visibleTop && childBottom <= visibleBottom) return 0
            val rawDelta = when {
                childTop < visibleTop -> childTop - visibleTop - marginPx
                else -> childBottom - visibleBottom + marginPx
            }
            val safeMax = max(0, maxScrollOffset)
            val clampedTarget = (currentScrollOffset + rawDelta).coerceIn(0, safeMax)
            return (clampedTarget - currentScrollOffset).toFloat().roundToInt()
        }
    }
}
