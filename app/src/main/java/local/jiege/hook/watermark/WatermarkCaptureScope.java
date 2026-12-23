package local.jiege.hook.watermark;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.util.Map;
import java.util.IdentityHashMap;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Symbols;

/** Owns temporary bitmap resources until the outermost host capture returns. */
final class WatermarkCaptureScope {
    private static final ThreadLocal<State> CURRENT = new ThreadLocal<>();
    private static boolean installed;

    private static final class State {
        int depth = 1;
        final Map<Object, Runnable> cleanups = new IdentityHashMap<>();
    }

    private WatermarkCaptureScope() {}

    static synchronized void install(Symbols symbols) {
        if (installed) return;
        XposedBridge.hookMethod(symbols.method("WatermarkCapture.generate"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) { enter(); }
            @Override protected void afterHookedMethod(MethodHookParam param) { leave(); }
        });
        installed = true;
    }

    static void enter() {
        State state = CURRENT.get();
        if (state == null) CURRENT.set(new State());
        else state.depth++;
    }

    static void track(Object owner, Runnable cleanup) {
        State state = CURRENT.get();
        if (state != null) state.cleanups.putIfAbsent(owner, cleanup);
    }

    static void leave() {
        State state = CURRENT.get();
        if (state == null || --state.depth > 0) return;
        CURRENT.remove();
        for (Runnable cleanup : state.cleanups.values()) {
            try {
                cleanup.run();
            } catch (RuntimeException error) {
                Log.e("WatermarkCaptureScope", "release capture resources", error);
            }
        }
    }
}
