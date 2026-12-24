package app.kivio.agent

import java.time.ZonedDateTime
import java.util.concurrent.CancellationException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelResearchTest {
  @Test fun noDeviceAccessStillAllowsPublicSearchAndConversation(){
    assertEquals(0,AgentContext.availableApps{throw SecurityException()}.length())
    for(reply in listOf("""{"tool":"chat"}""","""{"tool":"search","target":"网页","value":"weather forecast"}""")){
      val plan=GoalPlan.decode(reply)
      assertTrue(plan.device.isEmpty())
      assertNull(DeviceRoute.direct("ordinary request",plan,emptyList(),SetupStep.CONTROLS))
    }
  }
  @Test fun onlyAnExactExcerptCanCompleteAPreviewWithoutAnOriginal(){
    val preview=page(hit(1,snippet="USD/CNY 7.1 at 09:15 UTC today."))
    for(quote in listOf("USD/CNY 7.1 at 09:15 UTC","USD/CNY 7.1 at 12:45 UTC")){
      val e=Engine{"""{"excerpts":[{"id":1,"quote":"$quote"}]}"""}
      val log=RunTrace()
      val answer=TaskResearch.reviewAll(listOf(q),listOf(preview),e,5000,log).single()
      assertFalse(answer.verified)
      assertEquals(quote.contains("09:15"),answer.answerSupported)
      assertEquals(answer.answerSupported,log.snapshot().getJSONObject(0).optBoolean("answerSupported"))
      assertFalse(answer.copy(hits=listOf(hit(2,snippet=quote))).answerSupported)
    }
  }
  @Test fun explicitReadingNeverSettlesForAMatchingPreview(){
    val step=GoalStep("search","网页","publisher report")
    val raw=PublicSearch.planned(step,"Read their official release notes.")
    assertTrue(raw.requireBody)
    assertTrue(PublicSearch.planned(step,"帮我读一下网页正文").requireBody)
    assertFalse(PublicSearch.planned(step,"不要读原文，只看摘要").requireBody)
    val planned=GoalPlan.decode("""{"tool":"search","target":"网页","value":"publisher report","requireBody":true}""")
    assertTrue(PublicSearch.planned(GoalPlan.decode(planned.encode()).steps.single(),"核实细节").requireBody)
    val preview=PublicPage(raw.source,raw.text,listOf(hit(1,snippet="short summary")))
    for(reply in listOf("""{"use":[1]}""","""{"excerpts":[{"id":1,"quote":"short summary"}]}""")){
      val answers=Engine{p->
        assertTrue(p.getBoolean("requireBody"))
        if(p.getJSONArray("attempts").length()==1)reply else """{"use":[1]}"""
      }
      answers.read={preview.copy(hits=listOf(it.single().copy(body="original material")))}
      val answer=TaskResearch.reviewAll(listOf(raw),listOf(preview),answers,5000,null).single()
      assertTrue(answer.verified && !answer.answerSupported)
      assertEquals("original material",answer.hits.single().body)
      val miss=TaskResearch.reviewAll(listOf(raw),listOf(preview),Engine{reply},5000,null).single()
      assertFalse(miss.verified || miss.answerSupported)
    }
  }
  @Test fun aLaterPassageCanSupplyTheAnswerWithoutAnotherNetworkRead(){
    val source=hit(1)
    val original=PublicDocument.observe(source,
      "<main>Title "+ "More prose ".repeat(315)+"Final finding 173. "+"Appendix ".repeat(500)+"</main>"){error("blocked")}!!.hit
    assertFalse("173" in original.body)
    var n=0
    val reader=Engine{p->
      val row=p.getJSONArray("sources").getJSONObject(0)
      if(++n==1){
        assertTrue(row.getBoolean("canReadMore"))
        """{"readMore":1}"""
      }else{
        assertTrue("Final finding 173" in row.getString("body"))
        """{"use":[1]}"""
      }
    }
    val result=TaskResearch.reviewAll(listOf(q),listOf(page(original)),reader,5000,null).single()
    assertTrue(result.verified && result.hits.single().remainingText.isEmpty())
    assertTrue("Final finding 173" in result.render(4000))
    assertTrue(reader.requests.isEmpty())
  }
  @Test fun readingTheEndPreservesEarlierFindingsAndNeverIncludesSkippedMaterial(){
    val source=hit(1,"Intro "+"x".repeat(2500)+" Original date 1972.").copy(
      remainingText="a".repeat(1200)+"Middle event in May."+"b".repeat(1280)+
        "Unreviewed passage.".padEnd(2500,'c')+"d".repeat(1100)+"Final count is 307."+"e".repeat(1200))
    var n=0
    val reader=Engine{p->
      val row=p.getJSONArray("sources").getJSONObject(0)
      assertEquals(4,row.getInt("passages"))
      assertTrue(row.getString("body").length<=3200)
      when(++n){
        1->"""{"readMore":{"id":1,"keep":"Original date 1972."}}"""
        2->{
          assertEquals(2,row.getInt("passage"))
          assertTrue(row.getString("body").contains("Middle event in May."))
          """{"readMore":{"id":1,"passage":4,"keep":"Middle event in May."}}"""
        }
        else->{
          assertEquals("[3]",row.getJSONArray("unread").toString())
          assertEquals(4,row.getInt("passage"))
          """{"use":[{"id":1,"quote":"Final count is 307."}]}"""
        }
      }
    }
    val result=TaskResearch.reviewAll(listOf(q),listOf(page(source)),reader,5000,null).single()
    assertTrue(result.verified && result.hits.single().remainingText.isEmpty())
    for(limit in listOf(500,10400)){
      val answer=result.render(limit)
      assertTrue(answer.length<=limit)
      assertTrue("Original date 1972." in answer && "Middle event in May." in answer && "Final count is 307." in answer)
      assertFalse(answer.contains("Unreviewed passage"))
    }
    assertTrue(reader.requests.isEmpty())
  }
  @Test fun aLocalPhraseLocatesAnUnreadSectionWithoutSendingThePhraseOrSkippedText(){
    val doc=hit(1,"Report opening.").copy(remainingText="Skipped material.".padEnd(2500,'a')+
      "Practical limitations. The device weighs six kilograms.")
    var turn=0
    val reader=Engine{p->
      val row=p.getJSONArray("sources").getJSONObject(0)
      when(++turn){
        1->"""{"readMore":{"id":1,"find":"wrong term"}}"""
        2->{
          assertTrue("未读段落" in p.getString("feedback"))
          """{"readMore":{"id":1,"find":"practical LIMITATIONS"}}"""
        }
        else->{
          assertEquals(3,row.getInt("passage"))
          assertTrue("six kilograms" in row.getString("body"))
          """{"use":[1]}"""
        }
      }
    }
    val result=TaskResearch.reviewAll(listOf(q),listOf(page(doc)),reader,5000,null).single()
    assertTrue(result.verified && "six kilograms" in result.render(1500))
    assertFalse("Skipped material" in result.render(1500))
    assertTrue(reader.requests.isEmpty())
  }
  @Test fun fabricatedOrUnseenHighlightsAndInvalidOffsetsCannotEnterAReceipt(){
    val article=ArticleWindows(hit(1,"Intro "+"x".repeat(2500)).copy(
      remainingText="a".repeat(2499)+"🐟Here is the last finding."))
    article.keep("Made up")
    article.keep("last finding")
    for(no in listOf(0,1,4,99))assertNull(article.next(JSONObject().put("passage",no)))
    article.show(2)
    assertNull(article.next(JSONObject().put("passage",2)))
    assertFalse(article.receipt().body.contains("last finding"))
    assertTrue(article.show(3).body.contains("🐟Here is"))
    assertTrue(article.receipt().passages!!.saved.isEmpty())
    assertNull(article.next(null))
    for(limit in 1..500){
      val text=page(article.receipt()).render(limit)
      assertTrue(text.length<=limit)
      assertEquals(text,text.toByteArray().toString(Charsets.UTF_8))
    }
  }
  @Test fun twoIndependentQuestionsAreBothReadAndIncludedWhenOneNeedsAnotherSearch(){
    val left=q.copy(text="left",objective="Left publication",requireBody=true)
    val right=q.copy(text="right",objective="Right publication",requireBody=true)
    val engine=object:TaskResearch.Engine{
      override fun cancel(){}
      override fun search(queries:List<PublicLookup.Query>)=queries.map{
        PublicPage(it.source,it.text,listOf(hit(2,snippet="second")))
      }
      override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>)=
        PublicPage(query.source,query.text,hits.map{it.copy(body="Read "+it.label)})
      override fun review(input:String):String{
        val rows=JSONObject(input).getJSONArray("sources")
        return when{
          rows.length()==0->"""{"query":"alternate public source"}"""
          rows.getJSONObject(0).has("body")->"""{"use":[1]}"""
          else->"""{"read":[1]}"""
        }
      }
    }
    val pages=TaskResearch.reviewAll(listOf(left,right),listOf(
      PublicPage(left.source,left.text,listOf(hit(1,snippet="first"))),
      PublicPage(right.source,right.text,unavailable=PublicLookup.Failure.LOGIN_REQUIRED.description)),engine,5000,null)
    assertTrue(pages.all{it.verified && it.selectedByModel})
    val evidence=GoalEvidence()
    pages.forEach(evidence::add)
    assertTrue(evidence.multiplePublicOnly)
    val rendered=evidence.render(1000)
    assertTrue("Read source1" in rendered && "Read source2" in rendered)
    evidence.add("phone data")
    assertFalse(evidence.multiplePublicOnly)
  }
  private val q=PublicSearch.planned(GoalStep("search","网页","USD CNY","今天 175 美元能换多少人民币？"),"帮我查今天的兑换比例")
  private fun hit(n:Int,text:String="",snippet:String="")=PublicHit("source$n","https://publisher.dev/doc/$n",snippet,text)
  private fun page(vararg hits:PublicHit)=PublicPage(q.source,q.text,hits.toList())
  private class Engine(val decide:(JSONObject)->String):TaskResearch.Engine{
    val requests=mutableListOf<PublicLookup.Query>()
    val packets=mutableListOf<JSONObject>()
    var fetch:(PublicLookup.Query)->PublicPage={PublicPage(it.source,it.text)}
    var read:(List<PublicHit>)->PublicPage?={null}
    override fun search(queries:List<PublicLookup.Query>)=queries.map{requests+=it;fetch(it)}
    override fun readResults(query:PublicLookup.Query,hits:List<PublicHit>)=read(hits)
    override fun review(input:String):String{
      val packet=JSONObject(input)
      packets+=packet
      return decide(packet)
    }
    override fun cancel(){}
  }
  @Test fun evenReadableBodiesCanBeRejectedByTheModelAndTheQueryCanChangeLanguage(){
    val first=page(hit(1,"Reference 7.02, bid 7.01, ask 7.03"))
    val e=Engine{packet->
      assertTrue(packet.getJSONObject("clock").has("zone"))
      assertFalse(packet.has("requestVersion") || packet.has("latest"))
      assertEquals(q.objective,packet.getString("goal"))
      if(packet.getJSONArray("attempts").length()==1)"""{"query":"今日 美元兑人民币 中间价"}""" else """{"use":[2]}"""
    }
    e.fetch={next->PublicPage(next.source,next.text,listOf(hit(2,"日期，单位，参考值 7.21，对照 7.22")))}
    var recovered=false
    val out=TaskResearch.reviewAll(listOf(q),listOf(first),e,5000,null,recovered={recovered=true}).single()
    assertTrue(out.verified && recovered)
    val next=e.requests.single()
    assertTrue(next.canSwitchIndex && !next.allowBackup)
    assertFalse(q.allowService || next.allowService)
    assertTrue(PublicSearch.planned(GoalStep("search","网页","A public term"),"请上网查资料").allowService)
    assertTrue("7.21" in out.hits.single().body)
    assertFalse("7.02" in out.render(800))
    assertEquals(q.text,out.term)
  }
  @Test fun anEmptyToolResultOrInvalidProposalCanLeadToAUsefulDocument(){
    var n=0
    val e=Engine{when(++n){
      1->"""{"query":" USD   cny "}"""
      2->"""{"query":"central bank quote"}"""
      3->"""{"read":[1]}"""
      else->"""{"use":[1]}"""
    }}
    e.fetch={PublicPage(it.source,it.text,listOf(hit(4,snippet="preview")))}
    e.read={PublicPage(q.source,"central bank quote",listOf(it.single().copy(body="independent document")))}
    val log=RunTrace()
    val out=TaskResearch.reviewAll(listOf(q),listOf(page()),e,5000,log).single()
    assertEquals(4,e.packets.size)
    assertEquals("NO_RESULTS",e.packets[0].getJSONArray("attempts").getJSONObject(0).getString("issue"))
    assertTrue(e.packets[1].has("feedback"))
    assertEquals(1,e.requests.size)
    assertEquals("independent document",out.hits.single().body)
    assertEquals(2,log.snapshot().getJSONObject(0).getJSONArray("queries").length())
  }
  @Test fun stoppingAfterAReadCanRecoverByChoosingTheBodyWithoutMoreNetworkCalls(){
    val doc=hit(1,"First paragraph. "+"word ".repeat(500)).copy(
      remainingText="Next section. "+"text ".repeat(250)+"Closing fact. "+"more ".repeat(150))
    val source=page(doc,hit(2,snippet="Unselected preview."))
    fun run(select:Boolean):PublicPage{
      val e=Engine{p->when{
        p.has("feedback")->if(select)"""{"use":[1]}""" else "{}"
        p.getJSONArray("attempts").length()==1->"""{"readMore":1}"""
        else->"{}"
      }}
      val result=TaskResearch.reviewAll(listOf(q),listOf(source),e,5000,null).single()
      assertEquals(3,e.packets.size)
      assertTrue(e.requests.isEmpty())
      return result
    }
    assertTrue(run(true).verified)
    val partial=run(false)
    assertFalse(partial.verified || partial.forAnswer().verified)
    assertEquals(2,partial.hits.size)
    val body=partial.forAnswer().render(7000)
    assertTrue("Closing fact." in body && "Unselected preview" !in body)
  }
  @Test fun aLaterFailureDoesNotEraseEarlierSourcesOrCreateNewOnes(){
    val first=page(hit(1,snippet="initial observation"))
    val e=Engine{if(it.getJSONArray("attempts").length()==1)"""{"query":"市场中间价"}""" else """{"use":[999]}"""}
    val answer=TaskResearch.reviewAll(listOf(q),listOf(first),e,5000,null).single()
    assertFalse(answer.verified)
    assertEquals(first.hits,answer.hits)
    assertEquals(1,e.requests.size)
    for(bad in listOf("""{"query":"secret token"}""","""{"query":"https://fake.dev"}""",
        """{"query":"q","tool":"send"}""","""{"read":[999]}""")){
      val x=Engine{bad}
      assertEquals(first.hits,TaskResearch.reviewAll(listOf(q),listOf(first),x,5000,null).single().hits)
      assertTrue(x.requests.isEmpty())
    }
  }
  @Test fun theBudgetIsSharedAndCancellationWins(){
    var i=0
    val e=Engine{"""{"query":"quote """+(++i)+""""}"""}
    val original=page(hit(1,"independent fact"))
    val output=TaskResearch.reviewAll(listOf(q),listOf(original),e,8000,null)
    assertEquals(original.hits,output.single().hits)
    assertFalse(output.single().verified)
    assertFalse(TaskResearch.reviewAll(listOf(q),listOf(original),Engine{"{}"},5000,null).single().verified)
    assertEquals(8,e.requests.size)
    val cancelled=Engine{throw CancellationException()}
    assertThrows(CancellationException::class.java){
      TaskResearch.reviewAll(listOf(q),listOf(original),cancelled,5000,null)
    }
  }
  @Test fun datesAreLocalAndDiscoverySupportsOnlyFreshReadOnlySteps(){
    val clock=AgentContext.clock(ZonedDateTime.parse("2028-03-01T00:02:00+08:00[Asia/Shanghai]"))
    assertEquals("2028-02-29",clock.getString("yesterday"))
    val discovery=AgentContext.Discovery()
    val raw="""{"tool":"find_apps","apps":["Place","Other"]}"""
    assertTrue(discovery.inspect("""{"steps":[$raw]}"""){listOf("Place","NotRequested")})
    assertFalse(discovery.inspect(raw){error("duplicate")})
    val text="找昨天的订单"
    assertFalse("NotRequested" in discovery.attach(JSONObject()).toString())
    val step=GoalStep("phone","Place","inspect",text)
    assertTrue(discovery.bind(text,GoalPlan(listOf(step))).contains("Place"))
    assertEquals(text,discovery.bind(text,GoalPlan(listOf(step.copy(tool="open")))))
    assertEquals(text,discovery.bind(text,GoalPlan(listOf(step.copy(target="Other")))))
    val repaired=AgentContext.Discovery(1)
    assertTrue(repaired.inspect(raw){listOf("Place")})
    assertEquals(0,repaired.remaining)
    assertFalse(repaired.inspect(raw.replace("Place","Third")){error("over budget")})
  }
  @Test fun anEarlyStopAndTransientReviewErrorCanBothRecoverWithoutRepeatingSearches(){
    for(answer in listOf("{}","""{"use":[1]}""")){
      var calls=0
      val e=Engine{packet->when(++calls){
        1->throw PlanFailure("network")
        2->answer
        3->{
          assertTrue(packet.has("feedback"))
          """{"query":"美元 人民币 汇率"}"""
        }
        else->"""{"use":[2]}"""
      }}
      e.fetch={PublicPage(it.source,it.text,listOf(hit(2,"1 USD = 7.12 CNY")))}
      val result=TaskResearch.reviewAll(listOf(q),listOf(page(hit(1,snippet="Game"))),e,5000,null).single()
      assertTrue(result.verified)
      assertEquals(1,e.requests.size)
      assertEquals(4,calls)
    }
    val denied=Engine{throw PlanFailure("auth")}
    TaskResearch.reviewAll(listOf(q),listOf(page()),denied,5000,null)
    assertEquals(1,denied.packets.size)
  }
}
