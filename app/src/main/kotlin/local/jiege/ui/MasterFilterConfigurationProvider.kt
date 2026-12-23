package local.jiege.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import local.jiege.settings.MasterFilterContract

/**
 * Only the camera and this app may query the master filter configuration.
 */
class MasterFilterConfigurationProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        checkCaller()
        return when (method) {
            MasterFilterContract.METHOD_CONFIG -> Bundle().apply { putString(MasterFilterContract.KEY_TEXT, MasterFilters.store(context!!).configText()) }
            else -> null
        }
    }

    private fun checkCaller() {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return
        val packages = context!!.packageManager.getPackagesForUid(uid).orEmpty()
        if (MasterFilterContract.CAMERA_PACKAGE !in packages) throw SecurityException("Not allowed: uid $uid")
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
