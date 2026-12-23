package local.jiege.hook.masterfilter;

import local.jiege.catalog.MasterLookCatalog;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import local.jiege.hook.common.Log;
import local.jiege.hook.common.Settings;
import local.jiege.hook.common.Symbols;
import local.jiege.hook.filterpanel.LegacyFilterPanel;
import local.jiege.hook.filters.CameraFilterPresets;
import local.jiege.hook.filters.FilterCards;
import local.jiege.hook.filters.FilterScope;
import local.jiege.hook.filters.MasterFilterSync;
import local.jiege.settings.ModuleSettings;

/** Translate only the visible master pager. Native preset storage always uses camera indices. */
public final class MasterLookPager {
    private static final String TAG = "MasterLookPager";
    private static final Symbols symbols = Symbols.get();
    private static MasterLookPager active;
    private static WeakReference<Object> lastPresenter = new WeakReference<>(null);

    private final WeakReference<Object> owner;
    private final int engine;
    private final List<Integer> indices = new ArrayList<>();
    private int standard = -1;
    private int customs;
    private int page;
    private MasterLookCatalog cards;
    private MasterLookCatalog filters;
    private boolean opening;

    private MasterLookPager(Object presenter, int engine) {
        owner = new WeakReference<>(presenter);
        this.engine = engine;
    }

    private static boolean master(Object presenter) throws Throwable {
        return presenter != null && !LegacyFilterPanel.isOpenFor(presenter)
                && FilterScope.MASTER_MODE.equals(symbols.get("FeaturePresenter.modeName", presenter));
    }

    private static MasterLookPager current(Object presenter) throws Throwable {
        MasterLookPager p = active;
        if (p == null || p.owner.get() != presenter || !master(presenter)) return null;
        Object pager = symbols.get("FilterPresenter.pager", presenter);
        return p.opening || Boolean.TRUE.equals(symbols.call("StylePager.visible", pager)) ? p : null;
    }

    private static MasterLookPager forPager(Object pager) throws Throwable {
        Object presenter = active == null ? null : active.owner.get();
        return presenter != null && symbols.get("FilterPresenter.pager", presenter) == pager ? current(presenter) : null;
    }

    private void indexPresets() {
        indices.clear();
        customs = 0;
        standard = -1;
        List<Object> presets = CameraFilterPresets.list();
        int visible = CameraFilterPresets.visibleCount();
        for (int i = 0; i < presets.size(); i++) {
            String key = CameraFilterPresets.key(presets.get(i));
            if ("".equals(key)) standard = i;
            if (i >= visible || MonoPan50.ID.equals(key) || MonoPan50.PRO_ID.equals(key)) continue;
            if (filters != null) {
                String type = CameraFilterPresets.filterType(presets.get(i));
                if (filters.filterIndex(type) < 0) continue;
            }
            indices.add(i);
            if (key != null && key.startsWith("custom_")) customs++;
        }
    }

    public static boolean usesNativeFilters(int engine) {
        return local.jiege.settings.MasterStyles.usesStockFilterList(engine)
                || (MasterLookCatalog.splitEngine(engine) && MasterFilterSync.engine() != null);
    }

    private boolean load(Object presenter) throws Throwable {
        if (!Settings.get(ModuleSettings.MASTER_IMMERSIVE)) return false;
        boolean stock = usesNativeFilters(engine);
        if (engine == 0 && Settings.getInt("master_look_oppo") == 0) return false;
        filters = MasterFilterSync.engine();
        indexPresets();
        if (standard < 0) return false;
        int nativePage = (Integer) symbols.call("FilterPresenter.styleCurrent", presenter);
        if (filters != null) {
            List<Object> presets = CameraFilterPresets.list();
            page = indices.indexOf(nativePage);
            if (page >= 0 && Settings.selectedFilter(filters).equals(
                    CameraFilterPresets.filterType(presets.get(nativePage)))) return true;
            int selected = MasterPresetListSync.engineIndex(presets, filters);
            page = indices.indexOf(selected);
            if (page < 0) return false;
            applyPreset(presenter, selected);
            return true;
        }
        if (stock) {
            page = indices.indexOf(nativePage);
            if (page >= 0) return indices.size() != CameraFilterPresets.visibleCount();
            page = indices.indexOf(standard);
            if (page < 0) return false;
        } else {
            cards = Settings.pages();
            page = Settings.page(cards);
        }

        // The native standard preset supplies the lower controls and has no filter strength.
        if (nativePage != standard || (Integer) symbols.call("FilterPresenter.currentIndex", presenter) != 0) {
            applyPreset(presenter, standard);
        }
        return true;
    }

