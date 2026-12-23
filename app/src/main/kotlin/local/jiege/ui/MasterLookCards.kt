package local.jiege.ui

import local.jiege.catalog.MasterLookCatalog

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import local.jiege.settings.DiagnosticsContract
import local.jiege.settings.MasterFilterContract
import androidx.compose.runtime.mutableIntStateOf

internal object MasterLookCards {
    val revision = mutableIntStateOf(0)

    fun markEdited(edit: SharedPreferences.Editor) {
        edit.putLong(MasterFilterContract.REVISION, android.os.SystemClock.elapsedRealtimeNanos())
    }

    fun pull(context: Context, store: SettingsStore) {
        val result = runCatching {
            context.contentResolver.call(Uri.parse("content://${DiagnosticsContract.CAMERA_AUTHORITY}"),
                MasterFilterContract.METHOD_CARDS, null, null)
        }.getOrNull() ?: return
        val token = result.getString("token") ?: return
        synchronized(store.preferences) {
            val pages = MasterLookCatalog(store.preferences.all, MasterFilters.directory(context))
            if (result.getLong("revision") != pages.revision || result.getInt("engine") != pages.engine) return
            val page = pages.tokens.indexOf(token)
            if (page < 0) return
            val recipes = LookRecipes.of(pages.engine)
            if (recipes != null) {
                recipes.apply(store, recipes.list(context).find { it.id == token })
            } else {
                val changes = pages.changes(page).filter { (key, value) -> store.getInt(key) != value }
                if (changes.isEmpty()) return
                val edit = store.preferences.edit()
                changes.forEach { (key, value) -> edit.putInt(key, value) }
                markEdited(edit)
                edit.apply()
            }
            revision.intValue++
        }
    }
}
