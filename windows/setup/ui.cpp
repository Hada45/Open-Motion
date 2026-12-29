#include "ui.h"

#include <d2d1.h>
#include <dwmapi.h>
#include <dwrite.h>
#include <shobjidl.h>
#include <wincodec.h>
#include <windowsx.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cwchar>

namespace am {
namespace {

constexpr float kWidth = 560.f;
constexpr float kHeight = 360.f;
constexpr float kPad = 40.f;
constexpr UINT_PTR kTimer = 1;
constexpr wchar_t kClass[] = L"OpenMotionSetupWindow";

D2D1_COLOR_F Color(uint32_t rgb, float a = 1.f) {
    return D2D1::ColorF((float)((rgb >> 16) & 255) / 255.f, (float)((rgb >> 8) & 255) / 255.f, (float)(rgb & 255) / 255.f, a);
}

template <class T>
void Drop(T*& p) {
    if (p) {
        p->Release();
        p = nullptr;
    }
}

bool Inside(const D2D1_RECT_F& r, float x, float y) { return x >= r.left && x < r.right && y >= r.top && y < r.bottom; }

std::wstring Family(IDWriteFactory* f) {
    IDWriteFontCollection* c = nullptr;
    std::wstring name = L"Segoe UI";
    if (SUCCEEDED(f->GetSystemFontCollection(&c))) {
        UINT32 i = 0;
        BOOL found = FALSE;
        if (SUCCEEDED(c->FindFamilyName(L"Segoe UI Variable Display", &i, &found)) && found) name = L"Segoe UI Variable Display";
        c->Release();
    }
    return name;
}

void DarkMenus() {
    HMODULE ux = LoadLibraryExW(L"uxtheme.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
    if (!ux) return;
    using Mode = int(WINAPI*)(int);
    if (Mode set = reinterpret_cast<Mode>(reinterpret_cast<void*>(GetProcAddress(ux, MAKEINTRESOURCEA(135))))) set(2);
}

class Window {
public:
    explicit Window(Shared& s) : s_(s) {}
    ~Window() {
        Drop(logoBrush_);
        Drop(logoBmp_);
        Drop(taskbar_);
        Drop(glow_);
        Drop(fill_);
        Drop(sheenBrush_);
        Drop(brush_);
        Drop(target_);
        Drop(round_);
        Drop(titleFont_);
        Drop(versionFont_);
        Drop(headlineFont_);
        Drop(detailFont_);
        Drop(buttonFont_);
        Drop(percentFont_);
        Drop(fieldFont_);
        Drop(pathFont_);
        Drop(smallFont_);
        Drop(endFont_);
        Drop(write_);
        Drop(factory_);
    }

    int Run(HINSTANCE instance) {
        instance_ = instance;
        if (!Resources()) return 1;
        DarkMenus();
        WNDCLASSEXW wc{sizeof wc};
        wc.style = CS_HREDRAW | CS_VREDRAW;
        wc.lpfnWndProc = Proc;
        wc.hInstance = instance;
        wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
        wc.hIcon = LoadIconW(instance, MAKEINTRESOURCEW(1));
        wc.hIconSm = (HICON)LoadImageW(instance, MAKEINTRESOURCEW(1), IMAGE_ICON, GetSystemMetrics(SM_CXSMICON), GetSystemMetrics(SM_CYSMICON), 0);
        wc.lpszClassName = kClass;
        RegisterClassExW(&wc);
        taskbarCreated_ = RegisterWindowMessageW(L"TaskbarButtonCreated");
        CreateWindowExW(WS_EX_APPWINDOW, kClass, s_.title.c_str(), WS_POPUP | WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX | WS_THICKFRAME, CW_USEDEFAULT,
                        CW_USEDEFAULT, (int)kWidth, (int)kHeight, nullptr, nullptr, instance, this);
        if (!hwnd_) return 1;
        BOOL dark = TRUE;
        DwmSetWindowAttribute(hwnd_, 20, &dark, sizeof dark);
        int corner = 2;
        DwmSetWindowAttribute(hwnd_, 33, &corner, sizeof corner);
        COLORREF border = RGB(0x24, 0x2B, 0x3E);
        DwmSetWindowAttribute(hwnd_, 34, &border, sizeof border);
        dpi_ = GetDpiForWindow(hwnd_);
        SetWindowPos(hwnd_, nullptr, 0, 0, 0, 0, SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
        Place();
        last_ = std::chrono::steady_clock::now();
        screen_ = s_.Current(&serial_);
        shownAt_ = GetTickCount64();
        ShowWindow(hwnd_, SW_SHOW);
        SetForegroundWindow(hwnd_);
        SetTimer(hwnd_, kTimer, 15, nullptr);
        MSG msg;
        while (GetMessageW(&msg, nullptr, 0, 0) > 0) {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        return 0;
    }

private:
    static LRESULT CALLBACK Proc(HWND h, UINT m, WPARAM w, LPARAM l) {
        Window* self = reinterpret_cast<Window*>(GetWindowLongPtrW(h, GWLP_USERDATA));
        if (m == WM_NCCREATE) {
            self = static_cast<Window*>(reinterpret_cast<CREATESTRUCTW*>(l)->lpCreateParams);
            SetWindowLongPtrW(h, GWLP_USERDATA, (LONG_PTR)self);
            self->hwnd_ = h;
            self->s_.window = h;
        }
        return self ? self->Handle(m, w, l) : DefWindowProcW(h, m, w, l);
    }

    LRESULT Handle(UINT m, WPARAM w, LPARAM l) {
        switch (m) {
        case WM_NCCALCSIZE:
            return 0;
        case WM_NCACTIVATE:
            return DefWindowProcW(hwnd_, m, w, -1);
        case WM_NCHITTEST: {
            POINT p{GET_X_LPARAM(l), GET_Y_LPARAM(l)};
            ScreenToClient(hwnd_, &p);
            RECT rc;
            GetClientRect(hwnd_, &rc);
            if (p.x < 0 || p.y < 0 || p.x >= rc.right || p.y >= rc.bottom) return HTNOWHERE;
            return Hit(Dip(p.x), Dip(p.y)) ? HTCLIENT : HTCAPTION;
        }
        case WM_SIZE:
            if (target_) target_->Resize(D2D1::SizeU(LOWORD(l), HIWORD(l)));
            return 0;
        case WM_DPICHANGED: {
            dpi_ = HIWORD(w);
            const RECT* r = reinterpret_cast<const RECT*>(l);
            SetWindowPos(hwnd_, nullptr, r->left, r->top, r->right - r->left, r->bottom - r->top, SWP_NOZORDER | SWP_NOACTIVATE);
            if (target_) target_->SetDpi((float)dpi_, (float)dpi_);
            return 0;
        }
        case WM_TIMER:
            Tick();
            return 0;
        case WM_PAINT: {
            PAINTSTRUCT ps;
            BeginPaint(hwnd_, &ps);
            Paint();
            EndPaint(hwnd_, &ps);
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;
        case WM_MOUSEMOVE: {
            hover_ = Hit(Dip(GET_X_LPARAM(l)), Dip(GET_Y_LPARAM(l)));
            TRACKMOUSEEVENT t{sizeof t, TME_LEAVE, hwnd_, 0};
            TrackMouseEvent(&t);
            SetCursor(LoadCursorW(nullptr, hover_ > 1 && hover_ < 6 ? IDC_HAND : IDC_ARROW));
            return 0;
        }
        case WM_SETCURSOR:
            if (LOWORD(l) == HTCLIENT) {
                SetCursor(LoadCursorW(nullptr, hover_ > 1 && hover_ < 6 ? IDC_HAND : IDC_ARROW));
                return TRUE;
            }
            break;
        case WM_MOUSELEAVE:
            hover_ = 0;
            return 0;
        case WM_LBUTTONDOWN:
            pressed_ = Hit(Dip(GET_X_LPARAM(l)), Dip(GET_Y_LPARAM(l)));
            if (pressed_) SetCapture(hwnd_);
            return 0;
        case WM_LBUTTONUP: {
            int hit = Hit(Dip(GET_X_LPARAM(l)), Dip(GET_Y_LPARAM(l)));
            ReleaseCapture();
            if (hit && hit == pressed_) Press(hit);
            pressed_ = 0;
            return 0;
        }
        case WM_KEYDOWN:
            if (w == VK_RETURN && !screen_.primary.empty()) Press(2);
            if (w == VK_ESCAPE) Press(1);
            if ((w == VK_SPACE || w == VK_F4) && screen_.kind != Kind::Plain) Press(4);
            return 0;
        case WM_CLOSE:
            Press(1);
            return 0;
        case WM_DESTROY:
            KillTimer(hwnd_, kTimer);
            PostQuitMessage(0);
            return 0;
        default:
            if (m == taskbarCreated_ && !taskbar_) CoCreateInstance(CLSID_TaskbarList, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&taskbar_));
            break;
        }
        return DefWindowProcW(hwnd_, m, w, l);
    }

    float Dip(int px) const { return (float)px * 96.f / (float)dpi_; }

    void Place() {
        POINT p;
        GetCursorPos(&p);
        MONITORINFO mi{sizeof mi};
        GetMonitorInfoW(MonitorFromPoint(p, MONITOR_DEFAULTTOPRIMARY), &mi);
        int w = MulDiv((int)kWidth, (int)dpi_, 96), h = MulDiv((int)kHeight, (int)dpi_, 96);
        const RECT& r = mi.rcWork;
        SetWindowPos(hwnd_, nullptr, r.left + (r.right - r.left - w) / 2, r.top + (r.bottom - r.top - h) / 2, w, h, SWP_NOZORDER | SWP_NOACTIVATE);
    }

    int Hit(float x, float y) const {
        if (screen_.closable && Inside(close_, x, y)) return 1;
        if (!screen_.primary.empty() && Inside(primary_, x, y)) return screen_.primaryOff ? 6 : 2;
        if (!screen_.secondary.empty() && Inside(secondary_, x, y)) return 3;
        if (screen_.kind != Kind::Plain && Inside(field_, x, y)) return 4;
        if (screen_.kind == Kind::Folder && Inside(browse_, x, y)) return 5;
        return 0;
    }

    void Press(int id) {
        if (id != 1 && GetTickCount64() - shownAt_ < 300) return;
        if (id == 1 && screen_.closable) s_.RequestClose();
        if (id == 2 && !screen_.primary.empty() && !screen_.primaryOff) s_.Choose(1, serial_);
        if (id == 3 && !screen_.secondary.empty()) s_.Choose(2, serial_);
        if (id == 4 && screen_.kind == Kind::Language) LanguageMenu();
        if ((id == 4 || id == 5) && screen_.kind == Kind::Folder) s_.Choose(4, serial_);
    }

    void LanguageMenu() {
        HMENU menu = CreatePopupMenu();
        if (!menu) return;
        const uint64_t serial = serial_;
        for (int i = 0; i < kLanguageCount; ++i) AppendMenuW(menu, MF_STRING | (i == lang_ ? MF_CHECKED : 0), (UINT_PTR)i + 1, kLanguages[i].name);
        POINT p{(LONG)std::lround((rtl_ ? field_.right : field_.left) * (float)dpi_ / 96.f), (LONG)std::lround(field_.bottom * (float)dpi_ / 96.f)};
        ClientToScreen(hwnd_, &p);
        const UINT flags = TPM_RETURNCMD | TPM_NONOTIFY | TPM_TOPALIGN | (rtl_ ? TPM_RIGHTALIGN | TPM_LAYOUTRTL : TPM_LEFTALIGN);
        const int pick = (int)TrackPopupMenuEx(menu, flags, p.x, p.y, hwnd_, nullptr);
        DestroyMenu(menu);
        if (pick > 0) s_.Choose(100 + pick - 1, serial);
    }

    D2D1_RECT_F M(float l, float t, float r, float b) const { return rtl_ ? D2D1::RectF(kWidth - r, t, kWidth - l, b) : D2D1::RectF(l, t, r, b); }

    float Measure(const std::wstring& t) {
        IDWriteTextLayout* l = nullptr;
        float w = 0;
        if (!t.empty() && buttonFont_ && SUCCEEDED(write_->CreateTextLayout(t.c_str(), (UINT32)t.size(), buttonFont_, 1000.f, 40.f, &l))) {
            DWRITE_TEXT_METRICS m{};
            if (SUCCEEDED(l->GetMetrics(&m))) w = m.widthIncludingTrailingWhitespace;
            l->Release();
        }
        return std::ceil(w);
    }

    void Layout() {
        const float top = kHeight - 70.f, bottom = kHeight - 32.f;
        const float pw = std::max(132.f, Measure(screen_.primary) + 36.f), sw = std::max(112.f, Measure(screen_.secondary) + 36.f);
        const float pl = kWidth - kPad - pw, bw = std::max(100.f, Measure(screen_.browse) + 32.f);
        close_ = M(kWidth - 46.f, 10.f, kWidth - 12.f, 44.f);
        primary_ = M(pl, top, kWidth - kPad, bottom);
        secondary_ = M(pl - 12.f - sw, top, pl - 12.f, bottom);
        field_ = screen_.kind == Kind::Language ? M(kPad, 190.f, kPad + 280.f, 226.f) : M(kPad, 188.f, kWidth - kPad - bw - 12.f, 224.f);
        browse_ = M(kWidth - kPad - bw, 188.f, kWidth - kPad, 224.f);
    }

    void Fonts() {
        for (IDWriteTextFormat** f : {&titleFont_, &versionFont_, &headlineFont_, &detailFont_, &buttonFont_, &percentFont_, &fieldFont_, &pathFont_, &smallFont_, &endFont_}) Drop(*f);
        const std::wstring family = Family(write_);
        auto font = [&](IDWriteTextFormat** out, float size, DWRITE_FONT_WEIGHT weight, DWRITE_TEXT_ALIGNMENT align, bool ltr = false) {
            write_->CreateTextFormat(family.c_str(), nullptr, weight, DWRITE_FONT_STYLE_NORMAL, DWRITE_FONT_STRETCH_NORMAL, size, Lang().tag, out);
            if (!*out) return;
            (*out)->SetTextAlignment(align);
            (*out)->SetReadingDirection(rtl_ && !ltr ? DWRITE_READING_DIRECTION_RIGHT_TO_LEFT : DWRITE_READING_DIRECTION_LEFT_TO_RIGHT);
        };
        font(&titleFont_, 26.f, DWRITE_FONT_WEIGHT_SEMI_BOLD, DWRITE_TEXT_ALIGNMENT_LEADING);
        font(&versionFont_, 13.5f, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_TEXT_ALIGNMENT_LEADING);
        font(&headlineFont_, 20.f, DWRITE_FONT_WEIGHT_SEMI_BOLD, DWRITE_TEXT_ALIGNMENT_LEADING);
        font(&detailFont_, 14.f, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_TEXT_ALIGNMENT_LEADING);
        font(&buttonFont_, 14.f, DWRITE_FONT_WEIGHT_SEMI_BOLD, DWRITE_TEXT_ALIGNMENT_CENTER);
        font(&percentFont_, 20.f, DWRITE_FONT_WEIGHT_SEMI_BOLD, DWRITE_TEXT_ALIGNMENT_TRAILING);
        font(&fieldFont_, 14.f, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_TEXT_ALIGNMENT_LEADING);
        font(&pathFont_, 13.f, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_TEXT_ALIGNMENT_LEADING, true);
        font(&smallFont_, 13.f, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_TEXT_ALIGNMENT_LEADING);
        font(&endFont_, 14.f, DWRITE_FONT_WEIGHT_NORMAL, DWRITE_TEXT_ALIGNMENT_TRAILING);
        for (IDWriteTextFormat* f : {buttonFont_, fieldFont_, pathFont_})
            if (f) f->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
        const DWRITE_TRIMMING trim{DWRITE_TRIMMING_GRANULARITY_CHARACTER, 0, 0};
        for (IDWriteTextFormat* f : {headlineFont_, fieldFont_, pathFont_, endFont_}) {
            IDWriteInlineObject* dots = nullptr;
            if (!f || FAILED(write_->CreateEllipsisTrimmingSign(f, &dots))) continue;
            f->SetWordWrapping(DWRITE_WORD_WRAPPING_NO_WRAP);
            f->SetTrimming(&trim, dots);
            dots->Release();
        }
    }

    bool Resources() {
        if (FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &factory_))) return false;
        if (FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), reinterpret_cast<IUnknown**>(&write_)))) return false;
        lang_ = g_lang;
        rtl_ = Lang().rtl;
        Fonts();
        D2D1_STROKE_STYLE_PROPERTIES sp = D2D1::StrokeStyleProperties(D2D1_CAP_STYLE_ROUND, D2D1_CAP_STYLE_ROUND, D2D1_CAP_STYLE_ROUND, D2D1_LINE_JOIN_ROUND);
        factory_->CreateStrokeStyle(sp, nullptr, 0, &round_);
        Layout();
        return titleFont_ && headlineFont_ && detailFont_;
    }

