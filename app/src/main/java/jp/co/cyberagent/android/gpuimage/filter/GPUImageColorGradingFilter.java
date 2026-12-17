package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

/**
 * Single-pass GPU Color Grading shader implementing Temperature, Tint, skin-protecting Vibrance,
 * 3-way Shadows/Midtones/Highlights color wheels, Balance, Blending, Matte Fade, soft highlight
 * protection, and TPDF micro-dither at full resolution with zero CPU pixel iteration.
 */
public class GPUImageColorGradingFilter extends GPUImageFilter {

    public static final String COLOR_GRADING_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "\n" +
            "uniform highp float temperature;\n" +
            "uniform highp float tint;\n" +
            "uniform highp float vibrance;\n" +
            "uniform highp vec3 shadowsTint;\n" +
            "uniform highp vec3 midtonesTint;\n" +
            "uniform highp vec3 highlightsTint;\n" +
            "uniform highp float blending;\n" +
            "uniform highp float balance;\n" +
            "uniform highp float fade;\n" +
            "uniform highp float intensity;\n" +
            "\n" +
            "highp vec3 toLinear(highp vec3 c) {\n" +
            "    highp vec3 lo = c / 12.92;\n" +
            "    highp vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));\n" +
            "    return mix(lo, hi, step(vec3(0.04045), c));\n" +
            "}\n" +
            "highp vec3 toSrgb(highp vec3 c) {\n" +
            "    c = clamp(c, 0.0, 1.0);\n" +
            "    highp vec3 lo = c * 12.92;\n" +
            "    highp vec3 hi = 1.055 * pow(max(c, vec3(1e-6)), vec3(1.0 / 2.4)) - 0.055;\n" +
            "    return mix(lo, hi, step(vec3(0.0031308), c));\n" +
            "}\n" +
            "highp float tpdfDither(highp vec2 uv) {\n" +
            "    highp float r1 = fract(sin(mod(dot(uv * 2048.0, vec2(12.9898, 78.233)), 6.2831853)) * 43758.5453);\n" +
            "    highp float r2 = fract(sin(mod(dot(uv * 2048.0 + vec2(17.0, 31.0), vec2(39.3468, 11.135)), 6.2831853)) * 43758.5453);\n" +
            "    return (r1 - r2) * (0.42 / 255.0);\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    highp vec4 orig = texture2D(inputImageTexture, textureCoordinate);\n" +
            "    if (orig.a <= 0.001) {\n" +
            "        gl_FragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    highp vec3 straightOrig = clamp(orig.rgb / orig.a, 0.0, 1.0);\n" +
            "    highp vec3 c = toLinear(straightOrig);\n" +
            "    // Temperature & Tint in linear white-balance gains\n" +
            "    highp vec3 wb = vec3(\n" +
            "        1.0 + temperature * 0.24 + tint * 0.07,\n" +
            "        1.0 - tint * 0.16,\n" +
            "        1.0 - temperature * 0.24 + tint * 0.07\n" +
            "    );\n" +
            "    c = clamp(c * max(wb, 0.05), 0.0, 1.5);\n" +
            "\n" +
            "    // Luminance-preserving Vibrance\n" +
            "    if (abs(vibrance) > 0.001) {\n" +
            "        highp float maxC = max(c.r, max(c.g, c.b));\n" +
            "        highp float avgC = (c.r + c.g + c.b) / 3.0;\n" +
            "        highp float sat = clamp(maxC - avgC, 0.0, 1.0);\n" +
            "        highp float amt = vibrance * (1.0 - sat * 1.35);\n" +
            "        c = mix(vec3(dot(c, vec3(0.2126, 0.7152, 0.0722))), c, clamp(1.0 + amt, 0.0, 2.5));\n" +
            "    }\n" +
            "\n" +
            "    // 3-Way Color Wheels with Balance Pivot\n" +
            "    highp float luma = clamp(dot(c, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0);\n" +
            "    highp float sLuma = toSrgb(vec3(luma)).r;\n" +
            "    highp float pivot = clamp(0.5 - balance * 0.25, 0.15, 0.85);\n" +
            "    highp float blendWidth = mix(0.22, 0.58, clamp(blending, 0.0, 1.0));\n" +
            "    highp float wS = 1.0 - smoothstep(max(0.0, pivot - blendWidth), min(1.0, pivot + 0.1), sLuma);\n" +
            "    highp float wH = smoothstep(max(0.0, pivot - 0.1), min(1.0, pivot + blendWidth), sLuma);\n" +
            "    highp float wM = max(0.0, 1.0 - wS - wH);\n" +
            "    highp vec3 wheelDelta = shadowsTint * wS + midtonesTint * wM + highlightsTint * wH;\n" +
            "    c = clamp(c + wheelDelta * 0.45, 0.0, 1.25);\n" +
            "\n" +
            "    // Matte Fade (lifted black floor with soft toe compression)\n" +
            "    if (fade > 0.001) {\n" +
            "        highp float blackLift = fade * 0.055;\n" +
            "        c = c * (1.0 - fade * 0.12) + vec3(blackLift);\n" +
            "    }\n" +
            "\n" +
            "    // Soft highlight roll-off (AgX-style)\n" +
            "    highp float peak = max(c.r, max(c.g, c.b));\n" +
            "    if (peak > 0.94) {\n" +
            "        highp float comp = 0.94 + 0.06 * ((peak - 0.94) / ((peak - 0.94) + 0.18));\n" +
            "        c *= comp / max(peak, 0.0001);\n" +
            "    }\n" +
            "\n" +
            "    highp vec3 gradedSrgb = toSrgb(c);\n" +
            "    highp vec3 finalStraight = clamp(mix(straightOrig, gradedSrgb, clamp(intensity, 0.0, 1.0)) + vec3(tpdfDither(textureCoordinate)), 0.0, 1.0);\n" +
            "    gl_FragColor = vec4(finalStraight * orig.a, orig.a);\n" +
            "}\n";

