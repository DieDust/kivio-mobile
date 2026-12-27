package app.kivio.agent

/** Shared by public documents and on-device post verification. A version
 * question needs a version in the source. Features alone can answer a
 * changelog request. No app names or preferred versions are assumed. */
internal object ReleaseEvidence {
  private val explicit=Regex(
    """版本[号號]|(?:什么|什麼|哪个|哪個|哪一[个個]?|哪|多少|第?几|第?幾)\s*(?:个|個)?版(?:本)?|""" +
    """版本\s*(?:是|为|為|到了?|有|[:：])?\s*(?:多少|几|幾|什么(?!时候)|什麼(?!時候)|哪个|哪個)|""" +
    """(?:更新|升级|升級|更)到(?:了)?\s*(?:多少|第?几|第?幾)|""" +
    """\b(?:(?:what|which)\s+version|(?:version|build)\s+(?:number|is (?:it|this)))\b|""" +
    """バージョン番号|何バージョン|버전\s*번호""",RegexOption.IGNORE_CASE)
  private val current=Regex(
    """(?:最新|当前|现在|目前|現行|最新的|當前)版(?:本)?|(?:查|看|确认|查詢|核实).{0,28}版本(?:[ ，。！？,!?]|$)|""" +
    """\b(?:latest|current|installed|newest)\s+version\b|最新バージョン|최신\s*버전""",RegexOption.IGNORE_CASE)
  private val changes=Regex(
    """更新(?:了(?:些|哪[些几])?(?:什么|什麼|啥)|了哪些|内容|日志|記錄)|改动|改進|变化|哪些|新功能|新特性|有什么|什么时候|发布(?:时间|日期)|""" +
    """\b(?:what['’]s new|changes?|changelog|features?|improvements?|release notes|changed|release date|when)\b""",RegexOption.IGNORE_CASE)
  private val skip=Regex("""(?:不要|不用|无需|不必|无需提供|不需要)(?:查|给|提供|说|看|报)?版本[号號]?|\b(?:without|skip|ignore) (?:the )?version\b""",RegexOption.IGNORE_CASE)
  // “What changed in the latest version?” uses a version as a qualifier.
  // An explicitly separate request for both facts must keep both checks.
  private val separate=Regex(
    """(?:最新|当前|现在|目前|現行|當前)(?:的)?版(?:本)?\s*(?:[，,、。；;]|和|与|及|并|还|再|同时)|""" +
    """\b(?:latest|current|newest)\s+version\b(?:\s+of\s+[^.!?\n]{1,64}?)?\s*(?:[,.;:]|\b(?:and|plus|including|along with)\b)""",
    RegexOption.IGNORE_CASE)
  fun needsVersion(goal:String)=!skip.containsMatchIn(goal) &&
    (explicit.containsMatchIn(goal) || current.containsMatchIn(goal) &&
      (!changes.containsMatchIn(goal) || separate.containsMatchIn(goal)))
  // An update used as the subject of a lookup calls for release material.
  // "Update my calendar" and "what version did it update to" are different.
  private val updates=Regex("""更新(?=\s*(?:[，。！？、,!?]|情况|详情|動態|动态|信息|$))|\bupdates\b""",RegexOption.IGNORE_CASE)
  fun asksForUpdates(goal:String)=updates.containsMatchIn(goal) && !needsVersion(goal)
  fun wantsChanges(goal:String)=changes.containsMatchIn(goal) || asksForUpdates(goal)

