// Master mode: live master-colour look (HNCS, Lumix, film, Canon, Darktable, Leica) in place of the stock master LMT.
//
// Capture (BasicTone, camera_capture_hooks.cpp): getLmtParams reads the frame's CCT, CCM and luxindex;
// processCore picks the path from the input size (thumbnail 1280x960 vs full); loadLut points the
// LMT directory at files/jiege/mastercolor/live/<key>, baked here on first use (master_core.cpp).
// Preview (CombineLut, MasterColor.java): the Java side writes live/<dir>/key.bin and points the
// LMT directory there; the libc path hooks bake it on the first LMTLut read.
// In a live directory LMTLut1..5 are served as LMTLut0 (the stock luma grid then interpolates
// between identical tables) unless the directory holds its own (blend mode, x8u), and every other name
// as the stock ODM lmt entry (SC / CWCM stay stock).
//
#include <android/log.h>
#include <camera/NdkCameraManager.h>
#include <camera/NdkCameraMetadataTags.h>
#include <dirent.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <jni.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <map>
#include <mutex>
#include <optional>
#include <sstream>
#include <string>
#include <string_view>
#include <thread>
#include <unordered_map>
#include <utility>
#include <vector>

#include "leica_capture.h"
#include "master_core.h"
#include "master_camera_id.h"
#include "native_hooks.h"
#include "capture_output_state.h"

void *gAlgoInterfaceHandle = nullptr;

namespace {

constexpr char kTag[] = "MasterColor";
constexpr char kRoot[] = "/data/user/0/com.oplus.camera/files/jiege/mastercolor";
constexpr char kLive[] = "/data/user/0/com.oplus.camera/files/jiege/mastercolor/live/";
constexpr char kStockLmt[] = "/odm/etc/camera/basictone/lmt/";
constexpr int kKeepDirs = 48;
constexpr int kPruneBatch = 32;
constexpr long long kKeepBytes = 192ll << 20;  // live directories are pruned past this much disk (blend tables are 19 MB each)
constexpr size_t kRecent = 8;                  // the directories most recently handed to the camera are never pruned

thread_local bool handlingMasterLutIo = false;  // bake I/O re-enters the libc path hooks
std::mutex bakeMutex;

bool exists(const std::string &path) {
    struct stat st{};
    return ::stat(path.c_str(), &st) == 0;
}

// Existence check that bypasses libc: the path hooks (pop_path_remap.cpp) call masterColorRemapPath from
// stat / access / open, so anything it uses must not go back through them (stat here recursed forever).
bool existsRaw(const char *path) {
    return ::syscall(__NR_faccessat, AT_FDCWD, path, F_OK) == 0;
}

bool ensureMasterColorEngineReady() {
    if (mastercolor::engineReady()) return true;
    static std::mutex initialization;
    static auto retryAfter = std::chrono::steady_clock::time_point::min();
    std::lock_guard<std::mutex> lock(initialization);
    if (mastercolor::engineReady()) return true;
    const auto now = std::chrono::steady_clock::now();
    if (now < retryAfter) return false;
    std::string error;
    if (mastercolor::loadEngine(std::string(kRoot) + "/hncs_engine.bin", &error)) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "engine ready");
        return true;
    }
    retryAfter = now + std::chrono::seconds(1);
    __android_log_print(ANDROID_LOG_ERROR, kTag, "engine unavailable, retryable: %s", error.c_str());
    return false;
}

void removeTree(const std::string &dir) {
    if (DIR *d = ::opendir(dir.c_str())) {
        while (dirent *e = ::readdir(d)) {
            if (!std::strcmp(e->d_name, ".") || !std::strcmp(e->d_name, "..")) continue;
            ::unlink((dir + "/" + e->d_name).c_str());
        }
        ::closedir(d);
    }
    ::rmdir(dir.c_str());
}

// Directories the camera was last pointed at (preview and capture): in use, whatever their age.
std::mutex recentMutex;
std::vector<std::string> recentDirs;

void markUsed(const std::string &dir) {
    std::lock_guard<std::mutex> lock(recentMutex);
    auto found = std::find(recentDirs.begin(), recentDirs.end(), dir);
    if (found != recentDirs.end()) recentDirs.erase(found);
    recentDirs.push_back(dir);
    if (recentDirs.size() > kRecent) recentDirs.erase(recentDirs.begin());
}

bool recentlyUsed(const std::string &dir) {
    std::lock_guard<std::mutex> lock(recentMutex);
    return std::find(recentDirs.begin(), recentDirs.end(), dir) != recentDirs.end();
}

