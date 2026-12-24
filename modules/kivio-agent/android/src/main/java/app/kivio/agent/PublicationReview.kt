package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** A model selects observations by number. It never supplies an endpoint,
 * version, platform, publication date or a package name to the reader. */
internal class PublicationReview private constructor(
  val query:PublicLookup.Query, private val original:PublicLookup.Query,
  private val brief:ResearchBrief, private val choices:Map<Int,PublicHit>
) {
  fun request(base:String):JSONObject {
    val packet=if(base.isNotEmpty())JSONObject(base) else JSONObject()
      .put("query",subject(query)).put("latest",true).put("requestVersion",brief.version)
    return packet.put("releaseSources",JSONArray(choices.map{(id,hit)->
      describe(hit,id).put("scope",if(hit.currentVersion==null)"repository" else "latest_stable_only")
    })).put("canVerify",false)
      .put("outcome","LIMITED_SCOPE")
      .put("canRetry",query.source=="网页")
  }

  fun source(id:Int)=choices[id]

  /** A separate tool receipt stays available if the next model request
   * times out. Catalog data cannot replace another project's result. */
  fun read(source:PublicHit,page:PublicPage?):List<PublicHit>{
    if(page==null || !page.verified || page.source!=query.source || page.term!=query.text)return emptyList()
    val owner=ReleaseCatalog.repository(query,source)?:return emptyList()
    val rows=page.hits.filter{
      ReleaseCatalog.repository(query,it)==owner && ReleaseCatalog.version(it)!=null
    }
    if(rows.isEmpty())return emptyList()
    // Keep the original provider's declared latest stable tag even when a
    // busy preview channel pushed it off the first page.
    val stable=source.takeIf{it.currentVersion!=null && ReleaseCatalog.prerelease(it)==false}
    return (listOfNotNull(stable)+rows).distinctBy{it.url}.take(5)
  }

  fun observation(rows:List<PublicHit>,previous:List<String>,outcomes:List<String>):JSONObject{
    val packet=JSONObject().put("query",subject(query)).put("outcome","PUBLICATIONS_READ")
      .put("latest",true).put("requestVersion",brief.version)
      .put("canRetry",query.source=="网页").put("compareInstalled",brief.allowLocalComparison)
      .put("publications",JSONArray(rows.mapIndexed{i,row->describe(row,i+1)}))
    if(previous.isNotEmpty())packet.put("previous",JSONArray(previous)).put("outcomes",JSONArray(outcomes))
    return brief.attach(packet,original).put("originalQuery",subject(original))
  }

  private fun describe(hit:PublicHit,id:Int):JSONObject{
    val release=hit.release
    return JSONObject().put("source",id).put("product",release?.project)
      .put("date",release?.date).put("version",ReleaseCatalog.version(hit))
      .put("prerelease",ReleaseCatalog.prerelease(hit))
      .put("platforms",JSONArray(release?.platforms.orEmpty().sorted()))
      .put("notes",ResearchReview.publicExtract(release?.notes.orEmpty(),if(brief.changes)320 else 100))
  }

  data class Decision(val page:PublicPage,val compareInstalled:Boolean)

  private fun matches(hit:PublicHit,target:String):Boolean{
    val platforms=hit.release?.platforms.orEmpty()
    return target.lowercase() in platforms ||
      target=="Desktop" && platforms.any{it in setOf("linux","macos","windows")}
  }
  private fun relevant(hit:PublicHit)=(!brief.stableOnly || ReleaseCatalog.prerelease(hit)==false) &&
    (brief.platforms.isEmpty() || brief.platforms.any{matches(hit,it)})

  private fun family(hit:PublicHit):Pair<Set<String>,String>{
    val name=ReleaseCatalog.version(hit).orEmpty().substringAfter('-',"").takeWhile(Char::isLetter)
    return hit.release?.platforms.orEmpty() to
      (if(ReleaseCatalog.prerelease(hit)==false)"stable" else name.lowercase().ifEmpty{"preview"})
  }

  fun candidates(rows:List<PublicHit>)=rows.filter(::relevant).sortedWith(
    compareByDescending<PublicHit>{it.currentVersion!=null}.thenByDescending{it.release?.date}
  ).distinctBy(::family)

  private fun complete(rows:List<PublicHit>,selected:List<PublicHit>):Boolean{
    if(selected.isEmpty() || brief.platforms.any{p->selected.none{matches(it,p)}})return false
    val options=candidates(rows)
    if(selected.any{it !in options})return false
    if(brief.changes && selected.all{it.release?.notes.isNullOrBlank()})return false
    // A narrower search must not silently substitute a desktop release
    // for a phone build, or ignore the publisher's stable channel.
    val required=options.filter{it.currentVersion!=null ||
      brief.platforms.isEmpty() && matches(it,"Android")}
    return selected.containsAll(required)
  }

  fun select(rows:List<PublicHit>,reply:String):Decision? {
    if(reply.length !in 2..512)return null
    val result=runCatching{PlanWire.envelope(reply) as? JSONObject}.getOrNull()?:return null
    if(result.keys().asSequence().any{it!="use" && it!="compareInstalled"})return null
    val compare=result.opt("compareInstalled")?:false
    if(compare !is Boolean || compare && !brief.allowLocalComparison)return null
    val ids=result.optJSONArray("use")?:return null
    if(ids.length() !in 1..rows.size)return null
    val selected=List(ids.length()){i->
      val id=ids.opt(i) as? Int?:return null
      rows.getOrNull(id-1)?:return null
    }
    if(selected.distinct().size!=selected.size || !complete(rows,selected))return null
    return Decision(PublicPage(query.source,query.text,selected,publicationSet=true),compare)
  }

  fun partial(rows:List<PublicHit>):PublicPage{
    val options=candidates(rows)
    val reason=when{
      brief.platforms.isNotEmpty() && brief.platforms.any{p->options.none{matches(it,p)}}->"尚缺指定平台的发布依据"
      brief.changes && options.all{it.release?.notes.isNullOrBlank()}->"未核实更新内容"
      else->"已读发布记录，尚未完成范围核对"
    }
    return PublicPage(query.source,query.text,options,reason,publicationSet=options.isNotEmpty())
  }

  companion object {
    fun subject(query:PublicLookup.Query)=if(query.source=="GitHub Release" || query.source=="GitHub 仓库")
      query.text.substringAfterLast('/') else query.text
    fun prepare(original:PublicLookup.Query,query:PublicLookup.Query,page:PublicPage,
                brief:ResearchBrief,seen:Set<String> = emptySet()):PublicationReview?{
      if(!brief.version && !brief.changes || query.text!=page.term || query.source!=page.source ||
         query.posts==PublicLookup.PostAccess.REQUIRED_X)return null
      val choices=linkedMapOf<Int,PublicHit>()
      for((i,hit) in page.hits.take(5).withIndex()){
        val owner=ReleaseCatalog.repository(query,hit)?:continue
        if(owner.lowercase() in seen || ReleaseCatalog.repository(original,hit)==null)continue
        if(brief.stableOnly && brief.platforms.isEmpty() && !brief.changes && hit.currentVersion!=null)continue
        choices[i+1]=hit
      }
      if(choices.isEmpty())return null
      return PublicationReview(query,original,brief,choices)
    }

    /** Format from checked observations, including channel restrictions.
     * The model is not allowed to create version numbers or source links. */
    fun format(hits:List<PublicHit>,english:Boolean,notes:Boolean):String{
      val names=mapOf("android" to "Android","ios" to "iOS","macos" to "macOS",
        "windows" to "Windows","linux" to "Linux","desktop" to if(english)"Desktop" else "桌面")
      return hits.mapNotNull{hit->
        val data=hit.release?:return@mapNotNull null
        val version=ReleaseCatalog.version(hit)?:return@mapNotNull null
        val pre=ReleaseCatalog.prerelease(hit)?:return@mapNotNull null
        val platform=data.platforms.mapNotNull(names::get).joinToString("/")
        val channel=if(pre){if(english)"Pre-release" else "预发布"}else{if(english)"Stable" else "正式版"}
        val excerpt=if(notes)ResearchReview.excerpt(data.notes,200) else ""
        val label=listOf(data.project,platform,version,channel,data.date).filter{it.isNotEmpty()}.joinToString(" · ")
        listOf(label,excerpt,hit.url).filter{it.isNotEmpty()}.joinToString("\n")
      }.distinct().joinToString("\n\n")
    }
  }
}
