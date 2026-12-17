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
import com.tzerone.tzphotoedit.engine.CutoutEngine.CutoutSession
import com.tzerone.tzphotoedit.engine.CutoutEngine.extractSelectionWithBounds
import com.tzerone.tzphotoedit.engine.CutoutEngine.separableBoxBlur

internal fun CutoutEngine.applyMaskModifiersImpl(
        session: CutoutSession,
        featherPx: Int,
        expandPx: Int,
        smoothPx: Int = 0,
        contrastPct: Int = 0
    ) {
    if (!session.ensureValidBuffers()) return
    val w = session.w
    val h = session.h
    var work = IntArray(session.baseMask.size) { i -> session.baseMask[i].toInt() and 0xFF }

    val sm = smoothPx.coerceIn(0, 40)
    if (sm > 0) {
        val blurred = separableBoxBlur(work, w, h, sm)
        for (i in work.indices) {
            work[i] = if (blurred[i] >= 128) 255 else 0
        }
    }

    val exp = expandPx.coerceIn(-40, 40)
    if (exp != 0) {
        val r = kotlin.math.abs(exp)
        val tmp = IntArray(w * h)
        val out = IntArray(w * h)
        val isDilate = exp > 0
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var best = if (isDilate) 0 else 255
                val x0 = max(0, x - r)
                val x1 = min(w - 1, x + r)
                for (kx in x0..x1) {
                    val v = work[row + kx]
                    best = if (isDilate) max(best, v) else min(best, v)
                }
                tmp[row + x] = best
            }
        }
        for (x in 0 until w) {
            for (y in 0 until h) {
                var best = if (isDilate) 0 else 255
                val y0 = max(0, y - r)
                val y1 = min(h - 1, y + r)
                for (ky in y0..y1) {
                    val v = tmp[ky * w + x]
                    best = if (isDilate) max(best, v) else min(best, v)
                }
                out[y * w + x] = best
            }
        }
        work = out
    }

    val f = featherPx.coerceIn(0, 80)
    if (f > 0) {
        work = separableBoxBlur(work, w, h, f)
    }

    val cPct = contrastPct.coerceIn(0, 100)
    if (cPct > 0) {
        val gain = 1f + cPct / 15f
        for (i in work.indices) {
            val n = work[i] / 255f
            val boosted = ((n - 0.5f) * gain + 0.5f).coerceIn(0f, 1f)
            work[i] = (boosted * 255f).roundToInt()
        }
    }

    val allowed = session.canvasAllowedMask
    for (i in work.indices) {
        val v = if (allowed != null && i < allowed.size && !allowed[i]) 0 else work[i].coerceIn(0, 255)
        session.mask[i] = v.toByte()
    }
    session.updateOverlay()
}

internal fun CutoutEngine.keepInsideSelectionImpl(session: CutoutSession): Boolean {
    if (!session.ensureValidBuffers() || !session.hasMask) return false
    session.workBmp.setHasAlpha(true)
    for (i in session.pixels.indices) {
        val c = session.pixels[i]
        val origA = (c ushr 24) and 0xFF
        val m = session.mask[i].toInt() and 0xFF
        val newA = (origA * m) / 255
        session.pixels[i] = if (newA == 0) 0 else (c and 0x00FFFFFF) or (newA shl 24)
    }
    session.workBmp.setPixels(session.pixels, 0, session.w, 0, 0, session.w, session.h)
    session.hasImageChanges = true
    session.clearMask()
    return true
}

internal fun CutoutEngine.eraseInsideSelectionImpl(session: CutoutSession): Boolean {
    if (!session.ensureValidBuffers() || !session.hasMask) return false
    session.workBmp.setHasAlpha(true)
    for (i in session.pixels.indices) {
        val c = session.pixels[i]
        val origA = (c ushr 24) and 0xFF
        val invM = 255 - (session.mask[i].toInt() and 0xFF)
        val newA = (origA * invM) / 255
        session.pixels[i] = if (newA == 0) 0 else (c and 0x00FFFFFF) or (newA shl 24)
    }
    session.workBmp.setPixels(session.pixels, 0, session.w, 0, 0, session.w, session.h)
    session.hasImageChanges = true
    session.clearMask()
    return true
}

