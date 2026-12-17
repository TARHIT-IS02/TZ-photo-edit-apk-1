package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import com.tzerone.tzphotoedit.engine.render.BitmapPool
import com.tzerone.tzphotoedit.model.MediaImportHelper
import java.io.File
import java.io.FileOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

object CutoutEngine {

    enum class CutoutMode(val label: String) {
        LASSO("Lasso"),
        POLYGON("Polygon"),
        RECT("Rectangle"),
        ELLIPSE("Ellipse"),
        COLOR_RANGE("Color Range"),
        QUICK_SELECT("Quick Select"),
        AUTO_SELECT("Auto Select"),
        BRUSH_ERASE("Erase"),
        BRUSH_RESTORE("Restore")
    }

    enum class SelectionOp(val label: String) {
        NEW("New"),
        ADD("Add"),
        SUB("Subtract"),
        INT("Intersect"),
        EXC("Exclude")
    }

    data class CutoutUndoSnapshot(
        val w: Int,
        val h: Int,
        val pixels: IntArray?,
        val mask: ByteArray,
        val baseMask: ByteArray,
        val hasMask: Boolean,
        val hasImageChanges: Boolean
    ) {
        fun estimatedBytes(): Long =
            ((pixels?.size?.toLong() ?: 0L) * 4L) + mask.size.toLong() + baseMask.size.toLong()
    }

