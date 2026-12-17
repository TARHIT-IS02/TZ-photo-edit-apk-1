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
 * Sharpens the picture. <br>
 * <br>
 * sharpness: from -4.0 to 4.0, with 0.0 as the normal level
 */
public class GPUImageSharpenFilter extends GPUImageFilter {
    public static final String SHARPEN_VERTEX_SHADER = "" +
            "attribute vec4 position;\n" +
            "attribute vec4 inputTextureCoordinate;\n" +
            "\n" +
            "uniform highp float imageWidthFactor; \n" +
            "uniform highp float imageHeightFactor; \n" +
            "uniform highp float sharpness;\n" +
            "\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "varying highp vec2 leftTextureCoordinate;\n" +
            "varying highp vec2 rightTextureCoordinate; \n" +
            "varying highp vec2 topTextureCoordinate;\n" +
            "varying highp vec2 bottomTextureCoordinate;\n" +
            "\n" +
            "varying highp float centerMultiplier;\n" +
            "varying highp float edgeMultiplier;\n" +
            "\n" +
            "void main()\n" +
            "{\n" +
            "    gl_Position = position;\n" +
            "    \n" +
            "    highp vec2 widthStep = vec2(imageWidthFactor, 0.0);\n" +
            "    highp vec2 heightStep = vec2(0.0, imageHeightFactor);\n" +
            "    \n" +
            "    textureCoordinate = inputTextureCoordinate.xy;\n" +
            "    leftTextureCoordinate = inputTextureCoordinate.xy - widthStep;\n" +
            "    rightTextureCoordinate = inputTextureCoordinate.xy + widthStep;\n" +
            "    topTextureCoordinate = inputTextureCoordinate.xy + heightStep;     \n" +
            "    bottomTextureCoordinate = inputTextureCoordinate.xy - heightStep;\n" +
            "    \n" +
            "    centerMultiplier = 1.0 + 4.0 * sharpness;\n" +
            "    edgeMultiplier = sharpness;\n" +
            "}";

    public static final String SHARPEN_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +
            "\n" +
            "varying highp vec2 textureCoordinate;\n" +
            "varying highp vec2 leftTextureCoordinate;\n" +
            "varying highp vec2 rightTextureCoordinate; \n" +
            "varying highp vec2 topTextureCoordinate;\n" +
            "varying highp vec2 bottomTextureCoordinate;\n" +
            "\n" +
            "varying highp float centerMultiplier;\n" +
            "varying highp float edgeMultiplier;\n" +
            "\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "\n" +
            "highp vec3 unpremulOrFallback(highp vec4 s, highp vec3 fallback) {\n" +
            "    if (s.a <= 0.001) return fallback;\n" +
            "    return mix(fallback, clamp(s.rgb / s.a, 0.0, 1.0), smoothstep(0.02, 0.25, s.a));\n" +
            "}\n" +
            "void main()\n" +
            "{\n" +
            "    highp vec4 centerSample = texture2D(inputImageTexture, textureCoordinate);\n" +
            "    if (centerSample.a <= 0.001) {\n" +
            "        gl_FragColor = vec4(0.0);\n" +
            "        return;\n" +
            "    }\n" +
            "    highp vec3 center = clamp(centerSample.rgb / centerSample.a, 0.0, 1.0);\n" +
            "    highp vec3 leftColor = unpremulOrFallback(texture2D(inputImageTexture, clamp(leftTextureCoordinate, 0.0, 1.0)), center);\n" +
            "    highp vec3 rightColor = unpremulOrFallback(texture2D(inputImageTexture, clamp(rightTextureCoordinate, 0.0, 1.0)), center);\n" +
            "    highp vec3 topColor = unpremulOrFallback(texture2D(inputImageTexture, clamp(topTextureCoordinate, 0.0, 1.0)), center);\n" +
            "    highp vec3 bottomColor = unpremulOrFallback(texture2D(inputImageTexture, clamp(bottomTextureCoordinate, 0.0, 1.0)), center);\n" +
            "\n" +
            "    highp vec3 avgNeighbor = (leftColor + rightColor + topColor + bottomColor) * 0.25;\n" +
            "    highp vec3 detail = center - avgNeighbor;\n" +
            "    highp vec3 minN = min(center, min(min(leftColor, rightColor), min(topColor, bottomColor)));\n" +
            "    highp vec3 maxN = max(center, max(max(leftColor, rightColor), max(topColor, bottomColor)));\n" +
            "    highp vec3 sharp = center + detail * (edgeMultiplier * 4.0);\n" +
            "    // Constrained overshoot limit to avoid harsh ringing halos\n" +
            "    highp vec3 overshootMargin = (maxN - minN) * 0.35;\n" +
            "    sharp = clamp(sharp, minN - overshootMargin, maxN + overshootMargin);\n" +
            "    gl_FragColor = vec4(clamp(sharp, 0.0, 1.0) * centerSample.a, centerSample.a);\n" +
            "}";

    private int sharpnessLocation = -1;
    private float sharpness;
    private int imageWidthFactorLocation = -1;
    private int imageHeightFactorLocation = -1;

    public GPUImageSharpenFilter() {
        this(0.0f);
    }

    public GPUImageSharpenFilter(final float sharpness) {
        super(SHARPEN_VERTEX_SHADER, SHARPEN_FRAGMENT_SHADER);
        this.sharpness = sharpness;
    }

    @Override
    public void onInit() {
        super.onInit();
        sharpnessLocation = GLES20.glGetUniformLocation(getProgram(), "sharpness");
        imageWidthFactorLocation = GLES20.glGetUniformLocation(getProgram(), "imageWidthFactor");
        imageHeightFactorLocation = GLES20.glGetUniformLocation(getProgram(), "imageHeightFactor");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setSharpness(sharpness);
    }

    @Override
    public void onOutputSizeChanged(final int width, final int height) {
        super.onOutputSizeChanged(width, height);
        if (imageWidthFactorLocation >= 0) {
            setFloat(imageWidthFactorLocation, 1.0f / Math.max(1, width));
        }
        if (imageHeightFactorLocation >= 0) {
            setFloat(imageHeightFactorLocation, 1.0f / Math.max(1, height));
        }
    }

    public void setSharpness(final float sharpness) {
        this.sharpness = sharpness;
        if (isInitialized() && sharpnessLocation >= 0) {
            setFloat(sharpnessLocation, this.sharpness);
        }
    }
}
