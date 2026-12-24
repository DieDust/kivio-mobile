package app.kivio.agent

/** The post can support a version without establishing that it is the
 * latest. Accept only a direct attribution followed by that one limitation.
 * The caller has already bound the full body to a single current X read. */
internal object PostQualification {
  private val asksDate=Regex("""时间|日期|何时|哪天|\b(?:date|time|when)\b""",RegexOption.IGNORE_CASE)
  private val caveat=Regex(
    """[，。；,;.]\s*(?:(?:但|不过)?(?:尚|暂时|目前|仍|还)?(?:无法|不能|未能|未)(?:确认|核实|确定)""" +
    """(?:这|它|该版本)?(?:是否(?:为|是)?|是不是)?(?:当前)?最新(?:的)?版本[。.]?|""" +
    """(?:but )?(?:(?:I|we) )?(?:cannot|can't|couldn't|could not) (?:confirm|verify) """ +
    """(?:(?:(?:if|whether) )?(?:it|this|that)(?: is|'s) )?the latest version[.]?)$""",RegexOption.IGNORE_CASE)
  private val attribution=Regex(
    """(?:(?:X|Twitter|推特)\s*(?:上)?(?:的)?(?:这条)?(?:帖文|帖子|贴文|推文)(?:中|里)?""" +
    """(?:提到|提及|显示|写明|列出|注明)(?:了)?[，,:：\s]*|""" +
    """(?:the |an )?(?:X|Twitter) (?:post|tweet) (?:mentions|lists|says|reports) )""" +
    """([\p{L}\p{N}_+-]{2,40}?)\s*(?:(?:的)?版本(?:号)?(?:是|为)?|(?:已)?(?:更新到|更新至|发布了)|version )?\s*""" +
    """v?(\d[a-z0-9.-]*)""",RegexOption.IGNORE_CASE)

  fun matches(goal:String,quote:String,answer:String,version:String):Boolean{
    if(PublicWeb.latest(goal) || !PublicWeb.requiresCurrent(goal) || ReleaseEvidence.wantsChanges(goal) ||
        asksDate.containsMatchIn(goal) || PostEvidence.incomplete(quote) || PublicWeb.looksRestricted(answer))return false
    val suffix=caveat.find(answer.trimEnd())?:return false
    val core=answer.take(suffix.range.first).trim()
    val (product,tag)=attribution.matchEntire(core)?.destructured?:return false
    val topic=PublicWeb.Topic(goal)
    return tag.equals(version,true) && topic.namesProduct(product) && PublicWeb.Topic(product).mentions(quote) &&
      !ReleaseEvidence.incomplete(core,goal)
  }
}