// Keep recent tables and keys; an unbaked key may still be queued for preview loading. Oldest first once there are
// more than kKeepDirs directories or more than kKeepBytes on disk; directories in use and those younger than a
// minute stay.
void pruneNow() {
    struct Entry { long time; long long bytes; std::string path; };
    std::vector<Entry> dirs;
    const long now = ::time(nullptr);
    long long total = 0;
    if (DIR *d = ::opendir(kLive)) {
        while (dirent *e = ::readdir(d)) {
            if (e->d_name[0] == '.') continue;
            std::string path = std::string(kLive) + e->d_name;
            struct stat table{}, key{};
            bool haveTable = ::stat((path + "/LMTLut0").c_str(), &table) == 0;
            bool haveKey = ::stat((path + "/key.bin").c_str(), &key) == 0;
            if (!haveTable && !haveKey) continue;
            long long bytes = haveTable ? table.st_size : 0;
            struct stat more{};
            if (haveTable && ::stat((path + "/LMTLut1").c_str(), &more) == 0) bytes *= 6;   // blend mode: LMTLut0..5
            long time = std::max(haveTable ? long(table.st_mtime) : 0L, haveKey ? long(key.st_mtime) : 0L);
            dirs.push_back({time, bytes, path});
            total += bytes;
        }
        ::closedir(d);
    }
    if (dirs.size() <= size_t(kKeepDirs) && total <= kKeepBytes) return;
    std::sort(dirs.begin(), dirs.end(), [](const Entry &a, const Entry &b) { return a.time < b.time; });
    size_t count = dirs.size();
    int removed = 0;
    for (const Entry &entry : dirs) {
        if ((count <= size_t(kKeepDirs) && total <= kKeepBytes) || removed >= kPruneBatch) break;
        // A capture table is read a moment after it is baked; a preview table is superseded by the next one, so
        // only the directories most recently handed to the camera are kept (the preview bakes about twice a second).
        bool preview = entry.path[sizeof(kLive) - 1] == 'p';
        if ((!preview && now - entry.time <= 60) || recentlyUsed(entry.path)) continue;
        removeTree(entry.path);
        total -= entry.bytes;
        --count;
        ++removed;
    }
}

// Pruning deletes up to a few dozen files: not on a camera thread, never two at once.
void prune() {
    static std::atomic_flag running = ATOMIC_FLAG_INIT;
    if (running.test_and_set()) return;
    std::thread([] {
        handlingMasterLutIo = true;   // its stat calls go through the path hooks
        pruneNow();
        running.clear();
    }).detach();
}

bool writeFile(const std::string &path, const std::vector<float> &lut) {
    int fd = ::open(path.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0660);
    bool ok = fd >= 0;
    const char *bytes = reinterpret_cast<const char *>(lut.data());
    size_t left = lut.size() * sizeof(float);
    while (ok && left > 0) {
        ssize_t n = ::write(fd, bytes, left);
        if (n <= 0) ok = false; else { bytes += n; left -= size_t(n); }
    }
    if (fd >= 0) ::close(fd);
    return ok;
}

// Writes LMTLut0 (replacement) or LMTLut0..5 (blend, or a look with slot tables) one table at a time into a
// temporary directory; commit() renames LMTLut0 last, so its presence means the directory is complete.
class TableWriter {
public:
    explicit TableWriter(const std::string &dir) : dir_(dir), tmp_(dir + ".tmp" + std::to_string(::gettid())) {
        removeTree(tmp_);
        ok_ = ::mkdir(tmp_.c_str(), 0770) == 0;
    }
    ~TableWriter() { removeTree(tmp_); }
    bool add(size_t slot, const std::vector<float> &table) {
        ok_ = ok_ && writeFile(tmp_ + "/LMTLut" + std::to_string(slot), table);
        if (ok_) count_ = std::max(count_, slot + 1);
        return ok_;
    }
    bool commit() {
        bool ok = ok_ && count_ > 0;
        if (ok) {
            if (::mkdir(dir_.c_str(), 0770) != 0 && !exists(dir_)) ok = false;
            for (size_t i = count_; ok && i-- > 0;) {
                std::string name = "/LMTLut" + std::to_string(i);
                ok = ::rename((tmp_ + name).c_str(), (dir_ + name).c_str()) == 0;
            }
        }
        return ok;
    }

private:
    std::string dir_, tmp_;
    size_t count_ = 0;
    bool ok_ = false;
};

// Bakes dir/LMTLut0 for key unless present. Caller holds no lock.
bool ensure(const std::string &dir, const mastercolor::Key &key) {
    markUsed(dir);
    if (exists(dir + "/LMTLut0")) return true;
    if (!ensureMasterColorEngineReady()) return false;
    std::unique_lock<std::mutex> lock(bakeMutex);
    if (exists(dir + "/LMTLut0")) return true;
    ::mkdir(kRoot, 0770);
    ::mkdir(kLive, 0770);
    auto start = std::chrono::steady_clock::now();
    unsigned threads = std::max(2u, std::min(8u, std::thread::hardware_concurrency()));
    std::vector<std::vector<float>> looks;
    bool ok = mastercolor::lookTables(key, looks, int(threads));
    TableWriter writer(dir);
    size_t slots = 0;
    const size_t mid = (size_t(32) * mastercolor::kLutSize + 32) * mastercolor::kLutSize + 32;
    float centre = 0;
    auto sink = [&](int slot, const std::vector<float> &table) {
        slots = std::max(slots, size_t(slot) + 1);
        if (slot == 0) centre = table[mid];
        return writer.add(size_t(slot), table);
    };
    if (ok && key.blended()) ok = mastercolor::blendWithStock(key, looks, kStockLmt, sink, int(threads));
    else if (ok) for (size_t i = 0; ok && i < looks.size(); i++) ok = sink(int(i), looks[i]);
    ok = ok && writer.commit();
    long ms = long(std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - start).count());
    if (ok) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "baked %s in %ld ms (node 0.5 -> %.4f, %zu table%s, tone %.2f colour %.2f)", dir.c_str(), ms,
                            double(centre), slots, slots == 1 ? "" : "s", key.toneWeight, key.colourWeight);
    } else {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "bake FAILED for %s", dir.c_str());
    }
    lock.unlock();
    if (ok) prune();
    return ok;
}

// ---------------------------------------------------------------- frame metadata
struct RoEntry {
    size_t index;
    uint32_t tag;
    uint8_t type;
    size_t count;
    const void *data;
};
using FindEntry = int (*)(const void *, uint32_t, RoEntry *);

