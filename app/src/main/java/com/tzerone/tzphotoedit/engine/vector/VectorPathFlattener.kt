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

internal fun VectorBooleanEngine.serializePathToNormalizedCvpImpl(
        worldPath: Path,
        bounds: RectF,
        flatStepPx: Float = 0.45f
    ): SerializedVectorPath? {
    if (worldPath.isEmpty) return null
    val w = bounds.width().coerceAtLeast(1f)
    val h = bounds.height().coerceAtLeast(1f)
    val cx = bounds.centerX()
    val cy = bounds.centerY()
    val invW = 1f / w
    val invH = 1f / h

    val tokens = if (Build.VERSION.SDK_INT >= 34) {
        extractTokensViaPathIterator(worldPath, cx, cy, invW, invH)
    } else {
        extractTokensViaPathMeasure(worldPath, cx, cy, invW, invH, flatStepPx)
    }
    if (tokens.isEmpty()) return null
    val commands = MultiSelectAndArtboardMath.formatPathCommands(tokens)
    val evenOdd = worldPath.fillType == Path.FillType.EVEN_ODD
    return SerializedVectorPath(fillEvenOdd = evenOdd, commands = commands)
}

@RequiresApi(34)
internal fun VectorBooleanEngine.extractTokensViaPathIteratorImpl(
        path: Path,
        cx: Float,
        cy: Float,
        invW: Float,
        invH: Float
    ): List<PathToken> {
    val tokens = ArrayList<PathToken>(128)
    val it = path.pathIterator
    val pts = FloatArray(8)
    var curX = 0f
    var curY = 0f
    var subStartX = 0f
    var subStartY = 0f
    var hasOpenMove = false
    val subTokens = ArrayList<PathToken>(32)
    val subSamplePts = ArrayList<PlanarShapeBuilderMath.Pt>(32)

    fun flushSubpath(closeExplicit: Boolean) {
        if (!hasOpenMove) {
            subTokens.clear()
            subSamplePts.clear()
            return
        }
        if (closeExplicit) {
            subTokens.add(PathToken.Close)
        }
        val validContour = subSamplePts.size >= 3 &&
            !PlanarShapeBuilderMath.isSliverOrDegenerateRing(subSamplePts, minArea = 1.5, minThickness = 0.25)
        if (validContour) {
            tokens.addAll(subTokens)
        }
        subTokens.clear()
        subSamplePts.clear()
        hasOpenMove = false
    }

    while (it.hasNext()) {
        when (it.next(pts, 0)) {
            PathIterator.VERB_MOVE -> {
                if (hasOpenMove) flushSubpath(closeExplicit = false)
                curX = pts[0]
                curY = pts[1]
                subStartX = curX
                subStartY = curY
                subTokens.add(PathToken.MoveTo((curX - cx) * invW, (curY - cy) * invH))
                subSamplePts.add(PlanarShapeBuilderMath.Pt(curX.toDouble(), curY.toDouble()))
                hasOpenMove = true
            }
            PathIterator.VERB_LINE -> {
                val ex = pts[2]
                val ey = pts[3]
                if (hypot((ex - curX).toDouble(), (ey - curY).toDouble()) >= 0.015) {
                    subTokens.add(PathToken.LineTo((ex - cx) * invW, (ey - cy) * invH))
                    subSamplePts.add(PlanarShapeBuilderMath.Pt(ex.toDouble(), ey.toDouble()))
                    curX = ex
                    curY = ey
                }
            }
            PathIterator.VERB_QUAD -> {
                val qx = pts[2]
                val qy = pts[3]
                val ex = pts[4]
                val ey = pts[5]
                subTokens.add(
                    PathToken.QuadTo(
                        (qx - cx) * invW, (qy - cy) * invH,
                        (ex - cx) * invW, (ey - cy) * invH
                    )
                )
                val mx = 0.25f * curX + 0.5f * qx + 0.25f * ex
                val my = 0.25f * curY + 0.5f * qy + 0.25f * ey
                subSamplePts.add(PlanarShapeBuilderMath.Pt(mx.toDouble(), my.toDouble()))
                subSamplePts.add(PlanarShapeBuilderMath.Pt(ex.toDouble(), ey.toDouble()))
                curX = ex
                curY = ey
            }
            PathIterator.VERB_CONIC -> {
                val qx = pts[2]
                val qy = pts[3]
                val ex = pts[4]
                val ey = pts[5]
                val w = pts[6]
                emitConicAsQuads(
                    subTokens,
                    pts[0], pts[1],
                    qx, qy,
                    ex, ey,
                    w,
                    cx, cy, invW, invH,
                    depth = 0
                )
                val mx = 0.25f * curX + 0.5f * qx + 0.25f * ex
                val my = 0.25f * curY + 0.5f * qy + 0.25f * ey
                subSamplePts.add(PlanarShapeBuilderMath.Pt(mx.toDouble(), my.toDouble()))
                subSamplePts.add(PlanarShapeBuilderMath.Pt(ex.toDouble(), ey.toDouble()))
                curX = ex
                curY = ey
            }
            PathIterator.VERB_CUBIC -> {
                val c1x = pts[2]
                val c1y = pts[3]
                val c2x = pts[4]
                val c2y = pts[5]
                val ex = pts[6]
                val ey = pts[7]
                subTokens.add(
                    PathToken.CubicTo(
                        (c1x - cx) * invW, (c1y - cy) * invH,
                        (c2x - cx) * invW, (c2y - cy) * invH,
                        (ex - cx) * invW, (ey - cy) * invH
                    )
                )
                val mx = 0.125f * curX + 0.375f * c1x + 0.375f * c2x + 0.125f * ex
                val my = 0.125f * curY + 0.375f * c1y + 0.375f * c2y + 0.125f * ey
                subSamplePts.add(PlanarShapeBuilderMath.Pt(mx.toDouble(), my.toDouble()))
                subSamplePts.add(PlanarShapeBuilderMath.Pt(ex.toDouble(), ey.toDouble()))
                curX = ex
                curY = ey
            }
            PathIterator.VERB_CLOSE -> {
                if (hasOpenMove) {
                    flushSubpath(closeExplicit = true)
                    curX = subStartX
                    curY = subStartY
                }
            }
            PathIterator.VERB_DONE -> break
        }
    }
    if (hasOpenMove) {
        flushSubpath(closeExplicit = false)
    }
    return tokens
}

