package app.kivio.agent

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Public evidence owned by the native adapter, never parsed out of generated prose.
 * Keep the answer and its code blocks unchanged for speech, copying and export. */
internal object SourceCitations {
  private val levels=listOf("unknown","title","snippet","body")
  private val news=Regex("""https://news\.ycombinator\.com/item\?id=[1-9][0-9]{0,17}""")
  private val wiki=Regex("""https://(?:zh|en)\.wikipedia\.org/\?curid=[1-9][0-9]{0,17}""")
  private val hidden=Regex("""[\p{Cf}\p{Cc}]|[<>@]|://|密码|验证码|密钥|私信|手机号|身份证|password|secret|token|authorization|bearer|api.?key|signature|session|(?:sk-|gh[pousr]_)[\w-]{12,}|\d{7,}""",RegexOption.IGNORE_CASE)
  private val privateSegment=Regex("""(?:^|/)(?:messages|inbox|private)(?:[/.;_-]|$)|\.(?:msi|sh|bat)/?$""",RegexOption.IGNORE_CASE)
  private val whitespace=Regex("""\s+""")
  private val host=Regex("""https://[A-Za-z0-9.-]+(?:[/?#].*)?""")

  private fun title(raw:String):String {
    if(raw.length>480 || hidden.containsMatchIn(raw))return ""
    return raw.trim().replace(whitespace," ").take(88).dropLastWhile{it.isHighSurrogate()}
  }

  private fun destination(source:String,raw:String):String?{
    if(raw.length !in 10..400 || !host.matches(raw) || raw.any{it.isWhitespace() || it=='\\' ||
        it.isISOControl() || Character.getType(it)==Character.FORMAT.toInt()})return null
    return when(source){
      "Hacker News"->raw.takeIf{news.matches(it)}
      "Wikipedia","维基百科"->raw.takeIf{wiki.matches(it)}
      "X","X (Web)"->raw.takeIf{it==PublicWeb.postLink(it)}
      "GitHub","GitHub 仓库","GitHub Release","GitHub Releases","网页","Web"->{
        if(source=="网页" || source=="Web"){
          if(raw==PublicWeb.postLink(raw))return raw
        }else if(!raw.startsWith("https://github.com/"))return null
        val url=PublicDocument.url(raw)?:return null
        if(url.toString()!=raw && url.toString()!=raw+"/")return null
        val path=url.pathSegments.joinToString("/")
        if("//" in path || privateSegment.containsMatchIn(path) ||
            path.any{it.isWhitespace() || it=='<' || it=='>' || it=='"' || Character.getType(it)==Character.FORMAT.toInt()})return null
        raw
      }
      else->null
    }
  }

  fun link(source:String,hit:PublicHit):JSONObject? {
    val url=destination(source,hit.url)?:return null
    val kind=when{
      hit.body.isNotBlank()->"body"
      hit.snippet.isNotBlank()->"snippet"
      source=="网页" || source=="Web"->"title"
      else->"unknown"
    }
    return JSONObject().put("url",url).put("label",title(hit.label)).put("kind",kind)
  }

  // Call only on the turn receiving native receipts. A pending web task can
  // add evidence after the virtual display has finished or been released.
  fun attach(turn:JSONObject) {
    if(turn.optBoolean("privateResult") || turn.has("error")){
      turn.remove("citations")
      return
    }
    val activity=turn.optJSONArray("activity")?:return
    val sources=linkedMapOf<String,JSONObject>()
    var recorded=false
    for(i in maxOf(0,activity.length()-40) until activity.length()){
      val event=activity.optJSONObject(i)?:continue
      if(event.optString("kind")!="search" || event.optString("state") !in setOf("done","failed","partial"))continue
      val links=event.optJSONArray("links")?:continue
      for(j in 0 until minOf(links.length(),4)){
        val item=links.optJSONObject(j)?:continue
        val level=item.optString("kind")
        if(level !in levels)continue // Pre-citation history retains its legacy rendering.
        recorded=true
        val url=destination(event.optString("target"),item.optString("url"))?:continue
        val old=sources[url]
        val label=title(item.optString("label"))
        if(old==null)sources[url]=JSONObject().put("url",url).put("title",label).put("kind",level)
        else{
          if(old.optString("title").isBlank() && label.isNotBlank())old.put("title",label)
          if(levels.indexOf(level)>levels.indexOf(old.optString("kind")))old.put("kind",level)
        }
      }
    }
    if(!recorded)return
    val answer=turn.optString("webResult")+"\n"+turn.optString("text")
    val ordered=sources.values.sortedBy{row->
      answer.indexOf(row.getString("url")).takeIf{it>=0}?:Int.MAX_VALUE
    }.take(12)
    turn.put("citations",JSONArray(ordered))
  }

  fun shortcuts(turn:JSONObject):Map<String,String> {
    if(turn.optBoolean("privateResult") || turn.has("error"))return emptyMap()
    val rows=turn.optJSONArray("citations")?:return emptyMap()
    val result=linkedMapOf<String,String>()
    for(i in 0 until minOf(rows.length(),12)){
      val row=rows.optJSONObject(i)?:continue
      val raw=row.optString("url")
      val url=destination("网页",raw)?:raw.takeIf{news.matches(it) || wiki.matches(it)}?:continue
      val name=url.toHttpUrlOrNull()?.host?:continue
      result[url]="[${i+1}] $name"
    }
    return result
  }
}
