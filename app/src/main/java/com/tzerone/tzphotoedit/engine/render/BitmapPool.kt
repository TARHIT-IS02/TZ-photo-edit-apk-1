package com.tzerone.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import java.util.ArrayDeque

/**
 * Thread-safe reusable Bitmap pool backed by Bitmap.reconfigure (API 19+) and BitmapFactory inBitmap.
 * Rejects immutable, recycled, or Config.HARDWARE bitmaps so pooled buffers are always safe for Canvas/pixel writes.
 */
object BitmapPool {

    private val maxHeapBytes = Runtime.getRuntime().maxMemory().coerceAtLeast(32L * 1024L * 1024L)
    private val maxPoolBytes: Long = (maxHeapBytes / 8L).coerceIn(8L * 1024L * 1024L, 48L * 1024L * 1024L)
    private const val MAX_ENTRIES_PER_BUCKET = 6
    private const val MAX_SINGLE_BITMAP_BYTES = 24 * 1024 * 1024 // avoid pinning huge 8K buffers forever

    private class PoolEntry(val bitmap: Bitmap, val byteCount: Int)

    private val lock = Any()
    private val buckets = HashMap<Bitmap.Config, ArrayDeque<PoolEntry>>(4)
    private var currentBytes: Long = 0L

    internal fun bytesPerPixel(config: Bitmap.Config): Int = when (config) {
        Bitmap.Config.ALPHA_8 -> 1
        Bitmap.Config.RGB_565, Bitmap.Config.ARGB_4444 -> 2
        Bitmap.Config.ARGB_8888 -> 4
        else -> 4
    }

