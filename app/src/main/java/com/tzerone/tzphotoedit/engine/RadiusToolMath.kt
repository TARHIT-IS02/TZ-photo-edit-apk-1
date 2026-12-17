package com.tzerone.tzphotoedit.engine

import kotlin.math.roundToInt

/**
 * Pure corner-radius math, icon orientation, and lock-sync helpers for the Radius tool panel.
 * Corner index convention matches Android Path.addRoundRect CW order:
 * 0 = Top-Left, 1 = Top-Right, 2 = Bottom-Right, 3 = Bottom-Left.
 */
object RadiusToolMath {

    data class CornerControlSpec(
        val cornerIndex: Int,
        val label: String,
        val iconScaleX: Float,
        val iconScaleY: Float
    )

    val CORNER_SPECS: List<CornerControlSpec> = listOf(
        CornerControlSpec(cornerIndex = 0, label = "Top Left", iconScaleX = -1f, iconScaleY = 1f),
        CornerControlSpec(cornerIndex = 1, label = "Top Right", iconScaleX = 1f, iconScaleY = 1f),
        CornerControlSpec(cornerIndex = 3, label = "Bottom Left", iconScaleX = -1f, iconScaleY = -1f),
        CornerControlSpec(cornerIndex = 2, label = "Bottom Right", iconScaleX = 1f, iconScaleY = -1f)
    )

    fun effectiveInitialRadii(
        rawRadii: List<Float>?,
        legacyUniformPct: Int,
        enabled: List<Boolean>?,
        maxRadius: Int
    ): FloatArray {
        val cap = maxRadius.coerceAtLeast(1).toFloat()
        val out = FloatArray(4)
        if (rawRadii != null && rawRadii.size == 4) {
            for (i in 0..3) {
                val isOn = enabled?.getOrElse(i) { true } ?: true
                out[i] = if (isOn) rawRadii[i].coerceIn(0f, cap) else 0f
            }
        } else if (legacyUniformPct > 0) {
            val uniform = ((legacyUniformPct.coerceIn(0, 100) / 100f) * cap).coerceIn(0f, cap)
            for (i in 0..3) {
                val isOn = enabled?.getOrElse(i) { true } ?: true
                out[i] = if (isOn) uniform else 0f
            }
        }
        return out
    }

    fun applyCornerChange(
        radii: FloatArray,
        enabled: BooleanArray,
        cornerIndex: Int,
        newValue: Float,
        locked: Boolean,
        maxRadius: Int
    ) {
        val clamped = newValue.roundToInt().coerceIn(0, maxRadius.coerceAtLeast(1)).toFloat()
        if (locked) {
            for (i in 0..3) {
                radii[i] = clamped
                enabled[i] = true
            }
        } else if (cornerIndex in 0..3) {
            radii[cornerIndex] = clamped
            enabled[cornerIndex] = true
        }
    }

    fun syncOnLockEnabled(
        radii: FloatArray,
        enabled: BooleanArray,
        sourceCornerIndex: Int,
        maxRadius: Int
    ) {
        val src = sourceCornerIndex.coerceIn(0, 3)
        val base = radii[src].roundToInt().coerceIn(0, maxRadius.coerceAtLeast(1)).toFloat()
        for (i in 0..3) {
            radii[i] = base
            enabled[i] = true
        }
    }

    fun resetAll(radii: FloatArray, enabled: BooleanArray) {
        for (i in 0..3) {
            radii[i] = 0f
            enabled[i] = true
        }
    }
}
