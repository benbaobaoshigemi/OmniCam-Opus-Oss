package local.jiege.hook.mastercolor;

import local.jiege.hook.modestate.CameraMode;
import android.hardware.camera2.CaptureResult;
import android.os.SystemClock;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.content.Context;
import android.app.AndroidAppHelper;
import java.util.HashMap;
import android.hardware.camera2.params.ColorSpaceTransform;
import android.hardware.camera2.params.RggbChannelVector;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Lut3dInvalidate;
import local.jiege.hook.common.Symbols;
import local.jiege.hook.softlight.SoftLight;
import local.jiege.settings.LogLutStore;
import local.jiege.settings.LogStyle;
import local.jiege.settings.NikonStyle;
import local.jiege.settings.NikonRecipes;
import local.jiege.catalog.MasterLookCatalog;
import local.jiege.settings.MasterAlign;
import local.jiege.settings.MasterFilterContract;
import local.jiege.settings.ModuleSettings;

/**
 * Master colour (大师色彩), Java half: live look tables (HNCS, Lumix, film, ...) in place of the master LMT.
 * The capture half and the baker are native (master_color.cpp, master_core.cpp, gr_basictone.cpp).
 *
 * Capture selections are indexed by elapsed realtime, the sensor timestamp clock on this device.
 * A zero-weight blend and the stock look both select "oppo".
 *
 * Preview: master preview runs the stock LMTLut (the same table as capture) through CombineLut, so
 * its codes carry the capture encoding; the physical sensor calibration, CCT and CCM define each table. The latest
 * master preview TotalCaptureResult gives both; they are
 * written to files/jiege/mastercolor/live/p.../key.bin and CombineLutHelper.init is pointed there. The
 * native path hooks bake the table on the first LMTLut read. A key is exact (CCT and matrix as the frame reports
 * them); the table in use is replaced when the exact tables of the two keys differ by more than
 * PREVIEW_DISTANCE_CODES, so the preview stays within that of the capture.
 */
public final class MasterColor {
    private static final String TAG = "MasterColor";
    private static final String MASTER_MODE = "professional";
    private static final String ROOT = "/data/user/0/com.oplus.camera/files/jiege/mastercolor";
    private static final String LIVE = ROOT + "/live/";
    private static final int PREVIEW_INTERVAL_MS = 200;
    // Some streams (dual-camera portrait) alternate two physical cameras frame by frame; the preview follows a
    // new camera only after it has been the only one reporting for this long.
    private static final int CAMERA_SWITCH_MS = 300;
    // A new preview table is baked when the one in use is off by more than this (10-bit codes; 99th percentile over
    // the mid-tone and highlight nodes of the table), measured on the exact tables of the two keys.
    private static final double PREVIEW_DISTANCE_CODES = 16;
    private static final int KEY_SETTINGS_OFFSET = 64;   // MCOLKEYA: magic, path, cct, 9 matrix floats, 3 AWB gains, then the look settings

    private static final CaptureResult.Key<Integer> AWB_CCT = key("org.quic.camera2.statsconfigs.AWBFrameControlCCT", Integer.class);
    // The camera AEC's result of the frame; the native side takes the Leica AWB's BV from it (aecFrameBv, kAecFrameInfoTag).
    private static final CaptureResult.Key<byte[]> AEC_FRAME_INFO = key("com.qti.stats.internal.perFrame.frameControl.AECFrameInfo", byte[].class);

    // One committed colour selection; request/result publication is a separate mode-scoped state.
    private static volatile MasterPreviewSelection selection;
    private static final PreviewSession<PreviewTable> PREVIEW = new PreviewSession<>();
    private static final PreviewAppliedReporter APPLIED = new PreviewAppliedReporter(ROOT);
    private static final String UPLOAD_CONTEXT = "mastercolor.upload";
    private record PreviewTable(Request frame, String dir, String plainLook, byte[] key, float[] nodes) {}
    private record LoadedTable(PreviewSession.Stamp stamp, String dir, String plainLook, long uploadId) {}
    private static long nextUploadId; // allocated under MasterColor.class for each real host load attempt
    private static final class LoadAttempt {
        final LoadedTable table;
        boolean alreadyUploaded;
        LoadAttempt(LoadedTable table) { this.table = table; }
    }
    private static final ThreadLocal<LoadAttempt> LOADING = new ThreadLocal<>();
    private static volatile LoadedTable loaded;
    private static volatile Object manager;
    private static volatile Object[] lastLoadArgs;
    private static long previewResultAt;
    private static String candidateCameraId;
    private static long candidateSince;

    public static boolean inMaster() {
        return PREVIEW.active();
    }

    private static boolean enabled() {
        MasterPreviewSelection active = selection;
        return active != null && !"oppo".equals(active.id);
    }

    // Current source metadata and its preview directory.
    private static String keyIdentity;
    private static final Map<String, String> lenses = new HashMap<>();
    private static native void nativeSetCaptureOptions(boolean accelerated, int quality);
    private static native void nativeSetAppliedPlainPreviewLook(String look, long uploadId);

    /** Negative: outside Master mode. Zero: normal Master lookup. Positive: this exact plain-address combine. */
    public static long previewCombineUploadId() {
        // The host may combine synchronously inside load, before the table is committed.
        LoadAttempt attempt = LOADING.get();
        LoadedTable table = attempt == null ? loaded : attempt.table;
        long session = PREVIEW.activeSession();
        if (session < 0) return -1;
        return table != null && table.stamp.session() == session && !table.plainLook.isEmpty() ? table.uploadId : 0;
    }
    // The camera's own EV (exposure compensation) in stops, from the preview results.
    private static volatile float cameraEv;
    private static volatile float lastLoggedEv = Float.NaN;
    private static final Map<String, Float> evSteps = new HashMap<>();
    private static boolean evMissingReported;
    // A film's exact lattice takes a moment to build; until it is ready the preview asks for a coarse stand-in (setting "exact" = 0).
    private static volatile boolean exactReady = true;
    private record AwbSample(float[] windows, long atMs) {}
    private static AwbSample pendingAwbSamples;
    private static long latestAwbSampleAt;
    // Worker-only state for Leica preview auto white balance.
    private static final LeicaAwbSmoother awbSmoother = new LeicaAwbSmoother();
    private static int smootherModel;   // the camera model the smoother's history belongs to (worker only)
    private static long smootherSession = -1;
    private static int sampledModel;    // the camera model the sampler last ran for (syncAwbSampler)

