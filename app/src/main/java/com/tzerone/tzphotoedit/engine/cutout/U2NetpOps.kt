package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.lang.ref.SoftReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.zip.ZipInputStream
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import com.tzerone.tzphotoedit.engine.U2NetpEngine.FusedConv
import com.tzerone.tzphotoedit.engine.U2NetpEngine.RsuBlock
import com.tzerone.tzphotoedit.engine.U2NetpEngine.Tensor
import com.tzerone.tzphotoedit.engine.U2NetpEngine.U2NetpWeights
import com.tzerone.tzphotoedit.engine.U2NetpEngine.concat
import com.tzerone.tzphotoedit.engine.U2NetpEngine.concatMulti
import com.tzerone.tzphotoedit.engine.U2NetpEngine.conv1x1
import com.tzerone.tzphotoedit.engine.U2NetpEngine.conv2d
import com.tzerone.tzphotoedit.engine.U2NetpEngine.conv3x3Dil1Range
import com.tzerone.tzphotoedit.engine.U2NetpEngine.conv3x3DilatedRange
import com.tzerone.tzphotoedit.engine.U2NetpEngine.maxPool2x2
import com.tzerone.tzphotoedit.engine.U2NetpEngine.pool
import com.tzerone.tzphotoedit.engine.U2NetpEngine.runRsu
import com.tzerone.tzphotoedit.engine.U2NetpEngine.upsampleBilinear
import com.tzerone.tzphotoedit.engine.U2NetpEngine.workerCount

internal fun U2NetpEngine.forwardImpl(w: U2NetpWeights, x: Tensor, isCancelled: () -> Boolean): Tensor? {
    // Encoder
    val hx1 = runRsu(w.stage1, x, isCancelled) ?: return null
    val hx = maxPool2x2(hx1)

    val hx2 = runRsu(w.stage2, hx, isCancelled) ?: return null
    val hx2p = maxPool2x2(hx2)

    val hx3 = runRsu(w.stage3, hx2p, isCancelled) ?: return null
    val hx3p = maxPool2x2(hx3)

    val hx4 = runRsu(w.stage4, hx3p, isCancelled) ?: return null
    val hx4p = maxPool2x2(hx4)

    val hx5 = runRsu(w.stage5, hx4p, isCancelled) ?: return null
    val hx5p = maxPool2x2(hx5)

    val hx6 = runRsu(w.stage6, hx5p, isCancelled) ?: return null
    val hx6up = upsampleBilinear(hx6, hx5.h, hx5.w)

    // Decoder
    val hx5d = runRsu(w.stage5d, concat(hx6up, hx5), isCancelled) ?: return null
    val hx5dup = upsampleBilinear(hx5d, hx4.h, hx4.w)

    val hx4d = runRsu(w.stage4d, concat(hx5dup, hx4), isCancelled) ?: return null
    val hx4dup = upsampleBilinear(hx4d, hx3.h, hx3.w)

    val hx3d = runRsu(w.stage3d, concat(hx4dup, hx3), isCancelled) ?: return null
    val hx3dup = upsampleBilinear(hx3d, hx2.h, hx2.w)

    val hx2d = runRsu(w.stage2d, concat(hx3dup, hx2), isCancelled) ?: return null
    val hx2dup = upsampleBilinear(hx2d, hx1.h, hx1.w)

    val hx1d = runRsu(w.stage1d, concat(hx2dup, hx1), isCancelled) ?: return null

    // Side outputs fused via 1x1 outconv
    val d1 = conv2d(hx1d, w.side1)
    val th = d1.h
    val tw = d1.w
    val d2 = upsampleBilinear(conv2d(hx2d, w.side2), th, tw)
    val d3 = upsampleBilinear(conv2d(hx3d, w.side3), th, tw)
    val d4 = upsampleBilinear(conv2d(hx4d, w.side4), th, tw)
    val d5 = upsampleBilinear(conv2d(hx5d, w.side5), th, tw)
    val d6 = upsampleBilinear(conv2d(hx6, w.side6), th, tw)
    if (isCancelled()) return null

    val catSides = concatMulti(arrayOf(d1, d2, d3, d4, d5, d6))
    val d0 = conv1x1(catSides, w.outConv)

    // Sigmoid + normPRED min-max normalization
    val arr = d0.data
    var mn = Float.POSITIVE_INFINITY
    var mx = Float.NEGATIVE_INFINITY
    for (i in arr.indices) {
        val v = arr[i].coerceIn(-30f, 30f)
        val s = 1f / (1f + exp(-v))
        arr[i] = s
        if (s < mn) mn = s
        if (s > mx) mx = s
    }
    val span = mx - mn
    if (span > 1e-4f) {
        val inv = 1f / span
        for (i in arr.indices) {
            arr[i] = ((arr[i] - mn) * inv).coerceIn(0f, 1f)
        }
    }
    return d0
}

