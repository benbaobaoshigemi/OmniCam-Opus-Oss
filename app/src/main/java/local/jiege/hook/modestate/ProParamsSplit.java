package local.jiege.hook.modestate;

import android.os.Handler;
import android.os.Looper;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.ProParamStore;
import local.jiege.hook.common.Symbols;
import local.jiege.hook.filters.ProParamsRecord;

/**
 * Keeps the Pro gear parameters (white balance, colour tone, ISO, exposure compensation, shutter, focus, with their
 * manual flags) apart for master and GR. Both modes run the same Pro implementation and read one set of stored
 * parameters; here each mode has its own. On a mode switch the parameters of the mode left are saved as one text
 * under a per-mode key and the entered mode's saved parameters are put back; a mode without a record starts on Auto.
 * Only these two modes own the Auto/Pro gear. After the switch's preview setup the parameter bar is
 * refreshed to show the entered mode's values.
 */
public final class ProParamsSplit {
    private static final String TAG = "ProParamsSplit";
    private static final String RECORD_PREFIX = "pref_jiege_pro_params_mode_";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Set when a switch has put another mode's parameters in place and the bar still shows the old ones. */
    private static volatile String pending;

    private ProParamsSplit() {}

    public static void installCamera(ClassLoader classLoader) {
        try {
            install(classLoader);
        } catch (Throwable error) {
            Log.e(TAG, "pro parameter split unavailable", error);
        }
    }

    private static void install(final ClassLoader classLoader) {
        final Symbols symbols = Symbols.get();
        symbols.method("DataKeys.prefs");
        XposedBridge.hookMethod(symbols.method("CaptureParams.beforePreview"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(final MethodHookParam param) {
                String mode = pending;
                if (mode == null) return;
                try {
                    if (!mode.equals(symbols.get("FeaturePresenter.modeName", param.thisObject))) return;
                    pending = null;
                    MAIN.post(() -> {
                        try {
                            if (!mode.equals(CameraMode.current())) return;
                            ProParamStore.refreshPanel(symbols, param.thisObject);
                        } catch (Throwable error) {
                            Log.e(TAG, "parameter bar refresh failed", error);
                        }
                    });
                } catch (Throwable error) {
                    Log.e(TAG, "parameter bar refresh failed", error);
                }
            }
        });
        Log.i(TAG, "installed");
    }

    private static Object gear;
    private static Object gearKey(Symbols symbols, String mode) throws Throwable {
        return symbols.call("DataKeys.cameraPrefs", null, String.class, "key_master_mode_auto_option_jiege_" + mode);
    }

    static void switchMode(Symbols symbols, ClassLoader loader, String from, String to) throws Throwable {
        if (!CameraMode.isProMode(from) && !CameraMode.isProMode(to)) return;
        if (gear == null) gear = DataStore.key(symbols, "Keys.proAuto", "key_master_mode_auto_option");
        if (CameraMode.isProMode(from)) {
            Object auto = DataStore.get(symbols, loader, gear, Boolean.TRUE);
            DataStore.put(symbols, loader, gearKey(symbols, from), auto.toString());
            DataStore.put(symbols, loader, recordKey(symbols, from), ProParamsRecord.write(ProParamStore.snapshot(symbols, loader)));
        }
        pending = null;
        if (CameraMode.isProMode(to)) {
            String auto = (String) DataStore.get(symbols, loader, gearKey(symbols, to), "true");
            String text = (String) DataStore.get(symbols, loader, recordKey(symbols, to), "");
            DataStore.put(symbols, loader, gear, Boolean.valueOf(auto));
            ProParamStore.set(symbols, loader, text.isEmpty() ? null : ProParamsRecord.parse(text));
            pending = to;
        }
    }

    private static Object recordKey(Symbols symbols, String mode) throws Throwable {
        return symbols.call("DataKeys.prefs", null, String.class, RECORD_PREFIX + mode);
    }
}
