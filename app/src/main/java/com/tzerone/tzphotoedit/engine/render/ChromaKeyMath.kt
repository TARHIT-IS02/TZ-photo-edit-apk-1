package com.tzerone.tzphotoedit.engine.render

import kotlin.math.sqrt

/**
 * Pure multi-color chroma key math with Euclidean RGB tolerance and smooth edge feathering.
 */
object ChromaKeyMath {

    private const val MAX_RGB_DIST = 441.67294f // 255 * sqrt(3)

    private const val MAX_TARGET_COLORS = 8

    fun buildTargetColorArray(primaryColor: Int, additionalColors: List<Int>): IntArray {
        if (additionalColors.isEmpty()) return intArrayOf(primaryColor)
        val tmp = IntArray(MAX_TARGET_COLORS)
        tmp[0] = primaryColor
        var count = 1
        for (c in additionalColors) {
            if (count >= MAX_TARGET_COLORS) break
            var seen = false
            for (i in 0 until count) {
                if (tmp[i] == c) {
                    seen = true
                    break
                }
            }
            if (!seen) {
                tmp[count++] = c
            }
        }
        return if (count == MAX_TARGET_COLORS) tmp else tmp.copyOf(count)
    }

    /**
     * Computes the resulting ARGB pixel after multi-color chroma keying and smooth edge feathering.
     */
    fun processPixel(
        argb: Int,
        targetColors: IntArray,
        tolerancePct: Int,
        smoothEdgesPct: Int
    ): Int {
        val origA = (argb ushr 24) and 0xFF
        if (origA == 0 || targetColors.isEmpty()) return argb

        val pr = (argb ushr 16) and 0xFF
        val pg = (argb ushr 8) and 0xFF
        val pb = argb and 0xFF

        var minDistSq = Int.MAX_VALUE
        for (tc in targetColors) {
            val tr = (tc ushr 16) and 0xFF
            val tg = (tc ushr 8) and 0xFF
            val tb = tc and 0xFF
            val dr = pr - tr
            val dg = pg - tg
            val db = pb - tb
            val dSq = dr * dr + dg * dg + db * db
            if (dSq < minDistSq) {
                minDistSq = dSq
            }
        }

        val hardDist = (tolerancePct.coerceIn(1, 100) / 100f) * MAX_RGB_DIST
        val hardDistSq = hardDist * hardDist
        val dSqFloat = minDistSq.toFloat()

        if (dSqFloat <= hardDistSq) {
            return argb and 0x00FFFFFF
        }

        val smoothPct = smoothEdgesPct.coerceIn(0, 100)
        if (smoothPct == 0) return argb

        val featherWidth = (smoothPct / 100f) * (255f * 0.65f)
        val outerDist = hardDist + featherWidth
        if (dSqFloat >= outerDist * outerDist) return argb

        val dist = sqrt(dSqFloat)
        val t = ((dist - hardDist) / featherWidth).coerceIn(0f, 1f)
        val smoothAlphaFactor = t * t * (3f - 2f * t)
        val newA = (origA * smoothAlphaFactor).toInt().coerceIn(0, origA)
        return (newA shl 24) or (argb and 0x00FFFFFF)
    }

    fun cacheKeySuffix(
        targetColor: Int,
        tolerancePct: Int,
        smoothEdgesPct: Int,
        additionalColors: List<Int>
    ): String {
        if (additionalColors.isEmpty() && smoothEdgesPct == 0) {
            return "${targetColor}_${tolerancePct}"
        }
        return buildString {
            append(targetColor).append('_').append(tolerancePct).append('_').append(smoothEdgesPct)
            if (additionalColors.isNotEmpty()) {
                append('_')
                additionalColors.forEachIndexed { idx, col ->
                    if (idx > 0) append(',')
                    append(col)
                }
            }
        }
    }
}
