// GR port, native half.
//
// The GR mode reuses the professional (master) capture pipeline. GR frames are recognised by the
// gr_effect_size APS setting (63) and get:
//   * BasicTone: the GR LMT/SC/CWCM tree (staged by service.sh) instead of the host ODM tree;
//   * no artistic vignette from the V1 vignette parameters;
//   * the Meishe V1 filter node (clarity, vignette, grain), run with the GR capture mode.
// Master frames (capture mode 33) get the live master-colour LMT instead (master_color.cpp), unless
// files/jiege/mastercolor/off exists.
// Offsets are for the engine libraries of ROM 17.0.2.300 (libAlgoInterface.so, libBasicTonePhoto.so).
#include <android/log.h>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <string>
#include <unordered_map>

#include "native_hooks.h"

namespace {

constexpr char kTag[] = "RicohGrPort";
constexpr char kGrLmtPath[] = "/data/user/0/com.oplus.camera/files/ricoh_gr/lmt";
constexpr char kHostLmtPath[] = "/odm/etc/camera/basictone/lmt";
constexpr uint32_t kGrCaptureMode = 37;
constexpr uint32_t kMasterCaptureMode = 33;

// APS setting keys use libc++'s 24-byte short-string layout on this firmware.
struct alignas(8) SettingKey {
    uint8_t length;
    char text[23];
};
const SettingKey kGrSizeKey = {28, "gr_effect_size"};

int (*getSettingInt)(void *settings, const void *key, int fallback);
void (*originalGetLmtParams)(void *, void *, int);
void (*originalGetVigParams)(void *, void *, void *);
int (*originalFilterProcessV2)(void *, int);
int (*filterProcessV1)(void *, int);
int (*filterRegisterV1)(void *, int);
int (*filterUnregisterV1)(void *, int);
uintptr_t (*originalProcessCore)(void *, void *, void *, void *, void *);
uintptr_t (*originalLoadLut)(void *, int, const char *, bool);

// getLmtParamsV1 runs per frame before BasicTone; remember which LUT tree belongs to each parameter
// block so processCore/loadLut (which no longer see the frame) can pick it.
enum Profile { kUnknown = -1, kHost = 0, kGr = 1, kMaster = 2 };
struct FrameProfile {
    Profile profile = kHost;
    bool master = false;  // a master capture, whatever LUT tree it uses
    MasterColorCapture capture;
    std::chrono::steady_clock::time_point issued;
};
std::mutex profileMutex;
std::unordered_map<void *, FrameProfile> frameProfiles;
thread_local int activeProfile = kUnknown;
thread_local bool activeMaster = false;
thread_local std::string activeMasterDir;

bool isGrFrame(void *frame) {
    void *settings = *reinterpret_cast<void **>(static_cast<char *>(frame) + 0x8110);
    return getSettingInt(settings, &kGrSizeKey, 0) == 63;
}

void getLmtParams(void *parameters, void *frame, int stage) {
    bool gr = isGrFrame(frame);
    originalGetLmtParams(parameters, frame, stage);
    FrameProfile profile;
    profile.profile = gr ? kGr : kHost;
    uint32_t mode = *reinterpret_cast<uint32_t *>(static_cast<char *>(frame) + 0x18);
    profile.master = !gr && mode == kMasterCaptureMode;
    if (!gr && mode == kMasterCaptureMode && monoPanSelected()) {
        // The M3 vignette table is keyed by the frame's scene lux index.
        MasterColorCapture info;
        if (masterColorCaptureInfo(frame, *reinterpret_cast<int32_t *>(static_cast<char *>(parameters) + 0x3c), info) && info.luxIndex >= 0)
            monoPanSetFrameLux(info.luxIndex);
    }
    if (profile.master && masterColorSelection(masterColorShotId(frame), profile.capture, true)) {
        int cct = *reinterpret_cast<int32_t *>(static_cast<char *>(parameters) + 0x3c);
        if (masterColorCaptureInfo(frame, cct, profile.capture)) profile.profile = kMaster;
    }
    std::lock_guard<std::mutex> lock(profileMutex);
    profile.issued = std::chrono::steady_clock::now();
    // The vendor passes only the parameter block to processCore, not the shot. Do not retain
    // abandoned pointer addresses indefinitely. On ambiguous/expired handoff, keep stock.
    for (auto it = frameProfiles.begin(); it != frameProfiles.end();) {
        if (profile.issued - it->second.issued > std::chrono::seconds(2)) it = frameProfiles.erase(it);
        else ++it;
    }
    if (frameProfiles.size() >= 128 && frameProfiles.count(parameters) == 0) frameProfiles.clear();
    frameProfiles.insert_or_assign(parameters, std::move(profile));
}

void getVigParams(void *parameters, void *frame, void *planes) {
    originalGetVigParams(parameters, frame, planes);
    uint32_t mode = *reinterpret_cast<uint32_t *>(static_cast<char *>(frame) + 0x18);
    bool monoPan = mode == kMasterCaptureMode && monoPanSelected();
    auto *enabled = static_cast<uint8_t *>(parameters) + 0x1a;
    if (mode == kMasterCaptureMode && !isGrFrame(frame) && !monoPan) {
        MasterColorCapture capture;
        masterColorSelection(masterColorShotId(frame), capture);
        if (masterColorFilmPhysicalVignette(capture.look, capture.params)) {
            const bool nativeOn = *enabled != 0;
            masterColorSetNativeVignette(nativeOn);
            if (nativeOn) *enabled = 0;
        }
    }
    // MonoPan50 draws the M3 vignette itself (monopan_grain.cpp): the master switch decides whether, the stock one stays off.
    if (monoPan) monoPanSetVignette(*enabled != 0);
    if (isGrFrame(frame) || monoPan) *enabled = 0;
}

int withGrCaptureMode(int (*operation)(void *, int), void *frame, int stage) {
    auto *mode = reinterpret_cast<uint32_t *>(static_cast<char *>(frame) + 0x18);
    uint32_t previous = *mode;
    *mode = kGrCaptureMode;
    int result = operation(frame, stage);
    *mode = previous;
    return result;
}

int filterProcessV2(void *frame, int stage) {
    if (!isGrFrame(frame)) {
        const uint32_t mode = *reinterpret_cast<const uint32_t *>(static_cast<const char *>(frame) + 0x18);
        const int family = mode == kMasterCaptureMode ? masterColorPlainSplitFamily(frame) : 0;
        struct PlainSplitScope {
            int previous;
            explicit PlainSplitScope(int v) : previous(swapMasterPlainSplitFamily(v)) {}
            ~PlainSplitScope() { swapMasterPlainSplitFamily(previous); }
        } scope(family);
        MasterQuickSplit quick;
        const bool codedQuick = mode == kMasterCaptureMode && stage == 1 && masterColorQuickSplit(frame, quick);
        struct QuickSplitScope {
            const MasterQuickSplit *previous;
            explicit QuickSplitScope(const MasterQuickSplit *next) : previous(swapMasterQuickSplit(next)) {}
            ~QuickSplitScope() { swapMasterQuickSplit(previous); }
        } quickScope(codedQuick ? &quick : nullptr);
        return originalFilterProcessV2(frame, stage);
    }
    // Registration happens before gr_effect_size is attached, so the V1 node's whole lifecycle
    // is scoped to this call, where the frame is known to be GR. The per-image object is
    // consumed after capture; session and request modes are untouched.
    int registration = withGrCaptureMode(filterRegisterV1, frame, stage);
    if (registration != 0) return registration;
    int result = withGrCaptureMode(filterProcessV1, frame, stage);
    withGrCaptureMode(filterUnregisterV1, frame, stage);
    return result;
}

uintptr_t processCore(void *object, void *input, void *output, void *parameters, void *metadata) {
    int previous = activeProfile;
    bool previousMaster = activeMaster;
    std::string previousDir = activeMasterDir;
    activeProfile = kUnknown;
    activeMaster = false;
    FrameProfile profile;
    bool known = false;
    {
        std::lock_guard<std::mutex> lock(profileMutex);
        auto found = frameProfiles.find(parameters);
        if (found != frameProfiles.end()) {
            profile = found->second;
            known = std::chrono::steady_clock::now() - profile.issued <= std::chrono::seconds(2);
            frameProfiles.erase(found);
        }
    }
    if (known) {
        activeProfile = profile.profile;
        activeMaster = profile.master;
        if (profile.profile == kMaster) {
            // BasicTone_OGL::processCore logs Image +0 / +4 as the width and height.
            int width = *static_cast<int32_t *>(input), height = static_cast<int32_t *>(input)[1];
            activeMasterDir = masterColorCaptureDir(profile.capture, width, height);
            if (activeMasterDir.empty()) activeProfile = kHost;
        }
    }
    uintptr_t result = originalProcessCore(object, input, output, parameters, metadata);
    activeProfile = previous;
    activeMaster = previousMaster;
    activeMasterDir = previousDir;
    return result;
}

// The HDRTransform library sees buffers only; the node around it has the frame (hdr_master.cpp). The node table has two entries:
// the main image runs on the calling thread; the quick image (hdrTransformRefProcess) hands doHdrTransformRefProcess to a worker thread
// and waits for it, so its frame is published to every thread for the length of the call, one call at a time.
uintptr_t (*originalHdrTransformProcess)(void *);
uintptr_t (*originalHdrTransformRefProcess)(void *);

uintptr_t hdrTransformProcess(void *frame) {
    masterColorSetHdrFrame(frame);
    uintptr_t result = originalHdrTransformProcess(frame);
    masterColorSetHdrFrame(nullptr);
    return result;
}

uintptr_t hdrTransformRefProcess(void *frame) {
    static std::mutex quickMutex;
    std::lock_guard<std::mutex> lock(quickMutex);
    masterColorSetQuickHdrFrame(frame);
    uintptr_t result = originalHdrTransformRefProcess(frame);
    masterColorSetQuickHdrFrame(nullptr);
    return result;
}

// BasicTone_OGL::loadLut(CamMode, const char *paletteDirectory, bool): the second argument is the palette
// directory (object +0xa08) and stays the caller's. The LMT directory is the object's own 256-byte buffer.
constexpr size_t kLmtPathOffset = 0x008;
constexpr size_t kLoadedModeOffset = 0x10b8;  // the mode whose LUTs are loaded; the vendor cache key
uintptr_t loadLut(void *object, int mode, const char *paletteDirectory, bool flag) {
    // Intermediate ODT passes carry no profile; they keep the object's current LUTs.
    if (activeProfile != kUnknown) {
        char *lmtPath = static_cast<char *>(object) + kLmtPathOffset;
        const char *desired = activeProfile == kGr ? kGrLmtPath
                            : activeProfile == kMaster ? activeMasterDir.c_str() : kHostLmtPath;
        if (std::strlen(desired) < 240 && std::strcmp(lmtPath, desired) != 0) {
            std::strcpy(lmtPath, desired);
            // The path is not part of the vendor cache key, so a profile switch forces a reload.
            *reinterpret_cast<int *>(static_cast<char *>(object) + kLoadedModeOffset) = -1;
            __android_log_print(ANDROID_LOG_INFO, kTag, "BasicTone profile=%s path=%s",
                                activeProfile == kGr ? "GR" : activeProfile == kMaster ? "master-colour" : "host", desired);
        }
    }
    return originalLoadLut(object, mode, paletteDirectory, flag);
}

// HybridRaw dispatches ProProc to a GPU worker and waits for it. Keep the frame
// identity visible to that worker for the duration of the corresponding node.
struct RawStage {
    uintptr_t (*process)(void *);
    std::mutex mutex;
    std::shared_ptr<const MasterColorCapture> current;

