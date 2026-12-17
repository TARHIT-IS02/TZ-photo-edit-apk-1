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
 * Applies a grayscale effect to the image.
 */
public class GPUImagePixelationFilter extends GPUImageFilter {
    public static final String PIXELATION_FRAGMENT_SHADER = "" +
            "precision highp float;\n" +

            "varying vec2 textureCoordinate;\n" +

            "uniform float imageWidthFactor;\n" +
            "uniform float imageHeightFactor;\n" +
            "uniform sampler2D inputImageTexture;\n" +
            "uniform float pixel;\n" +

            "void main()\n" +
            "{\n" +
            "  vec2 uv  = textureCoordinate.xy;\n" +
            "  float dx = max(pixel * imageWidthFactor, 1e-6);\n" +
            "  float dy = max(pixel * imageHeightFactor, 1e-6);\n" +
            "  vec2 coord = vec2(dx * floor(uv.x / dx), dy * floor(uv.y / dy));\n" +
            "  gl_FragColor = texture2D(inputImageTexture, clamp(coord, 0.0, 1.0));\n" +
            "}";

    private int imageWidthFactorLocation = -1;
    private int imageHeightFactorLocation = -1;
    private float pixel;
    private int pixelLocation = -1;

    public GPUImagePixelationFilter() {
        super(NO_FILTER_VERTEX_SHADER, PIXELATION_FRAGMENT_SHADER);
        pixel = 1.0f;
    }

    @Override
    public void onInit() {
        super.onInit();
        imageWidthFactorLocation = GLES20.glGetUniformLocation(getProgram(), "imageWidthFactor");
        imageHeightFactorLocation = GLES20.glGetUniformLocation(getProgram(), "imageHeightFactor");
        pixelLocation = GLES20.glGetUniformLocation(getProgram(), "pixel");
    }

    @Override
    public void onInitialized() {
        super.onInitialized();
        setPixel(pixel);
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

    public void setPixel(final float pixel) {
        this.pixel = pixel;
        if (isInitialized() && pixelLocation >= 0) {
            setFloat(pixelLocation, this.pixel);
        }
    }
}
