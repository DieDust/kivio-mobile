package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Only the device can construct a recipe. The light model sees catalog labels
 * after a repeated, verified workflow, never the conversation or skill book.
 * Its entire authority is to defer that one new recipe for manual review. */
internal class HabitReview private constructor(private val pending:JSONObject, private val ready:JSONObject,
                                               val input:String, val key:String) {
  val revision=pending.getInt("revision")
  fun pendingBook()=JSONObject(pending.toString())

  fun current(book:JSONObject):Boolean = book.optBoolean("remember") && book.optBoolean("auto") &&
    book.optInt("revision")==revision && book.optJSONArray("patterns")?.optJSONObject(0)?.optString("key")==key

  fun finish(raw:String?):JSONObject {
    val defer=runCatching {
      val reply=JSONObject(requireNotNull(raw).also{require(it.length<=512)})
      val result=JSONObject(reply.getString("content").trim().removePrefix("\u0060\u0060\u0060json").removeSuffix("\u0060\u0060\u0060").trim())
      !reply.has("error") && result.length()==1 && result.opt("decision")=="review"
    }.getOrDefault(false)
    // Local verified templates remain usable when the model is unavailable.
    val result=JSONObject((if(defer)pending else ready).toString())
    if(defer)result.getJSONArray("patterns").getJSONObject(0).put("review",true)
    return result.put("revision",revision+1)
  }

  companion object {
    const val RULE="""只判断这组已成功多次、参数已移除的标准步骤是否构成可复用的个人流程。若有明确共同目标或固定的输出样式，返回 {"decision":"save"}。步骤只是偶然并列、含义不清或涉及敏感操作则返回 {"decision":"review"} 等用户决定。不得补写步骤、参数、授权或执行操作。"""
    fun prepare(before:JSONObject,after:JSONObject):HabitReview? {
      if(!before.optBoolean("remember") || !before.optBoolean("auto") ||
          after.optInt("revision")!=before.optInt("revision")+1)return null
      val index=before.getJSONArray("custom").length()
      val saved=after.getJSONArray("custom")
      if(saved.length()!=index+1)return null
      val record=after.getJSONArray("patterns").getJSONObject(0)
      val key=record.getString("key")
      if(!record.optBoolean("made") || record.optInt("count")<2 || !SkillRecipes.workflow(key) ||
          !saved.getJSONObject(index).optString("id").startsWith("learn-") ||
          MobileSkills.reusable(after,key.split('|'))==null)return null
      val waiting=JSONObject(after.toString())
      waiting.getJSONArray("custom").remove(index)
      waiting.getJSONArray("patterns").getJSONObject(0).remove("made")
      val input=JSONObject().put("steps",JSONArray(key.split('|').map(SkillRecipes::titled)))
        .put("verifiedRuns",record.getInt("count")).toString()
      return HabitReview(waiting,JSONObject(after.toString()),input,key)
    }
  }
}

/** A negative instruction is a veto even if a selector proposed a note or
 * route. It never grants permission to classify a request as memorable. */
internal object MemoryPolicy {
  private val temporary=Regex("""(?:不要|不必|别|不用|禁止|无需|不许|不想让你)(?:再|帮我|给我|自动|长期|永久|把这次)?(?:记住|记下|记忆|记录|记在|记了|记这|记我|记[，。！？]|记$|保存到记忆|存到记忆|保存这|留存|学习)|仅限本次|(?:这次|这回|本次|临时)(?:就好|就行|有效|用一下)|只(?:有|限)?这一次|仅此一次|仅这一次|仅这次|这次不记|(?:do\s+not|don['’]?t|never)\s+(?:remember|memorize|save|store|learn|record|retain)\b|\b(?:just this once|this time only|one[- ]off|for this (?:turn|request|chat) only)\b""",RegexOption.IGNORE_CASE)
  private val refusal=Regex("""(?:do\s+not|don['’]?t|never)\s+(?:keep|put|add|write)\b.{0,65}\b(?:memory|memories|profile|preferences?)\b|(?:不要|别|不用|无需|禁止|不想|不允许|不必|不许)[^,。.!?;；\n]{0,20}(?:记住|记下|记进|写入记忆|保存[^,。.!?;；\n]{0,6}(?:记忆|偏好|习惯|选择|信息|记录|下来)|记到|记录下来)|(?:仅限|只在|只限)(?:这次|当次|本次|这回)|这次(?:先)?不(?:要)?记|本次不(?:要)?记""",RegexOption.IGNORE_CASE)
  fun mayLearn(vararg turns:String)=turns.none{raw->
    val normalized=java.text.Normalizer.normalize(raw,java.text.Normalizer.Form.NFKC)
    temporary.containsMatchIn(normalized) || refusal.containsMatchIn(normalized)
  }
}
