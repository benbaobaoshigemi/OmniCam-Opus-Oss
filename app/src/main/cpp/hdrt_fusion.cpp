// HDRTransform's local fusion (TmcDownTransEF::odtFusionPro) bypass.
//
// The quick image and preview render the HLG frame through the master tone curve alone; the main
// image goes through HDRTransform processMasterV2, whose odtFusionPro (at 1K) takes the base from
// the tone-curve rendition and two pyramid detail levels from the linear rendition, adding ~8 %
// local contrast and pushing high-saturation bright colours (notably red) past sRGB.
//
// Skipping odtFusionPro copies `bright` directly to `out` so the main image matches the pointwise
// toneCurve + colorRestore model (exact inverse of master_core::invertOutput) while preserving UHDR.
// Triggered independently by:
//   - Master colour custom look active on the current HDRTransform frame (masterColorHdrFrameActive),
//   - Soft light's "关闭对比度增强" toggle when a replaced soft light is active (only after the same main frame completed the scatter).
#include <android/log.h>
#include <atomic>
#include <cstring>
#include <dlfcn.h>

#include "native_hooks.h"

namespace {

constexpr const char *kTag = "HdrtFusion";



using OdtFusionPro = int (*)(void *bright, void *dark, void *out, bool, bool);
using CopyTo = int (*)(const void *self, void *dst, const bool &blocking);

// Both HDRTransform libraries carry their own copy; the main image uses the Camera one.
template <int Lib>
struct FusionHook {
    static OdtFusionPro orig;
    static CopyTo copyTo;

    static int call(void *bright, void *dark, void *out, bool a, bool b) {
        const bool byMaster = masterColorHdrFrameActive(Lib == 1);
        int64_t shot = 0, timestamp = 0;
        const bool bySoft = Lib == 0 && masterColorActiveHdrIdentity(false, shot, timestamp) &&
                            captureSoftLightSkipsLocalContrast(shot, timestamp);
        if ((!byMaster && !bySoft) || !copyTo) return orig(bright, dark, out, a, b);
        bool blocking = true;
        int ret = copyTo(bright, out, blocking);
        __android_log_print(ANDROID_LOG_INFO, kTag, "odtFusionPro skipped (lib %d, copy %d, master=%d, soft=%d)",
                            Lib, ret, int(byMaster), int(bySoft));
        return 0;
    }

    static void install(HookFunction hook, const char *name, void *handle) {
        copyTo = reinterpret_cast<CopyTo>(dlsym(handle, "_ZNK9framework3ocl8CLBuffer6copyToERS1_RKb"));
        hookExport(hook, handle, "_ZN14TmcDownTransEF12odtFusionProERN9framework3ocl8CLBufferES3_S3_bb",
                   reinterpret_cast<void *>(&call), reinterpret_cast<void **>(&orig), kTag);
    }
};

template <int Lib> OdtFusionPro FusionHook<Lib>::orig = nullptr;
template <int Lib> CopyTo FusionHook<Lib>::copyTo = nullptr;

}  // namespace



void onLibraryLoadedForHdrtFusion(HookFunction hook, const char *name, void *handle) {
    if (std::strstr(name, "libOPAlgoCamHDRTransformCamera.so")) {
        FusionHook<0>::install(hook, name, handle);
    } else if (std::strstr(name, "libOPAlgoCamHDRTransformQuick.so")) {
        FusionHook<1>::install(hook, name, handle);
    }
}