std::string readLibcxxString(const uint8_t *s) {
    if ((s[0] & 1) == 0) return std::string(reinterpret_cast<const char *>(s + 1), s[0] >> 1);
    size_t size;
    const char *data;
    std::memcpy(&size, s + 8, 8);
    std::memcpy(&data, s + 16, 8);
    return size < 4096 && data ? std::string(data, size) : std::string();
}

// libc++ std::map<std::string, unsigned> in-order walk: node {left, right, parent, color, pair}.
void readTagNames(const void *mapObject, std::unordered_map<std::string, uint32_t> &out) {
    if (!mapObject) return;
    const uint8_t *m = static_cast<const uint8_t *>(mapObject);
    const uint8_t *end = m + 8;
    const uint8_t *node;
    size_t size;
    std::memcpy(&node, m, 8);
    std::memcpy(&size, m + 16, 8);
    for (size_t guard = 0; node && node != end && guard < size + 1 && guard < 20000; guard++) {
        uint32_t tag;
        std::memcpy(&tag, node + 32 + 24, 4);
        out.emplace(readLibcxxString(node + 32), tag);
        const uint8_t *right;
        std::memcpy(&right, node + 8, 8);
        if (right) {
            node = right;
            for (const uint8_t *left; std::memcpy(&left, node, 8), left;) node = left;
        } else {
            for (;;) {
                const uint8_t *parent, *parentLeft;
                std::memcpy(&parent, node + 16, 8);
                std::memcpy(&parentLeft, parent, 8);
                if (parentLeft == node) { node = parent; break; }
                node = parent;
                if (node == end) break;
            }
        }
    }
}

struct FrameMeta {
    FindEntry find = nullptr;
    const void *metadata = nullptr;
    const std::unordered_map<std::string, uint32_t> *names = nullptr;

    const RoEntry *get(const char *name, RoEntry &e) const {
        auto it = names->find(name);
        if (it == names->end() || find(metadata, it->second, &e) != 0 || e.count == 0 || !e.data) return nullptr;
        return &e;
    }
};

std::mutex namesMutex;
std::unordered_map<const void *, std::unordered_map<std::string, uint32_t>> namesCache;

bool frameMeta(void *frame, FrameMeta &m) {
    if (!gAlgoInterfaceHandle) return false;
    static FindEntry find = reinterpret_cast<FindEntry>(::dlsym(gAlgoInterfaceHandle, "find_camera_metadata_ro_entry"));
    m.find = find;
    m.metadata = *reinterpret_cast<void **>(static_cast<char *>(frame) + 0xff8);
    const void *names = *reinterpret_cast<void **>(static_cast<char *>(frame) + 0x1180);
    if (!m.find || !m.metadata || !names) return false;
    std::lock_guard<std::mutex> lock(namesMutex);
    auto &map = namesCache[names];
    if (map.empty()) readTagNames(names, map);
    m.names = &map;
    return !map.empty();
}

// The scene front stage profile of a physical camera. Camera2 characteristics are read once per physical ID,
// never per zoom ratio or the logical ID; the lens is named by its 35 mm equivalent focal length.
bool cameraLens(const std::string &id, std::string &lens) {
    static std::mutex mutex;
    static std::unordered_map<std::string, std::string> cache;
    static std::unordered_map<std::string, std::chrono::steady_clock::time_point> failed;   // retried after a pause, not every frame
    static ACameraManager *manager = nullptr;
    std::lock_guard<std::mutex> lock(mutex);
    auto found = cache.find(id);
    if (found != cache.end()) { lens = found->second; return true; }
    auto now = std::chrono::steady_clock::now();
    auto miss = failed.find(id);
    if (miss != failed.end() && now - miss->second < std::chrono::seconds(2)) return false;
    if (!manager) manager = ACameraManager_create();
    if (!manager) return false;
    ACameraMetadata *metadata = nullptr;
    bool ok = ACameraManager_getCameraCharacteristics(manager, id.c_str(), &metadata) == ACAMERA_OK;
    if (ok) {
        ACameraMetadata_const_entry e;
        // A logical camera's characteristics describe only its default physical sensor; the front camera has no profile.
        ok = ACameraMetadata_getConstEntry(metadata, ACAMERA_LOGICAL_MULTI_CAMERA_PHYSICAL_IDS, &e) != ACAMERA_OK &&
             ACameraMetadata_getConstEntry(metadata, ACAMERA_LENS_FACING, &e) == ACAMERA_OK && e.count == 1 &&
             e.data.u8[0] == ACAMERA_LENS_FACING_BACK;
        double focal = 0, width = 0, height = 0;
        ok = ok && ACameraMetadata_getConstEntry(metadata, ACAMERA_LENS_INFO_AVAILABLE_FOCAL_LENGTHS, &e) == ACAMERA_OK &&
             e.count >= 1 && (focal = e.data.f[0]) > 0;
        ok = ok && ACameraMetadata_getConstEntry(metadata, ACAMERA_SENSOR_INFO_PHYSICAL_SIZE, &e) == ACAMERA_OK &&
             e.count == 2 && (width = e.data.f[0]) > 0 && (height = e.data.f[1]) > 0;
        ACameraMetadata_free(metadata);
        ok = ok && mastercolor::sceneLensFor(focal * 43.2666 / std::hypot(width, height), lens);
    }
    if (ok) cache.emplace(id, lens);
    else failed[id] = now;
    return ok;
}

