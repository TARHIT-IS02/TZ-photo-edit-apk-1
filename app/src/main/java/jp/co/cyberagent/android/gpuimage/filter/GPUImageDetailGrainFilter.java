package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

/**
 * Single-pass GPU Details (Clarity / local midtone contrast) and Film Grain filter
 * for Image layers, with premultiplied-alpha safety and edge overshoot clamping.
 */
public class GPUImageDetailGrainFilter extends GPUImageFilter {

    public static final String DETAIL_GRAIN_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "\n" +
            "uniform highp float imageWidthFactor;\n" +
            "uniform highp float imageHeightFactor;\n" +
            "uniform highp float texWidth;\n" +
            "uniform highp float texHeight;\n" +
            "uniform highp float details;\n" +
            "uniform highp float grain;\n" +
            "\n" +
            "highp vec3 unpremulOrFallback(highp vec4 s, highp vec3 fallback) {\n" +
            "    if (s.a <= 0.001) return fallback;\n" +
            "    return mix(fallback, clamp(s.rgb / s.a, 0.0, 1.0), smoothstep(0.02, 0.25, s.a));\n" +
            "}\n" +
            "\n" +
            "highp float hash21(highp vec2 p) {\n" +
            "    p = fract(p * vec2(123.34, 456.21));\n" +
            "    p += dot(p, p + 45.32);\n" +
            "    return fract(p.x * p.y);\n" +
            "}\n" +
            "\n" +
            "highp float softGrainNoise(highp vec2 uv, highp float aspect) {\n" +
            "    highp vec2 grid = vec2(680.0, max(120.0, 680.0 / max(aspect, 0.2)));\n" +
            "    highp vec2 p = uv * grid;\n" +
            "    highp vec2 i = floor(p);\n" +
            "    highp vec2 f = fract(p);\n" +
            "    f = f * f * (3.0 - 2.0 * f);\n" +
            "    highp float a = hash21(i);\n" +
            "    highp float b = hash21(i + vec2(1.0, 0.0));\n" +
            "    highp float c = hash21(i + vec2(0.0, 1.0));\n" +
            "    highp float d = hash21(i + vec2(1.0, 1.0));\n" +
            "    highp float coarse = mix(mix(a, b, f.x), mix(c, d, f.x), f.y);\n" +
            "    highp float fine = hash21(floor(p * 1.85 + vec2(19.7, 7.3)));\n" +
            "    return ((coarse * 0.65 + fine * 0.35) - 0.5) * 2.0;\n" +
            "}\n" +
            "\n" +
            "void main() {\n" +
            "    highp vec4 orig = texture2D(inputImageTexture, textureCoordinate);\n" +
            "    if (orig.a <= 0.001) {\n" +
            "        gl_FragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    highp vec3 center = clamp(orig.rgb / orig.a, 0.0, 1.0);\n" +
            "    highp vec3 color = center;\n" +
            "\n" +
            "    if (abs(details) > 0.001) {\n" +
            "        highp vec2 step1 = vec2(imageWidthFactor, imageHeightFactor) * 1.4;\n" +
            "        highp vec2 step2 = vec2(imageWidthFactor, imageHeightFactor) * 3.0;\n" +
            "\n" +
            "        highp vec3 n1 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate + vec2(step1.x, 0.0), 0.0, 1.0)), center);\n" +
            "        highp vec3 n2 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate - vec2(step1.x, 0.0), 0.0, 1.0)), center);\n" +
            "        highp vec3 n3 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate + vec2(0.0, step1.y), 0.0, 1.0)), center);\n" +
            "        highp vec3 n4 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate - vec2(0.0, step1.y), 0.0, 1.0)), center);\n" +
            "\n" +
            "        highp vec3 w1 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate + vec2(step2.x, step2.y), 0.0, 1.0)), center);\n" +
            "        highp vec3 w2 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-step2.x, step2.y), 0.0, 1.0)), center);\n" +
            "        highp vec3 w3 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate + vec2(step2.x, -step2.y), 0.0, 1.0)), center);\n" +
            "        highp vec3 w4 = unpremulOrFallback(texture2D(inputImageTexture, clamp(textureCoordinate + vec2(-step2.x, -step2.y), 0.0, 1.0)), center);\n" +
            "\n" +
            "        highp vec3 avgFine = (n1 + n2 + n3 + n4) * 0.25;\n" +
            "        highp vec3 avgWide = (w1 + w2 + w3 + w4) * 0.25;\n" +
            "        highp float luma = dot(center, vec3(0.2126, 0.7152, 0.0722));\n" +
            "        highp float midWeight = 1.0 - abs(luma - 0.5) * 0.55;\n" +
            "\n" +
            "        if (details > 0.0) {\n" +
            "            highp vec3 fineDetail = center - avgFine;\n" +
            "            highp vec3 clarityDetail = center - avgWide;\n" +
            "            highp vec3 boosted = center + (fineDetail * 1.15 + clarityDetail * 0.85) * (details * 1.35 * midWeight);\n" +
            "            highp vec3 minN = min(center, min(min(n1, n2), min(n3, n4)));\n" +
            "            highp vec3 maxN = max(center, max(max(n1, n2), max(n3, n4)));\n" +
            "            highp vec3 margin = (maxN - minN) * (0.28 + 0.32 * details) + vec3(0.025 * details);\n" +
            "            color = clamp(boosted, max(vec3(0.0), minN - margin), min(vec3(1.0), maxN + margin));\n" +
            "        } else {\n" +
            "            highp float softAmt = clamp(-details * 0.75, 0.0, 0.75);\n" +
            "            highp vec3 smoothRef = mix(avgFine, avgWide, 0.45);\n" +
            "            color = mix(center, smoothRef, softAmt);\n" +
            "        }\n" +
            "    }\n" +
            "\n" +
            "    if (grain > 0.001) {\n" +
            "        highp float aspect = texWidth / max(texHeight, 1.0);\n" +
            "        highp float luma = dot(color, vec3(0.2126, 0.7152, 0.0722));\n" +
            "        highp float diff = clamp(luma * 2.0 - 1.0, -1.0, 1.0);\n" +
            "        highp float toneMask = 0.35 + 0.65 * (1.0 - diff * diff);\n" +
            "        highp float n = softGrainNoise(textureCoordinate, aspect);\n" +
            "        color = clamp(color + vec3(n * grain * 0.14 * toneMask), 0.0, 1.0);\n" +
            "    }\n" +
            "\n" +
            "    gl_FragColor = vec4(clamp(color, 0.0, 1.0) * orig.a, orig.a);\n" +
            "}";

