// GR port, native half.
//
// The GR mode reuses the professional (master) capture pipeline. GR frames are recognised by the
// gr_effect_size APS setting (63) and get:
//   * BasicTone: the GR LMT/SC/CWCM tree (staged by service.sh) instead of the host ODM tree;
//   * no artistic vignette from the V1 vignette parameters;
//   * the Meishe V1 filter node (clarity, vignette, grain), run with the GR capture mode.
// Master frames (capture mode 33) get the live master-colour LMT instead (master_color.cpp), unless
// files/jiege/mastercolor/off exists.
// Offsets are for the engine libraries of ROM 17.0.1.200 (libAlgoInterface.so).
#include <android/log.h>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <mutex>
#include <string>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>
#include <unordered_map>

#include "native_hooks.h"

namespace {

constexpr char kTag[] = "RicohGrPort";
constexpr char kGrLmtPath[] = "/data/user/0/com.oplus.camera/files/ricoh_gr/lmt";
constexpr char kGrLmtPrefix[] = "/data/user/0/com.oplus.camera/files/ricoh_gr/lmt/";
constexpr char kHostLmtPath[] = "/odm/etc/camera/basictone/lmt";
constexpr char kHostLmtPrefix[] = "/odm/etc/camera/basictone/lmt/";
constexpr uint32_t kGrCaptureMode = 37;
constexpr uint32_t kMasterCaptureMode = 33;
constexpr off_t kLut16Bytes = 16 * 16 * 16 * 3 * 4;
constexpr off_t kLut32Bytes = 32 * 32 * 32 * 3 * 4;

// Direct syscalls bypass pop_path_remap's libc wrappers, avoiding recursion inside grRemapPath.
bool statRaw(const char *path, struct stat &st) {
    return path && ::syscall(__NR_newfstatat, AT_FDCWD, path, &st, 0) == 0;
}

bool isDirRaw(const char *path) {
    struct stat st{};
    return statRaw(path, st) && S_ISDIR(st.st_mode);
}

bool hasRegularSizeRaw(const char *path, off_t expected) {
    struct stat st{};
    return statRaw(path, st) && S_ISREG(st.st_mode) && st.st_size == expected;
}

bool grLmtReady() {
    struct TableSpec {
        const char *prefix;
        off_t bytes;
    };
    static constexpr TableSpec kSpecs[] = {
        {"CWCM16Lut", kLut16Bytes},
        {"CWCM32Lut", kLut32Bytes},
        {"SC16Lut", kLut16Bytes},
        {"SC32Lut", kLut32Bytes},
    };
    char table[96];
    for (const auto &spec : kSpecs) {
        for (int i = 0; i < 9; ++i) {
            std::snprintf(table, sizeof(table), "%s%s%d", kGrLmtPrefix, spec.prefix, i);
            if (!hasRegularSizeRaw(table, spec.bytes)) return false;
        }
    }
    return isDirRaw("/data/user/0/com.oplus.camera/files/ricoh_gr/lmt/Photo/Sensor0")
        || isDirRaw("/odm/etc/camera/basictone/lmt/Photo/Sensor0");
}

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
uintptr_t (*originalLoadLut)(void *, int);

// getLmtParamsV1 runs per frame before BasicTone; remember which LUT tree belongs to each parameter
// block so processCore/loadLut (which no longer see the frame) can pick it.
enum Profile { kUnknown = -1, kHost = 0, kGr = 1, kMaster = 2 };
struct FrameProfile {
    Profile profile = kHost;
    bool master = false;  // a master capture, whatever LUT tree it uses
    MasterColorCapture capture;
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
    std::string look;
    float toneWeight = 1, colourWeight = 1;
    mastercolor::Params params;
    if (!gr && mode == kMasterCaptureMode && masterColorLook(look, toneWeight, colourWeight, params)) {
        // ProcessParam +0x3c is the frame CCT filled by getLmtParamsV1.
        int cct = *reinterpret_cast<int32_t *>(static_cast<char *>(parameters) + 0x3c);
        if (masterColorCaptureInfo(frame, cct, profile.capture)) {
            profile.capture.look = look;
            profile.capture.toneWeight = toneWeight;
            profile.capture.colourWeight = colourWeight;
            profile.capture.params = params;
            profile.profile = kMaster;
        }
    }
    std::lock_guard<std::mutex> lock(profileMutex);
    frameProfiles[parameters] = profile;
}

void getVigParams(void *parameters, void *frame, void *planes) {
    originalGetVigParams(parameters, frame, planes);
    uint32_t mode = *reinterpret_cast<uint32_t *>(static_cast<char *>(frame) + 0x18);
    bool monoPan = mode == kMasterCaptureMode && monoPanSelected();
    auto *enabled = static_cast<uint8_t *>(parameters) + 0x1a;
    if (mode == kMasterCaptureMode && !isGrFrame(frame) && !monoPan) {
        if (masterColorOpticalVignette()) {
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
    if (!isGrFrame(frame)) return originalFilterProcessV2(frame, stage);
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
            known = true;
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

uintptr_t loadLut(void *object, int mode) {
    char *lmtPath = static_cast<char *>(object) + 0x008;  // 256-byte path buffer
    // Intermediate ODT passes carry no profile; they keep the object's current LUTs unless GR LUTs became invalid.
    if (activeProfile != kUnknown) {
        int effectiveProfile = activeProfile;
        if (effectiveProfile == kGr && !grLmtReady()) {
            __android_log_print(ANDROID_LOG_WARN, kTag, "GR LMT unavailable under %s, falling back to host LMT", kGrLmtPath);
            effectiveProfile = kHost;
        }
        const char *desired = effectiveProfile == kGr ? kGrLmtPath
                            : effectiveProfile == kMaster ? activeMasterDir.c_str() : kHostLmtPath;
        if (std::strlen(desired) < 240 && std::strcmp(lmtPath, desired) != 0) {
            std::strcpy(lmtPath, desired);
            // The path is not part of the vendor cache key, so a profile switch forces a reload.
            *reinterpret_cast<int *>(static_cast<char *>(object) + 0xeb0) = -1;
            __android_log_print(ANDROID_LOG_INFO, kTag, "BasicTone profile=%s path=%s",
                                effectiveProfile == kGr ? "GR" : effectiveProfile == kMaster ? "master-colour" : "host", desired);
        }
    } else if (std::strcmp(lmtPath, kGrLmtPath) == 0 && !grLmtReady()) {
        std::strcpy(lmtPath, kHostLmtPath);
        *reinterpret_cast<int *>(static_cast<char *>(object) + 0xeb0) = -1;
        __android_log_print(ANDROID_LOG_WARN, kTag, "GR LMT became unavailable under %s, resetting to host LMT", kGrLmtPath);
    }
    return originalLoadLut(object, mode);
}

void hookAlgoInterface(HookFunction hook, void *handle) {
    if (!gAlgoInterfaceHandle) gAlgoInterfaceHandle = handle;
    if (originalGetLmtParams) return;
    const char *lmtSymbol = "_ZN7android14getLmtParamsV1ER12ProcessParamPNS_15AlgoProcessDataEi";
    Dl_info info{};
    void *lmtAddress = dlsym(handle, lmtSymbol);
    if (!lmtAddress || !dladdr(lmtAddress, &info)) return;
    // Same setting accessor that getLmtParamsV1 calls at 0x1fd438c.
    getSettingInt = reinterpret_cast<decltype(getSettingInt)>(
        static_cast<char *>(info.dli_fbase) + 0x15389cc);
    hookExport(hook, handle, lmtSymbol, reinterpret_cast<void *>(getLmtParams),
               reinterpret_cast<void **>(&originalGetLmtParams), kTag);
    hookExport(hook, handle, "_ZN7android19hdrTransformProcessEPNS_15AlgoProcessDataE", reinterpret_cast<void *>(hdrTransformProcess),
               reinterpret_cast<void **>(&originalHdrTransformProcess), kTag);
    hookExport(hook, handle, "_ZN7android22hdrTransformRefProcessEPNS_15AlgoProcessDataE", reinterpret_cast<void *>(hdrTransformRefProcess),
               reinterpret_cast<void **>(&originalHdrTransformRefProcess), kTag);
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
    if (originalProcessCore && originalLoadLut) return;
    // The X10 router exports getAlgoAPI only; its X9 backend keeps these BasicTone_OGL entries.
    const char *coreSymbol = "_ZN13BasicTone_OGL11processCoreEP5ImageS1_PvS2_";
    if (!dlsym(handle, coreSymbol)) return;
    hookExport(hook, handle, coreSymbol, reinterpret_cast<void *>(processCore),
               reinterpret_cast<void **>(&originalProcessCore), kTag);
    hookExport(hook, handle, "_ZN13BasicTone_OGL7loadLutE7CamMode",
               reinterpret_cast<void *>(loadLut), reinterpret_cast<void **>(&originalLoadLut), kTag);
}

}  // namespace

bool basicToneMasterFrame() {
    return activeMaster;
}

const char *grRemapPath(const char *path, char *buf, size_t n) {
    if (!path || std::strncmp(path, kGrLmtPrefix, sizeof(kGrLmtPrefix) - 1) != 0) return nullptr;
    const char *rel = path + sizeof(kGrLmtPrefix) - 1;
    while (rel[0] == '/' || (rel[0] == '.' && rel[1] == '/')) {
        rel += (rel[0] == '/') ? 1 : 2;
    }
    if (!*rel || !std::strcmp(rel, ".") || std::strstr(rel, "..") || std::strstr(rel, ".tmp")) return nullptr;
    // Palette LUTs stay out of the GR tree (same exclusion as service.sh).
    if (std::strncmp(rel, "LMTPhotoLut", 11) == 0 || std::strncmp(rel, "SCLut", 5) == 0) return nullptr;
    // GR's own 36 adjustment tables (SC16*, SC32*, CWCM*) come from files/ricoh_gr/lmt (service.sh or GrLmtFiles).
    if (std::strncmp(rel, "SC16", 4) == 0 || std::strncmp(rel, "SC32", 4) == 0 || std::strncmp(rel, "CWCM", 4) == 0) return nullptr;
    int written = std::snprintf(buf, n, "%s%s", kHostLmtPrefix, rel);
    if (written <= 0 || static_cast<size_t>(written) >= n) return nullptr;
    struct stat hostSt{};
    if (!statRaw(buf, hostSt)) return nullptr;
    // Subdirectories under lmt/ hold stock entries only; always serve read-only directory lookups from ODM
    // so an interrupted service.sh copy never hides stock files. For regular files, accept the local copy
    // only when its size matches the intact ODM copy.
    if (S_ISDIR(hostSt.st_mode)) return buf;
    struct stat localSt{};
    if (statRaw(path, localSt)) {
        if (S_ISREG(hostSt.st_mode)) {
            if (S_ISREG(localSt.st_mode) && localSt.st_size == hostSt.st_size) return nullptr;
        } else {
            return nullptr;
        }
    }
    return buf;
}

void onLibraryLoadedForGr(HookFunction hook, const char *name, void *handle) {
    if (std::strstr(name, "libAlgoInterface.so")) {
        hookAlgoInterface(hook, handle);
    } else if (std::strstr(name, "libBasicTonePhotoX9.so") || std::strstr(name, "libBasicTonePhoto.so")) {
        hookBasicTone(hook, handle);
    }
}