    private int count() {
        return cards == null ? indices.size() : cards.getTokens().length;
    }

    private static FilterCards.Content card(Object pager) throws Throwable {
        MasterLookPager p = forPager(pager);
        if (p == null || p.cards == null) return null;
        return new FilterCards.Content(p.cards.getLabels()[p.page], p.cards.getEngineName(), p.cards.getCategory());
    }

    public static MasterLookPager strip(Object presenter) throws Throwable {
        MasterLookPager p = new MasterLookPager(presenter, Settings.getInt(ModuleSettings.MASTER_LOOK));
        return p.load(presenter) ? p : null;
    }

    public MasterLookCatalog looks() { return cards; }
    public int position() { return page; }
    public int size() { return count(); }
    public int cameraIndex(int index) { return cards == null ? indices.get(index) : standard; }

    public boolean select(int index) {
        if (index < 0 || index >= count() || (cards != null && !Settings.select(cards, index))) return false;
        if (filters != null) {
            if (filters != MasterFilterSync.engine()) return false;
            String type = CameraFilterPresets.filterType(CameraFilterPresets.list().get(indices.get(index)));
            int target = filters.filterIndex(type);
            if (target < 0 || !Settings.select(filters, target)) return false;
            MasterFilterSync.applySelection(false);
        }
        if (cards != null) MasterFilterSync.applySelection(LegacyFilterPanel.isOpenFor(owner.get()));
        page = index;
        return true;
    }

    private static void open(Object presenter) throws Throwable {
        active = null;
        if (!master(presenter)) return;
        lastPresenter = new WeakReference<>(presenter);
        MasterLookPager p = new MasterLookPager(presenter, Settings.getInt(ModuleSettings.MASTER_LOOK));
        if (p.load(presenter)) {
            p.opening = true;
            active = p;
        }
    }

    @SuppressWarnings("unchecked")
    public static boolean refreshEngine(android.app.Activity activity, List<String> types) throws Throwable {
        active = null;
        Object manager = CameraFilterPresets.manager();
        Object presenter = LegacyFilterPanel.masterPresenter(activity);
        if (manager == null || presenter == null) return false;
        List<Object> presets = (List<Object>) symbols.get("EffectData.presets", manager);
        if (presets == null) return false;
        presets.removeIf(p -> !String.valueOf(CameraFilterPresets.key(p)).startsWith("custom_"));
        symbols.call("EffectData.rebuild", manager, types, presets);
        int index = MasterPresetListSync.engineIndex(presets, MasterFilterSync.engine());
        if (index < 0) return false;
        applyPreset(presenter, index);
        Log.i(TAG, "engine switch preset=" + index + " filter=" + symbols.call("FilterPresenter.currentIndex", presenter));
        return true;
    }

    // select(int) uses the active menu to choose its index space. During resume
    // the palette is closed, so it otherwise resolves a preset against soft light.
    public static void applyPreset(Object presenter, int index) throws Throwable {
        boolean palette = (Boolean) symbols.get("FilterPresenter.paletteList", presenter);
        symbols.set("FilterPresenter.paletteList", presenter, Boolean.TRUE);
        try {
            symbols.call("FilterPresenter.storeStyle", presenter, index);
            int filter = (Integer) symbols.call("FilterPresenter.styleFilter", presenter);
            symbols.call("FilterPresenter.applyFilter", presenter, filter);
            symbols.call("FilterPresenter.syncPalette", presenter);
        } finally {
            symbols.set("FilterPresenter.paletteList", presenter, palette);
        }
    }

