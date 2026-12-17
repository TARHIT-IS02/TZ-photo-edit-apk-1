package com.tzerone.tzphotoedit.engine

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.tzerone.tzphotoedit.engine.render.BackgroundRenderer
import com.tzerone.tzphotoedit.engine.render.Cached3DRender
import com.tzerone.tzphotoedit.engine.render.CachedFrontSurface
import com.tzerone.tzphotoedit.engine.render.CachedLayerBitmap
import com.tzerone.tzphotoedit.engine.render.ImageLayerRenderer
import com.tzerone.tzphotoedit.engine.render.LayerSilhouette
import com.tzerone.tzphotoedit.engine.render.Native3DGlRenderer
import com.tzerone.tzphotoedit.engine.render.PerfTrace
import com.tzerone.tzphotoedit.engine.render.RealisticShadowEngine
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.engine.render.RenderScratch
import com.tzerone.tzphotoedit.engine.render.ShadowAndEmbossRenderer
import com.tzerone.tzphotoedit.engine.render.ShapeAndVectorRenderer
import com.tzerone.tzphotoedit.engine.render.TextLayerRenderer
import com.tzerone.tzphotoedit.engine.render.VectorPath3DContourExtractor
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowConfig
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ReflectionConfig
import com.tzerone.tzphotoedit.model.RimLightConfig
import com.tzerone.tzphotoedit.model.ShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShapeMaskConfig
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ThreeDConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun PixelLabRenderer.isPerspectiveEnabledImpl(layer: CanvasLayer): Boolean = when (layer) {
    is TextLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
    is ShapeLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
    is ImageLayer -> layer.perspectiveEnabled && layer.perspectivePoints.size == 4
    else -> false
}

@Volatile
var previewingShapeMaskLayerId: String? = null

internal fun PixelLabRenderer.isLayerMaskActiveImpl(layer: CanvasLayer): Boolean = when (layer) {
    is TextLayer -> (layer.maskEnabled && layer.maskPoints.size >= 3) ||
        (layer.shapeMask.enabled && layer.id != previewingShapeMaskLayerId) ||
        layer.gradientCrop.enabled
    is ShapeLayer -> (layer.maskEnabled && layer.maskPoints.size >= 3) ||
        (layer.shapeMask.enabled && layer.id != previewingShapeMaskLayerId) ||
        layer.gradientCrop.enabled
    is ImageLayer -> (layer.maskEnabled && layer.maskPoints.size >= 3) ||
        (layer.shapeMask.enabled && layer.id != previewingShapeMaskLayerId) ||
        layer.gradientCrop.enabled
    else -> false
}

internal fun PixelLabRenderer.normalizeLayerForCacheImpl(layer: CanvasLayer): CanvasLayer {
    val base = layer.copyBase(
        id = "",
        name = "",
        x = 0f,
        y = 0f,
        rotation = 0f,
        rotX = 0f,
        rotY = 0f,
        opacity = 100,
        locked = false,
        hidden = false,
        groupId = null,
        blendMode = LayerBlendMode.NORMAL
    )
    return when (base) {
        is TextLayer -> base.copy(realisticShadow = RealisticShadowConfig())
        is ShapeLayer -> base.copy(realisticShadow = RealisticShadowConfig())
        is ImageLayer -> base.copy(realisticShadow = RealisticShadowConfig())
        else -> base
    }
}

