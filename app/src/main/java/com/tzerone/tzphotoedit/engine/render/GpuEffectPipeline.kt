package com.tzerone.tzphotoedit.engine.render

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.media.Image
import android.media.ImageReader
import android.os.Build
import androidx.annotation.RequiresApi
import com.tzerone.tzphotoedit.filters.BlurEdgeMode
import com.tzerone.tzphotoedit.filters.TransferFunc
import com.tzerone.tzphotoedit.model.BlurConfig
import com.tzerone.tzphotoedit.model.BlurMode
import com.tzerone.tzphotoedit.model.ColorGradingConfig
import jp.co.cyberagent.android.gpuimage.filter.GPUImageBoxBlurFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageBrightnessFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageColorGradingFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageContrastFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageDetailGrainFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageFilterGroup
import jp.co.cyberagent.android.gpuimage.filter.GPUImageHueFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageLensBokehFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageLinearGaussianBlurFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageMultiChromaKeyFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageRadialBlurFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageSaturationFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageSharpenFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageStrengthMixFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageZoomBlurFilter
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Runtime-branched GPU effect pipeline:
 * - Android 13+ (API 33+): uses RenderEffect + AGSL RuntimeShader rendered on HardwareRenderer / RenderNode.
 * - Android 7-12L (API 24-32) & fallback: uses GpuOffscreenProcessor OpenGL ES 2.0 shaders.
 * Zero CPU pixel loops; all outputs are pooled through BitmapPool.
 */
internal object GpuEffectPipeline {

