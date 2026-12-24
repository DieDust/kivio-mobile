package app.kivio.agent

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

/** Read public results, never answer cards, scripts or sponsored links.
 * No browser, saved credential or account session is involved. */
internal object BingSearch {
  const val HOST="cn.bing.com"
  fun url(term:String,range:String=""):HttpUrl{
    val builder="https://cn.bing.com/search".toHttpUrl().newBuilder().addQueryParameter("q",term)
    when(range){
      "w"->builder.addQueryParameter("filters","ex1:\"ez2\"")
      "m"->builder.addQueryParameter("filters","ex1:\"ez3\"")
    }
    return builder.build()
  }

  // A regional landing page may canonicalize /search by adding rdr=1.
  // Permit one such normalization only. Never carry a cookie or token,
  // visit a challenge, switch origins or silently change the query.
  fun canonical(initial:HttpUrl,location:String):HttpUrl?{
    if(location.length !in 1..1024 || '\\' in location || location.any{it.isISOControl()})return null
    val next=initial.resolve(location)?:return null
    if(initial.host!=HOST || next.host!=HOST || !next.isHttps || next.port!=443 ||
       next.encodedPath!="/search" || next.username.isNotEmpty() || next.password.isNotEmpty() ||
       next.fragment!=null || next.queryParameterNames!=initial.queryParameterNames+"rdr" ||
       next.queryParameterValues("rdr")!=listOf("1") ||
       initial.queryParameterNames.any{initial.queryParameterValues(it)!=next.queryParameterValues(it)})return null
    return initial.newBuilder().addQueryParameter("rdr","1").build()
  }

  @JvmOverloads fun results(raw:String,term:String,posts:Boolean=PublicWeb.isPostQuery(term)):List<PublicHit>{
    fun fail(reason:PublicLookup.Failure):Nothing=throw PublicWeb.Unreadable(reason)
    if(raw.length !in 1..512000)fail(PublicLookup.Failure.UNRECOGNIZED_PAGE)
    val doc=Jsoup.parse(raw)
    PublicWeb.checkAccess(doc)
    doc.select("script,style,template,noscript,iframe,[hidden],[aria-hidden=true],.b_ad,.b_adTop,.b_adBottom,.b_ans").remove()
    val rows=doc.select("#b_results li.b_algo")
    val hits=linkedMapOf<String,PublicHit>()
    var recognized=false
    for(row in rows.take(30)){
      val heading=row.select("h2").singleOrNull()?:continue
      val link=heading.select("a[href]").singleOrNull()?:heading.parent()?.takeIf{it.tagName()=="a" && it.hasAttr("href")}?:continue
      if(link.closest("li")!==row)continue
      recognized=true
      val url=link.attr("href").toHttpUrlOrNull()?:continue
      if(!url.isHttps || url.port!=443 || url.username.isNotBlank() || url.password.isNotBlank() ||
        url.host=="bing.com" || url.host.endsWith(".bing.com"))continue
      val path=when{
        PublicWeb.isPlatformLink(url.toString())->PublicWeb.postLink(url.toString())
        posts->null
        // Previews may include a reserved example domain. Document
        // retrieval still requires PublicDocument.url and guarded DNS.
        else->PublicDocument.preview(url.toString())?.toString()
      }?:continue
      val title=PublicWeb.compact(heading.text(),240)
      if(title.isBlank() || PublicWeb.looksRestricted(title))continue
      val text=row.selectFirst(".b_caption p, p.b_lineclamp2, p.b_lineclamp3, .b_snippet")?.text().orEmpty()
      val preview=PublicWeb.compact(text,540).takeUnless{it.equals(title,true) || PublicWeb.looksRestricted(it)}.orEmpty()
      hits.putIfAbsent(path,PublicHit(title,path,preview))
      if(hits.size==if(posts)10 else 5)break
    }
    if(hits.isEmpty() && !recognized){
      PublicWeb.checkSearchMessage(doc,PublicLookup.Failure.BLOCKED)
      if(doc.selectFirst("#b_results .b_no, #b_results .b_noResults, #b_results .b_noresults")==null)
        fail(PublicLookup.Failure.UNRECOGNIZED_PAGE)
    }
    return hits.values.toList()
  }
}