  private val denied=Regex(
    """(?:没(?:有)?|未|无法|不能|不(?:能|可)|缺少|不含)(?:[^。，！？；\n]{0,12})(?:版本[号號]?|版[本]?信息)|""" +
    """版本[号號]?(?:仍|暂|尚)?(?:未知|不明|不详|不清楚|未(?:知|标明|注明|提供|确认)|无法(?:确定|核实|确认))|""" +
    """\b(?:no (?:explicit |specific )?(?:version|build)(?: number)?|(?:not|cannot|can't|couldn't|unable to|didn't|doesn't) [^.!?\n]{0,36}(?:version|build)|""" +
    """(?:version|build)(?: number)? (?:is |was )?(?:unknown|unclear|unconfirmed|unverified|not (?:listed|mentioned|specified|verified|provided)))\b""",
    RegexOption.IGNORE_CASE)
  private val links=Regex("""(?:https?://|www\.)\S+""",RegexOption.IGNORE_CASE)
  private val token=Regex(
    """(?<![a-z0-9_.])(?:(v(?:er(?:sion)?)?\.?|build|release|版本[号號]?|第)\s*(?:[:：#]|是|为|為)?\s*)?""" +
    """(\d{1,8}(?:\.\d{1,8}){0,3})([-.]?(?:alpha|beta|rc|dev|preview|canary)(?:[.-]?\d{1,6})?)?""" +
    """(?![a-z0-9_]|\.\d|-\w)(?!\s*(?:%|％|倍|秒|毫秒|[kmg]b\b|[kmg]hz\b|fps\b|ms\b|小时|年|月|天|日|人|次))""",RegexOption.IGNORE_CASE)
  private val date=Regex("""(?:19|20)\d{2}\.\d{1,2}(?:\.\d{1,2})?|\d{1,2}\.\d{1,2}\.(?:19|20)\d{2}""")
  private val number=Regex("""\d{1,8}""")
  // A decimal followed by a physical unit is a measurement. Match the
  // value AND the unit in the cited passage, even across translations.
  private val dimension=Regex("""(?i)(?<![a-z0-9_.])(\d{1,8}\.\d{1,8})[\p{Zs}\t]*[-‑–]?[\p{Zs}\t]*(毫米|厘米|公里|千米|米(?!元)|千克|公斤|克|mm|cm|km|kg|g|m|(?:milli|centi|kilo)?met(?:er|re)s?|(?:kilo)?grams?)(?![a-z0-9_])""")
  private val unitNames=mapOf("毫米" to "mm","厘米" to "cm","公里" to "km","千米" to "km",
    "米" to "m","公斤" to "kg","千克" to "kg","克" to "g")
  fun dimensions(text:String)=dimension.findAll(text).map{match->
    val unit=match.groupValues[2].lowercase().removeSuffix("s")
    val normalized=unitNames[unit]?:unit.replace("metre","m").replace("meter","m")
      .replace("gram","g").replace("kilo","k").replace("centi","c").replace("milli","m")
    match.groupValues[1].trimEnd('0').trimEnd('.') to normalized
  }.toSet()
  // Updates often mention the supported OS, a dependency, a release
  // date or a rating. A number in one of these slots belongs to that
  // field, even if the surrounding card mentions the requested product.
  private val otherNumber=Regex(
    """(?:(?:支持|兼容|依赖|适配|内核升级至|\b(?:supports?|requires?|compatible with|depends on))\s*[a-z0-9_+.-]{0,20}|""" +
    """(?:发布日期|发布时间|发布于|评分|价格|日期|\b(?:released on|published on|rating|price|date))\s*[:：]?|[$€£￥])\s*$""",RegexOption.IGNORE_CASE)

  /** Preserve components and pre-release suffixes. A date, view count,
   * link or unlabelled integer is not proof of a software release. */
  fun versions(text:String):Set<String> = mentions(text.replace(links," ")).map{it.second}.toSet()

  // The offsets refer to plain text. Release headings and quoted claims
  // must use the same token boundaries as the version-only verifier.
  fun mentions(plain:String):Sequence<Pair<IntRange,String>>{
    return token.findAll(plain).mapNotNull{match->
      val (prefix,value,suffix)=match.destructured
      val direct=prefix.isNotBlank() && prefix!="第"
      val followed=plain.regionMatches(match.range.last+1,"版",0,1) ||
        plain.regionMatches(match.range.last+1," 版",0,2)
      if(!direct && !followed && number.matches(value))return@mapNotNull null
      if((!direct || prefix.equals("release",true)) && !followed && date.matches(value))return@mapNotNull null
      if(prefix=="第" && !followed)return@mapNotNull null
      val at=match.range.first
      if(!direct && !followed && '.' in value && dimension.matchAt(plain,at)!=null)return@mapNotNull null
      if(otherNumber.containsMatchIn(plain.substring(maxOf(0,at-40),at)))return@mapNotNull null
      match.range to (value+suffix).lowercase()
    }
  }

  fun incomplete(answer:String,goal:String)=needsVersion(goal) &&
    (denied.containsMatchIn(answer) || versions(answer).isEmpty())
}
