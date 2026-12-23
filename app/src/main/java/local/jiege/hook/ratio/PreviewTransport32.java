package local.jiege.hook.ratio;

import android.graphics.SurfaceTexture;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.util.Pair;
import android.util.Size;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.ModeName;
import local.jiege.hook.common.Symbols;

/**
 * Keep the 3:2 UI and capture contract. Use the corresponding stock 4:3 HAL preview streams,
 * then center-crop only the handset viewfinder. PMA110 / 7.006.435 host entry points.
 */
public final class PreviewTransport32 {
    private static final String TAG = "PreviewTransport32";
    private static final String EXTRA = "transport32.scope";
    private static final String PREVIEW = "preview";
    private static final String FRAME = "preview_frame";
    private static final String APS_NATIVE_SIZE = "local.jiege.ratio32PreviewSize";
    private static final int HAL_PAIR = 1;

    private final ThreadLocal<Choose> choose = new ThreadLocal<>();
    private final ThreadLocal<Sizing> sizing = new ThreadLocal<>();
    private final ThreadLocal<BuildStreams> streams = new ThreadLocal<>();
    private final ThreadLocal<Object> textureOwner = new ThreadLocal<>();
    private final ThreadLocal<Object> draw = new ThreadLocal<>();
    private final ThreadLocal<Size> apsInitSize = new ThreadLocal<>();
    private final ThreadLocal<float[]> scratch = ThreadLocal.withInitial(() -> new float[16]);

    private final ClassLoader loader;
    private final Symbols symbols;
    private volatile WeakReference<SurfaceTexture> mainTexture = new WeakReference<>(null);
    private volatile Choose offered;
    private volatile BuildStreams live;

    private static final class Choose {
        Size main;
        Size display;
        boolean cameraModeChecked;
        Object cameraInfo;
    }

    private static final class Sizing {
        final Choose config;
        final Object cameraInfo;

        Sizing(Choose config, Object cameraInfo) {
            this.config = config;
            this.cameraInfo = cameraInfo;
        }
    }

    private static final class BuildStreams {
        final Choose plan;
        final Object config;
        final Map<String, Size> nativeSizes = new HashMap<>();
        Size primary;
        Size analysis;

        BuildStreams(Choose plan, Object config) {
            this.plan = plan;
            this.config = config;
        }

        boolean containsBuffer(int width, int height) {
            return same(primary, width, height) || same(analysis, width, height);
        }
    }

    private PreviewTransport32(ClassLoader loader, Symbols symbols) {
        this.loader = loader;
        this.symbols = symbols;
    }

    public static void install(ClassLoader loader) {
        if (!"PMA110".equals(Build.MODEL)) return;
        Log.guard(TAG, "stock preview transport", () -> {
            Symbols symbols = Symbols.get();
            new PreviewTransport32(loader, symbols).hook();
        });
    }

    private Class<?> cls(String name) {
        return XposedHelpers.findClass(name, loader);
    }

