/**
 * @author wysaid
 * @mail admin@wysaid.org
 */

package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;


public class GPUImageBilateralBlurFilter extends GPUImageFilter {
    public static final String BILATERAL_VERTEX_SHADER = "" +
            "attribute vec4 position;\n" +
            "attribute vec4 inputTextureCoordinate;\n" +

            "const int GAUSSIAN_SAMPLES = 9;\n" +

            "uniform vec2 singleStepOffset;\n" +

            "varying vec2 textureCoordinate;\n" +
            "varying vec2 blurCoordinates[GAUSSIAN_SAMPLES];\n" +

            "void main()\n" +
            "{\n" +
            "	gl_Position = position;\n" +
            "	textureCoordinate = inputTextureCoordinate.xy;\n" +

            "	int multiplier = 0;\n" +
            "	vec2 blurStep;\n" +

            "	for (int i = 0; i < GAUSSIAN_SAMPLES; i++)\n" +
            "	{\n" +
            "		multiplier = (i - ((GAUSSIAN_SAMPLES - 1) / 2));\n" +

            "		blurStep = float(multiplier) * singleStepOffset;\n" +
            "		blurCoordinates[i] = inputTextureCoordinate.xy + blurStep;\n" +
            "	}\n" +
            "}";

    public static final String BILATERAL_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "\n" +
            "const int GAUSSIAN_SAMPLES = 9;\n" +
            "\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "varying highp vec2 blurCoordinates[GAUSSIAN_SAMPLES];\n" +
            "\n" +
            "uniform highp float distanceNormalizationFactor;\n" +
            "\n" +
            "void main()\n" +
            "{\n" +
            "    highp vec4 centralColor = texture2D(inputImageTexture, blurCoordinates[4]);\n" +
            "    if (centralColor.a <= 0.001) {\n" +
            "        gl_FragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    highp vec3 centralStraight = clamp(centralColor.rgb / centralColor.a, 0.0, 1.0);\n" +
            "    highp float gaussianWeightTotal = 0.18;\n" +
            "    highp vec3 sumRgb = centralStraight * 0.18;\n" +
            "\n" +
            "    highp float weights[9];\n" +
            "    weights[0] = 0.05; weights[1] = 0.09; weights[2] = 0.12; weights[3] = 0.15;\n" +
            "    weights[4] = 0.18; weights[5] = 0.15; weights[6] = 0.12; weights[7] = 0.09; weights[8] = 0.05;\n" +
            "\n" +
            "    for (int i = 0; i < 9; i++) {\n" +
            "        if (i == 4) continue;\n" +
            "        highp vec4 sampleColor = texture2D(inputImageTexture, clamp(blurCoordinates[i], 0.0, 1.0));\n" +
            "        if (sampleColor.a <= 0.001) continue;\n" +
            "        highp vec3 sampleStraight = clamp(sampleColor.rgb / sampleColor.a, 0.0, 1.0);\n" +
            "        highp float dist = min(distance(centralStraight, sampleStraight) * distanceNormalizationFactor, 1.0);\n" +
            "        highp float gw = weights[i] * (1.0 - dist) * sampleColor.a;\n" +
            "        gaussianWeightTotal += gw;\n" +
            "        sumRgb += sampleStraight * gw;\n" +
            "    }\n" +
            "    highp vec3 outRgb = clamp(sumRgb / max(gaussianWeightTotal, 0.0001), 0.0, 1.0);\n" +
            "    gl_FragColor = vec4(outRgb * centralColor.a, centralColor.a);\n" +
            "}";

    private float distanceNormalizationFactor;
    private int disFactorLocation = -1;
    private int singleStepOffsetLocation = -1;

    public GPUImageBilateralBlurFilter() {
        this(8.0f);
    }

    public GPUImageBilateralBlurFilter(final float distanceNormalizationFactor) {
        super(BILATERAL_VERTEX_SHADER, BILATERAL_FRAGMENT_SHADER);
        this.distanceNormalizationFactor = distanceNormalizationFactor;
    }

    @Override
    public void onInit() {
        super.onInit();
        disFactorLocation = GLES20.glGetUniformLocation(getProgram(), "distanceNormalizationFactor");
        singleStepOffsetLocation = GLES20.glGetUniformLocation(getProgram(), "singleStepOffset");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setDistanceNormalizationFactor(distanceNormalizationFactor);
    }

    public void setDistanceNormalizationFactor(final float newValue) {
        distanceNormalizationFactor = newValue;
        if (isInitialized() && disFactorLocation >= 0) {
            setFloat(disFactorLocation, newValue);
        }
    }

    private void setTexelSize(final float w, final float h) {
        if (singleStepOffsetLocation >= 0) {
            setFloatVec2(singleStepOffsetLocation, new float[]{1.0f / Math.max(1.0f, w), 1.0f / Math.max(1.0f, h)});
        }
    }

    @Override
    public void onOutputSizeChanged(final int width, final int height) {
        super.onOutputSizeChanged(width, height);
        setTexelSize(width, height);
    }
}
