package app.kivio.agent

import android.app.Activity
import android.content.Context

// The PC companion has neither the Shizuku client nor a virtual display.
internal object ConnectionPermission {
  fun status(context:Context,profile:String)=org.json.JSONObject().put("shizuku","unavailable")
  fun checkRoot(context:Context)="missing"
  fun requestRoot(context:Context)=false
  fun menuScope(context:Context)="{\"verified\":false,\"granted\":0,\"total\":0,\"missing\":[]}"
  fun requestMenuScope(activity:Activity,expected:List<String>,resolve:(String)->Unit)=resolve("disconnected")
  fun manageModule(activity:Activity):Unit=error("Unavailable")
  fun control(activity:Activity,kind:String,id:String):Unit=error("Unavailable")
  fun open(activity:Activity):Unit=error("Unavailable")
}
