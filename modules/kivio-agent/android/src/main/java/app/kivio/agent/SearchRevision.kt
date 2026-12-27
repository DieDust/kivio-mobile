package app.kivio.agent

/** In-memory only, one synchronous handoff from a guided turn to its
 * replacement. A late callback cannot add to a frozen set of receipts. */
internal class SearchRevision {
  private val pages=linkedMapOf<PublicLookup.Query,PublicPage>()
  private var original=emptySet<PublicLookup.Query>()
  private var sealed=false
  @Synchronized fun begin(queries:List<PublicLookup.Query>){
    if(!sealed && original.isEmpty() && TaskResearch.canReviewEarly(queries))original=queries.toSet()
  }
  @Synchronized fun accept(query:PublicLookup.Query,page:PublicPage){
    if(sealed || query !in original || page.term!=query.text || page.source!=query.source ||
      !page.verified || !page.selectedByModel || page.installedVersion.isNotBlank() ||
      page.hits.isEmpty() || page.hits.any{it.body.isBlank()} || !query.siteAllowed() ||
      query.scoped(page).hits.size!=page.hits.size)return
    val coverage=GoalCoverage.public(query.objective.orEmpty(),listOf(page))
    if(coverage.missing.isEmpty())pages[query]=page
  }
  @Synchronized fun freeze():SearchRevision? {
    sealed=true
    return takeIf{pages.isNotEmpty()}
  }
  @Synchronized fun matching(next:List<PublicLookup.Query>):Map<PublicLookup.Query,PublicPage>{
    // A no-op replan is not evidence the correction was understood. Require
    // one changed objective and at least one exact, independently scoped match.
    if(!sealed || !TaskResearch.canReviewEarly(next) || original==next.toSet())return emptyMap()
    return pages.filterKeys{it in next}
  }
}