internal fun PixelLabRenderer.shouldUseLayerCacheImpl(layer: CanvasLayer, hasOverride: Boolean): Boolean {
    if (hasOverride ||
        isPerspectiveEnabled(layer) ||
        com.tzerone.tzphotoedit.engine.GradientCropPreviewSession.maskPreviewLayerId == layer.id
    ) return false
    // Keep vector-native layers crisp during interactive slider drags; only cache layers requiring raster FX.
    return when (layer) {
        is TextLayer -> {
            layer.blendMode != LayerBlendMode.NORMAL ||
                layer.rotX != 0f || layer.rotY != 0f ||
                layer.shadow.enabled ||
                layer.innerShadow.enabled ||
                layer.threeDShadow.enabled ||
                layer.reflection.enabled ||
                layer.emboss.enabled ||
                layer.threeD.enabled ||
                layer.shining.enabled ||
                layer.glow.enabled ||
                layer.relight.enabled ||
                layer.rimLight.enabled ||
                layer.colorGrading.hasEffectiveAdjustments() ||
                layer.maskEnabled ||
                layer.gradientCrop.enabled
        }
        is ShapeLayer -> {
            layer.blendMode != LayerBlendMode.NORMAL ||
                layer.rotX != 0f || layer.rotY != 0f ||
                layer.shadow.enabled ||
                layer.innerShadow.enabled ||
                layer.threeDShadow.enabled ||
                layer.emboss.enabled ||
                layer.threeD.enabled ||
                layer.shining.enabled ||
                layer.glow.enabled ||
                layer.relight.enabled ||
                layer.rimLight.enabled ||
                layer.colorGrading.hasEffectiveAdjustments() ||
                layer.maskEnabled ||
                layer.gradientCrop.enabled ||
                (layer.stroke.enabled && layer.stroke.width > 0f && layer.stroke.blurRadius > 0.5f)
        }
        is BezierLayer -> {
            layer.blendMode != LayerBlendMode.NORMAL ||
                layer.rotX != 0f || layer.rotY != 0f ||
                layer.shadow.enabled ||
                (layer.stroke.enabled && layer.stroke.width > 0f && layer.stroke.blurRadius > 0.5f)
        }
        is ArrowLayer -> {
            layer.blendMode != LayerBlendMode.NORMAL ||
                layer.rotX != 0f || layer.rotY != 0f ||
                layer.shadow.enabled ||
                (layer.stroke.enabled && layer.stroke.width > 0f && layer.stroke.blurRadius > 0.5f)
        }
        is DrawingLayer -> layer.strokes.isNotEmpty()
        is ImageLayer -> {
            layer.blendMode != LayerBlendMode.NORMAL ||
                layer.rotX != 0f || layer.rotY != 0f ||
                layer.shadow.enabled ||
                layer.innerShadow.enabled ||
                layer.threeDShadow.enabled ||
                layer.reflection.enabled ||
                layer.blur.enabled ||
                layer.emboss.enabled ||
                layer.threeD.enabled ||
                layer.shining.enabled ||
                layer.glow.enabled ||
                layer.relight.enabled ||
                layer.rimLight.enabled ||
                layer.colorGrading.hasEffectiveAdjustments() ||
                (layer.stroke.enabled && layer.stroke.width > 0f) ||
                layer.colorOverlayEnabled ||
                layer.removeColorEnabled ||
                layer.eraserStrokes.isNotEmpty() ||
                layer.maskEnabled ||
                layer.gradientCrop.enabled ||
                layer.circularCrop ||
                layer.cornerRadii.any { it > 0.5f } ||
                layer.brightness != 0 ||
                layer.contrast != 0 ||
                layer.saturation != 0 ||
                layer.hue != 0 ||
                layer.details != 0 ||
                layer.grain != 0
        }
    }
}

internal fun PixelLabRenderer.normalizeLayerForDragFallbackImpl(norm: CanvasLayer): CanvasLayer = when (norm) {
    is TextLayer -> norm.copy(width = 0f, height = 0f, fontSize = 0f)
    else -> norm.copyBase(width = 0f, height = 0f)
}

