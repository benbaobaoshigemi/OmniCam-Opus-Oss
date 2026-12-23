package local.jiege.ui

import local.jiege.catalog.MasterLookCatalog

/**
 * The app's single master filter store, in the module's LSPosed preferences directory (the one
 * xposedsharedprefs gives module_settings.xml), which the camera reads. Without an active LSPosed
 * it falls back to private files, where the camera cannot see it.
 */
object MasterFilters {
    @Volatile private var store: local.jiege.settings.MasterFilterStore? = null

    fun store(context: android.content.Context): local.jiege.settings.MasterFilterStore =
        store ?: synchronized(this) {
            val app = context.applicationContext
            val dir = directory(app)
            store ?: local.jiege.settings.MasterFilterStore(dir) {
                MasterLookCatalog.nativeFilters(app.getSharedPreferences(local.jiege.settings.ModuleSettings.FILE, 0).all, dir)
                    ?.filters.orEmpty()
            }.also { store = it }
        }

    /** True when the camera can read the store (LSPosed preferences directory in use). */
    fun visibleToCamera(context: android.content.Context): Boolean = sharedDirectory(context.applicationContext) != null

    /** The store directory (module LSPosed preferences, else private files). */
    fun directory(context: android.content.Context): java.io.File =
        sharedDirectory(context.applicationContext) ?: java.io.File(context.applicationContext.filesDir, "master")

    @Suppress("DEPRECATION")
    private fun sharedDirectory(context: android.content.Context): java.io.File? = try {
        val preferences = context.getSharedPreferences(local.jiege.settings.ModuleSettings.FILE, android.content.Context.MODE_WORLD_READABLE)
        val field = preferences.javaClass.getDeclaredField("mFile").apply { isAccessible = true }
        (field.get(preferences) as java.io.File).parentFile
    } catch (_: Throwable) {
        null
    }

    fun header(context: android.content.Context): ByteArray =
        context.assets.open("mslut_header.bin").use { it.readBytes() }
}
