#include "master_filter_lut.h"
#include "master_core.h"
#include <android/log.h>
#include <jni.h>
#include <cstdio>
#include <memory>
#include <mutex>
#include <sys/stat.h>
#include <unistd.h>
#include <unordered_map>
#include <vector>

namespace {
// The file name belongs to the host. Its recipe belongs to one immutable catalogue.
// A read can overtake background warming, so both acquire the same per-file lock.
struct FilterRecipe {
    mastercolor::Key key;
    std::mutex mutex;
    bool ready = false;
};
struct FilterCatalog {
    std::vector<uint8_t> header;
    std::vector<std::string> order;
    std::unordered_map<std::string, std::shared_ptr<FilterRecipe>> recipes;
};
std::mutex filterCatalogMutex;
std::shared_ptr<const FilterCatalog> filterCatalog;
constexpr char kFilterDir[] = "/data/user/0/com.oplus.camera/files/jiege/mastercolor/filters";

bool renderFilter(const FilterCatalog &catalog, const FilterRecipe &recipe, const char *tmp) {
    std::vector<uint8_t> rgb;
    if (!mastercolor::ensureEngine() || !mastercolor::bakeFilter(recipe.key, rgb)) return false;
    FILE *f = fopen(tmp, "we");
    if (!f) return false;
    bool ok = fwrite(catalog.header.data(), 1, catalog.header.size(), f) == catalog.header.size()
           && fwrite(rgb.data(), 1, rgb.size(), f) == rgb.size();
    return fclose(f) == 0 && ok;
}

std::shared_ptr<const FilterCatalog> currentCatalog() {
    std::lock_guard<std::mutex> lock(filterCatalogMutex);
    return filterCatalog;
}

bool prepareFilter(const std::shared_ptr<const FilterCatalog> &catalog, const char *file, char *out, size_t size) {
    auto it = catalog->recipes.find(file);
    if (it == catalog->recipes.end()) return false;
    auto &recipe = *it->second;
    std::lock_guard<std::mutex> baking(recipe.mutex);
    if (catalog != currentCatalog()) return false;
    std::snprintf(out, size, "%s/%s", kFilterDir, file);
    if (recipe.ready && ::access(out, F_OK) == 0) return true;
    ::mkdir(kFilterDir, 0770);
    std::string tmp = std::string(out) + "." + std::to_string(::gettid()) + ".part";
    bool ok = renderFilter(*catalog, recipe, tmp.c_str());
    {
        std::lock_guard<std::mutex> lock(filterCatalogMutex);
        if (catalog == filterCatalog && ok && ::rename(tmp.c_str(), out) == 0) {
            recipe.ready = true;
            return true;
        }
    }
    ::unlink(tmp.c_str());
    if (!ok) __android_log_print(ANDROID_LOG_ERROR, "MasterColor", "filter bake failed: %s", file);
    return false;
}

} // namespace

bool mastercolor::filterPath(const char *file, char *out, size_t size) {
    auto catalog = currentCatalog();
    return catalog && prepareFilter(catalog, file, out, size);
}

extern "C" JNIEXPORT void JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeClearFilters(JNIEnv *, jclass) {
    std::lock_guard<std::mutex> lock(filterCatalogMutex);
    filterCatalog.reset();
}

extern "C" JNIEXPORT jboolean JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeInstallFilters(
        JNIEnv *env, jclass, jbyteArray header, jobjectArray ids, jobjectArray keys) {
    auto catalog = std::make_shared<FilterCatalog>();
    catalog->header.resize(env->GetArrayLength(header));
    env->GetByteArrayRegion(header, 0, catalog->header.size(), reinterpret_cast<jbyte *>(catalog->header.data()));
    const int count = env->GetArrayLength(ids);
    for (int i = 0; i < count; ++i) {
        auto id = static_cast<jstring>(env->GetObjectArrayElement(ids, i));
        const char *name = env->GetStringUTFChars(id, nullptr);
        if (!name) return JNI_FALSE;
        std::string file(name);
        env->ReleaseStringUTFChars(id, name);
        env->DeleteLocalRef(id);
        auto bytes = static_cast<jbyteArray>(env->GetObjectArrayElement(keys, i));
        std::vector<uint8_t> data(env->GetArrayLength(bytes));
        env->GetByteArrayRegion(bytes, 0, data.size(), reinterpret_cast<jbyte *>(data.data()));
        env->DeleteLocalRef(bytes);
        mastercolor::Key key;
        if (!mastercolor::readKeyBytes(data.data(), data.size(), key)) return JNI_FALSE;
        auto add = [&](int t) {
            auto recipe = std::make_shared<FilterRecipe>();
            recipe->key = key;
            recipe->key.cct = t;
            auto path = mastercolor::filterFile(file, t);
            if (catalog->recipes.emplace(path, std::move(recipe)).second)
                catalog->order.push_back(std::move(path));
        };
        if (file.rfind(mastercolor::adobeFilterPrefix, 0) == 0) {
            add(mastercolor::middleAnchor);
            add(mastercolor::warmAnchor);
            add(mastercolor::coolAnchor);
        } else {
            add(0);
        }
    }
    std::lock_guard<std::mutex> lock(filterCatalogMutex);
    filterCatalog = std::move(catalog);
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL Java_local_jiege_hook_mastercolor_MasterColor_nativeWarmFilters(JNIEnv *, jclass) {
    auto catalog = currentCatalog();
    if (!catalog) return;
    char path[512];
    size_t ready = 0;
    for (const auto &name : catalog->order) {
        if (prepareFilter(catalog, name.c_str(), path, sizeof(path))) ++ready;
        else if (catalog != currentCatalog()) return;
    }
    __android_log_print(ANDROID_LOG_INFO, "MasterColor", "native filters %zu/%zu", ready, catalog->order.size());
}
