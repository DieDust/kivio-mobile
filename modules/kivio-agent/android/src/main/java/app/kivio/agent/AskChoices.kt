package app.kivio.agent

import org.json.JSONObject

/** Literal alternatives and optional writing preferences are separate from
 * verified entities. All labels are visible, non-executable answer text. */
internal object AskChoices {
  private val label=Regex("""[\p{L}\p{N}][\p{L}\p{M}\p{N} .:+_%#&-]{0,23}""")
  private const val separator="""\s*(?:["'”’」》]\s*)?(?:、|[，,](?:\s+(?:or|and)\b)?|/|或者|或|还是|与|和|\b(?:or|and)\b)\s*(?:["'“‘「《]\s*)?"""

  data class Options(val apps:List<String> = emptyList(),val answers:List<String> = emptyList(),
                     val preferences:List<String> = emptyList(),val messagePicker:Boolean=false)

  fun read(ask:JSONObject,envelope:JSONObject?):Options?{
    val fields=listOfNotNull(ask,envelope?.takeUnless{it===ask})
    // Never promote a mixed answer/app list to an executable app selection.
    val lists=fields.flatMap{row->listOf("apps","choices","options","preferences")
      .filter(row::has).map{row to it}}
    val slots=fields.filter{it.has("slot")}.map{it.opt("slot")}
    if(slots==listOf("message_app")){
      if(lists.size>1 || lists.any{it.second!="apps"})return null
      // A model can signal a missing channel, never populate the phone's inventory.
      return Options(messagePicker=true)
    }
    val (row,key)=lists.singleOrNull()?:return null
    val raw=row.optJSONArray(key)?:return null
    if(key=="apps"){
      val apps=(0 until minOf(8,raw.length())).mapNotNull{i->(raw.opt(i) as? String)?.trim(' ')?.takeIf{
        it.length in 1..48 && it.none{c->c.isISOControl() || Character.getType(c)==Character.FORMAT.toInt()}
      }}.distinctBy{it.lowercase()}
      return Options(apps=apps)
    }
    if(raw.length() !in 2..5)return null
    val names=List(raw.length()){i->(raw.opt(i) as? String)?.trim(' ').orEmpty()}
    if(names.any{!label.matches(it)} || names.distinctBy{it.lowercase()}.size!=names.size)return null
    return if(key=="preferences")Options(preferences=names) else Options(answers=names)
  }

  fun help(title:String,options:List<String>,source:String):TaskHelp?{
    if(options.size !in 2..5 || source.length>1200)return null
    val group=options.joinToString(separator){Regex.escape(it)}
    if(!Regex("(?<![a-zA-Z0-9_])$group(?![a-zA-Z0-9_])").containsMatchIn(source))return null
    return TaskHelp(title,choices=options.map{FriendChoice(it,"")},answerOnly=true)
  }

  // Suggestions for an answer (format, depth, etc.) need not already
  // occur in the question. Never present them as discovered results.
  fun preferences(title:String,options:List<String>,english:Boolean):TaskHelp?{
    if(options.size !in 2..5)return null
    return TaskHelp(title,if(english)"Suggested answers" else "建议选项",
      choices=options.map{FriendChoice(it,"")},answerOnly=true)
  }

  // A selected label is data, even when the next plan calls it an approval.
  fun informational(plan:GoalPlan)=plan.tail==null && plan.steps.singleOrNull()?.tool in
    setOf("ask","chat","arithmetic","status")
}
