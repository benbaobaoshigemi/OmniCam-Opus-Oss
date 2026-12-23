package local.jiege.hook.modestate;

import android.text.TextUtils;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.util.ArrayList;
import java.util.List;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Symbols;

/** The active camera mode owns the shared preferences until a real camera transition. */
public final class CameraMode {
    private static final List<Listener> listeners = new ArrayList<>();
    private static volatile String active;
    private static ClassLoader loader;
    private static Object key;

    private CameraMode() {}

    public interface Listener {
        void enter(String mode) throws Throwable;
    }

    public static void onEnter(Listener listener) {
        listeners.add(listener);
    }

    public static String current() throws Throwable {
        String mode = active;
        if (mode != null) return mode;
        // The key holder must not be initialised during hook installation.
        Symbols symbols = Symbols.get();
        if (key == null) key = DataStore.key(symbols, "Keys.cameraMode", "pref_camera_mode_key");
        return (String) DataStore.get(symbols, loader, key, "common");
    }

    public static boolean isProMode(String mode) {
        return "professional".equals(mode) || "gr".equals(mode);
    }

    public static void installCamera(ClassLoader classLoader) {
        loader = classLoader;
        Symbols symbols = Symbols.get();
        Log.guard("CameraMode", "mode switch", () ->
            XposedBridge.hookMethod(symbols.method("ModeSwitch.switch"), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    String to = (String) param.args[1];
                    if (TextUtils.isEmpty(to)) return;
                    String from = active != null ? active : (String) param.args[0];
                    boolean changed = !TextUtils.isEmpty(from) && !to.equals(from);
                    if (changed) ModeStateSplit.materializeRatio(symbols, loader, from);
                    active = to;
                    if (changed) {
                        ModeStateSplit.switchMode(symbols, loader, from, to);
                        try {
                            ProParamsSplit.switchMode(symbols, loader, from, to);
                        } catch (Throwable error) {
                            Log.e("CameraMode", "pro settings " + from + " -> " + to, error);
                        }
                    }
                    for (Listener listener : listeners) {
                        try {
                            listener.enter(to);
                        } catch (Throwable error) {
                            Log.e("CameraMode", "enter " + to + " " + listener, error);
                        }
                    }
                    Log.i("CameraMode", from + " -> " + to + " (" + param.args[2] + ")");
                }

                @Override protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    ModeStateSplit.afterStockSwitch(symbols, loader, (String) param.args[0], (String) param.args[1]);
                }
            }));
    }
}
