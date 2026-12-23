#pragma once

#include <string>
#include <cstring>
#include <dlfcn.h>
#include <GLES3/gl3.h>

namespace adobe_shader {

constexpr int kLinearPair = 15;

// The preview and the two YUV capture passes use different GLSL versions.
// Both consume the same Meishe sampler bindings and reciprocal-CCT weight.
constexpr char kRender[] = R"glsl(
// 33 slices of linear P3. Three byte planes preserve all the binary16
// source levels while keeping Meishe's two existing RGB8 texture bindings.
vec3 mcDigits(highp sampler2D lut,vec2 p){
    return floor(texture2D(lut,(p+.5)/vec2(4225.,65.)).rgb*(255./8.)+.5);
}
vec3 mcNode(highp sampler2D lut,vec2 p){
    vec2 d=vec2(1089.,0.);
    vec3 e=mcDigits(lut,p);
    vec3 f=mcDigits(lut,p+d)*32.+mcDigits(lut,p+2.*d);
    return (f+step(1.,e)*1024.)*exp2(max(e,1.)-25.);
}
vec3 mcLinear(vec3 p,float w){
    vec3 low=min(floor(p),vec3(31.));
    vec3 f=p-low;
    vec3 result=vec3(0.);
    for(int i=0;i<8;++i){
        float k=float(i);
        vec3 offset=mod(floor(vec3(k,k*.5,k*.25)),2.);
        vec3 q=low+offset;
        vec2 pos=vec2(q.b+33.*q.g,q.r);
        vec3 c=mcNode(lutSampler,pos);
        if(w>0.)c=mix(c,mcNode(lutSampler2,pos),w);
        vec3 a=mix(1.-f,f,offset);
        result+=c*(a.r*a.g*a.b);
    }
    return result;
}
float mcValue(float x){
    vec3 a=mcDigits(lutSampler,vec2(x,64.));
    float b=mcDigits(lutSampler,vec2(x+1025.,64.)).r;
    return dot(a,vec3(32768.,1024.,32.))+b;
}
float mcAxis(float u,float gain){
    float v=u/.8;
    float s=(v>1.?exp2((u-.8)*35.):(v<.03125?v/16.:pow(v,1.8)))*gain;
    return s>1.?min(1.,.8+log2(s)/35.):.8*(s<.001953125?s*16.:pow(s,1./1.8));
}
vec3 mcHlg(vec3 x){
    vec3 v=mix(x/12.92,pow((x+.055010719)/1.055010719,vec3(2.4)),step(vec3(.039293370707),x));
    v*=pow(max(1.e-24,dot(v,vec3(.2627,.678,.0593))),-1./6.);
    return min(vec3(1.),mix(sqrt(v*3.),.17883277*log(max(vec3(1.e-16),v*12.-.28466892))+.55991073,step(vec3(1./12.),v)));
}
vec3 mcRender(vec3 u,float mcWeight){
    float ev=mcValue(1024.)-400.;
    if(ev!=0.){
        float gain=exp2(ev*.01);
        u=vec3(mcAxis(u.r,gain),mcAxis(u.g,gain),mcAxis(u.b,gain));
    }
    vec3 p=clamp(u,0.,1.)*32.;
    vec3 v=mcLinear(p,clamp(mcWeight,0.,1.));
    vec3 e=mix(12.92*v,1.055010719*pow(v,vec3(1./2.4))-.055010719,step(vec3(.00304128256),v));
    vec3 w=vec3(.299,.587,.114);
    float y=dot(e,w);
    if(y<=0.)return vec3(0.);
    e/=max(e.r,max(e.g,e.b));
    float lo=0.,hi=1.;
    for(int j=0;j<20;j++){
        float m=.5*(lo+hi);
        vec3 q=floor(mcHlg(e*m)*1023.+.5);
        float l=dot(w,vec3(mcValue(q.r),mcValue(q.g),mcValue(q.b)))/1000000.;
        if(l<y)lo=m;else hi=m;
    }
    return mcHlg(e*(lo+hi)*.5);
}
)glsl";

inline void replaceAll(std::string &s, const char *from, const char *to) {
    for (size_t at = 0; (at = s.find(from, at)) != std::string::npos; at += std::strlen(to))
        s.replace(at, std::strlen(from), to);
}

