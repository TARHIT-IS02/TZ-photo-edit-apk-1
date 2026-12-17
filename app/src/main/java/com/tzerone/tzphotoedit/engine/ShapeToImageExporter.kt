package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object ShapeToImageExporter {

    enum class HtmlShapeKind(
        val id: String,
        val label: String,
        val defaultWidthRatio: Float,
        val defaultHeightRatio: Float,
        val isSquareOrCircle: Boolean
    ) {
        RECT("rect", "Rectangle", 0.48f, 0.30f, false),
        RRECT("rrect", "Round Rect", 0.48f, 0.30f, false),
        SQUARE("square", "Square", 0.38f, 0.38f, true),
        RSQUARE("rsquare", "Round Square", 0.38f, 0.38f, true),
        CIRCLE("circle", "Circle", 0.38f, 0.38f, true),
        ELLIPSE("ellipse", "Ellipse", 0.48f, 0.30f, false),
        TRIANGLE("triangle", "Triangle", 0.40f, 0.36f, false),
        HEXAGON("hexagon", "Hexagon", 0.40f, 0.36f, false),
        STAR("star", "Star", 0.40f, 0.40f, false),
        LINE("line", "Line", 0.52f, 0.08f, false),
        ARROW("arrow", "Arrow", 0.52f, 0.18f, false)
    }

    fun drawShape(
        canvas: Canvas,
        kind: HtmlShapeKind,
        bounds: RectF,
        fillPaint: Paint,
        strokePaint: Paint
    ) {
        val x0 = bounds.left
        val y0 = bounds.top
        val x1 = bounds.right
        val y1 = bounds.bottom
        val w = bounds.width()
        val h = bounds.height()
        val path = Path()

        when (kind) {
            HtmlShapeKind.RECT, HtmlShapeKind.SQUARE -> {
                canvas.drawRect(bounds, fillPaint)
            }
            HtmlShapeKind.RRECT, HtmlShapeKind.RSQUARE -> {
                val r = min(w, h) * 0.22f
                canvas.drawRoundRect(bounds, r, r, fillPaint)
            }
            HtmlShapeKind.CIRCLE, HtmlShapeKind.ELLIPSE -> {
                canvas.drawOval(bounds, fillPaint)
            }
            HtmlShapeKind.TRIANGLE -> {
                path.moveTo(x0 + w * 0.5f, y0)
                path.lineTo(x1, y1)
                path.lineTo(x0, y1)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            HtmlShapeKind.HEXAGON -> {
                val cy = y0 + h * 0.5f
                path.moveTo(x0 + w * 0.25f, y0)
                path.lineTo(x0 + w * 0.75f, y0)
                path.lineTo(x1, cy)
                path.lineTo(x0 + w * 0.75f, y1)
                path.lineTo(x0 + w * 0.25f, y1)
                path.lineTo(x0, cy)
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            HtmlShapeKind.STAR -> {
                val cx = x0 + w * 0.5f
                val cy = y0 + h * 0.5f
                for (i in 0 until 10) {
                    val a = -PI / 2.0 + i * (PI / 5.0)
                    val k = if (i % 2 != 0) 0.42f else 1f
                    val px = cx + (cos(a).toFloat() * (w * 0.5f) * k)
                    val py = cy + (sin(a).toFloat() * (h * 0.5f) * k)
                    if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
                }
                path.close()
                canvas.drawPath(path, fillPaint)
            }
            HtmlShapeKind.LINE -> {
                val cy = y0 + h * 0.5f
                val pad = strokePaint.strokeWidth * 0.6f
                canvas.drawLine(x0 + pad, cy, x1 - pad, cy, strokePaint)
            }
            HtmlShapeKind.ARROW -> {
                val cy = y0 + h * 0.5f
                val pad = strokePaint.strokeWidth * 0.7f
                val sx = x0 + pad
                val ex = x1 - pad
                val len = max(1f, ex - sx)
                val hd = min(len * 0.42f, max(h * 0.44f, strokePaint.strokeWidth * 2.6f))
                path.moveTo(sx, cy)
                path.lineTo(ex, cy)
                path.moveTo(ex - cos(-0.55).toFloat() * hd, cy - sin(-0.55).toFloat() * hd)
                path.lineTo(ex, cy)
                path.lineTo(ex - cos(0.55).toFloat() * hd, cy - sin(0.55).toFloat() * hd)
                canvas.drawPath(path, strokePaint)
            }
        }
    }

    fun renderPreviewBitmap(kind: HtmlShapeKind, sizePx: Int): Bitmap {
        val safeSize = sizePx.coerceIn(16, 512)
        val bmp = try {
            Bitmap.createBitmap(safeSize, safeSize, Bitmap.Config.ARGB_8888)
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
            Bitmap.createBitmap(min(safeSize, 96), min(safeSize, 96), Bitmap.Config.ARGB_8888)
        }
        val actualSize = bmp.width.toFloat()
        val c = Canvas(bmp)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#475569")
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#475569")
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = max(3f, actualSize * 0.08f)
        }
        val m = actualSize * 0.16f
        val rect = when (kind) {
            HtmlShapeKind.RECT, HtmlShapeKind.RRECT, HtmlShapeKind.ELLIPSE ->
                RectF(m, actualSize * 0.25f, actualSize - m, actualSize * 0.75f)
            HtmlShapeKind.LINE, HtmlShapeKind.ARROW ->
                RectF(m, actualSize * 0.22f, actualSize - m, actualSize * 0.78f)
            else ->
                RectF(m, m, actualSize - m, actualSize - m)
        }
        drawShape(c, kind, rect, fillPaint, strokePaint)
        return bmp
    }

    private fun trimTransparentMargins(src: Bitmap): Bitmap {
        if (src.isRecycled) return src
        val w = src.width
        val h = src.height
        val row = try {
            IntArray(w)
        } catch (_: OutOfMemoryError) {
            return src
        }
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            src.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) > 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return src
        val tw = (maxX - minX + 1).coerceAtLeast(1)
        val th = (maxY - minY + 1).coerceAtLeast(1)
        if (minX == 0 && minY == 0 && tw == w && th == h) return src
        return try {
            Bitmap.createBitmap(src, minX, minY, tw, th)
        } catch (_: OutOfMemoryError) {
            PixelLabRenderer.trimMemoryCritical()
            src
        }
    }

    fun exportShapeToVectorLayer(
        project: ProjectState,
        kind: HtmlShapeKind,
        widthPct: Int = (kind.defaultWidthRatio * 100f).roundToInt(),
        heightPct: Int = (kind.defaultHeightRatio * 100f).roundToInt(),
        lockedRatio: Boolean = kind.isSquareOrCircle,
        id: String = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
    ): ShapeLayer {
        val ab = project.activeArtboard()
        val cw = ab.width.coerceAtLeast(100).toFloat()
        val ch = ab.height.coerceAtLeast(100).toFloat()
        val targetW = (cw * (widthPct.coerceIn(5, 300) / 100f)).coerceAtLeast(24f)
        val targetH = if (lockedRatio && kind.isSquareOrCircle) {
            targetW
        } else {
            (ch * (heightPct.coerceIn(5, 300) / 100f)).coerceAtLeast(24f)
        }
        val (shapeLabel, cornerRadius) = when (kind) {
            HtmlShapeKind.RECT, HtmlShapeKind.SQUARE -> BoundedShapeLabel.RECT to 0
            HtmlShapeKind.RRECT, HtmlShapeKind.RSQUARE -> BoundedShapeLabel.RECT to 44
            HtmlShapeKind.CIRCLE, HtmlShapeKind.ELLIPSE -> BoundedShapeLabel.OVAL to 0
            HtmlShapeKind.TRIANGLE -> BoundedShapeLabel.TRI1 to 0
            HtmlShapeKind.HEXAGON -> BoundedShapeLabel.HEX to 0
            HtmlShapeKind.STAR -> BoundedShapeLabel.STAR to 0
            HtmlShapeKind.LINE -> BoundedShapeLabel.LINE to 100
            HtmlShapeKind.ARROW -> BoundedShapeLabel.ARROW to 0
        }
        return ShapeLayer(
            id = id,
            name = kind.label,
            x = ab.x + ab.width / 2f,
            y = ab.y + ab.height / 2f,
            width = targetW,
            height = targetH,
            shapeLabel = shapeLabel,
            cornerRadius = cornerRadius,
            color = Color.WHITE
        )
    }

    fun exportShapeToImageLayer(
        context: Context,
        project: ProjectState,
        kind: HtmlShapeKind,
        widthPct: Int = (kind.defaultWidthRatio * 100f).roundToInt(),
        heightPct: Int = (kind.defaultHeightRatio * 100f).roundToInt(),
        lockedRatio: Boolean = kind.isSquareOrCircle
    ): ImageLayer? {
        val ab = project.activeArtboard()
        val cw = ab.width.coerceAtLeast(100).toFloat()
        val ch = ab.height.coerceAtLeast(100).toFloat()
        val targetW = (cw * (widthPct.coerceIn(5, 300) / 100f)).coerceAtLeast(24f)
        val targetH = if (lockedRatio && kind.isSquareOrCircle) {
            targetW
        } else {
            (ch * (heightPct.coerceIn(5, 300) / 100f)).coerceAtLeast(24f)
        }

        // High-res PNG backing for crisp scaling/warping without pixelation
        val renderScale = (2048f / max(targetW, targetH)).coerceIn(1f, 4f)
        var bmpW = (targetW * renderScale).roundToInt().coerceIn(128, 3072)
        var bmpH = (targetH * renderScale).roundToInt().coerceIn(128, 3072)
        var pad = if (kind == HtmlShapeKind.LINE || kind == HtmlShapeKind.ARROW) 32f else 8f
        var raw: Bitmap? = null
        for (attempt in 0..2) {
            val rw = (bmpW + pad * 2).roundToInt().coerceAtLeast(16)
            val rh = (bmpH + pad * 2).roundToInt().coerceAtLeast(16)
            raw = try {
                Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888)
            } catch (_: OutOfMemoryError) {
                PixelLabRenderer.trimMemoryCritical()
                bmpW = (bmpW * 0.6f).roundToInt().coerceAtLeast(48)
                bmpH = (bmpH * 0.6f).roundToInt().coerceAtLeast(48)
                pad *= 0.6f
                null
            }
            if (raw != null) break
        }
        val validRaw = raw ?: return null

        val c = Canvas(validRaw)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.WHITE
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = max(14f, min(bmpW, bmpH) * 0.22f)
        }
        drawShape(c, kind, RectF(pad, pad, pad + bmpW, pad + bmpH), fillPaint, strokePaint)
        val trimmed = trimTransparentMargins(validRaw)
        if (trimmed !== validRaw && !validRaw.isRecycled) validRaw.recycle()

        val seq = MediaImportHelper.nextSequenceId()
        val savedPath = runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val file = File(dir, "shape_${kind.id}_${System.currentTimeMillis()}_$seq.png")
            FileOutputStream(file).use { out ->
                trimmed.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            file.absolutePath
        }.getOrNull()

        val trimmedAspect = trimmed.width.coerceAtLeast(1).toFloat() / trimmed.height.coerceAtLeast(1).toFloat()
        if (!trimmed.isRecycled) trimmed.recycle()
        if (savedPath == null) return null

        val finalW = targetW
        val finalH = if (kind == HtmlShapeKind.LINE || kind == HtmlShapeKind.ARROW) {
            (targetW / trimmedAspect).coerceAtLeast(20f)
        } else if (lockedRatio && kind.isSquareOrCircle) {
            finalW
        } else {
            targetH
        }

        return ImageLayer(
            id = "shape_img_${System.currentTimeMillis()}_$seq",
            name = kind.label,
            x = ab.x + ab.width / 2f,
            y = ab.y + ab.height / 2f,
            width = finalW,
            height = finalH,
            uriString = savedPath
        )
    }
}
