package app.kivio.agent

import java.time.DateTimeException
import java.time.LocalDate
import java.time.Month
import org.jsoup.nodes.Element

/** Dates for software releases only. Unlabelled timestamps, search indexing
 * dates and plans are not publication evidence. No time zone is inferred. */
internal object ReleaseDates {
  private const val month="""(?:Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|Sept?(?:ember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\.?"""
  private val token=Regex("""(?<![0-9a-z])(?:(\d{4})([-./年])(\d{1,2})([-./月])(\d{1,2})日?|($month)\s+(\d{1,2}),?\s+(\d{4})|(\d{1,2})\s+($month),?\s+(\d{4}))(?![0-9a-z]|\.\d)""",RegexOption.IGNORE_CASE)
  private val before=Regex("""(?:发布(?:于|时间|日期)?|上线(?:于|日期)?|(?:release(?:d)?(?: on| date)?|published(?: on)?))\s*(?:为|是|[:：])?\s*$""",RegexOption.IGNORE_CASE)
  private val after=Regex("""^\s*(?:正式)?(?:发布|上线)""")
  private val pending=Regex("""(?:计划|预[定计告]|暂定|拟于|目标|推迟|取消|并非|不是|尚未|未于|未曾|未发布|不在|不于|不会|预发布|\b(?:not|never|planned|tentative|projected|proposed|estimated|upcoming|expected|draft|target|preview|scheduled|cancell?ed|delayed|future|will be)\b)[^。！？;；\n]{0,48}$""",RegexOption.IGNORE_CASE)
  private val unrelated=Regex("""(?:最后更新|更新于|修订于|检索于|查询时间|截至|\b(?:updated|modified|accessed|retrieved|as of)\b)[^。;；\n]{0,16}$""",RegexOption.IGNORE_CASE)
  private val decoration=Regex("""[*#\[\]\u0060]""")
  private val link=Regex("""\(?https?://[^\s)]+\)?""",RegexOption.IGNORE_CASE)
  private val replacement=Regex("""(?:superseded|replaced)\s+by\s+(?:[a-z0-9_+.-]+\s+){0,4}$""",RegexOption.IGNORE_CASE)
  private val noticeEnd=Regex("""^\s*\)?\s*(?:[.。;；]\s*|\n\s*)(?=release date|发布日期|发布时间|上线日期)""",RegexOption.IGNORE_CASE)
  private val genericDate=Regex("""\b(?:dates?|when|was|were|of|on)\b""",RegexOption.IGNORE_CASE)
  // In a release ledger the column may just say "Date". Keep the visible
  // caption and version column together. Never infer this from a hostname.
  private val releaseRow=Regex("""(?i)\| [^|\n]{0,75}(?:\breleases?\b|\brelease (?:history|table)|发布历史|发布记录|发布表) \| (?:version(?: number)?: |版本号?: )?$""")
  private val rowDate=Regex("""(?i) \| (?:date|日期): $""")
  private val names=Month.values().associate{it.name.take(3) to it.value}

  private fun normalized(m:MatchResult):String? {
    val g=m.groupValues
    val (year,number,day)=when{
      g[1].isNotEmpty()->{
        if(g[4]!=(if(g[2]=="年")"月" else g[2]))return null
        Triple(g[1],g[3].toInt(),g[5])
      }
      g[6].isNotEmpty()->Triple(g[8],names[g[6].take(3).uppercase()]?:return null,g[7])
      else->Triple(g[11],names[g[10].take(3).uppercase()]?:return null,g[9])
    }
    if(year=="0000")return null
    return try{LocalDate.of(year.toInt(),number,day.toInt()).toString()}catch(_:DateTimeException){null}
  }

  // Preserve field and paragraph boundaries. A rendered CJK date often
  // has visual spaces between digits and units, including thin spaces.
  private val unitSpaces=Regex("""(?<=\d)\p{Zs}+(?=[年月日])|(?<=[年月])\p{Zs}+(?=\d)""")
  private fun dateText(text:String)=if('年' in text)text.replace(unitSpaces,"") else text
  fun contains(text:String)=token.containsMatchIn(dateText(text))
  fun cell(text:String)=token.matchEntire(dateText(text))?.let(::normalized)