internal fun PixelLabRenderer.hasHeavyLayerEffectsImpl(layer: CanvasLayer): Boolean = when (layer) {
    is TextLayer -> layer.emboss.enabled ||
        layer.threeD.enabled ||
        layer.threeDShadow.enabled ||
        layer.reflection.enabled ||
        layer.innerShadow.enabled ||
        layer.shining.enabled ||
        layer.glow.enabled ||
        layer.relight.enabled ||
        layer.rimLight.enabled ||
        layer.colorGrading.hasEffectiveAdjustments() ||
        layer.gradientCrop.enabled ||
        (layer.shadow.enabled && layer.shadow.blur > 2f) ||
        (layer.stroke.enabled && layer.stroke.blurRadius > 0.5f)
    is ShapeLayer -> layer.emboss.enabled ||
        layer.threeD.enabled ||
        layer.threeDShadow.enabled ||
        layer.innerShadow.enabled ||
        layer.shining.enabled ||
        layer.glow.enabled ||
        layer.relight.enabled ||
        layer.rimLight.enabled ||
        layer.colorGrading.hasEffectiveAdjustments() ||
        layer.gradientCrop.enabled ||
        (layer.shadow.enabled && layer.shadow.blur > 2f) ||
        (layer.stroke.enabled && layer.stroke.blurRadius > 0.5f)
    is ImageLayer -> layer.emboss.enabled ||
        layer.threeD.enabled ||
        layer.threeDShadow.enabled ||
        layer.reflection.enabled ||
        layer.innerShadow.enabled ||
        layer.blur.enabled ||
        layer.shining.enabled ||
        layer.glow.enabled ||
        layer.relight.enabled ||
        layer.rimLight.enabled ||
        layer.colorGrading.hasEffectiveAdjustments() ||
        layer.gradientCrop.enabled ||
        (layer.shadow.enabled && layer.shadow.blur > 2f) ||
        (layer.stroke.enabled && layer.stroke.blurRadius > 0.5f)
    is BezierLayer -> (layer.shadow.enabled && layer.shadow.blur > 2f) ||
        (layer.stroke.enabled && layer.stroke.blurRadius > 0.5f)
    is ArrowLayer -> (layer.shadow.enabled && layer.shadow.blur > 2f) ||
        (layer.stroke.enabled && layer.stroke.blurRadius > 0.5f)
    is DrawingLayer -> true
}

