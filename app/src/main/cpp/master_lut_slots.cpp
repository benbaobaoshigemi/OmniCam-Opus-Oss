// Master LUT slots: two tables of the module's own, composed into the stock master BasicTone chain.
//
// The stock chain (libBasicTonePhoto, libCombineLut) merges, per frame, the style LMT, the SC table
// (影调 Cont / 饱和度 Sat) and the CWCM table (冷暖 CoWa / 青品 CyMa) into one table:
// CWCM(SC(LMT(x))). Capture then applies ODT (when on) and the vignette; preview applies nothing more.
// The slots make it Post(CWCM(SC(Pre(LMT(x))))):
//   * Pre, before every stock adjustment: shaping (对比度, later 高光 / 暗部亮度).
//   * Post, after them: colouring on the final colours (彩色 Fx 蓝, later 分离色调, 片基).
// A middle slot (between SC and CWCM) is not built: it would be the CWCM fuse's output, as Pre is
// for SC.
//
// Each slot is an ordered list of stages, each a function of HLG-coded P3 RGB in 0..1 that is the
// identity at its zero parameter. Stages run on the stock table's own entries, so there is no
// resampling beyond the stock merges.
//
// Capture (libBasicTonePhoto.so, BasicTone_OGL::loadContext): the merges go through
// BasicTone::MergeLutTet_resize(src, lut, dst, nSrc, nLut), planar tables, channel 0 fastest.
//   resize(LMT, SC∘CWCM, dst)   stock adjustments set        -> src Pre(LMT), dst Post(dst)
//   resize(LMT, ODT, dst)       stock adjustments all zero  -> src Post(Pre(LMT))
//   resize(dst, ODT, dst)       the ODT pass                -> untouched
//   load3DLut(LMT)              all zero, ODT off           -> src Post(Pre(LMT))
// The LMT buffer is cached across frames, so the slots work on copies.
// Preview (libCombineLut.so, Param_BasicTone_CPU::BasicToneProcessNext): MergeLutTet_resize2rgb(LMT,
// SC∘CWCM, dst, nSrc, nLut, begin, end), four threads over [begin, end), dst interleaved RGB. With
// every stock adjustment at zero the stock copies the LMT without a call; the Java half then applies
// Post(Pre()) to the returned table (MasterLutSlots.java).
#include <android/log.h>
#include <jni.h>
#include <dlfcn.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <functional>
#include <memory>
#include <map>
#include <array>
#include <mutex>
#include <string>
#include <vector>

#include "master_fx_blue.h"
#include "monopan_tone.h"
#include "soft_light_curve.h"
#include "native_hooks.h"

namespace {

constexpr char kTag[] = "MasterLutSlots";
constexpr char kRicohLmt[] = "/data/user/0/com.oplus.camera/files/ricoh_gr/lmt";

// BasicTone (libBasicTonePhoto.so, the ROM's own) table pointers.
constexpr size_t kLmtTable = 0xf50;
constexpr size_t kOdtTable = 0xf58;
constexpr size_t kScCwcmTable = 0xf60;

// Slot parameters, in MasterLutSlots.Param order.
enum Param { kContrast, kFxBlue, kMonoPan, kParamCount };

/** A cube of n³ RGB entries, planar, channel 0 fastest, as the stock tables. */
struct Cube {
    int n = 0;
    std::vector<float> v;

