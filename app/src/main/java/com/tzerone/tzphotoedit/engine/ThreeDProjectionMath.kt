package com.tzerone.tzphotoedit.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Pure JVM math solver for:
 * 1) True 3D perspective projection matrices (per Z-depth slice and front face),
 * 2) Synced 3D shadow geometry & presets (Extruded Projection, Attached, Floor Line),
 * 3) Proportional reflection placement & alpha gradient stops.
 */
object ThreeDProjectionMath {

    data class ReflectionGeometry(
        val anchorY: Float,
        val scaleY: Float,
        val topY: Float,
        val bottomY: Float
    )

    data class ReflectionGradientProfile(
        val positions: FloatArray,
        val alphas: FloatArray
    )

    data class ThreeDSliceTransform(
        val step: Int,
        val frac: Float,
        val offsetX: Float,
        val offsetY: Float,
        val offsetZ: Float,
        val scale: Float,
        val brightnessFactor: Float
    )

    data class ProjectedShadowStep(
        val offsetX: Float,
        val offsetY: Float,
        val offsetZ: Float,
        val alphaWeight: Float
    )

    data class ThreeDGroundShadowSpec(
        val centerY: Float,
        val shiftX: Float,
        val scaleX: Float,
        val scaleY: Float,
        val skewX: Float,
        val syncRotationDeg: Float,
        val expandScale: Float,
        val contactY: Float = centerY,
        val shadowAngleDeg: Float = 236f,
        val m00: Float = scaleX,
        val m01: Float = skewX * scaleY,
        val m10: Float = 0f,
        val m11: Float = scaleY
    )

    fun recommendedFocalDistance(width: Float, height: Float, depth: Int): Float {
        val base = max(width, height).coerceAtLeast(120f)
        return (base * 2.2f + depth.coerceAtLeast(0) * 6f).coerceIn(600f, 3600f)
    }

    fun computeReflectionGeometry(
        anchorBottomY: Float,
        contentHeight: Float,
        offset: Float,
        stretchPct: Int
    ): ReflectionGeometry {
        val s = stretchPct.coerceIn(10, 300) / 100f
        val scaleY = -s
        val topY = anchorBottomY + offset
        val bottomY = topY + contentHeight.coerceAtLeast(1f) * s
        return ReflectionGeometry(
            anchorY = anchorBottomY,
            scaleY = scaleY,
            topY = topY,
            bottomY = bottomY
        )
    }

    fun computeReflectionGradientProfile(
        opacityPct: Int,
        gradientPct: Int,
        reverse: Boolean
    ): ReflectionGradientProfile {
        val op = opacityPct.coerceIn(0, 100) / 100f
        val gFrac = (gradientPct.coerceIn(5, 100) / 100f).coerceIn(0.05f, 1f)
        return if (!reverse) {
            val midPos = (gFrac * 0.55f).coerceIn(0.02f, gFrac - 0.01f)
            ReflectionGradientProfile(
                positions = floatArrayOf(0f, midPos, gFrac),
                alphas = floatArrayOf(op, op * 0.42f, 0f)
            )
        } else {
            val startFade = (1f - gFrac).coerceIn(0f, 0.95f)
            val midPos = (startFade + gFrac * 0.45f).coerceIn(startFade + 0.01f, 0.99f)
            ReflectionGradientProfile(
                positions = floatArrayOf(startFade, midPos, 1f),
                alphas = floatArrayOf(0f, op * 0.42f, op)
            )
        }
    }

    fun computePerspectiveSliceMatrix(
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float = 0f,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        offsetZ: Float = 0f,
        focalDistance: Float = 1000f,
        isPerspective: Boolean = true
    ): FloatArray {
        if (rotXDeg == 0f && rotYDeg == 0f && rotZDeg == 0f && offsetX == 0f && offsetY == 0f && offsetZ == 0f) {
            return floatArrayOf(
                1f, 0f, 0f,
                0f, 1f, 0f,
                0f, 0f, 1f
            )
        }
        val rx = rotXDeg * PI / 180.0
        val ry = rotYDeg * PI / 180.0
        val rz = rotZDeg * PI / 180.0
        val cx = cos(rx).toFloat()
        val sx = sin(rx).toFloat()
        val cy = cos(ry).toFloat()
        val sy = sin(ry).toFloat()
        val cz = cos(rz).toFloat()
        val sz = sin(rz).toFloat()

        // Base R_yx = R_y * R_x matching Native3DGlRenderer
        val yx00 = cy
        val yx01 = sy * sx
        val yx02 = -sy * cx
        val yx10 = 0f
        val yx11 = cx
        val yx12 = sx
        val yx20 = sy
        val yx21 = -cy * sx
        val yx22 = cy * cx

        // R = R_z * R_yx
        val r00 = cz * yx00 - sz * yx10
        val r01 = cz * yx01 - sz * yx11
        val r02 = cz * yx02 - sz * yx12
        val r10 = sz * yx00 + cz * yx10
        val r11 = sz * yx01 + cz * yx11
        val r12 = sz * yx02 + cz * yx12
        val r20 = yx20
        val r21 = yx21
        val r22 = yx22

        val tx = r00 * offsetX + r01 * offsetY + r02 * offsetZ
        val ty = r10 * offsetX + r11 * offsetY + r12 * offsetZ
        val tz = r20 * offsetX + r21 * offsetY + r22 * offsetZ

        val safeFocal = focalDistance.coerceAtLeast(240f)
        val invD = if (isPerspective) 1f / safeFocal else 0f

        return floatArrayOf(
            r00, r01, tx,
            r10, r11, ty,
            invD * r20, invD * r21, if (isPerspective) (1f + invD * tz).coerceAtLeast(0.18f) else 1f
        )
    }

