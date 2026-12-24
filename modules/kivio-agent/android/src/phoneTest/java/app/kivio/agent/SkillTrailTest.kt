package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SkillTrailTest {
  private val method=listOf("search","search.refine",":compare")
  private fun receipt()=JSONObject().put("completed",true).put("file","")
    .put("prompt","A private topic").put("text","A private result").put("procedure",JSONArray(method))

  @Test fun onlyTheSameLiveTaskCanCarryAReceiptThroughAClarification(){
    val turn=receipt()
    val ref=SkillTrail.Anchor(turn,"project","model",100L)
    assertEquals(method,ref.read(turn,"project","model",120L,false))
    assertTrue(ref.read(JSONObject(turn.toString()),"project","model",120L,false).isEmpty())
    assertTrue(ref.read(turn,"other","model",120L,false).isEmpty())
    assertTrue(ref.read(turn,"project","other",120L,false).isEmpty())
    assertTrue(ref.read(turn,"project","model",100L+SetupTicket.TTL,false).isEmpty())
    val ask=JSONObject().put("completed",false)
    val held=SkillTrail.Anchor(ask,"project","model",120L,method)
    assertTrue(held.read(ask,"project","model",140L,false).isEmpty())
    assertEquals(method,held.read(ask,"project","model",140L,true))
    assertTrue(held.read(ask.put("privateResult",true),"project","model",150L,true).isEmpty())
  }

  @Test fun onlyACurrentCompletedReceiptReturnsCatalogIdentifiers(){
    val row=receipt().put("task","source").put("reported",true)
    val original=row.toString()
    assertEquals(method,SkillTrail.previous(row))
    assertEquals(original,row.toString())
    assertEquals(method,SkillTrail.previous(receipt()))
    assertTrue(SkillTrail.previous(null).isEmpty())
    for(key in listOf("error","privateResult","priorProvider","chatOnly","habitExcluded","action",
        "draft","question","file","batch","attachment","guidance","originalPrompt","task")){
      assertTrue(key,SkillTrail.previous(receipt().put(key,true)).isEmpty())
    }
    for(invalid in listOf(receipt().put("completed",false),receipt().put("completed","true"),
        receipt().put("task","owner").put("reported",false),receipt().put("prompt","不要记住这次查询"),
        receipt().put("procedure","search"),JSONObject())){
      assertTrue(SkillTrail.previous(invalid).isEmpty())
    }
  }

  @Test fun malformedOrUnknownProceduresAreRejectedInFull(){
    for(codes in listOf(emptyList<Any>(),listOf("search","topic=secret"),listOf("search|inspect"),
        listOf("search",1),listOf("search",JSONObject.NULL),listOf("search",":unknown"),
        listOf(":compare","search"),listOf("search",":table",":compare"),List(9){"inspect"})){
      assertTrue(codes.toString(),SkillTrail.previous(receipt().put("procedure",JSONArray(codes))).isEmpty())
    }
  }

  @Test fun theLatestFormatReplacesTheOldOneAndOverlappingActionsStayOrdered(){
    val steps=listOf("search","search.refine","inspect")
    assertEquals(steps,SkillTrail.merge(method,listOf("inspect")))
    assertEquals(steps+":table",SkillTrail.merge(method,steps+":table"))
    assertEquals(steps+":summary",SkillTrail.merge(steps,listOf("search.refine","inspect",":summary")))
    assertEquals(steps,SkillTrail.merge(steps,listOf("search.refine")))
    assertEquals(steps+"calculate",SkillTrail.merge(steps,listOf("search.refine","inspect","calculate")))
    assertEquals(steps+"search",SkillTrail.merge(method,listOf("inspect","search")))
  }

  @Test fun invalidOrOversizedHistoryCannotCreateOrTruncateATask(){
    val current=listOf("inspect",":summary")
    assertEquals(emptyList<String>(),SkillTrail.merge(method,emptyList()))
    assertEquals(current,SkillTrail.merge(listOf("unknown"),current))
    val eight=listOf("open","search","calculate","time","storage","battery","phone","clock.timers")
    assertEquals(current,SkillTrail.merge(eight,current))
    assertEquals(eight.dropLast(1)+current,SkillTrail.merge(eight.dropLast(1),current))
    assertEquals(listOf("search",":table"),SkillTrail.merge(method.take(1),listOf("search",":table")))
  }
}
