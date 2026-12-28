#include "config.h"
#include "pack.h"
#include "ui.h"

#include <compressapi.h>
#include <msi.h>
#include <restartmanager.h>
#include <shellapi.h>
#include <shlobj.h>
#include <shobjidl.h>
#include <tlhelp32.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <exception>
#include <functional>
#include <memory>
#include <mutex>
#include <set>
#include <thread>
#include <vector>

namespace am {
namespace {

enum class Mode { Install, Update, Uninstall };

struct Options {
    Mode mode = Mode::Install;
    std::wstring dir;
    std::wstring name = AM_DEFAULT_NAME;
    std::wstring result;
    std::wstring log;
    std::wstring payload;
    DWORD waitPid = 0;
    bool launch = true;
    bool quiet = false;
    bool probe = false;
};

struct Cancelled {};

struct Stop {
    std::string reason;
    std::wstring detail;
};

constexpr const char* kNoClose = "the app did not close";
constexpr const char* kInUse = "files were in use";
constexpr const char* kSpace = "not enough disk space";
constexpr const char* kPayload = "the update file was missing or damaged";
constexpr const char* kPlace = "the new version could not be put in place";
constexpr const char* kBlocked = "security software blocked or removed a file";

[[noreturn]] void StopWith(const char* reason, const std::wstring& detail) { throw Stop{reason, detail}; }

class Handle {
public:
    explicit Handle(HANDLE h = INVALID_HANDLE_VALUE) : h_(h) {}
    ~Handle() {
        if (Valid()) CloseHandle(h_);
    }
    Handle(const Handle&) = delete;
    Handle& operator=(const Handle&) = delete;
    HANDLE Get() const { return h_; }
    bool Valid() const { return h_ && h_ != INVALID_HANDLE_VALUE; }
    void Close() {
        if (Valid()) CloseHandle(h_);
        h_ = INVALID_HANDLE_VALUE;
    }

private:
    HANDLE h_;
};

struct Payload {
    std::wstring path;
    uint64_t base = 0;
    uint64_t size = 0;
    uint8_t sha[32]{};
    Header header{};
    std::wstring version;
    std::vector<FileEntry> files;
    std::vector<std::wstring> paths;
    std::vector<ChunkEntry> chunks;
};

std::wstring g_log;
std::mutex g_logLock;

void Log(const std::wstring& line) {
    if (g_log.empty()) return;
    std::lock_guard<std::mutex> l(g_logLock);
    SYSTEMTIME t;
    GetLocalTime(&t);
    wchar_t stamp[32];
    swprintf_s(stamp, L"%02u:%02u:%02u.%03u ", t.wHour, t.wMinute, t.wSecond, t.wMilliseconds);
    std::string text = Narrow(stamp + line) + "\r\n";
    HANDLE h = CreateFileW(g_log.c_str(), FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (h == INVALID_HANDLE_VALUE) return;
    DWORD n = 0;
    WriteFile(h, text.data(), (DWORD)text.size(), &n, nullptr);
    CloseHandle(h);
}

std::wstring Known(REFKNOWNFOLDERID id) {
    PWSTR p = nullptr;
    std::wstring s;
    if (SUCCEEDED(SHGetKnownFolderPath(id, KF_FLAG_CREATE, nullptr, &p))) s = p;
    CoTaskMemFree(p);
    return s;
}

std::wstring Join(const std::wstring& a, const std::wstring& b) { return a.empty() || a.back() == L'\\' ? a + b : a + L"\\" + b; }

std::wstring Full(const std::wstring& p) {
    std::wstring buf(32768, L'\0');
    DWORD n = GetFullPathNameW(p.c_str(), (DWORD)buf.size(), buf.data(), nullptr);
    std::wstring s = n && n < buf.size() ? buf.substr(0, n) : p;
    while (s.size() > 3 && (s.back() == L'\\' || s.back() == L'/')) s.pop_back();
    return s;
}

std::wstring Long(const std::wstring& p) {
    if (p.rfind(L"\\\\?\\", 0) == 0) return p;
    return p.rfind(L"\\\\", 0) == 0 ? L"\\\\?\\UNC\\" + p.substr(2) : L"\\\\?\\" + p;
}

bool Exists(const std::wstring& p) { return GetFileAttributesW(Long(p).c_str()) != INVALID_FILE_ATTRIBUTES; }

std::wstring Quote(const std::wstring& s) { return L"\"" + s + L"\""; }

std::wstring SelfPath() {
    std::wstring s(32768, L'\0');
    DWORD n = GetModuleFileNameW(nullptr, s.data(), (DWORD)s.size());
    s.resize(n);
    return s;
}

std::wstring Parent(const std::wstring& p) {
    size_t k = p.find_last_of(L'\\');
    return k == std::wstring::npos ? p : p.substr(0, k);
}

std::wstring KeyName(const std::wstring& name) {
    std::wstring k;
    for (wchar_t c : name)
        if (iswalnum(c)) k += c;
    return k.empty() ? L"OpenMotionNative" : k;
}

std::wstring UninstallKey(const Options& o) { return L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\" + KeyName(o.name); }

bool StartsWithFolder(const std::wstring& path, const std::wstring& folder) {
    std::wstring prefix = folder + L"\\";
    return path.size() > prefix.size() && CompareStringOrdinal(path.c_str(), (int)prefix.size(), prefix.c_str(), (int)prefix.size(), TRUE) == CSTR_EQUAL;
}

std::wstring ReadString(HKEY base, const wchar_t* sub, const wchar_t* value) {
    std::wstring buf(2048, L'\0');
    DWORD size = (DWORD)(buf.size() * sizeof(wchar_t));
    if (RegGetValueW(base, sub, value, RRF_RT_REG_SZ, nullptr, buf.data(), &size) != ERROR_SUCCESS) return {};
    buf.resize(wcslen(buf.c_str()));
    return buf;
}

std::wstring NameFor(const std::wstring& root) {
    HKEY base = nullptr;
    if (RegOpenKeyExW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall", 0, KEY_READ, &base) != ERROR_SUCCESS) return {};
    std::wstring found;
    wchar_t sub[256];
    for (DWORD i = 0;; ++i) {
        DWORD n = 256;
        if (RegEnumKeyExW(base, i, sub, &n, nullptr, nullptr, nullptr, nullptr) != ERROR_SUCCESS) break;
        std::wstring where = ReadString(base, sub, L"InstallLocation"), name = ReadString(base, sub, L"DisplayName");
        while (!where.empty() && where.back() == L'\\') where.pop_back();
        if (name.empty() || ReadString(base, sub, L"UninstallString").find(kSetupName) == std::wstring::npos) continue;
        if (CompareStringOrdinal(where.c_str(), -1, root.c_str(), -1, TRUE) == CSTR_EQUAL) {
            found = name;
            break;
        }
    }
    RegCloseKey(base);
    return found;
}

std::wstring InstalledDir(const std::wstring& name);
std::wstring MsiDir();

Options Parse() {
    Options o;
    bool named = false;
    int argc = 0;
    LPWSTR* argv = CommandLineToArgvW(GetCommandLineW(), &argc);
    for (int i = 1; i < argc; ++i) {
        std::wstring a = argv[i];
        auto next = [&]() { return i + 1 < argc ? std::wstring(argv[++i]) : std::wstring(); };
        if (a == L"--update") o.mode = Mode::Update;
        else if (a == L"--uninstall") o.mode = Mode::Uninstall;
        else if (a == L"--probe") o.probe = true;
        else if (a == L"--quiet") o.quiet = true;
        else if (a == L"--no-launch") o.launch = false;
        else if (a == L"--dir") o.dir = Full(next());
        else if (a == L"--name") {
            o.name = next();
            named = true;
        }
        else if (a == L"--wait-pid") o.waitPid = (DWORD)_wtoi64(next().c_str());
        else if (a == L"--result") o.result = next();
        else if (a == L"--log") o.log = Full(next());
        else if (a == L"--payload") o.payload = Full(next());
    }
    LocalFree(argv);
    if (o.dir.empty() && o.mode == Mode::Install) o.dir = InstalledDir(o.name);
    if (o.dir.empty() && o.mode == Mode::Install) o.dir = MsiDir();
    if (o.dir.empty()) o.dir = o.mode == Mode::Uninstall ? Parent(SelfPath()) : Join(Known(FOLDERID_UserProgramFiles), o.name);
    if (!named && o.mode != Mode::Install) {
        std::wstring found = NameFor(o.dir);
        if (!found.empty()) o.name = found;
    }
    return o;
}

HANDLE OpenRead(const std::wstring& p) {
    return CreateFileW(p.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING, FILE_FLAG_RANDOM_ACCESS, nullptr);
}

Payload ReadPayload(const std::wstring& self) {
    Payload p;
    p.path = self;
    Handle h(OpenRead(self));
    if (!h.Valid()) FailLast(L"Could not open the installer");
    Trailer t{};
    if (!FindTrailer(h.Get(), t))
        Fail(PayloadEnd(h.Get()) > ImageEnd(h.Get()) ? L"The installer is incomplete. Download it again." : L"This installer has no Open Motion Native inside. Download it again.");
    p.base = t.offset;
    p.size = t.size;
    memcpy(p.sha, t.sha256, sizeof p.sha);
    ReadAt(h.Get(), p.base, &p.header, sizeof p.header);
    if (memcmp(p.header.magic, kMagic, sizeof kMagic) != 0 || p.header.dataOffset > p.size || p.header.dataOffset < sizeof(Header) ||
        p.header.dataOffset - sizeof(Header) > (64u << 20))
        Fail(Tr(Id::Damaged));
    std::vector<uint8_t> table((size_t)(p.header.dataOffset - sizeof(Header)));
    if (!table.empty()) ReadAt(h.Get(), p.base + sizeof(Header), table.data(), (uint32_t)table.size());
    size_t at = 0;
    auto take = [&](void* out, size_t n) {
        if (at + n > table.size()) Fail(Tr(Id::Damaged));
        memcpy(out, table.data() + at, n);
        at += n;
    };
    std::string v(p.header.versionBytes, '\0');
    if (!v.empty()) take(v.data(), v.size());
    p.version = Widen(v);
    if ((uint64_t)p.header.files * sizeof(FileEntry) > table.size() || (uint64_t)p.header.chunks * sizeof(ChunkEntry) > table.size()) Fail(Tr(Id::Damaged));
    p.files.resize(p.header.files);
    p.paths.resize(p.header.files);
    for (uint32_t i = 0; i < p.header.files; ++i) {
        take(&p.files[i], sizeof(FileEntry));
        std::wstring s(p.files[i].pathChars, L'\0');
        take(s.data(), s.size() * sizeof(wchar_t));
        if (s.empty() || s.find(L"..") != std::wstring::npos || s.find(L':') != std::wstring::npos || s[0] == L'\\' || s.find(L'/') != std::wstring::npos ||
            s.find(L'\0') != std::wstring::npos || s.back() == L'\\')
            Fail(Tr(Id::Damaged));
        p.paths[i] = s;
    }
    p.chunks.resize(p.header.chunks);
    if (!p.chunks.empty()) take(p.chunks.data(), p.chunks.size() * sizeof(ChunkEntry));
    for (const ChunkEntry& c : p.chunks)
        if (c.file >= p.files.size() || c.raw > kChunk || c.packed > kChunk + kChunk / 2 || c.packed > p.size || c.offset > p.size - c.packed ||
            c.raw > p.files[c.file].size || c.fileOffset > p.files[c.file].size - c.raw || (c.stored && c.packed != c.raw))
            Fail(Tr(Id::Damaged));
    std::vector<uint32_t> owned(p.files.size());
    for (const ChunkEntry& c : p.chunks) ++owned[c.file];
    for (uint32_t i = 0; i < p.header.files; ++i) {
        const FileEntry& f = p.files[i];
        if ((uint64_t)f.firstChunk + f.chunkCount > p.chunks.size() || owned[i] != f.chunkCount) Fail(Tr(Id::Damaged));
        for (uint32_t k = f.firstChunk; k < f.firstChunk + f.chunkCount; ++k)
            if (p.chunks[k].file != i) Fail(Tr(Id::Damaged));
    }
    return p;
}

void Verify(const Payload& p) {
    Handle h(CreateFileW(p.path.c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING, FILE_FLAG_SEQUENTIAL_SCAN, nullptr));
    if (!h.Valid()) FailLast(L"Could not open the installer");
    Sha256 sha;
    std::vector<uint8_t> buf(8u << 20);
    uint64_t left = p.size, at = p.base;
    while (left) {
        uint32_t n = (uint32_t)std::min<uint64_t>(left, buf.size());
        ReadAt(h.Get(), at, buf.data(), n);
        sha.Add(buf.data(), n);
        at += n;
        left -= n;
    }
    uint8_t got[32];
    sha.Finish(got);
    if (memcmp(got, p.sha, sizeof got) != 0) Fail(Tr(Id::Damaged));
}

void MakeParents(const std::wstring& dir) {
    const std::wstring up = Parent(dir);
    if (dir.size() <= 3 || up.size() >= dir.size() || Exists(dir)) return;
    MakeParents(up);
    CreateDirectoryW(Long(dir).c_str(), nullptr);
}

void MakeDirs(const Payload& p, const std::wstring& dest) {
    MakeParents(Parent(dest));
    std::set<std::wstring> dirs;
    for (const std::wstring& rel : p.paths)
        for (size_t k = rel.find(L'\\'); k != std::wstring::npos; k = rel.find(L'\\', k + 1)) dirs.insert(rel.substr(0, k));
    if (!CreateDirectoryW(Long(dest).c_str(), nullptr) && GetLastError() != ERROR_ALREADY_EXISTS) FailLast(L"Could not make the app folder");
    for (const std::wstring& d : dirs)
        if (!CreateDirectoryW(Long(Join(dest, d)).c_str(), nullptr) && GetLastError() != ERROR_ALREADY_EXISTS) FailLast(L"Could not make a folder");
}

bool Security(DWORD e) { return e == ERROR_VIRUS_INFECTED || e == ERROR_VIRUS_DELETED; }

HANDLE OpenRetry(const std::wstring& path, DWORD access, DWORD share, DWORD create) {
    for (DWORD wait = 50;; wait *= 2) {
        HANDLE h = CreateFileW(Long(path).c_str(), access, share, nullptr, create, FILE_ATTRIBUTE_NORMAL, nullptr);
        DWORD e = GetLastError();
        if (h != INVALID_HANDLE_VALUE || wait > 3200 || (e != ERROR_SHARING_VIOLATION && e != ERROR_LOCK_VIOLATION && e != ERROR_ACCESS_DENIED && e != ERROR_USER_MAPPED_FILE)) {
            SetLastError(e);
            return h;
        }
        Sleep(wait);
    }
}

HANDLE CreateOut(const std::wstring& path) { return OpenRetry(path, GENERIC_WRITE, 0, CREATE_ALWAYS); }

std::wstring BlockedText(const std::wstring& rel) {
    return Say(Id::Blocked, {{L"file", Ltr(rel)}});
}

[[noreturn]] void Blocked(const std::wstring& rel, DWORD code) { throw Error(BlockedText(rel), Security(code) ? code : ERROR_VIRUS_DELETED); }

[[noreturn]] void WriteFailed(const std::wstring& rel) {
    DWORD e = GetLastError();
    if (Security(e)) Blocked(rel, e);
    throw Error(L"Could not write " + rel + L": " + SystemMessage(e), e);
}

bool Put(HANDLE h, uint64_t at, const void* p, uint32_t n) {
    OVERLAPPED o{};
    o.Offset = (DWORD)at;
    o.OffsetHigh = (DWORD)(at >> 32);
    DWORD put = 0;
    if (WriteFile(h, p, n, &put, &o) && put == n) return true;
    if (!GetLastError()) SetLastError(ERROR_WRITE_FAULT);
    return false;
}

using Sums = std::vector<std::array<uint8_t, 32>>;

void Digest(const void* p, uint32_t n, uint8_t* out) { BCryptHash(BCRYPT_SHA256_ALG_HANDLE, nullptr, 0, (PUCHAR)p, n, out, 32); }

void Extract(const Payload& p, const std::wstring& dest, Shared& s, Sums& sums, const std::vector<char>& only = {}) {
    MakeDirs(p, dest);
    size_t n = p.files.size();
    auto wanted = [&](size_t i) { return only.empty() || only[i]; };
    std::vector<HANDLE> open(n, INVALID_HANDLE_VALUE);
    std::unique_ptr<std::atomic<uint32_t>[]> left(new std::atomic<uint32_t>[n]);
    for (size_t i = 0; i < n; ++i) {
        left[i] = p.files[i].chunkCount;
        if (!wanted(i) || p.files[i].chunkCount == 1) continue;
        HANDLE h = CreateOut(Join(dest, p.paths[i]));
        if (h == INVALID_HANDLE_VALUE) {
            DWORD e = GetLastError();
            for (HANDLE o : open)
                if (o != INVALID_HANDLE_VALUE) CloseHandle(o);
            SetLastError(e);
            WriteFailed(p.paths[i]);
        }
        if (p.files[i].chunkCount == 0) CloseHandle(h);
        else open[i] = h;
    }
    std::vector<uint32_t> order;
    uint64_t total = 0;
    for (uint32_t k = 0; k < (uint32_t)p.chunks.size(); ++k)
        if (wanted(p.chunks[k].file)) {
            order.push_back(k);
            total += p.chunks[k].raw;
        }
    std::stable_sort(order.begin(), order.end(), [&](uint32_t a, uint32_t b) { return p.chunks[a].raw > p.chunks[b].raw; });
    uint32_t biggest = 0;
    for (const ChunkEntry& c : p.chunks) biggest = std::max(biggest, c.packed);
    std::atomic<size_t> next{0};
    std::atomic<uint64_t> done{0};
    std::atomic<bool> stop{false};
    std::mutex errorLock;
    std::exception_ptr error;
    s.Progress(0, total);
    auto work = [&] {
        DECOMPRESSOR_HANDLE d = nullptr;
        try {
            Handle in(OpenRead(p.path));
            if (!in.Valid()) FailLast(L"Could not open the installer");
            if (!CreateDecompressor(p.header.algorithm, nullptr, &d)) FailLast(L"Could not start unpacking");
            std::vector<uint8_t> packed(biggest ? biggest : 1), raw(kChunk);
            for (;;) {
                if (stop || s.CloseRequested()) break;
                size_t k = next++;
                if (k >= order.size()) break;
                const ChunkEntry& c = p.chunks[order[k]];
                ReadAt(in.Get(), p.base + c.offset, packed.data(), c.packed);
                const uint8_t* data = packed.data();
                if (!c.stored) {
                    SIZE_T got = 0;
                    if (!Decompress(d, packed.data(), c.packed, raw.data(), c.raw, &got) || got != c.raw) Fail(Tr(Id::Damaged));
                    data = raw.data();
                }
                Digest(data, c.raw, sums[order[k]].data());
                const FileEntry& f = p.files[c.file];
                if (f.chunkCount == 1) {
                    Handle out(CreateOut(Join(dest, p.paths[c.file])));
                    if (!out.Valid() || !Put(out.Get(), 0, data, c.raw)) WriteFailed(p.paths[c.file]);
                } else {
                    if (!Put(open[c.file], c.fileOffset, data, c.raw)) WriteFailed(p.paths[c.file]);
                    if (--left[c.file] == 0) {
                        CloseHandle(open[c.file]);
                        open[c.file] = INVALID_HANDLE_VALUE;
                    }
                }
                s.Progress(done += c.raw, total);
            }
        } catch (const Error&) {
            std::lock_guard<std::mutex> l(errorLock);
            if (!error) error = std::current_exception();
            stop = true;
        }
        if (d) CloseDecompressor(d);
    };
    unsigned count = std::clamp(std::thread::hardware_concurrency(), 2u, 12u);
    std::vector<std::thread> threads;
    for (unsigned i = 0; i < count; ++i) threads.emplace_back(work);
    for (std::thread& t : threads) t.join();
    for (HANDLE& h : open)
        if (h != INVALID_HANDLE_VALUE) {
            CloseHandle(h);
            h = INVALID_HANDLE_VALUE;
        }
    if (error) std::rethrow_exception(error);
    if (s.CloseRequested()) throw Cancelled{};
}

size_t Check(const Payload& p, const std::wstring& dest, const Sums& sums, std::vector<char>& bad, DWORD& code) {
    size_t n = p.files.size(), first = SIZE_MAX;
    bad.assign(n, 0);
    std::atomic<size_t> next{0};
    std::mutex lock;
    auto work = [&] {
        std::vector<uint8_t> buf(kChunk);
        for (size_t i; (i = next++) < n;) {
            const FileEntry& f = p.files[i];
            DWORD e = 0;
            Handle h(OpenRetry(Join(dest, p.paths[i]), GENERIC_READ, FILE_SHARE_READ, OPEN_EXISTING));
            LARGE_INTEGER size{};
            if (!h.Valid()) e = GetLastError();
            else if (!GetFileSizeEx(h.Get(), &size) || (uint64_t)size.QuadPart != f.size) e = ERROR_FILE_CORRUPT;
            for (uint32_t k = f.firstChunk; !e && k < f.firstChunk + f.chunkCount; ++k) {
                const ChunkEntry& c = p.chunks[k];
                OVERLAPPED o{};
                o.Offset = (DWORD)c.fileOffset;
                o.OffsetHigh = (DWORD)(c.fileOffset >> 32);
                DWORD got = 0;
                uint8_t sum[32];
                if (!ReadFile(h.Get(), buf.data(), c.raw, &got, &o)) e = GetLastError();
                else if (got != c.raw) e = ERROR_FILE_CORRUPT;
                else if (Digest(buf.data(), got, sum), memcmp(sum, sums[k].data(), sizeof sum) != 0) e = ERROR_FILE_CORRUPT;
            }
            if (!e) continue;
            bad[i] = 1;
            std::lock_guard<std::mutex> l(lock);
            if (i < first) {
                first = i;
                code = e;
            }
        }
    };
    unsigned count = std::clamp(std::thread::hardware_concurrency(), 2u, 8u);
    std::vector<std::thread> threads;
    for (unsigned i = 0; i < count; ++i) threads.emplace_back(work);
    for (std::thread& t : threads) t.join();
    return first;
}

void Unpack(const Payload& p, const std::wstring& dest, Shared& s) {
    Sums sums(p.chunks.size());
    Extract(p, dest, s, sums);
    for (int round = 0;; ++round) {
        std::vector<char> bad;
        DWORD code = 0;
        size_t first = Check(p, dest, sums, bad, code);
        if (first == SIZE_MAX) return;
        Log(L"check: " + p.paths[first] + L": " + SystemMessage(code) + L", " + std::to_wstring(std::count(bad.begin(), bad.end(), 1)) + L" files, round " + std::to_wstring(round));
        if (round == 2) Blocked(p.paths[first], code);
        Sleep(1000u << round);
        Extract(p, dest, s, sums, bad);
    }
}

size_t Missing(const Payload& p, const std::wstring& root) {
    for (size_t i = 0; i < p.files.size(); ++i) {
        WIN32_FILE_ATTRIBUTE_DATA a{};
        if (!GetFileAttributesExW(Long(Join(root, p.paths[i])).c_str(), GetFileExInfoStandard, &a) || (((uint64_t)a.nFileSizeHigh << 32) | a.nFileSizeLow) != p.files[i].size)
            return i;
    }
    return SIZE_MAX;
}

std::wstring Size(uint64_t bytes) {
    wchar_t t[32];
    if (bytes >= (1ull << 30)) swprintf_s(t, L"%.1f GB", (double)bytes / 1073741824.0);
    else swprintf_s(t, L"%.0f MB", std::max(1.0, std::ceil((double)bytes / 1048576.0)));
    return t;
}

struct Room {
    uint64_t need = 0;
    uint64_t free = 0;
    uint64_t total = 0;
    std::wstring drive;
    bool known = false;
};

Room RoomFor(const Payload& p, const std::wstring& root) {
    Room r;
    r.need = p.header.rawTotal + (uint64_t)p.files.size() * 4096 + (64ull << 20);
    std::wstring at = Parent(root);
    while (!Exists(at) && Parent(at).size() < at.size()) at = Parent(at);
    ULARGE_INTEGER avail{}, total{};
    if (!GetDiskFreeSpaceExW((at + L"\\").c_str(), &avail, &total, nullptr)) return r;
    r.free = avail.QuadPart;
    r.total = total.QuadPart;
    r.known = true;
    wchar_t vol[MAX_PATH] = {};
    r.drive = GetVolumePathNameW(at.c_str(), vol, MAX_PATH) ? vol : at;
    if (r.drive.size() > 3 && r.drive.back() == L'\\') r.drive.pop_back();
    if (r.drive.size() == 3 && r.drive[1] == L':') r.drive.pop_back();
    return r;
}

std::wstring SpaceText(const Room& r) {
    return Say(Id::NoSpace, {{L"name", Iso(L"Open Motion Native")}, {L"size", SizeText(r.need)}, {L"drive", Ltr(r.drive)}, {L"short", SizeText(r.need - std::min(r.need, r.free))}});
}

void NeedSpace(const Payload& p, const std::wstring& root) {
    const Room r = RoomFor(p, root);
    if (!r.known || r.free >= r.need) return;
    Log(L"free " + std::to_wstring(r.free) + L", need " + std::to_wstring(r.need));
    throw Error(SpaceText(r), ERROR_DISK_FULL);
}

std::wstring SpaceAfterFull(const Payload& p, const std::wstring& root, const Error& e) {
    if (e.code != ERROR_DISK_FULL && e.code != ERROR_HANDLE_DISK_FULL) return e.message;
    const Room r = RoomFor(p, root);
    return r.known && r.free < r.need ? SpaceText(r) : e.message;
}

uint64_t CountFiles(const std::wstring& dir) {
    uint64_t n = 0;
    WIN32_FIND_DATAW fd;
    HANDLE f = FindFirstFileExW(Long(Join(dir, L"*")).c_str(), FindExInfoBasic, &fd, FindExSearchNameMatch, nullptr, FIND_FIRST_EX_LARGE_FETCH);
    if (f == INVALID_HANDLE_VALUE) return 0;
    do {
        std::wstring name = fd.cFileName;
        if (name == L"." || name == L"..") continue;
        if ((fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) && !(fd.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT)) n += CountFiles(Join(dir, name));
        else ++n;
    } while (FindNextFileW(f, &fd));
    FindClose(f);
    return n;
}

void RemoveOwned(const std::wstring& dir);

bool DeleteTree(const std::wstring& dir, const std::function<void()>& tick = {}, const std::set<std::wstring>& keep = {}, const std::wstring& rel = L"") {
    const DWORD self = GetFileAttributesW(Long(dir).c_str());
    if (self != INVALID_FILE_ATTRIBUTES && (self & FILE_ATTRIBUTE_REPARSE_POINT)) {
        if (rel.empty()) RemoveOwned(dir);
        if (!RemoveDirectoryW(Long(dir).c_str())) {
            Log(L"could not remove " + dir + L": " + SystemMessage(GetLastError()));
            return false;
        }
        return true;
    }
    bool ok = true;
    bool keptChild = false;
    WIN32_FIND_DATAW fd;
    HANDLE f = FindFirstFileExW(Long(Join(dir, L"*")).c_str(), FindExInfoBasic, &fd, FindExSearchNameMatch, nullptr, FIND_FIRST_EX_LARGE_FETCH);
    if (f != INVALID_HANDLE_VALUE) {
        do {
            std::wstring name = fd.cFileName;
            if (name == L"." || name == L"..") continue;
            std::wstring p = Join(dir, name), sub = rel.empty() ? name : rel + L"\\" + name;
            if ((fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) && !(fd.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT)) {
                if (!DeleteTree(p, tick, keep, sub)) ok = false;
                if (Exists(p)) keptChild = true;
                continue;
            }
            if (keep.count(sub)) { keptChild = true; continue; }
            if (fd.dwFileAttributes & FILE_ATTRIBUTE_READONLY) SetFileAttributesW(Long(p).c_str(), FILE_ATTRIBUTE_NORMAL);
            const bool gone = (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) ? RemoveDirectoryW(Long(p).c_str()) != 0 : DeleteFileW(Long(p).c_str()) != 0;
            if (!gone) {
                Log(L"could not remove " + p + L": " + SystemMessage(GetLastError()));
                ok = false;
            }
            if (tick) tick();
        } while (FindNextFileW(f, &fd));
        FindClose(f);
    }
    if (!RemoveDirectoryW(Long(dir).c_str()) && !keptChild) {
        const DWORD e = GetLastError();
        if (e != ERROR_FILE_NOT_FOUND && e != ERROR_PATH_NOT_FOUND) {
            Log(L"could not remove " + dir + L": " + SystemMessage(e));
            ok = false;
        }
    }
    return ok;
}

bool MoveRetry(const std::wstring& from, const std::wstring& to, DWORD ms) {
    ULONGLONG end = GetTickCount64() + ms;
    for (;;) {
        if (MoveFileExW(Long(from).c_str(), Long(to).c_str(), 0)) return true;
        DWORD e = GetLastError();
        if (GetTickCount64() >= end || (e != ERROR_ACCESS_DENIED && e != ERROR_SHARING_VIOLATION && e != ERROR_LOCK_VIOLATION)) {
            SetLastError(e);
            return false;
        }
        Sleep(150);
    }
}

constexpr const wchar_t* kListName = L"OpenMotionNativeSetup.files";

std::wstring Lower(std::wstring s) {
    if (!s.empty()) CharLowerBuffW(s.data(), (DWORD)s.size());
    return s;
}

void FilesUnder(const std::wstring& dir, const std::wstring& rel, std::vector<std::wstring>& out) {
    WIN32_FIND_DATAW fd;
    HANDLE f = FindFirstFileExW(Long(Join(dir, L"*")).c_str(), FindExInfoBasic, &fd, FindExSearchNameMatch, nullptr, FIND_FIRST_EX_LARGE_FETCH);
    if (f == INVALID_HANDLE_VALUE) return;
    do {
        std::wstring name = fd.cFileName;
        if (name == L"." || name == L"..") continue;
        std::wstring sub = rel.empty() ? name : rel + L"\\" + name;
        if ((fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) && !(fd.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT)) FilesUnder(Join(dir, name), sub, out);
        else out.push_back(sub);
    } while (FindNextFileW(f, &fd));
    FindClose(f);
}

void WriteList(const std::wstring& root, const Payload& p) {
    std::string text;
    for (const std::wstring& rel : p.paths) text += Narrow(rel) + "\n";
    const std::wstring path = Join(root, kListName);
    Handle h(CreateFileW(Long(path).c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr));
    if (!h.Valid()) {
        const DWORD e = GetLastError();
        Log(L"could not write the file list: " + SystemMessage(e));
        SetLastError(e);
        FailLast(L"Could not write the file list");
    }
    size_t written = 0;
    while (written < text.size()) {
        DWORD n = 0;
        const DWORD chunk = (DWORD)std::min<size_t>(text.size() - written, 16u << 20);
        if (!WriteFile(h.Get(), text.data() + written, chunk, &n, nullptr) || n == 0) {
            const DWORD e = GetLastError();
            h.Close();
            DeleteFileW(Long(path).c_str());
            Log(L"could not write the file list: " + SystemMessage(e));
            SetLastError(e);
            FailLast(L"Could not write the file list");
        }
        written += n;
    }
}

bool ReadList(const std::wstring& root, std::set<std::wstring>& out) {
    Handle h(CreateFileW(Long(Join(root, kListName)).c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING, 0, nullptr));
    if (!h.Valid()) return false;
    LARGE_INTEGER size{};
    if (!GetFileSizeEx(h.Get(), &size) || size.QuadPart > (64ll << 20)) return false;
    std::string text((size_t)size.QuadPart, '\0');
    DWORD n = 0;
    if (!ReadFile(h.Get(), text.data(), (DWORD)text.size(), &n, nullptr)) return false;
    text.resize(n);
    size_t at = 0;
    while (at < text.size()) {
        size_t end = text.find('\n', at);
        if (end == std::string::npos) end = text.size();
        std::string line = text.substr(at, end - at);
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (!line.empty()) out.insert(Lower(Widen(line)));
        at = end + 1;
    }
    return true;
}

bool OwnedByApp(const std::wstring& rel, const std::set<std::wstring>& known) {
    std::wstring l = Lower(rel);
    return known.count(l) || l == Lower(kListName) || l == Lower(kSetupName) || l == Lower(kAppName) || l.rfind(L"app\\", 0) == 0 || l.rfind(L"runtime\\", 0) == 0;
}

std::vector<std::wstring> AddedFiles(const std::wstring& root, const std::set<std::wstring>& known) {
    std::vector<std::wstring> all, added;
    FilesUnder(root, L"", all);
    for (const std::wstring& rel : all)
        if (!OwnedByApp(rel, known)) added.push_back(rel);
    return added;
}

int MoveFiles(const std::wstring& from, const std::wstring& to, const std::vector<std::wstring>& files, std::set<std::wstring>* unkept = nullptr) {
    int moved = 0;
    for (const std::wstring& rel : files) {
        std::wstring target = Join(to, rel);
        if (Exists(target)) {
            Log(L"could not keep " + rel + L": " + target);
            if (unkept) unkept->insert(rel);
            continue;
        }
        for (size_t k = rel.find(L'\\'); k != std::wstring::npos; k = rel.find(L'\\', k + 1)) CreateDirectoryW(Long(Join(to, rel.substr(0, k))).c_str(), nullptr);
        if (MoveFileExW(Long(Join(from, rel)).c_str(), Long(target).c_str(), MOVEFILE_COPY_ALLOWED)) ++moved;
        else {
            Log(L"could not keep " + rel + L": " + SystemMessage(GetLastError()));
            if (unkept) unkept->insert(rel);
        }
    }
    return moved;
}

void Recover(const std::wstring& root) {
    const std::wstring old = root + L".old";
    if (!Exists(old)) return;
    if (!Exists(root) && Exists(Join(old, kAppName))) {
        Log(L"putting back the version left in " + old);
        if (!MoveRetry(old, root, 20000)) Log(L"could not put it back: " + SystemMessage(GetLastError()));
        return;
    }
    std::set<std::wstring> known;
    if (!ReadList(old, known)) ReadList(root, known);
    std::set<std::wstring> unkept;
    int kept = Exists(root) ? MoveFiles(old, root, AddedFiles(old, known), &unkept) : 0;
    Log(L"removing the leftover " + old + (kept ? L", kept " + std::to_wstring(kept) + L" files you added" : L""));
    DeleteTree(old, {}, unkept);
}

bool SwapFiles(const std::wstring& root, const std::wstring& staging, const std::wstring& old, const Payload& p) {
    std::set<std::wstring> known;
    if (!ReadList(root, known)) for (const std::wstring& rel : p.paths) known.insert(Lower(rel));
    std::vector<std::wstring> all, aside, in;
    FilesUnder(root, L"", all);
    auto put = [](const std::wstring& from, const std::wstring& to) {
        MakeParents(Parent(to));
        return MoveRetry(from, to, 3000);
    };
    auto undo = [&](const std::wstring& rel) {
        DWORD e = GetLastError();
        Log(L"could not move " + rel + L": " + SystemMessage(e));
        for (auto i = in.rbegin(); i != in.rend(); ++i) if (!MoveFileExW(Long(Join(root, *i)).c_str(), Long(Join(staging, *i)).c_str(), 0)) DeleteFileW(Long(Join(root, *i)).c_str());
        for (auto i = aside.rbegin(); i != aside.rend(); ++i)
            if (!MoveFileExW(Long(Join(old, *i)).c_str(), Long(Join(root, *i)).c_str(), 0)) Log(L"could not put back " + *i + L": " + SystemMessage(GetLastError()));
        if (!CountFiles(old)) DeleteTree(old);
        SetLastError(e);
        return false;
    };
    for (const std::wstring& rel : all)
        if (OwnedByApp(rel, known)) {
            if (!put(Join(root, rel), Join(old, rel))) return undo(rel);
            aside.push_back(rel);
        }
    for (const std::wstring& rel : p.paths) {
        const std::wstring from = Join(staging, rel), to = Join(root, rel);
        if (!put(from, to) && !CopyFileW(Long(from).c_str(), Long(to).c_str(), TRUE)) return undo(rel);
        in.push_back(rel);
    }
    Log(L"moved " + std::to_wstring(aside.size()) + L" old and " + std::to_wstring(in.size()) + L" new files one by one");
    DeleteTree(staging);
    return true;
}

bool PutInPlace(const std::wstring& root, const std::wstring& staging, const std::wstring& old, const Payload& p) {
    if (MoveRetry(staging, root, 10000)) return true;
    Log(L"the new folder could not be renamed: " + SystemMessage(GetLastError()));
    if (SwapFiles(root, staging, old, p)) return true;
    const DWORD e = GetLastError();
    if (!CountFiles(root)) DeleteTree(root);
    SetLastError(e);
    return false;
}

std::wstring Lockers(const std::wstring& folder) {
    std::vector<std::wstring> rel;
    FilesUnder(folder, L"", rel);
    std::vector<std::wstring> paths;
    std::vector<LPCWSTR> ptrs;
    paths.reserve(rel.size());
    for (const std::wstring& r : rel) paths.push_back(Join(folder, r));
    for (const std::wstring& p : paths) ptrs.push_back(p.c_str());
    DWORD session = 0;
    WCHAR key[CCH_RM_SESSION_KEY + 1] = {};
    if (ptrs.empty() || RmStartSession(&session, 0, key) != ERROR_SUCCESS) return {};
    std::set<std::wstring> names;
    if (RmRegisterResources(session, (UINT)ptrs.size(), ptrs.data(), 0, nullptr, 0, nullptr) == ERROR_SUCCESS) {
        UINT needed = 0, count = 0;
        DWORD reasons = 0;
        std::vector<RM_PROCESS_INFO> info;
        DWORD st = RmGetList(session, &needed, &count, nullptr, &reasons);
        if (st == ERROR_MORE_DATA && needed) {
            info.resize(needed);
            count = needed;
            st = RmGetList(session, &needed, &count, info.data(), &reasons);
        }
        if (st == ERROR_SUCCESS)
            for (UINT i = 0; i < count; ++i)
                if (info[i].Process.dwProcessId != GetCurrentProcessId()) names.insert(info[i].strAppName[0] ? info[i].strAppName : L"a program");
    }
    RmEndSession(session);
    std::wstring out;
    for (const std::wstring& n : names) out += (out.empty() ? L"" : L", ") + n;
    if (!out.empty()) Log(L"files are open in: " + out);
    return out;
}

std::wstring InUse(const std::wstring& folder) {
    std::wstring who = Lockers(folder);
    return who.empty() ? L"" : L"\n" + Say(Id::OpenIn, {{L"who", who}});
}

std::vector<int> VersionParts(const std::wstring& v) {
    std::vector<int> parts;
    int cur = -1;
    for (wchar_t c : v) {
        if (iswdigit(c)) cur = (cur < 0 ? 0 : cur) * 10 + (c - L'0');
        else if (cur >= 0) {
            parts.push_back(cur);
            cur = -1;
        }
    }
    if (cur >= 0) parts.push_back(cur);
    return parts;
}

bool Older(const std::wstring& a, const std::wstring& b) {
    std::vector<int> x = VersionParts(a), y = VersionParts(b);
    if (x.empty() || y.empty()) return false;
    x.resize(std::max(x.size(), y.size()), 0);
    y.resize(x.size(), 0);
    return x < y;
}

bool FromFolder(DWORD pid, const std::wstring& folder) {
    Handle h(OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, FALSE, pid));
    if (!h.Valid()) return false;
    std::wstring buf(32768, L'\0');
    DWORD n = (DWORD)buf.size();
    if (!QueryFullProcessImageNameW(h.Get(), 0, buf.data(), &n)) return false;
    return StartsWithFolder(buf.substr(0, n), folder);
}

std::vector<DWORD> Running(const std::wstring& folder) {
    std::vector<DWORD> out;
    Handle snap(CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0));
    if (!snap.Valid()) return out;
    PROCESSENTRY32W e{sizeof e};
    DWORD self = GetCurrentProcessId();
    for (BOOL ok = Process32FirstW(snap.Get(), &e); ok; ok = Process32NextW(snap.Get(), &e))
        if (e.th32ProcessID != self && FromFolder(e.th32ProcessID, folder)) out.push_back(e.th32ProcessID);
    return out;
}

void WaitClosed(DWORD pid, const std::wstring& folder, DWORD ms) {
    ULONGLONG end = GetTickCount64() + ms;
    if (pid) {
        Handle h(OpenProcess(SYNCHRONIZE, FALSE, pid));
        if (h.Valid()) WaitForSingleObject(h.Get(), ms);
    }
    while (!Running(folder).empty() && GetTickCount64() < end) Sleep(100);
}

bool AppWindowVisible(const std::wstring& folder) {
    struct Ctx {
        const std::wstring* folder;
        bool found;
    } ctx{&folder, false};
    EnumWindows(
        [](HWND h, LPARAM l) -> BOOL {
            Ctx* c = reinterpret_cast<Ctx*>(l);
            if (!IsWindowVisible(h)) return TRUE;
            RECT r;
            WINDOWPLACEMENT place{sizeof place};
            if (IsIconic(h) && GetWindowPlacement(h, &place)) r = place.rcNormalPosition;
            else GetWindowRect(h, &r);
            if (r.right - r.left < 320 || r.bottom - r.top < 200) return TRUE;
            DWORD pid = 0;
            GetWindowThreadProcessId(h, &pid);
            if (!FromFolder(pid, *c->folder)) return TRUE;
            c->found = true;
            return FALSE;
        },
        reinterpret_cast<LPARAM>(&ctx));
    return ctx.found;
}

void Launch(const std::wstring& folder) {
    std::wstring exe = Join(folder, kAppName), cmd = Quote(exe);
    STARTUPINFOW si{sizeof si};
    PROCESS_INFORMATION pi{};
    if (!CreateProcessW(exe.c_str(), cmd.data(), nullptr, nullptr, FALSE, 0, nullptr, folder.c_str(), &si, &pi)) FailLast(L"Could not open Open Motion Native");
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
}

void ResultLine(const std::wstring& path, const std::string& line, bool fresh = false, bool onlyNew = false) {
    if (path.empty()) return;
    std::string text = line + "\r\n";
    size_t written = 0;
    DWORD lastError = 0;
    for (int attempt = 0; attempt < 20; ++attempt) {
        const DWORD disposition = onlyNew ? CREATE_NEW : (fresh ? CREATE_ALWAYS : OPEN_ALWAYS);
        Handle h(CreateFileW(path.c_str(), fresh || onlyNew ? GENERIC_WRITE : FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, nullptr,
                             disposition, FILE_ATTRIBUTE_NORMAL, nullptr));
        if (h.Valid()) {
            bool ok = true;
            while (written < text.size()) {
                DWORD n = 0;
                if (!WriteFile(h.Get(), text.data() + written, (DWORD)(text.size() - written), &n, nullptr) || n == 0) {
                    lastError = GetLastError();
                    ok = false;
                    break;
                }
                written += n;
            }
            if (ok && !FlushFileBuffers(h.Get())) {
                lastError = GetLastError();
                ok = false;
            }
            if (ok) {
                Log(L"result: " + Widen(line));
                return;
            }
            if (onlyNew) { onlyNew = false; fresh = false; }
        } else {
            lastError = GetLastError();
            if (onlyNew && lastError == ERROR_FILE_EXISTS) return;
        }
        Sleep(50);
    }
    Log(L"could not write result line: " + SystemMessage(lastError));
}

void WriteResult(const std::wstring& path, const std::string& text) { ResultLine(path, text, true); }

void Stage(const Options& o, const char* name) { ResultLine(o.result, std::string("stage ") + name); }

void PostClose(const std::vector<DWORD>& pids) {
    EnumWindows(
        [](HWND h, LPARAM l) -> BOOL {
            const auto* list = reinterpret_cast<const std::vector<DWORD>*>(l);
            DWORD pid = 0;
            GetWindowThreadProcessId(h, &pid);
            if (IsWindowVisible(h) && std::find(list->begin(), list->end(), pid) != list->end()) PostMessageW(h, WM_CLOSE, 0, 0);
            return TRUE;
        },
        reinterpret_cast<LPARAM>(&pids));
}

bool CloseAll(const std::wstring& folder) {
    std::vector<DWORD> left = Running(folder);
    if (left.empty()) return true;
    Log(L"asking " + std::to_wstring(left.size()) + L" programs from the app folder to close");
    PostClose(left);
    ULONGLONG end = GetTickCount64() + 5000;
    while (!(left = Running(folder)).empty() && GetTickCount64() < end) Sleep(100);
    for (DWORD pid : left) {
        Handle h(OpenProcess(PROCESS_TERMINATE | SYNCHRONIZE, FALSE, pid));
        bool ended = h.Valid() && TerminateProcess(h.Get(), 1);
        if (ended) WaitForSingleObject(h.Get(), 5000);
        Log(L"ended " + std::to_wstring(pid) + (ended ? L"" : L" failed: " + SystemMessage(GetLastError())));
    }
    end = GetTickCount64() + 5000;
    while (!(left = Running(folder)).empty() && GetTickCount64() < end) Sleep(100);
    return left.empty();
}

bool Writable(const std::wstring& folder) {
    std::wstring probe = Join(folder, L".absentmotion-" + std::to_wstring(GetCurrentProcessId()) + L".tmp");
    Handle h(CreateFileW(Long(probe).c_str(), GENERIC_WRITE, 0, nullptr, CREATE_NEW, FILE_ATTRIBUTE_TEMPORARY | FILE_FLAG_DELETE_ON_CLOSE, nullptr));
    return h.Valid();
}

std::wstring SystemFile(const wchar_t* name) {
    std::wstring sys(MAX_PATH, L'\0');
    sys.resize(GetSystemDirectoryW(sys.data(), (UINT)sys.size()));
    return Join(sys, name);
}

DWORD RunAndWait(const std::wstring& exe, std::wstring cmd, DWORD ms) {
    STARTUPINFOW si{};
    si.cb = sizeof si;
    PROCESS_INFORMATION pi{};
    if (!CreateProcessW(exe.c_str(), cmd.data(), nullptr, nullptr, FALSE, CREATE_NO_WINDOW, nullptr, nullptr, &si, &pi)) return GetLastError() | 0x40000000;
    CloseHandle(pi.hThread);
    DWORD code = WAIT_TIMEOUT;
    if (WaitForSingleObject(pi.hProcess, ms) == WAIT_OBJECT_0) GetExitCodeProcess(pi.hProcess, &code);
    else {
        TerminateProcess(pi.hProcess, WAIT_TIMEOUT);
        WaitForSingleObject(pi.hProcess, 5000);
    }
    CloseHandle(pi.hProcess);
    return code;
}

std::wstring MsiProperty(const wchar_t* code, const wchar_t* name) {
    std::wstring buf(2048, L'\0');
    DWORD n = (DWORD)buf.size();
    if (MsiGetProductInfoExW(code, nullptr, MSIINSTALLCONTEXT_USERUNMANAGED, name, buf.data(), &n) != ERROR_SUCCESS) return L"?";
    buf.resize(n);
    return buf;
}

std::wstring FindMsi(const std::wstring& root) {
    std::vector<std::pair<std::wstring, std::wstring>> found;
    wchar_t code[39];
    for (DWORD i = 0; MsiEnumRelatedProductsW(AM_UPGRADE_CODE, 0, i, code) == ERROR_SUCCESS; ++i) {
        std::wstring where = MsiProperty(code, INSTALLPROPERTY_INSTALLLOCATION);
        Log(L"MSI product " + std::wstring(code) + L" at " + where);
        if (where == L"?") continue;
        found.emplace_back(code, where.empty() ? where : Full(where));
    }
    for (const auto& f : found)
        if (!f.second.empty() && CompareStringOrdinal(f.second.c_str(), -1, root.c_str(), -1, TRUE) == CSTR_EQUAL) return f.first;
    if (found.size() == 1 && found[0].second.empty()) return found[0].first;
    return {};
}

std::wstring MsiDir() {
    wchar_t code[39];
    for (DWORD i = 0; MsiEnumRelatedProductsW(AM_UPGRADE_CODE, 0, i, code) == ERROR_SUCCESS; ++i) {
        const std::wstring where = MsiProperty(code, INSTALLPROPERTY_INSTALLLOCATION);
        if (where != L"?" && !where.empty() && Exists(Join(Full(where), kAppName))) return Full(where);
    }
    return {};
}

std::wstring InstalledDir(const std::wstring& name) {
    const std::wstring key = L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\" + KeyName(name);
    std::wstring where = ReadString(HKEY_CURRENT_USER, key.c_str(), L"InstallLocation");
    if (where.empty() || ReadString(HKEY_CURRENT_USER, key.c_str(), L"UninstallString").find(kSetupName) == std::wstring::npos) return {};
    return Full(where);
}

bool RemoveMsi(const std::wstring& code, const std::wstring& root, const std::wstring& logDir) {
    std::wstring msiexec = SystemFile(L"msiexec.exe"), log = Join(logDir, L"update-msi-remove.log");
    bool rollback = true;
    for (int attempt = 0;; ++attempt) {
        std::wstring cmd = Quote(msiexec) + L" /x " + code + L" INSTALLDIR=" + Quote(root) + L" MSIRESTARTMANAGERCONTROL=Disable" + (rollback ? L"" : L" DISABLEROLLBACK=1") +
                           L" /qn /norestart /L*v " + Quote(log);
        DWORD exit = RunAndWait(msiexec, cmd, 900000);
        Log(L"msiexec /x " + code + (rollback ? L"" : L" without rollback") + L" exit " + std::to_wstring(exit));
        if (exit == ERROR_SUCCESS || exit == ERROR_SUCCESS_REBOOT_REQUIRED || exit == ERROR_SUCCESS_REBOOT_INITIATED || exit == ERROR_UNKNOWN_PRODUCT) return true;
        if (exit == WAIT_TIMEOUT) return false;
        if (exit == ERROR_INSTALL_ALREADY_RUNNING && attempt < 40) {
            Sleep(3000);
            continue;
        }
        if (!rollback) return false;
        rollback = false;
    }
}


std::wstring InstalledVersion(const std::wstring& root) {
    Handle h(CreateFileW(Long(Join(root, L"app\\OpenMotionNative.cfg")).c_str(), GENERIC_READ, FILE_SHARE_READ, nullptr, OPEN_EXISTING, 0, nullptr));
    if (!h.Valid()) return L"";
    std::string text(64 * 1024, '\0');
    DWORD n = 0;
    ReadFile(h.Get(), text.data(), (DWORD)text.size(), &n, nullptr);
    text.resize(n);
    const std::string key = "-Djpackage.app-version=";
    size_t at = text.find(key);
    if (at == std::string::npos) return L"";
    size_t end = text.find_first_of("\r\n", at);
    return Widen(text.substr(at + key.size(), end == std::string::npos ? std::string::npos : end - at - key.size()));
}

void SetString(HKEY k, const wchar_t* name, const std::wstring& v) {
    RegSetValueExW(k, name, 0, REG_SZ, reinterpret_cast<const BYTE*>(v.c_str()), (DWORD)((v.size() + 1) * sizeof(wchar_t)));
}

void SetDword(HKEY k, const wchar_t* name, DWORD v) { RegSetValueExW(k, name, 0, REG_DWORD, reinterpret_cast<const BYTE*>(&v), sizeof v); }

void HideMsi(const std::wstring& code) {
    const std::wstring key = L"Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\" + code;
    for (HKEY base : {HKEY_CURRENT_USER, HKEY_LOCAL_MACHINE}) {
        HKEY k = nullptr;
        if (RegOpenKeyExW(base, key.c_str(), 0, KEY_SET_VALUE | KEY_WOW64_64KEY, &k) != ERROR_SUCCESS) continue;
        SetDword(k, L"SystemComponent", 1);
        RegCloseKey(k);
        Log(L"left the MSI product " + code + L" registered with its Apps entry hidden");
        return;
    }
    Log(L"left the MSI product " + code + L" registered; its Apps entry could not be hidden without administrator rights");
}

void Register(const Options& o, const std::wstring& version, uint64_t bytes) {
    HKEY k = nullptr;
    LSTATUS st = RegCreateKeyExW(HKEY_CURRENT_USER, UninstallKey(o).c_str(), 0, nullptr, 0, KEY_SET_VALUE, nullptr, &k, nullptr);
    if (st != ERROR_SUCCESS) Fail(L"Could not add Open Motion Native to Apps: " + SystemMessage((DWORD)st));
    std::wstring setup = Join(o.dir, kSetupName), exe = Join(o.dir, kAppName);
    std::wstring tail = L" --dir " + Quote(o.dir) + (o.name == L"Open Motion Native" ? L"" : L" --name " + Quote(o.name));
    SetString(k, L"DisplayName", o.name);
    SetString(k, L"DisplayVersion", version);
    SetString(k, L"Publisher", L"Open Motion");
    SetString(k, L"DisplayIcon", exe + L",0");
    SetString(k, L"InstallLocation", o.dir + L"\\");
    SetString(k, L"UninstallString", Quote(setup) + L" --uninstall" + tail);
    SetString(k, L"QuietUninstallString", Quote(setup) + L" --uninstall --quiet" + tail);
    SetDword(k, L"NoModify", 1);
    SetDword(k, L"NoRepair", 1);
    if (bytes) SetDword(k, L"EstimatedSize", (DWORD)(bytes / 1024));
    std::vector<int> parts = VersionParts(version);
    if (parts.size() >= 2) {
        SetDword(k, L"VersionMajor", (DWORD)parts[0]);
        SetDword(k, L"VersionMinor", (DWORD)parts[1]);
    }
    SYSTEMTIME t;
    GetLocalTime(&t);
    wchar_t date[16];
    swprintf_s(date, L"%04u%02u%02u", t.wYear, t.wMonth, t.wDay);
    SetString(k, L"InstallDate", date);
    RegCloseKey(k);
}

constexpr const wchar_t* kExtensions[] = {L".absproj", L".amproj"};

std::wstring ProgId(const Options& o) { return KeyName(o.name) + L".project"; }

bool ClassExists(const std::wstring& progId) {
    HKEY k = nullptr;
    if (progId.empty() || RegOpenKeyExW(HKEY_CLASSES_ROOT, progId.c_str(), 0, KEY_READ, &k) != ERROR_SUCCESS) return false;
    RegCloseKey(k);
    return true;
}

void SetKeyDefault(const std::wstring& sub, const std::wstring& value) {
    HKEY k = nullptr;
    if (RegCreateKeyExW(HKEY_CURRENT_USER, sub.c_str(), 0, nullptr, 0, KEY_SET_VALUE, nullptr, &k, nullptr) != ERROR_SUCCESS) return;
    SetString(k, nullptr, value);
    RegCloseKey(k);
}

void Associate(const Options& o) {
    const std::wstring id = ProgId(o), exe = Join(o.dir, kAppName), classes = L"Software\\Classes\\";
    SetKeyDefault(classes + id, o.name + L" project");
    SetKeyDefault(classes + id + L"\\DefaultIcon", exe + L",0");
    SetKeyDefault(classes + id + L"\\shell\\open\\command", Quote(exe) + L" \"%1\" %*");
    for (const wchar_t* ext : kExtensions) {
        const std::wstring key = classes + ext;
        std::wstring current = ReadString(HKEY_CURRENT_USER, key.c_str(), nullptr);
        if (KeyName(o.name) == L"OpenMotionNative" && (current.empty() || current == id || !ClassExists(current))) SetKeyDefault(key, id);
        HKEY k = nullptr;
        if (RegCreateKeyExW(HKEY_CURRENT_USER, (key + L"\\OpenWithProgids").c_str(), 0, nullptr, 0, KEY_SET_VALUE, nullptr, &k, nullptr) == ERROR_SUCCESS) {
            RegSetValueExW(k, id.c_str(), 0, REG_NONE, nullptr, 0);
            RegCloseKey(k);
        }
        Log(L"association " + std::wstring(ext) + L": was '" + current + L"', now '" + ReadString(HKEY_CURRENT_USER, key.c_str(), nullptr) + L"'");
    }
    SHChangeNotify(SHCNE_ASSOCCHANGED, SHCNF_IDLIST, nullptr, nullptr);
}

void DropIfEmpty(const std::wstring& sub) {
    HKEY k = nullptr;
    if (RegOpenKeyExW(HKEY_CURRENT_USER, sub.c_str(), 0, KEY_READ, &k) != ERROR_SUCCESS) return;
    DWORD keys = 1, values = 1;
    RegQueryInfoKeyW(k, nullptr, nullptr, nullptr, &keys, nullptr, nullptr, &values, nullptr, nullptr, nullptr, nullptr);
    RegCloseKey(k);
    if (!keys && !values) RegDeleteKeyW(HKEY_CURRENT_USER, sub.c_str());
}

void Unassociate(const Options& o) {
    const std::wstring id = ProgId(o), classes = L"Software\\Classes\\";
    for (const wchar_t* ext : kExtensions) {
        const std::wstring key = classes + ext;
        HKEY k = nullptr;
        if (RegOpenKeyExW(HKEY_CURRENT_USER, key.c_str(), 0, KEY_READ | KEY_SET_VALUE, &k) == ERROR_SUCCESS) {
            if (ReadString(HKEY_CURRENT_USER, key.c_str(), nullptr) == id) RegDeleteValueW(k, nullptr);
            RegCloseKey(k);
        }
        if (RegOpenKeyExW(HKEY_CURRENT_USER, (key + L"\\OpenWithProgids").c_str(), 0, KEY_SET_VALUE, &k) == ERROR_SUCCESS) {
            RegDeleteValueW(k, id.c_str());
            RegCloseKey(k);
        }
    }
    for (const wchar_t* ext : kExtensions) {
        DropIfEmpty(classes + ext + L"\\OpenWithProgids");
        DropIfEmpty(classes + ext);
    }
    RegDeleteTreeW(HKEY_CURRENT_USER, (classes + id).c_str());
    SHChangeNotify(SHCNE_ASSOCCHANGED, SHCNF_IDLIST, nullptr, nullptr);
}

std::vector<std::wstring> LinkPlaces(const Options& o) {
    std::vector<std::wstring> out;
    for (const KNOWNFOLDERID* id : {&FOLDERID_Programs, &FOLDERID_Desktop}) {
        std::wstring dir = Known(*id);
        out.push_back(dir.empty() ? dir : Join(dir, o.name + L".lnk"));
    }
    return out;
}

bool MakeLink(const std::wstring& lnk, const std::wstring& folder) {
    std::wstring exe = Join(folder, kAppName);
    IShellLinkW* link = nullptr;
    HRESULT hr = lnk.empty() ? E_INVALIDARG : CoCreateInstance(CLSID_ShellLink, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&link));
    if (SUCCEEDED(hr)) {
        link->SetPath(exe.c_str());
        link->SetWorkingDirectory(folder.c_str());
        link->SetIconLocation(exe.c_str(), 0);
        link->SetDescription(L"Open Motion Native");
        IPersistFile* file = nullptr;
        hr = link->QueryInterface(IID_PPV_ARGS(&file));
        if (SUCCEEDED(hr)) {
            hr = file->Save(lnk.c_str(), TRUE);
            file->Release();
        }
        link->Release();
    }
    if (FAILED(hr)) Log(L"shortcut " + lnk + L" not made: " + SystemMessage((DWORD)hr));
    return SUCCEEDED(hr);
}

std::wstring LinkTarget(const std::wstring& lnk) {
    std::wstring out;
    IShellLinkW* link = nullptr;
    if (FAILED(CoCreateInstance(CLSID_ShellLink, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&link)))) return out;
    IPersistFile* file = nullptr;
    if (SUCCEEDED(link->QueryInterface(IID_PPV_ARGS(&file)))) {
        if (SUCCEEDED(file->Load(lnk.c_str(), STGM_READ))) {
            wchar_t buf[MAX_PATH * 2] = {};
            if (SUCCEEDED(link->GetPath(buf, MAX_PATH * 2, nullptr, SLGP_RAWPATH))) out = buf;
        }
        file->Release();
    }
    link->Release();
    return out;
}

Screen Working(const std::wstring& headline, const std::wstring& detail) {
    Screen s;
    s.headline = headline;
    s.detail = detail;
    s.progress = true;
    return s;
}

int Fault(const Options& o, Shared& s, const std::wstring& headline, const std::wstring& message) {
    Log(L"failed: " + message);
    Screen f;
    f.look = Look::Failed;
    f.headline = headline;
    f.detail = message;
    f.primary = Tr(Id::Close);
    s.Show(f);
    if (!o.quiet) s.WaitChoice();
    s.Quit();
    return 1;
}

bool AskRetry(const Options& o, Shared& s, const std::wstring& headline, const std::wstring& message) {
    Log(L"failed: " + message);
    if (o.quiet) return false;
    Screen f;
    f.look = Look::Failed;
    f.headline = headline;
    f.detail = message;
    f.primary = Tr(Id::TryAgain);
    f.secondary = Tr(Id::Cancel);
    s.Show(f);
    return s.WaitChoice() == 1;
}

bool AskWhileRunning(const Options& o, Shared& s) {
    while (!Running(o.dir).empty()) {
        if (o.quiet) {
            WaitClosed(0, o.dir, 30000);
            return Running(o.dir).empty();
        }
        Screen q;
        q.look = Look::Question;
        q.headline = Say(Id::AppOpen, {{L"name", Iso(o.name)}});
        q.detail = Tr(Id::CloseThenRetry);
        q.primary = Tr(Id::TryAgain);
        q.secondary = Tr(Id::Cancel);
        s.Show(q);
        if (s.WaitChoice() != 1) return false;
    }
    return true;
}

bool AskOlder(const Options& o, Shared& s, const std::wstring& installed, const std::wstring& version) {
    if (installed.empty() || !Older(version, installed)) return true;
    Log(L"installed " + installed + L" is newer than " + version);
    if (o.quiet) return false;
    Screen q;
    q.look = Look::Question;
    q.headline = Tr(Id::NewerTitle);
    q.detail = Say(Id::NewerDetail, {{L"name", Iso(o.name)}, {L"installed", Iso(installed)}, {L"version", Iso(version)}});
    q.primary = Tr(Id::InstallOlder);
    q.secondary = Tr(Id::Cancel);
    s.Show(q);
    return s.WaitChoice() == 1;
}

int MoveAside(const Options& o, Shared& s, const std::wstring& root, const std::wstring& staging, const std::wstring& old, const Payload& p) {
    for (;;) {
        if (MoveRetry(root, old, o.quiet ? 5000 : 3000)) return 1;
        Log(L"the app folder could not be renamed: " + SystemMessage(GetLastError()));
        if (SwapFiles(root, staging, old, p)) return 2;
        DWORD e = GetLastError();
        if (o.quiet) {
            SetLastError(e);
            return 0;
        }
        std::wstring who = Lockers(root);
        Screen q;
        q.look = Look::Question;
        q.headline = Say(Id::FilesInUse, {{L"name", Iso(o.name)}});
        q.detail = who.empty() ? Tr(Id::ClosePrograms) : Say(Id::CloseWho, {{L"who", Iso(who)}});
        q.primary = Tr(Id::TryAgain);
        q.secondary = Tr(Id::Cancel);
        s.Show(q);
        if (s.WaitChoice() != 1) {
            SetLastError(e);
            return 0;
        }
    }
}

void TryLaunch(const std::wstring& root) {
    if (!Exists(Join(root, kAppName))) return;
    try {
        Launch(root);
    } catch (const Error& e) {
        Log(L"could not open the app again: " + e.message);
    }
}

bool Protected(const std::wstring& root) {
    for (const KNOWNFOLDERID* id : {&FOLDERID_Windows, &FOLDERID_ProgramFiles, &FOLDERID_ProgramFilesX86, &FOLDERID_ProgramData}) {
        const std::wstring dir = Known(*id);
        if (!dir.empty() && (CompareStringOrdinal(root.c_str(), -1, dir.c_str(), -1, TRUE) == CSTR_EQUAL || StartsWithFolder(root, dir))) return true;
    }
    return false;
}

std::wstring Unusable(const Payload& p, const std::wstring& root, DWORD& code, bool make = true) {
    code = 0;
    if (Protected(root)) return Tr(Id::ProtectedFolder);
    size_t longest = 0;
    for (const std::wstring& rel : p.paths)
        if (rel.size() > 4 && (_wcsicmp(rel.c_str() + rel.size() - 4, L".dll") == 0 || _wcsicmp(rel.c_str() + rel.size() - 4, L".exe") == 0)) longest = std::max(longest, rel.size());
    if (root.size() + 1 + longest >= MAX_PATH) return Say(Id::PathTooLong, {{L"path", Ltr(root)}});
    std::wstring at = Parent(root);
    if (make) MakeParents(at);
    else
        while (!Exists(at) && Parent(at).size() < at.size()) at = Parent(at);
    code = ERROR_ACCESS_DENIED;
    if (!Writable(at)) return Say(Id::NotWritable, {{L"path", Ltr(at)}});
    try {
        NeedSpace(p, root);
    } catch (const Error& e) {
        code = e.code;
        return e.message;
    }
    code = 0;
    return {};
}

std::wstring PickFolder(Shared& s, std::wstring start) {
    std::wstring out;
    IFileOpenDialog* d = nullptr;
    if (FAILED(CoCreateInstance(CLSID_FileOpenDialog, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&d)))) return out;
    DWORD flags = 0;
    d->GetOptions(&flags);
    d->SetOptions(flags | FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM | FOS_PATHMUSTEXIST);
    while (!start.empty() && !Exists(start) && Parent(start).size() < start.size()) start = Parent(start);
    IShellItem* at = nullptr;
    if (SUCCEEDED(SHCreateItemFromParsingName(start.c_str(), nullptr, IID_PPV_ARGS(&at)))) {
        d->SetFolder(at);
        at->Release();
    }
    IShellItem* picked = nullptr;
    PWSTR path = nullptr;
    if (SUCCEEDED(d->Show(s.window)) && SUCCEEDED(d->GetResult(&picked)) && SUCCEEDED(picked->GetDisplayName(SIGDN_FILESYSPATH, &path))) out = Full(path);
    CoTaskMemFree(path);
    if (picked) picked->Release();
    d->Release();
    return out;
}

