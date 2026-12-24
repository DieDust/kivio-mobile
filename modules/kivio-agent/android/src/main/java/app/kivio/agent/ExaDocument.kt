package app.kivio.agent

import org.jsoup.nodes.Entities

/** One web_fetch_exa reply, bound to one previously discovered public link.
 * The caller owns discovery and transport. No links or continuations are run. */
internal object ExaDocument {
  const val PREFIX="Exa 提取的网页正文（可能缓存） · "
  private val footer=Regex("""(?m)^\[Showing characters 0 to ([1-9]\d{0,6})\. Call web_fetch_exa with this URL and offset=\1 to read more\.\]\z""")
  private val extraSource=Regex("""(?im)^[ \t#>*|_-]*(?:(?:source|canonical|redirect|final|original)\s+)?url\s*[:：]|\b(?:web_fetch_exa|web_search_exa)\b|\[Showing characters\b""")
  private val failure=Regex("""(?i)^(?:HTTP(?:/\d(?:\.\d)?)?\s+)?(?:30[12378]\b|4\d\d\b|5\d\d\b|(?:temporary|permanent) redirect\b|redirect(?:ing|ed)?\b|moved permanently\b|login\b|log[- ]in\b|sign[- ]in\b|forbidden\b|not found\b|unauthori[sz]ed\b|access blocked\b|authentication required\b|too many requests\b|rate limit\b|(?:internal server )?error\b|(?:failed|unable) to (?:fetch|read|load|access|extract|retrieve)\b|could not (?:fetch|read|load|access|extract|retrieve)\b|no (?:content|text|results?)\b|页面跳转|正在跳转|登录|请求失败|无法读取|无法提取|网页不存在)""")
  private val metadata=Regex("""(?i)^(?:author|published(?: date| at)?|publishedDate|updated|last modified|source|title|description|keywords|timestamp|offset|date|cached(?: at)?|作者|发布时间|来源)\s*[:：]""")
  private val byline=Regex("""(Published|Author): [^\r\n]{1,512}""")
  private val auxiliary=Regex("""(?i)^(?:highlights?|summary|snippet|excerpt|metadata|text|error|摘要|元数据)\s*[:：]""")
  private val heading=Regex("""^#{1,6}\s+""")
  private val onlyLink=Regex("""(?i)^(?:https?://\S+|!?\[[^\]]*]\([^)]+\)|read more|next page|下一页|阅读更多)$""")

  fun parse(hit:PublicHit,raw:String,restricted:()->Unit={}):PublicHit?{
    val link=PublicDocument.url(hit.url)?:return null
    if(link.toString()!=hit.url || link.host=="exa.ai" || link.host.endsWith(".exa.ai") ||
       !hit.label.startsWith("Exa · ") || hit.label.removePrefix("Exa · ").isBlank() ||
       hit.body.isNotBlank() || hit.currentVersion!=null || hit.release!=null || hit.listedVersion!=null)return null
    // Keep the transport's typed challenge/denial/error for the host.
    val parts=PublicWeb.exaParts(raw)
    if(parts.length()!=1)return null
    val block=parts.optJSONObject(0)?:return null
    if(block.opt("type")!="text")return null
    val text=(block.opt("text") as? String)?.replace("\r\n","\n")?.trimEnd()?:return null
    if(text.any{it=='\uFFFD' || it.isISOControl() && it!='\n' && it!='\t' && it!='\u000C'})return null
    // The fetch response may add a publication date and an author between
    // its exact URL and the blank separator. Neither is document evidence.
    val fields=text.split('\n',limit=6)
    if(fields.size<4 || !fields[0].startsWith("# ") || fields[1]!="URL: "+hit.url)return null
    var start=2
    val seen=mutableSetOf<String>()
    while(start<fields.lastIndex && fields[start].isNotBlank()){
      val line=fields[start++]
      val key=byline.matchEntire(line)?.groupValues?.get(1)?:return null
      if(!seen.add(key) || line.any{it.isISOControl()} || extraSource.containsMatchIn(line))return null
    }
    if(start>=fields.lastIndex || '\u000C' in fields[0] || '\u000C' in fields[start])return null
    val title=fields[0].drop(2).trim()
    if(title.length !in 1..512 || title.none(Char::isLetterOrDigit) || extraSource.containsMatchIn(title))return null
    // A form feed in printed text is a page break. Only normalize it in
    // the content, before checking for additional document boundaries.
    val body=footer.replace(fields.drop(start+1).joinToString("\n").replace('\u000C','\n'),"").trim()
    if(body.isBlank() || extraSource.containsMatchIn(body) || body.startsWith('{'))return null
    // A gate inside one exact, unambiguous document belongs to its
    // publisher. It cannot close the index or an unrelated result host.
    fun rejected(text:String):PublicHit?{
      if(PublicWeb.accessGate(text))restricted()
      return null
    }
    if(failure.containsMatchIn(title) || PublicWeb.looksRestricted(title))return rejected(title)

    // Exa repeats the title, then emits Markdown. Preserve section names for
    // context, but never count headings, navigation or metadata as evidence.
    val html=StringBuilder("<title>").append(Entities.escape(title)).append("</title><main>")
    for(rawLine in body.lineSequence()){
      val line=rawLine.trim()
      val plain=line.replaceFirst(heading,"").trim().trim('*','_').trim()
      if(plain.isBlank() || plain.equals(title,true) || plain.none(Char::isLetterOrDigit))continue
      if(failure.containsMatchIn(plain))return rejected(plain)
      if(auxiliary.containsMatchIn(plain))return null
      if(metadata.containsMatchIn(plain) || onlyLink.matches(plain))continue
      if(heading.containsMatchIn(line))html.append("<h2>").append(plain).append("</h2>")
      else html.append(line).append('\n')
    }
    // Reuse the public-document checks for blocked pages and hidden markup.
    val observed=PublicDocument.observe(hit,html.append("</main>").toString(),restricted)?:return null
    val first=PublicWeb.compact(observed.hit.body,3200-PREFIX.length)
    return PublicHit("Exa · "+PublicWeb.compact(title,240),hit.url,
      body=PREFIX+first,remainingText=observed.hit.body.drop(first.length)+observed.hit.remainingText)
  }
}
