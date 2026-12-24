package app.kivio.agent

import java.io.Closeable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** The streaming handshake owns the transport until it has acknowledged our
 * session. Capture can start on the first visible frame. Copy only the short
 * prefix recorded during that handshake, never discard the first syllable. */
internal class SpeechStart(
  private val rate:Int, connect:(()->Unit)?, private val allowed:()->Boolean,
  private val send:(ByteArray)->Unit
):Closeable {
  private val connectTask=connect?.let{job->
    FutureTask<Unit> { check(allowed()); job() }.also{
      Thread(it,"kivio-asr-connect").apply{isDaemon=true;start()}
    }
  }
  private var ready=connectTask==null
  private val pending=ArrayDeque<ByteArray>()
  private var bytes=0
  private var closed=false

  // Called only by the microphone thread. A normal read does not wait for I/O.
  fun offer(frame:ByteArray):Boolean {
    check(!closed && allowed())
    if(!ready && connectTask?.isDone==false){
      // Bound RAM even if a provider stalls. Never roll over or lose the start.
      check(bytes+frame.size<=rate*2*8)
      pending.addLast(frame.copyOf())
      bytes+=frame.size
      return false
    }
    flush()
    check(allowed())
    send(frame)
    return true
  }
  fun flush(){
    check(!closed && allowed())
    if(ready)return
    checkNotNull(connectTask).get(12,TimeUnit.SECONDS)
    ready=true
    while(pending.isNotEmpty()){
      check(allowed())
      val first=pending.removeFirst()
      try{send(first)}finally{first.fill(0)}
    }
    bytes=0
  }
  override fun close(){
    closed=true
    connectTask?.cancel(true)
    pending.forEach{it.fill(0)}
    pending.clear()
    bytes=0
  }
}