int MatchLanguage(std::wstring tag) {
    for (wchar_t& c : tag) c = c == L'_' ? L'-' : (wchar_t)towlower(c);
    std::vector<std::wstring> parts;
    for (size_t a = 0;;) {
        const size_t b = tag.find(L'-', a);
        parts.push_back(tag.substr(a, b == std::wstring::npos ? std::wstring::npos : b - a));
        if (b == std::wstring::npos) break;
        a = b + 1;
    }
    std::wstring lang = parts[0], region;
    if (lang == L"iw") lang = L"he";
    if (lang == L"in") lang = L"id";
    if (lang == L"tl") lang = L"fil";
    bool hant = false, hans = false;
    for (size_t i = 1; i < parts.size(); ++i) {
        if (parts[i].size() == 2 && iswalpha(parts[i][0]) && iswalpha(parts[i][1]) && region.empty()) region = parts[i];
        hant = hant || parts[i] == L"hant";
        hans = hans || parts[i] == L"hans";
    }
    if (lang == L"zh") region = hant || (!hans && (region == L"tw" || region == L"hk" || region == L"mo")) ? L"tw" : L"cn";
    const auto among = [&](const wchar_t* list) { return !region.empty() && wcsstr(list, (L" " + region + L" ").c_str()); };
    if (lang == L"en" && among(L" ag ai at au bb be bm bs bw bz cc ch ck cm cx cy cz de dg dk dm er es fi fj fk fm fr gb gd gg gh gi gm gs gy hk hu id ie il im in io it je jm ke ki kn"
                               L" ky lc lr ls mg mo ms mt mu mv mw my na nf ng nl no nr nu nz pg pk pl pn pt pw ro rw sb sc sd se sg sh si sk sl ss sx sz tc tk to tt tv tz ug vc vg vu ws za zm zw ")) region = L"gb";
    if (lang == L"pt" && among(L" ao ch cv fr gq gw lu mo mz pt st tl ")) region = L"pt";
    int plain = -1, any = -1;
    for (int i = 0; i < kLanguageCount; ++i) {
        std::wstring t = kLanguages[i].tag;
        for (wchar_t& c : t) c = (wchar_t)towlower(c);
        const size_t dash = t.find(L'-');
        if (t.substr(0, dash) != lang) continue;
        if (dash != std::wstring::npos && t.substr(dash + 1) == region) return i;
        if (dash == std::wstring::npos && plain < 0) plain = i;
        if (any < 0) any = i;
    }
    return plain >= 0 ? plain : any;
}

