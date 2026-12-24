package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TaskSourcesTest{
  private fun handoff(evidence:GoalEvidence,setup:Boolean):TaskSources{
    val result=JSONObject().put(if(setup)"setupPlan" else "devicePlan","[]")
    val value=TaskSources.collect(evidence).attach(result)
    return TaskSources.resolve(true,TaskSources.restore(JSONObject(value.toString())))
  }

  @Test fun webResultSurvivesApprovalAndADeviceInterruptionWithoutReplayingTheTask(){
    val url="https://example.org/notes"
    val ready=handoff(GoalEvidence().apply{
      add(PublicPage("网页","Acme",listOf(PublicHit("Acme",url,body="Acme 1.2.30 released"))))
    },true)
    val turn=JSONObject()
    val pending=TaskSources.waiting(listOf(PublicLookup.Query("网页","Acme")))
    pending.publish(turn,false)
    assertFalse(turn.has("webResult"))
    val question="在主屏继续？"
    ready.publish(turn,false,question)
    val preview=turn.getString("webResult")
    assertTrue(preview.contains(url))
    assertTrue(preview.contains("1.2.30"))
    assertFalse(preview.contains(question))
    assertEquals(preview+"\n\n"+question,turn.getString("text"))
    turn.put("task","app")
    ready.publish(turn,false)
    assertEquals(preview,turn.getString("webResult"))
    assertEquals(ready.running(false),turn.getString("text"))
    val recovered=JSONObject(turn.toString())
    assertTrue(InterruptedTask.recover(recovered))
    assertFalse(recovered.getBoolean("completed"))
    assertFalse(recovered.has("webResult"))
    assertEquals(preview+"\n\n上次手机任务已中断，没有自动重试。",recovered.getString("text"))
    assertFalse(InterruptedTask.recover(recovered))
    pending.publish(turn,false)
    assertFalse(turn.has("webResult"))
  }

  @Test fun deviceSuccessCannotTurnASnippetIntoACheckedSource(){
    val evidence=GoalEvidence().apply{
      add("设备时间 09:14")
      add(PublicPage("网页","Acme",listOf(PublicHit("title","https://example.org/item","excerpt"))))
    }
    for(setup in listOf(true,false)){
      val item=handoff(evidence,setup)
      assertFalse(item.verified)
      val outcome=item.finish("计算器 8 × 4 = 32",false)
      assertTrue(outcome.contains("32"))
      assertTrue(outcome.contains("https://example.org/item"))
      assertTrue(outcome.contains("尚未核实正文"))
      val list=item.checklist(JSONArray().put(JSONObject().put("state","done")),true)
      assertEquals(2,list.length())
      assertEquals("done",list.getJSONObject(0).getString("state"))
      assertEquals("pending",list.getJSONObject(1).getString("state"))
    }
  }

  @Test fun datedPostWithUnknownFreshnessStaysPartial(){
    val evidence=GoalEvidence().apply{
      add(PublicPage("网页","latest",listOf(PublicHit("release","https://example.org/post",body="正文")),"无法确认是否最新"))
    }
    val sources=handoff(evidence,false)
    assertFalse(sources.verified)
    assertTrue(sources.finish("device answer",true).contains("Unverified source"))
    assertTrue(sources.missing.contains("无法确认是否最新"))
  }

  @Test fun missingTurnLocalReceiptFailsClosedOnlyForMixedPlans(){
    val evidence=GoalEvidence().apply{add("local text")}
    val stale=handoff(evidence,false)
    for(value in listOf(null,TaskSources.NONE,TaskSources.restore(JSONObject().put("sources","unconfirmed")))){
      val missing=TaskSources.resolve(true,value)
      assertFalse(missing.verified)
      assertTrue(missing.finish("手机结果",false).contains("未取得"))
    }
    assertEquals(TaskSources.NONE,TaskSources.resolve(false,stale))
    assertTrue(TaskSources.NONE.verified)
    assertEquals("phone",TaskSources.NONE.finish("phone",true))
  }

  @Test fun verifiedSupplementDoesNotChangeReceiptOrDeviceChecklist(){
    val values=GoalEvidence().apply{
      add(PublicPage("网页","browser",listOf(PublicHit("post","https://example.org/post",body="a new tab"))))
    }
    for(setup in listOf(false,true)){
      val sources=handoff(values,setup)
      assertTrue(sources.verified)
      assertTrue(sources.text.contains("a new tab"))
      assertEquals("answer",sources.finish("answer",true))
      assertEquals(0,sources.checklist(JSONArray(),false).length())
    }
  }
}
