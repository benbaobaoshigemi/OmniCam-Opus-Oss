package local.jiege.hook.common;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XCallback;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Serialises native CombineLut lifecycle calls and invalidates Lut3dDataManager's cached table.
 *
 * Lut3dDataManager builds a CombineLut context on each load that changes the table index and only
 * releases it when leaving the mode; MasterColor also triggers reloads from its worker thread.
 * Serialize all three manager entry points before the camera takes its own monitor. Acquiring
 * LOCK inside CombineLutHelper would invert the order when an update meets a worker reload.
 */
public final class Lut3dInvalidate {
    private static final String TAG = "Lut3d";
    private static final String HELD = "lut3d.lock.held";
    private static final ReentrantLock LOCK = new ReentrantLock();
    private static final java.util.Set<java.lang.reflect.Method> registered = new java.util.HashSet<>();

    private Lut3dInvalidate() {}

    public static synchronized void install() {
        final Symbols symbols = Symbols.get();
        final XC_MethodHook guard = new XC_MethodHook(XCallback.PRIORITY_HIGHEST) {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                LOCK.lock();
                param.setObjectExtra(HELD, Boolean.TRUE);
            }

            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (Boolean.TRUE.equals(param.getObjectExtra(HELD))) LOCK.unlock();
            }
        };
        registerLock(symbols, "Lut3d.load", guard);
        if (symbols.has("Lut3d.release")) {
            registerLock(symbols, "Lut3d.release", guard);
        }
        registerLock(symbols, "Lut3d.update", guard);
    }

    private static void registerLock(Symbols symbols, String id, XC_MethodHook guard) {
        Log.guard(TAG, "lock " + id, () -> {
            java.lang.reflect.Method method = symbols.method(id);
            if (!registered.contains(method)) {
                XposedBridge.hookMethod(method, guard);
                registered.add(method);
            }
        });
    }

    public static void lock() { LOCK.lock(); }

    public static void unlock() { LOCK.unlock(); }

    /** {@code loadArgs} are the arguments of the Lut3d.load call about to run (index, size, mode). */
    public static void invalidateBeforeLoad(Object manager, Object[] loadArgs) throws Throwable {
        LOCK.lock();
        try {
            Symbols symbols = Symbols.get();
            List<Field> keys = symbols.all("Lut3d.cacheKey");
            boolean active = false;
            for (Field key : keys) {
                if (!Integer.valueOf(-1).equals(key.get(manager))) {
                    active = true;
                    break;
                }
            }
            boolean loads = loadArgs != null && loadArgs.length > 0 && loadArgs[0] instanceof Integer && (Integer) loadArgs[0] != -1;
            if (loads && active && symbols.has("Lut3d.release")) symbols.call("Lut3d.release", manager, false);
            // The load call returns early while the stored index and size equal its arguments; either one at -1 forces a rebuild.
            for (Field key : keys) key.set(manager, -1);
        } finally {
            LOCK.unlock();
        }
    }
}
