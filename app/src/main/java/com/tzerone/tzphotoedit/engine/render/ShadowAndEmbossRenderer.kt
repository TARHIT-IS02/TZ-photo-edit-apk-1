package com.tzerone.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.ContourMaskMath
import com.tzerone.tzphotoedit.engine.FloorShadowMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ThreeDProjectionMath
import com.tzerone.tzphotoedit.model.ColorGradingConfig
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowConfig
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.engine.render.relight.RelightEngine
import com.tzerone.tzphotoedit.model.RelightConfig
import com.tzerone.tzphotoedit.model.RimLightConfig
import com.tzerone.tzphotoedit.model.ShadowConfig
import com.tzerone.tzphotoedit.model.ShiningConfig
import com.tzerone.tzphotoedit.model.ShiningStyle
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Shared Photoshop-grade 3D Floor Shadow (2-stage ambient contact core + soft wide penumbra),
 * silhouette Drop Shadow with Spread, Contour Inner Shadow with Gradient & Choke, and Contour Stroke.
 */
internal object ShadowAndEmbossRenderer {

    internal data class ExtrudeMaskPick(
        val bmp: Bitmap,
        val ox: Int,
        val oy: Int,
        val ratio: Float
    )

    fun renderThreeDShadowWithPreset(
        canvas: Canvas,
        halfW: Float,
        halfH: Float,
        tdShadow: ThreeDShadowConfig,
        threeDDepth: Int,
        threeDAngle: Int,
        rotXDeg: Float,
        rotYDeg: Float,
        rotZDeg: Float,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silLeft: Float,
        silTop: Float,
        silRight: Float,
        silBottom: Float,
        focalDistance: Float,
        alphaFactor: Float,
        sc: RenderScratch,
        isPerspective: Boolean = true,
        autoSeedColor: Int = Color.parseColor("#252B36"),
        autoSeedGradient: GradientFill? = null
    ) = renderThreeDShadowWithPresetImpl(canvas, halfW, halfH, tdShadow, threeDDepth, threeDAngle, rotXDeg, rotYDeg, rotZDeg, silAlphaBmp, silKey, silLeft, silTop, silRight, silBottom, focalDistance, alphaFactor, sc, isPerspective, autoSeedColor, autoSeedGradient)
    fun renderThreeDShadow(
        canvas: Canvas,
        halfW: Float,
        halfH: Float,
        tdShadow: ThreeDShadowConfig,
        alphaFactor: Float,
        sc: RenderScratch
    ) = renderThreeDShadowImpl(canvas, halfW, halfH, tdShadow, alphaFactor, sc)
    fun drawPathInnerShadow(
        canvas: Canvas,
        path: Path,
        shadow: ShadowConfig,
        alphaFactor: Float,
        sc: RenderScratch
    ) = drawPathInnerShadowImpl(canvas, path, shadow, alphaFactor, sc)
    fun drawMaskedInnerShadowBitmap(
        canvas: Canvas,
        ishAlphaBmp: Bitmap,
        shadow: ShadowConfig,
        alphaFactor: Float,
        drawLeft: Float,
        drawTop: Float,
        drawRight: Float,
        drawBottom: Float,
        sc: RenderScratch
    ) = drawMaskedInnerShadowBitmapImpl(canvas, ishAlphaBmp, shadow, alphaFactor, drawLeft, drawTop, drawRight, drawBottom, sc)
    fun drawMaskedDropShadowBitmap(
        canvas: Canvas,
        shadowAlphaBmp: Bitmap,
        shadow: ShadowConfig,
        alphaFactor: Float,
        drawLeft: Float,
        drawTop: Float,
        drawRight: Float,
        drawBottom: Float,
        sc: RenderScratch
    ) = drawMaskedDropShadowBitmapImpl(canvas, shadowAlphaBmp, shadow, alphaFactor, drawLeft, drawTop, drawRight, drawBottom, sc)
    fun getOrBuildContourShadow(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        blurScaled: Float,
        spreadPct: Int = 0
    ): Pair<Bitmap, Int> = getOrBuildContourShadowImpl(key, silAlphaBmp, pad, blurScaled, spreadPct)
    fun extractSilhouetteAlphaArray(silAlphaBmp: Bitmap) : IntArray = extractSilhouetteAlphaArrayImpl(silAlphaBmp)
    fun alphaArrayToAlphaBitmap(alpha: IntArray, w: Int, h: Int) : Bitmap = alphaArrayToAlphaBitmapImpl(alpha, w, h)
    fun getOrBuildContourStroke(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        radiusPx: Float,
        blurPx: Float = 0f
    ): Bitmap = getOrBuildContourStrokeImpl(key, silAlphaBmp, pad, radiusPx, blurPx)
    fun getOrBuildContourInnerShadow(
        key: String,
        silAlphaBmp: Bitmap,
        dxScaled: Float,
        dyScaled: Float,
        blurScaled: Float,
        spreadPct: Int = 0
    ): Bitmap = getOrBuildContourInnerShadowImpl(key, silAlphaBmp, dxScaled, dyScaled, blurScaled, spreadPct)
    fun applyLayerBlendModeToPaint(paint: Paint, mode: LayerBlendMode) {
        if (mode == LayerBlendMode.NORMAL) {
            clearLayerBlendMode(paint)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            applyBlendModeQ(paint, mode)
        } else {
            paint.xfermode = PorterDuffXfermode(mapLegacyPorterDuffMode(mode))
        }
    }

