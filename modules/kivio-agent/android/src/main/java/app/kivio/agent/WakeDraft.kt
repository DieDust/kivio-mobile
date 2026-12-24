package app.kivio.agent

/** Only the same visible voice invocation may revise unpublished planning
 * or plain generation. There is no copy of a screen, consent or authority
 * in this object. A ticket keeps its original expiry in WakeScreen. */
internal class WakeDraft(val origin:String,val ticket:String) {
  private var sealed=false
  private var chosen=""
  private var transferred=false

  @Synchronized fun accepts(from:String):Boolean =
    !sealed && !transferred && chosen.isEmpty() && from.isNotBlank() && from==origin

  @Synchronized fun replace(from:String,guide:String):Boolean{
    if(!accepts(from) || guide.isBlank())return false
    chosen=guide
    return true
  }

  /** Order this check with replace. Once a tool plan is released to the
   * worker, subsequent messages can only guide a live task or queue. */
  @Synchronized fun release(plan:GoalPlan):Boolean{
    if(chosen.isNotEmpty() || transferred)return false
    if(plan.steps.singleOrNull()?.tool!="chat")sealed=true
    return true
  }

  @Synchronized fun reserved(guide:String)=!sealed && !transferred && guide.isNotBlank() && guide==chosen
  @Synchronized fun transfer(guide:String){
    check(reserved(guide))
    transferred=true
  }
  @Synchronized fun ownsTicket()=!transferred
}