// The original capture timestamp and elapsedRealtimeNanos share a clock within one boot. Persist changes
// so a restarted camera can still finish an older shot, even after further selections.
std::mutex selectionMutex;
struct Selection {
    mastercolor::Key key;
    std::vector<uint8_t> settings;
};
// A boundary ends the preceding selection. It carries no style or preset.
constexpr uint32_t kEndSelection = UINT32_MAX;
std::map<int64_t, std::optional<Selection>> selections;
// Map nodes stay valid across later selections. Only the master BasicTone node registers shots.
struct PendingPreset {
    const Selection *selection;
    double gainMapMax = 0;
};
std::unordered_map<int64_t, PendingPreset> pendingPresets;

bool readSelection(const std::vector<uint8_t> &bytes, Selection &out) {
    if (bytes.size() < 2) return false;
    size_t start = 2 + bytes[0] + (size_t(bytes[1]) << 8);
    if (start > bytes.size()) return false;
    out.settings.assign(bytes.begin() + 2, bytes.begin() + start);
    return mastercolor::readKeyBytes(bytes.data() + start, bytes.size() - start, out.key);
}

void loadSelections(FILE *file) {
    int64_t since;
    uint32_t size;
    while (fread(&since, sizeof since, 1, file) && fread(&size, sizeof size, 1, file)) {
        if (size == kEndSelection) {
            selections.emplace(since, std::nullopt);
            continue;
        }
        if (size > 4096) break;
        std::vector<uint8_t> bytes(size);
        Selection selection;
        if (fread(bytes.data(), 1, size, file) != size || !readSelection(bytes, selection)) break;
        selections.emplace(since, std::move(selection));
    }
}

void writeSelection(FILE *file, int64_t since, const std::vector<uint8_t> *bytes) {
    const uint32_t size = bytes ? static_cast<uint32_t>(bytes->size()) : kEndSelection;
    fwrite(&since, sizeof since, 1, file);
    fwrite(&size, sizeof size, 1, file);
    if (bytes) fwrite(bytes->data(), 1, size, file);
}

bool appendSelection(int boot, int64_t since, std::optional<Selection> selection,
                     const std::vector<uint8_t> *bytes, int64_t processStart = 0) {
    std::lock_guard<std::mutex> lock(selectionMutex);
    const std::string path = std::string(kRoot) + "/selections-v2";
    FILE *file = fopen(path.c_str(), "a+e");
    if (file && selections.empty()) {
        rewind(file);
        int previous;
        if (fread(&previous, sizeof previous, 1, file) && previous == boot) {
            loadSelections(file);
            // Older shots keep their original record. The new process cannot inherit it
            // for shots preceding its first settings snapshot.
            fseek(file, 0, SEEK_END);
            if (!selections.empty() && selections.rbegin()->second && selections.rbegin()->first < processStart) {
                selections.emplace(processStart, std::nullopt);
                writeSelection(file, processStart, nullptr);
            }
        } else {
            file = freopen(path.c_str(), "we", file);
            if (file) fwrite(&boot, sizeof boot, 1, file);
        }
    }
    if (file) {
        writeSelection(file, since, bytes);
        if (fclose(file)) __android_log_print(ANDROID_LOG_ERROR, kTag, "cannot save colour selection");
    } else {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "cannot open colour selections");
    }
    __android_log_print(ANDROID_LOG_INFO, kTag, "selection since=%lld look=%s",
                        (long long)since, selection ? selection->key.look.c_str() : "<end>");
    return selections.emplace(since, std::move(selection)).second;
}

}  // namespace

bool mastercolor::ensureEngine() { return ensureMasterColorEngineReady(); }

extern "C" JNIEXPORT jboolean JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeSelect(
        JNIEnv *env, jclass, jint boot, jlong processStart, jlong since, jbyteArray array) {
    std::vector<uint8_t> bytes(env->GetArrayLength(array));
    env->GetByteArrayRegion(array, 0, bytes.size(), reinterpret_cast<jbyte *>(bytes.data()));
    Selection selection;
    if (!readSelection(bytes, selection)) return JNI_FALSE;
    return appendSelection(boot, since, std::move(selection), &bytes, processStart);
}

extern "C" JNIEXPORT void JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeEndSelection(
        JNIEnv *, jclass, jint boot, jlong since) {
    // Only called when this process already published a selection.
    appendSelection(boot, since, std::nullopt, nullptr);
}

// AlgoProcessData + 8 is the original capture timestamp shared by quick and main.
// HybridRaw may replace SENSOR_TIMESTAMP with a different reference exposure.
int64_t masterColorShotId(void *frame) {
    return *reinterpret_cast<const int64_t *>(static_cast<const char *>(frame) + 8);
}

bool masterColorSelection(int64_t shotId, MasterColorCapture &out, bool forSave) {
    std::lock_guard<std::mutex> lock(selectionMutex);
    auto next = selections.upper_bound(shotId);
    if (next == selections.begin()) return false;
    const auto &entry = std::prev(next)->second;
    if (!entry) return false;
    const Selection &selection = *entry;
    if (forSave && shotId > 0) {
        pendingPresets.try_emplace(shotId, PendingPreset{&selection});
        // Capture metadata can be read again after a storage retry, or by a distinct output.
        // Retain only a recent bounded set; the oldest capture IDs are in boot-clock order.
        while (pendingPresets.size() > 256) {
            auto oldest = std::min_element(pendingPresets.begin(), pendingPresets.end(),
                    [](const auto &a, const auto &b) { return a.first < b.first; });
            pendingPresets.erase(oldest);
        }
    }
    const auto &key = selection.key;
    out.shotId = shotId;
    out.look = key.look;
    out.toneWeight = key.toneWeight;
    out.colourWeight = key.colourWeight;
    out.params = key.params;
    return key.look != "oppo";
}

