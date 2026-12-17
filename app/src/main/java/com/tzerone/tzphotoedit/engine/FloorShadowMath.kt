package com.tzerone.tzphotoedit.engine

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Pure analytical math for 3D Shadow Floor Line geometry and hardness/blur falloff.
 * Eliminates BlurMaskFilter zoom artifacts, clipping cutoffs, and hardness-driven resizing.
 */
object FloorShadowMath {

    data class FloorShadowSpec(
        val baseRx: Float,
        val baseRy: Float,
        val outerRx: Float,
        val outerRy: Float,
        val rawBlur: Float,
        val hardNorm: Float,
        val plateau: Float,
        val falloffPower: Float,
        val centerAlphaScale: Float
    )

    data class GradientStopTable(
        val positions: FloatArray,
        val alphaScales: FloatArray
    )

    fun computeSpec(
        halfW: Float,
        expandPct: Int,
        stretchPct: Int,
        hardnessPct: Int,
        blurRadius: Float,
        scalePct: Int = 100
    ): FloorShadowSpec {
        val expScale = 0.65f + (expandPct.coerceIn(0, 200) / 100f) * 0.9f
        val stretchFactor = stretchPct.coerceIn(15, 350) / 100f
        val sizeScale = scalePct.coerceIn(15, 350) / 100f
        val hardNorm = hardnessPct.coerceIn(0, 100) / 100f
        val rawBlur = blurRadius.coerceIn(0f, 100f)

        // Core shadow footprint is strictly invariant under Hardness and Blur adjustments
        val minRx = if (sizeScale < 1f) 4f else 16f
        val minRy = if (sizeScale < 1f) 2f else 4f
        val baseRx = max(minRx, halfW.coerceAtLeast(1f) * expScale * sizeScale)
        val baseRy = max(minRy, baseRx * 0.14f * stretchFactor)

        val centerAlphaScale = (0.68f + 0.32f * hardNorm).coerceIn(0.68f, 1.0f)

        if (rawBlur <= 0.01f) {
            return FloorShadowSpec(
                baseRx = baseRx,
                baseRy = baseRy,
                outerRx = baseRx,
                outerRy = baseRy,
                rawBlur = 0f,
                hardNorm = hardNorm,
                plateau = 1f,
                falloffPower = 1f,
                centerAlphaScale = centerAlphaScale
            )
        }

        // Continuous feather expansion from 0..100 without discontinuity at low values (0, 1, 2)
        val padX = rawBlur * 1.25f
        val padY = rawBlur * (0.30f + 0.18f * min(stretchFactor, 2.5f))
        val outerRx = baseRx + padX
        val outerRy = baseRy + padY

        // Hardness modulates edge falloff sharpness & inner core hold without altering dimensions
        val inwardPx = rawBlur * (0.25f + 2.20f * (1f - hardNorm))
        val innerCoreRx = (baseRx - inwardPx).coerceAtLeast(0f)
        val plateau = (innerCoreRx / outerRx).coerceIn(0f, 0.994f)
        val falloffPower = (2.35f - 1.40f * hardNorm).coerceIn(0.9f, 2.5f)

        return FloorShadowSpec(
            baseRx = baseRx,
            baseRy = baseRy,
            outerRx = outerRx,
            outerRy = outerRy,
            rawBlur = rawBlur,
            hardNorm = hardNorm,
            plateau = plateau,
            falloffPower = falloffPower,
            centerAlphaScale = centerAlphaScale
        )
    }

    fun evaluateFalloffAlphaScale(spec: FloorShadowSpec, t: Float): Float {
        val clampedT = t.coerceIn(0f, 1f)
        if (spec.rawBlur <= 0.01f) {
            return if (clampedT < 1f) spec.centerAlphaScale else 0f
        }
        if (clampedT >= 1f) return 0f
        if (clampedT <= spec.plateau) return spec.centerAlphaScale
        val span = (1f - spec.plateau).coerceAtLeast(1e-4f)
        val u = ((clampedT - spec.plateau) / span).coerceIn(0f, 1f)
        val smooth = u * u * (3f - 2f * u)
        val factor = (1f - smooth).coerceIn(0f, 1f).pow(spec.falloffPower)
        return (spec.centerAlphaScale * factor).coerceIn(0f, 1f)
    }

    fun buildGradientStopTable(spec: FloorShadowSpec, transitionSteps: Int = 11): GradientStopTable {
        val steps = transitionSteps.coerceIn(4, 16)
        val posList = ArrayList<Float>(steps + 2)
        val alphaList = ArrayList<Float>(steps + 2)

        posList.add(0f)
        alphaList.add(spec.centerAlphaScale)

        if (spec.plateau > 0.004f && spec.plateau < 0.994f) {
            posList.add(spec.plateau)
            alphaList.add(spec.centerAlphaScale)
        }

        val startT = if (spec.plateau > 0.004f) spec.plateau else 0f
        val span = (1f - startT).coerceAtLeast(1e-4f)
        for (i in 1 until steps) {
            val frac = i.toFloat() / steps.toFloat()
            val t = (startT + span * frac).coerceIn(0f, 0.999f)
            if (t - posList.last() >= 0.0005f) {
                posList.add(t)
                alphaList.add(evaluateFalloffAlphaScale(spec, t))
            }
        }

        posList.add(1f)
        alphaList.add(0f)
        return GradientStopTable(posList.toFloatArray(), alphaList.toFloatArray())
    }
}
