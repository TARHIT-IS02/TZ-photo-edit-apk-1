package com.tzerone.tzphotoedit.engine

import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Coordinates background rendering, image decoding, and interactive-drag vs settled-resolution switching
 * so heavy 3D extrusions, blurs, embosses, and modal thumbnails never block the main UI thread.
 */
object RenderCacheManager {

    private val workerId = AtomicInteger(1)

    val renderExecutor: ExecutorService = Executors.newFixedThreadPool(
        Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
        ThreadFactory { r ->
            Thread(r, "tz-render-${workerId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
                uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, t ->
                    if (t is OutOfMemoryError) {
                        runCatching { PixelLabRenderer.trimMemoryCritical() }
                    }
                }
            }
        }
    )

    val ioExecutor: ExecutorService = Executors.newFixedThreadPool(
        2,
        ThreadFactory { r ->
            Thread(r, "tz-io-${workerId.getAndIncrement()}").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY - 1
                uncaughtExceptionHandler = Thread.UncaughtExceptionHandler { _, t ->
                    if (t is OutOfMemoryError) {
                        runCatching { PixelLabRenderer.trimMemoryCritical() }
                    }
                }
            }
        }
    )

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val inFlightKeys: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val slotGenerations = ConcurrentHashMap<String, AtomicLong>()
    private val frameListeners = CopyOnWriteArraySet<() -> Unit>()

    @Volatile
    var isInteractiveDrag: Boolean = false
        private set

    @Volatile
    var isViewportZooming: Boolean = false
        private set

    @Volatile
    private var settleRunnable: Runnable? = null
    @Volatile
    private var zoomSettleRunnable: Runnable? = null
    private val frameNotifyQueued = AtomicBoolean(false)

    fun setInteractiveDrag(active: Boolean, settleDelayMs: Long = 45L) {
        settleRunnable?.let { mainHandler.removeCallbacks(it) }
        settleRunnable = null
        if (active) {
            if (!isInteractiveDrag) {
                isInteractiveDrag = true
            }
        } else if (isInteractiveDrag) {
            // Short grace delay before firing final crisp settled pass so multi-slider drags & rapid zoom taps don't thrash
            val r = Runnable {
                isInteractiveDrag = false
                settleRunnable = null
                notifyAsyncFrameReady()
            }
            settleRunnable = r
            mainHandler.postDelayed(r, settleDelayMs.coerceIn(0L, 400L))
        }
    }

    fun setViewportZooming(active: Boolean, settleDelayMs: Long = 60L) {
        zoomSettleRunnable?.let { mainHandler.removeCallbacks(it) }
        zoomSettleRunnable = null
        if (active) {
            if (!isViewportZooming) {
                isViewportZooming = true
            }
        } else if (isViewportZooming) {
            val r = Runnable {
                isViewportZooming = false
                zoomSettleRunnable = null
                notifyAsyncFrameReady()
            }
            zoomSettleRunnable = r
            mainHandler.postDelayed(r, settleDelayMs.coerceIn(0L, 400L))
        }
    }

    fun endInteractiveDragImmediate() {
        settleRunnable?.let { mainHandler.removeCallbacks(it) }
        settleRunnable = null
        zoomSettleRunnable?.let { mainHandler.removeCallbacks(it) }
        zoomSettleRunnable = null
        val changed = isInteractiveDrag || isViewportZooming
        isInteractiveDrag = false
        isViewportZooming = false
        if (changed) {
            notifyAsyncFrameReady()
        }
    }

    fun addAsyncFrameListener(listener: () -> Unit) {
        frameListeners.add(listener)
    }

    fun removeAsyncFrameListener(listener: () -> Unit) {
        frameListeners.remove(listener)
    }

    fun notifyAsyncFrameReady() {
        if (!frameNotifyQueued.compareAndSet(false, true)) return
        mainHandler.post {
            frameNotifyQueued.set(false)
            for (l in frameListeners) {
                runCatching { l() }
            }
        }
    }

    fun isTaskInFlight(taskKey: String): Boolean = taskKey in inFlightKeys

    /**
     * Submits a deduplicated background render/decode task keyed by [taskKey].
     * Once complete, invokes [notifyAsyncFrameReady] if [invalidateOnDone] is true.
     */
    fun submitAsyncTask(
        taskKey: String,
        invalidateOnDone: Boolean = true,
        work: () -> Unit
    ) {
        if (!inFlightKeys.add(taskKey)) return
        runCatching {
            renderExecutor.execute {
                try {
                    work()
                } catch (_: OutOfMemoryError) {
                    PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {
                } finally {
                    inFlightKeys.remove(taskKey)
                    if (invalidateOnDone) {
                        notifyAsyncFrameReady()
                    }
                }
            }
        }.onFailure {
            inFlightKeys.remove(taskKey)
        }
    }

    /**
     * Latest-only conflating task launcher keyed by [slotKey].
     * Rapid calls increment the slot generation so superseded queued work exits immediately
     * before executing expensive CPU/GPU operations.
     */
    fun submitLatestTask(
        slotKey: String,
        executor: ExecutorService = renderExecutor,
        invalidateOnDone: Boolean = true,
        work: (isStale: () -> Boolean) -> Unit
    ): Long {
        val counter = slotGenerations.getOrPut(slotKey) { AtomicLong(0L) }
        val gen = counter.incrementAndGet()
        val staleCheck: () -> Boolean = { counter.get() != gen }
        runCatching {
            executor.execute {
                if (staleCheck()) return@execute
                try {
                    work(staleCheck)
                } catch (_: OutOfMemoryError) {
                    PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {
                } finally {
                    if (invalidateOnDone && !staleCheck()) {
                        notifyAsyncFrameReady()
                    }
                }
            }
        }
        return gen
    }

    fun cancelLatestTask(slotKey: String): Long {
        val counter = slotGenerations[slotKey] ?: return 0L
        return counter.incrementAndGet()
    }

    fun currentSlotGeneration(slotKey: String): Long = slotGenerations[slotKey]?.get() ?: 0L

    fun postMain(runnable: Runnable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run()
        } else {
            mainHandler.post(runnable)
        }
    }

    /**
     * Coalesces high-frequency slider/gesture updates so downstream callbacks run at most once
     * per display VSync frame (90-120Hz), with immediate flush on drag settle.
     */
    class VsyncCoalescer<T>(
        private val onEmit: (T) -> Unit
    ) {
        private var hasPending = false
        private var scheduled = false
        private var pendingValue: T? = null
        private val choreographer: Choreographer? = runCatching {
            if (Looper.myLooper() != null) Choreographer.getInstance() else null
        }.getOrNull()

        private val frameCallback = Choreographer.FrameCallback {
            scheduled = false
            flush()
        }

        fun post(value: T) {
            pendingValue = value
            hasPending = true
            val ch = choreographer
            if (ch == null) {
                flush()
                return
            }
            if (!scheduled) {
                scheduled = true
                ch.postFrameCallback(frameCallback)
            }
        }

        fun flush() {
            if (!hasPending) return
            @Suppress("UNCHECKED_CAST")
            val v = pendingValue as T
            hasPending = false
            pendingValue = null
            onEmit(v)
        }

        fun cancel() {
            hasPending = false
            pendingValue = null
            if (scheduled) {
                scheduled = false
                choreographer?.removeFrameCallback(frameCallback)
            }
        }
    }
}