    static void install() throws Throwable {
        FilterCards.setMasterSource(MasterLookPager::card);
        Method init = symbols.method("StylePager.init");
        Method rebind = symbols.method("StylePager.rebind");
        XposedBridge.hookMethod(symbols.method("FilterPresenter.showMenu"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                open(x.thisObject);
            }

            @Override protected void afterHookedMethod(MethodHookParam x) throws Throwable {
                MasterLookPager p = active;
                if (p == null || p.owner.get() != x.thisObject) return;
                p.opening = false;
            }
        });

        // The camera can keep the card page open while the user edits the engine in Settings.
        XposedHelpers.findAndHookMethod(android.app.Activity.class, "onResume", new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam x) throws Throwable {
                Object presenter = lastPresenter.get();
                if (!master(presenter)) return;
                Object pager = symbols.get("FilterPresenter.pager", presenter);
                if (symbols.get("StylePager.activity", pager) != x.thisObject
                        || !Boolean.TRUE.equals(symbols.call("StylePager.visible", pager))) return;
                open(presenter);
                if (active != null) active.opening = false;
                rebind.invoke(pager, symbols.call("FilterPresenter.styleCurrent", presenter),
                        CameraFilterPresets.customCount(CameraFilterPresets.list()),
                        ((List<?>) symbols.call("FilterPresenter.types", presenter)).size());
                symbols.call("Card.layout", pager, symbols.call("FilterPresenter.styleName", presenter));
            }
        });

        // Initial display and native preset edits pass (position, custom count, filter count)
        // directly to the indicator, independently of the presenter's switch count.
        for (Method method : symbols.<Method>all("StylePager.pages")) {
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                    MasterLookPager p = forPager(x.thisObject);
                    if (p == null) return;
                    if (!method.equals(init)) {
                        p.indexPresets();
                        if (p.cards == null) {
                            int position = (Integer) XposedBridge.invokeOriginalMethod(
                                    symbols.method("FilterPresenter.styleCurrent"), p.owner.get(), new Object[0]);
                            p.page = Math.max(0, p.indices.indexOf(position));
                        } else if (!method.equals(rebind)) {
                            // Native add/delete animations change the dot count by one. Engine cards are independent.
                            x.setResult(null);
                            return;
                        }
                    }
                    int customCount = p.cards == null ? p.customs : 0;
                    x.args[0] = p.page;
                    x.args[1] = customCount;
                    x.args[2] = p.count() - customCount;
                }
            });
        }
        XposedBridge.hookMethod(symbols.method("FilterPresenter.styleCount"), new XC_MethodHook(100) {
            @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                MasterLookPager p = current(x.thisObject);
                if (p != null) x.setResult(p.count());
            }
        });
        XposedBridge.hookMethod(symbols.method("FilterPresenter.styleFilter"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                if (MasterFilterSync.engine() != null
                        && FilterScope.MASTER_MODE.equals(symbols.get("FeaturePresenter.modeName", x.thisObject))) {
                    x.setResult(symbols.call("FilterPresenter.currentIndex", x.thisObject));
                }
            }
        });
        XposedBridge.hookMethod(symbols.method("FilterPresenter.styleCurrent"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam x) throws Throwable {
                MasterLookPager p = current(x.thisObject);
                if (p != null) x.setResult(p.page);
            }
        });
        XposedBridge.hookMethod(symbols.method("FilterPresenter.clampStyle"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam x) throws Throwable {
                MasterLookPager p = current(x.thisObject);
                if (p == null || !Boolean.TRUE.equals(x.getResult())) return;
                int target = (Integer) symbols.get("FilterPresenter.styleTarget", x.thisObject);
                if (!p.select(target)) x.setResult(false);
            }
        });
        XposedBridge.hookMethod(symbols.method("FilterPresenter.storeStyle"), new XC_MethodHook() {
            @Override protected void beforeHookedMethod(MethodHookParam x) throws Throwable {
                MasterLookPager p = current(x.thisObject);
                if (p != null) x.args[0] = p.cards == null ? p.indices.get(p.page) : p.standard;
            }
        });
        XposedBridge.hookMethod(symbols.method("StylePager.sync"), new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam x) throws Throwable {
                FilterCards.refreshMaster(x.thisObject);
            }
        });
    }
}