// Preset v2: raw settings followed by the effective rendering key. Values are exact
// signed bytes when possible, otherwise the original little-endian binary32.
static std::vector<uint8_t> encodePreset(const Selection &selection) {
    const auto &key = selection.key;
    static constexpr std::string_view names[] = {
#define PHOTO_PRESET_V2_PARAM(name) #name,
#include "../assets/photo_preset_v2_parameters.def"
#undef PHOTO_PRESET_V2_PARAM
    };
    static_assert(sizeof(names) / sizeof(names[0]) == 49);
    const size_t size = selection.settings.size();
    std::vector<uint8_t> bytes{2, uint8_t(size), uint8_t(size >> 8)};
    bytes.insert(bytes.end(), selection.settings.begin(), selection.settings.end());
    bytes.push_back(uint8_t(key.look.size()));
    bytes.insert(bytes.end(), key.look.begin(), key.look.end());
    bytes.push_back(uint8_t(std::lround(key.toneWeight * 100)));
    bytes.push_back(uint8_t(std::lround(key.colourWeight * 100)));
    for (const auto &[name, value] : key.params) {
        auto it = std::find(std::begin(names), std::end(names), name);
        const int id = it == std::end(names) ? 0 : int(it - names) + 1;
        const bool small = value >= -128 && value <= 127 && std::trunc(value) == value;
        bytes.push_back(id | (small ? 0x80 : 0));
        if (!id) {
            bytes.push_back(uint8_t(name.size()));
            bytes.insert(bytes.end(), name.begin(), name.end());
        }
        if (small) bytes.push_back(uint8_t(int(value)));
        else {
            const auto *p = reinterpret_cast<const uint8_t *>(&value);
            bytes.insert(bytes.end(), p, p + sizeof(value));
        }
    }
    return bytes;
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_local_jiege_hook_mastercolor_MasterPresetWriter_nativeReadCapturePreset(
        JNIEnv *env, jclass, jlong shotId, jdoubleArray gainMapMax) {
    Selection selection;
    double gainMax;
    {
        std::lock_guard<std::mutex> lock(selectionMutex);
        auto it = pendingPresets.find(shotId);
        if (it == pendingPresets.end()) return nullptr;
        selection = *it->second.selection;
        gainMax = it->second.gainMapMax;
    }
    if (gainMapMax && env->GetArrayLength(gainMapMax) >= 1)
        env->SetDoubleArrayRegion(gainMapMax, 0, 1, &gainMax);
    auto bytes = encodePreset(selection);
    auto result = env->NewByteArray(bytes.size());
    if (result) env->SetByteArrayRegion(result, 0, bytes.size(), reinterpret_cast<const jbyte *>(bytes.data()));
    return result;
}

// Reads the per-frame inputs of a master capture. False (with a logged reason) keeps it stock.
bool masterColorCaptureInfo(void *frame, int cctFromParams, MasterColorCapture &out) {
    if (!ensureMasterColorEngineReady()) return false;
    FrameMeta m;
    if (!frameMeta(frame, m)) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "capture: frame metadata unavailable, stock LMT");
        return false;
    }
    RoEntry e{};
    // A per-frame proproc gamma replaces the built-in table: its encoding is not modelled.
    if (m.get("com.oplus.bps.gamma.info", e)) {
        bool nonzero = false;
        for (size_t i = 0; i < e.count && !nonzero; i++) nonzero = static_cast<const int32_t *>(e.data)[i] != 0;
        if (nonzero) {
            __android_log_print(ANDROID_LOG_WARN, kTag, "capture: bps.gamma.info present, stock LMT");
            return false;
        }
    }
    int cct = cctFromParams;
    if (cct < 1500 || cct > 20000) {
        if (m.get("org.quic.camera2.statsconfigs.AWBFrameControlCCT", e)) cct = static_cast<const int32_t *>(e.data)[0];
    }
    if (cct < 1500 || cct > 20000) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "capture: no CCT, stock LMT");
        return false;
    }
    bool haveCcm = false;
    if (m.get("com.oplus.ofe.ccm", e) && e.count >= 40) {
        const uint8_t *b = static_cast<const uint8_t *>(e.data);
        int32_t enable;
        std::memcpy(&enable, b, 4);
        if (enable == 1) {
            std::memcpy(out.ccm.data(), b + 4, 36);
            haveCcm = true;
        }
    }
    if (!haveCcm && m.find(m.metadata, 0x00000001 /* android.colorCorrection.transform */, &e) == 0 &&
        e.count == 9 && e.type == 5) {
        const int32_t *r = static_cast<const int32_t *>(e.data);
        for (int i = 0; i < 9; i++) out.ccm[i] = r[2 * i + 1] ? float(r[2 * i]) / float(r[2 * i + 1]) : 0.0f;
        haveCcm = true;
    }
    if (!haveCcm) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "capture: no CCM, stock LMT");
        return false;
    }
    // The frame's AWB gains (R, Gr, Gb, B) on the sensor RGB, for the styles that render the sensor's own RGB (the Leica cameras).
    if (m.find(m.metadata, 0x00000002 /* android.colorCorrection.gains */, &e) == 0 && e.count == 4 && e.type == ACAMERA_TYPE_FLOAT && e.data) {
        const float *g = static_cast<const float *>(e.data);
        const float green = 0.5f * (g[1] + g[2]);
        if (green > 0 && g[0] > 0 && g[3] > 0) out.cameraGain = {g[0] / green, 1.0f, g[3] / green};
    }
    // The frame ID can be the logical camera (0); the result names the sensor used for this frame.
    int32_t frameId;
    std::memcpy(&frameId, static_cast<const char *>(frame) + 0x24, sizeof(frameId));
    const uint8_t *active = nullptr;
    size_t activeCount = 0;
    if (m.find(m.metadata, ACAMERA_LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID, &e) == 0 &&
        e.type == ACAMERA_TYPE_BYTE && e.data) {
        active = static_cast<const uint8_t *>(e.data);
        activeCount = e.count;
    }
    std::string cameraId = masterCameraId(active, activeCount, frameId);
    out.cameraId = cameraId;
    if (!cameraLens(cameraId, out.lens)) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "capture: no scene profile for camera %s (frame ID %d)", cameraId.c_str(), frameId);
        return false;
    }
    float lux = -1;
    if (m.get("com.oplus.rawhdr.isp.luxindex", e)) lux = static_cast<const float *>(e.data)[0];
    else if (m.get("com.qti.chi.statsaec.AecLux", e)) lux = static_cast<const float *>(e.data)[0];
    if (m.find(m.metadata, ACAMERA_SENSOR_TIMESTAMP, &e) == 0 && e.count >= 1) out.timestamp = static_cast<const int64_t *>(e.data)[0];
    if (m.get(kAecFrameInfoTag, e)) out.bv = aecFrameBv(static_cast<const uint8_t *>(e.data), e.count);
    out.cct = cct;
    out.luxIndex = int(lux);  // fcvtzs, as hybridRawGetMetadataV3
    out.luxBlend = out.luxIndex > 280;
    return true;
}

