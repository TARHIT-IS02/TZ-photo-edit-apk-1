package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.ColorCluster
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.ColorHarmonySet
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.GradientAlignment
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.PaletteAnalysisResult
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.analyzeSolidColor
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.argbLuminance
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.colorDist
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.colorDistRgb
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.contrastRatio
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.hslToArgb
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.hypot3
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.linearizeChannel
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.normalizeGradientAlignment
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.packArgb
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.relativeLuminance
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.rgbToHsl
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer.wcagRelativeLuminance

internal fun ColorPaletteAnalyzer.detectGradientAlignmentImpl(
        sampleR: List<Int>,
        sampleG: List<Int>,
        sampleB: List<Int>,
        sampleU: List<Float>,
        sampleV: List<Float>,
        minU: Float = 0f,
        maxU: Float = 1f,
        minV: Float = 0f,
        maxV: Float = 1f
    ): GradientAlignment {
    val n = sampleR.size
    if (n < 4) {
        return GradientAlignment(GradientDirection.LINEAR_V, 180f, 0.5f, 0f, 0.5f, 1f)
    }

    val spanU = (maxU - minU).coerceAtLeast(0.05f)
    val spanV = (maxV - minV).coerceAtLeast(0.05f)
    val midU = (minU + maxU) * 0.5f
    val midV = (minV + maxV) * 0.5f

    var lR = 0.0; var lG = 0.0; var lB = 0.0; var lC = 0
    var rR = 0.0; var rG = 0.0; var rB = 0.0; var rC = 0
    var tR = 0.0; var tG = 0.0; var tB = 0.0; var tC = 0
    var bR = 0.0; var bG = 0.0; var bB = 0.0; var bC = 0
    var cR = 0.0; var cG = 0.0; var cB = 0.0; var cC = 0
    var eR = 0.0; var eG = 0.0; var eB = 0.0; var eC = 0

    for (i in 0 until n) {
        val nu = (sampleU[i] - minU) / spanU
        val nv = (sampleV[i] - minV) / spanV
        val r = sampleR[i].toDouble()
        val g = sampleG[i].toDouble()
        val b = sampleB[i].toDouble()

        if (nu < 0.36f) { lR += r; lG += g; lB += b; lC++ }
        if (nu > 0.64f) { rR += r; rG += g; rB += b; rC++ }
        if (nv < 0.36f) { tR += r; tG += g; tB += b; tC++ }
        if (nv > 0.64f) { bR += r; bG += g; bB += b; bC++ }

        val dCenter = hypot((nu - 0.5f).toDouble(), (nv - 0.5f).toDouble())
        if (dCenter <= 0.28) {
            cR += r; cG += g; cB += b; cC++
        } else if (dCenter >= 0.42) {
            eR += r; eG += g; eB += b; eC++
        }
    }

    val hContrast = if (lC > 0 && rC > 0) {
        hypot3((rR / rC) - (lR / lC), (rG / rC) - (lG / lC), (rB / rC) - (lB / lC))
    } else 0.0
    val vContrast = if (tC > 0 && bC > 0) {
        hypot3((bR / bC) - (tR / tC), (bG / bC) - (tG / tC), (bB / bC) - (tB / tC))
    } else 0.0
    val radContrast = if (cC > 0 && eC > 0) {
        hypot3((eR / eC) - (cR / cC), (eG / eC) - (cG / cC), (eB / eC) - (cB / cC))
    } else 0.0

    val linMag = hypot(hContrast, vContrast)
    if (radContrast > linMag * 1.28 && radContrast > 18.0) {
        val radiusEdgeU = min(0.96f, midU + spanU * 0.48f)
        val radiusEdgeV = min(0.96f, midV + spanV * 0.48f)
        return GradientAlignment(
            type = GradientDirection.RADIAL,
            angle = 0f,
            startX = midU.coerceIn(0.15f, 0.85f),
            startY = midV.coerceIn(0.15f, 0.85f),
            endX = radiusEdgeU,
            endY = radiusEdgeV
        )
    }

    // Compute directional gradient vector in RGB luminance + chromatic space
    val hSign = if (lC > 0 && rC > 0) {
        val lLum = relativeLuminanceD(lR / lC, lG / lC, lB / lC)
        val rLum = relativeLuminanceD(rR / rC, rG / rC, rB / rC)
        if (lLum <= rLum) 1.0 else -1.0
    } else 1.0
    val vSign = if (tC > 0 && bC > 0) {
        val tLum = relativeLuminanceD(tR / tC, tG / tC, tB / tC)
        val bLum = relativeLuminanceD(bR / bC, bG / bC, bB / bC)
        if (tLum <= bLum) 1.0 else -1.0
    } else 1.0

    var vx = hContrast * hSign
    var vy = vContrast * vSign
    val mag = hypot(vx, vy)
    if (mag < 4.0) {
        // Flat / subtle image -> clean vertical highlight-to-shadow alignment
        return GradientAlignment(
            type = GradientDirection.LINEAR_V,
            angle = 180f,
            startX = midU,
            startY = minV.coerceIn(0f, 0.9f),
            endX = midU,
            endY = maxV.coerceIn(0.1f, 1f)
        )
    }
    vx /= mag
    vy /= mag

    // Convert unit screen vector (vx, vy) to Paint angle (0 = up? wait: in ShapePathBuilder LINEAR_DIAG uses cos(rad), sin(rad), LINEAR_H=90, LINEAR_V=180)
    // Compute exact anchor endpoints anchored to the image bounds
    val halfW = spanU * 0.48f
    val halfH = spanV * 0.48f
    val sx = (midU - vx.toFloat() * halfW).coerceIn(0.02f, 0.98f)
    val sy = (midV - vy.toFloat() * halfH).coerceIn(0.02f, 0.98f)
    val ex = (midU + vx.toFloat() * halfW).coerceIn(0.02f, 0.98f)
    val ey = (midV + vy.toFloat() * halfH).coerceIn(0.02f, 0.98f)

    val degFromX = atan2(vy, vx) * 180.0 / PI
    val cssAngle = (((degFromX + 90.0) % 360.0) + 360.0) % 360.0
    val dir = when {
        abs(vy) < 0.34 -> GradientDirection.LINEAR_H
        abs(vx) < 0.34 -> GradientDirection.LINEAR_V
        else -> GradientDirection.LINEAR_DIAG
    }
    val finalSx = if (dir == GradientDirection.LINEAR_V) midU else sx
    val finalEx = if (dir == GradientDirection.LINEAR_V) midU else ex
    val finalSy = if (dir == GradientDirection.LINEAR_H) midV else sy
    val finalEy = if (dir == GradientDirection.LINEAR_H) midV else ey

    return GradientAlignment(
        type = dir,
        angle = cssAngle.toFloat(),
        startX = finalSx.coerceIn(0f, 1f),
        startY = finalSy.coerceIn(0f, 1f),
        endX = finalEx.coerceIn(0f, 1f),
        endY = finalEy.coerceIn(0f, 1f)
    )
}

