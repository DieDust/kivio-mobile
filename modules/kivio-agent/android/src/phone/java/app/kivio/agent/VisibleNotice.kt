package app.kivio.agent

import android.app.*
import android.content.*
import android.net.Uri
import java.util.UUID

/** Non-exported, per-run actions. A stale notification cannot operate on another task. */
class VisibleNoticeControl:BroadcastReceiver(){
  override fun onReceive(context:Context,intent:Intent){
    val id=intent.data?.lastPathSegment ?: return
    ClickService.live.get()?.controlVisible(id,intent.action.orEmpty())
  }
}

private const val NOTICE=3406
private const val CHANNEL=PhoneActions.TASK_CHANNEL

/** PendingIntent identities stay stable across progress changes within a
 * run. Only a finished task may open an Activity on the current display. */
internal class VisibleNotification(private val context:Context,private val pausable:Boolean) {
  val id=UUID.randomUUID().toString()
  private val flags=PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
  var paused=false
    private set

  fun setHold(value:Boolean):Boolean{
    if(!pausable || paused==value)return false
    paused=value
    return true
  }

  private fun pending(action:String):PendingIntent {
    val intent=Intent(context,VisibleNoticeControl::class.java).setAction(action)
      .setData(Uri.parse("kivio-task://visible/$id"))
    return PendingIntent.getBroadcast(context,0,intent,flags)
  }
  private fun control(action:String,title:String)=Notification.Action.Builder(null,title,pending(action)).build()
  private fun builder()=Notification.Builder(context,CHANNEL).apply {
    setSmallIcon(R.drawable.kivio_status)
    setOnlyAlertOnce(true)
    setVisibility(Notification.VISIBILITY_PRIVATE)
    setShowWhen(false)
  }
  fun running(title:String,label:String):Notification{
    val b=builder().setContentTitle(title)
      .setContentIntent(pending("preview"))
      .setContentText(if(paused)context.uiText("请在原应用中继续","Resume in the original app")
        else context.uiText("轻点查看进度 · 请保持目标应用在前台","Tap for progress · Keep the target app open"))
      .setTimeoutAfter(150000L)
    LiveStatus.apply(context,b,label.take(7))
    if(pausable)b.addAction(if(paused)control("resume",context.uiText("继续","Resume"))
      else control("pause",context.uiText("暂停","Pause")))
    b.addAction(control("stop",context.uiText("停止","Stop")))
    return b.build()
  }
  fun finished(title:String):Notification{
    val done=builder().setContentTitle("Kivio · $title")
      .setContentText(context.uiText("点按返回 Kivio","Tap to return to Kivio")).setTimeoutAfter(5500L).setAutoCancel(true)
    context.packageManager.getLaunchIntentForPackage(context.packageName)?.let{
      done.setContentIntent(PendingIntent.getActivity(context,NOTICE,it,flags))
    }
    return done.build()
  }
}

internal class VisibleNotice(private val service:ClickService,pausable:Boolean) {
  private val notification=VisibleNotification(service,pausable)
  val id get()=notification.id
  val paused get()=notification.paused
  private val manager=service.getSystemService(NotificationManager::class.java)
  private var last=""
  private var published=false
  private var recent="准备中"
  private var progress=""
  private val peek=VisiblePeek(service)
  val previewing get()=peek.showing

  fun preview(){
    if(!published || last.isBlank())return
    peek.show(last)
  }

  fun setHold(value:Boolean){
    if(!notification.setHold(value))return
    peek.dismiss()
    update(if(value)recent else service.uiText("核对页面","Checking page"),progress)
  }

  // The caller supplies a fixed phase and counters only. No app content or prompt text.
  fun update(stage:String,number:String=progress) {
    recent=stage
    progress=number
    val label=if(paused)service.uiText("已暂停","Paused") else stage
    val title=listOf("Kivio",number,label).filter {it.isNotBlank()}.joinToString(" · ")
    if(last==title)return
    last=title
    runCatching {
      if(!PhoneActions.taskNotifications(service))return
      if(manager.getNotificationChannel(CHANNEL)==null)
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"手机任务",NotificationManager.IMPORTANCE_LOW))
      manager.notify(NOTICE,notification.running(title,label))
      published=true
    }
  }

  fun finish(announce:Boolean,completed:Boolean,partial:Boolean=false,messageOutcome:String?=null) {
    peek.dismiss()
    if(!published)return
    published=false
    runCatching {
      manager.cancel(NOTICE)
      if(announce && PhoneActions.taskNotifications(service)){
        val title=when(messageOutcome){
          "unverified"->service.uiText("发送结果待核实","Send unverified")
          "failed"->service.uiText("应用提示发送失败","App reported a send failure")
          else->if(partial)service.uiText("部分完成","Partially complete")
            else if(completed)service.uiText("任务完成","Task complete") else service.uiText("已停止","Stopped")
        }
        manager.notify(NOTICE,notification.finished(title))
      }
    }
  }
}
