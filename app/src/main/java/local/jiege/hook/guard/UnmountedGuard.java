package local.jiege.hook.guard;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.StandardCopyOption;
import java.util.Properties;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Diagnostics;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Symbols;

/**
 * The camera or gallery without the module's /odm files: KernelSU 卸载模块 for the app, enforced for
 * every app when Zygisk Next's denylist is on (the 10007 ad-block module turns it on at each boot).
 * KernelSU also drops an app's profile when the app is reset (pm uninstall-system-updates).
 * The camera then reads its stock feature config and never builds the GR / POP mode UI; entering
 * those modes crashes or hangs (RetroCameraUIContainer.showUIInternal). ModuleEntry skips payload-dependent features then, and this guard keeps the camera out of GR / POP.
 */
public final class UnmountedGuard {
    private static final String TAG = "UnmountedGuard";
    private static final String MANIFEST = "assets/essential-odm-payload.properties";

    private static final String CACHE_NAME = "omnicam-odm-verified-v1.properties";
    private static final int MAX_CACHE_BYTES = 8192;

    private static volatile Object modeKey;
    private static volatile boolean logged;

    private UnmountedGuard() {}

    public static boolean checkGallery(String dataDir) {
        MountedPayload.State state = inspect(false, dataDir);
        Diagnostics.setEssentialPayloadVerified(state.galleryReady());
        if (!state.galleryReady()) Log.i(TAG, "gallery payload unavailable: " + state.detail());
        return state.galleryReady();
    }

    public static boolean checkCamera(String dataDir) {
        MountedPayload.State state = inspect(true, dataDir);
        Diagnostics.setEssentialPayloadVerified(state.cameraReady());
        if (!state.cameraReady()) Log.i(TAG, "camera payload unavailable: " + state.detail());
        return state.cameraReady();
    }

    private static MountedPayload.State inspect(boolean camera, String dataDir) {
        final String apkPath = Symbols.modulePath();
        if (apkPath == null) return new MountedPayload.State(false, false, false, "module APK path unavailable");
        try (ZipFile apk = new ZipFile(apkPath)) {
            ZipEntry entry = apk.getEntry(MANIFEST);
            if (entry == null) return new MountedPayload.State(false, false, false, "module APK payload manifest missing");
            Properties expected = new Properties();
            try (InputStream input = apk.getInputStream(entry)) {
                expected.load(input);
            }
            // handleLoadPackage runs before an Application object exists; its own app dataDir is already known.
            File cache = cacheFile(dataDir);
            Properties previous = readCache(cache);
            Properties verified = new Properties();
            MountedPayload.State state = MountedPayload.inspect(expected,
                    path -> new FileInputStream("/odm/" + path),
                    UnmountedGuard::openedIdentity, previous, verified, camera);
            if (!verified.equals(previous) && !verified.isEmpty()) writeCache(cache, verified);
            return state;
        } catch (IOException | IllegalArgumentException | SecurityException ex) {
            return new MountedPayload.State(false, false, false, "cannot read APK payload manifest: " + ex.getClass().getSimpleName());
        }
    }

    private static String openedIdentity(InputStream input) {
        if (!(input instanceof FileInputStream file)) return null;
        try {
            StructStat stat = Os.fstat(file.getFD());
            if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_ino <= 0 || stat.st_size <= 0
                    || stat.st_mtim == null || stat.st_ctim == null) {
                return null;
            }
            return stat.st_dev + ":" + stat.st_ino + ":" + stat.st_size + ":"
                    + stat.st_mtim.tv_sec + ":" + stat.st_mtim.tv_nsec + ":"
                    + stat.st_ctim.tv_sec + ":" + stat.st_ctim.tv_nsec;
        } catch (ErrnoException | IOException | SecurityException ex) {
            return null;
        }
    }

    private static File cacheFile(String dataDir) {
        if (dataDir == null || dataDir.isEmpty()) return null;
        File cache = new File(dataDir, "cache");
        // The app owns this existing private directory. Do not touch other locations or wait for it.
        try {
            return Files.isDirectory(cache.toPath(), LinkOption.NOFOLLOW_LINKS) ? new File(cache, CACHE_NAME) : null;
        } catch (SecurityException ex) {
            return null;
        }
    }

    private static Properties readCache(File path) {
        Properties result = new Properties();
        if (path == null) return result;
        try {
            if (!Files.isRegularFile(path.toPath(), LinkOption.NOFOLLOW_LINKS)) return result;
            try (InputStream input = Files.newInputStream(path.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                byte[] bytes = new byte[MAX_CACHE_BYTES];
                int used = 0;
                while (used < bytes.length) {
                    int n = input.read(bytes, used, bytes.length - used);
                    if (n < 0) break;
                    if (n == 0) return new Properties();
                    used += n;
                }
                if (used == bytes.length && input.read() != -1) return new Properties();
                result.load(new ByteArrayInputStream(bytes, 0, used));
            }
        } catch (IOException | IllegalArgumentException | SecurityException ex) {
            return new Properties();
        }
        return result;
    }

    private static void writeCache(File path, Properties verified) {
        if (path == null) return;
        File temporary = null;
        try {
            temporary = File.createTempFile("omnicam-odm-", ".tmp", path.getParentFile());
            try (FileOutputStream output = new FileOutputStream(temporary)) {
                verified.store(output, null);
            }
            Files.move(temporary.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | SecurityException ex) {
            // Cache is optional. If no atomic replacement is possible, keep full verification on misses.
        } finally {
            if (temporary != null) {
                try { Files.deleteIfExists(temporary.toPath()); } catch (IOException | SecurityException ignored) { }
            }
        }
    }

    public static void installCameraFallback(ClassLoader classLoader) {
        Log.guard(TAG, "photo mode in place of GR / POP", () -> install(classLoader));
    }

    /**
     * Every read of the camera mode (also the early ones before the activity, which reopen the
     * remembered mode) answers the photo mode in place of GR / POP.
     */
    private static void install(ClassLoader classLoader) {
        Symbols symbols = Symbols.get();
        XC_MethodHook photoMode = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Object mode = param.getResult();
                if (!"gr".equals(mode) && !"retroCamera".equals(mode)) return;
                try {
                    if (modeKey == null) modeKey = DataStore.key(symbols, "Keys.cameraMode", "pref_camera_mode_key");
                } catch (Throwable error) {
                    Log.e(TAG, "camera mode key unavailable", error);
                    return;
                }
                if (param.args[0] != modeKey) return;
                param.setResult("common");
                if (!logged) Log.i(TAG, "camera mode " + mode + " -> common");
                logged = true;
            }
        };
        XposedBridge.hookMethod(symbols.method("DataManager.get"), photoMode);
        XposedBridge.hookMethod(symbols.method("DataManager.getOr"), photoMode);
    }
}
