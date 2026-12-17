package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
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

object RetouchEngine {

    enum class RetouchMode(val label: String) {
        HEAL("Heal"),
        DODGE("Dodge"),
        BURN("Burn"),
        BLUR("Blur"),
        MOSAIC("Mosaic")
    }

    private class RetouchScratch {
        var srcBuf = IntArray(0)
        var outBuf = IntArray(0)

        fun ensureSize(size: Int) {
            if (srcBuf.size < size) {
                srcBuf = IntArray(size)
                outBuf = IntArray(size)
            }
        }
    }

    private val scratchHolder = ThreadLocal.withInitial { RetouchScratch() }

    class RetouchSession(
        val initialBmp: Bitmap,
        var workBmp: Bitmap,
        val w: Int,
        val h: Int
    ) {
        var hasChanges: Boolean = false
        fun reset() {
            if (initialBmp.isRecycled || workBmp.isRecycled) return
            val c = Canvas(workBmp)
            c.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
            c.drawBitmap(initialBmp, 0f, 0f, null)
            hasChanges = false
        }

        fun recycle() {
            if (!initialBmp.isRecycled) initialBmp.recycle()
            if (!workBmp.isRecycled) workBmp.recycle()
        }
    }

    fun createSession(src: Bitmap): RetouchSession {
        val swSrc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            src.config == Bitmap.Config.HARDWARE
        ) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            src
        }
        val maxSides = floatArrayOf(4096f, 3072f, 2560f, 2048f, 1536f)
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
                    return RetouchSession(init, work, w, h)
                } catch (oom: OutOfMemoryError) {
                    lastOom = oom
                    scaled?.let { if (it !== swSrc && !it.isRecycled) it.recycle() }
                    work?.let { if (it !== swSrc && !it.isRecycled) it.recycle() }
                    PixelLabRenderer.trimMemoryCritical()
                }
            }
            throw lastOom ?: OutOfMemoryError("Unable to allocate RetouchSession")
        } finally {
            if (swSrc !== src && !swSrc.isRecycled) swSrc.recycle()
        }
    }

    fun retouchSegment(
        bmp: Bitmap,
        mode: RetouchMode,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        radiusPx: Float,
        strengthPct: Int,
        opacityPct: Int = 100
    ) {
        if (bmp.isRecycled) return
        val r = max(3f, radiusPx)
        val dist = hypot(bx - ax, by - ay)
        val step = max(2f, r * 0.38f)
        val n = min(14, max(1, ceil(dist / step).toInt()))
        val dx = (bx - ax) / n
        val dy = (by - ay) / n
        val strength = strengthPct.coerceIn(5, 100) / 100f
        val opacity = opacityPct.coerceIn(1, 100) / 100f

        val pad = when (mode) {
            RetouchMode.HEAL -> max(6, (r * 0.35f).roundToInt())
            RetouchMode.BLUR -> 3
            else -> 1
        }
        val sx = max(0, floor(min(ax, bx) - r - pad).toInt())
        val sy = max(0, floor(min(ay, by) - r - pad).toInt())
        val ex = min(bmp.width, ceil(max(ax, bx) + r + pad).toInt())
        val ey = min(bmp.height, ceil(max(ay, by) + r + pad).toInt())
        val w = ex - sx
        val h = ey - sy
        if (w < 2 || h < 2) return

        val count = w * h
        val sc = scratchHolder.get() ?: RetouchScratch().also { scratchHolder.set(it) }
        sc.ensureSize(count)
        val src = sc.srcBuf
        val out = sc.outBuf
        bmp.getPixels(src, 0, w, sx, sy, w, h)
        System.arraycopy(src, 0, out, 0, count)
        for (i in 0..n) {
            retouchDabInRegion(src, out, sx, sy, w, h, mode, ax + dx * i, ay + dy * i, r, pad, strength, opacity)
            if (i < n) System.arraycopy(out, 0, src, 0, count)
        }
        bmp.setPixels(out, 0, w, sx, sy, w, h)
    }

    private fun retouchDabInRegion(
        src: IntArray,
        out: IntArray,
        sx: Int,
        sy: Int,
        w: Int,
        h: Int,
        mode: RetouchMode,
        cx: Float,
        cy: Float,
        r: Float,
        pad: Int,
        strength: Float,
        opacity: Float
    ) {
        val rr = r * r
        val block = max(4, (r * 0.28f).roundToInt())

        var ringR = 0
        var ringG = 0
        var ringB = 0
        var ringCnt = 0
        val localSy = max(0, floor(cy - r - pad - sy).toInt())
        val localEy = min(h - 1, ceil(cy + r + pad - sy).toInt())
        val localSx = max(0, floor(cx - r - pad - sx).toInt())
        val localEx = min(w - 1, ceil(cx + r + pad - sx).toInt())
        if (localEy < localSy || localEx < localSx) return

        if (mode == RetouchMode.HEAL) {
            val innerR2 = rr * 0.72f
            val outerR2 = (r + pad) * (r + pad)
            for (y in localSy..localEy step 2) {
                val wy = sy + y + 0.5f - cy
                val wy2 = wy * wy
                val row = y * w
                for (x in localSx..localEx step 2) {
                    val wx = sx + x + 0.5f - cx
                    val d2 = wx * wx + wy2
                    if (d2 in innerR2..outerR2) {
                        val px = src[row + x]
                        val a = (px ushr 24) and 0xFF
                        if (a > 16) {
                            ringR += (px ushr 16) and 0xFF
                            ringG += (px ushr 8) and 0xFF
                            ringB += px and 0xFF
                            ringCnt++
                        }
                    }
                }
            }
        }
        val avgRingR = if (ringCnt > 0) ringR / ringCnt else 0
        val avgRingG = if (ringCnt > 0) ringG / ringCnt else 0
        val avgRingB = if (ringCnt > 0) ringB / ringCnt else 0

        for (y in localSy..localEy) {
            val wy = sy + y + 0.5f - cy
            val wy2 = wy * wy
            val row = y * w
            for (x in localSx..localEx) {
                val wx = sx + x + 0.5f - cx
                val d2 = wx * wx + wy2
                if (d2 >= rr) continue
                val falloff = (1f - sqrt(d2) / r).coerceIn(0f, 1f)
                val f = falloff * falloff * strength * opacity
                val idx = row + x
                val px = src[idx]
                val a = (px ushr 24) and 0xFF
                if (a == 0) continue

                when (mode) {
                    RetouchMode.HEAL -> {
                        var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                        val kx0 = max(0, x - 3)
                        val kx1 = min(w - 1, x + 3)
                        val ky0 = max(0, y - 3)
                        val ky1 = min(h - 1, y + 3)
                        for (ky in ky0..ky1 step 2) {
                            val kRow = ky * w
                            for (kx in kx0..kx1 step 2) {
                                val kp = src[kRow + kx]
                                if (((kp ushr 24) and 0xFF) > 16) {
                                    sr += (kp ushr 16) and 0xFF
                                    sg += (kp ushr 8) and 0xFF
                                    sb += kp and 0xFF
                                    cnt++
                                }
                            }
                        }
                        val localR = if (cnt > 0) sr / cnt else ((px ushr 16) and 0xFF)
                        val localG = if (cnt > 0) sg / cnt else ((px ushr 8) and 0xFF)
                        val localB = if (cnt > 0) sb / cnt else (px and 0xFF)
                        val targetR = if (ringCnt > 0) (localR * 0.65f + avgRingR * 0.35f) else localR.toFloat()
                        val targetG = if (ringCnt > 0) (localG * 0.65f + avgRingG * 0.35f) else localG.toFloat()
                        val targetB = if (ringCnt > 0) (localB * 0.65f + avgRingB * 0.35f) else localB.toFloat()
                        val blend = (f * 0.9f).coerceIn(0f, 1f)
                        val r0 = (px ushr 16) and 0xFF
                        val g0 = (px ushr 8) and 0xFF
                        val b0 = px and 0xFF
                        val rc = (r0 + (targetR - r0) * blend).roundToInt().coerceIn(0, 255)
                        val gc = (g0 + (targetG - g0) * blend).roundToInt().coerceIn(0, 255)
                        val bc = (b0 + (targetB - b0) * blend).roundToInt().coerceIn(0, 255)
                        out[idx] = (a shl 24) or (rc shl 16) or (gc shl 8) or bc
                    }
                    RetouchMode.DODGE -> {
                        val boost = 1f + f * 0.35f
                        val rc = min(255, (((px ushr 16) and 0xFF) * boost + f * 18f).roundToInt())
                        val gc = min(255, (((px ushr 8) and 0xFF) * boost + f * 18f).roundToInt())
                        val bc = min(255, ((px and 0xFF) * boost + f * 18f).roundToInt())
                        out[idx] = (a shl 24) or (rc shl 16) or (gc shl 8) or bc
                    }
                    RetouchMode.BURN -> {
                        val dim = max(0.2f, 1f - f * 0.28f)
                        val rc = (((px ushr 16) and 0xFF) * dim).roundToInt().coerceIn(0, 255)
                        val gc = (((px ushr 8) and 0xFF) * dim).roundToInt().coerceIn(0, 255)
                        val bc = ((px and 0xFF) * dim).roundToInt().coerceIn(0, 255)
                        out[idx] = (a shl 24) or (rc shl 16) or (gc shl 8) or bc
                    }
                    RetouchMode.BLUR -> {
                        var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                        val kx0 = max(0, x - 2)
                        val kx1 = min(w - 1, x + 2)
                        val ky0 = max(0, y - 2)
                        val ky1 = min(h - 1, y + 2)
                        for (ky in ky0..ky1) {
                            val kRow = ky * w
                            for (kx in kx0..kx1) {
                                val kp = src[kRow + kx]
                                sr += (kp ushr 16) and 0xFF
                                sg += (kp ushr 8) and 0xFF
                                sb += kp and 0xFF
                                cnt++
                            }
                        }
                        if (cnt > 0) {
                            val blend = (f * 0.85f).coerceIn(0f, 1f)
                            val r0 = (px ushr 16) and 0xFF
                            val g0 = (px ushr 8) and 0xFF
                            val b0 = px and 0xFF
                            val rc = (r0 + (sr / cnt - r0) * blend).roundToInt().coerceIn(0, 255)
                            val gc = (g0 + (sg / cnt - g0) * blend).roundToInt().coerceIn(0, 255)
                            val bc = (b0 + (sb / cnt - b0) * blend).roundToInt().coerceIn(0, 255)
                            out[idx] = (a shl 24) or (rc shl 16) or (gc shl 8) or bc
                        }
                    }
                    RetouchMode.MOSAIC -> {
                        val bx0 = ((((sx + x) / block) * block) - sx).coerceIn(0, w - 1)
                        val by0 = ((((sy + y) / block) * block) - sy).coerceIn(0, h - 1)
                        val mPx = src[by0 * w + bx0]
                        if (opacity >= 0.98f) {
                            out[idx] = (a shl 24) or (mPx and 0x00FFFFFF)
                        } else {
                            val blend = (falloff * opacity).coerceIn(0f, 1f)
                            val r0 = (px ushr 16) and 0xFF
                            val g0 = (px ushr 8) and 0xFF
                            val b0 = px and 0xFF
                            val mr = (mPx ushr 16) and 0xFF
                            val mg = (mPx ushr 8) and 0xFF
                            val mb = mPx and 0xFF
                            val rc = (r0 + (mr - r0) * blend).roundToInt().coerceIn(0, 255)
                            val gc = (g0 + (mg - g0) * blend).roundToInt().coerceIn(0, 255)
                            val bc = (b0 + (mb - b0) * blend).roundToInt().coerceIn(0, 255)
                            out[idx] = (a shl 24) or (rc shl 16) or (gc shl 8) or bc
                        }
                    }
                }
            }
        }
    }

    fun saveRetouchBitmap(context: Context, bmp: Bitmap): String? {
        if (bmp.isRecycled) return null
        return runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val file = File(dir, "retouch_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.webp")
            FileOutputStream(file).use { out ->
                val fmt = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSLESS
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bmp.compress(fmt, 100, out)
            }
            file.absolutePath
        }.getOrNull()
    }
}
