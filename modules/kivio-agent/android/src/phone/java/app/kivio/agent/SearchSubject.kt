package app.kivio.agent

import org.json.JSONObject

/** Grant just one exact search string for one bound app and unchanged goal.
 * The Android editor and window still have to match at dispatch. */
internal class SearchSubject private constructor(
  private val subject:DeviceSubject,private val packageId:String,private val request:String
){
  fun matches(app:String,goal:String,value:String)=
    app==packageId && goal==request && value==subject.name

  fun json()=JSONObject().put("name",subject.name).put("playback",subject.playback)

  companion object {
    fun bind(subject:DeviceSubject,profile:String,goal:String,app:TargetApp):SearchSubject? {
      if(!subject.matches(profile,goal) || app.packageId.isBlank() ||
         !app.title.equals(subject.target,true) && !NavigationGoal.alias(app,subject.target) ||
         MessageChannel.aliases.any{it.packageId==app.packageId} ||
         listOf("mail","social","files","gallery","notes","calendar").any{TaskRouter.knownHandler(it,app)} ||
         !NavigationGoal.safe(subject.name) || !PublicQuery.safeRecoveryText(subject.name) ||
         !PublicQuery.safeRecoveryRequest(goal))return null
      return SearchSubject(subject,app.packageId,goal)
    }
  }
}
