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

/**
 * Pure ARGB image, element, and spatial gradient analyzer for the Color Palette tool.
 * Extracts categorized solid palettes (Primary, Highlights, Shadows, Secondary) and
 * hierarchically grouped Gradient palettes (Primary Gradients first, Secondary Gradients below)
 * with automatic gradient stop/position/alignment detection.
 */
object ColorPaletteAnalyzer {

    data class PaletteAnalysisResult(
        val primaryColors: List<Int>,
        val highlightColors: List<Int>,
        val shadowColors: List<Int>,
        val secondaryColors: List<Int>,
        val primaryGradients: List<GradientFill>,
        val secondaryGradients: List<GradientFill>,
        val detectedDirection: GradientDirection,
        val detectedAngle: Float,
        val detectedStartX: Float,
        val detectedStartY: Float,
        val detectedEndX: Float,
        val detectedEndY: Float
    ) {
        val allSolidColors: List<Int>
            get() = (primaryColors + highlightColors + shadowColors + secondaryColors).distinct()

        val allGradients: List<GradientFill>
            get() = primaryGradients + secondaryGradients
    }

    data class GradientAlignment(
        val type: GradientDirection,
        val angle: Float,
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float
    )

    data class ColorHarmonySet(
        val baseColor: Int,
        val complementary: List<Int>,
        val analogous: List<Int>,
        val triadic: List<Int>,
        val splitComplementary: List<Int>,
        val tetradic: List<Int>,
        val tintsAndShades: List<Int>,
        val suggestedTextColor: Int
    ) {
        val allHarmonyColors: List<Int>
            get() = (tintsAndShades + complementary + analogous + triadic + splitComplementary + tetradic + listOf(suggestedTextColor)).distinct()
    }

    internal data class ColorCluster(
        var rSum: Double,
        var gSum: Double,
        var bSum: Double,
        var xSum: Double,
        var ySum: Double,
        var weight: Double
    ) {
        val r: Int get() = (rSum / weight).roundToInt().coerceIn(0, 255)
        val g: Int get() = (gSum / weight).roundToInt().coerceIn(0, 255)
        val b: Int get() = (bSum / weight).roundToInt().coerceIn(0, 255)
        val argb: Int get() = packArgb(255, r, g, b)
        val lum: Double get() = relativeLuminance(r, g, b)
        val sat: Double get() = hsvSaturation(r, g, b)
    }

