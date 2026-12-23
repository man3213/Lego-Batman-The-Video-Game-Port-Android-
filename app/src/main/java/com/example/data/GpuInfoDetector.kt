package com.example.data

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20

data class GpuInfo(
    val renderer: String,
    val vendor: String,
    val glVersion: String,
    val glesMajor: Int,
    val detected: Boolean
) {
    val isAdreno: Boolean
        get() = renderer.contains("adreno", ignoreCase = true) ||
            vendor.contains("qualcomm", ignoreCase = true)

    val shortGlesVersion: String
        get() {
            val match = Regex("OpenGL ES\\s+([0-9]+\\.[0-9]+)").find(glVersion)
            return match?.groupValues?.get(1) ?: "$glesMajor.0"
        }

    val defaultDriverLabel: String
        get() = if (detected && renderer.isNotBlank()) {
            "System $renderer (Default)"
        } else {
            "System GPU (Default)"
        }
}

object GpuInfoDetector {

    @Volatile
    private var cached: GpuInfo? = null

    fun detect(fallbackGlesMajor: Int = 3, fallbackGlesVersion: String = "3.0"): GpuInfo {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val result = queryEglGpuInfo() ?: GpuInfo(
                renderer = "GPU Sistem",
                vendor = "",
                glVersion = "OpenGL ES $fallbackGlesVersion",
                glesMajor = fallbackGlesMajor,
                detected = false
            )
            if (result.detected) {
                cached = result
            }
            return result
        }
    }

    private fun queryEglGpuInfo(): GpuInfo? {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        var prevDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var prevDraw: EGLSurface = EGL14.EGL_NO_SURFACE
        var prevRead: EGLSurface = EGL14.EGL_NO_SURFACE
        var prevContext: EGLContext = EGL14.EGL_NO_CONTEXT

        return try {
            prevDisplay = EGL14.eglGetCurrentDisplay()
            prevDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            prevRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
            prevContext = EGL14.eglGetCurrentContext()

            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null

            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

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
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                return null
            }
            val config = configs[0]!!

            val pbufferAttribs = intArrayOf(
                EGL14.EGL_WIDTH, 1,
                EGL14.EGL_HEIGHT, 1,
                EGL14.EGL_NONE
            )
            surface = EGL14.eglCreatePbufferSurface(display, config, pbufferAttribs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return null

            // Prefer OpenGL ES 3 context first, fall back cleanly to ES 2
            var createdMajor = 3
            context = EGL14.eglCreateContext(
                display,
                config,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE),
                0
            )
            if (context == EGL14.EGL_NO_CONTEXT) {
                createdMajor = 2
                context = EGL14.eglCreateContext(
                    display,
                    config,
                    EGL14.EGL_NO_CONTEXT,
                    intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                    0
                )
            }
            if (context == EGL14.EGL_NO_CONTEXT) return null

            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null

            val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim().orEmpty()
            val vendor = GLES20.glGetString(GLES20.GL_VENDOR)?.trim().orEmpty()
            val glVersion = GLES20.glGetString(GLES20.GL_VERSION)?.trim().orEmpty()

            if (renderer.isBlank()) return null

            val majorFromStr = Regex("OpenGL ES\\s+([0-9]+)").find(glVersion)
                ?.groupValues?.get(1)?.toIntOrNull() ?: createdMajor

            GpuInfo(
                renderer = renderer,
                vendor = vendor,
                glVersion = glVersion.ifBlank { "OpenGL ES $majorFromStr.0" },
                glesMajor = majorFromStr.coerceIn(2, 3),
                detected = true
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY) {
                if (prevDisplay != EGL14.EGL_NO_DISPLAY && prevContext != EGL14.EGL_NO_CONTEXT) {
                    EGL14.eglMakeCurrent(prevDisplay, prevDraw, prevRead, prevContext)
                } else {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                }
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
            }
        }
    }
}
