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
import com.tzerone.tzphotoedit.engine.CutoutEngine.SelectionOp
import com.tzerone.tzphotoedit.engine.CutoutEngine.applyComputedMask
import com.tzerone.tzphotoedit.engine.CutoutEngine.applyMaskBuffer
import com.tzerone.tzphotoedit.engine.CutoutEngine.colorNear
import com.tzerone.tzphotoedit.engine.CutoutEngine.combineMaskValue
import com.tzerone.tzphotoedit.engine.CutoutEngine.computeAutoSubjectMask
import com.tzerone.tzphotoedit.engine.CutoutEngine.computeColorRangeMask
import com.tzerone.tzphotoedit.engine.CutoutEngine.computeMagicWandMask
import com.tzerone.tzphotoedit.engine.CutoutEngine.enforceCanvasBounds

internal fun CutoutEngine.computeMagicWandMaskImpl(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }
): ByteArray? {
    val total = w * h
    if (w <= 0 || h <= 0 || pixels.size != total || existingMask.size != total) return null
    if (tapX !in 0 until w || tapY !in 0 until h) return null
    val start = tapY * w + tapX
    if (allowedMask != null && allowedMask.size == total && !allowedMask[start]) return null
    if (isCancelled()) return null

    val seed = pixels[start]
    val sr = (seed ushr 16) and 0xFF
    val sg = (seed ushr 8) and 0xFF
    val sb = seed and 0xFF
    val sa = (seed ushr 24) and 0xFF
    val tolSq = tolerance.coerceIn(0, 255).let { it * it * 4 }

    val region = ByteArray(total)
    val seen = BooleanArray(total)
    val stack = IntArray(total)
    var top = 0
    stack[top++] = start
    seen[start] = true

    while (top > 0) {
        if ((top and 1023) == 0 && isCancelled()) return null
        val i = stack[--top]
        region[i] = 255.toByte()
        val x = i % w
        val y = i / w
        if (x > 0) {
            val n = i - 1
            if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                seen[n] = true
                stack[top++] = n
            }
        }
        if (x < w - 1) {
            val n = i + 1
            if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                seen[n] = true
                stack[top++] = n
            }
        }
        if (y > 0) {
            val n = i - w
            if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                seen[n] = true
                stack[top++] = n
            }
        }
        if (y < h - 1) {
            val n = i + w
            if (!seen[n] && colorNear(pixels[n], sr, sg, sb, sa, tolSq)) {
                seen[n] = true
                stack[top++] = n
            }
        }
    }

    val out = existingMask.copyOf()
    applyMaskBuffer(out, region, op)
    return out
}

internal fun CutoutEngine.computeColorRangeMaskImpl(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }
): ByteArray? {
    val total = w * h
    if (w <= 0 || h <= 0 || pixels.size != total || existingMask.size != total) return null
    if (tapX !in 0 until w || tapY !in 0 until h) return null
    val start = tapY * w + tapX
    if (allowedMask != null && allowedMask.size == total && !allowedMask[start]) return null

    val seed = pixels[start]
    val sr = (seed ushr 16) and 0xFF
    val sg = (seed ushr 8) and 0xFF
    val sb = seed and 0xFF
    val sa = (seed ushr 24) and 0xFF
    val maxD = max(1f, tolerance.coerceIn(0, 255) * 2f)

    val out = ByteArray(total)
    for (i in 0 until total) {
        if ((i and 4095) == 0 && isCancelled()) return null
        val c = pixels[i]
        val dr = ((c ushr 16) and 0xFF) - sr
        val dg = ((c ushr 8) and 0xFF) - sg
        val db = (c and 0xFF) - sb
        val da = ((c ushr 24) and 0xFF) - sa
        val d = sqrt((dr * dr + dg * dg + db * db + da * da).toFloat())
        val alpha = if (d <= maxD) {
            val soft = ((1f - (d / maxD) * 0.35f) * 255f).roundToInt().coerceIn(0, 255)
            if (d < maxD * 0.7f) 255 else soft
        } else 0
        out[i] = combineMaskValue(existingMask[i].toInt() and 0xFF, alpha, op).toByte()
    }
    return out
}

