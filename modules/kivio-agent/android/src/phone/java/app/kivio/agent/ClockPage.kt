package app.kivio.agent

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock

/** The two public display-only clock entry points. No time, label, skip-UI
 * flag or component is accepted from the caller. Resolve again at dispatch. */
internal object ClockPage {
  private const val prefix="clock-page/"
  private val destinations=setOf("timers","alarms")
  data class Offer(val token:String,val manual:Boolean)
  /** With controls off, a display-only system intent may still work. In
   * automatic mode the user must choose the main screen first. Never divert
   * a background goal, or save a receipt for an unobserved launch. */
  fun offer(step:GoalStep,app:TargetApp,entry:DeviceRoute.Entry):Offer? {
    if(entry==DeviceRoute.Entry.BACKGROUND || step.surface=="background")return null
    val token=handoff(step.copy(surface="visible"),app)?:return null
    return Offer(token,entry==DeviceRoute.Entry.OFFER)
  }
  fun handoff(step:GoalStep,app:TargetApp):String? {
    if(step.tool!="phone" || step.target!="clock" || step.surface!="visible" ||
      step.value !in destinations || step.lookup!=null || step.objective.isNotBlank() ||
      !TaskRouter.knownHandler("clock",app))return null
    return prefix+app.packageId+"/"+step.value
  }
  fun parse(token:String):Pair<String,String>? {
    if(!token.startsWith(prefix))return null
    val fields=token.removePrefix(prefix).split('/')
    if(fields.size!=2 || fields[1] !in destinations || !TaskRouter.knownHandler("clock",TargetApp(fields[0],"")))return null
    return fields[0] to fields[1]
  }
  fun show(context:Context,app:String,destination:String):Intent? {
    if(!TaskRouter.knownHandler("clock",TargetApp(app,"")))return null
    val action=when(destination){
      "timers"->AlarmClock.ACTION_SHOW_TIMERS
      "alarms"->AlarmClock.ACTION_SHOW_ALARMS
      else->return null
    }
    val intent=Intent(action).setPackage(app)
    val info=context.packageManager.resolveActivity(intent,android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?:return null
    if(!info.exported || !info.enabled || info.packageName!=app || !info.applicationInfo.enabled)return null
    if(!info.permission.isNullOrBlank() && context.checkSelfPermission(info.permission)!=android.content.pm.PackageManager.PERMISSION_GRANTED)return null
    return intent.setClassName(app,info.name)
  }
}
