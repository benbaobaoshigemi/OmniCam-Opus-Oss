package local.jiege.hook.modestate;

import android.text.TextUtils;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Reflection;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.settings.ModuleSettings;

/**
 * Keeps the flash state, the live photo state and the photo ratio per mode, instead of one value shared by all
 * photo modes.
 *
 * The camera switches modes through ModeSwitch.switch(fromMode, toMode, caller) (the mode switcher
 * stage 1, and CameraEntry at launch). Stock already uses it to keep POP's live photo state apart
 * (swapRetroLivePhotoStateIfNeeded: DATA_KEY_LIVE_PHOTO <-> pref_live_photo_retro_camera_mode_key).
 * Before it runs, the shared value is saved under a per-mode key of the mode being left, and the
 * entered mode's saved value, if it has one, is put back. A mode entered for the first time keeps
 * the current value.
 *
 * The photo ratio (pref_camera_photo_ratio_key, String: "standard", "16_9", "3_2" ...) is not swapped but virtualised: the
 * camera changes it by itself while a mode switch is still running (a value put back at the switch was overwritten ~30 ms
 * later), so every read of the shared key answers with the current mode's own value and every write is also kept for the
 * current mode. A mode that never stored a ratio gets its value fixed when it is left. A mode only reads a ratio it stored
 * itself, so a ratio another mode lacks (3_2) never reaches it.
 *
 * Shared keys: flash pref_camera_flashmode_key (per camera id; its holder is the class whose
 * static initialiser defines it), live photo pref_live_photo_key (one of the keys the mode switch
 * itself reads). Per-mode keys are created with the same factories (DataKeys.cameraPrefs /
 * DataKeys.prefs), so they are stored in the same preference files. Both settings are Strings
 * ("on"/"off"/"auto"/"torch"). Live photo leaves POP to the stock swap.
 *
 * The keys are read on the first mode switch, not at install: touching the key holders while the
 * camera process is still starting runs their static initialisers too early and hangs the launch.
 */
public final class ModeStateSplit {
    private static final String TAG = "ModeStateSplit";
    private static final String RETRO_CAMERA = "retroCamera";

    private static final State FLASH = new State("flash", ModuleSettings.FLASH_PER_MODE, "pref_camera_flashmode_key", "DataKeys.cameraPrefs");
    private static final State LIVE = new State("live", ModuleSettings.LIVE_PHOTO_PER_MODE, "pref_live_photo_key", "DataKeys.prefs");
    private static final State RATIO = new State("ratio", ModuleSettings.RATIO_PER_MODE, "pref_camera_photo_ratio_key", "DataKeys.prefs");

    private ModeStateSplit() {}

    /** One shared camera setting kept per mode. */
    private static final class State {
        final String name;
        final String setting;
        final String preference;
        Object sharedKey;
        final String factory;
        final String prefix;
        final Map<String, Object> modeKeys = new HashMap<>();

        State(String name, String setting, String preference, String factory) {
            this.name = name;
            this.setting = setting;
            this.preference = preference;
            this.factory = factory;
            this.prefix = preference + "_jiege_";
        }
    }

    public static void installCamera(ClassLoader classLoader) {
        try {
            install(classLoader);
        } catch (Throwable error) {
            Log.e(TAG, "mode state split unavailable", error);
        }
    }

    private static void install(final ClassLoader classLoader) {
        final Symbols symbols = Symbols.get();
        symbols.method("DataKeys.cameraPrefs");
        symbols.method("DataKeys.prefs");

        Log.guard(TAG, "live photo auto turn on", () -> installAutoOn(symbols, classLoader, LIVE));
        Log.guard(TAG, "photo ratio per mode", () -> installRatio(symbols, classLoader));
        Log.i(TAG, "installed");
    }

    static void switchMode(Symbols symbols, ClassLoader loader, String from, String to) {
        swap(symbols, loader, FLASH, from, to);
        // POP owns its own slot. Stock exchanges it with the live key during the switch.
        if (!RETRO_CAMERA.equals(from)) swap(symbols, loader, LIVE, from, to);
    }

    static void afterStockSwitch(Symbols symbols, ClassLoader loader, String from, String to) throws Throwable {
        if (RETRO_CAMERA.equals(from) && !TextUtils.isEmpty(to) && !RETRO_CAMERA.equals(to)
                && Settings.get(LIVE.setting)) restore(symbols, loader, LIVE, to);
    }

    private static void swap(Symbols symbols, ClassLoader loader, State state, String from, String to) {
        if (!Settings.get(state.setting)) return;
        try {
            if (state.sharedKey == null) state.sharedKey = sharedKey(symbols, state);
            Object current = DataStore.get(symbols, loader, state.sharedKey, "");
            if (!"".equals(current)) DataStore.put(symbols, loader, modeKey(symbols, state, from), current);
            if (state != LIVE || !RETRO_CAMERA.equals(to)) restore(symbols, loader, state, to);
        } catch (Throwable error) {
            Log.e(TAG, state.name + " swap failed " + from + " -> " + to, error);
        }
    }

    private static void restore(Symbols symbols, ClassLoader loader, State state, String mode) throws Throwable {
        Object saved = DataStore.get(symbols, loader, modeKey(symbols, state, mode), "");
        if ("".equals(saved)) return;
        if (state.sharedKey == null) state.sharedKey = sharedKey(symbols, state);
        DataStore.put(symbols, loader, state.sharedKey, saved);
    }

