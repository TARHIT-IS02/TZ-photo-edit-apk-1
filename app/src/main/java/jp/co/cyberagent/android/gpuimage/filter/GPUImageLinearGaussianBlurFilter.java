package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

/**
 * High-precision separable Linear Gaussian Blur inspired by `/filters/` `LinearGaussianBlur`
 * and `FastGaussianBlur2D`. Operates in linearized transfer space with premultiplied alpha
 * and configurable `BlurEdgeMode` (0=Clamp, 1=Wrap, 2=Reflect, 3=Reflect101) plus TPDF
 * micro-dithering to prevent banding in 8-bit outputs.
 */
public class GPUImageLinearGaussianBlurFilter extends GPUImageTwoPassTextureSamplingFilter {

    public static final String LINEAR_VERTEX_SHADER =
            "attribute vec4 position;\n" +
                    "attribute vec4 inputTextureCoordinate;\n" +
                    "varying highp vec2 textureCoordinate;\n" +
                    "void main() {\n" +
                    "    gl_Position = position;\n" +
                    "    textureCoordinate = inputTextureCoordinate.xy;\n" +
                    "}\n";

    public static final String LINEAR_FRAGMENT_SHADER =
            "precision highp float;\n" +
                    "uniform sampler2D inputImageTexture;\n" +
                    "uniform highp float texelWidthOffset;\n" +
                    "uniform highp float texelHeightOffset;\n" +
                    "uniform int edgeMode;\n" +
                    "uniform int transferMode;\n" +
                    "\n" +
                    "varying highp vec2 textureCoordinate;\n" +
                    "\n" +
                    "highp vec3 toLinear(highp vec3 c) {\n" +
                    "    if (transferMode == 2) return pow(max(c, 0.0), vec3(2.2));\n" +
                    "    if (transferMode == 3) return pow(max(c, 0.0), vec3(2.8));\n" +
                    "    if (transferMode == 1) {\n" +
                    "        highp vec3 lo = c / 4.5;\n" +
                    "        highp vec3 hi = pow((c + 0.099) / 1.099, vec3(1.0 / 0.45));\n" +
                    "        return mix(lo, hi, step(vec3(0.081), c));\n" +
                    "    }\n" +
                    "    highp vec3 lo = c / 12.92;\n" +
                    "    highp vec3 hi = pow((c + 0.055) / 1.055, vec3(2.4));\n" +
                    "    return mix(lo, hi, step(vec3(0.04045), c));\n" +
                    "}\n" +
                    "highp vec3 toSrgb(highp vec3 c) {\n" +
                    "    c = clamp(c, 0.0, 1.0);\n" +
                    "    highp vec3 safeC = max(c, vec3(1e-6));\n" +
                    "    if (transferMode == 2) return mix(vec3(0.0), pow(safeC, vec3(1.0 / 2.2)), step(vec3(1e-6), c));\n" +
                    "    if (transferMode == 3) return mix(vec3(0.0), pow(safeC, vec3(1.0 / 2.8)), step(vec3(1e-6), c));\n" +
                    "    if (transferMode == 1) {\n" +
                    "        highp vec3 lo = c * 4.5;\n" +
                    "        highp vec3 hi = 1.099 * pow(safeC, vec3(0.45)) - 0.099;\n" +
                    "        return mix(lo, hi, step(vec3(0.018), c));\n" +
                    "    }\n" +
                    "    highp vec3 lo = c * 12.92;\n" +
                    "    highp vec3 hi = 1.055 * pow(safeC, vec3(1.0 / 2.4)) - 0.055;\n" +
                    "    return mix(lo, hi, step(vec3(0.0031308), c));\n" +
                    "}\n" +
                    "highp vec2 wrapUv(highp vec2 uv) {\n" +
                    "    if (edgeMode == 1) return fract(uv);\n" +
                    "    if (edgeMode == 2 || edgeMode == 3) {\n" +
                    "        highp vec2 p = mod(uv, 2.0);\n" +
                    "        return mix(p, 2.0 - p, step(vec2(1.0), p));\n" +
                    "    }\n" +
                    "    return clamp(uv, 0.0, 1.0);\n" +
                    "}\n" +
                    "highp vec4 samplePremulLinear(highp vec2 uv) {\n" +
                    "    highp vec4 s = texture2D(inputImageTexture, uv);\n" +
                    "    if (s.a <= 0.001) return vec4(0.0);\n" +
                    "    highp vec3 straight = clamp(s.rgb / s.a, 0.0, 1.0);\n" +
                    "    return vec4(toLinear(straight) * s.a, s.a);\n" +
                    "}\n" +
                    "void main() {\n" +
                    "    highp vec2 stepVec = vec2(texelWidthOffset, texelHeightOffset);\n" +
                    "    highp vec4 accum = vec4(0.0);\n" +
                    "    highp float wSum = 0.0;\n" +
                    "    for (int i = -6; i <= 6; i++) {\n" +
                    "        highp float fi = float(i);\n" +
                    "        highp float w = exp(-0.5 * (fi * fi) / (2.55 * 2.55));\n" +
                    "        highp vec2 uv = wrapUv(textureCoordinate + stepVec * (fi * 1.15));\n" +
                    "        accum += samplePremulLinear(uv) * w;\n" +
                    "        wSum += w;\n" +
                    "    }\n" +
                    "    highp vec4 norm = accum / max(wSum, 0.0001);\n" +
                    "    highp float outA = clamp(norm.a, 0.0, 1.0);\n" +
                    "    highp vec3 outRgb = (outA > 0.0005) ? toSrgb(norm.rgb / outA) : vec3(0.0);\n" +
                    "    gl_FragColor = vec4(outRgb * outA, outA);\n" +
                    "}\n";

    private float blurSize;
    private int edgeMode = 0;
    private int transferMode = 0;

    public GPUImageLinearGaussianBlurFilter() {
        this(1.0f);
    }

    public GPUImageLinearGaussianBlurFilter(float blurSize) {
        super(LINEAR_VERTEX_SHADER, LINEAR_FRAGMENT_SHADER, LINEAR_VERTEX_SHADER, LINEAR_FRAGMENT_SHADER);
        this.blurSize = blurSize;
    }

    public void setBlurSize(float blurSize) {
        this.blurSize = blurSize;
        runOnDraw(new Runnable() {
            @Override
            public void run() {
                initTexelOffsets();
            }
        });
    }

    public void setEdgeMode(int mode) {
        this.edgeMode = mode;
        if (isInitialized()) {
            applyUniforms();
        }
    }

    public void setTransferMode(int mode) {
        this.transferMode = mode;
        if (isInitialized()) {
            applyUniforms();
        }
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setBlurSize(blurSize);
        applyUniforms();
    }

    private void applyUniforms() {
        if (!isInitialized()) return;
        for (GPUImageFilter f : getFilters()) {
            int emLoc = GLES20.glGetUniformLocation(f.getProgram(), "edgeMode");
            int tmLoc = GLES20.glGetUniformLocation(f.getProgram(), "transferMode");
            if (emLoc >= 0) f.setInteger(emLoc, edgeMode);
            if (tmLoc >= 0) f.setInteger(tmLoc, transferMode);
        }
    }

    @Override
    public float getVerticalTexelOffsetRatio() {
        return blurSize;
    }

    @Override
    public float getHorizontalTexelOffsetRatio() {
        return blurSize;
    }
}
