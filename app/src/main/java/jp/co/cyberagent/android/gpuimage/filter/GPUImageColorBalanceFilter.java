package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

/**
 * Created by edward_chiang on 13/10/16.
 */
public class GPUImageColorBalanceFilter extends GPUImageFilter {

    public static final String GPU_IMAGE_COLOR_BALANCE_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "uniform highp vec3 shadowsShift;\n" +
            "uniform highp vec3 midtonesShift;\n" +
            "uniform highp vec3 highlightsShift;\n" +
            "uniform int preserveLuminosity;\n" +
            "highp vec3 RGBToHSL(highp vec3 color)\n" +
            "{\n" +
            "highp vec3 hsl;\n" +
            "highp float fmin = min(min(color.r, color.g), color.b);\n" +
            "highp float fmax = max(max(color.r, color.g), color.b);\n" +
            "highp float delta = fmax - fmin;\n" +
            "hsl.z = (fmax + fmin) / 2.0;\n" +
            "if (delta == 0.0)\n" +
            "{\n" +
            "    hsl.x = 0.0;\n" +
            "    hsl.y = 0.0;\n" +
            "}\n" +
            "else\n" +
            "{\n" +
            "    if (hsl.z < 0.5)\n" +
            "        hsl.y = delta / max(fmax + fmin, 0.0001);\n" +
            "    else\n" +
            "        hsl.y = delta / max(2.0 - fmax - fmin, 0.0001);\n" +
            "\n" +
            "    highp float deltaR = (((fmax - color.r) / 6.0) + (delta / 2.0)) / delta;\n" +
            "    highp float deltaG = (((fmax - color.g) / 6.0) + (delta / 2.0)) / delta;\n" +
            "    highp float deltaB = (((fmax - color.b) / 6.0) + (delta / 2.0)) / delta;\n" +
            "\n" +
            "    if (color.r == fmax )\n" +
            "        hsl.x = deltaB - deltaG;\n" +
            "    else if (color.g == fmax)\n" +
            "        hsl.x = (1.0 / 3.0) + deltaR - deltaB;\n" +
            "    else if (color.b == fmax)\n" +
            "        hsl.x = (2.0 / 3.0) + deltaG - deltaR;\n" +
            "\n" +
            "    if (hsl.x < 0.0)\n" +
            "        hsl.x += 1.0;\n" +
            "    else if (hsl.x > 1.0)\n" +
            "        hsl.x -= 1.0;\n" +
            "}\n" +
            "\n" +
            "return hsl;\n" +
            "}\n" +
            "\n" +
            "highp float HueToRGB(highp float f1, highp float f2, highp float hue)\n" +
            "{\n" +
            "    if (hue < 0.0)\n" +
            "        hue += 1.0;\n" +
            "    else if (hue > 1.0)\n" +
            "        hue -= 1.0;\n" +
            "    highp float res;\n" +
            "    if ((6.0 * hue) < 1.0)\n" +
            "        res = f1 + (f2 - f1) * 6.0 * hue;\n" +
            "    else if ((2.0 * hue) < 1.0)\n" +
            "        res = f2;\n" +
            "    else if ((3.0 * hue) < 2.0)\n" +
            "        res = f1 + (f2 - f1) * ((2.0 / 3.0) - hue) * 6.0;\n" +
            "    else\n" +
            "        res = f1;\n" +
            "    return res;\n" +
            "}\n" +
            "\n" +
            "highp vec3 HSLToRGB(highp vec3 hsl)\n" +
            "{\n" +
            "    highp vec3 rgb;\n" +
            "    if (hsl.y == 0.0)\n" +
            "        rgb = vec3(hsl.z);\n" +
            "    else\n" +
            "    {\n" +
            "        highp float f2;\n" +
            "        if (hsl.z < 0.5)\n" +
            "            f2 = hsl.z * (1.0 + hsl.y);\n" +
            "        else\n" +
            "            f2 = (hsl.z + hsl.y) - (hsl.y * hsl.z);\n" +
            "        highp float f1 = 2.0 * hsl.z - f2;\n" +
            "        rgb.r = HueToRGB(f1, f2, hsl.x + (1.0/3.0));\n" +
            "        rgb.g = HueToRGB(f1, f2, hsl.x);\n" +
            "        rgb.b = HueToRGB(f1, f2, hsl.x - (1.0/3.0));\n" +
            "    }\n" +
            "    return rgb;\n" +
            "}\n" +
            "\n" +
            "highp float RGBToL(highp vec3 color)\n" +
            "{\n" +
            "    highp float fmin = min(min(color.r, color.g), color.b);\n" +
            "    highp float fmax = max(max(color.r, color.g), color.b);\n" +
            "    return (fmax + fmin) / 2.0;\n" +
            "}\n" +
            "\n" +
            "void main()\n" +
            "{\n" +
            "    highp vec4 textureColor = texture2D(inputImageTexture, textureCoordinate);\n" +
            "    if (textureColor.a <= 0.001) {\n" +
            "        gl_FragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    highp vec3 straight = clamp(textureColor.rgb / textureColor.a, 0.0, 1.0);\n" +
            "    highp vec3 lightness = straight;\n" +
            "\n" +
            "    const highp float a = 0.25;\n" +
            "    const highp float b = 0.333;\n" +
            "    const highp float scale = 0.7;\n" +
            "\n" +
            "    highp vec3 shadows = shadowsShift * (clamp((lightness - b) / -a + 0.5, 0.0, 1.0) * scale);\n" +
            "    highp vec3 midtones = midtonesShift * (clamp((lightness - b) / a + 0.5, 0.0, 1.0) *\n" +
            "        clamp((lightness + b - 1.0) / -a + 0.5, 0.0, 1.0) * scale);\n" +
            "    highp vec3 highlights = highlightsShift * (clamp((lightness + b - 1.0) / a + 0.5, 0.0, 1.0) * scale);\n" +
            "\n" +
            "    highp vec3 newColor = clamp(straight + shadows + midtones + highlights, 0.0, 1.0);\n" +
            "\n" +
            "    if (preserveLuminosity != 0) {\n" +
            "        highp vec3 newHSL = RGBToHSL(newColor);\n" +
            "        highp float oldLum = RGBToL(straight);\n" +
            "        highp vec3 outStraight = clamp(HSLToRGB(vec3(newHSL.x, newHSL.y, oldLum)), 0.0, 1.0);\n" +
            "        gl_FragColor = vec4(outStraight * textureColor.a, textureColor.a);\n" +
            "    } else {\n" +
            "        gl_FragColor = vec4(newColor * textureColor.a, textureColor.a);\n" +
            "    }\n" +
            "}\n";

