package app.kivio.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context

/** Separate from the ongoing display service, which disappears on release.
 * No app, contact, query, chat ID, screenshot or message content is published. */
internal object TaskReceipt {
  private const val CHANNEL="kivio-task-results"
  private const val ID=42891

  fun completed(context:Context,chat:String,steps:Int){
    val app=context.applicationContext
    android.os.Handler(android.os.Looper.getMainLooper()).post {
      if(ReviewHub.focused(chat) || !PhoneActions.taskNotifications(app))return@post
      runCatching {
        val manager=app.getSystemService(NotificationManager::class.java)
        val channel=NotificationChannel(CHANNEL,app.uiText("任务结果","Task results"),NotificationManager.IMPORTANCE_HIGH)
        channel.lockscreenVisibility=Notification.VISIBILITY_SECRET
        manager.createNotificationChannel(channel)
        val launch=app.packageManager.getLaunchIntentForPackage(app.packageName)?:return@runCatching
        val open=PendingIntent.getActivity(app,ID,launch,PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val body=if(steps>1)app.uiText("已核对 ${steps} 项，点按返回 Kivio","$steps items checked. Tap to return to Kivio.")
          else app.uiText("结果已保存在对话中，点按返回 Kivio","Result saved in chat. Tap to return to Kivio.")
        manager.notify(ID,Notification.Builder(app,CHANNEL).setSmallIcon(R.drawable.kivio_status)
          .setContentTitle(app.uiText("Kivio · 任务完成","Kivio · Task complete"))
          .setContentText(body).setVisibility(Notification.VISIBILITY_SECRET)
          .setCategory(Notification.CATEGORY_STATUS).setContentIntent(open)
          .setAutoCancel(true).setTimeoutAfter(120000).build())
      }
    }
  }
}
