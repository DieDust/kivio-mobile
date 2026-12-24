package app.kivio.agent

import app.kivio.agent.RouteNotes.Way

/** Read → decide → revalidate → act → verify. At most one action is in
 * flight; a late response from an app never causes a second tap. */
internal class OnScreenStage @JvmOverloads constructor(
  val goal:OnScreenGoal, private val route:RouteNotes.Attempt?=null, private val foregroundClock:Boolean=false
) {
  sealed interface Outcome {
    data object Wait:Outcome
    data object NewEntry:Outcome
    data object ShowPage:Outcome
    data class Act(val decision:Decision):Outcome
    data class Done(val text:String,val verified:Boolean=true):Outcome
    data class Stop(val text:String,val needsInput:Boolean=false,val missingPost:Boolean=false):Outcome
  }

  private var waiting:Pair<ObservedPage,Decision>?=null
  val pending get()=waiting?.second
  val math=goal.calculation?.let(::CalculatorProgress)
  private val tried=linkedSetOf<Way>()
  private var path:Way?=null
  private var sentAt=0L
  private var still=0
  private var openedDrawer=false
  private var showAt:Long?=null
  var replans=0
    private set
  val preferTab get()=route?.preferred==Way.TAB
  fun dispatchedShow(now:Long=System.nanoTime()/1_000_000L){
    showAt=now
    tried.add(Way.SHOW)
  }
  private var missingTab:ObservedPage?=null
  private var missingSince=0L
  private var missingReads=0
  // A previously successful tab can disappear or fail after a layout change.
  // Switch once to the system's read-only action for this exact destination.
  // A missing tree, editor, ambiguous selection or changed page is not a miss.
  private fun alternateClock(page:ObservedPage,now:Long,moved:Boolean):Boolean {
    if(!foregroundClock || !preferTab || Way.SHOW in tried || goal.destination !in setOf("timers","alarms") ||
      goal.objective.isNotBlank() || goal.lookup!=null || !TaskRouter.knownHandler("clock",goal.app))return false
    val before=waiting?.first
    val eligible=page.selectedTabs.singleOrNull() in PageFacts.clockTabs &&
      !page.hasEditor && !page.hasDraft && page.nodes.none{it.kind=="search"}
    if(!eligible || moved || (before!=null && (path!=Way.TAB || !page.unchangedExceptIds(before))) ||
        (before==null && (path!=null || goal.options(page).isNotEmpty()))){
      missingTab=null
      return false
    }
    if(missingTab?.let(page::unchangedExceptIds)!=true){
      missingTab=page
      missingSince=if(before==null)now else sentAt
      missingReads=0
    }
    if(++missingReads<3 || now-missingSince<1100L)return false
    route?.rejected(Way.TAB)
    tried.add(Way.TAB)
    tried.add(Way.SHOW)
    waiting=null
    path=null
    lastState=null
    missingTab=null
    replans++
    return true
  }
  private var lastState:Int?=null
  private var acquired=false
  private var waitingForCounter=0
  private val attempted=HashSet<Pair<Int,String>>()

  fun observe(page:ObservedPage?,now:Long=System.nanoTime()/1_000_000L):Outcome {
    if(page==null)return if(acquired)Outcome.Stop("已离开目标应用，操作已停止。") else Outcome.Wait
    if(page.app!=goal.app.packageId || page.blocked)return Outcome.Stop("当前页面不适合继续操作。")
    acquired=true
    val previous=waiting
    if(previous!=null && path!=null && (previous.first.window!=page.window ||
        page.hasDraft && !previous.first.hasDraft))return Outcome.Stop("目标窗口或输入状态已改变，已停止。")
    val moved=previous!=null && (page.changedSince(previous.first,previous.second) ||
      path==Way.DRAWER && page.nodes.any{it.fileZone=="roots"} && previous.first.nodes.none{it.fileZone=="roots"})
    val scrolled=moved && previous?.second?.type=="scroll"
    val state=math?.observe(page)
    if(state==CalculatorProgress.State.VERIFIED)return Outcome.Done(math!!.goal.summary)
    if(state==CalculatorProgress.State.WAIT)return Outcome.Wait
    if(state==CalculatorProgress.State.KEEP)return Outcome.Stop(preserved())
    if(math==null)goal.verified(page,false,scrolled)?.let{
      // A restored Clock can expose the selected tab before the digits.
      // Wait for its own counter, without touching the start or reset keys.
      if(goal.destination=="stopwatch" && PageFacts.state(page).isEmpty()){
        if(waitingForCounter++<8)return Outcome.Wait
        return Outcome.Done("已打开秒表，暂时无法核实读数。",verified=false)
      }
      val way=path?:showAt?.let{Way.SHOW}
      if(way!=null && path!=Way.DRAWER && goal.selectedBy(page,way))
        route?.verified(if(openedDrawer && way==Way.ROOT)Way.DRAWER else way)
      return Outcome.Done(it)
    }
    if(alternateClock(page,now,moved))return Outcome.ShowPage
    if(previous!=null && !moved){
      // Files exposes two distinct, read-only controls for the same outcome.
      // A clock key, scroll, editor or calculator must never replay.
      val before=previous.first
      val current=path
      if(current!=Way.FILTER && current!=Way.DRAWER)return Outcome.Wait
      if(before.window!=page.window || page.hasDraft || page.hasEditor || page.nodes.any{it.kind=="search"})
        return Outcome.Stop("页面有新的输入或窗口，已停止切换。")
      if(!page.unchangedExceptIds(before)){
        still=0
        return Outcome.Wait
      }
      if(++still<3 || now-sentAt<1100L)return Outcome.Wait
      route?.rejected(current)
      if(goal.options(page).none{it.way !in tried})return Outcome.Wait
      replans++
    }
    if(moved && path==Way.DRAWER && page.nodes.any{it.fileZone=="roots"})openedDrawer=true
    waiting=null
    // Require the same layout twice before touching a newly displayed
    // destination, including after the app opens its navigation drawer.
    if(lastState!=page.actionState){
      lastState=page.actionState
      return Outcome.Wait
    }
    if(state==CalculatorProgress.State.NEW_ENTRY) {
      math!!.resetRequested()
      return Outcome.NewEntry
    }
    val next=if(math!=null || goal.destination=="up" || goal.destination=="down"){
      goal.next(page,false,false)?:return Outcome.Wait
    }else{
      val options=goal.options(page).filterNot{it.way in tried}
      val preferred=if(route?.preferred==Way.ROOT)Way.DRAWER else route?.preferred
      val selected=options.firstOrNull{it.way==preferred}?:options.firstOrNull()?:return Outcome.Wait
      if(showAt!=null && path==null){
        // SHOW_* may first resume the previous tab. Allow it to settle.
        if(now-checkNotNull(showAt)<1000L)return Outcome.Wait
        if(page.hasDraft || page.hasEditor || page.nodes.any{it.kind=="search"})return Outcome.Wait
        route?.rejected(Way.SHOW)
        replans++
      }
      path=selected.way
      tried.add(selected.way)
      selected.decision
    }
    val kind=next.reason.ifEmpty{next.type}
    if(!attempted.add(page.actionState to kind))return Outcome.Stop("页面没有继续变化，已停止重复操作。")
    sentAt=now
    still=0
    math?.pressed(page,next)
    waiting=page to next
    return Outcome.Act(next)
  }

  fun preserved()="保留了计算器原输入，未在应用中核对。本机计算结果为 "+math?.goal?.summary
  fun safeFallback(seen:ObservedPage,fresh:ObservedPage?,remaining:List<OnScreenGoal>):Boolean {
    if(fresh==null || fresh.blocked || seen.blocked || seen.window!=fresh.window ||
       seen.app!=goal.app.packageId || fresh.app!=seen.app || fresh.mathInput!=seen.mathInput ||
       fresh.mathResult!=seen.mathResult || seen.mathInput.isBlank())return false
    return math!=null && !math.submitted && attempted.isEmpty() && remaining.all{it.independentOf(goal.app)}
  }
}
