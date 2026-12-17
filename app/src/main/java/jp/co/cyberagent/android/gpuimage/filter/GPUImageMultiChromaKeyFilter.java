package jp.co.cyberagent.android.gpuimage.filter;

import android.graphics.Color;
import android.opengl.GLES20;

import java.util.List;

/**
 * Single-pass GPU multi-color Chroma Key filter matching ChromaKeyMath Euclidean RGB tolerance
 * and smoothstep edge feathering, with premultiplied-alpha awareness for Android ARGB_8888 bitmaps.
 */
public class GPUImageMultiChromaKeyFilter extends GPUImageFilter {

    private static final int MAX_COLORS = 8;

    public static final String MULTI_CHROMA_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "uniform int colorCount;\n" +
            "uniform highp vec3 targetColors[8];\n" +
            "uniform highp float hardDist;\n" +
            "uniform highp float featherWidth;\n" +
            "\n" +
            "void main() {\n" +
            "    highp vec4 orig = texture2D(inputImageTexture, textureCoordinate);\n" +
            "    if (orig.a <= 0.001 || colorCount <= 0) {\n" +
            "        gl_FragColor = orig;\n" +
            "        return;\n" +
            "    }\n" +
            "    highp vec3 straight = clamp(orig.rgb / orig.a, 0.0, 1.0);\n" +
            "    highp vec3 px255 = straight * 255.0;\n" +
            "    highp float minDistSq = 1e9;\n" +
            "    for (int i = 0; i < 8; i++) {\n" +
            "        if (i >= colorCount) break;\n" +
            "        highp vec3 diff = px255 - targetColors[i];\n" +
            "        highp float dSq = dot(diff, diff);\n" +
            "        if (dSq < minDistSq) minDistSq = dSq;\n" +
            "    }\n" +
            "    highp float dist = sqrt(minDistSq);\n" +
            "    if (dist <= hardDist) {\n" +
            "        gl_FragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    if (featherWidth <= 0.001 || dist >= hardDist + featherWidth) {\n" +
            "        gl_FragColor = orig;\n" +
            "        return;\n" +
            "    }\n" +
            "    highp float t = clamp((dist - hardDist) / featherWidth, 0.0, 1.0);\n" +
            "    highp float smoothAlpha = t * t * (3.0 - 2.0 * t);\n" +
            "    highp float newA = orig.a * smoothAlpha;\n" +
            "    gl_FragColor = vec4(straight * newA, newA);\n" +
            "}\n";

    private int locColorCount = -1;
    private int locTargetColors = -1;
    private int locHardDist = -1;
    private int locFeatherWidth = -1;

    private int colorCount = 1;
    private final float[] flatTargets = new float[MAX_COLORS * 3];
    private float hardDist = 44.167294f;
    private float featherWidth = 0f;

    public GPUImageMultiChromaKeyFilter() {
        super(NO_FILTER_VERTEX_SHADER, MULTI_CHROMA_FRAGMENT_SHADER);
    }

    public void setParams(int primaryColor, List<Integer> additionalColors, int tolerancePct, int smoothEdgesPct) {
        int[] cols;
        if (additionalColors == null || additionalColors.isEmpty()) {
            cols = new int[]{primaryColor};
        } else {
            int n = Math.min(MAX_COLORS, 1 + additionalColors.size());
            cols = new int[n];
            cols[0] = primaryColor;
            for (int i = 1; i < n; i++) {
                cols[i] = additionalColors.get(i - 1);
            }
        }
        setParamsArray(cols, tolerancePct, smoothEdgesPct);
    }

    public void setParamsArray(int[] targetColorsArgb, int tolerancePct, int smoothEdgesPct) {
        int count = targetColorsArgb == null ? 0 : Math.min(MAX_COLORS, targetColorsArgb.length);
        this.colorCount = Math.max(0, count);
        for (int i = 0; i < MAX_COLORS; i++) {
            int argb = (i < this.colorCount) ? targetColorsArgb[i] : 0;
            flatTargets[i * 3] = (float) Color.red(argb);
            flatTargets[i * 3 + 1] = (float) Color.green(argb);
            flatTargets[i * 3 + 2] = (float) Color.blue(argb);
        }
        int tol = Math.max(1, Math.min(100, tolerancePct));
        int smooth = Math.max(0, Math.min(100, smoothEdgesPct));
        this.hardDist = (tol / 100f) * 441.67294f;
        this.featherWidth = (smooth / 100f) * (255f * 0.65f);
        if (isInitialized()) {
            applyUniforms();
        }
    }

    @Override
    public void onInit() {
        super.onInit();
        locColorCount = GLES20.glGetUniformLocation(getProgram(), "colorCount");
        locTargetColors = GLES20.glGetUniformLocation(getProgram(), "targetColors");
        locHardDist = GLES20.glGetUniformLocation(getProgram(), "hardDist");
        locFeatherWidth = GLES20.glGetUniformLocation(getProgram(), "featherWidth");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        applyUniforms();
    }

    private void applyUniforms() {
        if (locColorCount >= 0) setInteger(locColorCount, colorCount);
        if (locHardDist >= 0) setFloat(locHardDist, hardDist);
        if (locFeatherWidth >= 0) setFloat(locFeatherWidth, featherWidth);
        if (locTargetColors >= 0) {
            runOnDraw(new Runnable() {
                @Override
                public void run() {
                    GLES20.glUniform3fv(locTargetColors, MAX_COLORS, flatTargets, 0);
                }
            });
        }
    }
}
