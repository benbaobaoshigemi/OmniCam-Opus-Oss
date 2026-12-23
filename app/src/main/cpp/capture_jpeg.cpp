#include "native_hooks.h"

#include <camera/NdkCameraMetadataTags.h>
#include <cstring>
#include <dlfcn.h>
#include <arm_neon.h>

namespace {
using V = int16x8_t;
struct Block { V v[8]; };

// Transpose eight independent 1-D transforms between the row and column passes.
inline void transpose(Block &b) {
    V *x = b.v;
    for (int i = 0; i < 8; i += 2) {
        auto t = vtrnq_s16(x[i], x[i+1]);
        x[i] = t.val[0];
        x[i+1] = t.val[1];
    }
    for (int i : {0, 1, 4, 5}) {
        auto t = vtrnq_s32(vreinterpretq_s32_s16(x[i]), vreinterpretq_s32_s16(x[i+2]));
        x[i] = vreinterpretq_s16_s32(t.val[0]);
        x[i+2] = vreinterpretq_s16_s32(t.val[1]);
    }
    for (int i = 0; i < 4; ++i) {
        V a = x[i], c = x[i+4];
        x[i] = vcombine_s16(vget_low_s16(a), vget_low_s16(c));
        x[i+4] = vcombine_s16(vget_high_s16(a), vget_high_s16(c));
    }
}

// JPEG ISLOW uses 13 fractional bits and preserves two more bits after the row pass.
template<int shift>
inline V mix(V a, short ca, V b, short cb, V c, short cc, V d, short cd) {
    auto lo = vmull_n_s16(vget_low_s16(a), ca);
    auto hi = vmull_high_n_s16(a, ca);
    lo = vmlal_n_s16(lo, vget_low_s16(b), cb);
    hi = vmlal_high_n_s16(hi, b, cb);
    lo = vmlal_n_s16(lo, vget_low_s16(c), cc);
    hi = vmlal_high_n_s16(hi, c, cc);
    lo = vmlal_n_s16(lo, vget_low_s16(d), cd);
    hi = vmlal_high_n_s16(hi, d, cd);
    return vcombine_s16(vrshrn_n_s32(lo, shift), vrshrn_n_s32(hi, shift));
}

template<int shift>
inline void transform(Block &block) {
    V *x = block.v;
    V a = x[0]+x[7], b = x[1]+x[6], c = x[2]+x[5], d = x[3]+x[4];
    V p = x[0]-x[7], q = x[1]-x[6], r = x[2]-x[5], s = x[3]-x[4];
    V u = a+d, v = b+c;
    x[0] = shift == 11 ? vshlq_n_s16(u+v, 2) : vrshrq_n_s16(u+v, 2);
    x[4] = shift == 11 ? vshlq_n_s16(u-v, 2) : vrshrq_n_s16(u-v, 2);
    x[2] = mix<shift>(a-d,10703,b-c,4433,p,0,q,0);
    x[6] = mix<shift>(a-d,4433,b-c,-10704,p,0,q,0);
    // Expand the integer butterfly before rounding. Its constants are asymmetric.
    x[1] = mix<shift>(p,11363,q,9633,r,6437,s,2260);
    x[3] = mix<shift>(p,9633,q,-2259,r,-11362,s,-6436);
    x[5] = mix<shift>(p,6437,q,-11362,r,2261,s,9633);
    x[7] = mix<shift>(p,2260,q,-6436,r,9633,s,-11363);
}

inline void encodeBlocks(const unsigned char *const *rows, short *out, unsigned col,
                         unsigned count, const unsigned short *table) {
    for (; count; --count, col += 8, out += 64) {
        Block block;
        for (int i = 0; i < 8; ++i)
            block.v[i] = vreinterpretq_s16_u16(vsubl_u8(vld1_u8(rows[i]+col), vdup_n_u8(128)));
        transpose(block);
        transform<11>(block);
        transpose(block);
        transform<15>(block);
        for (int i = 0; i < 64; i += 8) {
            V x = block.v[i/8];
            auto mag = vreinterpretq_u16_s16(vabsq_s16(x)) + vld1q_u16(table+64+i);
            auto mul = vld1q_u16(table+i);
            auto low = vmull_u16(vget_low_u16(mag), vget_low_u16(mul));
            auto high = vmull_high_u16(mag, mul);
            auto scaled = vuzp2q_u16(vreinterpretq_u16_u32(low), vreinterpretq_u16_u32(high));
            auto bits = vreinterpretq_s16_u16(vld1q_u16(table+192+i));
            V value = vreinterpretq_s16_u16(vshlq_u16(scaled, -bits));
            vst1q_s16(out+i, vbslq_s16(vcltzq_s16(x), -value, value));
        }
    }
}

// Layout of the APS JPEG integer forward-DCT controller in this firmware.
using Forward = void (*)(void *, void *, const unsigned char *const *, short *, unsigned, unsigned, unsigned);
struct Controller {
    void (*start)(void *);
    Forward forward;
    void *dct, *convert, *quantize;
    const unsigned short *tables[4];
};
Controller *controller(void *jpeg) {
    Controller *p;
    std::memcpy(&p, static_cast<char *>(jpeg) + 0x1e8, sizeof(p));
    return p;
}

thread_local bool sourceImage;
uintptr_t (*sourceCodec)(void *);
void (*initDct)(void *);
thread_local void (*startDct)(void *);
unsigned char *jpegBase;

void forwardBlocks(void *jpeg, void *component, const unsigned char *const *rows,
                   short *out, unsigned row, unsigned col, unsigned count) {
    int table;
    std::memcpy(&table, static_cast<char *>(component) + 0x10, sizeof(table));
    encodeBlocks(rows + row, out, col, count, controller(jpeg)->tables[table]);
}

void startPass(void *jpeg) {
    // start_pass can select scalar quantization for some tables.
    startDct(jpeg);
    auto *p = controller(jpeg);
    if (p->quantize == jpegBase + 0x49120) {
        p->forward = forwardBlocks;
    }
}

void initSourceDct(void *jpeg) {
    initDct(jpeg);
    if (!sourceImage) return;
    auto *p = controller(jpeg);
    if (p->dct == jpegBase + 0x490b0 && p->convert == jpegBase + 0x49020) {
        startDct = p->start;
        p->start = startPass;
    }
}

uintptr_t encodeSource(void *frame) {
    const bool previous = sourceImage;
    sourceImage = masterCaptureAccelerated();
    uintptr_t result = sourceCodec(frame);
    sourceImage = previous;
    return result;
}

using JpegProcess = int (*)(void *, void **, void **, int, int, unsigned char, int);
using SetMetadata = int (*)(void *, unsigned, const void *, int);
JpegProcess jpegProcess;
SetMetadata setMetadata;

// Both hwJpegEncodec and fillJpegExifData prefer the output metadata, then
// the reference exposure. paralswEncoder reads the reference directly.
int encodeJpeg(void *frame, void **output, void **aux, int index, int kind, unsigned char quality, int flags) {
    const int requested = masterImageQuality(98);
    if (requested && frame && kind == 0 && masterColorMasterMode()) {
        const auto *data = static_cast<const unsigned char *>(frame);
        void *result;
        int reference;
        std::memcpy(&result, data + 0x8450, sizeof(result));
        std::memcpy(&reference, data + 0x2c, sizeof(reference));
        const auto value = static_cast<unsigned char>(requested);
        if (result) setMetadata(result, ACAMERA_JPEG_QUALITY, &value, 1);
        if (reference >= 0 && reference < (0x1180 - 0xff8) / int(sizeof(void *))) {
            void *meta;
            std::memcpy(&meta, data + 0xff8 + reference * sizeof(meta), sizeof(meta));
            if (meta && meta != result) setMetadata(meta, ACAMERA_JPEG_QUALITY, &value, 1);
        }
        quality = value;
    }
    return jpegProcess(frame, output, aux, index, kind, quality, flags);
}

void installJpegQuality(HookFunction hook, void *handle) {
    constexpr char symbol[] = "_ZN7android16jpegCodecProcessEPNS_15AlgoProcessDataEPPvS2_iihi";
    // AlgoProcessData layout of the PMA110 libAlgoProcess.so.
    constexpr unsigned char id[] = {
        0x60, 0xc7, 0x58, 0x62, 0xe8, 0xe4, 0x80, 0xce, 0xc8, 0x2e, 0x36, 0x2b, 0x44, 0x99, 0x10, 0x34
    };
    Dl_info info{};
    auto *entry = dlsym(handle, symbol);
    if (!entry || !dladdr(entry, &info) ||
        std::memcmp(static_cast<const unsigned char *>(info.dli_fbase) + 0x358, id, sizeof(id))) return;
    setMetadata = reinterpret_cast<SetMetadata>(dlsym(handle,
            "_ZN7android11APSMetadata11setMetadataEP15camera_metadatajPKvi"));
    if (setMetadata) hookExport(hook, handle, symbol, reinterpret_cast<void *>(encodeJpeg),
                                reinterpret_cast<void **>(&jpegProcess), "CaptureJpeg");
}

int (*initHeif)(void *, int, int, int, int, int, int, int);

int initMasterHeif(void *writer, int width, int height, int stride, int scanLines,
                   int format, int quality, int flags) {
    // The four full-resolution JPG MAX outputs have different sensor crops and orientations.
    const int64_t pixels = int64_t(width) * height;
    if (quality == 97 && format == 4 && pixels >= 48000000 && pixels <= 51000000 &&
        masterColorMasterMode()) {
        if (int requested = masterImageQuality(99)) quality = requested;
    }
    return initHeif(writer, width, height, stride, scanLines, format, quality, flags);
}
} // namespace

