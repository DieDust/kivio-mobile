package app.kivio.agent

internal object WakeTiming {
  const val quiet=2500L
  // Server endpointing and local push-to-talk both use the same target.
  // A completed stream already includes the end of the utterance.
  const val liveQuiet=1000L
  fun endpoint(live:Boolean)=if(live)liveQuiet else quiet
  fun afterFinal(lastSpeech:Long,now:Long,live:Boolean,stream:Boolean):Long{
    if(!live)return remaining(lastSpeech,now)
    if(stream)return 160L
    if(lastSpeech<=0L || now<lastSpeech)return 450L
    return (liveQuiet-(now-lastSpeech)).coerceIn(160L,liveQuiet)
  }
  // Some engines include the entire silence window in the final callback.
  // Others finalize immediately. Avoid stacking two end-of-utterance delays.
  fun remaining(lastSpeech:Long,now:Long):Long =
    if(lastSpeech<=0L || now<lastSpeech)quiet else (quiet-(now-lastSpeech)).coerceIn(400L,quiet)
  fun size(width:Int,height:Int):Pair<Int,Int>{
    val scale=minOf(1.0,1600.0/maxOf(width,height),1080.0/minOf(width,height).coerceAtLeast(1))
    return (width*scale).toInt().coerceAtLeast(1) to (height*scale).toInt().coerceAtLeast(1)
  }
}
