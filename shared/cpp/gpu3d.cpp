#include "gpu3d.h"

#include "include/core/SkCanvas.h"

#include <atomic>

#if defined(__ANDROID__) || defined(_WIN32)

#include "include/core/SkBitmap.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkData.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPixmap.h"
#include "include/core/SkSamplingOptions.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/SkImageGanesh.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"

#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdio>
#include <cstring>
#include <list>
#include <vector>

#if defined(__ANDROID__)
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/log.h>
#include "include/gpu/ganesh/GrBackendSurface.h"
#include "include/gpu/ganesh/gl/GrGLBackendSurface.h"

#define LOGI3D(...) __android_log_print(ANDROID_LOG_INFO, "AMGpu3D", __VA_ARGS__)
#define LOGE3D(...) __android_log_print(ANDROID_LOG_ERROR, "AMGpu3D", __VA_ARGS__)
#elif defined(_WIN32)
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#include <GL/gl.h>

#define LOGI3D(fmt, ...) std::fprintf(stderr, "[AMGpu3D] " fmt "\n", ##__VA_ARGS__)
#define LOGE3D(fmt, ...) std::fprintf(stderr, "[AMGpu3D] ERROR: " fmt "\n", ##__VA_ARGS__)

#ifndef GL_CLAMP_TO_EDGE
#define GL_CLAMP_TO_EDGE 0x812F
#endif
#ifndef GL_RGBA8
#define GL_RGBA8 0x8058
#endif
#ifndef GL_DEPTH_COMPONENT24
#define GL_DEPTH_COMPONENT24 0x81A6
#endif
#ifndef GL_FRAMEBUFFER
#define GL_FRAMEBUFFER 0x8D40
#endif
#ifndef GL_READ_FRAMEBUFFER
#define GL_READ_FRAMEBUFFER 0x8CA8
#endif
#ifndef GL_DRAW_FRAMEBUFFER
#define GL_DRAW_FRAMEBUFFER 0x8CA9
#endif
#ifndef GL_RENDERBUFFER
#define GL_RENDERBUFFER 0x8D41
#endif
#ifndef GL_COLOR_ATTACHMENT0
#define GL_COLOR_ATTACHMENT0 0x8CE0
#endif
#ifndef GL_DEPTH_ATTACHMENT
#define GL_DEPTH_ATTACHMENT 0x8D00
#endif
#ifndef GL_FRAMEBUFFER_COMPLETE
#define GL_FRAMEBUFFER_COMPLETE 0x8CD5
#endif
#ifndef GL_ARRAY_BUFFER
#define GL_ARRAY_BUFFER 0x8892
#endif
#ifndef GL_STREAM_DRAW
#define GL_STREAM_DRAW 0x88E0
#endif
#ifndef GL_VERTEX_SHADER
#define GL_VERTEX_SHADER 0x8B31
#endif
#ifndef GL_FRAGMENT_SHADER
#define GL_FRAGMENT_SHADER 0x8B30
#endif
#ifndef GL_COMPILE_STATUS
#define GL_COMPILE_STATUS 0x8B81
#endif
#ifndef GL_LINK_STATUS
#define GL_LINK_STATUS 0x8B82
#endif
#ifndef GL_TEXTURE0
#define GL_TEXTURE0 0x84C0
#endif
#ifndef GL_TEXTURE1
#define GL_TEXTURE1 0x84C1
#endif
#ifndef GL_MAX_SAMPLES
#define GL_MAX_SAMPLES 0x8D57
#endif
#ifndef GL_MAX_RENDERBUFFER_SIZE
#define GL_MAX_RENDERBUFFER_SIZE 0x84E8
#endif
#ifndef WGL_CONTEXT_MAJOR_VERSION_ARB
#define WGL_CONTEXT_MAJOR_VERSION_ARB 0x2091
#endif
#ifndef WGL_CONTEXT_MINOR_VERSION_ARB
#define WGL_CONTEXT_MINOR_VERSION_ARB 0x2092
#endif
#ifndef WGL_CONTEXT_PROFILE_MASK_ARB
#define WGL_CONTEXT_PROFILE_MASK_ARB 0x9126
#endif
#ifndef WGL_CONTEXT_CORE_PROFILE_BIT_ARB
#define WGL_CONTEXT_CORE_PROFILE_BIT_ARB 0x00000001
#endif

typedef char am_GLchar;
typedef std::ptrdiff_t am_GLsizeiptr;
#endif  // _WIN32

#endif  // __ANDROID__ || _WIN32

namespace am::gpu3d {
namespace {

std::atomic<bool> gEnabled{true};
std::atomic<uint64_t> gSceneVersion{1};

#if defined(__ANDROID__) || defined(_WIN32)

#if defined(_WIN32)
struct WinGlProcs {
    using PfnCreateShader = GLuint(APIENTRY*)(GLenum);
    using PfnShaderSource = void(APIENTRY*)(GLuint, GLsizei, const am_GLchar* const*, const GLint*);
    using PfnCompileShader = void(APIENTRY*)(GLuint);
    using PfnGetShaderiv = void(APIENTRY*)(GLuint, GLenum, GLint*);
    using PfnGetShaderInfoLog = void(APIENTRY*)(GLuint, GLsizei, GLsizei*, am_GLchar*);
    using PfnDeleteShader = void(APIENTRY*)(GLuint);
    using PfnCreateProgram = GLuint(APIENTRY*)();
    using PfnAttachShader = void(APIENTRY*)(GLuint, GLuint);
    using PfnLinkProgram = void(APIENTRY*)(GLuint);
    using PfnGetProgramiv = void(APIENTRY*)(GLuint, GLenum, GLint*);
    using PfnGetProgramInfoLog = void(APIENTRY*)(GLuint, GLsizei, GLsizei*, am_GLchar*);
    using PfnDeleteProgram = void(APIENTRY*)(GLuint);
    using PfnUseProgram = void(APIENTRY*)(GLuint);
    using PfnGetUniformLocation = GLint(APIENTRY*)(GLuint, const am_GLchar*);
    using PfnUniform1i = void(APIENTRY*)(GLint, GLint);
    using PfnUniform1f = void(APIENTRY*)(GLint, GLfloat);
    using PfnUniformMatrix4fv = void(APIENTRY*)(GLint, GLsizei, GLboolean, const GLfloat*);
    using PfnGenVertexArrays = void(APIENTRY*)(GLsizei, GLuint*);
    using PfnDeleteVertexArrays = void(APIENTRY*)(GLsizei, const GLuint*);
    using PfnBindVertexArray = void(APIENTRY*)(GLuint);
    using PfnGenBuffers = void(APIENTRY*)(GLsizei, GLuint*);
    using PfnDeleteBuffers = void(APIENTRY*)(GLsizei, const GLuint*);
    using PfnBindBuffer = void(APIENTRY*)(GLenum, GLuint);
    using PfnBufferData = void(APIENTRY*)(GLenum, am_GLsizeiptr, const void*, GLenum);
    using PfnEnableVertexAttribArray = void(APIENTRY*)(GLuint);
    using PfnDisableVertexAttribArray = void(APIENTRY*)(GLuint);
    using PfnVertexAttribPointer = void(APIENTRY*)(GLuint, GLint, GLenum, GLboolean, GLsizei, const void*);
    using PfnGenFramebuffers = void(APIENTRY*)(GLsizei, GLuint*);
    using PfnDeleteFramebuffers = void(APIENTRY*)(GLsizei, const GLuint*);
    using PfnBindFramebuffer = void(APIENTRY*)(GLenum, GLuint);
    using PfnFramebufferTexture2D = void(APIENTRY*)(GLenum, GLenum, GLenum, GLuint, GLint);
    using PfnFramebufferRenderbuffer = void(APIENTRY*)(GLenum, GLenum, GLenum, GLuint);
    using PfnCheckFramebufferStatus = GLenum(APIENTRY*)(GLenum);
    using PfnGenRenderbuffers = void(APIENTRY*)(GLsizei, GLuint*);
    using PfnDeleteRenderbuffers = void(APIENTRY*)(GLsizei, const GLuint*);
    using PfnBindRenderbuffer = void(APIENTRY*)(GLenum, GLuint);
    using PfnRenderbufferStorage = void(APIENTRY*)(GLenum, GLenum, GLsizei, GLsizei);
    using PfnRenderbufferStorageMultisample = void(APIENTRY*)(GLenum, GLsizei, GLenum, GLsizei, GLsizei);
    using PfnBlitFramebuffer = void(APIENTRY*)(GLint, GLint, GLint, GLint, GLint, GLint, GLint, GLint, GLbitfield, GLenum);
    using PfnActiveTexture = void(APIENTRY*)(GLenum);
    using PfnBlendFuncSeparate = void(APIENTRY*)(GLenum, GLenum, GLenum, GLenum);
    using PfnBindSampler = void(APIENTRY*)(GLuint, GLuint);

    PfnCreateShader createShader = nullptr;
    PfnShaderSource shaderSource = nullptr;
    PfnCompileShader compileShader = nullptr;
    PfnGetShaderiv getShaderiv = nullptr;
    PfnGetShaderInfoLog getShaderInfoLog = nullptr;
    PfnDeleteShader deleteShader = nullptr;
    PfnCreateProgram createProgram = nullptr;
    PfnAttachShader attachShader = nullptr;
    PfnLinkProgram linkProgram = nullptr;
    PfnGetProgramiv getProgramiv = nullptr;
    PfnGetProgramInfoLog getProgramInfoLog = nullptr;
    PfnDeleteProgram deleteProgram = nullptr;
    PfnUseProgram useProgram = nullptr;
    PfnGetUniformLocation getUniformLocation = nullptr;
    PfnUniform1i uniform1i = nullptr;
    PfnUniform1f uniform1f = nullptr;
    PfnUniformMatrix4fv uniformMatrix4fv = nullptr;
    PfnGenVertexArrays genVertexArrays = nullptr;
    PfnDeleteVertexArrays deleteVertexArrays = nullptr;
    PfnBindVertexArray bindVertexArray = nullptr;
    PfnGenBuffers genBuffers = nullptr;
    PfnDeleteBuffers deleteBuffers = nullptr;
    PfnBindBuffer bindBuffer = nullptr;
    PfnBufferData bufferData = nullptr;
    PfnEnableVertexAttribArray enableVertexAttribArray = nullptr;
    PfnDisableVertexAttribArray disableVertexAttribArray = nullptr;
    PfnVertexAttribPointer vertexAttribPointer = nullptr;
    PfnGenFramebuffers genFramebuffers = nullptr;
    PfnDeleteFramebuffers deleteFramebuffers = nullptr;
    PfnBindFramebuffer bindFramebuffer = nullptr;
    PfnFramebufferTexture2D framebufferTexture2D = nullptr;
    PfnFramebufferRenderbuffer framebufferRenderbuffer = nullptr;
    PfnCheckFramebufferStatus checkFramebufferStatus = nullptr;
    PfnGenRenderbuffers genRenderbuffers = nullptr;
    PfnDeleteRenderbuffers deleteRenderbuffers = nullptr;
    PfnBindRenderbuffer bindRenderbuffer = nullptr;
    PfnRenderbufferStorage renderbufferStorage = nullptr;
    PfnRenderbufferStorageMultisample renderbufferStorageMultisample = nullptr;
    PfnBlitFramebuffer blitFramebuffer = nullptr;
    PfnActiveTexture activeTexture = nullptr;
    PfnBlendFuncSeparate blendFuncSeparate = nullptr;
    PfnBindSampler bindSampler = nullptr;

    static void* GetProc(const char* name) {
        void* p = reinterpret_cast<void*>(wglGetProcAddress(name));
        if (!p || p == reinterpret_cast<void*>(0x1) || p == reinterpret_cast<void*>(0x2) ||
            p == reinterpret_cast<void*>(0x3) || p == reinterpret_cast<void*>(-1)) {
            static HMODULE glMod = GetModuleHandleW(L"opengl32.dll");
            p = glMod ? reinterpret_cast<void*>(GetProcAddress(glMod, name)) : nullptr;
        }
        return p;
    }

    template <typename T>
    static bool Load(T& out, const char* name, bool required = true) {
        out = reinterpret_cast<T>(GetProc(name));
        if (required && !out) {
            LOGE3D("missing GL function: %s", name);
            return false;
        }
        return true;
    }

