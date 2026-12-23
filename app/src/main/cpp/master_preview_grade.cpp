#include "master_preview_grade.h"

#include <EGL/egl.h>
#include <memory>
#include "native_hooks.h"

namespace master_preview {
namespace {
struct PreviewGradeGlState {
    GLint draw=0, read=0, program=0, vao=0, active=0, unpack=0, viewport[4]{};
    GLint unit0Texture=0, unit1Texture=0, unit0Sampler=0, unit1Sampler=0;
    GLboolean blend=0, depth=0, stencil=0, scissor=0, cull=0, dither=0, color[4]{};
    PreviewGradeGlState() {
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING,&draw);
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING,&read);
        glGetIntegerv(GL_CURRENT_PROGRAM,&program);
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING,&vao);
        glGetIntegerv(GL_ACTIVE_TEXTURE,&active);
        glGetIntegerv(GL_PIXEL_UNPACK_BUFFER_BINDING,&unpack);
        glGetIntegerv(GL_VIEWPORT,viewport);
        glGetBooleanv(GL_COLOR_WRITEMASK,color);
        blend=glIsEnabled(GL_BLEND); depth=glIsEnabled(GL_DEPTH_TEST); stencil=glIsEnabled(GL_STENCIL_TEST);
        scissor=glIsEnabled(GL_SCISSOR_TEST); cull=glIsEnabled(GL_CULL_FACE); dither=glIsEnabled(GL_DITHER);
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D,&unit0Texture); glGetIntegerv(GL_SAMPLER_BINDING,&unit0Sampler);
        glActiveTexture(GL_TEXTURE1);
        glGetIntegerv(GL_TEXTURE_BINDING_3D,&unit1Texture); glGetIntegerv(GL_SAMPLER_BINDING,&unit1Sampler);
    }
    ~PreviewGradeGlState() {
        auto restore = [](GLenum cap, GLboolean on) { if (on) glEnable(cap); else glDisable(cap); };
        restore(GL_BLEND,blend); restore(GL_DEPTH_TEST,depth); restore(GL_STENCIL_TEST,stencil);
        restore(GL_SCISSOR_TEST,scissor); restore(GL_CULL_FACE,cull); restore(GL_DITHER,dither);
        glColorMask(color[0],color[1],color[2],color[3]);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,GLuint(draw)); glBindFramebuffer(GL_READ_FRAMEBUFFER,GLuint(read));
        glViewport(viewport[0],viewport[1],viewport[2],viewport[3]);
        glUseProgram(GLuint(program)); glBindVertexArray(GLuint(vao));
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,GLuint(unpack));
        glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D,GLuint(unit0Texture)); glBindSampler(0,GLuint(unit0Sampler));
        glActiveTexture(GL_TEXTURE1); glBindTexture(GL_TEXTURE_3D,GLuint(unit1Texture)); glBindSampler(1,GLuint(unit1Sampler));
        glActiveTexture(GLenum(active));
    }
};
struct PreviewGradeGpu {
    struct Surface { GLuint texture=0; GLsizei width=0,height=0; };
    EGLContext context=EGL_NO_CONTEXT;
    GLuint program=0,fbo=0,vao=0,table=0;
    Surface center,atlas;
    std::shared_ptr<const PlainPreviewGrade> uploaded;
};
thread_local PreviewGradeGpu previewGradeGpu;

GLuint makePreviewGradeProgram() {
    constexpr char vertex[] = R"glsl(#version 300 es
out highp vec2 uv;
void main(){uv=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));gl_Position=vec4(uv*2.-1.,0.,1.);}
)glsl";
    constexpr char fragment[] = R"glsl(#version 300 es
precision highp float;
precision highp sampler3D;
in highp vec2 uv;
uniform sampler2D sourceImage;
uniform sampler3D gradeCube;
uniform float edge;
out vec4 color;
void main(){
    vec4 p=texture(sourceImage,uv);
    vec3 straight=p.rgb;
    color=p.a<=0.?p:vec4(texture(gradeCube,(clamp(straight,0.,1.)*(edge-1.)+.5)/edge).rgb,p.a);
}
)glsl";
    auto make = [](GLenum type, const char *source) {
        GLuint shader=glCreateShader(type);
        if(!shader) return GLuint(0);
        glShaderSource(shader,1,&source,nullptr);
        glCompileShader(shader);
        GLint ok=0;glGetShaderiv(shader,GL_COMPILE_STATUS,&ok);
        if(!ok){glDeleteShader(shader);return GLuint(0);}
        return shader;
    };
    GLuint vs=make(GL_VERTEX_SHADER,vertex),fs=make(GL_FRAGMENT_SHADER,fragment);
    GLuint program=0;
    if(vs&&fs) {
        program=glCreateProgram();
        if(program) {
            glAttachShader(program,vs);glAttachShader(program,fs);glLinkProgram(program);
            GLint ok=0;glGetProgramiv(program,GL_LINK_STATUS,&ok);
            if(!ok){glDeleteProgram(program);program=0;}
        }
    }
    if(vs)glDeleteShader(vs);
    if(fs)glDeleteShader(fs);
    return program;
}

