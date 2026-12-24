package app.kivio.agent

import org.json.JSONObject
import java.util.Locale

/** Aggregate only numeric samples from the SDK envelope. Never parse a model
 * answer as telemetry. Only a measured stream has a decode throughput. */
internal class ReplyMeter {
  private var output=0L
  private var input=0L
  private var inputKnown=true
  private var model=0L
  private var first=0L
  private var tokens=0L
  private var decode=0L

  @Synchronized fun add(v:JSONObject?) {
    if(v==null)return
    val count=v.optLong("outputTokens")
    val elapsed=v.optLong("modelMs")
    if(count !in 1L..10_000_000L || elapsed !in 1L..86_400_000L)return
    val n=v.optLong("inputTokens")
    if(n in 1..100_000_000L)input+=n else inputKnown=false
    output+=count
    model+=elapsed
    if(first==0L)first=v.optLong("firstMs").takeIf{it in 1..elapsed}?:0
    val ms=v.optLong("decodeMs")
    val decoded=v.optLong("decodeTokens")
    if(ms in 30..elapsed && decoded in 1..count){
      decode+=ms
      tokens+=decoded
    }
  }
  @Synchronized fun values(source:String):JSONObject? {
    if(output<=0 || model<=0)return null
    return JSONObject().put("outputTokens",output).put("modelMs",model).put("source",source)
      .put("inputTokens",input.takeIf{inputKnown})
      .put("firstMs",first.takeIf{it>0})
      .put("decodeMs",decode).put("decodeTokens",tokens)
  }
  companion object {
    private fun seconds(elapsed:Long)=when{
      elapsed !in 1..604800000L->""
      elapsed<100L->"<0.1s"
      else->String.format(Locale.ROOT,"%.1fs",elapsed/1000.0)
    }
    private fun compact(n:Long):String {
      if(n<10000)return n.toString()
      val base=if(n>=999950)1_000_000.0 else 1000.0
      return String.format(Locale.ROOT,"%.1f",n/base).removeSuffix(".0")+if(n>=999950)"M" else "k"
    }
    fun label(turn:JSONObject):String {
      val data=turn.optJSONObject("performance")
      val elapsed=turn.optLong("duration")
      if(data!=null){
        val out=data.optLong("outputTokens")
        val ms=data.optLong("modelMs")
        if(out in 1..100_000_000L&&ms in 1..100_000_000L){
          val n=data.optLong("decodeTokens")
          val dt=data.optLong("decodeMs")
          val rate=if(n in 1..out&&dt in 30..ms)n*1000.0/dt else out*1000.0/ms
          val speed=when{
            rate<0.1->"<0.1"
            rate>=100->String.format(Locale.ROOT,"%.0f",rate)
            else->String.format(Locale.ROOT,"%.1f",rate)
          }+" tok/s"
          return compact(out)+" tok · "+speed+" · "+seconds(elapsed).ifBlank{seconds(ms)}
        }
      }
      return seconds(elapsed)
    }
  }
}
