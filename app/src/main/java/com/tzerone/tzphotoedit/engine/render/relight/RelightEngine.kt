package com.tzerone.tzphotoedit.engine.render.relight

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import com.tzerone.tzphotoedit.engine.render.RenderScratch
import com.tzerone.tzphotoedit.engine.render.ShadowAndEmbossRenderer
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.model.RelightConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Modular multi-stage studio Relight engine:
 * 1) Directional shadow-side depth falloff (opposite Key light) for realistic 3D form
 * 2) Atmospheric ambient grading (SOFT_LIGHT)
 * 3) Dual-stage Key studio spotlight (soft atmospheric spill + crisp specular core)
 * 4) Counter Fill / Rim bounce light
 */
internal object RelightEngine {

    private fun blendColors(c1: Int, c2: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val inv = 1f - k
        return Color.argb(
            (Color.alpha(c1) * inv + Color.alpha(c2) * k).roundToInt().coerceIn(0, 255),
            (Color.red(c1) * inv + Color.red(c2) * k).roundToInt().coerceIn(0, 255),
            (Color.green(c1) * inv + Color.green(c2) * k).roundToInt().coerceIn(0, 255),
            (Color.blue(c1) * inv + Color.blue(c2) * k).roundToInt().coerceIn(0, 255)
        )
    }

    private fun deriveAutoLuminousColor(seed: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(seed, hsv)
        hsv[1] = (hsv[1] * 0.72f).coerceIn(0.18f, 0.92f)
        hsv[2] = max(hsv[2], 0.88f)
        return Color.HSVToColor(hsv)
    }