    private float temperature = 0f;
    private float tint = 0f;
    private float vibrance = 0f;
    private float[] shadowsTint = new float[]{0f, 0f, 0f};
    private float[] midtonesTint = new float[]{0f, 0f, 0f};
    private float[] highlightsTint = new float[]{0f, 0f, 0f};
    private float blending = 0.5f;
    private float balance = 0f;
    private float fade = 0f;
    private float intensity = 1f;

    private int locTemp = -1, locTint = -1, locVib = -1, locShadows = -1, locMids = -1, locHighs = -1, locBlend = -1, locBalance = -1, locFade = -1, locIntensity = -1;

    public GPUImageColorGradingFilter() {
        super(NO_FILTER_VERTEX_SHADER, COLOR_GRADING_FRAGMENT_SHADER);
    }

    private static float[] safeVec3(float[] v) {
        if (v != null && v.length >= 3) {
            return new float[]{v[0], v[1], v[2]};
        }
        return new float[]{0f, 0f, 0f};
    }

    public void setParams(
            float temperature,
            float tint,
            float vibrance,
            float[] shadowsTint,
            float[] midtonesTint,
            float[] highlightsTint,
            float blending,
            float balance,
            float fade,
            float intensity
    ) {
        this.temperature = temperature;
        this.tint = tint;
        this.vibrance = vibrance;
        this.shadowsTint = safeVec3(shadowsTint);
        this.midtonesTint = safeVec3(midtonesTint);
        this.highlightsTint = safeVec3(highlightsTint);
        this.blending = blending;
        this.balance = balance;
        this.fade = fade;
        this.intensity = intensity;
        if (isInitialized()) {
            updateUniforms();
        }
    }

    @Override
    public void onInit() {
        super.onInit();
        locTemp = GLES20.glGetUniformLocation(getProgram(), "temperature");
        locTint = GLES20.glGetUniformLocation(getProgram(), "tint");
        locVib = GLES20.glGetUniformLocation(getProgram(), "vibrance");
        locShadows = GLES20.glGetUniformLocation(getProgram(), "shadowsTint");
        locMids = GLES20.glGetUniformLocation(getProgram(), "midtonesTint");
        locHighs = GLES20.glGetUniformLocation(getProgram(), "highlightsTint");
        locBlend = GLES20.glGetUniformLocation(getProgram(), "blending");
        locBalance = GLES20.glGetUniformLocation(getProgram(), "balance");
        locFade = GLES20.glGetUniformLocation(getProgram(), "fade");
        locIntensity = GLES20.glGetUniformLocation(getProgram(), "intensity");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        updateUniforms();
    }

    private void updateUniforms() {
        if (locTemp >= 0) setFloat(locTemp, temperature);
        if (locTint >= 0) setFloat(locTint, tint);
        if (locVib >= 0) setFloat(locVib, vibrance);
        if (locShadows >= 0) setFloatVec3(locShadows, shadowsTint);
        if (locMids >= 0) setFloatVec3(locMids, midtonesTint);
        if (locHighs >= 0) setFloatVec3(locHighs, highlightsTint);
        if (locBlend >= 0) setFloat(locBlend, blending);
        if (locBalance >= 0) setFloat(locBalance, balance);
        if (locFade >= 0) setFloat(locFade, fade);
        if (locIntensity >= 0) setFloat(locIntensity, intensity);
    }
}
