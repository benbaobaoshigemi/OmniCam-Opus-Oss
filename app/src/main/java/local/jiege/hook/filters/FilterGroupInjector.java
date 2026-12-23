package local.jiege.hook.filters;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.lang.ref.WeakReference;
import java.util.Map;
import local.jiege.catalog.MasterLookCatalog;
import local.jiege.hook.common.Settings;
import local.jiege.hook.mastercolor.MasterColor;
import local.jiege.hook.masterfilter.MasterLookPager;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.util.HashMap;
import java.util.List;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Symbols;

/**
 * Puts each scope's enabled catalog entries into that scope's filter groups, in both filter group
 * managers: the SDK one (names as "R.string.<name>") and the app one (names as resource IDs).
 * HEAD entries go right after 标准, TAIL entries at the end, each in catalog order. Groups other
 * than a scope's own are never touched. The night group takes back-camera filters only. With the
 * normal scope following the master list (NormalMasterMirror) the photo and portrait groups are
 * ordered like the Pro group once that is laid out.
 *
 * Master scope: every catalog entry is added, switched-off ones included, and the Pro group is
 * then ordered by MasterLayout (hidden filters at the end). The filter strip leaves the hidden
 * tail out (hookStrip), so presets bound to a hidden filter keep working.
 */
public final class FilterGroupInjector {
    private static final String TAG = "FilterGroups";
    private static final String SDK = "com.oplus.ocs.camera.ipusdk.processunit.filter.list.FilterGroupManager";
    private static final String APP = "com.oplus.camera.filter.FilterGroupManager";
    private static final String CAMERA = "com.oplus.camera";
    private static final String NIGHT_GROUP = "sNightFilterGroup";
    private static final String CAMERA_ACTIVITY = "com.oplus.camera.Camera";

    /** Hidden filters at the end of the Pro group, as last laid out; read by the strip hook. */
    private static volatile List<String> masterHidden = java.util.Collections.emptyList();

    private FilterGroupInjector() {}

    /** Number of hidden filters at the end of the Pro group, as last laid out. */
    static int masterHiddenCount() {
        return masterHidden.size();
    }

    /**
     * Visible filter types of the app's Pro group (with the hidden tail left out, same as
     * FilterPresenter.typesFor in master mode), or null before the group is populated.
     */
    @SuppressWarnings("unchecked")
    public static List<String> masterTypes(ClassLoader classLoader) {
        Object group = proGroup(classLoader);
        if (group == null) return null;
        List<String> back = (List<String>) XposedHelpers.getObjectField(group, "mBackTypeList");
        if (back == null || back.isEmpty()) return null;
        List<String> hidden = masterHidden;
        int visible = back.size() - hidden.size();
        if (!hidden.isEmpty() && visible >= 1 && back.subList(visible, back.size()).equals(hidden)) {
            return new java.util.ArrayList<>(back.subList(0, visible));
        }
        return new java.util.ArrayList<>(back);
    }

    /**
     * Filter name resource IDs of the app's Pro group (including the hidden tail, matching what
     * hookPresetMatch expects), or null before the group is populated.
     */
    @SuppressWarnings("unchecked")
    public static List<Integer> masterNameIds(ClassLoader classLoader) {
        Object group = proGroup(classLoader);
        if (group == null) return null;
        List<Integer> names = (List<Integer>) XposedHelpers.getObjectField(group, "mBackNameIdList");
        if (names == null || names.isEmpty()) return null;
        return new java.util.ArrayList<>(names);
    }

