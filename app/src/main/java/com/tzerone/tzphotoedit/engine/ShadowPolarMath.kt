package com.tzerone.tzphotoedit.engine

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure math helpers converting between Photoshop-style (Angle, Distance) polar shadow controls
 * and pixel (offsetX, offsetY) coordinates.
 */
object ShadowPolarMath {

    data class PolarShadow(
        val angleDeg: Int,
        val distancePx: Float
    )

    data class CartesianOffset(
        val offsetX: Float,
        val offsetY: Float
    )

    fun normalizeAngleDeg(angleDeg: Float): Int {
        val mod = ((angleDeg % 360f) + 360f) % 360f
        return mod.roundToInt() % 360
    }

    fun toPolar(offsetX: Float, offsetY: Float): PolarShadow {
        val dist = hypot(offsetX.toDouble(), offsetY.toDouble()).toFloat()
        if (dist < 0.001f) {
            return PolarShadow(angleDeg = 90, distancePx = 0f)
        }
        val rad = atan2(offsetY.toDouble(), offsetX.toDouble())
        val deg = (rad * 180.0 / PI).toFloat()
        return PolarShadow(
            angleDeg = normalizeAngleDeg(deg),
            distancePx = dist
        )
    }

    fun fromPolar(angleDeg: Int, distancePx: Float): CartesianOffset {
        val d = distancePx.coerceAtLeast(0f)
        val rad = angleDeg * (PI / 180.0)
        val ox = (cos(rad) * d).toFloat()
        val oy = (sin(rad) * d).toFloat()
        return CartesianOffset(
            offsetX = (ox * 10f).roundToInt() / 10f,
            offsetY = (oy * 10f).roundToInt() / 10f
        )
    }
}
