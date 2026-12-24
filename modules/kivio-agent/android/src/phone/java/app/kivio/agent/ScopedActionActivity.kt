package app.kivio.agent

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** A scoped shortcut only preselects its caller. All actions still require review inside Kivio. */
class ScopedActionActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    try {
      val caller = callingPackage ?: return
      val app = launchers().firstOrNull { it.packageId == caller } ?: return
      val info = runCatching { packageManager.getApplicationInfo(caller, 0) }.getOrNull() ?: return
      if (!MenuScope.eligible(caller,info.flags,info.uid)) return
      val next = when (intent.action) {
        "app.kivio.mobile.local.BACKGROUND" -> if(ClickService.permitted(caller))BackgroundActivity::class.java else return
        else -> return
      }
      startActivity(Intent(this, next).putExtra("application", app.packageId))
    } finally {
      finish()
    }
  }
}