int SystemLanguage() {
    ULONG count = 0, size = 0;
    if (GetUserPreferredUILanguages(MUI_LANGUAGE_NAME, &count, nullptr, &size) && size) {
        std::wstring list(size, L'\0');
        if (GetUserPreferredUILanguages(MUI_LANGUAGE_NAME, &count, list.data(), &size))
            for (const wchar_t* t = list.c_str(); *t; t += wcslen(t) + 1)
                if (const int i = MatchLanguage(t); i >= 0) return i;
    }
    wchar_t name[LOCALE_NAME_MAX_LENGTH] = {};
    if (GetUserDefaultLocaleName(name, LOCALE_NAME_MAX_LENGTH))
        if (const int i = MatchLanguage(name); i >= 0) return i;
    return 0;
}

std::wstring LanguageFile() { return Join(Known(FOLDERID_RoamingAppData), std::wstring(AM_DEFAULT_NAME) + L"\\prefs\\language.properties"); }

int AppLanguage() {
    Handle h(CreateFileW(Long(LanguageFile()).c_str(), GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE, nullptr, OPEN_EXISTING, 0, nullptr));
    char buf[4096];
    DWORD n = 0;
    if (h.Valid() && ReadFile(h.Get(), buf, sizeof buf - 1, &n, nullptr)) {
        const std::string text(buf, n);
        for (size_t at = 0; at < text.size();) {
            size_t end = text.find('\n', at);
            if (end == std::string::npos) end = text.size();
            std::string line = text.substr(at, end - at);
            at = end + 1;
            while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) line.pop_back();
            if (line.rfind("tag=", 0) == 0)
                if (const int i = MatchLanguage(Widen(line.substr(4))); i >= 0) return i;
        }
    }
    return SystemLanguage();
}