internal fun ColorPaletteAnalyzer.sampleSpatialStopsAlongAlignmentImpl(
        sampleR: List<Int>,
        sampleG: List<Int>,
        sampleB: List<Int>,
        sampleU: List<Float>,
        sampleV: List<Float>,
        alignment: GradientAlignment
    ): List<GradientStop> {
    val n = sampleR.size
    if (n == 0) return emptyList()

    val bandCount = 5
    val bandR = DoubleArray(bandCount)
    val bandG = DoubleArray(bandCount)
    val bandB = DoubleArray(bandCount)
    val bandCnt = IntArray(bandCount)

    val ax = alignment.startX
    val ay = alignment.startY
    val dx = alignment.endX - ax
    val dy = alignment.endY - ay
    val lenSq = (dx * dx + dy * dy).coerceAtLeast(1e-4f)
    val radMax = sqrt(lenSq).coerceAtLeast(0.05f)

    for (i in 0 until n) {
        val t = if (alignment.type == GradientDirection.RADIAL) {
            (hypot(sampleU[i] - ax, sampleV[i] - ay) / radMax).coerceIn(0f, 1f)
        } else {
            (((sampleU[i] - ax) * dx + (sampleV[i] - ay) * dy) / lenSq).coerceIn(0f, 1f)
        }
        val bIdx = (t * (bandCount - 0.001f)).toInt().coerceIn(0, bandCount - 1)
        bandR[bIdx] += sampleR[i]
        bandG[bIdx] += sampleG[i]
        bandB[bIdx] += sampleB[i]
        bandCnt[bIdx]++
    }

    val rawStops = ArrayList<GradientStop>(bandCount)
    for (b in 0 until bandCount) {
        if (bandCnt[b] > 0) {
            val c = packArgb(
                255,
                (bandR[b] / bandCnt[b]).roundToInt(),
                (bandG[b] / bandCnt[b]).roundToInt(),
                (bandB[b] / bandCnt[b]).roundToInt()
            )
            rawStops.add(GradientStop(b / (bandCount - 1f), c))
        }
    }
    if (rawStops.size < 2) return emptyList()

    // Collapse flat intermediate stops so gradients stay clean (2 to 4 crisp stops)
    val pruned = ArrayList<GradientStop>(rawStops.size)
    pruned.add(rawStops.first().copy(offset = 0f))
    for (i in 1 until rawStops.lastIndex) {
        val prev = pruned.last().color
        val cur = rawStops[i].color
        val next = rawStops[i + 1].color
        if (colorDist(prev, cur) >= 18.0 && colorDist(cur, next) >= 16.0) {
            pruned.add(rawStops[i])
        }
    }
    val lastColor = rawStops.last().color
    if (colorDist(pruned.first().color, lastColor) < 12.0 && pruned.size == 1) {
        // Flat region: slightly modulate second stop for usable gradient
        val shifted = if (argbLuminance(lastColor) > 0.5) {
            blendRgb(lastColor, 0xFF000000.toInt(), 0.22f)
        } else {
            blendRgb(lastColor, 0xFFFFFFFF.toInt(), 0.25f)
        }
        pruned.add(GradientStop(1f, shifted))
    } else {
        pruned.add(GradientStop(1f, lastColor))
    }
    return pruned
}