// The Leica AWB plane point the preview shows now (MasterColor.java, after smoothing); x < 0: none.
std::atomic<uint64_t> previewAwbPointPacked{0};
bool previewAwbPoint(int &x, int &y) {
    const uint64_t pair = previewAwbPointPacked.load();
    if (!pair) return false;
    x = int((pair >> 32) - 1);
    y = int(uint32_t(pair) - 1);
    return true;
}
extern "C" JNIEXPORT void JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeSetPreviewAwb(JNIEnv *, jclass, jint x, jint y) {
    previewAwbPointPacked.store(x < 0 || y < 0 ? 0 :
            ((uint64_t(uint32_t(x) + 1) << 32) | (uint32_t(y) + 1)));
}

namespace {
using CapturePath = mastercolor::Path;
using OutputIdentity = CaptureOutputIdentity<CapturePath>;
struct CaptureOutput {
    bool custom = false;
    std::shared_ptr<const mastercolor::HdrTail> tail;
    MasterQuickSplit lookup;
};
CaptureOutputStore<OutputIdentity, CaptureOutput, 96> outputs;
std::mutex outputMutex;
thread_local std::optional<OutputIdentity> mainHdrFrame;
std::optional<OutputIdentity> quickHdrFrame;

std::optional<OutputIdentity> identifyOutput(void *frame, CapturePath path) {
    FrameMeta m;
    RoEntry e{};
    if (!frame || !frameMeta(frame, m) || m.find(m.metadata, ACAMERA_SENSOR_TIMESTAMP, &e) != 0
        || e.count < 1 || !e.data || e.type != ACAMERA_TYPE_INT64) return std::nullopt;
    const int64_t timestamp = static_cast<const int64_t *>(e.data)[0];
    const int64_t id = masterColorShotId(frame);
    if (timestamp <= 0 || id <= 0) return std::nullopt;
    return OutputIdentity{id, timestamp, path};
}
void publishOutput(const MasterColorCapture &capture, CapturePath path, bool custom,
        std::shared_ptr<const mastercolor::HdrTail> tail, MasterQuickSplit lookup = {}) {
    if (capture.shotId <= 0 || capture.timestamp <= 0) return;
    std::lock_guard<std::mutex> lock(outputMutex);
    outputs.put({capture.shotId, capture.timestamp, path}, {custom, std::move(tail), std::move(lookup)});
}
} // namespace

int64_t masterColorSensorTimestamp(void *frame) {
    const auto id = identifyOutput(frame, CapturePath::Main);
    return id ? id->sensor : 0;
}
bool masterColorQuickSplit(void *frame, MasterQuickSplit &out) {
    const auto id = identifyOutput(frame, CapturePath::Thumbnail);
    std::lock_guard<std::mutex> lock(outputMutex);
    auto record = outputs.find(id);
    if (!record || !record->lookup.family) return false;
    out = record->lookup;
    return true;
}
int masterColorPlainSplitFamily(void *frame) {
    const auto id = identifyOutput(frame, CapturePath::Main);
    std::lock_guard<std::mutex> lock(outputMutex);
    auto record = outputs.find(id);
    return record ? record->lookup.family : 0;
}
void masterColorSetHdrFrame(void *frame) { mainHdrFrame = identifyOutput(frame, CapturePath::Main); }
void masterColorSetQuickHdrFrame(void *frame) {
    const auto id = identifyOutput(frame, CapturePath::Thumbnail);
    std::lock_guard<std::mutex> lock(outputMutex);
    quickHdrFrame = id;
}
std::shared_ptr<const mastercolor::HdrTail> masterColorHdrTail(bool quick) {
    std::lock_guard<std::mutex> lock(outputMutex);
    auto record = outputs.find(quick ? quickHdrFrame : mainHdrFrame);
    return record ? record->tail : nullptr;
}
// Only the main HDR pass owns the final container. Keep its range with the
// same APS shot that the storage hook consumes, even across engine changes.
double masterColorGainMapMax(double requested) {
    constexpr double stock = 4.926114223143809;  // OPPO GainMapMax = 2.30045 stops
    if (!mainHdrFrame || requested == 0) return stock;
    std::lock_guard<std::mutex> lock(selectionMutex);
    auto it = pendingPresets.find(mainHdrFrame->shot);
    if (it == pendingPresets.end()) return stock;
    it->second.gainMapMax = requested;
    return requested;
}

