#include "../../app/src/main/cpp/meishe_lookup_routes.h"

#include <array>
#include <cassert>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

using meishe_lookup::BufferLayout;

// Independent transcription of d982895's three matched path contracts.
static bool oldCapturePath(const std::string &path, int family) {
    if ((family != 1 && family != 2) || path.find(',') != std::string::npos) return false;
    const auto slash = path.find_last_of("/\\");
    const auto start = slash == std::string::npos ? 0 : slash + 1;
    const char *prefix = family == 1 ? "mc_log_" : "mc_nikon_z8_";
    const size_t k = std::strlen(prefix);
    constexpr char suffix[] = ".cube.rgb.bin";
    constexpr size_t s = sizeof(suffix) - 1;
    return path.size() - start > k + s && path.compare(start, k, prefix) == 0
        && path.compare(path.size() - s, s, suffix) == 0;
}

static bool oldQuickPath(const std::string &path, int family, const std::string &look) {
    if (path.find(',') != std::string::npos) return false;
    const auto slash = path.find_last_of("/\\");
    const auto name = path.substr(slash == std::string::npos ? 0 : slash + 1);
    const auto stem = "mc_" + look;
    const std::string suffix = ".cube.rgb.bin";
    if (name.size() < stem.size() + suffix.size() || name.compare(0, stem.size(), stem) != 0
        || name.substr(name.size() - suffix.size()) != suffix) return false;
    const auto end = name.size() - suffix.size();
    if (family == 1) return end == stem.size() || name[stem.size()] == '_';
    return family == 2 && end > stem.size() + 1 && name[stem.size()] == '_';
}

static bool oldPreviewPath(const std::string &path, const std::string &look) {
    if (look.empty() || path.find(',') != std::string::npos) return false;
    const auto slash = path.find_last_of("/\\");
    const auto name = path.substr(slash == std::string::npos ? 0 : slash + 1);
    const auto stem = "mc_" + look;
    const std::string suffix = ".cube.rgb.bin";
    if (name.size() < stem.size() + suffix.size() || name.compare(0, stem.size(), stem) != 0
        || name.substr(name.size() - suffix.size()) != suffix) return false;
    const auto end = name.size() - suffix.size();
    return (look.compare(0, 4, "log_") == 0 && (end == stem.size() || name[stem.size()] == '_'))
        || (look == "nikon_z8" && end > stem.size() + 1 && name[stem.size()] == '_');
}

static bool oldCaptureLayout(BufferLayout i, BufferLayout o) {
    return (i.format == 0x36 || i.format == 0x7fa30c0a) && o.format == i.format
        && uint64_t(i.width)*i.height >= 4000000;
}

static bool oldQuickLayout(BufferLayout i, BufferLayout o, uint32_t w, uint32_t h) {
    return ((i.width == w && i.height == h) || (i.width == h && i.height == w))
        && o.width > 0 && o.height > 0 && (i.format == 0x36 || i.format == 0x7fa30c0a)
        && o.format == i.format && uint64_t(i.width)*i.height < 4000000
        && uint64_t(o.width)*o.height < 4000000;
}

int main() {
    int cases = 0;
    for (std::string dir : {"", "X:\\a\\", "/var/a/", "/cross,/path/", "a/\\b/"}) {
        for (std::string stem : {"", "mc_", "mc_log_", "mc_log_q", "mc_log_q2", "mc_nikon_z8", "MC_log_q"}) {
            for (std::string key : {"", "_", "_t", ",different", "00"}) {
                for (std::string ext : {"", ".cube.rgb.bin", ".cube.rgb.bin.tmp"}) {
                    const auto path = dir + stem + key + ext;
                    for (const int family : {0, 1, 2, 3}) {
                        auto name = meishe_lookup::singleFilterName(path);
                        assert(meishe_lookup::captureFilterMatches(name, family) == oldCapturePath(path, family));
                        ++cases;
                        for (std::string look : {"", "log_", "log_q", "nikon_z8", "nikon_z8_", "other"}) {
                            assert(meishe_lookup::selectedFilterMatches(name, family, look) == oldQuickPath(path, family, look));
                            assert(meishe_lookup::previewFilterMatches(path, look) == oldPreviewPath(path, look));
                            cases += 2;
                        }
                    }
                }
            }
        }
    }
    const std::array<std::array<uint32_t,2>, 8> shapes{{ {0,0}, {0,500}, {1920,1080},
        {1080,1920}, {1999,2000}, {2000,2000}, {2001,2000}, {0xffffffff,0xffffffff}}};
    for (const auto &in : shapes) for (const auto &out : shapes) for (const auto &latched : shapes) {
        for (uint32_t inFmt : {0u, 0x36u, 0x7fa30c0au}) for (uint32_t outFmt : {0u, 0x36u, 0x7fa30c0au}) {
            BufferLayout i{in[0],in[1],inFmt}, o{out[0],out[1],outFmt};
            assert(meishe_lookup::captureLayoutMatches(i,o) == oldCaptureLayout(i,o));
            assert(meishe_lookup::quickLayoutMatches(i,o,latched[0],latched[1]) == oldQuickLayout(i,o,latched[0],latched[1]));
            cases += 2;
        }
    }
    if (!oldCapturePath("mc_log_test.cube.rgb.bin", 1) || cases <= 10000) return 1;
    std::printf("%d route equivalence checks passed\n", cases);
}
