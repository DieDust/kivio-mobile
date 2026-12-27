package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * Short-lived, owner-bound progress for a partial public lookup. No page
 * address, model prose, model handle, free-form notes or prior tool arguments.
 * The origin is used only to reject incompatible reuse, not as a destination.
 */
internal class PendingEvidence private constructor(private val rows:List<Row>,private val table:PublicTable.Dates?=null,
    private val replacement:String?=null){
  private data class Row(val label:String,val site:String,val brand:String,val version:String?,
    val values:Map<GoalCoverage.Field,String>,val missing:List<GoalCoverage.Field>)
  val hasValues get()=rows.any{it.values.isNotEmpty()}
  fun absent(key:String)=table?.absent(key)==true
  fun dates()=rows.mapNotNull{row->
    val version=row.version?:return@mapNotNull null
    row.values[GoalCoverage.Field.DATE]?.let{version to it}
  }
  fun menu()=JSONArray(rows.map{row->
    JSONObject().put("target",row.label)
      .put("checked",JSONObject().apply{for((field,value) in row.values)put(field.zh,value)})
      .put("missing",JSONArray(row.missing.map{it.zh}))
  })

  // Only the same, user-supplied document can extend these checks. The
  // route (and therefore its URL and any authorizations) dies this turn.
  fun withTable(raw:String,pages:List<PublicPage>,coverage:GoalCoverage,route:SearchRoute?):PendingEvidence{
    if(route==null || pages.size!=rows.size || rows.any{it.version==null || it.brand.isEmpty()} ||
        rows.map{it.brand}.distinct().size!=1 || coverage.checks.any{it.level==GoalCoverage.Level.CONFLICT})return this
    val url=pages.map{p->
      if(!p.selectedByModel || !p.verified || !PublicSearch.boundDocument(raw,p))return this
      p.hits.singleOrNull()?.takeIf{!it.extracted && !it.sourceTruncated && it.body.isNotBlank()}?.url?:return this
    }.distinct().singleOrNull()?:return this
    val grid=route.table(url)?:return this
    val checked=dates()
    if(checked.isEmpty() || checked.any{(key,date)->grid[key]!=date})return this
    return PendingEvidence(rows,grid)
  }

  // Allow only explicit keys from the current user. Never guess which
  // previous item a correction replaces or claim that we read it again.
  fun matches(prompt:String):List<Pair<String,String>>{
    if(table==null || !mayReuse(prompt))return emptyList()
    val keys=ReleaseEvidence.versions(prompt)
    if(keys.size !in 1..5)return emptyList()
    val words=ReleaseEvidence.mentions(prompt).toList().asReversed()
      .fold(prompt){text,(at,_)->text.replaceRange(at," ")}
    val topic=PublicWeb.Topic(words)
    if(topic.hasTerms && !topic.groundedIn(rows.first().brand))return emptyList()
    return keys.filter{v->rows.none{it.version==v}}.mapNotNull{v->table[v]?.let{v to it}}
  }

  fun intervals(prompt:String,additional:List<Pair<String,String>>):String{
    if(!mayReuse(prompt) || !RecentDialogue.comparesDates(prompt) ||
        GoalCoverage.fields(prompt).any{it!=GoalCoverage.Field.DATE && it!=GoalCoverage.Field.VERSION})return ""
    val operands=dates()+additional
    if(operands.size!=rows.size || !operands.map{it.first}.containsAll(ReleaseEvidence.versions(prompt)))return ""
    return RecentDialogue.intervals(operands.map{it.second},prompt)
  }

  private fun mayReuse(prompt:String)=PublicSearch.mayClarify(prompt) && !refresh.containsMatchIn(prompt) &&
    !PublicWeb.requiresCurrent(prompt) && !PublicSearch.needsPlanner(prompt)

  // Re-key an unresolved operand only when the user's new identifier and
  // the model's independently scoped continuation agree. Do not rewrite
  // user text, a tool argument, a confirmed row or a publisher constraint.
  fun revised(question:String,prompt:String,steps:List<GoalStep>):Pair<String,PendingEvidence>?{
    if(!mayReuse(prompt) || !RecentDialogue.comparesDates(prompt) || steps.isEmpty() ||
        rows.any{it.version==null || it.brand.isEmpty()})return null
    val publisher=rows.first()
    if(rows.any{it.brand!=publisher.brand || it.site!=publisher.site})return null
    val known=rows.map{it.version}.toSet()
    val user=ReleaseEvidence.versions(prompt)
    val key=(user-known).singleOrNull()?:return null
    val requested=steps.flatMap{step->
      if(step.tool!="search" || step.target!="网页" || !step.requiredSite.equals(publisher.site,true) ||
          !step.requireBody || !ReleaseTargets.matches(step.value,publisher.brand))return null
      ReleaseEvidence.versions(step.value)
    }.toSet()
    // If the whole page failed, the new plan must independently identify
    // the replacement by retaining every other key. A shortened retry
    // alone cannot decide which of several missing rows the user meant.
    val unresolved=rows.filter{GoalCoverage.Field.DATE in it.missing}
    val gap=unresolved.singleOrNull{it.version !in requested}?:return null
    val old=gap.version?:return null
    if(old in user || requested-known!=setOf(key) || unresolved.size>1 && requested!=known-old+key ||
        steps.any{old in ReleaseEvidence.versions(it.objective)})return null
    val at=ReleaseEvidence.mentions(question).singleOrNull{it.second==old}?.first?:return null
    val updated=question.replaceRange(at,question.substring(at).replace(old,key,ignoreCase=true))
    if(ReleaseEvidence.versions(updated)!=known-old+key || !PublicSearch.mayClarify(updated))return null
    val newGap=gap.copy(label=key,version=key,values=emptyMap(),missing=(gap.missing+gap.values.keys).distinct())
    return updated to PendingEvidence(rows.map{if(it==gap)newGap else it},replacement=key)
  }

  private fun changesKeys(prompt:String):Boolean{
    val keys=ReleaseEvidence.versions(prompt)
    return keys.isNotEmpty() && (replacement !in keys || !rows.map{it.version}.containsAll(keys))
  }

  private fun match(term:String,site:String):Row?{
    if(site.isBlank())return null
    val key=ReleaseEvidence.versions(term).singleOrNull()?:return null
    return rows.singleOrNull{it.version==key && it.site==site && it.brand.isNotEmpty() &&
      ReleaseTargets.matches(term,it.brand)}
  }

  // Normalize only a locally scoped, version-only lookup. The result is
  // for checking an existing receipt, never for constructing a new query.
  private fun identified(question:String,page:PublicPage):PublicPage{
    val term=ReleaseTargets.evidenceTerm(page.term,page.requiredSite,question)
    return if(term==page.term)page else page.copy(term=term)
  }

  // "How far apart?" carries its operands even if it doesn't repeat the
  // earlier field names. A successful read by itself proves neither date.
  private fun pendingComparison(prompt:String)=RecentDialogue.comparesDates(prompt) && mayReuse(prompt) &&
    !changesKeys(prompt) && GoalCoverage.fields(prompt).isEmpty() &&
    rows.all{it.version!=null && it.brand.isNotEmpty()} && rows.any{GoalCoverage.Field.DATE in it.missing}

  // Only after a continuation has exhausted its reads. A comparison is
  // undefined if an input is missing. Do not ask a prose model to invent
  // an operand. A conflict or a receipt outside the original scope cannot
  // revalidate a remembered value.
  fun incompleteComparison(question:String,prompt:String,pages:List<PublicPage>,english:Boolean):String?{
    if(!pendingComparison(prompt))return null
    val next=continued(question,prompt,pages)
    if(next?.dates()?.size==rows.size)return null
    val keys=next?.rows.orEmpty().filter{GoalCoverage.Field.DATE !in it.values}.mapNotNull{it.version}
    if(keys.isEmpty())return if(english)"The release dates could not be verified together, so I can’t compare them."
      else "发布日期还没核对齐，暂时无法比较。"
    return if(english)"I couldn’t verify the release date for "+keys.joinToString(", ")+". I can’t compare the dates yet."
      else keys.joinToString("、")+" 的发布日期尚未核实，暂时无法比较。"
  }

  // Suppress an already verified operand only if the new planner chose
  // exactly the outstanding one, on the same publisher, for this comparison.
  fun remainingKey(question:String,prompt:String,q:PublicLookup.Query):String?{
    if(!pendingComparison(prompt) || dates().size!=rows.size-1 || q.source!="网页" || !q.requireBody ||
        !q.siteAllowed() || q.requiredSite.isBlank() || q.postSite || q.discoveryOnly)return null
    val key=match(ReleaseTargets.evidenceTerm(q.text,q.requiredSite,question),q.requiredSite)?:return null
    return key.version?.takeIf{GoalCoverage.Field.DATE in key.missing &&
      rows.all{it.brand==key.brand && it.site==key.site}}
  }

  // Another incomplete attempt can replace observations for a key, never
  // another key's progress. Rebuild the requested rows in their original
  // order so a narrow retry cannot become the whole question.
  fun continued(question:String,prompt:String,pages:List<PublicPage>):PendingEvidence?{
    val batch=observations(question,prompt,pages)?:return null
    val current=from(question,batch.pages,batch.coverage)?:return null
    return PendingEvidence(rows.mapIndexed{i,old->
      if(i !in batch.requested)return@mapIndexed old
      val receipts=current.rows[i]
      if(old.values.any{(field,value)->receipts.values[field]?.let{it!=value}==true} ||
          batch.coverage.forPage(i).missing.any{it.level==GoalCoverage.Level.CONFLICT})return null
      receipts
    })
  }

  // Keep the public question for interpreting the claims, and only this
  // turn's selected windows for attaching citations. Unvisited targets
  // have empty receipts. A remembered scalar can never supply a URL.
  class Claims(val question:String,val pages:List<PublicPage>,val requested:Set<Int>){
    val coverage=GoalCoverage.public(question,pages)
  }
  fun claims(question:String,prompt:String,pages:List<PublicPage>):Claims?{
    if(!pendingComparison(prompt) || pages.any{!it.verified || !it.selectedByModel})return null
    return observations(question,prompt,pages)
  }

  private fun observations(question:String,prompt:String,pages:List<PublicPage>):Claims?{
    if(pages.isEmpty() || !mayReuse(prompt) || changesKeys(prompt) || GoalCoverage.fields(prompt).isNotEmpty() ||
        rows.any{it.version==null || it.brand.isEmpty()})return null
    val receipts=if(pages.size==1 && ReleaseEvidence.versions(pages.single().term).size!=1)
      ReleaseTargets.assessment(question,pages) else pages
    val updated=receipts.map{identified(question,it)}.associateBy{page->
      if(page.source!="网页" || page.requestBlocked)return null
      match(page.term,page.requiredSite)?:return null
    }
    if(updated.size!=receipts.size)return null
    val ordered=rows.map{row->updated[row]?:PublicPage("网页",row.brand+" "+row.version,requiredSite=row.site)}
    return Claims(question,ordered,rows.indices.filterTo(mutableSetOf()){rows[it] in updated})
  }

  // The planner explicitly requested reuse. Suppress only a duplicate
  // public step with a complete scalar join. Never reinterpret a new task,
  // drop the last step or broaden a site's permitted set of destinations.
  fun remaining(steps:List<GoalStep>,prompt:String):List<GoalStep>{
    if(steps.size !in 2..5 || steps.size!=rows.size || !RecentDialogue.comparesDates(prompt) ||
        !mayReuse(prompt) || changesKeys(prompt) ||
        GoalCoverage.fields(prompt).isNotEmpty())return steps
    val targets=steps.map{step->
      if(step.tool!="search" || step.target!="网页" || step.coverage.isNotBlank() || !step.requireBody)return steps
      val row=match(step.value,step.requiredSite)?:return steps
      val fields=GoalCoverage.fields(step.objective,individual=true)
      if(GoalCoverage.Field.DATE !in fields || fields.any{it !in row.values && it !in row.missing} ||
          ReleaseEvidence.versions(step.objective)!=setOf(row.version) ||
          !ReleaseTargets.matches(step.objective,row.brand))return steps
      row
    }
    if(targets.distinct().size!=steps.size || targets.none{it.missing.isNotEmpty()})return steps
    return steps.filterIndexed{i,_->targets[i].missing.isNotEmpty()}
  }

  fun comparison(question:String,prompt:String,current:PublicPage?):String{
    if(current==null || !pendingComparison(prompt) || rows.any{it.brand!=rows.first().brand || it.site!=rows.first().site})
      return ""
    val dates=continued(question,prompt,listOf(current))?.dates()?:return ""
    return if(dates.size==rows.size)RecentDialogue.intervals(dates.map{it.second},prompt) else ""
  }

  companion object {
    // An explicit fresh read takes precedence over a reuse suggestion.
    private val refresh=Regex("""(?i)重新|重查|复查|复核|再查|再核|重读|更新一下|\b(?:again|recheck|reverify|refresh|anew|fresh)\b""")
    fun from(question:String,pages:List<PublicPage>,coverage:GoalCoverage):PendingEvidence?{
      if(pages.size !in 2..5 || coverage.checks.isEmpty())return null
      val names=ReleaseTargets.byTerm(question,pages).keys
      val versions=ReleaseEvidence.versions(question)
      val rows=pages.mapIndexed{i,page->
        val checks=coverage.forPage(i).checks
        val version=checks.mapNotNull{it.version}.distinct().singleOrNull()?.takeIf{it in versions}
        val label=version?:names.singleOrNull{ReleaseTargets.matches(page.term,it)}?:return null
        val site=page.requiredSite
        val brand=if(site.isEmpty())"" else PublicDocument.url("https://$site/")?.topPrivateDomain()
          ?.substringBefore('.')?.takeIf{it.length>=3 && !PublicWeb.genericWord(it) &&
            ReleaseTargets.matches(question,it) && ReleaseTargets.matches(page.term,it)}.orEmpty()
        val values=checks.filter{c->c.level==GoalCoverage.Level.BODY && page.selectedByModel && page.verified &&
          c.field in setOf(GoalCoverage.Field.VERSION,GoalCoverage.Field.DATE) && c.value!=null &&
          page.hits.any{it.url in c.urls && it.body.isNotBlank()}}.associate{it.field to checkNotNull(it.value)}
        Row(label,site,brand,version,values,checks.map{it.field}.filterNot{it in values})
      }
      if(rows.distinctBy{it.label.lowercase()}.size!=rows.size)return null
      return PendingEvidence(rows)
    }
  }
}
