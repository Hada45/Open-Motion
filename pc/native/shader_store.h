#pragma once

#include <map>
#include <mutex>
#include <string>
#include "include/gpu/ganesh/GrContextOptions.h"

class ShaderStore final : public GrContextOptions::PersistentCache {
public:
    static ShaderStore& shared();
    static void folder(const std::string& path, const std::string& version);
    bool open(const std::string& card);
    bool changed();
    void save(bool wait);
    sk_sp<SkData> load(const SkData& key) override;
    void store(const SkData& key, const SkData& data) override;

private:
    std::mutex lock;
    std::string path;
    std::map<std::string, std::string> kept;
    size_t bytes = 0;
    bool dirty = false;
};