void onLibraryLoadedForCaptureJpeg(HookFunction hook, const char *name, void *handle) {
    if (std::strstr(name, "libHeifWinBufExchg-jni.so") ||
        std::strstr(name, "liboplusheifwriter.so") || std::strstr(name, "libHeifEncoderWrapper.so")) {
        hookExport(hook, handle, "_ZN7android15OplusHeifWriter11initEncoderEiiiiiii",
                   reinterpret_cast<void *>(initMasterHeif), reinterpret_cast<void **>(&initHeif), "CaptureHeif");
        return;
    }
    if (!std::strstr(name, "libAlgoInterface.so")) return;
    installJpegQuality(hook, handle);
    Dl_info info{};
    auto *entry = dlsym(handle, "jinit_forward_dct");
    if (!entry || !dladdr(entry, &info)) return;
    auto *base = static_cast<unsigned char *>(info.dli_fbase);
    constexpr unsigned char id[] = {0x41,0x48,0x19,0x0e,0x5d,0x25,0x94,0x39,0x7b,0x6b,0xd3,0x4d,0x32,0x75,0xd0,0x30};
    if (std::memcmp(base + 0x2e8, id, sizeof(id))) return;
    jpegBase = base;
    if (hookExport(hook, handle, "jinit_forward_dct", reinterpret_cast<void *>(initSourceDct),
                   reinterpret_cast<void **>(&initDct), "CaptureJpeg"))
        hookExport(hook, handle, "_ZN7android25doJpegrSrcCodecProcessItfEPNS_15AlgoProcessDataE",
                   reinterpret_cast<void *>(encodeSource), reinterpret_cast<void **>(&sourceCodec), "CaptureJpeg");
}