internal fun U2NetpEngine.runRsuImpl(block: RsuBlock, x: Tensor, isCancelled: () -> Boolean): Tensor? {
    if (isCancelled()) return null
    val hxin = conv2d(x, block.convIn)
    val depth = block.enc.size
    val encOuts = arrayOfNulls<Tensor>(depth)

    var cur = hxin
    for (i in 0 until depth) {
        if (isCancelled()) return null
        val out = conv2d(cur, block.enc[i])
        encOuts[i] = out
        cur = if (!block.isFlat && i < depth - 1) maxPool2x2(out) else out
    }

    val bot = conv2d(cur, block.bottom)
    var decCur = bot
    for (i in 0 until depth) {
        if (isCancelled()) return null
        val skip = encOuts[depth - 1 - i] ?: return null
        val aligned = if (!block.isFlat && i > 0) upsampleBilinear(decCur, skip.h, skip.w) else decCur
        decCur = conv2d(concat(aligned, skip), block.dec[i])
    }

    // Residual sum: decCur + hxin
    val outData = decCur.data
    val inData = hxin.data
    for (i in outData.indices) {
        outData[i] += inData[i]
    }
    return decCur
}

// =========================================================================
// Low-level NCHW Operators
// =========================================================================

internal fun U2NetpEngine.conv1x1Impl(input: Tensor, layer: FusedConv): Tensor {
    val h = input.h
    val w = input.w
    val hw = h * w
    val inCh = layer.inCh
    val outCh = layer.outCh
    val out = FloatArray(outCh * hw)
    val x = input.data
    val wt = layer.weight
    val bs = layer.bias
    val relu = layer.relu

    for (oc in 0 until outCh) {
        val oOff = oc * hw
        val bVal = bs[oc]
        for (p in 0 until hw) out[oOff + p] = bVal
        val wRow = oc * inCh
        for (ic in 0 until inCh) {
            val weightVal = wt[wRow + ic]
            val iOff = ic * hw
            for (p in 0 until hw) {
                out[oOff + p] += x[iOff + p] * weightVal
            }
        }
        if (relu) {
            for (p in 0 until hw) {
                val v = out[oOff + p]
                if (v < 0f) out[oOff + p] = 0f
            }
        }
    }
    return Tensor(outCh, h, w, out)
}