/**
 * Non-destructively projects [session.mask] onto [session.workBmp] using the original
 * lossless [session.initialBmp] pixels, keeping [session.mask] editable for Erase/Restore.
 */
internal fun CutoutEngine.applyMaskDirectlyToWorkBmpImpl(session: CutoutSession) {
    if (!session.ensureValidBuffers()) return
    val initPx = session.getInitialPixels()
    session.workBmp.setHasAlpha(true)
    for (i in session.pixels.indices) {
        val c = initPx[i]
        val origA = (c ushr 24) and 0xFF
        val m = session.mask[i].toInt() and 0xFF
        val newA = (origA * m) / 255
        session.pixels[i] = if (newA == 0) 0 else (c and 0x00FFFFFF) or (newA shl 24)
    }
    session.workBmp.setPixels(session.pixels, 0, session.w, 0, 0, session.w, session.h)
    session.hasImageChanges = true
    session.updateOverlay()
}

/**
 * Soft circular brush for manual mask Erase (`restore = false`) or Restore (`restore = true`).
 * Updates only the dirty bounding rectangle of both `overlayBmp` and (when [syncWorkBmp] is true)
 * `workBmp` for smooth 120 FPS interactive refinement.
 */
internal fun CutoutEngine.paintMaskBrushImpl(
        session: CutoutSession,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        radius: Float,
        hardnessPct: Int,
        restore: Boolean,
        syncWorkBmp: Boolean
    ) {
    if (!session.ensureValidBuffers()) return
    val r = radius.coerceAtLeast(1.5f)
    val w = session.w
    val h = session.h
    val hardFrac = (hardnessPct.coerceIn(5, 100) / 100f).coerceIn(0.05f, 0.999f)
    val innerR = r * hardFrac
    val featherSpan = max(0.75f, r - innerR)

    val dist = hypot(x1 - x0, y1 - y0)
    val step = max(1f, r * 0.25f)
    val steps = max(1, ceil(dist / step).toInt())

    val minX = max(0, floor(min(x0, x1) - r - 1f).toInt())
    val minY = max(0, floor(min(y0, y1) - r - 1f).toInt())
    val maxX = min(w - 1, ceil(max(x0, x1) + r + 1f).toInt())
    val maxY = min(h - 1, ceil(max(y0, y1) + r + 1f).toInt())
    if (maxX < minX || maxY < minY) return

    val allowed = session.canvasAllowedMask
    val rSq = r * r
    for (s in 0..steps) {
        val t = if (steps == 0) 1f else s.toFloat() / steps.toFloat()
        val cx = x0 + (x1 - x0) * t
        val cy = y0 + (y1 - y0) * t
        val bx0 = max(0, floor(cx - r).toInt())
        val by0 = max(0, floor(cy - r).toInt())
        val bx1 = min(w - 1, ceil(cx + r).toInt())
        val by1 = min(h - 1, ceil(cy + r).toInt())
        for (py in by0..by1) {
            val dy = py - cy
            val dySq = dy * dy
            val rowOff = py * w
            for (px in bx0..bx1) {
                val dx = px - cx
                val dSq = dx * dx + dySq
                if (dSq > rSq) continue
                val idx = rowOff + px
                if (allowed != null && idx < allowed.size && !allowed[idx]) continue
                val d = sqrt(dSq)
                val strength = if (d <= innerR) {
                    1f
                } else {
                    val u = ((r - d) / featherSpan).coerceIn(0f, 1f)
                    u * u * (3f - 2f * u)
                }
                val cur = session.mask[idx].toInt() and 0xFF
                val next = if (restore) {
                    val target = (strength * 255f).roundToInt()
                    max(cur, target)
                } else {
                    val keep = ((1f - strength) * 255f).roundToInt()
                    min(cur, keep)
                }.coerceIn(0, 255)
                session.mask[idx] = next.toByte()
                session.baseMask[idx] = next.toByte()
            }
        }
    }

    if (syncWorkBmp) {
        val initPx = session.getInitialPixels()
        session.workBmp.setHasAlpha(true)
        for (py in minY..maxY) {
            val rowOff = py * w
            for (px in minX..maxX) {
                val idx = rowOff + px
                val c = initPx[idx]
                val origA = (c ushr 24) and 0xFF
                val m = session.mask[idx].toInt() and 0xFF
                val newA = (origA * m) / 255
                session.pixels[idx] = if (newA == 0) 0 else (c and 0x00FFFFFF) or (newA shl 24)
            }
        }
        val rw = maxX - minX + 1
        val rh = maxY - minY + 1
        session.workBmp.setPixels(session.pixels, minY * w + minX, w, minX, minY, rw, rh)
        session.hasImageChanges = true
    }
    session.updateOverlayRect(minX, minY, maxX, maxY, allowClearedCheck = !restore)
}