    fun computeExtrusionSlices(
        depth: Int,
        angleDeg: Int,
        stride: Int = 1,
        hasTilt3D: Boolean = false,
        simulateLighting: Boolean = true,
        lightAngleDeg: Int = 45,
        lightIntensityPct: Int = 70,
        isPerspective: Boolean = true,
        focalDistance: Float = 1000f
    ): List<ThreeDSliceTransform> {
        val d = depth.coerceAtLeast(0)
        if (d == 0) return emptyList()
        val st = stride.coerceAtLeast(1)
        val angRad = angleDeg * PI / 180.0
        val cosA = cos(angRad).toFloat()
        val sinA = sin(angRad).toFloat()
        val xyStepScale = when {
            hasTilt3D -> 0.55f
            isPerspective -> 0.82f
            else -> 0.92f
        }
        val zStepScale = if (hasTilt3D) 2.4f else 4.2f
        val safeFocal = focalDistance.coerceAtLeast(240f)

        val lightRad = lightAngleDeg * PI / 180.0
        val dirAlign = cos(angRad - lightRad).toFloat()
        val lightAmt = if (simulateLighting) (lightIntensityPct.coerceIn(0, 100) / 100f) else 0f

        val out = ArrayList<ThreeDSliceTransform>(d / st + 2)
        var step = d
        while (step >= 1) {
            val frac = step.toFloat() / d.toFloat()
            val ox = cosA * step * xyStepScale
            val oy = sinA * step * xyStepScale
            val oz = step * zStepScale
            val scale = if (isPerspective && !hasTilt3D) {
                (safeFocal / (safeFocal + oz)).coerceIn(0.25f, 1f)
            } else {
                1f
            }
            val depthShade = 1f - frac * 0.28f * lightAmt
            val dirShade = 1f + dirAlign * 0.18f * lightAmt
            val brightness = if (simulateLighting) (depthShade * dirShade).coerceIn(0.45f, 1.25f) else 1f
            out.add(
                ThreeDSliceTransform(
                    step = step,
                    frac = frac,
                    offsetX = ox,
                    offsetY = oy,
                    offsetZ = oz,
                    scale = scale,
                    brightnessFactor = brightness
                )
            )
            if (step == 1) break
            step = (step - st).coerceAtLeast(1)
        }
        return out
    }

    fun computeExtrudedShadowVector(
        depth: Int,
        extrudeAngleDeg: Int,
        offsetX: Float,
        offsetY: Float,
        expandPct: Int,
        rotXDeg: Float,
        rotYDeg: Float,
        stretchPct: Int = 100
    ): Pair<Float, Float> {
        val d = max(depth, 8).toFloat()
        val angRad = extrudeAngleDeg * PI / 180.0
        val expScale = 0.65f + (expandPct.coerceIn(0, 200) / 100f) * 1.15f
        val stretchScale = stretchPct.coerceIn(10, 400) / 100f
        val reach = max(14f, d * 1.85f) * expScale * stretchScale
        val rxShift = sin(rotXDeg * PI / 180.0).toFloat() * d * 0.45f * stretchScale
        val ryShift = -sin(rotYDeg * PI / 180.0).toFloat() * d * 0.45f * stretchScale
        val dx = cos(angRad).toFloat() * reach + ryShift + offsetX
        val dy = sin(angRad).toFloat() * reach + rxShift + offsetY
        return dx to dy
    }

    fun computeExtrudedShadowSteps(
        depth: Int,
        extrudeAngleDeg: Int,
        offsetX: Float,
        offsetY: Float,
        expandPct: Int,
        rotXDeg: Float,
        rotYDeg: Float,
        stepsCount: Int = 12,
        stretchPct: Int = 100
    ): List<ProjectedShadowStep> {
        val count = stepsCount.coerceIn(2, 64)
        val (dx, dy) = computeExtrudedShadowVector(
            depth = depth,
            extrudeAngleDeg = extrudeAngleDeg,
            offsetX = offsetX,
            offsetY = offsetY,
            expandPct = expandPct,
            rotXDeg = rotXDeg,
            rotYDeg = rotYDeg,
            stretchPct = stretchPct
        )
        val dZ = max(depth, 8) * 1.15f
        return List(count) { i ->
            val t = (i + 1).toFloat() / count.toFloat()
            ProjectedShadowStep(
                offsetX = dx * t,
                offsetY = dy * t,
                offsetZ = dZ * t,
                alphaWeight = (1f - t * 0.55f).coerceIn(0.15f, 1f)
            )
        }
    }

