// Nikon Z8 KaijiMIPU. Tables are exported from AnyCam by nikon_engine.py.
#include "leica_frame.h"
#include "master_engine.h"
#include "master_style.h"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace mastercolor {
namespace {
using namespace detail;
using std::clamp;
struct Registers {
    float m1[9], lut3[65][3], m2[9], ycc[9], mono;
    float sector[17][32], curves[14][33], yy[65], yc[65], gy[257], gc[257];
    float cmp1[65], cmp2[65], low, high;
};
struct NikonLook : Look {
    leicawb::Profile profile;
    float toP3[9], lut1[2][65536];
    Registers modes[31];
    float base[6][32], saturation[201][42];
    uint8_t coef[447048];
};

template <size_t N> float lookup(const float (&table)[N], float x) {
    float p = clamp(x, 0.f, 4095.f) / 4095.f * (N - 1);
    int i = std::min(int(p), int(N) - 2);
    return table[i] + (table[i + 1] - table[i]) * (p - i);
}

struct Sector {
    int a, b;
    float f;
    Sector(float cb, float cr, int step) {
        float x = std::abs(cb), y = std::abs(cr);
        float pos = std::min(y * (8 * step) / std::max(x + y, 1e-6f), float(8 * step - 1)) / step;
        int i = int(pos);
        f = pos - i;
        int start = cb >= 0 ? 8 : 0;
        if (cr > 0) {
            a = i ? start + 16 + i : start;
            b = i == 7 ? 24 : start + 17 + i;
        } else {
            a = start + i;
            b = i == 7 ? 16 : a + 1;
        }
    }
    float operator()(const float *t) const { return t[a] + (t[b] - t[a]) * f; }
};

struct NikonRenderer : Renderer {
    LeicaSensor sensor;
    std::shared_ptr<const NikonLook> data;
    Registers t;
    bool flexible = false;
    std::vector<float> tone;
    bool baseOnly = false;
    double filterAxis(double code) const override { return srgbDecode(code) * 30750; }
    bool filter(const Vec3 &raw, float out[3]) const override {
        pixel(raw, out);
        return true;
    }
    void render(const Vec3 &scene, float out[3]) const override {
        Vec3 raw = sensor(scene);
        if (baseOnly) {
            for (int i = 0; i < 3; i++)
                out[i] = float(srgbEncodeLin(raw[i] / 30750));
        } else
            pixel(raw, out);
    }
    void pixel(const Vec3 &raw, float out[3]) const {
        const auto &lut = data->lut1[flexible];
        float rgb[3], result[3], l3[3];
        for (int i = 0; i < 3; i++)
            rgb[i] = clamp(float(raw[i]), 0.f, 30750.f);
        for (int i = 0; i < 3; i++) {
            auto m = t.m1 + 3 * i;
            float x = clamp(rgb[0] * m[0] + rgb[1] * m[1] + rgb[2] * m[2], 0.f, 65535.f);
            int j = std::min(65534, int(x));
            float y = std::floor(clamp(lut[j] + (lut[j + 1] - lut[j]) * (x - j), 0.f, 32767.f) / 8);
            float p = y / 4095 * 64;
            j = std::min(63, int(p));
            float v = t.lut3[j][i];
            l3[i] = std::nearbyint(clamp(v + (t.lut3[j + 1][i] - v) * (p - j), 0.f, 4095.f));
        }
        for (int i = 0; i < 3; i++) {
            float sum = 0;
            for (int j = 0; j < 3; j++)
                sum += std::round(l3[j] * t.m2[3 * i + j] / 64);
            result[i] = std::round(sum / 8);
        }
        auto chroma = [](float u, float v) { return (std::abs(u) + std::abs(v) + std::abs(u + v) + std::abs(u - v)) * 0.25f; };
        auto limit = [](float x) { return clamp(x, -2048.f, 2047.f); };
        auto positive = [](float x) { return clamp(x, 0.f, 4095.f); };
        auto gain = [](float x) { return clamp(x, 0.f, 1023.f); };
        float y = positive(result[0]), u = limit(result[1]), v = limit(result[2]);
        Sector sector(u, v, 64);
        auto s = [&](int i) { return sector(t.sector[i]); };
        float c = chroma(u, v);
        auto curve = [&](int i, float x) { return lookup(t.curves[i], x); };
        auto mod = [&](int i, int j, float x) { return gain(256 + (curve(i, x) - 256) * (s(j) / 256)); };
        float gcc = gain(mod(0, 6, c * 2) * mod(1, 7, c * 4) * curve(2, c * 4) / 65536);
        float gcy = gain(mod(3, 8, c * 2) * mod(4, 9, c * 4) / 256);
        float gyc = gain(mod(5, 10, y) * mod(6, 11, y) / 256);
        float h0 = clamp(curve(7, c * 4) * s(12) / 256, -512.f, 511.f);
        float h1 = clamp(curve(8, c * 4) * s(13) / 256, -512.f, 511.f);
        float h = (256 + clamp((h0 + h1) * 0.5f, -256.f, 255.f)) * 8;
        float co = curve(12, h), si = curve(13, h);
        float yv = gain(curve(9, c * 8) * curve(10, 4095 - y) / 256);
        float gycc = gain(256 + gain(256 - yv) * (s(15) / 256) - s(15));
        float bound = curve(11, c * 4);
        float dy = clamp(lookup(t.yy, y) * s(14) / 256, -bound, bound);
        y = positive(y * (gcy / 256) + s(4) * u + s(5) * v + dy);
        float g = clamp(gycc * gcc * gyc / 16777216, 0.f, 15.999f);
        float a = clamp((s(0) * u + s(1) * v) * g, -4096.f, 4095.f);
        float b = clamp((s(2) * u + s(3) * v) * g, -4096.f, 4095.f);
        u = limit(co * a - si * b);
        v = limit(si * a + co * b);
        if (t.mono) {
            float q[] = {std::floor(y), std::floor(u), std::floor(v)};
            for (int i = 0; i < 3; i++) {
                float sum = 0;
                for (int j = 0; j < 3; j++)
                    sum += std::trunc(q[j] * t.ycc[3 * i + j] / 128);
                result[i] = std::trunc(sum / 8);
            }
            y = positive(result[0]);
            u = clamp(result[1], -4096.f, 4095.f);
            v = clamp(result[2], -4096.f, 4095.f);
        }
        float shift = Sector(u, v, 16)(t.sector[16]);
        float k = lookup(t.yc, y);
        u = limit(u * k);
        v = limit(v * k);
        float x = positive(y + chroma(u, v) * shift / 1024);
        y = positive(y * lookup(t.gy, x));
        u = limit(u * lookup(t.gc, x));
        v = limit(v * lookup(t.gc, x));
        if (!tone.empty()) {
            int j = std::min(4094, int(y));
            y = tone[j] + (tone[j + 1] - tone[j]) * (y - j);
        }
        if (t.high < 4095 || t.low > 0) {
            float r = y + 1436 * v / 1024, green = y - 352 * u / 1024 - 731 * v / 1024, blue = y + 1815 * u / 1024;
            float scale =
                lookup(t.cmp1, std::max({r, green, blue}) - t.high) * lookup(t.cmp2, t.low - std::min({r, green, blue}));
            u = limit(u * scale);
            v = limit(v * scale);
        }
        y = std::floor(y);
        u = std::floor(u);
        v = std::floor(v);
        rgb[0] = y + std::floor(1436 * v / 1024);
        rgb[1] = y + std::floor(-352 * u / 1024) + std::floor(-731 * v / 1024);
        rgb[2] = y + std::floor(1815 * u / 1024);
        for (auto &ch : rgb)
            ch = std::pow(positive(ch) / 4095, 563.f / 256);
        for (int i = 0; i < 3; i++) {
            const auto *m = data->toP3 + 3 * i;
            out[i] = clamp(m[0] * rgb[0] + m[1] * rgb[1] + m[2] * rgb[2], 0.f, 1.f);
        }
    }

