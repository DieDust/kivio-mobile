package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class GenericObservationTest {
  private val device=TargetApp("example.control","Control")
  private fun frame(name:String,value:String,action:String)=PageFacts.Frame().apply{
    see(listOf(name),true,true)
    see(listOf(value),false,false)
    see(listOf(action),false,true)
  }.snapshot()
  private fun panel(app:TargetApp,name:String,value:String,action:String)=ObservedPage(app.packageId,12,
    listOf(Control(87,name,"Tab","",true,"8 90 220 125","tap"),
      Control(91,action,"Button","unknown",false,"12 6 230 66","tap")),
    listOf(name,value,action),observation=frame(name,value,action))
  private fun ledger(app:TargetApp,page:ObservedPage)=TaskEvidence().apply{
    start(listOf(TaskEvidence.Item(app,"查看当前状态")));observe(app,page)
  }

  @Test fun aRefIsBoundToTheThreeRawGroupsAcrossDifferentAppsAndLayouts(){
    for((app,page) in listOf(device to panel(device,"Kitchen","21 °C","Cool"),
        TargetApp("example.train","Train").let{it to panel(it,"中央線","15分","予約")})){
      val proof=ledger(app,page)
      val refs=proof.references(app,page,emptyList())
      val i=refs.indexOfFirst{it.observation!=null}+1
      assertTrue(i>0)
      val planner=AgentPlanner(exchange={request->
        val messages=request.getJSONArray("messages")
        val state=JSONObject(messages.getJSONObject(1).getString("content"))
        val ref=state.getJSONArray("evidence").getJSONObject(i-1)
        val parts=ref.getJSONObject("observation")
        assertEquals(page.text[0],parts.getJSONArray("selected").getString(0))
        assertEquals(page.text[1],parts.getJSONArray("values").getString(0))
        assertEquals(page.text[2],parts.getJSONArray("actions").getString(0))
        assertFalse(ref.has("text"))
        val reply="""{"type":"done","value":"Checked","checks":[{"step":1,"ref":$i}]}"""
        JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",reply))))
      })
      val answer=planner.decide(JSONObject().put("model","fixture"),"查看当前状态",listOf(app),app,page,
        emptyList(),false,null,requirements=proof.requirements(listOf(app)),references=refs)
      assertEquals(page.observation,answer.checks.single().observation)
      val p=page.observation!!
      for(changed in listOf(page.copy(blocked=true),page.copy(window=14),page.copy(app="other"),
          page.copy(hasDraft=true),page.copy(hasEditor=true),page.copy(text=page.text+"验证码"),
          page.copy(observation=p.copy(selected=emptyList())),page.copy(observation=p.copy(actions=emptyList())),
          page.copy(observation=p.copy(values=listOf("55"))))){
        proof.accept(app,page,changed,answer.checks)
        assertEquals(0,proof.count)
      }
      proof.accept(app,page,page.copy(nodes=page.nodes.map{it.copy(id=it.id+10,key="other")}),answer.checks)
      assertEquals(1,proof.count)
    }
  }

  @Test fun actionNamesAloneOrAnUntrustedQuoteCannotProveARead(){
    val page=ObservedPage(device.packageId,12,emptyList(),listOf("Apply"),
      observation=PageFacts.Frame().apply{see(listOf("Apply"),false,true)}.snapshot())
    val proof=ledger(device,page)
    assertTrue(proof.references(device,page,emptyList()).isEmpty())
    proof.accept(device,page,page,listOf(TaskEvidence.Claim(1,"Apply")))
    assertEquals(0,proof.count)
    val panel=panel(device,"Name","100","Apply")
    val refs=proof.references(device,panel,emptyList())
    for(bad in listOf("""{"step":1,"ref":1,"quote":"Apply"}""","""{"step":2,"ref":1}""",
      """{"step":1,"ref":1,"page":1}""")){
      assertTrue(TaskEvidence.claims(JSONObject("""{"checks":[$bad]}"""),refs).isEmpty())
    }
    assertNull(frame("Status","验证码","Apply"))
    assertNull(frame("Status","1234567890123456","Apply"))
  }

  @Test fun aVerifiedDestinationAndASubsequentReadUseIndependentReceipts(){
    val app=TargetApp("com.google.android.deskclock","Clock")
    val destination=OnScreenGoal.isolatedPage(GoalStep("phone","clock","stopwatch",surface="background"),app)!!
    val page=panel(app,"Stopwatch","00:00.00","Start").copy(selectedTabs=setOf("秒表"),
      indicators=mapOf("stopwatch_time_wrapper" to emptySet(),"stopwatch_time_text" to setOf("00:00"),
        "stopwatch_hundredths_text" to setOf("00"),"fab" to setOf("Start")))
    val proof=TaskEvidence().apply{
      start(listOf(TaskEvidence.Item(app,"查看页面",destination=destination),TaskEvidence.Item(app,"核对状态")))
      observe(app,page)
    }
    assertTrue(proof.verifyPage(app,page))
    assertTrue(PageFacts.state(page).none{it.contains("未运行")})
    val ref=proof.references(app,page,emptyList()).single{it.step==2 && it.observation!=null}
    proof.accept(app,page,page,listOf(TaskEvidence.Claim(2,"Start")))
    proof.accept(app,page,panel(app,"Stopwatch","00:00.00","Pause"),listOf(ref))
    assertEquals(1,proof.count)
    proof.accept(app,page,page,listOf(ref))
    assertTrue(proof.review("读数与当前操作见页面。").missing.isEmpty())
  }

  @Test fun onlyAnExplicitlyDeferredDestinationCanReturnItsFrameToThePlanner(){
    val app=TargetApp("com.google.android.deskclock","Clock")
    val destination=OnScreenGoal.isolatedPage(GoalStep("phone","clock","stopwatch",surface="background"),app)!!
    val page=panel(app,"Chronomètre","00:00.00","Démarrer")
    val proof=TaskEvidence().apply{
      start(listOf(TaskEvidence.Item(app,"查看页面",destination=destination),TaskEvidence.Item(app,"读数与状态")))
      observe(app,page)
    }
    fun frames()=proof.references(app,page,emptyList()).filter{it.observation!=null}
    assertTrue(frames().isEmpty())
    assertFalse(proof.verifyPage(app,page))
    proof.deferPage(app)
    val first=frames().single()
    assertEquals(1,first.step)
    proof.accept(app,page,page.copy(selectedTabs=setOf("other")),listOf(first))
    assertEquals(0,proof.count)
    proof.accept(app,page,page,listOf(first))
    assertEquals(1,proof.count)
    val next=frames().single()
    assertEquals(2,next.step)
    proof.accept(app,page,page,listOf(first))
    assertEquals(1,proof.count)
    proof.accept(app,page,page,listOf(next))
    assertEquals(2,proof.count)
  }

  @Test fun aStructuredObservationIsNeverAnEmptyLocalExcerpt(){
    val page=panel(device,"Air","24 °C","Cool")
    val proof=ledger(device,page)
    val refs=proof.references(device,page,emptyList())
    val ref=refs.single{it.observation!=null}
    assertTrue(ref.quote.isEmpty())
    val local=LocalPageRead.decide("读取温度",device,page,1,refs,emptyList(),false){"是"}
    assertEquals("done",local.type)
    assertTrue(local.checks.all{it.quote.isNotBlank() && it.observation==null})
    assertFalse(proof.acceptExcerpt(device,page,page,local.copy(checks=listOf(ref))))
    assertTrue(proof.acceptExcerpt(device,page,page,local))
  }
}