    bool Target() {
        RECT rc;
        GetClientRect(hwnd_, &rc);
        D2D1_RENDER_TARGET_PROPERTIES props = D2D1::RenderTargetProperties(D2D1_RENDER_TARGET_TYPE_DEFAULT,
                                                                           D2D1::PixelFormat(DXGI_FORMAT_B8G8R8A8_UNORM, D2D1_ALPHA_MODE_IGNORE), (float)dpi_, (float)dpi_);
        if (FAILED(factory_->CreateHwndRenderTarget(props, D2D1::HwndRenderTargetProperties(hwnd_, D2D1::SizeU((UINT32)rc.right, (UINT32)rc.bottom)), &target_)))
            return false;
        target_->SetTextAntialiasMode(D2D1_TEXT_ANTIALIAS_MODE_GRAYSCALE);
        target_->CreateSolidColorBrush(Color(0xFFFFFF), &brush_);
        auto stops = [&](std::initializer_list<D2D1_GRADIENT_STOP> list) {
            ID2D1GradientStopCollection* c = nullptr;
            target_->CreateGradientStopCollection(list.begin(), (UINT32)list.size(), &c);
            return c;
        };
        ID2D1GradientStopCollection* g = stops({{0.f, Color(0x38BDF8, 0.22f)}, {1.f, Color(0x38BDF8, 0.f)}});
        if (g) {
            target_->CreateRadialGradientBrush(D2D1::RadialGradientBrushProperties(D2D1::Point2F(90.f, 50.f), D2D1::Point2F(0, 0), 360.f, 260.f), g, &glow_);
            g->Release();
        }
        g = stops({{0.f, Color(0x38BDF8)}, {1.f, Color(0x6366F1)}});
        if (g) {
            target_->CreateLinearGradientBrush(D2D1::LinearGradientBrushProperties(D2D1::Point2F(kPad, 0), D2D1::Point2F(kWidth - kPad, 0)), g, &fill_);
            g->Release();
        }
        g = stops({{0.f, Color(0xFFFFFF, 0.f)}, {0.5f, Color(0xFFFFFF, 0.42f)}, {1.f, Color(0xFFFFFF, 0.f)}});
        if (g) {
            target_->CreateLinearGradientBrush(D2D1::LinearGradientBrushProperties(D2D1::Point2F(0, 0), D2D1::Point2F(90.f, 0)), g, &sheenBrush_);
            g->Release();
        }
        if (brush_ && glow_ && fill_ && sheenBrush_) {
            LoadLogoBitmap();
            return true;
        }
        Drop(logoBrush_);
        Drop(logoBmp_);
        Drop(glow_);
        Drop(fill_);
        Drop(sheenBrush_);
        Drop(brush_);
        Drop(target_);
        return false;
    }

