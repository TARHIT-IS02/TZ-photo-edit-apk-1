/*
 * Copyright (C) 2018 CyberAgent, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package jp.co.cyberagent.android.gpuimage.filter;

import android.opengl.GLES20;

/**
 * Upgraded high-precision Emboss filter using isotropic 3x3 Scharr height-gradient normals,
 * curvature ambient occlusion (from ReliefLight / HeightAmbientOcclusion), linear-light
 * Blinn-Phong directional lighting, highlight roll-off, and TPDF micro-dithering.
 * Preserves full public API compatibility (`setIntensity`, `getIntensity`, `setLightAngle`,
 * `setAmbient`, `setHardness`, `setBevelSmoothness`).
 */
public class GPUImageEmbossFilter extends GPUImage3x3TextureSamplingFilter {

    public static final String EMBOSS_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "uniform highp float intensity;\n" +
            "uniform highp vec2 lightDir;\n" +
            "uniform highp float ambient;\n" +
            "uniform highp float hardness;\n" +
            "\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "varying highp vec2 leftTextureCoordinate;\n" +
            "varying highp vec2 rightTextureCoordinate;\n" +
            "varying highp vec2 topTextureCoordinate;\n" +
            "varying highp vec2 topLeftTextureCoordinate;\n" +
            "varying highp vec2 topRightTextureCoordinate;\n" +
            "varying highp vec2 bottomTextureCoordinate;\n" +
            "varying highp vec2 bottomLeftTextureCoordinate;\n" +
            "varying highp vec2 bottomRightTextureCoordinate;\n" +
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
            "highp float sampleHeight(highp vec2 uv) {\n" +
            "    highp vec4 s = texture2D(inputImageTexture, clamp(uv, 0.0, 1.0));\n" +
            "    if (s.a <= 0.001) return 0.0;\n" +
            "    highp vec3 straight = clamp(s.rgb / s.a, 0.0, 1.0);\n" +
            "    highp vec3 lin = toLinear(straight);\n" +
            "    highp float lum = dot(lin, vec3(0.2126, 0.7152, 0.0722));\n" +
            "    return lum * s.a;\n" +
            "}\n" +
            "highp float tpdfDither(highp vec2 uv) {\n" +
            "    highp float r1 = fract(sin(mod(dot(uv * 2048.0, vec2(12.9898, 78.233)), 6.2831853)) * 43758.5453);\n" +
            "    highp float r2 = fract(sin(mod(dot(uv * 2048.0 + vec2(17.0, 31.0), vec2(39.3468, 11.135)), 6.2831853)) * 43758.5453);\n" +
            "    return (r1 - r2) * (0.45 / 255.0);\n" +
            "}\n" +
            "\n" +
            "void main()\n" +
            "{\n" +
            "    highp vec4 center = texture2D(inputImageTexture, textureCoordinate);\n" +
            "    if (center.a <= 0.001) {\n" +
            "        gl_FragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    highp float hC  = sampleHeight(textureCoordinate);\n" +
            "    highp float hL  = sampleHeight(leftTextureCoordinate);\n" +
            "    highp float hR  = sampleHeight(rightTextureCoordinate);\n" +
            "    highp float hT  = sampleHeight(topTextureCoordinate);\n" +
            "    highp float hB  = sampleHeight(bottomTextureCoordinate);\n" +
            "    highp float hTL = sampleHeight(topLeftTextureCoordinate);\n" +
            "    highp float hTR = sampleHeight(topRightTextureCoordinate);\n" +
            "    highp float hBL = sampleHeight(bottomLeftTextureCoordinate);\n" +
            "    highp float hBR = sampleHeight(bottomRightTextureCoordinate);\n" +
            "\n" +
            "    // Isotropic 3x3 Scharr gradient (weights 3, 10, 3 -> sum 16/32)\n" +
            "    highp float gx = ((hTR + hBR - hTL - hBL) * 3.0 + (hR - hL) * 10.0) / 32.0;\n" +
            "    highp float gy = ((hBL + hBR - hTL - hTR) * 3.0 + (hB - hT) * 10.0) / 32.0;\n" +
            "    highp float gradScale = clamp(intensity, 0.0, 3.5) * mix(2.2, 4.4, clamp(hardness, 0.0, 1.0));\n" +
            "    highp vec3 N = normalize(vec3(-gx * gradScale, -gy * gradScale, 1.0));\n" +
            "\n" +
            "    // Curvature cavity ambient occlusion from HeightAmbientOcclusion\n" +
            "    highp float avgRing = (hL + hR + hT + hB) * 0.25;\n" +
            "    highp float cavity = clamp((avgRing - hC) * (2.4 + intensity * 1.1), 0.0, 0.42);\n" +
            "    highp float ao = 1.0 - cavity;\n" +
            "\n" +
            "    highp float lz = mix(0.72, 0.56, clamp(hardness, 0.0, 1.0));\n" +
            "    highp vec3 L = normalize(vec3(lightDir.x, lightDir.y, lz));\n" +
            "    highp vec3 V = vec3(0.0, 0.0, 1.0);\n" +
            "    highp vec3 H = normalize(L + V);\n" +
            "\n" +
            "    highp float nDotL = dot(N, L);\n" +
            "    highp float wrapDiff = clamp((nDotL + 0.35) / 1.35, 0.0, 1.0);\n" +
            "    highp float shininess = mix(10.0, 42.0, clamp(hardness, 0.0, 1.0));\n" +
            "    highp float ndoth = max(dot(N, H), 0.0);\n" +
            "    highp float specPow = (ndoth > 0.0001) ? pow(ndoth, shininess) : 0.0;\n" +
            "    highp float slopeEnergy = clamp(length(vec2(gx, gy)) * gradScale * 1.4, 0.0, 1.0);\n" +
            "    highp float spec = specPow * slopeEnergy * mix(0.14, 0.48, clamp(hardness, 0.0, 1.0)) * clamp(intensity, 0.0, 2.0);\n" +
            "\n" +
            "    highp vec3 baseStraight = clamp(center.rgb / center.a, 0.0, 1.0);\n" +
            "    highp vec3 baseLin = toLinear(baseStraight);\n" +
            "    highp float ambFloor = clamp(ambient, 0.2, 1.4) * 0.62;\n" +
            "    highp float lightFactor = ambFloor * ao + wrapDiff * mix(0.45, 0.85, clamp(intensity * 0.5, 0.0, 1.0));\n" +
            "    highp vec3 reliefColor = baseLin * lightFactor + vec3(spec);\n" +
            "\n" +
            "    // Soft highlight roll-off to preserve color fidelity without hard clipping\n" +
            "    highp float peak = max(reliefColor.r, max(reliefColor.g, reliefColor.b));\n" +
            "    if (peak > 0.94) {\n" +
            "        highp float comp = 0.94 + 0.06 * ((peak - 0.94) / ((peak - 0.94) + 0.18));\n" +
            "        reliefColor *= comp / max(peak, 0.0001);\n" +
            "    }\n" +
            "    highp vec3 outSrgb = clamp(toSrgb(reliefColor) + vec3(tpdfDither(textureCoordinate)), 0.0, 1.0);\n" +
            "    gl_FragColor = vec4(outSrgb * center.a, center.a);\n" +
            "}";

