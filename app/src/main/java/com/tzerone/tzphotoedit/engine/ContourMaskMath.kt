package com.tzerone.tzphotoedit.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class InnerShadowMaskResult(
    val width: Int,
    val height: Int,
    val alpha: IntArray
)

data class StrokeMaskResult(
    val width: Int,
    val height: Int,
    val pad: Int,
    val alpha: IntArray
)

data class ExtrudedShadowMaskResult(
    val width: Int,
    val height: Int,
    val originX: Int,
    val originY: Int,
    val alpha: IntArray
)

data class AlphaInkBounds(
    val minX: Int,
    val minY: Int,
    val maxX: Int,
    val maxY: Int
) {
    val width: Int get() = (maxX - minX + 1).coerceAtLeast(1)
    val height: Int get() = (maxY - minY + 1).coerceAtLeast(1)
}

data class AttachedShadowMaskResult(
    val width: Int,
    val height: Int,
    val padLeft: Int,
    val padTop: Int,
    val padRight: Int,
    val padBottom: Int,
    val alpha: IntArray
)

data class GlowMaskResult(
    val width: Int,
    val height: Int,
    val pad: Int,
    val alpha: IntArray
)

object ContourMaskMath {

    /**
     * Builds a sharp, solid contour stroke alpha mask around non-transparent pixels
     * using exact 2D Euclidean Distance Transform (Felzenszwalb-Huttenlocher, O(W*H)).
     */
    fun computeContourStrokeAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        pad: Int,
        radiusPx: Float
    ): StrokeMaskResult {
        val w = sw + pad * 2
        val h = sh + pad * 2
        val paddedOrig = IntArray(w * h)
        for (y in 0 until sh) {
            val srcOff = y * sw
            val dstOff = (y + pad) * w + pad
            System.arraycopy(origAlpha, srcOff, paddedOrig, dstOff, sw)
        }

        val inf = 1e9f
        val d1 = FloatArray(w * h)
        val maxLen = max(w, h)
        val fBuf = FloatArray(maxLen)
        val dBuf = FloatArray(maxLen)
        val vBuf = IntArray(maxLen)
        val zBuf = FloatArray(maxLen + 1)

        // Vertical EDT pass with sub-pixel anti-aliased silhouette boundary seeding
        for (x in 0 until w) {
            for (y in 0 until h) {
                val a = paddedOrig[y * w + x]
                fBuf[y] = when {
                    a >= 248 -> 0f
                    a < 8 -> inf
                    else -> {
                        val d0 = (247f - a) / 239f
                        d0 * d0
                    }
                }
            }
            edt1D(fBuf, dBuf, vBuf, zBuf, h)
            for (y in 0 until h) {
                d1[y * w + x] = dBuf[y]
            }
        }

        // Horizontal EDT pass + smooth anti-aliased solid contour ring synthesis
        val r = radiusPx.coerceAtLeast(0.85f)
        val aa = 1.15f
        val outerLimit = r + 0.65f
        val outerLimitSq = outerLimit * outerLimit
        val outAlpha = IntArray(w * h)

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) fBuf[x] = d1[rowOff + x]
            edt1D(fBuf, dBuf, vBuf, zBuf, w)
            for (x in 0 until w) {
                val dSq = dBuf[x]
                if (dSq > outerLimitSq) {
                    outAlpha[rowOff + x] = 0
                } else {
                    val dist = sqrt(dSq)
                    val outerCov = ((r + 0.55f - dist) / aa).coerceIn(0f, 1f)
                    val origA = paddedOrig[rowOff + x] / 255f
                    val strokeCov = if (dSq >= 0.35f) {
                        outerCov
                    } else {
                        outerCov * ((origA - 0.15f) / 0.85f).coerceIn(0.30f, 1f)
                    }
                    outAlpha[rowOff + x] = (strokeCov * 255f).roundToInt().coerceIn(0, 255)
                }
            }
        }

        return StrokeMaskResult(w, h, pad, outAlpha)
    }

    /**
     * Builds a contour inner shadow alpha mask strictly inside the subject alpha silhouette
     * using deterministic 3-pass O(W*H) sliding-window box blur with optional Photoshop-style Choke/Spread.
     */
    fun computeContourInnerShadowAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        dx: Float,
        dy: Float,
        blur: Float,
        spreadPct: Int = 0
    ): InnerShadowMaskResult {
        val pad = ceil(blur * 1.8f + max(abs(dx), abs(dy)) + 6f).toInt().coerceIn(8, 256)
        val pw = sw + pad * 2
        val ph = sh + pad * 2
        val bufA = IntArray(pw * ph)
        val bufB = IntArray(pw * ph)

        // 1. Sample shifted silhouette smoothly & compute exterior shadow emitter
        for (py in 0 until ph) {
            val sy = (py - pad) - dy
            val sy0 = floor(sy).toInt()
            val ty = sy - sy0
            val rowOff = py * pw
            for (px in 0 until pw) {
                val sx = (px - pad) - dx
                val sx0 = floor(sx).toInt()
                val tx = sx - sx0
                val shiftedA = sampleAlphaBilinear(origAlpha, sw, sh, sx0, sy0, tx, ty)
                bufA[rowOff + px] = (255f - shiftedA).roundToInt().coerceIn(0, 255)
            }
        }

        // 2. Separable 3-pass box blur approximating true Gaussian blur in O(pw * ph)
        val rFloat = (blur * 0.52f).coerceAtLeast(0f)
        if (rFloat >= 0.05f) {
            if (rFloat < 1.0f) {
                val unblurred = bufA.copyOf()
                boxBlur3Pass(bufA, bufB, pw, ph, 1)
                val t = rFloat.coerceIn(0f, 1f)
                val invT = 1f - t
                for (i in bufA.indices) {
                    bufA[i] = (unblurred[i] * invT + bufA[i] * t).roundToInt().coerceIn(0, 255)
                }
            } else {
                val radius = rFloat.roundToInt().coerceIn(1, pad - 1)
                boxBlur3Pass(bufA, bufB, pw, ph, radius)
            }
        }

        // Optional Photoshop-style Inner Shadow Choke/Spread (0..100% expands crisp shadow band inward)
        val choke = (spreadPct.coerceIn(0, 100) / 50f)
        val chokeScale = 1f + choke * 2.4f

        // 3. Clip strictly to unshifted subject silhouette alpha
        val out = IntArray(sw * sh)
        for (y in 0 until sh) {
            val srcRow = (y + pad) * pw + pad
            val dstRow = y * sw
            for (x in 0 until sw) {
                val origA = origAlpha[dstRow + x]
                if (origA == 0) {
                    out[dstRow + x] = 0
                } else {
                    val rawSh = bufA[srcRow + x]
                    val choked = if (choke > 0.001f) {
                        min(255, (rawSh * chokeScale).roundToInt())
                    } else rawSh
                    out[dstRow + x] = ((choked * origA + 127) / 255).coerceIn(0, 255)
                }
            }
        }
        return InnerShadowMaskResult(sw, sh, out)
    }

    /**
     * Builds a Photoshop-style Drop Shadow alpha mask around an arbitrary silhouette with Spread (0..50%) + Blur.
     */
    fun computeContourDropShadowAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        blur: Float,
        spreadPct: Int = 0
    ): StrokeMaskResult {
        val spreadNorm = spreadPct.coerceIn(0, 100) / 50f
        val blurNorm = blur.coerceAtLeast(0f)
        val spreadPx = (blurNorm * 0.55f * spreadNorm) + spreadNorm * 4.5f
        val pad = ceil(blurNorm * 1.6f + spreadPx + 4f).toInt().coerceIn(6, 320)
        val pw = sw + pad * 2
        val ph = sh + pad * 2
        val bufA = IntArray(pw * ph)
        val bufB = IntArray(pw * ph)

        for (y in 0 until sh) {
            System.arraycopy(origAlpha, y * sw, bufA, (y + pad) * pw + pad, sw)
        }

        val spreadRadius = spreadPx.roundToInt().coerceIn(0, pad - 1)
        if (spreadRadius > 0) {
            // Separable morphological max-dilation for crisp silhouette spread
            for (y in 0 until ph) {
                val rowOff = y * pw
                for (x in 0 until pw) {
                    var mx = 0
                    val x0 = max(0, x - spreadRadius)
                    val x1 = min(pw - 1, x + spreadRadius)
                    for (kx in x0..x1) {
                        val v = bufA[rowOff + kx]
                        if (v > mx) mx = v
                        if (mx == 255) break
                    }
                    bufB[rowOff + x] = mx
                }
            }
            for (x in 0 until pw) {
                for (y in 0 until ph) {
                    var mx = 0
                    val y0 = max(0, y - spreadRadius)
                    val y1 = min(ph - 1, y + spreadRadius)
                    for (ky in y0..y1) {
                        val v = bufB[ky * pw + x]
                        if (v > mx) mx = v
                        if (mx == 255) break
                    }
                    bufA[y * pw + x] = mx
                }
            }
        }

        val rFloat = (blurNorm * 0.48f * (1f - min(spreadNorm, 2f) * 0.18f)).coerceAtLeast(0f)
        if (rFloat >= 0.5f) {
            val blurR = rFloat.roundToInt().coerceIn(1, pad - 1)
            boxBlur3Pass(bufA, bufB, pw, ph, blurR)
        }
        return StrokeMaskResult(pw, ph, pad, bufA)
    }

    /**
     * Builds a single continuous, artifact-free 3D Shape extruded shadow mask along vector (dx, dy)
     * with smooth subpixel ray marching, hardness-controlled falloff/crispness, and clean blur (crisp when blur == 0).
     */
    fun computeExtrudedProjectionAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        dx: Float,
        dy: Float,
        blur: Float,
        hardnessPct: Int = 65,
        maxSteps: Int = 220
    ): ExtrudedShadowMaskResult {
        if (sw <= 0 || sh <= 0) {
            return ExtrudedShadowMaskResult(1, 1, 0, 0, IntArray(1))
        }
        val hardNorm = hardnessPct.coerceIn(0, 100) / 100f
        val blurNorm = blur.coerceAtLeast(0f)
        val hardBlurScale = (1.36f - hardNorm * 0.96f).coerceIn(0.40f, 1.36f)
        val effBlur = if (blurNorm < 0.08f) 0f else blurNorm * hardBlurScale
        val pad = if (effBlur >= 0.1f) ceil(effBlur * 1.95f + 4f).toInt().coerceIn(4, 220) else 2

        val originX = ceil(max(0f, -dx)).toInt() + pad
        val originY = ceil(max(0f, -dy)).toInt() + pad
        val rightPad = ceil(max(0f, dx)).toInt() + pad
        val bottomPad = ceil(max(0f, dy)).toInt() + pad
        val outW = sw + originX + rightPad
        val outH = sh + originY + bottomPad

        // Find tight active silhouette bounds for fast early-out
        var minSx = sw
        var maxSx = -1
        var minSy = sh
        var maxSy = -1
        for (y in 0 until sh) {
            val rowOff = y * sw
            for (x in 0 until sw) {
                if (origAlpha[rowOff + x] > 0) {
                    if (x < minSx) minSx = x
                    if (x > maxSx) maxSx = x
                    if (y < minSy) minSy = y
                    if (y > maxSy) maxSy = y
                }
            }
        }
        val bufA = IntArray(outW * outH)
        if (maxSx < minSx || maxSy < minSy) {
            return ExtrudedShadowMaskResult(outW, outH, originX, originY, bufA)
        }

        if (abs(dx) < 0.25f && abs(dy) < 0.25f) {
            for (y in minSy..maxSy) {
                System.arraycopy(origAlpha, y * sw + minSx, bufA, (y + originY) * outW + originX + minSx, maxSx - minSx + 1)
            }
        } else {
            val vecLen = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            val gaplessSteps = ceil(vecLen * 1.45f).toInt()
            val steps = min(maxSteps, max(16, gaplessSteps)).coerceIn(2, 480)
            // Keep crisp full density when blur == 0; gently feather toward tip only when blurred with low hardness
            val fadeAmt = if (blurNorm < 0.35f) 0f else 0.28f * (1f - hardNorm)

            val activeMinX = (minSx - 1).toFloat()
            val activeMaxX = (maxSx + 1).toFloat()
            val activeMinY = (minSy - 1).toFloat()
            val activeMaxY = (maxSy + 1).toFloat()

            val loopMinOx = max(0, floor(min(activeMinX, activeMinX + dx)).toInt() + originX - 1)
            val loopMaxOx = min(outW - 1, ceil(max(activeMaxX, activeMaxX + dx)).toInt() + originX + 1)
            val loopMinOy = max(0, floor(min(activeMinY, activeMinY + dy)).toInt() + originY - 1)
            val loopMaxOy = min(outH - 1, ceil(max(activeMaxY, activeMaxY + dy)).toInt() + originY + 1)

            val invSteps = 1f / steps
            for (oy in loopMinOy..loopMaxOy) {
                val py = (oy - originY).toFloat()
                val rowOff = oy * outW
                for (ox in loopMinOx..loopMaxOx) {
                    val px = (ox - originX).toFloat()
                    // Intersect t in [0, 1] with active source bounds
                    var tMin = 0f
                    var tMax = 1f
                    if (abs(dx) > 1e-4f) {
                        val tx0 = (px - activeMaxX) / dx
                        val tx1 = (px - activeMinX) / dx
                        tMin = max(tMin, min(tx0, tx1))
                        tMax = min(tMax, max(tx0, tx1))
                    } else if (px < activeMinX || px > activeMaxX) {
                        continue
                    }
                    if (abs(dy) > 1e-4f) {
                        val ty0 = (py - activeMaxY) / dy
                        val ty1 = (py - activeMinY) / dy
                        tMin = max(tMin, min(ty0, ty1))
                        tMax = min(tMax, max(ty0, ty1))
                    } else if (py < activeMinY || py > activeMaxY) {
                        continue
                    }
                    if (tMin > tMax) continue

                    val iStart = floor(tMin * steps).toInt().coerceIn(0, steps)
                    val iEnd = ceil(tMax * steps).toInt().coerceIn(iStart, steps)
                    var best = 0f
                    for (i in iStart..iEnd) {
                        val t = i * invSteps
                        val falloff = 1f - fadeAmt * t
                        if (255f * falloff <= best) break
                        val sx = px - t * dx
                        val sy = py - t * dy
                        val sx0 = floor(sx).toInt()
                        val sy0 = floor(sy).toInt()
                        val a = sampleAlphaBilinear(origAlpha, sw, sh, sx0, sy0, sx - sx0, sy - sy0)
                        if (a > 0f) {
                            val weighted = a * falloff
                            if (weighted > best) {
                                best = weighted
                                if (best >= 254.5f && a >= 254.5f) break
                            }
                        }
                    }
                    if (best > 0.25f) {
                        bufA[rowOff + ox] = best.roundToInt().coerceIn(0, 255)
                    }
                }
            }
        }

        val rFloat = (effBlur * 0.48f).coerceAtLeast(0f)
        if (rFloat >= 0.04f) {
            val bufB = IntArray(outW * outH)
            if (rFloat < 1.0f) {
                val unblurred = bufA.copyOf()
                boxBlur3Pass(bufA, bufB, outW, outH, 1)
                val t = rFloat.coerceIn(0f, 1f)
                val invT = 1f - t
                for (i in bufA.indices) {
                    bufA[i] = (unblurred[i] * invT + bufA[i] * t).roundToInt().coerceIn(0, 255)
                }
            } else {
                val blurR = rFloat.roundToInt().coerceIn(1, max(1, pad - 1))
                boxBlur3Pass(bufA, bufB, outW, outH, blurR)
            }
            val crispStart = ((hardNorm - 0.35f) / 0.65f).coerceIn(0f, 1f)
            val adjHard = crispStart * sqrt(crispStart) * 0.90f
            if (adjHard > 0.02f) {
                for (i in bufA.indices) {
                    val v = bufA[i]
                    if (v in 1..254) {
                        bufA[i] = applyCrispShadowEdgeTransfer(v, adjHard)
                    }
                }
            }
        } else if (hardNorm > 0.05f) {
            for (i in bufA.indices) {
                val v = bufA[i]
                if (v in 1..254) {
                    bufA[i] = applyCrispShadowEdgeTransfer(v, hardNorm)
                }
            }
        }

        return ExtrudedShadowMaskResult(outW, outH, originX, originY, bufA)
    }

    /**
     * C1 Hermite smoothstep edge transfer curve for crisp high-hardness 3D shadows.
     * Tightens the core opacity smoothly while retaining >= ~36 alpha levels of subpixel AA
     * so diagonal and curved shadow contours stay razor-sharp with zero stair-stepping or jagged cutouts.
     */
    fun applyCrispShadowEdgeTransfer(alpha: Int, hardNorm: Float): Int {
        if (alpha <= 0) return 0
        if (alpha >= 255) return 255
        val hn = hardNorm.coerceIn(0f, 1f)
        if (hn <= 0.05f) return alpha
        val halfSpan = 127.5f * (1f - hn * 0.72f)
        val lo = (127.5f - halfSpan).coerceAtLeast(14f)
        val hi = (127.5f + halfSpan).coerceAtMost(241f)
        val t = ((alpha - lo) / (hi - lo).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val smooth = t * t * (3f - 2f * t)
        return (smooth * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun sampleAlphaBilinear(
        alpha: IntArray,
        w: Int,
        h: Int,
        x0: Int,
        y0: Int,
        tx: Float,
        ty: Float
    ): Float {
        if (x0 < -1 || x0 >= w || y0 < -1 || y0 >= h) return 0f
        fun at(x: Int, y: Int): Int {
            return if (x in 0 until w && y in 0 until h) alpha[y * w + x] else 0
        }
        val a00 = at(x0, y0)
        val a10 = at(x0 + 1, y0)
        val a01 = at(x0, y0 + 1)
        val a11 = at(x0 + 1, y0 + 1)
        val top = a00 + (a10 - a00) * tx
        val bot = a01 + (a11 - a01) * tx
        return top + (bot - top) * ty
    }

    /**
     * Finds tight non-transparent ink bounds [minX..maxX, minY..maxY] inside an alpha array.
     * Returns null when the alpha buffer contains no pixels >= [threshold].
     */
    fun findAlphaInkBounds(
        alpha: IntArray,
        sw: Int,
        sh: Int,
        threshold: Int = 8
    ): AlphaInkBounds? {
        if (sw <= 0 || sh <= 0 || alpha.size < sw * sh) return null
        var minX = sw
        var minY = sh
        var maxX = -1
        var maxY = -1
        for (y in 0 until sh) {
            val rowOff = y * sw
            for (x in 0 until sw) {
                if (alpha[rowOff + x] >= threshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return AlphaInkBounds(minX = minX, minY = minY, maxX = maxX, maxY = maxY)
    }

    /**
     * Builds an anisotropic-feathered ground shadow alpha mask for the ATTACHED 3D Shadow preset.
     * Compensates vertical blur for perspective floor squash ([blurY] > [blurX]) so edges look
     * uniformly creamy in screen space, and applies smooth ground-distance attenuation from the
     * base contact edge ([inkMaxY], full contact occlusion) toward the far cast tip ([inkMinY]).
     */
    fun computeAttachedShadowAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        blurX: Float,
        blurY: Float,
        hardnessPct: Int,
        inkMinY: Int,
        inkMaxY: Int
    ): AttachedShadowMaskResult {
        if (sw <= 0 || sh <= 0) {
            return AttachedShadowMaskResult(1, 1, 0, 0, 0, 0, IntArray(1))
        }
        val bx = blurX.coerceAtLeast(0f)
        val by = blurY.coerceAtLeast(0f)
        val hardNorm = hardnessPct.coerceIn(0, 100) / 100f
        val rxFloat = (bx * 0.48f).coerceAtLeast(0f)
        val ryFloat = (by * 0.48f).coerceAtLeast(0f)
        val hasBlur = rxFloat >= 0.04f || ryFloat >= 0.04f
        val padX = if (rxFloat >= 0.04f) ceil(bx * 1.65f + 6f).toInt().coerceIn(4, 280) else 2
        val padY = if (ryFloat >= 0.04f) ceil(by * 1.65f + 6f).toInt().coerceIn(4, 380) else 2
        val pw = sw + padX * 2
        val ph = sh + padY * 2
        val bufA = IntArray(pw * ph)
        val bufB = IntArray(pw * ph)

        for (y in 0 until sh) {
            System.arraycopy(origAlpha, y * sw, bufA, (y + padY) * pw + padX, sw)
        }

        if (hasBlur) {
            val rxInt = if (rxFloat >= 1f) rxFloat.roundToInt().coerceIn(1, max(1, padX - 1)) else 0
            val ryInt = if (ryFloat >= 1f) ryFloat.roundToInt().coerceIn(1, max(1, padY - 1)) else 0
            if (rxInt > 0 || ryInt > 0) {
                boxBlur3PassAnisotropic(bufA, bufB, pw, ph, rxInt, ryInt)
            }
            if (rxFloat >= 0.04f && rxFloat < 1f) {
                val preX = bufA.copyOf()
                boxBlur3PassAnisotropic(bufA, bufB, pw, ph, 1, 0)
                val tX = rxFloat.coerceIn(0f, 1f)
                val invTX = 1f - tX
                for (i in bufA.indices) {
                    bufA[i] = (preX[i] * invTX + bufA[i] * tX).roundToInt().coerceIn(0, 255)
                }
            }
            if (ryFloat >= 0.04f && ryFloat < 1f) {
                val preY = bufA.copyOf()
                boxBlur3PassAnisotropic(bufA, bufB, pw, ph, 0, 1)
                val tY = ryFloat.coerceIn(0f, 1f)
                val invTY = 1f - tY
                for (i in bufA.indices) {
                    bufA[i] = (preY[i] * invTY + bufA[i] * tY).roundToInt().coerceIn(0, 255)
                }
            }
        }

        // Smooth contact-to-tip attenuation & continuous edge hardness across full 0..100 range
        val blurFadeMix = if (hasBlur) (0.35f + 0.65f * min(1f, max(rxFloat, ryFloat) / 1.5f)) else 0.35f
        val fadeAmt = ((0.76f - hardNorm * 0.64f).coerceIn(0.12f, 0.76f)) * blurFadeMix
        val contactBoost = (1.0f + (1f - hardNorm) * 0.10f * blurFadeMix).coerceIn(1.0f, 1.10f)
        val spanY = (inkMaxY - inkMinY).coerceAtLeast(4).toFloat()
        for (py in 0 until ph) {
            val srcY = (py - padY).toFloat()
            val rawT = ((inkMaxY - srcY) / spanY).coerceIn(0f, 1.25f)
            val weight = if (rawT <= 0.12f) {
                contactBoost
            } else {
                val u = ((rawT - 0.12f) / 0.88f).coerceIn(0f, 1f)
                val ease = u * u * (3f - 2f * u)
                contactBoost * (1f - fadeAmt * ease)
            }
            val rowOff = py * pw
            for (px in 0 until pw) {
                val a = bufA[rowOff + px]
                if (a > 0) {
                    bufA[rowOff + px] = (a * weight).roundToInt().coerceIn(0, 255)
                }
            }
        }

        val crispStart = ((hardNorm - 0.40f) / 0.60f).coerceIn(0f, 1f)
        val blurredCrisp = crispStart * crispStart * 0.90f
        val unblurredCrisp = hardNorm * 0.90f
        val crispBlendT = min(1f, max(rxFloat, ryFloat) / 1.5f)
        val crispPow = unblurredCrisp * (1f - crispBlendT) + blurredCrisp * crispBlendT
        if (crispPow > 0.03f) {
            for (i in bufA.indices) {
                val v = bufA[i]
                if (v in 1..254) {
                    bufA[i] = applyCrispShadowEdgeTransfer(v, crispPow)
                }
            }
        }

        return AttachedShadowMaskResult(
            width = pw,
            height = ph,
            padLeft = padX,
            padTop = padY,
            padRight = padX,
            padBottom = padY,
            alpha = bufA
        )
    }

    /**
     * Builds a smooth Photoshop-grade Outer or Inner Glow alpha mask using exact 2D EDT distance.
     * Supports radius, spread plateau (0..100%), and intensity gain without clipping artifacts.
     */
    fun computeContourGlowAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        pad: Int,
        radiusPx: Float,
        spreadPct: Int,
        intensityPct: Int,
        isInner: Boolean
    ): GlowMaskResult {
        if (sw <= 0 || sh <= 0) {
            return GlowMaskResult(1, 1, 0, IntArray(1))
        }
        val safePad = if (isInner) 0 else pad.coerceAtLeast(2)
        val w = sw + safePad * 2
        val h = sh + safePad * 2
        val paddedOrig = IntArray(w * h)
        for (y in 0 until sh) {
            System.arraycopy(origAlpha, y * sw, paddedOrig, (y + safePad) * w + safePad, sw)
        }

        val inf = 1e9f
        val maxLen = max(w, h)
        val d1 = FloatArray(w * h)
        val fBuf = FloatArray(maxLen)
        val dBuf = FloatArray(maxLen)
        val vBuf = IntArray(maxLen)
        val zBuf = FloatArray(maxLen + 1)

        if (!isInner) {
            for (x in 0 until w) {
                for (y in 0 until h) {
                    val a = paddedOrig[y * w + x]
                    fBuf[y] = when {
                        a >= 244 -> 0f
                        a < 8 -> inf
                        else -> {
                            val d0 = (243f - a) / 235f
                            d0 * d0
                        }
                    }
                }
                edt1D(fBuf, dBuf, vBuf, zBuf, h)
                for (y in 0 until h) {
                    d1[y * w + x] = dBuf[y]
                }
            }
        } else {
            for (x in 0 until w) {
                for (y in 0 until h) {
                    val a = paddedOrig[y * w + x]
                    val outsideTop = y == 0 || y == h - 1 || x == 0 || x == w - 1
                    fBuf[y] = when {
                        a < 16 || outsideTop -> 0f
                        a < 236 -> {
                            val d0 = a / 236f
                            d0 * d0
                        }
                        else -> inf
                    }
                }
                edt1D(fBuf, dBuf, vBuf, zBuf, h)
                for (y in 0 until h) {
                    d1[y * w + x] = dBuf[y]
                }
            }
        }

        val r = radiusPx.coerceAtLeast(1.5f)
        val spreadNorm = (spreadPct.coerceIn(0, 100) / 100f) * 0.78f
        val plateauR = r * spreadNorm
        val falloffSpan = (r - plateauR).coerceAtLeast(1f)
        val intensityGain = (0.45f + (intensityPct.coerceIn(0, 100) / 100f) * 1.15f).coerceIn(0.15f, 1.85f)
        val outAlpha = IntArray(w * h)
        val limitSq = (r + 1.5f) * (r + 1.5f)

        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) fBuf[x] = d1[rowOff + x]
            edt1D(fBuf, dBuf, vBuf, zBuf, w)
            for (x in 0 until w) {
                val dSq = dBuf[x]
                if (dSq > limitSq) {
                    outAlpha[rowOff + x] = 0
                } else {
                    val dist = sqrt(dSq)
                    val glowVal = if (dist <= plateauR) {
                        1f
                    } else {
                        val u = ((dist - plateauR) / falloffSpan).coerceIn(0f, 1f)
                        val smooth = 1f - u
                        // Rich Gaussian-like falloff for smooth luminous bloom
                        (smooth * smooth * exp(-1.65f * u * u)).coerceIn(0f, 1f)
                    }
                    val scaled = (glowVal * intensityGain).coerceIn(0f, 1f)
                    val out = if (isInner) {
                        val origFrac = paddedOrig[rowOff + x] / 255f
                        (scaled * origFrac * 255f).roundToInt().coerceIn(0, 255)
                    } else {
                        (scaled * 255f).roundToInt().coerceIn(0, 255)
                    }
                    outAlpha[rowOff + x] = out
                }
            }
        }
        return GlowMaskResult(width = w, height = h, pad = safePad, alpha = outAlpha)
    }

    /**
     * Builds a crisp directional Rim Light contour alpha mask using inward + outward EDT bands
     * modulated by surface boundary normal dot light direction.
     */
    fun computeContourRimLightAlpha(
        origAlpha: IntArray,
        sw: Int,
        sh: Int,
        pad: Int,
        angleDeg: Int,
        widthPx: Float,
        softnessPct: Int,
        coveragePct: Int,
        intensityPct: Int,
        outerHaloPx: Float
    ): GlowMaskResult {
        if (sw <= 2 || sh <= 2) {
            return GlowMaskResult(1, 1, 0, IntArray(1))
        }
        val safePad = pad.coerceAtLeast(2)
        val w = sw + safePad * 2
        val h = sh + safePad * 2
        val paddedOrig = IntArray(w * h)
        for (y in 0 until sh) {
            System.arraycopy(origAlpha, y * sw, paddedOrig, (y + safePad) * w + safePad, sw)
        }

        // Smooth alpha slightly for clean silhouette boundary normals without aliasing chatter
        val smoothA = paddedOrig.copyOf()
        val blurScratch = IntArray(w * h)
        boxBlur3PassAnisotropic(smoothA, blurScratch, w, h, 2, 2)

        val inf = 1e9f
        val maxLen = max(w, h)
        val fBuf = FloatArray(maxLen)
        val dBuf = FloatArray(maxLen)
        val vBuf = IntArray(maxLen)
        val zBuf = FloatArray(maxLen + 1)

        // Pass 1: distance inside opaque region to transparent edge
        val d1In = FloatArray(w * h)
        for (x in 0 until w) {
            for (y in 0 until h) {
                val a = paddedOrig[y * w + x]
                val border = x == 0 || y == 0 || x == w - 1 || y == h - 1
                fBuf[y] = when {
                    a < 20 || border -> 0f
                    a < 236 -> {
                        val d0 = a / 236f
                        d0 * d0
                    }
                    else -> inf
                }
            }
            edt1D(fBuf, dBuf, vBuf, zBuf, h)
            for (y in 0 until h) d1In[y * w + x] = dBuf[y]
        }
        val distIn = FloatArray(w * h)
        for (y in 0 until h) {
            val rowOff = y * w
            for (x in 0 until w) fBuf[x] = d1In[rowOff + x]
            edt1D(fBuf, dBuf, vBuf, zBuf, w)
            for (x in 0 until w) distIn[rowOff + x] = sqrt(dBuf[x])
        }

        // Pass 2: distance outside opaque region when halo > 0
        val haloPx = outerHaloPx.coerceAtLeast(0f)
        val distOut: FloatArray? = if (haloPx > 0.35f) {
            val d1Out = FloatArray(w * h)
            for (x in 0 until w) {
                for (y in 0 until h) {
                    val a = paddedOrig[y * w + x]
                    fBuf[y] = when {
                        a >= 236 -> 0f
                        a < 16 -> inf
                        else -> {
                            val d0 = (235f - a) / 220f
                            d0 * d0
                        }
                    }
                }
                edt1D(fBuf, dBuf, vBuf, zBuf, h)
                for (y in 0 until h) d1Out[y * w + x] = dBuf[y]
            }
            FloatArray(w * h).also { outD ->
                for (y in 0 until h) {
                    val rowOff = y * w
                    for (x in 0 until w) fBuf[x] = d1Out[rowOff + x]
                    edt1D(fBuf, dBuf, vBuf, zBuf, w)
                    for (x in 0 until w) outD[rowOff + x] = sqrt(dBuf[x])
                }
            }
        } else null

        val rad = angleDeg * (PI.toFloat() / 180f)
        val lx = cos(rad)
        val ly = sin(rad)
        val rimWidth = widthPx.coerceAtLeast(1.5f)
        val softFrac = (softnessPct.coerceIn(0, 100) / 100f)
        val innerFadePow = (2.1f - softFrac * 1.35f).coerceIn(0.65f, 2.2f)
        // Map coverage 15..100 -> dot threshold [-0.65..+0.55] and wrap smoothness
        val covNorm = (coveragePct.coerceIn(15, 100) / 100f)
        val dotMin = 0.45f - covNorm * 0.95f
        val dirSpan = (0.45f + softFrac * 0.45f).coerceIn(0.25f, 0.95f)
        val gain = (0.55f + (intensityPct.coerceIn(0, 100) / 100f) * 1.10f).coerceIn(0.2f, 1.75f)
        val outAlpha = IntArray(w * h)

        for (y in 1 until h - 1) {
            val rowOff = y * w
            val rowUp = (y - 1) * w
            val rowDn = (y + 1) * w
            for (x in 1 until w - 1) {
                val origA = paddedOrig[rowOff + x] / 255f
                val dIn = distIn[rowOff + x]
                val dOut = distOut?.get(rowOff + x) ?: 999f

                val inRim = origA > 0.02f && dIn <= rimWidth + 1.2f
                val inHalo = haloPx > 0.35f && dOut > 0f && dOut <= haloPx + 1.2f
                if (!inRim && !inHalo) continue

                // Outward silhouette normal = -grad(smoothA)
                val gx = (smoothA[rowOff + x + 1] - smoothA[rowOff + x - 1]).toFloat()
                val gy = (smoothA[rowDn + x] - smoothA[rowUp + x]).toFloat()
                val gLen = hypot(gx, gy)
                if (gLen < 0.8f) continue
                val nx = -gx / gLen
                val ny = -gy / gLen

                val dot = nx * lx + ny * ly
                val dirT = ((dot - dotMin) / dirSpan).coerceIn(0f, 1f)
                if (dirT <= 0.005f) continue
                val dirWeight = dirT * dirT * (3f - 2f * dirT)

                var bandWeight = 0f
                if (inRim) {
                    val u = (dIn / rimWidth).coerceIn(0f, 1f)
                    val rimCore = (1f - u).pow(innerFadePow)
                    bandWeight = max(bandWeight, rimCore * origA)
                }
                if (inHalo) {
                    val uh = (dOut / haloPx).coerceIn(0f, 1f)
                    val haloCore = (1f - uh) * (1f - uh) * exp(-1.5f * uh * uh) * 0.58f
                    bandWeight = max(bandWeight, haloCore)
                }

                val v = (dirWeight * bandWeight * gain * 255f).roundToInt().coerceIn(0, 255)
                outAlpha[rowOff + x] = v
            }
        }
        return GlowMaskResult(width = w, height = h, pad = safePad, alpha = outAlpha)
    }

    private fun boxBlur3Pass(bufA: IntArray, bufB: IntArray, w: Int, h: Int, r: Int) {
        boxBlur3PassAnisotropic(bufA, bufB, w, h, r, r)
    }

    private fun boxBlur3PassAnisotropic(bufA: IntArray, bufB: IntArray, w: Int, h: Int, rx: Int, ry: Int) {
        if ((rx <= 0 && ry <= 0) || w <= 0 || h <= 0) return
        val winX = 2 * rx + 1
        val halfX = winX / 2
        val winY = 2 * ry + 1
        val halfY = winY / 2
        repeat(3) {
            if (rx > 0) {
                for (y in 0 until h) {
                    val rowOff = y * w
                    var sum = 0
                    for (dx in -rx..rx) {
                        val sx = dx.coerceIn(0, w - 1)
                        sum += bufA[rowOff + sx]
                    }
                    for (x in 0 until w) {
                        bufB[rowOff + x] = ((sum + halfX) / winX).coerceIn(0, 255)
                        val outIdx = (x - rx).coerceIn(0, w - 1)
                        val inIdx = (x + rx + 1).coerceIn(0, w - 1)
                        sum += bufA[rowOff + inIdx] - bufA[rowOff + outIdx]
                    }
                }
            } else {
                System.arraycopy(bufA, 0, bufB, 0, w * h)
            }
            if (ry > 0) {
                for (x in 0 until w) {
                    var sum = 0
                    for (dy in -ry..ry) {
                        val sy = dy.coerceIn(0, h - 1)
                        sum += bufB[sy * w + x]
                    }
                    for (y in 0 until h) {
                        bufA[y * w + x] = ((sum + halfY) / winY).coerceIn(0, 255)
                        val outIdx = (y - ry).coerceIn(0, h - 1)
                        val inIdx = (y + ry + 1).coerceIn(0, h - 1)
                        sum += bufB[inIdx * w + x] - bufB[outIdx * w + x]
                    }
                }
            } else {
                System.arraycopy(bufB, 0, bufA, 0, w * h)
            }
        }
    }

    private fun edt1D(f: FloatArray, d: FloatArray, v: IntArray, z: FloatArray, n: Int) {
        if (n <= 0) return
        var k = 0
        v[0] = 0
        z[0] = -1e12f
        z[1] = 1e12f
        for (q in 1 until n) {
            var s: Float
            while (true) {
                val vk = v[k]
                s = ((f[q] + q * q) - (f[vk] + vk * vk)) / (2f * (q - vk))
                if (s > z[k]) break
                k--
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = 1e12f
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val vk = v[k]
            val dx = (q - vk).toFloat()
            d[q] = dx * dx + f[vk]
        }
    }
}
