#pragma once
#include "scene.h"
#include "xml.h"
#include "include/core/SkPaint.h"

class SkTypeface;

namespace am {
enum class TextPart { kAll, kPlain, kColor };
std::shared_ptr<TextLayout> ParseText(const XmlNode& node);
void AlightText(TextLayout& text, bool transformed);
SkPath TextPath(const Layer& layer, float t);
SkPath TextHitPath(const Layer& layer, float t);
SkPath TextGlyphPath(const Layer& layer, float t = 0, int fps = 30);
float TextOverhang(const Layer& layer, const SkRect& box);
std::vector<float> TextGlyphBoxes(const Layer& layer, float t, int fps);
void DrawText(SkCanvas* canvas, const Layer& layer, float t, const SkPaint& paint, int fps = 30, TextPart part = TextPart::kAll);
bool TextAnimated(const Layer& layer);
SkRect TextInkBounds(const Layer& layer);
SkRect TextMarks(const Layer& layer);
sk_sp<SkTypeface> MonoFace(int32_t character);
bool FontOpens(const void* data, size_t size, int faces);
}
