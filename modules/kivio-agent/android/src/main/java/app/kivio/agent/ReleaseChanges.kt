package app.kivio.agent

/** Conservative comparison for explicit release-note assertions. Compare
 * the action and its object, retaining restrictions from the same clause. */
internal object ReleaseChanges {
  private val verb=Regex("""修复|新增|改进|优化|增加|移除|调整|支持|修正|改動|\b(?:fix(?:ed|es)?|adds?|added|improved|improves|removed|introduces?|changed|resolved|supports?)\b""",RegexOption.IGNORE_CASE)
  private val negative=Regex("""(?:并不|不再|不|未|没有|无[法]?|暂未|尚未|不能|不再提供|\b(?:not|never|no longer|doesn't|don't|cannot|can't))\s*$""",RegexOption.IGNORE_CASE)
  private val limited=Regex("""(?:仅限?|只(?:有|在)?|限于)\s*([\p{L}\d -]{1,22})$|\bonly\s+([a-z0-9 -]{1,28})$""",RegexOption.IGNORE_CASE)
  private val later=Regex("""计划|预计|将会|即将|准备|有望|打算|拟于|\b(?:will|planned|expected|upcoming|plans? to|may)\b""",RegexOption.IGNORE_CASE)
  private val boundary=Regex("""[，,。；;！？!?\n|]|[.](?=\s|$)""")
  private val markup=Regex("""[*#\u0060]|\[\[S\d+\]\]|<https?://[^>]+>""")
  private val gap=Regex("""\s+""")
  private val filler=Regex("""^(?:了|对于|对)\s*""")
  private val capability=Regex("""支持|\bsupports?\b""",RegexOption.IGNORE_CASE)
  private val unknown=Regex("""未核实|无法核实|未确认|尚不明确|不确定|未提及|\b(?:unverified|unknown|unclear|not confirmed)\b""",RegexOption.IGNORE_CASE)
  fun capability(text:String)=capability.containsMatchIn(text)
  private data class Note(val action:String,val feature:String,val negated:Boolean,val restriction:String,val future:Boolean)

  private fun assertions(text:String):Sequence<Note> = boundary.splitToSequence(text.replace(markup,"")).mapNotNull{part->
    val match=verb.find(part)?:return@mapNotNull null
    if(unknown.containsMatchIn(part))return@mapNotNull null
    val lead=part.take(match.range.first).takeLast(60).trimEnd()
    val feature=part.substring(match.range.last+1).trim().replaceFirst(filler,"")
      .trim(' ','.','：',':','”','」','）',')').replace(gap," ").lowercase()
    if(feature.length<2 || feature in setOf("情况","功能","内容","信息","详情"))return@mapNotNull null
    val condition=limited.find(lead)?.groupValues?.drop(1)?.firstOrNull{it.isNotBlank()}.orEmpty()
    val action=match.value.lowercase().let{if(it=="supports")"support" else it}
    Note(action,feature,negative.containsMatchIn(lead),condition.trim().lowercase(),later.containsMatchIn(lead))
  }

  fun change(text:String)=assertions(text).firstOrNull{!it.future && !it.negated}?.feature

  fun supported(claim:String,sources:List<String>,required:Boolean):Boolean{
    val notes=assertions(claim).toList()
    if(notes.isEmpty())return !required
    val available=sources.asSequence().flatMap(::assertions).toSet()
    return (!required || notes.any{!it.future && !it.negated}) && notes.all{it in available}
  }
}
