package local.jiege.hook.common;

import android.app.AndroidAppHelper;
import android.content.SharedPreferences;
import android.os.Bundle;
import java.util.HashMap;
import java.util.Map;
import local.jiege.settings.MasterFilterContract;
import local.jiege.catalog.MasterLookCatalog;
import de.robv.android.xposed.XSharedPreferences;
import local.jiege.settings.ModuleSettings;

/** Reads the module settings inside hooked apps. Changes apply on the next read. */
public final class Settings {
    private static final String MODULE_PACKAGE = "local.jiege.camera";
    private static XSharedPreferences preferences;

    private static SharedPreferences selection;
    private static Map<String, Integer> overrides = java.util.Collections.emptyMap();
    private static long loadedRevision = -1;
    private static int loadedEngine = -1;

    private Settings() {}

    private static SharedPreferences selection() {
        if (selection == null) {
            android.app.Application app = AndroidAppHelper.currentApplication();
            if (app != null) selection = app.getSharedPreferences("jiege_master_cards", 0);
        }
        return selection;
    }

    public static synchronized Bundle selectedCard() {
        SharedPreferences saved = selection();
        Bundle result = new Bundle();
        if (saved == null) return result;
        result.putLong("revision", saved.getLong("revision", -1));
        result.putInt("engine", saved.getInt("engine", -1));
        result.putString("token", saved.getString("token", null));
        return result;
    }

    public static synchronized MasterLookCatalog nativeFilters(Map<String, ?> snapshot) {
        XSharedPreferences prefs = preferences();
        return MasterLookCatalog.nativeFilters(snapshot, prefs.getFile().getParentFile());
    }

    public static synchronized MasterLookCatalog pages() {
        XSharedPreferences prefs = preferences();
        return new MasterLookCatalog(prefs.getAll(), prefs.getFile().getParentFile());
    }

    public static synchronized int page(MasterLookCatalog pages) {
        SharedPreferences saved = selection();
        return pages.index(saved != null && saved.getLong("revision", -1) == pages.getRevision()
                && saved.getInt("engine", -1) == pages.getEngine() ? saved.getString("token", null) : null);
    }

    public static String selectedFilter(MasterLookCatalog pages) {
        return pages.getFilters().get(page(pages)).id;
    }

    public static synchronized boolean select(MasterLookCatalog pages, int index) {
        XSharedPreferences prefs = preferences();
        if (prefs.getLong(MasterFilterContract.REVISION, 0) != pages.getRevision()
                || prefs.getInt(ModuleSettings.MASTER_LOOK, ModuleSettings.defaultInt(ModuleSettings.MASTER_LOOK)) != pages.getEngine()) return false;
        SharedPreferences saved = selection();
        if (saved == null || index < 0 || index >= pages.getTokens().length) return false;
        ensureSelectionLoaded(prefs);
        if (saved.getLong("revision", -1) == pages.getRevision() && saved.getInt("engine", -1) == pages.getEngine()
                && java.util.Objects.equals(saved.getString("token", null), pages.getTokens()[index])) return true;
        saved.edit().putLong("revision", pages.getRevision()).putInt("engine", pages.getEngine())
                .putString("token", pages.getTokens()[index]).apply();
        overrides = pages.changes(index);
        return true;
    }

    public static synchronized boolean get(String key) {
        return preferences().getBoolean(key, ModuleSettings.defaultValue(key));
    }

    public static synchronized int getInt(String key) {
        XSharedPreferences prefs = preferences();
        ensureSelectionLoaded(prefs);
        Integer value = overrides.get(key);
        return value != null ? value : prefs.getInt(key, ModuleSettings.defaultInt(key));
    }

    public static synchronized String getString(String key) {
        return preferences().getString(key, ModuleSettings.defaultString(key));
    }

    public static synchronized java.util.Map<String, ?> snapshot() {
        XSharedPreferences prefs = preferences();
        ensureSelectionLoaded(prefs);
        Map<String, Object> values = new HashMap<>(prefs.getAll());
        values.putAll(overrides);
        return values;
    }

    private static void ensureSelectionLoaded(XSharedPreferences prefs) {
        long revision = prefs.getLong(MasterFilterContract.REVISION, 0);
        int engine = prefs.getInt(ModuleSettings.MASTER_LOOK, ModuleSettings.defaultInt(ModuleSettings.MASTER_LOOK));
        if (revision == loadedRevision && engine == loadedEngine) return;
        overrides = java.util.Collections.emptyMap();
        SharedPreferences saved = selection();
        if (saved == null) return; // retry once the host Application is attached
        if (saved.getLong("revision", -1) == revision) {
            MasterLookCatalog pages = new MasterLookCatalog(prefs.getAll(), prefs.getFile().getParentFile());
            if (saved.getInt("engine", -1) == pages.getEngine() && pages.getTokens().length > 0)
                overrides = pages.changes(pages.index(saved.getString("token", null)));
        }
        loadedRevision = revision;
        loadedEngine = engine;
    }

    private static XSharedPreferences preferences() {
        if (preferences == null) {
            preferences = new XSharedPreferences(MODULE_PACKAGE, ModuleSettings.FILE);
        } else if (preferences.hasFileChanged()) {
            preferences.reload();
        }
        return preferences;
    }
}
