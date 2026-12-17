package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import com.tzerone.tzphotoedit.model.MediaImportHelper
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object WarpEngine {

    enum class WarpMode { BRUSH, PAPER }

    const val GRID_N = 4

    private class WarpScratch {
        var outBuf = IntArray(0)
        var invXBuf = FloatArray(0)
        var invYBuf = FloatArray(0)
        var meshVerts = FloatArray(0)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        fun ensureRegionBuffers(size: Int) {
            if (outBuf.size < size) {
                outBuf = IntArray(size)
                invXBuf = FloatArray(size)
                invYBuf = FloatArray(size)
            }
        }

        fun ensureMeshVerts(size: Int): FloatArray {
            if (meshVerts.size < size) {
                meshVerts = FloatArray(size)
            }
            return meshVerts
        }
    }

    private val warpScratchHolder = ThreadLocal.withInitial { WarpScratch() }

    data class WarpSession(
        val initialPaddedBmp: Bitmap,
        var workBmp: Bitmap,
        var paperSrcBmp: Bitmap,
        var hiPaperSrcBmp: Bitmap?,
        val imgRectInBmp: RectF,
        val origRectInBmp: RectF = RectF(imgRectInBmp),
        val gridPts: MutableList<PointF>,
        val paddedCanvasW: Float,
        val paddedCanvasH: Float,
        val origLayerW: Float,
        val origLayerH: Float,
        val bmpW: Int = workBmp.width.coerceAtLeast(1),
        val bmpH: Int = workBmp.height.coerceAtLeast(1),
        var brushSrcPixels: IntArray = IntArray(workBmp.width.coerceAtLeast(1) * workBmp.height.coerceAtLeast(1)),
        var invX: FloatArray = FloatArray(workBmp.width.coerceAtLeast(1) * workBmp.height.coerceAtLeast(1)),
        var invY: FloatArray = FloatArray(workBmp.width.coerceAtLeast(1) * workBmp.height.coerceAtLeast(1)),
        var origSrcW: Int = workBmp.width.coerceAtLeast(1),
        var origSrcH: Int = workBmp.height.coerceAtLeast(1),
        var origSrcPixels: IntArray = IntArray(0),
        var sampleFromOrigSrc: Boolean = false,
        var lastActiveMode: WarpMode = WarpMode.BRUSH,
        var brushModified: Boolean = false,
        var paperModified: Boolean = false,
        var dirtyMinX: Int = Int.MAX_VALUE,
        var dirtyMinY: Int = Int.MAX_VALUE,
        var dirtyMaxX: Int = -1,
        var dirtyMaxY: Int = -1,
        var needsBicubicRefine: Boolean = false
    )

    data class TrimResult(
        val trimmedBmp: Bitmap,
        val centerOffsetCanvasX: Float,
        val centerOffsetCanvasY: Float,
        val newCanvasW: Float,
        val newCanvasH: Float
    )

    fun resetIdentityCoordinateField(session: WarpSession) {
        val w = session.bmpW
        val h = session.bmpH
        val ix = session.invX
        val iy = session.invY
        var idx = 0
        for (y in 0 until h) {
            val fy = y.toFloat()
            for (x in 0 until w) {
                ix[idx] = x.toFloat()
                iy[idx] = fy
                idx++
            }
        }
        session.dirtyMinX = Int.MAX_VALUE
        session.dirtyMinY = Int.MAX_VALUE
        session.dirtyMaxX = -1
        session.dirtyMaxY = -1
        session.needsBicubicRefine = false
    }

    fun snapshotBrushSourceFromWork(session: WarpSession) {
        val w = session.bmpW
        val h = session.bmpH
        if (!session.workBmp.isRecycled && session.workBmp.width == w && session.workBmp.height == h) {
            session.workBmp.getPixels(session.brushSrcPixels, 0, w, 0, 0, w, h)
        }
        if (session.paperModified && session.hiPaperSrcBmp?.isRecycled == false) {
            val bounds = extractNonZeroRect(session.workBmp)
            val hiPaperOut = renderHighResPaperBitmap(session, bounds)
            if (hiPaperOut != null && !hiPaperOut.isRecycled) {
                val hw = hiPaperOut.width.coerceAtLeast(1)
                val hh = hiPaperOut.height.coerceAtLeast(1)
                val newOrig = IntArray(hw * hh)
                hiPaperOut.getPixels(newOrig, 0, hw, 0, 0, hw, hh)
                hiPaperOut.recycle()
                session.origSrcPixels = newOrig
                session.origSrcW = hw
                session.origSrcH = hh
                session.origRectInBmp.set(
                    bounds.left.toFloat(),
                    bounds.top.toFloat(),
                    bounds.right.toFloat(),
                    bounds.bottom.toFloat()
                )
                session.sampleFromOrigSrc = true
            } else {
                session.sampleFromOrigSrc = false
            }
        } else {
            session.sampleFromOrigSrc = session.origSrcPixels.isNotEmpty()
        }
        session.brushModified = false
        session.paperModified = false
        session.lastActiveMode = WarpMode.BRUSH
        resetIdentityCoordinateField(session)
    }

    fun resetBrushSession(session: WarpSession) {
        val w = session.bmpW
        val h = session.bmpH
        if (!session.initialPaddedBmp.isRecycled && session.initialPaddedBmp.width == w && session.initialPaddedBmp.height == h) {
            session.initialPaddedBmp.getPixels(session.brushSrcPixels, 0, w, 0, 0, w, h)
        }
        session.origRectInBmp.set(session.imgRectInBmp)
        session.sampleFromOrigSrc = session.origSrcPixels.isNotEmpty()
        session.brushModified = false
        session.paperModified = false
        session.lastActiveMode = WarpMode.BRUSH
        resetIdentityCoordinateField(session)
    }

    fun createSession(
        src: Bitmap,
        layerW: Float,
        layerH: Float,
        canvasW: Float,
        canvasH: Float
    ): WarpSession {
        val swSrc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            src.config == Bitmap.Config.HARDWARE
        ) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            src
        }
        // Generous canvas-space padding so brush/paper warping never clips against original layer bounds
        val padCanvasX = max(layerW * 0.65f, canvasW * 0.40f).coerceAtLeast(80f)
        val padCanvasY = max(layerH * 0.65f, canvasH * 0.40f).coerceAtLeast(80f)
        val paddedCanvasW = layerW + padCanvasX * 2f
        val paddedCanvasH = layerH + padCanvasY * 2f

        val maxDims = floatArrayOf(2048f, 1536f, 1152f)
        var lastOom: OutOfMemoryError? = null
        try {
            for (maxBmpDim in maxDims) {
                var padded: Bitmap? = null
                var paperSrc: Bitmap? = null
                var hiOrigBmp: Bitmap? = null
                try {
                    val scaleToBmp = min(
                        maxBmpDim / max(paddedCanvasW, paddedCanvasH).coerceAtLeast(1f),
                        max(swSrc.width.toFloat() / layerW.coerceAtLeast(1f), swSrc.height.toFloat() / layerH.coerceAtLeast(1f))
                    ).coerceAtMost(maxBmpDim / max(paddedCanvasW, paddedCanvasH).coerceAtLeast(1f))
                        .coerceAtLeast(220f / max(paddedCanvasW, paddedCanvasH).coerceAtLeast(1f))

                    val dimCap = maxBmpDim.roundToInt().coerceAtLeast(220)
                    val bmpW = (paddedCanvasW * scaleToBmp).roundToInt().coerceIn(220, dimCap)
                    val bmpH = (paddedCanvasH * scaleToBmp).roundToInt().coerceIn(220, dimCap)

                    val imgW = (layerW * (bmpW / paddedCanvasW)).coerceAtLeast(16f)
                    val imgH = (layerH * (bmpH / paddedCanvasH)).coerceAtLeast(16f)
                    val left = (bmpW - imgW) * 0.5f
                    val top = (bmpH - imgH) * 0.5f
                    val imgRect = RectF(left, top, left + imgW, top + imgH)

                    padded = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                    val c = Canvas(padded)
                    c.drawBitmap(swSrc, null, imgRect, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))

                    paperSrc = Bitmap.createScaledBitmap(
                        swSrc,
                        imgW.roundToInt().coerceAtLeast(8),
                        imgH.roundToInt().coerceAtLeast(8),
                        true
                    )

                    // Preserve native high-resolution source pixels (up to 4096px) so brush/paper warps never blur on commit
                    val maxSrcSide = max(swSrc.width, swSrc.height).coerceAtLeast(1)
                    val srcCap = when {
                        dimCap >= 2048 -> 4096
                        dimCap >= 1536 -> 3072
                        else -> 2048
                    }
                    val origW: Int
                    val origH: Int
                    if (maxSrcSide <= srcCap) {
                        origW = swSrc.width.coerceAtLeast(1)
                        origH = swSrc.height.coerceAtLeast(1)
                        hiOrigBmp = swSrc.copy(Bitmap.Config.ARGB_8888, false)
                    } else {
                        val downScale = srcCap.toFloat() / maxSrcSide.toFloat()
                        origW = (swSrc.width * downScale).roundToInt().coerceAtLeast(8)
                        origH = (swSrc.height * downScale).roundToInt().coerceAtLeast(8)
                        hiOrigBmp = Bitmap.createScaledBitmap(swSrc, origW, origH, true)
                    }
                    val origPixels = IntArray(origW * origH)
                    hiOrigBmp.getPixels(origPixels, 0, origW, 0, 0, origW, origH)

                    val initialCopy = padded.copy(Bitmap.Config.ARGB_8888, false)
                    val sess = WarpSession(
                        initialPaddedBmp = initialCopy,
                        workBmp = padded,
                        paperSrcBmp = paperSrc,
                        hiPaperSrcBmp = hiOrigBmp,
                        imgRectInBmp = imgRect,
                        origRectInBmp = RectF(imgRect),
                        gridPts = createGridForRect(imgRect),
                        paddedCanvasW = paddedCanvasW,
                        paddedCanvasH = paddedCanvasH,
                        origLayerW = layerW,
                        origLayerH = layerH,
                        bmpW = bmpW,
                        bmpH = bmpH,
                        origSrcW = origW,
                        origSrcH = origH,
                        origSrcPixels = origPixels,
                        sampleFromOrigSrc = true
                    )
                    initialCopy.getPixels(sess.brushSrcPixels, 0, bmpW, 0, 0, bmpW, bmpH)
                    resetIdentityCoordinateField(sess)
                    return sess
                } catch (oom: OutOfMemoryError) {
                    lastOom = oom
                    if (padded != null && !padded.isRecycled) padded.recycle()
                    if (paperSrc != null && paperSrc !== swSrc && !paperSrc.isRecycled) paperSrc.recycle()
                    if (hiOrigBmp != null && hiOrigBmp !== swSrc && !hiOrigBmp.isRecycled) hiOrigBmp.recycle()
                    PixelLabRenderer.trimMemoryCritical()
                }
            }
            throw lastOom ?: OutOfMemoryError("Unable to allocate WarpSession")
        } finally {
            if (swSrc !== src && !swSrc.isRecycled) swSrc.recycle()
        }
    }

    fun createGridForRect(rect: RectF): MutableList<PointF> {
        val pts = ArrayList<PointF>(GRID_N * GRID_N)
        for (r in 0 until GRID_N) {
            val v = r / (GRID_N - 1f)
            for (c in 0 until GRID_N) {
                val u = c / (GRID_N - 1f)
                pts.add(PointF(rect.left + u * rect.width(), rect.top + v * rect.height()))
            }
        }
        return pts
    }

    fun extractNonZeroRect(bmp: Bitmap): Rect {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return Rect(0, 0, 1, 1)
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if (((row[x] ushr 24) and 0xFF) > 1) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) {
            return Rect(0, 0, w, h)
        }
        return Rect(
            max(0, minX - 2),
            max(0, minY - 2),
            min(w, maxX + 3),
            min(h, maxY + 3)
        )
    }

    fun buildPaperSourceFromWork(session: WarpSession): Pair<Bitmap, RectF> {
        val bounds = extractNonZeroRect(session.workBmp)
        val bmpW = session.workBmp.width.coerceAtLeast(1)
        val bmpH = session.workBmp.height.coerceAtLeast(1)
        val bw = bounds.width().coerceAtLeast(8).coerceAtMost(bmpW)
        val bh = bounds.height().coerceAtLeast(8).coerceAtMost(bmpH)
        val left = bounds.left.coerceIn(0, bmpW - bw)
        val top = bounds.top.coerceIn(0, bmpH - bh)
        val safeBounds = Rect(left, top, left + bw, top + bh)
        val sub = Bitmap.createBitmap(session.workBmp, left, top, bw, bh)

        if (session.brushModified) {
            val hiSub = renderHighResCroppedBrushBitmap(session, safeBounds)
            if (hiSub != null && !hiSub.isRecycled) {
                val oldHi = session.hiPaperSrcBmp
                if (oldHi != null && oldHi !== hiSub && !oldHi.isRecycled) oldHi.recycle()
                session.hiPaperSrcBmp = hiSub
            }
        } else if (session.hiPaperSrcBmp == null || session.hiPaperSrcBmp?.isRecycled == true) {
            if (session.origSrcPixels.isNotEmpty()) {
                val hi = runCatching {
                    Bitmap.createBitmap(session.origSrcW, session.origSrcH, Bitmap.Config.ARGB_8888).also {
                        it.setPixels(session.origSrcPixels, 0, session.origSrcW, 0, 0, session.origSrcW, session.origSrcH)
                    }
                }.getOrNull()
                if (hi != null) session.hiPaperSrcBmp = hi
            }
        }
        session.lastActiveMode = WarpMode.PAPER
        session.paperModified = false
        return sub to RectF(left.toFloat(), top.toFloat(), (left + bw).toFloat(), (top + bh).toFloat())
    }

    private fun renderHighResCroppedBrushBitmap(session: WarpSession, r: Rect): Bitmap? {
        val rw = r.width().coerceAtLeast(1)
        val rh = r.height().coerceAtLeast(1)
        val bmpW = session.bmpW.coerceAtLeast(1)
        val bmpH = session.bmpH.coerceAtLeast(1)
        val origPixels = session.origSrcPixels
        val origW = session.origSrcW.coerceAtLeast(1)
        val origH = session.origSrcH.coerceAtLeast(1)
        val origRect = session.origRectInBmp
        val origRectW = origRect.width().coerceAtLeast(1f)
        val origRectH = origRect.height().coerceAtLeast(1f)

        val desiredScale = if (session.sampleFromOrigSrc && origPixels.isNotEmpty()) {
            max(origW.toFloat() / origRectW, origH.toFloat() / origRectH).coerceIn(1f, 8f)
        } else 1f
        val maxCaps = intArrayOf(4096, 3072, 2048, 1440)
        for (cap in maxCaps) {
            val fitCap = cap.toFloat() / max(rw, rh).toFloat()
            val scale = min(desiredScale, fitCap).coerceAtLeast(1f)
            val outW = (rw * scale).roundToInt().coerceIn(rw, cap)
            val outH = (rh * scale).roundToInt().coerceIn(rh, cap)
            try {
                val outPixels = IntArray(outW * outH)
                val outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val invX = session.invX
                val invY = session.invY
                val useOrig = session.sampleFromOrigSrc && origPixels.isNotEmpty()
                val fallbackPixels = session.brushSrcPixels
                val invImgW = origW.toFloat() / origRectW
                val invImgH = origH.toFloat() / origRectH
                val rectLeft = origRect.left
                val rectTop = origRect.top
                val sx0 = r.left
                val sy0 = r.top
                val invScaleX = rw.toFloat() / outW.toFloat()
                val invScaleY = rh.toFloat() / outH.toFloat()
                val maxSrcX = (bmpW - 1).toFloat()
                val maxSrcY = (bmpH - 1).toFloat()

                for (y in 0 until outH) {
                    val fyBmp = sy0 + (y + 0.5f) * invScaleY - 0.5f
                    val by0 = floor(fyBmp).toInt().coerceIn(0, bmpH - 1)
                    val by1 = (by0 + 1).coerceIn(0, bmpH - 1)
                    val ty = (fyBmp - by0).coerceIn(0f, 1f)
                    val ity = 1f - ty
                    val row0 = by0 * bmpW
                    val row1 = by1 * bmpW
                    val outOff = y * outW

                    for (x in 0 until outW) {
                        val fxBmp = sx0 + (x + 0.5f) * invScaleX - 0.5f
                        val bx0 = floor(fxBmp).toInt().coerceIn(0, bmpW - 1)
                        val bx1 = (bx0 + 1).coerceIn(0, bmpW - 1)
                        val tx = (fxBmp - bx0).coerceIn(0f, 1f)
                        val itx = 1f - tx

                        val w00 = itx * ity
                        val w10 = tx * ity
                        val w01 = itx * ty
                        val w11 = tx * ty

                        var srcX = invX[row0 + bx0] * w00 + invX[row0 + bx1] * w10 +
                            invX[row1 + bx0] * w01 + invX[row1 + bx1] * w11
                        var srcY = invY[row0 + bx0] * w00 + invY[row0 + bx1] * w10 +
                            invY[row1 + bx0] * w01 + invY[row1 + bx1] * w11
                        if (srcX < 0f) srcX = 0f else if (srcX > maxSrcX) srcX = maxSrcX
                        if (srcY < 0f) srcY = 0f else if (srcY > maxSrcY) srcY = maxSrcY

                        outPixels[outOff + x] = if (useOrig) {
                            val ox = (srcX + 0.5f - rectLeft) * invImgW - 0.5f
                            val oy = (srcY + 0.5f - rectTop) * invImgH - 0.5f
                            if (ox < -1.5f || ox > origW + 0.5f || oy < -1.5f || oy > origH + 0.5f) {
                                0
                            } else {
                                sampleBicubicPremul(origPixels, origW, origH, ox, oy, zeroOutside = true)
                            }
                        } else {
                            sampleBicubicPremul(fallbackPixels, bmpW, bmpH, srcX, srcY, zeroOutside = false)
                        }
                    }
                }
                outBmp.setPixels(outPixels, 0, outW, 0, 0, outW, outH)
                return outBmp
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
            }
        }
        return null
    }

    private fun renderHighResPaperBitmap(session: WarpSession, r: Rect): Bitmap? {
        val hiSrc = session.hiPaperSrcBmp?.takeIf { !it.isRecycled } ?: return null
        val rw = r.width().coerceAtLeast(1)
        val rh = r.height().coerceAtLeast(1)
        val imgW = session.imgRectInBmp.width().coerceAtLeast(1f)
        val imgH = session.imgRectInBmp.height().coerceAtLeast(1f)
        val desiredScale = max(hiSrc.width.toFloat() / imgW, hiSrc.height.toFloat() / imgH).coerceIn(1f, 8f)
        val maxCaps = intArrayOf(4096, 3072, 2048, 1440)
        for (cap in maxCaps) {
            val fitCap = cap.toFloat() / max(rw, rh).toFloat()
            val scale = min(desiredScale, fitCap).coerceAtLeast(1f)
            val outW = (rw * scale).roundToInt().coerceIn(rw, cap)
            val outH = (rh * scale).roundToInt().coerceIn(rh, cap)
            var outBmp: Bitmap? = null
            try {
                outBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                val sx = outW.toFloat() / rw.toFloat()
                val sy = outH.toFloat() / rh.toFloat()
                val scaledGrid = session.gridPts.map { p ->
                    PointF((p.x - r.left) * sx, (p.y - r.top) * sy)
                }
                renderPaperMesh(hiSrc, outBmp, scaledGrid)
                return outBmp
            } catch (_: OutOfMemoryError) {
                if (outBmp != null && !outBmp.isRecycled) outBmp.recycle()
                PixelLabRenderer.trimMemoryCritical()
            }
        }
        return null
    }

    private fun sampleBicubicPremul(
        pixels: IntArray,
        w: Int,
        h: Int,
        fx: Float,
        fy: Float,
        zeroOutside: Boolean
    ): Int {
        val ix = floor(fx).toInt()
        val iy = floor(fy).toInt()
        val tx = fx - ix
        val ty = fy - iy

        val tx2 = tx * tx
        val tx3 = tx2 * tx
        val wx0 = -0.5f * tx + tx2 - 0.5f * tx3
        val wx1 = 1f - 2.5f * tx2 + 1.5f * tx3
        val wx2 = 0.5f * tx + 2f * tx2 - 1.5f * tx3
        val wx3 = -0.5f * tx2 + 0.5f * tx3

        val ty2 = ty * ty
        val ty3 = ty2 * ty
        val wy0 = -0.5f * ty + ty2 - 0.5f * ty3
        val wy1 = 1f - 2.5f * ty2 + 1.5f * ty3
        val wy2 = 0.5f * ty + 2f * ty2 - 1.5f * ty3
        val wy3 = -0.5f * ty2 + 0.5f * ty3

        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var sumA = 0f
        val wm1 = w - 1
        val hm1 = h - 1

        for (m in -1..2) {
            val wy = when (m) {
                -1 -> wy0
                0 -> wy1
                1 -> wy2
                else -> wy3
            }
            val sy = iy + m
            if (zeroOutside && (sy < 0 || sy > hm1)) continue
            val csy = sy.coerceIn(0, hm1)
            val rowOff = csy * w

            for (k in -1..2) {
                val wx = when (k) {
                    -1 -> wx0
                    0 -> wx1
                    1 -> wx2
                    else -> wx3
                }
                val sx = ix + k
                if (zeroOutside && (sx < 0 || sx > wm1)) continue
                val csx = sx.coerceIn(0, wm1)
                val p = pixels[rowOff + csx]
                val pa = (p ushr 24) and 0xFF
                if (pa == 0) continue
                val weight = wx * wy
                val a = pa * weight
                sumA += a
                sumR += ((p ushr 16) and 0xFF) * a
                sumG += ((p ushr 8) and 0xFF) * a
                sumB += (p and 0xFF) * a
            }
        }

        if (sumA <= 0.001f) return 0
        val aa = sumA.roundToInt().coerceIn(0, 255)
        val rrC = (sumR / sumA).roundToInt().coerceIn(0, 255)
        val ggC = (sumG / sumA).roundToInt().coerceIn(0, 255)
        val bbC = (sumB / sumA).roundToInt().coerceIn(0, 255)
        return (aa shl 24) or (rrC shl 16) or (ggC shl 8) or bbC
    }

    private fun sampleBilinearPremul(
        pixels: IntArray,
        w: Int,
        h: Int,
        fx: Float,
        fy: Float,
        zeroOutside: Boolean
    ): Int {
        val x0 = floor(fx).toInt()
        val y0 = floor(fy).toInt()
        val x1 = x0 + 1
        val y1 = y0 + 1
        val tx = fx - x0
        val ty = fy - y0
        val itx = 1f - tx
        val ity = 1f - ty
        val wm1 = w - 1
        val hm1 = h - 1

        var sumA = 0f
        var sumR = 0f
        var sumG = 0f
        var sumB = 0f

        val w00 = itx * ity
        val w10 = tx * ity
        val w01 = itx * ty
        val w11 = tx * ty

        if (!zeroOutside || (y0 in 0..hm1 && x0 in 0..wm1)) {
            val p = pixels[y0.coerceIn(0, hm1) * w + x0.coerceIn(0, wm1)]
            val pa = (p ushr 24) and 0xFF
            if (pa != 0) {
                val a = pa * w00
                sumA += a
                sumR += ((p ushr 16) and 0xFF) * a
                sumG += ((p ushr 8) and 0xFF) * a
                sumB += (p and 0xFF) * a
            }
        }
        if (!zeroOutside || (y0 in 0..hm1 && x1 in 0..wm1)) {
            val p = pixels[y0.coerceIn(0, hm1) * w + x1.coerceIn(0, wm1)]
            val pa = (p ushr 24) and 0xFF
            if (pa != 0) {
                val a = pa * w10
                sumA += a
                sumR += ((p ushr 16) and 0xFF) * a
                sumG += ((p ushr 8) and 0xFF) * a
                sumB += (p and 0xFF) * a
            }
        }
        if (!zeroOutside || (y1 in 0..hm1 && x0 in 0..wm1)) {
            val p = pixels[y1.coerceIn(0, hm1) * w + x0.coerceIn(0, wm1)]
            val pa = (p ushr 24) and 0xFF
            if (pa != 0) {
                val a = pa * w01
                sumA += a
                sumR += ((p ushr 16) and 0xFF) * a
                sumG += ((p ushr 8) and 0xFF) * a
                sumB += (p and 0xFF) * a
            }
        }
        if (!zeroOutside || (y1 in 0..hm1 && x1 in 0..wm1)) {
            val p = pixels[y1.coerceIn(0, hm1) * w + x1.coerceIn(0, wm1)]
            val pa = (p ushr 24) and 0xFF
            if (pa != 0) {
                val a = pa * w11
                sumA += a
                sumR += ((p ushr 16) and 0xFF) * a
                sumG += ((p ushr 8) and 0xFF) * a
                sumB += (p and 0xFF) * a
            }
        }

        if (sumA <= 0.001f) return 0
        val invA = 1f / sumA
        val aa = (sumA + 0.5f).toInt().coerceIn(0, 255)
        val rrC = (sumR * invA + 0.5f).toInt().coerceIn(0, 255)
        val ggC = (sumG * invA + 0.5f).toInt().coerceIn(0, 255)
        val bbC = (sumB * invA + 0.5f).toInt().coerceIn(0, 255)
        return (aa shl 24) or (rrC shl 16) or (ggC shl 8) or bbC
    }

    private fun resampleRegion(
        session: WarpSession,
        sx: Int,
        sy: Int,
        rw: Int,
        rh: Int,
        useBicubic: Boolean
    ) {
        val bmp = session.workBmp
        if (bmp.isRecycled || rw < 1 || rh < 1) return
        val sc = warpScratchHolder.get() ?: WarpScratch().also { warpScratchHolder.set(it) }
        sc.ensureRegionBuffers(rw * rh)
        val outBuf = sc.outBuf

        val bmpW = session.bmpW
        val bmpH = session.bmpH
        val invX = session.invX
        val invY = session.invY
        val useOrig = session.sampleFromOrigSrc && session.origSrcPixels.isNotEmpty()
        val imgRect = session.origRectInBmp
        val imgW = imgRect.width().coerceAtLeast(1f)
        val imgH = imgRect.height().coerceAtLeast(1f)
        val origPixels = session.origSrcPixels
        val origW = session.origSrcW
        val origH = session.origSrcH
        val fallbackPixels = session.brushSrcPixels
        val maxSrcX = (bmpW - 1).toFloat()
        val maxSrcY = (bmpH - 1).toFloat()
        val invImgW = origW.toFloat() / imgW
        val invImgH = origH.toFloat() / imgH
        val rectLeft = imgRect.left
        val rectTop = imgRect.top

        for (y in 0 until rh) {
            val gRowOff = (sy + y) * bmpW + sx
            val outOff = y * rw
            for (x in 0 until rw) {
                var fx = invX[gRowOff + x]
                var fy = invY[gRowOff + x]
                if (fx < 0f) fx = 0f else if (fx > maxSrcX) fx = maxSrcX
                if (fy < 0f) fy = 0f else if (fy > maxSrcY) fy = maxSrcY

                outBuf[outOff + x] = if (useOrig) {
                    val ox = (fx + 0.5f - rectLeft) * invImgW - 0.5f
                    val oy = (fy + 0.5f - rectTop) * invImgH - 0.5f
                    if (ox < -1.5f || ox > origW + 0.5f || oy < -1.5f || oy > origH + 0.5f) {
                        0
                    } else if (useBicubic) {
                        sampleBicubicPremul(origPixels, origW, origH, ox, oy, zeroOutside = true)
                    } else {
                        sampleBilinearPremul(origPixels, origW, origH, ox, oy, zeroOutside = true)
                    }
                } else if (useBicubic) {
                    sampleBicubicPremul(fallbackPixels, bmpW, bmpH, fx, fy, zeroOutside = false)
                } else {
                    sampleBilinearPremul(fallbackPixels, bmpW, bmpH, fx, fy, zeroOutside = false)
                }
            }
        }
        bmp.setPixels(outBuf, 0, rw, sx, sy, rw, rh)
    }

    fun refineDirtyRegionBicubic(session: WarpSession) {
        if (!session.needsBicubicRefine) return
        val sx = session.dirtyMinX.coerceIn(0, session.bmpW)
        val sy = session.dirtyMinY.coerceIn(0, session.bmpH)
        val ex = session.dirtyMaxX.coerceIn(0, session.bmpW)
        val ey = session.dirtyMaxY.coerceIn(0, session.bmpH)
        session.dirtyMinX = Int.MAX_VALUE
        session.dirtyMinY = Int.MAX_VALUE
        session.dirtyMaxX = -1
        session.dirtyMaxY = -1
        session.needsBicubicRefine = false
        val rw = ex - sx
        val rh = ey - sy
        if (rw >= 1 && rh >= 1) {
            resampleRegion(session, sx, sy, rw, rh, useBicubic = true)
        }
    }

    fun warpBrushSegment(
        session: WarpSession,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        radiusPx: Float,
        strengthPct: Int,
        interactive: Boolean = true
    ) {
        val bmp = session.workBmp
        if (bmp.isRecycled) return
        val r = max(2f, radiusPx)
        val dist = hypot(bx - ax, by - ay)
        if (dist < 0.5f) return
        val step = max(2.0f, r * 0.34f)
        val n = min(if (interactive) 4 else 10, max(1, ceil(dist / step).toInt()))
        val dx = (bx - ax) / n
        val dy = (by - ay) / n
        val k = max(0.05f, strengthPct.coerceIn(5, 100) / 100f)

        val bigR = ceil(r).toInt() + 2
        val sx = max(0, floor(min(ax, bx) - bigR).toInt())
        val sy = max(0, floor(min(ay, by) - bigR).toInt())
        val ex = min(session.bmpW, ceil(max(ax, bx) + bigR).toInt())
        val ey = min(session.bmpH, ceil(max(ay, by) + bigR).toInt())
        val rw = ex - sx
        val rh = ey - sy
        if (rw < 2 || rh < 2) return

        val sc = warpScratchHolder.get() ?: WarpScratch().also { warpScratchHolder.set(it) }
        sc.ensureRegionBuffers(rw * rh)
        val invXBuf = sc.invXBuf
        val invYBuf = sc.invYBuf

        val bmpW = session.bmpW
        val invX = session.invX
        val invY = session.invY
        val rr = r * r
        val invRR = 1f / rr
        val maxRelX = (rw - 1).toFloat()
        val maxRelY = (rh - 1).toFloat()
        val padX = ceil(kotlin.math.abs(dx) * k).toInt() + 2
        val padY = ceil(kotlin.math.abs(dy) * k).toInt() + 2

        for (i in 1..n) {
            val cx = ax + dx * i
            val cy = ay + dy * i
            val subSy = max(0, floor(cy - r - sy).toInt())
            val subEy = min(rh - 1, ceil(cy + r - sy).toInt())
            if (subEy < subSy) continue

            val copySx = max(0, floor(cx - r - sx).toInt() - padX)
            val copyEx = min(rw - 1, ceil(cx + r - sx).toInt() + padX)
            val copyW = (copyEx - copySx + 1).coerceAtLeast(0)
            if (copyW <= 0) continue

            val copySy = max(0, subSy - padY)
            val copyEy = min(rh - 1, subEy + padY)
            for (y in copySy..copyEy) {
                val srcOff = (sy + y) * bmpW + sx + copySx
                val dstOff = y * rw + copySx
                System.arraycopy(invX, srcOff, invXBuf, dstOff, copyW)
                System.arraycopy(invY, srcOff, invYBuf, dstOff, copyW)
            }

            for (y in subSy..subEy) {
                val uy = sy + y + 0.5f - cy
                val uySq = uy * uy
                val rem = rr - uySq
                if (rem <= 0f) continue
                val spanX = sqrt(rem)
                val subSx = max(0, floor(cx - spanX - sx - 0.5f).toInt())
                val subEx = min(rw - 1, ceil(cx + spanX - sx - 0.5f).toInt())
                val gRowOff = (sy + y) * bmpW + sx

                for (x in subSx..subEx) {
                    val ux = sx + x + 0.5f - cx
                    val t = (ux * ux + uySq) * invRR
                    if (t >= 1f) continue
                    val omt = 1f - t
                    val f = omt * omt * k
                    if (f < 0.0012f) continue
                    var fx = x - dx * f
                    var fy = y - dy * f
                    if (fx < 0f) fx = 0f else if (fx > maxRelX) fx = maxRelX
                    if (fy < 0f) fy = 0f else if (fy > maxRelY) fy = maxRelY

                    val x0 = fx.toInt()
                    val y0 = fy.toInt()
                    val x1 = if (x0 + 1 < rw) x0 + 1 else rw - 1
                    val y1 = if (y0 + 1 < rh) y0 + 1 else rh - 1
                    val tx = fx - x0
                    val ty = fy - y0
                    val itx = 1f - tx
                    val ity = 1f - ty

                    val i00 = y0 * rw + x0
                    val i10 = y0 * rw + x1
                    val i01 = y1 * rw + x0
                    val i11 = y1 * rw + x1
                    val w00 = itx * ity
                    val w10 = tx * ity
                    val w01 = itx * ty
                    val w11 = tx * ty

                    invX[gRowOff + x] = invXBuf[i00] * w00 + invXBuf[i10] * w10 + invXBuf[i01] * w01 + invXBuf[i11] * w11
                    invY[gRowOff + x] = invYBuf[i00] * w00 + invYBuf[i10] * w10 + invYBuf[i01] * w01 + invYBuf[i11] * w11
                }
            }
        }

        session.brushModified = true
        session.lastActiveMode = WarpMode.BRUSH
        resampleRegion(session, sx, sy, rw, rh, useBicubic = !interactive)
        if (interactive) {
            if (sx < session.dirtyMinX) session.dirtyMinX = sx
            if (sy < session.dirtyMinY) session.dirtyMinY = sy
            if (ex > session.dirtyMaxX) session.dirtyMaxX = ex
            if (ey > session.dirtyMaxY) session.dirtyMaxY = ey
            session.needsBicubicRefine = true
        }
    }

    fun renderPaperMesh(src: Bitmap, dst: Bitmap, grid: List<PointF>, subPerCell: Int = 8) {
        if (grid.size != GRID_N * GRID_N) return
        val canvas = Canvas(dst)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val meshCols = (GRID_N - 1) * subPerCell
        val meshRows = (GRID_N - 1) * subPerCell
        val invSub = 1f / subPerCell.toFloat()
        val sc = warpScratchHolder.get() ?: WarpScratch().also { warpScratchHolder.set(it) }
        val verts = sc.ensureMeshVerts((meshCols + 1) * (meshRows + 1) * 2)

        var idx = 0
        for (mr in 0..meshRows) {
            val cellR = min(GRID_N - 2, mr / subPerCell)
            val v = (mr - cellR * subPerCell) * invSub
            val rowBase = cellR * GRID_N
            for (mc in 0..meshCols) {
                val cellC = min(GRID_N - 2, mc / subPerCell)
                val u = (mc - cellC * subPerCell) * invSub
                val i00 = rowBase + cellC
                val a = grid[i00]
                val b = grid[i00 + 1]
                val c = grid[i00 + GRID_N]
                val d = grid[i00 + GRID_N + 1]
                val topX = a.x + (b.x - a.x) * u
                val topY = a.y + (b.y - a.y) * u
                val botX = c.x + (d.x - c.x) * u
                val botY = c.y + (d.y - c.y) * u
                verts[idx++] = topX + (botX - topX) * v
                verts[idx++] = topY + (botY - topY) * v
            }
        }
        canvas.drawBitmapMesh(src, meshCols, meshRows, verts, 0, null, 0, sc.paint)
    }

    fun trimAndMeasureResult(
        session: WarpSession,
        flipH: Boolean,
        flipV: Boolean,
        rotationDeg: Float
    ): TrimResult {
        val work = session.workBmp
        val r = extractNonZeroRect(work)
        val bw = work.width.coerceAtLeast(1).toFloat()
        val bh = work.height.coerceAtLeast(1).toFloat()

        val trimmed = when {
            session.lastActiveMode == WarpMode.PAPER && session.paperModified -> {
                renderHighResPaperBitmap(session, r)
                    ?: Bitmap.createBitmap(work, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
            }
            session.brushModified || (session.sampleFromOrigSrc && session.origSrcPixels.isNotEmpty()) -> {
                renderHighResCroppedBrushBitmap(session, r)
                    ?: Bitmap.createBitmap(work, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
            }
            else -> {
                Bitmap.createBitmap(work, r.left, r.top, r.width().coerceAtLeast(1), r.height().coerceAtLeast(1))
            }
        }

        val cropCenterU = (r.left + r.width() * 0.5f) / bw
        val cropCenterV = (r.top + r.height() * 0.5f) / bh

        // Account for flip when translating from bitmap local shift to rotated canvas space
        val lx = ((if (flipH) 1f - cropCenterU else cropCenterU) - 0.5f) * session.paddedCanvasW
        val ly = ((if (flipV) 1f - cropCenterV else cropCenterV) - 0.5f) * session.paddedCanvasH
        val rad = rotationDeg * PI / 180.0
        val dxCanvas = (lx * cos(rad) - ly * sin(rad)).toFloat()
        val dyCanvas = (lx * sin(rad) + ly * cos(rad)).toFloat()

        val newCanvasW = (r.width() / bw) * session.paddedCanvasW
        val newCanvasH = (r.height() / bh) * session.paddedCanvasH
        return TrimResult(
            trimmedBmp = trimmed,
            centerOffsetCanvasX = dxCanvas,
            centerOffsetCanvasY = dyCanvas,
            newCanvasW = max(16f, newCanvasW),
            newCanvasH = max(16f, newCanvasH)
        )
    }

    fun saveWarpedBitmap(context: Context, bmp: Bitmap): String? {
        if (bmp.isRecycled) return null
        return runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val file = File(dir, "warped_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.webp")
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
