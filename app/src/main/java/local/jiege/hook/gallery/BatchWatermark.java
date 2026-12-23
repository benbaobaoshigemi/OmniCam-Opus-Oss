package local.jiege.hook.gallery;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Symbols;

/**
 * Gallery multi-select "更多" menu: 批量编辑水印, between 调整日期与时间 and 合成 GIF.
 *
 * The first editor selects the operation. One background editor replays the choice
 * in a fresh fragment for each eligible image.
 * Progress is a notification.
 */
public final class BatchWatermark {
    private static final String TAG = "BatchWatermark";
    private static final String EDITOR = "com.oplus.gallery.pictureeditorpage.PhotoEditorActivity";
    private static final String MENU_BAR = "com.oplus.gallery.standard_lib.ui.bottomnavigation.BottomFloatingMenuBar";
    /** The editor's 水印 menu entry and its menu bar. */
    private static final String WATERMARK_MENU = "strategy_watermark_master";
    private static final String MENU_BAR_VIEW = "main_menu_container";
    private static final String SECONDARY_PANEL = "secondary_menu_container";
    private static final String EXTRA_STEP = "jiege_batch_watermark_step";
    /** Editors whose 水印 menu was opened; a recreated editor (rotation) is a new instance and opens it again. */
    private static final java.util.Set<Activity> OPENED = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    /** Title id of the menu item; Resources.getText answers it with TITLE. */
    private static final int TITLE_ID = 0x7f3f0b01;
    private static final String TITLE = "批量编辑水印";
    private static final int JPEG_ID = 0x7f3f0b02;
    private static final long SAVE_TIMEOUT_MS = 20000;
    /** The off item (无) in the watermark series row. */
    private static final String NONE = "picture3d_editor_id_watermark_master_none";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Uri> queue = new ArrayList<>();
    private static boolean running;
    /** The first photo's choice: a style id, or none for 无. */
    private static String styleId;
    private static boolean noneChosen;
    private static int saved, skippedRemoval;
    private enum Phase { CHOOSING, APPLYING, READY_TO_SAVE, SAVE_REQUESTED, SAVE_CALL_FAILED, FAILED }
    private static final class PhotoJob {
        Phase phase = Phase.CHOOSING;
        Uri resultUri;
        Object editing, master, section;
        boolean saveQueued;
    }
    private static volatile WeakReference<Activity> current = new WeakReference<>(null);
    private static volatile PhotoJob currentJob;
    private static int unverified;

    private BatchWatermark() {}

    public static void installGallery(ClassLoader classLoader) {
        Symbols symbols = Symbols.get();
        Log.guard(TAG, "menu title", BatchWatermark::hookTitle);
        Log.guard(TAG, "more menu item", () -> hookMenu(classLoader));
        Log.guard(TAG, "batch editors", () -> hookEditor(classLoader));
        Log.guard(TAG, "style capture and reapply", () -> hookStyle(symbols));
    }

    // --- gallery picture watermark operator ---------------------------------------------------

    private static boolean removable(Context app, Uri source) throws Exception {
        Symbols symbols = Symbols.get();
        Object manager = symbols.field("Gallery.manager").get(app);
        Field broker = symbols.field("Gallery.broker");
        Method method = symbols.method("PictureWatermark.query");
        Constructor<?> constructor = method.getDeclaringClass().getDeclaredConstructor(broker.getType());
        Object operator = constructor.newInstance(broker.get(manager));
        android.os.Bundle request = new android.os.Bundle();
        request.putParcelable("src_uri", source);
        android.os.Bundle result = (android.os.Bundle) method.invoke(operator, request);
        return result.getBoolean("watermark_result");
    }

    // --- menu ---------------------------------------------------------------------------------

