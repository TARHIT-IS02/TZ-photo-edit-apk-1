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

internal fun Native3DGlRenderer.releaseImpl() {
    synchronized(glLock) {
        destroyGlLocked()
    }
}

internal fun Native3DGlRenderer.destroyGlLockedImpl() {
    val s = glState
    if (s.display !== EGL14.EGL_NO_DISPLAY) {
        runCatching {
            EGL14.eglMakeCurrent(s.display, s.surface, s.surface, s.context)
            val ids = intArrayOf(s.colorTex, s.gradTexId, s.frontTexId)
            GLES20.glDeleteTextures(ids.size, ids, 0)
            if (s.depthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(s.depthRb), 0)
            if (s.fbo != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(s.fbo), 0)
            val vbos = intArrayOf(s.vboId, s.quadVboId)
            GLES20.glDeleteBuffers(vbos.size, vbos, 0)
            if (s.program != 0) GLES20.glDeleteProgram(s.program)
            EGL14.eglMakeCurrent(
                s.display,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT
            )
            if (s.surface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(s.display, s.surface)
            if (s.context !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(s.display, s.context)
            EGL14.eglTerminate(s.display)
        }
    }
    s.display = EGL14.EGL_NO_DISPLAY
    s.context = EGL14.EGL_NO_CONTEXT
    s.surface = EGL14.EGL_NO_SURFACE
    s.program = 0
    s.fbo = 0
    s.colorTex = 0
    s.depthRb = 0
    s.fboW = 0
    s.fboH = 0
    s.gradTexId = 0
    s.frontTexId = 0
    s.vboId = 0
    s.quadVboId = 0
    s.lastFrontKey = null
    s.lastMeshKey = null
    s.reusableReadBuf = null
    s.reusableFloatBuf = null
    s.reusableFloatCap = 0
    s.initialized = false
}

internal fun Native3DGlRenderer.ensureGlInitializedLockedImpl(): Boolean {
    val s = glState
    if (s.initialized) {
        if (EGL14.eglMakeCurrent(s.display, s.surface, s.surface, s.context)) {
            return true
        }
        if (EGL14.eglGetError() != EGL14.EGL_CONTEXT_LOST) {
            return false
        }
        // Context was lost by the driver: tear down and re-create cleanly once.
        destroyGlLocked()
    }
    if (s.failed) return false

    var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    var context: EGLContext = EGL14.EGL_NO_CONTEXT
    var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    fun cleanupFailedInit() {
        runCatching {
            if (display !== EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    display,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                if (surface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    return runCatching {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display === EGL14.EGL_NO_DISPLAY) {
            s.failed = true
            return@runCatching false
        }
        val vers = IntArray(2)
        if (!EGL14.eglInitialize(display, vers, 0, vers, 1)) {
            display = EGL14.EGL_NO_DISPLAY
            s.failed = true
            return@runCatching false
        }

        val cfgAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numCfg = IntArray(1)
        if (!EGL14.eglChooseConfig(display, cfgAttribs, 0, configs, 0, 1, numCfg, 0) || numCfg[0] <= 0 || configs[0] == null) {
            cleanupFailedInit()
            s.failed = true
            return@runCatching false
        }

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        val createdContext: EGLContext? = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (createdContext == null || createdContext === EGL14.EGL_NO_CONTEXT) {
            context = EGL14.EGL_NO_CONTEXT
            cleanupFailedInit()
            s.failed = true
            return@runCatching false
        }
        context = createdContext

        val surfAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        val createdSurface: EGLSurface? = EGL14.eglCreatePbufferSurface(display, configs[0], surfAttribs, 0)
        if (createdSurface == null || createdSurface === EGL14.EGL_NO_SURFACE) {
            surface = EGL14.EGL_NO_SURFACE
            cleanupFailedInit()
            s.failed = true
            return@runCatching false
        }
        surface = createdSurface

        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) {
            cleanupFailedInit()
            s.failed = true
            return@runCatching false
        }

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES20.glDeleteShader(vs)
            if (fs != 0) GLES20.glDeleteShader(fs)
            cleanupFailedInit()
            s.failed = true
            return@runCatching false
        }
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(prog)
            cleanupFailedInit()
            s.failed = true
            return@runCatching false
        }

        val texIds = IntArray(2)
        GLES20.glGenTextures(2, texIds, 0)
        val vboIds = IntArray(2)
        GLES20.glGenBuffers(2, vboIds, 0)
        val fboArr = IntArray(1)
        GLES20.glGenFramebuffers(1, fboArr, 0)

        s.display = display
        s.context = context
        s.surface = surface
        s.program = prog
        s.gradTexId = texIds[0]
        s.frontTexId = texIds[1]
        s.vboId = vboIds[0]
        s.quadVboId = vboIds[1]
        s.fbo = fboArr[0]

        s.uMvpLoc = GLES20.glGetUniformLocation(prog, "uMvpMatrix")
        s.uNormalMatLoc = GLES20.glGetUniformLocation(prog, "uNormalMatrix")
        s.aPosLoc = GLES20.glGetAttribLocation(prog, "aPosition")
        s.aNormLoc = GLES20.glGetAttribLocation(prog, "aNormal")
        s.aTexLoc = GLES20.glGetAttribLocation(prog, "aTexCoord")
        s.uTexLoc = GLES20.glGetUniformLocation(prog, "uTexture")
        s.uUseTexLoc = GLES20.glGetUniformLocation(prog, "uUseTexture")
        s.uSolidColLoc = GLES20.glGetUniformLocation(prog, "uSolidColor")
        s.uLightEnabledLoc = GLES20.glGetUniformLocation(prog, "uLightingEnabled")
        s.uIsSideMeshLoc = GLES20.glGetUniformLocation(prog, "uIsSideMesh")
        s.uLightDirLoc = GLES20.glGetUniformLocation(prog, "uLightDir")
        s.uLightStrengthLoc = GLES20.glGetUniformLocation(prog, "uLightStrength")
        s.uDepthZLoc = GLES20.glGetUniformLocation(prog, "uDepthZ")
        s.uSpecGainLoc = GLES20.glGetUniformLocation(prog, "uSpecGain")
        s.uPbrParamsLoc = GLES20.glGetUniformLocation(prog, "uPbrParams")

        val maxTexArr = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
        s.glMaxTexSize = maxTexArr[0].takeIf { it >= 512 } ?: 2048
        val glExts = GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty()
        s.supportsNpotMipmap = glExts.contains("GL_OES_texture_npot") || glExts.contains("GL_ARB_texture_non_power_of_two")

        s.initialized = true
        true
    }.getOrElse {
        cleanupFailedInit()
        s.failed = true
        false
    }
}

internal fun Native3DGlRenderer.compileShaderImpl(type: Int, src: String): Int {
    val shader = GLES20.glCreateShader(type)
    if (shader == 0) return 0
    GLES20.glShaderSource(shader, src)
    GLES20.glCompileShader(shader)
    val compiled = IntArray(1)
    GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
    if (compiled[0] == 0) {
        GLES20.glDeleteShader(shader)
        return 0
    }
    return shader
}

internal fun Native3DGlRenderer.ensureFboSizeLockedImpl(w: Int, h: Int) {
    val s = glState
    if (s.fboW == w && s.fboH == h && s.colorTex != 0 && s.depthRb != 0) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, s.fbo)
        return
    }
    if (s.colorTex != 0) GLES20.glDeleteTextures(1, intArrayOf(s.colorTex), 0)
    if (s.depthRb != 0) GLES20.glDeleteRenderbuffers(1, intArrayOf(s.depthRb), 0)

    val texArr = IntArray(1)
    GLES20.glGenTextures(1, texArr, 0)
    s.colorTex = texArr[0]
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, s.colorTex)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)

    val rbArr = IntArray(1)
    GLES20.glGenRenderbuffers(1, rbArr, 0)
    s.depthRb = rbArr[0]
    GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER, s.depthRb)
    GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER, GLES20.GL_DEPTH_COMPONENT16, w, h)

    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, s.fbo)
    GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, s.colorTex, 0)
    GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER, GLES20.GL_DEPTH_ATTACHMENT, GLES20.GL_RENDERBUFFER, s.depthRb)

    s.fboW = w
    s.fboH = h
}

/**
 * Renders a true 3D solid mesh (extruded walls + caps when [extrudeDepth] > 0) and/or
 * perspective-projected textured surface (`frontBitmap`) using native OpenGL ES 2.0.
 *
 * Note: [rotZDeg] should be 0f (2D layer rotation is applied afterward on Android Canvas).
 */
