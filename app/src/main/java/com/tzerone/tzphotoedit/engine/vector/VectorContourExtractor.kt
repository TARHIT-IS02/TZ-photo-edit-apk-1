package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathIterator
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Region
import android.os.Build
import androidx.annotation.RequiresApi
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.engine.render.ShapeAndVectorRenderer
import com.tzerone.tzphotoedit.engine.render.TextLayerRenderer
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal fun VectorBooleanEngine.flattenPathContoursImpl(
        path: Path,
        flatStepPx: Float = 0.35f
    ): List<List<PlanarShapeBuilderMath.Pt>> {
    if (Build.VERSION.SDK_INT >= 34) {
        return flattenContoursViaPathIterator(path)
    }
    val contours = ArrayList<List<PlanarShapeBuilderMath.Pt>>(4)
    val pm = PathMeasure(path, false)
    if (Build.VERSION.SDK_INT >= 26) {
        val subPath = Path()
        val tol = flatStepPx.coerceIn(0.12f, 0.45f)
        do {
            val len = pm.length
            if (len < 0.5f) continue
            subPath.reset()
            if (!pm.getSegment(0f, len, subPath, true)) continue
            val approx = subPath.approximate(tol)
            val count = approx.size / 3
            if (count < 2) continue
            val pts = ArrayList<PlanarShapeBuilderMath.Pt>(count)
            var lastX = Double.NaN
            var lastY = Double.NaN
            for (i in 0 until count) {
                val x = approx[i * 3 + 1].toDouble()
                val y = approx[i * 3 + 2].toDouble()
                if (!lastX.isNaN() && hypot(x - lastX, y - lastY) < 0.05) continue
                pts.add(PlanarShapeBuilderMath.Pt(x, y))
                lastX = x
                lastY = y
            }
            if (pts.size >= 2 && hypot(pts.last().x - pts.first().x, pts.last().y - pts.first().y) < 0.15) {
                pts.removeAt(pts.lastIndex)
            }
            if (pts.size >= 2) contours.add(pts)
        } while (pm.nextContour())
        return contours
    }
    val pos = FloatArray(2)
    val stepSize = flatStepPx.coerceIn(0.25f, 0.75f)
    do {
        val len = pm.length
        if (len < 0.5f) continue
        val steps = (len / stepSize).roundToInt().coerceIn(24, 8192)
        val pts = ArrayList<PlanarShapeBuilderMath.Pt>(steps + 1)
        for (i in 0 until steps) {
            val dist = (i.toFloat() / steps) * len
            if (pm.getPosTan(dist, pos, null)) {
                pts.add(PlanarShapeBuilderMath.Pt(pos[0].toDouble(), pos[1].toDouble()))
            }
        }
        if (pts.size >= 2) contours.add(pts)
    } while (pm.nextContour())
    return contours
}

