package com.plainbrowser.ui.designsystem

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES30.*
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** The phone cannot draw it, or not any more, or nobody wants it. Whoever shows the paper plays its fallback. */
internal class PaperError(step: String, code: Int) : Exception("$step 0x${code.toString(16)}")

/** For tests: fails on purpose at a step from its first time on, `swap`, or from a later one, `swap@40`. With [held] it stands still there until that opens. */
internal class PaperFaults(fault: String? = null, private val held: CountDownLatch? = null) {
    /** Contexts that have not been let go. */
    val open = AtomicInteger()
    private val step = fault?.substringBefore('@')
    private var left = fault?.substringAfter('@', "1")?.toInt() ?: 0

    fun check(step: String, isGood: Boolean, code: () -> Int = EGL14::eglGetError) {
        val isHit = step == this.step && --left <= 0
        if (isHit && held != null) held.await()
        if (!isGood || isHit && held == null) throw PaperError(step, code())
    }
}

/**
 * A context and what it shows: a window's surface, or null for nothing. One thread owns it. [samples]: 0, where [PaperMemory] has them, or
 * 4 of the surface's own, which not every driver offers.
 */
internal class PaperEgl(window: Any?, private val faults: PaperFaults, samples: Int = 0) {
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    init {
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            faults.check("display", EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0))
            val configs = arrayOfNulls<EGLConfig>(64)
            val found = IntArray(1)
            val wanted = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_DEPTH_SIZE, samples * 6,
                EGL14.EGL_SAMPLE_BUFFERS, samples / 4, EGL14.EGL_SAMPLES, samples, EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, if (window == null) EGL14.EGL_PBUFFER_BIT else EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE,
            )
            faults.check(if (samples > 0) "samples" else "config", EGL14.eglChooseConfig(display, wanted, 0, configs, 0, configs.size, found, 0) && found[0] > 0)
            // Emulators offer some that they then make no context of version 3 for.
            val config = configs.take(found[0]).firstOrNull {
                context = EGL14.eglCreateContext(display, it, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
                context != EGL14.EGL_NO_CONTEXT
            }
            if (context != EGL14.EGL_NO_CONTEXT) faults.open.incrementAndGet()
            faults.check("context", context != EGL14.EGL_NO_CONTEXT)
            surface = if (window == null) {
                EGL14.eglCreatePbufferSurface(display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            } else {
                EGL14.eglCreateWindowSurface(display, config, window, intArrayOf(EGL14.EGL_NONE), 0)
            }
            faults.check("surface", surface != EGL14.EGL_NO_SURFACE)
            faults.check("current", EGL14.eglMakeCurrent(display, surface, surface, context))
        } catch (error: Exception) {
            release()
            throw error
        }
    }

    /** Hands the picture over. It fails when the context is lost or what it draws into is gone. */
    fun swap() = faults.check("swap", EGL14.eglSwapBuffers(display, surface))

    fun release() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (context != EGL14.EGL_NO_CONTEXT && EGL14.eglDestroyContext(display, context)) faults.open.decrementAndGet()
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)     // counted by Android: the window's own renderer keeps its display
        display = EGL14.EGL_NO_DISPLAY
    }
}

/** Four samples of each pixel in a buffer of our own: drivers differ in which windows they give any, and one without a window may lack alpha. */
internal class PaperMemory(private val width: Int, private val height: Int, private val faults: PaperFaults) {
    private val frames = IntArray(2).also { glGenFramebuffers(2, it, 0) }
    private val buffers = IntArray(3).also { glGenRenderbuffers(3, it, 0) }

    init {
        fun attach(buffer: Int, place: Int, samples: Int, format: Int) {
            glBindRenderbuffer(GL_RENDERBUFFER, buffer)
            glRenderbufferStorageMultisample(GL_RENDERBUFFER, samples, format, width, height)
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, place, GL_RENDERBUFFER, buffer)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, frames[1])
        attach(buffers[2], GL_COLOR_ATTACHMENT0, 0, GL_RGBA8)
        glBindFramebuffer(GL_FRAMEBUFFER, frames[0])
        attach(buffers[0], GL_COLOR_ATTACHMENT0, 4, GL_RGBA8)
        attach(buffers[1], GL_DEPTH_ATTACHMENT, 4, GL_DEPTH_COMPONENT24)
        faults.check("memory", glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) { 0 }
    }

    /** Puts the picture just drawn into the window's surface. What comes until [again] is drawn there. */
    fun show() {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0)
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST)
        // A tiling GPU need not write back what nobody reads again.
        glInvalidateFramebuffer(GL_READ_FRAMEBUFFER, 2, intArrayOf(GL_COLOR_ATTACHMENT0, GL_DEPTH_ATTACHMENT), 0)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
    }

    fun again() = glBindFramebuffer(GL_FRAMEBUFFER, frames[0])

    fun release() {
        glDeleteFramebuffers(2, frames, 0)
        glDeleteRenderbuffers(3, buffers, 0)
    }

    /** The picture just drawn, its first row at the top. */
    fun read(): ByteArray {
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, frames[1])
        glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST)
        glBindFramebuffer(GL_READ_FRAMEBUFFER, frames[1])
        val pixels = ByteBuffer.allocateDirect(width * height * 4)
        glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
        faults.check("read", glGetError() == GL_NO_ERROR) { 0 }
        glBindFramebuffer(GL_FRAMEBUFFER, frames[0])
        val rows = ByteArray(pixels.capacity())
        for (row in 0 until height) {
            pixels.position((height - 1 - row) * width * 4)
            pixels.get(rows, row * width * 4, width * 4)
        }
        return rows
    }
}

