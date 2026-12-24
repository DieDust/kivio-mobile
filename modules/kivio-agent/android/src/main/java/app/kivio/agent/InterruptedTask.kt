package app.kivio.agent

import org.json.JSONObject

/** A process restart has no surviving display lease or one-use approvals.
 * Keep the turn for inspection, never recreate a task from persisted text. */
internal object InterruptedTask {
  fun running(turn:JSONObject)=turn.optString("task").isNotBlank() && !turn.optBoolean("reported")
  fun recover(turn:JSONObject):Boolean {
    if(!running(turn))return false
    turn.put("reported",true).put("completed",false)
    val web=turn.optString("webResult")
    turn.remove("webResult")
    turn.put("text",if(turn.has("messagePolicy"))
      "发送进度已中断，请先查看原应用，避免重复发送。"
      else listOf(web,"上次手机任务已中断，没有自动重试。").filter{it.isNotBlank()}.joinToString("\n\n"))
    turn.remove("retryTask")
    return true
  }
}