bool masterColorHdrFrameActive(bool quick) {
    std::lock_guard<std::mutex> lock(outputMutex);
    auto record = outputs.find(quick ? quickHdrFrame : mainHdrFrame);
    return record && record->custom;
}

bool masterColorActiveHdrIdentity(bool quick, int64_t &shot, int64_t &sensor) {
    std::lock_guard<std::mutex> lock(outputMutex);
    const auto &frame = quick ? quickHdrFrame : mainHdrFrame;
    if (!frame) return false;
    shot = frame->shot;
    sensor = frame->sensor;
    return true;
}
// Returns the baked directory for this capture, or "" to keep the stock LMT.
std::string masterColorCaptureDir(const MasterColorCapture &capture, int width, int height) {
    if (handlingMasterLutIo) return {};
    handlingMasterLutIo = true;
    mastercolor::Key key;
    key.path = (long(width) * height < 4000000) ? mastercolor::Path::Thumbnail : mastercolor::Path::Main;
    key.cct = capture.cct;
    if (capture.look.compare(0, 6, "adobe_") == 0) masterFilterTemperature(capture.cct, true);
    key.ccm = capture.ccm;
    key.lens = capture.lens;
    key.params = capture.params;
    key.luxBlend = key.path == mastercolor::Path::Main && capture.luxBlend;
    key.look = capture.look;
    key.toneWeight = capture.toneWeight;
    key.colourWeight = capture.colourWeight;
    // The frame's CCM and AWB gains on the sensor RGB (the Leica styles render the sensor's own RGB) and the Leica auto white balance.
    // The main image takes them from its ProProc pass (leica_capture.cpp), which made its LMT input from the very source the AWB windows
    // sample. The thumbnail is baked before the frame's ProProc runs: it takes the frame metadata's and the point the preview showed at
    // the shutter.
    const bool firmwareAwb = leicaAwbModel(key.look, key.params) != 0;
    bool hasPoint = false;
    int awbX = 0, awbY = 0;
    key.cameraGain = capture.cameraGain;
    if (key.path == mastercolor::Path::Main) {
        LeicaFrame frame;
        if (leicaCaptureFrame(capture.shotId, capture.timestamp, key, capture.bv, frame)) {
            key.ccm = frame.ccm;
            key.cameraGain = frame.gain;
            hasPoint = frame.hasPoint, awbX = frame.x, awbY = frame.y;
        } else {
            __android_log_print(firmwareAwb ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN, kTag, "capture: no ProProc pass for frame %lld", (long long)capture.shotId);
        }
    } else {
        hasPoint = previewAwbPoint(awbX, awbY);
    }
    // The firmware AWB has no point for this frame: no table, rather than one under another white.
    if (firmwareAwb && !hasPoint) {
        publishOutput(capture, key.path, false, nullptr);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "capture: %s has no firmware AWB point, stock LMT", key.look.c_str());
        handlingMasterLutIo = false;
        return {};
    }
    if (firmwareAwb) {
        key.params["awb_x"] = float(awbX);
        key.params["awb_y"] = float(awbY);
    }
    std::string dir = std::string(kLive) + key.name();
    bool ok = ensure(dir, key);
    const int family = ok && key.params.count("filter_base")
            ? (key.look.compare(0, 4, "log_") == 0 ? 1 : key.look == "nikon_z8" ? 2 : 0) : 0;
    publishOutput(capture, key.path, ok, ok ? mastercolor::hdrTailOf(key) : nullptr,
            {family, width, height, family ? key.look : std::string{}});
    __android_log_print(ANDROID_LOG_INFO, kTag,
                        "capture shot=%lld sensor=%lld camera=%s lens=%s %dx%d look=%s tone=%.2f colour=%.2f path=%s cct=%d lux=%d blend=%d ccm=[%.4f %.4f %.4f|%.4f %.4f %.4f|%.4f %.4f %.4f] -> %s",
                        (long long)capture.shotId, (long long)capture.timestamp, capture.cameraId.c_str(), key.lens.c_str(), width, height, key.look.c_str(), key.toneWeight, key.colourWeight, key.path == mastercolor::Path::Main ? "main" : "thumbnail", key.cct, capture.luxIndex,
                        int(key.luxBlend), key.ccm[0], key.ccm[1], key.ccm[2], key.ccm[3], key.ccm[4], key.ccm[5],
                        key.ccm[6], key.ccm[7], key.ccm[8], ok ? dir.c_str() : "STOCK (bake failed)");
    handlingMasterLutIo = false;
    return ok ? dir : std::string();
}

// Path hook helper: bakes a preview directory on first use (its key.bin comes from Java).
void masterColorPreparePath(const char *path) {
    if (handlingMasterLutIo || !path || std::strncmp(path, kLive, sizeof(kLive) - 1) != 0) return;
    const char *rest = path + sizeof(kLive) - 1;
    const char *slash = std::strchr(rest, '/');
    if (!slash || std::strncmp(slash + 1, "LMTLut", 6) != 0) return;
    std::string dir(path, size_t(slash - path));
    handlingMasterLutIo = true;
    markUsed(dir);
    bool baked = exists(dir + "/LMTLut0");
    if (!baked) {
        mastercolor::Key key;
        if (mastercolor::readKeyFile(dir + "/key.bin", key)) ensure(dir, key);
    }
    handlingMasterLutIo = false;
}

