#pragma once

#include <jni.h>
#include <cstdint>
#include <string>
#include "include/core/SkImage.h"
#include "include/core/SkImageInfo.h"

class GrDirectContext;
namespace absent { struct Frame; }

GrDirectContext* DesktopContext(jlong desktop);
bool DesktopPlaying(jlong desktop);
std::string DesktopString(JNIEnv* env, jstring s);
void DesktopInstall(jlong desktop, const std::string& uri, sk_sp<SkImage> image);
void DesktopInstallLayer(jlong desktop, const std::string& uri, int64_t layer, sk_sp<SkImage> image);
void DesktopWorked(int64_t amount);

sk_sp<SkImage> FfampImage(GrDirectContext* context, const absent::Frame& frame);
sk_sp<SkImage> FfampCopy(GrDirectContext* context, const absent::Frame& frame, bool alpha);