    bool loadAll() {
        return Load(createShader, "glCreateShader") &&
               Load(shaderSource, "glShaderSource") &&
               Load(compileShader, "glCompileShader") &&
               Load(getShaderiv, "glGetShaderiv") &&
               Load(getShaderInfoLog, "glGetShaderInfoLog") &&
               Load(deleteShader, "glDeleteShader") &&
               Load(createProgram, "glCreateProgram") &&
               Load(attachShader, "glAttachShader") &&
               Load(linkProgram, "glLinkProgram") &&
               Load(getProgramiv, "glGetProgramiv") &&
               Load(getProgramInfoLog, "glGetProgramInfoLog") &&
               Load(deleteProgram, "glDeleteProgram") &&
               Load(useProgram, "glUseProgram") &&
               Load(getUniformLocation, "glGetUniformLocation") &&
               Load(uniform1i, "glUniform1i") &&
               Load(uniform1f, "glUniform1f") &&
               Load(uniformMatrix4fv, "glUniformMatrix4fv") &&
               Load(genVertexArrays, "glGenVertexArrays") &&
               Load(deleteVertexArrays, "glDeleteVertexArrays") &&
               Load(bindVertexArray, "glBindVertexArray") &&
               Load(genBuffers, "glGenBuffers") &&
               Load(deleteBuffers, "glDeleteBuffers") &&
               Load(bindBuffer, "glBindBuffer") &&
               Load(bufferData, "glBufferData") &&
               Load(enableVertexAttribArray, "glEnableVertexAttribArray") &&
               Load(disableVertexAttribArray, "glDisableVertexAttribArray") &&
               Load(vertexAttribPointer, "glVertexAttribPointer") &&
               Load(genFramebuffers, "glGenFramebuffers") &&
               Load(deleteFramebuffers, "glDeleteFramebuffers") &&
               Load(bindFramebuffer, "glBindFramebuffer") &&
               Load(framebufferTexture2D, "glFramebufferTexture2D") &&
               Load(framebufferRenderbuffer, "glFramebufferRenderbuffer") &&
               Load(checkFramebufferStatus, "glCheckFramebufferStatus") &&
               Load(genRenderbuffers, "glGenRenderbuffers") &&
               Load(deleteRenderbuffers, "glDeleteRenderbuffers") &&
               Load(bindRenderbuffer, "glBindRenderbuffer") &&
               Load(renderbufferStorage, "glRenderbufferStorage") &&
               Load(activeTexture, "glActiveTexture") &&
               Load(blendFuncSeparate, "glBlendFuncSeparate") &&
               Load(renderbufferStorageMultisample, "glRenderbufferStorageMultisample", false) &&
               Load(blitFramebuffer, "glBlitFramebuffer", false) &&
               Load(bindSampler, "glBindSampler", false);
    }
};

thread_local WinGlProcs gWinGl;

static bool IsUsableWinGl(const char* version, const char* renderer) {
    int major = 0, minor = 0;
    if (!version || !renderer) return false;
    if (std::sscanf(version, "%d.%d", &major, &minor) < 1) return false;
    if (major < 3 || (major == 3 && minor < 3)) return false;
    for (const char* soft : {"GDI Generic", "llvmpipe", "softpipe", "SwiftShader"}) {
        if (std::strstr(renderer, soft)) return false;
    }
    return true;
}

inline GLuint am_CreateShader(GLenum t) { return gWinGl.createShader(t); }
inline void am_ShaderSource(GLuint s, GLsizei c, const am_GLchar* const* src, const GLint* len) { gWinGl.shaderSource(s, c, src, len); }
inline void am_CompileShader(GLuint s) { gWinGl.compileShader(s); }
inline void am_GetShaderiv(GLuint s, GLenum p, GLint* v) { gWinGl.getShaderiv(s, p, v); }
inline void am_GetShaderInfoLog(GLuint s, GLsizei m, GLsizei* l, am_GLchar* log) { gWinGl.getShaderInfoLog(s, m, l, log); }
inline void am_DeleteShader(GLuint s) { gWinGl.deleteShader(s); }
inline GLuint am_CreateProgram() { return gWinGl.createProgram(); }
inline void am_AttachShader(GLuint p, GLuint s) { gWinGl.attachShader(p, s); }
inline void am_LinkProgram(GLuint p) { gWinGl.linkProgram(p); }
inline void am_GetProgramiv(GLuint p, GLenum pname, GLint* v) { gWinGl.getProgramiv(p, pname, v); }
inline void am_GetProgramInfoLog(GLuint p, GLsizei m, GLsizei* l, am_GLchar* log) { gWinGl.getProgramInfoLog(p, m, l, log); }
inline void am_DeleteProgram(GLuint p) { gWinGl.deleteProgram(p); }
inline void am_UseProgram(GLuint p) { gWinGl.useProgram(p); }
inline GLint am_GetUniformLocation(GLuint p, const am_GLchar* n) { return gWinGl.getUniformLocation(p, n); }
inline void am_Uniform1i(GLint l, GLint v) { gWinGl.uniform1i(l, v); }
inline void am_Uniform1f(GLint l, GLfloat v) { gWinGl.uniform1f(l, v); }
inline void am_UniformMatrix4fv(GLint l, GLsizei c, GLboolean tr, const GLfloat* v) { gWinGl.uniformMatrix4fv(l, c, tr, v); }
inline void am_GenVertexArrays(GLsizei n, GLuint* a) { gWinGl.genVertexArrays(n, a); }
inline void am_DeleteVertexArrays(GLsizei n, const GLuint* a) { gWinGl.deleteVertexArrays(n, a); }
inline void am_BindVertexArray(GLuint a) { gWinGl.bindVertexArray(a); }
inline void am_GenBuffers(GLsizei n, GLuint* b) { gWinGl.genBuffers(n, b); }
inline void am_DeleteBuffers(GLsizei n, const GLuint* b) { gWinGl.deleteBuffers(n, b); }
inline void am_BindBuffer(GLenum t, GLuint b) { gWinGl.bindBuffer(t, b); }
inline void am_BufferData(GLenum t, am_GLsizeiptr sz, const void* d, GLenum u) { gWinGl.bufferData(t, sz, d, u); }
inline void am_EnableVertexAttribArray(GLuint i) { gWinGl.enableVertexAttribArray(i); }
inline void am_DisableVertexAttribArray(GLuint i) { gWinGl.disableVertexAttribArray(i); }
inline void am_VertexAttribPointer(GLuint i, GLint sz, GLenum t, GLboolean n, GLsizei st, const void* p) { gWinGl.vertexAttribPointer(i, sz, t, n, st, p); }
inline void am_GenFramebuffers(GLsizei n, GLuint* f) { gWinGl.genFramebuffers(n, f); }
inline void am_DeleteFramebuffers(GLsizei n, const GLuint* f) { gWinGl.deleteFramebuffers(n, f); }
inline void am_BindFramebuffer(GLenum t, GLuint f) { gWinGl.bindFramebuffer(t, f); }
inline void am_FramebufferTexture2D(GLenum t, GLenum a, GLenum tt, GLuint tex, GLint lvl) { gWinGl.framebufferTexture2D(t, a, tt, tex, lvl); }
inline void am_FramebufferRenderbuffer(GLenum t, GLenum a, GLenum rt, GLuint rb) { gWinGl.framebufferRenderbuffer(t, a, rt, rb); }
inline GLenum am_CheckFramebufferStatus(GLenum t) { return gWinGl.checkFramebufferStatus(t); }
inline void am_GenRenderbuffers(GLsizei n, GLuint* r) { gWinGl.genRenderbuffers(n, r); }
inline void am_DeleteRenderbuffers(GLsizei n, const GLuint* r) { gWinGl.deleteRenderbuffers(n, r); }
inline void am_BindRenderbuffer(GLenum t, GLuint r) { gWinGl.bindRenderbuffer(t, r); }
inline void am_RenderbufferStorage(GLenum t, GLenum fmt, GLsizei w, GLsizei h) { gWinGl.renderbufferStorage(t, fmt, w, h); }
inline bool am_HasMsaa() { return gWinGl.renderbufferStorageMultisample != nullptr && gWinGl.blitFramebuffer != nullptr; }
inline void am_RenderbufferStorageMultisample(GLenum t, GLsizei s, GLenum fmt, GLsizei w, GLsizei h) { gWinGl.renderbufferStorageMultisample(t, s, fmt, w, h); }
inline void am_BlitFramebuffer(GLint sx0, GLint sy0, GLint sx1, GLint sy1, GLint dx0, GLint dy0, GLint dx1, GLint dy1, GLbitfield m, GLenum f) { gWinGl.blitFramebuffer(sx0, sy0, sx1, sy1, dx0, dy0, dx1, dy1, m, f); }
inline void am_ActiveTexture(GLenum t) { gWinGl.activeTexture(t); }
inline void am_BlendFuncSeparate(GLenum sr, GLenum dr, GLenum sa, GLenum da) { gWinGl.blendFuncSeparate(sr, dr, sa, da); }
inline void am_BindSampler(GLuint u, GLuint s) { if (gWinGl.bindSampler) gWinGl.bindSampler(u, s); }
inline void am_ClearDepth01() { glClearDepth(1.0); }
inline void am_DepthRange01() { glDepthRange(0.0, 1.0); }

using AmCtxHandle = HGLRC;
constexpr AmCtxHandle kNoCtx = nullptr;
#else
inline GLuint am_CreateShader(GLenum t) { return glCreateShader(t); }
inline void am_ShaderSource(GLuint s, GLsizei c, const GLchar* const* src, const GLint* len) { glShaderSource(s, c, src, len); }
inline void am_CompileShader(GLuint s) { glCompileShader(s); }
inline void am_GetShaderiv(GLuint s, GLenum p, GLint* v) { glGetShaderiv(s, p, v); }
inline void am_GetShaderInfoLog(GLuint s, GLsizei m, GLsizei* l, GLchar* log) { glGetShaderInfoLog(s, m, l, log); }
inline void am_DeleteShader(GLuint s) { glDeleteShader(s); }
inline GLuint am_CreateProgram() { return glCreateProgram(); }
inline void am_AttachShader(GLuint p, GLuint s) { glAttachShader(p, s); }
inline void am_LinkProgram(GLuint p) { glLinkProgram(p); }
inline void am_GetProgramiv(GLuint p, GLenum pname, GLint* v) { glGetProgramiv(p, pname, v); }
inline void am_GetProgramInfoLog(GLuint p, GLsizei m, GLsizei* l, GLchar* log) { glGetProgramInfoLog(p, m, l, log); }
inline void am_DeleteProgram(GLuint p) { glDeleteProgram(p); }
inline void am_UseProgram(GLuint p) { glUseProgram(p); }
inline GLint am_GetUniformLocation(GLuint p, const GLchar* n) { return glGetUniformLocation(p, n); }
inline void am_Uniform1i(GLint l, GLint v) { glUniform1i(l, v); }
inline void am_Uniform1f(GLint l, GLfloat v) { glUniform1f(l, v); }
inline void am_UniformMatrix4fv(GLint l, GLsizei c, GLboolean tr, const GLfloat* v) { glUniformMatrix4fv(l, c, tr, v); }
inline void am_GenVertexArrays(GLsizei n, GLuint* a) { glGenVertexArrays(n, a); }
inline void am_DeleteVertexArrays(GLsizei n, const GLuint* a) { glDeleteVertexArrays(n, a); }
inline void am_BindVertexArray(GLuint a) { glBindVertexArray(a); }
inline void am_GenBuffers(GLsizei n, GLuint* b) { glGenBuffers(n, b); }
inline void am_DeleteBuffers(GLsizei n, const GLuint* b) { glDeleteBuffers(n, b); }
inline void am_BindBuffer(GLenum t, GLuint b) { glBindBuffer(t, b); }
inline void am_BufferData(GLenum t, GLsizeiptr sz, const void* d, GLenum u) { glBufferData(t, sz, d, u); }
inline void am_EnableVertexAttribArray(GLuint i) { glEnableVertexAttribArray(i); }
inline void am_DisableVertexAttribArray(GLuint i) { glDisableVertexAttribArray(i); }
inline void am_VertexAttribPointer(GLuint i, GLint sz, GLenum t, GLboolean n, GLsizei st, const void* p) { glVertexAttribPointer(i, sz, t, n, st, p); }
inline void am_GenFramebuffers(GLsizei n, GLuint* f) { glGenFramebuffers(n, f); }
inline void am_DeleteFramebuffers(GLsizei n, const GLuint* f) { glDeleteFramebuffers(n, f); }
inline void am_BindFramebuffer(GLenum t, GLuint f) { glBindFramebuffer(t, f); }
inline void am_FramebufferTexture2D(GLenum t, GLenum a, GLenum tt, GLuint tex, GLint lvl) { glFramebufferTexture2D(t, a, tt, tex, lvl); }
inline void am_FramebufferRenderbuffer(GLenum t, GLenum a, GLenum rt, GLuint rb) { glFramebufferRenderbuffer(t, a, rt, rb); }
inline GLenum am_CheckFramebufferStatus(GLenum t) { return glCheckFramebufferStatus(t); }
inline void am_GenRenderbuffers(GLsizei n, GLuint* r) { glGenRenderbuffers(n, r); }
inline void am_DeleteRenderbuffers(GLsizei n, const GLuint* r) { glDeleteRenderbuffers(n, r); }
inline void am_BindRenderbuffer(GLenum t, GLuint r) { glBindRenderbuffer(t, r); }
inline void am_RenderbufferStorage(GLenum t, GLenum fmt, GLsizei w, GLsizei h) { glRenderbufferStorage(t, fmt, w, h); }
inline bool am_HasMsaa() { return true; }
inline void am_RenderbufferStorageMultisample(GLenum t, GLsizei s, GLenum fmt, GLsizei w, GLsizei h) { glRenderbufferStorageMultisample(t, s, fmt, w, h); }
inline void am_BlitFramebuffer(GLint sx0, GLint sy0, GLint sx1, GLint sy1, GLint dx0, GLint dy0, GLint dx1, GLint dy1, GLbitfield m, GLenum f) { glBlitFramebuffer(sx0, sy0, sx1, sy1, dx0, dy0, dx1, dy1, m, f); }
inline void am_ActiveTexture(GLenum t) { glActiveTexture(t); }
inline void am_BlendFuncSeparate(GLenum sr, GLenum dr, GLenum sa, GLenum da) { glBlendFuncSeparate(sr, dr, sa, da); }
inline void am_BindSampler(GLuint u, GLuint s) { glBindSampler(u, s); }
inline void am_ClearDepth01() { glClearDepthf(1.0f); }
inline void am_DepthRange01() { glDepthRangef(0.0f, 1.0f); }

using am_GLsizeiptr = GLsizeiptr;
using AmCtxHandle = EGLContext;
constexpr AmCtxHandle kNoCtx = EGL_NO_CONTEXT;
#endif

#if defined(__ANDROID__)
#define AM_SHADER_HEAD "#version 300 es\nprecision highp float;\n"
#define AM_VERT_HEAD "#version 300 es\n"
#else
#define AM_SHADER_HEAD "#version 330 core\n"
#define AM_VERT_HEAD "#version 330 core\n"
#endif

const char* kPlaneVert =
    AM_VERT_HEAD
    "layout(location=0) in vec3 aPos;\n"
    "layout(location=1) in vec2 aUv;\n"
    "uniform mat4 uProjView;\n"
    "out vec2 vUv;\n"
    "void main() {\n"
    "    vUv = aUv;\n"
    "    gl_Position = uProjView * vec4(aPos, 1.0);\n"
    "}\n";

const char* kPlaneFrag =
    AM_SHADER_HEAD
    "uniform sampler2D uTex;\n"
    "uniform float uOpacity;\n"
    "uniform int uAlphaMode;\n"
    "in vec2 vUv;\n"
    "out vec4 outColor;\n"
    "void main() {\n"
    "    vec4 c = texture(uTex, vUv) * uOpacity;\n"
    "    if (uAlphaMode == 0) {\n"
    "        if (c.a < 0.95) discard;\n"
    "    } else if (uAlphaMode == 1) {\n"
    "        if (c.a <= 0.002 || c.a >= 0.95) discard;\n"
    "    } else {\n"
    "        if (c.a <= 0.002) discard;\n"
    "    }\n"
    "    outColor = c;\n"
    "}\n";

const char* kPlaneBlendFrag =
    AM_SHADER_HEAD
    "uniform sampler2D uTex;\n"
    "uniform sampler2D uDstTex;\n"
    "uniform float uOpacity;\n"
    "uniform int uBlendMode;\n"
    "uniform int uBlendFlags;\n"
    "uniform float uAgain;\n"
    "uniform int uFbW;\n"
    "uniform int uFbH;\n"
    "in vec2 vUv;\n"
    "out vec4 outColor;\n"
    "float luma(vec3 c) { return dot(c, vec3(0.299, 0.587, 0.114)); }\n"
    "float hiOf(vec3 c) { return max(c.r, max(c.g, c.b)); }\n"
    "float loOf(vec3 c) { return min(c.r, min(c.g, c.b)); }\n"
    "vec3 hueShape(vec3 c) {\n"
    "    float hi = hiOf(c), lo = loOf(c);\n"
    "    return hi > lo ? (c - lo) / (hi - lo) : vec3(1.0);\n"
    "}\n"
    "float hardChannel(float light, float base) {\n"
    "    return light <= 0.5 ? base * 2.0 * light : 1.0 - (1.0 - base) * (2.0 - 2.0 * light);\n"
    "}\n"
    "float mixChannel(float s, float b, int mode) {\n"
    "    if (mode == 3) return s * b;\n"
    "    if (mode == 4) return abs(b - s);\n"
    "    if (mode == 5) return s + b - 2.0 * s * b;\n"
    "    if (mode == 6) return max(s, b);\n"
    "    if (mode == 7) return min(s, b);\n"
    "    if (mode == 10) return b >= 1.0 ? 1.0 : 1.0 - min(1.0, (1.0 - b) / max(s, 1e-6));\n"
    "    if (mode == 11) return s + b - 1.0;\n"
    "    if (mode == 12) return b <= 0.0 ? 0.0 : min(1.0, b / max(1.0 - s, 1e-6));\n"
    "    if (mode == 13) return s + b;\n"
    "    if (mode == 14) return hardChannel(b, s);\n"
    "    if (mode == 15) return 0.5 * (b + hardChannel(s, b));\n"
    "    if (mode == 16) return hardChannel(s, b);\n"
    "    if (mode == 17) return 0.5 * (b + hardChannel(b, s));\n"
    "    if (mode == 18) return s <= 0.5 ? (b >= 1.0 ? 1.0 : 1.0 - min(1.0, (1.0 - b) / max(2.0 * s, 1e-6))) : (b <= 0.0 ? 0.0 : min(1.0, b / max(2.0 - 2.0 * s, 1e-6)));\n"
    "    if (mode == 19) return b + 2.0 * s - 1.0;\n"
    "    if (mode == 20) return s <= 0.5 ? min(b, 2.0 * s) : max(b, 2.0 * s - 1.0);\n"
    "    if (mode == 25) return b - s;\n"
    "    if (mode == 26) return b / max(s, 1e-6);\n"
    "    return s;\n"
    "}\n"
    "vec3 mixColor(vec3 s, vec3 b, int mode) {\n"
    "    if (mode == 8) return luma(s) > luma(b) ? s : b;\n"
    "    if (mode == 9) return luma(s) < luma(b) ? s : b;\n"
    "    if (mode == 21) { float hi = hiOf(b), lo = loOf(b); return lo + (hi - lo) * hueShape(s); }\n"
    "    if (mode == 22) { float hi = hiOf(s); float sat = hi > 0.0 ? (hi - loOf(s)) / hi : 0.0; return hiOf(b) * (1.0 - sat * (1.0 - hueShape(b))); }\n"
    "    if (mode == 23) return s + (luma(b) - luma(s));\n"
    "    if (mode == 24) return b + (luma(s) - luma(b));\n"
    "    return vec3(mixChannel(s.r, b.r, mode), mixChannel(s.g, b.g, mode), mixChannel(s.b, b.b, mode));\n"
    "}\n"
    "void main() {\n"
    "    vec4 src = texture(uTex, vUv) * uOpacity;\n"
    "    float sa = src.a;\n"
    "    if (sa <= 0.002) discard;\n"
    "    ivec2 px = clamp(ivec2(gl_FragCoord.xy), ivec2(0), ivec2(uFbW - 1, uFbH - 1));\n"
    "    vec4 dst = texelFetch(uDstTex, px, 0);\n"
    "    float da = dst.a;\n"
    "    bool isPremul = (uBlendFlags & 1) != 0;\n"
    "    bool isBelow = (uBlendFlags & 2) != 0;\n"
    "    bool straightDodge = (uBlendFlags & 4) != 0;\n"
    "    bool straightBurn = (uBlendFlags & 8) != 0;\n"
    "    vec3 s = clamp(straightDodge ? src.rgb : (straightBurn ? (vec3(1.0 - sa) + src.rgb) : (isPremul ? src.rgb : (src.rgb / sa))), 0.0, 1.0);\n"
    "    vec3 b = da > 0.0 ? clamp(dst.rgb / da, 0.0, 1.0) : vec3(0.0);\n"
    "    vec3 mixed = clamp(mixColor(s, b, uBlendMode) * (isBelow ? sa : 1.0), 0.0, 1.0);\n"
    "    float w = sa * (isPremul ? uAgain : 1.0);\n"
    "    float v = isBelow ? uAgain : w;\n"
    "    float alpha = sa + da * (1.0 - sa);\n"
    "    vec3 rgb = (straightDodge || straightBurn)\n"
    "        ? ((1.0 - da) * src.rgb + da * mixed)\n"
    "        : ((1.0 - da) * src.rgb + (1.0 - w) * dst.rgb + v * da * mixed);\n"
    "    outColor = vec4(min(rgb, vec3(alpha)), alpha);\n"
    "}\n";

const char* kParticleVert =
    AM_VERT_HEAD
    "layout(location=0) in vec3 aPos;\n"
    "layout(location=1) in vec2 aUv;\n"
    "layout(location=2) in vec4 aColor;\n"
    "out vec2 vUv;\n"
    "out vec4 vColor;\n"
    "void main() {\n"
    "    vUv = aUv;\n"
    "    vColor = aColor;\n"
    "    gl_Position = vec4(aPos, 1.0);\n"
    "}\n";

const char* kParticleFrag =
    AM_SHADER_HEAD
    "uniform sampler2D uTex;\n"
    "in vec2 vUv;\n"
    "in vec4 vColor;\n"
    "out vec4 outColor;\n"
    "void main() {\n"
    "    vec4 t = texture(uTex, vUv);\n"
    "    vec4 c = vec4(t.rgb * vColor.rgb * vColor.a, t.a * vColor.a);\n"
    "    if (c.a <= 0.001 && (c.r + c.g + c.b) <= 0.001) discard;\n"
    "    outColor = c;\n"
    "}\n";

GLuint CompileShader(GLenum type, const char* src) {
    GLuint s = am_CreateShader(type);
    if (!s) return 0;
    am_ShaderSource(s, 1, &src, nullptr);
    am_CompileShader(s);
    GLint ok = 0;
    am_GetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512] = {};
        am_GetShaderInfoLog(s, sizeof(log), nullptr, log);
        LOGE3D("shader compile error: %s", log);
        am_DeleteShader(s);
        return 0;
    }
    return s;
}