// B (and each individual tile's native rendering) is untouched in storage.
// The center copies this finished grade back to its output; the atlas consumer
// instead receives a separate texture, so cached windows never accumulate T.
}  // namespace

GLuint renderPreviewGrade(GLuint source, GLsizei width, GLsizei height, PreviewTarget target, const std::shared_ptr<const PlainPreviewGrade> &grade) {
    const bool center = target == PreviewTarget::Center;
    const EGLContext ctx=eglGetCurrentContext();
    if(!grade || grade->edge<2 || !source || width<=0 || height<=0 || ctx==EGL_NO_CONTEXT) return source;
    const auto edge=GLsizei(grade->edge);
    if(grade->rgba.size()!=size_t(4)*edge*edge*edge) return source;
    auto &gpu=previewGradeGpu;
    if(gpu.context!=ctx){gpu=PreviewGradeGpu{};gpu.context=ctx;}
    PreviewGradeGlState saved;
    if(!gpu.program) gpu.program=makePreviewGradeProgram();
    if(!gpu.program) return source;
    if(!gpu.fbo)glGenFramebuffers(1,&gpu.fbo);
    if(!gpu.vao)glGenVertexArrays(1,&gpu.vao);
    if(!gpu.table)glGenTextures(1,&gpu.table);
    auto &dst=center?gpu.center:gpu.atlas;
    if(!dst.texture)glGenTextures(1,&dst.texture);
    if(!gpu.fbo||!gpu.vao||!gpu.table||!dst.texture||dst.texture==source)return source;
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
    glActiveTexture(GL_TEXTURE0);glBindSampler(0,0);
    glBindTexture(GL_TEXTURE_2D,dst.texture);
    if(dst.width!=width||dst.height!=height){
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA8,width,height,0,GL_RGBA,GL_UNSIGNED_BYTE,nullptr);
        dst.width=width;dst.height=height;
    }
    glBindFramebuffer(GL_FRAMEBUFFER,gpu.fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,dst.texture,0);
    if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)return source;
    glActiveTexture(GL_TEXTURE1);glBindSampler(1,0);
    glBindTexture(GL_TEXTURE_3D,gpu.table);
    if(gpu.uploaded!=grade){
        glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_WRAP_R,GL_CLAMP_TO_EDGE);
        glTexImage3D(GL_TEXTURE_3D,0,GL_RGBA8,edge,edge,edge,0,GL_RGBA,GL_UNSIGNED_BYTE,grade->rgba.data());
        gpu.uploaded=grade;
    }
    glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_2D,source);
    glViewport(0,0,width,height);
    glDisable(GL_BLEND);glDisable(GL_DEPTH_TEST);glDisable(GL_STENCIL_TEST);
    glDisable(GL_SCISSOR_TEST);glDisable(GL_CULL_FACE);glDisable(GL_DITHER);
    glColorMask(GL_TRUE,GL_TRUE,GL_TRUE,GL_TRUE);
    glUseProgram(gpu.program);glBindVertexArray(gpu.vao);
    glUniform1i(glGetUniformLocation(gpu.program,"sourceImage"),0);
    glUniform1i(glGetUniformLocation(gpu.program,"gradeCube"),1);
    glUniform1f(glGetUniformLocation(gpu.program,"edge"),float(edge));
    glDrawArrays(GL_TRIANGLES,0,3);
    if(center) {
        glReadBuffer(GL_COLOR_ATTACHMENT0);
        glCopyTexSubImage2D(GL_TEXTURE_2D,0,0,0,0,0,width,height);
        return source;
    }
    return dst.texture;
}

namespace {
struct PlainPreviewAtlas {
    EGLContext context=EGL_NO_CONTEXT;
    GLuint texture=0;
    int width=0,height=0;
    std::shared_ptr<const AppliedMasterPreview> applied;
};
thread_local PlainPreviewAtlas plainPreviewAtlas;
}  // namespace

void recordPreviewAtlas(GLuint texture, GLsizei width, GLsizei height, std::shared_ptr<const AppliedMasterPreview> applied) {
    plainPreviewAtlas = {eglGetCurrentContext(), texture, width, height, std::move(applied)};
}

void resetPreviewAtlas() {
    plainPreviewAtlas = {};
}

int gradePreviewAtlas(int texture) {
    const auto atlas = plainPreviewAtlas;
    if (texture <= 0 || GLuint(texture) != atlas.texture || eglGetCurrentContext() != atlas.context ||
        atlas.context == EGL_NO_CONTEXT || !atlas.applied || atlas.applied != appliedMasterPreview()) return texture;
    return int(renderPreviewGrade(atlas.texture, atlas.width, atlas.height, PreviewTarget::Atlas, atlas.applied->grade));
}

}  // namespace master_preview