internal fun CutoutEngine.computeAutoSubjectMaskImpl(
        pixels: IntArray,
        existingMask: ByteArray,
        w: Int,
        h: Int,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp,
        allowedMask: BooleanArray? = null,
        isCancelled: () -> Boolean = { false }
): ByteArray? {
    val total = w * h
    if (w <= 0 || h <= 0 || pixels.size != total || existingMask.size != total) return null
    if (tapX !in 0 until w || tapY !in 0 until h) return null
    val start = tapY * w + tapX
    if (allowedMask != null && allowedMask.size == total && !allowedMask[start]) return null

    var transparentCount = 0
    for (i in 0 until total step 13) {
        if (((pixels[i] ushr 24) and 0xFF) < 24) transparentCount++
    }
    val region = ByteArray(total)
    if (transparentCount > total / 130) {
        val seedAlpha = (pixels[start] ushr 24) and 0xFF
        if (seedAlpha >= 24) {
            val seen = BooleanArray(total)
            val stack = IntArray(total)
            var top = 0
            seen[start] = true
            stack[top++] = start
            while (top > 0) {
                if ((top and 1023) == 0 && isCancelled()) return null
                val i = stack[--top]
                region[i] = ((pixels[i] ushr 24) and 0xFF).toByte()
                val x = i % w
                val y = i / w
                if (x > 0 && !seen[i - 1] && ((pixels[i - 1] ushr 24) and 0xFF) >= 24) {
                    seen[i - 1] = true; stack[top++] = i - 1
                }
                if (x < w - 1 && !seen[i + 1] && ((pixels[i + 1] ushr 24) and 0xFF) >= 24) {
                    seen[i + 1] = true; stack[top++] = i + 1
                }
                if (y > 0 && !seen[i - w] && ((pixels[i - w] ushr 24) and 0xFF) >= 24) {
                    seen[i - w] = true; stack[top++] = i - w
                }
                if (y < h - 1 && !seen[i + w] && ((pixels[i + w] ushr 24) and 0xFF) >= 24) {
                    seen[i + w] = true; stack[top++] = i + w
                }
            }
            val out = existingMask.copyOf()
            applyMaskBuffer(out, region, op)
            return out
        }
    }

    val corners = intArrayOf(
        pixels[0], pixels[w - 1], pixels[(h - 1) * w], pixels[total - 1]
    )
    var br = 0; var bg = 0; var bb = 0
    for (c in corners) {
        br += (c ushr 16) and 0xFF
        bg += (c ushr 8) and 0xFF
        bb += c and 0xFF
    }
    br /= 4; bg /= 4; bb /= 4

    val tapCol = pixels[start]
    val tr = (tapCol ushr 16) and 0xFF
    val tg = (tapCol ushr 8) and 0xFF
    val tb = tapCol and 0xFF
    val tapDistFromBg = hypot(
        (tr - br).toFloat(),
        hypot((tg - bg).toFloat(), (tb - bb).toFloat())
    )
    val tolSq = max(24, tolerance + 16).let { it * it * 4 }

    if (tapDistFromBg < tolerance * 1.4f) {
        return computeMagicWandMask(
            pixels = pixels,
            existingMask = existingMask,
            w = w,
            h = h,
            tapX = tapX,
            tapY = tapY,
            tolerance = max(24, tolerance + 10),
            op = op,
            allowedMask = allowedMask,
            isCancelled = isCancelled
        )
    }

    val isBg = BooleanArray(total)
    val stack = IntArray(total)
    var top = 0
    fun trySeed(idx: Int) {
        if (!isBg[idx] && colorNear(pixels[idx], br, bg, bb, 255, tolSq)) {
            isBg[idx] = true
            stack[top++] = idx
        }
    }
    for (x in 0 until w) {
        trySeed(x)
        trySeed((h - 1) * w + x)
    }
    for (y in 0 until h) {
        trySeed(y * w)
        trySeed(y * w + (w - 1))
    }
    while (top > 0) {
        if ((top and 1023) == 0 && isCancelled()) return null
        val i = stack[--top]
        val x = i % w
        val y = i / w
        if (x > 0) trySeed(i - 1)
        if (x < w - 1) trySeed(i + 1)
        if (y > 0) trySeed(i - w)
        if (y < h - 1) trySeed(i + w)
    }
    for (i in 0 until total) {
        region[i] = if (isBg[i]) 0 else 255.toByte()
    }
    val out = existingMask.copyOf()
    applyMaskBuffer(out, region, op)
    return out
}

