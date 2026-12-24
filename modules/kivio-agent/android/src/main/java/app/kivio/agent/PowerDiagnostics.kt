package app.kivio.agent

import android.app.Activity
import android.os.Build
import expo.modules.kotlin.Promise
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Fixed local read, independent of model tools. Only the user can initiate it. */
internal fun showPowerDiagnostics(activity: Activity, promise: Promise) {
  fun t(zh:String,en:String)=activity.uiText(zh,en)
  if (Build.VERSION.SDK_INT < 26) {
    promise.resolve(t("需要 Android 8.0 或更高版本","Requires Android 8 or later."))
    return
  }
  activity.confirmSheet(t("读取电池诊断信息？","Read battery diagnostics?"),
    t("需要设备已有 Root 并由你在管理器授权。只读取充电循环、设计容量和满充容量，不会提交给模型。建议选择仅本次允许。","Requires your Root manager’s approval. Reads cycle count, design capacity and full charge capacity on this device only. Choose one-time access if available."),
    t("继续","Continue"),onCancel={promise.resolve("")}) {
      thread(name="battery-read") {
        val response = runCatching {
          val command = RootCheck.command+"; cd /sys/class/power_supply/battery || exit 1; " +
            "for item in cycle_count charge_full_design charge_full; do cat \$item 2>/dev/null || echo unknown; done"
          val p = ProcessBuilder("su","-c",command).start()
          if (!p.waitFor(25,TimeUnit.SECONDS)) {
            p.destroyForcibly()
            error("timeout")
          }
          val lines = checkNotNull(RootCheck.payload(p.inputStream.bufferedReader().use{it.readText()})).lines()
          RootCheck.remember(activity)
          fun value(i: Int, unit: String) = lines.getOrNull(i-1)?.trim()?.toLongOrNull()
            ?.let { if(unit=="mAh") "${it/1000} mAh" else t("$it 次","$it") } ?: t("设备未提供","Unavailable")
          listOf(t("充电循环","Cycles")+"  "+value(1,""),t("设计容量","Design capacity")+"  "+value(2,"mAh"),
            t("满充容量","Full charge capacity")+"  "+value(3,"mAh")).joinToString("\n")
        }.getOrElse { t("设备没有可用的 Root 权限，或本次授权未通过。","Root unavailable or permission denied.") }
        promise.resolve(response)
      }
    }
}