    fun supportsAgslRenderEffect(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun releaseHardwareResources() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Api33Bridge.release()
        }
    }

    /**
     * Runs multi-color chroma key on GPU (AGSL RuntimeShader on API 33+, GLES2 on API <= 32).
     * Returns null if GPU acceleration cannot handle dimensions/format cleanly.
     */
    fun runChromaKey(
        src: Bitmap,
        targetColors: IntArray,
        tolerancePct: Int,
        smoothEdgesPct: Int
    ): Bitmap? {
        if (src.isRecycled || src.width < 2 || src.height < 2 || targetColors.isEmpty()) return null
        val hwCap = GpuOffscreenProcessor.maxTextureSize()
        if (max(src.width, src.height) > hwCap) return null

        return PerfTrace.section("GPU.ChromaKey") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Api33Bridge.runChromaKey(src, targetColors, tolerancePct, smoothEdgesPct)?.let { return@section it }
            }
            val filter = GPUImageMultiChromaKeyFilter().apply {
                setParamsArray(targetColors, tolerancePct, smoothEdgesPct)
            }
            GpuOffscreenProcessor.runFilter(src, filter)
        }
    }

    /**
     * Runs GPU blur + optional intensity mix directly on GPU (eliminates CPU blendPixelArrays).
     */
    fun runBlur(
        src: Bitmap,
        config: BlurConfig,
        effRadius: Int,
        strength: Float
    ): Bitmap? {
        if (src.isRecycled || src.width < 4 || src.height < 4) return null
        val w = src.width
        val h = src.height
        val hwCap = GpuOffscreenProcessor.maxTextureSize()
        if (max(w, h) > hwCap) return null

        return PerfTrace.section("GPU.Blur.${config.mode.name}") {
            // On API 33+, RenderEffect.createBlurEffect handles arbitrarily large radii natively in hardware
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (config.mode == BlurMode.GAUSSIAN || config.mode == BlurMode.NORMAL || config.mode == BlurMode.BOX)
            ) {
                Api33Bridge.runBlur(src, config.mode, effRadius, strength)?.let { return@section it }
            }

            val safeRadius = config.radius.coerceIn(0, 120)
            // If radius exceeds single-pass GLES2 kernel range, downsample cleanly -> GPU blur -> upsample
            val downDiv = when (config.mode) {
                BlurMode.GAUSSIAN -> if (effRadius > 36) ((effRadius / 32f).coerceIn(1.5f, 4f)) else 1f
                BlurMode.NORMAL -> if (effRadius > 32) ((effRadius / 28f).coerceIn(1.5f, 4f)) else 1f
                BlurMode.BOX -> if (effRadius > 28) ((effRadius / 24f).coerceIn(1.5f, 4f)) else 1f
                else -> 1f
            }
            val scaledEffRad = (effRadius / downDiv).coerceAtLeast(1f)
            val gpuFilter: GPUImageFilter? = when (config.mode) {
                BlurMode.GAUSSIAN -> {
                    val passSize = (scaledEffRad / 3.8f).coerceIn(0.45f, 3.2f)
                    val passes = when {
                        scaledEffRad > 24 -> 5
                        scaledEffRad > 16 -> 4
                        scaledEffRad > 9 -> 3
                        else -> 2
                    }
                    GPUImageFilterGroup(List(passes) {
                        GPUImageLinearGaussianBlurFilter(passSize).apply {
                            setEdgeMode(BlurEdgeMode.Clamp.shaderMode)
                            setTransferMode(TransferFunc.SRGB.shaderMode)
                        }
                    })
                }
                BlurMode.NORMAL -> {
                    val passSize = (scaledEffRad / 3.4f).coerceIn(0.4f, 2.8f)
                    val passes = if (scaledEffRad > 18) 3 else 2
                    GPUImageFilterGroup(List(passes) {
                        GPUImageLinearGaussianBlurFilter(passSize).apply {
                            setEdgeMode(BlurEdgeMode.Clamp.shaderMode)
                            setTransferMode(TransferFunc.SRGB.shaderMode)
                        }
                    })
                }
                BlurMode.BOX -> GPUImageBoxBlurFilter((scaledEffRad / 2.6f).coerceIn(0.4f, 2.8f))
                BlurMode.LENS -> GPUImageLensBokehFilter(
                    max(1.5f, (effRadius * 0.72f).coerceAtMost(24f)),
                    1.6f * strength,
                    0.55f
                )
                BlurMode.RADIAL -> GPUImageRadialBlurFilter(
                    PointF(config.centerX.coerceIn(0.05f, 0.95f), config.centerY.coerceIn(0.05f, 0.95f)),
                    ((safeRadius / 100f) * strength * 0.52f).coerceIn(0.02f, 0.48f)
                )
                BlurMode.ZOOM -> GPUImageZoomBlurFilter(
                    PointF(config.centerX.coerceIn(0.05f, 0.95f), config.centerY.coerceIn(0.05f, 0.95f)),
                    ((safeRadius / 100f) * strength * 4.5f).coerceIn(0.15f, 4.5f)
                )
            }
            if (gpuFilter == null) return@section null

            val workIn = if (downDiv > 1.05f) {
                val dw = max(4, (w / downDiv).toInt())
                val dh = max(4, (h / downDiv).toInt())
                Bitmap.createScaledBitmap(src, dw, dh, true)
            } else {
                src
            }
            val rawBlurred = GpuOffscreenProcessor.runFilter(workIn, gpuFilter)
            if (workIn !== src && !workIn.isRecycled) workIn.recycle()
            if (rawBlurred == null || rawBlurred.isRecycled) return@section null
            val blurred = if (downDiv > 1.05f && (rawBlurred.width != w || rawBlurred.height != h)) {
                Bitmap.createScaledBitmap(rawBlurred, w, h, true).also {
                    if (it !== rawBlurred && !rawBlurred.isRecycled) BitmapPool.release(rawBlurred)
                }
            } else {
                rawBlurred
            }
            val needsGpuStrengthMix = strength < 0.99f &&
                (config.mode == BlurMode.NORMAL || config.mode == BlurMode.GAUSSIAN || config.mode == BlurMode.BOX)
            if (!needsGpuStrengthMix) {
                return@section blurred
            }
            val mixFilter = GPUImageStrengthMixFilter(strength.coerceIn(0f, 1f)).apply {
                setBitmap(blurred)
            }
            val mixed = GpuOffscreenProcessor.runFilter(src, mixFilter)
            if (mixed != null && !mixed.isRecycled) {
                if (mixed !== blurred && !blurred.isRecycled) BitmapPool.release(blurred)
                mixed
            } else {
                blurred
            }
        }
    }

    fun runColorAdjustments(
        src: Bitmap,
        brightness: Int,
        contrast: Int,
        saturation: Int,
        hue: Int,
        sharpen: Float = 0f
    ): Bitmap? {
        if (src.isRecycled || src.width < 2 || src.height < 2) return null
        val hwCap = GpuOffscreenProcessor.maxTextureSize()
        if (max(src.width, src.height) > hwCap) return null
        return PerfTrace.section("GPU.ColorAdj") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && sharpen <= 0.001f) {
                Api33Bridge.runColorAdjustments(src, brightness, contrast, saturation, hue)?.let { return@section it }
            }
            val filters = ArrayList<GPUImageFilter>(5)
            if (brightness != 0) {
                filters.add(GPUImageBrightnessFilter((brightness.coerceIn(-100, 100) / 100f) * 0.42f))
            }
            if (contrast != 0) {
                filters.add(GPUImageContrastFilter((1f + contrast.coerceIn(-100, 100) / 100f).coerceIn(0.25f, 2.5f)))
            }
            if (saturation != 0) {
                filters.add(GPUImageSaturationFilter((1f + saturation.coerceIn(-100, 100) / 100f).coerceIn(0f, 3f)))
            }
            if (hue != 0) {
                filters.add(GPUImageHueFilter(hue.toFloat()))
            }
            if (sharpen > 0.001f) {
                filters.add(GPUImageSharpenFilter(sharpen.coerceIn(0f, 2f)))
            }
            if (filters.isEmpty()) return@section src
            val root: GPUImageFilter = if (filters.size == 1) filters[0] else GPUImageFilterGroup(filters)
            GpuOffscreenProcessor.runFilter(src, root)
        }
    }

    fun runColorGrading(
        src: Bitmap,
        c: ColorGradingConfig,
        shTint: FloatArray,
        mdTint: FloatArray,
        hiTint: FloatArray
    ): Bitmap? {
        if (src.isRecycled || src.width < 2 || src.height < 2) return null
        val hwCap = GpuOffscreenProcessor.maxTextureSize()
        if (max(src.width, src.height) > hwCap) return null
        return PerfTrace.section("GPU.ColorGrading") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Api33Bridge.runColorGrading(src, c, shTint, mdTint, hiTint)?.let { return@section it }
            }
            val gpuFilter = GPUImageColorGradingFilter().apply {
                setParams(
                    c.temperature.coerceIn(-100, 100) / 100f,
                    c.tint.coerceIn(-100, 100) / 100f,
                    c.vibrance.coerceIn(-100, 100) / 100f,
                    shTint,
                    mdTint,
                    hiTint,
                    c.blending.coerceIn(0, 100) / 100f,
                    c.balance.coerceIn(-100, 100) / 100f,
                    c.fade.coerceIn(0, 100) / 100f,
                    1f
                )
            }
            GpuOffscreenProcessor.runFilter(src, gpuFilter)
        }
    }

    fun runDetailAndGrain(src: Bitmap, details: Int, grain: Int): Bitmap? {
        if (src.isRecycled || src.width < 2 || src.height < 2) return null
        val hwCap = GpuOffscreenProcessor.maxTextureSize()
        if (max(src.width, src.height) > hwCap) return null
        return PerfTrace.section("GPU.DetailGrain") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Api33Bridge.runDetailGrain(src, details, grain)?.let { return@section it }
            }
            val filter = GPUImageDetailGrainFilter(
                details.coerceIn(-100, 100) / 100f,
                grain.coerceIn(0, 100) / 100f
            )
            GpuOffscreenProcessor.runFilter(src, filter)
        }
    }

    // ---- Android 13+ (API 33+) AGSL RuntimeShader + RenderEffect hardware path ----


    private const val AGSL_COLOR_ADJ = """
        uniform shader content;
        uniform float brightness;
        uniform float contrast;
        uniform float saturation;
        uniform float hueRad;
        half4 main(float2 coord) {
            half4 orig = content.eval(coord);
            if (orig.a <= 0.002) return half4(0.0);
            float3 c = clamp(float3(orig.rgb) / float(orig.a), 0.0, 1.0);
            if (abs(hueRad) > 0.0001) {
                float cosA = cos(hueRad);
                float sinA = sin(hueRad);
                float3 k = float3(0.57735027);
                c = c * cosA + cross(k, c) * sinA + k * dot(k, c) * (1.0 - cosA);
            }
            c = c + float3(brightness);
            c = (c - 0.5) * contrast + 0.5;
            float luma = dot(c, float3(0.2126, 0.7152, 0.0722));
            c = mix(float3(luma), c, saturation);
            c = clamp(c, 0.0, 1.0);
            return half4(half3(c * float(orig.a)), orig.a);
        }
    """

    private const val AGSL_CHROMA_KEY = """
        uniform shader content;
        uniform int colorCount;
        uniform float3 tc0; uniform float3 tc1; uniform float3 tc2; uniform float3 tc3;
        uniform float3 tc4; uniform float3 tc5; uniform float3 tc6; uniform float3 tc7;
        uniform float hardDist;
        uniform float featherWidth;
        half4 main(float2 coord) {
            half4 orig = content.eval(coord);
            if (orig.a <= 0.002 || colorCount <= 0) return orig;
            float3 straight = clamp(float3(orig.rgb) / float(orig.a), 0.0, 1.0);
            float3 px = straight * 255.0;
            float minDistSq = 1e9;
            float3 d;
            if (colorCount > 0) { d = px - tc0; minDistSq = min(minDistSq, dot(d, d)); }
            if (colorCount > 1) { d = px - tc1; minDistSq = min(minDistSq, dot(d, d)); }
            if (colorCount > 2) { d = px - tc2; minDistSq = min(minDistSq, dot(d, d)); }
            if (colorCount > 3) { d = px - tc3; minDistSq = min(minDistSq, dot(d, d)); }
            if (colorCount > 4) { d = px - tc4; minDistSq = min(minDistSq, dot(d, d)); }
            if (colorCount > 5) { d = px - tc5; minDistSq = min(minDistSq, dot(d, d)); }
            if (colorCount > 6) { d = px - tc6; minDistSq = min(minDistSq, dot(d, d)); }
            if (colorCount > 7) { d = px - tc7; minDistSq = min(minDistSq, dot(d, d)); }
            float dist = sqrt(minDistSq);
            if (dist <= hardDist) return half4(0.0);
            if (featherWidth <= 0.001 || dist >= hardDist + featherWidth) return orig;
            float t = clamp((dist - hardDist) / featherWidth, 0.0, 1.0);
            float smoothA = t * t * (3.0 - 2.0 * t);
            float newA = float(orig.a) * smoothA;
            return half4(half3(straight * newA), half(newA));
        }
    """

    private const val AGSL_MIX_WITH_ORIG = """
        uniform shader content;
        uniform shader origTex;
        uniform float mixFactor;
        half4 main(float2 coord) {
            half4 blurred = content.eval(coord);
            half4 base = origTex.eval(coord);
            return mix(base, blurred, half(clamp(mixFactor, 0.0, 1.0)));
        }
    """

    private const val AGSL_COLOR_GRADING = """
        uniform shader content;
        uniform float temperature;
        uniform float tint;
        uniform float vibrance;
        uniform float3 shadowsTint;
        uniform float3 midtonesTint;
        uniform float3 highlightsTint;
        uniform float blending;
        uniform float balance;
        uniform float fade;
        uniform float intensity;
        float3 toLinear3(float3 c) {
            float3 lo = c / 12.92;
            float3 hi = pow((c + 0.055) / 1.055, float3(2.4));
            return mix(lo, hi, step(float3(0.04045), c));
        }
        float3 toSrgb3(float3 c) {
            c = clamp(c, 0.0, 1.0);
            float3 lo = c * 12.92;
            float3 hi = 1.055 * pow(max(c, float3(1e-6)), float3(1.0 / 2.4)) - 0.055;
            return mix(lo, hi, step(float3(0.0031308), c));
        }
        float tpdf(float2 coord) {
            float r1 = fract(sin(mod(dot(coord, float2(12.9898, 78.233)), 6.2831853)) * 43758.5453);
            float r2 = fract(sin(mod(dot(coord + float2(17.0, 31.0), float2(39.3468, 11.135)), 6.2831853)) * 43758.5453);
            return (r1 - r2) * (0.42 / 255.0);
        }
        half4 main(float2 coord) {
            half4 orig = content.eval(coord);
            if (orig.a <= 0.002) return half4(0.0);
            float3 straightOrig = clamp(float3(orig.rgb) / float(orig.a), 0.0, 1.0);
            float3 c = toLinear3(straightOrig);
            float3 wb = float3(
                1.0 + temperature * 0.24 + tint * 0.07,
                1.0 - tint * 0.16,
                1.0 - temperature * 0.24 + tint * 0.07
            );
            c = clamp(c * max(wb, 0.05), 0.0, 1.5);
            if (abs(vibrance) > 0.001) {
                float maxC = max(c.r, max(c.g, c.b));
                float avgC = (c.r + c.g + c.b) / 3.0;
                float sat = clamp(maxC - avgC, 0.0, 1.0);
                float amt = vibrance * (1.0 - sat * 1.35);
                c = mix(float3(dot(c, float3(0.2126, 0.7152, 0.0722))), c, clamp(1.0 + amt, 0.0, 2.5));
            }
            float luma = clamp(dot(c, float3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);
            float sLuma = toSrgb3(float3(luma)).r;
            float pivot = clamp(0.5 - balance * 0.25, 0.15, 0.85);
            float blendWidth = mix(0.22, 0.58, clamp(blending, 0.0, 1.0));
            float wS = 1.0 - smoothstep(max(0.0, pivot - blendWidth), min(1.0, pivot + 0.1), sLuma);
            float wH = smoothstep(max(0.0, pivot - 0.1), min(1.0, pivot + blendWidth), sLuma);
            float wM = max(0.0, 1.0 - wS - wH);
            float3 wheelDelta = shadowsTint * wS + midtonesTint * wM + highlightsTint * wH;
            c = clamp(c + wheelDelta * 0.45, 0.0, 1.25);
            if (fade > 0.001) {
                float blackLift = fade * 0.055;
                c = c * (1.0 - fade * 0.12) + float3(blackLift);
            }
            float peak = max(c.r, max(c.g, c.b));
            if (peak > 0.94) {
                float comp = 0.94 + 0.06 * ((peak - 0.94) / ((peak - 0.94) + 0.18));
                c *= comp / max(peak, 0.0001);
            }
            float3 graded = toSrgb3(c);
            float3 outRgb = clamp(mix(straightOrig, graded, clamp(intensity, 0.0, 1.0)) + float3(tpdf(coord)), 0.0, 1.0);
            return half4(half3(outRgb * float(orig.a)), orig.a);
        }
    """

    private const val AGSL_DETAIL_GRAIN = """
        uniform shader content;
        uniform float2 imgSize;
        uniform float details;
        uniform float grain;
        float3 unpremulOr(half4 s, float3 fb) {
            if (s.a <= 0.002) return fb;
            return mix(fb, clamp(float3(s.rgb) / float(s.a), 0.0, 1.0), smoothstep(0.02, 0.25, float(s.a)));
        }
        float hash21(float2 p) {
            p = fract(p * float2(123.34, 456.21));
            p += dot(p, p + 45.32);
            return fract(p.x * p.y);
        }
        float softGrain(float2 uv, float aspect) {
            float2 grid = float2(680.0, max(120.0, 680.0 / max(aspect, 0.2)));
            float2 p = uv * grid;
            float2 i = floor(p);
            float2 f = fract(p);
            f = f * f * (3.0 - 2.0 * f);
            float a = hash21(i);
            float b = hash21(i + float2(1.0, 0.0));
            float c = hash21(i + float2(0.0, 1.0));
            float d = hash21(i + float2(1.0, 1.0));
            float coarse = mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
            float fine = hash21(floor(p * 1.85 + float2(19.7, 7.3)));
            return ((coarse * 0.65 + fine * 0.35) - 0.5) * 2.0;
        }
        half4 main(float2 coord) {
            half4 orig = content.eval(coord);
            if (orig.a <= 0.002) return half4(0.0);
            float3 center = clamp(float3(orig.rgb) / float(orig.a), 0.0, 1.0);
            float3 color = center;
            float2 mx = imgSize - float2(1.0);
            if (abs(details) > 0.001) {
                float2 s1 = float2(1.4);
                float2 s2 = float2(3.0);
                float3 n1 = unpremulOr(content.eval(clamp(coord + float2(s1.x, 0.0), float2(0.0), mx)), center);
                float3 n2 = unpremulOr(content.eval(clamp(coord - float2(s1.x, 0.0), float2(0.0), mx)), center);
                float3 n3 = unpremulOr(content.eval(clamp(coord + float2(0.0, s1.y), float2(0.0), mx)), center);
                float3 n4 = unpremulOr(content.eval(clamp(coord - float2(0.0, s1.y), float2(0.0), mx)), center);
                float3 w1 = unpremulOr(content.eval(clamp(coord + float2(s2.x, s2.y), float2(0.0), mx)), center);
                float3 w2 = unpremulOr(content.eval(clamp(coord + float2(-s2.x, s2.y), float2(0.0), mx)), center);
                float3 w3 = unpremulOr(content.eval(clamp(coord + float2(s2.x, -s2.y), float2(0.0), mx)), center);
                float3 w4 = unpremulOr(content.eval(clamp(coord + float2(-s2.x, -s2.y), float2(0.0), mx)), center);
                float3 avgFine = (n1 + n2 + n3 + n4) * 0.25;
                float3 avgWide = (w1 + w2 + w3 + w4) * 0.25;
                float luma = dot(center, float3(0.2126, 0.7152, 0.0722));
                float midWeight = 1.0 - abs(luma - 0.5) * 0.55;
                if (details > 0.0) {
                    float3 fineDetail = center - avgFine;
                    float3 clarityDetail = center - avgWide;
                    float3 boosted = center + (fineDetail * 1.15 + clarityDetail * 0.85) * (details * 1.35 * midWeight);
                    float3 minN = min(center, min(min(n1, n2), min(n3, n4)));
                    float3 maxN = max(center, max(max(n1, n2), max(n3, n4)));
                    float3 margin = (maxN - minN) * (0.28 + 0.32 * details) + float3(0.025 * details);
                    color = clamp(boosted, max(float3(0.0), minN - margin), min(float3(1.0), maxN + margin));
                } else {
                    float softAmt = clamp(-details * 0.75, 0.0, 0.75);
                    float3 smoothRef = mix(avgFine, avgWide, 0.45);
                    color = mix(center, smoothRef, softAmt);
                }
            }
            if (grain > 0.001) {
                float aspect = imgSize.x / max(imgSize.y, 1.0);
                float luma = dot(color, float3(0.2126, 0.7152, 0.0722));
                float diff = clamp(luma * 2.0 - 1.0, -1.0, 1.0);
                float toneMask = 0.35 + 0.65 * (1.0 - diff * diff);
                float n = softGrain(coord / max(imgSize, float2(1.0)), aspect);
                color = clamp(color + float3(n * grain * 0.14 * toneMask), 0.0, 1.0);
            }
            return half4(half3(clamp(color, 0.0, 1.0) * float(orig.a)), orig.a);
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33Bridge {
        private val hwLock = Any()
        private var hwRenderer: HardwareRenderer? = null
        private var hwReader: ImageReader? = null
        private var hwReaderW = 0
        private var hwReaderH = 0
        private var hwNode: RenderNode? = null
        private var rowScratchBytes = ByteArray(0)

        fun release() {
            synchronized(hwLock) {
                runCatching { hwRenderer?.setSurface(null) }
                runCatching { hwRenderer?.destroy() }
                hwRenderer = null
                runCatching { hwReader?.close() }
                hwReader = null
                hwReaderW = 0
                hwReaderH = 0
                hwNode = null
                rowScratchBytes = ByteArray(0)
            }
        }

        fun runColorAdjustments(
            src: Bitmap,
            brightness: Int,
            contrast: Int,
            saturation: Int,
            hue: Int
        ): Bitmap? = runCatching {
            val shader = RuntimeShader(AGSL_COLOR_ADJ)
            shader.setFloatUniform("brightness", (brightness.coerceIn(-100, 100) / 100f) * 0.42f)
            shader.setFloatUniform("contrast", (1f + contrast.coerceIn(-100, 100) / 100f).coerceIn(0.25f, 2.5f))
            shader.setFloatUniform("saturation", (1f + saturation.coerceIn(-100, 100) / 100f).coerceIn(0f, 3f))
            shader.setFloatUniform("hueRad", (hue.toFloat() * Math.PI / 180.0).toFloat())
            val effect = RenderEffect.createRuntimeShaderEffect(shader, "content")
            renderEffectWithHardwareRenderer(src, effect)
        }.getOrNull()

        fun runChromaKey(
            src: Bitmap,
            targetColors: IntArray,
            tolerancePct: Int,
            smoothEdgesPct: Int
        ): Bitmap? = runCatching {
            val shader = RuntimeShader(AGSL_CHROMA_KEY)
            val count = targetColors.size.coerceAtMost(8)
            shader.setIntUniform("colorCount", count)
            val uniformNames = arrayOf("tc0", "tc1", "tc2", "tc3", "tc4", "tc5", "tc6", "tc7")
            for (i in 0 until 8) {
                val c = if (i < count) targetColors[i] else 0
                shader.setFloatUniform(
                    uniformNames[i],
                    Color.red(c).toFloat(),
                    Color.green(c).toFloat(),
                    Color.blue(c).toFloat()
                )
            }
            val tol = tolerancePct.coerceIn(1, 100)
            val smooth = smoothEdgesPct.coerceIn(0, 100)
            val hardDist = (tol / 100f) * 441.67294f
            val featherWidth = (smooth / 100f) * (255f * 0.65f)
            shader.setFloatUniform("hardDist", hardDist)
            shader.setFloatUniform("featherWidth", featherWidth)
            val effect = RenderEffect.createRuntimeShaderEffect(shader, "content")
            renderEffectWithHardwareRenderer(src, effect)
        }.getOrNull()

        fun runBlur(
            src: Bitmap,
            mode: BlurMode,
            effRadius: Int,
            strength: Float
        ): Bitmap? = runCatching {
            val baseRadius = when (mode) {
                BlurMode.NORMAL -> max(0.8f, effRadius * 0.55f)
                BlurMode.BOX -> max(0.8f, effRadius * 0.68f)
                else -> max(1.0f, effRadius * 0.85f)
            }
            val blurEffect = RenderEffect.createBlurEffect(baseRadius, baseRadius, Shader.TileMode.CLAMP)
            val finalEffect = if (strength < 0.99f) {
                val mixShader = RuntimeShader(AGSL_MIX_WITH_ORIG)
                mixShader.setInputShader("origTex", BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP))
                mixShader.setFloatUniform("mixFactor", strength.coerceIn(0f, 1f))
                val mixEffect = RenderEffect.createRuntimeShaderEffect(mixShader, "content")
                RenderEffect.createChainEffect(mixEffect, blurEffect)
            } else {
                blurEffect
            }
            renderEffectWithHardwareRenderer(src, finalEffect)
        }.getOrNull()

        fun runColorGrading(
            src: Bitmap,
            c: ColorGradingConfig,
            shTint: FloatArray,
            mdTint: FloatArray,
            hiTint: FloatArray
        ): Bitmap? = runCatching {
            val shader = RuntimeShader(AGSL_COLOR_GRADING)
            shader.setFloatUniform("temperature", c.temperature.coerceIn(-100, 100) / 100f)
            shader.setFloatUniform("tint", c.tint.coerceIn(-100, 100) / 100f)
            shader.setFloatUniform("vibrance", c.vibrance.coerceIn(-100, 100) / 100f)
            shader.setFloatUniform("shadowsTint", shTint[0], shTint[1], shTint[2])
            shader.setFloatUniform("midtonesTint", mdTint[0], mdTint[1], mdTint[2])
            shader.setFloatUniform("highlightsTint", hiTint[0], hiTint[1], hiTint[2])
            shader.setFloatUniform("blending", c.blending.coerceIn(0, 100) / 100f)
            shader.setFloatUniform("balance", c.balance.coerceIn(-100, 100) / 100f)
            shader.setFloatUniform("fade", c.fade.coerceIn(0, 100) / 100f)
            shader.setFloatUniform("intensity", 1f)
            val effect = RenderEffect.createRuntimeShaderEffect(shader, "content")
            renderEffectWithHardwareRenderer(src, effect)
        }.getOrNull()

        fun runDetailGrain(src: Bitmap, details: Int, grain: Int): Bitmap? = runCatching {
            val shader = RuntimeShader(AGSL_DETAIL_GRAIN)
            shader.setFloatUniform("imgSize", src.width.toFloat(), src.height.toFloat())
            shader.setFloatUniform("details", details.coerceIn(-100, 100) / 100f)
            shader.setFloatUniform("grain", grain.coerceIn(0, 100) / 100f)
            val effect = RenderEffect.createRuntimeShaderEffect(shader, "content")
            renderEffectWithHardwareRenderer(src, effect)
        }.getOrNull()

        @SuppressLint("WrongConstant")
        private fun renderEffectWithHardwareRenderer(src: Bitmap, effect: RenderEffect): Bitmap? {
            if (src.isRecycled || src.width < 2 || src.height < 2) return null
            val w = src.width
            val h = src.height
            return synchronized(hwLock) {
                var reader = hwReader
                var renderer = hwRenderer
                var node = hwNode
                var img: Image? = null
                try {
                    if (reader == null || hwReaderW != w || hwReaderH != h) {
                        runCatching { renderer?.setSurface(null) }
                        runCatching { reader?.close() }
                        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
                        hwReader = reader
                        hwReaderW = w
                        hwReaderH = h
                        if (renderer == null) {
                            renderer = HardwareRenderer().apply { isOpaque = false }
                            hwRenderer = renderer
                        }
                        renderer.setSurface(reader.surface)
                    } else if (renderer == null) {
                        renderer = HardwareRenderer().apply { isOpaque = false }
                        hwRenderer = renderer
                        renderer.setSurface(reader.surface)
                    }

                    if (node == null) {
                        node = RenderNode("tz-fx").apply {
                            setHasOverlappingRendering(true)
                        }
                        hwNode = node
                    }
                    node.setPosition(0, 0, w, h)
                    node.setRenderEffect(effect)
                    val rec = node.beginRecording(w, h)
                    rec.drawBitmap(src, 0f, 0f, null)
                    node.endRecording()

                    renderer.setContentRoot(node)
                    val syncResult = renderer.createRenderRequest()
                        .setWaitForPresent(true)
                        .syncAndDraw()
                    node.setRenderEffect(null)
                    if (syncResult != HardwareRenderer.SYNC_OK && syncResult != HardwareRenderer.SYNC_REDRAW_REQUESTED) {
                        return@synchronized null
                    }

                    img = reader.acquireLatestImage() ?: return@synchronized null
                    val plane = img.planes[0]
                    val buf = plane.buffer
                    val rowStride = plane.rowStride
                    val pixelStride = plane.pixelStride
                    val tightStride = w * 4
                    val neededLong = w.toLong() * h.toLong() * 4L
                    if (neededLong <= 0L || neededLong > Int.MAX_VALUE.toLong()) {
                        return@synchronized null
                    }
                    val needed = neededLong.toInt()
                    val out = BitmapPool.acquire(w, h, Bitmap.Config.ARGB_8888)
                    if (pixelStride == 4 && rowStride == tightStride) {
                        buf.position(0)
                        out.copyPixelsFromBuffer(buf)
                    } else {
                        val packed = if (needed <= 16 * 1024 * 1024) {
                            if (rowScratchBytes.size < needed) {
                                rowScratchBytes = ByteArray(needed)
                            }
                            rowScratchBytes
                        } else {
                            ByteArray(needed)
                        }
                        val rowBuf = ByteArray(tightStride)
                        for (y in 0 until h) {
                            buf.position(y * rowStride)
                            buf.get(rowBuf, 0, tightStride)
                            System.arraycopy(rowBuf, 0, packed, y * tightStride, tightStride)
                        }
                        out.copyPixelsFromBuffer(ByteBuffer.wrap(packed, 0, needed))
                    }
                    out
                } catch (_: Throwable) {
                    release()
                    null
                } finally {
                    runCatching { img?.close() }
                }
            }
        }
    }
}
