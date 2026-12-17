package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

/**
 * Premultiplied-alpha linear mix between two textures: mix(base, filtered, mixFactor).
 * Eliminates CPU getPixels/setPixels blendPixelArrays after GPU blur passes on API <= 32.
 */
public class GPUImageStrengthMixFilter extends GPUImageTwoInputFilter {

    public static final String STRENGTH_MIX_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "varying highp vec2 textureCoordinate2;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "uniform sampler2D inputImageTexture2;\n" +
            "uniform highp float mixFactor;\n" +
            "\n" +
            "void main() {\n" +
            "    highp vec4 a = texture2D(inputImageTexture, textureCoordinate);\n" +
            "    highp vec4 b = texture2D(inputImageTexture2, textureCoordinate2);\n" +
            "    gl_FragColor = mix(a, b, clamp(mixFactor, 0.0, 1.0));\n" +
            "}\n";

    private int mixLocation = -1;
    private float mixFactor;

    public GPUImageStrengthMixFilter(float mixFactor) {
        super(STRENGTH_MIX_FRAGMENT_SHADER);
        this.mixFactor = mixFactor;
    }

    @Override
    public void onInit() {
        super.onInit();
        mixLocation = GLES20.glGetUniformLocation(getProgram(), "mixFactor");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setMixFactor(mixFactor);
    }

    public void setMixFactor(float mixFactor) {
        this.mixFactor = mixFactor;
        if (mixLocation >= 0) {
            setFloat(mixLocation, mixFactor);
        }
    }
}