    /**
     * On entering a mode the camera decides by itself whether to turn live photo on (it keeps one in-memory "closed by
     * the user" state for all photo modes and ignores what the mode saved). After the saved value of the mode was put
     * back as off, that decision turned it on again, so a live photo switched on in photo mode came along into 哈苏超清.
     * The decision is skipped for a mode whose own saved value and the value now in place are both off.
     */
    private static void installAutoOn(Symbols symbols, ClassLoader classLoader, State live) {
        XposedBridge.hookMethod(symbols.method("LivePhoto.autoOn"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!Settings.get(live.setting)) return;
                try {
                    String mode = CameraMode.current();
                    if (RETRO_CAMERA.equals(mode)) return;
                    if (live.sharedKey == null) live.sharedKey = sharedKey(symbols, live);
                    Object now = DataStore.get(symbols, classLoader, live.sharedKey, "");
                    Object saved = DataStore.get(symbols, classLoader, modeKey(symbols, live, mode), "");
                    if (!"off".equals(now) || !"off".equals(saved)) return;
                    param.setResult(Boolean.FALSE);
                    Log.i(TAG, "live " + mode + ": camera's auto turn on skipped (saved off)");
                } catch (Throwable error) {
                    Log.e(TAG, "live auto turn on guard failed", error);
                }
            }
        });
    }

    private static final Map<Object, Boolean> RATIO_KEYS = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());

    private static boolean isRatioKey(Object key) {
        if (key == null) return false;
        Boolean known = RATIO_KEYS.get(key);
        if (known == null) {
            try {
                known = Reflection.hasStringField(key, RATIO.preference);
            } catch (Throwable error) {
                known = Boolean.FALSE;
            }
            RATIO_KEYS.put(key, known);
        }
        return known;
    }

    private static void installRatio(Symbols symbols, ClassLoader classLoader) {
        symbols.method("DataKeys.prefs");
        XC_MethodHook read = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!isRatioKey(param.args[0]) || !Settings.get(RATIO.setting)) return;
                try {
                    String mode = CameraMode.current();
                    Object saved = DataStore.get(symbols, classLoader, modeKey(symbols, RATIO, mode), "");
                    if (saved instanceof String && !((String) saved).isEmpty()) param.setResult(saved);
                } catch (Throwable error) {
                    Log.e(TAG, "ratio read failed", error);
                }
            }
        };
        XC_MethodHook write = new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!(param.args[1] instanceof String) || !isRatioKey(param.args[0]) || !Settings.get(RATIO.setting)) return;
                try {
                    String mode = CameraMode.current();
                    DataStore.put(symbols, classLoader, modeKey(symbols, RATIO, mode), param.args[1]);
                } catch (Throwable error) {
                    Log.e(TAG, "ratio write failed", error);
                }
            }
        };
        XposedBridge.hookMethod(symbols.method("DataManager.get"), read);
        XposedBridge.hookMethod(symbols.method("DataManager.getOr"), read);
        XposedBridge.hookMethod(symbols.method("DataManager.put"), write);
        XposedBridge.hookMethod(symbols.method("DataManager.putSync"), write);
    }

    /** A mode that never stored a ratio keeps the one it shows now, so later writes of other modes cannot reach it. */
    static void materializeRatio(Symbols symbols, ClassLoader classLoader, String mode) {
        if (!Settings.get(RATIO.setting)) return;
        try {
            Object saved = DataStore.get(symbols, classLoader, modeKey(symbols, RATIO, mode), "");
            if (saved instanceof String && !((String) saved).isEmpty()) return;
            if (RATIO.sharedKey == null) RATIO.sharedKey = sharedKey(symbols, RATIO);
            Object shown = DataStore.get(symbols, classLoader, RATIO.sharedKey, "");
            if (shown instanceof String && !((String) shown).isEmpty()) {
                DataStore.put(symbols, classLoader, modeKey(symbols, RATIO, mode), shown);
                Log.i(TAG, "ratio " + mode + " fixed at " + shown);
            }
        } catch (Throwable error) {
            Log.e(TAG, "ratio materialise failed for " + mode, error);
        }
    }

    /** Flash: from its defining holder. Live photo: the mode switch's own key of that name. */
    private static Object sharedKey(Symbols symbols, State state) throws Throwable {
        if (state == FLASH) return DataStore.key(symbols, "Keys.flash", state.preference);
        if (state == RATIO) return DataStore.key(symbols, "Keys.photoRatio", state.preference);
        for (Field field : symbols.<Field>all("ModeSwitch.keys")) {
            Object key = field.get(null);
            if (key != null && Reflection.hasStringField(key, state.preference)) return key;
        }
        throw new IllegalStateException("DataKey not found: " + state.preference);
    }

    private static Object modeKey(Symbols symbols, State state, String mode) throws Throwable {
        synchronized (state.modeKeys) {
            Object key = state.modeKeys.get(mode);
            if (key == null) {
                key = symbols.call(state.factory, null, String.class, state.prefix + mode);
                state.modeKeys.put(mode, key);
            }
            return key;
        }
    }
}