    private static void hookTitle() {
        XposedHelpers.findAndHookMethod(Resources.class, "getText", int.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                if ((Integer) param.args[0] == TITLE_ID) param.setResult(TITLE);
                if ((Integer) param.args[0] == JPEG_ID) param.setResult("转为JPEG");
            }
        });
    }

    /** BottomFloatingMenuBar.c(anchorId, fillItemList, onItemClick) opens the "更多" popup. */
    private static void hookMenu(ClassLoader classLoader) {
        Class<?> bar = XposedHelpers.findClass(MENU_BAR, classLoader);
        Class<?> function1 = XposedHelpers.findClass("kotlin.jvm.functions.Function1", classLoader);
        Class<?> function2 = XposedHelpers.findClass("kotlin.jvm.functions.Function2", classLoader);
        Object unit = XposedHelpers.getStaticObjectField(XposedHelpers.findClass("kotlin.Unit", classLoader), "INSTANCE");
        int hooked = 0;
        for (Method method : bar.getDeclaredMethods()) {
            Class<?>[] types = method.getParameterTypes();
            if (types.length != 3 || types[0] != int.class || types[1] != function1 || types[2] != function2) continue;
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    View view = (View) param.thisObject;
                    Object fill = param.args[1];
                    Object click = param.args[2];
                    List<Uri> heif = new ArrayList<>();
                    param.args[1] = Proxy.newProxyInstance(classLoader, new Class<?>[] {function1}, (proxy, m, args) -> {
                        if (!"invoke".equals(m.getName())) return objectMethod(proxy, m, args);
                        Object result = XposedHelpers.callMethod(fill, "invoke", args[0]);
                        List<Object> items = (List<Object>) args[0];
                        addItem(view.getContext(), items);
                        if (click != null && !items.isEmpty()) {
                            try {
                                addJpeg(view.getContext(), items, click, heif);
                            } catch (Throwable error) {
                                Log.e(TAG, "JPEG menu", error);
                            }
                        }
                        return result;
                    });
                    param.args[2] = click == null ? null : Proxy.newProxyInstance(classLoader, new Class<?>[] {function2}, (proxy, m, args) -> {
                        if (!"invoke".equals(m.getName())) return objectMethod(proxy, m, args);
                        if (titleOf(args[1]) == JPEG_ID) {
                            if (BatchJpeg.start(view.getContext(), heif)) {
                                Object owner = selection(click);
                                if (owner != null) XposedHelpers.callMethod(owner, "exitSelectionMode");
                            }
                            return unit;
                        }
                        if (titleOf(args[1]) != TITLE_ID) return XposedHelpers.callMethod(click, "invoke", args[0], args[1]);
                        choose(activity(view.getContext()), click);
                        return unit;
                    });
                }
            });
            hooked++;
        }
        if (hooked == 0) throw new IllegalStateException("no popup method on " + MENU_BAR);
    }

    private static Object objectMethod(Object proxy, Method method, Object[] args) {
        switch (method.getName()) {
            case "equals": return proxy == args[0];
            case "hashCode": return System.identityHashCode(proxy);
            default: return TAG;
        }
    }

    /** Only the multi-select "更多" list holds 调整日期与时间; the item goes right after it. */
    private static void addItem(Context context, List<Object> items) throws Throwable {
        int adjust = context.getResources().getIdentifier("base_adjust_sheet_title", "string", context.getPackageName());
        int at = -1;
        for (int i = 0; i < items.size(); i++) {
            int title = titleOf(items.get(i));
            if (title == TITLE_ID) return;
            if (title == adjust) at = i + 1;
        }
        if (at < 0) return;
        Constructor<?> item = items.get(0).getClass().getDeclaredConstructor(int.class, boolean.class, boolean.class, boolean.class);
        item.setAccessible(true);
        items.add(at, item.newInstance(TITLE_ID, false, true, true));
    }

    private static void addJpeg(Context context, List<Object> items, Object click, List<Uri> heif) throws Throwable {
        int pdf = context.getResources().getIdentifier("base_convert_photo_to_pdf_photopage", "string", context.getPackageName());
        int at = -1;
        boolean multi = false;
        for (int i = 0; i < items.size(); i++) {
            int title = titleOf(items.get(i));
            if (title == JPEG_ID) return;
            if (title == TITLE_ID) multi = true;
            if (pdf != 0 && title == pdf) at = i + 1;
        }
        if (at < 0 && !multi) return;
        Object owner = selection(click);
        if (owner == null) return;
        Object selected = XposedHelpers.callMethod(owner, "getSelectedItems");
        if (!(selected instanceof Collection)) return;
        List<Uri> images = new ArrayList<>();
        for (Object path : (Collection<?>) selected) {
            if (String.valueOf(path).contains("video")) continue;
            Uri uri = contentUri(path);
            if (uri != null) images.add(uri);
        }
        heif.clear();
        heif.addAll(BatchJpeg.filter(context.getContentResolver(), images));
        if (heif.isEmpty()) return;
        Constructor<?> item = items.get(0).getClass().getDeclaredConstructor(int.class, boolean.class, boolean.class, boolean.class);
        item.setAccessible(true);
        items.add(at < 0 ? items.size() : at, item.newInstance(JPEG_ID, false, true, true));
    }

    /** MenuListPopupItem(titleId, isRedDotVisible, isEnabled, dismissWithWindowAnimation): the int field. */
    private static int titleOf(Object item) {
        if (item == null) return 0;
        for (Field field : item.getClass().getDeclaredFields()) {
            if (field.getType() == int.class && !Modifier.isStatic(field.getModifiers())) {
                try {
                    field.setAccessible(true);
                    return field.getInt(item);
                } catch (IllegalAccessException error) {
                    return 0;
                }
            }
        }
        return 0;
    }

    private static Activity activity(Context context) {
        while (context instanceof ContextWrapper && !(context instanceof Activity)) context = ((ContextWrapper) context).getBaseContext();
        return context instanceof Activity ? (Activity) context : null;
    }

    private static void choose(Activity activity, Object click) {
        if (activity == null) return;
        if (running) {
            Toast.makeText(activity, "上一批水印还在处理", Toast.LENGTH_SHORT).show();
            return;
        }
        Object selection = selection(click);
        List<Uri> uris = selection == null ? new ArrayList<>() : imageUris(activity, XposedHelpers.callMethod(selection, "getSelectedItems"));
        if (uris.isEmpty()) {
            Toast.makeText(activity, "没有可编辑水印的照片", Toast.LENGTH_SHORT).show();
            return;
        }
        XposedHelpers.callMethod(selection, "exitSelectionMode");
        start(activity, uris);
    }

    /**
     * The selection (it has getSelectedItems) is held by what the click callback captured: the
     * fragment or BottomMenuHelper, possibly behind a WeakReference. Searched two levels deep.
     */
    private static Object selection(Object click) {
        Object found = findSelection(click, 0);
        if (found == null) {
            StringBuilder fields = new StringBuilder();
            for (Field field : click.getClass().getDeclaredFields()) fields.append(field.getType().getName()).append(' ');
            Log.i(TAG, "no selection in " + click.getClass().getName() + ": " + fields);
        }
        return found;
    }

    private static Object findSelection(Object holder, int depth) {
        if (holder == null || depth > 2) return null;
        if (holder instanceof WeakReference) return findSelection(((WeakReference<?>) holder).get(), depth);
        if (hasSelectedItems(holder)) return holder;
        if (holder.getClass().getName().startsWith("java.") || holder.getClass().getName().startsWith("android.")) return null;
        for (Class<?> cls = holder.getClass(); cls != null && cls != Object.class; cls = cls.getSuperclass()) {
            if (cls.getName().startsWith("android.") || cls.getName().startsWith("androidx.")) break;
            for (Field field : cls.getDeclaredFields()) {
                if (field.getType().isPrimitive() || Modifier.isStatic(field.getModifiers())) continue;
                try {
                    field.setAccessible(true);
                    Object found = findSelection(field.get(holder), depth + 1);
                    if (found != null) return found;
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static boolean hasSelectedItems(Object target) {
        for (Method method : target.getClass().getMethods()) {
            if ("getSelectedItems".equals(method.getName()) && method.getParameterTypes().length == 0) return true;
        }
        return false;
    }

    /**
     * A selected path (/local/item/image/<gallery id>) holds its loaded MediaObject in a
     * WeakReference; MediaObject's only no-argument Uri method gives the content uri. Videos and
     * paths without a loaded item are skipped.
     */
    private static List<Uri> imageUris(Context context, Object selected) {
        List<Uri> uris = new ArrayList<>();
        if (!(selected instanceof Collection)) return uris;
        for (Object path : (Collection<?>) selected) {
            String text = String.valueOf(path);
            if (text.contains("video")) continue;
            Uri uri = contentUri(path);
            Log.i(TAG, "selected " + text + " -> " + uri);
            if (uri != null && readable(context, uri)) uris.add(uri);
        }
        return uris;
    }

    /** The gallery can list items whose file is already gone; the editor cannot open those. */
    private static boolean readable(Context context, Uri uri) {
        try (android.os.ParcelFileDescriptor file = context.getContentResolver().openFileDescriptor(uri, "r")) {
            return file != null;
        } catch (Throwable error) {
            Log.i(TAG, "skipped, not readable: " + uri);
            return false;
        }
    }

    private static Uri contentUri(Object path) {
        for (Field field : path.getClass().getDeclaredFields()) {
            if (field.getType() != WeakReference.class) continue;
            try {
                field.setAccessible(true);
                Object item = ((WeakReference<?>) field.get(path)).get();
                if (item == null) continue;
                for (Class<?> cls = item.getClass(); cls != null; cls = cls.getSuperclass()) {
                    if (!cls.getName().endsWith(".MediaObject")) continue;
                    for (Method method : cls.getDeclaredMethods()) {
                        if (method.getReturnType() == Uri.class && method.getParameterTypes().length == 0) {
                            method.setAccessible(true);
                            return (Uri) method.invoke(item);
                        }
                    }
                }
            } catch (Throwable error) {
                Log.e(TAG, "content uri of " + path + " failed", error);
            }
        }
        return null;
    }

    // --- the editor chain ---------------------------------------------------------------------

    private static void start(Activity from, List<Uri> uris) {
        queue.clear();
        queue.addAll(uris);
        running = true;
        styleId = null;
        noneChosen = false;
        saved = skippedRemoval = 0;
        unverified = 0;
        open(from, 0);
    }

    private static boolean interactive(int step) {
        return step == 0;
    }

    private static void open(Context from, int step) {
        Intent intent = new Intent(Intent.ACTION_EDIT)
            .setDataAndType(queue.get(step), "image/*")
            .setClassName(from.getPackageName(), EDITOR)
            .putExtra(EXTRA_STEP, step);
        if (interactive(step)) {
            from.startActivity(intent);
            return;
        }
        try {
            android.app.ActivityOptions options = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(display(from));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            from.startActivity(intent, options.toBundle());
        } catch (Throwable error) {
            Log.e(TAG, "editor did not open on the hidden display", error);
            running = false;
            releaseDisplay();
            post(from, notification(from).setContentText("批量编辑水印中断：" + saved + " / " + queue.size() + " 张已完成").setAutoCancel(true));
        }
    }

    /**
     * system_server: a virtual display owned by an app takes only activities declared embeddable,
     * and the photo editor is not. The gallery may put its own editor on its own batch display.
     */
    public static void installSystem(ClassLoader classLoader) {
        Log.guard(TAG, "editor on the batch display", () -> XposedHelpers.findAndHookMethod(
            "com.android.server.wm.ActivityTaskSupervisor", classLoader, "isCallerAllowedToLaunchOnDisplay",
            int.class, int.class, int.class, android.content.pm.ActivityInfo.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(param.getResult())) return;
                    android.content.pm.ActivityInfo info = (android.content.pm.ActivityInfo) param.args[3];
                    int callingUid = (Integer) param.args[1];
                    if (info == null || !EDITOR.equals(info.name) || info.applicationInfo == null || info.applicationInfo.uid != callingUid) return;
                    Object displays = XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.hardware.display.DisplayManagerGlobal", null), "getInstance");
                    Object display = XposedHelpers.callMethod(displays, "getDisplayInfo", param.args[2]);
                    if (display != null && DISPLAY_NAME.equals(XposedHelpers.getObjectField(display, "name"))
                            && XposedHelpers.getIntField(display, "ownerUid") == callingUid) {
                        param.setResult(Boolean.TRUE);
                    }
                }
            }));
    }

    // --- the hidden display and the progress notification ---------------------------------

    private static android.hardware.display.VirtualDisplay display;
    private static android.media.ImageReader frames;
    private static android.os.HandlerThread frameThread;
    private static final String DISPLAY_NAME = "jiege-batch-watermark";
    private static final String CHANNEL = "jiege_batch_watermark";
    private static final int NOTIFICATION = 0x6a1e;
    /** The main blue of the gallery icon. */
    private static final int GALLERY_BLUE = 0xFF318CFA;

    /** A private display the size of the screen; its frames are read and dropped. */
    private static int display(Context context) {
        if (display == null) {
            android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            frames = android.media.ImageReader.newInstance(metrics.widthPixels, metrics.heightPixels, android.graphics.PixelFormat.RGBA_8888, 2);
            frameThread = new android.os.HandlerThread("jiege-batch-frames");
            frameThread.start();
            frames.setOnImageAvailableListener(reader -> {
                android.media.Image image = reader.acquireLatestImage();
                if (image != null) image.close();
            }, new Handler(frameThread.getLooper()));
            android.hardware.display.DisplayManager manager = context.getSystemService(android.hardware.display.DisplayManager.class);
            display = manager.createVirtualDisplay(DISPLAY_NAME, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi,
                frames.getSurface(), android.hardware.display.DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
        }
        return display.getDisplay().getDisplayId();
    }

    private static void releaseDisplay() {
        if (display != null) display.release();
        if (frames != null) frames.close();
        display = null;
        frames = null;
        if (frameThread != null) frameThread.quitSafely();
        frameThread = null;
    }

    /**
     * A live update (ProgressStyle, promoted ongoing; the live card shows no other bar), posted as
     * each photo is done: the finished part in the gallery icon's blue, no tracker icon, and the status
     * bar chip count the finished photos.
     */
    private static void notifyProgress(Context context, int done) {
        done += skippedRemoval;
        int total = queue.size() + skippedRemoval;
        android.graphics.Bitmap none = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888);
        post(context, notification(context)
            .setStyle(new android.app.Notification.ProgressStyle()
                .setStyledByProgress(false)
                .setProgressTrackerIcon(android.graphics.drawable.Icon.createWithBitmap(none))
                .setProgressSegments(segments(done, total))
                .setProgress(done))
            .setContentText("已完成 " + done + " 张，共 " + total + " 张")
            .setShortCriticalText(done + "/" + total)
            .setRequestPromotedOngoing(true)
            .setOngoing(true));
    }

    /** The finished photos in the gallery blue, the rest in the system's default track colour. */
    private static List<android.app.Notification.ProgressStyle.Segment> segments(int done, int total) {
        List<android.app.Notification.ProgressStyle.Segment> segments = new ArrayList<>();
        if (done > 0) segments.add(new android.app.Notification.ProgressStyle.Segment(done).setColor(GALLERY_BLUE));
        if (done < total) segments.add(new android.app.Notification.ProgressStyle.Segment(total - done));
        return segments;
    }

    private static void notifyDone(Context context) {
        int skipped = queue.size() - saved - unverified;
        String message = "已保存 " + saved + " 张";
        if (skippedRemoval > 0) message += "，跳过 " + skippedRemoval + " 张";
        if (unverified > 0) message += "，" + unverified + " 张保存结果未确认";
        if (skipped > 0) message += "，" + skipped + " 张未完成";
        post(context, notification(context).setContentText(message).setAutoCancel(true));
    }

    private static android.app.Notification.Builder notification(Context context) {
        android.app.NotificationManager manager = context.getSystemService(android.app.NotificationManager.class);
        if (manager.getNotificationChannel(CHANNEL) == null) {
            manager.createNotificationChannel(new android.app.NotificationChannel(CHANNEL, TITLE, android.app.NotificationManager.IMPORTANCE_LOW));
        }
        return new android.app.Notification.Builder(context, CHANNEL)
            .setSmallIcon(context.getApplicationInfo().icon)
            .setContentTitle(TITLE)
            .setColor(GALLERY_BLUE)
            .setOnlyAlertOnce(true);
    }

    private static void post(Context context, android.app.Notification.Builder builder) {
        try {
            context.getSystemService(android.app.NotificationManager.class).notify(NOTIFICATION, builder.build());
        } catch (Throwable error) {
            Log.e(TAG, "progress notification failed", error);
        }
    }

    private static int step(Activity activity) {
        Intent intent = activity.getIntent();
        return intent == null || !running ? -1 : intent.getIntExtra(EXTRA_STEP, -1);
    }

    private static void hookEditor(ClassLoader classLoader) {
        Class<?> editor = XposedHelpers.findClass(EDITOR, classLoader);
        XposedBridge.hookAllConstructors(Symbols.get().field("Editor.bus").getDeclaringClass(), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (currentJob != null && currentJob.editing == null && current.get() != null)
                    currentJob.editing = param.thisObject;
            }
        });
        XposedHelpers.findAndHookMethod(editor, "onCreate", android.os.Bundle.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Activity activity = (Activity) param.thisObject;
                if (step(activity) >= 0) {
                    current = new WeakReference<>(activity);
                    currentJob = new PhotoJob();
                }
            }
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Activity activity = (Activity) param.thisObject;
                int step = step(activity);
                if (step < 0) return;
                View decor = activity.getWindow().getDecorView();
                decor.getViewTreeObserver().addOnPreDrawListener(() -> {
                    keepWatermarkOnly(activity);
                    PhotoJob job = currentJob;
                    if (job != null && job.phase == Phase.READY_TO_SAVE) {
                        View save = activity.findViewById(id(activity, "photoeditor_action_confirm"));
                        if (save != null && save.isEnabled() && save.isShown() && !job.saveQueued) {
                            job.saveQueued = true;
                            MAIN.post(() -> requestSave(activity, job));
                        }
                    }
                    return true;
                });
                if (interactive(step)) return;
                PhotoJob job = currentJob;
                MAIN.postDelayed(() -> expirePreflight(activity, job), job, SAVE_TIMEOUT_MS);
            }
        });
        XposedHelpers.findAndHookMethod(editor, "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Activity activity = (Activity) param.thisObject;
                if (step(activity) < 0 || activity != current.get()) return;
                if (!OPENED.add(activity)) return;
                watermarkOnly(activity, 0);
            }
        });
        // A successful first edit is the user’s confirmation of the batch.
        XposedHelpers.findAndHookMethod(Activity.class, "setResult", int.class, Intent.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject != current.get() || currentJob == null || param.hasThrowable()) return;
                Intent result = (Intent) param.args[1];
                currentJob.resultUri = ((Integer) param.args[0] == Activity.RESULT_OK && result != null)
                        ? result.getData() : null;
                if (currentJob.resultUri != null) currentJob.phase = Phase.SAVE_REQUESTED;
            }
        });
        XposedHelpers.findAndHookMethod(Activity.class, "setResult", int.class, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (param.thisObject == current.get() && currentJob != null && !param.hasThrowable()) {
                    currentJob.resultUri = null; // A result without an output address is not a receipt.
                }
            }
        });
        // After saving, the editor opens the photo page; from the hidden display it would bring the
        // gallery to the front. Editors of the batch open only the next editor.
        XposedHelpers.findAndHookMethod(Activity.class, "startActivityForResult", Intent.class, int.class, android.os.Bundle.class, new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Activity activity = (Activity) param.thisObject;
                Intent target = (Intent) param.args[0];
                if (!editor.isInstance(activity) || activity.getIntent() == null || activity.getIntent().getIntExtra(EXTRA_STEP, 0) <= 0) return;
                if (target != null && target.getComponent() != null && EDITOR.equals(target.getComponent().getClassName())) return;
                Log.i(TAG, "batch editor kept from opening " + target);
                param.setResult(null);
            }
        });
        // Keep one background activity and retire its fragment (including its ViewModelStore) per photo.
        XposedHelpers.findAndHookMethod(editor, "finish", new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) {
                Activity activity = (Activity) param.thisObject;
                int index = step(activity);
                if (activity != current.get() || index <= 0 || index + 1 >= queue.size()) return;
                param.setResult(null);
                PhotoJob job = currentJob;
                if (job == null) return;
                currentJob = null;
                MAIN.removeCallbacksAndMessages(job);
                record(activity, job, index);
                MAIN.post(() -> advance(activity, index + 1));
            }
        });
        XposedHelpers.findAndHookMethod(Activity.class, "onDestroy", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Activity activity = (Activity) param.thisObject;
                if (activity != current.get() || !activity.isFinishing()) return;
                PhotoJob job = currentJob;
                current = new WeakReference<>(null);
                currentJob = null;
                int step = step(activity);
                if (job != null) MAIN.removeCallbacksAndMessages(job);
                if (step < 0 || job == null) return;
                if (interactive(step) && (job.resultUri == null || (styleId == null && !noneChosen))) {
                    Log.i(TAG, "batch left at the first photo, style " + styleId);
                    running = false;
                    queue.clear();
                    releaseDisplay();
                    return;
                }
                record(activity, job, step);
                Context app = activity.getApplicationContext();
                MAIN.post(() -> next(app, step + 1));
            }
        });
    }

    /** Editors whose watermark panel is open. */
    private static final java.util.Set<Activity> PANEL = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    /**
     * Before every frame: the menu bar stays hidden, and until the watermark panel is open the
     * secondary panel (the editor starts on 裁剪旋转) is hidden too, so neither is ever drawn.
     */
    private static void keepWatermarkOnly(Activity activity) {
        View bar = activity.findViewById(id(activity, MENU_BAR_VIEW));
        if (bar != null && bar.getVisibility() != View.INVISIBLE) bar.setVisibility(View.INVISIBLE);
        View panel = activity.findViewById(id(activity, SECONDARY_PANEL));
        int wanted = PANEL.contains(activity) ? View.VISIBLE : View.INVISIBLE;
        if (panel != null && panel.getVisibility() != wanted) panel.setVisibility(wanted);
    }

    /** Select the watermark strategy once the gallery has populated the menu. */
    private static void watermarkOnly(Activity activity, int attempt) {
        if (activity != current.get() || activity.isFinishing()) return;
        View none = activity.findViewById(id(activity, NONE));
        if (none != null && none.getWidth() > 0) {
            PANEL.add(activity);
            keepWatermarkOnly(activity);
            return;
        }
        if (attempt >= 100) {
            Log.i(TAG, "watermark panel did not open");
            PANEL.add(activity);
            keepWatermarkOnly(activity);
            return;
        }
        View menu = activity.findViewById(id(activity, WATERMARK_MENU));
        if (menu != null && menu.getWidth() > 0 && currentJob != null && currentJob.editing != null && attempt % 3 == 0) {
            try {
                send(currentJob, "MenuVM/SelectMenu", menu.getId());
            } catch (Exception e) {
                Log.e(TAG, "Cannot select watermark tool", e);
                return;
            }
        }
        MAIN.postDelayed(() -> watermarkOnly(activity, attempt + 1), currentJob, 100);
    }

    private static void send(PhotoJob job, String command, Object event) throws Exception {
        Symbols symbols = Symbols.get();
        Object bus = symbols.field("Editor.bus").get(job.editing);
        symbols.method("Editor.send").invoke(null, bus, command, new Object[]{event});
    }
    private static void record(Activity activity, PhotoJob job, int index) {
        if (job.phase == Phase.SAVE_REQUESTED || job.phase == Phase.SAVE_CALL_FAILED) {
            if (confirmedOutput(activity.getApplicationContext(), queue.get(index), job.resultUri)) saved++;
            else unverified++;
        }
        if (index + 1 < queue.size()) notifyProgress(activity, index + 1);
    }

    private static void advance(Activity activity, int index) {
        try {
            Object manager = XposedHelpers.callMethod(activity, "getSupportFragmentManager");
            Object fragment = XposedHelpers.callMethod(manager, "findFragmentById", id(activity, "base_fragment_container"));
            Object transaction = XposedHelpers.callMethod(manager, "beginTransaction");
            XposedHelpers.callMethod(transaction, "remove", fragment);
            XposedHelpers.callMethod(transaction, "commitNow");
            PANEL.remove(activity);
            activity.setIntent(new Intent(Intent.ACTION_EDIT).setDataAndType(queue.get(index), "image/*")
                    .setClassName(activity.getPackageName(), EDITOR).putExtra(EXTRA_STEP, index));
            PhotoJob job = new PhotoJob();
            currentJob = job;
            Object page = fragment.getClass().getDeclaredConstructor().newInstance();
            XposedHelpers.callMethod(page, "setArguments", activity.getIntent().getExtras());
            Object add = XposedHelpers.callMethod(manager, "beginTransaction");
            XposedHelpers.callMethod(add, "add", id(activity, "base_fragment_container"), page, page.getClass().getName());
            XposedHelpers.callMethod(add, "commitNow");
            MAIN.postDelayed(() -> expirePreflight(activity, job), job, SAVE_TIMEOUT_MS);
            watermarkOnly(activity, 0);
        } catch (Throwable error) {
            Log.e(TAG, "Cannot open next photo", error);
            currentJob = null;
            current = new WeakReference<>(null);
            activity.finish();
            complete(activity.getApplicationContext());
        }
    }

    private static void next(Context app, int step) {
        if (step >= queue.size()) {
            complete(app);
        } else if (noneChosen && step == 1) {
            new Thread(() -> {
                List<Uri> eligible = new ArrayList<>();
                for (int i = step; i < queue.size(); i++) {
                    try {
                        Uri source = queue.get(i);
                        if (removable(app, source)) eligible.add(source);
                    } catch (Exception error) {
                        Log.e(TAG, "Cannot read watermark", error);
                    }
                }
                MAIN.post(() -> {
                    skippedRemoval = queue.size() - step - eligible.size();
                    queue.subList(step, queue.size()).clear();
                    queue.addAll(eligible);
                    if (eligible.isEmpty()) complete(app);
                    else open(app, step);
                });
            }, "WatermarkQuery").start();
        } else open(app, step);
    }

    private static void complete(Context app) {
        notifyDone(app);
        queue.clear();
        running = false;
        releaseDisplay();
    }

    /** Deadline for finding and applying the edit, not for the host's save operation. */
    private static void expirePreflight(Activity activity, PhotoJob job) {
        if (current.get() != activity || currentJob != job || activity.isFinishing()
                || job.phase == Phase.SAVE_REQUESTED || job.phase == Phase.SAVE_CALL_FAILED) return;
        Log.i(TAG, "batch editor did not request save before the preflight deadline");
        activity.finish();
    }

    /** Slow or unacknowledged saves stay in the same editor until the host actually finishes. */
    private static void reportSaveWait(Activity activity, PhotoJob job) {
        if (!active(activity, job, Phase.SAVE_REQUESTED)) return;
        int index = step(activity);
        if (index < 0) return;
        post(activity, notification(activity)
                .setContentText("第 " + (index + 1) + " / " + queue.size() + " 张保存结果未确认，等待相册完成")
                .setOngoing(true));
    }

    private static Uri normalizedOutputUri(Uri uri) {
        return uri.normalizeScheme().buildUpon().clearQuery().fragment(null).build();
    }

    /** Readability alone cannot prove that an existing file was replaced in place. */
    private static boolean confirmedOutput(Context context, Uri source, Uri output) {
        if (source == null || output == null || !"content".equals(source.getScheme())
                || !"content".equals(output.getScheme())) return false;
        if (normalizedOutputUri(source).equals(normalizedOutputUri(output))) return false;
        try {
            android.content.ContentResolver resolver = context.getContentResolver();
            Uri canonicalSource = resolver.canonicalize(source);
            Uri canonicalOutput = resolver.canonicalize(output);
            boolean comparable = canonicalSource != null && canonicalOutput != null
                    && java.util.Objects.equals(canonicalSource.getAuthority(), canonicalOutput.getAuthority());
            if (comparable && normalizedOutputUri(canonicalSource).equals(normalizedOutputUri(canonicalOutput))) {
                return false;
            }
            if ("media".equals(source.getAuthority()) && "media".equals(output.getAuthority())) {
                // Same MediaStore row through a collection/volume alias is not new output either.
                long fromId = android.content.ContentUris.parseId(source);
                long toId = android.content.ContentUris.parseId(output);
                if (fromId < 0 || toId < 0 || fromId == toId) return false;
            } else if (!comparable) {
                // No stable shared identity scheme for these providers: keep unconfirmed.
                return false;
            }
            return readable(context, output);
        } catch (RuntimeException noStableIdentity) {
            return false;
        }
    }

    private static int id(Activity activity, String name) {
        return activity.getResources().getIdentifier(name, "id", activity.getPackageName());
    }

    // --- style --------------------------------------------------------------------------------

    private static void hookStyle(Symbols symbols) {
        Class<?> master = symbols.method("MasterVM.onImagePack").getDeclaringClass();
        XposedBridge.hookAllConstructors(master, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                PhotoJob job = currentJob;
                if (job != null && param.args.length == 1 && param.args[0] == job.editing) job.master = param.thisObject;
            }
        });
        XposedBridge.hookMethod(symbols.method("MasterVM.remove"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Activity activity = current.get();
                if (!param.hasThrowable() && param.args[0] == null && activity != null
                        && interactive(step(activity)) && currentJob != null && currentJob.master == param.thisObject) {
                    noneChosen = true;
                    styleId = null;
                }
            }
        });
        Method applyStyle = symbols.method("MasterVM.applyStyle");
        Method selectStyle = symbols.method("MasterSection.selectStyle");
        XposedBridge.hookAllConstructors(selectStyle.getDeclaringClass(), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                PhotoJob job = currentJob;
                if (job != null && current.get() != null) job.section = param.thisObject;
            }
        });
        XposedBridge.hookMethod(applyStyle, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Activity activity = current.get();
                PhotoJob job = currentJob;
                if (activity == null || job == null || job.master != param.args[0]) return;
                if (interactive(step(activity)) && !param.hasThrowable()) {
                    styleId = (String) param.args[1];
                    noneChosen = false;
                }
                // Only the selection callback completes this request. Image restore also calls applyStyle.
                if (job.phase == Phase.APPLYING && !noneChosen && Integer.valueOf(34).equals(param.args[5])
                        && styleId.equals(param.args[1])) {
                    Throwable error = param.getThrowable();
                    MAIN.post(() -> {
                        if (!active(activity, job, Phase.APPLYING)) return;
                        if (error != null) rejectStyle(activity, job, error);
                        else onStyleCommandReturned(activity, job);
                    });
                }
            }
        });
        XposedBridge.hookMethod(symbols.method("MasterVM.onImagePack"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                Activity activity = current.get();
                PhotoJob job = currentJob;
                if (param.hasThrowable() || activity == null || job == null) return;
                Object vm = param.thisObject;
                MAIN.post(() -> {
                    if (!active(activity, job, Phase.CHOOSING) || job.master != vm) return;
                    int index = step(activity);
                    if (index < 0 || interactive(index)) return;
                    job.phase = Phase.APPLYING;
                    try {
                        if (noneChosen) {
                            symbols.method("MasterVM.remove").invoke(vm, new Object[]{null});
                            onStyleCommandReturned(activity, job);
                        } else {
                            selectStyle.invoke(job.section, styleId, null);
                        }
                    } catch (Throwable error) {
                        rejectStyle(activity, job, error);
                    }
                });
            }
        });
    }

    private static boolean active(Activity activity, PhotoJob job, Phase phase) {
        return activity == current.get() && job == currentJob && !activity.isFinishing()
                && job.phase == phase;
    }

    private static void rejectStyle(Activity activity, PhotoJob job, Throwable error) {
        if (!active(activity, job, Phase.APPLYING)) return;
        Log.e(TAG, "batch style failed", error);
        job.phase = Phase.FAILED;
        MAIN.post(() -> { if (active(activity, job, Phase.FAILED)) activity.finish(); });
    }

    /** Remove a watermark before attempting to save; a missing/failed command never starts saving. */
    private static void onStyleCommandReturned(Activity activity, PhotoJob job) {
        if (!active(activity, job, Phase.APPLYING)) return;
        job.phase = Phase.READY_TO_SAVE;
        job.saveQueued = true;
        MAIN.post(() -> requestSave(activity, job));
    }

    /** Wait for the host's enabled control, without starting a second independent deadline. */
    private static void requestSave(Activity activity, PhotoJob job) {
        if (!active(activity, job, Phase.READY_TO_SAVE)) return;
        job.saveQueued = false;
        View save = activity.findViewById(id(activity, "photoeditor_action_confirm"));
        if (save != null && save.isEnabled() && save.isShown()) {
            try {
                Object event = Symbols.get().cls("Operating.event").getConstructor(int.class)
                        .newInstance(id(activity, "editor_id_text_action_save"));
                job.phase = Phase.SAVE_REQUESTED;
                MAIN.postDelayed(() -> reportSaveWait(activity, job), job, SAVE_TIMEOUT_MS);
                send(job, "OperatingVM/Action", event);
            } catch (Throwable error) {
                Log.e(TAG, "host save command failed", error);
                if (active(activity, job, Phase.SAVE_REQUESTED) && job.resultUri == null) {
                    // The editor may have started asynchronous work before throwing. Do not close or retry.
                    job.phase = Phase.SAVE_CALL_FAILED;
                    post(activity, notification(activity).setContentText("保存调用失败，等待相册退出编辑")
                            .setOngoing(true));
                } else if (active(activity, job, Phase.READY_TO_SAVE)) {
                    job.phase = Phase.APPLYING;
                    rejectStyle(activity, job, error);
                }
                return;
            }
        }
    }
}