internal fun CutoutEngine.selectColorRangeImpl(
        session: CutoutSession,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp
    ) {
    if (!session.ensureValidBuffers()) return
    val computed = computeColorRangeMask(
        pixels = session.pixels,
        existingMask = session.mask,
        w = session.w,
        h = session.h,
        tapX = tapX,
        tapY = tapY,
        tolerance = tolerance,
        op = op,
        allowedMask = session.canvasAllowedMask
    ) ?: return
    applyComputedMask(session, computed)
}

internal fun CutoutEngine.selectAutoSubjectImpl(
        session: CutoutSession,
        tapX: Int,
        tapY: Int,
        tolerance: Int,
        op: SelectionOp
    ) {
    if (!session.ensureValidBuffers()) return
    val computed = computeAutoSubjectMask(
        pixels = session.pixels,
        existingMask = session.mask,
        w = session.w,
        h = session.h,
        tapX = tapX,
        tapY = tapY,
        tolerance = tolerance,
        op = op,
        allowedMask = session.canvasAllowedMask
    ) ?: return
    applyComputedMask(session, computed)
}

internal fun CutoutEngine.colorNearImpl(c: Int, sr: Int, sg: Int, sb: Int, sa: Int, tolSq: Int): Boolean {
    val dr = ((c ushr 16) and 0xFF) - sr
    val dg = ((c ushr 8) and 0xFF) - sg
    val db = (c and 0xFF) - sb
    val da = ((c ushr 24) and 0xFF) - sa
    return dr * dr + dg * dg + db * db + da * da <= tolSq
}

internal fun CutoutEngine.invertSelectionImpl(session: CutoutSession) {
    if (!session.ensureValidBuffers()) return
    for (i in session.mask.indices) {
        val v = session.mask[i].toInt() and 0xFF
        session.mask[i] = (255 - v).toByte()
    }
    session.snapshotBaseMask()
    enforceCanvasBounds(session)
    session.updateOverlay()
}

internal fun CutoutEngine.separableBoxBlurImpl(src: IntArray, w: Int, h: Int, radius: Int): IntArray {
    val f = radius.coerceIn(1, 80)
    val tmp = IntArray(w * h)
    val out = IntArray(w * h)
    val diam = f * 2 + 1
    for (y in 0 until h) {
        val row = y * w
        var sum = 0
        for (kx in -f..f) {
            sum += src[row + kx.coerceIn(0, w - 1)]
        }
        for (x in 0 until w) {
            tmp[row + x] = sum / diam
            val rem = src[row + (x - f).coerceIn(0, w - 1)]
            val add = src[row + (x + f + 1).coerceIn(0, w - 1)]
            sum += add - rem
        }
    }
    for (x in 0 until w) {
        var sum = 0
        for (ky in -f..f) {
            sum += tmp[ky.coerceIn(0, h - 1) * w + x]
        }
        for (y in 0 until h) {
            out[y * w + x] = sum / diam
            val rem = tmp[(y - f).coerceIn(0, h - 1) * w + x]
            val add = tmp[(y + f + 1).coerceIn(0, h - 1) * w + x]
            sum += add - rem
        }
    }
    return out
}