    /**
     * Computes grounded ATTACHED shadow placement anchored flush along the subject's bottom-most
     * base/feet contact edge and casting onto the ground plane in any 360-degree direction ([shadowAngleDeg],
     * default 236° back-left behind the subject) while keeping the base contact pivot pinned and
     * synced with 3D rotation (rotX, rotY, rotationZ), user X/Y offsets, expand, and stretch.
     */
    fun computeGroundShadowSpec(
        halfW: Float,
        halfH: Float,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
        expandPct: Int,
        blur: Float,
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        @Suppress("UNUSED_PARAMETER") extrudeAngleDeg: Int = 135,
        stretchPct: Int = 100,
        shadowAngleDeg: Float = 236f
    ): ThreeDGroundShadowSpec {
        val expScale = 0.88f + (expandPct.coerceIn(0, 200) / 100f) * 0.45f
        val stretchFactor = stretchPct.coerceIn(15, 350) / 100f
        val rxRad = (rotXDeg * PI / 180.0)
        val ryRad = (rotYDeg * PI / 180.0)
        val rzRad = (rotZDeg * PI / 180.0)
        val cosX = abs(cos(rxRad)).toFloat()
        val cosY = abs(cos(ryRad)).toFloat()
        val sinY = sin(ryRad).toFloat()
        val sinX = sin(rxRad).toFloat()
        val cosZ = abs(cos(rzRad)).toFloat()
        val sinZ = abs(sin(rzRad)).toFloat()

        // Effective base distance to the subject's bottom contact line
        val rotatedBottomHalf = (halfW * sinZ + halfH * cosZ).coerceAtLeast(12f)
        val baseScaleY = (0.23f + (1f - cosX) * 0.16f + min(0.05f, blur / 400f)).coerceIn(0.22f, 0.44f)
        val stretchedScaleY = (baseScaleY * stretchFactor).coerceIn(0.05f, 1.85f)
        val scaleX = (0.34f + 0.66f * cosY).coerceIn(0.26f, 1.12f) * expScale

        // Smooth 360-degree cast direction (dx=0, dy=-u maps along (ux, uy) on ground plane while base stays pinned)
        val normAngle = ((shadowAngleDeg % 360f) + 360f) % 360f
        val thetaRad = normAngle * PI / 180.0
        val ux = cos(thetaRad).toFloat()
        val uy = sin(thetaRad).toFloat()

        // Preserve exact 236-degree studio cast scale while extending horizontal reach smoothly near 0°/180°
        val baseCast = stretchedScaleY / 0.82904f
        val horzExtT = ((abs(ux) - 0.58f) / 0.42f).coerceIn(0f, 1f)
        val horzExtSmooth = horzExtT * horzExtT * (3f - 2f * horzExtT)
        val castLenX = baseCast * (1f + 0.55f * horzExtSmooth)
        val castLenY = baseCast

        // Avoid 1px line collapse when shadow sweeps across pure horizontal 0° or 180°, keeping feet flat elsewhere
        val sideBlend = ((0.50f - abs(uy)) / 0.50f).coerceIn(0f, 1f)
        val sideSmooth = sideBlend * sideBlend * (3f - 2f * sideBlend)
        val m00 = scaleX * (1f - 0.62f * sideSmooth)
        val m10 = -scaleX * 0.28f * ux * sideSmooth
        val m01 = -ux * castLenX - sinY * 0.52f * stretchedScaleY
        val m11 = -uy * castLenY

        val skewX = (0.68f - sinY * 0.52f).coerceIn(-0.85f, 0.95f)
        val tiltShiftX = -sinY * halfW * 0.14f
        val contactY = rotatedBottomHalf * (0.94f + 0.06f * cosX) + sinX * halfH * 0.10f + offsetY
        val castCenterY = contactY + uy * rotatedBottomHalf * castLenY

        return ThreeDGroundShadowSpec(
            centerY = castCenterY,
            shiftX = offsetX + tiltShiftX,
            scaleX = scaleX,
            scaleY = stretchedScaleY,
            skewX = skewX,
            syncRotationDeg = rotZDeg * 0.85f,
            expandScale = expScale,
            contactY = contactY,
            shadowAngleDeg = normAngle,
            m00 = m00,
            m01 = m01,
            m10 = m10,
            m11 = m11
        )
    }
}
