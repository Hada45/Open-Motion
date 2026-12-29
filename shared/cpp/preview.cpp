#include "preview.h"
#include "drawing.h"
#include "include/core/SkBitmap.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkImage.h"
#include "include/core/SkPaint.h"
#include "include/core/SkSurface.h"
#include "include/core/SkVertices.h"
#include "include/core/SkPathBuilder.h"
#include "include/core/SkShader.h"
#include <algorithm>
#include <cmath>
namespace am {
static bool PreviewQuad(const Scene& scene, int64_t id, double time, float xy[8], const LayerEffects* effects) {
    const SceneScope scope(scene);
    const Layer* layer=scene.layer(id);
    if(!layer || !layer->activeAt(time))return false;
    SkPoint q[4];
    if(!SelectionQuad(scene,*layer,time,q,effects))return false;
    for(int i=0;i<4;i++){xy[2*i]=q[i].fX;xy[2*i+1]=q[i].fY;}
    return true;
}
static void DrawSelection(SkCanvas* canvas, const SkPoint q[4], int handles, float px) {
    const SkPath outline = SkPath::Polygon({q, 4}, true);
    const SkPoint centre = (q[0] + q[2]) * 0.5f;
    SkPaint paint;
    paint.setAntiAlias(true);
    auto stroke = [&](SkColor color, float width) {
        paint.setStyle(SkPaint::kStroke_Style);
        paint.setStrokeWidth(width * px);
        paint.setColor(color);
        canvas->drawPath(outline, paint);
        paint.setStyle(SkPaint::kFill_Style);
    };
    auto dot = [&](SkPoint at, SkColor color, float radius) {
        paint.setColor(color);
        canvas->drawCircle(at, radius * px, paint);
    };
    auto handle = [&](int i) { return i < 4 ? q[i] : (q[i - 4] + q[(i - 3) % 4]) * 0.5f; };
    const float shortSide = std::min((q[1] - q[0]).length(), (q[2] - q[1]).length());
    const float hScale = px > 0 ? std::clamp(shortSide / (120.0f * px), 0.45f, 1.0f) : 1.0f;
    if (handles >= 0 && handles < 8) {
        const SkColor accent = SkColorSetRGB(0xff, 0x8f, 0x66);
        dot(handle(handles), SkColorSetA(accent, 0x40), 42.5f * hScale);
        dot(handle(handles), SK_ColorBLACK, 18.5f * hScale);
        dot(handle(handles), accent, 15.5f * hScale);
    } else {
        stroke(SK_ColorBLACK, 7.3f * hScale);
        stroke(SK_ColorWHITE, 5.3f * hScale);
        paint.setStyle(SkPaint::kStroke_Style);
        paint.setStrokeWidth(1.1f * px);
        dot(centre, SkColorSetRGB(0x80, 0x80, 0x80), 3.4f);
        paint.setStyle(SkPaint::kFill_Style);
        for (int i = 0; i < 8 && handles == 8; i++) {
            dot(handle(i), SK_ColorBLACK, 15.5f * hScale);
            dot(handle(i), SK_ColorWHITE, 12.5f * hScale);
        }
    }
}

static long FrameOf(double ms, int fps) {
    const long num = (std::lround(ms) + 1) * fps + 999;
    return (num >= 0 ? num / 1000 : (num - 999) / 1000) - 1;
}

static void DrawMotionPath(SkCanvas* canvas, const Scene& scene, const Layer& layer, double timeMs, int fps,
                           const SkMatrix& toTarget, float px) {
    const std::vector<Layer>& siblings = scene.layers;
    SkPaint paint;
    paint.setAntiAlias(true);
    const float t = layer.localTime(timeMs);
    auto place = [&](double ms, SkPoint own) {
        const SkMatrix seen = PlaneMatrix(siblings, layer, scene.width, scene.height, ms, scene.depthOrder);
        return toTarget.mapPoint(seen.mapPoint(layer.parent != 0 ? EffectivePlacement(siblings, layer, ms).location : own));
    };
    std::vector<SkPoint> points;
    int here = -1;
    if (layer.hasLocationX || layer.hasLocationY) {
        std::vector<float> keyTs;
        for (const Keyframe& k : layer.locationX.keys) keyTs.push_back(k.t);
        for (const Keyframe& k : layer.locationY.keys) keyTs.push_back(k.t);
        std::sort(keyTs.begin(), keyTs.end());
        keyTs.erase(std::unique(keyTs.begin(), keyTs.end(), [](float a, float b) { return std::fabs(a - b) < 1e-6f; }), keyTs.end());
        for (float kt : keyTs) {
            const double keyMs = layer.startTime + (double)kt * (layer.endTime - layer.startTime);
            if (FrameOf(keyMs, fps) == FrameOf(timeMs, fps)) here = (int)points.size();
            points.push_back(place(keyMs, {layer.locationAxis(0, kt), layer.locationAxis(1, kt)}));
        }
    } else {
        for (const Keyframe& k : layer.location.keys) {
            if (k.v.size() < 2) continue;
            const double keyMs = layer.startTime + (double)k.t * (layer.endTime - layer.startTime);
            if (FrameOf(keyMs, fps) == FrameOf(timeMs, fps)) here = (int)points.size();
            points.push_back(place(keyMs, {k.v[0], k.v[1]}));
        }
    }
    if (points.empty()) points.push_back(place(timeMs, {layer.locationAxis(0, t), layer.locationAxis(1, t)}));
    paint.setStyle(SkPaint::kStroke_Style);
    paint.setStrokeWidth(3 * px);
    canvas->drawPath(SkPath::Polygon({points.data(), points.size()}, false), paint);
    paint.setStyle(SkPaint::kFill_Style);
    for (int i = 0; i < (int)points.size(); i++) {
        if (i == here) continue;
        canvas->drawCircle(points[i], 5.5f * px, paint);
    }
    if (here >= 0) {
        paint.setColor(SkColorSetARGB(0x80, 0xff, 0xff, 0xff));
        canvas->drawCircle(points[here], 9.5f * px, paint);
        paint.setColor(SkColorSetRGB(0xff, 0x8f, 0x66));
        canvas->drawCircle(points[here], 8 * px, paint);
    }
}

static void DrawGrid(SkCanvas* canvas, const SkISize& size, const Scene& scene, float scale, float dx, float dy, float spacing) {
    const float gap = spacing * scale;
    const float fade = std::clamp((gap - 6) / 18, 0.0f, 1.0f);
    SkRect view = SkRect::MakeIWH(size.width(), size.height());
    if (!(fade > 0) || !view.intersect(SkRect::MakeXYWH(dx, dy, scene.width * scale, scene.height * scale))) return;
    SkPaint paint;
    paint.setStyle(SkPaint::kStroke_Style);
    paint.setStrokeWidth(0);
    paint.setColor(SkColorSetARGB((U8CPU)lroundf(120 * fade), 0x80, 0x80, 0x80));
    auto crisp = [](float v) { return floorf(v) + 0.5f; };
    for (float k = ceilf((view.left() - dx) / gap); dx + k * gap <= view.right(); k++) {
        const float x = crisp(dx + k * gap);
        canvas->drawLine(x, view.top(), x, view.bottom(), paint);
    }
    for (float k = ceilf((view.top() - dy) / gap); dy + k * gap <= view.bottom(); k++) {
        const float y = crisp(dy + k * gap);
        canvas->drawLine(view.left(), y, view.right(), y, paint);
    }
}

static void DrawCameraFrames(SkCanvas* canvas, const Scene& scene, double timeMs, bool seenThrough, int64_t selectedId,
                             const SkMatrix& toTarget, float px) {
    const Layer* active = ActiveCamera(scene.layers, timeMs);
    const SkColor line = SkColorSetARGB(0xdc, 0x3a, 0x3a, 0x3a);
    SkPaint paint;
    paint.setAntiAlias(true);
    auto stroke = [&](const SkPath& path, SkColor color, float width) {
        paint.setStyle(SkPaint::kStroke_Style);
        paint.setStrokeWidth(width * px);
        paint.setColor(color);
        canvas->drawPath(path, paint);
    };
    for (const Layer& l : scene.layers) {
        if (l.kind != "camera" || !l.activeAt(timeMs)) continue;
        const bool selected = l.id == selectedId;
        SkPoint q[4];
        if (!(seenThrough && &l == active) && CameraFrame(scene.layers, l, scene.width, scene.height, timeMs, q, scene.depthOrder)) {
            toTarget.mapPoints(q);
            const SkPath box = SkPath::Polygon({q, 4}, true);
            if (selected) {
                stroke(box, SK_ColorBLACK, 7.3f);
                stroke(box, SK_ColorWHITE, 5.3f);
            } else {
                stroke(box, line, 1.5f);
            }
            if (!l.camera.orthographic) {
                SkPathBuilder cross;
                cross.moveTo(q[0]).lineTo(q[2]).moveTo(q[1]).lineTo(q[3]);
                stroke(cross.detach(), line, 1.5f);
            }
        }
        if (selected) {
            const SkPoint at = toTarget.mapPoint(EffectivePlacement(scene.layers, l, timeMs).location);
            paint.setStyle(SkPaint::kFill_Style);
            paint.setColor(SK_ColorWHITE);
            canvas->drawCircle(at, 5.5f * px, paint);
            paint.setColor(line);
            canvas->drawCircle(at, 3.6f * px, paint);
        }
    }
}

static void DrawWorld(SkCanvas* canvas, const Scene& scene, double timeMs, const MediaPictures& pictures, const LayerEffects* effects) {
    canvas->drawColor(scene.bgColor);
    SetLayerEffects(effects, &scene, true);
    DrawLayerList(canvas, scene, scene.layers, timeMs, pictures);
    SetLayerEffects(nullptr, nullptr);
}

static void DrawSnapGuides(SkCanvas* canvas, const SkISize& size, const std::vector<SnapGuide>& guides, float scale, float dx, float dy, float px) {
    SkPaint paint;
    paint.setAntiAlias(true);
    paint.setColor(SkColorSetRGB(0xff, 0x3b, 0x30));
    for (const SnapGuide& g : guides) {
        paint.setStrokeWidth((g.wide ? 3.0f : 1.5f) * px);
        if (g.vertical) {
            const float x = dx + g.at * scale;
            canvas->drawLine(x, 0, x, (float)size.height(), paint);
        } else {
            const float y = dy + g.at * scale;
            canvas->drawLine(0, y, (float)size.width(), y, paint);
        }
    }
}

struct LineBatch {
    std::vector<SkPoint> pos;
    std::vector<SkColor> col;

