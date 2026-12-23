package local.jiege.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import local.jiege.settings.ModuleSettings
import local.jiege.settings.LogStyle
import local.jiege.settings.MasterAlign

/**
 * Module settings as the hooks read them. LSPosed (xposedsharedprefs) makes a world-readable
 * file available to the hooked camera; without an active LSPosed it falls back to private mode,
 * where the UI still works but the hooks see defaults.
 *
 * Many settings are read when the camera starts (configs, mode lists, staged files), so a change
 * stops the camera in the background and it opens with the new settings next time. The ones the camera
 * applies while it runs ({@link ModuleSettings#appliesLive}) leave it alone.
 */
class SettingsStore(context: Context) {
    internal val preferences: SharedPreferences = open(context)

    init {
        if (preferences.getInt(LogStyle.FAMILY, 0) == 3) {
            val edit = preferences.edit().putInt(LogStyle.FAMILY, 0)
            if (preferences.getInt(ModuleSettings.MASTER_LOOK, 0) == LogStyle.INDEX)
                edit.putInt(ModuleSettings.MASTER_LOOK, LogStyle.LEICA)
            val old = LogStyle.INDEX
            val next = LogStyle.LEICA
            for ((src, dst) in listOf(
                LogStyle.LEVEL to LogStyle.LEICA_LEVEL,
                MasterAlign.exposureKey(old) to MasterAlign.exposureKey(next),
                MasterAlign.alignKey(old) to MasterAlign.alignKey(next),
                MasterAlign.exposureModeKey(old) to MasterAlign.exposureModeKey(next),
                MasterAlign.wbTempKey(old) to MasterAlign.wbTempKey(next),
                MasterAlign.wbTintKey(old) to MasterAlign.wbTintKey(next),
                ModuleSettings.vignetteKey(old) to ModuleSettings.vignetteKey(next),
                ModuleSettings.vignetteCompKey(old) to ModuleSettings.vignetteCompKey(next),
            )) if (preferences.contains(src)) edit.putInt(dst, preferences.getInt(src, 0))
            MasterLookCards.markEdited(edit)
            edit.apply()
        }
    }

    fun get(key: String): Boolean = preferences.getBoolean(key, ModuleSettings.defaultValue(key))

    fun set(key: String, value: Boolean) {
        if (get(key) == value) return
        preferences.edit().putBoolean(key, value).apply()
        if (!ModuleSettings.appliesLive(key)) AppRestart.stopCamera()
    }

    fun getInt(key: String): Int = preferences.getInt(key, ModuleSettings.defaultInt(key))

    fun setInt(key: String, value: Int) {
        synchronized(preferences) {
            if (getInt(key) == value) return
            val edit = preferences.edit().putInt(key, value)
            if (ModuleSettings.appliesLive(key) && key != ModuleSettings.MASTER_IMAGE_QUALITY) {
                MasterLookCards.markEdited(edit)
            }
            LookRecipes.FILM.detachIfEdited(this, key, edit)
            LookRecipes.X100VI.detachIfEdited(this, key, edit)
            edit.apply()
        }
        if (!ModuleSettings.appliesLive(key)) AppRestart.stopCamera()
    }

    fun getString(key: String): String = preferences.getString(key, ModuleSettings.defaultString(key)) ?: ModuleSettings.defaultString(key)

    fun setString(key: String, value: String) {
        if (getString(key) == value) return
        preferences.edit().putString(key, value).apply()
        AppRestart.stopCamera()
    }

    /** Calls [onChange] after any setting is written; the returned function stops it. */
    fun observe(onChange: () -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        return { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private companion object {
        @SuppressLint("WorldReadableFiles")
        @Suppress("DEPRECATION")
        fun open(context: Context): SharedPreferences = try {
            context.getSharedPreferences(ModuleSettings.FILE, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            context.getSharedPreferences(ModuleSettings.FILE, Context.MODE_PRIVATE)
        }
    }
}