void SaveLanguage(const wchar_t* tag) {
    const std::wstring file = LanguageFile();
    MakeParents(Parent(file));
    const std::string text = "tag=" + Narrow(tag) + "\n";
    Handle h(CreateFileW(Long(file).c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr));
    DWORD n = 0;
    if (!h.Valid() || !WriteFile(h.Get(), text.data(), (DWORD)text.size(), &n, nullptr)) Log(L"could not save the language: " + SystemMessage(GetLastError()));
    else Log(L"saved the language " + std::wstring(tag));
}

bool ChooseLanguage(Shared& s) {
    for (;;) {
        Screen q;
        q.look = Look::Question;
        q.kind = Kind::Language;
        q.headline = Tr(Id::ChooseLanguage);
        q.field = Lang().name;
        q.hint = Tr(Lang().app ? Id::LanguageHint : Id::NotInApp);
        q.primary = Tr(Id::Next);
        q.secondary = Tr(Id::Cancel);
        s.Show(q);
        const int c = s.WaitChoice();
        if (c < 100) return c == 1;
        g_lang = std::clamp(c - 100, 0, kLanguageCount - 1);
        Log(L"language " + std::wstring(Lang().tag));
    }
}

int ChooseFolder(Options& o, Shared& s, const Payload& p) {
    for (;;) {
        DWORD code = 0;
        const std::wstring why = Unusable(p, o.dir, code, false);
        const Room r = RoomFor(p, o.dir);
        const bool existed = Exists(Join(o.dir, kAppName)) || Exists(Join(o.dir, kListName));
        Screen q;
        q.look = Look::Question;
        q.kind = Kind::Folder;
        q.headline = Tr(Id::WhereTitle);
        q.field = o.dir;
        q.browse = Tr(Id::Browse);
        q.left = Say(Id::Needs, {{L"size", SizeText(r.need)}});
        if (r.known) {
            q.right = Say(Id::FreeOn, {{L"free", SizeText(r.free)}, {L"drive", Ltr(r.drive)}});
            if (r.total) {
                q.used = 1.0 - (double)r.free / (double)r.total;
                q.need = (double)r.need / (double)r.total;
            }
        }
        q.error = why;
        q.primary = Tr(existed ? Id::Reinstall : Id::Install);
        q.primaryOff = !why.empty();
        q.secondary = Tr(Id::Back);
        s.Show(q);
        const int c = s.WaitChoice();
        if (c == 1 && why.empty()) return 1;
        if (c == 2) return 2;
        if (c == 3) return 0;
        if (c != 4) continue;
        const std::wstring picked = PickFolder(s, Parent(o.dir));
        if (picked.empty()) continue;
        const std::wstring last = picked.substr(picked.find_last_of(L'\\') + 1);
        const bool ours = CompareStringOrdinal(last.c_str(), -1, o.name.c_str(), -1, TRUE) == CSTR_EQUAL || Exists(Join(picked, kAppName)) || Exists(Join(picked, kListName));
        o.dir = ours ? picked : Join(picked, o.name);
        Log(L"folder picked: " + o.dir);
    }
}

