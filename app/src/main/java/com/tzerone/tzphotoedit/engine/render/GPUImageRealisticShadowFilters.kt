package com.tzerone.tzphotoedit.engine.render

import android.opengl.GLES20
import jp.co.cyberagent.android.gpuimage.filter.GPUImageFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageFilterGroup
import jp.co.cyberagent.android.gpuimage.filter.GPUImageGaussianBlurFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageMultiplyBlendFilter

/**
 * Custom GPUImage shaders for physically grounded realistic shadow rendering:
 * 1. Ground-plane perspective projection & shear around the subject's grounded baseline.
 * 2. Distance-dependent variable penumbra blur (tight near contact, soft at far tip).
 * 3. Directional Gaussian ambient halo & shadow color tinting + Multiply blending.
 */
internal class GPUImageShadowProjectionFilter(
    private var shearX: Float = 0.25f,
    private var flattenY: Float = 0.55f,
    private var perspectiveTaper: Float = 0.22f,
    private var groundV: Float = 0.78f,
    private var spreadScale: Float = 1.0f,
    private var shiftU: Float = 0.0f,
    private var shiftV: Float = 0.0f
) : GPUImageFilter(NO_FILTER_VERTEX_SHADER, FRAGMENT_SHADER) {

    private var locShearX = -1
    private var locFlattenY = -1
    private var locPerspectiveTaper = -1
    private var locGroundV = -1
    private var locSpreadScale = -1
    private var locShift = -1

    override fun onInit() {
        super.onInit()
        locShearX = GLES20.glGetUniformLocation(program, "uShearX")
        locFlattenY = GLES20.glGetUniformLocation(program, "uFlattenY")
        locPerspectiveTaper = GLES20.glGetUniformLocation(program, "uPerspectiveTaper")
        locGroundV = GLES20.glGetUniformLocation(program, "uGroundV")
        locSpreadScale = GLES20.glGetUniformLocation(program, "uSpreadScale")
        locShift = GLES20.glGetUniformLocation(program, "uShift")
    }

    override fun onInitialized() {
        super.onInitialized()
        syncUniforms()
    }

    fun updateParams(
        shearX: Float,
        flattenY: Float,
        perspectiveTaper: Float,
        groundV: Float,
        spreadScale: Float,
        shiftU: Float,
        shiftV: Float
    ) {
        this.shearX = shearX
        this.flattenY = flattenY
        this.perspectiveTaper = perspectiveTaper
        this.groundV = groundV
        this.spreadScale = spreadScale
        this.shiftU = shiftU
        this.shiftV = shiftV
        syncUniforms()
    }

    private fun syncUniforms() {
        setFloat(locShearX, shearX)
        setFloat(locFlattenY, flattenY)
        setFloat(locPerspectiveTaper, perspectiveTaper)
        setFloat(locGroundV, groundV)
        setFloat(locSpreadScale, spreadScale)
        setFloatVec2(locShift, floatArrayOf(shiftU, shiftV))
    }

    companion object {
        const val FRAGMENT_SHADER = """
            precision highp float;
            varying highp vec2 textureCoordinate;
            uniform sampler2D inputImageTexture;
            uniform highp float uShearX;
            uniform highp float uFlattenY;
            uniform highp float uPerspectiveTaper;
            uniform highp float uGroundV;
            uniform highp float uSpreadScale;
            uniform highp vec2 uShift;

            void main() {
                highp vec2 uv = textureCoordinate - uShift;
                // Displacement below/above ground anchor line uGroundV
                highp float dy = uv.y - uGroundV;
                highp float safeFlatten = max(0.12, uFlattenY);
                highp float invY = dy / safeFlatten;

                // Source coordinate anchored at baseline uGroundV; projects upright silhouette onto floor
                highp float srcY = uGroundV + invY;
                highp float distFrac = clamp(abs(dy) * 1.4, 0.0, 1.5);
                highp float taper = 1.0 + uPerspectiveTaper * distFrac;
                highp float srcX = 0.5 + ((uv.x - 0.5) - dy * uShearX) / (max(0.35, uSpreadScale) * taper);

                if (srcX < 0.0 || srcX > 1.0 || srcY < 0.0 || srcY > 1.0) {
                    gl_FragColor = vec4(0.0);
                    return;
                }
                highp vec4 s = texture2D(inputImageTexture, vec2(srcX, srcY));
                // Natural distance attenuation along cast length
                highp float falloff = 1.0 - smoothstep(0.05, 0.92, abs(dy) * 1.15) * 0.42;
                highp float a = clamp(s.a * falloff, 0.0, 1.0);
                gl_FragColor = vec4(0.0, 0.0, 0.0, a);
            }
        """
    }
}

/**
 * GPU distance-based variable blur filter:
 * Crisp near the ground contact plane (`uGroundV`) and progressively wider penumbra blur away from it.
 */
