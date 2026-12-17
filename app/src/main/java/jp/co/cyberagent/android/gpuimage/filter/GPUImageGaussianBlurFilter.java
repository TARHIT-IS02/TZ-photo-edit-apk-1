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

/**
 * A more generalized 9x9 Gaussian blur filter
 * blurSize value ranging from 0.0 on up, with a default of 1.0
 */
public class GPUImageGaussianBlurFilter extends GPUImageTwoPassTextureSamplingFilter {
    public static final String VERTEX_SHADER =
            "attribute vec4 position;\n" +
                    "attribute vec4 inputTextureCoordinate;\n" +
                    "\n" +
                    "const int GAUSSIAN_SAMPLES = 9;\n" +
                    "\n" +
                    "uniform float texelWidthOffset;\n" +
                    "uniform float texelHeightOffset;\n" +
                    "\n" +
                    "varying vec2 textureCoordinate;\n" +
                    "varying vec2 blurCoordinates[GAUSSIAN_SAMPLES];\n" +
                    "\n" +
                    "void main()\n" +
                    "{\n" +
                    "	gl_Position = position;\n" +
                    "	textureCoordinate = inputTextureCoordinate.xy;\n" +
                    "	\n" +
                    "	// Calculate the positions for the blur\n" +
                    "	int multiplier = 0;\n" +
                    "	vec2 blurStep;\n" +
                    "   vec2 singleStepOffset = vec2(texelHeightOffset, texelWidthOffset);\n" +
                    "    \n" +
                    "	for (int i = 0; i < GAUSSIAN_SAMPLES; i++)\n" +
                    "   {\n" +
                    "		multiplier = (i - ((GAUSSIAN_SAMPLES - 1) / 2));\n" +
                    "       // Blur in x (horizontal)\n" +
                    "       blurStep = float(multiplier) * singleStepOffset;\n" +
                    "		blurCoordinates[i] = inputTextureCoordinate.xy + blurStep;\n" +
                    "	}\n" +
                    "}\n";

    public static final String FRAGMENT_SHADER =
            "precision highp float;\n" +
                    "uniform sampler2D inputImageTexture;\n" +
                    "\n" +
                    "const int GAUSSIAN_SAMPLES = 9;\n" +
                    "\n" +
                    "varying highp vec2 textureCoordinate;\n" +
                    "varying highp vec2 blurCoordinates[GAUSSIAN_SAMPLES];\n" +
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
                    "highp vec4 samplePremul(highp vec2 uv) {\n" +
                    "    highp vec4 s = texture2D(inputImageTexture, clamp(uv, 0.0, 1.0));\n" +
                    "    if (s.a <= 0.001) return vec4(0.0);\n" +
                    "    highp vec3 straight = clamp(s.rgb / s.a, 0.0, 1.0);\n" +
                    "    return vec4(toLinear(straight) * s.a, s.a);\n" +
                    "}\n" +
                    "\n" +
                    "void main()\n" +
                    "{\n" +
                    "    highp vec4 accum = vec4(0.0);\n" +
                    "    accum += samplePremul(blurCoordinates[0]) * 0.05;\n" +
                    "    accum += samplePremul(blurCoordinates[1]) * 0.09;\n" +
                    "    accum += samplePremul(blurCoordinates[2]) * 0.12;\n" +
                    "    accum += samplePremul(blurCoordinates[3]) * 0.15;\n" +
                    "    accum += samplePremul(blurCoordinates[4]) * 0.18;\n" +
                    "    accum += samplePremul(blurCoordinates[5]) * 0.15;\n" +
                    "    accum += samplePremul(blurCoordinates[6]) * 0.12;\n" +
                    "    accum += samplePremul(blurCoordinates[7]) * 0.09;\n" +
                    "    accum += samplePremul(blurCoordinates[8]) * 0.05;\n" +
                    "\n" +
                    "    highp float outA = clamp(accum.a, 0.0, 1.0);\n" +
                    "    highp vec3 outRgb = (outA > 0.0005) ? toSrgb(accum.rgb / outA) : vec3(0.0);\n" +
                    "    gl_FragColor = vec4(outRgb * outA, outA);\n" +
                    "}";

    protected float blurSize;

    public GPUImageGaussianBlurFilter() {
        this(1f);
    }

    public GPUImageGaussianBlurFilter(float blurSize) {
        super(VERTEX_SHADER, FRAGMENT_SHADER, VERTEX_SHADER, FRAGMENT_SHADER);
        this.blurSize = blurSize;
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setBlurSize(blurSize);
    }

    @Override
    public float getVerticalTexelOffsetRatio() {
        return blurSize;
    }

    @Override
    public float getHorizontalTexelOffsetRatio() {
        return blurSize;
    }

    /**
     * A multiplier for the blur size, ranging from 0.0 on up, with a default of 1.0
     *
     * @param blurSize from 0.0 on up, default 1.0
     */
    public void setBlurSize(float blurSize) {
        this.blurSize = blurSize;
        runOnDraw(new Runnable() {
            @Override
            public void run() {
                initTexelOffsets();
            }
        });
    }
}
