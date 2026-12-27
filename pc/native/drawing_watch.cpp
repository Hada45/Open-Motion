#include "drawing_watch.h"

thread_local DrawingState Drawing;

#ifdef _WIN32
#include <windows.h>
#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include "scene.h"

namespace {

std::wstring File;
std::atomic<int> Writes{0};
char Text[8192];

size_t Where(size_t at, DWORD64 address) {
    HMODULE module = nullptr;
    char path[MAX_PATH] = "";
    if (GetModuleHandleExA(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT, reinterpret_cast<LPCSTR>(address), &module)) GetModuleFileNameA(module, path, MAX_PATH);
    const char* name = std::strrchr(path, '\\');
    const int added = snprintf(Text + at, sizeof(Text) - at, "  %s+0x%llx\n", name ? name + 1 : module ? path : "?", (unsigned long long)(address - reinterpret_cast<DWORD64>(module)));
    return added > 0 ? std::min(at + size_t(added), sizeof(Text) - 1) : at;
}

LONG CALLBACK Seen(EXCEPTION_POINTERS* e) {
    if (!Drawing.step || File.empty()) return EXCEPTION_CONTINUE_SEARCH;
    const DWORD code = e->ExceptionRecord->ExceptionCode;
    if (code != EXCEPTION_ACCESS_VIOLATION && code != EXCEPTION_PRIV_INSTRUCTION && code != EXCEPTION_ILLEGAL_INSTRUCTION && code != EXCEPTION_IN_PAGE_ERROR && code != EXCEPTION_INT_DIVIDE_BY_ZERO && code != EXCEPTION_BREAKPOINT) return EXCEPTION_CONTINUE_SEARCH;
    if (Writes.fetch_add(1) >= 64) return EXCEPTION_CONTINUE_SEARCH;
    const DrawingState now = Drawing;
    Drawing.step = nullptr;
    int added = snprintf(Text, sizeof(Text), "pid=%lu\nWhile drawing: %s, picture %lld at %.0f ms, %dx%d, %zu MB kept on the graphics card\nCode: 0x%08lx\n", GetCurrentProcessId(), now.step, now.pictures, now.time, now.width, now.height, now.cached >> 20, code);
    size_t at = added > 0 ? size_t(added) : 0;
    if (now.layer) {
        added = snprintf(Text + at, 600, "Last layer: %s, effects:", now.layer->kind.c_str());
        at += added > 0 ? std::min(added, 599) : 0;
        for (const auto& effect : now.layer->effects) {
            if (at > 1600) break;
            added = snprintf(Text + at, 200, " %s", effect.id.c_str());
            at += added > 0 ? std::min(added, 199) : 0;
        }
        Text[at++] = '\n';
    }
    at += (size_t)std::max(snprintf(Text + at, sizeof(Text) - at, "Native calls:\n"), 0);
    CONTEXT frame = *e->ContextRecord;
    for (int depth = 0; depth < 48 && frame.Rip && at < sizeof(Text) - 400; ++depth) {
        at = Where(at, frame.Rip);
        DWORD64 base = 0, establisher = 0;
        void* data = nullptr;
        if (PRUNTIME_FUNCTION entry = RtlLookupFunctionEntry(frame.Rip, &base, nullptr)) {
            RtlVirtualUnwind(UNW_FLAG_NHANDLER, base, frame.Rip, entry, &frame, &data, &establisher, nullptr);
        } else {
            MEMORY_BASIC_INFORMATION page{};
            if (!VirtualQuery(reinterpret_cast<void*>(frame.Rsp), &page, sizeof page) || page.State != MEM_COMMIT || (page.Protect & (PAGE_NOACCESS | PAGE_GUARD))) break;
            frame.Rip = *reinterpret_cast<DWORD64*>(frame.Rsp);
            frame.Rsp += 8;
        }
    }
    const HANDLE file = CreateFileW(File.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (file != INVALID_HANDLE_VALUE) {
        DWORD done = 0;
        WriteFile(file, Text, DWORD(at), &done, nullptr);
        CloseHandle(file);
    }
    Drawing.step = now.step;
    return EXCEPTION_CONTINUE_SEARCH;
}

}

void WatchDrawing(const std::string& file) {
    static const void* handler = nullptr;
    File = std::filesystem::path(std::u8string(file.begin(), file.end())).wstring();
    if (!handler) handler = AddVectoredExceptionHandler(1, Seen);
}
#else
void WatchDrawing(const std::string&) {}
#endif
