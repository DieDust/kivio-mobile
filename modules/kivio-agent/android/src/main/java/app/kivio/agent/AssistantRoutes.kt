package app.kivio.agent

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.provider.Settings

/** Route only to exported system pages. No hidden fragments or secure setting writes. */
internal object AssistantRoutes {
  fun destinations(power:Boolean, navigation:Int):List<String> {
    if(power)return listOf("PowerMenuSettings","PowerButtonSettings","LongPressPowerButtonSettings",
      "PowerKeySettings","SideKeySettings","SideKey","KeyShortcutSettings","ButtonShortcutSettings","GestureShortcutSettings")
    val specific=when(navigation) {
      0 -> listOf("ButtonNavigationSettings","ThreeButtonNavigationSettings")
      2 -> listOf("GestureNavigationSettings","GestureNavigation")
      else -> emptyList()
    }
    return specific+listOf("NavigationModeSettings","SystemNavigationGestureSettings","NavigationBarSettings",
      "NavigationBar","SystemNavigationSettings","NavigationSettings","FullScreenDisplaySettings","FullScreenGestureSettings")
  }

  fun open(a:Activity,power:Boolean){
    val mode=Settings.Secure.getInt(a.contentResolver,"navigation_mode",-1)
    val targets=destinations(power,mode)
    val packages=listOf("com.android.settings","com.android.settings.intelligence","com.miui.systemui",
      "com.coloros.gesture","com.oplus.gesture","com.vivo.settings","com.samsung.android.sidegesturepad")
    val pm=a.packageManager
    @Suppress("DEPRECATION")
    val exported=packages.flatMap { pkg->
      runCatching { pm.getPackageInfo(pkg,PackageManager.GET_ACTIVITIES).activities.orEmpty()
        .filter { it.exported && it.enabled && it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0 &&
          (it.permission==null || a.checkSelfPermission(it.permission)==PackageManager.PERMISSION_GRANTED) } }.getOrDefault(emptyList())
    }
    fun launch(i:Intent)=runCatching { a.startActivity(i) }.isSuccess
    fun action(key:String)=launch(Intent(key).setPackage("com.android.settings"))
    if(power && action("android.settings.ACTION_POWER_MENU_SETTINGS"))return
    if(!power && mode==0 && action("com.android.settings.BUTTON_NAVIGATION_SETTINGS"))return
    if(!power && mode==2 && action("com.android.settings.GESTURE_NAVIGATION_SETTINGS"))return
    for(target in targets)for(info in exported){
      val name=info.name.substringAfterLast('.').substringAfterLast('$').removeSuffix("Activity")
      if(name.equals(target,true) && launch(Intent(Intent.ACTION_MAIN).setClassName(info.packageName,info.name)))return
    }
    if(!power && action("com.android.settings.NAVIGATION_MODE_SETTINGS"))return
    val key=if(power)"power_menu_preference" else "system_navigation"
    val parent=Intent("android.settings.GESTURE_SETTINGS").setPackage("com.android.settings")
      .putExtra(":settings:fragment_args_key",key)
    if(launch(parent))return
    val keyword=if(power)"长按电源键" else "系统导航"
    a.confirmSheet(keyword,"这台手机没有公开这个设置页。在系统设置中搜索「"+keyword+"」，选择唤起数字助理。","打开系统设置"){
      runCatching { a.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
  }
}
