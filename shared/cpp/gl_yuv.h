#pragma once

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <android/hardware_buffer.h>

#include "include/core/SkImage.h"

class GrDirectContext;

struct FrameDebug {
    int poison = 0;
    GLint sampler = -1;
    GLint divisor = -1;
    int hits = 0;
    int layout = -1;
    int queue = -1;
};
extern FrameDebug gFrameDebug;

class GlYuv {
public:
    sk_sp<SkImage> convert(GrDirectContext* context, AHardwareBuffer* buffer, int colorStandard, int colorRange, SkAlphaType alpha,
                           const SkIRect& crop = SkIRect::MakeEmpty(), int halvings = 0);

private:
    bool setUp();
    int fState = 0;
    bool fDriver = false;
    GLuint fProgram = 0;
    GLuint fExternal = 0;
    GLuint fFramebuffer = 0;
    GLuint fPoison = 0;
    GLint fMatrix = -1;
    GLint fOffset = -1;
    GLint fPart = -1;
    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC fClientBuffer = nullptr;
    PFNEGLCREATEIMAGEKHRPROC fCreateImage = nullptr;
    PFNEGLDESTROYIMAGEKHRPROC fDestroyImage = nullptr;
    PFNGLEGLIMAGETARGETTEXTURE2DOESPROC fTargetTexture = nullptr;
};