    void LoadLogoBitmap() {
        Drop(logoBrush_);
        Drop(logoBmp_);
        if (!target_ || !instance_) return;

        IWICImagingFactory* wic = nullptr;
        HRESULT hr = CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&wic));
        if (FAILED(hr) || !wic) {
            SetupLog(L"setup logo: CoCreateInstance(WIC) failed hr=" + std::to_wstring((long)hr));
            return;
        }

        auto makeFromSource = [&](IWICBitmapSource* source) -> bool {
            IWICFormatConverter* conv = nullptr;
            HRESULT chr = wic->CreateFormatConverter(&conv);
            if (SUCCEEDED(chr)) chr = conv->Initialize(source, GUID_WICPixelFormat32bppPBGRA, WICBitmapDitherTypeNone, nullptr, 0.0, WICBitmapPaletteTypeCustom);
            if (SUCCEEDED(chr)) chr = target_->CreateBitmapFromWicBitmap(conv, nullptr, &logoBmp_);
            if (SUCCEEDED(chr) && logoBmp_) {
                chr = target_->CreateBitmapBrush(
                    logoBmp_,
                    D2D1::BitmapBrushProperties(D2D1_EXTEND_MODE_CLAMP, D2D1_EXTEND_MODE_CLAMP, D2D1_BITMAP_INTERPOLATION_MODE_LINEAR),
                    &logoBrush_);
            }
            if (FAILED(chr)) SetupLog(L"setup logo: bitmap/brush creation failed hr=" + std::to_wstring((long)chr));
            Drop(conv);
            return logoBmp_ != nullptr && logoBrush_ != nullptr;
        };

        // Primary: decode embedded PNG (RT_RCDATA ID 2)
        HRSRC res = FindResourceW(instance_, MAKEINTRESOURCEW(2), RT_RCDATA);
        if (!res) {
            SetupLog(L"setup logo: FindResourceW(2, RT_RCDATA) failed err=" + std::to_wstring(GetLastError()));
        } else {
            DWORD size = SizeofResource(instance_, res);
            HGLOBAL glob = LoadResource(instance_, res);
            void* data = glob ? LockResource(glob) : nullptr;
            if (data && size > 0) {
                IWICStream* stream = nullptr;
                IWICBitmapDecoder* decoder = nullptr;
                IWICBitmapFrameDecode* frame = nullptr;
                HRESULT phr = wic->CreateStream(&stream);
                if (SUCCEEDED(phr)) phr = stream->InitializeFromMemory(reinterpret_cast<BYTE*>(data), size);
                if (SUCCEEDED(phr)) phr = wic->CreateDecoderFromStream(stream, nullptr, WICDecodeMetadataCacheOnLoad, &decoder);
                if (SUCCEEDED(phr)) phr = decoder->GetFrame(0, &frame);
                if (SUCCEEDED(phr) && frame) makeFromSource(frame);
                else SetupLog(L"setup logo: WIC PNG decode failed hr=" + std::to_wstring((long)phr));
                Drop(frame);
                Drop(decoder);
                Drop(stream);
            } else {
                SetupLog(L"setup logo: RT_RCDATA ID 2 empty size=" + std::to_wstring(size));
            }
        }

        // Fallback: load embedded application icon (ICON ID 1)
        if (!logoBmp_ || !logoBrush_) {
            Drop(logoBrush_);
            Drop(logoBmp_);
            HICON icon = (HICON)LoadImageW(instance_, MAKEINTRESOURCEW(1), IMAGE_ICON, 256, 256, LR_DEFAULTCOLOR);
            if (!icon) icon = LoadIconW(instance_, MAKEINTRESOURCEW(1));
            if (icon) {
                IWICBitmap* iconBmp = nullptr;
                HRESULT ihr = wic->CreateBitmapFromHICON(icon, &iconBmp);
                if (SUCCEEDED(ihr) && iconBmp) makeFromSource(iconBmp);
                else SetupLog(L"setup logo: CreateBitmapFromHICON failed hr=" + std::to_wstring((long)ihr));
                Drop(iconBmp);
                DestroyIcon(icon);
            } else {
                SetupLog(L"setup logo: HICON fallback failed err=" + std::to_wstring(GetLastError()));
            }
        }

        Drop(wic);
    }

    void Tick() {
        auto now = std::chrono::steady_clock::now();
        double dt = std::min(0.1, std::chrono::duration<double>(now - last_).count());
        last_ = now;
        uint64_t serial = 0;
        screen_ = s_.Current(&serial);
        if (serial != serial_) {
            serial_ = serial;
            shownAt_ = GetTickCount64();
        }
        if (lang_ != g_lang.load()) {
            lang_ = g_lang;
            rtl_ = Lang().rtl;
            Fonts();
            laid_.clear();
        }
        const std::wstring laid = screen_.primary + L'\n' + screen_.secondary + L'\n' + screen_.browse + L'\n' + std::to_wstring((int)screen_.kind);
        if (laid != laid_) {
            laid_ = laid;
            Layout();
        }
        bool working = screen_.look == Look::Working;
        workingBlend_ += ((working ? 1.0 : 0.0) - workingBlend_) * std::min(1.0, dt * 6.0);
        if (workingBlend_ > 0.01) {
            pulse_ = std::fmod(pulse_ + dt * 3.0, 6.28318530718);
        } else {
            pulse_ = 0.0;
        }
        double want = screen_.look == Look::Done ? 1.0 : s_.Fraction();
        if (want + 0.25 < shown_) shown_ = want;
        shown_ += (want - shown_) * std::min(1.0, dt * 7.0);
        sheen_ = std::fmod(sheen_ + dt * 0.55, 1.5);
        if (taskbar_) {
            int state = screen_.look == Look::Failed ? 2 : (screen_.progress && working ? 1 : 0);
            int value = (int)(shown_ * 1000.0);
            if (state != barState_ || (state == 1 && value != barValue_)) {
                taskbar_->SetProgressState(hwnd_, state == 2 ? TBPF_ERROR : (state == 1 ? TBPF_NORMAL : TBPF_NOPROGRESS));
                if (state == 1) taskbar_->SetProgressValue(hwnd_, (ULONGLONG)value, 1000);
                barState_ = state;
                barValue_ = value;
            }
        }
        if (s_.Quitting()) {
            DestroyWindow(hwnd_);
            return;
        }
        InvalidateRect(hwnd_, nullptr, FALSE);
    }

    void Text(const std::wstring& t, IDWriteTextFormat* f, const D2D1_RECT_F& r, uint32_t rgb, float a = 1.f) {
        if (t.empty() || !f) return;
        brush_->SetColor(Color(rgb, a));
        target_->DrawTextW(t.c_str(), (UINT32)t.size(), f, r, brush_, D2D1_DRAW_TEXT_OPTIONS_CLIP);
    }

    void Logo(float x, float y, float size) {
        float wave = 0.5f - 0.5f * std::cos((float)pulse_);
        if (workingBlend_ > 0.01) {
            brush_->SetColor(Color(0x38BDF8, (float)workingBlend_ * (0.14f + 0.16f * wave)));
            target_->FillRoundedRectangle(D2D1::RoundedRect(D2D1::RectF(x - 3.f, y - 3.f, x + size + 3.f, y + size + 3.f), 17.f, 17.f), brush_);
        }
        D2D1_ROUNDED_RECT rr = D2D1::RoundedRect(D2D1::RectF(x, y, x + size, y + size), 14.f, 14.f);
        brush_->SetColor(Color(0x0B0D14));
        target_->FillRoundedRectangle(rr, brush_);
        if (logoBmp_ && logoBrush_) {
            D2D1_SIZE_F bs = logoBmp_->GetSize();
            if (bs.width > 0.f && bs.height > 0.f) {
                logoBrush_->SetTransform(D2D1::Matrix3x2F::Scale(size / bs.width, size / bs.height) * D2D1::Matrix3x2F::Translation(x, y));
                target_->FillRoundedRectangle(rr, logoBrush_);
            }
        }
        D2D1_ROUNDED_RECT border = D2D1::RoundedRect(D2D1::RectF(x + 0.75f, y + 0.75f, x + size - 0.75f, y + size - 0.75f), 13.5f, 13.5f);
        brush_->SetColor(Color(0x38BDF8, 0.25f + (float)workingBlend_ * (0.40f + 0.35f * wave)));
        target_->DrawRoundedRectangle(border, brush_, 1.5f);
    }

    void Button(const D2D1_RECT_F& r, const std::wstring& label, bool primary, int id, bool off = false) {
        bool hot = hover_ == id && !off;
        bool down = pressed_ == id && hot;
        uint32_t fill = primary ? (down ? 0x22A7E6 : (hot ? 0x56CBF9 : 0x38BDF8)) : (down ? 0x161A28 : (hot ? 0x283047 : 0x1E2334));
        brush_->SetColor(Color(fill, off ? 0.4f : 1.f));
        target_->FillRoundedRectangle(D2D1::RoundedRect(r, 8.f, 8.f), brush_);
        Text(label, buttonFont_, r, primary ? 0x061019 : 0xEEF2FA, off ? 0.45f : 1.f);
    }

    void Field(const std::wstring& text, IDWriteTextFormat* f, bool chevron) {
        brush_->SetColor(Color(0x131622));
        target_->FillRoundedRectangle(D2D1::RoundedRect(field_, 6.f, 6.f), brush_);
        brush_->SetColor(Color(hover_ == 4 ? 0x38BDF8 : 0x242B3E));
        D2D1_RECT_F edge = D2D1::RectF(field_.left + 0.5f, field_.top + 0.5f, field_.right - 0.5f, field_.bottom - 0.5f);
        target_->DrawRoundedRectangle(D2D1::RoundedRect(edge, 6.f, 6.f), brush_, 1.f);
        D2D1_RECT_F t = D2D1::RectF(field_.left + 12.f, field_.top, field_.right - 12.f, field_.bottom);
        if (chevron) (rtl_ ? t.left : t.right) += rtl_ ? 22.f : -22.f;
        Text(text, f, t, 0xEEF2FA);
        if (!chevron) return;
        const float cx = rtl_ ? field_.left + 18.f : field_.right - 18.f, cy = (field_.top + field_.bottom) / 2.f;
        brush_->SetColor(Color(0xA3A9B4));
        target_->DrawLine(D2D1::Point2F(cx - 5.f, cy - 2.5f), D2D1::Point2F(cx, cy + 2.5f), brush_, 1.5f, round_);
        target_->DrawLine(D2D1::Point2F(cx, cy + 2.5f), D2D1::Point2F(cx + 5.f, cy - 2.5f), brush_, 1.5f, round_);
    }

    void Meter() {
        const float w = kWidth - 2.f * kPad, used = (float)std::clamp(screen_.used, 0.0, 1.0) * w;
        const float need = std::min(w - used, std::max(6.f, (float)std::clamp(screen_.need, 0.0, 1.0) * w));
        brush_->SetColor(Color(0x1E2334));
        target_->FillRoundedRectangle(D2D1::RoundedRect(D2D1::RectF(kPad, 262.f, kWidth - kPad, 268.f), 3.f, 3.f), brush_);
        if (used > 1.f) {
            brush_->SetColor(Color(0x4A4F5B));
            target_->FillRoundedRectangle(D2D1::RoundedRect(M(kPad, 262.f, kPad + used, 268.f), 3.f, 3.f), brush_);
        }
        if (need > 0.f) {
            brush_->SetColor(Color(0x38BDF8));
            target_->FillRectangle(M(kPad + used, 262.f, kPad + used + need, 268.f), brush_);
        }
    }

    void Paint() {
        if (!target_ && !Target()) return;
        target_->BeginDraw();
        target_->SetTransform(D2D1::Matrix3x2F::Identity());
        target_->Clear(Color(0x0B0D14));
        if (glow_) {
            glow_->SetCenter(D2D1::Point2F(rtl_ ? kWidth - 90.f : 90.f, 50.f));
            target_->FillRectangle(D2D1::RectF(0, 0, kWidth, kHeight), glow_);
        }
        if (screen_.closable) {
            if (hover_ == 1) {
                brush_->SetColor(Color(0xFFFFFF, 0.08f));
                target_->FillRoundedRectangle(D2D1::RoundedRect(close_, 6.f, 6.f), brush_);
            }
            brush_->SetColor(Color(hover_ == 1 ? 0xFFFFFF : 0x8B919C));
            float cx = (close_.left + close_.right) / 2.f, cy = (close_.top + close_.bottom) / 2.f, d = 5.5f;
            target_->DrawLine(D2D1::Point2F(cx - d, cy - d), D2D1::Point2F(cx + d, cy + d), brush_, 1.4f, round_);
            target_->DrawLine(D2D1::Point2F(cx + d, cy - d), D2D1::Point2F(cx - d, cy + d), brush_, 1.4f, round_);
        }
        Logo(rtl_ ? kWidth - kPad - 60.f : kPad, 40.f, 60.f);
        Text(L"Open Motion", titleFont_, M(kPad + 78.f, 40.f, kWidth - 60.f, 76.f), 0xF4F4F5);
        Text(s_.version, versionFont_, M(kPad + 79.f, 76.f, kWidth - 60.f, 100.f), 0x8B919C);
        uint32_t headColor = screen_.look == Look::Failed ? 0xFF7B7B : 0xFFFFFF;
        bool bar = screen_.progress || screen_.look == Look::Done;
        float right = screen_.progress ? kWidth - kPad - 70.f : kWidth - kPad;
        Text(screen_.headline, headlineFont_, M(kPad, 150.f, right, 182.f), headColor);
        std::wstring detail = screen_.detail;
        if (detail.empty() && screen_.progress && s_.Total() > 0) detail = Say(Id::Progress, {{L"done", SizeText(s_.Done())}, {L"total", SizeText(s_.Total())}});
        if (screen_.kind == Kind::Plain) Text(detail, detailFont_, M(kPad, 184.f, kWidth - kPad, 236.f), 0xA3A9B4);
        if (screen_.kind == Kind::Language) {
            Field(screen_.field, fieldFont_, true);
            Text(screen_.hint, smallFont_, M(kPad, 236.f, kWidth - kPad, 256.f), 0x8B919C);
        }
        if (screen_.kind == Kind::Folder) {
            Field(screen_.field, pathFont_, false);
            Button(browse_, screen_.browse, false, 5);
            if (!screen_.error.empty()) {
                Text(screen_.error, smallFont_, M(kPad, 234.f, kWidth - kPad, 286.f), 0xFF7B7B);
            } else {
                Text(screen_.left, detailFont_, M(kPad, 234.f, kWidth / 2.f + 20.f, 254.f), 0xA3A9B4);
                Text(screen_.right, endFont_, M(kWidth / 2.f - 20.f, 234.f, kWidth - kPad, 254.f), 0xA3A9B4);
                if (screen_.used >= 0) Meter();
            }
        }
        if (screen_.progress) {
            wchar_t pct[16];
            swprintf_s(pct, L"%d%%", (int)std::lround(std::clamp(shown_, 0.0, 1.0) * 100.0));
            Text(pct, percentFont_, M(kWidth - kPad - 90.f, 150.f, kWidth - kPad, 182.f), 0xFFFFFF, 0.92f);
        }
        if (bar) {
            D2D1_RECT_F track = D2D1::RectF(kPad, 242.f, kWidth - kPad, 250.f);
            brush_->SetColor(Color(0x1E2334));
            target_->FillRoundedRectangle(D2D1::RoundedRect(track, 4.f, 4.f), brush_);
            float w = (float)std::clamp(shown_, 0.0, 1.0) * (track.right - track.left);
            if (w > 1.f) {
                D2D1_RECT_F fill = M(kPad, 242.f, kPad + std::max(w, 8.f), 250.f);
                fill_->SetStartPoint(D2D1::Point2F(rtl_ ? kWidth - kPad : kPad, 0));
                fill_->SetEndPoint(D2D1::Point2F(rtl_ ? kPad : kWidth - kPad, 0));
                target_->FillRoundedRectangle(D2D1::RoundedRect(fill, 4.f, 4.f), fill_);
                if (screen_.look == Look::Working) {
                    float x = track.left + (float)(sheen_ - 0.25) * (track.right - track.left);
                    if (rtl_) x = kWidth - x;
                    sheenBrush_->SetStartPoint(D2D1::Point2F(x - 45.f, 0));
                    sheenBrush_->SetEndPoint(D2D1::Point2F(x + 45.f, 0));
                    target_->PushAxisAlignedClip(fill, D2D1_ANTIALIAS_MODE_PER_PRIMITIVE);
                    target_->FillRectangle(fill, sheenBrush_);
                    target_->PopAxisAlignedClip();
                }
            }
        }
        if (!screen_.primary.empty()) Button(primary_, screen_.primary, true, 2, screen_.primaryOff);
        if (!screen_.secondary.empty()) Button(secondary_, screen_.secondary, false, 3);
        if (target_->EndDraw() == D2DERR_RECREATE_TARGET) {
            Drop(logoBrush_);
            Drop(logoBmp_);
            Drop(glow_);
            Drop(fill_);
            Drop(sheenBrush_);
            Drop(brush_);
            Drop(target_);
        }
    }

    Shared& s_;
    HINSTANCE instance_ = nullptr;
    HWND hwnd_ = nullptr;
    UINT dpi_ = 96;
    UINT taskbarCreated_ = 0;
    ID2D1Factory* factory_ = nullptr;
    IDWriteFactory* write_ = nullptr;
    ID2D1HwndRenderTarget* target_ = nullptr;
    ID2D1SolidColorBrush* brush_ = nullptr;
    ID2D1RadialGradientBrush* glow_ = nullptr;
    ID2D1LinearGradientBrush* fill_ = nullptr;
    ID2D1LinearGradientBrush* sheenBrush_ = nullptr;
    ID2D1Bitmap* logoBmp_ = nullptr;
    ID2D1BitmapBrush* logoBrush_ = nullptr;
    ID2D1StrokeStyle* round_ = nullptr;
    IDWriteTextFormat* titleFont_ = nullptr;
    IDWriteTextFormat* versionFont_ = nullptr;
    IDWriteTextFormat* headlineFont_ = nullptr;
    IDWriteTextFormat* detailFont_ = nullptr;
    IDWriteTextFormat* buttonFont_ = nullptr;
    IDWriteTextFormat* percentFont_ = nullptr;
    IDWriteTextFormat* fieldFont_ = nullptr;
    IDWriteTextFormat* pathFont_ = nullptr;
    IDWriteTextFormat* smallFont_ = nullptr;
    IDWriteTextFormat* endFont_ = nullptr;
    ITaskbarList3* taskbar_ = nullptr;
    std::chrono::steady_clock::time_point last_{};
    double pulse_ = 0, workingBlend_ = 0, sheen_ = 0, shown_ = 0;
    int hover_ = 0, pressed_ = 0, barState_ = -1, barValue_ = -1;
    D2D1_RECT_F close_{}, primary_{}, secondary_{}, field_{}, browse_{};
    std::wstring laid_;
    int lang_ = -1;
    bool rtl_ = false;
    Screen screen_;
    uint64_t serial_ = 0;
    ULONGLONG shownAt_ = 0;
};

}

int RunWindow(HINSTANCE instance, Shared& shared) {
    Window w(shared);
    return w.Run(instance);
}

}
