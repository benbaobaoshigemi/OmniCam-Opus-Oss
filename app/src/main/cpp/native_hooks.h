#pragma once

#include <array>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>
#include "master_core.h"

// Inline-hook function handed to native modules by LSPosed.

struct PlainPreviewGrade {
    int edge = 0;
    std::vector<uint8_t> rgba;  // HLG-P3 in, HLG-P3 out; R varies fastest.
};
struct AppliedMasterPreview {
    int64_t uploadId;
    std::string look;
    std::shared_ptr<const PlainPreviewGrade> grade;
};
std::shared_ptr<const AppliedMasterPreview> appliedMasterPreview();
void commitMasterPreview(int64_t uploadId, std::string look);
using HookFunction = int (*)(void *target, void *replacement, void **backup);

// Installs a hook on an exported symbol and logs a miss under the given tag.
bool hookExport(HookFunction hook, void *handle, const char *symbol, void *replacement,
                void **backup, const char *tag);

// Large-allocation trace (bigalloc_trace.cpp): active only while files/jiege/bigalloc exists in the camera's files.
void installBigAllocTrace(HookFunction hook);

// POP port: redirect POP retro settings and Meishe LUT reads to the app-private copies.
void installPopPathRemap(HookFunction hook);

// Natural photo mode (natural_mode.cpp): the edited tuning json and the softening, both per photo.
void onLibraryLoadedForNatural(const char *name);
// Returns the path to open instead of the tuning json, or null for every other path.
const char *naturalRemapPath(const char *path, char *buf, size_t n);

// Natural photo mode, sunset tuning off (sunset_off.cpp): the sunset classifier and SunsetEnhance.
void installSunsetOff(HookFunction hook);
void onLibraryLoadedForSunsetOff(const char *name);

// Natural photo mode, stage-2 AI super-resolution off (gan_off.cpp): the GAN / diffusion route of HybridRaw.
void onLibraryLoadedForTeleSrOff(HookFunction hook, const char *name, void *handle);
void onLibraryLoadedForCaptureInference(HookFunction hook, const char *name, void *handle);
void onLibraryLoadedForCaptureJpeg(HookFunction hook, const char *name, void *handle);

// Normal-mode 25MP unlock (unlock25mp.cpp): serves the relaxed config copies while the switch is on.
const char *unlock25mpRemapPath(const char *path, char *buf, size_t n);

// 哈苏超清 200MP without the big-face gate (face200m.cpp): serves the decision copy while the switch is on.
const char *face200mRemapPath(const char *path, char *buf, size_t n);

// Soft light replacement (soft_light.cpp): called for every library the camera process loads.
void onLibraryLoadedForSoftLight(HookFunction hook, const char *name, void *handle);

// HDRTransform local fusion bypass (hdrt_fusion.cpp): skips odtFusionPro when a custom master colour look
// is active on the current frame or when soft light requests no local contrast.
void onLibraryLoadedForHdrTransform(HookFunction hook, const char *name, void *handle);
void onLibraryLoadedForHdrtFusion(HookFunction hook, const char *name, void *handle);
bool captureSoftLightSkipsLocalContrast(int64_t shot, int64_t timestamp);

// GR port: called for every library the camera process loads.
void onLibraryLoadedForCameraCapture(HookFunction hook, const char *name, void *handle);
// True while BasicTone processes a master capture (set by the GR port's processCore hook).
bool basicToneMasterFrame();

