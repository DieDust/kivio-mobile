package app.kivio.agent

import org.json.JSONObject

/** An exact repeat can reuse a verified field list, never its previous
 * values. No general GoalPlan, screen action, app or argument can be read
 * from this cache. Equality tags are made on the device by PhoneRecall. */
internal class ReadingShortcut private constructor(private val tag:String) {
  private fun fields(source:String):List<String>? {
    val parts=source.split('|')
    return parts.takeIf{it.size in 1..DeviceReadings.all.size && it.distinct()==it &&
      it.all(DeviceReadings.all::contains)}
  }
  fun lookup(book:JSONObject,now:Long=System.currentTimeMillis()):GoalPlan? {
    if(!book.optBoolean("remember"))return null
    val patterns=book.optJSONArray("patterns")?:return null
    val hits=(0 until minOf(12,patterns.length())).mapNotNull{i->
      val item=patterns.optJSONObject(i)?:return@mapNotNull null
      val entry=item.optJSONObject("reading")?:return@mapNotNull null
      if(item.optInt("count")<=0 || !live(entry,now) || entry.optString("tag")!=tag)return@mapNotNull null
      val order=entry.optString("fields")
      val fields=fields(order)?:return@mapNotNull null
      if(!SkillRecipes.same(order,item.optString("key")))return@mapNotNull null
      GoalPlan(listOf(GoalStep("status",value=fields.joinToString(","))))
    }
    return hits.singleOrNull()
  }

  // At most one tag per procedure, in the existing bounded list. Replacing
  // a reading removes any earlier, conflicting association with this input.
  fun record(book:JSONObject,codes:List<String>,now:Long=System.currentTimeMillis()) {
    if(!book.optBoolean("remember"))return
    val order=codes.joinToString("|")
    if(fields(order)!=codes)return
    val patterns=book.optJSONArray("patterns")?:return
    val newest=patterns.optJSONObject(0)?:return
    if(!SkillRecipes.same(order,newest.optString("key")))return
    for(i in 0 until minOf(12,patterns.length())){
      val item=patterns.optJSONObject(i)?:continue
      val old=item.optJSONObject("reading")?:continue
      if(!live(old,now) || old.optString("tag")==tag)item.remove("reading")
    }
    newest.put("reading",JSONObject().put("fields",order).put("tag",tag).put("at",now))
  }

  companion object {
    const val RULE="\n仅当当前原话独立、明确要求读取指定的实时设备字段，重复原话时也无需任何上文才能确定相同字段，可在 status 顶层加 repeatReading=true。省略对象、依赖上下文、比较或分析时不要加。"
    private const val LIFETIME=7L*86400000
    private val validTag=Regex("[a-f0-9]{64}")
    fun live(item:JSONObject,now:Long):Boolean {
      val saved=item.optLong("at",-1)
      return saved>0L && now>=saved && now-saved<LIFETIME
    }
    fun prepare(book:JSONObject,request:String,eligible:Boolean,sign:(String)->String):ReadingShortcut? {
      if(!eligible || !book.optBoolean("remember") || request.length !in 1..160 ||
        request.isBlank() || request.any(Char::isISOControl))return null
      val tag=runCatching{sign(request)}.getOrNull()?.takeIf(validTag::matches)?:return null
      return ReadingShortcut(tag)
    }
  }
}
