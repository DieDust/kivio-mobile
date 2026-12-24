package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DecisionContractTest {
  @Test fun onlyAnEarlyConnectionFailureCanUseTheSingleRecoveryAttempt(){
    for(code in listOf("network","cancelled","locked","auth","limit","timeout","context","service","request")){
      var calls=0
      var offered=0
      val result=runCatching{GoalPlan.decide("cloud","cloud",{false},{offered++;true}){_,feedback->
        if(++calls==1)throw PlanFailure(code)
        assertEquals(PlanRepair.FALLBACK,feedback)
        """{"tool":"chat"}"""
      }}
      assertEquals(code=="network",result.isSuccess)
      assertEquals(if(code=="network")2 else 1,calls)
      assertEquals(if(code=="network")1 else 0,offered)
    }
    var stop=false
    var calls=0
    val stopped=runCatching{GoalPlan.decide("cloud","cloud",{stop},{stop=true;true}){_,_->
      calls++;throw PlanFailure("network")
    }}.exceptionOrNull()
    assertEquals("cancelled",(stopped as PlanFailure).kind)
    assertEquals(1,calls)
    calls=0
    val invalid=runCatching{GoalPlan.decide("cloud","cloud",{false},{true}){_,_->
      if(++calls==1)throw PlanFailure("network")
      "bad response"
    }}.exceptionOrNull()
    assertEquals("format",(invalid as PlanFailure).kind)
    assertEquals(2,calls)
  }
  private val request="请帮我给 QQ 好友之萌发一条消息，并且告诉他是 Kimi 发的。"
  private val draft=MessageRequest("之萌","是Kimi发的",channel=MessageChannel.QQ)
  @Test fun aVoiceCueHasToBelongToThisFinalUtterance(){
    val app=JSONObject().put("clientTurn","local").put("voiceFrom",0)
    val native=JSONObject().put("dictated",org.json.JSONArray())
    assertEquals(0,SpeechEvidence.source(app,request,false))
    assertEquals(0,SpeechEvidence.source(native,request,true))
    assertNull(SpeechEvidence.source(native,request,false))
    assertNull(SpeechEvidence.source(app,request,true))
    for(invalid in listOf(-1,1,request.length,"0",2.5,true))
      assertNull(SpeechEvidence.source(app.put("voiceFrom",invalid),request,false))
    assertNull(SpeechEvidence.source(JSONObject().put("voiceFrom",0),request,false))
    assertEquals(2,SpeechEvidence.source(app.put("voiceFrom",2),"a 📷 芝盟",false))
    assertNull(SpeechEvidence.source(app.put("voiceFrom",3),"a 📷 芝盟",false))
  }
  @Test fun aTypedRecipientAndADictatedMessageHaveDifferentEvidence(){
    val line="QQ 给之萌 发消息说早安"
    val item=draft.copy(content="早安")
    fun evidence(offset:Int)=SpeechEvidence.collect(line,emptyList(),"Kivio",emptyList(),offset)
    val part=evidence(line.indexOf("发"))
    assertTrue(part.hints().getBoolean("mixed"))
    assertFalse(MessageBinding.resolve(item,line,speech=part).draft!!.dictated)
    assertTrue(MessageBinding.resolve(item,line,speech=evidence(line.indexOf("给"))).draft!!.dictated)
    assertTrue(MessageBinding.resolve(item,line,speech=evidence(0)).draft!!.dictated)
    val sentence="Kimmy 给之萌 发消息说早安"
    assertTrue(SpeechEvidence.collect(sentence,emptyList(),"Kimi",emptyList(),sentence.indexOf("发")).spellings.isEmpty())
  }
  @Test fun anAppClarificationDoesNotTurnASpokenNameIntoATypedOne(){
    val words="给之萌发消息说早安"
    val ask=TurnQuestion(JSONObject(),"chat","","planner",15L,words,"哪个应用？",spoken=words)
    val second=ask.further(JSONObject(),"planner",50L,"平时用的那个","QQ 还是微信？")!!
    assertEquals(words,second.spoken)
    assertFalse(second.context("planner")!!.has("spoken"))
    assertNull(second.context("other"))
    val item=draft.copy(content="早安")
    fun resolve(text:String)=MessageBinding.resolve(item,text,words,continued=true,earlierVoice=second.spoken).draft!!
    assertTrue(resolve("QQ").dictated)
    assertFalse(resolve("QQ 给之萌发早安").dictated)
  }
  @Test fun voiceSeparationDoesNotLoseTheRecipientOrTheText(){
    val binding=MessageBinding.resolve(draft,request)
    assertEquals("之萌",binding.draft?.recipient)
    assertEquals("是 Kimi 发的",binding.draft?.content)
    assertFalse(binding.review)
    assertEquals("你好",MessageBinding.resolve(draft.copy(content="你好！"),"请在 Q Q 给之萌发你好").draft?.content)
    assertEquals("今天 3 点见！",MessageBinding.resolve(draft.copy(content="今天3点见！"),
      "QQ 给之萌发“今天 3 点见！”").draft?.content)
    assertTrue(MessageBinding.resolve(draft.copy(content="12"),"QQ 给之萌发 1 2").review)
    assertTrue(MessageBinding.resolve(draft.copy(content="AB"),"QQ 给之萌发 A B").review)
    assertTrue(MessageBinding.resolve(draft.copy(content="你好"),"QQ 给之萌发你\n好").review)
  }
  @Test fun aRewriteIsASingleEditablePreviewNeverARequestForBothSlots(){
    val revise=MessageBinding.resolve(draft.copy(content="这是 Kimi 发的。"),request)
    assertEquals("之萌",revise.draft?.recipient)
    assertTrue(revise.question.isEmpty())
    assertTrue(revise.review)
    val different=MessageBinding.resolve(draft.copy(recipient="芝萌"),request)
    assertNull(different.draft)
    assertTrue("好友" in different.question && "原文" !in different.question)
    val follow=MessageBinding.resolve(draft,"是Kimi发的","帮我在QQ给之萌发条消息")
    assertTrue(follow.review)
    assertEquals(draft,follow.draft)
    assertNull(MessageBinding.resolve(draft,"请转告之萌是Kimi发的").draft)
  }
  @Test fun recipientReplyCompletesAnExplicitLiteralMessageWithoutAskingTwice(){
    val item=draft.copy(content="你好")
    assertFalse(MessageBinding.resolve(item,"之萌。","帮我在QQ发一条你好").review)
    assertTrue(MessageBinding.resolve(item,"之萌","QQ和微信发你好").review)
    assertTrue(MessageBinding.resolve(item,"之萌","在QQ发一条早安").review)
    assertTrue(MessageBinding.resolve(item,"别发给之萌","在QQ发你好").review)
  }
  @Test fun memoriesOfferOnlyRelevantSpellingsNotNewGoals(){
    val goal="QQ 给之萌发消息，说是 Kimmy 发的"
    val match=SpeechEvidence.collect(goal,listOf(goal,"第二个识别候选","第二个识别候选"),"Kimi",listOf("无关的文档 Tuesday"))
    assertEquals(mapOf("Kimmy" to "Kimi"),match.spellings)
    assertEquals(listOf("第二个识别候选"),match.alternatives)
    assertFalse(match.hints().toString().contains("Tuesday"))
    assertTrue(SpeechEvidence.collect(goal,emptyList(),"Kimi",listOf("Kimmy")).spellings.isEmpty())
    assertTrue(SpeechEvidence.collect(goal,emptyList(),"Kimi",listOf("Kimmi")).spellings.isEmpty())
    assertTrue(SpeechEvidence.collect(goal,emptyList(),"Kivio",emptyList()).spellings.isEmpty())
    assertTrue(SpeechEvidence.collect("发给 Tom",emptyList(),"Tom",emptyList()).spellings.isEmpty())
  }
  @Test fun twoLocalSpellingsSurviveEvenIfThePlannerAlreadyCorrectedTheName(){
    for(name in listOf("Kimmy","KIMI")){
      val goal="QQ 给之萌发消息，说是 $name 发的"
      val evidence=SpeechEvidence.collect(goal,emptyList(),"Kimi",emptyList())
      for(guess in listOf("是Kimi发的","是${name}发的")){
        val result=MessageBinding.resolve(draft.copy(content=guess),goal,speech=evidence)
        assertTrue(result.review)
        assertEquals("是 $name 发的",result.draft?.content)
        assertEquals("是 Kimi 发的",result.spelling?.alternate)
        assertEquals("之萌",result.draft?.recipient)
      }
      assertNull(MessageBinding.resolve(draft.copy(content="是${name}发的"),goal).spelling)
    }
  }
  @Test fun differentProperNounAndAmbiguousHintsDoNotChangeTheQuote(){
    val line="QQ 给之萌发消息，说 Kimmy 在找 Kimi"
    val data=SpeechEvidence.collect(line,emptyList(),"Kimi",emptyList())
    assertNull(MessageBinding.resolve(draft.copy(content="Kimmy 在找 Kimi"),line,speech=data).spelling)
    assertNull(MessageBinding.resolve(draft.copy(content="Kimmy 在找 Kimi"),line.replace("QQ","微信"),speech=data).draft)
  }
  @Test fun memoryRanksHomophonesButOnlyLiteralIdentityCanSkipTheChoice(){
    fun find(contacts:List<Contact>,known:Int?,remember:Boolean=true,dictated:Boolean=true,fresh:Boolean=true):Job {
      val session=ContactTransfer(MessageRequest("志萌","消息",remember,dictated=dictated,channel=MessageChannel.QQ)){"zhimeng"}
      session.previous={known}
      val field=if(fresh)Source(17) else null
      if(fresh)assertEquals(Job.QUERY,session.next(Page(3,searchText="",field=field)).job)
      val list=Page(3,searchText="志萌",field=field,contacts=contacts.mapIndexed{i,c->c.copy(source=Source(100+i))})
      if(!fresh)session.next(list)
      session.next(list);session.next(list)
      val result=session.next(list)
      assertFalse(session.sent)
      return result.job
    }
    val unique=listOf(Contact("之萌","设计"))
    assertEquals(Job.REVIEW,find(unique,0))
    assertEquals(Job.CONTACT,find(listOf(Contact("志萌","设计")),0))
    assertEquals(Job.REVIEW,find(listOf(Contact("志萌","设计")),0,fresh=false))
    assertEquals(Job.REVIEW,find(unique,-1))
    assertEquals(Job.REVIEW,find(unique,null))
    assertEquals(Job.REVIEW,find(unique,0,remember=false))
    assertEquals(Job.REVIEW,find(unique,0,dictated=false))
    assertEquals(Job.REVIEW,find(listOf(Contact("之萌")),0))
    assertEquals(Job.REVIEW,find(unique+Contact("志萌","研发"),0))
    assertEquals(Job.REVIEW,find(unique+Contact("之萌","行政"),0))
    assertEquals(Job.CONTACT,find(listOf(Contact("志萌","研发")),null))
  }
  @Test fun theParserNeverExtractsActionsFromAnExplanationOrTwoEnvelopes(){
    val json="""{"tool":"message","target":"QQ","recipient":"之萌","content":"是Kimi发的"}"""
    assertEquals(draft,MessageRequest.decode(GoalPlan.decode("\uFEFF```JSON\n$json\n```")))
    for(bad in listOf("$json$json","$json trailing","解释 $json","""{"steps":[],"tool":"chat"}""",
      """{"tool":"message","target":"QQ","recipient":"之萌","objective":"芝萌","content":"你好"}""")){
      assertTrue(runCatching{GoalPlan.decode(bad)}.isFailure)
    }
  }
  @Test fun malformedPlanGetsOneRepairAndNetworkFailureDoesNotSpendTwice(){
    var attempts=0
    val result=GoalPlan.decide("main","main",{false}){_,repair->
      attempts++
      if(repair==null)"not json" else """{"tool":"calculate","target":"calculator","value":"9*9"}"""
    }
    assertEquals("9*9",result.steps.single().value)
    assertEquals(2,attempts)
    for(reason in listOf("auth","limit","model","timeout","network","service","context","request","cancelled","locked")){
      attempts=0
      val failure=runCatching{GoalPlan.decide("main","main",{false}){_,_->attempts++;throw PlanFailure(reason)}}.exceptionOrNull()
      assertEquals(reason,(failure as PlanFailure).kind)
      assertEquals(1,attempts)
    }
    val calls=mutableListOf<String>()
    GoalPlan.decide("decision","main",{false}){id,_->calls+=id;if(id=="decision")throw PlanFailure("auth") else """{"tool":"chat"}"""}
    assertEquals(listOf("decision","main"),calls)
    val raw=JSONObject().put("error","confidential upstream text")
    val failure=runCatching{PlanWire.answer(raw)}.exceptionOrNull() as PlanFailure
    assertFalse(failure.describe(true).contains("confidential"))
    val outage=runCatching{PlanWire.answer(JSONObject().put("error","service"))}.exceptionOrNull() as PlanFailure
    assertFalse(outage.canRepair)
    assertTrue(outage.describe(false).contains("服务暂时不可用"))
    assertFalse(outage.describe(false).contains("网络"))
    assertTrue(outage.describe(true).contains("No actions were run"))
  }
  @Test fun lightweightPlanningDoesNotMutateTheAnswerOrUnknownProviders(){
    val p=JSONObject("""{"model":"gpt-6.1-terra","endpoint":"https://api.openai.com/v1/chat/completions","effort":"xhigh"}""")
    assertEquals("low",PlanWire.provider(p).optString("effort"))
    assertEquals("xhigh",p.getString("effort"))
    p.put("efforts",JSONObject("""{"values":["high","max"]}"""))
    assertSame(p,PlanWire.provider(p))
    assertSame(p,PlanWire.provider(p.put("endpoint","device")))
  }

  @Test fun expiryCanSwitchOnceButAStopOrReplacementCannot(){
    for(code in listOf("timeout","cancelled","后台任务已变更","locked")){
      val calls=mutableListOf<String>()
      val result=runCatching{GoalPlan.decide("selector","main",{false}){id,repair->
        calls+=id
        if(id=="selector"){
          if(code=="locked")throw PlanFailure("locked")
          PlanWire.answer(JSONObject().put("error",code))
        }else {
          assertEquals(PlanRepair.FALLBACK,repair)
          """{"tool":"chat"}"""
        }
      }}
      if(code=="timeout"){
        assertEquals("chat",result.getOrThrow().steps.single().tool)
        assertEquals(listOf("selector","main"),calls)
      }else{
        assertEquals(listOf("selector"),calls)
        assertEquals(if(code=="locked")"locked" else "cancelled",(result.exceptionOrNull() as PlanFailure).kind)
      }
    }
    var stop=false
    val failure=runCatching{GoalPlan.decide("selector","main",{stop}){id,_->
      assertEquals("selector",id)
      stop=true
      throw PlanFailure("timeout")
    }}.exceptionOrNull()
    assertEquals("cancelled",(failure as PlanFailure).kind)
  }

  @Test fun aFallbackQuestionKeepsItsActualAskerForBothTapsAndTypedReplies(){
    val decision=JSONObject().put("id","planner")
    val chat=JSONObject().put("id","chat")
    val profiles=PlanProfiles(decision,chat,null)
    val attempts=mutableListOf<String>()
    val ask=GoalPlan.decide(profiles.first,profiles.retry,{false}){id,_->
      attempts+=id
      if(id=="planner"){
        assertSame(decision,profiles.provider(id))
        throw PlanFailure("timeout")
      }
      assertSame(chat,profiles.provider(id))
      """{"tool":"ask","value":"用哪个应用？","apps":["QQ","微信"]}"""
    }
    assertEquals(listOf("planner","chat"),attempts)
    val first=JSONObject()
    val words="给小本发周五见"
    val q=TurnQuestion(first,"chat","assistant",attempts.last(),10L,words,ask.steps.single().value,configured="planner")
    assertTrue(q.current(first,"chat","assistant","planner",11L))
    assertNull(q.context("planner"))
    val choices=TaskHelp.appChoice(ask.steps.single().value,ask.appOptions,false)
    for(typed in listOf<String?>(null,"QQ")){
      val reply=checkNotNull(choices.supplement(0,typed))
      assertEquals("QQ",reply)
      val pick=choices.pick(q,typed)
      assertEquals(typed==null,pick!=null)
      val follow=PlanProfiles(decision,chat,q)
      val calls=mutableListOf<String>()
      val plan=GoalPlan.decide(follow.first,follow.retry,{false}){id,_->
        calls+=id
        assertSame(chat,follow.provider(id))
        assertEquals(words,checkNotNull(q.context(id)).getString("request"))
        """{"tool":"message","target":"QQ","recipient":"小本","content":"周五见","continues":true}"""
      }
      assertEquals(listOf("chat"),calls)
      assertTrue(plan.continues)
      if(pick!=null)assertTrue(pick.accepts(plan,reply){it})
      assertFalse(MessageRequest.approves(plan,reply))
    }
    // A fresh goal still uses the user's configured planner first.
    assertEquals("planner",PlanProfiles(decision,chat,null).first)
  }

  @Test fun repairsNeverSendTheClarificationToTheOtherProfile(){
    val decision=JSONObject().put("id","planner")
    val chat=JSONObject().put("id","chat")
    for(asker in listOf("planner","chat")){
      val q=TurnQuestion(JSONObject(),"chat","",asker,1L,"比较两种方法","怎么呈现？",configured="planner")
      val profiles=PlanProfiles(decision,chat,q)
      val other=if(asker=="chat")"planner" else "chat"
      assertNull(q.context(other))
      assertEquals("cancelled",assertThrows(PlanFailure::class.java){profiles.provider(other)}.kind)
      val calls=mutableListOf<String>()
      val plan=GoalPlan.decide(profiles.first,profiles.retry,{false}){id,repair->
        calls+=id
        assertSame(if(asker=="chat")chat else decision,profiles.provider(id))
        if(repair==null)"malformed" else """{"tool":"chat","continues":true}"""
      }
      assertEquals(listOf(asker,asker),calls)
      assertTrue(q.answerPrompt(asker,plan,"表格",true).startsWith(q.goal))
      val failed=assertThrows(PlanFailure::class.java){
        GoalPlan.decide(profiles.first,profiles.retry,{false}){id,_->
          assertEquals(asker,id)
          throw PlanFailure("timeout")
        }
      }
      assertEquals("timeout",failed.kind)
    }
  }

  @Test fun aChangedConfigurationCannotAdoptAnOldQuestion(){
    val decision=JSONObject().put("id","planner")
    val chat=JSONObject().put("id","chat")
    val changed=JSONObject().put("id","different")
    val prior=JSONObject()
    fun question(id:String)=TurnQuestion(prior,"chat","assistant",id,5L,"问候朋友","哪个应用？",configured="planner")
    val q=question("chat")
    for((configured,owner) in listOf(changed to chat,decision to changed,chat to chat)){
      assertEquals("cancelled",assertThrows(PlanFailure::class.java){PlanProfiles(configured,owner,q)}.kind)
    }
    assertFalse(q.current(prior,"chat","different","planner",6L))
    assertFalse(q.current(JSONObject(),"chat","assistant","planner",6L))
    assertFalse(q.current(prior,"chat","assistant","planner",5L+SetupTicket.TTL))
    assertFalse(question("unknown").current(prior,"chat","assistant","planner",6L))
    assertEquals("cancelled",assertThrows(PlanFailure::class.java){PlanProfiles(decision,chat,question("unknown"))}.kind)
    val ordinary=TurnQuestion(prior,"chat","","chat",7L,"写一段介绍","什么语气？")
    assertSame(chat,PlanProfiles(chat,chat,ordinary).provider("chat"))
  }

  @Test fun aNamedPageUnderOpenIsNotDiscardedOrInterpretedAsCreation(){
    for((target,pages) in DevicePages.titles)for(page in pages.keys){
      val step=GoalPlan.decode("""{"tool":"open","target":"$target","value":"$page","surface":"background"}""").steps.single()
      assertEquals(GoalStep("phone",target,page,surface="background"),step)
    }
    val original="""{"tool":"open","target":"clock","value":"timers","objective":""}"""
    val step=GoalPlan.decide("main","main",{false}){_,_->original}.steps.single()
    assertEquals(GoalStep("phone","clock","timers"),step)
    assertEquals("open",GoalPlan.decode("""{"tool":"open","target":"clock"}""").steps.single().tool)
    assertTrue(runCatching{GoalPlan.decode("""{"tool":"open","target":"clock","value":"timers","objective":"start"}""")}.isFailure)
    assertNull(ClockPage.offer(step,TargetApp("com.android.deskclock","Clock"),DeviceRoute.Entry.BACKGROUND))
  }
}