internal fun CutoutEngine.extractSelectionAsBitmapImpl(session: CutoutSession): Bitmap? {
    val result = extractSelectionWithBounds(session) ?: return null
    return result.first
}

internal fun CutoutEngine.extractSelectionWithBoundsImpl(session: CutoutSession): Pair<Bitmap, Rect>? {
    if (!session.ensureValidBuffers() || !session.hasMask) return null
    var full: Bitmap? = null
    return try {
        val out = IntArray(session.pixels.size)
        for (i in session.pixels.indices) {
            val c = session.pixels[i]
            val origA = (c ushr 24) and 0xFF
            val newA = (origA * (session.mask[i].toInt() and 0xFF)) / 255
            out[i] = (c and 0x00FFFFFF) or (newA shl 24)
        }
        full = Bitmap.createBitmap(session.w, session.h, Bitmap.Config.ARGB_8888)
        full.setPixels(out, 0, session.w, 0, 0, session.w, session.h)
        val r = WarpEngine.extractNonZeroRect(full)
        val cropped = Bitmap.createBitmap(full, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
        if (cropped !== full && !full.isRecycled) full.recycle()
        full = null
        cropped to r
    } catch (_: OutOfMemoryError) {
        if (full != null && !full.isRecycled) full.recycle()
        PixelLabRenderer.trimMemoryCritical()
        null
    }
}

internal fun CutoutEngine.resetSessionImpl(session: CutoutSession) {
    if (session.initialBmp.isRecycled || session.workBmp.isRecycled) return
    val c = Canvas(session.workBmp)
    c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    c.drawBitmap(session.initialBmp, 0f, 0f, null)
    session.refreshPixels()
    session.clearMask()
    session.hasImageChanges = false
}

internal fun CutoutEngine.saveTrimmedBitmapImpl(context: Context, bmp: Bitmap, prefix: String = "cutout"): Pair<String, Rect>? {
    if (bmp.isRecycled) return null
    var trimmed: Bitmap? = null
    return try {
        val r = WarpEngine.extractNonZeroRect(bmp)
        trimmed = Bitmap.createBitmap(bmp, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
        val path = runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val file = File(dir, "${prefix}_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
            FileOutputStream(file).use { out ->
                trimmed.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            file.absolutePath
        }.getOrNull()
        if (path != null) path to r else null
    } catch (_: OutOfMemoryError) {
        PixelLabRenderer.trimMemoryCritical()
        null
    } finally {
        if (trimmed != null && trimmed !== bmp && !trimmed.isRecycled) {
            trimmed.recycle()
        }
    }
}

internal fun CutoutEngine.saveExactBitmapImpl(context: Context, bmp: Bitmap, prefix: String = "cutout_extract"): String? {
    if (bmp.isRecycled) return null
    return runCatching {
        val dir = File(context.filesDir, "media").apply { mkdirs() }
        val file = File(dir, "${prefix}_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        file.absolutePath
    }.getOrNull()
}
