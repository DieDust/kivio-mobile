package app.kivio.agent

/** A foreground read has no feed event subscription. Sample the existing
 * accessibility tree on the main handler, using per-action quiet periods and
 * an upper bound like ETA's UiSettleGate. Fingerprints are for timing only,
 * never for dispatch, editor ownership, or proof. */
internal class VisiblePostSettle {
  private var start:Long?=null
  private var changed=0L
  private var sample=0
  private var window:Int?=null
  private var quiet=90L
  private var limit=300L
  private var seeking=false
  var moving=false
    private set

  fun reset(action:String="",seek:Boolean=false){
    start=null
    window=null
    moving=false
    seeking=seek
    quiet=when(action){"type"->100L;"tap"->110L;"scroll"->140L;else->90L}
    limit=when{seek || action=="scroll"->650L;action=="tap"->480L;action=="type"->420L;else->300L}
  }

  /** Return a delay for another read. Zero only permits planning on this
   * observation. In particular a moving page cannot validate an old reply. */
  fun delay(page:ObservedPage,now:Long):Long {
    val stamp=listOf(page.nodes,page.text,page.headings,page.selectedTabs,page.searchFeedback,page.viewport).hashCode()
    if(start==null || window!=page.window || now<changed){
      start=now
      window=page.window
      changed=now
      moving=false
    }else if(sample!=stamp){
      changed=now
      moving=true
    }
    sample=stamp
    val left=limit-(now-checkNotNull(start))
    if(left<=0L)return 0L
    val loading=page.searchFeedback==SearchFeedback.LOADING
    val missing=seeking && page.nodes.none{VisibleNavigation.priority(page.app,it)>0} && page.rows.isEmpty()
    if(loading || missing)return minOf(left,160L)
    return minOf(left,(quiet-(now-changed)).coerceAtLeast(0L))
  }

  companion object {
    // A moving timeline is independent of fixed search chrome. Never resolve
    // a changed id by label. Require the whole original node including bounds,
    // the current editor and the same action semantics in both observations.
    fun stableRoute(before:ObservedPage,now:ObservedPage,step:Decision,goal:String,query:VisibleQuery?):Boolean {
      if(step.type !in setOf("tap","type","scroll") || step.checks.isNotEmpty() || step.reason.isNotEmpty() ||
         before.app!=now.app || before.window!=now.window || before.viewport!=now.viewport ||
         before.headings!=now.headings || before.searchFeedback!=now.searchFeedback ||
         now.searchFeedback==SearchFeedback.LOADING || !now.stillApplies(before,step) ||
         !PostExcerpt.scoped(before,goal) || !PostExcerpt.scoped(now,goal))return false
      val target=before.nodes.singleOrNull{it.id==step.id}?:return false
      if(target.inCollection || target.bounds.isBlank() || now.nodes.singleOrNull{it.id==step.id}!=target)return false
      if(target.kind !in setOf("search","down","up") && !VisibleNavigation.searchEntry(now.app,target) &&
         !VisibleNavigation.resultTab(target,now.app) && target!=PostResultPage.reopen(now,goal))return false
      fun fixed(page:ObservedPage)=page.nodes.filter{node->node.selected || node.kind=="search" ||
        node.imeSearch.isNotBlank() || VisibleNavigation.priority(page.app,node)>0}
      if(fixed(before)!=fixed(now))return false
      if(now.nodes.any{it.kind=="search" && it.context.isNotEmpty() && query?.matches(now,it)!=true})return false
      return VisibleNavigation.allowed(before,step,goal,query) && VisibleNavigation.allowed(now,step,goal,query)
    }

    /** Losing a submitted field can expose a different entrance. It cannot
     * grant a replacement editor or a second submit. The caller must drop
     * the old binding and plan again on a fresh live observation. */
    fun lostField(before:ObservedPage,now:ObservedPage,step:Decision,goal:String,query:VisibleQuery?,
                  attempts:PostAttempts):Boolean {
      if(step.type!="tap" || before.app!=now.app || before.window!=now.window || query==null || query.spent ||
         !PostExcerpt.scoped(before,goal) || !PostExcerpt.scoped(now,goal))return false
      val original=before.nodes.singleOrNull{it.kind=="search"}?:return false
      if(!query.matches(before,original) || !attempts.tried(original.context) ||
         !(original.id==step.id && VisibleNavigation.searchAction(original.imeSearch) ||
           VisibleNavigation.submitButton(before,step)))return false
      val fields=now.nodes.filter{it.kind=="search"}
      return fields.isEmpty() || fields.size==1 && fields.single().let{
        it.context.isEmpty() && PostResultPage.editField(it) && it.role==original.role && it.key==original.key
      }
    }
  }
}
