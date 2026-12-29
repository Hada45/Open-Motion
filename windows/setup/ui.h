#pragma once

#include <windows.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <condition_variable>
#include <cstdint>
#include <cwchar>
#include <initializer_list>
#include <mutex>
#include <string>
#include <utility>

#include "strings.h"

namespace am {

enum class Look { Working, Done, Failed, Question };

enum class Kind { Plain, Language, Folder };

struct Screen {
    std::wstring headline;
    std::wstring detail;
    std::wstring primary;
    std::wstring secondary;
    std::wstring field;
    std::wstring browse;
    std::wstring hint;
    std::wstring left;
    std::wstring right;
    std::wstring error;
    double used = -1;
    double need = 0;
    Look look = Look::Working;
    Kind kind = Kind::Plain;
    bool progress = false;
    bool closable = true;
    bool primaryOff = false;
};

inline std::atomic<int> g_lang{0};

inline const Language& Lang() { return kLanguages[std::clamp(g_lang.load(), 0, kLanguageCount - 1)]; }

inline std::wstring Tr(Id id) {
    const wchar_t* t = Lang().text[(int)id];
    return t && *t ? t : kLanguages[0].text[(int)id];
}

inline std::wstring Iso(const std::wstring& v) { return L"\u2068" + v + L"\u2069"; }

inline std::wstring Ltr(const std::wstring& v) { return L"\u2066" + v + L"\u2069"; }

inline std::wstring Fill(std::wstring s, std::initializer_list<std::pair<const wchar_t*, std::wstring>> vars) {
    for (const auto& [name, value] : vars) {
        const std::wstring key = std::wstring(L"{") + name + L"}";
        for (size_t at = s.find(key); at != std::wstring::npos; at = s.find(key, at + value.size())) s.replace(at, key.size(), value);
    }
    return s;
}

inline std::wstring Say(Id id, std::initializer_list<std::pair<const wchar_t*, std::wstring>> vars = {}) { return Fill(Tr(id), vars); }

inline std::wstring SizeText(uint64_t bytes) {
    wchar_t t[32];
    const bool gb = bytes >= (1ull << 30);
    if (gb) swprintf_s(t, L"%.1f", (double)bytes / 1073741824.0);
    else swprintf_s(t, L"%.0f", std::max(1.0, std::ceil((double)bytes / 1048576.0)));
    std::wstring n = t;
    wchar_t dec[8] = {};
    if (gb && GetLocaleInfoEx(Lang().tag, LOCALE_SDECIMAL, dec, 8) > 1 && n.find(L'.') != std::wstring::npos) n.replace(n.find(L'.'), 1, dec);
    return Iso(Say(gb ? Id::Gb : Id::Mb, {{L"n", n}}));
}

void SetupLog(const std::wstring& line);

class Shared {
public:
    void Show(const Screen& s) {
        std::lock_guard<std::mutex> l(m_);
        screen_ = s;
        choice_ = 0;
        ++serial_;
    }
    Screen Current(uint64_t* serial = nullptr) {
        std::lock_guard<std::mutex> l(m_);
        if (serial) *serial = serial_;
        return screen_;
    }
    void Progress(uint64_t done, uint64_t total) {
        total_ = total;
        done_ = done;
    }
    uint64_t Done() const { return done_; }
    uint64_t Total() const { return total_; }
    double Fraction() const {
        uint64_t t = total_;
        return t ? (double)done_ / (double)t : 0.0;
    }
    void Choose(int c) {
        {
            std::lock_guard<std::mutex> l(m_);
            choice_ = c;
        }
        cv_.notify_all();
    }
    void Choose(int c, uint64_t serial) {
        {
            std::lock_guard<std::mutex> l(m_);
            if (serial != serial_) return;
            choice_ = c;
        }
        cv_.notify_all();
    }
    int WaitChoice() {
        std::unique_lock<std::mutex> l(m_);
        cv_.wait(l, [&] { return choice_ != 0 || headless_; });
        int c = choice_ ? choice_ : 2;
        choice_ = 0;
        return c;
    }
    void Headless() {
        {
            std::lock_guard<std::mutex> l(m_);
            headless_ = true;
        }
        cv_.notify_all();
    }
    void RequestClose() {
        close_ = true;
        Choose(3);
    }
    bool CloseRequested() const { return close_; }
    void Quit() { quit_ = true; }
    bool Quitting() const { return quit_; }

    std::wstring title;
    std::wstring version;
    std::atomic<HWND> window{nullptr};

private:
    std::mutex m_;
    std::condition_variable cv_;
    Screen screen_;
    int choice_ = 0;
    uint64_t serial_ = 0;
    bool headless_ = false;
    std::atomic<uint64_t> done_{0};
    std::atomic<uint64_t> total_{0};
    std::atomic<bool> close_{false};
    std::atomic<bool> quit_{false};
};

int RunWindow(HINSTANCE instance, Shared& shared);

}