void PruneEmpty(const std::wstring& dir) {
    WIN32_FIND_DATAW fd;
    HANDLE f = FindFirstFileExW(Long(Join(dir, L"*")).c_str(), FindExInfoBasic, &fd, FindExSearchNameMatch, nullptr, 0);
    if (f != INVALID_HANDLE_VALUE) {
        do {
            const std::wstring name = fd.cFileName;
            if (name != L"." && name != L".." && (fd.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY) && !(fd.dwFileAttributes & FILE_ATTRIBUTE_REPARSE_POINT)) PruneEmpty(Join(dir, name));
        } while (FindNextFileW(f, &fd));
        FindClose(f);
    }
    RemoveDirectoryW(Long(dir).c_str());
}

void RemoveOwned(const std::wstring& dir) {
    std::set<std::wstring> known;
    ReadList(dir, known);
    std::vector<std::wstring> all;
    FilesUnder(dir, L"", all);
    int left = 0;
    for (const std::wstring& rel : all) {
        if (!OwnedByApp(rel, known)) continue;
        const std::wstring path = Long(Join(dir, rel));
        SetFileAttributesW(path.c_str(), FILE_ATTRIBUTE_NORMAL);
        if (!DeleteFileW(path.c_str())) ++left;
    }
    PruneEmpty(dir);
    Log(L"removed the install in " + dir + (left ? L", " + std::to_wstring(left) + L" files could not be deleted" : L""));
}