    // Tetrahedral interpolation, as BasicTone::MergeLutTet.
    void lookup(const float in[3], float out[3]) const {
        const int last = n - 1, plane = n * n * n;
        float f[3];
        int i0[3], i1[3];
        for (int c = 0; c < 3; ++c) {
            float x = std::clamp(in[c], 0.0f, 1.0f) * last;
            i0[c] = std::min(static_cast<int>(x), last);
            i1[c] = std::min(i0[c] + 1, last);
            f[c] = x - i0[c];
        }
        auto at = [&](int r, int g, int b, int c) { return v[c * plane + b * n * n + g * n + r]; };
        // Order the fractions; walk the cube's diagonal through the matching tetrahedron.
        int order[3] = {0, 1, 2};
        std::sort(order, order + 3, [&](int a, int b) { return f[a] > f[b]; });
        int idx[3] = {i0[0], i0[1], i0[2]};
        float weight = 1.0f - f[order[0]];
        for (int c = 0; c < 3; ++c) out[c] = weight * at(idx[0], idx[1], idx[2], c);
        for (int k = 0; k < 3; ++k) {
            idx[order[k]] = i1[order[k]];
            float w = f[order[k]] - (k < 2 ? f[order[k + 1]] : 0.0f);
            for (int c = 0; c < 3; ++c) out[c] += w * at(idx[0], idx[1], idx[2], c);
        }
    }
};

using Stage = std::function<void(float rgb[3])>;

struct Slots {
    std::array<int, kParamCount> requested{};
    int monoPan = 0;
    bool ready = true;
    std::vector<Stage> pre, post;
};

std::mutex slotsMutex;
std::shared_ptr<const Slots> current = std::make_shared<Slots>();

std::shared_ptr<const Slots> slots() {
    std::lock_guard<std::mutex> lock(slotsMutex);
    return current;
}

bool readCube(const std::string &path, int n, Cube &cube) {
    cube.n = n;
    cube.v.assign(3 * n * n * n, 0.0f);
    FILE *file = std::fopen(path.c_str(), "re");
    if (!file) return false;
    size_t read = std::fread(cube.v.data(), sizeof(float), cube.v.size(), file);
    std::fclose(file);
    return read == cube.v.size();
}

// 对比度: the Ricoh GR contrast, the Cont axis of the GR SC tables at Sat 0 (Lut3 / Lut4 / Lut5 for
// -100 / 0 / 100), blended between nodes as BasicTone::fuseUtilLut does.
bool contrastStage(int value, Stage &stage) {
    static std::mutex cacheMutex;
    static Cube low, zero, high;
    static bool loaded = false;
    {
        std::lock_guard<std::mutex> lock(cacheMutex);
        if (!loaded) {
            std::string root = kRicohLmt;
            loaded = readCube(root + "/SC16Lut3", 16, low) && readCube(root + "/SC16Lut4", 16, zero)
                     && readCube(root + "/SC16Lut5", 16, high);
            if (!loaded) {
                __android_log_print(ANDROID_LOG_ERROR, kTag, "GR SC tables missing under %s", kRicohLmt);
                return false;
            }
        }
    }
    float t = std::min(std::abs(value), 100) / 100.0f;
    auto blended = std::make_shared<Cube>(zero);
    const Cube &end = value < 0 ? low : high;
    for (size_t i = 0; i < blended->v.size(); ++i) blended->v[i] += t * (end.v[i] - zero.v[i]);
    stage = [blended](float rgb[3]) {
        float out[3];
        blended->lookup(rgb, out);
        std::copy(out, out + 3, rgb);
    };
    return true;
}


// MonoPan50 (Xiaomi M3): the LMT output is taken back to scene light along the master neutral curve, reduced to grey
// luma (.299 / .587 / .114) and written back as a grey HLG signal along the same curve (no tone change). The M3
// Gamma1774 tone, the vignette and the grain are applied to that grey frame in monopan_grain.cpp, in float with the
// 10-bit codes dithered: the tone stretches the highlights, and a table stage would leave holes between the codes.
float interpolate(const float *table, int count, float position) {
    position = std::clamp(position, 0.0f, float(count - 1));
    int i = std::min(static_cast<int>(position), count - 2);
    return table[i] + (table[i + 1] - table[i]) * (position - i);
}

// The preview (resize2Rgb, the Java half of the preview table) has no frame hook behind it: its stage carries the tone
// itself, as a table, with the grain's own tone shift. The capture's stage only turns grey.
thread_local bool previewStages = false;

void monoPanStage(float rgb[3], int variant) {
    float luma = 0;
    constexpr float weights[3] = {0.299f, 0.587f, 0.114f};
    for (int c = 0; c < 3; ++c) luma += weights[c] * interpolate(kSoftHlgToScene, kSoftCurveN, rgb[c] * (kSoftCurveN - 1));
    float grey;
    if (previewStages) {
        float code = interpolate(kM3Gamma, kM3GammaN, luma * (kM3GammaN - 1));
        const float *shift = kM3GrainShift[variant == 2 ? 1 : 0];
        code = std::clamp(code + interpolate(shift, 256, code * 255.0f) / 255.0f, 0.0f, 1.0f);
        grey = interpolate(kM3HlgOfDisplay, kM3DisplayN, code * (kM3DisplayN - 1));
    } else {
        float lo = std::exp2(kSoftLog2SceneMin);
        grey = luma <= lo ? std::max(luma, 0.0f) / lo * kSoftSceneToHlg[0]
                          : interpolate(kSoftSceneToHlg, kSoftCurveN,
                                        (std::log2(luma) - kSoftLog2SceneMin) / (kSoftLog2SceneMax - kSoftLog2SceneMin) * (kSoftCurveN - 1));
    }
    rgb[0] = rgb[1] = rgb[2] = grey;
}


std::shared_ptr<const Slots> build(const std::array<int, kParamCount> &values) {
    auto built = std::make_shared<Slots>();
    built->requested = values;
    Stage stage;
    if (values[kContrast] != 0) {
        if (contrastStage(values[kContrast], stage)) built->pre.push_back(stage);
        else built->ready = false;
    }
    if (values[kFxBlue] > 0) {
        float amount = static_cast<float>(values[kFxBlue]);
        built->post.push_back([amount](float rgb[3]) { fxblue::apply(amount, rgb); });
    }
    built->monoPan = values[kMonoPan];
    if (built->monoPan > 0)
        built->post.push_back([variant = built->monoPan](float rgb[3]) { monoPanStage(rgb, variant); });
    return built;
}

void run(const std::vector<Stage> &stages, float rgb[3]) {
    for (const Stage &stage : stages) stage(rgb);
}

// Applies the stages to entries [begin, end) of a planar cube of `count` entries, src to dst.
void applyPlanar(const std::vector<const std::vector<Stage> *> &chain, const float *src, float *dst,
                 int count, int begin, int end) {
    for (int i = begin; i < end; ++i) {
        float rgb[3] = {src[i], src[i + count], src[i + 2 * count]};
        for (const auto *stages : chain) run(*stages, rgb);
        dst[i] = rgb[0];
        dst[i + count] = rgb[1];
        dst[i + 2 * count] = rgb[2];
    }
}

void applyInterleaved(const std::vector<Stage> &stages, float *rgb, int begin, int end) {
    for (int i = begin; i < end; ++i) run(stages, rgb + 3 * i);
}

// ---- capture ----

using Resize = uintptr_t (*)(void *, float *, float *, float *, int, int);
using Load3D = uintptr_t (*)(void *, float *, void *, int);
Resize originalResize;
Load3D originalLoad3D;

float *field(void *object, size_t offset) {
    return *reinterpret_cast<float **>(static_cast<char *>(object) + offset);
}

uintptr_t resize(void *object, float *src, float *lut, float *dst, int nSrc, int nLut) {
    auto active = slots();
    if (!basicToneMasterFrame() || (active->pre.empty() && active->post.empty()) || src != field(object, kLmtTable)) {
        return originalResize(object, src, lut, dst, nSrc, nLut);
    }
    int count = nSrc * nSrc * nSrc;
    std::vector<float> input(3 * static_cast<size_t>(count));
    if (lut == field(object, kScCwcmTable)) {
        applyPlanar({&active->pre}, src, input.data(), count, 0, count);
        uintptr_t result = originalResize(object, input.data(), lut, dst, nSrc, nLut);
        applyPlanar({&active->post}, dst, dst, count, 0, count);
        return result;
    }
    if (lut == field(object, kOdtTable)) {
        applyPlanar({&active->pre, &active->post}, src, input.data(), count, 0, count);
        return originalResize(object, input.data(), lut, dst, nSrc, nLut);
    }
    return originalResize(object, src, lut, dst, nSrc, nLut);
}

uintptr_t load3D(void *object, float *src, void *dst, int n) {
    auto active = slots();
    if (!basicToneMasterFrame() || (active->pre.empty() && active->post.empty()) || src != field(object, kLmtTable)) {
        return originalLoad3D(object, src, dst, n);
    }
    int count = n * n * n;
    std::vector<float> input(3 * static_cast<size_t>(count));
    applyPlanar({&active->pre, &active->post}, src, input.data(), count, 0, count);
    return originalLoad3D(object, input.data(), dst, n);
}

// ---- preview ----

using Resize2Rgb = uintptr_t (*)(float *, float *, float *, int, int, int, int);
Resize2Rgb originalResize2Rgb;
std::recursive_mutex combineMutex;
std::atomic<void *> combineLibrary{nullptr};
std::atomic<bool> previewMaster{false};
std::atomic<bool> previewApplied{false};
std::atomic<bool> previewPlainAddress{false};
std::mutex previewStockMutex;
std::vector<float> previewStock;
int previewStockEdge = 0;
std::vector<float> previousStock;
int previousStockEdge = 0;
decltype(slots()) previousGradeSlots;
std::shared_ptr<const PlainPreviewGrade> preparedGrade;
int64_t buildingPreviewUpload = 0;
std::mutex previewPublicationMutex;
std::map<int64_t, std::shared_ptr<const PlainPreviewGrade>> preparedUploads;
std::shared_ptr<const AppliedMasterPreview> appliedPreview;

// The combiner lock spans begin/end. A single adjustment cube covers all preview
// looks; selecting another card or rebaking its scene A does not rebuild this cube.
std::shared_ptr<const PlainPreviewGrade> preparePlainPreviewGrade() {
    std::vector<float> stock;
    int stockEdge;
    {
        std::lock_guard<std::mutex> lock(previewStockMutex);
        stock.swap(previewStock);
        stockEdge = previewStockEdge;
        previewStockEdge = 0;
    }
    const auto active = slots();
    if (active == previousGradeSlots && stockEdge == previousStockEdge && stock == previousStock) return preparedGrade;
    previousGradeSlots = active;
    previousStockEdge = stockEdge;
    previousStock = stock;

    if (stock.empty() && active->pre.empty() && active->post.empty()) {
        return preparedGrade = {};
    }
    constexpr int n = 33, count = n * n * n;
    auto grade = std::make_shared<PlainPreviewGrade>();
    grade->edge = n;
    grade->rgba.resize(size_t(4) * count);
    std::vector<float> planar(size_t(3) * count), interleaved(size_t(3) * count);
    previewStages = true;
    for (int i = 0; i < count; ++i) {
        float rgb[3] = {float(i % n) / (n - 1), float(i / n % n) / (n - 1), float(i / (n*n)) / (n - 1)};
        run(active->pre, rgb);
        for (int c = 0; c < 3; ++c) {
            planar[i + c * count] = rgb[c];
            interleaved[i * 3 + c] = rgb[c];
        }
    }
    if (!stock.empty() && originalResize2Rgb)
        originalResize2Rgb(planar.data(), stock.data(), interleaved.data(), n, stockEdge, 0, count);
    applyInterleaved(active->post, interleaved.data(), 0, count);
    previewStages = false;
    for (int i = 0; i < count; ++i) {
        for (int c = 0; c < 3; ++c) {
            const float v = interleaved[3*i+c];
            grade->rgba[4*i+c] = std::isfinite(v) ? uint8_t(std::lround(std::clamp(v, 0.0f, 1.0f)*255.0f)) : 0;
        }
        grade->rgba[4*i+3] = 255;
    }
    return preparedGrade = std::move(grade);
}

uintptr_t resize2Rgb(float *src, float *lut, float *dst, int nSrc, int nLut, int begin, int end) {
    if (previewPlainAddress.load() && src && dst && nSrc > 1 && nSrc <= 128 && begin >= 0
        && end >= begin && end <= nSrc*nSrc*nSrc) {
        if (lut && nLut > 1 && nLut <= 128) {
            std::lock_guard<std::mutex> lock(previewStockMutex);
            if (previewStock.empty()) {
                previewStock.assign(lut, lut + size_t(3)*nLut*nLut*nLut);
                previewStockEdge = nLut;
            }
        }
        const int count = nSrc*nSrc*nSrc;
        std::vector<float> address(size_t(3)*(end-begin));
        for (int i=begin; i<end; ++i)
            for (int c=0; c<3; ++c) address[3*(i-begin)+c] = src[i+c*count];
        const auto result = originalResize2Rgb(src, lut, dst, nSrc, nLut, begin, end);
        std::copy(address.begin(), address.end(), dst+3*begin);
        return result;
    }
    auto active = slots();
    if (!previewMaster.load() || (active->pre.empty() && active->post.empty())) {
        return originalResize2Rgb(src, lut, dst, nSrc, nLut, begin, end);
    }
    previewApplied.store(true);
    previewStages = true;
    int count = nSrc * nSrc * nSrc;
    // Each call reads only its own [begin, end) of the three planes.
    std::unique_ptr<float[]> input(new float[3 * static_cast<size_t>(count)]);
    applyPlanar({&active->pre}, src, input.get(), count, begin, end);
    uintptr_t result = originalResize2Rgb(input.get(), lut, dst, nSrc, nLut, begin, end);
    applyInterleaved(active->post, dst, begin, end);
    previewStages = false;
    return result;
}

}  // namespace