internal fun PixelLabRenderer.computeCachedLayerBoundsImpl(layer: CanvasLayer): FloatArray {
    val hw = layer.width.coerceAtLeast(0.5f) * 0.5f
    val hh = layer.height.coerceAtLeast(0.5f) * 0.5f
    var padL = 12f
    var padT = 12f
    var padR = 12f
    var padB = 12f

    fun addShadow(sh: ShadowConfig) {
        if (!sh.enabled) return
        val spreadPx = if (sh.spread > 0) (sh.blur * 0.55f + 4.5f) * (sh.spread.coerceIn(0, 100) / 50f) else 0f
        val blurPad = (if (sh.blur > 0.5f) ceil(sh.blur * 2.4f) + 4f else 4f) + spreadPx
        padL = max(padL, blurPad - sh.offsetX + 4f)
        padR = max(padR, blurPad + sh.offsetX + 4f)
        padT = max(padT, blurPad - sh.offsetY + 4f)
        padB = max(padB, blurPad + sh.offsetY + 4f)
    }

    fun addStroke(st: StrokeConfig) {
        if (!st.enabled || st.width <= 0f) return
        val sp = st.width * 1.45f + ceil(st.blurRadius * 2.5f) + 12f
        padL = max(padL, sp)
        padR = max(padR, sp)
        padT = max(padT, sp)
        padB = max(padB, sp)
    }

    fun addThreeDShadow(tdSh: ThreeDShadowConfig, tdConfig: ThreeDConfig? = null) {
        if (!tdSh.enabled) return
        val stretchFactor = tdSh.stretch.coerceIn(15, 350) / 100f
        val expScale = 0.65f + (tdSh.expand.coerceIn(0, 200) / 100f) * 0.9f
        val offXAbs = abs(tdSh.offsetX)
        if (tdSh.preset == ThreeDShadowPreset.FLOOR_LINE) {
            val floorHalfW = max(hw, hh)
            val floorSpec = FloorShadowMath.computeSpec(
                halfW = floorHalfW,
                expandPct = tdSh.expand,
                stretchPct = tdSh.stretch,
                hardnessPct = tdSh.hardness,
                blurRadius = tdSh.blur,
                scalePct = tdSh.floorScale
            )
            val fRad = tdSh.floorRotation * PI.toFloat() / 180f
            val cosR = abs(cos(fRad))
            val sinR = abs(sin(fRad))
            val rotHalfW = kotlin.math.hypot(floorSpec.outerRx * cosR, floorSpec.outerRy * sinR)
            val rotHalfH = kotlin.math.hypot(floorSpec.outerRx * sinR, floorSpec.outerRy * cosR)
            val margin = 12f
            padL = max(padL, max(0f, rotHalfW - hw) + margin + max(0f, -tdSh.offsetX))
            padR = max(padR, max(0f, rotHalfW - hw) + margin + max(0f, tdSh.offsetX))
            padT = max(padT, rotHalfH + margin + max(0f, -tdSh.offsetY))
            padB = max(padB, max(0f, tdSh.offsetY) + rotHalfH + margin)
            return
        }
        val rx = max(16f, hw * expScale)
        val ry = max(8f, (rx * 0.28f + tdSh.blur * 0.35f) * stretchFactor)
        val blurPad = if (tdSh.blur > 0.5f) ceil(tdSh.blur * 2.2f) + 10f else 10f
        padL = max(padL, max(0f, rx - hw) + blurPad + max(0f, -tdSh.offsetX))
        padR = max(padR, max(0f, rx - hw) + blurPad + max(0f, tdSh.offsetX))
        padT = max(padT, ry + blurPad + max(0f, -tdSh.offsetY))
        padB = max(padB, max(0f, tdSh.offsetY) + ry + blurPad)
        if (tdSh.preset == ThreeDShadowPreset.ATTACHED) {
            val spec = ThreeDProjectionMath.computeGroundShadowSpec(
                halfW = hw,
                halfH = hh,
                offsetX = tdSh.offsetX,
                offsetY = tdSh.offsetY,
                expandPct = tdSh.expand,
                blur = tdSh.blur,
                rotXDeg = layer.rotX,
                rotYDeg = layer.rotY,
                rotZDeg = 0f,
                extrudeAngleDeg = tdConfig?.angle ?: 45,
                stretchPct = tdSh.stretch,
                shadowAngleDeg = tdSh.shadowAngle
            )
            val pivotY = hh + tdSh.offsetY + hh * 0.10f
            val cornerXs = floatArrayOf(-hw, hw, -hw, hw)
            val cornerYs = floatArrayOf(-2f * hh, -2f * hh, 0f, 0f)
            var minSX = Float.POSITIVE_INFINITY
            var maxSX = Float.NEGATIVE_INFINITY
            var minSY = Float.POSITIVE_INFINITY
            var maxSY = Float.NEGATIVE_INFINITY
            for (ci in 0..3) {
                val cx = cornerXs[ci]
                val cy = cornerYs[ci]
                val px = spec.shiftX + spec.m00 * cx + spec.m01 * cy
                val py = pivotY + spec.m10 * cx + spec.m11 * cy
                if (px < minSX) minSX = px
                if (px > maxSX) maxSX = px
                if (py < minSY) minSY = py
                if (py > maxSY) maxSY = py
            }
            val attMargin = blurPad + 18f
            padL = max(padL, -hw - minSX + attMargin)
            padR = max(padR, maxSX - hw + attMargin)
            padT = max(padT, -hh - minSY + attMargin)
            padB = max(padB, maxSY - hh + attMargin)
        }
        if (tdSh.preset == ThreeDShadowPreset.EXTRUDED_PROJECTION) {
            val depth = max(tdConfig?.depth ?: 10, 8)
            val reach = max(14f, depth * 1.85f) * (0.55f + (tdSh.expand.coerceIn(0, 200) / 100f) * 1.15f) * stretchFactor
            val extra = reach + blurPad + 14f
            padL = max(padL, extra + offXAbs)
            padR = max(padR, extra + offXAbs)
            padT = max(padT, extra + max(0f, -tdSh.offsetY))
            padB = max(padB, extra + max(0f, tdSh.offsetY))
        }
    }

    fun addGlowAndRim(glow: GlowConfig, rimLight: RimLightConfig) {
        if (glow.enabled && glow.mode != GlowMode.INNER) {
            val r = glow.radius.coerceIn(1f, 120f)
            val spreadPx = (glow.spread.coerceIn(0, 100) / 100f) * r * 0.45f
            val gp = r * 2.25f + spreadPx + 18f
            padL = max(padL, gp); padR = max(padR, gp); padT = max(padT, gp); padB = max(padB, gp)
        }
        if (rimLight.enabled) {
            val rp = (rimLight.outerHalo.coerceIn(0, 100) / 100f) * 32f + 10f
            padL = max(padL, rp); padR = max(padR, rp); padT = max(padT, rp); padB = max(padB, rp)
        }
    }

    when (layer) {
        is TextLayer -> {
            val extraText = max(24f, layer.fontSize * 0.45f)
            padL += extraText; padR += extraText; padT += extraText; padB += extraText
            if (layer.curve != 0) {
                val curvePad = layer.width * 0.6f + layer.height
                padL += curvePad; padR += curvePad; padT += curvePad; padB += curvePad
            }
            if (layer.background.enabled) {
                val bgScale = layer.background.size.coerceIn(0, 500) / 100f
                padL = max(padL, layer.background.padLeft * bgScale + 16f)
                padR = max(padR, layer.background.padRight * bgScale + 16f)
                padT = max(padT, layer.background.padTop * bgScale + 16f)
                padB = max(padB, layer.background.padBottom * bgScale + 16f)
            }
            if (layer.threeD.enabled && layer.threeD.depth > 0) {
                val td = layer.threeD.depth * 1.35f + 12f
                padL += td; padR += td; padT += td; padB += td
            }
            if (layer.reflection.enabled) {
                val stretchFactor = layer.reflection.stretch.coerceIn(10, 300) / 100f
                padB = max(padB, layer.height * stretchFactor + max(0f, layer.reflection.offset) + 32f)
            }
            if (layer.boxPadding.hasPadding()) {
                val bp = layer.boxPadding
                padL += bp.left.coerceAtLeast(0f)
                padR += bp.right.coerceAtLeast(0f)
                padT += bp.top.coerceAtLeast(0f)
                padB += bp.bottom.coerceAtLeast(0f)
            }
            addStroke(layer.stroke)
            addShadow(layer.shadow)
            addGlowAndRim(layer.glow, layer.rimLight)
            addThreeDShadow(layer.threeDShadow, layer.threeD)
        }
        is ShapeLayer -> {
            if (layer.threeD.enabled && layer.threeD.depth > 0) {
                val td = layer.threeD.depth * 1.35f + 12f
                padL += td; padR += td; padT += td; padB += td
            }
            if (layer.boxPadding.hasPadding()) {
                val bp = layer.boxPadding
                padL += bp.left.coerceAtLeast(0f)
                padR += bp.right.coerceAtLeast(0f)
                padT += bp.top.coerceAtLeast(0f)
                padB += bp.bottom.coerceAtLeast(0f)
            }
            addStroke(layer.stroke)
            addShadow(layer.shadow)
            addGlowAndRim(layer.glow, layer.rimLight)
            addThreeDShadow(layer.threeDShadow, layer.threeD)
        }
        is BezierLayer -> {
            addStroke(layer.stroke)
            addShadow(layer.shadow)
        }
        is ArrowLayer -> {
            val ap = max(24f, layer.headSize * 0.6f)
            padL += ap; padR += ap; padT += ap; padB += ap
            addStroke(layer.stroke)
            addShadow(layer.shadow)
        }
        is ImageLayer -> {
            if (layer.threeD.enabled && layer.threeD.depth > 0) {
                val td = layer.threeD.depth * 1.35f + 12f
                padL += td; padR += td; padT += td; padB += td
            }
            if (layer.reflection.enabled) {
                val stretchFactor = layer.reflection.stretch.coerceIn(10, 300) / 100f
                padB = max(padB, layer.height * stretchFactor + max(0f, layer.reflection.offset) + 32f)
            }
            if (layer.blur.enabled && layer.blur.radius > 0) {
                val bp = layer.blur.radius * 1.6f + 8f
                padL = max(padL, bp); padR = max(padR, bp); padT = max(padT, bp); padB = max(padB, bp)
            }
            if (layer.boxPadding.hasPadding()) {
                val bp = layer.boxPadding
                padL += bp.left.coerceAtLeast(0f)
                padR += bp.right.coerceAtLeast(0f)
                padT += bp.top.coerceAtLeast(0f)
                padB += bp.bottom.coerceAtLeast(0f)
            }
            addStroke(layer.stroke)
            addShadow(layer.shadow)
            addGlowAndRim(layer.glow, layer.rimLight)
            addThreeDShadow(layer.threeDShadow, layer.threeD)
        }
        is DrawingLayer -> Unit
    }
    val rsPad = RealisticShadowEngine.computeShadowPadding(layer)
    if (rsPad > 0f) {
        padL = max(padL, rsPad)
        padT = max(padT, rsPad)
        padR = max(padR, rsPad)
        padB = max(padB, rsPad)
    }
    return floatArrayOf(-hw - padL, -hh - padT, layer.width + padL + padR, layer.height + padT + padB)
}

