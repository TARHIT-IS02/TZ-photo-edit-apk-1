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

/**
 * Pure-Kotlin, zero-native-dependency inference engine for the lightweight
 * pre-trained U2NETP (`u2netp.pth`, ~4.5 MB) salient object / background removal model.
 *
 * Reads the official PyTorch `.pth` weights directly from APK assets
 * (`app/src/main/assets/background_remover/u2netp.pth`), fuses BatchNorm2d into
 * Conv2d at load time, and runs multi-threaded NCHW float32 inference off the main thread.
 */
object U2NetpEngine {

    internal val ASSET_CANDIDATES = arrayOf(
        "background_remover/u2netp.pth",
        "u2netp.pth"
    )

    internal const val BN_EPS = 1e-5f
    internal const val MEAN_R = 0.485f
    internal const val MEAN_G = 0.456f
    internal const val MEAN_B = 0.406f
    internal const val STD_R = 0.229f
    internal const val STD_G = 0.224f
    internal const val STD_B = 0.225f

    internal val workerCount: Int = min(4, max(1, Runtime.getRuntime().availableProcessors() - 1))
    internal val pool by lazy {
        Executors.newFixedThreadPool(
            workerCount,
            ThreadFactory { r ->
                Thread(r, "u2netp-worker").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY
                }
            }
        )
    }

    internal val modelLock = Any()
    @Volatile
    internal var cachedWeights: SoftReference<U2NetpWeights>? = null

    internal val cachedSubjectMasks = object : android.util.LruCache<String, ByteArray>(4) {}

    fun trimMemory() {
        synchronized(modelLock) {
            cachedWeights = null
        }
        cachedSubjectMasks.evictAll()
    }

    fun prewarmWeights(context: Context) {
        runCatching { loadWeights(context.applicationContext) }
    }

    fun segmentSubjectMaskCached(
        context: Context,
        src: Bitmap,
        cacheKey: String,
        inputSize: Int = defaultInputSize(),
        isCancelled: () -> Boolean = { false }
    ): ByteArray? {
        cachedSubjectMasks.get(cacheKey)?.let { cached ->
            if (cached.size == src.width * src.height) return cached.copyOf()
        }
        val mask = segmentSubjectMask(context, src, inputSize, isCancelled) ?: return null
        if (mask.size == src.width * src.height) {
            cachedSubjectMasks.put(cacheKey, mask)
        }
        return mask.copyOf()
    }

    fun isModelAvailable(context: Context): Boolean {
        val am = context.assets
        for (path in ASSET_CANDIDATES) {
            val ok = runCatching {
                am.open(path).use { true }
            }.getOrDefault(false)
            if (ok) return true
        }
        return false
    }

    /**
     * Runs U2NETP foreground segmentation on [src] and returns a full-resolution
     * `[0..255]` alpha mask `ByteArray` (`src.width * src.height`), or `null` if
     * cancelled or if the model asset cannot be loaded.
     *
     * Must be called from a background thread.
     */
    fun segmentSubjectMask(
        context: Context,
        src: Bitmap,
        inputSize: Int = defaultInputSize(),
        isCancelled: () -> Boolean = { false }
    ): ByteArray? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        if (isCancelled()) return null

        val weights = loadWeights(context) ?: return null
        if (isCancelled()) return null

        val s = inputSize.coerceIn(192, 320)
        val input = preprocessBitmap(src, s) ?: return null
        if (isCancelled()) return null

        val probMap = forward(weights, input, isCancelled) ?: return null
        if (isCancelled()) return null

        return upsampleAndRefineMask(probMap.data, probMap.w, probMap.h, src.width, src.height, isCancelled)
    }

    internal fun defaultInputSize(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return if (cores >= 6) 320 else 256
    }

    // =========================================================================
    // Tensor & Layer structures
    // =========================================================================

    internal class Tensor(val c: Int, val h: Int, val w: Int, val data: FloatArray)

    internal class FusedConv(
        val outCh: Int,
        val inCh: Int,
        val k: Int,
        val dilation: Int,
        val relu: Boolean,
        val weight: FloatArray,
        val bias: FloatArray
    )

    internal class RsuBlock(
        val convIn: FusedConv,
        val enc: Array<FusedConv>,      // 1..(L-1)
        val bottom: FusedConv,          // L
        val dec: Array<FusedConv>,      // (L-1)d..1d
        val isFlat: Boolean             // true for RSU4F (no pooling/upsampling)
    )

    internal class U2NetpWeights(
        val stage1: RsuBlock,
        val stage2: RsuBlock,
        val stage3: RsuBlock,
        val stage4: RsuBlock,
        val stage5: RsuBlock,
        val stage6: RsuBlock,
        val stage5d: RsuBlock,
        val stage4d: RsuBlock,
        val stage3d: RsuBlock,
        val stage2d: RsuBlock,
        val stage1d: RsuBlock,
        val side1: FusedConv,
        val side2: FusedConv,
        val side3: FusedConv,
        val side4: FusedConv,
        val side5: FusedConv,
        val side6: FusedConv,
        val outConv: FusedConv
    )

    // =========================================================================
    // Preprocessing & Postprocessing
    // =========================================================================

    internal fun preprocessBitmap(src: Bitmap, size: Int): Tensor? {
        if (src.isRecycled) return null
        val safeSrc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            src.config == Bitmap.Config.HARDWARE
        ) {
            runCatching { src.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() ?: return null
        } else {
            src
        }
        val scaled = if (safeSrc.width == size && safeSrc.height == size) {
            safeSrc
        } else {
            runCatching { Bitmap.createScaledBitmap(safeSrc, size, size, true) }.getOrNull() ?: run {
                if (safeSrc !== src && !safeSrc.isRecycled) safeSrc.recycle()
                return null
            }
        }
        val readable = if (scaled.config == Bitmap.Config.ARGB_8888) {
            scaled
        } else {
            runCatching { scaled.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        }
        if (readable == null) {
            if (scaled !== safeSrc && !scaled.isRecycled) scaled.recycle()
            if (safeSrc !== src && !safeSrc.isRecycled) safeSrc.recycle()
            return null
        }
        val n = size * size
        val px = IntArray(n)
        readable.getPixels(px, 0, size, 0, 0, size, size)
        if (readable !== scaled && !readable.isRecycled) readable.recycle()
        if (scaled !== safeSrc && !scaled.isRecycled) scaled.recycle()
        if (safeSrc !== src && !safeSrc.isRecycled) safeSrc.recycle()

        var maxVal = 0f
        for (i in 0 until n) {
            val c = px[i]
            val r = ((c ushr 16) and 0xFF).toFloat()
            val g = ((c ushr 8) and 0xFF).toFloat()
            val b = (c and 0xFF).toFloat()
            if (r > maxVal) maxVal = r
            if (g > maxVal) maxVal = g
            if (b > maxVal) maxVal = b
        }
        val invMax = if (maxVal > 1e-5f) 1f / maxVal else 1f / 255f

        val data = FloatArray(3 * n)
        val offG = n
        val offB = n * 2
        for (i in 0 until n) {
            val c = px[i]
            val a = ((c ushr 24) and 0xFF) / 255f
            val r = (((c ushr 16) and 0xFF) * a) * invMax
            val g = (((c ushr 8) and 0xFF) * a) * invMax
            val b = ((c and 0xFF) * a) * invMax
            data[i] = (r - MEAN_R) / STD_R
            data[offG + i] = (g - MEAN_G) / STD_G
            data[offB + i] = (b - MEAN_B) / STD_B
        }
        return Tensor(3, size, size, data)
    }

    internal fun upsampleAndRefineMask(
        prob: FloatArray,
        pw: Int,
        ph: Int,
        dstW: Int,
        dstH: Int,
        isCancelled: () -> Boolean
    ): ByteArray? {
        val out = ByteArray(dstW * dstH)
        val scaleX = if (dstW > 1) (pw - 1).toFloat() / (dstW - 1).toFloat() else 0f
        val scaleY = if (dstH > 1) (ph - 1).toFloat() / (dstH - 1).toFloat() else 0f

        for (y in 0 until dstH) {
            if ((y and 63) == 0 && isCancelled()) return null
            val sy = (y * scaleY).coerceIn(0f, (ph - 1).toFloat())
            val y0 = sy.toInt()
            val y1 = min(y0 + 1, ph - 1)
            val fy = sy - y0
            val fy0 = 1f - fy
            val r0 = y0 * pw
            val r1 = y1 * pw
            val dstRow = y * dstW
            for (x in 0 until dstW) {
                val sx = (x * scaleX).coerceIn(0f, (pw - 1).toFloat())
                val x0 = sx.toInt()
                val x1 = min(x0 + 1, pw - 1)
                val fx = sx - x0
                val top = prob[r0 + x0] * (1f - fx) + prob[r0 + x1] * fx
                val bot = prob[r1 + x0] * (1f - fx) + prob[r1 + x1] * fx
                val p = top * fy0 + bot * fy

                // Clean background noise & keep crisp anti-aliased transition band
                val refined = when {
                    p <= 0.08f -> 0f
                    p >= 0.86f -> 1f
                    else -> {
                        val t = (p - 0.08f) / (0.86f - 0.08f)
                        t * t * (3f - 2f * t) // smoothstep edge matting
                    }
                }
                out[dstRow + x] = (refined * 255f).roundToInt().coerceIn(0, 255).toByte()
            }
        }
        return out
    }

    // =========================================================================
    // U2NETP Forward Pass
    // =========================================================================

    internal fun forward(w: U2NetpWeights, x: Tensor, isCancelled: () -> Boolean): Tensor? = forwardImpl(w, x, isCancelled)
    internal fun runRsu(block: RsuBlock, x: Tensor, isCancelled: () -> Boolean): Tensor? = runRsuImpl(block, x, isCancelled)
    internal fun conv1x1(input: Tensor, layer: FusedConv): Tensor = conv1x1Impl(input, layer)
    internal fun conv2d(input: Tensor, layer: FusedConv): Tensor = conv2dImpl(input, layer)
    internal fun conv3x3Dil1Range(
        x: FloatArray,
        h: Int,
        w: Int,
        layer: FusedConv,
        out: FloatArray,
        startOc: Int,
        endOc: Int
    ) = conv3x3Dil1RangeImpl(x, h, w, layer, out, startOc, endOc)
    internal fun conv3x3DilatedRange(
        x: FloatArray,
        h: Int,
        w: Int,
        layer: FusedConv,
        out: FloatArray,
        startOc: Int,
        endOc: Int
    ) = conv3x3DilatedRangeImpl(x, h, w, layer, out, startOc, endOc)
    internal fun maxPool2x2(input: Tensor): Tensor = maxPool2x2Impl(input)
    internal fun upsampleBilinear(input: Tensor, oh: Int, ow: Int): Tensor = upsampleBilinearImpl(input, oh, ow)
    internal fun concat(a: Tensor, b: Tensor): Tensor = concatImpl(a, b)
    internal fun concatMulti(tensors: Array<Tensor>): Tensor = concatMultiImpl(tensors)
    internal fun loadWeights(context: Context): U2NetpWeights? = loadWeightsImpl(context)
    internal fun openModelBytes(context: Context): ByteArray? = openModelBytesImpl(context)
    internal fun readAllBytes(input: InputStream): ByteArray = readAllBytesImpl(input)
    internal fun buildWeights(m: Map<String, FloatArray>): U2NetpWeights = buildWeightsImpl(m)
    internal data class StorageRef(val key: String, val dtype: String, val numel: Int)
    internal data class TensorDesc(val storage: StorageRef, val offset: Int, val size: IntArray)

    internal fun parseLegacyPth(raw: ByteArray): Map<String, FloatArray> {
        val reader = MiniPickleReader(raw)
        reader.readObject() // magic
        reader.readObject() // protocol_version
        reader.readObject() // sys_info
        @Suppress("UNCHECKED_CAST")
        val stateDict = reader.readObject() as? Map<Any?, Any?> ?: return emptyMap()
        @Suppress("UNCHECKED_CAST")
        val storageKeys = reader.readObject() as? List<Any?> ?: emptyList()

        val storagesByKey = HashMap<String, StorageRef>(stateDict.size)
        val descsByName = HashMap<String, TensorDesc>(stateDict.size)
        for ((k, v) in stateDict) {
            val name = k as? String ?: continue
            val desc = v as? TensorDesc ?: continue
            descsByName[name] = desc
            storagesByKey[desc.storage.key] = desc.storage
        }

        val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        var pos = reader.pos
        val floatDataByKey = HashMap<String, FloatArray>(storageKeys.size)
        for (rawKey in storageKeys) {
            val key = rawKey.toString()
            val nElems = bb.getLong(pos).toInt()
            pos += 8
            val st = storagesByKey[key]
            val dtype = st?.dtype ?: "FloatStorage"
            if (dtype.contains("Float")) {
                val arr = FloatArray(nElems)
                bb.position(pos)
                bb.asFloatBuffer().get(arr)
                floatDataByKey[key] = arr
                pos += nElems * 4
            } else if (dtype.contains("Long") || dtype.contains("Double")) {
                pos += nElems * 8
            } else if (dtype.contains("Half") || dtype.contains("Short")) {
                pos += nElems * 2
            } else if (dtype.contains("Byte") || dtype.contains("Char") || dtype.contains("Bool")) {
                pos += nElems
            } else {
                pos += nElems * 4
            }
        }

        val out = HashMap<String, FloatArray>(descsByName.size)
        for ((name, desc) in descsByName) {
            val arr = floatDataByKey[desc.storage.key] ?: continue
            var total = 1
            for (d in desc.size) total *= d
            out[name] = if (desc.offset == 0 && arr.size == total) {
                arr
            } else {
                arr.copyOfRange(desc.offset, min(arr.size, desc.offset + total))
            }
        }
        return out
    }

    internal fun parseZipPth(raw: ByteArray): Map<String, FloatArray> {
        var dataPkl: ByteArray? = null
        val rawBuffers = HashMap<String, ByteArray>()
        ZipInputStream(raw.inputStream()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val name = entry.name
                if (name.endsWith("/data.pkl") || name == "data.pkl") {
                    dataPkl = readAllBytes(zis)
                } else if (name.contains("/data/")) {
                    val key = name.substringAfterLast("/data/")
                    if (key.isNotEmpty()) rawBuffers[key] = readAllBytes(zis)
                }
                zis.closeEntry()
            }
        }
        val pkl = dataPkl ?: throw IllegalStateException("Missing data.pkl in zip .pth")
        @Suppress("UNCHECKED_CAST")
        val stateDict = MiniPickleReader(pkl).readObject() as? Map<Any?, Any?> ?: return emptyMap()
        val out = HashMap<String, FloatArray>(stateDict.size)
        for ((k, v) in stateDict) {
            val name = k as? String ?: continue
            val desc = v as? TensorDesc ?: continue
            if (!desc.storage.dtype.contains("Float")) continue
            val buf = rawBuffers[desc.storage.key] ?: continue
            val arr = FloatArray(buf.size / 4)
            ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(arr)
            var total = 1
            for (d in desc.size) total *= d
            out[name] = if (desc.offset == 0 && arr.size == total) {
                arr
            } else {
                arr.copyOfRange(desc.offset, min(arr.size, desc.offset + total))
            }
        }
        return out
    }

    /**
     * Minimal, allocation-light Python Pickle (protocol 2–4) reader supporting
     * PyTorch `state_dict` archives (`OrderedDict` + `_rebuild_tensor_v2` + persistent storages).
     */
    internal class MiniPickleReader(private val data: ByteArray) {
        var pos: Int = 0
            private set
        private val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        private val markObj = Any()

        private data class GlobalRef(val module: String, val name: String)

        fun readObject(): Any? {
            val stack = ArrayList<Any?>(64)
            val memo = HashMap<Int, Any?>(1024)
            var memoSeq = 0

            fun pop(): Any? = stack.removeAt(stack.size - 1)
            fun peek(): Any? = stack[stack.size - 1]
            fun popMark(): List<Any?> {
                var idx = stack.size - 1
                while (idx >= 0 && stack[idx] !== markObj) idx--
                val list = ArrayList<Any?>(stack.size - idx - 1)
                for (i in (idx + 1) until stack.size) list.add(stack[i])
                while (stack.size > idx) stack.removeAt(stack.size - 1)
                return list
            }
            fun readLine(): String {
                val start = pos
                while (pos < data.size && data[pos] != 0x0A.toByte()) pos++
                val s = String(data, start, pos - start, Charsets.UTF_8)
                if (pos < data.size) pos++
                return s
            }
            fun readU8(): Int = data[pos++].toInt() and 0xFF
            fun readU16(): Int {
                val v = bb.getShort(pos).toInt() and 0xFFFF
                pos += 2
                return v
            }
            fun readI32(): Int {
                val v = bb.getInt(pos)
                pos += 4
                return v
            }

            while (pos < data.size) {
                when (val op = readU8()) {
                    0x80 -> pos++ // PROTO
                    0x95 -> pos += 8 // FRAME
                    0x2E -> return if (stack.isNotEmpty()) pop() else null // STOP
                    0x28 -> stack.add(markObj) // MARK
                    0x4E -> stack.add(null) // NONE
                    0x88 -> stack.add(true) // NEWTRUE
                    0x89 -> stack.add(false) // NEWFALSE
                    0x4B -> stack.add(readU8()) // BININT1
                    0x4D -> stack.add(readU16()) // BININT2
                    0x4A -> stack.add(readI32()) // BININT
                    0x8A -> { // LONG1
                        val n = readU8()
                        var v = 0L
                        for (i in 0 until min(n, 8)) {
                            v = v or ((data[pos + i].toLong() and 0xFFL) shl (i * 8))
                        }
                        pos += n
                        stack.add(v)
                    }
                    0x58 -> { // BINUNICODE
                        val len = readI32()
                        val s = String(data, pos, len, Charsets.UTF_8)
                        pos += len
                        stack.add(s)
                    }
                    0x8C -> { // SHORT_BINUNICODE
                        val len = readU8()
                        val s = String(data, pos, len, Charsets.UTF_8)
                        pos += len
                        stack.add(s)
                    }
                    0x54 -> { // BINSTRING
                        val len = readI32()
                        val s = String(data, pos, len, Charsets.ISO_8859_1)
                        pos += len
                        stack.add(s)
                    }
                    0x55 -> { // SHORT_BINSTRING
                        val len = readU8()
                        val s = String(data, pos, len, Charsets.ISO_8859_1)
                        pos += len
                        stack.add(s)
                    }
                    0x7D -> stack.add(LinkedHashMap<Any?, Any?>()) // EMPTY_DICT
                    0x5D -> stack.add(ArrayList<Any?>()) // EMPTY_LIST
                    0x29 -> stack.add(emptyList<Any?>()) // EMPTY_TUPLE
                    0x74 -> stack.add(popMark()) // TUPLE
                    0x85 -> stack.add(listOf(pop())) // TUPLE1
                    0x86 -> { val b = pop(); val a = pop(); stack.add(listOf(a, b)) } // TUPLE2
                    0x87 -> { val c = pop(); val b = pop(); val a = pop(); stack.add(listOf(a, b, c)) } // TUPLE3
                    0x71 -> memo[readU8()] = peek() // BINPUT
                    0x72 -> memo[readI32()] = peek() // LONG_BINPUT
                    0x94 -> memo[memoSeq++] = peek() // MEMOIZE
                    0x68 -> stack.add(memo[readU8()]) // BINGET
                    0x6A -> stack.add(memo[readI32()]) // LONG_BINGET
                    0x73 -> { // SETITEM
                        val v = pop()
                        val k = pop()
                        @Suppress("UNCHECKED_CAST")
                        (peek() as? MutableMap<Any?, Any?>)?.put(k, v)
                    }
                    0x75 -> { // SETITEMS
                        val items = popMark()
                        @Suppress("UNCHECKED_CAST")
                        val map = peek() as? MutableMap<Any?, Any?>
                        if (map != null) {
                            var i = 0
                            while (i + 1 < items.size) {
                                map[items[i]] = items[i + 1]
                                i += 2
                            }
                        }
                    }
                    0x61 -> { // APPEND
                        val v = pop()
                        @Suppress("UNCHECKED_CAST")
                        (peek() as? MutableList<Any?>)?.add(v)
                    }
                    0x65 -> { // APPENDS
                        val items = popMark()
                        @Suppress("UNCHECKED_CAST")
                        (peek() as? MutableList<Any?>)?.addAll(items)
                    }
                    0x63 -> { // GLOBAL
                        val mod = readLine()
                        val name = readLine()
                        stack.add(GlobalRef(mod, name))
                    }
                    0x51 -> { // BINPERSID
                        val pid = pop() as? List<*>
                        if (pid != null && pid.size >= 5 && pid[0] == "storage") {
                            val stType = (pid[1] as? GlobalRef)?.name ?: pid[1].toString()
                            val key = pid[2].toString()
                            val numel = (pid[4] as? Number)?.toInt() ?: 0
                            stack.add(StorageRef(key, stType, numel))
                        } else {
                            stack.add(pid)
                        }
                    }
                    0x52 -> { // REDUCE
                        val args = pop() as? List<*> ?: emptyList<Any?>()
                        val func = pop()
                        val result: Any? = when {
                            func is GlobalRef && func.name == "OrderedDict" -> {
                                val map = LinkedHashMap<Any?, Any?>()
                                val pairs = args.firstOrNull() as? List<*>
                                if (pairs != null) {
                                    for (entry in pairs) {
                                        val pair = entry as? List<*>
                                        if (pair != null && pair.size >= 2) {
                                            map[pair[0]] = pair[1]
                                        }
                                    }
                                }
                                map
                            }
                            func is GlobalRef && func.name.startsWith("_rebuild_tensor") && args.size >= 3 -> {
                                val storage = args[0] as? StorageRef
                                val offset = (args[1] as? Number)?.toInt() ?: 0
                                val shapeList = args[2] as? List<*> ?: emptyList<Any?>()
                                val shape = IntArray(shapeList.size) { i ->
                                    (shapeList[i] as? Number)?.toInt() ?: 1
                                }
                                if (storage != null) TensorDesc(storage, offset, shape) else null
                            }
                            else -> LinkedHashMap<Any?, Any?>()
                        }
                        stack.add(result)
                    }
                    0x62 -> { // BUILD
                        pop() // metadata / slot state (not needed for state_dict tensors)
                    }
                    else -> throw IllegalArgumentException("Unsupported pickle opcode: 0x${op.toString(16)} at $pos")
                }
            }
            return if (stack.isNotEmpty()) pop() else null
        }
    }
}