    // Values decoded from Nikon's big-endian Picture Control records by NikonRecipes.
    void recipe(const int32_t *p) {
        auto coeff = [&](int pos) { return int(data->coef[pos]) + int(data->coef[pos + 1]) * 256; };
        auto signedCoeff = [&](int pos) { return int(int16_t(coeff(pos))); };
        auto div = [](int64_t x, int d) { return int((x + (x < 0 ? -d / 2 : d / 2)) / d); };
        const auto &sat = data->saturation[100 + clamp(p[4], -100, 100)];
        std::copy_n(sat, 9, t.m2);
        std::copy_n(sat + 9, 33, t.curves[2]);

        int hi = div(p[0] * 6, 10), sh = div(p[1] * 6, 10);
        int w = div(p[2] * coeff(p[2] < 0 ? 0x6829c : 0x6829e), 100);
        int b = div(p[3] * coeff(p[3] < 0 ? 0x682a0 : 0x682a2), 100);
        int slope = div((w - b) * 64 + 262144, 256), y0 = b * 64;
        int xb = b > 0 ? coeff(0x682a6) : 0, xw = w < 0 ? coeff(0x682a4) : 256;
        int knots[257];
        for (int x = 0; x <= 256; x++) {
            int y = slope * x + y0;
            if (x < xb) {
                int a = div(slope, xb) + div(-(xb * slope + y0), xb * xb);
                y = a * x * x + (slope - 2 * xb * a) * x;
            } else if (x > xw) {
                int dx = 256 - xw;
                int a = div(262144 - xw * slope - y0, dx * dx) - div(slope, dx);
                int m = slope - 2 * xw * a;
                y = a * x * x + m * x + 262144 - 65536 * a - 256 * m;
            }
            int dh = signedCoeff(0x62c22 + x * 8 + (hi < 0 ? 4 : 6));
            int ds = signedCoeff(0x6342a + x * 8 + (sh < 0 ? 4 : 6));
            knots[x] = clamp(
                p[40] ? div(p[41 + x] * 4095, 32767) : y / 64 + div(std::abs(hi) * dh, 60) + div(std::abs(sh) * ds, 60), 0, 4095);
        }
        tone.resize(4096);
        for (int i = 0; i < 4096; i++) {
            int j = i / 16;
            tone[i] = knots[j] + div((knots[j + 1] - knots[j]) * (i % 16), 16);
        }

        // Eight colour bands drive 32 CPXS sectors.
        int q = coeff(0x2d6b2), step = std::max(1, (q + 256) >> 9);
        for (int i = 0; i < 32; i++) {
            int hue = 0, chroma = 1024, pe = 0, pf = 0;
            for (int j = 0; j < 8; j++) {
                auto delta = [&](int base, int v) {
                    return div(signedCoeff(base + 2 * (j + (v < 0 ? 0 : 8))) * std::abs(v), 100);
                };
                const auto *m = p + 5 + 3 * j;
                hue += delta(0x66520 + i * 32, m[0]);
                int ds = delta(0x675a2 + i * 32, m[1]);
                chroma += ds;
                if (m[1] > 0) {
                    pe += div(ds * signedCoeff(0x67522 + i * 4), 1024);
                    pf += div(ds * signedCoeff(0x67524 + i * 4), 1024);
                }
                pe += delta(0x66920 + i * 64, m[2]);
                pf += delta(0x66940 + i * 64, m[2]);
            }
            hue = (hue % (4 * q) + 4 * q) % (4 * q);
            auto cosine = [&](int angle) {
                int x = angle % (4 * q);
                if (x > 2 * q)
                    x = 4 * q - x;
                return (x > q ? -1 : 1) * signedCoeff(0x67120 + 2 * std::min(512, (x > q ? 2 * q - x : x) / step));
            };
            int co = cosine(hue), si = cosine(5 * q - hue);
            for (int j = 0; j < 2; j++) {
                int a = int(data->base[j][i]), c = int(data->base[j + 2][i]);
                auto rot = [&](int n) { return clamp(div(int64_t(n) * std::max(0, chroma), 1 << 20), -512, 511) / 256.f; };
                t.sector[j][i] = rot(a * co - c * si);
                t.sector[j + 2][i] = rot(c * co + a * si);
            }
            t.sector[4][i] = (data->base[4][i] + div(pe, 128)) / 256;
            t.sector[5][i] = (data->base[5][i] + div(pf, 128)) / 256;
        }

        // Highlight, midtone and shadow weights for the 65-point RGB curve.
        int balance = div(p[39] * coeff(0x21c1c), 100);
        int half = std::max(1, coeff(0x21c1e) + div(p[38] * coeff(0x21c20), 100));
        int k[4];
        for (int j = 0; j < 4; j++)
            k[j] = coeff(0x679a2 + 2 * j) - balance;
        auto knot = [](int x) { return clamp(x / 16 + 1, 0, 65); };
        for (int i = 0; i < 65; i++) {
            auto rise = [&](int x) { return div((i * 16 - x) * 256, half); };
            int weights[] = {i >= knot(k[3])          ? 256
                             : i >= knot(k[3] - half) ? rise(k[3] - half)
                                                      : 0,
                             i < knot(k[1] - half)   ? 0
                             : i < knot(k[1])        ? rise(k[1] - half)
                             : i < knot(k[2])        ? 256
                             : i < knot(k[2] + half) ? 256 - rise(k[2])
                                                     : 0,
                             i < knot(k[0])          ? 256
                             : i < knot(k[0] + half) ? 256 - rise(k[0])
                                                     : 0};
            int y = 0, rgb[3] = {};
            for (int j = 0; j < 3; j++) {
                const auto *g = p + 29 + j * 3;
                int pos = 0x67a2c + ((g[0] % 360 + 360) % 360) * 6;
                y += div(div(coeff(0x21c22) * g[2], 100) * weights[j], 256);
                for (int c = 0; c < 3; c++)
                    rgb[c] += div(div(signedCoeff(pos + 2 * c) * g[1], 100) * weights[j], 256);
            }
            for (int c = 0; c < 3; c++)
                t.lut3[i][c] = clamp(i * 64 + div(y, 16) + div(coeff(0x679aa + 2 * i) * rgb[c], 1024), 0, 4095);
        }
    }
};

class NikonStyle : public Style {
  public:
    const char *id() const override { return "nikon"; }
    bool ownsKind(uint32_t kind) const override { return kind == 21; }
    bool sensorInput() const override { return true; }
    std::shared_ptr<const Look> parse(uint32_t, const std::vector<uint8_t> &blob, size_t &at) const override {
        auto d = std::make_shared<NikonLook>();
        auto &p = d->profile;
        p.hasFm = true;
        p.hd = 90;
        p.sd = 30;
        if (!readMat(blob, at, p.cm1) || !readMat(blob, at, p.cm2) || !readMat(blob, at, p.fm1) || !readMat(blob, at, p.fm2) ||
            !readFloats(blob, at, 8100, p.hs1) || !readFloats(blob, at, 8100, p.hs2))
            return nullptr;
        auto read = [&](auto &dst) {
            if (at + sizeof(dst) > blob.size())
                return false;
            std::memcpy(&dst, blob.data() + at, sizeof(dst));
            at += sizeof(dst);
            return true;
        };
        if (!read(d->toP3) || !read(d->lut1) || !read(d->modes) || !read(d->base) || !read(d->saturation) || !read(d->coef))
            return nullptr;
        return d;
    }
    std::unique_ptr<Renderer> prepare(const std::shared_ptr<const Look> &file, const Key &key, const Vec3 &grey) const override {
        auto r = std::make_unique<NikonRenderer>();
        r->data = std::static_pointer_cast<const NikonLook>(file);
        r->baseOnly = key.params.count("filter_base");
        int pick = int(style::param(key, "nikon_pc", 0, -10000000, 30));
        r->flexible = pick < 0 || pick == 10;
        r->t = r->data->modes[pick < 0 ? 10 : pick];
        if (pick < 0 && !r->baseOnly) {
            std::vector<uint8_t> bytes;
            int32_t params[298];
            if (!readFile(engineDir() + "/user/nikon_np3_" + std::to_string(-pick), bytes) || bytes.size() != sizeof(params))
                return nullptr;
            std::memcpy(params, bytes.data(), sizeof(params));
            r->recipe(params);
        }
        if (key.params.count("nikon_filter"))
            return r;
        leicawb::Profile src;
        leicawb::Vec3 neutral;
        if (!sceneLensProfile(key.lens, src) || !leicaFrameNeutral(key, neutral))
            return nullptr;
        auto white = src.whiteOfNeutral(neutral);
        auto wb = white;
        double temp = style::param(key, "wb_temp", 0, -800, 800);
        double tint = style::param(key, "wb_tint", 0, -50, 50);
        if (temp != 0 || tint != 0) {
            double cct, duv;
            leicawb::cctDuv(white, cct, duv);
            wb = leicawb::whiteFromCctDuv(clamp(cct + temp, 1667., 25000.), duv - tint * 0.0002);
        }
        auto target = r->data->profile.neutralOfWhite(wb);
        for (double &v : target)
            v = 1 / v;
        if (!r->sensor.prepare(key, grey, r->data->profile, white, target, std::exp2(style::exposure(key)) * 30750. * (0.0941414 / 0.18)))
            return nullptr;
        return r;
    }
};
} // namespace

const Style &nikonStyle() {
    static const NikonStyle style;
    return style;
}
} // namespace mastercolor
