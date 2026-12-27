#include "shader_store.h"
#include <cstring>
#include <filesystem>
#include <fstream>
#include <thread>
#include "include/core/SkData.h"

namespace fs = std::filesystem;

namespace {

constexpr char kMark[8] = {'A', 'M', 'S', 'H', 'A', 'D', 'E', '1'};
constexpr size_t kMost = 64u << 20;
std::string Folder, Version;

uint64_t Sum(const std::string& text) {
    uint64_t hash = 1469598103934665603ull;
    for (const unsigned char c : text) hash = (hash ^ c) * 1099511628211ull;
    return hash;
}

fs::path Path(const std::string& text) { return fs::path(std::u8string(text.begin(), text.end())); }

void Put(std::string& out, const std::string& part) {
    const uint32_t size = (uint32_t)part.size();
    out.append(reinterpret_cast<const char*>(&size), sizeof size).append(part);
}

bool Take(const std::string& from, size_t& at, std::string& part) {
    uint32_t size = 0;
    if (from.size() - at < sizeof size) return false;
    std::memcpy(&size, from.data() + at, sizeof size);
    at += sizeof size;
    if (from.size() - at < size) return false;
    part.assign(from, at, size);
    at += size;
    return true;
}

void Write(const std::string& path, const std::string& body) {
    static std::mutex one;
    std::lock_guard<std::mutex> hold(one);
    std::error_code bad;
    const fs::path to = Path(path), part = Path(path + ".part");
    const uint64_t sum = Sum(body);
    {
        std::ofstream file(part, std::ios::binary | std::ios::trunc);
        file.write(kMark, sizeof kMark).write(reinterpret_cast<const char*>(&sum), sizeof sum).write(body.data(), (std::streamsize)body.size());
        file.flush();
        if (!file) { file.close(); fs::remove(part, bad); return; }
    }
    fs::rename(part, to, bad);
    if (bad) fs::remove(part, bad);
}

}

ShaderStore& ShaderStore::shared() {
    static ShaderStore& store = *new ShaderStore;
    return store;
}

void ShaderStore::folder(const std::string& path, const std::string& version) {
    Folder = path;
    Version = version;
}

bool ShaderStore::open(const std::string& card) {
    if (Folder.empty()) return false;
    std::lock_guard<std::mutex> hold(lock);
    const std::string name = "shaders-" + std::to_string(Sum(Version + "\n" + card)) + ".bin";
    const std::string mine = Folder + "/" + name;
    if (path == mine) return true;
    path = mine;
    kept.clear();
    bytes = 0;
    dirty = false;
    std::error_code bad;
    fs::create_directories(Path(Folder), bad);
    for (fs::directory_iterator it(Path(Folder), bad), end; !bad && it != end; it.increment(bad)) {
        const std::string other = it->path().filename().string();
        std::error_code left;
        if (other != name && other.rfind("shaders-", 0) == 0) fs::remove(it->path(), left);
    }
    std::ifstream file(Path(path), std::ios::binary | std::ios::ate);
    if (!file) return true;
    const auto size = (size_t)file.tellg();
    char mark[sizeof kMark] = {};
    uint64_t sum = 0;
    std::string body;
    if (size >= sizeof mark + sizeof sum && size <= 2 * kMost) {
        body.resize(size - sizeof mark - sizeof sum);
        file.seekg(0);
        file.read(mark, sizeof mark).read(reinterpret_cast<char*>(&sum), sizeof sum).read(body.data(), (std::streamsize)body.size());
    }
    if (!file || std::memcmp(mark, kMark, sizeof mark) != 0 || sum != Sum(body)) return true;
    std::string key, data;
    for (size_t at = 0; at < body.size();) {
        if (!Take(body, at, key) || !Take(body, at, data)) break;
        bytes += key.size() + data.size();
        kept[key] = data;
    }
    return true;
}

bool ShaderStore::changed() {
    std::lock_guard<std::mutex> hold(lock);
    return dirty;
}

void ShaderStore::save(bool wait) {
    std::string body, to;
    {
        std::lock_guard<std::mutex> hold(lock);
        if (!dirty || path.empty()) return;
        dirty = false;
        to = path;
        body.reserve(bytes + kept.size() * 8);
        for (const auto& [key, data] : kept) Put(body, key), Put(body, data);
    }
    if (wait) Write(to, body);
    else std::thread([to = std::move(to), body = std::move(body)] { Write(to, body); }).detach();
}

sk_sp<SkData> ShaderStore::load(const SkData& key) {
    std::lock_guard<std::mutex> hold(lock);
    const auto found = kept.find(std::string(static_cast<const char*>(key.data()), key.size()));
    return found == kept.end() ? nullptr : SkData::MakeWithCopy(found->second.data(), found->second.size());
}

void ShaderStore::store(const SkData& key, const SkData& data) {
    std::lock_guard<std::mutex> hold(lock);
    std::string name(static_cast<const char*>(key.data()), key.size()), value(static_cast<const char*>(data.data()), data.size());
    auto& entry = kept[name];
    if (entry == value) return;
    if (bytes + name.size() + value.size() > kMost) {
        if (entry.empty()) kept.erase(name);
        return;
    }
    bytes += value.size() + (entry.empty() ? name.size() : 0) - entry.size();
    entry = std::move(value);
    dirty = true;
}
