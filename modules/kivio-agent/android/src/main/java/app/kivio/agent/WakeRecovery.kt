package app.kivio.agent

/** Lifecycle of one Android show request. Owned by the service's main looper.
 * No screen content, extras, or audio is retained. A vibration alone is never
 * a trigger. Only a failure for the latest system-supplied ID can retry. */
internal class WakeRecovery {
  enum class Phase { IDLE, REQUESTED, REJECTED, RETRYING, DELIVERED, VISIBLE, MISSING, CLOSED }
  private var id=-1
  private var retry=false
  private var at=0L
  private var generation=0L
  @Volatile var phase=Phase.IDLE
    private set

  fun request(session:Int,isRetry:Boolean,now:Long){
    generation++
    id=session
    retry=isRetry || phase==Phase.RETRYING && now-at in 0..2500
    at=now
    phase=Phase.REQUESTED
  }
  fun failed(session:Int,now:Long):Long?{
    if(session<0 || session!=id || phase!=Phase.REQUESTED)return null
    phase=Phase.REJECTED
    return generation.takeIf{!retry && now-at in 0..1800}
  }
  fun claim(ticket:Long,now:Long,allowed:Boolean):Boolean{
    if(!allowed || generation!=ticket || phase!=Phase.REJECTED || retry || now-at !in 0..2200)return false
    retry=true
    phase=Phase.RETRYING
    return true
  }
  fun delivered(session:Int,now:Long){
    if(session>=0 && id>=0 && session!=id && phase==Phase.REQUESTED)return
    generation++
    at=now
    id=session
    phase=Phase.DELIVERED
  }
  fun visible(){
    if(phase==Phase.DELIVERED || phase==Phase.MISSING)phase=Phase.VISIBLE
  }
  fun missing(){
    if(phase==Phase.DELIVERED || phase==Phase.RETRYING)phase=Phase.MISSING
  }
  fun close(session:Int){
    if(session>=0 && session!=id)return
    generation++
    if(phase!=Phase.VISIBLE && phase!=Phase.MISSING && phase!=Phase.REJECTED)phase=Phase.CLOSED
  }
  fun status(now:Long):String{
    if(now-at !in 0..900000)return ""
    return when(phase){
      Phase.REQUESTED, Phase.RETRYING -> if(now-at>=3000)"undelivered" else "preparing"
      Phase.DELIVERED -> if(now-at>=1500)"missing" else "showing"
      Phase.VISIBLE -> if(retry)"recovered" else "visible"
      Phase.MISSING -> "missing"
      Phase.REJECTED -> "rejected"
      else -> ""
    }
  }
}

/** Signal a package change only when the app is still the selected interaction
 * service and Android has had time to bind it. Never enable a disabled service. */
internal class AssistantReconnect {
  private var last=-1L
  fun request(now:Long,owner:Boolean,active:Boolean,bound:Boolean):Boolean{
    if(!owner || !active || bound || (last>=0 && now-last in 0 until 30000L))return false
    last=now
    return true
  }
}
