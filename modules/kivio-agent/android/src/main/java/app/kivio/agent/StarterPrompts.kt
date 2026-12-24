package app.kivio.agent

import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

/** One device-wide allowance shared by automatic home and project suggestions.
 * Persist before dispatch, including failed calls. Manual project actions
 * require the same consent but do not consume or reset this allowance. */
internal class StarterBudget(private val previous:()->Long,private val save:(Long)->Boolean,
                             private val now:()->Long=System::currentTimeMillis){
  @Synchronized fun claim(enabled:Boolean,manual:Boolean):Boolean{
    if(!enabled)return false
    if(manual)return true
    val time=now()
    val last=previous()
    if(last>time){
      // A corrected device clock must not suppress suggestions indefinitely.
      save(time)
      return false
    }
    return (last==0L || time-last>=600_000L) && save(time)
  }
}

/** Three editable suggestions for the empty phone conversation. The local
 * scope, raw notes, names, prior prompts and skill text stay on the phone.
 * Only a closed vocabulary of categories and confirmed preferences crosses
 * the provider boundary. A response has no tool or execution capability. */
internal object StarterPrompts {
  private val topics=setOf("search","read","compare","write","translate","plan","review","debug","code",
    "files","clock","calculate","chart","organize")
  private val groups=mapOf(
    "阅读" to "read","学习" to "read","reading" to "read","写作" to "write","writing" to "write",
    "翻译" to "translate","translation" to "translate","项目规划" to "plan","计划" to "plan","planning" to "plan",
    "编程" to "code","开发" to "code","programming" to "code","调试" to "debug","debugging" to "debug",
    "数据分析" to "chart","data analysis" to "chart","图表" to "chart",
    "调研" to "search","资料检索" to "search","research" to "search","整理" to "organize"
  )
  private val unsafe=Regex("""(?i)[\p{Cc}\p{Cf}<>@]|https?://|\b(?:www\.|javascript:|password|api.?key|bearer|token|passcode|otp)\b|密码|验证码|密钥|\d{7}""")
  private const val leading="#/!@*{[\u0060"
  private val han=Regex("""[\u3400-\u9fff]""")
  private val latin=Regex("[a-zA-Z]")
  const val RULE="""你在为手机上的一个新对话拟三条可编辑的开场提问。仅返回 {"actions":["…","…","…"]}。lang 是界面语言，zh 用自然中文，尽量12到26字，en 用自然英文，尽量45到65字符。每条独立完整、具体、互不重复，不编号、不用链接或占位符。
topics 是本地汇总的常见任务类型，优先参考靠前的类型，preferences 是已确认的表达偏好。结合这些线索推荐三个不同的有用任务。不要提到记忆、标签、算法或用户名，不虚构已有文件、联系人、日程或已经读取过的信息。不要索取隐私、生成交易、发送消息或给设备下破坏性指令。不执行任何操作。"""
  fun input(raw:String,scope:String,generation:Long,memory:JSONObject):String?{
    if(raw.length !in 2..1600 || generation<0)return null
    val request=runCatching{PlanWire.envelope(raw) as? JSONObject}.getOrNull()?:return null
    if(request.length()!=4 || request.opt("memoryScope")!=scope ||
      request.opt("generation").let{it !is Int && it !is Long || (it as Number).toLong()!=generation})return null
    val lang=request.opt("lang") as? String?:return null
    if(lang!="zh" && lang!="en")return null
    val ranked=linkedSetOf<String>()
    val requested=request.optJSONArray("topics")?:return null
    if(requested.length()>6)return null
    for(i in 0 until requested.length()){
      val topic=requested.opt(i) as? String?:return null
      if(topic !in topics || !ranked.add(topic))return null
    }
    val preferences=JSONObject()
    memory.optJSONArray("items")?.let{list->
      for(i in 0 until minOf(list.length(),12)){
        val item=list.optJSONObject(i)?:continue
        if(item.opt("explicit")!=true)continue
        val key=item.optString("key")
        val value=item.optString("value")
        if(Recall.valid(key,value))preferences.put(key,value)
      }
    }
    // Only exact category labels give the model a hint. Never forward a
    // free-form label, even if a person or account is mentioned in it.
    memory.optJSONArray("notes")?.let{list->
      for(i in 0 until minOf(list.length(),16)){
        val name=list.optJSONObject(i)?.optString("topic")?.trim()?.lowercase()?:continue
        groups[name]?.let{ranked.add(it)}
      }
    }
    if(ranked.isEmpty() && preferences.length()==0)return null
    return JSONObject().put("lang",lang).put("topics",JSONArray(ranked.take(6))).put("preferences",preferences).toString()
  }
  /** Rebuild the phone project payload from the same closed category list.
   * No local scope, conversation title or project name enters the SDK. */
  fun projectInput(raw:String,scope:String,generation:Long):String?{
    if(raw.length !in 2..1400)return null
    val data=runCatching{PlanWire.envelope(raw) as? JSONObject}.getOrNull()?:return null
    val kind=data.remove("kind") as? String?:return null
    if(kind!="project" && kind!="set")return null
    val values=JSONObject(input(data.toString(),scope,generation,JSONObject())?:return null)
    val lang=values.getString("lang")
    val topics=values.getJSONArray("topics")
    if(topics.length() !in 1..3)return null
    val recent=JSONArray()
    for(i in 0 until topics.length())recent.put(JSONArray(listOf(topics.getString(i),"")))
    return JSONObject().put("lang",lang).put("kind",kind)
      .put("project",if(lang=="zh")"本机项目" else "Local project")
      .put("recent",recent).put("todo",JSONArray()).toString()
  }
  fun read(content:String,lang:String):String?{
    if(content.length !in 10..1800 || lang !in setOf("zh","en"))return null
    val obj=runCatching{PlanWire.envelope(content) as? JSONObject}.getOrNull()?:return null
    if(obj.length()!=1)return null
    val list=obj.optJSONArray("actions")?.takeIf{it.length()==3}?:return null
    val seen=mutableSetOf<String>()
    val actions=JSONArray()
    for(i in 0..2){
      val value=(list.opt(i) as? String)?.trim()?:return null
      if(value.length !in 5..96 || unsafe.containsMatchIn(value) || value.first() in leading ||
         han.containsMatchIn(value)!=(lang=="zh") || lang=="en" && !latin.containsMatchIn(value))return null
      val key=Normalizer.normalize(value,Normalizer.Form.NFC).lowercase().replace(Regex("""\s+""")," ")
        .trimEnd('?','!','.','。','？','！',' ')
      if(key.isEmpty() || !seen.add(key))return null
      actions.put(value)
    }
    return JSONObject().put("actions",actions).toString()
  }
}