bool monoPanSelected() { return slots()->monoPan > 0; }

int monoPanVariant() { return slots()->monoPan; }

void onLibraryLoadedForLutSlots(HookFunction hook, const char *name, void *handle) {
    if (std::strstr(name, "libBasicTonePhoto.so")) {
        hookExport(hook, handle, "_ZN9BasicTone18MergeLutTet_resizeEPfS0_S0_ii",
                   reinterpret_cast<void *>(resize), reinterpret_cast<void **>(&originalResize), kTag);
        hookExport(hook, handle, "_ZN13BasicTone_OGL9load3DLutIDhEEiPfPT_i",
                   reinterpret_cast<void *>(load3D), reinterpret_cast<void **>(&originalLoad3D), kTag);
    } else if ((std::strstr(name, "libCombineLutJni.so") || std::strstr(name, "libCombineLut.so"))) {
        // The camera loads the JNI wrapper. Its DT_NEEDED dependency is visible through
        // this handle even when the loader never reports a separate dlopen for the combiner.
        combineLibrary.store(handle);
        hookExport(hook, handle, "_Z22MergeLutTet_resize2rgbPfS_S_iiii",
                   reinterpret_cast<void *>(resize2Rgb), reinterpret_cast<void **>(&originalResize2Rgb), kTag);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_local_jiege_hook_masterlut_MasterLutSlots_nativeSetParams(JNIEnv *env, jclass, jintArray values) {
    if (!values) return;
    std::array<int, kParamCount> params{};
    jsize length = std::min<jsize>(env->GetArrayLength(values), kParamCount);
    env->GetIntArrayRegion(values, 0, length, params.data());
    if (env->ExceptionCheck()) return;
    params[kContrast] = std::clamp(params[kContrast], -100, 100);
    params[kFxBlue] = std::clamp(params[kFxBlue], 0, 100);
    params[kMonoPan] = params[kMonoPan] == 2 ? 2 : params[kMonoPan] > 0 ? 1 : 0;
    std::lock_guard<std::mutex> lock(slotsMutex);
    if (current->ready && current->requested == params) return;
    current = build(params);
}

extern "C" JNIEXPORT void JNICALL
Java_local_jiege_hook_masterlut_MasterLutSlots_nativePreviewBegin(JNIEnv *, jclass, jboolean master, jboolean plain, jlong uploadId) {
    combineMutex.lock();
    previewApplied.store(false);
    previewMaster.store(master);
    buildingPreviewUpload = master && plain ? uploadId : 0;
    previewPlainAddress.store(buildingPreviewUpload > 0);
    std::lock_guard<std::mutex> lock(previewStockMutex);
    previewStock.clear();
    previewStockEdge = 0;
}

// The returned preview table (interleaved RGB, size³ entries). When the stock skipped the merge (every
// stock adjustment at zero) it is the LMT itself, and the slots apply as Post(Pre()).
extern "C" JNIEXPORT void JNICALL
Java_local_jiege_hook_masterlut_MasterLutSlots_nativePreviewEnd(JNIEnv *env, jclass, jfloatArray table, jint size) {
    std::lock_guard<std::recursive_mutex> guard(combineMutex, std::adopt_lock);
    bool master = previewMaster.exchange(false);
    if (previewPlainAddress.exchange(false)) {
        const int64_t upload = buildingPreviewUpload;
        buildingPreviewUpload = 0;
        if (upload > 0) {
            auto grade = master && table ? preparePlainPreviewGrade() : nullptr;
            std::lock_guard<std::mutex> lock(previewPublicationMutex);
            if (master && table) preparedUploads.insert_or_assign(upload, std::move(grade));
            else preparedUploads.erase(upload);
            while (preparedUploads.size() > 16) preparedUploads.erase(preparedUploads.begin());
        }
        return;
    }
    auto active = slots();
    if (!master || previewApplied.load() || !table || (active->pre.empty() && active->post.empty())) return;
    jsize count = size * size * size;
    if (env->GetArrayLength(table) < 3 * count) return;
    jfloat *rgb = env->GetFloatArrayElements(table, nullptr);
    if (!rgb) return;
    previewStages = true;
    applyInterleaved(active->pre, rgb, 0, count);
    applyInterleaved(active->post, rgb, 0, count);
    previewStages = false;
    env->ReleaseFloatArrayElements(table, rgb, 0);
}

std::shared_ptr<const AppliedMasterPreview> appliedMasterPreview() {
    return std::atomic_load(&appliedPreview);
}

void commitMasterPreview(int64_t uploadId, std::string look) {
    std::lock_guard<std::mutex> lock(previewPublicationMutex);
    // Ordered even when the most recent successful host upload had no grade.
    // A zero-id reset clears candidate data without allowing an older upload
    // to overwrite a newer published host state.
    static int64_t lastCommittedUploadId = 0;
    if (uploadId > 0 && uploadId < lastCommittedUploadId) return;
    if (uploadId > 0) lastCommittedUploadId = uploadId;
    if (uploadId <= 0 || look.empty()) {
        std::atomic_store(&appliedPreview, std::shared_ptr<const AppliedMasterPreview>{});
        if (uploadId <= 0) preparedUploads.clear();
        return;
    }
    const auto previous = std::atomic_load(&appliedPreview);
    auto it = preparedUploads.find(uploadId);
    if (it == preparedUploads.end()) {
        std::atomic_store(&appliedPreview, std::shared_ptr<const AppliedMasterPreview>{});
        return;
    }
    if (previous && previous->uploadId == uploadId && previous->look == look && previous->grade == it->second) return;
    std::atomic_store(&appliedPreview, std::make_shared<const AppliedMasterPreview>(
            AppliedMasterPreview{uploadId, std::move(look), it->second}));
}
// The stock Java wrapper owns one global context. Each strip bake needs its own LMT directory.
extern "C" JNIEXPORT jfloatArray JNICALL
Java_local_jiege_hook_mastercolor_StripTables_combine(JNIEnv *env, jclass, jobjectArray paths,
        jintArray args, jfloatArray levels, jobjectArray options) {
    auto fail = [&](const char *reason) -> jfloatArray {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), reason);
        return nullptr;
    };
    void *library = combineLibrary.load();
    if (!library) return fail("CombineLut library not loaded");
    struct Init {
        const char *paths[3];
        int format, mode;
        const char *extra;
        int version;
        char reserved[244];
    } init{};
    struct Process {
        int legacy, controls[4];
        float levels[3];
        std::string options[64];
    } input{};
    struct Output { int edge; float *data; } output{};
    auto create = reinterpret_cast<int (*)(Init *, void **)>(dlsym(library, "CombineLut_Initialize"));
    auto run = reinterpret_cast<int (*)(Process *, Output *, void *)>(dlsym(library, "CombineLut_Process"));
    auto release = reinterpret_cast<void (*)(void *)>(dlsym(library, "CombineLut_Release"));
    if (!create || !run || !release) return fail("CombineLut exports missing");
    auto read = [&](jobjectArray a, int i) {
        jstring s = static_cast<jstring>(env->GetObjectArrayElement(a, i));
        if (!s) return std::string();
        const char *chars = env->GetStringUTFChars(s, nullptr);
        std::string value(chars);
        env->ReleaseStringUTFChars(s, chars);
        env->DeleteLocalRef(s);
        return value;
    };
    std::string names[4];
    for (int i = 0; i < 3; ++i) {
        names[i] = read(paths, i);
        init.paths[i] = names[i].c_str();
    }
    if (env->GetArrayLength(paths) == 4) {
        names[3] = read(paths, 3);
        init.extra = names[3].c_str();
    }
    jint values[7];
    env->GetIntArrayRegion(args, 0, 7, values);
    init.mode = values[0];
    init.format = values[1];
    init.version = values[2];
    std::copy_n(values + 3, 4, input.controls);
    env->GetFloatArrayRegion(levels, 0, 3, input.levels);
    if (options) for (int i = 0; i < std::min(64, env->GetArrayLength(options)); ++i)
        input.options[i] = read(options, i);
    void *ctx = nullptr;
    if (create(&init, &ctx) != 0 || !ctx) return fail("CombineLut_Initialize failed");
    jfloatArray table = nullptr;
    {
        std::lock_guard<std::recursive_mutex> lock(combineMutex);
        previewApplied.store(false);
        previewMaster.store(true);
        int result = run(&input, &output, ctx);
        previewMaster.store(false);
        if (result == 0 && output.data && output.edge > 0 && output.edge <= 128) {
            int count = output.edge * output.edge * output.edge;
            auto active = slots();
            if (!previewApplied.load()) {
                previewStages = true;
                applyInterleaved(active->pre, output.data, 0, count);
                applyInterleaved(active->post, output.data, 0, count);
                previewStages = false;
            }
            table = env->NewFloatArray(3 * count);
            env->SetFloatArrayRegion(table, 0, 3 * count, output.data);
        }
    }
    release(ctx);
    return table ? table : fail("CombineLut_Process returned no table");
}
