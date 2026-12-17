package com.tzerone.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Build
import android.os.Looper
import android.util.LruCache
import com.tzerone.tzphotoedit.engine.GradientCropMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.U2NetpEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.RealisticShadowBlendMode
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.RealisticShadowPreset
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal object RealisticShadowEngine {

    private data class CachedShadowOutput(
        val bitmap: Bitmap,
        val localRect: RectF
    )

    private val shadowResultCache = object : LruCache<String, CachedShadowOutput>(24576) {
        override fun sizeOf(key: String, value: CachedShadowOutput): Int =
            if (value.bitmap.isRecycled) 1 else (value.bitmap.byteCount / 1024).coerceAtLeast(1)
    }

    private val subjectMaskCache = object : LruCache<String, Bitmap>(12288) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            if (value.isRecycled) 1 else (value.byteCount / 1024).coerceAtLeast(1)
    }

    fun clearCache() {
        shadowResultCache.evictAll()
        subjectMaskCache.evictAll()
    }

    fun invalidateSubjectAnalysis(layerId: String? = null) {
        if (layerId == null) {
            subjectMaskCache.evictAll()
        } else {
            // Snapshot keys and remove matching entries cleanly
            val snap = subjectMaskCache.snapshot()
            for (k in snap.keys) {
                if (k.startsWith("$layerId|")) {
                    subjectMaskCache.remove(k)
                }
            }
        }
        shadowResultCache.evictAll()
    }

    fun presetConfig(
        preset: RealisticShadowPreset,
        base: RealisticShadowConfig = RealisticShadowConfig()
    ): RealisticShadowConfig {
        return when (preset) {
            RealisticShadowPreset.SOFT -> base.copy(
                enabled = true,
                preset = RealisticShadowPreset.SOFT,
                intensity = 66,
                softness = 72,
                angleDeg = 135,
                spread = 32,
                elevation = 16,
                contactStrength = 64,
                ambientStrength = 62,
                perspective = 64,
                groundOffset = 0
            )
            RealisticShadowPreset.HARD -> base.copy(
                enabled = true,
                preset = RealisticShadowPreset.HARD,
                intensity = 88,
                softness = 16,
                angleDeg = 142,
                spread = 8,
                elevation = 6,
                contactStrength = 92,
                ambientStrength = 22,
                perspective = 46,
                groundOffset = 0
            )
            RealisticShadowPreset.FLOATING -> base.copy(
                enabled = true,
                preset = RealisticShadowPreset.FLOATING,
                intensity = 58,
                softness = 82,
                angleDeg = 120,
                spread = 28,
                elevation = 54,
                contactStrength = 18,
                ambientStrength = 70,
                perspective = 78,
                groundOffset = 10
            )
            RealisticShadowPreset.CONTACT -> base.copy(
                enabled = true,
                preset = RealisticShadowPreset.CONTACT,
                intensity = 86,
                softness = 26,
                angleDeg = 90,
                spread = 14,
                elevation = 2,
                contactStrength = 96,
                ambientStrength = 38,
                perspective = 84,
                groundOffset = -2
            )
            RealisticShadowPreset.LONG_CAST -> base.copy(
                enabled = true,
                preset = RealisticShadowPreset.LONG_CAST,
                intensity = 76,
                softness = 54,
                angleDeg = 152,
                spread = 24,
                elevation = 10,
                contactStrength = 84,
                ambientStrength = 40,
                perspective = 28,
                groundOffset = 0
            )
            RealisticShadowPreset.STUDIO -> base.copy(
                enabled = true,
                preset = RealisticShadowPreset.STUDIO,
                intensity = 78,
                softness = 46,
                angleDeg = 135,
                spread = 22,
                elevation = 18,
                contactStrength = 82,
                ambientStrength = 48,
                perspective = 58,
                groundOffset = 0
            )
            RealisticShadowPreset.CUSTOM -> base.copy(
                enabled = true,
                preset = RealisticShadowPreset.CUSTOM
            )
        }
    }

    /**
     * Generates deterministic natural studio/outdoor variations for Auto mode's
     * "Generate New Shadow" action.
     */
    fun variationForSeed(seed: Int, base: RealisticShadowConfig): RealisticShadowConfig {
        val h1 = hashUnit(seed, 11)
        val h2 = hashUnit(seed, 29)
        val h3 = hashUnit(seed, 47)
        val h4 = hashUnit(seed, 67)
        val h5 = hashUnit(seed, 89)
        val h6 = hashUnit(seed, 113)

        // Curated natural downward cast directions (bottom-left to bottom-right quadrant)
        val dirAngles = intArrayOf(128, 52, 145, 35, 110, 70, 155, 25, 95)
        val pickedAngle = dirAngles[abs(seed) % dirAngles.size] + ((h1 - 0.5f) * 14f).roundToInt()

        val elevation = (6 + (h2 * 34f).roundToInt()).coerceIn(4, 48)
        val softness = (32 + (h3 * 46f).roundToInt()).coerceIn(24, 82)
        val spread = (12 + (h4 * 32f).roundToInt()).coerceIn(10, 48)
        val intensity = (62 + (h5 * 26f).roundToInt()).coerceIn(58, 90)
        val perspective = (36 + (h6 * 44f).roundToInt()).coerceIn(30, 82)
        val contact = (92 - elevation).coerceIn(38, 92)
        val ambient = (36 + (h3 * 36f).roundToInt()).coerceIn(30, 76)

        return base.copy(
            enabled = true,
            mode = com.tzerone.tzphotoedit.model.RealisticShadowMode.AUTO,
            angleDeg = ((pickedAngle % 360) + 360) % 360,
            elevation = elevation,
            softness = softness,
            spread = spread,
            intensity = intensity,
            perspective = perspective,
            contactStrength = contact,
            ambientStrength = ambient,
            groundOffset = 0,
            variationSeed = seed
        )
    }

    private fun hashUnit(seed: Int, salt: Int): Float {
        var h = (seed * 73856093) xor (salt * 19349663)
        h = (h xor (h ushr 13)) * 1274126177
        val u = (h xor (h ushr 16)).toLong() and 0xFFFFFFFFL
        return u.toFloat() / 4294967296f
    }

    fun realisticConfigOf(layer: CanvasLayer): RealisticShadowConfig? = when (layer) {
        is ImageLayer -> layer.realisticShadow
        is TextLayer -> layer.realisticShadow
        is ShapeLayer -> layer.realisticShadow
        else -> null
    }

    /**
     * Computes conservative extra local canvas padding around `(0,0)` so cached layer surfaces
     * and exports never clip cast/ambient shadows.
     */
    fun computeShadowPadding(layer: CanvasLayer): Float {
        val rs = realisticConfigOf(layer) ?: return 0f
        if (!rs.enabled) return 0f
        val maxDim = max(layer.width, layer.height).coerceAtLeast(32f)
        val elevFrac = rs.elevation.coerceIn(0, 100) / 100f
        val castReach = maxDim * (0.28f + (1f - rs.perspective / 100f) * 0.45f + elevFrac * 0.48f)
        val blurMargin = maxDim * (0.14f + (rs.softness + rs.spread) / 200f * 0.36f)
        val offsetMargin = abs(rs.groundOffset) / 100f * layer.height
        return (castReach + blurMargin + offsetMargin).coerceIn(36f, maxDim * 1.45f)
    }

    fun drawShadowBehindLayer(
        context: Context,
        canvas: Canvas,
        layer: CanvasLayer,
        alphaFactor: Float,
        @Suppress("UNUSED_PARAMETER") sc: RenderScratch
    ) {
        val rs = realisticConfigOf(layer) ?: return
        if (!rs.enabled || rs.intensity <= 0) return
        val effectiveAlpha = (rs.intensity.coerceIn(0, 100) / 100f) * alphaFactor.coerceIn(0f, 1f)
        if (effectiveAlpha <= 0.005f) return

        val dragMode = RenderCacheManager.isInteractiveDrag
        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val resTier = when {
            exportDim > 0 -> 2
            dragMode -> 0
            else -> 1
        }
        val targetWorkDim = when (resTier) {
            0 -> 200
            2 -> 560
            else -> 380
        }

        val layerKey = buildLayerVisualKey(layer)
        val cfgKey = buildConfigKey(rs, resTier)
        val fullKey = "$layerKey|$cfgKey"

        var cached = shadowResultCache.get(fullKey)?.takeIf { !it.bitmap.isRecycled }
        if (cached == null && resTier == 1) {
            // Try fallback drag cache first while full quality renders asynchronously if needed
            val dragKey = "$layerKey|${buildConfigKey(rs, 0)}"
            cached = shadowResultCache.get(dragKey)?.takeIf { !it.bitmap.isRecycled }
        }

        val isMainThread = Looper.myLooper() == Looper.getMainLooper()
        if (cached == null || (shadowResultCache.get(fullKey) == null && resTier != 0)) {
            if (isMainThread && resTier == 1 && !dragMode) {
                // Compute immediately at fast proxy if nothing exists yet, and upgrade async if needed
                if (cached == null) {
                    cached = computeShadowBitmap(context, layer, rs, 200, allowBlockingU2Net = false)
                    if (cached != null) {
                        shadowResultCache.put("$layerKey|${buildConfigKey(rs, 0)}", cached)
                    }
                }
                RenderCacheManager.submitAsyncTask("rshadow_hq_${layer.id}_${rs.analysisEpoch}_${cfgKey.hashCode()}") {
                    val hq = computeShadowBitmap(context, layer, rs, targetWorkDim, allowBlockingU2Net = true)
                    if (hq != null) {
                        shadowResultCache.put(fullKey, hq)
                    }
                }
            } else {
                val built = computeShadowBitmap(
                    context = context,
                    layer = layer,
                    rs = rs,
                    workMaxDim = targetWorkDim,
                    allowBlockingU2Net = !isMainThread
                )
                if (built != null) {
                    shadowResultCache.put(fullKey, built)
                    cached = built
                }
            }
        }

        val output = cached ?: return
        if (output.bitmap.isRecycled) return

        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (alphaFactor.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
            applyBlendMode(this, rs.blendMode)
        }
        canvas.drawBitmap(output.bitmap, null, output.localRect, drawPaint)
    }

    private fun applyBlendMode(paint: Paint, mode: RealisticShadowBlendMode) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            paint.blendMode = when (mode) {
                RealisticShadowBlendMode.MULTIPLY -> BlendMode.MULTIPLY
                RealisticShadowBlendMode.NORMAL -> BlendMode.SRC_OVER
                RealisticShadowBlendMode.DARKEN -> BlendMode.DARKEN
                RealisticShadowBlendMode.SOFT_LIGHT -> BlendMode.SOFT_LIGHT
                RealisticShadowBlendMode.OVERLAY -> BlendMode.OVERLAY
            }
        } else {
            paint.xfermode = when (mode) {
                RealisticShadowBlendMode.MULTIPLY -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                RealisticShadowBlendMode.DARKEN -> PorterDuffXfermode(PorterDuff.Mode.DARKEN)
                RealisticShadowBlendMode.OVERLAY -> PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
                RealisticShadowBlendMode.SOFT_LIGHT,
                RealisticShadowBlendMode.NORMAL -> null
            }
        }
    }

    private fun computeShadowBitmap(
        context: Context,
        layer: CanvasLayer,
        rs: RealisticShadowConfig,
        workMaxDim: Int,
        allowBlockingU2Net: Boolean
    ): CachedShadowOutput? {
        val lw = layer.width.coerceAtLeast(8f)
        val lh = layer.height.coerceAtLeast(8f)

        // Expanded working canvas around layer (-lw/2 .. +lw/2, -lh/2 .. +lh/2)
        val pad = computeShadowPadding(layer)
        val worldW = lw + pad * 2f
        val worldH = lh + pad * 2f
        val scale = min(1f, workMaxDim.toFloat() / max(worldW, worldH)).coerceAtLeast(0.05f)
        val texW = (worldW * scale).roundToInt().coerceIn(32, workMaxDim)
        val texH = (worldH * scale).roundToInt().coerceIn(32, workMaxDim)

        // 1. Render upright subject alpha + RGB inside expanded FBO space
        val srcResult = renderSubjectInExpandedSpace(context, layer, rs, texW, texH, pad, worldW, worldH, allowBlockingU2Net)
            ?: return null
        val subjectBmp = srcResult.first
        val autoTintRgb = srcResult.second

        val tintColor = if (rs.autoTint) autoTintRgb else rs.color
        val tr = Color.red(tintColor) / 255f
        val tg = Color.green(tintColor) / 255f
        val tb = Color.blue(tintColor) / 255f

        val subjectPxW = (lw / worldW) * texW
        val subjectPxH = (lh / worldH) * texH
        val baseTopPx = (pad / worldH) * texH

        // Find tight subject bounds inside subjectBmp
        val px = IntArray(texW * texH)
        subjectBmp.getPixels(px, 0, texW, 0, 0, texW, texH)
        var minY = texH
        var maxY = -1
        var minX = texW
        var maxX = -1
        for (y in 0 until texH) {
            val rowOff = y * texW
            for (x in 0 until texW) {
                val a = (px[rowOff + x] ushr 24) and 0xFF
                if (a > 24) {
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                }
            }
        }
        if (maxY < minY || maxX < minX) {
            if (!subjectBmp.isRecycled) subjectBmp.recycle()
            return null
        }

        val objH = (maxY - minY + 1).coerceAtLeast(4)
        val objW = (maxX - minX + 1).coerceAtLeast(4)

        // Ground-line offset
        val groundOffsetNorm = (rs.groundOffset.coerceIn(-50, 50) / 100f) * (subjectPxH / texH.toFloat())
        val groundV = ((maxY.toFloat() / texH.toFloat()) + groundOffsetNorm).coerceIn(0.08f, 0.94f)

        // Build grounded multi-span Contact silhouette mask (detects separated feet/limbs/glyphs!)
        val contactMaskBmp = buildContactSpanBitmap(px, texW, texH, minY, maxY, minX, maxX, rs.groundOffset, subjectPxH)

        // Geometry & light-vector math
        // angleDeg: shadow cast direction (where the shadow falls toward, matching editor convention)
        val rad = Math.toRadians(rs.angleDeg.toDouble())
        val dirX = cos(rad).toFloat()
        val dirY = sin(rad).toFloat()

        val elevNorm = rs.elevation.coerceIn(0, 100) / 100f
        val perspNorm = rs.perspective.coerceIn(0, 100) / 100f
        val softNorm = rs.softness.coerceIn(0, 100) / 100f
        val spreadNorm = rs.spread.coerceIn(0, 100) / 100f
        val intenNorm = rs.intensity.coerceIn(0, 100) / 100f

        // Shear & flatten for GPU projection shader
        val shearX = dirX * (0.25f + (1f - perspNorm) * 0.95f)
        val flattenY = (0.18f + (1f - perspNorm) * 0.62f + abs(dirY) * 0.22f).coerceIn(0.16f, 1.15f)
        val perspTaper = 0.08f + (1f - perspNorm) * 0.28f
        val spreadScale = 0.92f + spreadNorm * 0.36f
        val shiftU = dirX * (0.015f + elevNorm * 0.14f)
        val shiftV = (dirY * (0.015f + elevNorm * 0.14f)) + elevNorm * 0.12f

        val minBlurPx = (1.0f + elevNorm * 5.0f + softNorm * 2.8f).coerceIn(0.8f, 12f)
        val maxBlurPx = (4.0f + softNorm * 24.0f + spreadNorm * 10.0f + elevNorm * 14.0f).coerceIn(minBlurPx + 1f, 38f)
        val castSpanV = ((objH.toFloat() / texH.toFloat()) * flattenY).coerceIn(0.12f, 0.85f)

        val castAlpha = (intenNorm * (0.68f - elevNorm * 0.16f)).coerceIn(0.05f, 0.92f)
        val contactAlpha = (intenNorm * (rs.contactStrength.coerceIn(0, 100) / 100f) * (1f - elevNorm * 0.72f)).coerceIn(0f, 0.98f)
        val ambientAlpha = (intenNorm * (rs.ambientStrength.coerceIn(0, 100) / 100f) * 0.56f).coerceIn(0f, 0.78f)

        // Execute GPUImage pipelines via GpuOffscreenProcessor
        val castFilter = GPUImageShadowPipelineBuilder.buildCastShadowPipeline(
            shearX = shearX,
            flattenY = flattenY,
            perspectiveTaper = perspTaper,
            groundV = groundV,
            spreadScale = spreadScale,
            shiftU = shiftU,
            shiftV = shiftV,
            minBlurPx = minBlurPx,
            maxBlurPx = maxBlurPx,
            castSpanV = castSpanV,
            tintR = tr,
            tintG = tg,
            tintB = tb,
            opacity = castAlpha
        )
        val gpuCastBmp = GpuOffscreenProcessor.runFilter(subjectBmp, castFilter)

        val gpuAmbientBmp = if (ambientAlpha > 0.015f) {
            val ambBlur1 = (1.6f + softNorm * 2.2f + spreadNorm * 1.4f).coerceIn(1.0f, 5.2f)
            val ambBlur2 = (2.0f + elevNorm * 2.2f + softNorm * 1.8f).coerceIn(1.2f, 5.8f)
            val ambFilter = GPUImageShadowPipelineBuilder.buildAmbientHaloPipeline(
                blurSize1 = ambBlur1,
                blurSize2 = ambBlur2,
                tintR = tr * 0.85f,
                tintG = tg * 0.85f,
                tintB = tb * 0.85f,
                opacity = ambientAlpha
            )
            GpuOffscreenProcessor.runFilter(contactMaskBmp, ambFilter)
        } else null

        val gpuContactBmp = if (contactAlpha > 0.02f) {
            val cBlur = (0.45f + softNorm * 0.85f).coerceIn(0.35f, 1.8f)
            val conFilter = GPUImageShadowPipelineBuilder.buildContactShadowPipeline(
                blurSize = cBlur,
                tintR = tr * 0.45f,
                tintG = tg * 0.45f,
                tintB = tb * 0.45f,
                opacity = contactAlpha
            )
            GpuOffscreenProcessor.runFilter(contactMaskBmp, conFilter)
        } else null

        if (!subjectBmp.isRecycled) subjectBmp.recycle()
        if (!contactMaskBmp.isRecycled) contactMaskBmp.recycle()

        val finalBmp = Bitmap.createBitmap(texW, texH, Bitmap.Config.ARGB_8888)
        val compCanvas = Canvas(finalBmp)
        val compPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        gpuAmbientBmp?.let {
            if (!it.isRecycled) {
                compCanvas.drawBitmap(it, 0f, 0f, compPaint)
                it.recycle()
            }
        }
        gpuCastBmp?.let {
            if (!it.isRecycled) {
                compCanvas.drawBitmap(it, 0f, 0f, compPaint)
                it.recycle()
            }
        }
        gpuContactBmp?.let {
            if (!it.isRecycled) {
                compCanvas.drawBitmap(it, 0f, 0f, compPaint)
                it.recycle()
            }
        }

        val localRect = RectF(-lw * 0.5f - pad, -lh * 0.5f - pad, lw * 0.5f + pad, lh * 0.5f + pad)
        return CachedShadowOutput(finalBmp, localRect)
    }

    /**
     * Extracts column-by-column lowest grounded contact spans so objects with multiple feet,
     * table legs, or individual text letters cast separate tight contact cores with clean gaps.
     */
    private fun buildContactSpanBitmap(
        px: IntArray,
        w: Int,
        h: Int,
        minY: Int,
        maxY: Int,
        minX: Int,
        maxX: Int,
        groundOffsetPct: Int,
        subjectPxH: Float
    ): Bitmap {
        val objH = (maxY - minY + 1).coerceAtLeast(4)
        val bandH = max(2, (objH * 0.085f).roundToInt()).coerceAtMost(max(3, h / 12))
        val contactPixels = IntArray(w * h)
        val yShift = ((groundOffsetPct.coerceIn(-50, 50) / 100f) * subjectPxH).roundToInt()
        val floorTargetY = (maxY + yShift).coerceIn(1, h - 2)
        val groundTolerance = max(2, (objH * 0.14f).roundToInt())

        for (x in minX..maxX) {
            var lowestColumnY = -1
            for (y in maxY downTo minY) {
                val a = (px[y * w + x] ushr 24) and 0xFF
                if (a > 36) {
                    lowestColumnY = y
                    break
                }
            }
            if (lowestColumnY >= 0 && (maxY - lowestColumnY) <= groundTolerance) {
                // This column is grounded near the floor plane — emit tight elliptical contact core
                val spanCenterY = (lowestColumnY + yShift).coerceIn(1, h - 2)
                val halfThickY = max(1, bandH / 2)
                for (dy in -halfThickY..halfThickY) {
                    val py = (spanCenterY + dy).coerceIn(0, h - 1)
                    val vFall = 1f - (abs(dy).toFloat() / (halfThickY + 1f))
                    val alpha = (vFall * vFall * 255f).roundToInt().coerceIn(0, 255)
                    val idx = py * w + x
                    val prevA = (contactPixels[idx] ushr 24) and 0xFF
                    if (alpha > prevA) {
                        contactPixels[idx] = (alpha shl 24)
                    }
                }
            } else if (lowestColumnY >= 0 && x in (minX + 1) until maxX) {
                // Soft faint floor projection directly at floorTargetY for elevated overhangs
                val idx = floorTargetY * w + x
                val prevA = (contactPixels[idx] ushr 24) and 0xFF
                if (36 > prevA) contactPixels[idx] = (36 shl 24)
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(contactPixels, 0, w, 0, 0, w, h)
        }
    }

    private fun renderSubjectInExpandedSpace(
        context: Context,
        layer: CanvasLayer,
        rs: RealisticShadowConfig,
        texW: Int,
        texH: Int,
        pad: Float,
        worldW: Float,
        worldH: Float,
        allowBlockingU2Net: Boolean
    ): Pair<Bitmap, Int>? {
        val lw = layer.width.coerceAtLeast(8f)
        val lh = layer.height.coerceAtLeast(8f)

        val bmp = Bitmap.createBitmap(texW, texH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(texW.toFloat() / worldW, texH.toFloat() / worldH)
        c.translate(lw * 0.5f + pad, lh * 0.5f + pad)

        // Render foreground without shadow recursion!
        val stripped = stripShadowsForSilhouette(layer)
        val sc = RenderPools.scratch()
        var dominantColor = Color.parseColor("#1E293B")

        val prevSuppress = com.tzerone.tzphotoedit.engine.GradientCropPreviewSession.suppressPreviewOverlay.get()
        com.tzerone.tzphotoedit.engine.GradientCropPreviewSession.suppressPreviewOverlay.set(true)
        try {
            when (stripped) {
                is TextLayer -> {
                    TextLayerRenderer.renderTextLayer(context, c, stripped, 1f, sc)
                    dominantColor = RenderPools.deriveAutoShadowColor(stripped.effectiveFillColor())
                }
                is ShapeLayer -> {
                    ShapeAndVectorRenderer.renderShapeLayer(context, c, stripped, 1f, sc)
                    dominantColor = RenderPools.deriveAutoShadowColor(stripped.effectiveFillColor())
                }
                is ImageLayer -> {
                    val srcBmp = RenderPools.loadBitmap(context, stripped.uriString)
                    ImageLayerRenderer.renderImageLayer(context, c, stripped, 1f, sc, overrideBitmap = null)
                    if (srcBmp != null && !srcBmp.isRecycled) {
                        dominantColor = RenderPools.deriveAutoShadowColor(RenderPools.getOrSampleDominantColor(srcBmp))
                        // Check if image is opaque (no existing PNG cutout transparency)
                        if (!stripped.removeColorEnabled && !stripped.circularCrop && !stripped.maskEnabled && !stripped.shapeMask.enabled) {
                            applySubjectCutoutIfOpaque(
                                context = context,
                                layer = stripped,
                                rs = rs,
                                expandedBmp = bmp,
                                srcBmp = srcBmp,
                                texW = texW,
                                texH = texH,
                                pad = pad,
                                worldW = worldW,
                                worldH = worldH,
                                lw = lw,
                                lh = lh,
                                allowBlockingU2Net = allowBlockingU2Net
                            )
                        }
                    }
                }
                else -> {
                    bmp.recycle()
                    return null
                }
            }
        } finally {
            com.tzerone.tzphotoedit.engine.GradientCropPreviewSession.suppressPreviewOverlay.set(prevSuppress)
        }
        return bmp to dominantColor
    }

    private fun applySubjectCutoutIfOpaque(
        context: Context,
        layer: ImageLayer,
        rs: RealisticShadowConfig,
        expandedBmp: Bitmap,
        srcBmp: Bitmap,
        texW: Int,
        texH: Int,
        pad: Float,
        worldW: Float,
        worldH: Float,
        lw: Float,
        lh: Float,
        allowBlockingU2Net: Boolean
    ) {
        if (hasMeaningfulTransparency(srcBmp)) return

        val u2Key = "${layer.id}|${layer.uriString.hashCode()}|${rs.analysisEpoch}"
        var maskBmp = subjectMaskCache.get(u2Key)?.takeIf { !it.isRecycled }
        if (maskBmp == null) {
            if (allowBlockingU2Net) {
                val maskBytes = U2NetpEngine.segmentSubjectMask(context, srcBmp)
                maskBmp = if (maskBytes != null && maskBytes.size == srcBmp.width * srcBmp.height) {
                    alphaBytesToBitmap(maskBytes, srcBmp.width, srcBmp.height)
                } else {
                    buildBorderContrastFallbackMask(srcBmp)
                }
                if (maskBmp != null) {
                    subjectMaskCache.put(u2Key, maskBmp)
                }
            } else {
                // Async U2NETP extraction off main thread; use immediate fast border contrast proxy for instant response
                RenderCacheManager.submitAsyncTask("rshadow_u2_$u2Key") {
                    val maskBytes = U2NetpEngine.segmentSubjectMask(context, srcBmp)
                    if (maskBytes != null && maskBytes.size == srcBmp.width * srcBmp.height) {
                        val m = alphaBytesToBitmap(maskBytes, srcBmp.width, srcBmp.height)
                        subjectMaskCache.put(u2Key, m)
                        shadowResultCache.evictAll()
                    }
                }
                maskBmp = buildBorderContrastFallbackMask(srcBmp)
            }
        }
        val cut = maskBmp ?: return
        if (cut.isRecycled) return

        val c = Canvas(expandedBmp)
        c.scale(texW.toFloat() / worldW, texH.toFloat() / worldH)
        c.translate(lw * 0.5f + pad, lh * 0.5f + pad)
        if (layer.flipH || layer.flipV) {
            c.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)
        }
        val dst = RectF(-lw * 0.5f, -lh * 0.5f, lw * 0.5f, lh * 0.5f)
        val dstIn = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        c.drawBitmap(cut, null, dst, dstIn)
    }

    private fun hasMeaningfulTransparency(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        var transparentCount = 0
        val samples = 64
        val stepX = max(1, w / 8)
        val stepY = max(1, h / 8)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                if (Color.alpha(bmp.getPixel(x, y)) < 225) {
                    transparentCount++
                    if (transparentCount >= 2) return true
                }
                x += stepX
            }
            y += stepY
        }
        return transparentCount * 100 / max(1, samples) >= 3
    }

    private fun alphaBytesToBitmap(alpha: ByteArray, w: Int, h: Int): Bitmap {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val a = alpha[i].toInt() and 0xFF
            pixels[i] = (a shl 24) or 0x00FFFFFF
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun buildBorderContrastFallbackMask(src: Bitmap): Bitmap {
        val w = min(128, src.width).coerceAtLeast(8)
        val h = min(128, src.height).coerceAtLeast(8)
        val scaled = Bitmap.createScaledBitmap(src, w, h, true)
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        if (scaled !== src) scaled.recycle()

        // Average border color
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        var bCount = 0L
        for (x in 0 until w) {
            val top = px[x]
            val bot = px[(h - 1) * w + x]
            rSum += Color.red(top) + Color.red(bot)
            gSum += Color.green(top) + Color.green(bot)
            bSum += Color.blue(top) + Color.blue(bot)
            bCount += 2
        }
        val bgR = (rSum / max(1L, bCount)).toFloat()
        val bgG = (gSum / max(1L, bCount)).toFloat()
        val bgB = (bSum / max(1L, bCount)).toFloat()

        val out = IntArray(w * h)
        for (y in 0 until h) {
            val ny = (y / h.toFloat() - 0.5f) * 2f
            for (x in 0 until w) {
                val nx = (x / w.toFloat() - 0.5f) * 2f
                val centerBias = (1f - 0.5f * (nx * nx + ny * ny)).coerceIn(0.15f, 1f)
                val c = px[y * w + x]
                val dr = Color.red(c) - bgR
                val dg = Color.green(c) - bgG
                val db = Color.blue(c) - bgB
                val dist = kotlin.math.sqrt(dr * dr + dg * dg + db * db)
                val alpha01 = (((dist - 22f) / 48f) * centerBias).coerceIn(0f, 1f)
                val aByte = (alpha01 * 255f).roundToInt().coerceIn(0, 255)
                out[y * w + x] = (aByte shl 24) or 0x00FFFFFF
            }
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(out, 0, w, 0, 0, w, h)
        }
    }

    private fun stripShadowsForSilhouette(layer: CanvasLayer): CanvasLayer = when (layer) {
        is TextLayer -> layer.copy(
            realisticShadow = layer.realisticShadow.copy(enabled = false),
            shadow = layer.shadow.copy(enabled = false),
            threeD = layer.threeD.copy(enabled = false),
            threeDShadow = layer.threeDShadow.copy(enabled = false),
            reflection = layer.reflection.copy(enabled = false)
        )
        is ShapeLayer -> layer.copy(
            realisticShadow = layer.realisticShadow.copy(enabled = false),
            shadow = layer.shadow.copy(enabled = false),
            threeD = layer.threeD.copy(enabled = false),
            threeDShadow = layer.threeDShadow.copy(enabled = false)
        )
        is ImageLayer -> layer.copy(
            realisticShadow = layer.realisticShadow.copy(enabled = false),
            shadow = layer.shadow.copy(enabled = false),
            threeD = layer.threeD.copy(enabled = false),
            threeDShadow = layer.threeDShadow.copy(enabled = false),
            reflection = layer.reflection.copy(enabled = false)
        )
        else -> layer
    }

    private fun buildLayerVisualKey(layer: CanvasLayer): String = when (layer) {
        is TextLayer -> "T|${layer.id}|${layer.text.hashCode()}|${layer.fontName}|${layer.fontSize.toInt()}|${layer.width.toInt()}x${layer.height.toInt()}|${layer.bold}|${layer.italic}|${layer.curve}|${layer.stroke.enabled}:${layer.stroke.width.toInt()}|${GradientCropMath.cacheKey(layer.gradientCrop, 64, 64).hashCode()}|${layer.gradientCrop.enabled}"
        is ShapeLayer -> "S|${layer.id}|${layer.shapeLabel.name}|${layer.width.toInt()}x${layer.height.toInt()}|${layer.cornerRadius}|${layer.stroke.enabled}:${layer.stroke.width.toInt()}|${GradientCropMath.cacheKey(layer.gradientCrop, 64, 64).hashCode()}|${layer.gradientCrop.enabled}"
        is ImageLayer -> "I|${layer.id}|${layer.uriString.hashCode()}|${layer.width.toInt()}x${layer.height.toInt()}|${layer.flipH}|${layer.flipV}|${layer.circularCrop}|${layer.removeColorEnabled}|${layer.eraserStrokes.size}|${layer.shapeMask.enabled}|${layer.maskEnabled}|${GradientCropMath.cacheKey(layer.gradientCrop, 64, 64).hashCode()}|${layer.gradientCrop.enabled}"
        else -> layer.id
    }

    private fun buildConfigKey(rs: RealisticShadowConfig, tier: Int): String =
        "$tier|${rs.mode.ordinal}|${rs.intensity}|${rs.softness}|${rs.angleDeg}|${rs.spread}|${rs.elevation}|${rs.contactStrength}|${rs.ambientStrength}|${rs.perspective}|${rs.groundOffset}|${rs.autoTint}|${rs.color}|${rs.blendMode.ordinal}|${rs.analysisEpoch}"
}
