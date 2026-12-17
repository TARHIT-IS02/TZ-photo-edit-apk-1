package com.tzerone.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import jp.co.cyberagent.android.gpuimage.GPUImageRenderer
import jp.co.cyberagent.android.gpuimage.filter.GPUImageFilter
import jp.co.cyberagent.android.gpuimage.filter.GPUImageTwoInputFilter
import jp.co.cyberagent.android.gpuimage.util.OpenGlUtils
import jp.co.cyberagent.android.gpuimage.util.Rotation
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max

/**
 * High-performance persistent offscreen EGL14 + FBO runner for GPUImageFilter pipelines.
 * Reuses a persistent GL context, input texture, FBO target, direct ByteBuffer readback,
 * and BitmapPool output allocations up to hardware GL_MAX_TEXTURE_SIZE (capped at 8192px).
 */
object GpuOffscreenProcessor {

    private val lock = Any()

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var glInitialized = false
    private var cachedMaxTextureSize = 2048

    private var targetFboId = 0
    private var targetTexId = OpenGlUtils.NO_TEXTURE
    private var targetW = 0
    private var targetH = 0

    private var reusableInputTexId = OpenGlUtils.NO_TEXTURE
    private var reusableInputW = 0
    private var reusableInputH = 0

    private var readbackBuf: ByteBuffer? = null
    private var readbackCapBytes = 0

    private val cubeBuffer: FloatBuffer = ByteBuffer.allocateDirect(GPUImageRenderer.CUBE.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(GPUImageRenderer.CUBE)
            position(0)
        }

    // Flipped Y texture coordinates so glReadPixels directly matches top-down ARGB_8888 Bitmap rows
    private val FLIP_TEXTURE = floatArrayOf(
        0.0f, 0.0f,
        1.0f, 0.0f,
        0.0f, 1.0f,
        1.0f, 1.0f
    )
    private val flipTexBuffer: FloatBuffer = ByteBuffer.allocateDirect(FLIP_TEXTURE.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(FLIP_TEXTURE)
            position(0)
        }

    fun maxTextureSize(): Int = synchronized(lock) {
        if (!ensureContextLocked()) return 2048
        cachedMaxTextureSize
    }

