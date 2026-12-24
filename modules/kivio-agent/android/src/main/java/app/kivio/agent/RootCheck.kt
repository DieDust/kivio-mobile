package app.kivio.agent

import android.content.Context
import android.content.SharedPreferences
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A successful check describes this process only. Never interpret a banner or stderr as an identity. */
internal object RootCheck {
  const val command = "printf '\\nKIVIO_UID=%s\\n' \"$(/system/bin/id -u)\""
  private const val marker = "KIVIO_UID="
  fun payload(text:String):String? {
    val lines=text.lineSequence().map { it.trimEnd() }.toList()
    val pos=lines.indexOfFirst{it.startsWith(marker)}
    if(pos<0 || lines[pos]!=marker+"0")return null
    return lines.drop(pos+1).joinToString("\n").trim()
  }

  // A running task or a one-time diagnostic can verify its own process.
  // It must not restore an older preference after a failed user recheck.
  private fun editor(context:Context)=context.getSharedPreferences("kivio-device",0).edit()
  fun remember(context:Context) {
    editor(context).putLong("root-checked-at",System.currentTimeMillis()).apply()
  }

  // Only the user's explicit check changes the preference for later tasks.
  // Timeouts give no answer. Do not invalidate the last good check on a timeout
  // or change a running task's display lease.
  internal fun recordCheck(edit:SharedPreferences.Editor,result:String,now:Long) {
    when(result){
      "verified" -> edit.putBoolean("root-approved-before",true).putLong("root-checked-at",now).apply()
      "missing","unverified" -> edit.remove("root-approved-before").apply()
    }
  }

  @Synchronized fun check(context:Context):String = probe().also {
    recordCheck(editor(context),it,System.currentTimeMillis())
  }

  private fun probe():String {
    val process=try { ProcessBuilder("su","-c",command).redirectErrorStream(true).start() }
      catch(_:IOException){return "missing"} catch(_:SecurityException){return "unverified"}
    return try {
      val buffer=StringBuffer()
      val reader=thread(name="Kivio-RootCheck", isDaemon=true){
        runCatching { process.inputStream.bufferedReader().use { stream ->
          val chunk=CharArray(512)
          while(true){
            val n=stream.read(chunk)
            if(n<0)break
            if(buffer.length<16384)buffer.append(chunk,0,n)
          }
        } }
      }
      if(!process.waitFor(30,TimeUnit.SECONDS))return "timeout"
      reader.join(1000)
      if(reader.isAlive || process.exitValue()!=0 || payload(buffer.toString())==null)return "unverified"
      "verified"
    } finally {
      if(process.isAlive)process.destroyForcibly()
      runCatching{process.inputStream.close()}
    }
  }
}