int Install(Options o, Shared& s, const Payload& p) {
    const std::wstring previous = InstalledDir(o.name);
    const int startLang = g_lang;
    if (!o.quiet) {
        for (int step = 0; step < 2;) {
            const int c = step == 0 ? (ChooseLanguage(s) ? 1 : 0) : ChooseFolder(o, s, p);
            if (c == 0) {
                Log(L"cancelled before installing");
                s.Quit();
                return 2;
            }
            step += c == 2 ? -1 : 1;
        }
    }
    const std::wstring root = o.dir, staging = root + L".new", old = root + L".old", name = Iso(o.name);
    Recover(root);
    const bool existed = Exists(Join(root, kAppName)) || Exists(Join(root, kListName));
    const std::wstring msi = Exists(Join(root, kAppName)) ? FindMsi(root) : L"";
    const std::wstring headline = Say(existed ? Id::Reinstalling : Id::Installing, {{L"name", name}});
    if (existed && !AskOlder(o, s, InstalledVersion(root), p.version)) {
        WriteResult(o.result, "fail a newer version is already installed");
        if (o.quiet) return Fault(o, s, Say(Id::NotInstalled, {{L"name", name}}), Tr(Id::NewerAlready));
        s.Quit();
        return 2;
    }
    Log(L"start install " + p.version + L" into " + root + L", files " + std::to_wstring(p.files.size()));
    bool msiRemoved = false;
    for (;;) {
        const bool present = Exists(root);
        s.Show(Working(headline, Tr(Id::Checking)));
        try {
            Verify(p);
            if (Exists(staging)) DeleteTree(staging);
            DWORD code = 0;
            if (const std::wstring why = Unusable(p, root, code); !why.empty()) throw Error(why, code);
            s.Show(Working(headline, L""));
            ULONGLONG t0 = GetTickCount64();
            Unpack(p, staging, s);
            Log(L"unpacked and checked in " + std::to_wstring(GetTickCount64() - t0) + L" ms");
            Screen w = Working(headline, L"");
            w.closable = false;
            if (present && !AskWhileRunning(o, s)) {
                DeleteTree(staging);
                s.Quit();
                return 2;
            }
            w.headline = Tr(Id::Finishing);
            w.detail = L"";
            s.Show(w);
            bool msiDesktop = false;
            int aside = 1;
            if (present && !msi.empty()) {
                const std::wstring msiLink = Join(Known(FOLDERID_Desktop), std::wstring(L"Open Motion Native.lnk")), target = LinkTarget(msiLink);
                msiDesktop = Exists(msiLink) && (target.empty() || StartsWithFolder(Full(target), root));
                aside = MoveRetry(root, old, 20000) ? 1 : 0;
                if (aside) {
                    const std::wstring keptLink = msiLink + L".keep";
                    const bool kept = msiDesktop && MoveFileExW(Long(msiLink).c_str(), Long(keptLink).c_str(), MOVEFILE_REPLACE_EXISTING);
                    msiRemoved = RemoveMsi(msi, root, Parent(g_log)) || msiRemoved;
                    if (kept && !MoveFileExW(Long(keptLink).c_str(), Long(msiLink).c_str(), MOVEFILE_REPLACE_EXISTING)) Log(L"could not put the desktop shortcut back: " + SystemMessage(GetLastError()));
                    if (!msiRemoved) HideMsi(msi);
                }
            } else if (present) {
                aside = MoveAside(o, s, root, staging, old, p);
            }
            if (!aside) {
                DWORD e = GetLastError();
                DeleteTree(staging);
                Fail(Say(Id::StillInUse, {{L"name", name}}) + L" " + SystemMessage(e) + InUse(root));
            }
            s.Show(w);
            if (aside == 1 && !PutInPlace(root, staging, old, p)) {
                DWORD e = GetLastError();
                if (present) MoveFileExW(Long(old).c_str(), Long(root).c_str(), 0);
                SetLastError(e);
                FailLast(L"Could not put the new version in place");
            }
            size_t gone = aside == 1 ? Missing(p, root) : SIZE_MAX;
            if (gone != SIZE_MAX) {
                if (MoveRetry(root, staging, 20000) && present) MoveRetry(old, root, 20000);
                Blocked(p.paths[gone], 0);
            }
            Log(L"swapped in " + std::to_wstring(GetTickCount64() - t0) + L" ms");
            WriteList(root, p);
            std::set<std::wstring> unkept;
            if (Exists(old)) {
                std::set<std::wstring> known;
                if (!ReadList(old, known)) for (const std::wstring& rel : p.paths) known.insert(Lower(rel));
                int kept = MoveFiles(old, root, AddedFiles(old, known), &unkept);
                if (kept) Log(L"kept " + std::to_wstring(kept) + L" files you added");
            }
            try {
                Register(o, p.version, p.header.rawTotal);
            } catch (const Error& e) {
                Log(L"could not update the Apps entry: " + e.message);
            }
            Associate(o);
            const std::vector<std::wstring> links = LinkPlaces(o);
            if (!existed || msiRemoved || !StartsWithFolder(LinkTarget(links[0]), root)) MakeLink(links[0], root);
            if (msiRemoved && msiDesktop) MakeLink(links[1], root);
            std::wstring note;
            if (!existed && !MakeLink(links[1], root)) note = Say(Id::NoDesktopLink, {{L"name", name}});
            if (g_lang != startLang && Lang().app) SaveLanguage(Lang().tag);
            WriteResult(o.result, "exit 0");
            if (!note.empty() && !o.quiet) {
                Screen d;
                d.look = Look::Done;
                d.headline = Say(Id::Installed, {{L"name", name}});
                d.detail = note;
                d.primary = Tr(Id::Close);
                s.Show(d);
                s.WaitChoice();
            }
            if (o.launch) {
                w.headline = Say(Id::Opening, {{L"name", name}});
                s.Show(w);
                TryLaunch(root);
                ULONGLONG end = GetTickCount64() + 60000;
                while (!AppWindowVisible(root) && GetTickCount64() < end) Sleep(100);
                Log(L"app window after " + std::to_wstring(GetTickCount64() - t0) + L" ms");
            } else if (!o.quiet && note.empty()) {
                Screen d;
                d.look = Look::Done;
                d.headline = Say(Id::Installed, {{L"name", name}});
                d.primary = Tr(Id::Close);
                s.Show(d);
                s.WaitChoice();
            }
            s.Quit();
            if (Exists(old)) DeleteTree(old, {}, unkept);
            if (!previous.empty() && CompareStringOrdinal(previous.c_str(), -1, root.c_str(), -1, TRUE) != CSTR_EQUAL && Exists(previous)) RemoveOwned(previous);
            Log(L"done");
            return 0;
        } catch (const Cancelled&) {
            Log(L"cancelled");
            s.Quit();
            DeleteTree(staging);
            return 2;
        } catch (const std::exception& x) {
            const Error* e = dynamic_cast<const Error*>(&x);
            if (Exists(staging)) DeleteTree(staging);
            const std::wstring message = e ? SpaceAfterFull(p, root, *e) : L"The installer stopped: " + Widen(x.what());
            const std::wstring title = Say(Id::NotInstalled, {{L"name", name}});
            if (e && e->code && !o.quiet && AskRetry(o, s, title, message)) continue;
            if (Exists(Join(root, kAppName)) && (msiRemoved || (!msi.empty() && FindMsi(root).empty()))) {
                const std::wstring version = InstalledVersion(root);
                try {
                    Register(o, version.empty() ? L"unknown" : version, 0);
                } catch (const Error&) {
                }
                MakeLink(LinkPlaces(o)[0], root);
                Associate(o);
            }
            WriteResult(o.result, "fail " + Narrow(message));
            if (e && e->code && !o.quiet) {
                s.Quit();
                return 1;
            }
            return Fault(o, s, title, message);
        }
    }
}