    internal fun canUseForAllocation(candidate: Bitmap, reqW: Int, reqH: Int, reqConfig: Bitmap.Config): Boolean {
        if (candidate.isRecycled || !candidate.isMutable) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && candidate.config == Bitmap.Config.HARDWARE) return false
        val neededBytes = reqW.toLong() * reqH.toLong() * bytesPerPixel(reqConfig).toLong()
        return candidate.allocationByteCount.toLong() >= neededBytes
    }

    internal fun isPoolable(bmp: Bitmap?): Boolean {
        if (bmp == null || bmp.isRecycled || !bmp.isMutable) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bmp.config == Bitmap.Config.HARDWARE) return false
        val bytes = bmp.allocationByteCount
        return bytes in 1..MAX_SINGLE_BITMAP_BYTES
    }

    /**
     * Acquires a mutable Bitmap of exact [width] x [height] and [config], reusing a pooled allocation
     * via [Bitmap.reconfigure] whenever possible. Clears pixels when [eraseTransparent] is true.
     */
    fun acquire(
        width: Int,
        height: Int,
        config: Bitmap.Config = Bitmap.Config.ARGB_8888,
        eraseTransparent: Boolean = false
    ): Bitmap {
        val safeW = width.coerceAtLeast(1)
        val safeH = height.coerceAtLeast(1)
        val neededBytes = safeW.toLong() * safeH.toLong() * bytesPerPixel(config).toLong()

        val reused = takeReusableLocked(neededBytes, safeW, safeH, config)
        if (reused != null) {
            if (reused.width != safeW || reused.height != safeH || reused.config != config) {
                var reconfigured = false
                try {
                    reused.reconfigure(safeW, safeH, config)
                    reconfigured = true
                } catch (_: Throwable) {
                    if (!reused.isRecycled) reused.recycle()
                }
                if (!reconfigured) {
                    return createBitmapWithPoolRetry(safeW, safeH, config)
                }
            }
            if (eraseTransparent) {
                reused.eraseColor(0)
            }
            return reused
        }
        return createBitmapWithPoolRetry(safeW, safeH, config)
    }

    private fun createBitmapWithPoolRetry(w: Int, h: Int, config: Bitmap.Config): Bitmap {
        return try {
            Bitmap.createBitmap(w, h, config)
        } catch (_: OutOfMemoryError) {
            clear()
            Bitmap.createBitmap(w, h, config)
        }
    }

    /**
     * Finds a reusable mutable bitmap suitable for BitmapFactory.Options.inBitmap decoding.
     */
    fun acquireForDecode(rawW: Int, rawH: Int, sampleSize: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888): Bitmap? {
        if (rawW <= 0 || rawH <= 0) return null
        val s = sampleSize.coerceAtLeast(1)
        val targetW = ((rawW + s - 1) / s).coerceAtLeast(1)
        val targetH = ((rawH + s - 1) / s).coerceAtLeast(1)
        val neededBytes = targetW.toLong() * targetH.toLong() * bytesPerPixel(config).toLong()
        return takeReusableLocked(neededBytes, targetW, targetH, config)
    }

    private fun takeReusableLocked(neededBytes: Long, targetW: Int, targetH: Int, config: Bitmap.Config): Bitmap? {
        synchronized(lock) {
            // Search same-config bucket first, then ARGB_8888 fallback
            val candidateConfigs = if (config == Bitmap.Config.ARGB_8888) {
                arrayOf(Bitmap.Config.ARGB_8888)
            } else {
                arrayOf(config, Bitmap.Config.ARGB_8888)
            }
            for (cfg in candidateConfigs) {
                val q = buckets[cfg] ?: continue
                var bestEntry: PoolEntry? = null
                var bestBytes = Long.MAX_VALUE
                val iter = q.iterator()
                while (iter.hasNext()) {
                    val entry = iter.next()
                    val bmp = entry.bitmap
                    if (bmp.isRecycled) {
                        iter.remove()
                        currentBytes = (currentBytes - entry.byteCount.toLong()).coerceAtLeast(0L)
                        continue
                    }
                    val alloc = entry.byteCount.toLong()
                    // Avoid wasting > 2.5x memory for tiny target bitmaps
                    if (alloc >= neededBytes && alloc <= maxOf(neededBytes * 5L / 2L, 65536L) && alloc < bestBytes) {
                        bestEntry = entry
                        bestBytes = alloc
                        if (bmp.width == targetW && bmp.height == targetH && bmp.config == config) {
                            break
                        }
                    }
                }
                if (bestEntry != null) {
                    q.remove(bestEntry)
                    currentBytes = (currentBytes - bestEntry.byteCount.toLong()).coerceAtLeast(0L)
                    val bmp = bestEntry.bitmap
                    if (!bmp.isRecycled && bmp.isMutable) {
                        return bmp
                    }
                }
            }
            return null
        }
    }

    /**
     * Returns [bmp] to the pool if mutable and within size limits, otherwise recycles it cleanly.
     */
    fun release(bmp: Bitmap?) {
        if (bmp == null || bmp.isRecycled) return
        if (!isPoolable(bmp)) {
            bmp.recycle()
            return
        }
        val cfg = bmp.config ?: Bitmap.Config.ARGB_8888
        val byteCount = bmp.allocationByteCount
        val bytes = byteCount.toLong()
        synchronized(lock) {
            val q = buckets.getOrPut(cfg) { ArrayDeque() }
            val iter = q.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.bitmap.isRecycled) {
                    iter.remove()
                    currentBytes = (currentBytes - entry.byteCount.toLong()).coerceAtLeast(0L)
                } else if (entry.bitmap === bmp) {
                    return
                }
            }
            if (q.size >= MAX_ENTRIES_PER_BUCKET) {
                val evicted = q.removeFirst()
                currentBytes = (currentBytes - evicted.byteCount.toLong()).coerceAtLeast(0L)
                if (!evicted.bitmap.isRecycled) evicted.bitmap.recycle()
            }
            while (currentBytes + bytes > maxPoolBytes && !evictOldestLocked()) {
                break
            }
            if (currentBytes + bytes <= maxPoolBytes) {
                q.addLast(PoolEntry(bmp, byteCount))
                currentBytes += bytes
            } else {
                bmp.recycle()
            }
        }
    }

    private fun evictOldestLocked(): Boolean {
        var any = false
        for (q in buckets.values) {
            if (q.isNotEmpty()) {
                val evicted = q.removeFirst()
                currentBytes = (currentBytes - evicted.byteCount.toLong()).coerceAtLeast(0L)
                if (!evicted.bitmap.isRecycled) evicted.bitmap.recycle()
                any = true
                if (currentBytes <= maxPoolBytes) break
            }
        }
        return any
    }

    fun trimTo(targetBytes: Long = maxPoolBytes / 2L) {
        synchronized(lock) {
            val safeTarget = targetBytes.coerceAtLeast(0L)
            while (currentBytes > safeTarget && evictOldestLocked()) {
                // continue evicting
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            for (q in buckets.values) {
                while (q.isNotEmpty()) {
                    val entry = q.removeFirst()
                    if (!entry.bitmap.isRecycled) entry.bitmap.recycle()
                }
            }
            buckets.clear()
            currentBytes = 0L
        }
    }

    fun currentPoolBytes(): Long = synchronized(lock) { currentBytes }

    /**
     * Populates [opts].inBitmap from pool if compatible; returns any borrowed bitmap so caller can recycle/return on decode failure.
     */
    fun attachInBitmapIfAvailable(
        opts: BitmapFactory.Options,
        rawW: Int,
        rawH: Int,
        sampleSize: Int
    ): Bitmap? {
        opts.inMutable = true
        if (rawW <= 0 || rawH <= 0) return null
        val candidate = acquireForDecode(rawW, rawH, sampleSize, Bitmap.Config.ARGB_8888) ?: return null
        opts.inBitmap = candidate
        return candidate
    }
}
