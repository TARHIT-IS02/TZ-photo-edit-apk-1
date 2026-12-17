package com.tzerone.tzphotoedit.engine

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import com.tzerone.tzphotoedit.model.ArrowHeadStyle
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

object ShapePathBuilder {

    private class PathScratch {
        val rect = RectF()
        val auxPath = Path()
    }

    private val threadScratch = ThreadLocal.withInitial { PathScratch() }

    fun createShader(
        grad: GradientFill,
        left: Float,
        top: Float,
        width: Float,
        height: Float
    ): Shader {
        val stops = if (grad.stops.size >= 2) {
            var sorted = true
            for (i in 1 until grad.stops.size) {
                if (grad.stops[i].offset < grad.stops[i - 1].offset) {
                    sorted = false
                    break
                }
            }
            if (sorted) grad.stops else grad.stops.sortedBy { it.offset }
        } else {
            GradientFill().stops
        }
        val n = stops.size
        val colors = IntArray(n)
        val positions = FloatArray(n)
        for (i in 0 until n) {
            colors[i] = stops[i].color
            positions[i] = stops[i].offset.coerceIn(0f, 1f)
        }
        val w = width.coerceAtLeast(1f)
        val h = height.coerceAtLeast(1f)

        val sx = grad.startX
        val sy = grad.startY
        val ex = grad.endX
        val ey = grad.endY
        if (sx != null && sy != null && ex != null && ey != null) {
            val x0 = left + sx * w
            val y0 = top + sy * h
            val x1 = left + ex * w
            val y1 = top + ey * h
            return if (grad.type == GradientDirection.RADIAL) {
                val r = kotlin.math.hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(1f)
                RadialGradient(x0, y0, r, colors, positions, Shader.TileMode.CLAMP)
            } else {
                val fx1 = if (kotlin.math.abs(x1 - x0) < 0.5f && kotlin.math.abs(y1 - y0) < 0.5f) x0 + 1f else x1
                LinearGradient(x0, y0, fx1, y1, colors, positions, Shader.TileMode.CLAMP)
            }
        }

        return when (grad.type) {
            GradientDirection.LINEAR_H -> LinearGradient(
                left, top + h / 2f, left + w, top + h / 2f,
                colors, positions, Shader.TileMode.CLAMP
            )
            GradientDirection.LINEAR_DIAG -> {
                val rad = grad.angle * PI.toFloat() / 180f
                val cx = left + w / 2f
                val cy = top + h / 2f
                val dx = cos(rad) * w / 2f
                val dy = sin(rad) * h / 2f
                LinearGradient(
                    cx - dx, cy - dy, cx + dx, cy + dy,
                    colors, positions, Shader.TileMode.CLAMP
                )
            }
            GradientDirection.RADIAL -> {
                val cx = left + w / 2f
                val cy = top + h / 2f
                val r = (min(w, h) * 0.65f).coerceAtLeast(1f)
                RadialGradient(cx, cy, r, colors, positions, Shader.TileMode.CLAMP)
            }
            GradientDirection.LINEAR_V -> LinearGradient(
                left + w / 2f, top, left + w / 2f, top + h,
                colors, positions, Shader.TileMode.CLAMP
            )
        }
    }

    fun buildBoundedShapePath(
        label: BoundedShapeLabel,
        w: Float,
        h: Float,
        cornerRadiusPct: Int
    ): Path {
        return Path().also { buildBoundedShapePathInto(it, label, w, h, cornerRadiusPct) }
    }

