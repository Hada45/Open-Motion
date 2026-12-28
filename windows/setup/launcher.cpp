#include "pack.h"

#include <shellapi.h>

#include <cstdio>
#include <cwchar>
#include <utility>
#include <vector>

namespace am {
namespace {

using LaunchFn = int (*)(int, char**, int, const char**, int, const char**, const char*, const char*, const char*, const char*, unsigned char, unsigned char,
                         unsigned char, int);

struct Config {
    std::vector<std::wstring> classpath;
    std::vector<std::wstring> options;
    std::wstring mainClass;
};

[[noreturn]] void Stop(const std::wstring& path, DWORD code) {
    std::wstring text = code == ERROR_FILE_NOT_FOUND || code == ERROR_PATH_NOT_FOUND
                            ? L"Open Motion Native could not start because " + path + L" is missing."
                            : L"Open Motion Native could not start because Windows could not open " + path + L": " + SystemMessage(code) + L".";
    text += L"\n\nIf Windows Security or another antivirus removed or blocked it, allow it in Windows Security > Protection history. Installing Open Motion Native "
            L"again repairs the app.";
    MessageBoxW(nullptr, text.c_str(), L"Open Motion Native", MB_OK | MB_ICONERROR | MB_SETFOREGROUND);
    ExitProcess(1);
}

void Need(const std::wstring& path) {
    HANDLE h = CreateFileW(path.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, OPEN_EXISTING, 0, nullptr);
    if (h == INVALID_HANDLE_VALUE) Stop(path, GetLastError());
    CloseHandle(h);
}

std::wstring ModulePath() {
    std::wstring path(MAX_PATH, L'\0');
    for (;;) {
        DWORD n = GetModuleFileNameW(nullptr, path.data(), (DWORD)path.size());
        if (n < path.size()) return path.substr(0, n);
        path.resize(path.size() * 2);
    }
}

std::string ReadAll(const std::wstring& path) {
    HANDLE h = CreateFileW(path.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, OPEN_EXISTING, 0, nullptr);
    if (h == INVALID_HANDLE_VALUE) Stop(path, GetLastError());
    LARGE_INTEGER size{};
    std::string data(GetFileSizeEx(h, &size) ? (size_t)size.QuadPart : 0, '\0');
    DWORD got = 0;
    if (!ReadFile(h, data.data(), (DWORD)data.size(), &got, nullptr)) Stop(path, GetLastError());
    CloseHandle(h);
    data.resize(got);
    return data;
}

Config Parse(const std::wstring& text, const std::wstring& app, const std::wstring& root) {
    const std::pair<std::wstring, std::wstring> macros[] = {{L"$APPDIR", app}, {L"$BINDIR", root}, {L"$ROOTDIR", root}};
    Config c;
    std::wstring section;
    for (size_t at = 0; at < text.size();) {
        size_t end = (std::min)(text.find(L'\n', at), text.size());
        std::wstring line = text.substr(at, end - at);
        at = end + 1;
        if (!line.empty() && line.back() == L'\r') line.pop_back();
        if (line.rfind(L'[', 0) == 0) section = line;
        size_t eq = line.find(L'=');
        if (eq == std::wstring::npos) continue;
        std::wstring key = line.substr(0, eq), value = line.substr(eq + 1);
        for (const auto& [macro, to] : macros)
            for (size_t p = 0; (p = value.find(macro, p)) != std::wstring::npos; p += to.size()) value.replace(p, macro.size(), to);
        if (section == L"[Application]" && key == L"app.classpath") c.classpath.push_back(value);
        if (section == L"[Application]" && key == L"app.mainclass") c.mainClass = value;
        if (section == L"[JavaOptions]" && key == L"java-options") c.options.push_back(value);
    }
    return c;
}

std::string Ansi(const std::wstring& w) {
    int n = WideCharToMultiByte(CP_ACP, 0, w.data(), (int)w.size(), nullptr, 0, nullptr, nullptr);
    std::string s((size_t)n, '\0');
    WideCharToMultiByte(CP_ACP, 0, w.data(), (int)w.size(), s.data(), n, nullptr, nullptr);
    return s;
}

bool Lossy(const std::wstring& s) {
    BOOL lossy = FALSE;
    return GetACP() != CP_UTF8 && WideCharToMultiByte(CP_ACP, WC_NO_BEST_FIT_CHARS, s.data(), (int)s.size(), nullptr, 0, nullptr, &lossy) && lossy;
}

std::wstring Hex(const std::wstring& w) {
    static const wchar_t digits[] = L"0123456789abcdef";
    std::wstring out;
    for (unsigned char c : Narrow(w)) {
        out += digits[c >> 4];
        out += digits[c & 15];
    }
    return out;
}

std::wstring Plain(const std::wstring& path) {
    if (!Lossy(path)) return path;
    std::wstring shorter(GetShortPathNameW(path.c_str(), nullptr, 0), L'\0');
    const DWORD n = shorter.empty() ? 0 : GetShortPathNameW(path.c_str(), shorter.data(), (DWORD)shorter.size());
    return n && n < shorter.size() ? shorter.substr(0, n) : path;
}

std::wstring Lower(std::wstring s) {
    CharLowerBuffW(s.data(), (DWORD)s.size());
    return s;
}

void AddToPath(const std::wstring& dir) {
    std::wstring path(GetEnvironmentVariableW(L"PATH", nullptr, 0), L'\0');
    path.resize(GetEnvironmentVariableW(L"PATH", path.data(), (DWORD)path.size()));
    if (Lower(L";" + path + L";").find(Lower(L";" + dir + L";")) != std::wstring::npos) return;
    path += L";" + dir;
    SetEnvironmentVariableW(L"PATH", path.c_str());
    if (HMODULE crt = GetModuleHandleW(L"ucrtbase.dll"))
        if (auto put = reinterpret_cast<int (*)(const wchar_t*, const wchar_t*)>(GetProcAddress(crt, "_wputenv_s"))) put(L"PATH", path.c_str());
}

bool Exists(const std::wstring& path) { return GetFileAttributesW(path.c_str()) != INVALID_FILE_ATTRIBUTES; }

bool Put(const std::wstring& path, const std::string& text) {
    HANDLE h = CreateFileW(path.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (h == INVALID_HANDLE_VALUE) return false;
    DWORD wrote = 0;
    const bool ok = WriteFile(h, text.data(), (DWORD)text.size(), &wrote, nullptr) && wrote == text.size();
    CloseHandle(h);
    if (!ok) DeleteFileW(path.c_str());
    return ok;
}

uint64_t Created(HANDLE process) {
    FILETIME created{}, exited{}, kernel{}, user{};
    if (!GetProcessTimes(process, &created, &exited, &kernel, &user)) return 0;
    return ((uint64_t)created.dwHighDateTime << 32) | created.dwLowDateTime;
}

bool Alive(DWORD pid, uint64_t created) {
    HANDLE h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid);
    if (!h) return GetLastError() == ERROR_ACCESS_DENIED;
    DWORD code = 0;
    const bool alive = created != 0 && Created(h) == created && GetExitCodeProcess(h, &code) && code == STILL_ACTIVE;
    CloseHandle(h);
    return alive;
}

std::wstring Hash(const std::wstring& s) {
    uint64_t h = 14695981039346656037ULL;
    for (wchar_t c : s) {
        h ^= (uint16_t)c;
        h *= 1099511628211ULL;
    }
    wchar_t text[17];
    swprintf(text, 17, L"%016llx", (unsigned long long)h);
    return text;
}

bool Remove(const std::wstring& path) {
    if (!Exists(path)) return true;
    SetFileAttributesW(path.c_str(), FILE_ATTRIBUTE_NORMAL);
    if (DeleteFileW(path.c_str())) return true;
    return MoveFileExW(path.c_str(), (path + L".bad").c_str(), MOVEFILE_REPLACE_EXISTING) != 0;
}

void GuardArchive(std::vector<std::wstring>& options, std::vector<std::wstring>& extra) {
    const std::wstring flag = L"-XX:SharedArchiveFile=";
    auto option = std::find_if(options.begin(), options.end(), [&](const std::wstring& o) { return o.rfind(flag, 0) == 0; });
    if (option == options.end()) return;
    std::wstring archive = option->substr(flag.size());
    std::replace(archive.begin(), archive.end(), L'/', L'\\');
    if (archive.rfind(L'\\') == std::wstring::npos) return;
    const std::wstring dir = archive.substr(0, archive.rfind(L'\\'));
    const std::wstring off = archive + L".off", strikes = archive + L".strikes";
    const auto drop = [&](const wchar_t* name) {
        options.erase(std::remove_if(options.begin(), options.end(), [&](const std::wstring& o) { return o.rfind(name, 0) == 0; }), options.end());
    };
    const auto dropArchive = [&] {
        drop(flag.c_str());
        drop(L"-XX:+AutoCreateSharedArchive");
        drop(L"-XX:+VerifySharedSpaces");
    };

    std::wstring key = archive;
    CharLowerBuffW(key.data(), (DWORD)key.size());
    HANDLE writer = CreateMutexW(nullptr, FALSE, (L"Local\\OpenMotionNative-cds-" + Hash(key)).c_str());
    const DWORD waited = writer ? WaitForSingleObject(writer, 0) : WAIT_FAILED;
    if (waited != WAIT_OBJECT_0 && waited != WAIT_ABANDONED) {
        if (writer) CloseHandle(writer);
        dropArchive();
        if (Exists(off)) options.push_back(L"-Xshare:off");
        return;
    }

    SetFileAttributesW((archive + L".bad").c_str(), FILE_ATTRIBUTE_NORMAL);
    DeleteFileW((archive + L".bad").c_str());
    WIN32_FILE_ATTRIBUTE_DATA info{};
    if (GetFileAttributesExW(archive.c_str(), GetFileExInfoStandard, &info) && info.nFileSizeHigh == 0 && info.nFileSizeLow == 0) Remove(archive);

    bool died = false;
    WIN32_FIND_DATAW found{};
    HANDLE search = FindFirstFileW((dir + L"\\start.*.pending").c_str(), &found);
    if (search != INVALID_HANDLE_VALUE) {
        do {
            if (found.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) continue;
            const std::wstring marker = dir + L"\\" + found.cFileName;
            HANDLE h = CreateFileW(marker.c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr, OPEN_EXISTING, 0, nullptr);
            if (h == INVALID_HANDLE_VALUE) continue;
            char text[64]{};
            DWORD got = 0;
            const bool read = ReadFile(h, text, sizeof(text) - 1, &got, nullptr);
            CloseHandle(h);
            unsigned long pid = 0;
            unsigned long long created = 0;
            if (!read || (sscanf_s(text, "%lu %llu", &pid, &created) == 2 && Alive(pid, created))) continue;
            SetFileAttributesW(marker.c_str(), FILE_ATTRIBUTE_NORMAL);
            DeleteFileW(marker.c_str());
            died = true;
        } while (FindNextFileW(search, &found));
        FindClose(search);
    }

    bool safe = Exists(off);
    if (died && !safe) {
        safe = true;
        if (Exists(strikes)) Put(off, "");
        else if (!Put(strikes, "") || !Remove(archive)) Put(off, "");
    }
    if (safe) {
        dropArchive();
        options.push_back(L"-Xshare:off");
        return;
    }
    const std::wstring marker = dir + L"\\start." + std::to_wstring(GetCurrentProcessId()) + L".pending";
    if (Put(marker, std::to_string(GetCurrentProcessId()) + " " + std::to_string(Created(GetCurrentProcess())))) extra.push_back(L"-Dam.startMarker=" + marker);
}

int Run() {
    AllowSetForegroundWindow(ASFW_ANY);
    const std::wstring path = ModulePath(), root = Plain(path.substr(0, path.rfind(L'\\'))), exe = root + path.substr(path.rfind(L'\\')), app = root + L"\\app", bin = root + L"\\runtime\\bin";
    std::wstring name = exe.substr(root.size() + 1);
    if (name.size() > 4 && _wcsicmp(name.c_str() + name.size() - 4, L".exe") == 0) name.resize(name.size() - 4);
    Config cfg = Parse(Widen(ReadAll(app + L"\\" + name + L".cfg")), app, root);
    if (cfg.mainClass.empty()) Stop(app + L"\\" + name + L".cfg", ERROR_BAD_FORMAT);
    for (const wchar_t* file : {L"\\bin\\jli.dll", L"\\bin\\java.dll", L"\\bin\\server\\jvm.dll", L"\\lib\\jvm.cfg", L"\\lib\\modules"}) Need(root + L"\\runtime" + file);
    for (const std::wstring& jar : cfg.classpath) Need(jar);

    AddToPath(app);
    SetDllDirectoryW(bin.c_str());
    const std::wstring jliPath = bin + L"\\jli.dll", jvmPath = bin + L"\\server\\jvm.dll";
    HMODULE jli = LoadLibraryW(jliPath.c_str());
    if (!jli) Stop(jliPath, GetLastError());
    auto launch = reinterpret_cast<LaunchFn>(GetProcAddress(jli, "JLI_Launch"));
    if (!launch) Stop(jliPath, GetLastError());
    if (!LoadLibraryW(jvmPath.c_str())) Stop(jvmPath, GetLastError());

    std::vector<std::wstring> args{exe};
    if (!cfg.classpath.empty()) {
        std::wstring joined;
        for (const std::wstring& jar : cfg.classpath) joined += (joined.empty() ? L"" : L";") + jar;
        args.insert(args.end(), {L"-classpath", joined});
    }
    std::vector<std::wstring> extra;
    GuardArchive(cfg.options, extra);
    args.insert(args.end(), cfg.options.begin(), cfg.options.end());
    args.insert(args.end(), extra.begin(), extra.end());
    std::vector<std::wstring> user;
    int count = 0;
    if (wchar_t** given = CommandLineToArgvW(GetCommandLineW(), &count)) {
        for (int i = (std::min)(count, 1); i < count; i++) user.push_back(Plain(given[i]));
        LocalFree(given);
    }
    for (size_t i = 0; i < user.size(); i++)
        if (Lossy(user[i])) args.push_back(L"-Dam.arg" + std::to_wstring(i) + L"=" + Hex(user[i]));
    args.push_back(L"-Djpackage.app-path=" + exe);
    if (!cfg.mainClass.empty()) args.push_back(cfg.mainClass);
    args.insert(args.end(), user.begin(), user.end());
    std::vector<std::string> narrow;
    for (const std::wstring& a : args) narrow.push_back(Ansi(a));
    std::vector<char*> argv;
    for (std::string& a : narrow) argv.push_back(a.data());
    argv.push_back(nullptr);
    return launch((int)narrow.size(), argv.data(), 0, nullptr, 0, nullptr, "", "", "java", "java", 0, 0, 1, 0);
}

}
}

int APIENTRY wWinMain(HINSTANCE, HINSTANCE, PWSTR, int) { return am::Run(); }
