package local.jiege.hook.launch;

import local.jiege.hook.modestate.CameraMode;
import android.content.Intent;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.settings.ModuleSettings;
import local.jiege.settings.LaunchModes;
import java.util.Arrays;

/**
 * Quick launch key mode: the key opens the camera in the chosen mode instead of the remembered one.
 *
 * CameraEntry captures the action before parsing extras. Route a returning launcher request
 * there, and set the key target after the camera has filled its own quick-launch defaults.
 * A quick launch leaves the camera's active mode intact on pause. Only a fresh launcher
 * request consumes the return mode. A manual switch ends the quick launch immediately.
 */
public final class KeyLaunchMode {
    private static final String TAG = "KeyLaunchMode";
    private static final int CHOSEN = 9000;
    private static Object returnKey;

    private KeyLaunchMode() {}

    public static void installCamera(ClassLoader classLoader) {
        Log.guard(TAG, "quick launch key mode", () -> install(classLoader));
    }

    private static void install(ClassLoader classLoader) throws Throwable {
        Symbols symbols = Symbols.get();
        XposedBridge.hookMethod(symbols.method("CameraEntry.parseLaunch"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                Intent intent = (Intent) param.args[0];
                if (intent == null || !Intent.ACTION_MAIN.equals(intent.getAction())
                        || !intent.hasCategory(Intent.CATEGORY_LAUNCHER) || intent.hasExtra("mode")
                        || param.args[1] != null || fromKey(intent)) return;
                String saved = returnMode(symbols, classLoader);
                if (saved.isEmpty()) return;
                Intent shortcut = new Intent(intent).setAction("com.oplus.camera.action.SHORTCUT_TYPE_MENU");
                select(shortcut, saved.substring(saved.indexOf(':') + 1));
                param.args[0] = shortcut;
            }
        });
        XposedBridge.hookMethod(symbols.method("CameraEntry.parseIntentExtraInfo"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Intent intent = (Intent) param.args[0];
                if (intent != null && fromKey(intent)) markLaunch(symbols, classLoader, intent);
            }
        });
        CameraMode.onEnter(mode -> {
            String saved = returnMode(symbols, classLoader);
            if (!saved.isEmpty() && !saved.startsWith(mode + ":")) {
                DataStore.put(symbols, classLoader, returnKey, "");
            }
        });

        XposedBridge.hookMethod(symbols.method("CameraInfoCursor.modeName"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                int index = (Integer) param.args[0] - CHOSEN;
                if (index < 0 || index >= LaunchModes.NAMES.length) return;
                String mode = LaunchModes.NAMES[index];
                Log.i(TAG, "launch requested " + mode);
                param.setResult(mode);
            }
        });
        Log.i(TAG, "installed");
    }

    private static void markLaunch(Symbols symbols, ClassLoader classLoader, Intent intent) {
        if (!Settings.get(ModuleSettings.KEY_LAUNCH_MODE_ON)) return;
        try {
            String target = Settings.getString(ModuleSettings.KEY_LAUNCH_MODE);
            String saved = returnMode(symbols, classLoader);
            String normal = saved.isEmpty() ? CameraMode.current() : saved.substring(saved.indexOf(':') + 1);
            String next = target.equals(normal) ? "" : target + ":" + normal;
            if (!next.equals(saved)) DataStore.put(symbols, classLoader, returnKey, next);
            select(intent, target);
        } catch (Throwable error) {
            Log.e(TAG, "launch mode unavailable", error);
        }
    }

    private static void select(Intent intent, String mode) {
        int index = Arrays.asList(LaunchModes.NAMES).indexOf(mode);
        if (index >= 0) intent.putExtra("mode", CHOSEN + index);
    }

    private static String returnMode(Symbols symbols, ClassLoader loader) throws Throwable {
        if (returnKey == null) returnKey = symbols.call("DataKeys.prefs", null, String.class, "pref_jiege_key_launch_return");
        return (String) DataStore.get(symbols, loader, returnKey, "");
    }

    private static boolean fromKey(Intent intent) {
        if (intent.getBooleanExtra("android_spruce_key_launch_type", false)) return true;
        String launchType = intent.getStringExtra("android_camera_launch_type");
        return "spruce_double_tap_launch_from_framework".equals(launchType)
            || "android_spruce_key_launch_type".equals(launchType);
    }
}
