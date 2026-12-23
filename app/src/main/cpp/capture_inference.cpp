#include <atomic>
#include <string_view>
#include <cstring>
#include <dlfcn.h>

#include "native_hooks.h"

namespace {
using Startup = int (*)(void *, void *, void *);
Startup startup;
using Process = int (*)(void *, void *, void *, void *, void *);
Process process;
using State = int (*)();
State thermal, job;

std::atomic<int> active{0};

// Model startup runs on the vendor's pool, outside the processing thread.
int process50M(void *self, void *input, void *output, void *a, void *b) {
    active.fetch_add(1);
    int result = process(self, input, output, a, b);
    active.fetch_sub(1);
    return result;
}

// HybridRaw ODNNEngine::startup uses a separate triple for hot devices
// (+0x28) and background jobs (+0x40). Leave both under vendor control.
struct Performance {
    int hvx, hmx, bus;
};

int startCaptureModel(void *engine, void *params, void *shared) {
    if (!params || shared || !masterCaptureAccelerated()) return startup(engine, params, shared);
    auto *data = static_cast<unsigned char *>(params);
    const char *path;
    std::memcpy(&path, data + 0x10, sizeof(path));
    if (!path) return startup(engine, params, shared);
    std::string_view model(path);
    constexpr std::string_view dir = "/odm/etc/camera/hybridraw_models/";
    if (model.find(dir) != 0) return startup(engine, params, shared);
    model.remove_prefix(dir.size());
    const bool exposure = active.load() && data[0x24] &&
        (model.find("_ev0") != model.npos || model.find("_evm") != model.npos);
    const bool purple = model == "depurple.bin" && thermal && job && thermal() == 0 && job() == 1;
    if (!exposure && !purple) return startup(engine, params, shared);

    // Only the synchronous startup reads this descriptor (last field at +0x290).
    // Two workers can start the same EVM model concurrently.
    alignas(16) unsigned char local[0x291];
    std::memcpy(local, data, sizeof(local));
    // Stage two preloads the purple-fringe model while the IPE is running.
    if (purple) local[0x24] = 1;
    constexpr Performance performance{100, 100, 100};
    std::memcpy(local + 0x34, &performance, sizeof(performance));
    return startup(engine, local, shared);
}
}  // namespace

void onLibraryLoadedForCaptureInference(HookFunction hook, const char *name, void *handle) {
    if (!std::strstr(name, "libOPAlgoCamHybridRaw.so")) return;
    constexpr char symbol[] = "_ZN10ODNNEngine7startupEPvS0_";
    // The descriptor offsets above belong to this HybridRaw ELF build.
    constexpr unsigned char buildId[] = {
        0xc7, 0xa4, 0x1d, 0x98, 0xe2, 0xb0, 0xcb, 0xcc, 0xda, 0x86,
        0x14, 0xe8, 0xc4, 0x28, 0x49, 0x10, 0xa6, 0x53, 0x31, 0x43
    };
    Dl_info info{};
    auto *entry = dlsym(handle, symbol);
    if (!entry || !dladdr(entry, &info) ||
        std::memcmp(static_cast<const unsigned char *>(info.dli_fbase) + 0x318, buildId, sizeof(buildId))) return;
    thermal = reinterpret_cast<State>(dlsym(handle, "_Z24getHighTemperatureStatusv"));
    job = reinterpret_cast<State>(dlsym(handle, "_Z11getJobLevelv"));
    hookExport(hook, handle, "_ZN19HybridRawImplPro50M7processEP10InputImageP5ImagePvS4_",
               reinterpret_cast<void *>(process50M), reinterpret_cast<void **>(&process), "CaptureInference");
    hookExport(hook, handle, symbol, reinterpret_cast<void *>(startCaptureModel),
               reinterpret_cast<void **>(&startup), "CaptureInference");
}