    fun runFilter(src: Bitmap, filter: GPUImageFilter): Bitmap? {
        if (src.isRecycled || src.width < 2 || src.height < 2) return null
        val w = src.width
        val h = src.height
        return PerfTrace.section("GpuOffscreen.runFilter") {
            synchronized(lock) {
                var uploadedSrc: Bitmap? = null
                var prevMadeCurrent = false
                try {
                    if (!ensureContextLocked()) return@synchronized null
                    if (!makeCurrentLocked()) return@synchronized null
                    prevMadeCurrent = true

                    if (max(w, h) > cachedMaxTextureSize) {
                        return@synchronized null
                    }

                    // Ensure software ARGB_8888 upload without modifying caller bitmap
                    val uploadBmp = if (src.config == Bitmap.Config.ARGB_8888) {
                        src
                    } else {
                        src.copy(Bitmap.Config.ARGB_8888, false).also { uploadedSrc = it }
                    } ?: return@synchronized null

                    ensureTargetFboLocked(w, h)
                    if (targetFboId == 0 || targetTexId == OpenGlUtils.NO_TEXTURE) {
                        return@synchronized null
                    }

                    GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                    GLES20.glPixelStorei(GLES20.GL_PACK_ALIGNMENT, 1)

                    uploadInputTextureLocked(uploadBmp, w, h)

                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFboId)
                    GLES20.glViewport(0, 0, w, h)
                    GLES20.glDisable(GLES20.GL_DEPTH_TEST)
                    GLES20.glDisable(GLES20.GL_BLEND)
                    GLES20.glClearColor(0f, 0f, 0f, 0f)
                    GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

                    if (filter is GPUImageTwoInputFilter) {
                        // Match flipTexBuffer top-down Y orientation on the second input texture
                        filter.setRotation(Rotation.NORMAL, false, true)
                    }
                    filter.ifNeedInit()
                    filter.onOutputSizeChanged(w, h)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFboId)
                    GLES20.glViewport(0, 0, w, h)

                    cubeBuffer.position(0)
                    flipTexBuffer.position(0)
                    filter.onDraw(reusableInputTexId, cubeBuffer, flipTexBuffer)

                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFboId)
                    val byteCountLong = w.toLong() * h.toLong() * 4L
                    if (byteCountLong <= 0L || byteCountLong > Int.MAX_VALUE.toLong()) {
                        return@synchronized null
                    }
                    val buf = obtainReadbackBufferLocked(byteCountLong.toInt())
                    buf.position(0)
                    GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
                    buf.position(0)

                    val out = BitmapPool.acquire(w, h, Bitmap.Config.ARGB_8888)
                    out.copyPixelsFromBuffer(buf)
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                    out
                } catch (_: OutOfMemoryError) {
                    releaseGlLocked()
                    null
                } catch (_: Throwable) {
                    releaseGlLocked()
                    null
                } finally {
                    if (prevMadeCurrent) {
                        runCatching { filter.destroy() }
                        runCatching { GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0) }
                        runCatching { GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0) }
                        runCatching {
                            EGL14.eglMakeCurrent(
                                eglDisplay,
                                EGL14.EGL_NO_SURFACE,
                                EGL14.EGL_NO_SURFACE,
                                EGL14.EGL_NO_CONTEXT
                            )
                        }
                    }
                    uploadedSrc?.let { if (!it.isRecycled) BitmapPool.release(it) }
                }
            }
        }
    }

    private fun uploadInputTextureLocked(uploadBmp: Bitmap, w: Int, h: Int) {
        if (reusableInputTexId == OpenGlUtils.NO_TEXTURE) {
            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            reusableInputTexId = texIds[0]
            reusableInputW = 0
            reusableInputH = 0
        }
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, reusableInputTexId)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (reusableInputW == w && reusableInputH == h) {
            GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D, 0, 0, 0, uploadBmp)
        } else {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, uploadBmp, 0)
            reusableInputW = w
            reusableInputH = h
        }
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    private fun obtainReadbackBufferLocked(byteCount: Int): ByteBuffer {
        val current = readbackBuf
        if (current != null && readbackCapBytes >= byteCount) {
            return current
        }
        val allocBytes = byteCount.coerceAtLeast(1024 * 1024)
        val newBuf = ByteBuffer.allocateDirect(allocBytes).order(ByteOrder.nativeOrder())
        // Only cache buffers up to 32MB to avoid holding huge memory forever after 4K/8K export
        if (allocBytes <= 32 * 1024 * 1024) {
            readbackBuf = newBuf
            readbackCapBytes = allocBytes
        }
        return newBuf
    }

    private fun ensureTargetFboLocked(w: Int, h: Int) {
        if (targetFboId != 0 && targetTexId != OpenGlUtils.NO_TEXTURE && targetW == w && targetH == h) {
            return
        }
        if (targetTexId != OpenGlUtils.NO_TEXTURE) {
            GLES20.glDeleteTextures(1, intArrayOf(targetTexId), 0)
            targetTexId = OpenGlUtils.NO_TEXTURE
        }
        if (targetFboId == 0) {
            val fbos = IntArray(1)
            GLES20.glGenFramebuffers(1, fbos, 0)
            targetFboId = fbos[0]
        }
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        targetTexId = tex[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, targetTexId)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, targetFboId)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, targetTexId, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)

        targetW = w
        targetH = h
    }

    private fun ensureContextLocked(): Boolean {
        if (glInitialized && eglDisplay !== EGL14.EGL_NO_DISPLAY && eglContext !== EGL14.EGL_NO_CONTEXT && eglSurface !== EGL14.EGL_NO_SURFACE) {
            return true
        }
        releaseGlLocked()
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay === EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) return false

        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        if (!EGL14.eglChooseConfig(eglDisplay, configAttribs, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
            releaseGlLocked()
            return false
        }
        val cfg = configs[0] ?: return false
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext === EGL14.EGL_NO_CONTEXT) {
            releaseGlLocked()
            return false
        }
        val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreatePbufferSurface(eglDisplay, cfg, pbufAttribs, 0)
        if (eglSurface === EGL14.EGL_NO_SURFACE) {
            releaseGlLocked()
            return false
        }
        if (!makeCurrentLocked()) {
            releaseGlLocked()
            return false
        }
        val maxTex = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTex, 0)
        cachedMaxTextureSize = maxTex[0].coerceIn(2048, 8192)
        EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        glInitialized = true
        return true
    }

    private fun makeCurrentLocked(): Boolean {
        if (eglDisplay === EGL14.EGL_NO_DISPLAY || eglSurface === EGL14.EGL_NO_SURFACE || eglContext === EGL14.EGL_NO_CONTEXT) {
            return false
        }
        return EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    private fun releaseGlLocked() {
        if (eglDisplay !== EGL14.EGL_NO_DISPLAY) {
            if (glInitialized && makeCurrentLocked()) {
                if (reusableInputTexId != OpenGlUtils.NO_TEXTURE) {
                    GLES20.glDeleteTextures(1, intArrayOf(reusableInputTexId), 0)
                }
                if (targetTexId != OpenGlUtils.NO_TEXTURE) {
                    GLES20.glDeleteTextures(1, intArrayOf(targetTexId), 0)
                }
                if (targetFboId != 0) {
                    GLES20.glDeleteFramebuffers(1, intArrayOf(targetFboId), 0)
                }
            }
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface !== EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
            }
            if (eglContext !== EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
            }
            EGL14.eglTerminate(eglDisplay)
        }
        eglDisplay = EGL14.EGL_NO_DISPLAY
        eglContext = EGL14.EGL_NO_CONTEXT
        eglSurface = EGL14.EGL_NO_SURFACE
        targetFboId = 0
        targetTexId = OpenGlUtils.NO_TEXTURE
        targetW = 0
        targetH = 0
        reusableInputTexId = OpenGlUtils.NO_TEXTURE
        reusableInputW = 0
        reusableInputH = 0
        glInitialized = false
        readbackBuf = null
        readbackCapBytes = 0
    }
}
