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
 * A hardware-accelerated 9-hit box blur of an image
 * <p>
 * scaling: for the size of the applied blur, default of 1.0
 */
public class GPUImageBoxBlurFilter extends GPUImageTwoPassTextureSamplingFilter {
    public static final String VERTEX_SHADER =
            "attribute vec4 position;\n" +
                    "attribute vec2 inputTextureCoordinate;\n" +
                    "\n" +
                    "uniform float texelWidthOffset; \n" +
                    "uniform float texelHeightOffset; \n" +
                    "\n" +
                    "varying vec2 centerTextureCoordinate;\n" +
                    "varying vec2 oneStepLeftTextureCoordinate;\n" +
                    "varying vec2 twoStepsLeftTextureCoordinate;\n" +
                    "varying vec2 oneStepRightTextureCoordinate;\n" +
                    "varying vec2 twoStepsRightTextureCoordinate;\n" +
                    "\n" +
                    "void main()\n" +
                    "{\n" +
                    "gl_Position = position;\n" +
                    "\n" +
                    "vec2 firstOffset = vec2(1.5 * texelWidthOffset, 1.5 * texelHeightOffset);\n" +
                    "vec2 secondOffset = vec2(3.5 * texelWidthOffset, 3.5 * texelHeightOffset);\n" +
                    "\n" +
                    "centerTextureCoordinate = inputTextureCoordinate;\n" +
                    "oneStepLeftTextureCoordinate = inputTextureCoordinate - firstOffset;\n" +
                    "twoStepsLeftTextureCoordinate = inputTextureCoordinate - secondOffset;\n" +
                    "oneStepRightTextureCoordinate = inputTextureCoordinate + firstOffset;\n" +
                    "twoStepsRightTextureCoordinate = inputTextureCoordinate + secondOffset;\n" +
                    "}\n";

    public static final String FRAGMENT_SHADER =
            "precision highp float;\n" +
                    "\n" +
                    "uniform sampler2D inputImageTexture;\n" +
                    "\n" +
                    "varying highp vec2 centerTextureCoordinate;\n" +
                    "varying highp vec2 oneStepLeftTextureCoordinate;\n" +
                    "varying highp vec2 twoStepsLeftTextureCoordinate;\n" +
                    "varying highp vec2 oneStepRightTextureCoordinate;\n" +
                    "varying highp vec2 twoStepsRightTextureCoordinate;\n" +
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
                    "    highp vec4 accum = samplePremul(centerTextureCoordinate) * 0.2;\n" +
                    "    accum += samplePremul(oneStepLeftTextureCoordinate) * 0.2;\n" +
                    "    accum += samplePremul(oneStepRightTextureCoordinate) * 0.2;\n" +
                    "    accum += samplePremul(twoStepsLeftTextureCoordinate) * 0.2;\n" +
                    "    accum += samplePremul(twoStepsRightTextureCoordinate) * 0.2;\n" +
                    "\n" +
                    "    highp float outA = clamp(accum.a, 0.0, 1.0);\n" +
                    "    highp vec3 outRgb = (outA > 0.0005) ? toSrgb(accum.rgb / outA) : vec3(0.0);\n" +
                    "    gl_FragColor = vec4(outRgb * outA, outA);\n" +
                    "}\n";

    private float blurSize;

    /**
     * Construct new BoxBlurFilter with default blur size of 1.0.
     */
    public GPUImageBoxBlurFilter() {
        this(1f);
    }


    public GPUImageBoxBlurFilter(float blurSize) {
        super(VERTEX_SHADER, FRAGMENT_SHADER, VERTEX_SHADER, FRAGMENT_SHADER);
        this.blurSize = blurSize;
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setBlurSize(blurSize);
    }

    /**
     * A scaling for the size of the applied blur, default of 1.0
     *
     * @param blurSize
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

    @Override
    public float getVerticalTexelOffsetRatio() {
        return blurSize;
    }

    @Override
    public float getHorizontalTexelOffsetRatio() {
        return blurSize;
    }
}