  // A dated release heading is a relationship between visible elements,
  // not a timestamp found somewhere on a page. Keep it separate from the
  // verbatim text. A snippet, hidden metadata or a later window missing
  // part of the relationship cannot use it to substantiate a date.
  class Heading private constructor(private val url:String,private val title:String,private val label:String,
      private val statement:String,private val version:String,private val day:String,
      private val partial:Boolean){
    fun date(hit:PublicHit,term:String,key:String?):String?{
      val product=PublicWeb.Topic(term)
      if(hit.url!=url || hit.extracted || hit.sourceTruncated!=partial || version!=key ||
          !ReleaseTargets.mentions(product,title) || !ReleaseTargets.mentions(product,statement))return null
      val start=hit.body.indexOf(title)
      if(start<0)return null
      val at=hit.body.indexOf(label,start)
      return day.takeIf{at>=start && hit.body.indexOf(statement,at+label.length)>=0}
    }
    companion object {
      private val announcement=Regex("""(?i)\b(?:announc(?:e|es|ing|ed) (?:the )?release of|has been released|is now released)\b|正式发布|现已发布""")
      private val boundary=Regex("""[。！？!?]|\.(?=\s)""")
      // A truncated transport can still contain a complete announcement.
      // Require original, ordered closing tags for every element in the
      // relationship. Jsoup may synthesize these at EOF or on broken HTML.
      private fun closed(vararg parts:Element):Boolean{
        var previous=0
        for(part in parts){
          val start=part.sourceRange()
          val end=part.endSourceRange()
          if(!start.isTracked || !end.isTracked || start.isImplicit || end.isImplicit ||
              start.startPos()<previous || start.endPos()>end.startPos())return false
          previous=end.endPos()
        }
        return true
      }
      fun read(main:Element,url:String,partial:Boolean=false):Heading?{
        val top=main.select("h1").singleOrNull()?:return null
        val title=top.text().takeIf{it.length in 3..180}?:return null
        val version=ReleaseEvidence.versions(title).singleOrNull()?:return null
        val header=main.select("h2,h3").asSequence().take(48).filter{
          val text=it.text()
          text.length in 6..220 && contains(text) && ReleaseEvidence.versions(text)==setOf(version)
        }.singleOrNull()?:return null
        val label=header.text()
        val day=stated(label,true)?.singleOrNull()?:return null
        val paragraph=header.nextElementSibling()?.takeIf{it.normalName()=="p"}?:return null
        if(partial && !closed(top,header,paragraph))return null
        val intro=paragraph.text().take(240)
        val end=boundary.find(intro)?.range?.first?:intro.length
        val statement=intro.take(end)
        if(!announcement.containsMatchIn(statement))return null
        if(pending.containsMatchIn(title) || pending.containsMatchIn(label) || pending.containsMatchIn(statement) ||
            unrelated.containsMatchIn(label) || contains(statement) || ReleaseEvidence.versions(statement).any{it!=version})return null
        return Heading(url,title,label,statement,version,day,partial)
      }
    }
  }

  // A per-version archive may also show a summary of its whole branch.
  // A first-release label for a collection of minor/patch versions is
  // not the individual publication date of a later member. Only use
  // this distinction as a veto. It cannot create a key or a date.
  private val first=Regex("""(?i)(?:\b(?:first|initially|originally)\s+(?:released?|published)(?: on| date)?|(?:首次|最初)(?:发布|上线)(?:日期|时间|于)?)\s*[:：]?\s*$""")
  private val group=Regex("""(?i)(?:\b(minor|patch)\s+(?:versions|releases)\b|(次|补丁)版本(?:数量|数)?)\s*[:：]?\s*[1-9]\d*\b""")
  private fun laterMember(section:String,key:String?):Boolean{
    val scope=group.find(section)?:return false
    val version=key?.split('.')?.takeIf{it.size==3}?:return true
    val patch=scope.groupValues[1].equals("patch",true) || scope.groupValues[2]=="补丁"
    return version.drop(if(patch)2 else 1).any{it!="0"}
  }