GLuint LinkProgram(const char* vsSrc, const char* fsSrc) {
    GLuint vs = CompileShader(GL_VERTEX_SHADER, vsSrc);
    GLuint fs = CompileShader(GL_FRAGMENT_SHADER, fsSrc);
    if (!vs || !fs) {
        if (vs) am_DeleteShader(vs);
        if (fs) am_DeleteShader(fs);
        return 0;
    }
    GLuint p = am_CreateProgram();
    if (!p) {
        am_DeleteShader(vs);
        am_DeleteShader(fs);
        return 0;
    }
    am_AttachShader(p, vs);
    am_AttachShader(p, fs);
    am_LinkProgram(p);
    am_DeleteShader(vs);
    am_DeleteShader(fs);
    GLint ok = 0;
    am_GetProgramiv(p, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[512] = {};
        am_GetProgramInfoLog(p, sizeof(log), nullptr, log);
        LOGE3D("program link error: %s", log);
        am_DeleteProgram(p);
        return 0;
    }
    return p;
}

struct CachedTexture {
    uint64_t key = 0;
    GLuint tex = 0;
    int width = 0, height = 0;
};

struct CachedPlane {
    uint64_t key = 0;
    uint64_t version = 0;
    GLuint tex = 0;
    int w = 0, h = 0;
};

struct GlBucket {
    AmCtxHandle context = kNoCtx;
    GLuint planeProg = 0;
    GLint locProjView = -1, locPlaneTex = -1, locOpacity = -1, locAlphaMode = -1;
    GLuint planeBlendProg = 0;
    GLint locBlendProjView = -1, locBlendTex = -1, locBlendDstTex = -1, locBlendOpacity = -1;
    GLint locBlendMode = -1, locBlendFlags = -1, locBlendAgain = -1, locBlendFbW = -1, locBlendFbH = -1;
    GLuint partProg = 0;
    GLint locPartTex = -1;

    GLuint fbo = 0;
    GLuint depthRb = 0;
    GLuint offColorTex = 0;
    GLuint backdropTex = 0;
    int depthW = 0, depthH = 0;
    int colorW = 0, colorH = 0;
    int backdropW = 0, backdropH = 0;
    int maxTexSize = 2048;
    int maxFboSize = 2048;

    GLuint msaaFbo = 0;
    GLuint msaaColorRb = 0;
    GLuint msaaDepthRb = 0;
    int msaaSamples = 0;
    int msaaW = 0, msaaH = 0;

    struct TransientTex {
        GLuint tex = 0;
        int w = 0, h = 0;
    };

    GLuint vao = 0, vbo = 0;
    std::list<CachedTexture> textures;
    std::list<CachedPlane> planeCache;
    std::vector<TransientTex> transientPlanes;
    bool failed = false;