    private int shadowsLocation;
    private int midtonesLocation;
    private int highlightsLocation;
    private int preserveLuminosityLocation;

    private float[] showdows;
    private float[] midtones;
    private float[] highlights;
    private boolean preserveLuminosity;


    public GPUImageColorBalanceFilter() {
        super(NO_FILTER_VERTEX_SHADER, GPU_IMAGE_COLOR_BALANCE_FRAGMENT_SHADER);
        this.showdows = new float[]{0.0f, 0.0f, 0.0f};
        this.midtones = new float[]{0.0f, 0.0f, 0.0f};
        this.highlights = new float[]{0.0f, 0.0f, 0.0f};
        this.preserveLuminosity = true;
    }

    @Override
    public void onInit() {
        super.onInit();
        shadowsLocation = GLES20.glGetUniformLocation(getProgram(), "shadowsShift");
        midtonesLocation = GLES20.glGetUniformLocation(getProgram(), "midtonesShift");
        highlightsLocation = GLES20.glGetUniformLocation(getProgram(), "highlightsShift");
        preserveLuminosityLocation = GLES20.glGetUniformLocation(getProgram(), "preserveLuminosity");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setMidtones(midtones);
        setShowdows(showdows);
        setHighlights(highlights);
        setPreserveLuminosity(preserveLuminosity);
    }

    public void setShowdows(float[] showdows) {
        this.showdows = showdows;
        setFloatVec3(shadowsLocation, showdows);
    }

    public void setMidtones(float[] midtones) {
        this.midtones = midtones;
        setFloatVec3(midtonesLocation, midtones);
    }

    public void setHighlights(float[] highlights) {
        this.highlights = highlights;
        setFloatVec3(highlightsLocation, highlights);
    }

    public void setPreserveLuminosity(boolean preserveLuminosity) {
        this.preserveLuminosity = preserveLuminosity;
        setInteger(preserveLuminosityLocation, preserveLuminosity ? 1 : 0);
    }
}
