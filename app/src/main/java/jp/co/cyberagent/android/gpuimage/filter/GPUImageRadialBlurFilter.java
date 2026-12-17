package jp.co.cyberagent.android.gpuimage.filter;

import android.graphics.PointF;
import android.opengl.GLES20;

/**
 * High-precision aspect-compensated Rotational Radial Blur in linear light with premultiplied
 * alpha preservation and golden-jittered orbital samples.
 */
public class GPUImageRadialBlurFilter extends GPUImageFilter {

    public static final String RADIAL_BLUR_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "uniform highp vec2 blurCenter;\n" +
            "uniform highp float strength;\n" +
            "uniform highp float aspectRatio;\n" +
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
            "    highp vec2 rel = textureCoordinate - blurCenter;\n" +
            "    rel.x *= aspectRatio;\n" +
            "    highp float maxAngle = clamp(strength, 0.0, 0.48);\n" +
            "    highp float jitter = fract(sin(mod(dot(textureCoordinate * 1024.0, vec2(12.9898, 78.233)), 6.2831853)) * 43758.5453) - 0.5;\n" +
            "    highp vec4 accum = vec4(0.0);\n" +
            "    highp float wSum = 0.0;\n" +
            "    for (int i = -10; i <= 10; i++) {\n" +
            "        highp float fi = (float(i) + jitter * 0.45) / 10.0;\n" +
            "        highp float ang = fi * maxAngle;\n" +
            "        highp float c = cos(ang);\n" +
            "        highp float s = sin(ang);\n" +
            "        highp vec2 rot = vec2(rel.x * c - rel.y * s, rel.x * s + rel.y * c);\n" +
            "        rot.x /= max(aspectRatio, 0.0001);\n" +
            "        highp vec2 uv = clamp(blurCenter + rot, 0.0, 1.0);\n" +
            "        highp vec4 samp = texture2D(inputImageTexture, uv);\n" +
            "        highp float w = exp(-1.5 * fi * fi);\n" +
            "        if (samp.a > 0.001) {\n" +
            "            highp vec3 straight = clamp(samp.rgb / samp.a, 0.0, 1.0);\n" +
            "            accum += vec4(toLinear(straight) * samp.a, samp.a) * w;\n" +
            "        }\n" +
            "        wSum += w;\n" +
            "    }\n" +
            "    highp vec4 norm = accum / max(wSum, 0.0001);\n" +
            "    highp float outA = clamp(norm.a, 0.0, 1.0);\n" +
            "    highp vec3 outRgb = (outA > 0.0005) ? toSrgb(norm.rgb / outA) : vec3(0.0);\n" +
            "    gl_FragColor = vec4(outRgb * outA, outA);\n" +
            "}\n";

    private PointF center;
    private float strength;
    private int centerLocation = -1;
    private int strengthLocation = -1;
    private int aspectLocation = -1;

    public GPUImageRadialBlurFilter(PointF center, float strength) {
        super(NO_FILTER_VERTEX_SHADER, RADIAL_BLUR_FRAGMENT_SHADER);
        this.center = center;
        this.strength = strength;
    }

    @Override
    public void onInit() {
        super.onInit();
        centerLocation = GLES20.glGetUniformLocation(getProgram(), "blurCenter");
        strengthLocation = GLES20.glGetUniformLocation(getProgram(), "strength");
        aspectLocation = GLES20.glGetUniformLocation(getProgram(), "aspectRatio");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        if (centerLocation >= 0 && center != null) setPoint(centerLocation, center);
        if (strengthLocation >= 0) setFloat(strengthLocation, strength);
    }

    @Override
    public void onOutputSizeChanged(int width, int height) {
        super.onOutputSizeChanged(width, height);
        if (aspectLocation >= 0) {
            setFloat(aspectLocation, width / (float) Math.max(1, height));
        }
    }
}
