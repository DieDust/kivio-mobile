package app.kivio.agent

/** A source can prove a narrower fact even while another required
 * source is missing. Only typed, corroborated records can make it here.
 * Search snippets, model text and failure messages are never evidence. */
internal class CatalogEvidence private constructor(
  val product:String,val version:String,val url:String,val channel:Channel
) {
  enum class Channel { MACOS, CHANGELOG, PUBLISHER }

  fun answer(english:Boolean,complete:Boolean):String {
    val fact=when(channel){
      Channel.MACOS->if(english)"Homebrew lists $product for macOS at version $version."
        else "$product 浏览器的 macOS 分发版是 $version（Homebrew）。"
      Channel.CHANGELOG->if(english)"The first entry in the $product changelog is v$version."
        else "$product 更新日志的首个版本是 v$version。"
      Channel.PUBLISHER->if(english)"The $product release page lists version $version."
        else "$product 发布页标明的版本是 $version。"
    }
    val scope=when {
      complete->""
      channel==Channel.MACOS->if(english)"I couldn't independently confirm the publisher's release."
        else "尚未从官方发布页核实。"
      else->if(english)"Other requested sources remain unconfirmed." else "其余指定来源尚待核对。"
    }
    return listOf(fact,url,scope).filter{it.isNotBlank()}.joinToString("\n")
  }

  companion object {
    private val number=Regex("""\d{1,8}(?:\.\d{1,8}){1,3}""")
    private val first=Regex("""^更新日志首项 / First listed release · [vV]?(\d{1,8}(?:\.\d{1,8}){1,3})(?:\s|$)""")
    private val brand=Regex("""[a-zA-Z][a-zA-Z0-9-]{1,38}""")
    fun listed(hit:PublicHit):String?=hit.listedVersion?.takeIf{
      hit.currentVersion==null && hit.release==null && hit.snippet.isEmpty() &&
      first.find(hit.body)?.groupValues?.get(1)==it && it in ReleaseEvidence.versions(hit.body)
    }

    fun from(page:PublicPage):CatalogEvidence? {
      if(page.source!="网页" || page.publicationSet || page.hits.isEmpty())return null
      val topic=PublicWeb.Topic(page.term)
      val records=page.hits.filter{it.body.isNotBlank()}
      val hit=records.singleOrNull()?:return null
      if(hit.snippet.isNotBlank() || hit.release!=null || SourceCitations.link(page.source,hit)==null)return null
      val cask=PublicDocument.caskVersion(hit)
      if(cask!=null){
        val name=hit.label.substringBefore(" · ")
        if(!topic.namesProduct(name) || cask !in ReleaseEvidence.versions(hit.body))return null
        return CatalogEvidence(name,cask,hit.url,Channel.MACOS)
      }
      if(!page.verified)return null
      val target=PublicDocument.targets(page.term,listOf(hit),true).singleOrNull()?:return null
      if(!target.branded || target.repository!=null || !target.notes)return null
      val domain=PublicDocument.url(hit.url)?.topPrivateDomain()?.substringBefore('.')?:return null
      if(!brand.matches(domain) || !topic.namesProduct(domain))return null
      val name=Regex("(?<![a-zA-Z0-9_-])"+Regex.escape(domain)+"(?![a-zA-Z0-9_-])",RegexOption.IGNORE_CASE)
        .find(page.term)?.value?:return null
      val leading=listed(hit)
      val version=leading?:hit.currentVersion?:return null
      if(!number.matches(version) || version !in ReleaseEvidence.versions(hit.body))return null
      return CatalogEvidence(name,version,hit.url,if(leading!=null)Channel.CHANGELOG else Channel.PUBLISHER)
    }
  }
}