internal class GPUImageVariableShadowBlurFilter(
    private var minRadiusPx: Float = 1.2f,
    private var maxRadiusPx: Float = 26f,
    private var groundV: Float = 0.78f,
    private var castSpanV: Float = 0.55f,
    private var baseTintR: Float = 0.06f,
    private var baseTintG: Float = 0.08f,
    private var baseTintB: Float = 0.12f,
    private var opacity: Float = 0.85f
) : GPUImageFilter(NO_FILTER_VERTEX_SHADER, FRAGMENT_SHADER) {

    private var locTexelSize = -1
    private var locMinRadius = -1
    private var locMaxRadius = -1
    private var locGroundV = -1
    private var locCastSpanV = -1
    private var locTintColor = -1
    private var locOpacity = -1

    override fun onInit() {
        super.onInit()
        locTexelSize = GLES20.glGetUniformLocation(program, "uTexelSize")
        locMinRadius = GLES20.glGetUniformLocation(program, "uMinRadius")
        locMaxRadius = GLES20.glGetUniformLocation(program, "uMaxRadius")
        locGroundV = GLES20.glGetUniformLocation(program, "uGroundV")
        locCastSpanV = GLES20.glGetUniformLocation(program, "uCastSpanV")
        locTintColor = GLES20.glGetUniformLocation(program, "uTintColor")
        locOpacity = GLES20.glGetUniformLocation(program, "uOpacity")
    }

    override fun onOutputSizeChanged(width: Int, height: Int) {
        super.onOutputSizeChanged(width, height)
        val tw = if (width > 0) 1f / width.toFloat() else 0.004f
        val th = if (height > 0) 1f / height.toFloat() else 0.004f
        setFloatVec2(locTexelSize, floatArrayOf(tw, th))
    }

    override fun onInitialized() {
        super.onInitialized()
        syncUniforms()
    }

    fun updateParams(
        minRadiusPx: Float,
        maxRadiusPx: Float,
        groundV: Float,
        castSpanV: Float,
        r: Float,
        g: Float,
        b: Float,
        opacity: Float
    ) {
        this.minRadiusPx = minRadiusPx
        this.maxRadiusPx = maxRadiusPx
        this.groundV = groundV
        this.castSpanV = castSpanV
        this.baseTintR = r
        this.baseTintG = g
        this.baseTintB = b
        this.opacity = opacity
        syncUniforms()
    }

    private fun syncUniforms() {
        setFloat(locMinRadius, minRadiusPx)
        setFloat(locMaxRadius, maxRadiusPx)
        setFloat(locGroundV, groundV)
        setFloat(locCastSpanV, castSpanV)
        setFloatVec3(locTintColor, floatArrayOf(baseTintR, baseTintG, baseTintB))
        setFloat(locOpacity, opacity)
        val tw = if (outputWidth > 0) 1f / outputWidth.toFloat() else 0.004f
        val th = if (outputHeight > 0) 1f / outputHeight.toFloat() else 0.004f
        setFloatVec2(locTexelSize, floatArrayOf(tw, th))
    }

    companion object {
        const val FRAGMENT_SHADER = """
            precision highp float;
            varying highp vec2 textureCoordinate;
            uniform sampler2D inputImageTexture;
            uniform highp vec2 uTexelSize;
            uniform highp float uMinRadius;
            uniform highp float uMaxRadius;
            uniform highp float uGroundV;
            uniform highp float uCastSpanV;
            uniform highp vec3 uTintColor;
            uniform highp float uOpacity;

            void main() {
                highp float distNorm = clamp(abs(textureCoordinate.y - uGroundV) / max(0.08, uCastSpanV), 0.0, 1.0);
                highp float radiusPx = mix(uMinRadius, uMaxRadius, pow(distNorm, 0.85));
                highp vec2 stepPx = uTexelSize * radiusPx;

                highp float sumA = 0.0;
                // Center
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate, 0.0, 1.0)).a * 0.14;

                // Inner ring (6 samples @ 0.42r)
                highp vec2 r1 = stepPx * 0.42;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( r1.x,  0.0), 0.0, 1.0)).a * 0.07;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-r1.x,  0.0), 0.0, 1.0)).a * 0.07;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( r1.x * 0.5,  r1.y * 0.866), 0.0, 1.0)).a * 0.07;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-r1.x * 0.5,  r1.y * 0.866), 0.0, 1.0)).a * 0.07;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( r1.x * 0.5, -r1.y * 0.866), 0.0, 1.0)).a * 0.07;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-r1.x * 0.5, -r1.y * 0.866), 0.0, 1.0)).a * 0.07;

                // Outer penumbra ring (8 samples @ 0.95r)
                highp vec2 r2 = stepPx * 0.95;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( r2.x,  0.0), 0.0, 1.0)).a * 0.055;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-r2.x,  0.0), 0.0, 1.0)).a * 0.055;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( 0.0,  r2.y), 0.0, 1.0)).a * 0.055;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( 0.0, -r2.y), 0.0, 1.0)).a * 0.055;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( r2.x * 0.707,  r2.y * 0.707), 0.0, 1.0)).a * 0.055;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-r2.x * 0.707,  r2.y * 0.707), 0.0, 1.0)).a * 0.055;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2( r2.x * 0.707, -r2.y * 0.707), 0.0, 1.0)).a * 0.055;
                sumA += texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-r2.x * 0.707, -r2.y * 0.707), 0.0, 1.0)).a * 0.055;

                highp float outA = clamp(sumA * uOpacity, 0.0, 1.0);
                // Soft edge tint preservation
                gl_FragColor = vec4(uTintColor * outA, outA);
            }
        """
    }
}

