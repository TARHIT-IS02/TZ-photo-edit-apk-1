package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

/**
 * Optical Lens / Bokeh Blur GPU filter inspired by `/filters/` `LensBlur` & `Bokeh`.
 * Uses golden-angle Fibonacci disc sampling in linear light with highlight bloom weighting
 * and premultiplied alpha preservation.
 */
public class GPUImageLensBokehFilter extends GPUImageFilter {

    public static final String LENS_BOKEH_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "uniform highp vec2 texelSize;\n" +
            "uniform highp float radius;\n" +
            "uniform highp float bloomGain;\n" +
            "uniform highp float threshold;\n" +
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
            "\n" +
            "void main() {\n" +
            "    if (radius <= 0.15) {\n" +
            "        gl_FragColor = texture2D(inputImageTexture, textureCoordinate);\n" +
            "        return;\n" +
            "    }\n" +
            "    const int TAP_COUNT = 32;\n" +
            "    const highp float GOLDEN_ANGLE = 2.39996323;\n" +
            "    highp float seed = fract(sin(mod(dot(textureCoordinate * 1024.0, vec2(12.9898, 78.233)), 6.2831853)) * 43758.5453) * 6.2831853;\n" +
            "\n" +
            "    highp vec3 rgbAccum = vec3(0.0);\n" +
            "    highp float rgbWeightSum = 0.0;\n" +
            "    highp float alphaAccum = 0.0;\n" +
            "    highp float alphaWeightSum = 0.0;\n" +
            "\n" +
            "    for (int i = 0; i < TAP_COUNT; i++) {\n" +
            "        highp float fi = float(i);\n" +
            "        highp float r = sqrt((fi + 0.5) / float(TAP_COUNT)) * radius;\n" +
            "        highp float theta = fi * GOLDEN_ANGLE + seed;\n" +
            "        highp vec2 offset = vec2(cos(theta), sin(theta)) * r * texelSize;\n" +
            "        highp vec2 uv = clamp(textureCoordinate + offset, 0.0, 1.0);\n" +
            "        highp vec4 s = texture2D(inputImageTexture, uv);\n" +
            "        if (s.a > 0.001) {\n" +
            "            highp vec3 straight = clamp(s.rgb / s.a, 0.0, 1.0);\n" +
            "            highp vec3 lin = toLinear(straight);\n" +
            "            highp float luma = dot(lin, vec3(0.2126, 0.7152, 0.0722));\n" +
            "            highp float bokehW = 1.0 + max(luma - threshold, 0.0) * bloomGain;\n" +
            "            highp float w = s.a * bokehW;\n" +
            "            rgbAccum += lin * w;\n" +
            "            rgbWeightSum += w;\n" +
            "        }\n" +
            "        alphaAccum += s.a;\n" +
            "        alphaWeightSum += 1.0;\n" +
            "    }\n" +
            "    highp float outA = clamp(alphaAccum / max(alphaWeightSum, 0.0001), 0.0, 1.0);\n" +
            "    highp vec3 outLin = (rgbWeightSum > 0.0005) ? (rgbAccum / rgbWeightSum) : vec3(0.0);\n" +
            "    highp vec3 outSrgb = (outA > 0.0005) ? toSrgb(outLin) : vec3(0.0);\n" +
            "    gl_FragColor = vec4(outSrgb * outA, outA);\n" +
            "}\n";

    private float radius;
    private float bloomGain;
    private float threshold;
    private int texelSizeLocation = -1;
    private int radiusLocation = -1;
    private int bloomGainLocation = -1;
    private int thresholdLocation = -1;

    public GPUImageLensBokehFilter(float radius, float bloomGain, float threshold) {
        super(NO_FILTER_VERTEX_SHADER, LENS_BOKEH_FRAGMENT_SHADER);
        this.radius = radius;
        this.bloomGain = bloomGain;
        this.threshold = threshold;
    }

    @Override
    public void onInit() {
        super.onInit();
        texelSizeLocation = GLES20.glGetUniformLocation(getProgram(), "texelSize");
        radiusLocation = GLES20.glGetUniformLocation(getProgram(), "radius");
        bloomGainLocation = GLES20.glGetUniformLocation(getProgram(), "bloomGain");
        thresholdLocation = GLES20.glGetUniformLocation(getProgram(), "threshold");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        if (radiusLocation >= 0) setFloat(radiusLocation, radius);
        if (bloomGainLocation >= 0) setFloat(bloomGainLocation, bloomGain);
        if (thresholdLocation >= 0) setFloat(thresholdLocation, threshold);
    }

    @Override
    public void onOutputSizeChanged(int width, int height) {
        super.onOutputSizeChanged(width, height);
        if (texelSizeLocation >= 0) {
            setFloatVec2(texelSizeLocation, new float[]{1.0f / Math.max(1, width), 1.0f / Math.max(1, height)});
        }
    }
}