    fun buildBoundedShapePathInto(
        path: Path,
        label: BoundedShapeLabel,
        w: Float,
        h: Float,
        cornerRadiusPct: Int
    ) {
        path.reset()
        val scratch = threadScratch.get() ?: PathScratch().also { threadScratch.set(it) }
        val rect = scratch.rect
        val hw = w / 2f
        val hh = h / 2f
        rect.set(-hw, -hh, hw, hh)
        val minDim = min(w, h)

        when (label) {
            BoundedShapeLabel.RECT -> {
                val cr = (cornerRadiusPct.coerceIn(0, 100) / 100f) * (minDim / 2f)
                path.addRoundRect(rect, cr, cr, Path.Direction.CW)
            }
            BoundedShapeLabel.OVAL -> {
                path.addOval(rect, Path.Direction.CW)
            }
            BoundedShapeLabel.TRI1 -> {
                path.moveTo(0f, -hh)
                path.lineTo(hw, hh)
                path.lineTo(-hw, hh)
                path.close()
            }
            BoundedShapeLabel.TRI2 -> {
                path.moveTo(-hw, -hh)
                path.lineTo(hw, hh)
                path.lineTo(-hw, hh)
                path.close()
            }
            BoundedShapeLabel.DIAMOND -> {
                path.moveTo(0f, -hh)
                path.lineTo(hw, 0f)
                path.lineTo(0f, hh)
                path.lineTo(-hw, 0f)
                path.close()
            }
            BoundedShapeLabel.PENT -> buildPolygon(path, 5, hw, hh, -90.0)
            BoundedShapeLabel.HEX -> buildPolygon(path, 6, hw, hh, -90.0)
            BoundedShapeLabel.OCT -> buildPolygon(path, 8, hw, hh, -67.5)
            BoundedShapeLabel.STAR -> {
                val points = 5
                val outerRx = hw
                val outerRy = hh
                val innerRx = hw * 0.42f
                val innerRy = hh * 0.42f
                for (i in 0 until points * 2) {
                    val angle = ((-90.0 + i * 36.0) * PI / 180.0)
                    val rx = if (i % 2 == 0) outerRx else innerRx
                    val ry = if (i % 2 == 0) outerRy else innerRy
                    val px = (cos(angle) * rx).toFloat()
                    val py = (sin(angle) * ry).toFloat()
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
            }
            BoundedShapeLabel.HEART -> {
                path.moveTo(0f, hh * 0.85f)
                path.cubicTo(-hw * 1.1f, hh * 0.15f, -hw * 0.95f, -hh * 0.85f, 0f, -hh * 0.3f)
                path.cubicTo(hw * 0.95f, -hh * 0.85f, hw * 1.1f, hh * 0.15f, 0f, hh * 0.85f)
                path.close()
            }
            BoundedShapeLabel.LIGHTNING -> {
                path.moveTo(hw * 0.15f, -hh)
                path.lineTo(-hw * 0.55f, hh * 0.08f)
                path.lineTo(0f, hh * 0.08f)
                path.lineTo(-hw * 0.2f, hh)
                path.lineTo(hw * 0.55f, -hh * 0.08f)
                path.lineTo(0f, -hh * 0.08f)
                path.close()
            }
            BoundedShapeLabel.DROP -> {
                path.moveTo(0f, -hh)
                path.cubicTo(hw * 0.95f, hh * 0.1f, hw * 0.85f, hh, 0f, hh)
                path.cubicTo(-hw * 0.85f, hh, -hw * 0.95f, hh * 0.1f, 0f, -hh)
                path.close()
            }
            BoundedShapeLabel.ARC -> {
                rect.set(-hw, -hh, hw, hh * 3f)
                path.addArc(rect, 180f, 180f)
                path.close()
            }
            BoundedShapeLabel.ARROW -> {
                val shaftH = hh * 0.42f
                val headX = hw * 0.25f
                path.moveTo(-hw, -shaftH)
                path.lineTo(headX, -shaftH)
                path.lineTo(headX, -hh)
                path.lineTo(hw, 0f)
                path.lineTo(headX, hh)
                path.lineTo(headX, shaftH)
                path.lineTo(-hw, shaftH)
                path.close()
            }
            BoundedShapeLabel.DARROW -> {
                val shaftH = hh * 0.4f
                val lx = -hw * 0.35f
                val rx = hw * 0.35f
                path.moveTo(-hw, 0f)
                path.lineTo(lx, -hh)
                path.lineTo(lx, -shaftH)
                path.lineTo(rx, -shaftH)
                path.lineTo(rx, -hh)
                path.lineTo(hw, 0f)
                path.lineTo(rx, hh)
                path.lineTo(rx, shaftH)
                path.lineTo(lx, shaftH)
                path.lineTo(lx, hh)
                path.close()
            }
            BoundedShapeLabel.VARROW -> {
                val shaftW = hw * 0.42f
                val headY = -hh * 0.2f
                path.moveTo(0f, -hh)
                path.lineTo(hw, headY)
                path.lineTo(shaftW, headY)
                path.lineTo(shaftW, hh)
                path.lineTo(-shaftW, hh)
                path.lineTo(-shaftW, headY)
                path.lineTo(-hw, headY)
                path.close()
            }
            BoundedShapeLabel.BUBBLE1 -> {
                val boxBottom = hh * 0.55f
                val r = minDim * 0.14f
                rect.set(-hw, -hh, hw, boxBottom)
                path.addRoundRect(rect, r, r, Path.Direction.CW)
                val tail = scratch.auxPath
                tail.reset()
                tail.moveTo(-hw * 0.35f, boxBottom - 2f)
                tail.lineTo(-hw * 0.5f, hh)
                tail.lineTo(-hw * 0.05f, boxBottom - 2f)
                tail.close()
                path.op(tail, Path.Op.UNION)
            }
            BoundedShapeLabel.BUBBLE2 -> {
                val ovalBottom = hh * 0.6f
                rect.set(-hw, -hh, hw, ovalBottom)
                path.addOval(rect, Path.Direction.CW)
                val tail = scratch.auxPath
                tail.reset()
                tail.moveTo(-hw * 0.28f, ovalBottom - hh * 0.12f)
                tail.lineTo(-hw * 0.55f, hh)
                tail.lineTo(hw * 0.05f, ovalBottom - hh * 0.06f)
                tail.close()
                path.op(tail, Path.Op.UNION)
            }
            BoundedShapeLabel.BUBBLE3 -> {
                rect.set(-hw, -hh, hw, hh * 0.45f)
                path.addOval(rect, Path.Direction.CW)
                path.addCircle(-hw * 0.32f, hh * 0.62f, minDim * 0.1f, Path.Direction.CW)
                path.addCircle(-hw * 0.52f, hh * 0.86f, minDim * 0.06f, Path.Direction.CW)
            }
            BoundedShapeLabel.EXIT -> {
                path.moveTo(-hw, -hh)
                path.lineTo(hw * 0.65f, -hh)
                path.lineTo(hw, 0f)
                path.lineTo(hw * 0.65f, hh)
                path.lineTo(-hw, hh)
                path.lineTo(-hw * 0.72f, 0f)
                path.close()
            }
            BoundedShapeLabel.POST -> {
                path.moveTo(-hw, -hh)
                path.lineTo(hw * 0.7f, -hh)
                path.lineTo(hw, 0f)
                path.lineTo(hw * 0.7f, hh)
                path.lineTo(-hw, hh)
                path.close()
            }
            BoundedShapeLabel.CPOST -> {
                path.moveTo(-hw, -hh * 0.7f)
                path.quadTo(0f, -hh * 1.15f, hw, -hh * 0.7f)
                path.lineTo(hw, hh * 0.7f)
                path.quadTo(0f, hh * 1.15f, -hw, hh * 0.7f)
                path.close()
            }
            BoundedShapeLabel.LINE -> {
                val r = minDim / 2f
                path.addRoundRect(rect, r, r, Path.Direction.CW)
            }
            BoundedShapeLabel.CUSTOM_PATH -> {
                path.addRect(rect, Path.Direction.CW)
            }
        }
    }

    private const val OP_MOVE: Byte = 0
    private const val OP_LINE: Byte = 1
    private const val OP_QUAD: Byte = 2
    private const val OP_CUBIC: Byte = 3
    private const val OP_CLOSE: Byte = 4

    private class CompiledCustomPath(
        val ops: ByteArray,
        val coords: FloatArray
    )

    private val customPathCache = object : LruCache<String, CompiledCustomPath>(512) {}

    private fun getOrCompileCustomPath(commands: String): CompiledCustomPath {
        if (commands.length <= 32768) {
            customPathCache.get(commands)?.let { return it }
        }
        val tokens = MultiSelectAndArtboardMath.parsePathCommands(commands)
        val ops = ByteArray(tokens.size)
        var floatCount = 0
        for (tok in tokens) {
            floatCount += when (tok) {
                is MultiSelectAndArtboardMath.PathToken.MoveTo -> 2
                is MultiSelectAndArtboardMath.PathToken.LineTo -> 2
                is MultiSelectAndArtboardMath.PathToken.QuadTo -> 4
                is MultiSelectAndArtboardMath.PathToken.CubicTo -> 6
                MultiSelectAndArtboardMath.PathToken.Close -> 0
            }
        }
        val coords = FloatArray(floatCount)
        var fi = 0
        for (i in tokens.indices) {
            when (val tok = tokens[i]) {
                is MultiSelectAndArtboardMath.PathToken.MoveTo -> {
                    ops[i] = OP_MOVE
                    coords[fi++] = tok.x
                    coords[fi++] = tok.y
                }
                is MultiSelectAndArtboardMath.PathToken.LineTo -> {
                    ops[i] = OP_LINE
                    coords[fi++] = tok.x
                    coords[fi++] = tok.y
                }
                is MultiSelectAndArtboardMath.PathToken.QuadTo -> {
                    ops[i] = OP_QUAD
                    coords[fi++] = tok.cx
                    coords[fi++] = tok.cy
                    coords[fi++] = tok.x
                    coords[fi++] = tok.y
                }
                is MultiSelectAndArtboardMath.PathToken.CubicTo -> {
                    ops[i] = OP_CUBIC
                    coords[fi++] = tok.c1x
                    coords[fi++] = tok.c1y
                    coords[fi++] = tok.c2x
                    coords[fi++] = tok.c2y
                    coords[fi++] = tok.x
                    coords[fi++] = tok.y
                }
                MultiSelectAndArtboardMath.PathToken.Close -> {
                    ops[i] = OP_CLOSE
                }
            }
        }
        val compiled = CompiledCustomPath(ops, coords)
        if (commands.length <= 32768 && ops.isNotEmpty()) {
            customPathCache.put(commands, compiled)
        }
        return compiled
    }

    fun buildCustomPathInto(
        path: Path,
        commands: String,
        fillEvenOdd: Boolean,
        w: Float,
        h: Float
    ) {
        path.reset()
        path.fillType = if (fillEvenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
        val compiled = getOrCompileCustomPath(commands)
        val ops = compiled.ops
        if (ops.isEmpty()) {
            val hw = w / 2f
            val hh = h / 2f
            path.addRect(-hw, -hh, hw, hh, Path.Direction.CW)
            return
        }
        val coords = compiled.coords
        val safeW = w.coerceAtLeast(0.1f)
        val safeH = h.coerceAtLeast(0.1f)
        var fi = 0
        for (i in ops.indices) {
            when (ops[i]) {
                OP_MOVE -> {
                    path.moveTo(coords[fi] * safeW, coords[fi + 1] * safeH)
                    fi += 2
                }
                OP_LINE -> {
                    path.lineTo(coords[fi] * safeW, coords[fi + 1] * safeH)
                    fi += 2
                }
                OP_QUAD -> {
                    path.quadTo(
                        coords[fi] * safeW, coords[fi + 1] * safeH,
                        coords[fi + 2] * safeW, coords[fi + 3] * safeH
                    )
                    fi += 4
                }
                OP_CUBIC -> {
                    path.cubicTo(
                        coords[fi] * safeW, coords[fi + 1] * safeH,
                        coords[fi + 2] * safeW, coords[fi + 3] * safeH,
                        coords[fi + 4] * safeW, coords[fi + 5] * safeH
                    )
                    fi += 6
                }
                OP_CLOSE -> path.close()
            }
        }
    }

    private fun buildPolygon(path: Path, sides: Int, rx: Float, ry: Float, startDeg: Double) {
        for (i in 0 until sides) {
            val angle = ((startDeg + i * (360.0 / sides)) * PI / 180.0)
            val px = (cos(angle) * rx).toFloat()
            val py = (sin(angle) * ry).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }

    fun drawArrow(
        canvas: Canvas,
        fillPaint: Paint,
        strokePaint: Paint?,
        totalWidth: Float,
        stemWidth: Float,
        headSize: Float,
        startStyle: ArrowHeadStyle,
        endStyle: ArrowHeadStyle
    ) {
        val scratch = threadScratch.get() ?: PathScratch().also { threadScratch.set(it) }
        val shaftRect = scratch.rect
        val path = scratch.auxPath

        val hw = totalWidth / 2f
        val startX = if (startStyle == ArrowHeadStyle.NONE) -hw else -hw + headSize * 0.7f
        val endX = if (endStyle == ArrowHeadStyle.NONE) hw else hw - headSize * 0.7f

        shaftRect.set(startX, -stemWidth / 2f, endX.coerceAtLeast(startX + 4f), stemWidth / 2f)
        canvas.drawRect(shaftRect, fillPaint)
        strokePaint?.let { canvas.drawRect(shaftRect, it) }

        fun drawHead(tipX: Float, dir: Float, style: ArrowHeadStyle) {
            if (style == ArrowHeadStyle.NONE) return
            path.reset()
            val hs = headSize
            when (style) {
                ArrowHeadStyle.TRIANGLE -> {
                    path.moveTo(tipX, 0f)
                    path.lineTo(tipX - dir * hs, -hs * 0.65f)
                    path.lineTo(tipX - dir * hs, hs * 0.65f)
                    path.close()
                }
                ArrowHeadStyle.STEALTH -> {
                    path.moveTo(tipX, 0f)
                    path.lineTo(tipX - dir * hs * 1.05f, -hs * 0.65f)
                    path.lineTo(tipX - dir * hs * 0.7f, 0f)
                    path.lineTo(tipX - dir * hs * 1.05f, hs * 0.65f)
                    path.close()
                }
                ArrowHeadStyle.CIRCLE -> {
                    path.addCircle(tipX - dir * (hs * 0.45f), 0f, hs * 0.45f, Path.Direction.CW)
                }
                ArrowHeadStyle.DIAMOND -> {
                    val mid = tipX - dir * (hs * 0.5f)
                    path.moveTo(tipX, 0f)
                    path.lineTo(mid, -hs * 0.55f)
                    path.lineTo(tipX - dir * hs, 0f)
                    path.lineTo(mid, hs * 0.55f)
                    path.close()
                }
                ArrowHeadStyle.NONE -> Unit
            }
            canvas.drawPath(path, fillPaint)
            strokePaint?.let { canvas.drawPath(path, it) }
        }

        drawHead(-hw, -1f, startStyle)
        drawHead(hw, 1f, endStyle)
    }

    fun computeArrowBoundsHeight(
        stemWidth: Float,
        headSize: Float,
        startStyle: ArrowHeadStyle,
        endStyle: ArrowHeadStyle,
        strokeWidth: Float = 0f
    ): Float {
        fun headSpan(style: ArrowHeadStyle): Float = when (style) {
            ArrowHeadStyle.NONE -> 0f
            ArrowHeadStyle.TRIANGLE, ArrowHeadStyle.STEALTH -> headSize * 1.30f
            ArrowHeadStyle.DIAMOND -> headSize * 1.10f
            ArrowHeadStyle.CIRCLE -> headSize * 0.90f
        }
        val maxHead = kotlin.math.max(headSpan(startStyle), headSpan(endStyle))
        val visualH = kotlin.math.max(stemWidth, maxHead)
        val strokePad = strokeWidth.coerceAtLeast(0f) * 1.5f
        return (visualH + strokePad + 6f).coerceAtLeast(24f)
    }

    fun buildArrowOutlinePath(
        outPath: Path,
        totalWidth: Float,
        stemWidth: Float,
        headSize: Float,
        startStyle: ArrowHeadStyle,
        endStyle: ArrowHeadStyle
    ) {
        outPath.reset()
        outPath.fillType = Path.FillType.WINDING
        val hw = totalWidth / 2f
        val startX = if (startStyle == ArrowHeadStyle.NONE) -hw else -hw + headSize * 0.7f
        val endX = if (endStyle == ArrowHeadStyle.NONE) hw else hw - headSize * 0.7f
        outPath.addRect(startX, -stemWidth / 2f, endX.coerceAtLeast(startX + 4f), stemWidth / 2f, Path.Direction.CW)

        val headPath = Path()
        fun addHead(tipX: Float, dir: Float, style: ArrowHeadStyle) {
            if (style == ArrowHeadStyle.NONE) return
            headPath.reset()
            val hs = headSize
            when (style) {
                ArrowHeadStyle.TRIANGLE -> {
                    headPath.moveTo(tipX, 0f)
                    headPath.lineTo(tipX - dir * hs, -hs * 0.65f)
                    headPath.lineTo(tipX - dir * hs, hs * 0.65f)
                    headPath.close()
                }
                ArrowHeadStyle.STEALTH -> {
                    headPath.moveTo(tipX, 0f)
                    headPath.lineTo(tipX - dir * hs * 1.05f, -hs * 0.65f)
                    headPath.lineTo(tipX - dir * hs * 0.7f, 0f)
                    headPath.lineTo(tipX - dir * hs * 1.05f, hs * 0.65f)
                    headPath.close()
                }
                ArrowHeadStyle.CIRCLE -> {
                    headPath.addCircle(tipX - dir * (hs * 0.45f), 0f, hs * 0.45f, Path.Direction.CW)
                }
                ArrowHeadStyle.DIAMOND -> {
                    val mid = tipX - dir * (hs * 0.5f)
                    headPath.moveTo(tipX, 0f)
                    headPath.lineTo(mid, -hs * 0.55f)
                    headPath.lineTo(tipX - dir * hs, 0f)
                    headPath.lineTo(mid, hs * 0.55f)
                    headPath.close()
                }
                ArrowHeadStyle.NONE -> Unit
            }
            outPath.op(headPath, Path.Op.UNION)
        }
        addHead(-hw, -1f, startStyle)
        addHead(hw, 1f, endStyle)
    }

    /**
     * Builds the local-space cutout path (centered around 0,0 for a layer of size [layerW] x [layerH])
     * for [com.tzerone.tzphotoedit.model.ShapeMaskConfig].
     */
    fun buildShapeMaskPath(
        cfg: com.tzerone.tzphotoedit.model.ShapeMaskConfig,
        layerW: Float,
        layerH: Float,
        outPath: Path = Path()
    ): Path {
        outPath.reset()
        outPath.fillType = Path.FillType.WINDING
        val safeW = layerW.coerceAtLeast(1f)
        val safeH = layerH.coerceAtLeast(1f)
        val cx = (cfg.centerX - 0.5f) * safeW
        val cy = (cfg.centerY - 0.5f) * safeH
        var mw = (cfg.widthRatio.coerceIn(0.05f, 2f) * safeW).coerceAtLeast(8f)
        var mh = (cfg.heightRatio.coerceIn(0.05f, 2f) * safeH).coerceAtLeast(8f)
        if (cfg.shape == com.tzerone.tzphotoedit.model.MaskOverlayShape.SQUARE ||
            cfg.shape == com.tzerone.tzphotoedit.model.MaskOverlayShape.CIRCLE
        ) {
            val side = kotlin.math.min(mw, mh)
            mw = side
            mh = side
        }
        val left = cx - mw * 0.5f
        val top = cy - mh * 0.5f
        val right = cx + mw * 0.5f
        val bottom = cy + mh * 0.5f
        val rect = android.graphics.RectF(left, top, right, bottom)
        val maxR = kotlin.math.min(mw, mh) * 0.5f
        val cornerPx = (cfg.cornerRadius.coerceIn(0, 100) / 100f) * maxR

        when (cfg.shape) {
            com.tzerone.tzphotoedit.model.MaskOverlayShape.RECTANGLE,
            com.tzerone.tzphotoedit.model.MaskOverlayShape.SQUARE -> {
                if (cornerPx > 0.5f) {
                    outPath.addRoundRect(rect, cornerPx, cornerPx, Path.Direction.CW)
                } else {
                    outPath.addRect(rect, Path.Direction.CW)
                }
            }
            com.tzerone.tzphotoedit.model.MaskOverlayShape.CIRCLE,
            com.tzerone.tzphotoedit.model.MaskOverlayShape.OVAL -> {
                outPath.addOval(rect, Path.Direction.CW)
            }
            com.tzerone.tzphotoedit.model.MaskOverlayShape.TRIANGLE -> {
                outPath.moveTo(cx, top)
                outPath.lineTo(right, bottom)
                outPath.lineTo(left, bottom)
                outPath.close()
            }
            com.tzerone.tzphotoedit.model.MaskOverlayShape.DIAMOND -> {
                outPath.moveTo(cx, top)
                outPath.lineTo(right, cy)
                outPath.lineTo(cx, bottom)
                outPath.lineTo(left, cy)
                outPath.close()
            }
            com.tzerone.tzphotoedit.model.MaskOverlayShape.HEXAGON -> {
                for (i in 0 until 6) {
                    val ang = (-90.0 + i * 60.0) * kotlin.math.PI / 180.0
                    val px = cx + (kotlin.math.cos(ang) * mw * 0.5f).toFloat()
                    val py = cy + (kotlin.math.sin(ang) * mh * 0.5f).toFloat()
                    if (i == 0) outPath.moveTo(px, py) else outPath.lineTo(px, py)
                }
                outPath.close()
            }
            com.tzerone.tzphotoedit.model.MaskOverlayShape.STAR -> {
                for (i in 0 until 10) {
                    val rScale = if (i % 2 == 0) 0.5f else 0.21f
                    val ang = (-90.0 + i * 36.0) * kotlin.math.PI / 180.0
                    val px = cx + (kotlin.math.cos(ang) * mw * rScale).toFloat()
                    val py = cy + (kotlin.math.sin(ang) * mh * rScale).toFloat()
                    if (i == 0) outPath.moveTo(px, py) else outPath.lineTo(px, py)
                }
                outPath.close()
            }
            com.tzerone.tzphotoedit.model.MaskOverlayShape.HEART -> {
                outPath.moveTo(cx, top + mh * 0.28f)
                outPath.cubicTo(
                    cx + mw * 0.05f, top - mh * 0.04f,
                    right + mw * 0.02f, top + mh * 0.06f,
                    right, top + mh * 0.36f
                )
                outPath.cubicTo(
                    right - mw * 0.02f, top + mh * 0.65f,
                    cx + mw * 0.20f, top + mh * 0.80f,
                    cx, bottom
                )
                outPath.cubicTo(
                    cx - mw * 0.20f, top + mh * 0.80f,
                    left + mw * 0.02f, top + mh * 0.65f,
                    left, top + mh * 0.36f
                )
                outPath.cubicTo(
                    left - mw * 0.02f, top + mh * 0.06f,
                    cx - mw * 0.05f, top - mh * 0.04f,
                    cx, top + mh * 0.28f
                )
                outPath.close()
            }
        }
        return outPath
    }
}
