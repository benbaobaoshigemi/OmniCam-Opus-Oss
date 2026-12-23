#pragma once

#include <cstdint>
#include <string>
#include <string_view>

namespace meishe_lookup {

constexpr int kLogFamily = 1;
constexpr int kNikonFamily = 2;
constexpr uint64_t kFullCapturePixels = 4000000;
constexpr std::string_view kFilterSuffix = ".cube.rgb.bin";

struct BufferLayout {
    uint32_t width, height, format;
};

constexpr uint64_t pixelCount(BufferLayout frame) {
    return uint64_t(frame.width) * frame.height;
}

constexpr bool sameP010Format(BufferLayout in, BufferLayout out) {
    return (in.format == 0x36 || in.format == 0x7fa30c0a) && out.format == in.format;
}

// Capture recognizes the family of the latched shot; preview and quick use a concrete look.
inline std::string_view singleFilterName(std::string_view path) {
    if (path.find(',') != std::string_view::npos) return {};
    const auto slash = path.find_last_of("/\\");
    return slash == std::string_view::npos ? path : path.substr(slash + 1);
}

inline bool captureFilterMatches(std::string_view name, int family) {
    const auto prefix = family == kLogFamily ? std::string_view("mc_log_")
                      : family == kNikonFamily ? std::string_view("mc_nikon_z8_") : std::string_view{};
    return !prefix.empty() && name.size() > prefix.size() + kFilterSuffix.size()
        && name.substr(0, prefix.size()) == prefix
        && name.substr(name.size() - kFilterSuffix.size()) == kFilterSuffix;
}

inline bool selectedFilterMatches(std::string_view name, int family, std::string_view look) {
    std::string stem = "mc_";
    stem.append(look);
    if (name.size() < stem.size() + kFilterSuffix.size() || name.compare(0, stem.size(), stem) != 0
        || name.substr(name.size() - kFilterSuffix.size()) != kFilterSuffix) return false;
    const size_t end = name.size() - kFilterSuffix.size();
    if (family == kLogFamily) return end == stem.size() || name[stem.size()] == '_';
    return family == kNikonFamily && end > stem.size() + 1 && name[stem.size()] == '_';
}

inline bool previewFilterMatches(std::string_view path, std::string_view look) {
    if (look.empty()) return false;
    const int family = look.substr(0, 4) == "log_" ? kLogFamily : look == "nikon_z8" ? kNikonFamily : 0;
    return family && selectedFilterMatches(singleFilterName(path), family, look);
}

constexpr bool captureLayoutMatches(BufferLayout in, BufferLayout out) {
    return sameP010Format(in, out) && pixelCount(in) >= kFullCapturePixels;
}

constexpr bool quickLayoutMatches(BufferLayout in, BufferLayout out, uint32_t width, uint32_t height) {
    const bool inputMatches = (in.width == width && in.height == height) ||
                              (in.width == height && in.height == width);
    return inputMatches && out.width > 0 && out.height > 0 && sameP010Format(in, out)
        && pixelCount(in) < kFullCapturePixels && pixelCount(out) < kFullCapturePixels;
}

}  // namespace meishe_lookup