/**
 * GPUImage shadow tint filter for ambient halo / contact shadow coloring before compositing.
 */
internal class GPUImageShadowTintFilter(
    private var tintR: Float = 0.06f,
    private var tintG: Float = 0.08f,
    private var tintB: Float = 0.12f,
    private var opacity: Float = 0.85f
) : GPUImageFilter(NO_FILTER_VERTEX_SHADER, FRAGMENT_SHADER) {

    private var locTintColor = -1
    private var locOpacity = -1

    override fun onInit() {
        super.onInit()
        locTintColor = GLES20.glGetUniformLocation(program, "uTintColor")
        locOpacity = GLES20.glGetUniformLocation(program, "uOpacity")
    }

    override fun onInitialized() {
        super.onInitialized()
        setFloatVec3(locTintColor, floatArrayOf(tintR, tintG, tintB))
        setFloat(locOpacity, opacity)
    }

    companion object {
        const val FRAGMENT_SHADER = """
            precision highp float;
            varying highp vec2 textureCoordinate;
            uniform sampler2D inputImageTexture;
            uniform highp vec3 uTintColor;
            uniform highp float uOpacity;

            void main() {
                highp float a = clamp(texture2D(inputImageTexture, textureCoordinate).a * uOpacity, 0.0, 1.0);
                gl_FragColor = vec4(uTintColor * a, a);
            }
        """
    }
}

/**
 * Builds GPUImage FilterGroup pipelines for Realistic Shadow passes using GpuOffscreenProcessor.
 */
internal object GPUImageShadowPipelineBuilder {

    fun buildCastShadowPipeline(
        shearX: Float,
        flattenY: Float,
        perspectiveTaper: Float,
        groundV: Float,
        spreadScale: Float,
        shiftU: Float,
        shiftV: Float,
        minBlurPx: Float,
        maxBlurPx: Float,
        castSpanV: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
        opacity: Float
    ): GPUImageFilterGroup {
        val proj = GPUImageShadowProjectionFilter(
            shearX = shearX,
            flattenY = flattenY,
            perspectiveTaper = perspectiveTaper,
            groundV = groundV,
            spreadScale = spreadScale,
            shiftU = shiftU,
            shiftV = shiftV
        )
        val varBlur = GPUImageVariableShadowBlurFilter(
            minRadiusPx = minBlurPx,
            maxRadiusPx = maxBlurPx,
            groundV = groundV,
            castSpanV = castSpanV,
            baseTintR = tintR,
            baseTintG = tintG,
            baseTintB = tintB,
            opacity = opacity
        )
        val finishSmooth = GPUImageGaussianBlurFilter((minBlurPx * 0.28f).coerceIn(0.35f, 1.8f))
        return GPUImageFilterGroup(listOf(proj, varBlur, finishSmooth))
    }

    fun buildAmbientHaloPipeline(
        blurSize1: Float,
        blurSize2: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
        opacity: Float
    ): GPUImageFilterGroup {
        val g1 = GPUImageGaussianBlurFilter(blurSize1.coerceIn(0.5f, 5.5f))
        val g2 = GPUImageGaussianBlurFilter(blurSize2.coerceIn(0.5f, 6.0f))
        val tint = GPUImageShadowTintFilter(tintR, tintG, tintB, opacity)
        return GPUImageFilterGroup(listOf(g1, g2, tint))
    }

    fun buildContactShadowPipeline(
        blurSize: Float,
        tintR: Float,
        tintG: Float,
        tintB: Float,
        opacity: Float
    ): GPUImageFilterGroup {
        val g1 = GPUImageGaussianBlurFilter(blurSize.coerceIn(0.25f, 2.2f))
        val tint = GPUImageShadowTintFilter(tintR, tintG, tintB, opacity)
        return GPUImageFilterGroup(listOf(g1, tint))
    }

    fun createMultiplyBlendFilter(): GPUImageMultiplyBlendFilter = GPUImageMultiplyBlendFilter()
}