internal fun U2NetpEngine.conv2dImpl(input: Tensor, layer: FusedConv): Tensor {
    if (layer.k == 1) return conv1x1(input, layer)
    val h = input.h
    val w = input.w
    val hw = h * w
    val outCh = layer.outCh
    val out = FloatArray(outCh * hw)

    val workUnits = outCh.toLong() * layer.inCh.toLong() * hw.toLong()
    if (workerCount > 1 && outCh >= 4 && workUnits >= 65_536L) {
        val chunks = min(workerCount, outCh)
        val latch = CountDownLatch(chunks)
        val step = (outCh + chunks - 1) / chunks
        for (t in 0 until chunks) {
            val startOc = t * step
            val endOc = min(outCh, startOc + step)
            if (startOc >= endOc) {
                latch.countDown()
                continue
            }
            pool.execute {
                try {
                    if (layer.dilation == 1) {
                        conv3x3Dil1Range(input.data, h, w, layer, out, startOc, endOc)
                    } else {
                        conv3x3DilatedRange(input.data, h, w, layer, out, startOc, endOc)
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
    } else {
        if (layer.dilation == 1) {
            conv3x3Dil1Range(input.data, h, w, layer, out, 0, outCh)
        } else {
            conv3x3DilatedRange(input.data, h, w, layer, out, 0, outCh)
        }
    }
    return Tensor(outCh, h, w, out)
}

internal fun U2NetpEngine.conv3x3Dil1RangeImpl(
        x: FloatArray,
        h: Int,
        w: Int,
        layer: FusedConv,
        out: FloatArray,
        startOc: Int,
        endOc: Int
    ) {
    val hw = h * w
    val inCh = layer.inCh
    val wt = layer.weight
    val bs = layer.bias
    val relu = layer.relu
    val wm1 = w - 1
    val hm1 = h - 1

    for (oc in startOc until endOc) {
        val oBase = oc * hw
        val bias = bs[oc]
        for (p in 0 until hw) out[oBase + p] = bias

        val wOcBase = oc * inCh * 9
        for (ic in 0 until inCh) {
            val iBase = ic * hw
            val wk = wOcBase + ic * 9
            val k0 = wt[wk]; val k1 = wt[wk + 1]; val k2 = wt[wk + 2]
            val k3 = wt[wk + 3]; val k4 = wt[wk + 4]; val k5 = wt[wk + 5]
            val k6 = wt[wk + 6]; val k7 = wt[wk + 7]; val k8 = wt[wk + 8]

            // Interior fast path (zero bounds checks)
            if (h >= 3 && w >= 3) {
                for (y in 1 until hm1) {
                    val rMid = iBase + y * w
                    val rTop = rMid - w
                    val rBot = rMid + w
                    val oRow = oBase + y * w
                    for (c in 1 until wm1) {
                        out[oRow + c] +=
                            x[rTop + c - 1] * k0 + x[rTop + c] * k1 + x[rTop + c + 1] * k2 +
                            x[rMid + c - 1] * k3 + x[rMid + c] * k4 + x[rMid + c + 1] * k5 +
                            x[rBot + c - 1] * k6 + x[rBot + c] * k7 + x[rBot + c + 1] * k8
                    }
                }
            }

            // Borders (top row, bottom row, left/right columns)
            for (y in 0 until h) {
                val isEdgeRow = (y == 0 || y == hm1)
                val oRow = oBase + y * w
                val ym1 = y - 1
                val yp1 = y + 1
                val rTop = if (ym1 >= 0) iBase + ym1 * w else -1
                val rMid = iBase + y * w
                val rBot = if (yp1 < h) iBase + yp1 * w else -1
                if (isEdgeRow) {
                    for (c in 0 until w) {
                        var acc = 0f
                        val hasL = c > 0
                        val hasR = c < wm1
                        if (rTop >= 0) {
                            if (hasL) acc += x[rTop + c - 1] * k0
                            acc += x[rTop + c] * k1
                            if (hasR) acc += x[rTop + c + 1] * k2
                        }
                        if (hasL) acc += x[rMid + c - 1] * k3
                        acc += x[rMid + c] * k4
                        if (hasR) acc += x[rMid + c + 1] * k5
                        if (rBot >= 0) {
                            if (hasL) acc += x[rBot + c - 1] * k6
                            acc += x[rBot + c] * k7
                            if (hasR) acc += x[rBot + c + 1] * k8
                        }
                        out[oRow + c] += acc
                    }
                } else {
                    // Left col (c = 0)
                    var accL = x[rMid] * k4
                    if (w > 1) accL += x[rMid + 1] * k5
                    if (rTop >= 0) {
                        accL += x[rTop] * k1
                        if (w > 1) accL += x[rTop + 1] * k2
                    }
                    if (rBot >= 0) {
                        accL += x[rBot] * k7
                        if (w > 1) accL += x[rBot + 1] * k8
                    }
                    out[oRow] += accL

                    // Right col (c = w - 1)
                    if (w > 1) {
                        val c = wm1
                        var accR = x[rMid + c - 1] * k3 + x[rMid + c] * k4
                        if (rTop >= 0) accR += x[rTop + c - 1] * k0 + x[rTop + c] * k1
                        if (rBot >= 0) accR += x[rBot + c - 1] * k6 + x[rBot + c] * k7
                        out[oRow + c] += accR
                    }
                }
            }
        }

        if (relu) {
            for (p in 0 until hw) {
                val v = out[oBase + p]
                if (v < 0f) out[oBase + p] = 0f
            }
        }
    }
}

internal fun U2NetpEngine.conv3x3DilatedRangeImpl(
        x: FloatArray,
        h: Int,
        w: Int,
        layer: FusedConv,
        out: FloatArray,
        startOc: Int,
        endOc: Int
    ) {
    val hw = h * w
    val inCh = layer.inCh
    val d = layer.dilation
    val wt = layer.weight
    val bs = layer.bias
    val relu = layer.relu

    for (oc in startOc until endOc) {
        val oBase = oc * hw
        val bias = bs[oc]
        for (p in 0 until hw) out[oBase + p] = bias
        val wOcBase = oc * inCh * 9

        for (ic in 0 until inCh) {
            val iBase = ic * hw
            val wk = wOcBase + ic * 9
            for (ky in 0 until 3) {
                val dy = (ky - 1) * d
                for (kx in 0 until 3) {
                    val kVal = wt[wk + ky * 3 + kx]
                    val dx = (kx - 1) * d
                    val yStart = max(0, -dy)
                    val yEnd = min(h, h - dy)
                    val xStart = max(0, -dx)
                    val xEnd = min(w, w - dx)
                    for (y in yStart until yEnd) {
                        val oRow = oBase + y * w
                        val iRow = iBase + (y + dy) * w + dx
                        for (c in xStart until xEnd) {
                            out[oRow + c] += x[iRow + c] * kVal
                        }
                    }
                }
            }
        }

        if (relu) {
            for (p in 0 until hw) {
                val v = out[oBase + p]
                if (v < 0f) out[oBase + p] = 0f
            }
        }
    }
}

internal fun U2NetpEngine.maxPool2x2Impl(input: Tensor): Tensor {
    val c = input.c
    val ih = input.h
    val iw = input.w
    val oh = (ih + 1) / 2 // ceil_mode = True
    val ow = (iw + 1) / 2
    val inHw = ih * iw
    val outHw = oh * ow
    val out = FloatArray(c * outHw)
    val x = input.data

    for (ch in 0 until c) {
        val iBase = ch * inHw
        val oBase = ch * outHw
        for (oy in 0 until oh) {
            val iy0 = oy * 2
            val iy1 = iy0 + 1
            val hasY1 = iy1 < ih
            val r0 = iBase + iy0 * iw
            val r1 = if (hasY1) iBase + iy1 * iw else r0
            val oRow = oBase + oy * ow
            for (ox in 0 until ow) {
                val ix0 = ox * 2
                val ix1 = ix0 + 1
                var m = x[r0 + ix0]
                if (ix1 < iw) {
                    val v = x[r0 + ix1]
                    if (v > m) m = v
                }
                if (hasY1) {
                    val v = x[r1 + ix0]
                    if (v > m) m = v
                    if (ix1 < iw) {
                        val v2 = x[r1 + ix1]
                        if (v2 > m) m = v2
                    }
                }
                out[oRow + ox] = m
            }
        }
    }
    return Tensor(c, oh, ow, out)
}

internal fun U2NetpEngine.upsampleBilinearImpl(input: Tensor, oh: Int, ow: Int): Tensor {
    val c = input.c
    val ih = input.h
    val iw = input.w
    if (ih == oh && iw == ow) return input
    val inHw = ih * iw
    val outHw = oh * ow
    val out = FloatArray(c * outHw)
    val x = input.data

    // PyTorch F.interpolate(..., mode='bilinear', align_corners=False)
    val scaleY = ih.toFloat() / oh.toFloat()
    val scaleX = iw.toFloat() / ow.toFloat()
    val y0Arr = IntArray(oh)
    val y1Arr = IntArray(oh)
    val fyArr = FloatArray(oh)
    for (oy in 0 until oh) {
        val sy = ((oy + 0.5f) * scaleY - 0.5f).coerceIn(0f, (ih - 1).toFloat())
        val y0 = sy.toInt()
        y0Arr[oy] = y0
        y1Arr[oy] = min(y0 + 1, ih - 1)
        fyArr[oy] = sy - y0
    }
    val x0Arr = IntArray(ow)
    val x1Arr = IntArray(ow)
    val fxArr = FloatArray(ow)
    for (ox in 0 until ow) {
        val sx = ((ox + 0.5f) * scaleX - 0.5f).coerceIn(0f, (iw - 1).toFloat())
        val x0 = sx.toInt()
        x0Arr[ox] = x0
        x1Arr[ox] = min(x0 + 1, iw - 1)
        fxArr[ox] = sx - x0
    }

    for (ch in 0 until c) {
        val iBase = ch * inHw
        val oBase = ch * outHw
        for (oy in 0 until oh) {
            val r0 = iBase + y0Arr[oy] * iw
            val r1 = iBase + y1Arr[oy] * iw
            val fy = fyArr[oy]
            val fy0 = 1f - fy
            val oRow = oBase + oy * ow
            for (ox in 0 until ow) {
                val x0 = x0Arr[ox]
                val x1 = x1Arr[ox]
                val fx = fxArr[ox]
                val top = x[r0 + x0] * (1f - fx) + x[r0 + x1] * fx
                val bot = x[r1 + x0] * (1f - fx) + x[r1 + x1] * fx
                out[oRow + ox] = top * fy0 + bot * fy
            }
        }
    }
    return Tensor(c, oh, ow, out)
}

internal fun U2NetpEngine.concatImpl(a: Tensor, b: Tensor): Tensor {
    val out = FloatArray(a.data.size + b.data.size)
    System.arraycopy(a.data, 0, out, 0, a.data.size)
    System.arraycopy(b.data, 0, out, a.data.size, b.data.size)
    return Tensor(a.c + b.c, a.h, a.w, out)
}

internal fun U2NetpEngine.concatMultiImpl(tensors: Array<Tensor>): Tensor {
    var totalLen = 0
    var totalCh = 0
    for (t in tensors) {
        totalLen += t.data.size
        totalCh += t.c
    }
    val out = FloatArray(totalLen)
    var pos = 0
    for (t in tensors) {
        System.arraycopy(t.data, 0, out, pos, t.data.size)
        pos += t.data.size
    }
    return Tensor(totalCh, tensors[0].h, tensors[0].w, out)
}

// =========================================================================
// PyTorch `.pth` Weight Loader (supports legacy protocol-2 & ZIP formats)
// =========================================================================

