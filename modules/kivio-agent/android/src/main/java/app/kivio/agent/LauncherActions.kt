package app.kivio.agent

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build

/** Stable public destinations only. Nothing identifying a host or a chat is
 * exported to the launcher. Dynamic shortcuts keep the existing task alive. */
internal object LauncherActions {
  private const val PREFIX = "kivio.screen."
  private data class Action(val code:String, val label:String, val icon:Int)

  @Synchronized
  fun update(context:Context, linked:Boolean, stage:Int, chinese:Boolean) {
    if (Build.VERSION.SDK_INT < 25) return
    val manager = context.getSystemService(ShortcutManager::class.java) ?: return
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
    val local = NativeAgent.available
    val base = if(local) "kiviolocal" else "kiviomobile"
    fun title(zh:String, en:String) = if(chinese) zh else en
    val screens = buildList {
      if (local) add(Action("assistant",title("唤起助手","Assistant"),R.drawable.kivio_quick_assist))
      if (linked) {
        if (stage >= 3) add(Action("terminal", title("电脑终端","Terminal"), R.drawable.kivio_quick_terminal))
        add(Action("new", title(if(local)"新建电脑对话" else "新建对话","New chat"), R.drawable.kivio_quick_write))
        add(Action("pending", title(if(local)"电脑待处理" else "待处理","Needs you"), R.drawable.kivio_quick_pending))
      } else {
        add(Action("computers", title("连接电脑","Connect"), R.drawable.kivio_quick_computer))
      }
    }
    val current = manager.dynamicShortcuts
    val ours = current.filter { it.id.startsWith(PREFIX) }
    val spare = manager.maxShortcutCountPerActivity - current.count { it.activity==launch && !it.id.startsWith(PREFIX) } -
      manager.manifestShortcuts.count { it.activity==launch }
    val actions = screens.take(spare.coerceAtLeast(0))
    val valid = actions.map { PREFIX + it.code }
    val obsolete = ours.map { it.id }.filterNot { it in valid }
    // Old pinned shortcuts remain harmless links to the unpaired setup screen.
    if (obsolete.isNotEmpty()) manager.removeDynamicShortcuts(obsolete)
    if (manager.isRateLimitingActive) return
    val changed = actions.mapIndexedNotNull { rank, action ->
      val id = PREFIX + action.code
      val intent = if (action.code=="assistant") {
        // Keep the previous Kivio chat behind the launcher, including when
        // Kivio is already warm. Closing this translucent sheet ends its task.
        Intent(context,IncomingActivity::class.java).setAction(Intent.ACTION_ASSIST)
          .addFlags(Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
      } else {
        Intent(Intent.ACTION_VIEW,Uri.parse("$base://quick/${action.code}")).setComponent(launch)
      }
      intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
      if (ours.any { it.id==id && it.shortLabel.toString()==action.label && it.rank==rank &&
          it.intent?.filterEquals(intent)==true && it.intent?.flags==intent.flags }) return@mapIndexedNotNull null
      ShortcutInfo.Builder(context,id)
        .setActivity(launch)
        .setShortLabel(action.label)
        .setIcon(Icon.createWithResource(context,action.icon))
        .setIntent(intent)
        .setRank(rank)
        .build()
    }
    if (changed.isNotEmpty()) manager.addDynamicShortcuts(changed)
  }
}