    void resetHandles() {
        context = kNoCtx;
        planeProg = planeBlendProg = partProg = 0;
        locProjView = locPlaneTex = locOpacity = locAlphaMode = locPartTex = -1;
        locBlendProjView = locBlendTex = locBlendDstTex = locBlendOpacity = -1;
        locBlendMode = locBlendFlags = locBlendAgain = locBlendFbW = locBlendFbH = -1;
        fbo = depthRb = offColorTex = backdropTex = msaaFbo = msaaColorRb = msaaDepthRb = vao = vbo = 0;
        depthW = depthH = colorW = colorH = backdropW = backdropH = msaaSamples = msaaW = msaaH = 0;
        maxTexSize = 2048;
        maxFboSize = 2048;
        textures.clear();
        planeCache.clear();
        transientPlanes.clear();
        failed = false;
    }

    void destroyCurrent() {
        if (planeProg) am_DeleteProgram(planeProg);
        if (planeBlendProg) am_DeleteProgram(planeBlendProg);
        if (partProg) am_DeleteProgram(partProg);
        if (fbo) am_DeleteFramebuffers(1, &fbo);
        if (depthRb) am_DeleteRenderbuffers(1, &depthRb);
        if (offColorTex) glDeleteTextures(1, &offColorTex);
        if (backdropTex) glDeleteTextures(1, &backdropTex);
        if (msaaFbo) am_DeleteFramebuffers(1, &msaaFbo);
        if (msaaColorRb) am_DeleteRenderbuffers(1, &msaaColorRb);
        if (msaaDepthRb) am_DeleteRenderbuffers(1, &msaaDepthRb);
        if (vao) am_DeleteVertexArrays(1, &vao);
        if (vbo) am_DeleteBuffers(1, &vbo);
        for (const CachedTexture& ct : textures) {
            if (ct.tex) glDeleteTextures(1, &ct.tex);
        }
        for (const CachedPlane& cp : planeCache) {
            if (cp.tex) glDeleteTextures(1, &cp.tex);
        }
        for (const TransientTex& tt : transientPlanes) {
            if (tt.tex) glDeleteTextures(1, &tt.tex);
        }
        resetHandles();
    }

    void clearCaches() {
        if (backdropTex) {
            glDeleteTextures(1, &backdropTex);
            backdropTex = 0;
            backdropW = backdropH = 0;
        }
        for (const CachedTexture& ct : textures) {
            if (ct.tex) glDeleteTextures(1, &ct.tex);
        }
        textures.clear();
        for (const CachedPlane& cp : planeCache) {
            if (cp.tex) glDeleteTextures(1, &cp.tex);
        }
        planeCache.clear();
        for (const TransientTex& tt : transientPlanes) {
            if (tt.tex) glDeleteTextures(1, &tt.tex);
        }
        transientPlanes.clear();
    }

    bool ensureInit(AmCtxHandle currentCtx) {
        if (context != kNoCtx && context != currentCtx) {
            resetHandles();
        }
        if (failed) return false;
        if (planeProg && planeBlendProg && partProg && fbo && vao && vbo) return true;
        context = currentCtx;
        planeProg = LinkProgram(kPlaneVert, kPlaneFrag);
        planeBlendProg = LinkProgram(kPlaneVert, kPlaneBlendFrag);
        partProg = LinkProgram(kParticleVert, kParticleFrag);
        if (!planeProg || !planeBlendProg || !partProg) {
            destroyCurrent();
            failed = true;
            return false;
        }
        locProjView = am_GetUniformLocation(planeProg, "uProjView");
        locPlaneTex = am_GetUniformLocation(planeProg, "uTex");
        locOpacity = am_GetUniformLocation(planeProg, "uOpacity");
        locAlphaMode = am_GetUniformLocation(planeProg, "uAlphaMode");

        locBlendProjView = am_GetUniformLocation(planeBlendProg, "uProjView");
        locBlendTex = am_GetUniformLocation(planeBlendProg, "uTex");
        locBlendDstTex = am_GetUniformLocation(planeBlendProg, "uDstTex");
        locBlendOpacity = am_GetUniformLocation(planeBlendProg, "uOpacity");
        locBlendMode = am_GetUniformLocation(planeBlendProg, "uBlendMode");
        locBlendFlags = am_GetUniformLocation(planeBlendProg, "uBlendFlags");
        locBlendAgain = am_GetUniformLocation(planeBlendProg, "uAgain");
        locBlendFbW = am_GetUniformLocation(planeBlendProg, "uFbW");
        locBlendFbH = am_GetUniformLocation(planeBlendProg, "uFbH");

        locPartTex = am_GetUniformLocation(partProg, "uTex");

        am_GenFramebuffers(1, &fbo);
        am_GenRenderbuffers(1, &depthRb);
        am_GenFramebuffers(1, &msaaFbo);
        am_GenRenderbuffers(1, &msaaColorRb);
        am_GenRenderbuffers(1, &msaaDepthRb);
        am_GenVertexArrays(1, &vao);
        am_GenBuffers(1, &vbo);

        GLint maxTex = 0, maxRb = 0;
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, &maxTex);
        glGetIntegerv(GL_MAX_RENDERBUFFER_SIZE, &maxRb);
        maxTexSize = std::clamp(maxTex > 0 ? (int)maxTex : 2048, 2048, 4096);
        maxFboSize = std::clamp(std::min(maxTex > 0 ? (int)maxTex : 2048, maxRb > 0 ? (int)maxRb : 2048), 2048, 4096);

        if (am_HasMsaa()) {
            GLint maxS = 0;
            glGetIntegerv(GL_MAX_SAMPLES, &maxS);
            msaaSamples = maxS >= 4 ? 4 : (maxS >= 2 ? 2 : 0);
        } else {
            msaaSamples = 0;
        }
        return true;
    }

    bool ensureBackdrop(int w, int h) {
        if (backdropTex && backdropW == w && backdropH == h) return true;
        if (!backdropTex) glGenTextures(1, &backdropTex);
        if (!backdropTex) return false;
        glBindTexture(GL_TEXTURE_2D, backdropTex);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        backdropW = w;
        backdropH = h;
        return true;
    }

    bool ensureDepthAndColor(int w, int h, bool allocateOffColor, GLuint* outColorTex) {
        if (depthW != w || depthH != h) {
            am_BindRenderbuffer(GL_RENDERBUFFER, depthRb);
            am_RenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, w, h);
            am_BindRenderbuffer(GL_RENDERBUFFER, 0);
            depthW = w;
            depthH = h;
        }
        if (msaaSamples >= 2 && am_HasMsaa() && (msaaW != w || msaaH != h)) {
            int trySamples = msaaSamples;
            bool okMsaa = false;
            while (trySamples >= 2) {
                while (glGetError() != GL_NO_ERROR) {}
                am_BindRenderbuffer(GL_RENDERBUFFER, msaaColorRb);
                am_RenderbufferStorageMultisample(GL_RENDERBUFFER, trySamples, GL_RGBA8, w, h);
                am_BindRenderbuffer(GL_RENDERBUFFER, msaaDepthRb);
                am_RenderbufferStorageMultisample(GL_RENDERBUFFER, trySamples, GL_DEPTH_COMPONENT24, w, h);
                am_BindRenderbuffer(GL_RENDERBUFFER, 0);
                am_BindFramebuffer(GL_FRAMEBUFFER, msaaFbo);
                am_FramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, msaaColorRb);
                am_FramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, msaaDepthRb);
                if (glGetError() == GL_NO_ERROR && am_CheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE) {
                    msaaSamples = trySamples;
                    msaaW = w;
                    msaaH = h;
                    okMsaa = true;
                    break;
                }
                LOGE3D("gpu3d: MSAA %dx FBO incomplete, stepping down", trySamples);
                trySamples /= 2;
            }
            if (!okMsaa) {
                msaaSamples = 0;
                msaaW = msaaH = 0;
            }
            am_BindFramebuffer(GL_FRAMEBUFFER, 0);
        }
        if (allocateOffColor) {
            if (!offColorTex || colorW != w || colorH != h) {
                if (!offColorTex) glGenTextures(1, &offColorTex);
                glBindTexture(GL_TEXTURE_2D, offColorTex);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                colorW = w;
                colorH = h;
            }
            *outColorTex = offColorTex;
            return true;
        }
        GLuint fresh = 0;
        glGenTextures(1, &fresh);
        if (!fresh) return false;
        glBindTexture(GL_TEXTURE_2D, fresh);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        *outColorTex = fresh;
        return true;
    }

    void prunePlaneCache(uint64_t version) {
        for (auto it = planeCache.begin(); it != planeCache.end();) {
            if (it->version != version) {
                if (it->tex) glDeleteTextures(1, &it->tex);
                it = planeCache.erase(it);
            } else {
                ++it;
            }
        }
    }

    bool findCachedPlane(uint64_t key, uint64_t version, GLuint* outTex) {
        for (auto it = planeCache.begin(); it != planeCache.end(); ++it) {
            if (it->key == key && it->version == version && it->tex != 0) {
                planeCache.splice(planeCache.begin(), planeCache, it);
                if (outTex) *outTex = it->tex;
                return true;
            }
        }
        return false;
    }

    GLuint putCachedPlane(uint64_t key, uint64_t version, int w, int h, const uint8_t* pixels) {
        prunePlaneCache(version);
        GLuint existing = 0;
        if (findCachedPlane(key, version, &existing)) return existing;
        GLuint tex = 0;
        glGenTextures(1, &tex);
        if (!tex) return 0;
        glBindTexture(GL_TEXTURE_2D, tex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        planeCache.push_front({key, version, tex, w, h});
        auto cacheBytes = [&] {
            size_t total = 0;
            for (const CachedPlane& cp : planeCache) total += (size_t)cp.w * (size_t)cp.h * 4u;
            return total;
        };
        while (planeCache.size() > 16 || (planeCache.size() > 1 && cacheBytes() > (96u << 20))) {
            if (planeCache.back().tex) glDeleteTextures(1, &planeCache.back().tex);
            planeCache.pop_back();
        }
        return tex;
    }

    CachedTexture textureFor(const sk_sp<SkImage>& img, bool repeat) {
        if (!img) return {};
        const uint64_t key = ((uint64_t)img->uniqueID() << 1) | (repeat ? 1ull : 0ull);
        for (auto it = textures.begin(); it != textures.end(); ++it) {
            if (it->key == key) {
                textures.splice(textures.begin(), textures, it);
                return *it;
            }
        }
        const int w = img->width(), h = img->height();
        if (w <= 0 || h <= 0) return {};
        SkPixmap pixmap;
        SkBitmap bmp;
        const void* srcPixels = nullptr;
        const size_t rowBytes = (size_t)w * 4;
        const SkImageInfo info = SkImageInfo::Make(w, h, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
        if (img->peekPixels(&pixmap) && pixmap.colorType() == kRGBA_8888_SkColorType && pixmap.rowBytes() == rowBytes) {
            srcPixels = pixmap.addr();
        } else {
            if (!bmp.tryAllocPixels(info)) return {};
            if (!img->readPixels(nullptr, bmp.pixmap(), 0, 0)) return {};
            srcPixels = bmp.getPixels();
        }
        if (!srcPixels) return {};
        GLuint tex = 0;
        glGenTextures(1, &tex);
        if (!tex) return {};
        glBindTexture(GL_TEXTURE_2D, tex);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, srcPixels);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        const GLint wrap = repeat ? GL_REPEAT : GL_CLAMP_TO_EDGE;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, wrap);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, wrap);
        CachedTexture ct{key, tex, w, h};
        textures.push_front(ct);
        while (textures.size() > 24) {
            if (textures.back().tex) glDeleteTextures(1, &textures.back().tex);
            textures.pop_back();
        }
        return ct;
    }
};

#if defined(__ANDROID__)
struct OffscreenGl {
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    bool initTried = false;
    bool ok = false;
    GlBucket bucket;

    ~OffscreenGl() {
        if (ok && display != EGL_NO_DISPLAY && context != EGL_NO_CONTEXT) {
            EGLDisplay prevD = eglGetCurrentDisplay();
            EGLContext prevC = eglGetCurrentContext();
            EGLSurface prevDraw = eglGetCurrentSurface(EGL_DRAW);
            EGLSurface prevRead = eglGetCurrentSurface(EGL_READ);
            if (eglMakeCurrent(display, surface, surface, context)) {
                bucket.destroyCurrent();
            }
            if (prevC != EGL_NO_CONTEXT && prevD != EGL_NO_DISPLAY) {
                eglMakeCurrent(prevD, prevDraw, prevRead, prevC);
            } else {
                eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            }
            eglDestroySurface(display, surface);
            eglDestroyContext(display, context);
        }
    }

