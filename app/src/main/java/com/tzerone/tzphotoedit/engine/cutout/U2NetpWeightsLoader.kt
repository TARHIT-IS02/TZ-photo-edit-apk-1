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
import com.tzerone.tzphotoedit.engine.U2NetpEngine.ASSET_CANDIDATES
import com.tzerone.tzphotoedit.engine.U2NetpEngine.BN_EPS
import com.tzerone.tzphotoedit.engine.U2NetpEngine.FusedConv
import com.tzerone.tzphotoedit.engine.U2NetpEngine.RsuBlock
import com.tzerone.tzphotoedit.engine.U2NetpEngine.U2NetpWeights
import com.tzerone.tzphotoedit.engine.U2NetpEngine.buildWeights
import com.tzerone.tzphotoedit.engine.U2NetpEngine.cachedWeights
import com.tzerone.tzphotoedit.engine.U2NetpEngine.modelLock
import com.tzerone.tzphotoedit.engine.U2NetpEngine.openModelBytes
import com.tzerone.tzphotoedit.engine.U2NetpEngine.parseLegacyPth
import com.tzerone.tzphotoedit.engine.U2NetpEngine.parseZipPth
import com.tzerone.tzphotoedit.engine.U2NetpEngine.readAllBytes

internal fun U2NetpEngine.loadWeightsImpl(context: Context): U2NetpWeights? {
    cachedWeights?.get()?.let { return it }
    synchronized(modelLock) {
        cachedWeights?.get()?.let { return it }
        val raw = openModelBytes(context) ?: return null
        val stateMap = runCatching {
            if (raw.size >= 4 && raw[0] == 0x50.toByte() && raw[1] == 0x4B.toByte() &&
                raw[2] == 0x03.toByte() && raw[3] == 0x04.toByte()
            ) {
                parseZipPth(raw)
            } else {
                parseLegacyPth(raw)
            }
        }.getOrNull() ?: return null

        val built = runCatching { buildWeights(stateMap) }.getOrNull() ?: return null
        cachedWeights = SoftReference(built)
        return built
    }
}

internal fun U2NetpEngine.openModelBytesImpl(context: Context): ByteArray? {
    val am = context.assets
    for (path in ASSET_CANDIDATES) {
        val bytes = runCatching {
            am.open(path).use { stream -> readAllBytes(BufferedInputStream(stream, 65536)) }
        }.getOrNull()
        if (bytes != null && bytes.isNotEmpty()) return bytes
    }
    return null
}

internal fun U2NetpEngine.readAllBytesImpl(input: InputStream): ByteArray {
    val bos = ByteArrayOutputStream(max(4096, input.available()))
    val buf = ByteArray(65536)
    while (true) {
        val r = input.read(buf)
        if (r <= 0) break
        bos.write(buf, 0, r)
    }
    return bos.toByteArray()
}

internal fun U2NetpEngine.buildWeightsImpl(m: Map<String, FloatArray>): U2NetpWeights {
    fun fusedRebn(prefix: String, inCh: Int, outCh: Int, dirate: Int): FusedConv {
        val cw = m.getValue("$prefix.conv_s1.weight")
        val cb = m.getValue("$prefix.conv_s1.bias")
        val bw = m.getValue("$prefix.bn_s1.weight")
        val bb = m.getValue("$prefix.bn_s1.bias")
        val bm = m.getValue("$prefix.bn_s1.running_mean")
        val bv = m.getValue("$prefix.bn_s1.running_var")

        val fw = FloatArray(cw.size)
        val fb = FloatArray(outCh)
        val fanIn = inCh * 9
        for (oc in 0 until outCh) {
            val scale = bw[oc] / sqrt(bv[oc] + BN_EPS)
            fb[oc] = (cb[oc] - bm[oc]) * scale + bb[oc]
            val off = oc * fanIn
            for (j in 0 until fanIn) {
                fw[off + j] = cw[off + j] * scale
            }
        }
        return FusedConv(outCh, inCh, 3, dirate, relu = true, fw, fb)
    }

    fun plainConv(prefix: String, inCh: Int, outCh: Int, k: Int): FusedConv {
        val cw = m.getValue("$prefix.weight")
        val cb = m.getValue("$prefix.bias")
        return FusedConv(outCh, inCh, k, dilation = 1, relu = false, cw, cb)
    }

    fun buildRsu(stage: String, l: Int, inCh: Int, midCh: Int, outCh: Int): RsuBlock {
        val convIn = fusedRebn("$stage.rebnconvin", inCh, outCh, 1)
        val enc = Array(l - 1) { idx ->
            val num = idx + 1
            val ic = if (num == 1) outCh else midCh
            fusedRebn("$stage.rebnconv$num", ic, midCh, 1)
        }
        val bottom = fusedRebn("$stage.rebnconv$l", midCh, midCh, 2)
        val dec = Array(l - 1) { idx ->
            val num = (l - 1) - idx
            val oc = if (num == 1) outCh else midCh
            fusedRebn("$stage.rebnconv${num}d", midCh * 2, oc, 1)
        }
        return RsuBlock(convIn, enc, bottom, dec, isFlat = false)
    }

    fun buildRsu4F(stage: String, inCh: Int, midCh: Int, outCh: Int): RsuBlock {
        val convIn = fusedRebn("$stage.rebnconvin", inCh, outCh, 1)
        val enc = arrayOf(
            fusedRebn("$stage.rebnconv1", outCh, midCh, 1),
            fusedRebn("$stage.rebnconv2", midCh, midCh, 2),
            fusedRebn("$stage.rebnconv3", midCh, midCh, 4)
        )
        val bottom = fusedRebn("$stage.rebnconv4", midCh, midCh, 8)
        val dec = arrayOf(
            fusedRebn("$stage.rebnconv3d", midCh * 2, midCh, 4),
            fusedRebn("$stage.rebnconv2d", midCh * 2, midCh, 2),
            fusedRebn("$stage.rebnconv1d", midCh * 2, outCh, 1)
        )
        return RsuBlock(convIn, enc, bottom, dec, isFlat = true)
    }

    return U2NetpWeights(
        stage1 = buildRsu("stage1", 7, 3, 16, 64),
        stage2 = buildRsu("stage2", 6, 64, 16, 64),
        stage3 = buildRsu("stage3", 5, 64, 16, 64),
        stage4 = buildRsu("stage4", 4, 64, 16, 64),
        stage5 = buildRsu4F("stage5", 64, 16, 64),
        stage6 = buildRsu4F("stage6", 64, 16, 64),
        stage5d = buildRsu4F("stage5d", 128, 16, 64),
        stage4d = buildRsu("stage4d", 4, 128, 16, 64),
        stage3d = buildRsu("stage3d", 5, 128, 16, 64),
        stage2d = buildRsu("stage2d", 6, 128, 16, 64),
        stage1d = buildRsu("stage1d", 7, 128, 16, 64),
        side1 = plainConv("side1", 64, 1, 3),
        side2 = plainConv("side2", 64, 1, 3),
        side3 = plainConv("side3", 64, 1, 3),
        side4 = plainConv("side4", 64, 1, 3),
        side5 = plainConv("side5", 64, 1, 3),
        side6 = plainConv("side6", 64, 1, 3),
        outConv = plainConv("outconv", 6, 1, 1)
    )
}