internal fun VectorBooleanEngine.emitConicAsQuadsImpl(
        tokens: MutableList<PathToken>,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        w: Float,
        cx: Float,
        cy: Float,
        invW: Float,
        invH: Float,
        depth: Int
    ) {
    if (depth >= 3 || abs(w - 1f) <= 0.004f) {
        tokens.add(
            PathToken.QuadTo(
                (x1 - cx) * invW, (y1 - cy) * invH,
                (x2 - cx) * invW, (y2 - cy) * invH
            )
        )
        return
    }
    val onePlusW = 1f + w
    if (onePlusW <= 1e-4f) {
        tokens.add(PathToken.LineTo((x2 - cx) * invW, (y2 - cy) * invH))
        return
    }
    val q0x = (x0 + w * x1) / onePlusW
    val q0y = (y0 + w * y1) / onePlusW
    val q1x = (w * x1 + x2) / onePlusW
    val q1y = (w * y1 + y2) / onePlusW
    val mx = (q0x + q1x) * 0.5f
    val my = (q0y + q1y) * 0.5f
    val subW = sqrt((onePlusW * 0.5f).coerceAtLeast(0.01f))
    emitConicAsQuads(tokens, x0, y0, q0x, q0y, mx, my, subW, cx, cy, invW, invH, depth + 1)
    emitConicAsQuads(tokens, mx, my, q1x, q1y, x2, y2, subW, cx, cy, invW, invH, depth + 1)
}

