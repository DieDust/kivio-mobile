package app.kivio.agent

import android.content.Context

/** The lightweight desktop companion has no local execution engine. */
@Suppress("UNUSED_PARAMETER")
internal object PhoneSchedules {
  fun resume(context:Context)=Unit
  fun command(context:Context,op:String,body:String):String=error("Mobile agent is not installed")
}
