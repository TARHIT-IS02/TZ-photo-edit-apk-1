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

internal object FilamentMaterialBridge {

    data class PbrMaterialSpec(
        val metallic: Float,
        val roughness: Float,
        val reflectance: Float,
        val aoStrength: Float,
        val filamatReady: Boolean
    )

    @Volatile
    internal var initAttempted = false

    @Volatile
    internal var filamatAvailable = false

    internal var compiledFrontPackage: ByteArray? = null
    internal var compiledSidePackage: ByteArray? = null
    internal val lock = Any()

    fun ensureInitialized(): Boolean {
        if (initAttempted) return filamatAvailable
        synchronized(lock) {
            if (initAttempted) return filamatAvailable
            filamatAvailable = try {
                MaterialBuilder.init()
                compiledFrontPackage = buildOfflinePbrPackage("tz_3d_front_pbr", isSide = false)
                compiledSidePackage = buildOfflinePbrPackage("tz_3d_side_pbr", isSide = true)
                compiledFrontPackage != null && compiledSidePackage != null
            } catch (_: Throwable) {
                false
            } finally {
                initAttempted = true
            }
            return filamatAvailable
        }
    }

    internal fun buildOfflinePbrPackage(matName: String, isSide: Boolean): ByteArray? {
        val shaderSnippet = if (isSide) {
            """
            void material(inout MaterialInputs material) {
                prepareMaterial(material);
                material.baseColor = materialParams.baseColor;
                material.roughness = clamp(materialParams.roughness, 0.089, 1.0);
                material.metallic = clamp(materialParams.metallic, 0.0, 1.0);
                material.reflectance = materialParams.reflectance;
            }
            """.trimIndent()
        } else {
            """
            void material(inout MaterialInputs material) {
                prepareMaterial(material);
                material.baseColor = materialParams.baseColor;
                material.roughness = clamp(materialParams.roughness, 0.089, 1.0);
                material.metallic = clamp(materialParams.metallic, 0.0, 1.0);
                material.reflectance = materialParams.reflectance;
            }
            """.trimIndent()
        }
        val pkg: MaterialPackage = MaterialBuilder()
            .name(matName)
            .shading(MaterialBuilder.Shading.LIT)
            .platform(MaterialBuilder.Platform.MOBILE)
            .targetApi(MaterialBuilder.TargetApi.OPENGL)
            .optimization(MaterialBuilder.Optimization.PREPROCESSOR)
            .doubleSided(true)
            .uniformParameter(MaterialBuilder.UniformType.FLOAT4, "baseColor")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT, "roughness")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT, "metallic")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT, "reflectance")
            .material(shaderSnippet)
            .build()
        if (!pkg.isValid) return null
        val buf = pkg.buffer
        val out = ByteArray(buf.remaining())
        buf.get(out)
        return out
    }

    fun resolveMaterialSpec(isSideMesh: Boolean, lightIntensityPct: Int): PbrMaterialSpec {
        val ready = ensureInitialized()
        val intensityNorm = (lightIntensityPct.coerceIn(0, 100) / 100f)
        return if (isSideMesh) {
            PbrMaterialSpec(
                metallic = 0.14f,
                roughness = (0.42f - intensityNorm * 0.12f).coerceIn(0.18f, 0.55f),
                reflectance = 0.58f,
                aoStrength = 0.34f,
                filamatReady = ready
            )
        } else {
            PbrMaterialSpec(
                metallic = 0.04f,
                roughness = (0.34f - intensityNorm * 0.08f).coerceIn(0.16f, 0.45f),
                reflectance = 0.50f,
                aoStrength = 0.12f,
                filamatReady = ready
            )
        }
    }
}

/**
 * Native Android OpenGL ES 2.0 + EGL14 offscreen 3D mesh renderer backed by Filament PBR material specs.
 * Renders true watertight extruded 3D geometry and smooth 3D perspective/oblique planes
 * with Cook-Torrance GGX microfacet lighting, cavity AO, gradient LUT shading, depth occlusion, and SSAA.
 */
