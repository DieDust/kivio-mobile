package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Calls belong to the observation in which the model made them. Issue
 * independent slots together. A second action on the same slot waits for
 * its first receipt and another capability check, not a new model request. */
internal class WebCallBatch(
  calls:JSONArray,packet:JSONObject,private val intent:(Int)->SearchIntent?
){
  // First reads decode to page IDs. The reader also honors a locator
  // and whether an unavailable original can fall back to a copy.
  private data class Operation(val decoded:String,val find:String?,val originalOnly:Boolean)
  private class Entry(val index:Int,val slot:Int,val action:JSONObject,val operation:Operation){
    val copies=mutableListOf<Int>()
  }
  private val parallel=packet.has("observations")
  private val queue=mutableListOf<Entry>()
  private val issued=mutableMapOf<Entry,Int>()
  // Keep diagnostics separate from the public model transcript, including
  // sibling calls that reuse a result or never reach the dispatcher.
  private val timing=AgentTiming.calls()?.let{trace->
    List(calls.length()){i->trace.Call(when(calls.optJSONObject(i)?.opt("tool")){
      WebTools.READ->CallTiming.Kind.READ_SOURCE
      WebTools.SEARCH->CallTiming.Kind.SEARCH_WEB
      else->CallTiming.Kind.INVALID
    })}
  }
  fun close(){timing?.forEach{it.finish(CallTiming.Result.UNCONFIRMED)}}
  val receipts=JSONArray()
  private fun slots(input:JSONObject):Map<Int,JSONObject>{
    val rows=input.optJSONArray("observations")?:return mapOf(1 to input)
    return (0 until rows.length()).map{rows.getJSONObject(it)}.associateBy{it.getInt("slot")}
  }
  private fun reject(index:Int,why:WebTools.Rejection){
    timing?.get(index)?.finish(CallTiming.Result.REJECTED,why.name)
    why.marker.mark()
    receipts.put(index,JSONObject().put("status","rejected").put("issue",why.name).put("reason",why.reason))
  }

  init{
    val offered=slots(packet)
    val unique=mutableMapOf<Pair<Int,Operation>,Entry>()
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
          WebTools.decode(args,view,intent(s)){issue=it}?.let{decoded->
            val find=if(decoded.has("read") || decoded.has("extract"))(args.opt("find") as? String)?.trim() else null
            s to Operation(decoded.toString(),find,args.opt("mode")=="original")
          }
      }
      val key=allowed.singleOrNull()
      if(key==null){
        reject(i,if(allowed.isEmpty())issue else WebTools.Rejection.CAPABILITY)
        continue
      }
      val first=unique[key]
      if(first!=null){
        first.copies.add(i)
        timing?.get(i)?.finish(CallTiming.Result.REUSED)
        AgentTiming.SEARCH_CALL_COALESCED.mark()
      }else{
        val entry=Entry(i,key.first,args,key.second)
        unique[key]=entry
        queue.add(entry)
      }
    }
  }

  // A joined read may have succeeded for only one source. A later copy
  // attempt can change the result of that source alone.
  private fun outcome(steps:JSONArray,start:Int,id:Int):String?{
    for(i in steps.length()-1 downTo start){
      val reads=steps.optJSONObject(i)?.optJSONArray("read")?:continue
      for(j in 0 until reads.length()){
        val read=reads.optJSONObject(j)?:continue
        if(read.opt("id")==id || read.opt("attemptedSource")==id)return read.opt("outcome") as? String
      }
    }
    return null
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
        val joined=issued.keys.count{it.slot==item.slot}>1
        val result=if(joined)outcome(checkNotNull(steps),start,item.action.getInt("source_id")) else null
        val issue=if(joined && last?.opt("tool")!="rejected")result else last?.opt("issue")
        val status=when{
          result=="PASSAGE"->"returned"
          issue!=null || last?.opt("tool")=="rejected"->"rejected"
          joined->"unconfirmed"
          else->"returned"
        }
        note.put("status",status).put("from",start).put("until",end)
        if(status=="rejected")note.put("issue",issue)
      }else note.put("status","unconfirmed")
      timing?.get(item.index)?.finish(when(note.opt("status")){
        "returned"->CallTiming.Result.RETURNED
        "rejected"->CallTiming.Result.REJECTED
        else->CallTiming.Result.UNCONFIRMED
      },note.opt("issue") as? String)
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
      // Only an explicit locator can continue locally after another
      // call opened the page. A plain read cannot turn into pagination.
      val decoded=view?.let{WebTools.decode(entry.action,it,intent(slot)){reason->issue=reason}}
      val find=entry.operation.find
      val local=find!=null && decoded?.optJSONObject("readMore")?.opt("find")==find &&
        view.getJSONArray("sources").let{rows->
          (0 until rows.length()).any{i->
            val row=rows.getJSONObject(i)
            row.opt("id")==entry.action.opt("source_id") && row.optBoolean("canReadMore")
          }
        }
      if(view==null || !local && decoded?.toString()!=entry.operation.decoded){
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
      timing?.get(entry.index)?.issued()
      it.remove()
    }
    if(actions.isEmpty())return null
    if(!parallel)return actions.values.single().toString()
    return JSONArray(actions.map{(slot,action)->JSONObject(action.toString()).put("slot",slot)}).toString()
  }
}