    private float intensity;
    private float lightAngle = 135f;
    private float ambient = 0.65f;
    private float hardness = 0.5f;
    private float bevelSmoothness = 1.0f;

    private int intensityLocation = -1;
    private int lightDirLocation = -1;
    private int ambientLocation = -1;
    private int hardnessLocation = -1;

    public GPUImageEmbossFilter() {
        this(1.0f);
    }

    public GPUImageEmbossFilter(final float intensity) {
        super(EMBOSS_FRAGMENT_SHADER);
        this.intensity = intensity;
    }

    @Override
    public void onInit() {
        super.onInit();
        intensityLocation = GLES20.glGetUniformLocation(getProgram(), "intensity");
        lightDirLocation = GLES20.glGetUniformLocation(getProgram(), "lightDir");
        ambientLocation = GLES20.glGetUniformLocation(getProgram(), "ambient");
        hardnessLocation = GLES20.glGetUniformLocation(getProgram(), "hardness");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setIntensity(intensity);
        setLightAngle(lightAngle);
        setAmbient(ambient);
        setHardness(hardness);
        setLineSize(bevelSmoothness);
    }

    public void setIntensity(final float intensity) {
        this.intensity = intensity;
        if (isInitialized() && intensityLocation >= 0) {
            setFloat(intensityLocation, intensity);
        }
    }

    public float getIntensity() {
        return intensity;
    }

    public void setLightAngle(final float lightAngle) {
        this.lightAngle = lightAngle;
        if (isInitialized() && lightDirLocation >= 0) {
            double rad = Math.toRadians(lightAngle);
            setFloatVec2(lightDirLocation, new float[]{(float) Math.cos(rad), (float) Math.sin(rad)});
        }
    }

    public void setAmbient(final float ambient) {
        this.ambient = ambient;
        if (isInitialized() && ambientLocation >= 0) {
            setFloat(ambientLocation, ambient);
        }
    }

    public void setHardness(final float hardness) {
        this.hardness = hardness;
        if (isInitialized() && hardnessLocation >= 0) {
            setFloat(hardnessLocation, hardness);
        }
    }

    public void setBevelSmoothness(final float bevelSmoothness) {
        this.bevelSmoothness = Math.max(0.5f, bevelSmoothness);
        setLineSize(this.bevelSmoothness);
    }
}
