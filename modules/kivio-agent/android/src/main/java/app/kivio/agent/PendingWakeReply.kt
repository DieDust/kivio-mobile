package app.kivio.agent

import java.lang.ref.WeakReference

/** One-shot notice for a reply that finished after the assistant went away.
 * Kept only in memory and tied to the originating turn, never the last global
 * task. Opening it cannot run an action or resume a permission request. */
internal class PendingWakeReply {
  private var entry=WeakReference<Any>(null)
  private var readyAt:Long?=null

  fun submit(turn:Any?){
    entry=WeakReference(turn)
    readyAt=null
  }
  fun continued(previous:Any?,next:Any,now:Long){
    val at=readyAt
    submit(next.takeIf{previous!=null && previous===entry.get() && at!=null && now-at in 0L until 300_000L})
  }
  fun complete(turn:Any,now:Long){
    if(entry.get()===turn && readyAt==null)readyAt=now
  }
  fun take(turn:Any,now:Long):Boolean {
    val time=readyAt?:return false
    val current=entry.get()
    submit(null)
    return current===turn && now-time in 0L until 300_000L
  }
}