  fun publications(hit:PublicHit,term:String,key:String?,section:String):Set<String>{
    hit.release?.let{return stated(it.date).orEmpty()}
    val labelled=published(section,laterMember(section,key))
    val heading=hit.publication?.date(hit,term,key)?:return labelled
    return labelled+heading
  }
  // A single citation may follow several independent statements. Only
  // separate explicit key/date pairs, never zip two unpaired lists. The
  // comma in an English calendar date stays inside the same statement.
  fun statements(text:String):List<String>{
    val whole=listOf(text)
    if(',' !in text && '，' !in text)return whole
    val keys=ReleaseEvidence.mentions(text).take(6).toList()
    if(keys.size !in 2..5 || keys.distinctBy{it.second}.size!=keys.size)return whole
    val parts=mutableListOf<String>()
    var start=0
    for((previous,next) in keys.zipWithNext()){
      val end=text.lastIndexOfAny(charArrayOf(',','，'),next.first.first)
      if(end<=previous.first.last)return whole
      parts+=text.substring(start,end)
      start=end+1
    }
    parts+=text.substring(start)
    return parts.takeIf{it.all{part->stated(part,release=true)?.size==1}}?:whole
  }
  fun stated(text:String,release:Boolean=false):Set<String>? {
    val plain=dateText(text)
    val days=linkedSetOf<String>()
    for(m in token.findAll(plain)){
      val lead=plain.substring(maxOf(0,m.range.first-70),m.range.first)
      if(pending.containsMatchIn(lead) || release && unrelated.containsMatchIn(lead))return null
      days.add(normalized(m)?:return null)
    }
    return days
  }

  fun published(text:String)=published(text,false)
  private fun published(text:String,excludeFirst:Boolean):Set<String>{
    val plain=dateText(text.replace(decoration,""))
    return token.findAll(plain).mapNotNull{m->
      val lead=plain.substring(maxOf(0,m.range.first-72),m.range.first)
      val inLedger=rowDate.containsMatchIn(lead) && releaseDateColumn(plain.substring(
        maxOf(0,m.range.first-220),m.range.first).substringAfterLast(PublicTable.END).substringAfterLast('\n'))
      val end=m.range.last+1
      val tail=plain.substring(end,minOf(end+12,plain.length))
      if(excludeFirst && first.containsMatchIn(lead) ||
          pending.containsMatchIn(lead) || unrelated.containsMatchIn(lead.substringAfterLast(" | ")) ||
          !before.containsMatchIn(lead) && !after.containsMatchIn(tail) && !inLedger)null
      else normalized(m)
    }.toSet()
  }

  private fun releaseDateColumn(row:String):Boolean{
    val version=ReleaseEvidence.mentions(row).singleOrNull()?.first?:return false
    val label=releaseRow.find(row.take(version.first))?:return false
    return !pending.containsMatchIn(label.value) && row.substring(label.range.first).contains(
      Regex("""(?i) \| (?:version(?: number)?|版本号?): """))
  }

  /** Isolate the requested release before looking for dates or changes.
   * A replacement mention is skipped only for a separate, labelled date.
   * A new version heading, even for the same product, ends the span. */
  fun section(text:String,term:String,version:String):String {
    val plain=text.replace(link,"").replace(decoration,"")
    val product=PublicWeb.Topic(term.replace(genericDate," "))
    if(!product.hasTerms)return ""
    val spans=mutableListOf<String>()
    var start=-1
    fun save(until:Int){
      if(start<0)return
      val span=plain.substring(start,until)
      spans.add(span.substringBefore(PublicTable.END))
    }
    var previous=0
    for((range,value) in ReleaseEvidence.mentions(plain)){
      val lead=plain.substring(maxOf(previous,range.first-88),range.first)
      previous=range.last+1
      if(replacement.containsMatchIn(lead)){
        val tail=plain.substring(previous,minOf(previous+64,plain.length))
        if(noticeEnd.containsMatchIn(tail))continue
        save(range.first)
        start=-1
        continue
      }
      save(range.first)
      val title=lead.substringAfterLast('。').substringAfterLast(". ").substringAfterLast('；')
        .substringAfterLast(';').substringAfterLast('\n')
      // A rendered header ends in ": ". Treat the separator as structure
      // while matching the subject, without relaxing URL or query parsing.
      val label=if("| " in title)title.replace(": "," ") else title
      start=if(value==version && ReleaseTargets.mentions(product,label)){
        val row=releaseRow.find(title)
        if(row==null)range.first else range.first-title.length+row.range.first
      }else -1
    }
    save(plain.length)
    return spans.joinToString("\n")
  }
}