    fun render(
        canvas: Canvas,
        relight: RelightConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        sc: RenderScratch
    ) {
        if (!relight.enabled || width <= 2f || height <= 2f) return
        val masterOp = (relight.opacity.coerceIn(0, 100) / 100f) * alphaFactor
        if (masterOp <= 0.005f) return

        val right = left + width
        val bottom = top + height
        val cx = left + width * 0.5f
        val cy = top + height * 0.5f
        val diag = max(width, height).coerceAtLeast(16f)
        val matchT = (relight.colorMatch.coerceIn(0, 100) / 100f) * 0.36f
        val falloffNorm = (relight.falloff.coerceIn(0, 100) / 100f)

        val matchedKey = blendColors(relight.keyColor, deriveAutoLuminousColor(autoSeedColor), matchT)
        val matchedFill = blendColors(relight.fillColor, autoSeedColor, matchT)
        val matchedAmb = blendColors(relight.ambientColor, autoSeedColor, matchT * 0.85f)

        val saveP = sc.auxPaint
        saveP.reset()
        saveP.xfermode = sc.srcAtopXfermode
        val saveLayerId = canvas.saveLayer(
            left - 2f, top - 2f, right + 2f, bottom + 2f,
            saveP
        )
        saveP.xfermode = null

        val p = sc.paint
        p.reset()
        p.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
        p.style = Paint.Style.FILL

        val keyStr = (relight.keyIntensity.coerceIn(0, 100) / 100f) * masterOp
        val kRad = relight.keyAngle * (PI.toFloat() / 180f)
        val kCos = cos(kRad)
        val kSin = sin(kRad)

        // 1. Directional shadow-side depth falloff (opposite Key light) for sculpted contrast
        if (keyStr > 0.02f) {
            val depthAlpha = ((65f + 75f * falloffNorm) * keyStr).roundToInt().coerceIn(0, 150)
            val shadowCol = Color.argb(
                depthAlpha,
                (Color.red(matchedAmb) * 0.45f).roundToInt().coerceIn(0, 255),
                (Color.green(matchedAmb) * 0.45f).roundToInt().coerceIn(0, 255),
                (Color.blue(matchedAmb) * 0.45f).roundToInt().coerceIn(0, 255)
            )
            val sx0 = cx - kCos * diag * 0.55f
            val sy0 = cy - kSin * diag * 0.55f
            val sx1 = cx + kCos * diag * 0.35f
            val sy1 = cy + kSin * diag * 0.35f
            p.shader = LinearGradient(
                sx0, sy0, sx1, sy1,
                intArrayOf(shadowCol, Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(p, LayerBlendMode.MULTIPLY)
            canvas.drawRect(left, top, right, bottom, p)
            ShadowAndEmbossRenderer.clearLayerBlendMode(p)
            p.shader = null
        }

        // 2. Ambient atmospheric color grade
        val ambStr = (relight.ambientStrength.coerceIn(0, 100) / 100f) * masterOp
        if (ambStr > 0.01f) {
            p.color = Color.argb(
                (145f * ambStr).roundToInt().coerceIn(0, 200),
                Color.red(matchedAmb),
                Color.green(matchedAmb),
                Color.blue(matchedAmb)
            )
            ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(p, LayerBlendMode.SOFT_LIGHT)
            canvas.drawRect(left, top, right, bottom, p)
            ShadowAndEmbossRenderer.clearLayerBlendMode(p)
        }

        // 3. Key directional studio spotlight (atmospheric spill + specular core)
        if (keyStr > 0.01f) {
            val kOx = cx + kCos * diag * 0.46f
            val kOy = cy + kSin * diag * 0.46f
            val kRadSpan = (diag * (0.70f + (1f - falloffNorm) * 0.85f)).coerceAtLeast(18f)
            val kMaxA = (205f * keyStr).roundToInt().coerceIn(0, 235)
            val kMidA = (102f * keyStr).roundToInt().coerceIn(0, 175)
            p.shader = RadialGradient(
                kOx, kOy, kRadSpan,
                intArrayOf(
                    Color.argb(kMaxA, Color.red(matchedKey), Color.green(matchedKey), Color.blue(matchedKey)),
                    Color.argb(kMidA, Color.red(matchedKey), Color.green(matchedKey), Color.blue(matchedKey)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, (0.36f + (1f - falloffNorm) * 0.24f).coerceIn(0.2f, 0.74f), 1f),
                Shader.TileMode.CLAMP
            )
            ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(p, LayerBlendMode.SCREEN)
            canvas.drawRect(left, top, right, bottom, p)

            // Specular highlight core
            val coreSpan = (kRadSpan * 0.48f).coerceAtLeast(12f)
            val coreA = (125f * keyStr).roundToInt().coerceIn(0, 165)
            p.shader = RadialGradient(
                kOx, kOy, coreSpan,
                intArrayOf(
                    Color.argb(coreA, 255, 255, 255),
                    Color.argb((coreA * 0.4f).roundToInt(), Color.red(matchedKey), Color.green(matchedKey), Color.blue(matchedKey)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(p, LayerBlendMode.SOFT_LIGHT)
            canvas.drawRect(left, top, right, bottom, p)
            ShadowAndEmbossRenderer.clearLayerBlendMode(p)
            p.shader = null
        }

        // 4. Fill / counter studio rim bounce
        val fillStr = (relight.fillIntensity.coerceIn(0, 100) / 100f) * masterOp
        if (fillStr > 0.01f) {
            val fRad = relight.fillAngle * (PI.toFloat() / 180f)
            val fOx = cx + cos(fRad) * diag * 0.48f
            val fOy = cy + sin(fRad) * diag * 0.48f
            val fRadSpan = (diag * (0.72f + (1f - falloffNorm) * 0.88f)).coerceAtLeast(18f)
            val fMaxA = (185f * fillStr).roundToInt().coerceIn(0, 215)
            val fMidA = (88f * fillStr).roundToInt().coerceIn(0, 145)
            p.shader = RadialGradient(
                fOx, fOy, fRadSpan,
                intArrayOf(
                    Color.argb(fMaxA, Color.red(matchedFill), Color.green(matchedFill), Color.blue(matchedFill)),
                    Color.argb(fMidA, Color.red(matchedFill), Color.green(matchedFill), Color.blue(matchedFill)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
            )
            ShadowAndEmbossRenderer.applyLayerBlendModeToPaint(p, LayerBlendMode.SCREEN)
            canvas.drawRect(left, top, right, bottom, p)
            ShadowAndEmbossRenderer.clearLayerBlendMode(p)
            p.shader = null
        }

        canvas.restoreToCount(saveLayerId)
    }
}