internal fun PixelLabRenderer.bakeLayerBitmapImpl(
        context: Context,
        norm: CanvasLayer,
        targetMaxDim: Int,
        isInteractivePreview: Boolean
    ): CachedLayerBitmap? {
    val b = computeCachedLayerBounds(norm)
    val worldLeft = b[0]
    val worldTop = b[1]
    val worldW = b[2].coerceAtLeast(1f)
    val worldH = b[3].coerceAtLeast(1f)
    val maxSide = max(worldW, worldH)
    val scale = (targetMaxDim.toFloat() / maxSide).coerceIn(0.25f, 8.0f)
    val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
    val capDim = if (exportDim > 0) 8192 else RenderPools.interactiveLayerCacheMaxDim().coerceAtLeast(1792)
    val bmpW = (worldW * scale).roundToInt().coerceIn(2, capDim)
    val bmpH = (worldH * scale).roundToInt().coerceIn(2, capDim)
    val offBmp = runCatching {
        Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888).also {
            it.setHasMipMap(true)
        }
    }.getOrNull() ?: return null

    var fallbackUsed = false
    val prevFallback = RenderPools.usedAsyncFallback.get()
    val prevDisplayZoom = RenderPools.displayZoomScale.get()
    RenderPools.usedAsyncFallback.set(false)
    RenderPools.displayZoomScale.set(RenderZoomTierMath.quantizeDisplayZoom(max(1f, bmpW.toFloat() / worldW)))
    try {
        val sc = RenderPools.scratch()
        val offCanvas = Canvas(offBmp)
        offCanvas.save()
        offCanvas.scale(bmpW.toFloat() / worldW, bmpH.toFloat() / worldH)
        offCanvas.translate(-worldLeft, -worldTop)
        applyLayerMaskIfNeeded(offCanvas, norm, sc)
        when (norm) {
            is TextLayer -> TextLayerRenderer.renderTextLayer(context, offCanvas, norm, 1f, sc)
            is ShapeLayer -> ShapeAndVectorRenderer.renderShapeLayer(context, offCanvas, norm, 1f, sc)
            is BezierLayer -> ShapeAndVectorRenderer.renderBezierLayer(offCanvas, norm, 1f, sc)
            is ArrowLayer -> ShapeAndVectorRenderer.renderArrowLayer(offCanvas, norm, 1f, sc)
            is DrawingLayer -> ShapeAndVectorRenderer.renderDrawingLayer(offCanvas, norm, 1f, sc)
            is ImageLayer -> ImageLayerRenderer.renderImageLayer(context, offCanvas, norm, 1f, sc, highResDecode = true)
        }
        offCanvas.restore()
        fallbackUsed = RenderPools.usedAsyncFallback.get() == true
    } finally {
        if (prevFallback == null) {
            RenderPools.usedAsyncFallback.remove()
        } else {
            RenderPools.usedAsyncFallback.set(prevFallback)
        }
        if (prevDisplayZoom == null) {
            RenderPools.displayZoomScale.remove()
        } else {
            RenderPools.displayZoomScale.set(prevDisplayZoom)
        }
    }
    return CachedLayerBitmap(norm, offBmp, worldLeft, worldTop, worldW, worldH, isInteractivePreview || fallbackUsed)
}