// Path hook helper: serves every name inside a live directory. nullptr = leave the path alone.
const char *masterColorRemapPath(const char *path, char *buf, size_t n) {
    if (!path || std::strncmp(path, kLive, sizeof(kLive) - 1) != 0) return nullptr;
    const char *rest = path + sizeof(kLive) - 1;
    const char *slash = std::strchr(rest, '/');
    if (!slash || !slash[1]) return nullptr;
    // A directory being written (dir.tmp<tid>) is not a served directory: its LMTLut1..5 are real files.
    if (std::string_view(rest, size_t(slash - rest)).find(".tmp") != std::string_view::npos) return nullptr;
    const char *name = slash + 1;
    if (!std::strcmp(name, "LMTLut0") || !std::strcmp(name, "key.bin") || std::strstr(name, ".tmp")) return nullptr;
    if (!std::strncmp(name, "LMTLut", 6) && name[6] >= '1' && name[6] <= '9' && name[7] == 0) {
        if (existsRaw(path)) return nullptr;  // blend mode: the six tables are all baked
        std::snprintf(buf, n, "%.*sLMTLut0", int(name - path), path);
    } else {
        std::snprintf(buf, n, "%s%s", kStockLmt, name);
    }
    return buf;
}

extern "C" JNIEXPORT jfloatArray JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativePreviewNodes(
        JNIEnv *env, jclass, jbyteArray array) {
    std::vector<uint8_t> bytes(env->GetArrayLength(array));
    env->GetByteArrayRegion(array, 0, bytes.size(), reinterpret_cast<jbyte *>(bytes.data()));
    mastercolor::Key key;
    std::vector<float> nodes;
    if (!ensureMasterColorEngineReady() || !mastercolor::readKeyBytes(bytes.data(), bytes.size(), key)
            || !mastercolor::previewSamples(key, nodes)) return nullptr;
    jfloatArray out = env->NewFloatArray(nodes.size());
    if (out && !nodes.empty()) env->SetFloatArrayRegion(out, 0, nodes.size(), nodes.data());
    return out;
}

namespace {
std::atomic<bool> captureAcceleration{true};
std::atomic<int> imageQuality{1};
}

extern "C" JNIEXPORT void JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeSetCaptureOptions(
        JNIEnv *, jclass, jboolean accelerated, jint quality) {
    captureAcceleration.store(accelerated);
    imageQuality.store(quality);
}

bool masterCaptureAccelerated() {
    return captureAcceleration.load() && masterColorMasterMode();
}

int masterImageQuality(int balanced) {
    switch (imageQuality.load()) {
        case 1: return balanced;
        case 2: return 100;
        default: return 0;
    }
}

extern "C" JNIEXPORT void JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeTemperature(JNIEnv *, jclass, jint kelvin) {
    masterFilterTemperature(kelvin, false);
}

extern "C" JNIEXPORT void JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeWarm(JNIEnv *env, jclass, jbyteArray array,
                                                                                                 jboolean background) {
    jsize size = env->GetArrayLength(array);
    jbyte *bytes = env->GetByteArrayElements(array, nullptr);
    mastercolor::Key key;
    const bool ok = bytes && mastercolor::readKeyBytes(reinterpret_cast<const uint8_t *>(bytes), size_t(size), key);
    if (bytes) env->ReleaseByteArrayElements(array, bytes, JNI_ABORT);
    if (ensureMasterColorEngineReady() && ok) mastercolor::warmLook(key, background != JNI_FALSE);
}

extern "C" JNIEXPORT jintArray JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeSolveAwbPreview(
    JNIEnv *env, jclass, jbyteArray keyBytes, jfloatArray samples, jbyteArray aecFrameInfo) {
    if (!ensureMasterColorEngineReady() || !keyBytes || !samples) return nullptr;
    jsize kSize = env->GetArrayLength(keyBytes);
    jbyte *kData = env->GetByteArrayElements(keyBytes, nullptr);
    mastercolor::Key key;
    bool ok = kData && mastercolor::readKeyBytes(reinterpret_cast<const uint8_t *>(kData), size_t(kSize), key);
    if (kData) env->ReleaseByteArrayElements(keyBytes, kData, JNI_ABORT);
    if (!ok) return nullptr;
    const jsize count = env->GetArrayLength(samples);
    double bv = NAN;
    if (aecFrameInfo) {
        const jsize iSize = env->GetArrayLength(aecFrameInfo);
        if (jbyte *iData = env->GetByteArrayElements(aecFrameInfo, nullptr)) {
            bv = aecFrameBv(reinterpret_cast<const uint8_t *>(iData), size_t(iSize));
            env->ReleaseByteArrayElements(aecFrameInfo, iData, JNI_ABORT);
        }
    }

    jfloat *sData = env->GetFloatArrayElements(samples, nullptr);
    if (!sData) return nullptr;
    int outX = 0, outY = 0;
    const bool solved = leicaPreviewAwb(key, sData, size_t(count), bv, outX, outY);
    env->ReleaseFloatArrayElements(samples, sData, JNI_ABORT);
    if (!solved) return nullptr;
    jint out[2] = {outX, outY};
    jintArray res = env->NewIntArray(2);
    if (res) env->SetIntArrayRegion(res, 0, 2, out);
    return res;
}