    uintptr_t run(void *frame) {
        if (*reinterpret_cast<uint32_t *>(static_cast<char *>(frame) + 0x18) != kMasterCaptureMode || isGrFrame(frame))
            return process(frame);
        std::lock_guard<std::mutex> lock(mutex);
        auto capture = std::make_shared<MasterColorCapture>();
        capture->shotId = masterColorShotId(frame);
        masterColorSelection(capture->shotId, *capture);
        capture->timestamp = masterColorSensorTimestamp(frame);
        if (capture->look.rfind("film_", 0) == 0) masterColorCaptureInfo(frame, 0, *capture);
        std::atomic_store(&current, std::shared_ptr<const MasterColorCapture>(std::move(capture)));
        uintptr_t result = process(frame);
        std::atomic_store(&current, std::shared_ptr<const MasterColorCapture>{});
        return result;
    }
};
RawStage fullStage, liteStage;
uintptr_t processRaw(void *frame) { return fullStage.run(frame); }
uintptr_t processRawLite(void *frame) { return liteStage.run(frame); }

void hookAlgoInterface(HookFunction hook, void *handle) {
    if (!gAlgoInterfaceHandle) gAlgoInterfaceHandle = handle;
    const char *lmtSymbol = "_ZN7android14getLmtParamsV1ER12ProcessParamPNS_15AlgoProcessDataEi";
    Dl_info info{};
    void *lmtAddress = dlsym(handle, lmtSymbol);
    if (!lmtAddress || !dladdr(lmtAddress, &info)) return;
    // The setting accessor that getLmtParamsV1 calls five times (0x1fe0b0c ...).
    getSettingInt = reinterpret_cast<decltype(getSettingInt)>(
        static_cast<char *>(info.dli_fbase) + 0x15409cc);
    hookExport(hook, handle, lmtSymbol, reinterpret_cast<void *>(getLmtParams),
               reinterpret_cast<void **>(&originalGetLmtParams), kTag);
    hookExport(hook, handle, "_ZN7android19hdrTransformProcessEPNS_15AlgoProcessDataE", reinterpret_cast<void *>(hdrTransformProcess),
               reinterpret_cast<void **>(&originalHdrTransformProcess), kTag);
    hookExport(hook, handle, "_ZN7android22hdrTransformRefProcessEPNS_15AlgoProcessDataE", reinterpret_cast<void *>(hdrTransformRefProcess),
               reinterpret_cast<void **>(&originalHdrTransformRefProcess), kTag);
    hookExport(hook, handle, "_ZN7android24hybridRawProcessStageOneEPNS_15AlgoProcessDataE",
               reinterpret_cast<void *>(processRaw), reinterpret_cast<void **>(&fullStage.process), kTag);
    hookExport(hook, handle, "_ZN7android23hybridRawLiteProcessItfEPNS_15AlgoProcessDataE",
               reinterpret_cast<void *>(processRawLite), reinterpret_cast<void **>(&liteStage.process), kTag);
    filterProcessV1 = reinterpret_cast<decltype(filterProcessV1)>(
        dlsym(handle, "_ZN7android15doFilterProcessEPNS_15AlgoProcessDataEi"));
    filterRegisterV1 = reinterpret_cast<decltype(filterRegisterV1)>(
        dlsym(handle, "_ZN7android16doFilterRegisterEPNS_15AlgoProcessDataEi"));
    filterUnregisterV1 = reinterpret_cast<decltype(filterUnregisterV1)>(
        dlsym(handle, "_ZN7android18doFilterUnregisterEPNS_15AlgoProcessDataEi"));
    hookExport(hook, handle, "_ZN7android17doFilterProcessV2EPNS_15AlgoProcessDataEi",
               reinterpret_cast<void *>(filterProcessV2),
               reinterpret_cast<void **>(&originalFilterProcessV2), kTag);
    hookExport(hook, handle,
               "_ZN7android14getVigParamsV1ER12ProcessParamPNS_15AlgoProcessDataERK15ApsBufferPlanes",
               reinterpret_cast<void *>(getVigParams),
               reinterpret_cast<void **>(&originalGetVigParams), kTag);
}

void hookBasicTone(HookFunction hook, void *handle) {
    const char *coreSymbol = "_ZN13BasicTone_OGL11processCoreEP5ImageS1_PvS2_";
    if (!dlsym(handle, coreSymbol)) return;
    hookExport(hook, handle, coreSymbol, reinterpret_cast<void *>(processCore),
               reinterpret_cast<void **>(&originalProcessCore), kTag);
    hookExport(hook, handle, "_ZN13BasicTone_OGL7loadLutE7CamModePKcb",
               reinterpret_cast<void *>(loadLut), reinterpret_cast<void **>(&originalLoadLut), kTag);
}

}  // namespace

bool basicToneMasterFrame() {
    return activeMaster;
}

void onLibraryLoadedForCameraCapture(HookFunction hook, const char *name, void *handle) {
    if (std::strstr(name, "libAlgoInterface.so")) {
        hookAlgoInterface(hook, handle);
    } else if (std::strstr(name, "libBasicTonePhoto.so")) {
        hookBasicTone(hook, handle);
    }
}

std::shared_ptr<const MasterColorCapture> masterColorProProcCapture(bool lite) {
    return std::atomic_load(&(lite ? liteStage : fullStage).current);
}