internal fun VectorBooleanEngine.extractTokensViaPathMeasureImpl(
        path: Path,
        cx: Float,
        cy: Float,
        invW: Float,
        invH: Float,
        flatStepPx: Float
    ): List<PathToken> {
    val tokens = ArrayList<PathToken>(128)
    val pm = PathMeasure(path, false)
    val pos = FloatArray(2)
    val tan = FloatArray(2)
    val stepSize = flatStepPx.coerceIn(0.28f, 0.75f)

    do {
        val len = pm.length
        if (len < 0.8f) continue
        val steps = (len / stepSize).roundToInt().coerceIn(24, 4096)
        val actualStep = len / steps
        val contourTokens = ArrayList<PathToken>(64)
        val contourPts = ArrayList<PlanarShapeBuilderMath.Pt>(64)

        var prevPosX = 0f
        var prevPosY = 0f
        var prevTanX = 0f
        var prevTanY = 0f
        var lastEmittedX = 0f
        var lastEmittedY = 0f
        var lastEmittedTanX = 0f
        var lastEmittedTanY = 0f
        var startX = 0f
        var startY = 0f
        var hasStart = false

        for (i in 0..steps) {
            val dist = if (i == steps) len else (i.toFloat() / steps) * len
            if (!pm.getPosTan(dist, pos, tan)) continue
            val wx = pos[0]
            val wy = pos[1]
            val tx = tan[0]
            val ty = tan[1]

            if (!hasStart) {
                contourTokens.add(PathToken.MoveTo((wx - cx) * invW, (wy - cy) * invH))
                contourPts.add(PlanarShapeBuilderMath.Pt(wx.toDouble(), wy.toDouble()))
                startX = wx
                startY = wy
                prevPosX = wx
                prevPosY = wy
                prevTanX = tx
                prevTanY = ty
                lastEmittedX = wx
                lastEmittedY = wy
                lastEmittedTanX = tx
                lastEmittedTanY = ty
                hasStart = true
                continue
            }

            if (i == steps) {
                val closeDist = hypot((wx - startX).toDouble(), (wy - startY).toDouble())
                if (closeDist > 0.15) {
                    contourTokens.add(PathToken.LineTo((wx - cx) * invW, (wy - cy) * invH))
                    contourPts.add(PlanarShapeBuilderMath.Pt(wx.toDouble(), wy.toDouble()))
                }
                break
            }

            val stepDot = (prevTanX * tx + prevTanY * ty).coerceIn(-1f, 1f)
            val emitDot = (lastEmittedTanX * tx + lastEmittedTanY * ty).coerceIn(-1f, 1f)
            val segDist = hypot((wx - lastEmittedX).toDouble(), (wy - lastEmittedY).toDouble()).toFloat()

            if (stepDot < 0.992f) {
                // Reconstruct exact sharp corner apex by intersecting incoming and outgoing tangents.
                val denom = prevTanX * ty - prevTanY * tx
                if (abs(denom) > 0.03f) {
                    val dx = wx - prevPosX
                    val dy = wy - prevPosY
                    val t1 = (dx * ty - dy * tx) / denom
                    val ix = prevPosX + t1 * prevTanX
                    val iy = prevPosY + t1 * prevTanY
                    val dPrev = hypot((ix - prevPosX).toDouble(), (iy - prevPosY).toDouble()).toFloat()
                    val dCur = hypot((ix - wx).toDouble(), (iy - wy).toDouble()).toFloat()
                    if (dPrev <= actualStep * 2.5f && dCur <= actualStep * 2.5f) {
                        if (hypot((ix - lastEmittedX).toDouble(), (iy - lastEmittedY).toDouble()) > 0.05) {
                            contourTokens.add(PathToken.LineTo((ix - cx) * invW, (iy - cy) * invH))
                            contourPts.add(PlanarShapeBuilderMath.Pt(ix.toDouble(), iy.toDouble()))
                            lastEmittedX = ix
                            lastEmittedY = iy
                        }
                        lastEmittedTanX = tx
                        lastEmittedTanY = ty
                        prevPosX = wx
                        prevPosY = wy
                        prevTanX = tx
                        prevTanY = ty
                        continue
                    }
                }
                contourTokens.add(PathToken.LineTo((wx - cx) * invW, (wy - cy) * invH))
                contourPts.add(PlanarShapeBuilderMath.Pt(wx.toDouble(), wy.toDouble()))
                lastEmittedX = wx
                lastEmittedY = wy
                lastEmittedTanX = tx
                lastEmittedTanY = ty
            } else if (emitDot < 0.9994f || (stepDot < 0.99985f && segDist >= 10f)) {
                contourTokens.add(PathToken.LineTo((wx - cx) * invW, (wy - cy) * invH))
                contourPts.add(PlanarShapeBuilderMath.Pt(wx.toDouble(), wy.toDouble()))
                lastEmittedX = wx
                lastEmittedY = wy
                lastEmittedTanX = tx
                lastEmittedTanY = ty
            }

            prevPosX = wx
            prevPosY = wy
            prevTanX = tx
            prevTanY = ty
        }
        if (hasStart && contourPts.size >= 3 &&
            !PlanarShapeBuilderMath.isSliverOrDegenerateRing(contourPts, minArea = 1.5, minThickness = 0.25)
        ) {
            contourTokens.add(PathToken.Close)
            tokens.addAll(contourTokens)
        }
    } while (pm.nextContour())

    return tokens
}

internal fun VectorBooleanEngine.sanitizePathImpl(path: Path, flatStepPx: Float = 0.45f): Path {
    if (!hasNonEmptyArea(path)) return Path()
    val rawContours = flattenPathContours(path, flatStepPx = flatStepPx)
    if (rawContours.isEmpty()) return path
    val validRings = PlanarShapeBuilderMath.cleanAndFilterRings(
        rawContours,
        minArea = 1.5,
        minThickness = 0.28
    )
    if (validRings.isEmpty()) return Path()
    if (validRings.size == rawContours.size) return path
    val out = Path()
    out.fillType = if (path.fillType == Path.FillType.EVEN_ODD) {
        Path.FillType.EVEN_ODD
    } else {
        Path.FillType.EVEN_ODD
    }
    for (ring in validRings) {
        out.moveTo(ring[0].x.toFloat(), ring[0].y.toFloat())
        for (i in 1 until ring.size) {
            out.lineTo(ring[i].x.toFloat(), ring[i].y.toFloat())
        }
        out.close()
    }
    return out
}

/**
 * Converts any world-space Android [Path] into an editable, resolution-independent
 * [SerializedVectorPath] normalized to [-0.5f, 0.5f] around the path's tight bounds.
 */