/**
 * A context on [window], or on nothing for null, with four samples a pixel: the window's own, or where the driver offers none, those of [PaperMemory], which
 * cost more. Programs, textures and meshes are made here and go with it, so nobody else has to let them go. [goOn] is asked before each program and texture.
 */
internal class PaperGl(window: Any?, val width: Int, val height: Int, private val faults: PaperFaults, private val goOn: () -> Unit = {}) : PaperScreen {
    private val letGo = mutableListOf<() -> Unit>()
    private val memory: PaperMemory?
    private val egl: PaperEgl
    /** The window has its own samples. */
    val isDirect get() = memory == null

    init {
        val direct = if (window == null) null else try { PaperEgl(window, faults, samples = 4) } catch (_: PaperError) { null }
        egl = direct ?: PaperEgl(window, faults)
        memory = if (direct == null) try { PaperMemory(width, height, faults) } catch (error: PaperError) { egl.release(); throw error } else null
    }

    /** After a figure has made its things. */
    fun check() {
        faults.check("upload", glGetError() == GL_NO_ERROR) { 0 }
        glViewport(0, 0, width, height)
        // The printed side of a sheet is drawn clockwise.
        glFrontFace(GL_CW)
        glEnable(GL_BLEND)
        glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        glEnable(GL_DEPTH_TEST)
        glClearColor(0f, 0f, 0f, 0f)
    }

    override fun show() {
        // What lies behind the picture is no part of it: a tiling GPU need not write it back.
        if (memory == null) glInvalidateFramebuffer(GL_FRAMEBUFFER, 1, intArrayOf(GL_DEPTH), 0) else memory.show()
        egl.swap()
        memory?.again()
    }

    override fun settle() = glFinish()
    fun read(): ByteArray = checkNotNull(memory).read()

    override fun release() {
        // The end of the context should free all of it, but an emulator's driver keeps 250 kB each time.
        letGo.forEach { it() }
        letGo.clear()
        memory?.release()
        egl.release()
    }

    class Program(private val id: Int, private val places: Map<String, Int>) {
        /** [numbers]: four for each of [names]. */
        fun use(numbers: FloatArray, names: List<String>, vararg pictures: Pair<String, Int>) {
            glUseProgram(id)
            for ((i, name) in names.withIndex()) glUniform4fv(places.getValue(name), 1, numbers, i * 4)
            for ((unit, picture) in pictures.withIndex()) {
                glActiveTexture(GL_TEXTURE0 + unit)
                glBindTexture(GL_TEXTURE_2D, picture.second)
                glUniform1i(places.getValue(picture.first), unit)
            }
        }

        /** Of the program in use: an array of fours. */
        fun set(name: String, rows: FloatArray) = glUniform4fv(places.getValue(name), rows.size / 4, rows, 0)
    }

    fun program(vertex: String, fragment: String, names: List<String>): Program {
        goOn()
        val id = glCreateProgram()
        letGo += { glDeleteProgram(id) }
        for ((kind, source) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
            val shader = glCreateShader(kind)
            glShaderSource(shader, source)
            glCompileShader(shader)
            val state = IntArray(1)
            glGetShaderiv(shader, GL_COMPILE_STATUS, state, 0)
            glAttachShader(id, shader)
            glDeleteShader(shader)
            faults.check("shader", state[0] != 0) { 0 }
        }
        glLinkProgram(id)
        val state = IntArray(1)
        glGetProgramiv(id, GL_LINK_STATUS, state, 0)
        faults.check("program", state[0] != 0) { 0 }
        // One that the shader does not use has no place, which the setters pass over.
        return Program(id, names.associateWith { glGetUniformLocation(id, it) })
    }

    fun texture(bitmap: Bitmap, wrap: Int = GL_CLAMP_TO_EDGE, isMipmapped: Boolean = false): Int {
        goOn()
        val ids = IntArray(1).also { glGenTextures(1, it, 0) }
        letGo += { glDeleteTextures(1, ids, 0) }
        val id = ids[0]
        glBindTexture(GL_TEXTURE_2D, id)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, if (isMipmapped) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap)
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, bitmap, 0)
        if (isMipmapped) glGenerateMipmap(GL_TEXTURE_2D)
        return id
    }

    fun mesh(vertices: FloatArray?, indices: ShortArray): Int {
        val ids = IntArray(1).also { glGenVertexArrays(1, it, 0) }
        val id = ids[0]
        val buffers = IntArray(2).also { glGenBuffers(2, it, 0) }
        letGo += {
            glDeleteVertexArrays(1, ids, 0)
            glDeleteBuffers(2, buffers, 0)
        }
        glBindVertexArray(id)
        if (vertices != null) {
            val bytes = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder())
            bytes.asFloatBuffer().put(vertices)
            glBindBuffer(GL_ARRAY_BUFFER, buffers[0])
            glBufferData(GL_ARRAY_BUFFER, bytes.capacity(), bytes, GL_STATIC_DRAW)
            glEnableVertexAttribArray(0)
            glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0)
        }
        val bytes = ByteBuffer.allocateDirect(indices.size * 2).order(ByteOrder.nativeOrder())
        bytes.asShortBuffer().put(indices)
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, buffers[1])
        glBufferData(GL_ELEMENT_ARRAY_BUFFER, bytes.capacity(), bytes, GL_STATIC_DRAW)
        glBindVertexArray(0)
        return id
    }
}