[[noreturn]] void StopInUse(const Options& o, const std::wstring& root, DWORD e) {
    const std::wstring who = Lockers(root);
    if (!who.empty()) ResultLine(o.result, "held by " + Narrow(who));
    StopWith(kInUse, Say(Id::FilesInUse, {{L"name", Iso(o.name)}}) + L"\n" + SystemMessage(e) + (who.empty() ? L"" : L"\n" + Say(Id::OpenIn, {{L"who", who}})));
}

const char* WriteFailure(const Error& e) {
    if (e.code == ERROR_DISK_FULL || e.code == ERROR_HANDLE_DISK_FULL) return kSpace;
    if (Security(e.code)) return kBlocked;
    return e.code ? kPlace : kPayload;
}

int Update(const Options& o, Shared& s) {
    const std::wstring root = o.dir, staging = root + L".new", old = root + L".old";
    const std::wstring logDir = o.log.empty() ? Parent(g_log) : Parent(o.log);
    const std::wstring name = Iso(o.name);
    Screen w = Working(Tr(Id::CheckingUpdate), L"");
    w.closable = false;
    s.Show(w);
    bool moved = false, msiRemoved = false, desktop = false;
    std::wstring msi, oldVersion;
    ULONGLONG t0 = GetTickCount64();
    try {
        try {
            Stage(o, "verify");
            Payload p;
            try {
                if (o.payload.empty()) Fail(L"No update file was given");
                p = ReadPayload(o.payload);
                Verify(p);
            } catch (const Error& e) {
                StopWith(kPayload, e.message);
            } catch (const std::exception&) {
                StopWith(kPayload, Tr(Id::UpdateDamaged));
            }
            Log(L"start update " + p.version + L" into " + root + L", files " + std::to_wstring(p.files.size()));
            w.headline = Say(Id::UpdatingTo, {{L"version", Iso(p.version)}});
            w.detail = L"";
            s.Show(w);
            Recover(root);
            if (!Exists(Join(root, kAppName))) StopWith(kPlace, Say(Id::NoAppIn, {{L"name", name}, {L"path", Ltr(root)}}));
            if (!Writable(Parent(root))) StopWith(kPlace, Say(Id::NotWritable, {{L"path", Ltr(Parent(root))}}));
            oldVersion = InstalledVersion(root);
            if (Exists(staging)) DeleteTree(staging);
            msi = FindMsi(root);
            try {
                NeedSpace(p, root);
                Unpack(p, staging, s);
            } catch (const Error& e) {
                if (Exists(staging)) DeleteTree(staging);
                StopWith(WriteFailure(e), SpaceAfterFull(p, root, e));
            }
            Log(L"unpacked in " + std::to_wstring(GetTickCount64() - t0) + L" ms");
            Stage(o, "close");
            w.detail = Say(Id::ClosingApp, {{L"name", name}});
            s.Show(w);
            if (o.waitPid) {
                Handle app(OpenProcess(SYNCHRONIZE, FALSE, o.waitPid));
                if (app.Valid() && WaitForSingleObject(app.Get(), 60000) == WAIT_TIMEOUT) {
                    Log(L"the app did not quit by itself");
                    if (AppWindowVisible(root)) {
                        PostClose(Running(root));
                        for (ULONGLONG end = GetTickCount64() + 10000; AppWindowVisible(root) && GetTickCount64() < end;) Sleep(100);
                        if (AppWindowVisible(root)) StopWith(kNoClose, Say(Id::DidNotClose, {{L"name", name}}));
                    }
                }
            }
            for (ULONGLONG end = GetTickCount64() + 3000; !Running(root).empty() && GetTickCount64() < end;) Sleep(100);
            if (!CloseAll(root)) StopWith(kNoClose, Say(Id::DidNotClose, {{L"name", name}}));
            w.headline = Tr(Id::Finishing);
            w.detail = L"";
            s.Show(w);
            if (!msi.empty()) {
                Stage(o, "msi");
                const std::wstring msiLink = Join(Known(FOLDERID_Desktop), std::wstring(L"Open Motion Native.lnk")), target = LinkTarget(msiLink);
                desktop = Exists(msiLink) && (target.empty() || StartsWithFolder(Full(target), root));
                if (!MoveRetry(root, old, 20000)) StopInUse(o, root, GetLastError());
                moved = true;
                const std::wstring keptLink = msiLink + L".keep";
                const bool kept = desktop && MoveFileExW(Long(msiLink).c_str(), Long(keptLink).c_str(), MOVEFILE_REPLACE_EXISTING);
                msiRemoved = RemoveMsi(msi, root, logDir);
                if (kept && !MoveFileExW(Long(keptLink).c_str(), Long(msiLink).c_str(), MOVEFILE_REPLACE_EXISTING)) Log(L"could not put the desktop shortcut back: " + SystemMessage(GetLastError()));
                if (!msiRemoved) HideMsi(msi);
            }
            Stage(o, "swap");
            bool files = false;
            if (!moved) {
                if (!MoveRetry(root, old, 5000)) {
                    Log(L"the app folder could not be renamed: " + SystemMessage(GetLastError()));
                    if (!SwapFiles(root, staging, old, p)) StopInUse(o, root, GetLastError());
                    files = true;
                }
                moved = true;
            }
            if (!files && !PutInPlace(root, staging, old, p)) {
                std::wstring why = SystemMessage(GetLastError());
                if (MoveRetry(old, root, 20000)) moved = false;
                StopWith(kPlace, L"Could not put the new version in place: " + why);
            }
            if (size_t gone = files ? SIZE_MAX : Missing(p, root); gone != SIZE_MAX) {
                MoveRetry(root, staging, 20000);
                StopWith(kBlocked, BlockedText(p.paths[gone]));
            }
            Log(L"swapped in " + std::to_wstring(GetTickCount64() - t0) + L" ms");
            WriteList(root, p);
            std::set<std::wstring> unkept;
            {
                std::set<std::wstring> known;
                if (!ReadList(old, known)) for (const std::wstring& rel : p.paths) known.insert(Lower(rel));
                int kept = MoveFiles(old, root, AddedFiles(old, known), &unkept);
                if (kept) Log(L"kept " + std::to_wstring(kept) + L" files you added");
            }
            Stage(o, "register");
            try {
                Register(o, p.version, p.header.rawTotal);
            } catch (const Error& e) {
                Log(L"could not update the Apps entry: " + e.message);
            }
            std::vector<std::wstring> links = LinkPlaces(o);
            if (msiRemoved || (msi.empty() && !StartsWithFolder(LinkTarget(links[0]), root))) MakeLink(links[0], root);
            if (msiRemoved && desktop) MakeLink(links[1], root);
            Associate(o);
            ResultLine(o.result, "ok " + Narrow(p.version));
            if (o.launch) {
                w.headline = Say(Id::Opening, {{L"name", name}});
                s.Show(w);
                TryLaunch(root);
                ULONGLONG end = GetTickCount64() + 60000;
                while (!AppWindowVisible(root) && GetTickCount64() < end) Sleep(100);
                Log(L"app window after " + std::to_wstring(GetTickCount64() - t0) + L" ms");
            }
            s.Quit();
            if (Exists(old)) DeleteTree(old, {}, unkept);
            Log(L"done");
            return 0;
        } catch (const Stop&) {
            throw;
        } catch (const Cancelled&) {
            throw;
        } catch (const std::exception& x) {
            const Error* e = dynamic_cast<const Error*>(&x);
            StopWith(kPlace, e ? e->message : Widen(x.what()));
        }
    } catch (const Stop& f) {
        Log(L"failed: " + Widen(f.reason) + L": " + f.detail);
        bool restored = !moved || Exists(root);
        if (!restored && Exists(old)) {
            restored = MoveRetry(old, root, 20000);
            if (!restored) Log(L"could not restore " + old + L" to " + root + L": " + SystemMessage(GetLastError()));
        }
        if (Exists(staging)) DeleteTree(staging);
        if (msiRemoved || (!msi.empty() && Exists(Join(root, kAppName)) && FindMsi(root).empty())) {
            try {
                Register(o, oldVersion.empty() ? L"unknown" : oldVersion, 0);
            } catch (const Error&) {
            }
            MakeLink(LinkPlaces(o)[0], root);
            Associate(o);
        }
        ResultLine(o.result, std::string("fail ") + f.reason);
        Screen fail;
        fail.look = Look::Failed;
        fail.headline = Tr(Id::UpdateFailed);
        fail.detail = f.detail + L"\n" + ((restored && Exists(Join(root, kAppName))) ? Tr(Id::StillInstalled) : (L"Previous version is at " + Ltr(old)));
        fail.closable = false;
        s.Show(fail);
        if (o.launch) {
            if (f.reason != kNoClose) WaitClosed(o.waitPid, root, 15000);
            TryLaunch(root);
        }
        Sleep(2500);
        s.Quit();
        return 1;
    } catch (const Cancelled&) {
        Log(L"cancelled");
        if (moved && !Exists(root) && Exists(old) && !MoveRetry(old, root, 20000))
            Log(L"could not restore " + old + L" to " + root + L": " + SystemMessage(GetLastError()));
        if (Exists(staging)) DeleteTree(staging);
        ResultLine(o.result, "fail the update was cancelled");
        if (o.launch) {
            WaitClosed(o.waitPid, root, 15000);
            TryLaunch(root);
        }
        s.Quit();
        return 2;
    }
}

