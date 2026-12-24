package app.kivio.agent

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat

/** Only the system decides whether and where it surfaces an ongoing task. */
internal object LiveStatus {
  fun settings(context:Context):android.content.Intent?{
    if(Build.VERSION.SDK_INT<36)return null
    val intent=android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
      .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName)
    return intent.takeIf { it.resolveActivity(context.packageManager)!=null }
  }

  fun canPromote(context:Context):Boolean {
    if(Build.VERSION.SDK_INT<36)return false
    val nm=context.getSystemService(NotificationManager::class.java)
    return runCatching { nm.areNotificationsEnabled() && nm.canPostPromotedNotifications() &&
      (nm.getNotificationChannel(PhoneActions.TASK_CHANNEL)?.importance ?: NotificationManager.IMPORTANCE_LOW) >=
        NotificationManager.IMPORTANCE_LOW }.getOrDefault(false)
  }

  fun task(approval:Boolean,paused:Boolean,steps:Int) = when {
    approval -> "待确认"
    paused -> "已暂停"
    steps>0 -> "第 ${steps.coerceAtMost(999)} 步"
    else -> "执行中"
  }

  fun apply(context:Context,builder:Notification.Builder,short:String?=null) {
    builder.setSmallIcon(R.drawable.kivio_status)
      .setOngoing(true).setOnlyAlertOnce(true)
      .setVisibility(Notification.VISIBILITY_PRIVATE)
      .setCategory(Notification.CATEGORY_PROGRESS)
    if(Build.VERSION.SDK_INT>=31)builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
    // Android 16.0 already understands the extra. The platform setter arrived in 16 QPR2.
    if(Build.VERSION.SDK_INT>=36 && short!=null &&
      context.getSharedPreferences("kivio-device",0).getString("island","1")!="0" && canPromote(context)) {
      builder.setShortCriticalText(short)
      builder.extras.putBoolean(NotificationCompat.EXTRA_REQUEST_PROMOTED_ONGOING,true)
    }
  }
}
