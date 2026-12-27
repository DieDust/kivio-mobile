package app.kivio.agent

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Best effort learning only. The host holds its monitor while issuing or
 * revoking tickets. Never run overflow work on the reply thread. */
internal class BackgroundLearning(private val host:Any,capacity:Int=16) {
  private val worker=ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,ArrayBlockingQueue(capacity),{task->
    Thread(task,"kivio-learning").apply{isDaemon=true;priority=Thread.MIN_PRIORITY}
  },ThreadPoolExecutor.AbortPolicy()).apply{allowCoreThreadTimeOut(true)}
  var stamp=0L
    private set

  fun invalidate()=synchronized(host){
    stamp++
    worker.queue.clear()
  }

  // Take the snapshot at dequeue time. Two completed workflows can be
  // submitted against the same revision and should both count, in order.
  fun <I:Any,O:Any> submit(ticket:Long,current:()->Boolean,snapshot:()->I?,
                           prepare:(I)->O?,publish:(I,O)->Unit):Boolean {
    return try{
      worker.execute {
        try{
          val before=synchronized(host){if(ticket==stamp && current())snapshot() else null}?:return@execute
          val after=prepare(before)?:return@execute
          synchronized(host){
            if(ticket==stamp && current())publish(before,after)
          }
        }catch(_:Exception){
          // A failed optional observation must not affect the saved answer
          // or prevent subsequent observations from being processed.
        }
      }
      true
    }catch(_:RejectedExecutionException){false}
  }
}
