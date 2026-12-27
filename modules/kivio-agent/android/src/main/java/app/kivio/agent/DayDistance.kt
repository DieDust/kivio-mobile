package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** An inert choice over two checked operands. The owner can select a
 * distance, never supply a date, a duration, a URL or a new operation. */
internal class DayDistance private constructor(private val rows:List<Pair<String,String>>){
  fun choose(subject:String,prompt:String,decide:(JSONObject)->String):String?{
    val question=JSONObject().put("previousQuestion",subject).put("update",prompt)
      .put("checked",JSONArray(rows.map{(key,day)->JSONObject().put("key",key).put("date",day)}))
    val raw=decide(question)
    val reply=runCatching{PlanWire.envelope(raw) as? JSONObject}.getOrNull()?:return null
    val keys=reply.optJSONArray("days")?:return null
    if(reply.length()!=1 || keys.length()!=2 || setOf(keys.opt(0),keys.opt(1))!=rows.map{it.first}.toSet())return null
    val days=RecentDialogue.distance(rows[0].second,rows[1].second)
    return if(prompt.any{it in '\u4e00'..'\u9fff'})"相隔 $days 天。"
      else if(days==1L)"1 day apart." else "$days days apart."
  }

  companion object {
    const val REVIEW="""结合 previousQuestion 理解本轮 update。若只需给出 checked 中两项相隔的自然日数，用 {"days":["第一项的key","第二项的key"]} 选出两项，由本机计算并直接回答。若对象不符、另有要求或需要其他操作，返回 {}。"""
    fun checked(rows:List<Pair<String,String>>):DayDistance?{
      if(rows.size!=2 || rows[0].first==rows[1].first ||
          rows.any{(key,day)->ReleaseEvidence.versions(key)!=setOf(key) || ReleaseDates.cell(day)!=day})return null
      return DayDistance(rows.toList())
    }
  }
}