internal fun ColorPaletteAnalyzer.normalizeGradientAlignmentImpl(grad: GradientFill): GradientFill {
    if (grad.startX != null && grad.startY != null && grad.endX != null && grad.endY != null) {
        return grad
    }
    return when (grad.type) {
        GradientDirection.LINEAR_H -> grad.copy(startX = 0f, startY = 0.5f, endX = 1f, endY = 0.5f)
        GradientDirection.LINEAR_V -> grad.copy(startX = 0.5f, startY = 0f, endX = 0.5f, endY = 1f)
        GradientDirection.RADIAL -> grad.copy(startX = 0.5f, startY = 0.5f, endX = 0.96f, endY = 0.96f)
        GradientDirection.LINEAR_DIAG -> {
            val rad = grad.angle * PI / 180.0
            val dx = (cos(rad) * 0.5).toFloat()
            val dy = (sin(rad) * 0.5).toFloat()
            grad.copy(
                startX = (0.5f - dx).coerceIn(0f, 1f),
                startY = (0.5f - dy).coerceIn(0f, 1f),
                endX = (0.5f + dx).coerceIn(0f, 1f),
                endY = (0.5f + dy).coerceIn(0f, 1f)
            )
        }
    }
}

internal fun ColorPaletteAnalyzer.mergeClustersImpl(seeds: List<ColorCluster>, mergeDist: Double, maxOut: Int): List<ColorCluster> {
    val out = ArrayList<ColorCluster>(maxOut)
    for (s in seeds) {
        var mergedInto: ColorCluster? = null
        var bestD = mergeDist
        for (existing in out) {
            val d = colorDistRgb(s.r, s.g, s.b, existing.r, existing.g, existing.b)
            if (d < bestD) {
                bestD = d
                mergedInto = existing
            }
        }
        if (mergedInto != null) {
            mergedInto.rSum += s.rSum
            mergedInto.gSum += s.gSum
            mergedInto.bSum += s.bSum
            mergedInto.xSum += s.xSum
            mergedInto.ySum += s.ySum
            mergedInto.weight += s.weight
        } else if (out.size < maxOut * 2) {
            out.add(s.copy())
        }
    }
    return out.sortedByDescending { it.weight }.take(maxOut)
}

