package app.kivio.agent

/** Only a blank keypad, or the exact acknowledged prefix from our last key,
 * can accept input. A new window or a moving label is never an acknowledgement. */
internal class CalculatorProgress(val goal:CalculatorGoal) {
  enum class State { WAIT, KEEP, NEW_ENTRY, READY, VERIFIED }
  private var pending=""
  private var before:String?=null
  private var resetting=false
  var submitted=false
    private set

  fun observe(page:ObservedPage):State {
    if(page.blocked)return State.KEEP
    if(submitted)return if(goal.verified(page,true))State.VERIFIED else State.WAIT
    val value=goal.entry(page)?:return State.WAIT
    val old=page.app=="org.fossify.math" && page.mathInput.isNotBlank()
    if(resetting && old)return State.WAIT
    if(old){
      if(before!=null || pending.isNotEmpty())return State.KEEP
      if(goal.verified(page,true))return State.VERIFIED
      return State.NEW_ENTRY
    }
    val zero=if(goal.keys.startsWith('0') && value=="0")"0" else ""
    val expected=pending.ifEmpty{zero}
    if(value!=expected)return if(value==before)State.WAIT else State.KEEP
    return State.READY
  }

  // Readiness is never a tap authorization. The normal fresh tree + exact
  // prefix checks still run immediately before performing the action.
  fun readyAtLaunch(page:ObservedPage):Boolean =
    observe(page)==State.READY && goal.next(page)!=null

  companion object {
    // Spend the first few frames checking for a responsive keypad, then back
    // off. Slow cold launches and delayed equals animations retain their budget.
    private val openDelays=longArrayOf(150,100,145,190,260,340,400)
    private val keyDelays=longArrayOf(52,84,135,205,280,380,415,430)
    fun launchDelay(misses:Int)=openDelays.getOrNull(misses)?:470L
    fun acknowledgement(misses:Int)=keyDelays.getOrNull(misses)
    const val LAUNCH_ATTEMPTS=17
  }

  /** Identity and equation must both survive the time between the first read
   * and dispatch. A second occurrence of the same digit is ambiguous. */
  fun stableKey(seen: ObservedPage, fresh: ObservedPage, key: Decision): Boolean =
    key.type == "tap" && fresh.stillApplies(seen, key) &&
      goal.next(seen) == key && goal.next(fresh) == key

  fun resetRequested(){resetting=true}

  fun pressed(page:ObservedPage,key:Decision) {
    val prefix=checkNotNull(goal.entry(page))
    before=prefix
    resetting=false
    submitted=key.reason=="equals"
    pending=if(submitted)prefix else goal.keys.take(prefix.length+1)
  }
}

/** Short-lived, process-local proof of our own finished calculation.
 * No arbitrary action, caller-supplied package or label can clear an entry. */
internal class PreviousCalculation {
  private data class Entry(val display:Int,val goal:CalculatorGoal,val at:Long)
  private var last:Entry?=null

  fun remember(display:Int,page:ObservedPage,goal:CalculatorGoal,now:Long) {
    last=if(page.app=="org.fossify.math" && goal.verified(page,true))Entry(display,goal,now) else null
  }
  fun consume(display:Int,page:ObservedPage,now:Long):Boolean {
    val saved=last?:return false
    last=null
    return display==saved.display && page.app=="org.fossify.math" && now-saved.at in 0..600_000L &&
      saved.goal.verified(page,true)
  }
}