@RequiresApi(34)
internal fun VectorBooleanEngine.flattenContoursViaPathIteratorImpl(path: Path): List<List<PlanarShapeBuilderMath.Pt>> {
    val contours = ArrayList<List<PlanarShapeBuilderMath.Pt>>(8)
    val it = path.pathIterator
    val pts = FloatArray(8)
    var current = ArrayList<PlanarShapeBuilderMath.Pt>(32)
    var curX = 0.0
    var curY = 0.0

    fun addPoint(x: Double, y: Double) {
        if (current.isNotEmpty()) {
            val prev = current.last()
            if (hypot(x - prev.x, y - prev.y) < 0.04) return
        }
        current.add(PlanarShapeBuilderMath.Pt(x, y))
    }

    fun subdivideQuad(x0: Double, y0: Double, cx: Double, cy: Double, x1: Double, y1: Double, depth: Int) {
        val mx = (x0 + x1) * 0.5
        val my = (y0 + y1) * 0.5
        val dx = cx - mx
        val dy = cy - my
        if (depth >= 8 || (dx * dx + dy * dy) <= 0.04) {
            addPoint(x1, y1)
            return
        }
        val q0x = (x0 + cx) * 0.5
        val q0y = (y0 + cy) * 0.5
        val q1x = (cx + x1) * 0.5
        val q1y = (cy + y1) * 0.5
        val midX = (q0x + q1x) * 0.5
        val midY = (q0y + q1y) * 0.5
        subdivideQuad(x0, y0, q0x, q0y, midX, midY, depth + 1)
        subdivideQuad(midX, midY, q1x, q1y, x1, y1, depth + 1)
    }

    fun subdivideCubic(
        x0: Double, y0: Double,
        c1x: Double, c1y: Double,
        c2x: Double, c2y: Double,
        x1: Double, y1: Double,
        depth: Int
    ) {
        val d1 = abs((c1x - x1) * (y0 - y1) - (c1y - y1) * (x0 - x1))
        val d2 = abs((c2x - x1) * (y0 - y1) - (c2y - y1) * (x0 - x1))
        val baseSq = (x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0)
        val errSq = if (baseSq > 1e-6) ((d1 + d2) * (d1 + d2)) / baseSq else (d1 + d2) * (d1 + d2)
        if (depth >= 8 || errSq <= 0.08) {
            addPoint(x1, y1)
            return
        }
        val p01x = (x0 + c1x) * 0.5
        val p01y = (y0 + c1y) * 0.5
        val p12x = (c1x + c2x) * 0.5
        val p12y = (c1y + c2y) * 0.5
        val p23x = (c2x + x1) * 0.5
        val p23y = (c2y + y1) * 0.5
        val p012x = (p01x + p12x) * 0.5
        val p012y = (p01y + p12y) * 0.5
        val p123x = (p12x + p23x) * 0.5
        val p123y = (p12y + p23y) * 0.5
        val midX = (p012x + p123x) * 0.5
        val midY = (p012y + p123y) * 0.5
        subdivideCubic(x0, y0, p01x, p01y, p012x, p012y, midX, midY, depth + 1)
        subdivideCubic(midX, midY, p123x, p123y, p23x, p23y, x1, y1, depth + 1)
    }

    fun flush() {
        if (current.size >= 2 && hypot(current.last().x - current.first().x, current.last().y - current.first().y) < 0.12) {
            current.removeAt(current.lastIndex)
        }
        if (current.size >= 3) {
            contours.add(current)
        }
        current = ArrayList(32)
    }

    while (it.hasNext()) {
        when (it.next(pts, 0)) {
            android.graphics.PathIterator.VERB_MOVE -> {
                flush()
                curX = pts[0].toDouble()
                curY = pts[1].toDouble()
                addPoint(curX, curY)
            }
            android.graphics.PathIterator.VERB_LINE -> {
                curX = pts[2].toDouble()
                curY = pts[3].toDouble()
                addPoint(curX, curY)
            }
            android.graphics.PathIterator.VERB_QUAD -> {
                val nx = pts[4].toDouble()
                val ny = pts[5].toDouble()
                subdivideQuad(curX, curY, pts[2].toDouble(), pts[3].toDouble(), nx, ny, 0)
                curX = nx
                curY = ny
            }
            android.graphics.PathIterator.VERB_CONIC -> {
                val nx = pts[4].toDouble()
                val ny = pts[5].toDouble()
                subdivideQuad(curX, curY, pts[2].toDouble(), pts[3].toDouble(), nx, ny, 0)
                curX = nx
                curY = ny
            }
            android.graphics.PathIterator.VERB_CUBIC -> {
                val nx = pts[6].toDouble()
                val ny = pts[7].toDouble()
                subdivideCubic(
                    curX, curY,
                    pts[2].toDouble(), pts[3].toDouble(),
                    pts[4].toDouble(), pts[5].toDouble(),
                    nx, ny, 0
                )
                curX = nx
                curY = ny
            }
            android.graphics.PathIterator.VERB_CLOSE -> {
                flush()
            }
            else -> {}
        }
    }
    flush()
    return contours
}

internal fun VectorBooleanEngine.buildPathFromExtractedFaceImpl(face: PlanarShapeBuilderMath.ExtractedFace): Path {
    val path = Path()
    path.fillType = Path.FillType.EVEN_ODD
    fun addRing(ring: List<PlanarShapeBuilderMath.Pt>) {
        if (ring.size < 3) return
        path.moveTo(ring[0].x.toFloat(), ring[0].y.toFloat())
        for (i in 1 until ring.size) {
            path.lineTo(ring[i].x.toFloat(), ring[i].y.toFloat())
        }
        path.close()
    }
    addRing(face.outer)
    for (h in face.holes) {
        addRing(h)
    }
    return path
}