    private static Object proGroup(ClassLoader classLoader) {
        try {
            return XposedHelpers.getStaticObjectField(XposedHelpers.findClass(APP, classLoader), "sProFilterGroup");
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static void installCamera(ClassLoader classLoader) {
        try {
            Class<?> sdk = XposedHelpers.findClass(SDK, classLoader);
            XposedBridge.hookAllMethods(sdk, "init", new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) { injectAll(sdk, null, classLoader); }
            });
        } catch (Throwable error) {
            Log.e(TAG, "SDK filter group hook failed", error);
        }
        try {
            Class<?> app = XposedHelpers.findClass(APP, classLoader);
            XposedHelpers.findAndHookMethod(app, "initFromIpu", Context.class, HashMap.class, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) { injectAll(app, (Context) param.args[0], classLoader); }
            });
        } catch (Throwable error) {
            Log.e(TAG, "app filter group hook failed", error);
        }
        hookStyleSwitchCount();
        Log.guard(TAG, "master filter index", FilterGroupInjector::hookMasterIndex);
        hookStrip();
        hookPresetMatch(classLoader);
        hookReload(classLoader);
    }

    /**
     * FilterPresenter.styleCount() is the effect-style switch count. With filters added to the
     * groups it must follow the displayed style list (FilterPresenter.types()) instead of the
     * stock count.
     */
    private static void hookStyleSwitchCount() {
        try {
            final Symbols symbols = Symbols.get();
            XposedBridge.hookMethod(symbols.method("FilterPresenter.styleCount"), new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                    List<?> styles = (List<?>) symbols.call("FilterPresenter.types", x.thisObject);
                    int presets = CameraFilterPresets.visibleCount();
                    boolean master = FilterScope.ofMode(symbols.get("FeaturePresenter.modeName", x.thisObject)) == FilterScope.MASTER;
                    // Master: the preset list's shown part (custom presets, 标准 and visible filters).
                    x.setResult(master && presets > 0 ? presets : styles.size());
                }
            });
        } catch (Throwable t) { XposedBridge.log(TAG + ": style switch count hook failed " + t); }
    }

    /** Install the desired filter catalogue into both host groups; undo list mutations on failure. */
    @SuppressWarnings("unchecked")
    private static void replaceEngine(ClassLoader loader, android.app.Activity activity,
            local.jiege.catalog.MasterLookCatalog candidate, FilterCore.ProposedCatalog proposed) {
        FilterCore catalog = proposed.byScope().get(FilterScope.MASTER);
        Object[] groups = new Object[2];
        String[] owners = {SDK, APP};
        java.util.IdentityHashMap<List<Object>, List<Object>> previous = new java.util.IdentityHashMap<>();
        for (int i = 0; i < owners.length; ++i) {
            Object group = XposedHelpers.getStaticObjectField(XposedHelpers.findClass(owners[i], loader), "sProFilterGroup");
            if (group == null) throw new IllegalStateException("Filter group not initialized: " + owners[i]);
            groups[i] = group;
            for (String name : new String[]{"mBackTypeList", "mBackNameIdList", "mFrontTypeList", "mFrontNameIdList"}) {
                List<Object> list = (List<Object>) XposedHelpers.getObjectField(group, name);
                previous.computeIfAbsent(list, java.util.ArrayList::new);
            }
        }
        List<String> previousHidden = masterHidden;
        try {
            for (int i = 0; i < groups.length; ++i) {
                Object group = groups[i];
                for (String side : new String[]{"mBack", "mFront"}) {
                    List<String> types = (List<String>) XposedHelpers.getObjectField(group, side + "TypeList");
                    List<?> names = (List<?>) XposedHelpers.getObjectField(group, side + "NameIdList");
                    for (int j = types.size() - 1; j >= 0; --j) {
                        if (!types.get(j).startsWith("mc_")) continue;
                        types.remove(j);
                        names.remove(j);
                    }
                }
                Context context = APP.equals(owners[i]) ? activity : null;
                if (candidate != null) inject(group, false, candidate.getFilters(), context);
                layOut(group, catalog);
            }
            CaptureIds.apply(loader, proposed.byScope().values());
            MasterFilterSync.installCatalog(candidate, proposed);
        } catch (RuntimeException | Error failure) {
            masterHidden = previousHidden;
            previous.forEach((list, snapshot) -> {
                try {
                    if (!list.equals(snapshot)) {
                        list.clear();
                        list.addAll(snapshot);
                    }
                } catch (RuntimeException restoreFailure) {
                    failure.addSuppressed(restoreFailure);
                }
            });
            throw failure;
        }
    }

    private static volatile WeakReference<Activity> camera = new WeakReference<>(null);

    /** Only host list edits need the UI thread. A late settings write is observed on a preview frame. */
    private static void refreshEngine(Activity activity, ClassLoader loader) throws Throwable {
        if (MasterFilterSync.applySelection(false)) return;
        MasterFilterSync.Catalog current = MasterFilterSync.catalog();
        if (current == null) return;
        Map<String, ?> snapshot = Settings.snapshot();
        if (!current.matches(snapshot)) {
            MasterLookCatalog next = Settings.nativeFilters(snapshot);
            FilterCore.ProposedCatalog proposed = FilterCore.prepareEngineCatalog(
                    next == null ? java.util.Collections.emptyList() : next.getFilters());
            replaceEngine(loader, activity, next, proposed);
            current = MasterFilterSync.catalog();
        }
        if (!current.bound()) {
            List<String> types = masterTypes(loader);
            if (types == null || !MasterLookPager.refreshEngine(activity, types)) return;
            MasterFilterSync.bindCatalog(current, types);
            reportStock(proGroup(loader), FilterCore.get(FilterScope.MASTER), activity);
        }
    }

    private static void hookReload(ClassLoader loader) {
        try {
            Handler main = new Handler(Looper.getMainLooper());
            Runnable refresh = () -> {
                Activity activity = camera.get();
                if (activity == null) return;
                try {
                    refreshEngine(activity, loader);
                } catch (Throwable error) {
                    Log.e(TAG, "engine refresh", error);
                }
            };
            XposedBridge.hookAllConstructors(android.hardware.camera2.TotalCaptureResult.class, new XC_MethodHook() {
                private long checkedAt;

                private synchronized boolean checkSettings() {
                    long now = android.os.SystemClock.uptimeMillis();
                    if (now - checkedAt < 100) return false;
                    checkedAt = now;
                    return true;
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable() || !MasterColor.inMaster()) return;
                    if (checkSettings() && !MasterFilterSync.applySelection(false)
                            && camera.get() != null && !main.hasCallbacks(refresh)) main.post(refresh);
                    MasterColor.previewFrame(param.thisObject);
                }
            });
            XposedHelpers.findAndHookMethod(Activity.class, "onResume", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    Activity activity = (Activity) param.thisObject;
                    if (!CAMERA_ACTIVITY.equals(activity.getClass().getName())) return;
                    camera = new WeakReference<>(activity);
                    main.removeCallbacks(refresh);
                    refresh.run();
                }

                @Override protected void afterHookedMethod(MethodHookParam param) {
                    android.app.Activity activity = (android.app.Activity) param.thisObject;
                    if (!CAMERA_ACTIVITY.equals(activity.getClass().getName())) return;
                    android.content.Intent intent = activity.getIntent();
                    if (intent == null || !android.content.Intent.ACTION_MAIN.equals(intent.getAction())) return;
                    if (!MasterFilterSync.changedSinceLoad()) return;
                    android.content.Intent restart = activity.getPackageManager().getLaunchIntentForPackage(activity.getPackageName());
                    if (restart == null) return;
                    Log.i(TAG, "master filter configuration changed, restarting the camera");
                    restart.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
                    activity.finishAffinity();
                    activity.startActivity(restart);
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
            });
        } catch (Throwable error) {
            Log.e(TAG, "reload hook failed", error);
        }
    }

    // Both preview and capture resolve the filter through this list. Its positions
    // are independent of the preset list, which can include reordered custom presets.
    private static void hookMasterIndex() {
        Symbols symbols = Symbols.get();
        XposedBridge.hookMethod(symbols.method("FilterBeans.currentIndex"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
                if (!FilterScope.MASTER_MODE.equals(param.args[1])) return;
                MasterLookCatalog pages = MasterFilterSync.engine();
                if (pages == null) return;
                List<?> types = (List<?>) symbols.call("FilterBeans.typeList", param.thisObject, param.args);
                if (types == null) return;
                int index = types.indexOf(Settings.selectedFilter(pages));
                if (index >= 0) param.setResult(index);
            }
        });
    }

    /**
     * FilterPresenter.typesFor(boolean) is the filter strip's type list (FilterPresenter.types; its
     * size is the strip's switch count, FilterPresenter.styleCount). In master mode the hidden
     * tail of the Pro group is left out.
     */
    private static void hookStrip() {
        try {
            final Symbols symbols = Symbols.get();
            XposedBridge.hookMethod(symbols.method("FilterPresenter.typesFor"), new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) throws Throwable {
                    List<String> hidden = masterHidden;
                    if (hidden.isEmpty() || !(param.getResult() instanceof List)) return;
                    if (FilterScope.ofMode(symbols.get("FeaturePresenter.modeName", param.thisObject)) != FilterScope.MASTER) return;
                    @SuppressWarnings("unchecked") List<String> types = (List<String>) param.getResult();
                    int visible = types.size() - hidden.size();
                    if (visible < 1 || !types.subList(visible, types.size()).equals(hidden)) return;
                    param.setResult(new java.util.ArrayList<>(types.subList(0, visible)));
                }
            });
        } catch (Throwable error) {
            Log.e(TAG, "filter strip hook failed", error);
        }
    }

    /**
     * PresetDataUtil.matchPresetFilterOnDevice(preset, resources, types, nameIds) decides whether a
     * custom preset's filter exists; a refused preset is dropped with its preferences when the
     * camera loads or imports it.
     *
     * The master strip's type list leaves out the hidden tail (hookStrip) while the filter name-ID
     * list keeps it, and the match refuses every preset when the two sizes differ, so the name-ID
     * list it is given loses the same tail. A preset whose filter is hidden is accepted as it is:
     * it keeps its filter type in storage and shows as 标准 until the filter is shown again.
     */
    private static void hookPresetMatch(ClassLoader classLoader) {
        try {
            Class<?> util = XposedHelpers.findClass("com.oplus.camera.common.utils.PresetDataUtil", classLoader);
            XposedBridge.hookAllMethods(util, "matchPresetFilterOnDevice", new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam param) {
                    if (param.args.length != 4 || !(param.args[2] instanceof List) || !(param.args[3] instanceof List)) return;
                    List<String> hidden = masterHidden;
                    if (hidden.isEmpty()) return;
                    List<?> types = (List<?>) param.args[2];
                    List<?> nameIds = (List<?>) param.args[3];
                    if (nameIds.size() - types.size() != hidden.size()) return;
                    if (hidden.contains(CameraFilterPresets.filterType(param.args[0]))) {
                        param.setResult(Boolean.TRUE);
                        return;
                    }
                    param.args[3] = new java.util.ArrayList<>(nameIds.subList(0, types.size()));
                }
            });
        } catch (Throwable error) {
            Log.e(TAG, "preset filter match hook failed", error);
        }
    }

    /** context == null: the SDK manager. cameraLoader: the camera's class loader (the SDK has its own). */
    private static void injectAll(Class<?> manager, Context context, ClassLoader cameraLoader) {
        MasterFilterSync.load(context);
        MasterFilterSync.Catalog current = MasterFilterSync.catalog();
        // The configuration may add imported filters: they need capture IDs before they can be picked.
        CaptureIds.apply(cameraLoader);
        for (FilterScope scope : FilterScope.values()) {
            FilterCore catalog = FilterCore.get(scope);
            List<FilterEntry> entries = scope == FilterScope.MASTER ? catalog.entries() : catalog.enabled();
            for (String groupName : scope.groups) {
                try {
                    Object group = XposedHelpers.getStaticObjectField(manager, groupName);
                    if (group == null) continue;
                    int added = inject(group, NIGHT_GROUP.equals(groupName), forGroup(scope, groupName, entries), context);
                    String layout = scope == FilterScope.MASTER ? layOut(group, catalog) : "";
                    if (scope == FilterScope.MASTER && context != null) {
                        if (current != null && !current.bound()) {
                            List<String> types = masterTypes(cameraLoader);
                            if (types != null) MasterFilterSync.bindCatalog(current, types);
                        }
                        reportStock(group, catalog, context);
                    }
                    Log.i(TAG, (context == null ? "SDK " : "app ") + scope + " " + groupName + " +" + added + layout);
                } catch (Throwable error) {
                    Log.e(TAG, scope + " " + groupName + " injection failed", error);
                }
            }
        }
        if (FilterCore.mirrorsMaster()) {
            try {
                Log.i(TAG, (context == null ? "SDK" : "app") + " normal groups" + NormalMasterMirror.apply(manager));
            } catch (Throwable error) {
                Log.e(TAG, "normal groups in master order failed", error);
            }
        }
    }

    /** The scope's entries that go into one of its groups (mirrored master filters only into some). */
    private static List<FilterEntry> forGroup(FilterScope scope, String groupName, List<FilterEntry> entries) {
        if (scope != FilterScope.NORMAL) return entries;
        List<FilterEntry> out = new java.util.ArrayList<>();
        for (FilterEntry entry : entries) if (NormalMasterMirror.takes(groupName, entry)) out.add(entry);
        return out;
    }

    /** Orders the Pro group by the master layout; returns a log note. */
    @SuppressWarnings("unchecked")
    static String layOut(Object group, FilterCore catalog) {
        List<String> back = (List<String>) XposedHelpers.getObjectField(group, "mBackTypeList");
        MasterLayout.Result result = MasterLayout.compute(back, catalog, FilterCore.config().layout());
        MasterLayout.reorder(back, (List<Object>) XposedHelpers.getObjectField(group, "mBackNameIdList"), result.order);
        MasterLayout.reorder((List<String>) XposedHelpers.getObjectField(group, "mFrontTypeList"),
            (List<Object>) XposedHelpers.getObjectField(group, "mFrontNameIdList"), result.order);
        masterHidden = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(
            result.order.subList(result.order.size() - result.hiddenCount, result.order.size())));
        return ", " + result.hiddenCount + " hidden";
    }

    /**
     * The laid-out Pro group for the settings app: every filter type in list order, with the
     * camera's display name for stock filters (catalog filters are named by the catalog).
     */
    @SuppressWarnings("unchecked")
    private static void reportStock(Object group, FilterCore catalog, Context context) {
        List<String> types = (List<String>) XposedHelpers.getObjectField(group, "mBackTypeList");
        List<Object> names = (List<Object>) XposedHelpers.getObjectField(group, "mBackNameIdList");
        List<String> stockTypes = new java.util.ArrayList<>();
        List<String> stockNames = new java.util.ArrayList<>();
        for (int i = 0; i < types.size(); i++) {
            if (catalog.find(types.get(i)) != null) {
                stockTypes.add(types.get(i));
                stockNames.add(null);
                continue;
            }
            String name = null;
            try {
                if (names.get(i) instanceof Integer) name = context.getString((Integer) names.get(i));
            } catch (Throwable missing) {
                // keep the type
            }
            stockTypes.add(types.get(i));
            stockNames.add(name);
        }
        MasterFilterSync.reportStock(stockTypes, stockNames);
    }

    private static int inject(Object group, boolean backOnly, List<FilterEntry> entries, Context context) {
        String add = backOnly ? "addBack" : "addFrontAndBack";
        int head = 1;  // position 0 is 标准
        int added = 0;
        for (FilterEntry entry : entries) {
            @SuppressWarnings("unchecked") List<String> types = (List<String>) XposedHelpers.getObjectField(group, "mBackTypeList");
            if (types != null && types.contains(entry.id)) {
                if (entry.placement == FilterEntry.Placement.HEAD) head++;
                continue;
            }
            Object name;
            if (context == null) {
                name = "R.string." + entry.nameResource;
            } else {
                int id = context.getResources().getIdentifier(entry.nameResource, "string", CAMERA);
                if (id == 0) throw new IllegalStateException("Missing name resource " + entry.nameResource);
                name = Integer.valueOf(id);
            }
            if (entry.placement == FilterEntry.Placement.HEAD) {
                XposedHelpers.callMethod(group, add, Integer.valueOf(head++), entry.id, name);
            } else {
                XposedHelpers.callMethod(group, add, entry.id, name);
            }
            added++;
        }
        return added;
    }
}
