package local.jiege.hook.palette;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedHelpers;
import java.nio.charset.StandardCharsets;
import local.jiege.hook.common.Log;
import local.jiege.hook.softlight.SoftLight;

/**
 * Gallery process: the editor's handling of master photos. The palette editor itself is the ROM's.
 *
 * A master photo's src.image already carries the style's tone, so the palette stage is skipped while
 * the sliders are untouched (the gallery's own pass-through), the recorded filter name is answered with
 * the master group's name, and its HDR transform data is withheld from the stage (GalleryColorPalette).
 */
final class GalleryPaletteScope {
    private static final String TAG = "GalleryPaletteScope";
    private static final String EDITOR = "com.oplus.gallery.pictureeditorpage.PhotoEditorActivity";
    private static final String PALETTE_PARAMETER = "com.oplus.tbluniformeditor.plugins.colorpalette.ColorPaletteParameter";
    private static final String CONTAINER = "com.oplus.gallery.foundation.fileaccess.extension.FileExtendedContainer";
    private static final String OPEN_MODE = "com.oplus.gallery.foundation.fileaccess.extension.OpenFileMode";
    private static final String FILTER_INFO = "filter.info";
    // filter.info: the recorded filter name, a NUL-terminated string of up to 100 bytes at offset 28.
    private static final int FILTER_NAME = 28;
    private static final int FILTER_NAME_LENGTH = 100;
    private static final String CAPTURE_MODE = "capture.mode";
    private static final ThreadLocal<Boolean> READING_MODE = new ThreadLocal<>();

    private static volatile boolean masterPhoto;

    private GalleryPaletteScope() {}

    static void install(ClassLoader classLoader) {
        try {
            XposedHelpers.findAndHookMethod(EDITOR, classLoader, "onCreate", android.os.Bundle.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    masterPhoto = false;
                    readCapture(activity, editedImage(activity.getIntent()), classLoader);
                }
            });
            XposedHelpers.findAndHookMethod(PALETTE_PARAMETER, classLoader, "shouldPassThroughAsOriginal", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!masterPhoto || Boolean.TRUE.equals(param.getResult())) return;
                    boolean untouched = (Integer) XposedHelpers.callMethod(param.thisObject, "getTone") == 0
                        && (Integer) XposedHelpers.callMethod(param.thisObject, "getFilterSaturation") == 0
                        && (Integer) XposedHelpers.callMethod(param.thisObject, "getSoftLight") == -1;
                    if (untouched) param.setResult(Boolean.TRUE);
                }
            });
            XposedHelpers.findAndHookMethod(CONTAINER, classLoader, "getExtensionData", String.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (!FILTER_INFO.equals(param.args[0]) || READING_MODE.get() != null) return;
                    byte[] info = (byte[]) param.getResult();
                    if (info == null || info.length < FILTER_NAME + FILTER_NAME_LENGTH) return;
                    READING_MODE.set(Boolean.TRUE);
                    try {
                        if (!masterCapture((byte[]) XposedHelpers.callMethod(param.thisObject, "getExtensionData", CAPTURE_MODE))) return;
                        byte[] mapped = masterFilterInfo(info);
                        if (mapped != null) param.setResult(mapped);
                    } finally {
                        READING_MODE.remove();
                    }
                }
            });
            Log.i(TAG, "installed");
        } catch (Throwable error) {
            Log.e(TAG, "palette scope hook failed", error);
        }
    }

    /** The image the editor opens (InputArgumentsVM): editor_image_uri when started from a photo, else the intent data. */
    private static Uri editedImage(Intent intent) {
        if (intent == null) return null;
        if (intent.getBooleanExtra("editor_from_photo", false)) {
            String uri = intent.getStringExtra("editor_image_uri");
            return uri == null ? null : Uri.parse(uri);
        }
        return intent.getData();
    }

    private static void readCapture(Activity activity, Uri uri, ClassLoader classLoader) {
        if (uri == null) return;
        Object container = null;
        try {
            container = XposedHelpers.newInstance(XposedHelpers.findClass(CONTAINER, classLoader));
            Object read = XposedHelpers.getStaticObjectField(XposedHelpers.findClass(OPEN_MODE, classLoader), "MODE_READ");
            if (!(Boolean) XposedHelpers.callMethod(container, "setDataSource", activity, uri, read)) return;
            byte[] mode = (byte[]) XposedHelpers.callMethod(container, "getExtensionData", "capture.mode");
            masterPhoto = masterCapture(mode);
            SoftLight.galleryPhoto(activity, uri, masterPhoto);
        } catch (Throwable error) {
            Log.e(TAG, "capture.mode read failed for " + uri, error);
        } finally {
            if (container != null) {
                try {
                    XposedHelpers.callMethod(container, "close");
                } catch (Throwable ignored) {
                    // closing a container that failed to open
                }
            }
        }
    }

    /** The photo being edited is a master capture: its src.image already carries the style's tone. */
    static boolean masterPhoto() {
        return masterPhoto;
    }

    private static boolean masterCapture(byte[] mode) {
        return mode != null && new String(mode, StandardCharsets.UTF_8).startsWith("master");
    }

    /**
     * The camera records a master photo's filter by the type the app uses ("800t.bin", "positive_normal.bin"),
     * the editor's master group lists the master files ("800t_master.bin", "positive_master.bin"); the
     * editor finds the photo's filter by that name. The record is answered with the master group's name.
     */
    private static byte[] masterFilterInfo(byte[] info) {
        int end = FILTER_NAME;
        while (end < FILTER_NAME + FILTER_NAME_LENGTH && info[end] != 0) end++;
        String name = new String(info, FILTER_NAME, end - FILTER_NAME, StandardCharsets.UTF_8);
        String mapped = masterType(name);
        if (mapped == null || mapped.equals(name) || mapped.length() >= FILTER_NAME_LENGTH) return null;
        byte[] copy = info.clone();
        java.util.Arrays.fill(copy, FILTER_NAME, FILTER_NAME + FILTER_NAME_LENGTH, (byte) 0);
        byte[] bytes = mapped.getBytes(StandardCharsets.UTF_8);
        System.arraycopy(bytes, 0, copy, FILTER_NAME, bytes.length);
        Log.i(TAG, "master filter " + name + " -> " + mapped);
        return copy;
    }

    /** The master group's type for a recorded app type, or null when the group has none (or the name is already one). */
    private static String masterType(String name) {
        java.util.Set<String> types = GalleryFilters.masterTypes();
        if (name.isEmpty() || types.contains(name)) return null;
        String stem = name.endsWith(".bin") ? name.substring(0, name.length() - 4) : name;
        int variant = stem.indexOf("_normal");
        if (variant < 0) variant = stem.indexOf("_sdr");
        if (variant < 0) variant = stem.indexOf("_hdr");
        if (variant >= 0) stem = stem.substring(0, variant);
        String candidate = stem + "_master.bin";
        return types.contains(candidate) ? candidate : null;
    }
}
