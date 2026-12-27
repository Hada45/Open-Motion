package android.opengl

private fun noGl(): Nothing = throw UnsupportedOperationException("OpenGL ES is not used on iOS")

class EGLDisplay internal constructor()
class EGLContext internal constructor()
class EGLSurface internal constructor()
class EGLConfig internal constructor()

object EGL14 {
    const val EGL_RED_SIZE = 0x3024
    const val EGL_GREEN_SIZE = 0x3023
    const val EGL_BLUE_SIZE = 0x3022
    const val EGL_ALPHA_SIZE = 0x3021
    const val EGL_RENDERABLE_TYPE = 0x3040
    const val EGL_OPENGL_ES2_BIT = 0x0004
    const val EGL_CONTEXT_CLIENT_VERSION = 0x3098
    const val EGL_NONE = 0x3038
    const val EGL_DEFAULT_DISPLAY = 0
    val EGL_NO_CONTEXT = EGLContext()
    val EGL_NO_SURFACE = EGLSurface()
    val EGL_NO_DISPLAY = EGLDisplay()
    fun eglGetDisplay(id: Int): EGLDisplay = noGl()
    fun eglInitialize(d: EGLDisplay, major: IntArray?, majorOffset: Int, minor: IntArray?, minorOffset: Int): Boolean = noGl()
    fun eglChooseConfig(d: EGLDisplay, attribs: IntArray, attribsOffset: Int, configs: Array<EGLConfig?>, configsOffset: Int, size: Int, count: IntArray, countOffset: Int): Boolean = noGl()
    fun eglCreateContext(d: EGLDisplay, config: EGLConfig?, share: EGLContext, attribs: IntArray, offset: Int): EGLContext = noGl()
    fun eglCreateWindowSurface(d: EGLDisplay, config: EGLConfig?, window: Any?, attribs: IntArray, offset: Int): EGLSurface = noGl()
    fun eglMakeCurrent(d: EGLDisplay, draw: EGLSurface, read: EGLSurface, context: EGLContext): Boolean = noGl()
    fun eglSwapBuffers(d: EGLDisplay, surface: EGLSurface): Boolean = noGl()
    fun eglDestroySurface(d: EGLDisplay, surface: EGLSurface): Boolean = noGl()
    fun eglDestroyContext(d: EGLDisplay, context: EGLContext): Boolean = noGl()
    fun eglReleaseThread(): Boolean = noGl()
    fun eglTerminate(d: EGLDisplay): Boolean = noGl()
    fun eglGetError(): Int = 0x3000
}

object EGLExt {
    const val EGL_RECORDABLE_ANDROID = 0x3142
    fun eglPresentationTimeANDROID(d: EGLDisplay, surface: EGLSurface, ns: Long): Boolean = noGl()
}

object GLES11Ext {
    const val GL_TEXTURE_EXTERNAL_OES = 0x8D65
}

object GLES20 {
    const val GL_CLAMP_TO_EDGE = 0x812F
    const val GL_COLOR_BUFFER_BIT = 0x4000
    const val GL_COMPILE_STATUS = 0x8B81
    const val GL_FLOAT = 0x1406
    const val GL_FRAGMENT_SHADER = 0x8B30
    const val GL_VERTEX_SHADER = 0x8B31
    const val GL_LINEAR = 0x2601
    const val GL_LINK_STATUS = 0x8B82
    const val GL_TEXTURE_MAG_FILTER = 0x2800
    const val GL_TEXTURE_MIN_FILTER = 0x2801
    const val GL_TEXTURE_WRAP_S = 0x2802
    const val GL_TEXTURE_WRAP_T = 0x2803
    const val GL_TRIANGLE_STRIP = 0x0005
    const val GL_TEXTURE_2D = 0x0DE1
    const val GL_TEXTURE0 = 0x84C0
    fun glAttachShader(program: Int, shader: Int): Unit = noGl()
    fun glBindTexture(target: Int, texture: Int): Unit = noGl()
    fun glActiveTexture(texture: Int): Unit = noGl()
    fun glClear(mask: Int): Unit = noGl()
    fun glClearColor(r: Float, g: Float, b: Float, a: Float): Unit = noGl()
    fun glCompileShader(shader: Int): Unit = noGl()
    fun glCreateProgram(): Int = noGl()
    fun glCreateShader(type: Int): Int = noGl()
    fun glDeleteProgram(program: Int): Unit = noGl()
    fun glDeleteShader(shader: Int): Unit = noGl()
    fun glDeleteTextures(n: Int, textures: IntArray, offset: Int): Unit = noGl()
    fun glDrawArrays(mode: Int, first: Int, count: Int): Unit = noGl()
    fun glEnableVertexAttribArray(index: Int): Unit = noGl()
    fun glGenTextures(n: Int, textures: IntArray, offset: Int): Unit = noGl()
    fun glGetAttribLocation(program: Int, name: String): Int = noGl()
    fun glGetUniformLocation(program: Int, name: String): Int = noGl()
    fun glGetProgramInfoLog(program: Int): String = noGl()
    fun glGetShaderInfoLog(shader: Int): String = noGl()
    fun glGetProgramiv(program: Int, name: Int, params: IntArray, offset: Int): Unit = noGl()
    fun glGetShaderiv(shader: Int, name: Int, params: IntArray, offset: Int): Unit = noGl()
    fun glLinkProgram(program: Int): Unit = noGl()
    fun glShaderSource(shader: Int, source: String): Unit = noGl()
    fun glTexParameteri(target: Int, name: Int, value: Int): Unit = noGl()
    fun glUniform1i(location: Int, x: Int): Unit = noGl()
    fun glUniform2f(location: Int, x: Float, y: Float): Unit = noGl()
    fun glUniformMatrix4fv(location: Int, count: Int, transpose: Boolean, value: FloatArray, offset: Int): Unit = noGl()
    fun glUseProgram(program: Int): Unit = noGl()
    fun glVertexAttribPointer(index: Int, size: Int, type: Int, normalized: Boolean, stride: Int, buffer: java.nio.Buffer): Unit = noGl()
    fun glViewport(x: Int, y: Int, width: Int, height: Int): Unit = noGl()
    fun glFinish(): Unit = noGl()
}

@kotlin.native.ObjCName("GlMatrix") object Matrix {
    fun setIdentityM(m: FloatArray, offset: Int) {
        for (i in 0 until 16) m[offset + i] = if (i % 5 == 0) 1f else 0f
    }
    fun scaleM(m: FloatArray, offset: Int, x: Float, y: Float, z: Float) {
        for (i in 0 until 4) {
            m[offset + i] *= x
            m[offset + 4 + i] *= y
            m[offset + 8 + i] *= z
        }
    }
    fun translateM(m: FloatArray, offset: Int, x: Float, y: Float, z: Float) {
        for (i in 0 until 4) m[offset + 12 + i] += m[offset + i] * x + m[offset + 4 + i] * y + m[offset + 8 + i] * z
    }
    fun rotateM(m: FloatArray, offset: Int, a: Float, x: Float, y: Float, z: Float): Unit = noGl()
    fun multiplyMM(result: FloatArray, resultOffset: Int, lhs: FloatArray, lhsOffset: Int, rhs: FloatArray, rhsOffset: Int) {
        val out = FloatArray(16)
        for (i in 0 until 4) for (j in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += lhs[lhsOffset + k * 4 + j] * rhs[rhsOffset + i * 4 + k]
            out[i * 4 + j] = s
        }
        out.copyInto(result, resultOffset)
    }
}