internal fun ColorPaletteAnalyzer.pickDistinctArgbImpl(
        candidates: List<Int>,
        minDist: Double,
        limit: Int,
        exclude: List<Int> = emptyList()
    ): List<Int> {
    val picked = ArrayList<Int>(limit)
    for (c in candidates) {
        if (picked.size >= limit) break
        if (exclude.any { colorDist(it, c) < minDist * 0.75 }) continue
        if (picked.any { colorDist(it, c) < minDist }) continue
        picked.add(c)
    }
    return picked
}

internal fun ColorPaletteAnalyzer.addUniqueGradientImpl(target: MutableList<GradientFill>, cand: GradientFill) {
    val cFirst = cand.stops.firstOrNull()?.color ?: return
    val cLast = cand.stops.lastOrNull()?.color ?: return
    val dup = target.any { existing ->
        val eFirst = existing.stops.firstOrNull()?.color ?: 0
        val eLast = existing.stops.lastOrNull()?.color ?: 0
        existing.type == cand.type &&
            existing.stops.size == cand.stops.size &&
            colorDist(eFirst, cFirst) < 16.0 &&
            colorDist(eLast, cLast) < 16.0
    }
    if (!dup) target.add(cand)
}

internal fun ColorPaletteAnalyzer.fallbackResultImpl(sourceGradient: GradientFill?): PaletteAnalysisResult {
    val base = analyzeSolidColor(0xFF3B82F6.toInt())
    return if (sourceGradient != null) {
        base.copy(primaryGradients = listOf(normalizeGradientAlignment(sourceGradient)) + base.primaryGradients)
    } else base
}

