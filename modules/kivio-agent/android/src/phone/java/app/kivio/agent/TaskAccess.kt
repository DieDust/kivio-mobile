package app.kivio.agent

import android.content.Context

/** Each saved provider has an opaque, regenerated id. An edit cannot inherit
 * consent for a different endpoint. Older text-only consent stays text-only. */
internal class TaskAccess(context:Context){
  private val prefs=context.getSharedPreferences("kivio-device",0)
  private val once=TaskConsent()
  private fun saved(id:String)=id.isNotBlank() && prefs.getBoolean("task-access-$id",false)
  fun granted(id:String)=id==OFFLINE || saved(id) || once.images(id)
  fun text(id:String)=granted(id) || once.text(id) || id.isNotBlank() && (prefs.getString("element-provider","")==id || prefs.getBoolean("task-text-$id",false))
  // A prior secondary-display grant says nothing about foreground data.
  fun visible(id:String):String=when{
    id==OFFLINE->"device"
    id.isBlank()->""
    prefs.getBoolean("visible-image-$id",false) && automatic() && android.os.Build.VERSION.SDK_INT>=34->"image"
    prefs.getBoolean("visible-text-$id",false)->"text"
    else->"once"
  }
  fun visible(id:String,text:Boolean,images:Boolean){
    require(id.isNotBlank() && id!=OFFLINE && (!images || text && android.os.Build.VERSION.SDK_INT>=34))
    prefs.edit().putBoolean("visible-text-$id",text).putBoolean("visible-image-$id",images).apply()
  }
  fun valid(ticket:SetupTicket)=when(ticket.sharing){
    "once"->ticket.profile.isNotBlank() && ticket.profile!=OFFLINE
    "device"->ticket.profile==OFFLINE
    "text"->visible(ticket.profile) in setOf("text","image")
    "image"->visible(ticket.profile)=="image"
    else->false
  }
  fun automatic()=prefs.getString("screenMode","auto")=="auto"
  fun vision(id:String)=id!=OFFLINE && granted(id) && automatic()
  fun allow(id:String,remember:Boolean,images:Boolean){
    if(id.isBlank()||id==OFFLINE)return
    if(remember)prefs.edit().putBoolean(if(images)"task-access-$id" else "task-text-$id",true).apply()
    else once.allow(id,images)
  }
  fun clear(){once.clear()}
  fun revoke(id:String){
    once.clear()
    val edit=prefs.edit().remove("task-access-$id").remove("task-text-$id")
    if(prefs.getString("element-provider","")==id)edit.remove("element-provider")
    edit.apply()
  }
}
