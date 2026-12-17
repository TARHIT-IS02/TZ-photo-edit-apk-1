package com.tzerone.tzphotoedit.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import com.tzerone.tzphotoedit.model.GradCropCurve
import com.tzerone.tzphotoedit.model.GradCropDirection
import com.tzerone.tzphotoedit.model.GradCropMode
import com.tzerone.tzphotoedit.model.GradCropPreset
import com.tzerone.tzphotoedit.model.GradientCropConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

object GradientCropPreviewSession {
    @Volatile
    var maskPreviewLayerId: String? = null

    val suppressPreviewOverlay: ThreadLocal<Boolean> = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }
}

data class GradCropHandles(
    val startX: Float,
    val startY: Float,
    val endX: Float,
    val endY: Float
)

object GradientCropMath {

    private val BAYER_4X4 = floatArrayOf(
        0f / 16f, 8f / 16f, 2f / 16f, 10f / 16f,
        12f / 16f, 4f / 16f, 14f / 16f, 6f / 16f,
        3f / 16f, 11f / 16f, 1f / 16f, 9f / 16f,
        15f / 16f, 7f / 16f, 13f / 16f, 5f / 16f
    )

    private val maskCache = object : LruCache<String, Bitmap>(16384) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 1 else (value.byteCount / 1024).coerceAtLeast(1)
    }

    private val maskDstInPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private val maskCopyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val maskShaderMatrix = ThreadLocal.withInitial { Matrix() }

    fun clearCache() {
        maskCache.evictAll()
    }

    fun cacheKey(cfg: GradientCropConfig, w: Int, h: Int): String = buildString(128) {
        append(w).append('x').append(h).append('|')
        append(cfg.mode.ordinal).append('|')
        append((cfg.angleDeg * 10f).roundToInt()).append('|')
        append(if (cfg.inverted) 1 else 0).append('|')
        append(cfg.startPos).append(',').append(cfg.endPos).append(',').append(cfg.feather).append('|')
        append(cfg.curve.ordinal).append('|')
        append((cfg.bezierX1 * 100f).roundToInt()).append(',').append((cfg.bezierY1 * 100f).roundToInt()).append(',')
        append((cfg.bezierX2 * 100f).roundToInt()).append(',').append((cfg.bezierY2 * 100f).roundToInt()).append('|')
        append(cfg.startOpacity).append(',').append(cfg.endOpacity).append(',').append(cfg.hardness).append('|')
        append(if (cfg.dither) 1 else 0).append('|')
        append((cfg.radialCenterX * 100f).roundToInt()).append(',').append((cfg.radialCenterY * 100f).roundToInt()).append(',')
        append(cfg.radialInnerRadius).append(',').append(cfg.radialOuterRadius).append(',')
        append(cfg.radialEllipseRatio).append(',').append((cfg.radialRotationDeg * 10f).roundToInt()).append('|')
        append(cfg.edgeTop).append(',').append(cfg.edgeBottom).append(',').append(cfg.edgeLeft).append(',').append(cfg.edgeRight).append('|')
        append(cfg.strength)
    }

    fun snapAngle(deg: Float, snapThreshold: Float = 5f): Pair<Float, Boolean> {
        val norm = ((deg % 360f) + 360f) % 360f
        var bestSnap = norm
        var bestDist = Float.MAX_VALUE
        for (i in 0..8) {
            val target = i * 45f
            val d = abs(norm - target)
            if (d < bestDist) {
                bestDist = d
                bestSnap = target
            }
        }
        return if (bestDist <= snapThreshold) {
            ((bestSnap % 360f) + 360f) % 360f to true
        } else {
            norm to false
        }
    }

    fun presetConfig(preset: GradCropPreset, base: GradientCropConfig = GradientCropConfig()): GradientCropConfig {
        return when (preset) {
            GradCropPreset.FADE_TOP -> base.copy(
                enabled = true,
                mode = GradCropMode.LINEAR,
                angleDeg = GradCropDirection.TOP.angleDeg,
                inverted = false,
                startPos = 52,
                endPos = 100,
                feather = 48,
                curve = GradCropCurve.SMOOTH,
                startOpacity = 100,
                endOpacity = 0,
                hardness = 0,
                strength = 100
            )
            GradCropPreset.FADE_BOTTOM -> base.copy(
                enabled = true,
                mode = GradCropMode.LINEAR,
                angleDeg = GradCropDirection.BOTTOM.angleDeg,
                inverted = false,
                startPos = 52,
                endPos = 100,
                feather = 48,
                curve = GradCropCurve.SMOOTH,
                startOpacity = 100,
                endOpacity = 0,
                hardness = 0,
                strength = 100
            )
            GradCropPreset.FADE_LEFT -> base.copy(
                enabled = true,
                mode = GradCropMode.LINEAR,
                angleDeg = GradCropDirection.LEFT.angleDeg,
                inverted = false,
                startPos = 52,
                endPos = 100,
                feather = 48,
                curve = GradCropCurve.SMOOTH,
                startOpacity = 100,
                endOpacity = 0,
                hardness = 0,
                strength = 100
            )
            GradCropPreset.FADE_RIGHT -> base.copy(
                enabled = true,
                mode = GradCropMode.LINEAR,
                angleDeg = GradCropDirection.RIGHT.angleDeg,
                inverted = false,
                startPos = 52,
                endPos = 100,
                feather = 48,
                curve = GradCropCurve.SMOOTH,
                startOpacity = 100,
                endOpacity = 0,
                hardness = 0,
                strength = 100
            )
            GradCropPreset.FADE_BOTH_SIDES -> base.copy(
                enabled = true,
                mode = GradCropMode.MIRRORED,
                angleDeg = 0f,
                inverted = false,
                startPos = 45,
                endPos = 100,
                feather = 55,
                curve = GradCropCurve.SMOOTH,
                startOpacity = 100,
                endOpacity = 0,
                hardness = 0,
                strength = 100
            )
            GradCropPreset.SOFT_VIGNETTE -> base.copy(
                enabled = true,
                mode = GradCropMode.RADIAL,
                inverted = false,
                radialCenterX = 0.5f,
                radialCenterY = 0.5f,
                radialInnerRadius = 42,
                radialOuterRadius = 100,
                radialEllipseRatio = 100,
                radialRotationDeg = 0f,
                curve = GradCropCurve.SMOOTH,
                startOpacity = 100,
                endOpacity = 0,
                hardness = 0,
                strength = 100
            )
            GradCropPreset.DIAGONAL_FADE -> base.copy(
                enabled = true,
                mode = GradCropMode.LINEAR,
                angleDeg = GradCropDirection.BOTTOM_RIGHT.angleDeg,
                inverted = false,
                startPos = 45,
                endPos = 98,
                feather = 53,
                curve = GradCropCurve.EASE_OUT,
                startOpacity = 100,
                endOpacity = 0,
                hardness = 0,
                strength = 100
            )
        }
    }

    fun evaluateCurve(tIn: Float, cfg: GradientCropConfig): Float {
        var t = tIn.coerceIn(0f, 1f)
        val h = cfg.hardness.coerceIn(0, 100) / 100f
        if (h > 0f) {
            val halfSpan = (0.5f * (1f - h * 0.94f)).coerceAtLeast(0.01f)
            val lo = 0.5f - halfSpan
            val hi = 0.5f + halfSpan
            t = ((t - lo) / (hi - lo)).coerceIn(0f, 1f)
        }
        return when (cfg.curve) {
            GradCropCurve.LINEAR -> t
            GradCropCurve.EASE_IN -> t * t
            GradCropCurve.EASE_OUT -> 1f - (1f - t) * (1f - t)
            GradCropCurve.SMOOTH -> t * t * (3f - 2f * t)
            GradCropCurve.CUSTOM -> cubicBezierY(
                t = t,
                x1 = cfg.bezierX1.coerceIn(0f, 1f),
                y1 = cfg.bezierY1.coerceIn(0f, 1f),
                x2 = cfg.bezierX2.coerceIn(0f, 1f),
                y2 = cfg.bezierY2.coerceIn(0f, 1f)
            )
        }.coerceIn(0f, 1f)
    }

    fun cubicBezierY(t: Float, x1: Float, y1: Float, x2: Float, y2: Float): Float {
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        // Solve Bx(u) = t using Newton-Raphson + bisection fallback
        var lo = 0f
        var hi = 1f
        var u = t
        for (i in 0 until 8) {
            val inv = 1f - u
            val bx = 3f * inv * inv * u * x1 + 3f * inv * u * u * x2 + u * u * u
            val err = bx - t
            if (abs(err) < 1e-4f) break
            if (err < 0f) lo = u else hi = u
            val dbx = 3f * inv * inv * x1 + 6f * inv * u * (x2 - x1) + 3f * u * u * (1f - x2)
            val next = if (abs(dbx) > 1e-4f) u - err / dbx else (lo + hi) * 0.5f
            u = if (next in lo..hi) next else (lo + hi) * 0.5f
        }
        val inv = 1f - u
        return (3f * inv * inv * u * y1 + 3f * inv * u * u * y2 + u * u * u).coerceIn(0f, 1f)
    }

    fun evaluateAlphaNormalized(cfg: GradientCropConfig, u: Float, v: Float): Float {
        if (!cfg.enabled) return 1f
        var t = when (cfg.mode) {
            GradCropMode.LINEAR -> {
                val rad = cfg.angleDeg * (PI.toFloat() / 180f)
                val dx = cos(rad)
                val dy = sin(rad)
                val halfSpan = (abs(dx) * 0.5f + abs(dy) * 0.5f).coerceAtLeast(1e-4f)
                val proj = ((u - 0.5f) * dx + (v - 0.5f) * dy) / (2f * halfSpan) + 0.5f
                val s = cfg.startPos.coerceIn(0, 100) / 100f
                val e = cfg.endPos.coerceIn(0, 100) / 100f
                when {
                    abs(e - s) < 0.002f -> if (proj >= s) 1f else 0f
                    s < e -> ((proj - s) / (e - s)).coerceIn(0f, 1f)
                    else -> ((s - proj) / (s - e)).coerceIn(0f, 1f)
                }
            }
            GradCropMode.MIRRORED -> {
                val rad = cfg.angleDeg * (PI.toFloat() / 180f)
                val dx = cos(rad)
                val dy = sin(rad)
                val halfSpan = (abs(dx) * 0.5f + abs(dy) * 0.5f).coerceAtLeast(1e-4f)
                val dist = abs((u - 0.5f) * dx + (v - 0.5f) * dy) / halfSpan
                val s = cfg.startPos.coerceIn(0, 100) / 100f
                val e = cfg.endPos.coerceIn(0, 100) / 100f
                when {
                    abs(e - s) < 0.002f -> if (dist >= s) 1f else 0f
                    s < e -> ((dist - s) / (e - s)).coerceIn(0f, 1f)
                    else -> ((dist - e) / (s - e)).coerceIn(0f, 1f)
                }
            }
            GradCropMode.RADIAL -> {
                val du = u - cfg.radialCenterX
                val dv = v - cfg.radialCenterY
                val rot = -cfg.radialRotationDeg * (PI.toFloat() / 180f)
                val rx = du * cos(rot) - dv * sin(rot)
                val ry = du * sin(rot) + dv * cos(rot)
                val ratio = (cfg.radialEllipseRatio.coerceIn(25, 200) / 100f).coerceAtLeast(0.25f)
                val dist = hypot(rx, ry / ratio) * 2f
                val inner = cfg.radialInnerRadius.coerceIn(0, 100) / 100f
                val outer = cfg.radialOuterRadius.coerceIn(1, 150) / 100f
                when {
                    abs(outer - inner) < 0.002f -> if (dist >= inner) 1f else 0f
                    inner < outer -> ((dist - inner) / (outer - inner)).coerceIn(0f, 1f)
                    else -> ((inner - dist) / (inner - outer)).coerceIn(0f, 1f)
                }
            }
            GradCropMode.EDGES -> {
                val topLen = cfg.edgeTop.coerceIn(0, 100) / 100f
                val botLen = cfg.edgeBottom.coerceIn(0, 100) / 100f
                val leftLen = cfg.edgeLeft.coerceIn(0, 100) / 100f
                val rightLen = cfg.edgeRight.coerceIn(0, 100) / 100f
                val fTop = if (topLen > 0.001f) (v / topLen).coerceIn(0f, 1f) else 1f
                val fBot = if (botLen > 0.001f) ((1f - v) / botLen).coerceIn(0f, 1f) else 1f
                val fLeft = if (leftLen > 0.001f) (u / leftLen).coerceIn(0f, 1f) else 1f
                val fRight = if (rightLen > 0.001f) ((1f - u) / rightLen).coerceIn(0f, 1f) else 1f
                1f - (fTop * fBot * fLeft * fRight)
            }
        }

        t = evaluateCurve(t, cfg)
        if (cfg.inverted) {
            t = 1f - t
        }
        val a0 = cfg.startOpacity.coerceIn(0, 100) / 100f
        val a1 = cfg.endOpacity.coerceIn(0, 100) / 100f
        val maskAlpha = a0 + (a1 - a0) * t
        val strength = cfg.strength.coerceIn(0, 100) / 100f
        return (1f - strength + strength * maskAlpha).coerceIn(0f, 1f)
    }

    fun computeHandlesNormalized(cfg: GradientCropConfig): GradCropHandles {
        return when (cfg.mode) {
            GradCropMode.RADIAL -> {
                val rot = cfg.radialRotationDeg * (PI.toFloat() / 180f)
                val cx = cfg.radialCenterX.coerceIn(-0.2f, 1.2f)
                val cy = cfg.radialCenterY.coerceIn(-0.2f, 1.2f)
                val outer = (cfg.radialOuterRadius.coerceIn(5, 150) / 100f) * 0.5f
                GradCropHandles(
                    startX = cx,
                    startY = cy,
                    endX = cx + cos(rot) * outer,
                    endY = cy + sin(rot) * outer
                )
            }
            GradCropMode.MIRRORED -> {
                val rad = cfg.angleDeg * (PI.toFloat() / 180f)
                val dx = cos(rad)
                val dy = sin(rad)
                val halfSpan = (abs(dx) * 0.5f + abs(dy) * 0.5f).coerceAtLeast(1e-4f)
                val s = cfg.startPos.coerceIn(0, 100) / 100f
                val e = cfg.endPos.coerceIn(0, 100) / 100f
                GradCropHandles(
                    startX = 0.5f + dx * (s * halfSpan),
                    startY = 0.5f + dy * (s * halfSpan),
                    endX = 0.5f + dx * (e * halfSpan),
                    endY = 0.5f + dy * (e * halfSpan)
                )
            }
            else -> {
                val rad = cfg.angleDeg * (PI.toFloat() / 180f)
                val dx = cos(rad)
                val dy = sin(rad)
                val halfSpan = (abs(dx) * 0.5f + abs(dy) * 0.5f).coerceAtLeast(1e-4f)
                val s = cfg.startPos.coerceIn(0, 100) / 100f
                val e = cfg.endPos.coerceIn(0, 100) / 100f
                val sCentered = (s - 0.5f) * 2f * halfSpan
                val eCentered = (e - 0.5f) * 2f * halfSpan
                GradCropHandles(
                    startX = 0.5f + dx * sCentered,
                    startY = 0.5f + dy * sCentered,
                    endX = 0.5f + dx * eCentered,
                    endY = 0.5f + dy * eCentered
                )
            }
        }
    }

    fun applyHandleDragNormalized(
        cfg: GradientCropConfig,
        handles: GradCropHandles,
        isStart: Boolean,
        nu: Float,
        nv: Float,
        enableAngleSnap: Boolean = true
    ): Pair<GradientCropConfig, Boolean> {
        val cu = nu.coerceIn(-0.25f, 1.25f)
        val cv = nv.coerceIn(-0.25f, 1.25f)

        if (cfg.mode == GradCropMode.RADIAL) {
            return if (isStart) {
                cfg.copy(
                    enabled = true,
                    radialCenterX = cu.coerceIn(0f, 1f),
                    radialCenterY = cv.coerceIn(0f, 1f)
                ) to false
            } else {
                val du = cu - cfg.radialCenterX
                val dv = cv - cfg.radialCenterY
                val rawDeg = Math.toDegrees(atan2(dv.toDouble(), du.toDouble())).toFloat()
                val (deg, snapped) = if (enableAngleSnap) snapAngle(rawDeg, 5f) else (rawDeg to false)
                val radiusPct = (hypot(du, dv) * 200f).roundToInt().coerceIn(5, 150)
                cfg.copy(
                    enabled = true,
                    radialOuterRadius = radiusPct,
                    radialRotationDeg = deg
                ) to snapped
            }
        }

        val sx = if (isStart) cu else handles.startX
        val sy = if (isStart) cv else handles.startY
        val ex = if (isStart) handles.endX else cu
        val ey = if (isStart) handles.endY else cv

        val vx = ex - sx
        val vy = ey - sy
        val len = hypot(vx, vy)
        val rawDeg = if (len > 0.015f) {
            Math.toDegrees(atan2(vy.toDouble(), vx.toDouble())).toFloat()
        } else {
            cfg.angleDeg
        }
        val (deg, snapped) = if (enableAngleSnap && len > 0.015f) {
            snapAngle(rawDeg, 5f)
        } else {
            (((rawDeg % 360f) + 360f) % 360f) to false
        }

        val rad = deg * (PI.toFloat() / 180f)
        val dx = cos(rad)
        val dy = sin(rad)
        val halfSpan = (abs(dx) * 0.5f + abs(dy) * 0.5f).coerceAtLeast(1e-4f)

        return if (cfg.mode == GradCropMode.MIRRORED) {
            val sProj = (abs((sx - 0.5f) * dx + (sy - 0.5f) * dy) / halfSpan * 100f).roundToInt().coerceIn(0, 100)
            val eProj = (abs((ex - 0.5f) * dx + (ey - 0.5f) * dy) / halfSpan * 100f).roundToInt().coerceIn(0, 100)
            val sFinal = min(sProj, eProj)
            val eFinal = max(sProj, eProj).coerceAtLeast(sFinal)
            cfg.copy(
                enabled = true,
                angleDeg = deg,
                startPos = sFinal,
                endPos = eFinal,
                feather = abs(eFinal - sFinal).coerceIn(0, 100)
            ) to snapped
        } else {
            val sPct = ((((sx - 0.5f) * dx + (sy - 0.5f) * dy) / (2f * halfSpan) + 0.5f) * 100f).roundToInt().coerceIn(0, 100)
            val ePct = ((((ex - 0.5f) * dx + (ey - 0.5f) * dy) / (2f * halfSpan) + 0.5f) * 100f).roundToInt().coerceIn(0, 100)
            cfg.copy(
                enabled = true,
                mode = if (cfg.mode == GradCropMode.EDGES) GradCropMode.LINEAR else cfg.mode,
                angleDeg = deg,
                startPos = sPct,
                endPos = ePct,
                feather = abs(ePct - sPct).coerceIn(0, 100)
            ) to snapped
        }
    }

    fun getOrBuildMaskBitmap(
        cfg: GradientCropConfig,
        targetW: Int,
        targetH: Int,
        interactive: Boolean
    ): Bitmap {
        val maxDim = if (interactive) 112 else 256
        val scale = min(1f, maxDim.toFloat() / max(targetW, targetH).coerceAtLeast(1))
        val mw = (targetW * scale).roundToInt().coerceIn(16, maxDim)
        val mh = (targetH * scale).roundToInt().coerceIn(16, maxDim)
        val key = "M|" + cacheKey(cfg, mw, mh)
        maskCache.get(key)?.let { if (!it.isRecycled) return it }

        val pixels = IntArray(mw * mh)
        val ditherAmp = if (cfg.dither) 1.5f / 255f else 0f
        val invW = 1f / max(1, mw - 1)
        val invH = 1f / max(1, mh - 1)
        for (y in 0 until mh) {
            val v = y * invH
            val rowOff = y * mw
            val bRow = (y and 3) shl 2
            for (x in 0 until mw) {
                val u = x * invW
                var a = evaluateAlphaNormalized(cfg, u, v)
                if (ditherAmp > 0f && a > 0.001f && a < 0.999f) {
                    val bVal = BAYER_4X4[bRow + (x and 3)] - 0.5f
                    a = (a + bVal * ditherAmp).coerceIn(0f, 1f)
                }
                val aByte = (a * 255f + 0.5f).toInt().coerceIn(0, 255)
                pixels[rowOff + x] = (aByte shl 24) or 0x00FFFFFF
            }
        }
        val bmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, mw, 0, 0, mw, mh)
        maskCache.put(key, bmp)
        return bmp
    }

    fun getOrBuildGrayscalePreviewBitmap(
        cfg: GradientCropConfig,
        targetW: Int,
        targetH: Int,
        interactive: Boolean
    ): Bitmap {
        val maxDim = if (interactive) 112 else 224
        val scale = min(1f, maxDim.toFloat() / max(targetW, targetH).coerceAtLeast(1))
        val mw = (targetW * scale).roundToInt().coerceIn(16, maxDim)
        val mh = (targetH * scale).roundToInt().coerceIn(16, maxDim)
        val key = "G|" + cacheKey(cfg, mw, mh)
        maskCache.get(key)?.let { if (!it.isRecycled) return it }

        val pixels = IntArray(mw * mh)
        val invW = 1f / max(1, mw - 1)
        val invH = 1f / max(1, mh - 1)
        for (y in 0 until mh) {
            val v = y * invH
            val rowOff = y * mw
            for (x in 0 until mw) {
                val a = evaluateAlphaNormalized(cfg, x * invW, v)
                val lum = (a * 255f + 0.5f).toInt().coerceIn(0, 255)
                pixels[rowOff + x] = Color.argb(215, lum, lum, lum)
            }
        }
        val bmp = Bitmap.createBitmap(mw, mh, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, mw, 0, 0, mw, mh)
        maskCache.put(key, bmp)
        return bmp
    }

    /**
     * Wraps a layer draw block cleanly with Gradient Crop non-destructive DST_IN masking
     * (and draws grayscale mask overlay if `GradientCropPreviewSession.maskPreviewLayerId == layerId`).
     */
    inline fun drawWithGradientCrop(
        canvas: Canvas,
        layerId: String,
        cfg: GradientCropConfig,
        localBounds: RectF,
        interactive: Boolean,
        uvBounds: RectF = localBounds,
        drawContent: () -> Unit
    ) {
        if (!cfg.enabled || localBounds.width() <= 1f || localBounds.height() <= 1f) {
            drawContent()
            return
        }
        val targetW = uvBounds.width().coerceAtLeast(8f).roundToInt()
        val targetH = uvBounds.height().coerceAtLeast(8f).roundToInt()
        val saveId = canvas.saveLayer(localBounds, null)
        try {
            drawContent()
            val maskBmp = getOrBuildMaskBitmap(
                cfg = cfg,
                targetW = targetW,
                targetH = targetH,
                interactive = interactive
            )
            drawMaskIntoBounds(canvas, maskBmp, localBounds, uvBounds, dstIn = true)
        } finally {
            canvas.restoreToCount(saveId)
        }

        if (GradientCropPreviewSession.maskPreviewLayerId == layerId &&
            GradientCropPreviewSession.suppressPreviewOverlay.get() != true
        ) {
            val grayBmp = getOrBuildGrayscalePreviewBitmap(
                cfg = cfg,
                targetW = targetW,
                targetH = targetH,
                interactive = interactive
            )
            drawMaskIntoBounds(canvas, grayBmp, uvBounds, uvBounds, dstIn = false)
        }
    }

    fun drawMaskIntoBounds(
        canvas: Canvas,
        maskBmp: Bitmap,
        drawBounds: RectF,
        uvBounds: RectF = drawBounds,
        dstIn: Boolean
    ) {
        if (maskBmp.isRecycled) return
        val paint = if (dstIn) maskDstInPaint else maskCopyPaint
        if (drawBounds == uvBounds) {
            paint.shader = null
            canvas.drawBitmap(maskBmp, null, drawBounds, paint)
            return
        }
        val mat = maskShaderMatrix.get() ?: Matrix()
        mat.reset()
        mat.postScale(
            uvBounds.width().coerceAtLeast(1f) / maskBmp.width.coerceAtLeast(1).toFloat(),
            uvBounds.height().coerceAtLeast(1f) / maskBmp.height.coerceAtLeast(1).toFloat()
        )
        mat.postTranslate(uvBounds.left, uvBounds.top)
        val shader = BitmapShader(maskBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        shader.setLocalMatrix(mat)
        paint.shader = shader
        canvas.drawRect(drawBounds, paint)
        paint.shader = null
    }
}
