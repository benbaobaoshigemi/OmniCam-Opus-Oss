#pragma once

#include <cstddef>
#include <string>

namespace mastercolor {
inline constexpr char adobeFilterPrefix[] = "mc_adobe_";
inline constexpr int warmAnchor = 2856;
inline constexpr int middleAnchor = 3970;
inline constexpr int coolAnchor = 6504;

inline std::string filterFile(const std::string &id, int kelvin) {
    if (kelvin == 0 || kelvin == middleAnchor) return id;
    return "mc_" + std::to_string(kelvin) + "_" + id;
}

bool filterPath(const char *file, char *out, size_t size);
}
