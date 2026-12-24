package app.kivio.agent

/** An independent read, explicitly labelled as web evidence. A discoverable
 * post can contain a release number without proving it is the latest build. */
internal class PostSupplement private constructor(val page:PublicPage,val hasVersion:Boolean,
                                                 val attempts:List<String> = emptyList()) {
  // These are the scoped public queries sent to the discovery provider.
  // A result title, account and an app editor are never a request log.
  fun withAttempts(terms:List<String>)=PostSupplement(page,hasVersion,terms.filter{
    PublicWeb.isPostQuery(it) && PublicLookup.valid("网页",it)
  }.distinct().take(2))
  /** A search hint, never a post receipt. The only variable data shared
   * with the app planner are numeric components of an already checked
   * public tag. No title, snippet, body, URL or account is forwarded. */
  class Hint private constructor(val version:String,val search:String,private val owner:PublicLookup.Query) {
    fun applies(query:PublicLookup.Query)=owner==query
    companion object {
      private val numeric=Regex("""[0-9]{1,6}(?:\.[0-9]{1,6}){1,3}""")
      private val tag=Regex("""https://github\.com/([A-Za-z0-9_.-]+)/([A-Za-z0-9_.-]+)/releases/tag/[vV]?([0-9.]+)""")
      fun from(q:PublicLookup.Query,pages:List<PublicPage>):Hint? {
        if(q.source!="网页" || q.posts!=PublicLookup.PostAccess.REQUIRED_X || !q.latest ||
           pages.isEmpty() || pages.any{it.source !in setOf("网页","GitHub Release") ||
             !it.verified && CatalogEvidence.from(it)?.channel!=CatalogEvidence.Channel.MACOS})return null
        val topic=PublicWeb.Topic(q.text)
        val version=pages.flatMap{ResearchReview.versions(it)}.distinct().singleOrNull()
          ?.takeIf{numeric.matches(it)}?:return null
        val catalogs=pages.mapNotNull(CatalogEvidence::from)
        if(catalogs.any{!topic.namesProduct(it.product) || it.version!=version})return null
        val names=pages.flatMap{it.hits}.mapNotNull{hit->
          val release=hit.release?:return@mapNotNull null
          val match=tag.matchEntire(hit.url)?:return@mapNotNull null
          val product=match.groupValues[2]
          if(!release.project.substringAfterLast('/').equals(product,true) || !topic.namesProduct(product) ||
            version!=match.groupValues[3] || hit.currentVersion!=version ||
            version !in ReleaseEvidence.versions(hit.body))return@mapNotNull null
          product.lowercase()
        }
        val name=(names+catalogs.map{it.product.lowercase()}).distinct().singleOrNull()?:return null
        val search="site:x.com $name \"$version\""
        return if(PublicLookup.valid("网页",search))Hint(version,search,q) else null
      }
    }
  }
  companion object {
    private const val SOURCE="X (Web)"
    fun missing(term:String,reason:String)=
      PostSupplement(PublicPage(SOURCE,term,unavailable=reason.ifBlank{"未取得可核实的公开帖文"}),false)

    fun from(page:PublicPage,originals:Map<String,PublicWeb.Post>,needVersion:Boolean):PostSupplement {
      val topic=PublicWeb.Topic(page.term)
      val posts=page.hits.mapNotNull{hit->
        val link=PublicWeb.postLink(hit.url)?.takeIf{it==hit.url}?:return@mapNotNull null
        val post=originals[link]?.takeIf{it.text==hit.body && it.body.isNotBlank()}?:return@mapNotNull null
        // For topics with no Latin tokens the oEmbed classifier may have
        // only checked change wording. Require the actual product as well.
        if(!topic.hasTerms && !post.body.contains(page.term.removeSuffix(" release"),true))return@mapNotNull null
        val version=ReleaseEvidence.versions(post.body).singleOrNull()
          ?.takeUnless{ReleaseEvidence.incomplete(post.body,"version number")}
        val item=PublicHit(post.text,link,body=post.text)
        item to version
      }
      val selected=posts.firstOrNull{it.second!=null}?:posts.firstOrNull()?:return missing(page.term,page.reason)
      val version=selected.second
      val limitation=when {
        needVersion && version==null->"原帖未列明唯一可核实的版本号"
        posts.mapNotNull{it.second}.distinct().size>1->"原帖提及不同版本，无法确认当前版本"
        else->page.unavailable
      }
      // The compact receipt shows only the limitation on unverified rows.
      // Keep a short primary quote there without promoting it to "current".
      val note=if(limitation.isBlank())"" else {
        val body=originals.getValue(selected.first.url).body
        val at=version?.let{body.indexOf(it,ignoreCase=true)}?:0
        val start=(at-48).coerceAtLeast(0).let{if(body[it].isLowSurrogate() && it>0)it-1 else it}
        limitation+" · "+(if(start>0)"…" else "")+PublicWeb.compact(body.substring(start),140)
      }
      return PostSupplement(PublicPage(SOURCE,page.term,listOf(selected.first),note),version!=null)
    }
  }
}
