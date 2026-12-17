package com.tzerone.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.PathIterator
import android.graphics.PathMeasure
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import androidx.annotation.RequiresApi
import com.google.android.filament.filamat.MaterialBuilder
import com.google.android.filament.filamat.MaterialPackage
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ThreeDMeshBuilder
import com.tzerone.tzphotoedit.model.GradientFill
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object Native3DGlRenderer {

    data class Render3DResult(
        val bitmap: Bitmap,
        val worldLeft: Float,
        val worldTop: Float,
        val worldWidth: Float,
        val worldHeight: Float,
        val isInteractivePreview: Boolean
    )

    internal const val VERTEX_SHADER = """
        uniform mat4 uMvpMatrix;
        uniform mat3 uNormalMatrix;
        attribute vec3 aPosition;
        attribute vec3 aNormal;
        attribute vec2 aTexCoord;
        varying vec3 vNormal;
        varying vec2 vTexCoord;
        varying float vLocalZ;
        void main() {
            gl_Position = uMvpMatrix * vec4(aPosition, 1.0);
            vNormal = normalize(uNormalMatrix * aNormal);
            vTexCoord = aTexCoord;
            vLocalZ = aPosition.z;
        }
    """

    internal const val FRAGMENT_SHADER = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform int uUseTexture;
        uniform vec4 uSolidColor;
        uniform int uLightingEnabled;
        uniform int uIsSideMesh;
        uniform vec3 uLightDir;
        uniform float uLightStrength;
        uniform float uDepthZ;
        uniform float uSpecGain;
        uniform vec4 uPbrParams;
        varying vec3 vNormal;
        varying vec2 vTexCoord;
        varying float vLocalZ;

        const float PI_CONST = 3.14159265;

        vec3 toLinear(vec3 c) {
            vec3 lo = c / 12.92;
            vec3 hi = pow((max(c, vec3(0.0)) + vec3(0.055)) / 1.055, vec3(2.4));
            return mix(lo, hi, step(vec3(0.04045), c));
        }

        vec3 toSrgb(vec3 c) {
            vec3 clamped = max(c, vec3(0.0));
            vec3 lo = clamped * 12.92;
            vec3 hi = vec3(1.055) * pow(max(clamped, vec3(1e-6)), vec3(1.0 / 2.4)) - vec3(0.055);
            return clamp(mix(lo, hi, step(vec3(0.0031308), clamped)), 0.0, 1.0);
        }

        vec3 softClipLinear(vec3 c) {
            float l = dot(c, vec3(0.2126, 0.7152, 0.0722));
            if (l <= 0.85) return c;
            float compressed = 0.85 + (l - 0.85) / (1.0 + (l - 0.85) * 0.55);
            return c * (compressed / max(l, 0.0001));
        }

        float hash12(vec2 p) {
            vec3 p3 = fract(vec3(p.xyx) * 0.1031);
            p3 += dot(p3, p3.yzx + 33.33);
            return fract((p3.x + p3.y) * p3.z);
        }

        float tpdfDither(vec2 fragCoord) {
            float r1 = hash12(fragCoord);
            float r2 = hash12(fragCoord + vec2(17.13, 41.79));
            return (r1 + r2 - 1.0) / 255.0;
        }

        float dGgx(float ndh, float a2) {
            float d = (ndh * a2 - ndh) * ndh + 1.0;
            return a2 / max(PI_CONST * d * d, 0.0001);
        }

        float vSmithGgx(float ndv, float ndl, float a2) {
            float ggxv = ndl * sqrt(ndv * ndv * (1.0 - a2) + a2);
            float ggxl = ndv * sqrt(ndl * ndl * (1.0 - a2) + a2);
            return 0.5 / max(ggxv + ggxl, 0.0001);
        }

        vec3 fSchlick(float cosTheta, vec3 f0) {
            float x = clamp(1.0 - cosTheta, 0.0, 1.0);
            float x2 = x * x;
            return f0 + (vec3(1.0) - f0) * (x2 * x2 * x);
        }

        void main() {
            vec4 baseCol = (uUseTexture == 1) ? texture2D(uTexture, vTexCoord) : uSolidColor;
            if (baseCol.a <= 0.002) {
                discard;
            }
            vec3 straightBase = (uUseTexture == 1) ? (baseCol.rgb / max(baseCol.a, 0.002)) : baseCol.rgb;
            vec3 baseLinear = toLinear(clamp(straightBase, 0.0, 1.0));

            vec3 n = normalize(vNormal);
            if (!gl_FrontFacing) {
                n = -n;
            }
            float depthFrac = (uDepthZ > 0.5) ? clamp(vLocalZ / uDepthZ, 0.0, 1.0) : 0.0;
            float metallic = clamp(uPbrParams.x, 0.0, 1.0);
            float roughness = clamp(uPbrParams.y, 0.10, 1.0);
            float reflectance = clamp(uPbrParams.z, 0.1, 1.0);
            float aoStrength = clamp(uPbrParams.w, 0.0, 0.8);

            // Subtle front/back seam bevel crease & mid-depth contact AO on extruded side walls
            float edgeCrease = (uIsSideMesh == 1 && uDepthZ > 0.5)
                ? (1.0 - 0.12 * (1.0 - smoothstep(0.0, 0.12, depthFrac)) - 0.10 * smoothstep(0.84, 1.0, depthFrac))
                : 1.0;

            if (uLightingEnabled == 1) {
                vec3 v = vec3(0.0, 0.0, -1.0);
                vec3 l = normalize(uLightDir);
                vec3 h = normalize(l + v);
                float ndv = max(abs(dot(n, v)), 0.04);
                float ndl = max(dot(n, l), 0.0);
                float ndh = max(dot(n, h), 0.0);
                float vdh = max(dot(v, h), 0.0);

                float alpha = roughness * roughness;
                float a2 = alpha * alpha;
                vec3 dielectricF0 = vec3(0.16 * reflectance * reflectance);
                vec3 f0 = mix(dielectricF0, baseLinear, metallic);

                float D = dGgx(ndh, a2);
                float V = vSmithGgx(ndv, max(ndl, 0.02), a2);
                vec3 F = fSchlick(vdh, f0);
                vec3 specBrdf = (D * V) * F * uSpecGain * 1.45;

                // Wrap key + cool sky hemisphere fill + cavity depth AO in linear light
                float wrapDiff = clamp(dot(n, l) * 0.58 + 0.42, 0.0, 1.0);
                float skyHemi = 0.5 + 0.5 * clamp(-n.y, -1.0, 1.0);
                float depthAo = (uIsSideMesh == 1) ? (1.0 - depthFrac * aoStrength) * edgeCrease : (1.0 - depthFrac * 0.06);
                vec3 skyTint = mix(vec3(0.95, 0.97, 1.03), vec3(1.02, 1.0, 0.97), wrapDiff);
                vec3 diffuseTerm = baseLinear * skyTint * (1.0 - metallic * 0.55) * mix(
                    0.50 + 0.24 * skyHemi,
                    0.60 + 0.62 * wrapDiff,
                    uLightStrength
                );
                vec3 fresnelRim = fSchlick(ndv, vec3(0.05)) * (0.35 + 0.65 * skyHemi) * uLightStrength * 0.42;
                vec3 pbrLinear = (diffuseTerm * depthAo) + (specBrdf * (0.22 + 0.78 * ndl) * uLightStrength) + fresnelRim * depthAo;
                vec3 blendedLinear = mix(baseLinear, pbrLinear, clamp(0.18 + 0.82 * uLightStrength, 0.0, 1.0));
                vec3 finalSrgb = clamp(toSrgb(softClipLinear(blendedLinear)) + tpdfDither(gl_FragCoord.xy), 0.0, 1.0);
                gl_FragColor = vec4(finalSrgb * baseCol.a, baseCol.a);
            } else if (uIsSideMesh == 1 && uDepthZ > 0.5) {
                float rimCue = abs(n.x) * 0.14 + clamp(-n.y, -1.0, 1.0) * 0.10;
                float aoMul = clamp((0.94 - depthFrac * 0.24 + rimCue) * edgeCrease, 0.58, 1.08);
                vec3 shadedLinear = baseLinear * aoMul;
                vec3 finalSrgb = clamp(toSrgb(softClipLinear(shadedLinear)) + tpdfDither(gl_FragCoord.xy), 0.0, 1.0);
                gl_FragColor = vec4(finalSrgb * baseCol.a, baseCol.a);
            } else {
                vec3 finalSrgb = clamp(straightBase + tpdfDither(gl_FragCoord.xy) * 0.5, 0.0, 1.0);
                gl_FragColor = vec4(finalSrgb * baseCol.a, baseCol.a);
            }
        }
    """

    internal class GlContextState {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        var program = 0
        var fbo = 0
        var colorTex = 0
        var depthRb = 0
        var fboW = 0
        var fboH = 0
        var initialized = false
        var failed = false

        var uMvpLoc = -1
        var uNormalMatLoc = -1
        var aPosLoc = -1
        var aNormLoc = -1
        var aTexLoc = -1
        var uTexLoc = -1
        var uUseTexLoc = -1
        var uSolidColLoc = -1
        var uLightEnabledLoc = -1
        var uIsSideMeshLoc = -1
        var uLightDirLoc = -1
        var uLightStrengthLoc = -1
        var uDepthZLoc = -1
        var uSpecGainLoc = -1
        var uPbrParamsLoc = -1

        var gradTexId = 0
        var frontTexId = 0
        var vboId = 0
        var quadVboId = 0
        var glMaxTexSize = 2048
        var supportsNpotMipmap = false
        var lastFrontKey: String? = null
        var lastMeshKey: String? = null
        var reusableReadBuf: ByteBuffer? = null
        var reusableFloatBuf: FloatBuffer? = null
        var reusableFloatCap = 0
    }

    internal val glLock = Any()
    internal val glState = GlContextState()

    fun release() = releaseImpl()
    internal fun destroyGlLocked() = destroyGlLockedImpl()
    internal fun ensureGlInitializedLocked(): Boolean = ensureGlInitializedLockedImpl()
    internal fun compileShader(type: Int, src: String): Int = compileShaderImpl(type, src)
    internal fun ensureFboSizeLocked(w: Int, h: Int) = ensureFboSizeLockedImpl(w, h)
    fun render3DObject(
        frontBitmap: Bitmap,
        texLeft: Float,
        texTop: Float,
        texW: Float,
        texH: Float,
        contours: List<ThreeDMeshBuilder.ContourLoop>,
        rotXDeg: Float,
        rotYDeg: Float,
        extrudeEnabled: Boolean,
        extrudeDepth: Int,
        extrudeAngleDeg: Int,
        isPerspective: Boolean,
        focalDistance: Float,
        sideColor: Int,
        sideGradient: GradientFill?,
        simulateLighting: Boolean,
        lightAngleDeg: Int,
        lightIntensityPct: Int,
        interactive: Boolean,
        frontKey: String? = null,
        meshKey: String? = null,
        displayZoom: Float = 1f
    ): Render3DResult? {
        if (frontBitmap.isRecycled || frontBitmap.width <= 0 || frontBitmap.height <= 0) return null

        val hasExtrusion = extrudeEnabled && extrudeDepth > 0 && contours.isNotEmpty()
        val hasTilt3D = (rotXDeg != 0f || rotYDeg != 0f)
        val xyStepScale = when {
            hasTilt3D -> 0.55f
            isPerspective -> 0.82f
            else -> 0.92f
        }
        val zStepScale = if (hasTilt3D) 2.4f else 4.2f
        val depthZ = if (hasExtrusion) extrudeDepth * zStepScale else 0f
        val angRad = extrudeAngleDeg * PI / 180.0
        val shiftX = if (hasExtrusion) cos(angRad).toFloat() * extrudeDepth * xyStepScale else 0f
        val shiftY = if (hasExtrusion) sin(angRad).toFloat() * extrudeDepth * xyStepScale else 0f

        val mesh = if (hasExtrusion) {
            val cachedMesh = meshKey?.let { RenderPools.glMeshCache.get(it) }
            cachedMesh ?: ThreeDMeshBuilder.buildExtrudedMesh(
                loops = contours,
                depthZ = depthZ,
                shiftX = shiftX,
                shiftY = shiftY,
                texLeft = texLeft,
                texTop = texTop,
                texW = texW,
                texH = texH,
                creaseAngleDeg = 44f,
                includeFrontAndBackCaps = true
            ).also { built ->
                if (meshKey != null && built.totalVertexCount > 0) {
                    RenderPools.glMeshCache.put(meshKey, built)
                }
            }
        } else {
            null
        }
        val quadFloats = ThreeDMeshBuilder.buildTiltedQuadMesh(
            left = texLeft,
            top = texTop,
            width = texW,
            height = texH,
            z = if (hasExtrusion) -0.15f else 0f,
            cols = 14,
            rows = 14
        )

        // Compute 3D bounding box corners and project to find exact screen-space world bounds
        var minX = texLeft
        var maxX = texLeft + texW
        var minY = texTop
        var maxY = texTop + texH
        if (hasExtrusion) {
            minX = min(minX, minX + shiftX)
            maxX = max(maxX, maxX + shiftX)
            minY = min(minY, minY + shiftY)
            maxY = max(maxY, maxY + shiftY)
        }
        val minZ = -1f
        val maxZ = depthZ + 1f

        val rxRad = rotXDeg * PI / 180.0
        val ryRad = rotYDeg * PI / 180.0
        val cx = cos(rxRad).toFloat()
        val sx = sin(rxRad).toFloat()
        val cy = cos(ryRad).toFloat()
        val sy = sin(ryRad).toFloat()

        // R = R_y * R_x matching ThreeDProjectionMath.computePerspectiveSliceMatrix
        val r00 = cy
        val r01 = sy * sx
        val r02 = -sy * cx
        val r10 = 0f
        val r11 = cx
        val r12 = sx
        val r20 = sy
        val r21 = -cy * sx
        val r22 = cy * cx

        val maxExtent = max(max(abs(minX), abs(maxX)), max(max(abs(minY), abs(maxY)), maxZ)).coerceAtLeast(32f)
        val safeFocal = max(focalDistance, maxExtent * 2.65f)

        var outMinX = Float.POSITIVE_INFINITY
        var outMaxX = Float.NEGATIVE_INFINITY
        var outMinY = Float.POSITIVE_INFINITY
        var outMaxY = Float.NEGATIVE_INFINITY
        var maxAbsRotZ = 16f

        val xs = floatArrayOf(minX, maxX)
        val ys = floatArrayOf(minY, maxY)
        val zs = floatArrayOf(minZ, maxZ)
        for (px in xs) {
            for (py in ys) {
                for (pz in zs) {
                    val rxv = r00 * px + r01 * py + r02 * pz
                    val ryv = r10 * px + r11 * py + r12 * pz
                    val rzv = r20 * px + r21 * py + r22 * pz
                    maxAbsRotZ = max(maxAbsRotZ, abs(rzv))
                    val w = if (isPerspective) (1f + rzv / safeFocal).coerceAtLeast(0.18f) else 1f
                    val sxProj = rxv / w
                    val syProj = ryv / w
                    if (sxProj < outMinX) outMinX = sxProj
                    if (sxProj > outMaxX) outMaxX = sxProj
                    if (syProj < outMinY) outMinY = syProj
                    if (syProj > outMaxY) outMaxY = syProj
                }
            }
        }

        val spanW = (outMaxX - outMinX).coerceAtLeast(4f)
        val spanH = (outMaxY - outMinY).coerceAtLeast(4f)
        val marginWorld = max(6f, max(spanW, spanH) * 0.03f)
        val worldLeft = outMinX - marginWorld
        val worldTop = outMinY - marginWorld
        val worldW = spanW + marginWorld * 2f
        val worldH = spanH + marginWorld * 2f

        val exportDim = RenderPools.exportRenderMaxDim.get() ?: 0
        val isExporting = exportDim > 0
        val heapMb = (Runtime.getRuntime().maxMemory() / (1024L * 1024L)).coerceAtLeast(32L)
        val settledCap = when {
            heapMb >= 384L -> 3600
            heapMb >= 192L -> 2800
            else -> 1920
        }
        val zoomBoost = displayZoom.coerceIn(1f, if (isExporting) 8.0f else 3.0f)
        val maxOutDim = when {
            isExporting -> exportDim.coerceIn(1440, 8192)
            interactive -> (1120f * zoomBoost).roundToInt().coerceIn(960, 1440)
            else -> (2048f * zoomBoost).roundToInt().coerceIn(1440, settledCap)
        }
        val baseScale = min(
            if (isExporting) (2.0f * zoomBoost).coerceAtMost(8.0f) else (2.0f * zoomBoost).coerceAtMost(4.5f),
            maxOutDim.toFloat() / max(worldW, worldH)
        )
        val outW = (worldW * baseScale).roundToInt().coerceIn(8, maxOutDim)
        val outH = (worldH * baseScale).roundToInt().coerceIn(8, maxOutDim)

        val ssaaFactor = if (interactive && !isExporting) 1.0f else 2.0f

        val cxOut = worldLeft + worldW * 0.5f
        val cyOut = worldTop + worldH * 0.5f
        val halfW = worldW * 0.5f
        val halfH = worldH * 0.5f
        val zHalfSpan = max(600f, maxAbsRotZ * 2.15f)
        val invD = if (isPerspective) 1f / safeFocal else 0f

        // Column-major 4x4 MVP matrix: M = Proj * Rot
        // Row 0: x_clip = (rx - cxOut * w) / halfW = ((r00 - cxOut*invD*r20)*x + ... ) / halfW
        // Row 1: y_clip = (ry - cyOut * w) / halfH (directly top-down in glReadPixels!)
        // Row 2: z_clip = (rz / zHalfSpan) * w -> use linear in rz when !persp; in persp approximate w*rz/zHalfSpan?
        // Actually exact projective Z preserving depth order:
        // If z_clip = (rz / zHalfSpan) and w = 1 + rz * invD:
        // Note d(rz / (1 + rz*invD))/d(rz) = 1 / (1 + rz*invD)^2 > 0! So z_ndc is strictly monotonic in rz!
        // Thus Row 2 = [r20 / zHalfSpan, r21 / zHalfSpan, r22 / zHalfSpan, 0] guarantees |z_ndc| < 1 AND strict depth order!
        val mvpColMajor = floatArrayOf(
            // Column 0 (x)
            (r00 - cxOut * invD * r20) / halfW,
            (r10 - cyOut * invD * r20) / halfH,
            r20 / zHalfSpan,
            invD * r20,
            // Column 1 (y)
            (r01 - cxOut * invD * r21) / halfW,
            (r11 - cyOut * invD * r21) / halfH,
            r21 / zHalfSpan,
            invD * r21,
            // Column 2 (z)
            (r02 - cxOut * invD * r22) / halfW,
            (r12 - cyOut * invD * r22) / halfH,
            r22 / zHalfSpan,
            invD * r22,
            // Column 3 (w=1)
            -cxOut / halfW,
            -cyOut / halfH,
            0f,
            1f
        )
        val normalMatColMajor = floatArrayOf(
            r00, r10, r20,
            r01, r11, r21,
            r02, r12, r22
        )

        val lRad = lightAngleDeg * PI.toFloat() / 180f
        val lx = cos(lRad)
        val ly = sin(lRad)
        val lz = -0.68f
        val lLen = kotlin.math.sqrt(lx * lx + ly * ly + lz * lz).coerceAtLeast(0.001f)
        val nlx = lx / lLen
        val nly = ly / lLen
        val nlz = lz / lLen
        val lightStrength = if (simulateLighting) (lightIntensityPct.coerceIn(0, 100) / 100f) else 0f

        var sideGradBmp: Bitmap? = null
        var fboW = outW
        var fboH = outH
        var pixelBuf: ByteBuffer? = null

        val ok = try {
            if (hasExtrusion && sideGradient != null) {
                sideGradBmp = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).also { gb ->
                    val gc = Canvas(gb)
                    val gp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.DITHER_FLAG)
                    gp.shader = ShapePathBuilder.createShader(sideGradient, 0f, 0f, 256f, 256f)
                    gc.drawRect(0f, 0f, 256f, 256f, gp)
                }
            }

            synchronized(glLock) {
                if (!ensureGlInitializedLocked()) return@synchronized false
                val s = glState
                try {
                    val maxNonExportFbo = when {
                        heapMb >= 384L -> 4096
                        heapMb >= 192L -> 3072
                        else -> 2048
                    }
                    val maxFboDim = min(max(2048, s.glMaxTexSize), if (isExporting) 8192 else maxNonExportFbo)
                    val ssaaCapScale = min(ssaaFactor, maxFboDim.toFloat() / max(outW, outH).coerceAtLeast(1))
                    fboW = (outW * ssaaCapScale).roundToInt().coerceIn(8, maxFboDim)
                    fboH = (outH * ssaaCapScale).roundToInt().coerceIn(8, maxFboDim)
                    val neededReadBytes = fboW * fboH * 4
                    val existingReadBuf = s.reusableReadBuf
                    val buf = if (existingReadBuf != null && existingReadBuf.capacity() >= neededReadBytes) {
                        existingReadBuf.clear()
                        existingReadBuf.limit(neededReadBytes)
                        existingReadBuf
                    } else {
                        ByteBuffer.allocateDirect(neededReadBytes).order(ByteOrder.nativeOrder()).also {
                            s.reusableReadBuf = it
                        }
                    }
                    pixelBuf = buf

                    ensureFboSizeLocked(fboW, fboH)
                    GLES20.glViewport(0, 0, fboW, fboH)
                    GLES20.glClearColor(0f, 0f, 0f, 0f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

                    GLES20.glUseProgram(s.program)
                    GLES20.glEnable(GLES20.GL_DEPTH_TEST)
                    GLES20.glDepthFunc(GLES20.GL_LEQUAL)
                    GLES20.glDisable(GLES20.GL_CULL_FACE)

                    GLES20.glUniformMatrix4fv(s.uMvpLoc, 1, false, mvpColMajor, 0)
                    GLES20.glUniformMatrix3fv(s.uNormalMatLoc, 1, false, normalMatColMajor, 0)
                    GLES20.glUniform3f(s.uLightDirLoc, nlx, nly, nlz)
                    GLES20.glUniform1f(s.uLightStrengthLoc, lightStrength)
                    GLES20.glUniform1f(s.uDepthZLoc, max(1f, depthZ))

                    val strideBytes = ThreeDMeshBuilder.FLOATS_PER_VERTEX * 4

                    // Pass 1: Solid 3D Extruded Mesh (Side Walls + Back Cap + depth-prepass Front Cap)
                    if (mesh != null && mesh.totalVertexCount > 0) {
                        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, s.vboId)
                        if (meshKey == null || s.lastMeshKey != meshKey) {
                            val meshBuf = reuseDirectFloatBufferLocked(s, mesh.vertexData)
                            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, mesh.vertexData.size * 4, meshBuf, GLES20.GL_DYNAMIC_DRAW)
                            s.lastMeshKey = meshKey
                        }

                        bindMeshAttributesLocked(s, strideBytes)

                        GLES20.glDisable(GLES20.GL_BLEND)
                        GLES20.glDepthMask(true)

                        if (sideGradBmp != null && !sideGradBmp.isRecycled) {
                            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, s.gradTexId)
                            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, sideGradBmp, 0)
                            GLES20.glUniform1i(s.uTexLoc, 0)
                            GLES20.glUniform1i(s.uUseTexLoc, 1)
                        } else {
                            GLES20.glUniform1i(s.uUseTexLoc, 0)
                            val sr = Color.red(sideColor) / 255f
                            val sg = Color.green(sideColor) / 255f
                            val sb = Color.blue(sideColor) / 255f
                            GLES20.glUniform4f(s.uSolidColLoc, sr, sg, sb, 1f)
                        }
                        val sidePbr = FilamentMaterialBridge.resolveMaterialSpec(isSideMesh = true, lightIntensityPct = lightIntensityPct)
                        GLES20.glUniform1i(s.uIsSideMeshLoc, 1)
                        GLES20.glUniform1i(s.uLightEnabledLoc, if (simulateLighting) 1 else 0)
                        GLES20.glUniform1f(s.uSpecGainLoc, 0.34f)
                        if (s.uPbrParamsLoc >= 0) {
                            GLES20.glUniform4f(s.uPbrParamsLoc, sidePbr.metallic, sidePbr.roughness, sidePbr.reflectance, sidePbr.aoStrength)
                        }

                        val frontOffset = 0
                        val sideOffset = mesh.frontCapVertexCount
                        val backOffset = sideOffset + mesh.sideWallVertexCount

                        // Draw Side Walls + Back Cap with polygon offset to prevent coplanar Z-fighting against Front Quad
                        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
                        GLES20.glPolygonOffset(1.0f, 1.0f)
                        if (mesh.sideWallVertexCount > 0) {
                            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, sideOffset, mesh.sideWallVertexCount)
                        }
                        if (mesh.backCapVertexCount > 0) {
                            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, backOffset, mesh.backCapVertexCount)
                        }
                        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)

                        // Depth-only pass on Front Cap at z = 0 so interior opaque cap occludes any oblique rear side wall
                        // without bleeding a silhouette rim around anti-aliased front edges.
                        if (mesh.frontCapVertexCount > 0) {
                            GLES20.glColorMask(false, false, false, false)
                            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, frontOffset, mesh.frontCapVertexCount)
                            GLES20.glColorMask(true, true, true, true)
                        }
                    }

                    if (frontBitmap.isRecycled) return@synchronized false

                    // Pass 2: Crisp Foreground Artwork Quad at z = -0.15 (or 0 if unextruded)
                    val quadBuf = reuseDirectFloatBufferLocked(s, quadFloats)
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, s.quadVboId)
                    GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, quadFloats.size * 4, quadBuf, GLES20.GL_DYNAMIC_DRAW)
                    bindMeshAttributesLocked(s, strideBytes)

                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, s.frontTexId)
                    if (frontKey == null || s.lastFrontKey != frontKey) {
                        val uploadBmp = if (frontBitmap.width > s.glMaxTexSize || frontBitmap.height > s.glMaxTexSize) {
                            val texScale = min(
                                s.glMaxTexSize.toFloat() / frontBitmap.width,
                                s.glMaxTexSize.toFloat() / frontBitmap.height
                            )
                            Bitmap.createScaledBitmap(
                                frontBitmap,
                                (frontBitmap.width * texScale).roundToInt().coerceAtLeast(1),
                                (frontBitmap.height * texScale).roundToInt().coerceAtLeast(1),
                                true
                            )
                        } else {
                            frontBitmap
                        }
                        val isPot = (uploadBmp.width and (uploadBmp.width - 1)) == 0 && (uploadBmp.height and (uploadBmp.height - 1)) == 0
                        val canUseMipmap = s.supportsNpotMipmap || isPot
                        GLES20.glTexParameteri(
                            GLES20.GL_TEXTURE_2D,
                            GLES20.GL_TEXTURE_MIN_FILTER,
                            if (canUseMipmap) GLES20.GL_LINEAR_MIPMAP_LINEAR else GLES20.GL_LINEAR
                        )
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, uploadBmp, 0)
                        if (canUseMipmap) {
                            GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                        }
                        if (uploadBmp !== frontBitmap && !uploadBmp.isRecycled) {
                            uploadBmp.recycle()
                        }
                        s.lastFrontKey = frontKey
                    }

                    val frontPbr = FilamentMaterialBridge.resolveMaterialSpec(isSideMesh = false, lightIntensityPct = lightIntensityPct)
                    GLES20.glUniform1i(s.uTexLoc, 0)
                    GLES20.glUniform1i(s.uUseTexLoc, 1)
                    GLES20.glUniform1i(s.uIsSideMeshLoc, 0)
                    GLES20.glUniform1i(s.uLightEnabledLoc, if (simulateLighting) 1 else 0)
                    GLES20.glUniform1f(s.uSpecGainLoc, 0.16f)
                    if (s.uPbrParamsLoc >= 0) {
                        GLES20.glUniform4f(s.uPbrParamsLoc, frontPbr.metallic, frontPbr.roughness, frontPbr.reflectance, frontPbr.aoStrength)
                    }

                    GLES20.glEnable(GLES20.GL_BLEND)
                    GLES20.glBlendFuncSeparate(
                        GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA,
                        GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA
                    )
                    GLES20.glDepthMask(!hasExtrusion)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, quadFloats.size / ThreeDMeshBuilder.FLOATS_PER_VERTEX)
                    GLES20.glDepthMask(true)
                    GLES20.glDisable(GLES20.GL_BLEND)
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

                    buf.rewind()
                    GLES20.glReadPixels(0, 0, fboW, fboH, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                    true
                } finally {
                    // Release EGL context/surface from current thread so UI and background workers never hit EGL_BAD_ACCESS.
                    if (s.display !== EGL14.EGL_NO_DISPLAY) {
                        EGL14.eglMakeCurrent(
                            s.display,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_CONTEXT
                        )
                    }
                }
            }
        } catch (_: OutOfMemoryError) {
            RenderPools.trimMemoryCritical()
            false
        } finally {
            if (sideGradBmp != null && !sideGradBmp.isRecycled) {
                sideGradBmp.recycle()
            }
        }
        val readBuf = pixelBuf
        if (!ok || readBuf == null) return null

        return try {
            readBuf.rewind()
            val hiResBmp = Bitmap.createBitmap(fboW, fboH, Bitmap.Config.ARGB_8888)
            hiResBmp.copyPixelsFromBuffer(readBuf)

            val finalBmp = if (fboW != outW || fboH != outH) {
                val downsampled = Bitmap.createScaledBitmap(hiResBmp, outW, outH, true)
                if (downsampled !== hiResBmp && !hiResBmp.isRecycled) {
                    hiResBmp.recycle()
                }
                downsampled
            } else {
                hiResBmp
            }

            Render3DResult(
                bitmap = finalBmp,
                worldLeft = worldLeft,
                worldTop = worldTop,
                worldWidth = worldW,
                worldHeight = worldH,
                isInteractivePreview = interactive
            )
        } catch (_: OutOfMemoryError) {
            RenderPools.trimMemoryCritical()
            null
        }
    }

    internal fun bindMeshAttributesLocked(s: GlContextState, strideBytes: Int) {
        GLES20.glEnableVertexAttribArray(s.aPosLoc)
        GLES20.glVertexAttribPointer(s.aPosLoc, 3, GLES20.GL_FLOAT, false, strideBytes, 0)
        GLES20.glEnableVertexAttribArray(s.aNormLoc)
        GLES20.glVertexAttribPointer(s.aNormLoc, 3, GLES20.GL_FLOAT, false, strideBytes, 3 * 4)
        GLES20.glEnableVertexAttribArray(s.aTexLoc)
        GLES20.glVertexAttribPointer(s.aTexLoc, 2, GLES20.GL_FLOAT, false, strideBytes, 6 * 4)
    }

    internal fun reuseDirectFloatBufferLocked(s: GlContextState, data: FloatArray): FloatBuffer {
        val len = data.size
        val existing = s.reusableFloatBuf
        val fb = if (existing != null && s.reusableFloatCap >= len) {
            existing.clear()
            existing
        } else {
            ByteBuffer.allocateDirect(len * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .also {
                    s.reusableFloatBuf = it
                    s.reusableFloatCap = len
                }
        }
        fb.put(data)
        fb.flip()
        return fb
    }
}
