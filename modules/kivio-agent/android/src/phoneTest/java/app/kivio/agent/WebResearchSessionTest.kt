package app.kivio.agent

import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WebResearchSessionTest{
  private val profile=JSONObject("""{"id":"a","model":"test"}""")
  private val packet=JSONObject("""{"goal":"find item","sources":[],"output":"JSON only"}""")
  private fun invoke(s:WebResearchSession,p:JSONObject=profile,input:JSONObject=packet,
                     fallback:()->String={error("unexpected fallback")})=
    s.decide(p,input,{},{},fallback)

  @Test fun toolsAndResultsShareOneHandleAndDoNotChangeTheCompatibilityPacket(){
    val wire=mutableListOf<JSONObject>()
    val ended=mutableListOf<Long>()
    var allocated=0
    val s=WebResearchSession({++allocated;7L},{id,raw->
      assertEquals(7L,id)
      wire.add(JSONObject(raw))
      if(wire.size==1)JSONObject().put("nativeAction",true)
        .put("content","""{"tool":"read_source","source_id":2}""").toString()
      else """{"content":"reply [[S2]]\n[[ANSWERED]]"}"""
    },{ended.add(it)},ToolPause())
    assertEquals(2,JSONObject(invoke(s)).getInt("source_id"))
    val second=JSONObject(packet.toString()).put("canFinish",true)
    assertTrue(invoke(s,input=second).contains("[[ANSWERED]]"))
    assertEquals(1,allocated)
    assertTrue(wire.none{JSONObject(it.getString("input")).has("output")})
    assertTrue(wire.last().getString("system").contains("[[PARTIAL]]"))
    assertEquals("JSON only",packet.getString("output"))
    s.close()
    s.close()
    assertEquals(listOf(7L),ended)
    assertTrue(runCatching{invoke(s)}.exceptionOrNull() is CancellationException)
  }

  @Test fun malformedToolDoesNotExecuteItsPayloadOrRestartTheConversation(){
    var calls=0
    val s=WebResearchSession({3L},{id,_->
      assertEquals(3L,id)
      calls++
      if(calls==1)"""{"invalidAction":true,"content":"hidden arguments"}"""
      else """{"content":"ok"}"""
    },{},ToolPause())
    assertEquals("""{"tool":"invalid"}""",invoke(s))
    assertEquals("ok",invoke(s))
    assertEquals(2,calls)
    s.close()
  }

  @Test fun explicitCapabilityFailureDowngradesOnlyThisProfileAndReusesObservation(){
    val pause=ToolPause()
    val stopped=mutableListOf<Long>()
    var requests=0
    var legacy=0
    fun owner()=WebResearchSession({1L},{_,_->
      requests++
      """{"error":"tools_unsupported","errorKind":"tools_unsupported"}"""
    },{stopped.add(it)},pause)
    val s=owner()
    repeat(2){assertEquals("same",invoke(s){legacy++;"same"})}
    assertEquals("same",invoke(owner()){legacy++;"same"})
    s.close()
    assertEquals(1,requests)
    assertEquals(3,legacy)
    assertEquals(listOf(1L),stopped)
    assertFalse(pause.active("b"))
  }

  @Test fun cancellationOrChangedOwnerCannotDeliverOrInvokeFallback(){
    lateinit var session:WebResearchSession
    var sends=0
    session=WebResearchSession({5L},{_,_->
      sends++
      if(sends==2)session.close()
      """{"content":"ok"}"""
    },{},ToolPause())
    assertEquals("ok",invoke(session))
    assertTrue(runCatching{invoke(session,JSONObject("""{"id":"b"}"""))}.exceptionOrNull() is CancellationException)
    assertTrue(runCatching{invoke(session)}.exceptionOrNull() is CancellationException)
    assertEquals(2,sends)
  }

  @Test fun transportAndParsingFailuresAreTypedAndNeverBecomeAnImplicitSecondCall(){
    for(kind in listOf("service","network","context","timeout","idle_timeout","protocol","truncated","auth","request")){
      var sends=0
      val session=WebResearchSession({1L},{_,_->
        sends++
        JSONObject().put("error",kind).put("errorKind",kind).toString()
      },{},ToolPause())
      val exception=runCatching{invoke(session)}.exceptionOrNull()
      assertEquals(kind,(exception as PlanFailure).kind)
      assertEquals(1,sends)
      session.close()
    }
  }

  private fun observation(searched:Boolean=false,read:Boolean=false):JSONObject{
    val first="Cedar museum visitors"
    val next="Cedar museum opening hours"
    val attempts=org.json.JSONArray().put(JSONObject().put("tool","search").put("query",first))
    if(searched)attempts.put(JSONObject().put("tool","search").put("query",next))
    if(read)attempts.put(JSONObject("""{"tool":"read","results":[{"id":2,"outcome":"PASSAGE"}]}"""))
    val row=JSONObject().put("id",2).put("title","Visitor guide").put("canRead",!read)
    if(read)row.put("body","The museum opens on Monday.") else row.put("snippet","Hours and admission")
    return WebTools.present(JSONObject().put("goal","Check Cedar museum opening hours")
      .put("originalQuery",first).put("query",if(searched)next else first)
      .put("remaining",6-attempts.length()).put("canQuery",true).put("requireBody",true)
      .put("sources",org.json.JSONArray().put(row)).put("attempts",attempts))
  }

  private fun batch(wire:MutableList<JSONObject>,vararg calls:Any)=WebResearchSession({41L},{id,raw->
    assertEquals(41L,id)
    wire.add(JSONObject(raw))
    when(wire.size){
      1->JSONObject().put("nativeAction",true).put("nativeCalls",org.json.JSONArray(calls.toList()))
        .put("content","actions").toString()
      2->"""{"content":"done"}"""
      else->error("extra model step")
    }
  },{},ToolPause())

  private fun statuses(wire:List<JSONObject>,count:Int):List<String>{
    assertEquals(2,wire.size)
    val receipts=wire.last().getJSONArray("receipts")
    assertEquals(count,receipts.length())
    return (0 until count).map{receipts.getJSONObject(it).get("status").toString()}
  }

  @Test fun aQueuedReadUsesTheFreshSearchObservationBeforeTheNextModelStep(){
    val wire=mutableListOf<JSONObject>()
    val search=JSONObject("""{"tool":"search_web","query":"Cedar museum opening hours"}""")
    val read=JSONObject("""{"tool":"read_source","source_id":2}""")
    val s=batch(wire,search,read)
    try{
      val initial=observation()
      val first=JSONObject(invoke(s,input=initial))
      assertEquals(WebTools.SEARCH,first.getString("tool"))
      assertEquals(search.getString("query"),WebTools.decode(first,initial)!!.getString("query"))
      assertEquals(1,wire.size)
      val found=observation(searched=true)
      val second=JSONObject(invoke(s,input=found))
      assertEquals(WebTools.READ,second.getString("tool"))
      assertEquals(2,WebTools.decode(second,found)!!.getJSONArray("read").getInt(0))
      assertEquals(1,wire.size)
      assertEquals("done",invoke(s,input=observation(searched=true,read=true)))
      statuses(wire,2)
      assertEquals(3,JSONObject(wire.last().getString("input")).getJSONArray("attempts").length())
    }finally{s.close()}
  }

  @Test fun malformedOrUnauthorizedSiblingsKeepTheirOwnReceiptAndCannotBlockARead(){
    val read=JSONObject("""{"tool":"read_source","source_id":2}""")
    val unknown=JSONObject("""{"tool":"read_source","source_id":91}""")
    assertNull(WebTools.decode(unknown,observation()))
    fun run(vararg calls:Any):List<String>{
      val wire=mutableListOf<JSONObject>()
      val s=batch(wire,*calls)
      try{
        val packet=observation()
        val action=JSONObject(invoke(s,input=packet))
        assertEquals(WebTools.READ,action.getString("tool"))
        assertEquals(2,WebTools.decode(action,packet)!!.getJSONArray("read").getInt(0))
        assertEquals(1,wire.size)
        assertEquals("done",invoke(s,input=observation(read=true)))
        return statuses(wire,calls.size)
      }finally{s.close()}
    }
    for(invalid in listOf(JSONObject.NULL,unknown)){
      val failedFirst=run(invalid,read)
      assertEquals(failedFirst.reversed(),run(read,invalid))
    }
  }

  @Test fun equivalentCallsShareOneActualReceiptButUnauthorizedSiblingsDoNot(){
    val wire=mutableListOf<JSONObject>()
    val search=JSONObject("""{"tool":"search_web","query":"Cedar museum opening hours"}""")
    val again=JSONObject("""{"query":"  Cedar museum opening hours  ","tool":"search_web"}""")
    val wrong=JSONObject(again.toString()).put("site_source",88)
    val s=batch(wire,search,again,wrong)
    try{
      val action=JSONObject(invoke(s,input=observation()))
      assertEquals(WebTools.SEARCH,action.getString("tool"))
      assertEquals("done",invoke(s,input=observation(searched=true)))
      assertEquals(listOf("returned","returned","rejected"),statuses(wire,3))
      val receipts=wire.last().getJSONArray("receipts")
      assertEquals(receipts[0].toString(),receipts[1].toString())
      assertEquals("SOURCE",receipts.getJSONObject(2).getString("issue"))
    }finally{s.close()}
  }

  @Test fun aQueuedReadCannotTurnIntoARequestForAnotherPassage(){
    val wire=mutableListOf<JSONObject>()
    val search=JSONObject("""{"tool":"search_web","query":"Cedar museum opening hours"}""")
    val read=JSONObject("""{"tool":"read_source","source_id":2}""")
    val s=batch(wire,search,read,read)
    try{
      assertEquals(WebTools.SEARCH,JSONObject(invoke(s,input=observation())).getString("tool"))
      val found=observation(searched=true,read=true)
      found.getJSONArray("sources").getJSONObject(0).put("canReadMore",true)
      assertTrue(WebTools.decode(read,found)!!.has("readMore"))
      assertEquals("done",invoke(s,input=found))
      assertEquals(listOf("returned","rejected","rejected"),statuses(wire,3))
    }finally{s.close()}
  }

  @Test fun aQueuedActionCannotSurviveAChangedOwnerOrClosedHandle(){
    val wire=mutableListOf<JSONObject>()
    val s=batch(wire,JSONObject("""{"tool":"search_web","query":"Cedar museum opening hours"}"""),
      JSONObject("""{"tool":"read_source","source_id":2}"""))
    val initial=observation()
    assertEquals(WebTools.SEARCH,JSONObject(invoke(s,input=initial)).getString("tool"))
    val found=observation(searched=true)
    val other=JSONObject("""{"id":"another","model":"test"}""")
    assertThrows(CancellationException::class.java){invoke(s,other,found)}
    s.close()
    assertThrows(CancellationException::class.java){invoke(s,input=found)}
    assertEquals(1,wire.size)
  }
}
