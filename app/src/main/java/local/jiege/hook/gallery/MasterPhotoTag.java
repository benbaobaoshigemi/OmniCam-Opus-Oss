package local.jiege.hook.gallery;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.view.View;
import android.widget.LinearLayout;

import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import local.jiege.hook.common.Log;
import local.jiege.hook.mastercolor.PhotoPreset;

/** Add a native, icon-free PhotoTagView to the group bound to this gallery item. */
public final class MasterPhotoTag {
    private static final String TAG = "MasterPhotoTag";
    private static final String PAGE = "com.oplus.gallery.photo_page.";
    private static final String LOCAL = "/local/item/image/";
    private static final Executor IO = Executors.newSingleThreadExecutor();

    private static final Set<ClassLoader> INSTALLED = Collections.newSetFromMap(new WeakHashMap<>());
    private static final MediaTagBindings<LinearLayout, View> BINDINGS = new MediaTagBindings<>();

    public static synchronized void install(ClassLoader loader) {
        if (INSTALLED.contains(loader)) return;
        Log.guard(TAG, "photo tags", () -> {
            Class<?> section = loader.loadClass(PAGE + "ui.section.details.PhotoDetailsInfoSection");
            Class<?> group = loader.loadClass(PAGE + "widget.infotag.PhotoTagGroup");
            Class<?> tag = loader.loadClass(PAGE + "widget.infotag.PhotoTagView");
            Class<?> content = loader.loadClass(tag.getName() + "$b");
            Constructor<?> ctor = tag.getConstructor(Context.class);
            Method setContent = tag.getMethod("setContent", content);
            Method bind = section.getDeclaredMethod("a0", group, String.class, String.class);
            XposedBridge.hookMethod(bind, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) throws Throwable {
                    LinearLayout tags = (LinearLayout) p.args[0];
                    String item = (String) p.args[2];
                    if (tags != null) bindTag(tags, item, loader, content, ctor, setContent);
                }
            });
            INSTALLED.add(loader);
        });
    }

    private static void bindTag(LinearLayout group, String item, ClassLoader loader, Class<?> content,
                                Constructor<?> ctor, Method setContent) throws Exception {
        MediaTagBindings.Binding<View> held = BINDINGS.current(group);
        View chip = held == null ? null : held.widget().get();
        if (chip != null && chip.getParent() != group) chip = null;

        View master = null;
        if (item != null && item.startsWith(LOCAL)) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != chip && "大师".contentEquals(String.valueOf(child.getContentDescription()))) {
                    master = child;
                    break;
                }
            }
        }
        if (master == null) {
            BINDINGS.remove(group);
            if (chip != null) group.removeView(chip);
            return;
        }
        if (chip != null && held.item().equals(item)) return;

        Context parentContext = group.getContext();
        if (chip == null) chip = (View) ctor.newInstance(parentContext);
        if (chip.getParent() == group) group.removeView(chip);
        chip.setVisibility(View.GONE);
        chip.setOnClickListener(null);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-2, master.getLayoutParams().height);
        layout.setMarginStart(Math.round(8 * group.getResources().getDisplayMetrics().density));
        // Item identity belongs to the native model even before its metadata is ready.
        setContent.invoke(chip, contentFor(loader, content, item, ""));
        group.addView(chip, group.indexOfChild(master) + 1, layout);
        MediaTagBindings.Binding<View> binding = BINDINGS.bind(group, item, chip);
        WeakReference<LinearLayout> owner = new WeakReference<>(group);
        Context app = parentContext.getApplicationContext();
        IO.execute(() -> {
            try {
                PhotoPreset preset = load(app, item.substring(LOCAL.length()));
                View pending = binding.widget().get();
                if (preset == null || pending == null) return;
                pending.post(() -> Log.guard(TAG, "show engine", () -> {
                    LinearLayout current = owner.get();
                    if (current == null || pending.getParent() != current
                            || !BINDINGS.accepts(current, binding, pending)) return;
                    setContent.invoke(pending, contentFor(loader, content, item, preset.label()));
                    pending.setOnClickListener(v -> {
                        if (BINDINGS.accepts(current, binding, pending))
                            app.getSystemService(ClipboardManager.class)
                                    .setPrimaryClip(ClipData.newPlainText(preset.label(), preset.settings()));
                    });
                    pending.setVisibility(View.VISIBLE);
                }));
            } catch (Exception error) {
                Log.e(TAG, "read capture settings", error);
                View pending = binding.widget().get();
                if (pending != null) pending.post(() -> {
                    LinearLayout current = owner.get();
                    if (current != null && BINDINGS.accepts(current, binding, pending)) {
                        BINDINGS.remove(current);
                        if (pending.getParent() == current) current.removeView(pending);
                    }
                });
            }
        });
    }

    private static Object contentFor(ClassLoader loader, Class<?> content, String item, String title) {
        return Proxy.newProxyInstance(loader, new Class<?>[]{content}, new TagContent(item, title));
    }

    private record TagContent(String item, String title) implements java.lang.reflect.InvocationHandler {
        @Override public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "equals" -> args[0] != null && Proxy.isProxyClass(args[0].getClass())
                        && Proxy.getInvocationHandler(args[0]) instanceof TagContent other && item.equals(other.item);
                case "hashCode" -> item.hashCode();
                case "toString", "getContentDescription", "a" -> title;
                default -> null;
            };
        }
    }

    private static PhotoPreset load(Context context, String id) throws Exception {
        // The local gallery ID differs from MediaStore's _id.
        File database = context.getDatabasePath("gallery.db");
        String path;
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(database.getPath(), null,
                     SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
             Cursor row = db.rawQuery("SELECT _data FROM local_media WHERE _id=?", new String[]{id})) {
            if (!row.moveToFirst()) return null;
            path = row.getString(0);
        }
        return path == null ? null : PhotoPreset.read(new File(path));
    }
}
