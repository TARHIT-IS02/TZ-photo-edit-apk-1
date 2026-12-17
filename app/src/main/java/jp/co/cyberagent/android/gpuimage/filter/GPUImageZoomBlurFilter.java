package jp.co.cyberagent.android.gpuimage.filter;

import android.graphics.PointF;
import android.opengl.GLES20;

public class GPUImageZoomBlurFilter extends GPUImageFilter {
    public static final String ZOOM_BLUR_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "\n" +
            "uniform highp vec2 blurCenter;\n" +
            "uniform highp float blurSize;\n" +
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
            "void main()\n" +
            "{\n" +
            "    highp vec2 dir = blurCenter - textureCoordinate;\n" +
            "    highp float maxScale = clamp(blurSize * 0.042, 0.0, 0.35);\n" +
            "    highp vec4 accum = vec4(0.0);\n" +
            "    highp float wSum = 0.0;\n" +
            "    highp float jitter = fract(sin(mod(dot(textureCoordinate * 1024.0, vec2(12.9898, 78.233)), 6.2831853)) * 43758.5453) - 0.5;\n" +
            "    for (int i = -10; i <= 10; i++) {\n" +
            "        highp float fi = (float(i) + jitter * 0.45) / 10.0;\n" +
            "        highp float w = exp(-1.6 * fi * fi);\n" +
            "        highp vec2 uv = clamp(textureCoordinate + dir * (fi * maxScale), 0.0, 1.0);\n" +
            "        highp vec4 s = texture2D(inputImageTexture, uv);\n" +
            "        if (s.a > 0.001) {\n" +
            "            highp vec3 straight = clamp(s.rgb / s.a, 0.0, 1.0);\n" +
            "            accum += vec4(toLinear(straight) * s.a, s.a) * w;\n" +
            "        }\n" +
            "        wSum += w;\n" +
            "    }\n" +
            "    highp vec4 norm = accum / max(wSum, 0.0001);\n" +
            "    highp float outA = clamp(norm.a, 0.0, 1.0);\n" +
            "    highp vec3 outRgb = (outA > 0.0005) ? toSrgb(norm.rgb / outA) : vec3(0.0);\n" +
            "    gl_FragColor = vec4(outRgb * outA, outA);\n" +
            "}\n";

    private PointF blurCenter;
    private int blurCenterLocation = -1;
    private float blurSize;
    private int blurSizeLocation = -1;

    public GPUImageZoomBlurFilter() {
        this(new PointF(0.5f, 0.5f), 1.0f);
    }

    public GPUImageZoomBlurFilter(PointF blurCenter, float blurSize) {
        super(NO_FILTER_VERTEX_SHADER, ZOOM_BLUR_FRAGMENT_SHADER);
        this.blurCenter = blurCenter;
        this.blurSize = blurSize;
    }

    @Override
    public void onInit() {
        super.onInit();
        blurCenterLocation = GLES20.glGetUniformLocation(getProgram(), "blurCenter");
        blurSizeLocation = GLES20.glGetUniformLocation(getProgram(), "blurSize");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setBlurCenter(blurCenter);
        setBlurSize(blurSize);
    }

    public void setBlurCenter(final PointF blurCenter) {
        this.blurCenter = blurCenter;
        if (isInitialized() && blurCenterLocation >= 0 && blurCenter != null) {
            setPoint(blurCenterLocation, blurCenter);
        }
    }

    public void setBlurSize(final float blurSize) {
        this.blurSize = blurSize;
        if (isInitialized() && blurSizeLocation >= 0) {
            setFloat(blurSizeLocation, blurSize);
        }
    }
}
