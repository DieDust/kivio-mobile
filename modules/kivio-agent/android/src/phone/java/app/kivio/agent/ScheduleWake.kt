package app.kivio.agent

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** One alarm, always for the nearest enabled schedule. The handler is a
 * non-waking fast path while this process is alive. Both go through the
 * same durable claim, so a second delivery can never repeat a finished run. */
internal object ScheduleWake {
  private val live=Handler(Looper.getMainLooper())
  private val tag=Any()
  private var target:Long?=null
  private var precise=false

  fun exact(context:Context):Boolean = Build.VERSION.SDK_INT<31 ||
    runCatching{context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()}.getOrDefault(false)

  fun schedule(context:Context,at:Long?,force:Boolean):Boolean{
    val allow=exact(context)
    if(!force && target!=null && target==at && precise==allow)return true
    live.removeCallbacksAndMessages(tag)
    val manager=context.getSystemService(AlarmManager::class.java)
    val alarm=PendingIntent.getBroadcast(context,0,Intent(context,ScheduleWakeReceiver::class.java),
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    target=null
    if(at==null){
      manager.cancel(alarm)
      return true
    }
    val delay=(at-System.currentTimeMillis()).coerceAtLeast(0)
    if(delay>0)live.postAtTime({PhoneSchedules.wake(context)},tag,SystemClock.uptimeMillis()+delay)
    val success=runCatching{
      if(allow)manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,alarm)
      else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,alarm)
    }.recoverCatching{
      manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,alarm)
    }.isSuccess
    if(success){target=at;precise=allow}
    return success
  }
}

class ScheduleWakeReceiver:BroadcastReceiver(){
  override fun onReceive(context:Context,intent:Intent){
    val result=goAsync()
    PhoneSchedules.wake(context.applicationContext){result.finish()}
  }
}