    fun clearLayerBlendMode(paint: Paint) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            clearBlendModeQ(paint)
        }
        paint.xfermode = null
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    internal fun applyBlendModeQ(paint: Paint, mode: LayerBlendMode) {
        paint.blendMode = when (mode) {
            LayerBlendMode.NORMAL -> null
            LayerBlendMode.DARKEN -> BlendMode.DARKEN
            LayerBlendMode.MULTIPLY -> BlendMode.MULTIPLY
            LayerBlendMode.COLOR_BURN -> BlendMode.COLOR_BURN
            LayerBlendMode.LIGHTEN -> BlendMode.LIGHTEN
            LayerBlendMode.SCREEN -> BlendMode.SCREEN
            LayerBlendMode.COLOR_DODGE -> BlendMode.COLOR_DODGE
            LayerBlendMode.ADD -> BlendMode.PLUS
            LayerBlendMode.OVERLAY -> BlendMode.OVERLAY
            LayerBlendMode.SOFT_LIGHT -> BlendMode.SOFT_LIGHT
            LayerBlendMode.HARD_LIGHT -> BlendMode.HARD_LIGHT
            LayerBlendMode.DIFFERENCE -> BlendMode.DIFFERENCE
            LayerBlendMode.EXCLUSION -> BlendMode.EXCLUSION
            LayerBlendMode.HUE -> BlendMode.HUE
            LayerBlendMode.SATURATION -> BlendMode.SATURATION
            LayerBlendMode.COLOR -> BlendMode.COLOR
            LayerBlendMode.LUMINOSITY -> BlendMode.LUMINOSITY
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    internal fun clearBlendModeQ(paint: Paint) {
        paint.blendMode = null
    }

    internal fun mapLegacyPorterDuffMode(mode: LayerBlendMode): PorterDuff.Mode = when (mode) {
        LayerBlendMode.NORMAL -> PorterDuff.Mode.SRC_OVER
        LayerBlendMode.DARKEN -> PorterDuff.Mode.DARKEN
        LayerBlendMode.MULTIPLY,
        LayerBlendMode.COLOR_BURN -> PorterDuff.Mode.MULTIPLY
        LayerBlendMode.LIGHTEN -> PorterDuff.Mode.LIGHTEN
        LayerBlendMode.SCREEN,
        LayerBlendMode.COLOR_DODGE,
        LayerBlendMode.DIFFERENCE,
        LayerBlendMode.EXCLUSION -> PorterDuff.Mode.SCREEN
        LayerBlendMode.ADD -> PorterDuff.Mode.ADD
        LayerBlendMode.OVERLAY,
        LayerBlendMode.SOFT_LIGHT,
        LayerBlendMode.HARD_LIGHT -> PorterDuff.Mode.OVERLAY
        LayerBlendMode.HUE,
        LayerBlendMode.SATURATION,
        LayerBlendMode.COLOR,
        LayerBlendMode.LUMINOSITY -> PorterDuff.Mode.SRC_ATOP
    }

    fun deriveAutoLuminousColor(subjectColor: Int, boostSat: Float = 1.15f) : Int = deriveAutoLuminousColorImpl(subjectColor, boostSat)
    fun deriveAutoLuminousGradient(grad: GradientFill) : GradientFill = deriveAutoLuminousGradientImpl(grad)
    fun renderLayerOuterGlow(
        canvas: Canvas,
        glow: GlowConfig,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silScale: Float,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) = renderLayerOuterGlowImpl(canvas, glow, silAlphaBmp, silKey, silScale, boxLeft, boxTop, boxW, boxH, alphaFactor, autoSeedColor, autoSeedGradient, sc)
    fun renderLayerInnerGlow(
        canvas: Canvas,
        glow: GlowConfig,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silScale: Float,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) = renderLayerInnerGlowImpl(canvas, glow, silAlphaBmp, silKey, silScale, boxLeft, boxTop, boxW, boxH, alphaFactor, autoSeedColor, autoSeedGradient, sc)
    fun renderLayerShining(
        canvas: Canvas,
        shining: ShiningConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) = renderLayerShiningImpl(canvas, shining, left, top, width, height, alphaFactor, autoSeedColor, autoSeedGradient, sc)
    fun renderLayerRelight(
        canvas: Canvas,
        relight: RelightConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        sc: RenderScratch
    ) = renderLayerRelightImpl(canvas, relight, left, top, width, height, alphaFactor, autoSeedColor, sc)
    fun renderLayerRimLight(
        canvas: Canvas,
        rimLight: RimLightConfig,
        silAlphaBmp: Bitmap?,
        silKey: String,
        silScale: Float,
        boxLeft: Float,
        boxTop: Float,
        boxW: Float,
        boxH: Float,
        alphaFactor: Float,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?,
        sc: RenderScratch
    ) = renderLayerRimLightImpl(canvas, rimLight, silAlphaBmp, silKey, silScale, boxLeft, boxTop, boxW, boxH, alphaFactor, autoSeedColor, autoSeedGradient, sc)
    fun drawWithColorGrading(
        canvas: Canvas,
        config: ColorGradingConfig,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        cacheKeyPrefix: String,
        sc: RenderScratch,
        drawContent: (Canvas) -> Unit
    ) = drawWithColorGradingImpl(canvas, config, left, top, width, height, cacheKeyPrefix, sc, drawContent)

    internal fun resolveEffectiveThreeDShadow(
        tdShadow: ThreeDShadowConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): ThreeDShadowConfig = resolveEffectiveThreeDShadowImpl(tdShadow, autoSeedColor, autoSeedGradient)
    internal fun buildStrokeAlphaSync(
        silAlphaBmp: Bitmap,
        pad: Int,
        radiusPx: Float,
        blurPx: Float
    ): Bitmap = buildStrokeAlphaSyncImpl(silAlphaBmp, pad, radiusPx, blurPx)
    internal fun blendColors(c1: Int, c2: Int, t: Float): Int = blendColorsImpl(c1, c2, t)
    internal fun multiplyAlpha(color: Int, factor: Float): Int = multiplyAlphaImpl(color, factor)
    internal fun resolveGlowStyle(
        glow: GlowConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): Triple<Boolean, Int, GradientFill> = resolveGlowStyleImpl(glow, autoSeedColor, autoSeedGradient)
    internal fun resolveRimStyle(
        rim: RimLightConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): Triple<Boolean, Int, GradientFill> = resolveRimStyleImpl(rim, autoSeedColor, autoSeedGradient)
    internal fun resolveShiningStyle(
        shining: ShiningConfig,
        autoSeedColor: Int,
        autoSeedGradient: GradientFill?
    ): Triple<Boolean, Int, GradientFill> = resolveShiningStyleImpl(shining, autoSeedColor, autoSeedGradient)
    internal fun getOrBuildContourGlow(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        radiusScaled: Float,
        spreadPct: Int,
        intensityPct: Int,
        isInner: Boolean
    ): Pair<Bitmap, Int> = getOrBuildContourGlowImpl(key, silAlphaBmp, pad, radiusScaled, spreadPct, intensityPct, isInner)
    internal fun getOrBuildContourRimLight(
        key: String,
        silAlphaBmp: Bitmap,
        pad: Int,
        angleDeg: Int,
        widthPxScaled: Float,
        softnessPct: Int,
        coveragePct: Int,
        intensityPct: Int,
        haloPxScaled: Float
    ): Pair<Bitmap, Int> = getOrBuildContourRimLightImpl(key, silAlphaBmp, pad, angleDeg, widthPxScaled, softnessPct, coveragePct, intensityPct, haloPxScaled)
}
