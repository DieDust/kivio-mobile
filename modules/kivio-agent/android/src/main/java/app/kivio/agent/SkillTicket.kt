package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** The wake window can edit a single recipe from its own completed turn. */
internal data class SkillTicket(
  val owner:OverlayReply.Owner,
  val scope:String,
  val revision:Int,
  val source:String,
  val row:String,
  val saved:Boolean,
  val online:Boolean,
  val review:Boolean,
) {
  fun check(mode:String,draft:JSONObject)=JSONObject().put("mode",mode).put("draft",draft)
    .put("scope",scope).put("revision",revision).toString()

  fun apply(book:JSONObject,proposal:JSONObject,merge:Boolean):JSONObject {
    require(book.getString("scope")==scope && book.getInt("revision")==revision)
    val before=JSONObject(row)
    val key=before.getString("id")
    val next=JSONObject(book.toString())
    val list=next.getJSONArray("custom")
    val rows=List(list.length()){list.getJSONObject(it)}
    val id=proposal.getString("id")
    val old=rows.firstOrNull{it.getString("id")==id}
    if (merge) {
      require(old!=null && key!=id)
      val disabled=next.getJSONArray("disabled")
      val off=List(disabled.length()){disabled.getString(it)}
      require(!saved || (id in off)==(key in off))
      next.put("disabled",JSONArray(off.filterNot{it==key})).put("merge",true)
    }else require(key==id && (old!=null)==saved)
    val item=JSONObject((old?:before).toString())
    for(field in listOf("name","brief","instructions","starter"))item.put(field,proposal.getString(field))
    val aliases=listOfNotNull(old,before).flatMap{skill->
      val also=skill.optJSONArray("also")?:JSONArray()
      listOf(skill.optString("from"))+List(also.length()){also.getString(it)}
    }.filter{it.isNotEmpty()}.distinctBy(SkillRecipes::identity)
    require(aliases.any{SkillRecipes.same(it,source)})
    item.put("from",aliases.first()).put("also",JSONArray(aliases.drop(1)))
    val survivors=rows.filterNot{merge && it.getString("id")==key}
    require(survivors.none{it.getString("id")!=id && SkillRecipes.matches(it,source)})
    val updated=if(old==null)listOf(item)+survivors else survivors.map{if(it.getString("id")==id)item else it}
    require(updated.size<=24){"最多可保留 24 个个人技能"}
    return next.put("custom",JSONArray(updated))
  }

  companion object{
    fun create(reply:OverlayReply,turn:JSONObject,book:JSONObject,online:Boolean):SkillTicket?{
      val owner=reply.owner?:return null
      if (reply.complete!=true || turn.has("error") || turn.has("action") ||
        (!turn.isNull("task") && !turn.optBoolean("reported")) ||
        reply.receipts.any{it.state in setOf("failed","empty","running")})return null
      val method=turn.optJSONArray("procedure")?:return null
      if(method.length() !in 1..9)return null
      val codes=List(method.length()){method.optString(it)}
      val template=SkillRecipes.make(codes)?:return null
      val saved=SkillRecipes.equivalent(book,codes)
      val source=SkillRecipes.identity(codes.joinToString("|"))
      val value=saved?:template.put("id","mine-"+UUID.randomUUID()).put("from",source)
      return SkillTicket(owner,book.getString("scope"),book.getInt("revision"),source,value.toString(),
        saved!=null,online,book.getJSONArray("custom").length()>if(saved!=null)1 else 0)
    }
  }
}