// Master LUT slots (master_lut_slots.cpp): called for every library the camera process loads.
void onLibraryLoadedForLutSlots(HookFunction hook, const char *name, void *handle);
// True while the selected master filter is MonoPan50, whose own vignette replaces the stock one.
bool monoPanSelected();
// 1 MonoPan50, 2 MonoPan50 Pro (the gallery's grain), 0 neither.
int monoPanVariant();
// MonoPan50 capture look (monopan_grain.cpp): the M3 vignette and the original Monopan grain on a master capture's
// P010 luma, in place. The frame's scene lux index (the vignette table's key) is set from the capture metadata.
struct AHardwareBuffer;
bool monoPanFrame(AHardwareBuffer *buffer, bool fullRange);
void monoPanSetFrameLux(int lux);
void monoPanSetVignette(bool on);
// The 35 mm equivalent focal length of the zoom bar (soft_light.cpp), 0 until it reports.
float softLightFocalMm();
void masterFilterTemperature(int kelvin, bool capture);
int swapMasterPlainSplitFamily(int next);
// The soft light of a master or GR capture (soft_light.cpp): before ProProc's first tile, scatters the frame's linear source in place.
struct CaptureKernelArgs;
void softLightCaptureProProc(void *engine, const CaptureKernelArgs &args, const size_t *offset);

// Master colour (master_color.cpp).
extern void *gAlgoInterfaceHandle;  // libAlgoInterface handle (its deps include libcamera_metadata)
struct MasterColorCapture {
    int cct = 0;
    std::array<float, 9> ccm{};
    std::array<float, 3> cameraGain{};   // the frame's AWB gains (R, G, B; G = 1) from its metadata, all 0 when missing
    std::string cameraId;    // physical camera of the frame
    std::string lens;        // its scene front stage profile
    int luxIndex = -1;
    bool luxBlend = false;
    int64_t shotId = 0;      // original capture timestamp
    int64_t timestamp = 0;   // reference exposure used by HDRTransform
    double bv = NAN;         // the camera AEC's APEX BV of the frame (aecFrameBv), NaN when the metadata lacks it
    std::string look = "hncs";
    float toneWeight = 1;    // blend mode weights 0..1; 1 / 1 = replacement
    float colourWeight = 1;
    mastercolor::Params params;  // the look's style settings, passed to the style as they are
};
int64_t masterColorShotId(void *frame);
int64_t masterColorSensorTimestamp(void *frame);
int masterColorPlainSplitFamily(void *frame);
struct MasterQuickSplit {
    int family = 0;
    int width = 0, height = 0;
    std::string look;
};
bool masterColorQuickSplit(void *frame, MasterQuickSplit &out);
const MasterQuickSplit *swapMasterQuickSplit(const MasterQuickSplit *next);
bool masterColorSelection(int64_t shotId, MasterColorCapture &capture, bool forSave = false);
std::shared_ptr<const MasterColorCapture> masterColorProProcCapture(bool lite = false);
bool masterColorMasterMode();
bool masterCaptureAccelerated();
int masterImageQuality(int balanced);
void masterColorSetMasterMode(bool on);
bool masterColorNativeVignette();
void masterColorSetNativeVignette(bool on);
bool masterColorFilmPhysicalVignette(const std::string &look, const mastercolor::Params &params);
bool masterColorCaptureInfo(void *frame, int cctFromParams, MasterColorCapture &out);
std::string masterColorCaptureDir(const MasterColorCapture &capture, int width, int height);
// HDRTransform works on `frame` (AlgoProcessData) on this thread; null when it is done.
void masterColorSetHdrFrame(void *frame);
// The quick image's frame, for the worker thread its HDRTransform runs on; null when it is done.
void masterColorSetQuickHdrFrame(void *frame);
// The HDR tail of the look that frame's LMT was baked for, null if it has none (the stock result stays).
std::shared_ptr<const mastercolor::HdrTail> masterColorHdrTail(bool quick);
double masterColorGainMapMax(double requested);
// True when the frame HDRTransform is currently processing carries a baked custom master colour LMT.
bool masterColorHdrFrameActive(bool quick);
bool masterColorActiveHdrIdentity(bool quick, int64_t &shot, int64_t &sensor);
void masterColorPreparePath(const char *path);
const char *masterColorRemapPath(const char *path, char *buf, size_t n);
