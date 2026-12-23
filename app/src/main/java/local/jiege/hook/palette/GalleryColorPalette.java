package local.jiege.hook.palette;

import dalvik.system.BaseDexClassLoader;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import local.jiege.hook.common.Log;

/**
 * Gallery process (com.coloros.gallery3d): the module's additions to the ROM's palette editor ("色彩风格").
 * The palette mode, its feature switch and the APS texture entry are the ROM's own; the hooks here add the
 * module's filters to the style lists (GalleryFilters) and handle master photos (GalleryPaletteScope).
 */
public final class GalleryColorPalette {
    private static final String TAG = "GalleryColorPalette";
    private static final String SDK_JAR = "com.oplus.camera.unit.sdk.jar";

    private GalleryColorPalette() {}

    /** Before anything in the gallery touches the camera unit SDK. */
    public static void installGallery(ClassLoader classLoader) {
        if (!hookSdkLoader(classLoader)) return;
        GalleryPaletteScope.install(classLoader);
    }

    /**
     * The palette stage rebuilds HDR from the photo's hdr.transform.data (its HLG and sRGB curves) before it
     * applies the sliders. A master photo's data is the master HDR transform, which the camera already ran
     * on the src.image, so the stage would apply the master tone a second time. Without the data the engine
     * runs the palette sliders as an SDR edit of the base (is_hdr downgraded by the SDK); the gain map is
     * copied through by the gallery, so the photo stays UltraHDR.
     */
    private static void masterWithoutTransformData(ClassLoader sdkLoader) {
        Class<?> base = XposedHelpers.findClass("com.oplus.ocs.camera.ipusdk.processunit.BaseProcessUnitSDK", sdkLoader);
        Class<?> key = XposedHelpers.findClass("com.oplus.ocs.camera.ipusdk.processunit.RequestKey", sdkLoader);
        XposedHelpers.findAndHookMethod(base, "setProcessParameter", key, Object.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if (!GalleryPaletteScope.masterPhoto()) return;
                Object name = XposedHelpers.getObjectField(param.args[0], "mKeyName");
                if ("hdr_transform_data".equals(name) && withholdsTransformData(param.thisObject)) param.args[1] = new byte[0];
            }
        });
    }

    /**
     * Only the palette and filter stages re-render the master look; any other unit in the same editing session
     * (the watermark unit above all) gets the photo's HDR data untouched, or it would draw its layer as an SDR edit
     * and the gain map under thin text would no longer match.
     */
    private static boolean withholdsTransformData(Object unit) {
        String name = unit.getClass().getName();
        return name.contains(".processunit.palette.") || name.contains(".processunit.filter.");
    }

    /** The SDK's own loader (a system shared library): hooks go on its classes. */
    private static boolean hookSdkLoader(ClassLoader classLoader) {
        try {
            ClassLoader[] loaders = (ClassLoader[]) XposedHelpers.getObjectField(classLoader, "sharedLibraryLoaders");
            if (loaders == null) return false;
            for (ClassLoader loader : loaders) {
                if (loader instanceof BaseDexClassLoader && loader.toString().contains(SDK_JAR)) {
                    masterWithoutTransformData(loader);
                    GalleryFilters.install(loader);
                    return true;
                }
            }
            Log.i(TAG, "camera unit SDK loader not found");
        } catch (Throwable error) {
            Log.e(TAG, "camera unit SDK hooks failed", error);
        }
        return false;
    }
}
