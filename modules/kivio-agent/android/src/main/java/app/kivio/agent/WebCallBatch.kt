package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Calls belong to the observation in which the model made them. Issue
 * independent slots together. A second action on the same slot waits for
 * its first receipt and another capability check, not a new model request. */
internal class WebCallBatch(
  calls:JSONArray,packet:JSONObject,private val intent:(Int)->SearchIntent?
){
  private class Entry(val index:Int,val slot:Int,val action:JSONObject,val operation:String){
    val copies=mutableListOf<Int>()
  }
  private val parallel=packet.has("observations")
  private val queue=mutableListOf<Entry>()
  private val issued=mutableMapOf<Entry,Int>()
  val receipts=JSONArray()
  private fun slots(input:JSONObject):Map<Int,JSONObject>{
    val rows=input.optJSONArray("observations")?:return mapOf(1 to input)
    return (0 until rows.length()).map{rows.getJSONObject(it)}.associateBy{it.getInt("slot")}
  }
  private fun reject(index:Int,why:WebTools.Rejection){
    why.marker.mark()
    receipts.put(index,JSONObject().put("status","rejected").put("issue",why.name).put("reason",why.reason))
  }

  init{
    val offered=slots(packet)
    val unique=mutableMapOf<Pair<Int,String>,Entry>()
    for(i in 0 until calls.length()){
      receipts.put(JSONObject.NULL)
      val action=calls.optJSONObject(i)
      if(action==null || action.opt("tool") !in setOf(WebTools.SEARCH,WebTools.READ)){
        reject(i,WebTools.Rejection.SHAPE)
        continue
      }
      val args=JSONObject(action.toString())
      val explicit=args.remove("slot")
      var issue=WebTools.Rejection.CAPABILITY
      // Compare permitted operations, not model JSON spelling. A rejected
      // parameter never gets the receipt of a similar, valid sibling.
      val allowed=offered.mapNotNull{(s,view)->
        if(explicit!=null && explicit!=s)null else
          WebTools.decode(args,view,intent(s)){issue=it}?.let{s to it.toString()}
      }
      val key=allowed.singleOrNull()
      if(key==null){
        reject(i,if(allowed.isEmpty())issue else WebTools.Rejection.CAPABILITY)
        continue
      }
      val first=unique[key]
      if(first!=null){
        first.copies.add(i)
        AgentTiming.SEARCH_CALL_COALESCED.mark()
      }else{
        val entry=Entry(i,key.first,args,key.second)
        unique[key]=entry
        queue.add(entry)
      }
    }
  }

  fun next(packet:JSONObject):String?{
    val current=slots(packet)
    for((item,start) in issued){
      val view=current[item.slot]
      val steps=view?.optJSONArray("attempts")
      val end=steps?.length()?:0
      val note=JSONObject().put("slot",item.slot)
      if(end>start){
        // Index into the current public attempts, never duplicate sources.
        val last=steps?.optJSONObject(end-1)
        val failed=last?.optString("tool")=="rejected" || last?.has("issue")==true
        note.put("status",if(failed)"rejected" else "returned").put("from",start).put("until",end)
        if(failed)note.put("issue",last?.opt("issue"))
      }else note.put("status","unconfirmed")
      receipts.put(item.index,note)
      for(copy in item.copies)receipts.put(copy,note)
    }
    issued.clear()
    val actions=linkedMapOf<Int,JSONObject>()
    val it=queue.iterator()
    while(it.hasNext()){
      val entry=it.next()
      val slot=entry.slot
      val view=current[slot]
      var issue=WebTools.Rejection.CAPABILITY
      // A search may already have read a queued source. Do not silently
      // convert that read into a new request for another passage.
      if(view==null || WebTools.decode(entry.action,view,intent(slot)){reason->issue=reason}?.toString()!=entry.operation){
        reject(entry.index,issue)
        for(copy in entry.copies)receipts.put(copy,receipts.get(entry.index))
        it.remove()
        continue
      }
      val prior=actions[slot]
      val currentAction=entry.action
      if(prior==null)actions[slot]=currentAction
      else{
        fun simple(a:JSONObject)=a.length()==2 && a.opt("tool")==WebTools.READ && a.has("source_id")
        if(!simple(prior) || !simple(currentAction))continue
        val pair=JSONObject().put("tool",WebTools.READ).put("source_ids",
          JSONArray().put(prior.get("source_id")).put(currentAction.get("source_id")))
        if(WebTools.decode(pair,view,intent(slot))==null)continue
        actions[slot]=pair
      }
      issued[entry]=view.optJSONArray("attempts")?.length()?:0
      it.remove()
    }
    if(actions.isEmpty())return null
    if(!parallel)return actions.values.single().toString()
    return JSONArray(actions.map{(slot,action)->JSONObject(action.toString()).put("slot",slot)}).toString()
  }
}