    fun analyzePixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        sourceGradient: GradientFill? = null
    ): PaletteAnalysisResult {
        if (pixels.isEmpty() || width <= 0 || height <= 0 || pixels.size < width * height) {
            return fallbackResult(sourceGradient)
        }

        // Downsample spatially up to a max 64x64 grid for fast, deterministic palette extraction
        val stepX = max(1, width / 64)
        val stepY = max(1, height / 64)
        val sampleR = ArrayList<Int>(4096)
        val sampleG = ArrayList<Int>(4096)
        val sampleB = ArrayList<Int>(4096)
        val sampleU = ArrayList<Float>(4096)
        val sampleV = ArrayList<Float>(4096)

        var minU = 1f
        var maxU = 0f
        var minV = 1f
        var maxV = 0f

        val wm1 = max(1, width - 1).toFloat()
        val hm1 = max(1, height - 1).toFloat()

        var y = 0
        while (y < height) {
            val rowOff = y * width
            val v = y / hm1
            var x = 0
            while (x < width) {
                val c = pixels[rowOff + x]
                val a = (c ushr 24) and 0xFF
                if (a >= 24) {
                    val u = x / wm1
                    sampleR.add((c ushr 16) and 0xFF)
                    sampleG.add((c ushr 8) and 0xFF)
                    sampleB.add(c and 0xFF)
                    sampleU.add(u)
                    sampleV.add(v)
                    if (u < minU) minU = u
                    if (u > maxU) maxU = u
                    if (v < minV) minV = v
                    if (v > maxV) maxV = v
                }
                x += stepX
            }
            y += stepY
        }

        val count = sampleR.size
        if (count == 0) {
            return fallbackResult(sourceGradient)
        }

        if (maxU - minU < 0.02f) {
            minU = 0f
            maxU = 1f
        }
        if (maxV - minV < 0.02f) {
            minV = 0f
            maxV = 1f
        }

        // Quantize samples into 5-bit/channel RGB buckets -> fast cluster seeds
        val bucketMap = HashMap<Int, ColorCluster>(256)
        for (i in 0 until count) {
            val r = sampleR[i]
            val g = sampleG[i]
            val b = sampleB[i]
            val key = ((r ushr 3) shl 10) or ((g ushr 3) shl 5) or (b ushr 3)
            val cl = bucketMap[key]
            if (cl == null) {
                bucketMap[key] = ColorCluster(
                    rSum = r.toDouble(),
                    gSum = g.toDouble(),
                    bSum = b.toDouble(),
                    xSum = sampleU[i].toDouble(),
                    ySum = sampleV[i].toDouble(),
                    weight = 1.0
                )
            } else {
                cl.rSum += r
                cl.gSum += g
                cl.bSum += b
                cl.xSum += sampleU[i]
                cl.ySum += sampleV[i]
                cl.weight += 1.0
            }
        }

        // Merge nearby clusters iteratively using perceptual Euclidean RGB threshold
        val sortedSeeds = bucketMap.values.sortedByDescending { it.weight }
        val mergedClusters = mergeClusters(sortedSeeds, mergeDist = 28.0, maxOut = 32)

        // Extract Primary Colors: prioritize area coverage + chromatic richness while maintaining distinctness
        val primaryCandidates = mergedClusters.sortedByDescending {
            val satBoost = 0.60 + 0.85 * it.sat
            val midLumBias = 1.0 - 0.35 * abs(it.lum - 0.50)
            it.weight * satBoost * midLumBias
        }
        val primaryColors = pickDistinctArgb(primaryCandidates.map { it.argb }, minDist = 38.0, limit = 6)
            .ifEmpty { listOf(mergedClusters.first().argb) }

        // Collect all pixel luminances for adaptive highlight/shadow extraction even on skewed images
        val highlightPool = ArrayList<Int>(16)
        mergedClusters
            .filter { it.lum >= 0.64 }
            .sortedByDescending { (it.lum * 1.2 + it.sat * 0.25) * sqrt(it.weight) }
            .forEach { highlightPool.add(it.argb) }

        val shadowPool = ArrayList<Int>(16)
        mergedClusters
            .filter { it.lum <= 0.34 }
            .sortedByDescending { ((1.0 - it.lum) * 1.2 + it.sat * 0.20) * sqrt(it.weight) }
            .forEach { shadowPool.add(it.argb) }

        // Scan raw brightest / darkest samples if bucket clustering didn't yield enough highlights or shadows
        val idxByLum = (0 until count).sortedBy { relativeLuminance(sampleR[it], sampleG[it], sampleB[it]) }
        val tailCount = max(1, count / 10)
        for (k in idxByLum.size - 1 downTo max(0, idxByLum.size - tailCount)) {
            val idx = idxByLum[k]
            val c = packArgb(255, sampleR[idx], sampleG[idx], sampleB[idx])
            if (relativeLuminance(sampleR[idx], sampleG[idx], sampleB[idx]) >= 0.56) {
                highlightPool.add(c)
            }
        }
        for (k in 0 until min(idxByLum.size, tailCount)) {
            val idx = idxByLum[k]
            val c = packArgb(255, sampleR[idx], sampleG[idx], sampleB[idx])
            if (relativeLuminance(sampleR[idx], sampleG[idx], sampleB[idx]) <= 0.42) {
                shadowPool.add(c)
            }
        }

        var highlightColors = pickDistinctArgb(highlightPool, minDist = 26.0, limit = 5, exclude = emptyList())
        if (highlightColors.isEmpty()) {
            val brightSeed = primaryColors.maxByOrNull { argbLuminance(it) } ?: mergedClusters.first().argb
            highlightColors = listOf(
                blendRgb(brightSeed, 0xFFFFFFFF.toInt(), 0.45f),
                blendRgb(brightSeed, 0xFFFFFFFF.toInt(), 0.72f)
            ).distinct()
        }

        var shadowColors = pickDistinctArgb(shadowPool, minDist = 24.0, limit = 5, exclude = emptyList())
        if (shadowColors.isEmpty()) {
            val darkSeed = primaryColors.minByOrNull { argbLuminance(it) } ?: mergedClusters.first().argb
            shadowColors = listOf(
                blendRgb(darkSeed, 0xFF000000.toInt(), 0.48f),
                blendRgb(darkSeed, 0xFF000000.toInt(), 0.74f)
            ).distinct()
        }

        // Secondary / Supporting Colors: distinct clusters not duplicated in Primary
        val secondaryCandidates = mergedClusters
            .sortedByDescending { it.weight * (0.75 + 0.4 * it.sat) }
            .map { it.argb }
        var secondaryColors = pickDistinctArgb(
            candidates = secondaryCandidates,
            minDist = 30.0,
            limit = 6,
            exclude = primaryColors
        )
        if (secondaryColors.isEmpty()) {
            secondaryColors = pickDistinctArgb(
                candidates = secondaryCandidates + highlightColors + shadowColors,
                minDist = 18.0,
                limit = 4,
                exclude = primaryColors
            )
        }

        // Automatic spatial gradient direction & alignment detection
        val alignment = detectGradientAlignment(
            sampleR = sampleR,
            sampleG = sampleG,
            sampleB = sampleB,
            sampleU = sampleU,
            sampleV = sampleV,
            minU = minU,
            maxU = maxU,
            minV = minV,
            maxV = maxV
        )

        // Extract spatial gradient stops directly along the detected alignment vector
        val spatialStops = sampleSpatialStopsAlongAlignment(
            sampleR = sampleR,
            sampleG = sampleG,
            sampleB = sampleB,
            sampleU = sampleU,
            sampleV = sampleV,
            alignment = alignment
        )

        val primaryGrads = ArrayList<GradientFill>(5)
        val secondaryGrads = ArrayList<GradientFill>(5)

        if (sourceGradient != null && sourceGradient.stops.size >= 2) {
            primaryGrads.add(normalizeGradientAlignment(sourceGradient))
        }

        // Primary Gradient 1: Direct spatial capture from source image
        if (spatialStops.size >= 2) {
            val spatialGrad = GradientFill(
                type = alignment.type,
                angle = alignment.angle,
                stops = spatialStops,
                startX = alignment.startX,
                startY = alignment.startY,
                endX = alignment.endX,
                endY = alignment.endY
            )
            addUniqueGradient(primaryGrads, spatialGrad)
        }

        // Primary Gradient 2: Hero Primary palette transition using captured alignment
        if (primaryColors.size >= 2) {
            val pStops = if (primaryColors.size >= 3) {
                listOf(
                    GradientStop(0f, primaryColors[0]),
                    GradientStop(0.5f, primaryColors[1]),
                    GradientStop(1f, primaryColors[2])
                )
            } else {
                listOf(
                    GradientStop(0f, primaryColors[0]),
                    GradientStop(1f, primaryColors[1])
                )
            }
            addUniqueGradient(
                primaryGrads,
                GradientFill(
                    type = alignment.type,
                    angle = alignment.angle,
                    stops = pStops,
                    startX = alignment.startX,
                    startY = alignment.startY,
                    endX = alignment.endX,
                    endY = alignment.endY
                )
            )
        } else {
            val p0 = primaryColors.first()
            addUniqueGradient(
                primaryGrads,
                GradientFill(
                    type = alignment.type,
                    angle = alignment.angle,
                    stops = listOf(
                        GradientStop(0f, blendRgb(p0, 0xFFFFFFFF.toInt(), 0.25f)),
                        GradientStop(1f, blendRgb(p0, 0xFF000000.toInt(), 0.28f))
                    ),
                    startX = alignment.startX,
                    startY = alignment.startY,
                    endX = alignment.endX,
                    endY = alignment.endY
                )
            )
        }

        // Primary Gradient 3: Dominant Highlight -> Primary -> Deep Shadow dramatic match
        val heroHigh = highlightColors.firstOrNull() ?: blendRgb(primaryColors.first(), 0xFFFFFFFF.toInt(), 0.35f)
        val heroMid = primaryColors.first()
        val heroDark = shadowColors.firstOrNull() ?: blendRgb(primaryColors.last(), 0xFF000000.toInt(), 0.35f)
        if (colorDist(heroHigh, heroDark) > 18.0) {
            addUniqueGradient(
                primaryGrads,
                GradientFill(
                    type = alignment.type,
                    angle = alignment.angle,
                    stops = listOf(
                        GradientStop(0f, heroHigh),
                        GradientStop(0.5f, heroMid),
                        GradientStop(1f, heroDark)
                    ),
                    startX = alignment.startX,
                    startY = alignment.startY,
                    endX = alignment.endX,
                    endY = alignment.endY
                )
            )
        }

        // Secondary / Normal Gradients (ordered BELOW primary gradients)
        if (secondaryColors.size >= 2) {
            addUniqueGradient(
                secondaryGrads,
                GradientFill(
                    type = alignment.type,
                    angle = alignment.angle,
                    stops = listOf(
                        GradientStop(0f, secondaryColors[0]),
                        GradientStop(1f, secondaryColors[1])
                    ),
                    startX = alignment.startX,
                    startY = alignment.startY,
                    endX = alignment.endX,
                    endY = alignment.endY
                )
            )
        }
        val secA = secondaryColors.firstOrNull() ?: primaryColors.first()
        val hiSoft = highlightColors.lastOrNull() ?: highlightColors.first()
        val shSoft = shadowColors.lastOrNull() ?: shadowColors.first()
        addUniqueGradient(
            secondaryGrads,
            GradientFill(
                type = alignment.type,
                angle = alignment.angle,
                stops = listOf(
                    GradientStop(0f, hiSoft),
                    GradientStop(1f, secA)
                ),
                startX = alignment.startX,
                startY = alignment.startY,
                endX = alignment.endX,
                endY = alignment.endY
            )
        )
        addUniqueGradient(
            secondaryGrads,
            GradientFill(
                type = alignment.type,
                angle = alignment.angle,
                stops = listOf(
                    GradientStop(0f, secA),
                    GradientStop(1f, shSoft)
                ),
                startX = alignment.startX,
                startY = alignment.startY,
                endX = alignment.endX,
                endY = alignment.endY
            )
        )
        // Supporting radial sheen gradient
        addUniqueGradient(
            secondaryGrads,
            GradientFill(
                type = GradientDirection.RADIAL,
                angle = 0f,
                stops = listOf(
                    GradientStop(0f, heroHigh),
                    GradientStop(0.62f, secA),
                    GradientStop(1f, heroDark)
                ),
                startX = 0.5f,
                startY = 0.5f,
                endX = 0.96f,
                endY = 0.96f
            )
        )

        return PaletteAnalysisResult(
            primaryColors = primaryColors,
            highlightColors = highlightColors,
            shadowColors = shadowColors,
            secondaryColors = secondaryColors,
            primaryGradients = primaryGrads,
            secondaryGradients = secondaryGrads,
            detectedDirection = alignment.type,
            detectedAngle = alignment.angle,
            detectedStartX = alignment.startX,
            detectedStartY = alignment.startY,
            detectedEndX = alignment.endX,
            detectedEndY = alignment.endY
        )
    }

    /**
     * Analyzes a solid color (e.g. solid-filled Text or Shape layer) to derive a rich palette
     * of Primary, Highlight, Shadow/Shader, and Secondary complementary tones + ordered gradients.
     */
    fun analyzeSolidColor(color: Int): PaletteAnalysisResult {
        val opaque = color or 0xFF000000.toInt()
        val hi1 = blendRgb(opaque, 0xFFFFFFFF.toInt(), 0.35f)
        val hi2 = blendRgb(opaque, 0xFFFFFFFF.toInt(), 0.68f)
        val sh1 = blendRgb(opaque, 0xFF000000.toInt(), 0.32f)
        val sh2 = blendRgb(opaque, 0xFF000000.toInt(), 0.62f)
        val warmShift = shiftHue(opaque, 28f)
        val coolShift = shiftHue(opaque, -28f)
        val comp = shiftHue(opaque, 180f)

        val priGrads = listOf(
            GradientFill(
                type = GradientDirection.LINEAR_DIAG,
                angle = 135f,
                stops = listOf(GradientStop(0f, hi1), GradientStop(0.5f, opaque), GradientStop(1f, sh1)),
                startX = 0.1f, startY = 0.1f, endX = 0.9f, endY = 0.9f
            ),
            GradientFill(
                type = GradientDirection.LINEAR_V,
                angle = 180f,
                stops = listOf(GradientStop(0f, opaque), GradientStop(1f, warmShift)),
                startX = 0.5f, startY = 0f, endX = 0.5f, endY = 1f
            )
        )
        val secGrads = listOf(
            GradientFill(
                type = GradientDirection.LINEAR_H,
                angle = 90f,
                stops = listOf(GradientStop(0f, coolShift), GradientStop(1f, opaque)),
                startX = 0f, startY = 0.5f, endX = 1f, endY = 0.5f
            ),
            GradientFill(
                type = GradientDirection.RADIAL,
                angle = 0f,
                stops = listOf(GradientStop(0f, hi2), GradientStop(1f, sh2)),
                startX = 0.5f, startY = 0.5f, endX = 0.95f, endY = 0.95f
            )
        )
        return PaletteAnalysisResult(
            primaryColors = listOf(opaque, warmShift, coolShift).distinct(),
            highlightColors = listOf(hi2, hi1).distinct(),
            shadowColors = listOf(sh1, sh2).distinct(),
            secondaryColors = listOf(comp, blendRgb(opaque, 0xFF808080.toInt(), 0.35f)).distinct(),
            primaryGradients = priGrads,
            secondaryGradients = secGrads,
            detectedDirection = GradientDirection.LINEAR_DIAG,
            detectedAngle = 135f,
            detectedStartX = 0.1f,
            detectedStartY = 0.1f,
            detectedEndX = 0.9f,
            detectedEndY = 0.9f
        )
    }

    /**
     * Analyzes an existing GradientFill (from Text or Shape), capturing its exact gradient stops,
     * direction, and start/end alignment while populating solid Primary/Highlight/Shadow/Secondary stops.
     */
    fun analyzeGradient(grad: GradientFill): PaletteAnalysisResult {
        val norm = normalizeGradientAlignment(grad)
        val sortedStops = norm.stops.sortedBy { it.offset }
        val colors = sortedStops.map { it.color or 0xFF000000.toInt() }.distinct()
        val highlights = colors.filter { argbLuminance(it) >= 0.62 }.ifEmpty {
            listOf(blendRgb(colors.first(), 0xFFFFFFFF.toInt(), 0.45f))
        }
        val shadows = colors.filter { argbLuminance(it) <= 0.36 }.ifEmpty {
            listOf(blendRgb(colors.last(), 0xFF000000.toInt(), 0.45f))
        }
        val secondary = if (colors.size >= 2) {
            listOf(blendRgb(colors.first(), colors.last(), 0.5f), shiftHue(colors.first(), 24f)).distinct()
        } else {
            listOf(shiftHue(colors.first(), 30f))
        }
        val secGrad1 = GradientFill(
            type = norm.type,
            angle = norm.angle,
            stops = listOf(GradientStop(0f, highlights.first()), GradientStop(1f, secondary.first())),
            startX = norm.startX,
            startY = norm.startY,
            endX = norm.endX,
            endY = norm.endY
        )
        val secGrad2 = GradientFill(
            type = GradientDirection.RADIAL,
            angle = 0f,
            stops = sortedStops,
            startX = 0.5f,
            startY = 0.5f,
            endX = 0.95f,
            endY = 0.95f
        )
        return PaletteAnalysisResult(
            primaryColors = colors,
            highlightColors = highlights,
            shadowColors = shadows,
            secondaryColors = secondary,
            primaryGradients = listOf(norm),
            secondaryGradients = listOf(secGrad1, secGrad2),
            detectedDirection = norm.type,
            detectedAngle = norm.angle,
            detectedStartX = norm.startX ?: 0.5f,
            detectedStartY = norm.startY ?: 0f,
            detectedEndX = norm.endX ?: 0.5f,
            detectedEndY = norm.endY ?: 1f
        )
    }

    /**
     * Detects dominant directional or radial gradient axis and normalized anchor positions (0..1)
     * directly from sampled spatial pixel colors.
     */
    fun detectGradientAlignment(
        sampleR: List<Int>,
        sampleG: List<Int>,
        sampleB: List<Int>,
        sampleU: List<Float>,
        sampleV: List<Float>,
        minU: Float = 0f,
        maxU: Float = 1f,
        minV: Float = 0f,
        maxV: Float = 1f
    ): GradientAlignment = detectGradientAlignmentImpl(sampleR, sampleG, sampleB, sampleU, sampleV, minU, maxU, minV, maxV)
    internal fun sampleSpatialStopsAlongAlignment(
        sampleR: List<Int>,
        sampleG: List<Int>,
        sampleB: List<Int>,
        sampleU: List<Float>,
        sampleV: List<Float>,
        alignment: GradientAlignment
    ): List<GradientStop> = sampleSpatialStopsAlongAlignmentImpl(sampleR, sampleG, sampleB, sampleU, sampleV, alignment)
    fun normalizeGradientAlignment(grad: GradientFill): GradientFill = normalizeGradientAlignmentImpl(grad)
    internal fun mergeClusters(seeds: List<ColorCluster>, mergeDist: Double, maxOut: Int): List<ColorCluster> = mergeClustersImpl(seeds, mergeDist, maxOut)
    internal fun pickDistinctArgb(
        candidates: List<Int>,
        minDist: Double,
        limit: Int,
        exclude: List<Int> = emptyList()
    ): List<Int> = pickDistinctArgbImpl(candidates, minDist, limit, exclude)
    internal fun addUniqueGradient(target: MutableList<GradientFill>, cand: GradientFill) = addUniqueGradientImpl(target, cand)
    internal fun fallbackResult(sourceGradient: GradientFill?): PaletteAnalysisResult = fallbackResultImpl(sourceGradient)
    internal fun packArgb(a: Int, r: Int, g: Int, b: Int): Int = packArgbImpl(a, r, g, b)
    fun relativeLuminance(r: Int, g: Int, b: Int): Double = relativeLuminanceImpl(r, g, b)
    fun argbLuminance(c: Int): Double = argbLuminanceImpl(c)
    internal fun hsvSaturation(r: Int, g: Int, b: Int): Double = hsvSaturationImpl(r, g, b)
    fun colorDist(c1: Int, c2: Int): Double = colorDistImpl(c1, c2)
    internal fun colorDistRgb(r1: Int, g1: Int, b1: Int, r2: Int, g2: Int, b2: Int): Double = colorDistRgbImpl(r1, g1, b1, r2, g2, b2)
    internal fun hypot3(a: Double, b: Double, c: Double): Double = hypot3Impl(a, b, c)
    internal fun shiftHue(argb: Int, degDelta: Float): Int = shiftHueImpl(argb, degDelta)
    fun toHex(argb: Int, includeAlpha: Boolean = false): String = toHexImpl(argb, includeAlpha)
    fun rgbToHsl(argb: Int): FloatArray = rgbToHslImpl(argb)
    fun hslToArgb(hDeg: Float, sIn: Float, lIn: Float, alpha: Int = 255): Int = hslToArgbImpl(hDeg, sIn, lIn, alpha)
    internal fun linearizeChannel(channel255: Int): Double = linearizeChannelImpl(channel255)
    fun wcagRelativeLuminance(argb: Int): Double = wcagRelativeLuminanceImpl(argb)
    fun contrastRatio(fgArgb: Int, bgArgb: Int): Double = contrastRatioImpl(fgArgb, bgArgb)
    fun wcagRating(ratio: Double): String = wcagRatingImpl(ratio)
    fun buildHarmonySet(seedArgb: Int): ColorHarmonySet = buildHarmonySetImpl(seedArgb)
    fun remixGradient(
        grad: GradientFill,
        reverseStops: Boolean = false,
        rotateAngleDelta: Float = 0f,
        forceRadial: Boolean? = null
    ): GradientFill = remixGradientImpl(grad, reverseStops, rotateAngleDelta, forceRadial)
}