    void addQuad(SkPoint a, SkPoint b, float halfW, SkColor color) {
        const SkVector d = b - a;
        const float len = d.length();
        if (!(len > 0.01f)) return;
        const SkVector n{-d.fY * (halfW / len), d.fX * (halfW / len)};
        const SkPoint p[4] = {a + n, b + n, b - n, a - n};
        const int idx[6] = {0, 1, 2, 0, 2, 3};
        for (int i : idx) {
            pos.push_back(p[i]);
            col.push_back(color);
        }
    }

    void addDiamond(SkPoint c, float r, SkColor color) {
        const SkPoint p[4] = {{c.fX, c.fY - r}, {c.fX + r, c.fY}, {c.fX, c.fY + r}, {c.fX - r, c.fY}};
        const int idx[6] = {0, 1, 2, 0, 2, 3};
        for (int i : idx) {
            pos.push_back(p[i]);
            col.push_back(color);
        }
    }

    void flush(SkCanvas* canvas) const {
        if (pos.empty()) return;
        SkVertices::Builder builder(SkVertices::kTriangles_VertexMode, (int)pos.size(), 0,
                                    SkVertices::kHasColors_BuilderFlag);
        if (!builder.isValid()) return;
        std::copy(pos.begin(), pos.end(), builder.positions());
        std::copy(col.begin(), col.end(), builder.colors());
        SkPaint paint;
        paint.setAntiAlias(true);
        paint.setColor(SK_ColorWHITE);
        canvas->drawVertices(builder.detach(), SkBlendMode::kModulate, paint);
    }
};

static bool ClipSegment2D(SkPoint* a, SkPoint* b, float left, float top, float right, float bottom) {
    float t0 = 0.0f, t1 = 1.0f;
    const float dx = b->fX - a->fX;
    const float dy = b->fY - a->fY;
    const float p[4] = {-dx, dx, -dy, dy};
    const float q[4] = {a->fX - left, right - a->fX, a->fY - top, bottom - a->fY};
    for (int i = 0; i < 4; i++) {
        if (p[i] == 0.0f) {
            if (q[i] < 0.0f) return false;
        } else {
            const float r = q[i] / p[i];
            if (p[i] < 0.0f) {
                if (r > t1) return false;
                if (r > t0) t0 = r;
            } else {
                if (r < t0) return false;
                if (r < t1) t1 = r;
            }
        }
    }
    const SkPoint oa = *a;
    a->set(oa.fX + t0 * dx, oa.fY + t0 * dy);
    b->set(oa.fX + t1 * dx, oa.fY + t1 * dy);
    return true;
}

static bool ProjectPoint3D(const SkM44& eye, const SkM44& lens, const SkMatrix& toTarget, SkV3 p, SkPoint* out) {
    const SkV4 c = eye.map(p.x, p.y, p.z, 1);
    if (c.z < 16.0f) return false;
    const SkV4 q = lens.map(c.x, c.y, c.z, 1);
    if (!(q.w > 0)) return false;
    const SkPoint mapped = toTarget.mapPoint({q.x / q.w, q.y / q.w});
    if (!mapped.isFinite()) return false;
    *out = mapped;
    return true;
}

static void AddLine3D(LineBatch* batch, int width, int height, const SkM44& eye, const SkM44& lens,
                      const SkMatrix& toTarget, SkV3 a, SkV3 b, float strokeWidth, SkColor color) {
    constexpr float kNear = 16.0f;
    SkV4 ca = eye.map(a.x, a.y, a.z, 1);
    SkV4 cb = eye.map(b.x, b.y, b.z, 1);
    if (ca.z < kNear && cb.z < kNear) return;
    if (ca.z < kNear) {
        const float t = (kNear - ca.z) / (cb.z - ca.z);
        ca = ca + (cb - ca) * t;
    } else if (cb.z < kNear) {
        const float t = (kNear - cb.z) / (ca.z - cb.z);
        cb = cb + (ca - cb) * t;
    }
    const SkV4 pa = lens.map(ca.x, ca.y, ca.z, 1);
    const SkV4 pb = lens.map(cb.x, cb.y, cb.z, 1);
    if (!(pa.w > 0) || !(pb.w > 0)) return;
    SkPoint sa = toTarget.mapPoint({pa.x / pa.w, pa.y / pa.w});
    SkPoint sb = toTarget.mapPoint({pb.x / pb.w, pb.y / pb.w});
    if (!sa.isFinite() || !sb.isFinite()) return;
    const float pad = std::max(4.0f, strokeWidth * 2.0f);
    if (!ClipSegment2D(&sa, &sb, -pad, -pad, width + pad, height + pad)) return;
    batch->addQuad(sa, sb, strokeWidth * 0.5f, color);
}

static void Draw3DSpaceGrid(SkCanvas* canvas, int width, int height, const Scene& scene, const SkM44& eye,
                            const SkM44& lens, const SkMatrix& toTarget, float px) {
    const float w = (float)scene.width, h = (float)scene.height;
    const float cx = w * 0.5f, floorY = h;
    const float step = std::max(w, h) / 8.0f;
    constexpr int kHalf = 16;
    const float span = step * kHalf;
    const SkColor gridColor = SkColorSetARGB(0x38, 0xff, 0xff, 0xff);
    const SkColor axisX = SkColorSetARGB(0x99, 0xff, 0x5a, 0x5f);
    const SkColor axisZ = SkColorSetARGB(0x99, 0x4d, 0x96, 0xff);
    const float thin = std::max(1.0f, 1.0f * px);
    const float axisW = std::max(1.5f, 1.6f * px);
    LineBatch batch;
    for (int i = -kHalf; i <= kHalf; i++) {
        const float d = i * step;
        AddLine3D(&batch, width, height, eye, lens, toTarget, {cx - span, floorY, d}, {cx + span, floorY, d},
                  i == 0 ? axisW : thin, i == 0 ? axisX : gridColor);
        AddLine3D(&batch, width, height, eye, lens, toTarget, {cx + d, floorY, -span}, {cx + d, floorY, span},
                  i == 0 ? axisW : thin, i == 0 ? axisZ : gridColor);
    }
    const SkColor frameColor = SkColorSetARGB(0x70, 0xff, 0xff, 0xff);
    const float frameW = std::max(1.3f, 1.4f * px);
    const SkV3 frame[4] = {{0, 0, 0}, {w, 0, 0}, {w, h, 0}, {0, h, 0}};
    for (int i = 0; i < 4; i++) {
        AddLine3D(&batch, width, height, eye, lens, toTarget, frame[i], frame[(i + 1) % 4], frameW, frameColor);
    }
    batch.flush(canvas);
}

static void Draw3DCameraFrustums(SkCanvas* canvas, int width, int height, const Scene& scene, double timeMs, int64_t selectedId,
                                 const SkM44& eye, const SkM44& lens, const SkMatrix& toTarget, float px) {
    LineBatch batch;
    for (const Layer& l : scene.layers) {
        if (l.kind != "camera" || !l.activeAt(timeMs)) continue;
        const bool selected = l.id == selectedId;
        const auto [origin, c, hat, aim] = BodyOf(scene, l, timeMs);
        const SkColor mainColor = selected ? SkColorSetARGB(0xff, 0xff, 0x5c, 0x8a) : SkColorSetARGB(0xd8, 0xff, 0x7a, 0x9e);
        const float w = selected ? std::max(2.0f, 2.4f * px) : std::max(1.4f, 1.7f * px);
        for (int i = 0; i < 4; i++) {
            AddLine3D(&batch, width, height, eye, lens, toTarget, origin, c[i], w, mainColor);
            AddLine3D(&batch, width, height, eye, lens, toTarget, c[i], c[(i + 1) % 4], w, mainColor);
        }
        AddLine3D(&batch, width, height, eye, lens, toTarget, hat[0], hat[1], w, mainColor);
        AddLine3D(&batch, width, height, eye, lens, toTarget, hat[1], hat[2], w, mainColor);
        AddLine3D(&batch, width, height, eye, lens, toTarget, origin, aim, std::max(1.1f, 1.3f * px),
                  SkColorSetARGB(0x90, 0xff, 0x7a, 0x9e));
        SkPoint dot;
        if (ProjectPoint3D(eye, lens, toTarget, origin, &dot) &&
            dot.fX >= -8.0f && dot.fX <= width + 8.0f && dot.fY >= -8.0f && dot.fY <= height + 8.0f) {
            batch.addDiamond(dot, std::max(3.5f, 4.0f * px), mainColor);
        }
    }
    batch.flush(canvas);
}

static const sk_sp<SkImage>& Checks() {
    static const sk_sp<SkImage> image = [] {
        SkBitmap two;
        two.allocN32Pixels(2, 2, true);
        two.eraseColor(SkColorSetRGB(0xe5, 0xe5, 0xe5));
        for (int i = 0; i < 2; i++) two.erase(SkColorSetRGB(0xcc, 0xcc, 0xcc), SkIRect::MakeXYWH(i, i, 1, 1));
        two.setImmutable();
        return two.asImage();
    }();
    return image;
}

void RenderPreview(SkCanvas* canvas, int width, int height, const Scene& scene, double timeMs,
    float scale, float dx, float dy, uint32_t background, int64_t selectedId, int handles,
    const PreviewOptions& view, bool camera, const MediaPictures& pictures, const LayerEffects& effects) {
    SetCameraView(camera);
    Scene soloed;
    const Scene* shown = &scene;
    if (view.solo != 0 && !view.ids.empty()) {
        soloed = scene;
        for (Layer& l : soloed.layers) {
            if (l.kind == "camera" || l.kind == "light") continue;
            const bool picked = std::find(view.ids.begin(), view.ids.end(), l.id) != view.ids.end();
            if (view.solo == 1 && !picked) l.hidden = true;
            if (view.solo == 2 && picked) l.opacity = Anim{{0.5f}};
        }
        shown = &soloed;
    }

        const float px = view.refPx > 0 ? view.refPx : width / 1080.0f;
        SkM44 spaceEye, spaceLens;
        const bool space3d = SpaceViewMatrices(scene.width, scene.height, &spaceEye, &spaceLens);
        canvas->clear(space3d ? SkColorSetRGB(0x16, 0x18, 0x20) : background);
        const SkMatrix toTarget = SkMatrix::Translate(dx, dy).preScale(scale, scale);
        const LayerEffects& fx = effects;
        if (space3d) {
            canvas->save();
            canvas->clipRect(SkRect::MakeIWH(width, height), false);
            Draw3DSpaceGrid(canvas, width, height, scene, spaceEye, spaceLens, toTarget, px);
            canvas->save();
            canvas->translate(dx, dy);
            canvas->scale(scale, scale);
            SetLayerEffects(&fx, shown, true);
            DrawLayerList(canvas, *shown, shown->layers, timeMs, pictures);
            SetLayerEffects(nullptr, nullptr);
            canvas->restore();
            Draw3DCameraFrustums(canvas, width, height, scene, timeMs, selectedId, spaceEye, spaceLens, toTarget, px);
            canvas->restore();
        } else {
        const bool world = !camera && ActiveCamera(scene.layers, timeMs) != nullptr;
        auto drawScene = [&](SkCanvas* target, const LayerEffects* fx) {
            if (world) DrawWorld(target, *shown, timeMs, pictures, fx);
            else DrawScene(target, *shown, timeMs, pictures, fx);
        };
        const int divisor = std::max(view.pixelDivisor, 1);
        const int bufferW = (int)lroundf(width / scale / divisor), bufferH = (int)lroundf(height / scale / divisor);
        const bool pixelArt = view.pixels && bufferW > 0 && bufferH > 0 && (bufferW < width || bufferH < height);
        if ((scene.bgColor >> 24) != 0xff) {
            const SkRect area = world ? SkRect::MakeIWH(width, height) : SkRect::MakeXYWH(dx, dy, scene.width * scale, scene.height * scale);
            SkRect covered = area;
            if (pixelArt && !world) {
                const float kx = (float)bufferW / width, ky = (float)bufferH / height;
                const float bx = roundf(dx * kx), by = roundf(dy * ky);
                covered = SkRect::MakeLTRB(bx / kx, by / ky, (bx + floorf(scene.width * scale * kx)) / kx, (by + floorf(scene.height * scale * ky)) / ky);
            }
            const float cell = 25.0f * px;
            const SkMatrix cells = SkMatrix::Translate(area.left(), area.bottom()).preScale(cell, cell);
            SkPaint checks;
            checks.setShader(Checks()->makeShader(SkTileMode::kRepeat, SkTileMode::kRepeat, SkSamplingOptions(SkFilterMode::kNearest), cells));
            canvas->save();
            canvas->clipRect(SkRect::Make(covered.roundIn()), false);
            canvas->drawPaint(checks);
            canvas->restore();
        }
        sk_sp<SkSurface> buffer;
        if (pixelArt) {
            buffer = canvas->makeSurface(canvas->imageInfo().makeWH(bufferW, bufferH));
        }
        if (buffer) {
            const float kx = (float)bufferW / width, ky = (float)bufferH / height;
            SkCanvas* small = buffer->getCanvas();
            small->clear(SK_ColorTRANSPARENT);
            small->translate(roundf(dx * kx), roundf(dy * ky));
            small->scale(scale * kx, scale * ky);
            drawScene(small, &fx);
            canvas->drawImageRect(buffer->makeImageSnapshot(), SkRect::MakeWH((float)width, (float)height),
                                  SkSamplingOptions(SkFilterMode::kNearest));
        } else {
            canvas->save();
            canvas->translate(dx, dy);
            canvas->scale(scale, scale);
            drawScene(canvas, &fx);
            canvas->restore();
        }
        if (view.gridSpacing > 0) DrawGrid(canvas, canvas->getBaseLayerSize(), scene, scale, dx, dy, view.gridSpacing);
        DrawCameraFrames(canvas, scene, timeMs, camera, selectedId, toTarget, px);
        }
        float xy[8];
        const Layer* selected = selectedId != 0 ? scene.layer(selectedId) : nullptr;
        if (selected && selected->kind == "camera") selected = nullptr;
        if (selected && handles == -2) {
            if (selected->activeAt(timeMs)) {
                DrawMotionPath(canvas, scene, *selected, timeMs, scene.fps, SkMatrix::Translate(dx, dy).preScale(scale, scale), px);
            }
        } else if (selected && handles >= kPointEdit) {
            if (selected->activeAt(timeMs)) {
                const SkMatrix toTarget = SkMatrix::Translate(dx, dy).preScale(scale, scale).preConcat(WorldMatrix(scene, *selected, timeMs));
                DrawPointEdit(canvas, *selected, toTarget, px, handles, selected->localTime(timeMs));
            }
        } else if (selected && PreviewQuad(scene, selectedId, timeMs, xy, &effects)) {
            SkPoint q[4];
            for (int i = 0; i < 4; i++) q[i] = {xy[2 * i] * scale + dx, xy[2 * i + 1] * scale + dy};
            DrawSelection(canvas, q, handles, px);
        }
        DrawSnapGuides(canvas, canvas->getBaseLayerSize(), view.guides, scale, dx, dy, px);
}

MediaPictures ShownPreview::watch(MediaPictures pictures) {
    fKnown = false;
    fUsed.clear();
    return [this, pictures = std::move(pictures)](const std::string& uri, int64_t layer) {
        auto picture = pictures(uri, layer);
        const uint32_t id = picture ? picture->uniqueID() : 0;
        if (std::none_of(fUsed.begin(), fUsed.end(), [&](const Used& u) { return u.layer == layer && u.uri == uri; })) fUsed.push_back({uri, layer, id});
        return picture;
    };
}

void ShownPreview::drawn(PreviewShot shot, double timeMs) {
    fShot = std::move(shot);
    fTimeMs = timeMs;
    fKnown = true;
}

bool ShownPreview::still(const PreviewShot& shot, const Scene& scene, double timeMs, const MediaPictures& pictures, const LayerEffects& effects) const {
    if (!fKnown || shot.handles == -2 || shot.handles >= kPointEdit || !(shot == fShot)) return false;
    for (const Used& used : fUsed) {
        const auto picture = pictures(used.uri, used.layer);
        if ((picture ? picture->uniqueID() : 0) != used.picture) return false;
    }
    return StillPicture(scene, fTimeMs, timeMs, shot.selected, effects);
}
}
