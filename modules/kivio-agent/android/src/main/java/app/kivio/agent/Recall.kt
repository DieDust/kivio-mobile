package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * The planner can name a presentation preference, never write instructions.
 * Quotes for style preferences and contact text are never persisted.
 * Explicit preferences win. Soft hints are recallable, never promoted by count.
 */
internal object Recall {
  const val STYLES = "length=brief/detail,lang=zh/en/auto,compare=table/list,steps=list/prose,units=metric/imperial,code=first/explain,tone=direct/warm"
  const val RULE = "\n可选 remember:[[项,值,goal内逐字依据,强度]]，限本人回答偏好。明确长期用2，可能稳定用1，仅本次、引用、转述、机密或不希望记录则省略。可选 $STYLES。删除请引导用户在记忆摘要中查看并确认，不能声称已忘记。其他长期偏好按 note 收录。涉及查找或选择对象的任务，顶层显式给 learnChoice 布尔值。日常可复用的选择为 true，一次性、敏感、拒绝记忆或不确定时为 false。本机只在结果核实后记住选择标记。"
  data class Hint(val key:String,val value:String,val explicit:Boolean)
  private val vocabulary=mapOf(
    "length" to mapOf("brief" to "简短回答", "detail" to "详细回答"),
    "lang" to mapOf("zh" to "中文回答","en" to "英文回答","auto" to "跟随提问语言"),
    "compare" to mapOf("table" to "对比用表格","list" to "对比用列表"),
    "steps" to mapOf("list" to "步骤分点列出","prose" to "步骤用段落解释"),
    "units" to mapOf("metric" to "公制单位","imperial" to "英制单位"),
    "code" to mapOf("first" to "先给代码","explain" to "代码附解释"),
    "tone" to mapOf("direct" to "直说结论","warm" to "亲切语气")
  )

  fun valid(key:String,value:String)=vocabulary[key]?.containsKey(value)==true
  // Match on the preference's public labels, never on a user's saved
  // value, so a query cannot discover unrelated settings by guessing.
  fun relatedPreferences(question:String):Set<String>{
    val labels=vocabulary.flatMap{(key,options)->
      options.values.map{MemoryShelf.Entry(key,it,"",topic=key)}
    }
    return MemoryShelf.matching(question,labels,true).mapTo(mutableSetOf()){it.id}
  }
  // An optional malformed suggestion must never cause a planner retry.
  fun extract(rows:JSONArray?,goal:String):List<Hint>{
    if(rows==null || rows.length() !in 1..4 || !MemoryPolicy.mayLearn(goal))return emptyList()
    val hints=mutableListOf<Hint>()
    for(i in 0 until rows.length()){
      val row=rows.optJSONArray(i)?:continue
      if(row.length()!=4)continue
      val k=row.opt(0) as? String?:continue
      val v=row.opt(1) as? String?:continue
      val quote=row.opt(2) as? String?:continue
      val level=row.opt(3) as? Number?:continue
      if(quote.trim().length !in 2..100 || !goal.contains(quote) || level.toString() !in setOf("1","2"))continue
      if(!valid(k,v))continue // Only a confirmed edit may remove an existing preference.
      hints+=Hint(k,v,level.toInt()==2)
    }
    return hints.filter{hint->hints.count{it.key==hint.key}==1}
  }

  class Book(raw:String?,private val now:Long){
    private val root=raw?.let{runCatching{JSONObject(it)}.getOrNull()}?:JSONObject()
    private fun section(key:String)=root.optJSONObject(key)?:JSONObject().also{root.put(key,it)}
    private val prefs=section("preferences")
    private val tentative=section("tentative")
    val archive=MemoryShelf.Archive(section("notes"))
    // Keep the original on-disk key for upgrades and the existing clear action.
    private val matches=section("friends")
    private fun JSONObject.live(key:String,days:Int)=optJSONObject(key)?.takeIf{
      now-it.optLong("at") in 0..(days*86400000L)
    }
    init{
      for((list,days) in listOf(prefs to 365,tentative to 30,matches to 45))
        for(key in list.keys().asSequence().toList())if(list.live(key,days)==null)list.remove(key)
    }
    fun encoded()=root.toString()
    fun labels():Map<String,String> = vocabulary.mapNotNull{(k,m)->
      val v=prefs.optJSONObject(k)?.optString("value")?:return@mapNotNull null
      if(v in m)k to v else null
    }.toMap()
    fun tentativeItems()=vocabulary.mapNotNull{(key,options)->
      val item=tentative.optJSONObject(key)?:return@mapNotNull null
      val label=options[item.optString("value")]?:return@mapNotNull null
      if(prefs.has(key))null else MemoryShelf.Entry("hint-"+key,label,label,item.optLong("at"),manual=true)
    }
    fun instructions(overrides:List<Hint> = emptyList()):String{
      val text=labels().filterKeys{k->overrides.none{it.key==k}}.map{(k,v)->vocabulary[k]?.get(v)}
      return if(text.isEmpty())"" else "\n相关时可用的表达偏好（本次要求优先）："+text.joinToString("、")
    }
    fun applyHints(hints:List<Hint>,turn:String):Boolean{
      var changed=false
      for(h in hints){
        val k=h.key
        if(k !in vocabulary)continue
        if(h.explicit && h.value=="forget"){forget(k);changed=true;continue}
        if(h.value !in vocabulary.getValue(k))continue
        val old=prefs.optJSONObject(k)
        if(!h.explicit && old?.optBoolean("explicit")==true)continue
        if(!h.explicit){
          tentative.put(k,JSONObject().put("value",h.value).put("at",now).put("turn",turn))
        }else{
          tentative.remove(k)
          prefs.put(k,JSONObject().put("value",h.value).put("at",now).put("explicit",h.explicit))
        }
        changed=true
      }
      return changed
    }
    fun forget(k:String){
      if(k.startsWith("note-"))return archive.forget(k)
      when(k){
        "friends"->matches.keys().asSequence().toList().forEach{matches.remove(it)}
        in vocabulary->{prefs.remove(k);tentative.remove(k)}
        else->error("unknown memory")
      }
    }
    fun publicState():JSONObject{
      val current=labels()
      val rows=vocabulary.mapNotNull{(k,options)->
        val value=current[k]?:tentative.optJSONObject(k)?.optString("value")
        if(value !in options)return@mapNotNull null
        JSONObject().put("key",k).put("value",value).put("explicit",current.containsKey(k))
          .put("at",(prefs.optJSONObject(k)?:tentative.optJSONObject(k))?.optLong("at")?:0L)
      }
      return JSONObject().put("friends",matches.length()).put("items",JSONArray(rows)).put("notes",archive.view())
    }
    fun rememberChoice(queryTag:String,selectedTag:String){
      require(queryTag.length==64 && selectedTag.length==64)
      matches.put(queryTag,JSONObject().put("picked",selectedTag).put("at",now))
      if(matches.length()>24)matches.remove(matches.keys().asSequence().minByOrNull{matches.getJSONObject(it).optLong("at")}!!)
    }
    val noChoices get()=matches.length()==0
    fun known(queryTag:String)=matches.has(queryTag)
    fun suggested(queryTag:String,optionTags:List<String>):Int{
      val match=matches.optJSONObject(queryTag)?.optString("picked")?:return -1
      return optionTags.indices.singleOrNull{optionTags[it]==match}?:-1
    }
  }
}