    class CutoutSession(
        val initialBmp: Bitmap,
        var workBmp: Bitmap,
        val w: Int,
        val h: Int
    ) {
        val pixels = IntArray(w * h)
        var mask = ByteArray(w * h)
        var baseMask = ByteArray(w * h)
        var canvasAllowedMask: BooleanArray? = null
        var hasMask: Boolean = false
        var hasImageChanges: Boolean = false
        var rubylithOverlay: Boolean = false
        private var cachedInitialPixels: IntArray? = null
        val overlayBmp: Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private val overlayBuf = IntArray(w * h)

        fun getInitialPixels(): IntArray {
            cachedInitialPixels?.let { if (it.size == w * h) return it }
            val buf = IntArray(w * h)
            if (!initialBmp.isRecycled && initialBmp.width == w && initialBmp.height == h) {
                initialBmp.getPixels(buf, 0, w, 0, 0, w, h)
            } else {
                System.arraycopy(pixels, 0, buf, 0, min(pixels.size, buf.size))
            }
            cachedInitialPixels = buf
            return buf
        }

        init {
            refreshPixels()
        }

        fun ensureValidBuffers(): Boolean {
            val expected = w * h
            if (w <= 0 || h <= 0 || expected <= 0) return false
            if (pixels.size != expected) return false
            if (mask.size != expected) {
                mask = ByteArray(expected)
                hasMask = false
            }
            if (baseMask.size != expected) {
                baseMask = ByteArray(expected)
            }
            if (overlayBuf.size != expected) return false
            return !workBmp.isRecycled && !overlayBmp.isRecycled
        }

        fun refreshPixels() {
            if (!workBmp.isRecycled && workBmp.width == w && workBmp.height == h) {
                workBmp.getPixels(pixels, 0, w, 0, 0, w, h)
            }
        }

        fun snapshotBaseMask() {
            if (mask.size == baseMask.size) {
                System.arraycopy(mask, 0, baseMask, 0, mask.size)
            }
        }

        fun updateOverlay() {
            if (!ensureValidBuffers()) return
            var any = false
            val ruby = rubylithOverlay
            val fillCol = Color.argb(92, 47, 107, 255)
            val edgeCol = Color.argb(245, 255, 255, 255)
            val rubyEdge = Color.argb(235, 56, 189, 248)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    val a = mask[idx].toInt() and 0xFF
                    if (a > 12) {
                        any = true
                        val isBorder =
                            x == 0 || x == w - 1 || y == 0 || y == h - 1 ||
                            (mask[idx - 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx + 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx - w].toInt() and 0xFF) <= 12 ||
                            (mask[idx + w].toInt() and 0xFF) <= 12
                        overlayBuf[idx] = if (ruby) {
                            if (isBorder) rubyEdge else 0
                        } else {
                            if (isBorder) edgeCol else fillCol
                        }
                    } else {
                        overlayBuf[idx] = if (ruby) {
                            Color.argb(115, 239, 68, 68)
                        } else {
                            0
                        }
                    }
                }
            }
            hasMask = any
            overlayBmp.setPixels(overlayBuf, 0, w, 0, 0, w, h)
        }

        fun updateOverlayRect(x0: Int, y0: Int, x1: Int, y1: Int, allowClearedCheck: Boolean) {
            if (!ensureValidBuffers()) return
            val dx0 = max(0, x0 - 1)
            val dy0 = max(0, y0 - 1)
            val dx1 = min(w - 1, x1 + 1)
            val dy1 = min(h - 1, y1 + 1)
            if (dx1 < dx0 || dy1 < dy0) return

            var anyInRect = false
            val ruby = rubylithOverlay
            val fillCol = Color.argb(92, 47, 107, 255)
            val edgeCol = Color.argb(245, 255, 255, 255)
            val rubyEdge = Color.argb(235, 56, 189, 248)
            val rubyBg = Color.argb(115, 239, 68, 68)
            for (y in dy0..dy1) {
                val row = y * w
                for (x in dx0..dx1) {
                    val idx = row + x
                    val a = mask[idx].toInt() and 0xFF
                    if (a > 12) {
                        anyInRect = true
                        val isBorder =
                            x == 0 || x == w - 1 || y == 0 || y == h - 1 ||
                            (mask[idx - 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx + 1].toInt() and 0xFF) <= 12 ||
                            (mask[idx - w].toInt() and 0xFF) <= 12 ||
                            (mask[idx + w].toInt() and 0xFF) <= 12
                        overlayBuf[idx] = if (ruby) {
                            if (isBorder) rubyEdge else 0
                        } else {
                            if (isBorder) edgeCol else fillCol
                        }
                    } else {
                        overlayBuf[idx] = if (ruby) rubyBg else 0
                    }
                }
            }
            if (anyInRect) {
                hasMask = true
            } else if (allowClearedCheck && hasMask) {
                var remaining = false
                for (i in mask.indices) {
                    if ((mask[i].toInt() and 0xFF) > 12) {
                        remaining = true
                        break
                    }
                }
                hasMask = remaining
            }
            val rw = dx1 - dx0 + 1
            val rh = dy1 - dy0 + 1
            overlayBmp.setPixels(overlayBuf, dy0 * w + dx0, w, dx0, dy0, rw, rh)
        }

        fun clearMask() {
            if (mask.size == w * h) mask.fill(0)
            if (baseMask.size == w * h) baseMask.fill(0)
            hasMask = false
            if (overlayBuf.size == w * h) overlayBuf.fill(0)
            if (!overlayBmp.isRecycled && overlayBmp.width == w && overlayBmp.height == h) {
                overlayBmp.setPixels(overlayBuf, 0, w, 0, 0, w, h)
            }
        }

        fun recycle() {
            if (!initialBmp.isRecycled) initialBmp.recycle()
            if (!workBmp.isRecycled) workBmp.recycle()
            if (!overlayBmp.isRecycled) overlayBmp.recycle()
        }
    }

    fun captureSnapshot(session: CutoutSession): CutoutUndoSnapshot? {
        if (!session.ensureValidBuffers()) return null
        return CutoutUndoSnapshot(
            w = session.w,
            h = session.h,
            pixels = if (session.hasImageChanges) session.pixels.copyOf() else null,
            mask = session.mask.copyOf(),
            baseMask = session.baseMask.copyOf(),
            hasMask = session.hasMask,
            hasImageChanges = session.hasImageChanges
        )
    }

    fun restoreSnapshot(session: CutoutSession, snap: CutoutUndoSnapshot): Boolean {
        if (session.w != snap.w || session.h != snap.h) return false
        if (!session.ensureValidBuffers()) return false
        if (snap.mask.size != session.mask.size || snap.baseMask.size != session.baseMask.size) return false
        val restorePixels = snap.pixels ?: if (session.hasImageChanges) session.getInitialPixels() else null
        if (restorePixels != null) {
            if (restorePixels.size != session.pixels.size) return false
            System.arraycopy(restorePixels, 0, session.pixels, 0, session.pixels.size)
            session.workBmp.setPixels(session.pixels, 0, session.w, 0, 0, session.w, session.h)
        }
        System.arraycopy(snap.mask, 0, session.mask, 0, session.mask.size)
        System.arraycopy(snap.baseMask, 0, session.baseMask, 0, session.baseMask.size)
        session.hasMask = snap.hasMask
        session.hasImageChanges = snap.hasImageChanges
        session.updateOverlay()
        return true
    }

    fun createSession(src: Bitmap): CutoutSession {
        val swSrc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            src.config == Bitmap.Config.HARDWARE
        ) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            src
        }
        val maxSides = floatArrayOf(2560f, 2048f, 1536f, 1024f)
        var lastOom: OutOfMemoryError? = null
        try {
            for (maxSide in maxSides) {
                var scaled: Bitmap? = null
                var work: Bitmap? = null
                try {
                    val scale = min(1f, maxSide / max(swSrc.width, swSrc.height).coerceAtLeast(1))
                    val w = (swSrc.width * scale).roundToInt().coerceAtLeast(16)
                    val h = (swSrc.height * scale).roundToInt().coerceAtLeast(16)
                    scaled = Bitmap.createScaledBitmap(swSrc, w, h, true)
                    work = if (scaled.config == Bitmap.Config.ARGB_8888 && scaled.isMutable) {
                        scaled.also { scaled = null }
                    } else {
                        scaled.copy(Bitmap.Config.ARGB_8888, true).also {
                            if (scaled !== swSrc && scaled?.isRecycled == false) scaled?.recycle()
                            scaled = null
                        }
                    }
                    val init = work.copy(Bitmap.Config.ARGB_8888, false)
                    return CutoutSession(init, work, w, h)
                } catch (oom: OutOfMemoryError) {
                    lastOom = oom
                    scaled?.let { if (it !== swSrc && !it.isRecycled) it.recycle() }
                    work?.let { if (it !== swSrc && !it.isRecycled) it.recycle() }
                    PixelLabRenderer.trimMemoryCritical()
                }
            }
            throw lastOom ?: OutOfMemoryError("Unable to allocate CutoutSession")
        } finally {
            if (swSrc !== src && !swSrc.isRecycled) swSrc.recycle()
        }
    }

    fun combineMaskValue(existing: Int, incoming: Int, op: SelectionOp): Int {
        val e = existing.coerceIn(0, 255)
        val n = incoming.coerceIn(0, 255)
        return when (op) {
            SelectionOp.NEW -> n
            SelectionOp.ADD -> max(e, n)
            SelectionOp.SUB -> max(0, e - n)
            SelectionOp.INT -> min(e, n)
            SelectionOp.EXC -> kotlin.math.abs(e - n)
        }
    }

    fun applyMaskBuffer(mask: ByteArray, incoming: ByteArray, op: SelectionOp) {
        if (mask.size != incoming.size) return
        for (i in mask.indices) {
            val next = combineMaskValue(mask[i].toInt() and 0xFF, incoming[i].toInt() and 0xFF, op)
            mask[i] = next.toByte()
        }
    }

    fun applyComputedMask(session: CutoutSession, newMask: ByteArray) {
        if (!session.ensureValidBuffers() || newMask.size != session.mask.size) return
        System.arraycopy(newMask, 0, session.mask, 0, newMask.size)
        session.snapshotBaseMask()
        enforceCanvasBounds(session)
        session.updateOverlay()
    }

    fun enforceCanvasBounds(session: CutoutSession) {
        val allowed = session.canvasAllowedMask ?: return
        val mask = session.mask
        val base = session.baseMask
        if (allowed.size != mask.size || base.size != mask.size) return
        for (i in mask.indices) {
            if (!allowed[i]) {
                mask[i] = 0
                base[i] = 0
            }
        }
    }

    fun applyPathSelection(
        session: CutoutSession,
        op: SelectionOp,
        drawFn: (Canvas, Paint) -> Unit
    ) {
        if (!session.ensureValidBuffers()) return
        var temp: Bitmap? = null
        try {
            temp = BitmapPool.acquire(session.w, session.h, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.TRANSPARENT)
            }
            val c = Canvas(temp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            drawFn(c, p)
            val tmpPx = IntArray(session.w * session.h)
            temp.getPixels(tmpPx, 0, session.w, 0, 0, session.w, session.h)

            for (i in tmpPx.indices) {
                val a = (tmpPx[i] ushr 24) and 0xFF
                val cur = session.mask[i].toInt() and 0xFF
                session.mask[i] = combineMaskValue(cur, a, op).toByte()
            }
            session.snapshotBaseMask()
            enforceCanvasBounds(session)
            session.updateOverlay()
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
        } finally {
            BitmapPool.release(temp)
        }
    }

    internal var qsStampBuf: IntArray = IntArray(0)
    internal var qsStampGen: Int = 0
    internal var qsQueueBuf: IntArray = IntArray(0)

    private fun perceptualDistSq(c1: Int, r2: Int, g2: Int, b2: Int, a2: Int): Int {
        val dr = ((c1 ushr 16) and 0xFF) - r2
        val dg = ((c1 ushr 8) and 0xFF) - g2
        val db = (c1 and 0xFF) - b2
        val da = ((c1 ushr 24) and 0xFF) - a2
        // Perceptual luma-weighted distance (scaled to ~3*delta^2 range)
        return ((dr * dr * 3 + dg * dg * 5 + db * db * 2 + da * da * 4) shr 2)
    }

    /**
     * Photoshop-style edge-aware Quick Selection:
     * - Samples a local 3x3 brush core color model (instead of a single noisy pixel).
     * - Uses a 16-bucket Dial priority queue ordered by edge cost so smooth interior regions
     *   grow first and stop crisply at strong object boundaries (gradient barrier).
     * - Allows smooth intra-object shading/lighting variation while capping total drift from core.
     * - Produces clean anti-aliased edge transitions at object boundaries.
     */
    fun paintQuickSelection(
        session: CutoutSession,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        radiusPx: Float,
        subtract: Boolean,
        tolerance: Int = 34
    ) {
        if (!session.ensureValidBuffers()) return
        val w = session.w
        val h = session.h
        val total = w * h
        if (total <= 0) return
        if (qsStampBuf.size < total) {
            qsStampBuf = IntArray(total)
            qsStampGen = 0
        }
        qsStampGen++
        if (qsStampGen >= Int.MAX_VALUE - 4) {
            java.util.Arrays.fill(qsStampBuf, 0)
            qsStampGen = 1
        }
        val stampId = qsStampGen
        val stamp = qsStampBuf

        val r = max(3f, radiusPx)
        val growR = max(r * 2.5f, r + 18f)
        val growRR = growR * growR
        val coreR = max(2f, r * 0.55f)
        val coreRR = coreR * coreR
        val dist = hypot(bx - ax, by - ay)
        val steps = max(1, ceil(dist / max(2f, r * 0.32f)).toInt()).coerceAtMost(24)
        val dx = (bx - ax) / steps
        val dy = (by - ay) / steps
        val allowed = session.canvasAllowedMask
        val pixels = session.pixels

        val tol = tolerance.coerceIn(8, 90)
        // Local edge barrier: strong step gradient stops growth at object boundary
        val edgeStopSq = (tol * 0.62f).let { e -> (e * e * 3f).roundToInt().coerceAtLeast(180) }
        // Max drift from brush core color: allows smooth shading/lighting inside the same object
        val maxDriftSq = (tol * 1.45f).let { d -> (d * d * 3f).roundToInt().coerceAtLeast(450) }

        val bucketCount = 16
        val maxPerBucket = (ceil(growR * 2f + 4f).toInt().coerceAtLeast(16)).let { side ->
            min(total, side * side)
        }
        if (qsQueueBuf.size < maxPerBucket * bucketCount) {
            qsQueueBuf = IntArray(maxPerBucket * bucketCount)
        }
        val buckets = qsQueueBuf
        val bHead = IntArray(bucketCount)
        val bTail = IntArray(bucketCount)

        var dirtyX0 = w - 1
        var dirtyY0 = h - 1
        var dirtyX1 = 0
        var dirtyY1 = 0

        for (s in 0..steps) {
            val cx = ax + dx * s
            val cy = ay + dy * s
            val sx0 = cx.roundToInt().coerceIn(0, w - 1)
            val sy0 = cy.roundToInt().coerceIn(0, h - 1)
            val seedIdx = sy0 * w + sx0
            if (allowed != null && seedIdx < allowed.size && !allowed[seedIdx]) continue

            // Sample 3x3 core color around (sx0, sy0) for noise-resistant seed model
            var sumR = 0; var sumG = 0; var sumB = 0; var sumA = 0; var cnt = 0
            for (ky in max(0, sy0 - 1)..min(h - 1, sy0 + 1)) {
                val kRow = ky * w
                for (kx in max(0, sx0 - 1)..min(w - 1, sx0 + 1)) {
                    val kIdx = kRow + kx
                    if (allowed != null && kIdx < allowed.size && !allowed[kIdx]) continue
                    val kc = pixels[kIdx]
                    sumR += (kc ushr 16) and 0xFF
                    sumG += (kc ushr 8) and 0xFF
                    sumB += kc and 0xFF
                    sumA += (kc ushr 24) and 0xFF
                    cnt++
                }
            }
            if (cnt == 0) continue
            val coreRCol = sumR / cnt
            val coreGCol = sumG / cnt
            val coreBCol = sumB / cnt
            val coreACol = sumA / cnt

            java.util.Arrays.fill(bHead, 0)
            java.util.Arrays.fill(bTail, 0)
            if (stamp[seedIdx] != stampId) {
                stamp[seedIdx] = stampId
                buckets[0] = seedIdx
                bTail[0] = 1
            }

            var curBucket = 0
            while (curBucket < bucketCount) {
                if (bHead[curBucket] >= bTail[curBucket]) {
                    curBucket++
                    continue
                }
                val idx = buckets[curBucket * maxPerBucket + bHead[curBucket]++]
                val px = idx % w
                val py = idx / w
                if (px < dirtyX0) dirtyX0 = px
                if (py < dirtyY0) dirtyY0 = py
                if (px > dirtyX1) dirtyX1 = px
                if (py > dirtyY1) dirtyY1 = py

                val ddx = px - cx
                val ddy = py - cy
                val d2 = ddx * ddx + ddy * ddy
                val curCol = pixels[idx]
                val curR = (curCol ushr 16) and 0xFF
                val curG = (curCol ushr 8) and 0xFF
                val curB = curCol and 0xFF
                val curA = (curCol ushr 24) and 0xFF

                val driftSq = perceptualDistSq(curCol, coreRCol, coreGCol, coreBCol, coreACol)
                val alphaVal = if (d2 <= coreRR) {
                    255
                } else {
                    val tDrift = (1f - driftSq.toFloat() / (maxDriftSq * 1.15f)).coerceIn(0.35f, 1f)
                    val tSpatial = (1f - (sqrt(d2) - coreR) / (growR - coreR).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val smooth = (tDrift * (0.65f + 0.35f * tSpatial)).coerceIn(0f, 1f)
                    // Crisp edge anti-aliasing: snap strong interior to 255, feather only outer rim
                    if (smooth >= 0.72f) 255 else (smooth * 255f / 0.72f).roundToInt().coerceIn(0, 255)
                }

                val curMask = session.mask[idx].toInt() and 0xFF
                val nextVal = if (subtract) min(curMask, 255 - alphaVal) else max(curMask, alphaVal)
                val b = nextVal.toByte()
                session.mask[idx] = b
                session.baseMask[idx] = b

                fun tryPush(nx: Int, ny: Int) {
                    if (nx !in 0 until w || ny !in 0 until h) return
                    val nIdx = ny * w + nx
                    if (stamp[nIdx] == stampId) return
                    if (allowed != null && nIdx < allowed.size && !allowed[nIdx]) return
                    val ndx = nx - cx
                    val ndy = ny - cy
                    val nd2 = ndx * ndx + ndy * ndy
                    if (nd2 > growRR) return

                    val nCol = pixels[nIdx]
                    val inCore = nd2 <= coreRR
                    val stepSq = perceptualDistSq(nCol, curR, curG, curB, curA)
                    val nDriftSq = perceptualDistSq(nCol, coreRCol, coreGCol, coreBCol, coreACol)

                    // Stop at sharp edges outside core, and stop if drifted too far from core color
                    if (!inCore) {
                        if (stepSq > edgeStopSq) return
                        if (nDriftSq > maxDriftSq) return
                    }

                    val costRatio = if (inCore) 0f else (stepSq.toFloat() / edgeStopSq.toFloat() * 0.65f + nDriftSq.toFloat() / maxDriftSq.toFloat() * 0.35f)
                    val bucket = (costRatio * (bucketCount - 1)).roundToInt().coerceIn(0, bucketCount - 1)
                    val tail = bTail[bucket]
                    if (tail < maxPerBucket) {
                        stamp[nIdx] = stampId
                        buckets[bucket * maxPerBucket + tail] = nIdx
                        bTail[bucket] = tail + 1
                        if (bucket < curBucket) curBucket = bucket
                    }
                }

                tryPush(px - 1, py)
                tryPush(px + 1, py)
                tryPush(px, py - 1)
                tryPush(px, py + 1)
            }
        }
        if (dirtyX1 >= dirtyX0 && dirtyY1 >= dirtyY0) {
            session.updateOverlayRect(dirtyX0, dirtyY0, dirtyX1, dirtyY1, allowClearedCheck = subtract)
        }
    }

    /**
     * Thread-safe pure magic wand computation returning a new ByteArray mask without mutating live buffers.
     */
    fun computeMagicWandMask(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }) = computeMagicWandMaskImpl(pixels, existingMask, w, h, tapX, tapY, tolerance, op, allowedMask, isCancelled)
    fun computeColorRangeMask(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }) = computeColorRangeMaskImpl(pixels, existingMask, w, h, tapX, tapY, tolerance, op, allowedMask, isCancelled)
    fun computeAutoSubjectMask(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }) = computeAutoSubjectMaskImpl(pixels, existingMask, w, h, tapX, tapY, tolerance, op, allowedMask, isCancelled)
    fun selectColorRange(
        session: CutoutSession,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp
    ) = selectColorRangeImpl(session, tapX, tapY, tolerance, op)
    fun selectAutoSubject(
        session: CutoutSession,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp
    ) = selectAutoSubjectImpl(session, tapX, tapY, tolerance, op)
    internal fun colorNear(c: Int, sr: Int, sg: Int, sb: Int, sa: Int, tolSq: Int): Boolean = colorNearImpl(c, sr, sg, sb, sa, tolSq)
    fun invertSelection(session: CutoutSession) = invertSelectionImpl(session)
    internal fun separableBoxBlur(src: IntArray, w: Int, h: Int, radius: Int): IntArray = separableBoxBlurImpl(src, w, h, radius)
    fun applyMaskModifiers(
        session: CutoutSession,
        featherPx: Int,
        expandPx: Int,
        smoothPx: Int = 0,
        contrastPct: Int = 0
    ) = applyMaskModifiersImpl(session, featherPx, expandPx, smoothPx, contrastPct)
    fun keepInsideSelection(session: CutoutSession): Boolean = keepInsideSelectionImpl(session)
    fun eraseInsideSelection(session: CutoutSession): Boolean = eraseInsideSelectionImpl(session)
    fun applyMaskDirectlyToWorkBmp(session: CutoutSession) = applyMaskDirectlyToWorkBmpImpl(session)
    fun paintMaskBrush(
        session: CutoutSession,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        radius: Float,
        hardnessPct: Int,
        restore: Boolean,
        syncWorkBmp: Boolean
    ) = paintMaskBrushImpl(session, x0, y0, x1, y1, radius, hardnessPct, restore, syncWorkBmp)
    fun extractSelectionAsBitmap(session: CutoutSession): Bitmap? = extractSelectionAsBitmapImpl(session)
    fun extractSelectionWithBounds(session: CutoutSession): Pair<Bitmap, Rect>? = extractSelectionWithBoundsImpl(session)
    fun resetSession(session: CutoutSession) = resetSessionImpl(session)
    fun saveTrimmedBitmap(context: Context, bmp: Bitmap, prefix: String = "cutout"): Pair<String, Rect>? = saveTrimmedBitmapImpl(context, bmp, prefix)
    fun saveExactBitmap(context: Context, bmp: Bitmap, prefix: String = "cutout_extract"): String? = saveExactBitmapImpl(context, bmp, prefix)
}
