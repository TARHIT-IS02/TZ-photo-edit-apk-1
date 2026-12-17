package com.tzerone.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.PathIterator
import android.graphics.PathMeasure
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import androidx.annotation.RequiresApi
import com.google.android.filament.filamat.MaterialBuilder
import com.google.android.filament.filamat.MaterialPackage
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ThreeDMeshBuilder
import com.tzerone.tzphotoedit.model.GradientFill
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object VectorPath3DContourExtractor {
    fun extractContoursFromPath(
        path: Path,
        flatStepPx: Float = 0.42f,
        simplifyEps: Float = 0.14f
    ): List<ThreeDMeshBuilder.ContourLoop> {
        if (path.isEmpty) return emptyList()
        // Resolve overlapping glyphs/self-intersections (e.g., cursive/tight text or compound strokes)
        // so ear-clipping front caps never drop triangles or allow rear wall bleed-through.
        val cleanPath = Path()
        val unionOk = runCatching {
            val copy = Path(path)
            val empty = Path().apply { fillType = path.fillType }
            cleanPath.fillType = path.fillType
            cleanPath.op(copy, empty, Path.Op.UNION)
        }.getOrDefault(false)
        if (!unionOk || cleanPath.isEmpty) {
            cleanPath.set(path)
        }

        val stepLen = flatStepPx.coerceAtLeast(0.28f)
        val rawLoops = if (Build.VERSION.SDK_INT >= 34) {
            extractLoopsViaPathIterator(cleanPath, stepLen, simplifyEps)
        } else {
            extractLoopsViaPathMeasure(cleanPath, stepLen, simplifyEps)
        }
        if (rawLoops.isEmpty()) return emptyList()
        return ThreeDMeshBuilder.classifyContoursEvenOdd(rawLoops)
    }

    @RequiresApi(34)
    internal fun extractLoopsViaPathIterator(
        path: Path,
        stepLen: Float,
        simplifyEps: Float
    ): List<List<ThreeDMeshBuilder.Vec2>> {
        val rawLoops = ArrayList<List<ThreeDMeshBuilder.Vec2>>(16)
        val it = path.pathIterator
        val pts = FloatArray(8)
        var currentLoop: ArrayList<ThreeDMeshBuilder.Vec2>? = null
        var curX = 0f
        var curY = 0f

        fun appendPt(list: ArrayList<ThreeDMeshBuilder.Vec2>, x: Float, y: Float) {
            if (list.isEmpty() || hypot((x - list.last().x).toDouble(), (y - list.last().y).toDouble()) > 0.02) {
                list.add(ThreeDMeshBuilder.Vec2(x, y))
            }
        }

        fun flushLoop() {
            val loop = currentLoop ?: return
            currentLoop = null
            if (loop.size < 3) return
            val simplified = if (simplifyEps > 0f) ThreeDMeshBuilder.simplifyClosedLoop(loop, simplifyEps) else loop
            if (simplified.size >= 3 && abs(ThreeDMeshBuilder.signedArea(simplified)) >= 1.2f) {
                rawLoops.add(simplified)
            }
        }

        while (it.hasNext()) {
            when (it.next(pts, 0)) {
                PathIterator.VERB_MOVE -> {
                    flushLoop()
                    currentLoop = ArrayList<ThreeDMeshBuilder.Vec2>(64).also { l ->
                        curX = pts[0]
                        curY = pts[1]
                        l.add(ThreeDMeshBuilder.Vec2(curX, curY))
                    }
                }
                PathIterator.VERB_LINE -> {
                    val l = currentLoop ?: continue
                    curX = pts[2]
                    curY = pts[3]
                    appendPt(l, curX, curY)
                }
                PathIterator.VERB_QUAD -> {
                    val l = currentLoop ?: continue
                    val x0 = pts[0]; val y0 = pts[1]
                    val x1 = pts[2]; val y1 = pts[3]
                    val x2 = pts[4]; val y2 = pts[5]
                    val approxLen = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) +
                        hypot((x2 - x1).toDouble(), (y2 - y1).toDouble())
                    val segs = ceil(approxLen / stepLen).toInt().coerceIn(4, 160)
                    for (s in 1..segs) {
                        val t = s.toFloat() / segs
                        val omt = 1f - t
                        val px = omt * omt * x0 + 2f * omt * t * x1 + t * t * x2
                        val py = omt * omt * y0 + 2f * omt * t * y1 + t * t * y2
                        appendPt(l, px, py)
                    }
                    curX = x2; curY = y2
                }
                PathIterator.VERB_CONIC -> {
                    val l = currentLoop ?: continue
                    val x0 = pts[0]; val y0 = pts[1]
                    val x1 = pts[2]; val y1 = pts[3]
                    val x2 = pts[4]; val y2 = pts[5]
                    val w = pts[6]
                    val approxLen = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) +
                        hypot((x2 - x1).toDouble(), (y2 - y1).toDouble())
                    val segs = ceil(approxLen / stepLen).toInt().coerceIn(4, 160)
                    for (s in 1..segs) {
                        val t = s.toFloat() / segs
                        val omt = 1f - t
                        val w0 = omt * omt
                        val w1 = 2f * omt * t * w
                        val w2 = t * t
                        val denom = (w0 + w1 + w2).coerceAtLeast(1e-5f)
                        val px = (w0 * x0 + w1 * x1 + w2 * x2) / denom
                        val py = (w0 * y0 + w1 * y1 + w2 * y2) / denom
                        appendPt(l, px, py)
                    }
                    curX = x2; curY = y2
                }
                PathIterator.VERB_CUBIC -> {
                    val l = currentLoop ?: continue
                    val x0 = pts[0]; val y0 = pts[1]
                    val x1 = pts[2]; val y1 = pts[3]
                    val x2 = pts[4]; val y2 = pts[5]
                    val x3 = pts[6]; val y3 = pts[7]
                    val approxLen = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()) +
                        hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()) +
                        hypot((x3 - x2).toDouble(), (y3 - y2).toDouble())
                    val segs = ceil(approxLen / stepLen).toInt().coerceIn(6, 200)
                    for (s in 1..segs) {
                        val t = s.toFloat() / segs
                        val omt = 1f - t
                        val omt2 = omt * omt
                        val t2 = t * t
                        val b0 = omt2 * omt
                        val b1 = 3f * omt2 * t
                        val b2 = 3f * omt * t2
                        val b3 = t2 * t
                        val px = b0 * x0 + b1 * x1 + b2 * x2 + b3 * x3
                        val py = b0 * y0 + b1 * y1 + b2 * y2 + b3 * y3
                        appendPt(l, px, py)
                    }
                    curX = x3; curY = y3
                }
                PathIterator.VERB_CLOSE -> flushLoop()
                PathIterator.VERB_DONE -> break
            }
        }
        flushLoop()
        return rawLoops
    }

    internal fun extractLoopsViaPathMeasure(
        cleanPath: Path,
        stepLen: Float,
        simplifyEps: Float
    ): List<List<ThreeDMeshBuilder.Vec2>> {
        val pm = PathMeasure(cleanPath, false)
        val pos = FloatArray(2)
        val tan = FloatArray(2)
        val rawLoops = ArrayList<List<ThreeDMeshBuilder.Vec2>>(16)
        do {
            val len = pm.length
            if (len < 1.5f) continue
            val steps = ceil(len / stepLen).toInt().coerceIn(16, 1400)
            val actualStep = len / steps
            val pts = ArrayList<ThreeDMeshBuilder.Vec2>(steps + 8)
            var prevX = 0f
            var prevY = 0f
            var prevTx = 0f
            var prevTy = 0f
            var hasPrev = false
            for (i in 0 until steps) {
                val dist = (i.toFloat() / steps) * len
                if (pm.getPosTan(dist, pos, tan)) {
                    val x = pos[0]
                    val y = pos[1]
                    val tx = tan[0]
                    val ty = tan[1]
                    if (hasPrev) {
                        val dot = (prevTx * tx + prevTy * ty).coerceIn(-1f, 1f)
                        if (dot < 0.992f) {
                            val denom = prevTx * ty - prevTy * tx
                            if (abs(denom) > 0.03f) {
                                val t1 = ((x - prevX) * ty - (y - prevY) * tx) / denom
                                val ix = prevX + t1 * prevTx
                                val iy = prevY + t1 * prevTy
                                val dPrev = hypot((ix - prevX).toDouble(), (iy - prevY).toDouble()).toFloat()
                                val dCur = hypot((ix - x).toDouble(), (iy - y).toDouble()).toFloat()
                                if (dPrev <= actualStep * 2.5f && dCur <= actualStep * 2.5f) {
                                    pts.add(ThreeDMeshBuilder.Vec2(ix, iy))
                                }
                            }
                        }
                    }
                    pts.add(ThreeDMeshBuilder.Vec2(x, y))
                    prevX = x; prevY = y; prevTx = tx; prevTy = ty; hasPrev = true
                }
            }
            if (pts.size < 3) continue
            val simplified = ThreeDMeshBuilder.simplifyClosedLoop(pts, simplifyEps)
            if (simplified.size >= 3 && abs(ThreeDMeshBuilder.signedArea(simplified)) >= 1.2f) {
                rawLoops.add(simplified)
            }
        } while (pm.nextContour())
        return rawLoops
    }

    fun smoothAlphaForContour(alpha: IntArray, w: Int, h: Int): IntArray {
        if (w < 3 || h < 3 || alpha.size < w * h) return alpha
        val temp = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            temp[row] = alpha[row]
            temp[row + w - 1] = alpha[row + w - 1]
            for (x in 1 until w - 1) {
                temp[row + x] = (alpha[row + x - 1] + alpha[row + x] * 2 + alpha[row + x + 1] + 2) shr 2
            }
        }
        val out = IntArray(w * h)
        for (x in 0 until w) {
            out[x] = temp[x]
            out[(h - 1) * w + x] = temp[(h - 1) * w + x]
        }
        for (y in 1 until h - 1) {
            val row = y * w
            val prev = (y - 1) * w
            val next = (y + 1) * w
            for (x in 0 until w) {
                out[row + x] = (temp[prev + x] + temp[row + x] * 2 + temp[next + x] + 2) shr 2
            }
        }
        return out
    }
}

/**
 * Offline bridge to Filament's runtime filamat PBR compiler (`filamat-v1.81.1-android.aar`).
 * Validates and compiles `.filamat` LIT microfacet PBR shader packages offline on-device and
 * supplies synchronized Filament material constants to the OpenGL ES 2.0 3D renderer.
 */