    bool ensure() {
        if (ok) return true;
        if (initTried) return false;
        initTried = true;
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (display == EGL_NO_DISPLAY || !eglInitialize(display, nullptr, nullptr)) {
            LOGE3D("offscreen EGL initialize failed (0x%x)", eglGetError());
            return false;
        }
        const EGLint cfgAttribs[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
            EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8,
            EGL_GREEN_SIZE, 8,
            EGL_BLUE_SIZE, 8,
            EGL_ALPHA_SIZE, 8,
            EGL_NONE,
        };
        EGLConfig cfg = nullptr;
        EGLint count = 0;
        if (!eglChooseConfig(display, cfgAttribs, &cfg, 1, &count) || count < 1) {
            LOGE3D("offscreen eglChooseConfig failed (0x%x)", eglGetError());
            return false;
        }
        const EGLint ctxAttribs[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        context = eglCreateContext(display, cfg, EGL_NO_CONTEXT, ctxAttribs);
        if (context == EGL_NO_CONTEXT) {
            LOGE3D("offscreen eglCreateContext failed (0x%x)", eglGetError());
            return false;
        }
        const EGLint pbufAttribs[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        surface = eglCreatePbufferSurface(display, cfg, pbufAttribs);
        if (surface == EGL_NO_SURFACE) {
            LOGE3D("offscreen eglCreatePbufferSurface failed (0x%x)", eglGetError());
            eglDestroyContext(display, context);
            context = EGL_NO_CONTEXT;
            return false;
        }
        ok = true;
        return true;
    }
};

GlBucket& SharedBucket() {
    thread_local GlBucket bucket;
    return bucket;
}
#elif defined(_WIN32)
struct OffscreenGl {
    HWND window = nullptr;
    HDC dc = nullptr;
    HGLRC context = nullptr;
    bool initTried = false;
    bool ok = false;
    GlBucket bucket;

    ~OffscreenGl() {
        if (context && dc) {
            HDC prevDc = wglGetCurrentDC();
            HGLRC prevRc = wglGetCurrentContext();
            if (wglMakeCurrent(dc, context)) {
                bucket.destroyCurrent();
            }
            if (prevRc && prevRc != context && prevDc) {
                wglMakeCurrent(prevDc, prevRc);
            } else {
                wglMakeCurrent(nullptr, nullptr);
            }
        }
        if (context) {
            wglDeleteContext(context);
            context = nullptr;
        }
        if (window) {
            if (dc) ReleaseDC(window, dc);
            DestroyWindow(window);
            dc = nullptr;
            window = nullptr;
        }
    }

    bool ensure() {
        if (ok) return true;
        if (initTried) return false;
        initTried = true;

        HINSTANCE instance = GetModuleHandleW(nullptr);
        WNDCLASSW wc = {};
        wc.style = CS_OWNDC;
        wc.lpfnWndProc = DefWindowProcW;
        wc.hInstance = instance;
        wc.lpszClassName = L"OpenMotionGpu3DGL";
        if (!RegisterClassW(&wc) && GetLastError() != ERROR_CLASS_ALREADY_EXISTS) {
            LOGE3D("RegisterClassW failed");
            return false;
        }
        window = CreateWindowExW(0, wc.lpszClassName, L"", WS_POPUP, 0, 0, 1, 1, HWND_MESSAGE, nullptr, instance, nullptr);
        if (!window || !(dc = GetDC(window))) {
            LOGE3D("CreateWindowExW/GetDC failed");
            cleanup();
            return false;
        }
        PIXELFORMATDESCRIPTOR pfd = {};
        pfd.nSize = sizeof(pfd);
        pfd.nVersion = 1;
        pfd.dwFlags = PFD_DRAW_TO_WINDOW | PFD_SUPPORT_OPENGL | PFD_DOUBLEBUFFER;
        pfd.iPixelType = PFD_TYPE_RGBA;
        pfd.cColorBits = 32;
        pfd.cAlphaBits = 8;
        pfd.cDepthBits = 24;
        pfd.cStencilBits = 8;
        pfd.iLayerType = PFD_MAIN_PLANE;
        const int picked = ChoosePixelFormat(dc, &pfd);
        if (!picked || !SetPixelFormat(dc, picked, &pfd)) {
            LOGE3D("ChoosePixelFormat/SetPixelFormat failed");
            cleanup();
            return false;
        }

        HDC prevDc = wglGetCurrentDC();
        HGLRC prevRc = wglGetCurrentContext();
        auto restorePrev = [&]() {
            if (prevRc && prevDc) wglMakeCurrent(prevDc, prevRc);
            else wglMakeCurrent(nullptr, nullptr);
        };

        HGLRC tempRc = wglCreateContext(dc);
        if (!tempRc || !wglMakeCurrent(dc, tempRc)) {
            if (tempRc) wglDeleteContext(tempRc);
            restorePrev();
            cleanup();
            LOGE3D("wglCreateContext failed");
            return false;
        }

        using PfnCreateCtxAttribs = HGLRC(WINAPI*)(HDC, HGLRC, const int*);
        auto createAttribs = reinterpret_cast<PfnCreateCtxAttribs>(wglGetProcAddress("wglCreateContextAttribsARB"));
        if (createAttribs) {
            const int attribs[] = {
                WGL_CONTEXT_MAJOR_VERSION_ARB, 3,
                WGL_CONTEXT_MINOR_VERSION_ARB, 3,
                WGL_CONTEXT_PROFILE_MASK_ARB, WGL_CONTEXT_CORE_PROFILE_BIT_ARB,
                0,
            };
            HGLRC coreRc = createAttribs(dc, nullptr, attribs);
            if (coreRc) {
                wglMakeCurrent(nullptr, nullptr);
                wglDeleteContext(tempRc);
                context = coreRc;
                if (!wglMakeCurrent(dc, context)) {
                    wglDeleteContext(context);
                    context = nullptr;
                    restorePrev();
                    cleanup();
                    return false;
                }
            } else {
                context = tempRc;
            }
        } else {
            context = tempRc;
        }

        const char* version = reinterpret_cast<const char*>(glGetString(GL_VERSION));
        const char* renderer = reinterpret_cast<const char*>(glGetString(GL_RENDERER));
        if (!IsUsableWinGl(version, renderer) || !gWinGl.loadAll()) {
            LOGE3D("Windows GL 3.3 Core unavailable (version=%s, renderer=%s)", version ? version : "null", renderer ? renderer : "null");
            wglMakeCurrent(nullptr, nullptr);
            wglDeleteContext(context);
            context = nullptr;
            restorePrev();
            cleanup();
            return false;
        }

        restorePrev();
        ok = true;
        return true;
    }

private:
    void cleanup() {
        if (window) {
            if (dc) ReleaseDC(window, dc);
            DestroyWindow(window);
            dc = nullptr;
            window = nullptr;
        }
    }
};
#endif

OffscreenGl& OffscreenState() {
    thread_local OffscreenGl offscreen;
    return offscreen;
}

std::vector<uint8_t>& ReadbackBuf() {
    thread_local std::vector<uint8_t> buf;
    return buf;
}

GrDirectContext* DirectGl(SkCanvas* canvas) {
#if defined(__ANDROID__)
    if (!canvas) return nullptr;
    auto* rctx = canvas->recordingContext();
    if (!rctx) return nullptr;
    GrDirectContext* direct = rctx->asDirectContext();
    if (!direct || direct->backend() != GrBackendApi::kOpenGL) return nullptr;
    if (eglGetCurrentContext() == EGL_NO_CONTEXT) return nullptr;
    return direct;
#else
    (void)canvas;
    return nullptr;
#endif
}

void SetBlendModeGl(int blend) {
    if (blend == 1) {
        am_BlendFuncSeparate(GL_ONE, GL_ONE, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    } else if (blend == 2) {
        am_BlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_COLOR, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    } else if (blend == 3) {
        am_BlendFuncSeparate(GL_DST_COLOR, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    } else {
        am_BlendFuncSeparate(GL_ONE, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    }
}

struct ResolvedPlane {
    GLuint tex = 0;
    bool owned = false;
    bool flipV = false;
};

struct TransPlaneInfo {
    int planeIdx = -1;
    int kind = 0;  // 0 = opaque plane fringe (alphaMode=1), 1 = translucent/blended plane (alphaMode=2)
    float centerDepth = 0.0f;
    SkV3 normal{0, 0, 1};
    float d = 0.0f;
    float normLen = 0.0f;
    float minEz = 0.0f;
    float maxEz = 0.0f;
    float minX = 0.0f, maxX = 0.0f, minY = 0.0f, maxY = 0.0f;
};

struct ParticleRef {
    int batchIdx = 0;
    int particleIdx = 0;
    float ez = 0.0f;
};

#endif  // __ANDROID__ || _WIN32

}  // namespace

bool IsEnabled() { return gEnabled.load(std::memory_order_relaxed); }

void SetEnabled(bool on) { gEnabled.store(on, std::memory_order_relaxed); }

uint64_t SceneVersion() { return gSceneVersion.load(std::memory_order_relaxed); }

void InvalidateCache() { gSceneVersion.fetch_add(1, std::memory_order_relaxed); }

void Trim() {
    gSceneVersion.fetch_add(1, std::memory_order_relaxed);
#if defined(__ANDROID__) || defined(_WIN32)
    std::vector<uint8_t>().swap(ReadbackBuf());
#if defined(__ANDROID__)
    GlBucket& shared = SharedBucket();
    if (shared.context != EGL_NO_CONTEXT && shared.context == eglGetCurrentContext()) {
        shared.clearCaches();
    }
    OffscreenGl& offscreen = OffscreenState();
    if (offscreen.ok && offscreen.display != EGL_NO_DISPLAY && offscreen.context != EGL_NO_CONTEXT) {
        EGLDisplay prevD = eglGetCurrentDisplay();
        EGLContext prevC = eglGetCurrentContext();
        EGLSurface prevDraw = eglGetCurrentSurface(EGL_DRAW);
        EGLSurface prevRead = eglGetCurrentSurface(EGL_READ);
        if (eglMakeCurrent(offscreen.display, offscreen.surface, offscreen.surface, offscreen.context)) {
            offscreen.bucket.clearCaches();
        }
        if (prevC != EGL_NO_CONTEXT && prevD != EGL_NO_DISPLAY) {
            eglMakeCurrent(prevD, prevDraw, prevRead, prevC);
        } else {
            eglMakeCurrent(offscreen.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        }
    }
#elif defined(_WIN32)
    OffscreenGl& offscreen = OffscreenState();
    if (offscreen.ok && offscreen.dc && offscreen.context) {
        HDC prevDc = wglGetCurrentDC();
        HGLRC prevRc = wglGetCurrentContext();
        if (wglMakeCurrent(offscreen.dc, offscreen.context)) {
            offscreen.bucket.clearCaches();
        }
        if (prevRc && prevDc) wglMakeCurrent(prevDc, prevRc);
        else wglMakeCurrent(nullptr, nullptr);
    }
#endif
#endif
}

bool WantsDirectGl(SkCanvas* canvas) {
#if defined(__ANDROID__)
    return IsEnabled() && DirectGl(canvas) != nullptr;
#else
    (void)canvas;
    return false;
#endif
}

int MaxTextureSize(SkCanvas* canvas) {
#if defined(__ANDROID__) || defined(_WIN32)
    if (!IsEnabled()) return 2048;
#if defined(__ANDROID__)
    if (DirectGl(canvas) != nullptr) {
        const GlBucket& b = SharedBucket();
        if (b.planeProg) return std::clamp(b.maxTexSize, 2048, 4096);
    }
#else
    (void)canvas;
#endif
    const OffscreenGl& off = OffscreenState();
    if (off.ok && off.bucket.planeProg) return std::clamp(off.bucket.maxTexSize, 2048, 4096);
    return 2048;
#else
    (void)canvas;
    return 2048;
#endif
}

bool HasCachedPlane(SkCanvas* canvas, uint64_t key) {
#if defined(__ANDROID__) || defined(_WIN32)
    if (!IsEnabled() || key == 0 || DirectGl(canvas) != nullptr) return false;
    OffscreenGl& off = OffscreenState();
    if (!off.ok || !off.bucket.planeProg) return false;
    return off.bucket.findCachedPlane(key, SceneVersion(), nullptr);
#else
    (void)canvas;
    (void)key;
    return false;
#endif
}

bool Available(SkCanvas* canvas) {
#if defined(__ANDROID__) || defined(_WIN32)
    if (!IsEnabled() || !canvas) return false;
    const SkMatrix m = canvas->getTotalMatrix();
    if (m.hasPerspective() || !m.invert(nullptr)) return false;
    if (DirectGl(canvas) == nullptr) {
        const OffscreenGl& off = OffscreenState();
        if (off.initTried && !off.ok) return false;
    }
    return true;
#else
    (void)canvas;
    return false;
#endif
}

bool Render(SkCanvas* canvas, const Pass& pass) {
#if !defined(__ANDROID__) && !defined(_WIN32)
    (void)canvas;
    (void)pass;
    return false;
#else
    if (!Available(canvas)) return false;
    if (pass.camera.width <= 0 || pass.camera.height <= 0) {
        LOGE3D("gpu3d render skipped: invalid camera dimensions %dx%d", pass.camera.width, pass.camera.height);
        return false;
    }
    if (pass.planes.empty() && pass.particles.empty()) return true;

    const SkMatrix devM = canvas->getTotalMatrix();
    SkMatrix invM;
    if (devM.hasPerspective() || !devM.invert(&invM)) {
        LOGE3D("gpu3d render failed: non-invertible or perspective canvas matrix");
        return false;
    }
    const SkRect devClip = SkRect::Make(canvas->getDeviceClipBounds());
    const SkRect localClip = canvas->getLocalClipBounds();
    SkRect devRect = devM.mapRect(localClip);
    if (!devRect.intersect(devClip) || !devRect.isFinite() || devRect.isEmpty()) return true;

    const int rawFbW = std::max((int)std::ceil(devRect.width()), 1);
    const int rawFbH = std::max((int)std::ceil(devRect.height()), 1);
    const SkRect viewRect = invM.mapRect(devRect);
    if (!viewRect.isFinite() || viewRect.isEmpty()) return true;

    const float L = viewRect.left(), T = viewRect.top();
    const float vw = viewRect.width(), vh = viewRect.height();
    const float mx = pass.camera.width * 0.5f, my = pass.camera.height * 0.5f;
    const float f = std::max(pass.camera.focal, 1.0f);
    const float nearZ = std::max(1.5f, f * 0.002f);
    const float farZ = std::max(60000.0f, f * 60.0f);
    const float A = (farZ + nearZ) / (farZ - nearZ);
    const float B = -(2.0f * farZ * nearZ) / (farZ - nearZ);

    SkM44 proj;
    if (pass.camera.orthographic) {
        const float k = f / std::max(pass.camera.orthoDepth, 1.0f);
        const float sx = 2.0f * k / vw;
        const float sy = 2.0f * k / vh;
        const float ox = 2.0f * (mx - L) / vw - 1.0f;
        const float oy = 2.0f * (my - T) / vh - 1.0f;
        const float sz = 2.0f / (farZ - nearZ);
        const float oz = -(farZ + nearZ) / (farZ - nearZ);
        proj = SkM44(sx, 0, 0, ox,
                     0, sy, 0, oy,
                     0, 0, sz, oz,
                     0, 0, 0, 1);
    } else {
        const float sx = 2.0f * f / vw;
        const float sy = 2.0f * f / vh;
        const float ox = 2.0f * (mx - L) / vw - 1.0f;
        const float oy = 2.0f * (my - T) / vh - 1.0f;
        proj = SkM44(sx, 0, ox, 0,
                     0, sy, oy, 0,
                     0, 0, A, B,
                     0, 0, 1, 0);
    }
    const SkM44 projView = proj * pass.camera.eye;
    float mat16[16];
    projView.getColMajor(mat16);

    GrDirectContext* direct = DirectGl(canvas);
    const bool sharedGl = direct != nullptr;

    std::vector<ResolvedPlane> resolvedPlanes(pass.planes.size());
#if defined(__ANDROID__)
    if (sharedGl) {
        direct->flushAndSubmit();
        for (size_t i = 0; i < pass.planes.size(); i++) {
            const Plane& p = pass.planes[i];
            if (!p.glImage) continue;
            GrBackendTexture bet;
            GrSurfaceOrigin origin = kTopLeft_GrSurfaceOrigin;
            if (SkImages::GetBackendTextureFromImage(p.glImage.get(), &bet, false, &origin)) {
                GrGLTextureInfo glInfo;
                if (GrBackendTextures::GetGLTextureInfo(bet, &glInfo) && glInfo.fID != 0) {
                    resolvedPlanes[i].tex = glInfo.fID;
                    resolvedPlanes[i].owned = false;
                    resolvedPlanes[i].flipV = (origin == kBottomLeft_GrSurfaceOrigin);
                }
            }
        }
    }
#endif

    OffscreenGl& offscreen = OffscreenState();
    GlBucket* bucket = nullptr;

#if defined(__ANDROID__)
    EGLDisplay prevDisplay = EGL_NO_DISPLAY;
    EGLContext prevContext = EGL_NO_CONTEXT;
    EGLSurface prevDraw = EGL_NO_SURFACE;
    EGLSurface prevRead = EGL_NO_SURFACE;

    if (sharedGl) {
        bucket = &SharedBucket();
        if (!bucket->ensureInit(eglGetCurrentContext())) {
            LOGE3D("gpu3d sharedGl ensureInit failed");
            return false;
        }
    } else {
        if (!offscreen.ensure()) return false;
        prevDisplay = eglGetCurrentDisplay();
        prevContext = eglGetCurrentContext();
        prevDraw = eglGetCurrentSurface(EGL_DRAW);
        prevRead = eglGetCurrentSurface(EGL_READ);
        if (!eglMakeCurrent(offscreen.display, offscreen.surface, offscreen.surface, offscreen.context)) {
            LOGE3D("gpu3d offscreen eglMakeCurrent failed (0x%x)", eglGetError());
            return false;
        }
        bucket = &offscreen.bucket;
        if (!bucket->ensureInit(offscreen.context)) {
            LOGE3D("gpu3d offscreen ensureInit failed");
            if (prevContext != EGL_NO_CONTEXT && prevDisplay != EGL_NO_DISPLAY) {
                eglMakeCurrent(prevDisplay, prevDraw, prevRead, prevContext);
            } else {
                eglMakeCurrent(offscreen.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            }
            return false;
        }
    }
#elif defined(_WIN32)
    if (!offscreen.ensure()) return false;
    HDC prevDc = wglGetCurrentDC();
    HGLRC prevRc = wglGetCurrentContext();
    if (!wglMakeCurrent(offscreen.dc, offscreen.context)) {
        LOGE3D("gpu3d Windows wglMakeCurrent failed");
        return false;
    }
    bucket = &offscreen.bucket;
    if (!bucket->ensureInit(offscreen.context)) {
        LOGE3D("gpu3d Windows ensureInit failed");
        if (prevRc && prevDc) wglMakeCurrent(prevDc, prevRc);
        else wglMakeCurrent(nullptr, nullptr);
        return false;
    }
#endif

    auto restoreContext = [&]() {
        am_BindFramebuffer(GL_READ_FRAMEBUFFER, 0);
        am_BindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        am_BindFramebuffer(GL_FRAMEBUFFER, bucket->fbo);
        am_FramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
        am_FramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, 0);
        am_BindFramebuffer(GL_FRAMEBUFFER, 0);
        am_BindVertexArray(0);
        am_BindBuffer(GL_ARRAY_BUFFER, 0);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_BLEND);
        glDisable(GL_POLYGON_OFFSET_FILL);
        glDepthMask(GL_TRUE);
        glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
        am_ActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, 0);
        am_BindSampler(1, 0);
        am_ActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, 0);
        am_BindSampler(0, 0);
        am_UseProgram(0);
#if defined(__ANDROID__)
        if (!sharedGl) {
            if (prevContext != EGL_NO_CONTEXT && prevDisplay != EGL_NO_DISPLAY) {
                eglMakeCurrent(prevDisplay, prevDraw, prevRead, prevContext);
            } else {
                eglMakeCurrent(offscreen.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            }
        } else {
            direct->resetContext();
        }
#elif defined(_WIN32)
        if (prevRc && prevDc) wglMakeCurrent(prevDc, prevRc);
        else wglMakeCurrent(nullptr, nullptr);
#endif
    };

    const int maxFbo = std::clamp(bucket->maxFboSize, 2048, 4096);
    const float fbScale = std::min(1.0f, (float)maxFbo / (float)std::max(rawFbW, rawFbH));
    int fbW = std::clamp((int)std::ceil((float)rawFbW * fbScale), 1, maxFbo);
    int fbH = std::clamp((int)std::ceil((float)rawFbH * fbScale), 1, maxFbo);

    GLuint outTex = 0;
    auto bindFbo = [&](int w, int h) -> bool {
        if (!bucket->ensureDepthAndColor(w, h, true, &outTex)) return false;
        am_BindFramebuffer(GL_FRAMEBUFFER, bucket->fbo);
        am_FramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, outTex, 0);
        am_FramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, bucket->depthRb);
        return am_CheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    };

    if (!bindFbo(fbW, fbH)) {
        if (fbW > 2048 || fbH > 2048) {
            const float stepDown = 2048.0f / (float)std::max(fbW, fbH);
            fbW = std::clamp((int)std::ceil((float)fbW * stepDown), 1, 2048);
            fbH = std::clamp((int)std::ceil((float)fbH * stepDown), 1, 2048);
            LOGE3D("gpu3d FBO > 2048 failed, retrying at %dx%d", fbW, fbH);
            if (!bindFbo(fbW, fbH)) {
                LOGE3D("gpu3d resolve FBO incomplete (%dx%d)", fbW, fbH);
                restoreContext();
                return false;
            }
        } else {
            LOGE3D("gpu3d resolve FBO incomplete (%dx%d)", fbW, fbH);
            restoreContext();
            return false;
        }
    }

    const bool msaaActive = bucket->msaaSamples >= 2 && am_HasMsaa() && bucket->msaaW == fbW && bucket->msaaH == fbH;

    // Resolve or upload plane textures.
    const uint64_t sceneVer = SceneVersion();
    size_t transientIdx = 0;
    for (size_t i = 0; i < pass.planes.size(); i++) {
        const Plane& p = pass.planes[i];
        ResolvedPlane& rp = resolvedPlanes[i];
        if (sharedGl && rp.tex != 0) {
            glBindTexture(GL_TEXTURE_2D, rp.tex);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            continue;
        }
        if (!sharedGl && p.cacheKey != 0) {
            GLuint cachedTex = 0;
            if (bucket->findCachedPlane(p.cacheKey, sceneVer, &cachedTex)) {
                rp.tex = cachedTex;
                rp.owned = false;
                rp.flipV = false;
                continue;
            }
        }
        if (!p.pixels.empty() && p.texW > 0 && p.texH > 0) {
            if (!sharedGl && p.cacheKey != 0) {
                GLuint cached = bucket->putCachedPlane(p.cacheKey, sceneVer, p.texW, p.texH, p.pixels.data());
                if (cached) {
                    rp.tex = cached;
                    rp.owned = false;
                    rp.flipV = false;
                    continue;
                }
            }
            if (transientIdx < 16) {
                if (transientIdx >= bucket->transientPlanes.size()) {
                    bucket->transientPlanes.resize(transientIdx + 1);
                }
                GlBucket::TransientTex& slot = bucket->transientPlanes[transientIdx++];
                if (!slot.tex) glGenTextures(1, &slot.tex);
                if (slot.tex) {
                    glBindTexture(GL_TEXTURE_2D, slot.tex);
                    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
                    if (slot.w == p.texW && slot.h == p.texH) {
                        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, p.texW, p.texH, GL_RGBA, GL_UNSIGNED_BYTE, p.pixels.data());
                    } else {
                        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, p.texW, p.texH, 0, GL_RGBA, GL_UNSIGNED_BYTE, p.pixels.data());
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                        slot.w = p.texW;
                        slot.h = p.texH;
                    }
                    rp.tex = slot.tex;
                    rp.owned = false;
                    rp.flipV = false;
                    continue;
                }
            }
            GLuint tex = 0;
            glGenTextures(1, &tex);
            if (tex) {
                glBindTexture(GL_TEXTURE_2D, tex);
                glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, p.texW, p.texH, 0, GL_RGBA, GL_UNSIGNED_BYTE, p.pixels.data());
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                rp.tex = tex;
                rp.owned = true;
                rp.flipV = false;
                continue;
            }
        }
        if (p.glImage) {
            SkBitmap bmp;
            const SkImageInfo info = SkImageInfo::Make(p.glImage->width(), p.glImage->height(), kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
            if (bmp.tryAllocPixels(info) && p.glImage->readPixels(nullptr, bmp.pixmap(), 0, 0)) {
                GLuint tex = 0;
                glGenTextures(1, &tex);
                if (tex) {
                    glBindTexture(GL_TEXTURE_2D, tex);
                    glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
                    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, info.width(), info.height(), 0, GL_RGBA, GL_UNSIGNED_BYTE, bmp.getPixels());
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                    rp.tex = tex;
                    rp.owned = true;
                    rp.flipV = false;
                }
            }
        }
    }

    std::vector<CachedTexture> batchSprites(pass.particles.size());
    for (size_t i = 0; i < pass.particles.size(); i++) {
        batchSprites[i] = bucket->textureFor(pass.particles[i].sprite, false);
    }

    const GLuint drawFbo = msaaActive ? bucket->msaaFbo : bucket->fbo;
    am_BindFramebuffer(GL_FRAMEBUFFER, drawFbo);
    glViewport(0, 0, fbW, fbH);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_CULL_FACE);
    glDisable(GL_STENCIL_TEST);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glDepthMask(GL_TRUE);
    am_DepthRange01();
    glClearColor(0.0f, 0.0f, 0.0f, 0.0f);
    am_ClearDepth01();
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

    am_BindVertexArray(bucket->vao);
    am_BindBuffer(GL_ARRAY_BUFFER, bucket->vbo);

    auto drawPlane = [&](size_t idx, int alphaMode) {
        const Plane& p = pass.planes[idx];
        const ResolvedPlane& rp = resolvedPlanes[idx];
        if (!rp.tex) return;
        const float vTop = rp.flipV ? 1.0f : 0.0f;
        const float vBot = rp.flipV ? 0.0f : 1.0f;
        const float verts[6 * 5] = {
            p.corners[0].x, p.corners[0].y, p.corners[0].z, 0.0f, vTop,
            p.corners[1].x, p.corners[1].y, p.corners[1].z, 1.0f, vTop,
            p.corners[3].x, p.corners[3].y, p.corners[3].z, 0.0f, vBot,
            p.corners[3].x, p.corners[3].y, p.corners[3].z, 0.0f, vBot,
            p.corners[1].x, p.corners[1].y, p.corners[1].z, 1.0f, vTop,
            p.corners[2].x, p.corners[2].y, p.corners[2].z, 1.0f, vBot,
        };
        glDisable(GL_CULL_FACE);
        am_UseProgram(bucket->planeProg);
        am_UniformMatrix4fv(bucket->locProjView, 1, GL_FALSE, mat16);
        am_Uniform1i(bucket->locPlaneTex, 0);
        am_Uniform1f(bucket->locOpacity, p.opacity);
        am_Uniform1i(bucket->locAlphaMode, alphaMode);
        am_ActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, rp.tex);
        am_BindSampler(0, 0);

        am_EnableVertexAttribArray(0);
        am_EnableVertexAttribArray(1);
        am_DisableVertexAttribArray(2);
        am_VertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 5 * sizeof(float), (const void*)0);
        am_VertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 5 * sizeof(float), (const void*)(3 * sizeof(float)));
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(0.0f, -1.0f * (float)(idx + 1));
        am_BufferData(GL_ARRAY_BUFFER, (am_GLsizeiptr)sizeof(verts), verts, GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES, 0, 6);
        glDisable(GL_POLYGON_OFFSET_FILL);
    };

    auto copyBackdrop = [&]() -> bool {
        if (!bucket->ensureBackdrop(fbW, fbH)) return false;
        if (msaaActive) {
            am_BindFramebuffer(GL_READ_FRAMEBUFFER, bucket->msaaFbo);
            am_BindFramebuffer(GL_DRAW_FRAMEBUFFER, bucket->fbo);
            am_BlitFramebuffer(0, 0, fbW, fbH, 0, 0, fbW, fbH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
            am_BindFramebuffer(GL_FRAMEBUFFER, bucket->fbo);
            am_ActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, bucket->backdropTex);
            am_BindSampler(1, 0);
            glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, fbW, fbH);
            am_BindFramebuffer(GL_FRAMEBUFFER, drawFbo);
        } else {
            am_ActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, bucket->backdropTex);
            am_BindSampler(1, 0);
            glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, fbW, fbH);
        }
        return true;
    };

    auto drawPlaneBlend = [&](size_t idx) {
        const Plane& p = pass.planes[idx];
        const ResolvedPlane& rp = resolvedPlanes[idx];
        if (!rp.tex) return;
        if (!copyBackdrop()) {
            glEnable(GL_BLEND);
            SetBlendModeGl(0);
            drawPlane(idx, 2);
            return;
        }
        const float vTop = rp.flipV ? 1.0f : 0.0f;
        const float vBot = rp.flipV ? 0.0f : 1.0f;
        const float verts[6 * 5] = {
            p.corners[0].x, p.corners[0].y, p.corners[0].z, 0.0f, vTop,
            p.corners[1].x, p.corners[1].y, p.corners[1].z, 1.0f, vTop,
            p.corners[3].x, p.corners[3].y, p.corners[3].z, 0.0f, vBot,
            p.corners[3].x, p.corners[3].y, p.corners[3].z, 0.0f, vBot,
            p.corners[1].x, p.corners[1].y, p.corners[1].z, 1.0f, vTop,
            p.corners[2].x, p.corners[2].y, p.corners[2].z, 1.0f, vBot,
        };
        glDisable(GL_CULL_FACE);
        glDisable(GL_BLEND);
        am_UseProgram(bucket->planeBlendProg);
        am_UniformMatrix4fv(bucket->locBlendProjView, 1, GL_FALSE, mat16);
        am_Uniform1i(bucket->locBlendTex, 0);
        am_Uniform1i(bucket->locBlendDstTex, 1);
        am_Uniform1f(bucket->locBlendOpacity, p.opacity);
        am_Uniform1i(bucket->locBlendMode, p.blend);
        am_Uniform1i(bucket->locBlendFlags, p.blendFlags);
        am_Uniform1f(bucket->locBlendAgain, p.blendAgain);
        am_Uniform1i(bucket->locBlendFbW, fbW);
        am_Uniform1i(bucket->locBlendFbH, fbH);
        am_ActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, rp.tex);
        am_BindSampler(0, 0);
        am_ActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, bucket->backdropTex);
        am_BindSampler(1, 0);
        am_ActiveTexture(GL_TEXTURE0);

        am_EnableVertexAttribArray(0);
        am_EnableVertexAttribArray(1);
        am_DisableVertexAttribArray(2);
        am_VertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 5 * sizeof(float), (const void*)0);
        am_VertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 5 * sizeof(float), (const void*)(3 * sizeof(float)));
        glEnable(GL_POLYGON_OFFSET_FILL);
        glPolygonOffset(0.0f, -1.0f * (float)(idx + 1));
        am_BufferData(GL_ARRAY_BUFFER, (am_GLsizeiptr)sizeof(verts), verts, GL_STREAM_DRAW);
        glDrawArrays(GL_TRIANGLES, 0, 6);
        glDisable(GL_POLYGON_OFFSET_FILL);
    };

    auto drawAnyPlane = [&](size_t idx) {
        const Plane& p = pass.planes[idx];
        if (!resolvedPlanes[idx].tex) return;
        if (p.blend >= 3) {
            drawPlaneBlend(idx);
        } else {
            glEnable(GL_BLEND);
            SetBlendModeGl(p.blend);
            drawPlane(idx, 2);
        }
    };

    std::vector<float> pVerts;
    const int kPartOrder[6] = {0, 1, 2, 2, 1, 3};

    auto drawParticleBucket = [&](std::vector<ParticleRef>& refs) {
        if (refs.empty()) return;
        std::stable_sort(refs.begin(), refs.end(), [](const ParticleRef& a, const ParticleRef& b) {
            return a.ez > b.ez;
        });
        glEnable(GL_BLEND);
        for (size_t i = 0; i < refs.size();) {
            const int batchIdx = refs[i].batchIdx;
            size_t end = i + 1;
            while (end < refs.size() && refs[end].batchIdx == batchIdx) {
                end++;
            }
            const ParticleBatch& batch = pass.particles[(size_t)batchIdx];
            const CachedTexture& cs = batchSprites[(size_t)batchIdx];
            if (cs.tex && cs.width > 0 && cs.height > 0) {
                const float padU = std::min(2.0f / cs.width, 0.25f);
                const float padV = std::min(2.0f / cs.height, 0.25f);
                const float u0 = padU, u1 = 1.0f - padU;
                const float v0 = padV, v1 = 1.0f - padV;
                const float qU[6] = {u0, u1, u0, u0, u1, u1};
                const float qV[6] = {v0, v0, v1, v1, v0, v1};

                pVerts.clear();
                pVerts.reserve((end - i) * 6 * 9);
                for (size_t k = i; k < end; k++) {
                    const Particle& pt = batch.particles[(size_t)refs[k].particleIdx];
                    const float ndcZ = pass.camera.orthographic
                        ? ((2.0f * pt.ez - (farZ + nearZ)) / (farZ - nearZ))
                        : (A + B / pt.ez);
                    if (ndcZ < -1.0f || ndcZ > 1.0f) continue;

                    const float ca = std::cos(pt.angle);
                    const float sa = std::sin(pt.angle);
                    const float rx = pt.radiusX * batch.scaleMul;
                    const float ry = pt.radiusY * batch.scaleMul;
                    const float ux = ca * rx, uy = sa * rx;
                    const float vx = -sa * ry, vy = ca * ry;

                    const float cx[4] = {pt.sx - ux - vx, pt.sx + ux - vx, pt.sx - ux + vx, pt.sx + ux + vx};
                    const float cy[4] = {pt.sy - uy - vy, pt.sy + uy - vy, pt.sy - uy + vy, pt.sy + uy + vy};

                    const float r = SkColorGetR(pt.color) / 255.0f;
                    const float g = SkColorGetG(pt.color) / 255.0f;
                    const float bl = SkColorGetB(pt.color) / 255.0f;
                    const float a = (SkColorGetA(pt.color) / 255.0f) * batch.alphaMul;
                    if (a <= 0.001f) continue;

                    for (int q = 0; q < 6; q++) {
                        const int cIdx = kPartOrder[q];
                        const float ndcX = 2.0f * (cx[cIdx] - L) / vw - 1.0f;
                        const float ndcY = 2.0f * (cy[cIdx] - T) / vh - 1.0f;
                        pVerts.push_back(ndcX);
                        pVerts.push_back(ndcY);
                        pVerts.push_back(ndcZ);
                        pVerts.push_back(qU[q]);
                        pVerts.push_back(qV[q]);
                        pVerts.push_back(r);
                        pVerts.push_back(g);
                        pVerts.push_back(bl);
                        pVerts.push_back(a);
                    }
                }
                if (!pVerts.empty()) {
                    glDisable(GL_CULL_FACE);
                    SetBlendModeGl(batch.addMode ? 1 : 0);
                    am_UseProgram(bucket->partProg);
                    am_Uniform1i(bucket->locPartTex, 0);
                    am_ActiveTexture(GL_TEXTURE0);
                    glBindTexture(GL_TEXTURE_2D, cs.tex);
                    am_BindSampler(0, 0);

                    am_EnableVertexAttribArray(0);
                    am_EnableVertexAttribArray(1);
                    am_EnableVertexAttribArray(2);
                    am_VertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 9 * sizeof(float), (const void*)0);
                    am_VertexAttribPointer(1, 2, GL_FLOAT, GL_FALSE, 9 * sizeof(float), (const void*)(3 * sizeof(float)));
                    am_VertexAttribPointer(2, 4, GL_FLOAT, GL_FALSE, 9 * sizeof(float), (const void*)(5 * sizeof(float)));
                    am_BufferData(GL_ARRAY_BUFFER, (am_GLsizeiptr)(pVerts.size() * sizeof(float)), pVerts.data(), GL_STREAM_DRAW);
                    glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(pVerts.size() / 9));
                }
            }
            i = end;
        }
    };

    auto drawParticleBatchUnmixed = [&](size_t batchIdx) {
        if (!batchSprites[batchIdx].tex) return;
        const auto& plist = pass.particles[batchIdx].particles;
        std::vector<ParticleRef> refs;
        refs.reserve(plist.size());
        for (size_t pi = 0; pi < plist.size(); pi++) {
            const Particle& pt = plist[pi];
            if (pt.ez < nearZ || pt.ez > farZ) continue;
            refs.push_back({(int)batchIdx, (int)pi, pt.ez});
        }
        drawParticleBucket(refs);
    };

    if (!pass.depthOrdered) {
        // Branch A: Strict painter's timeline order with hardware 3D frustum clipping.
        struct TimelineItem {
            int order = 0;
            bool isPlane = true;
            size_t idx = 0;
        };
        std::vector<TimelineItem> items;
        items.reserve(pass.planes.size() + pass.particles.size());
        for (size_t i = 0; i < pass.planes.size(); i++) {
            if (resolvedPlanes[i].tex) items.push_back({pass.planes[i].order, true, i});
        }
        for (size_t b = 0; b < pass.particles.size(); b++) {
            if (batchSprites[b].tex) items.push_back({pass.particles[b].order, false, b});
        }
        std::stable_sort(items.begin(), items.end(), [](const TimelineItem& a, const TimelineItem& b) {
            return a.order < b.order;
        });
        glDisable(GL_DEPTH_TEST);
        glDepthMask(GL_FALSE);
        for (const TimelineItem& it : items) {
            if (it.isPlane) {
                drawAnyPlane(it.idx);
            } else {
                drawParticleBatchUnmixed(it.idx);
            }
        }
    } else {
        // Branch B: Full Z24 depth occlusion + native un-mixed (depthMix == false) support.
        struct UnmixedItem {
            bool isPlane = false;
            size_t idx = 0;
            float depth = 0.0f;
            int order = 0;
        };
        float nearestOpaqueDepth = 1e30f;
        bool hasOpaquePlane = false;
        for (size_t i = 0; i < pass.planes.size(); i++) {
            const Plane& p = pass.planes[i];
            if (p.depthMix && p.opacity >= 0.99f && p.blend == 0 && resolvedPlanes[i].tex) {
                nearestOpaqueDepth = std::min(nearestOpaqueDepth, p.centerDepth);
                hasOpaquePlane = true;
            }
        }

        std::vector<UnmixedItem> prePassUnmixed;
        std::vector<UnmixedItem> postPassUnmixed;
        for (size_t i = 0; i < pass.planes.size(); i++) {
            const Plane& p = pass.planes[i];
            if (p.depthMix || !resolvedPlanes[i].tex) continue;
            UnmixedItem um{true, i, p.centerDepth, p.order};
            if (hasOpaquePlane && p.centerDepth > nearestOpaqueDepth + 1e-3f) prePassUnmixed.push_back(um);
            else postPassUnmixed.push_back(um);
        }
        for (size_t b = 0; b < pass.particles.size(); b++) {
            const ParticleBatch& batch = pass.particles[b];
            if (batch.depthMix || !batchSprites[b].tex) continue;
            UnmixedItem um{false, b, batch.layerDepth, batch.order};
            if (hasOpaquePlane && batch.layerDepth > nearestOpaqueDepth + 1e-3f) prePassUnmixed.push_back(um);
            else postPassUnmixed.push_back(um);
        }

        auto drawUnmixedList = [&](std::vector<UnmixedItem>& list) {
            if (list.empty()) return;
            std::stable_sort(list.begin(), list.end(), [](const UnmixedItem& a, const UnmixedItem& b) {
                if (std::fabs(a.depth - b.depth) > 1e-3f) return a.depth > b.depth;
                return a.order < b.order;
            });
            glDisable(GL_DEPTH_TEST);
            glDepthMask(GL_FALSE);
            for (const UnmixedItem& um : list) {
                if (um.isPlane) {
                    drawAnyPlane(um.idx);
                } else {
                    drawParticleBatchUnmixed(um.idx);
                }
            }
        };

        // Pre-Pass 1: Un-mixed items strictly behind an opaque plane (naturally occluded by Pass 1).
        drawUnmixedList(prePassUnmixed);

        // Pass 1: Opaque Z24 depth write pass (depthMix == true, alpha >= 0.99, normal blend).
        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDepthMask(GL_TRUE);
        glDisable(GL_BLEND);
        for (size_t i = 0; i < pass.planes.size(); i++) {
            const Plane& p = pass.planes[i];
            if (p.depthMix && p.opacity >= 0.99f && p.blend == 0 && resolvedPlanes[i].tex) {
                drawPlane(i, 0);
            }
        }

        // Pass 2: Translucent/blended planes, opaque anti-aliased fringes, depth-mixed Particular particles,
        // and remaining un-mixed items slotted cleanly by depth/order without ejecting the scene from GPU 3D.
        const float orthoK = f / std::max(pass.camera.orthoDepth, 1.0f);
        std::vector<TransPlaneInfo> transItems;
        transItems.reserve(pass.planes.size());
        for (size_t i = 0; i < pass.planes.size(); i++) {
            if (!resolvedPlanes[i].tex) continue;
            const Plane& p = pass.planes[i];
            if (!p.depthMix) continue;
            const bool opaque = p.opacity >= 0.99f && p.blend == 0;
            TransPlaneInfo info;
            info.planeIdx = (int)i;
            info.kind = opaque ? 0 : 1;
            info.centerDepth = p.centerDepth;

            SkV3 E[4];
            info.minEz = 1e30f;
            info.maxEz = -1e30f;
            info.minX = 1e30f;
            info.maxX = -1e30f;
            info.minY = 1e30f;
            info.maxY = -1e30f;
            bool straddlesNear = false;
            for (int c = 0; c < 4; c++) {
                const SkV4 e4 = pass.camera.eye.map(p.corners[c].x, p.corners[c].y, p.corners[c].z, 1.0f);
                E[c] = {e4.x, e4.y, e4.z};
                info.minEz = std::min(info.minEz, e4.z);
                info.maxEz = std::max(info.maxEz, e4.z);
                if (!pass.camera.orthographic && e4.z <= 0.1f) {
                    straddlesNear = true;
                } else {
                    const float persp = pass.camera.orthographic ? orthoK : (f / e4.z);
                    const float sx = mx + e4.x * persp;
                    const float sy = my + e4.y * persp;
                    info.minX = std::min(info.minX, sx);
                    info.maxX = std::max(info.maxX, sx);
                    info.minY = std::min(info.minY, sy);
                    info.maxY = std::max(info.maxY, sy);
                }
            }
            if (straddlesNear) {
                info.minX = L;
                info.maxX = L + vw;
                info.minY = T;
                info.maxY = T + vh;
                info.minEz = std::max(info.minEz, nearZ);
            }
            const SkV3 u{E[1].x - E[0].x, E[1].y - E[0].y, E[1].z - E[0].z};
            const SkV3 v{E[3].x - E[0].x, E[3].y - E[0].y, E[3].z - E[0].z};
            info.normal = {u.y * v.z - u.z * v.y, u.z * v.x - u.x * v.z, u.x * v.y - u.y * v.x};
            info.normLen = std::sqrt(info.normal.x * info.normal.x + info.normal.y * info.normal.y + info.normal.z * info.normal.z);
            info.d = info.normal.x * E[0].x + info.normal.y * E[0].y + info.normal.z * E[0].z;
            transItems.push_back(info);
        }

        // Sort back-to-front by centerDepth (index 0 = farthest, M-1 = closest).
        std::stable_sort(transItems.begin(), transItems.end(), [&](const TransPlaneInfo& a, const TransPlaneInfo& b) {
            if (std::fabs(a.centerDepth - b.centerDepth) > 1e-3f) return a.centerDepth > b.centerDepth;
            return pass.planes[(size_t)a.planeIdx].order < pass.planes[(size_t)b.planeIdx].order;
        });

        const size_t M = transItems.size();
        std::vector<std::vector<ParticleRef>> buckets(M + 1);
        std::vector<std::vector<UnmixedItem>> unmixedSlots(M + 1);

        for (size_t b = 0; b < pass.particles.size(); b++) {
            if (!pass.particles[b].depthMix || !batchSprites[b].tex) continue;
            const auto& plist = pass.particles[b].particles;
            for (size_t pi = 0; pi < plist.size(); pi++) {
                const Particle& pt = plist[pi];
                if (pt.ez < nearZ || pt.ez > farZ) continue;
                size_t slot = M;
                if (M > 0) {
                    const float padR = std::max(pt.radiusX, pt.radiusY) * pass.particles[b].scaleMul;
                    for (size_t m = 0; m < M; m++) {
                        const TransPlaneInfo& tp = transItems[m];
                        float planeEz = tp.centerDepth;
                        if (tp.normLen > 1e-6f &&
                            pt.sx + padR >= tp.minX && pt.sx - padR <= tp.maxX &&
                            pt.sy + padR >= tp.minY && pt.sy - padR <= tp.maxY) {
                            if (pass.camera.orthographic) {
                                if (std::fabs(tp.normal.z) > 1e-6f) {
                                    const float ex = (pt.sx - mx) / orthoK;
                                    const float ey = (pt.sy - my) / orthoK;
                                    const float zHit = (tp.d - tp.normal.x * ex - tp.normal.y * ey) / tp.normal.z;
                                    if (std::isfinite(zHit)) planeEz = std::clamp(zHit, tp.minEz, tp.maxEz);
                                }
                            } else {
                                const float rx = (pt.sx - mx) / f;
                                const float ry = (pt.sy - my) / f;
                                const float denom = tp.normal.x * rx + tp.normal.y * ry + tp.normal.z;
                                if (std::fabs(denom) > 1e-6f) {
                                    const float zHit = tp.d / denom;
                                    if (std::isfinite(zHit)) planeEz = std::clamp(zHit, tp.minEz, tp.maxEz);
                                }
                            }
                        }
                        if (pt.ez > planeEz) {
                            slot = m;
                            break;
                        }
                    }
                }
                buckets[slot].push_back({(int)b, (int)pi, pt.ez});
            }
        }

        for (const UnmixedItem& um : postPassUnmixed) {
            size_t slot = M;
            for (size_t m = 0; m < M; m++) {
                const TransPlaneInfo& tp = transItems[m];
                if (um.depth > tp.centerDepth + 1e-3f) {
                    slot = m;
                    break;
                }
                if (std::fabs(um.depth - tp.centerDepth) <= 1e-3f && um.order < pass.planes[(size_t)tp.planeIdx].order) {
                    slot = m;
                    break;
                }
            }
            unmixedSlots[slot].push_back(um);
        }

        glEnable(GL_DEPTH_TEST);
        glDepthFunc(GL_LEQUAL);
        glDepthMask(GL_FALSE);
        glEnable(GL_BLEND);

        for (size_t m = 0; m < M; m++) {
            if (!buckets[m].empty()) {
                glEnable(GL_DEPTH_TEST);
                glDepthMask(GL_FALSE);
                drawParticleBucket(buckets[m]);
            }
            if (!unmixedSlots[m].empty()) {
                drawUnmixedList(unmixedSlots[m]);
                glEnable(GL_DEPTH_TEST);
                glDepthMask(GL_FALSE);
            }
            const TransPlaneInfo& tp = transItems[m];
            glEnable(GL_DEPTH_TEST);
            glDepthMask(GL_FALSE);
            if (tp.kind == 0) {
                glEnable(GL_BLEND);
                SetBlendModeGl(0);
                drawPlane((size_t)tp.planeIdx, 1);
            } else {
                drawAnyPlane((size_t)tp.planeIdx);
            }
        }
        if (!buckets[M].empty()) {
            glEnable(GL_DEPTH_TEST);
            glDepthMask(GL_FALSE);
            drawParticleBucket(buckets[M]);
        }
        if (!unmixedSlots[M].empty()) {
            drawUnmixedList(unmixedSlots[M]);
        }
    }

    if (msaaActive) {
        am_BindFramebuffer(GL_READ_FRAMEBUFFER, bucket->msaaFbo);
        am_BindFramebuffer(GL_DRAW_FRAMEBUFFER, bucket->fbo);
        am_BlitFramebuffer(0, 0, fbW, fbH, 0, 0, fbW, fbH, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        am_BindFramebuffer(GL_FRAMEBUFFER, bucket->fbo);
    }

    for (const ResolvedPlane& rp : resolvedPlanes) {
        if (rp.owned && rp.tex) glDeleteTextures(1, &rp.tex);
    }

    static std::atomic<bool> logged{false};
    if (!logged.exchange(true, std::memory_order_relaxed)) {
        LOGI3D("gpu3d: active (%s, Z24, MSAA=%dx, %dx%d, maxTex=%d, planes=%zu, batches=%zu, depthOrdered=%d)",
               sharedGl ? "sharedGl" : "offscreen", msaaActive ? bucket->msaaSamples : 1,
               fbW, fbH, bucket->maxTexSize, pass.planes.size(), pass.particles.size(), pass.depthOrdered ? 1 : 0);
    }

#if defined(__ANDROID__)
    if (sharedGl) {
        restoreContext();
        GrGLTextureInfo info;
        info.fTarget = GL_TEXTURE_2D;
        info.fID = outTex;
        info.fFormat = GL_RGBA8;
        sk_sp<SkImage> outImg = SkImages::BorrowTextureFrom(
            direct, GrBackendTextures::MakeGL(fbW, fbH, skgpu::Mipmapped::kNo, info),
            kTopLeft_GrSurfaceOrigin, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
        if (!outImg) return false;
        SkPaint paint;
        paint.setBlendMode(SkBlendMode::kSrcOver);
        canvas->drawImageRect(outImg, SkRect::MakeIWH(fbW, fbH), viewRect,
                              SkSamplingOptions(SkFilterMode::kLinear), &paint, SkCanvas::kFast_SrcRectConstraint);
        direct->flushAndSubmit();
        return true;
    }
#endif

    const size_t readBytes = (size_t)fbW * fbH * 4;
    auto& readBuf = ReadbackBuf();
    readBuf.resize(readBytes);
    glPixelStorei(GL_PACK_ALIGNMENT, 4);
    glReadPixels(0, 0, fbW, fbH, GL_RGBA, GL_UNSIGNED_BYTE, readBuf.data());
    restoreContext();

    const SkImageInfo imgInfo = SkImageInfo::Make(fbW, fbH, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    sk_sp<SkImage> outImg;
    GrDirectContext* rDirect = canvas->recordingContext() ? canvas->recordingContext()->asDirectContext() : nullptr;
    if (rDirect) {
        sk_sp<SkSurface> uploadSurf = SkSurfaces::RenderTarget(rDirect, skgpu::Budgeted::kYes, imgInfo);
        if (uploadSurf) {
            uploadSurf->writePixels(SkPixmap(imgInfo, readBuf.data(), (size_t)fbW * 4), 0, 0);
            outImg = uploadSurf->makeImageSnapshot();
        }
    }
    if (!outImg) {
        outImg = SkImages::RasterFromData(imgInfo, SkData::MakeWithCopy(readBuf.data(), readBytes), (size_t)fbW * 4);
    }
    if (!outImg) return false;
    SkPaint paint;
    paint.setBlendMode(SkBlendMode::kSrcOver);
    canvas->drawImageRect(outImg, SkRect::MakeIWH(fbW, fbH), viewRect,
                          SkSamplingOptions(SkFilterMode::kLinear), &paint, SkCanvas::kFast_SrcRectConstraint);
    return true;
#endif
}

}  // namespace am::gpu3d
