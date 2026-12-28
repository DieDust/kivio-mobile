package app.kivio.agent

/** One process-local display slot. A reused Android display number or PID
 * cannot stand in for the capability issued to a particular host. */
internal class DisplayOwnership {
  class Instance(val ticket:String,val uid:Int,val pid:Int){
    internal var display=-1
    internal var retiring=false
    internal var localClosed=false
    internal var hostDead=false
    @Volatile var released:Boolean?=null
      internal set
  }
  private var current:Instance?=null
  @Synchronized fun pending()=current!=null
  @Synchronized fun claim(ticket:String,uid:Int,pid:Int):Instance? {
    if(current!=null || ticket.isEmpty() || pid<=0)return null
    return Instance(ticket,uid,pid).also{current=it}
  }
  @Synchronized fun ready(owner:Instance,id:Int):Boolean {
    if(owner!==current || owner.retiring || owner.display!=-1 || id<=0)return false
    owner.display=id
    return true
  }
  @Synchronized fun active(owner:Instance?,id:Int)=owner!=null && owner===current &&
    !owner.retiring && owner.display==id && id>0
  @Synchronized fun stop(owner:Instance?){
    if(owner!=null && owner===current)owner.retiring=true
  }
  // Binder death alone cannot prove Android removed the display. Only an
  // independent negative display lookup after that exact host died suffices.
  @Synchronized fun lost(owner:Instance,id:Int,absent:Boolean) {
    if(owner!==current || owner.display!=id || id<=0)return
    owner.retiring=true
    owner.hostDead=true
    if(absent){
      owner.released=true
      if(owner.localClosed)current=null
    }
  }
  @Synchronized fun lostBeforeReady(owner:Instance,absent:Boolean) {
    if(owner!==current || owner.display!=-1)return
    owner.retiring=true
    owner.hostDead=true
    if(absent){
      owner.released=true
      if(owner.localClosed)current=null
    }
  }
  fun recheck(absent:(Instance)->Boolean):Boolean {
    val owner=synchronized(this){
      val slot=current?:return false
      if(!slot.hostDead || slot.released==true)return true
      slot
    }
    val gone=runCatching{absent(owner)}.getOrDefault(false)
    synchronized(this){
      if(gone && current===owner){
        owner.retiring=true
        owner.released=true
        if(owner.localClosed)current=null
      }
      return current!=null
    }
  }
  @Synchronized fun closed(owner:Instance?,success:Boolean) {
    if(owner==null || owner!==current)return
    owner.retiring=true
    owner.localClosed=success
    if(success && owner.released==true)current=null
  }
  @Synchronized fun end(ticket:String?,uid:Int,pid:Int,success:Boolean):Instance? {
    val owner=current?:return null
    if(owner.ticket!=ticket || owner.uid!=uid || owner.pid!=pid || owner.released!=null)return null
    owner.retiring=true
    owner.released=success
    if(success && owner.localClosed)current=null
    return owner
  }
}