std::wstring TempDir() {
    std::wstring tmp(MAX_PATH + 1, L'\0');
    tmp.resize(GetTempPathW((DWORD)tmp.size(), tmp.data()));
    return tmp;
}

std::wstring Park(const std::wstring& root) {
    const std::wstring self = SelfPath(), name = L"OpenMotionNativeSetup-" + std::to_wstring(GetCurrentProcessId()) + L".tmp";
    if (!StartsWithFolder(self, root)) return {};
    for (const std::wstring& dir : {TempDir(), Parent(root)})
        if (MoveFileExW(Long(self).c_str(), Long(Join(dir, name)).c_str(), MOVEFILE_REPLACE_EXISTING)) return Join(dir, name);
    Log(L"could not move the setup out of the app folder: " + SystemMessage(GetLastError()));
    return {};
}

void Sweep(const std::wstring& root) {
    const std::pair<std::wstring, const wchar_t*> places[] = {{TempDir(), L"OpenMotionNativeSetup-*.tmp"}, {TempDir(), L"OpenMotionNativeSetup-*.exe"}, {Parent(root), L"OpenMotionNativeSetup-*.tmp"}};
    for (const auto& [dir, pattern] : places) {
        WIN32_FIND_DATAW fd;
        HANDLE f = FindFirstFileW(Join(dir, pattern).c_str(), &fd);
        if (f == INVALID_HANDLE_VALUE) continue;
        do DeleteFileW(Join(dir, fd.cFileName).c_str());
        while (FindNextFileW(f, &fd));
        FindClose(f);
    }
}

int Uninstall(const Options& o, Shared& s) {
    const std::wstring root = o.dir, gone = root + L".remove";
    Log(L"uninstall " + root);
    Recover(root);
    const std::wstring listed = InstalledDir(o.name);
    const bool recorded = !listed.empty() && CompareStringOrdinal(listed.c_str(), -1, root.c_str(), -1, TRUE) == CSTR_EQUAL;
    if (!Exists(Join(root, kListName)) && !(recorded && Exists(Join(root, kSetupName))))
        return Fault(o, s, Say(Id::NotRemoved, {{L"name", Iso(o.name)}}), Say(Id::NotAnInstall, {{L"name", Iso(o.name)}, {L"path", Ltr(root)}}));
    if (!o.quiet) {
        Screen q;
        q.look = Look::Question;
        q.headline = Say(Id::RemoveTitle, {{L"name", Iso(o.name)}});
        q.detail = Tr(Id::RemoveDetail);
        q.primary = Tr(Id::Remove);
        q.secondary = Tr(Id::Cancel);
        s.Show(q);
        if (s.WaitChoice() != 1) {
            s.Quit();
            return 1;
        }
    }
    if (!AskWhileRunning(o, s)) {
        s.Quit();
        return 1;
    }
    Screen w = Working(Say(Id::Removing, {{L"name", Iso(o.name)}}), Tr(Id::RemovingFiles));
    w.closable = false;
    s.Show(w);
    int kept = 0;
    try {
        const bool driveRoot = root.size() == 3 && root[1] == L':' && root[2] == L'\\';
        if (driveRoot) {
            const std::wstring parked = Park(root);
            RemoveOwned(root);
            if (!parked.empty()) DeleteFileW(Long(parked).c_str());
        } else {
            if (Exists(gone)) DeleteTree(gone);
            if (Exists(root + L".new")) DeleteTree(root + L".new");
            const std::wstring parked = Park(root);
            if (Exists(root) && !MoveRetry(root, gone, 10000)) {
                DWORD e = GetLastError();
                if (!parked.empty()) MoveFileExW(Long(parked).c_str(), Long(Join(root, kSetupName)).c_str(), 0);
                Fail(L"Could not remove the app folder: " + SystemMessage(e) + InUse(root));
            }
            std::set<std::wstring> known;
            std::vector<std::wstring> added;
            std::set<std::wstring> unkept;
            ReadList(gone, known);
            added = AddedFiles(gone, known);
            if (!added.empty()) {
                if (CreateDirectoryW(Long(root).c_str(), nullptr)) {
                    kept = MoveFiles(gone, root, added, &unkept);
                    Log(L"kept " + std::to_wstring(kept) + L" files you added in " + root);
                } else unkept.insert(added.begin(), added.end());
            }
            uint64_t total = std::max<uint64_t>(1, CountFiles(gone)), done = 0;
            s.Progress(0, total);
            const bool deleted = DeleteTree(gone, [&] { s.Progress(++done, total); }, unkept);
            if (!deleted || (unkept.empty() && Exists(gone)))
                Fail(L"Could not remove all files in " + gone);
        }
        for (const std::wstring& l : LinkPlaces(o))
            if (StartsWithFolder(LinkTarget(l), root)) DeleteFileW(l.c_str());
        RegDeleteTreeW(HKEY_CURRENT_USER, UninstallKey(o).c_str());
        Unassociate(o);
        Log(L"removed");
    } catch (const Error& e) {
        return Fault(o, s, Say(Id::NotRemoved, {{L"name", Iso(o.name)}}), e.message);
    }
    if (!o.quiet) {
        Screen d;
        d.look = Look::Done;
        d.headline = Say(Id::Removed, {{L"name", Iso(o.name)}});
        d.detail = kept ? Say(Id::RemovedKept, {{L"path", Ltr(root)}}) : Tr(Id::RemovedPlain);
        d.primary = Tr(Id::Close);
        s.Show(d);
        s.WaitChoice();
    }
    s.Quit();
    return 0;
}

int Run(HINSTANCE instance) {
    Options o = Parse();
    if (o.probe) return 0;
    g_lang = o.mode == Mode::Install ? SystemLanguage() : AppLanguage();
    SetCurrentDirectoryW(Parent(SystemFile(L"x")).c_str());
    g_log = o.log.empty() ? Join(TempDir(), L"OpenMotionNative-setup.log") : o.log;
    USHORT process = 0, native = 0;
    if (IsWow64Process2(GetCurrentProcess(), &process, &native) && native != IMAGE_FILE_MACHINE_AMD64) Log(L"Windows runs this x64 setup on machine type " + std::to_wstring(native));
    Sweep(o.dir);
    CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    Shared s;
    s.title = o.name + (o.mode == Mode::Uninstall ? L" Uninstall" : (o.mode == Mode::Update ? L" Update" : L" Setup"));
    Payload p;
    std::wstring broken;
    if (o.mode == Mode::Install) {
        try {
            p = ReadPayload(o.payload.empty() ? SelfPath() : o.payload);
            s.version = p.version;
        } catch (const Error& e) {
            broken = e.message;
        } catch (const std::exception&) {
            broken = Tr(Id::Damaged);
        }
    }
    Handle lock(CreateMutexW(nullptr, FALSE, (L"Local\\OpenMotionNativeSetup-" + KeyName(o.name)).c_str()));
    if (lock.Valid() && WaitForSingleObject(lock.Get(), o.mode == Mode::Install ? 0 : 120000) == WAIT_TIMEOUT) {
        if (o.mode == Mode::Update) {
            Log(L"another update of " + o.dir + L" was still running");
            ResultLine(o.result, std::string("fail ") + kInUse, false, true);
            CoUninitialize();
            return 1;
        }
        HWND other = FindWindowW(L"OpenMotionNativeSetupWindow", nullptr);
        if (other) SetForegroundWindow(other);
        return 0;
    }
    if (o.mode == Mode::Update) ResultLine(o.result, "started", true);
    int code = 0;
    std::thread worker([&] {
        CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
        if (!broken.empty()) {
            WriteResult(o.result, "fail " + Narrow(broken));
            code = Fault(o, s, Say(Id::NotInstalled, {{L"name", Iso(o.name)}}), broken);
        } else {
            code = o.mode == Mode::Uninstall ? Uninstall(o, s) : (o.mode == Mode::Update ? Update(o, s) : Install(o, s, p));
        }
        s.Quit();
        CoUninitialize();
    });
    if (!o.quiet && RunWindow(instance, s) != 0) {
        Log(L"the setup window could not be shown");
        s.Headless();
    }
    worker.join();
    if (lock.Valid()) ReleaseMutex(lock.Get());
    if (o.mode == Mode::Uninstall && code == 0 && o.log.empty()) {
        std::lock_guard<std::mutex> l(g_logLock);
        DeleteFileW(g_log.c_str());
        g_log.clear();
    }
    CoUninitialize();
    return code;
}

}
}

int APIENTRY wWinMain(HINSTANCE instance, HINSTANCE, PWSTR, int) {
    try {
        return am::Run(instance);
    } catch (...) {
        return 3;
    }
}