inline bool patch(std::string &s, bool preview) {
    const auto main = s.find("void main()");
    const auto lut = s.find(preview ? "if (ubuf.lutOn == 1)" : "if (lutOn == 1)", main);
    if (lut == s.npos || s.find("lutIntpFactor", lut) == s.npos ||
        s.find("sampler2D lutSampler2;") == s.npos) return false;
    if (preview) {
        // The generated shader's pass-through else block identifies the
        // input and output SSA variables, which vary with the effect stack.
        auto end = s.find("ubuf.lutIntpFactor", lut);
        int depth = 0;
        for (auto i = lut; i <= end; ++i) depth += (s[i] == '{') - (s[i] == '}');
        while (depth && ++end < s.size()) depth += (s[end] == '{') - (s[end] == '}');
        if (end >= s.size()) return false;
        const auto block = s.find('{', end);
        if (block == s.npos) return false;
        unsigned dst, src;
        if (std::sscanf(s.c_str()+block, "{ _%u = _%u;", &dst, &src) != 2) return false;
        const auto input = "_" + std::to_string(src);
        s.insert(lut, "if(ubuf.lutOn==1&&ubuf.lutType==15){_" + std::to_string(dst)
            + "=vec4(mcRender(" + input + ".xyz,ubuf.lutIntpFactor)," + input + ".w);}else ");
        s.insert(main, kRender);
        // The serialized shader has a fixed byte count. Shorten only the
        // compiler's temporaries and whitespace, leaving reflection intact.
        replaceAll(s, "param_", "j");
        replaceAll(s, " = ", "=");
        replaceAll(s, ", ", ",");
        replaceAll(s, "    ", "");
        replaceAll(s, ";\n", ";");
    } else {
        if (s.find("currentColor.rgb", lut) == s.npos) return false;
        s.insert(lut, "if(lutOn==1&&lutType==15){currentColor.rgb=mcRender(currentColor.rgb,lutIntpFactor);}else ");
        std::string render = kRender;
        replaceAll(render, "texture2D(", "texture(");
        s.insert(main, render);
    }
    replaceAll(s, "mediump float lutIntpFactor;", "highp float lutIntpFactor;");
    replaceAll(s, "mediump sampler2D lutSampler", "highp sampler2D lutSampler");
    return true;
}

using Uncompress = int (*)(unsigned char *, unsigned long *, const unsigned char *, unsigned long);
inline Uncompress unpack;
inline decltype(&glShaderSource) source;

inline bool fromMeishe(void *pc) {
    Dl_info lib{};
    return dladdr(pc, &lib) && lib.dli_fname && std::strstr(lib.dli_fname, "libmsnativefilter.so");
}

// Modify the decompressed resource before MRA hashes its source for the binary cache.
inline int previewSource(unsigned char *dst, unsigned long *len, const unsigned char *src, unsigned long size) {
    int r = unpack(dst, len, src, size);
    if (r || *len < 4096 || !fromMeishe(__builtin_return_address(0))) return r;
    auto *start = static_cast<char *>(memmem(dst, *len, "#version 100", 12));
    if (!start || start < reinterpret_cast<char *>(dst)+4) return r;
    uint32_t n;
    std::memcpy(&n, start-4, 4);
    if (n > *len - (start-reinterpret_cast<char *>(dst))) return r;
    std::string s(start, n);
    if (!patch(s, true)) return r;
    __android_log_print(4,"MasterColor","Adobe preview shader %zu / %u",s.size(),n);
    if (s.size() <= n) {
        s.resize(n, ' ');
        std::memcpy(start, s.data(), n);
    }
    return r;
}

inline void captureSource(GLuint id, GLsizei count, const GLchar *const *parts, const GLint *lengths) {
    if (count > 0 && fromMeishe(__builtin_return_address(0))) {
        std::string s;
        for (int i = 0; i < count; ++i)
            s.append(parts[i], lengths && lengths[i] >= 0 ? lengths[i] : std::strlen(parts[i]));
        if (s.find("GL_EXT_YUV_target") != s.npos && patch(s, false)) {
            const char *code = s.c_str();
            __android_log_print(4,"MasterColor","Adobe YUV shader %zu",s.size());
            return source(id, 1, &code, nullptr);
        }
    }
    source(id, count, parts, lengths);
}

} // namespace adobe_shader