internal fun ColorPaletteAnalyzer.packArgbImpl(a: Int, r: Int, g: Int, b: Int): Int {
    return ((a and 0xFF) shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
}

internal fun ColorPaletteAnalyzer.relativeLuminanceImpl(r: Int, g: Int, b: Int): Double = relativeLuminanceD(r.toDouble(), g.toDouble(), b.toDouble())

    internal fun relativeLuminanceD(r: Double, g: Double, b: Double): Double {
    return (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
}

internal fun ColorPaletteAnalyzer.argbLuminanceImpl(c: Int): Double {
    return relativeLuminance((c ushr 16) and 0xFF, (c ushr 8) and 0xFF, c and 0xFF)
}

internal fun ColorPaletteAnalyzer.hsvSaturationImpl(r: Int, g: Int, b: Int): Double {
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    return if (maxC <= 0) 0.0 else (maxC - minC).toDouble() / maxC.toDouble()
}

internal fun ColorPaletteAnalyzer.colorDistImpl(c1: Int, c2: Int): Double {
    return colorDistRgb(
        (c1 ushr 16) and 0xFF, (c1 ushr 8) and 0xFF, c1 and 0xFF,
        (c2 ushr 16) and 0xFF, (c2 ushr 8) and 0xFF, c2 and 0xFF
    )
}

internal fun ColorPaletteAnalyzer.colorDistRgbImpl(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Double {
    val dr = (r1 - r2).toDouble()
    val dg = (g1 - g2).toDouble()
    val db = (b1 - b2).toDouble()
    val rMean = (r1 + r2) * 0.5
    return sqrt((2.0 + rMean / 256.0) * dr * dr + 4.0 * dg * dg + (2.0 + (255.0 - rMean) / 256.0) * db * db) * 0.35
}

internal fun ColorPaletteAnalyzer.hypot3Impl(a: Double, b: Double, c: Double): Double = sqrt(a * a + b * b + c * c)

    fun blendRgb(c1: Int, c2: Int, t: Float): Int {
    val k = t.coerceIn(0f, 1f)
    val inv = 1f - k
    val r = (((c1 ushr 16) and 0xFF) * inv + ((c2 ushr 16) and 0xFF) * k).roundToInt().coerceIn(0, 255)
    val g = (((c1 ushr 8) and 0xFF) * inv + ((c2 ushr 8) and 0xFF) * k).roundToInt().coerceIn(0, 255)
    val b = ((c1 and 0xFF) * inv + (c2 and 0xFF) * k).roundToInt().coerceIn(0, 255)
    return packArgb(255, r, g, b)
}

internal fun ColorPaletteAnalyzer.shiftHueImpl(argb: Int, degDelta: Float): Int {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val d = maxC - minC
    var h = when {
        d < 1e-4f -> 0f
        maxC == r -> ((g - b) / d) % 6f
        maxC == g -> (b - r) / d + 2f
        else -> (r - g) / d + 4f
    } * 60f
    if (h < 0f) h += 360f
    h = (((h + degDelta) % 360f) + 360f) % 360f
    val s = if (maxC < 1e-4f) 0f else d / maxC
    val v = maxC
    val c = v * s
    val x = c * (1f - abs((h / 60f) % 2f - 1f))
    val m = v - c
    val (rp, gp, bp) = when {
        h < 60f -> Triple(c, x, 0f)
        h < 120f -> Triple(x, c, 0f)
        h < 180f -> Triple(0f, c, x)
        h < 240f -> Triple(0f, x, c)
        h < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return packArgb(
        255,
        ((rp + m) * 255f).roundToInt().coerceIn(0, 255),
        ((gp + m) * 255f).roundToInt().coerceIn(0, 255),
        ((bp + m) * 255f).roundToInt().coerceIn(0, 255)
    )
}

internal fun ColorPaletteAnalyzer.toHexImpl(argb: Int, includeAlpha: Boolean = false): String {
    val r = (argb ushr 16) and 0xFF
    val g = (argb ushr 8) and 0xFF
    val b = argb and 0xFF
    return if (includeAlpha) {
        val a = (argb ushr 24) and 0xFF
        String.format("#%02X%02X%02X%02X", a, r, g, b)
    } else {
        String.format("#%02X%02X%02X", r, g, b)
    }
}

internal fun ColorPaletteAnalyzer.rgbToHslImpl(argb: Int): FloatArray {
    val r = ((argb ushr 16) and 0xFF) / 255f
    val g = ((argb ushr 8) and 0xFF) / 255f
    val b = (argb and 0xFF) / 255f
    val maxC = max(r, max(g, b))
    val minC = min(r, min(g, b))
    val l = (maxC + minC) * 0.5f
    val d = maxC - minC
    if (d < 1e-5f) {
        return floatArrayOf(0f, 0f, l.coerceIn(0f, 1f))
    }
    val s = if (l > 0.5f) d / (2f - maxC - minC) else d / (maxC + minC)
    var h = when (maxC) {
        r -> ((g - b) / d) + (if (g < b) 6f else 0f)
        g -> ((b - r) / d) + 2f
        else -> ((r - g) / d) + 4f
    } * 60f
    if (h < 0f) h += 360f
    return floatArrayOf(h % 360f, s.coerceIn(0f, 1f), l.coerceIn(0f, 1f))
}

internal fun ColorPaletteAnalyzer.hslToArgbImpl(hDeg: Float, sIn: Float, lIn: Float, alpha: Int = 255): Int {
    val h = (((hDeg % 360f) + 360f) % 360f) / 360f
    val s = sIn.coerceIn(0f, 1f)
    val l = lIn.coerceIn(0f, 1f)
    val a = alpha.coerceIn(0, 255)
    if (s < 1e-5f) {
        val v = (l * 255f).roundToInt().coerceIn(0, 255)
        return packArgb(a, v, v, v)
    }
    fun hueToRgb(p: Float, q: Float, tIn: Float): Float {
        var t = tIn
        if (t < 0f) t += 1f
        if (t > 1f) t -= 1f
        return when {
            t < 1f / 6f -> p + (q - p) * 6f * t
            t < 0.5f -> q
            t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
            else -> p
        }
    }
    val q = if (l < 0.5f) l * (1f + s) else l + s - l * s
    val p = 2f * l - q
    val r = (hueToRgb(p, q, h + 1f / 3f) * 255f).roundToInt().coerceIn(0, 255)
    val g = (hueToRgb(p, q, h) * 255f).roundToInt().coerceIn(0, 255)
    val b = (hueToRgb(p, q, h - 1f / 3f) * 255f).roundToInt().coerceIn(0, 255)
    return packArgb(a, r, g, b)
}

internal fun ColorPaletteAnalyzer.linearizeChannelImpl(channel255: Int): Double {
    val c = channel255 / 255.0
    return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
}

internal fun ColorPaletteAnalyzer.wcagRelativeLuminanceImpl(argb: Int): Double {
    val r = linearizeChannel((argb ushr 16) and 0xFF)
    val g = linearizeChannel((argb ushr 8) and 0xFF)
    val b = linearizeChannel(argb and 0xFF)
    return 0.2126 * r + 0.7152 * g + 0.0722 * b
}

internal fun ColorPaletteAnalyzer.contrastRatioImpl(fgArgb: Int, bgArgb: Int): Double {
    val l1 = wcagRelativeLuminance(fgArgb)
    val l2 = wcagRelativeLuminance(bgArgb)
    val hi = max(l1, l2)
    val lo = min(l1, l2)
    return (hi + 0.05) / (lo + 0.05)
}

internal fun ColorPaletteAnalyzer.wcagRatingImpl(ratio: Double): String {
    return when {
        ratio >= 7.0 -> "AAA"
        ratio >= 4.5 -> "AA"
        ratio >= 3.0 -> "AA+"
        else -> "Low"
    }
}

internal fun ColorPaletteAnalyzer.buildHarmonySetImpl(seedArgb: Int): ColorHarmonySet {
    val opaque = (seedArgb and 0x00FFFFFF) or (0xFF shl 24)
    val hsl = rgbToHsl(opaque)
    val h = hsl[0]
    val s = if (hsl[1] < 0.12f) 0.52f else hsl[1]
    val l = hsl[2].coerceIn(0.18f, 0.82f)

    val comp = hslToArgb(h + 180f, s, l)
    val complementary = listOf(
        opaque,
        comp,
        blendRgb(comp, 0xFFFFFFFF.toInt(), 0.28f),
        blendRgb(comp, 0xFF0F172A.toInt(), 0.28f)
    ).distinct()

    val analogous = listOf(
        hslToArgb(h - 32f, s, l),
        opaque,
        hslToArgb(h + 32f, s, l),
        hslToArgb(h + 62f, (s * 0.92f).coerceIn(0.15f, 1f), (l + 0.06f).coerceIn(0.15f, 0.85f))
    ).distinct()

    val triadic = listOf(
        opaque,
        hslToArgb(h + 120f, s, l),
        hslToArgb(h + 240f, s, l)
    ).distinct()

    val splitComplementary = listOf(
        opaque,
        hslToArgb(h + 150f, s, l),
        hslToArgb(h + 210f, s, l)
    ).distinct()

    val tetradic = listOf(
        opaque,
        hslToArgb(h + 90f, s, l),
        hslToArgb(h + 180f, s, l),
        hslToArgb(h + 270f, s, l)
    ).distinct()

    val tintsAndShades = listOf(
        blendRgb(opaque, 0xFFFFFFFF.toInt(), 0.72f),
        blendRgb(opaque, 0xFFFFFFFF.toInt(), 0.46f),
        blendRgb(opaque, 0xFFFFFFFF.toInt(), 0.22f),
        opaque,
        blendRgb(opaque, 0xFF000000.toInt(), 0.22f),
        blendRgb(opaque, 0xFF000000.toInt(), 0.46f),
        blendRgb(opaque, 0xFF000000.toInt(), 0.70f)
    ).distinct()

    val textCandidates = listOf(
        0xFFFFFFFF.toInt(),
        0xFF0F172A.toInt(),
        hslToArgb(h, (s * 0.28f).coerceIn(0f, 1f), 0.96f),
        hslToArgb(h, (s * 0.35f).coerceIn(0f, 1f), 0.12f)
    )
    val bestText = textCandidates.maxByOrNull { contrastRatio(it, opaque) } ?: 0xFFFFFFFF.toInt()

    return ColorHarmonySet(
        baseColor = opaque,
        complementary = complementary,
        analogous = analogous,
        triadic = triadic,
        splitComplementary = splitComplementary,
        tetradic = tetradic,
        tintsAndShades = tintsAndShades,
        suggestedTextColor = bestText
    )
}

internal fun ColorPaletteAnalyzer.remixGradientImpl(
        grad: GradientFill,
        reverseStops: Boolean = false,
        rotateAngleDelta: Float = 0f,
        forceRadial: Boolean? = null
    ): GradientFill {
    val norm = normalizeGradientAlignment(grad)
    val newStops = if (reverseStops && norm.stops.size >= 2) {
        norm.stops.map { st -> st.copy(offset = (1f - st.offset).coerceIn(0f, 1f)) }
            .sortedBy { it.offset }
    } else {
        norm.stops
    }

    val targetType = when (forceRadial) {
        true -> GradientDirection.RADIAL
        false -> if (norm.type == GradientDirection.RADIAL) GradientDirection.LINEAR_DIAG else norm.type
        null -> norm.type
    }

    if (targetType == GradientDirection.RADIAL) {
        return norm.copy(
            type = GradientDirection.RADIAL,
            angle = 0f,
            stops = newStops,
            startX = 0.5f,
            startY = 0.5f,
            endX = 0.96f,
            endY = 0.96f
        )
    }

    val baseAngle = when (norm.type) {
        GradientDirection.LINEAR_H -> 90f
        GradientDirection.LINEAR_V -> 180f
        GradientDirection.LINEAR_DIAG -> norm.angle
        GradientDirection.RADIAL -> 135f
    }
    val newAngle = (((baseAngle + rotateAngleDelta) % 360f) + 360f) % 360f
    val rad = newAngle * PI / 180.0
    val dx = (cos(rad) * 0.48).toFloat()
    val dy = (sin(rad) * 0.48).toFloat()
    val resolvedDir = when {
        abs(newAngle - 90f) < 1f || abs(newAngle - 270f) < 1f -> GradientDirection.LINEAR_H
        abs(newAngle) < 1f || abs(newAngle - 180f) < 1f -> GradientDirection.LINEAR_V
        else -> GradientDirection.LINEAR_DIAG
    }
    return norm.copy(
        type = resolvedDir,
        angle = newAngle,
        stops = newStops,
        startX = (0.5f - dx).coerceIn(0f, 1f),
        startY = (0.5f - dy).coerceIn(0f, 1f),
        endX = (0.5f + dx).coerceIn(0f, 1f),
        endY = (0.5f + dy).coerceIn(0f, 1f)
    )
}
