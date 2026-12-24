package app.kivio.agent

/** Main-thread ownership of one read and the return from one review.
 * A read borrows the observation loop. If it is cancelled, exactly one
 * continuation must take the loop back. No UI action is replayed. */
internal class ContactForeground<T:Any>(private val ticket:SetupTicket){
  // Per-task lookup consent can admit a local read on the selected
  // window. It never inherits the virtual display's sharing grant.
  companion object{
    fun localRead(sdk:Int,automatic:Boolean,grant:String)=sdk>=34 && automatic &&
      grant in setOf("device","once","text","image")
    fun shareText(grant:String)=grant=="text" || grant=="image"
  }
  @Volatile var pending:T?=null
  private var refocus=false
  fun permits(draft:MessageRequest)=ticket.messagePackage==draft.packageId && ticket.permitsLookup(draft)
  fun cancelRead():T?=pending.also{pending=null}
  fun reviewed(){refocus=true}
  fun resumeReview(paused:Boolean):Boolean{
    if(!refocus || paused)return false
    refocus=false
    return true
  }
}