    // One worker coalesces pending frames. Only this session and selection may publish.
    private static final LatestPreviewWork<Request> WORK = new LatestPreviewWork<>(
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "MasterColorWorker");
                thread.setDaemon(true);
                return thread;
            }), request -> {
                try {
                    process(request);
                } catch (Throwable error) {
                    Log.e(TAG, "preview table", error);
                }
            });

    private record Request(PreviewSession.Stamp stamp, int cct, float[] ccm, float[] gain,
            String look, int tone, int colour, Map<String, Float> params, String lens,
            boolean leicaAwb, AwbSample awbSamples, byte[] aecFrameInfo) {
        static Request clear(PreviewSession.Stamp stamp) {
            return new Request(stamp, 0, null, null, null, 0, 0, null, null, false, null, null);
        }
    }
    private static final long LENS_RETRY_MS = 2000;
    private static final Map<String, Long> lensFailedAt = new HashMap<>();

    private MasterColor() {}

    @SuppressWarnings("unchecked")
    private static <T> CaptureResult.Key<T> key(String name, Class<T> type) {
        return (CaptureResult.Key<T>) XposedHelpers.newInstance(CaptureResult.Key.class,
            new Class<?>[] {String.class, Class.class}, name, type);
    }

    public static void installCamera(ClassLoader classLoader) {
        new File(LIVE).mkdirs();
        syncFilmData();
        Log.guard(TAG, "capture metadata", MasterPresetWriter::install);
        Log.guard(TAG, "master colour preview LUT", () -> hookPreviewLut(classLoader));
        CameraMode.onEnter(MasterColor::enterMode);
        Log.guard(TAG, "master colour applied", MasterColor::hookApplied);
        MasterPhysicalVignette.installCamera(classLoader);
        LeicaAwbSampler.installCamera();
        Log.i(TAG, "installed");
    }

    private static byte[] readStream(InputStream in) throws Exception {
        try (InputStream src = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = src.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    private static byte[] readAsset(String name) throws Exception {
        InputStream in = MasterColor.class.getClassLoader().getResourceAsStream("assets/" + name);
        if (in != null) return readStream(in);
        String path = Symbols.modulePath();
        if (path == null) return null;
        try (ZipFile apk = new ZipFile(path)) {
            ZipEntry entry = apk.getEntry("assets/" + name);
            return entry == null ? null : readStream(apk.getInputStream(entry));
        }
    }

    /** Keeps files/jiege/mastercolor/fotufilm.bin aligned with the installed APK's bundled engine data. */
    private static synchronized void syncFilmData() {
        try {
            byte[] bundled = readAsset("fotufilm.bin");
            if (bundled == null || bundled.length == 0) return;
            File target = new File(ROOT, "fotufilm.bin");
            if (target.isFile() && target.length() == bundled.length) {
                byte[] current = readStream(new FileInputStream(target));
                if (Arrays.equals(current, bundled)) return;
            }
            File dir = target.getParentFile();
            if (dir != null && !dir.isDirectory() && !dir.mkdirs()) return;
            File tmp = File.createTempFile("fotufilm-", ".tmp", dir);
            try {
                java.nio.file.Files.write(tmp.toPath(), bundled);
                java.nio.file.Files.move(tmp.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Log.i(TAG, "fotufilm.bin synced (" + bundled.length + " bytes)");
            } finally {
                java.nio.file.Files.deleteIfExists(tmp.toPath());
            }
        } catch (Throwable error) {
            Log.e(TAG, "sync fotufilm.bin", error);
        }
    }

    /**
     * Mirrors the LOG engine's imported LUTs (LogLutStore, in the settings app's LSPosed preferences directory) into
     * files/jiege/mastercolor/user, where the native style reads them. A LUT id is never reused, so one of the same size is
     * the same file; the ones no longer imported are removed. Refresh imported files before publishing their recipes.
     */
    private static synchronized void syncUserLooks() {
        File dir = new File(ROOT, "user");
        File settings;
        try {
            File prefs = new de.robv.android.xposed.XSharedPreferences(MasterFilterContract.MODULE_PACKAGE, ModuleSettings.FILE).getFile();
            settings = prefs == null ? null : prefs.getParentFile();
        } catch (Throwable error) {
            Log.e(TAG, "User looks: settings directory unavailable", error);
            return;
        }
        if (settings == null || (!dir.isDirectory() && !dir.mkdirs())) return;
        java.util.Set<String> wanted = new java.util.HashSet<>();
        File[] sources = settings.listFiles((d, name) -> (name.startsWith(LogLutStore.LUT_PREFIX) || name.startsWith(NikonRecipes.PREFIX)) && !name.endsWith(".tmp"));
        for (File source : sources == null ? new File[0] : sources) {
            wanted.add(source.getName());
            File target = new File(dir, source.getName());
            if (target.isFile() && target.length() == source.length()) continue;
            File temp = new File(dir, source.getName() + ".part");
            try (InputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            } catch (Throwable error) {
                temp.delete();
                Log.e(TAG, "User look copy failed " + source.getName(), error);
                continue;
            }
            if (!temp.renameTo(target)) temp.delete();
        }
        File[] existing = dir.listFiles();
        for (File file : existing == null ? new File[0] : existing) if (!wanted.contains(file.getName())) file.delete();
    }

    // Foreground lookup can bake any file the background worker has not reached yet.
    private static final java.util.concurrent.ExecutorService FILTER_ASSET_WORK =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "MasterFilterAssets");
                t.setDaemon(true);
                t.setPriority(Thread.MIN_PRIORITY);
                return t;
            });

    /** Lets the native style prepare for `id` with these settings in the background (a new selection while the camera runs, too). */
    private static void warm(String id, Map<String, Float> params, boolean background) {
        if ("oppo".equals(id)) return;
        Thread thread = new Thread(() -> {
            try {
                nativeWarm(selectionKey(id, 100, 100, params), background);
                synchronized (MasterColor.class) {
                    // The exact lattice is ready: ask for the exact table (a different key) at the next preview result.
                    MasterPreviewSelection active = selection;
                    if (active != null && id.equals(active.id) && MasterPreviewSelection.sameSelection(params, active.params) && !exactReady) {
                        exactReady = true;
                        invalidateChoice(true);
                        if (inMaster() && lastSource != null) requestPreview(lastSource);
                    }
                }
            } catch (Throwable error) {
                Log.e(TAG, "warm", error);
            }
        }, "MasterColorWarm");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private static native void nativeWarm(byte[] key, boolean background);
    private static native void nativeSetPreviewAwb(int x, int y);
    private static native int[] nativeSolveAwbPreview(byte[] key, float[] samples, byte[] aecFrameInfo);
    private static native void nativeClearFilters();
    private static native boolean nativeInstallFilters(byte[] header, String[] ids, byte[][] keys);
    private static native void nativeWarmFilters();
    private static native void nativeTemperature(int kelvin);

    private static boolean hasUserLooks(int engine) {
        return LogStyle.isLog(engine) || engine == NikonStyle.INDEX;
    }

    /** Publish every recipe together, before the host can resolve the new catalogue. */
    public static void installFilters(MasterLookCatalog pages, int first) {
        if (pages == null) {
            nativeClearFilters();
            return;
        }
        if (hasUserLooks(pages.getEngine())) syncUserLooks();
        byte[] header;
        try {
            header = readAsset("mslut_header.bin");
        } catch (Exception error) {
            throw new IllegalStateException("Cannot read filter header", error);
        }
        int count = pages.getTokens().length;
        String[] ids = new String[count];
        byte[][] keys = new byte[count][];
        // Native warm-up consumes exactly the same recipes as foreground lookup.
        for (int i = 0; i < count; ++i) {
            int page = (first + i) % count;
            MasterPresetSettings values = new MasterPresetSettings(pages.snapshot(page));
            MasterPreviewSelection filter = MasterPreviewSelection.render(values);
            Map<String, Float> params = new TreeMap<>(filter.style.settings(values));
            if (pages.getEngine() == NikonStyle.INDEX) params.put("nikon_filter", 1f);
            else if (values.get(MasterAlign.exposureModeKey(pages.getEngine())) == MasterAlign.MODE_ALIGN)
                params.put("exposure", filter.params.get("exposure"));
            ids[i] = pages.filterId(page);
            keys[i] = selectionKey(filter.id, 100, 100, params);
        }
        if (header == null || !nativeInstallFilters(header, ids, keys))
            throw new IllegalStateException("Cannot install filter recipes for " + pages.getEngineName());
        FILTER_ASSET_WORK.execute(MasterColor::nativeWarmFilters);
    }

    /** The camera whose own AWB the look asks for (wb = 2): 0 none, 1 M9, 2 M240, 3 M10-R (leica_capture.cpp leicaAwbModel). */
    private static int leicaAwbModel(String id, Map<String, Float> params) {
        if (id == null || params == null) return 0;
        Float wb = params.get("wb");
        if (wb == null || Math.round(wb) != 2) return 0;
        return "leica_m9".equals(id) ? 1 : id.startsWith("leica_m240_") ? 2 : id.startsWith("leica_m10r_") ? 3 : 0;
    }

    private static void syncAwbSampler() {
        MasterPreviewSelection active = selection;
        final int model = inMaster() && active != null && enabled() ? leicaAwbModel(active.id, active.params) : 0;
        // Windows of another camera model are not this model's: drop them, the next sample is the first of the new model.
        if (model != sampledModel) {
            sampledModel = model;
            pendingAwbSamples = null;
            latestAwbSampleAt = 0;
        }
        LeicaAwbSampler.setActive(model);
    }

    static synchronized void onPreviewAwbSample(float[] samples, long atMs, int model, long serial) {
        if (!inMaster() || model != sampledModel || !LeicaAwbSampler.isCurrent(model, serial)) return;
        latestAwbSampleAt = atMs;
        pendingAwbSamples = new AwbSample(samples, atMs);
    }

    // ---------------------------------------------------------------- switch
    // Frame-independent settings use the same key encoding as preview and warm-up.
    private static byte[] selectionKey(String id, int tone, int colour, Map<String, Float> params) {
        float[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        return keyBytes(5000, identity, NO_GAIN, id, tone, colour, params, "main23");
    }

    private static byte[] lastPreset;
    private static native boolean nativeSelect(int boot, long processStart, long since, byte[] key);
    private static native void nativeEndSelection(int boot, long since);
    private static int bootCount = -1;

    static Object stripFrame() {
        PreviewTable table = PREVIEW.value();
        return table == null ? null : table.frame;
    }

    static String stripTable(Object frame, Map<String, ?> settings) {
        Request r = (Request) frame;
        if (!PREVIEW.isSession(r.stamp)) return null;
        MasterPreviewSelection render = MasterPreviewSelection.render(new MasterPresetSettings(settings));
        Map<String, Float> params = stripParams(r, render.params);
        byte[] key = keyBytes(r.cct, r.ccm, r.gain, render.id, render.tone, render.colour, params, r.lens);
        String dir = writeKeyBytes(r.cct, key);
        return dir != null && new File(dir, "LMTLut0").exists() && PREVIEW.isSession(r.stamp) ? dir : null;
    }

    private static Map<String, Float> stripParams(Request frame, Map<String, Float> settings) {
        if (!frame.params.containsKey("awb_x")) return settings;
        Map<String, Float> params = new TreeMap<>(settings);
        params.put("awb_x", frame.params.get("awb_x"));
        params.put("awb_y", frame.params.get("awb_y"));
        return params;
    }

    /** End the current capture interval once, even if the host takes several frames to bind. */
    public static synchronized void endSelection() {
        if (selection == null) return;
        nativeEndSelection(bootCount, android.os.SystemClock.elapsedRealtimeNanos());
        selection = null;
        lastPreset = null;
        MasterPhysicalVignette.updateFilmSelection(null, null);
        invalidateChoice(false);
        syncAwbSampler();
        if (inMaster()) WORK.submit(Request.clear(PREVIEW.stamp()));
    }

    /** The host supplies one snapshot for capture, preview and thumbnail selection. */
    public static synchronized void applySelection(Map<String, ?> snapshot, boolean split, boolean strip) {
        if (bootCount < 0) {
            Context app = AndroidAppHelper.currentApplication();
            if (app == null) return;
            bootCount = android.provider.Settings.Global.getInt(app.getContentResolver(), android.provider.Settings.Global.BOOT_COUNT, 0);
        }
        MasterPresetSettings selections = new MasterPresetSettings(snapshot);
        Object acceleration = snapshot.get(ModuleSettings.MASTER_CAPTURE_ACCELERATION);
        nativeSetCaptureOptions(acceleration == null ? ModuleSettings.defaultValue(ModuleSettings.MASTER_CAPTURE_ACCELERATION)
                : (Boolean) acceleration, selections.get(ModuleSettings.MASTER_IMAGE_QUALITY));
        MasterPreviewSelection next = MasterPreviewSelection.baseRender(selections, split);
        MasterPreviewSelection previous = selection;
        SoftLight.syncMasterFilmGrain(inMaster(), snapshot);
        byte[] raw = selections.encode(next.style);
        boolean sameRender = next.sameStyle(previous) && next.params.equals(previous.params);
        if (sameRender && Arrays.equals(lastPreset, raw)) return;
        if (!split && hasUserLooks(next.style.index) && (previous == null || !next.sameStyle(previous))) syncUserLooks();
        publishCaptureSelection(next, raw);
        lastPreset = raw;
        if (!sameRender) updatePreviewSelection(previous, next, strip ? (Request) stripFrame() : null);
    }

    private static void publishCaptureSelection(MasterPreviewSelection next, byte[] raw) {
        byte[] key = selectionKey(next.id, next.tone, next.colour, next.params);
        byte[] record = ByteBuffer.allocate(2 + raw.length + key.length).order(ByteOrder.LITTLE_ENDIAN)
                .putShort((short) raw.length).put(raw).put(key).array();
        if (!nativeSelect(bootCount, android.os.Process.getStartElapsedRealtime() * 1_000_000L,
                android.os.SystemClock.elapsedRealtimeNanos(), record))
            throw new IllegalStateException("Invalid master capture selection");
    }

    private static void invalidateChoice(boolean keepPreview) {
        PREVIEW.revise(keepPreview);
        keyIdentity = null;
        previewResultAt = 0;
        WORK.clear();
    }

    private static void updatePreviewSelection(MasterPreviewSelection previous, MasterPreviewSelection next, Request selectedFrame) {
        MasterPhysicalVignette.updateFilmSelection(next.id, next.params);
        boolean exposureOnly = next.sameStyle(previous) && MasterPreviewSelection.sameSelection(next.params, previous.params);
        selection = next;
        if (exposureOnly) {
            // A physical vignette by itself does not need a new table.
            if (!MasterPreviewSelection.sameExposure(next.params, previous.params)) {
                invalidateChoice(true);
                if (inMaster() && lastSource != null) requestPreview(lastSource);
            }
            syncAwbSampler();
            return;
        }
        boolean first = previous == null;
        // A retained table must use the same input encoding and look.
        boolean keepPreview = next.sameStyle(previous) && enabled() && PREVIEW.value() != null
                && previous.params.containsKey("filter_base") == next.params.containsKey("filter_base");
        exactReady = !next.id.startsWith("film_");
        invalidateChoice(keepPreview);
        syncAwbSampler();
        if (!first) APPLIED.selectionChanged(System.nanoTime());
        Log.i(TAG, "master colour " + next.id + (next.blend
                ? " blend tone " + next.tone + "% colour " + next.colour + "%" : ""));
        if (!keepPreview && inMaster()) WORK.submit(Request.clear(PREVIEW.stamp()));
        if (enabled() && inMaster() && lastSource != null) {
            if (selectedFrame != null && PREVIEW.isSession(selectedFrame.stamp)
                    && selectedFrame.lens.equals(lastSource.lens)) {
                // Reuse the sensor context which produced the visible thumbnail.
                previewResultAt = SystemClock.elapsedRealtime();
                keyIdentity = lastSource.camera;
                Map<String, Float> selected = stripParams(selectedFrame, next.params);
                boolean auto = leicaAwbModel(next.id, selected) != 0;
                WORK.submit(new Request(PREVIEW.stamp(), selectedFrame.cct, selectedFrame.ccm, selectedFrame.gain,
                        next.id, next.tone, next.colour, selected, selectedFrame.lens, auto, null, null));
            } else {
                requestPreview(lastSource);
            }
        }
        warm(next.id, next.params, first);
    }

    // ---------------------------------------------------------------- preview LUT
    private static void hookPreviewLut(ClassLoader classLoader) {
        final Symbols symbols = Symbols.get();
        final String previousLoad = "mastercolor.previousLoad";
        final String thisLoad = "mastercolor.thisLoad";
        XposedBridge.hookMethod(symbols.method("Lut3d.load"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                boolean master = MASTER_MODE.equals(param.args[2]);
                boolean wasMaster = MASTER_MODE.equals(symbols.get("Lut3d.mode", param.thisObject));
                changeMode(master);
                LoadedTable next;
                synchronized (MasterColor.class) {
                    manager = param.thisObject;
                    if (master) lastLoadArgs = param.args.clone();
                    PreviewTable table = master && enabled() ? PREVIEW.value() : null;
                    next = new LoadedTable(PREVIEW.stamp(), table == null ? null : table.dir,
                            table == null ? "" : table.plainLook, ++nextUploadId);
                }
                // Forced change when entering/leaving master, or when the requested table changed.
                LoadedTable prior = loaded;
                if (master != wasMaster || (master && !java.util.Objects.equals(next.dir, prior == null ? null : prior.dir))) {
                    Lut3dInvalidate.invalidateBeforeLoad(param.thisObject, param.args);
                }
                LoadAttempt attempt = new LoadAttempt(next);
                param.setObjectExtra(previousLoad, LOADING.get());
                param.setObjectExtra(thisLoad, attempt);
                LOADING.set(attempt);
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                LoadAttempt attempt = (LoadAttempt) param.getObjectExtra(thisLoad);
                if (attempt == null) return;
                LoadAttempt previous = (LoadAttempt) param.getObjectExtra(previousLoad);
                if (previous == null) LOADING.remove(); else LOADING.set(previous);
                if (!param.hasThrowable()) {
                    synchronized (MasterColor.class) {
                        if (PREVIEW.accepts(attempt.table.stamp)) {
                            loaded = attempt.table;
                            // Some hosts upload synchronously from inside load. Do not attribute it to
                            // the previous table or commit it before the containing load succeeds.
                            if (attempt.alreadyUploaded) {
                                APPLIED.reloaded(System.nanoTime());
                                markUploaded(attempt.table);
                            }
                        }
                    }
                }
            }
        });
        XposedBridge.hookAllMethods(XposedHelpers.findClass("com.oplus.ocs.camera.CombineLutHelper", classLoader), "init",
            new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (inMaster()) StripTables.init(param.args);
                    LoadAttempt attempt = LOADING.get();
                    LoadedTable next = attempt == null ? null : attempt.table;
                    if (next != null && next.dir != null && PREVIEW.accepts(next.stamp)) {
                        param.args[0] = next.dir;
                        Log.i(TAG, "preview LMT " + next.dir);
                    }
                }
            });
    }

    private static void process(Request request) throws Throwable {
        if (!PREVIEW.accepts(request.stamp)) return;
        if (request.look == null) {
            awbSmoother.reset();
            synchronized (MasterColor.class) {
                if (!PREVIEW.accepts(request.stamp)) return;
                nativeSetPreviewAwb(-1, -1);
            }
            reload(request.stamp, null);
            return;
        }

        if (smootherSession != request.stamp.session()) {
            smootherSession = request.stamp.session();
            smootherModel = 0;
            awbSmoother.reset();
        }

        Map<String, Float> params = request.params;
        int[] awbPt = null;
        if (request.leicaAwb) {
            final int model = leicaAwbModel(request.look, params);
            if (model != smootherModel) {
                smootherModel = model;
                awbSmoother.reset();
            }
            if (request.awbSamples != null) {
                byte[] baseKey = keyBytes(request.cct, request.ccm, request.gain, request.look,
                        request.tone, request.colour, params, request.lens);
                awbPt = nativeSolveAwbPreview(baseKey, request.awbSamples.windows, request.aecFrameInfo);
                if (awbPt != null && awbPt.length == 2) {
                    awbPt = awbSmoother.add(awbPt[0], awbPt[1], request.awbSamples.atMs);
                    TreeMap<String, Float> solved = new TreeMap<>(params);
                    solved.put("awb_x", (float) awbPt[0]);
                    solved.put("awb_y", (float) awbPt[1]);
                    params = solved;
                } else {
                    awbPt = null;
                }
            }
        } else {
            awbSmoother.reset();
        }

        byte[] finalKey = keyBytes(request.cct, request.ccm, request.gain, request.look,
                request.tone, request.colour, params, request.lens);
        if (!PREVIEW.accepts(request.stamp)) return;
        PreviewTable table = PREVIEW.value();
        LoadedTable host = loaded;
        boolean comparable = table != null && host != null && request.stamp.equals(table.frame.stamp)
                && request.stamp.equals(host.stamp) && table.dir.equals(host.dir)
                && request.lens.equals(table.frame.lens) && (request.leicaAwb || sameSettings(table.key, finalKey));
        if (comparable && Arrays.equals(table.key, finalKey)) return;
        float[] nodes = nativePreviewNodes(finalKey);
        if (comparable && withinPreviewTolerance(table.nodes, nodes)) return;
        if (!PREVIEW.accepts(request.stamp)) return;
        String dir = writeKeyBytes(request.cct, finalKey);
        // Native commits slot zero last. A key or a scheduled request is not a baked table.
        if (dir == null || !new File(dir, "LMTLut0").exists()) {
            synchronized (MasterColor.class) {
                if (PREVIEW.accepts(request.stamp)) clearPreview("preview table unavailable: " + request.look);
            }
            return;
        }
        String plainLook = params.containsKey("filter_base")
                && (request.look.startsWith("log_") || request.look.equals("nikon_z8")) ? request.look : "";
        Request strip = new Request(request.stamp, request.cct, request.ccm, request.gain, request.look,
                request.tone, request.colour, params, request.lens, false, null, null);
        synchronized (MasterColor.class) {
            if (!PREVIEW.publish(request.stamp, new PreviewTable(strip, dir, plainLook, finalKey, nodes))) return;
            if (awbPt != null) nativeSetPreviewAwb(awbPt[0], awbPt[1]);
            else if (!request.leicaAwb) nativeSetPreviewAwb(-1, -1);
        }
        Log.i(TAG, "preview table " + dir + (awbPt != null ? " awb=(" + awbPt[0] + "," + awbPt[1] + ")" : ""));
        long start = System.nanoTime();
        reload(request.stamp, dir);
        Log.i(TAG, "preview reload " + (System.nanoTime() - start) / 1000000 + " ms");
    }

    /** Host calls and real mode changes share the LUT lifecycle lock, in that order before the colour monitor. */
    private static void reload(PreviewSession.Stamp stamp, String dir) throws Throwable {
        final Symbols symbols = Symbols.get();
        Lut3dInvalidate.lock();
        try {
            final Object lut = manager;
            final Object[] args = lastLoadArgs;
            if (lut == null || args == null || !PREVIEW.accepts(stamp)) return;
            String wanted = enabled() ? dir : null;
            LoadedTable current = loaded;
            if (current == null ? wanted == null
                    : current.stamp.equals(stamp) && java.util.Objects.equals(wanted, current.dir)) return;
            Lut3dInvalidate.invalidateBeforeLoad(lut, args);
            symbols.call("Lut3d.load", lut, args);
            APPLIED.reloaded(System.nanoTime());
            try {
                symbols.call("Lut3d.update", lut);
            } catch (Throwable error) {
                synchronized (MasterColor.class) {
                    if (loaded != null && loaded.stamp.equals(stamp)) loaded = null;
                }
                throw error;
            }
        } finally {
            Lut3dInvalidate.unlock();
        }
    }

    private static void hookApplied() {
        final Symbols symbols = Symbols.get();
        if (!symbols.has("Lut3d.upload")) {
            Log.i(TAG, "preview upload not found: the applied state is unavailable");
            return;
        }
        XposedBridge.hookMethod(symbols.method("Lut3d.upload"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                LoadAttempt attempt = LOADING.get();
                param.setObjectExtra(UPLOAD_CONTEXT, attempt == null ? loaded : attempt);
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.hasThrowable()) return;
                Object context = param.getObjectExtra(UPLOAD_CONTEXT);
                if (context instanceof LoadAttempt attempt) {
                    attempt.alreadyUploaded = true;
                } else if (context instanceof LoadedTable uploaded) {
                    synchronized (MasterColor.class) {
                        markUploaded(uploaded);
                    }
                }
            }
        });
    }

    private static void markUploaded(LoadedTable uploaded) {
        if (uploaded != loaded || !PREVIEW.accepts(uploaded.stamp)) return;
        nativeSetAppliedPlainPreviewLook(uploaded.plainLook, uploaded.uploadId);
        APPLIED.uploaded(uploaded.dir, System.nanoTime());
    }

    /** Both mode observers enter through this gate. Its caller holds the LUT lifecycle lock. */
    private static synchronized void changeMode(boolean master) {
        boolean changed = PREVIEW.transition(master);
        if (changed) {
            WORK.clear();
            loaded = null;
            lastLoadArgs = null;
            lastSource = null;
            keyIdentity = null;
            candidateCameraId = null;
            previewResultAt = 0;
            metadataFailSince = 0;
            APPLIED.reset();
            nativeSetAppliedPlainPreviewLook("", 0);
            nativeSetPreviewAwb(-1, -1);
        }
        MasterPhysicalVignette.setMasterMode(master);
        SoftLight.syncMasterFilmGrain(master);
        syncAwbSampler();
    }

    private static void enterMode(String mode) {
        boolean master = MASTER_MODE.equals(mode);
        Lut3dInvalidate.lock();
        try {
            if (master != inMaster()) changeMode(master);
        } finally {
            Lut3dInvalidate.unlock();
        }
    }

    // ---------------------------------------------------------------- preview results
    public static void previewFrame(Object result) {
        PreviewSession.Stamp observed = PREVIEW.stamp();
        if (!PREVIEW.isSession(observed)) return;
        try {
            onPreviewResult(observed, result);
        } catch (Throwable error) {
            synchronized (MasterColor.class) {
                if (PREVIEW.isSession(observed)) clearPreview("preview: source metadata read failed");
            }
            Log.e(TAG, "preview result", error);
        }
    }

    /**
     * Reads the EV of the physical camera that is driving the preview (`id`, the same one onPreviewResult just confirmed): every
     * physical camera streams its own TotalCaptureResult, and an inactive one's stale value would otherwise overwrite the real one.
     */
    private static void noteCameraEv(Object metadata, String id) {
        try {
            Integer steps = read(metadata, CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION);
            if (steps == null) {
                if (!evMissingReported) {
                    evMissingReported = true;
                    Log.i(TAG, "camera EV: the preview results carry no exposure compensation");
                }
                return;
            }
            float ev = steps * evStep(id);
            if (Math.abs(ev - cameraEv) < 0.005f) return;
            cameraEv = ev;
            Log.i(TAG, "camera EV " + ev);
        } catch (Throwable error) {
            Log.e(TAG, "camera EV", error);
        }
    }

    private static float evStep(String id) {
        if (id == null) return 1f / 6f;
        Float cached = evSteps.get(id);
        if (cached != null) return cached;
        float step = 1f / 6f;
        try {
            Context app = AndroidAppHelper.currentApplication();
            android.util.Rational rational = app == null ? null : ((CameraManager) app.getSystemService(Context.CAMERA_SERVICE))
                .getCameraCharacteristics(id).get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP);
            if (rational != null && rational.floatValue() > 0) step = rational.floatValue();
        } catch (Throwable error) {
            Log.e(TAG, "EV step " + id, error);
        }
        evSteps.put(id, step);
        return step;
    }

    private static <T> T read(Object metadata, CaptureResult.Key<T> key) {
        return ((CaptureResult) metadata).get(key);
    }

    // Scene front stage lenses (scene.bin, tools/mastercolor/export_scene.py): the 35 mm equivalent focal length
    // of a physical rear camera selects its colour calibration; within 25 % of a listed focal length.
    private static final String[] LENS_NAMES = {"uw14", "main23", "tele70", "tele230"};
    private static final double[] LENS_FOCALS = {14, 23, 70, 230};

    private static String lens(String id) {
        String cached = lenses.get(id);
        if (cached != null) return cached;
        Long failed = lensFailedAt.get(id);
        if (failed != null && System.currentTimeMillis() - failed < LENS_RETRY_MS) return null;
        String found = lookupLens(id);
        if (found == null) lensFailedAt.put(id, System.currentTimeMillis());
        return found;
    }

    private static String lookupLens(String id) {
        Context app = AndroidAppHelper.currentApplication();
        if (app == null) return null;
        try {
            CameraManager cameras = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
            CameraCharacteristics c = cameras.getCameraCharacteristics(id);
            Integer facing = c.get(CameraCharacteristics.LENS_FACING);
            float[] focals = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
            android.util.SizeF size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE);
            if (!c.getPhysicalCameraIds().isEmpty() || facing == null || facing != CameraCharacteristics.LENS_FACING_BACK
                || focals == null || focals.length == 0 || size == null || focals[0] <= 0) return null;
            double equivalent = focals[0] * 43.2666 / Math.hypot(size.getWidth(), size.getHeight());
            int best = -1;
            double bestError = Math.log(1.25);
            for (int i = 0; i < LENS_FOCALS.length; ++i) {
                double error = Math.abs(Math.log(equivalent / LENS_FOCALS[i]));
                if (error <= bestError) { bestError = error; best = i; }
            }
            if (best < 0) return null;
            lenses.put(id, LENS_NAMES[best]);
            return LENS_NAMES[best];
        } catch (Throwable error) {
            Log.e(TAG, "lens " + id, error);
            return null;
        }
    }

    private static float[] matrix(ColorSpaceTransform transform) {
        if (transform == null) return null;
        float[] values = new float[9];
        for (int i = 0; i < 9; ++i) values[i] = transform.getElement(i % 3, i / 3).floatValue();
        return values;
    }

    // A single bad preview result (AE/AF/3A lock around the shutter, a stream reconfiguration) must not flash the preview to
    // stock: only a failure that lasts keeps the table cleared.
    private static final long METADATA_FAIL_GRACE_MS = 400;
    private static long metadataFailSince;

    private static synchronized void clearPreview(String reason) {
        lastSource = null;
        if (keyIdentity == null && PREVIEW.value() == null && loaded == null && !WORK.hasPending()) return;
        Log.i(TAG, reason);
        boolean hadPreview = PREVIEW.value() != null || loaded != null;
        invalidateChoice(false);
        if (hadPreview && inMaster()) WORK.submit(Request.clear(PREVIEW.stamp()));
    }

    /** A preview result this frame could not use: within the grace period, keeps showing the last good table instead of flashing;
     * past it, clears the preview as before. Either way the caller skips this frame. */
    private static void toleratedFailure(String reason) {
        long now = SystemClock.elapsedRealtime();
        if (metadataFailSince == 0) metadataFailSince = now;
        if (now - metadataFailSince >= METADATA_FAIL_GRACE_MS) clearPreview(reason);
    }

    private record Source(String camera, int cct, float[] ccm, float[] gain, String lens, byte[] aec) {}
    private static Source lastSource;

    private static synchronized void onPreviewResult(PreviewSession.Stamp observed, Object metadata) throws Exception {
        MasterPreviewSelection active = selection;
        if (!PREVIEW.isSession(observed) || !enabled() || active == null) return;
        String id = (String) read(metadata, CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID);
        if (id == null) id = (String) XposedHelpers.callMethod(metadata, "getCameraId");
        if (id == null) { toleratedFailure("preview: physical camera identity unavailable"); return; }
        long now = SystemClock.elapsedRealtime();
        boolean switching = keyIdentity != null && !id.equals(keyIdentity);
        if (switching) {
            if (!id.equals(candidateCameraId)) { candidateCameraId = id; candidateSince = now; return; }
            if (now - candidateSince < CAMERA_SWITCH_MS) return;
        } else {
            candidateCameraId = null;
        }

        boolean sampling = sampledModel != 0;
        boolean recent = sampling && latestAwbSampleAt != 0
                && now - latestAwbSampleAt <= LeicaAwbSmoother.SAMPLE_MAX_AGE_MS;
        if (!switching && !recent && now - previewResultAt < PREVIEW_INTERVAL_MS) return;
        Integer cct = read(metadata, AWB_CCT);
        boolean validCct = cct != null && cct >= 1500 && cct <= 20000;
        int kelvin = validCct ? Math.max(1700, Math.min(15000, cct)) : 0;
        // CCT changes speed up window sampling. Only Leica's solver determines the white point.
        if (sampling && (!recent || switching || lastSource == null
                || (validCct && Math.abs(kelvin - lastSource.cct) >= 0.02 * lastSource.cct)))
            LeicaAwbSampler.followLight();
        if (recent && !switching && pendingAwbSamples == null) return;

        previewResultAt = now;
        noteCameraEv(metadata, id);
        String lens = lens(id);
        float[] ccm = matrix((ColorSpaceTransform) read(metadata, CaptureResult.COLOR_CORRECTION_TRANSFORM));
        // The sensor-RGB styles (the Leica cameras) need the gains; the others bake without them.
        float[] gain = gains((RggbChannelVector) read(metadata, CaptureResult.COLOR_CORRECTION_GAINS));
        if (gain == null) gain = NO_GAIN;
        if (lens == null || !validCct || ccm == null) {
            toleratedFailure("preview: incomplete colour metadata for camera " + id); return;
        }
        metadataFailSince = 0;
        if (active.params.containsKey("filter_base")) nativeTemperature(cct);
        lastSource = new Source(id, kelvin, ccm, gain, lens,
                sampledModel == 0 ? null : read(metadata, AEC_FRAME_INFO));
        requestPreview(lastSource);
    }

    private static void requestPreview(Source source) {
        MasterPreviewSelection active = selection;
        PreviewSession.Stamp stamp = PREVIEW.stamp();
        if (!PREVIEW.isSession(stamp) || active == null || !enabled()) return;
        String id = source.camera, lens = source.lens;
        int keyCct = source.cct;
        float[] ccm = source.ccm, gain = source.gain;
        previewResultAt = SystemClock.elapsedRealtime();
        Map<String, Float> keyParams = previewParams(active);
        boolean leicaAwb = leicaAwbModel(active.id, keyParams) != 0;
        if (leicaAwb) {
            byte[] aecFrameInfo = source.aec;
            AwbSample samples = pendingAwbSamples;
            pendingAwbSamples = null;
            if (samples != null && previewResultAt - samples.atMs > LeicaAwbSmoother.SAMPLE_MAX_AGE_MS) samples = null;
            keyIdentity = id;
            WORK.submit(new Request(stamp, keyCct, ccm, gain, active.id, active.tone, active.colour, keyParams, lens, true, samples, aecFrameInfo));
            return;
        }
        keyIdentity = id;
        WORK.submit(new Request(stamp, keyCct, ccm, gain, active.id, active.tone, active.colour, keyParams, lens, false, null, null));
    }

    // The old sorted 99th percentile is within tolerance iff at most N - 1 - floor(.99 N)
    // values exceed the threshold. The reference nodes belong to the loaded table.
    private static boolean withinPreviewTolerance(float[] reference, float[] candidate) {
        if (reference == null || candidate == null || reference.length != candidate.length) return false;
        int allowed = reference.length - 1 - (int) (0.99 * reference.length);
        for (int i = 0; i < reference.length; ++i) {
            if (Math.abs(reference[i] - candidate[i]) * 1023f > PREVIEW_DISTANCE_CODES && --allowed < 0)
                return false;
        }
        return true;
    }

    /** The style settings of a preview key: the selection's, and "exact" = 0 while a film's exact lattice is still being built. */
    private static Map<String, Float> previewParams(MasterPreviewSelection active) {
        Map<String, Float> params = active.params;
        if (exactReady || !active.id.startsWith("film_")) return params;
        TreeMap<String, Float> out = new TreeMap<>(params);
        out.put("exact", 0f);
        return out;
    }

    private static boolean sameSettings(byte[] a, byte[] b) {
        if (a.length != b.length) return false;
        for (int i = KEY_SETTINGS_OFFSET; i < a.length; ++i) if (a[i] != b[i]) return false;
        return true;
    }

    private static native float[] nativePreviewNodes(byte[] key);

    /** The frame's AWB gains on the sensor RGB (R, G, B; G = 1, the mean of the two greens); null when unusable. */
    private static float[] gains(RggbChannelVector v) {
        if (v == null) return null;
        float g = 0.5f * (v.getGreenEven() + v.getGreenOdd()), r = v.getRed() / g, b = v.getBlue() / g;
        return g > 0 && r > 0 && b > 0 && Float.isFinite(r) && Float.isFinite(b) ? new float[] {r, 1f, b} : null;
    }

    private static final float[] NO_GAIN = {0f, 0f, 0f};

    /** MCOLKEYA: the common key (with the frame's AWB gains), the look, the blend weights, the scene front stage lens, then the style
     *  settings by name. */
    private static byte[] keyBytes(int cct, float[] ccm, float[] gain, String look, int tonePercent, int colourPercent, Map<String, Float> params,
                                   String lens) {
        float tone = tonePercent / 100f, colour = colourPercent / 100f;
        byte[] name = look.getBytes(StandardCharsets.US_ASCII);
        byte[] camera = lens.getBytes(StandardCharsets.US_ASCII);
        int size = 8 + 2 * 4 + 9 * 4 + 3 * 4 + 4 + 4 + name.length + 8 + 4 + camera.length + 4;
        for (String setting : params.keySet()) size += 4 + setting.length() + 4;
        ByteBuffer buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN);
        buffer.put("MCOLKEYA".getBytes(StandardCharsets.US_ASCII));
        buffer.putInt(2).putInt(cct);
        for (float v : ccm) buffer.putFloat(v);
        for (float v : gain) buffer.putFloat(v);
        buffer.putInt(0);
        buffer.putInt(name.length).put(name);
        buffer.putFloat(tone).putFloat(colour);
        buffer.putInt(camera.length).put(camera);
        buffer.putInt(params.size());
        for (Map.Entry<String, Float> entry : params.entrySet()) {
            byte[] setting = entry.getKey().getBytes(StandardCharsets.US_ASCII);
            buffer.putInt(setting.length).put(setting).putFloat(entry.getValue());
        }
        return buffer.array();
    }

    private static synchronized String writeKeyBytes(int cct, byte[] bytes) {
        long hash = 1469598103934665603L;
        for (byte b : bytes) hash = (hash ^ (b & 0xff)) * 1099511628211L;
        String dir = LIVE + String.format(Locale.ROOT, "p%05d_%016x", cct, hash);
        File folder = new File(dir);
        File key = new File(folder, "key.bin");
        if (key.exists()) {
            key.setLastModified(System.currentTimeMillis()); // recently used: native pruning keeps it
            return dir;
        }
        try {
            if (!folder.isDirectory() && !folder.mkdirs()) return null;
            File tmp = new File(folder, "key.bin.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(bytes);
            }
            if (!tmp.renameTo(key)) return null;
            return dir;
        } catch (Throwable error) {
            Log.e(TAG, "preview key write", error);
            return null;
        }
    }
}
