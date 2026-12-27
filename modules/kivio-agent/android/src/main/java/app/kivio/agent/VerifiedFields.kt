package app.kivio.agent

/** Join typed, host-checked fields to the live citation index. A source
 * number is local to this answer. Never zip search and answer positions. */
internal object VerifiedFields {
  private val date=GoalCoverage.Field.DATE
  private val version=GoalCoverage.Field.VERSION
  private val shortList=Regex("""(?i)(?:(?:只|仅)(?:给出?|写|列出?|需|需要|保留|输出|要)\s*版本号?\s*(?:与|和|及|、|跟|,)\s*(?:发布)?日期|(?:only|just)\s+(?:the\s+)?versions?(?: numbers?)?\s+and\s+(?:release\s+)?dates?|versions?\s+and\s+(?:release\s+)?dates?\s+only)[。.!！\s]*$""")
  private val extra=Regex("""(?i)不|禁止|别用|除外|排除|表格|链接|网址|顺序|排序|升序|降序|倒序|从早|从晚|格式|年\s*月|中文|英文|相隔|比较|计算|解释|说明|原因|另外|附上|顺便|然后|同时|再查|还要|至少|每个来源|多个来源|交叉|\b(?:sort|order|except|exclude|format|table|csv|json|xml|markdown|why|also|then|links?|sources?|compare|calculate)\b""")

  fun hints(coverage:GoalCoverage,urls:List<String>):String {
    val items=coverage.checks.mapNotNull{c->
      if(c.level!=GoalCoverage.Level.BODY || c.field !in setOf(date,version) || c.value==null)return@mapNotNull null
      val indices=urls.indices.filter{urls[it] in c.urls}
      if(indices.isEmpty())return@mapNotNull null
      val label=c.version?.takeIf{c.field==date}?.let{"$it "} ?: ""
      label+c.field.zh+" "+c.value+" "+indices.joinToString(" / "){"[[S"+(it+1)+"]]"}
    }.distinct()
    return if(items.isEmpty())"" else "\n本机正文核对结果，每项只标直接支持它的编号，斜线分隔的编号任选其一。\n"+items.joinToString("\n")
  }

  private val dateList=Regex("""(?i)(?:发布日期|发行日期|release dates?)[。.!！？?\s]*$""")

  // A confirmed value has a citation. A missing key in a fully parsed,
  // user-specified table has a local disclosure, never a fabricated value
  // or a claim about other sources. All other gaps stay with the model.
  fun render(goal:String,pages:List<PublicPage>,coverage:GoalCoverage,urls:List<String>,
             route:SearchRoute?=null):String? {
    if(goal.length>220 || extra.containsMatchIn(goal) ||
        coverage.checks.any{it.field!=date && it.field!=version})return null
    val table=if(coverage.complete || route==null)null else {
      val site=pages.firstOrNull()?.requiredSite?:return null
      val question=PublicSearch.question(goal,site)?:return null
      PendingEvidence.from(question,pages,coverage)?.withTable(goal,pages,coverage,route)
    }
    if(!shortList.containsMatchIn(goal) && (table==null || !dateList.containsMatchIn(goal)))return null
    val requested=ReleaseEvidence.versions(goal)
    if(requested.size !in 2..5 || pages.size!=requested.size ||
        pages.any{it.source!="网页" || !it.verified || !it.selectedByModel || it.requiredSite.isEmpty()} ||
        pages.map{it.requiredSite}.distinct().size!=1)return null
    val dates=coverage.checks.filter{it.field==date}
    if(dates.size!=pages.size || dates.map{it.version}.toSet()!=requested)return null
    val host=PublicDocument.url("https://"+pages.first().requiredSite+"/")?.topPrivateDomain()?:return null
    val brand=host.substringBefore('.')
    if(brand.length<3 || PublicWeb.genericWord(brand) ||
        !ReleaseTargets.matches(ReleaseTargets.publicLabel(goal,pages.first().requiredSite,goal),brand))return null
    val claims=ClaimSources(pages,false,goal)
    val rows=requested.map{v->
      val check=dates.single{it.version==v}
      if(check.level==GoalCoverage.Level.MISSING && table?.absent(v)==true &&
          coverage.forPage(check.index).checks.all{it.level==GoalCoverage.Level.MISSING}){
        return@map if(goal.any{it in '\u4e00'..'\u9fff'})"$v  此表未列出该版本号，发布日期未核实"
          else "$v  Version not found in this table, release date unverified."
      }
      if(check.level!=GoalCoverage.Level.BODY)return null
      val day=check.value?:return null
      val page=pages[check.index]
      val other=coverage.checks.filter{it.index==check.index && it.field==version}
      val link=urls.firstOrNull{url->url in check.urls && other.all{it.value==v && url in it.urls} &&
        page.hits.any{it.url==url && it.body.isNotBlank() &&
          day in ReleaseDates.publications(it,brand,v,ReleaseDates.section(it.body,brand,v))}}?:return null
      val line="$v  $day "
      line+claims.citation(line,line.length,link)
    }.joinToString("\n")
    if(claims.rejected)return null
    val delivered=coverage.delivered(pages,rows)
    return rows.takeIf{delivered.confirmed==coverage.confirmed &&
      delivered.missing.all{it.level==GoalCoverage.Level.MISSING && it.disclosed}}
  }
}
