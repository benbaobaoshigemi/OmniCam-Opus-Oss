package local.jiege.hook.filterpanel;

import android.graphics.Rect;
import android.opengl.EGL14;
import android.opengl.GLES11Ext;
import static android.opengl.GLES30.*;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.nio.FloatBuffer;
import java.util.List;
import java.util.function.Supplier;
import local.jiege.hook.mastercolor.StripTables;
import local.jiege.catalog.MasterLookCatalog;

/** Draw the strip atlas from the same external YUV texture and mesh as the camera's BasicTone pass. */
final class LookStripRenderer {
    static final String PREFIX = "master_look_slot_";
    private final StripTables tables;
    private final int size;
    private volatile int centre;
    private static final ThreadLocal<Gl> resources = new ThreadLocal<>();
    private FloatBuffer vertices;

    LookStripRenderer(MasterLookCatalog pages, int page) {
        size = pages.getLabels().length;
        tables = new StripTables(pages);
        centre(page);
    }

    void centre(int page) {
        centre = page;
        tables.update(page);
    }

    void close() { tables.close(); }

    static void install(ClassLoader loader, Supplier<LookStripRenderer> active) {
        Class<?> canvas = XposedHelpers.findClass("com.oplus.camera.filter.FilterMenuCanvas2D", loader);
        XposedBridge.hookAllMethods(canvas, "doBasicToneLmtConvert", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                LookStripRenderer strip = active.get();
                if (strip == null) return;
                // The stock conversion clears the same dirty bit as the main preview.
                // Pass through the external texture and grade each tile directly instead.
                List<?> buffers = (List<?>) XposedHelpers.getObjectField(x.thisObject, "mNormalBuffers");
                strip.vertices = (FloatBuffer) buffers.get(0);
                x.setResult(local.jiege.hook.common.Symbols.get().get("FilterStrip.textureId", x.args[0]));
            }
        });
    }

    private static int state(int key) {
        int[] value = new int[1];
        glGetIntegerv(key, value, 0);
        return value[0];
    }

    boolean draw(Object[] args) {
        List<?> items = (List<?>) args[0];
        if (items.isEmpty() || vertices == null) return false;
        String first = (String) XposedHelpers.getObjectField(items.get(0), "filterId");
        if (first == null || !first.startsWith(PREFIX)) return false;
        Gl gl = resources.get();
        if (gl == null || gl.context != EGL14.eglGetCurrentContext().getNativeHandle()) {
            gl = new Gl();
            resources.set(gl);
        }
        tables.update(centre);
        gl.draw(this, items, (Integer) args[1], (Integer) args[2], (Integer) args[3], (Integer) args[4]);
        return true;
    }

    private static final class Gl {
        private static final String VERTEX = """
                #version 300 es
                layout(location=0) in vec2 pos;
                layout(location=1) in vec2 tex;
                out vec2 uv;
                void main() {
                    gl_Position = vec4(pos,0.,1.);
                    // Meishe flips both axes before atlas placement.
                    uv = vec2(1.) - tex;
                }
                """;
        private static final String FRAGMENT = """
                #version 300 es
                #extension GL_EXT_YUV_target : require
                precision highp float;
                uniform highp __samplerExternal2DY2YEXT source;
                uniform highp sampler3D cube;
                uniform vec4 tile;
                in vec2 uv;
                out vec4 color;
                void main() {
                    vec2 d = abs(gl_FragCoord.xy - tile.xy) - (tile.z - tile.w);
                    float coverage = clamp(tile.w + 0.5 - length(max(d,0.)),0.,1.);
                    vec3 yuv = texture(source,uv).rgb - vec3(0.,.5,.5);
                    vec3 rgb = mat3(1.,1.,1., 0.,-.34486,1.771484, 1.40144,-.71462,0.) * yuv;
                    float n = float(textureSize(cube,0).x);
                    color = vec4(texture(cube,(rgb*(n-1.)+.5)/n).rgb,1.) * coverage;
                }
                """;
        final long context = EGL14.eglGetCurrentContext().getNativeHandle();
        final int program, fbo, vao, mesh, tile;
        FloatBuffer uploadedMesh;
        final int[] textures = new int[9];
        final float[][] uploaded = new float[9][];

        Gl() {
            program = glCreateProgram();
            compile(GL_VERTEX_SHADER, VERTEX);
            compile(GL_FRAGMENT_SHADER, FRAGMENT);
            glLinkProgram(program);
            int[] id = new int[1];
            glGetProgramiv(program, GL_LINK_STATUS, id, 0);
            if (id[0] == 0) throw new IllegalStateException(glGetProgramInfoLog(program));
            glGenBuffers(1, id, 0);
            mesh = id[0];
            tile = glGetUniformLocation(program, "tile");
            glGenFramebuffers(1, id, 0);
            fbo = id[0];
            glGenVertexArrays(1, id, 0);
            vao = id[0];
            glGenTextures(textures.length, textures, 0);
        }

        void compile(int kind, String source) {
            int shader = glCreateShader(kind);
            glShaderSource(shader, source);
            glCompileShader(shader);
            int[] ok = new int[1];
            glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new IllegalStateException(glGetShaderInfoLog(shader));
            glAttachShader(program, shader);
            glDeleteShader(shader);
        }

        void draw(LookStripRenderer strip, List<?> items, int input, int out, int width, int height) {
            int oldFbo = state(GL_DRAW_FRAMEBUFFER_BINDING), oldProgram = state(GL_CURRENT_PROGRAM);
            int oldVao = state(GL_VERTEX_ARRAY_BINDING), oldBuffer = state(GL_ARRAY_BUFFER_BINDING);
            int unit = state(GL_ACTIVE_TEXTURE);
            boolean blend = glIsEnabled(GL_BLEND), scissor = glIsEnabled(GL_SCISSOR_TEST);
            int[] viewport = new int[4];
            glGetIntegerv(GL_VIEWPORT, viewport, 0);
            int[] box = new int[4];
            glGetIntegerv(GL_SCISSOR_BOX, box, 0);
            glActiveTexture(GL_TEXTURE0);
            int external = state(GLES11Ext.GL_TEXTURE_BINDING_EXTERNAL_OES);
            glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, input);
            glActiveTexture(GL_TEXTURE1);
            int oldCube = state(GL_TEXTURE_BINDING_3D);
            try {
                glDisable(GL_SCISSOR_TEST);
                glDisable(GL_BLEND);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
                glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, out, 0);
                glClearBufferfv(GL_COLOR, 0, new float[4], 0);
                glUseProgram(program);
                glUniform1i(glGetUniformLocation(program, "source"), 0);
                glUniform1i(glGetUniformLocation(program, "cube"), 1);
                glBindVertexArray(vao);
                glBindBuffer(GL_ARRAY_BUFFER, mesh);
                if (strip.vertices != uploadedMesh) {
                    FloatBuffer data = strip.vertices.duplicate();
                    data.clear();
                    glBufferData(GL_ARRAY_BUFFER, data.capacity() * Float.BYTES, data, GL_STATIC_DRAW);
                    uploadedMesh = strip.vertices;
                }
                for (int a = 0; a < 2; a++) {
                    glEnableVertexAttribArray(a);
                    glVertexAttribPointer(a, 2, GL_FLOAT, false, 16, a * 8);
                }
                Rect first = (Rect) XposedHelpers.getObjectField(items.get(0), "rect");
                boolean horizontal = items.size() > 1 && first.left != ((Rect) XposedHelpers.getObjectField(items.get(1), "rect")).left;
                // Meishe doCovert uses rect.top as the GL bottom. doHengCovert mirrors it
                // across the 84 dp atlas instead.
                int atlasHeight = horizontal ? Math.round(android.app.AndroidAppHelper.currentApplication()
                        .getResources().getDisplayMetrics().density * 84) : 0;
                for (Object item : items) {
                    String id = (String) XposedHelpers.getObjectField(item, "filterId");
                    int page = Integer.parseInt(id.substring(PREFIX.length()));
                    if (page >= strip.size || Math.abs(page - strip.centre) > 4) continue;
                    float[] table = strip.tables.get(page);
                    if (table == null) continue;
                    int slot = page % textures.length;
                    glBindTexture(GL_TEXTURE_3D, textures[slot]);
                    if (uploaded[slot] != table) {
                        int n = (int) Math.round(Math.cbrt(table.length / 3));
                        glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                        glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                        glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                        glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                        glTexParameteri(GL_TEXTURE_3D, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
                        glTexImage3D(GL_TEXTURE_3D, 0, GL_RGB16F, n, n, n, 0, GL_RGB, GL_FLOAT, FloatBuffer.wrap(table));
                        uploaded[slot] = table;
                    }
                    Rect rect = (Rect) XposedHelpers.getObjectField(item, "rect");
                    int side = rect.height();
                    int x = rect.centerX(), y = horizontal ? atlasHeight - rect.centerY() : rect.centerY();
                    float radius = XposedHelpers.getFloatField(item, "radiusRatio") * side;
                    glUniform4f(tile, x, y, side * .5f, radius);
                    int w = Math.round(side * Math.max(1f, (float) width / height));
                    int h = Math.round(side * Math.max(1f, (float) height / width));
                    glViewport(x - w/2, y - h/2, w, h);
                    glEnable(GL_SCISSOR_TEST);
                    glScissor(x-side/2, y-side/2, side, side);
                    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                }
            } finally {
                glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, 0, 0);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, oldFbo);
                glBindVertexArray(oldVao);
                glBindBuffer(GL_ARRAY_BUFFER, oldBuffer);
                glUseProgram(oldProgram);
                glBindTexture(GL_TEXTURE_3D, oldCube);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, external);
                glScissor(box[0], box[1], box[2], box[3]);
                glActiveTexture(unit);
                glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
                if (blend) glEnable(GL_BLEND);
                if (!scissor) glDisable(GL_SCISSOR_TEST);
            }
        }
    }
}