    private float details;
    private float grain;
    private int outputWidth = 1024;
    private int outputHeight = 1024;

    private int locDetails = -1;
    private int locGrain = -1;
    private int locImageWidthFactor = -1;
    private int locImageHeightFactor = -1;
    private int locTexWidth = -1;
    private int locTexHeight = -1;

    public GPUImageDetailGrainFilter() {
        this(0f, 0f);
    }

    public GPUImageDetailGrainFilter(float details, float grain) {
        super(NO_FILTER_VERTEX_SHADER, DETAIL_GRAIN_FRAGMENT_SHADER);
        this.details = details;
        this.grain = grain;
    }

    public void setParams(float details, float grain) {
        this.details = details;
        this.grain = grain;
        if (isInitialized()) {
            updateUniforms();
        }
    }

    @Override
    public void onInit() {
        super.onInit();
        locDetails = GLES20.glGetUniformLocation(getProgram(), "details");
        locGrain = GLES20.glGetUniformLocation(getProgram(), "grain");
        locImageWidthFactor = GLES20.glGetUniformLocation(getProgram(), "imageWidthFactor");
        locImageHeightFactor = GLES20.glGetUniformLocation(getProgram(), "imageHeightFactor");
        locTexWidth = GLES20.glGetUniformLocation(getProgram(), "texWidth");
        locTexHeight = GLES20.glGetUniformLocation(getProgram(), "texHeight");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        updateUniforms();
    }

    @Override
    public void onOutputSizeChanged(int width, int height) {
        super.onOutputSizeChanged(width, height);
        outputWidth = Math.max(1, width);
        outputHeight = Math.max(1, height);
        if (locImageWidthFactor >= 0) setFloat(locImageWidthFactor, 1.0f / outputWidth);
        if (locImageHeightFactor >= 0) setFloat(locImageHeightFactor, 1.0f / outputHeight);
        if (locTexWidth >= 0) setFloat(locTexWidth, (float) outputWidth);
        if (locTexHeight >= 0) setFloat(locTexHeight, (float) outputHeight);
    }

    private void updateUniforms() {
        if (locDetails >= 0) setFloat(locDetails, details);
        if (locGrain >= 0) setFloat(locGrain, grain);
    }
}
