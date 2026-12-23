package local.jiege.hook.ratio;

import local.jiege.hook.modestate.CameraMode;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import local.jiege.hook.common.DataStore;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.ModeName;
import local.jiege.hook.common.Symbols;

/**
 * Master mode offers the 3:2 photo ratio, as the GR mode does. The camera app keeps "3_2" out of every
 * mode but GR (the HAL once had no 1.5 photo size; module/payload/ratio32 adds it): the menu entry, the
 * preview aspect and the stored value are three separate gates.
 */
public final class MasterRatio32 {
    private static final String TAG = "MasterRatio32";
    private static final String MODE = "professional";
    private static final String RATIO_KEY = "pref_camera_photo_ratio_key";
    private static final String RATIO_3_2 = "3_2";
    private static volatile Object ratioKey;

    private MasterRatio32() {}

    public static void installCamera(final ClassLoader classLoader) {
        ModeName.install(classLoader);
        final Symbols symbols = Symbols.get();
        Log.guard(TAG, "filter layout", () -> MasterRatioFilterLayout.install(symbols));

        // Several menu refreshes reset the 3_2 entry's visibility after BaseMode.rj hid it and the GR mode showed it
        // again, so the entry is made visible whenever the ratio menu reads its visible items in master mode.
        Log.guard(TAG, "ratio menu", () -> {
            Class<?> optionInfo = XposedHelpers.findClass("com.oplus.camera.ui.menu.PreferenceMenuOptionInfo", classLoader).getSuperclass();
            XposedBridge.hookAllMethods(optionInfo, "getVisibleItemList", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (RATIO_KEY.equals(XposedHelpers.callMethod(param.thisObject, "getOptionKey")) && MODE.equals(CameraMode.current())) {
                            XposedHelpers.callMethod(param.thisObject, "setOptionItemsVisible", new String[] {RATIO_3_2}, true);
                        }
                    } catch (Throwable error) {
                        Log.e(TAG, "ratio menu entry", error);
                    }
                }
            });
        });

        // Give Master mode the same 1.5 preview aspect as GR for 3_2; preserve other results.
        Log.guard(TAG, "preview aspect", () -> XposedBridge.hookMethod(symbols.method("Mode.previewAspect"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!MODE.equals(ModeName.of(param.thisObject)) || !(param.getResult() instanceof Double)) return;
                if (Math.abs((Double) param.getResult() - 4.0 / 3.0) > 1e-6) return;
                if (RATIO_3_2.equals(storedRatio(symbols, classLoader))) param.setResult(1.5);
            }
        }));

        // The ratio presenter rewrites a stored 3_2 to standard outside the GR mode.
        Log.guard(TAG, "stored ratio", () -> XposedBridge.hookMethod(symbols.method("RatioPresenter.normalize"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                try {
                    if (MODE.equals(symbols.get("FeaturePresenter.modeName", param.thisObject)) && RATIO_3_2.equals(storedRatio(symbols, classLoader))) {
                        param.setResult(null);
                    }
                } catch (Throwable error) {
                    Log.e(TAG, "ratio presenter check", error);
                }
            }
        }));
    }

    private static String storedRatio(Symbols symbols, ClassLoader classLoader) {
        try {
            Object key = ratioKey;
            if (key == null) {
                key = DataStore.key(symbols, "Keys.photoRatio", RATIO_KEY);
                ratioKey = key;
            }
            return String.valueOf(DataStore.get(symbols, classLoader, key, "standard"));
        } catch (Throwable error) {
            Log.e(TAG, "read photo ratio", error);
            return "standard";
        }
    }
}