    private static Method method(Class<?> type, String name, Class<?>... parameters) throws Exception {
        Method method = type.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private void hook() throws Throwable {
        // Resolve the complete pair of producer/consumer paths before installing any hooks.
        Class<?> sdkConfig = cls("com.oplus.ocs.camera.common.parameter.SdkCameraDeviceConfig");
        ClassLoader sdkLoader = sdkConfig.getClassLoader();
        Class<?> sdkMode = XposedHelpers.findClass("com.oplus.ocs.camera.producer.mode.BaseMode", sdkLoader);
        Class<?> proMode = XposedHelpers.findClass("com.oplus.ocs.camera.producer.mode.ProfessionalMode", sdkLoader);
        Class<?> keys = XposedHelpers.findClass("com.oplus.ocs.camera.metadata.UConfigureKeys", sdkLoader);
        Class<?> session = XposedHelpers.findClass("com.oplus.ocs.camera.producer.device.CameraSessionEntity", sdkLoader);
        Class<?> tag = XposedHelpers.findClass("com.oplus.ocs.camera.common.util.ApsRequestTag", sdkLoader);
        Class<?> aps = XposedHelpers.findClass("com.oplus.ocs.camera.consumer.ApsProcessor", sdkLoader);
        String apsPrefix = "com.oplus.ocs.camera.consumer.apsAdapter.adapter.";
        Class<?> apsParams = XposedHelpers.findClass(apsPrefix + "ApsParameters", sdkLoader);
        Class<?> apsKey = XposedHelpers.findClass(apsPrefix + "ApsParameters$Key", sdkLoader);
        Class<?> apsModel = XposedHelpers.findClass(apsPrefix + "ApsParameters$ParameterModel", sdkLoader);
        Class<?> apsInit = XposedHelpers.findClass(apsPrefix + "ApsInitParameter", sdkLoader);
        Method configure = symbols.method("Preview.session");
        Method provider = symbols.method("Preview.provider");
        Method select = symbols.method("Preview.select");
        Method fps = symbols.method("Preview.fps");
        Method useCaseValues = method(sdkMode, "getUseCaseValues", String.class);
        Method build = method(sdkMode, "buildStreamSurface", sdkConfig, String.class);
        Method allSurfaces = method(session, "getAllSurfaceWrapper");
        Method onSession = method(aps, "onSessionConfigured", tag, boolean.class);
        Method apsSet = method(apsModel, "setParameter", apsKey, Object.class);
        Object apsPreviewSize = XposedHelpers.getStaticObjectField(apsParams, "KEY_PREVIEW_SIZE");
        Method wrapper = method(sdkMode, "getSurfaceWrapper", sdkConfig, int.class, String.class, String.class,
                Size.class, Size.class, boolean.class, String.class);
        Method updateSurface = symbols.method("Preview.updateSurface");
        Method defaultBuffer = method(SurfaceTexture.class, "setDefaultBufferSize", int.class, int.class);
        Method transform = symbols.method("Preview.transform");
        Method drawSurface = symbols.method("Preview.drawTexture");
        Method drawEffect = symbols.method("Preview.drawBuffer");
        Method effectProcess = symbols.method("Preview.effect");
        String uiTexture = symbols.name("PreviewUI.texture");
        String renderTexture = symbols.name("PreviewRenderer.texture");
        String matrix = symbols.name("PreviewEffect.matrix");
        Method buffer = symbols.method("PreviewFrame.buffer");
        Object keyRatio = XposedHelpers.getStaticObjectField(keys, "KEY_CONFIGURE_SIZE_RATIO_TYPE");
        Object keyMenu = XposedHelpers.getStaticObjectField(keys, "KEY_IS_FROM_MAIN_MENU");
        Object keyZoom = XposedHelpers.getStaticObjectField(keys, "KEY_CUSTOM_ZOOM_RATIO");

        XposedBridge.hookMethod(configure, bracket(choose, p -> new Choose()));
        XposedBridge.hookMethod(provider, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Choose plan = choose.get();
                if (plan == null) return;
                p.setObjectExtra(EXTRA, sizing.get());
                p.setObjectExtra(EXTRA + ".entered", Boolean.TRUE);
                sizing.set(new Sizing(plan, p.args[0]));
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                if (p.getObjectExtra(EXTRA + ".entered") == null) return;
                Sizing selected = sizing.get();
                assign(sizing, (Sizing) p.getObjectExtra(EXTRA));
                if (selected == null || !selected.config.cameraModeChecked) return;
                Choose plan = selected.config;
                if (p.getResult() instanceof Size && isDisplay((Size) p.getResult()) && plan.main != null) {
                    plan.display = (Size) p.getResult();
                    plan.cameraInfo = selected.cameraInfo;
                    if (offered == null || !plan.display.equals(offered.display)) live = null;
                    offered = plan;
                } else {
                    offered = null;
                    live = null;
                }
            }
        });
        XposedBridge.hookMethod(symbols.method("Mode.previewAspect"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) throws Throwable {
                Sizing selected = sizing.get();
                if (selected == null || p.args.length != 1 || p.args[0] != selected.cameraInfo) return;
                selected.config.cameraModeChecked = true;
                selected.config.main = null;
                selected.config.cameraInfo = null;
                String mode = ModeName.of(p.thisObject);
                if (!"professional".equals(mode) && !"gr".equals(mode)) return;
                Object photoRatioKey = DataStore.key(symbols, "Keys.photoRatio", "pref_camera_photo_ratio_key");
                if ("3_2".equals(DataStore.get(symbols, loader, photoRatioKey, "standard"))) {
                    // Observe the native alternative without overriding the host display aspect.
                    selected.config.cameraInfo = selected.cameraInfo;
                }
            }
        });
        XposedBridge.hookMethod(select, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                Sizing selected = sizing.get();
                if (selected == null || selected.config.cameraInfo != selected.cameraInfo
                        || Math.abs((double) p.args[1] - PreviewFraming32.DISPLAY) > 1e-6) return;
                Object[] args = p.args.clone();
                args[1] = PreviewFraming32.TRANSPORT;
                Object stock = XposedBridge.invokeOriginalMethod(select, null, args);
                if (stock instanceof Size && isNative((Size) stock)) selected.config.main = (Size) stock;
            }
        });

        XposedBridge.hookMethod(build, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                p.setObjectExtra(EXTRA, streams.get());
                streams.remove();
                Choose plan = offered;
                if (plan == null || !proMode.isInstance(p.thisObject)) return;
                Object config = p.args[0];
                Object params = call(config, "getConfigureParameter");
                if (!Integer.valueOf(3).equals(call(params, "get", keyRatio))) return;
                Object def = call(config, "getDefaultPreviewSurface");
                if (!plan.display.equals(call(def, "getAppSurfaceSize"))) return;
                Object menu = call(params, "get", keyMenu);
                boolean main = menu instanceof Boolean ? (boolean) menu
                        : XposedHelpers.getBooleanField(p.thisObject, "mbFromMainMenu");
                String logical = (String) p.args[1];
                Object useCase = call(p.thisObject, "getSurfaceUseCase", logical, main, call(params, "get", keyZoom));
                List<?> wanted = (List<?>) useCaseValues.invoke(p.thisObject, useCase);
                BuildStreams transaction = new BuildStreams(plan, config);
                for (Object item : wanted) {
                    Pair<?, ?> port = (Pair<?, ?>) item;
                    String usage = (String) port.first;
                    if (!PREVIEW.equals(usage) && !FRAME.equals(usage)) continue;
                    String camera = "var_camera".equals(port.second)
                            ? (String) call(def, "getCameraType") : (String) port.second;
                    List<?> match = (List<?>) call(p.thisObject, "getCustomSurfaceSize", config, usage, camera, logical, 0);
                    Size size;
                    if (match == null && PREVIEW.equals(usage)) {
                        size = plan.main;
                    } else if (match != null && match.size() == 1) {
                        Pair<?, ?> pair = (Pair<?, ?>) match.get(0);
                        size = (Size) (HAL_PAIR == 0 ? pair.first : pair.second);
                    } else {
                        return; // No compatible native secondary: leave both streams unchanged.
                    }
                    if (!isNative(size)) return;
                    if (PREVIEW.equals(usage)) {
                        if (Boolean.TRUE.equals(call(p.thisObject, "isReuseAppSurface", useCase, usage, camera))) return;
                        if (transaction.primary != null && !transaction.primary.equals(size)) return;
                        transaction.primary = size;
                    } else {
                        if (transaction.analysis != null && !transaction.analysis.equals(size)) return;
                        transaction.analysis = size;
                    }
                    transaction.nativeSizes.put(usage + ":" + camera, size);
                }
                if (transaction.primary != null) streams.set(transaction);
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                BuildStreams result = streams.get();
                assign(streams, (BuildStreams) p.getObjectExtra(EXTRA));
                if (result != null && result.config == p.args[0] && result.plan == offered && !p.hasThrowable()) {
                    if (verifiedStreams(result, p.getResult())) live = result;
                    else live = null;
                }
            }
        });
        XposedBridge.hookMethod(wrapper, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                BuildStreams s = streams.get();
                if (s == null || p.args[0] != s.config) return;
                // The SAT metadata stream follows preview geometry. Keep its app size and all photo outputs intact.
                if ("capture_meta".equals(p.args[2]) && s.plan.display.equals(p.args[5])) {
                    p.args[5] = s.primary;
                    return;
                }
                Size nativeSize = s.nativeSizes.get(p.args[2] + ":" + p.args[3]);
                if (nativeSize == null) return;
                if (PREVIEW.equals(p.args[2])) {
                    Object input = call(s.config, "getPreviewSurface", p.args[3], 0);
                    if (input != null) {
                        // The inner reader path reads the input wrapper as a recipe. Restore this
                        // wrapper after the stock code has created an independent transport wrapper.
                        if (!Boolean.TRUE.equals(p.args[6])) return;
                        p.setObjectExtra(EXTRA + ".input", input);
                        p.setObjectExtra(EXTRA + ".old", field(input, "mHalSurfaceSize"));
                        call(input, "setHalSurfaceSize", nativeSize);
                    }
                }
                p.args[4 + HAL_PAIR] = nativeSize;
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                Object input = p.getObjectExtra(EXTRA + ".input");
                if (input != null) {
                    XposedHelpers.setObjectField(input, "mHalSurfaceSize", p.getObjectExtra(EXTRA + ".old"));
                }
            }
        });
        XposedBridge.hookMethod(allSurfaces, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                BuildStreams s = live;
                if (s == null || !(p.getResult() instanceof List) || !verifiedStreams(s, p.getResult())) return;
                Object requestTag = call(p.thisObject, "getApsTag");
                if (requestTag != null && Integer.valueOf(3).equals(field(requestTag, "mSizeRatioType"))
                        && s.plan.display.equals(field(requestTag, "mPreviewSize"))) {
                    XposedHelpers.setAdditionalInstanceField(requestTag, APS_NATIVE_SIZE, s.primary);
                }
            }
        });
        XposedBridge.hookMethod(onSession, bracket(apsInitSize, p -> p.args[0] == null ? null
                : (Size) XposedHelpers.getAdditionalInstanceField(p.args[0], APS_NATIVE_SIZE)));
        XposedBridge.hookMethod(apsSet, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Size size = apsInitSize.get();
                if (size != null && p.args[0] == apsPreviewSize && apsInit.isInstance(p.thisObject)) {
                    p.args[1] = size;
                }
            }
        });
        XposedBridge.hookMethod(fps, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Choose plan = choose.get();
                BuildStreams verified = live;
                if (plan == null || plan.display == null || verified == null
                        || !plan.display.equals(verified.plan.display)
                        || plan.cameraInfo != verified.plan.cameraInfo) return;
                if (same(plan.display, (int) p.args[1], (int) p.args[2])) {
                    p.args[1] = verified.primary.getWidth();
                    p.args[2] = verified.primary.getHeight();
                }
            }
        });
        XposedBridge.hookMethod(updateSurface, bracket(textureOwner, p -> p.thisObject));
        XposedBridge.hookMethod(defaultBuffer, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                Object owner = textureOwner.get();
                BuildStreams s = live;
                if (owner == null || s == null || !same(s.plan.display, (int) p.args[0], (int) p.args[1])
                        || field(owner, uiTexture) != p.thisObject) return;
                mainTexture = new WeakReference<>((SurfaceTexture) p.thisObject);
                p.args[0] = s.primary.getWidth();
                p.args[1] = s.primary.getHeight();
            }
        });
        XposedBridge.hookMethod(drawSurface, bracket(draw, p ->
                PreviewFraming32.hasAspect((int) p.args[3], (int) p.args[4], PreviewFraming32.DISPLAY)
                        ? p.thisObject : null));
        XposedBridge.hookMethod(transform, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam p) {
                BuildStreams s = live;
                if (s == null || p.thisObject != draw.get()) return;
                Object source = field(p.thisObject, renderTexture);
                if (source != null && source == mainTexture.get()) {
                    PreviewFraming32.crop((float[]) p.args[0], s.primary.getWidth(), s.primary.getHeight());
                }
            }
        });
        XposedBridge.hookMethod(drawEffect, bracket(draw, p -> p.thisObject));
        XposedBridge.hookMethod(effectProcess, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                BuildStreams s = live;
                Object source = draw.get();
                if (s == null || source == null || field(source, renderTexture) != null || p.args[6] == null
                        || !PreviewFraming32.hasAspect((int) p.args[4], (int) p.args[5], PreviewFraming32.DISPLAY)) return;
                Object frame = buffer.invoke(p.args[6]);
                if (!(frame instanceof HardwareBuffer)) return;
                HardwareBuffer b = (HardwareBuffer) frame;
                if (!s.containsBuffer(b.getWidth(), b.getHeight())) return;
                Object current = field(p.thisObject, matrix);
                if (!(current instanceof float[]) || ((float[]) current).length < 16) return;
                float[] adjusted = scratch.get();
                if (current == adjusted) return;
                System.arraycopy(current, 0, adjusted, 0, 16);
                if (PreviewFraming32.crop(adjusted, b.getWidth(), b.getHeight())) {
                    p.setObjectExtra(EXTRA, current);
                    XposedHelpers.setObjectField(p.thisObject, matrix, adjusted);
                }
            }

            @Override protected void afterHookedMethod(MethodHookParam p) {
                Object original = p.getObjectExtra(EXTRA);
                if (original != null && field(p.thisObject, matrix) == scratch.get()) {
                    XposedHelpers.setObjectField(p.thisObject, matrix, original);
                }
            }
        });
    }

    private interface ScopeFactory<T> { T newScope(XC_MethodHook.MethodHookParam p); }

    private static <T> XC_MethodHook bracket(ThreadLocal<T> local, ScopeFactory<T> factory) {
        return new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam p) {
                p.setObjectExtra(EXTRA, local.get());
                assign(local, factory.newScope(p));
            }
            @Override @SuppressWarnings("unchecked") protected void afterHookedMethod(MethodHookParam p) {
                assign(local, (T) p.getObjectExtra(EXTRA));
            }
        };
    }

    private static <T> void assign(ThreadLocal<T> local, T value) {
        if (value == null) local.remove();
        else local.set(value);
    }

    private static Object call(Object object, String name, Object... args) {
        return XposedHelpers.callMethod(object, name, args);
    }

    private static Object field(Object object, String name) {
        return XposedHelpers.getObjectField(object, name);
    }

    private static boolean verifiedStreams(BuildStreams scope, Object value) {
        if (!(value instanceof List)) return false;
        int checked = 0;
        for (Object surface : (List<?>) value) {
            String usage = (String) call(surface, "getSurfaceUsage");
            String kind = "surface_key_preview".equals(usage) ? PREVIEW
                    : ("surface_key_preview_frame".equals(usage) ? FRAME : null);
            if (kind == null) continue;
            Size expected = scope.nativeSizes.get(kind + ":" + call(surface, "getCameraType"));
            if (expected == null || !expected.equals(call(surface, "getHalSurfaceSize"))) return false;
            checked++;
        }
        return checked == scope.nativeSizes.size();
    }

    private static boolean same(Size size, int width, int height) {
        return size != null && ((size.getWidth() == width && size.getHeight() == height)
                || (size.getWidth() == height && size.getHeight() == width));
    }

    private static boolean isNative(Size size) {
        return size != null && PreviewFraming32.hasAspect(size.getWidth(), size.getHeight(), PreviewFraming32.TRANSPORT);
    }

    private static boolean isDisplay(Size size) {
        return size != null && PreviewFraming32.hasAspect(size.getWidth(), size.getHeight(), PreviewFraming32.DISPLAY);
    }
}
