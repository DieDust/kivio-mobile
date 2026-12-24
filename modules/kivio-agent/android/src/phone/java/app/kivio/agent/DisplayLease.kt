package app.kivio.agent

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** Surface handoff only. Never accept commands, package names, goals or file paths from a caller. */
class DisplayLease : ContentProvider() {
  override fun onCreate():Boolean{
    ConnectionPermission.observeFramework()
    return true
  }
  override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                     selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
  override fun getType(uri: Uri): String? = null
  override fun insert(uri: Uri, values: ContentValues?): Uri? = null
  override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
  override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
    val uid = Binder.getCallingUid()
    if (method=="system_host"){
      if(uid!=android.os.Process.SYSTEM_UID || !SystemDisplay.accept(uid,arg,extras?.getBinder("host")))return null
      return Bundle().apply{putBoolean("ok",true)}
    }
    if (uid != 2000 && uid != 0 && uid != android.os.Process.SYSTEM_UID) return null
    return BackgroundService.live?.lease(uid, Binder.getCallingPid(), method, arg, extras)
  }
}
