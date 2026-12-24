package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.junit.Assert.*
import org.junit.Test

class MessageDestinationTest{
  private val a=MessageChannel("星舟","com.example.orbit")
  private val b=MessageChannel("Team Chat","com.example.team")
  private val apps=listOf(a,b)
  private val step=GoalStep("message","","明天见","吴夏")
  private val request="帮我给吴夏发「明天见」。"
  @Test fun theInvokingAppCanFocusLookupButNeverOverrideAnExplicitChannelOrAConflict(){
    fun pick(channel:String="",text:String=request,prior:List<MessageChannel> = emptyList(),
             active:String?=b.packageId)=
      MessageDestinations.resolve(step.copy(target=channel),text,apps,prior,wakeApp=active)
    val inferred=pick()
    assertEquals(b,inferred.selected)
    assertTrue(inferred.fromWakeApp && inferred.inferred && !inferred.survey)
    assertEquals(a,pick(a.label,"用星舟给吴夏发明天见").selected)
    assertFalse(pick(a.label,"用星舟给吴夏发明天见").fromWakeApp)
    assertNull(pick(text="用微信给吴夏发明天见").selected)
    assertNull(pick(text="给别人发明天见").selected)
    assertNull(pick(prior=listOf(a)).selected)
    assertTrue(pick(active="unverified.app").survey)
    assertTrue(pick(active=null).survey)
    val read=GoalStep("phone","","inspect","读取吴夏聊天",lookup=LookupTarget("contact","吴夏",false))
    assertNull(MessageDestinations.resolve(read,read.objective,apps,emptyList(),wakeApp=b.packageId).selected)
  }
  private fun route(target:String="",text:String=request,options:List<MessageChannel> = apps,
                    saved:List<MessageChannel> = emptyList())=
    MessageDestinations.resolve(step.copy(target=target),text,options,saved)
  @Test fun privateDiscoveryOnlyUsesVerifiedEvidence(){
    assertNull(route(options=emptyList()).selected)
    assertEquals(a,route(options=listOf(a)).selected)
    assertTrue(route().survey)
    assertEquals(b,route(saved=listOf(b)).selected)
    assertTrue(route(saved=listOf(b)).remembered)
    assertTrue(route(saved=apps).survey)
    assertTrue(route(saved=listOf(MessageChannel.QQ)).survey)
    assertEquals(b,route("Team Chat","用Team Chat给吴夏发明天见",saved=listOf(a)).selected)
    assertNull(route("QQ","用QQ给吴夏发明天见",saved=listOf(a)).selected)
    assertNull(route("Team Chat",request,saved=listOf(a)).selected)
    assertNull(route("",request+"用微信",saved=listOf(a)).selected)
    assertNull(route("",request,"123456".map{MessageChannel("应用$it","app.$it")}).selected)
  }
  @Test fun directorySearchCanFanOutButReadingChatsCannot(){
    val target=LookupTarget("contact","吴夏",true)
    val query=GoalStep("phone","","inspect","只查找联系人吴夏",lookup=target)
    assertTrue(MessageDestinations.resolve(query,query.objective,apps,emptyList()).survey)
    val read=query.copy(lookup=target.copy(locate=false))
    assertNull(MessageDestinations.resolve(read,read.objective,apps,emptyList()).selected)
    assertEquals(b,MessageDestinations.resolve(query,query.objective,apps,listOf(b)).selected)
    assertNull(MessageDestinations.resolve(query,"查找其他人",apps,emptyList()).selected)
  }
  @Test fun notesAndQuotedContentCannotSelectAChannel(){
    val guessed=step.copy(value="用星舟发")
    val question="给吴夏发「用星舟发」"
    val decision=MessageDestinations.resolve(guessed,question,apps,emptyList(),listOf("吴夏常用Team Chat"))
    assertTrue(decision.survey)
    assertEquals(b,decision.options.first())
    assertNull(MessageDestinations.resolve(guessed.copy(target=a.label),question,apps,emptyList()).selected)
    assertTrue(MessageDestinations.resolve(guessed,question,apps,emptyList(),listOf("不要用星舟给吴夏发消息")).survey)
  }
  @Test fun anUnfamiliarAppOnlyBindsInTheLocalTurn(){
    val raw="""{"tool":"message","target":"星舟","objective":"吴夏","value":"明天见","packageId":"com.fake","fromMemory":true}"""
    val plan=GoalPlan.decode(raw)
    assertNull(MessageRequest.decode(plan))
    val draft=checkNotNull(MessageRequest.decode(plan.copy(localChannel=a)))
    assertFalse(draft.fromMemory)
    assertEquals(draft,MessageRequest.decode(draft.plan()))
    assertFalse(draft.plan().encode().contains(a.packageId))
    assertNull(MessageRequest.decode(GoalPlan.decode(draft.plan().encode())))
    assertNull(MessageRequest.decode(plan.copy(localChannel=b)))
    assertFalse(MessageBinding.resolve(draft,"用星舟给吴夏发明天见",available=apps).review)
    assertFalse(MessageBinding.resolve(draft,"星舟",request,continued=true,available=apps).review)
    assertFalse(MessageBinding.resolve(draft,request,available=apps,localChoice=true).review)
    assertTrue(MessageBinding.resolve(draft,request,available=apps).missingApp)
    assertTrue(MessageBinding.resolve(draft,"Team Chat",request,continued=true,available=apps).missingApp)
    assertFalse(SetupTicket("s","READY",0L,"p","p","p","","always",listOf(b.packageId),
      contactCheck=true,messagePackage=a.packageId).openOnTap("READY"))
  }
  @Test fun anAppMentionedInTheBodyIsNotARoute(){
    val text="用星舟告诉吴夏「Team Chat 不用了，改用星舟」"
    val request=step.copy(value="Team Chat 不用了，改用星舟")
    assertEquals(a,MessageDestinations.resolve(request,text,apps,emptyList()).selected)
    val draft=MessageRequest("吴夏",request.value,channel=a)
    assertFalse(MessageBinding.resolve(draft,text,available=apps).review)
    assertTrue(MessageBinding.resolve(draft.copy(channel=b),text,available=apps).missingApp)
    assertTrue(MessageBinding.resolve(draft,"跟吴夏说「"+request.value+"」",available=apps).missingApp)
    assertFalse(MessageBinding.resolve(draft,"跟吴夏说「"+request.value+"」",available=apps,localChoice=true).review)
    assertEquals("星舟给吴夏说「 」",MessageDestinations.instruction("星舟给吴夏说「星舟」","星舟",emptyList()))
  }
  @Test fun contactMemoryForRoutingExpires(){
    val time=1800000000000L
    val book=Recall.Book(null,time)
    val tag="a".repeat(64)
    book.rememberChoice(tag,"b".repeat(64))
    assertTrue(book.known(tag))
    assertFalse(Recall.Book(book.encoded(),time+46L*86400000).known(tag))
    book.forget("friends")
    assertFalse(book.known(tag))
  }

  private val first=Contact("吴夏","编辑组",120,Source("entry"))
  private fun collect(channel:MessageChannel,rows:List<Contact>,unclear:Boolean=false,
                      check:MessageCheck?=null,remembered:Int?=null,
                      feedback:SearchFeedback=if(rows.isEmpty() && !unclear)SearchFeedback.EMPTY else SearchFeedback.UNKNOWN):ContactTransfer{
    val draft=MessageRequest("吴夏","明天见",channel=channel,surface="background",searchApps=apps,check=check,fromMemory=remembered!=null)
    val session=ContactTransfer(draft){""}
    session.previous={remembered}
    val field=Page(5,searchText="",field=Source(12))
    assertEquals(Job.QUERY,session.next(field).job)
    val ready=field.copy(searchText="吴夏",contacts=rows,unreadableContacts=unclear,searchFeedback=feedback)
    for(i in 1..9){
      val job=session.next(ready).job
      if(job==Job.REVIEW)return session
      assertEquals(Job.WAIT,job)
    }
    error("no result")
  }
  @Test fun doNotAskAgainBecauseAnOtherwiseValidRequestIsOneOff(){
    val field=Page(5,searchText="",field=Source(12))
    val fresh=field.copy(searchText="吴夏",contacts=listOf(first))
    for(check in listOf(null,MessageCheck())){
      val task=MessageRequest("吴夏","明天见",channel=a,surface="background",check=check,learnChoice=false)
      val run=ContactTransfer(task){""}
      run.previous={0}
      assertEquals(Job.QUERY,run.next(field).job)
      repeat(2){assertEquals(Job.WAIT,run.next(fresh).job)}
      assertEquals(if(check==null)Job.CONTACT else Job.REVIEW,run.next(fresh).job)
      assertFalse(run.draft.learnChoice)
    }
  }
  @Test fun recheckTheRememberedIdentityBeforeEndingDiscovery(){
    val current=ContactSurvey(apps)
    current.add(collect(a,listOf(first),remembered=0))
    assertNull(current.pending)
    assertEquals(a,current.automatic?.app)
    for(stale in listOf(collect(a,emptyList(),remembered=-1),collect(a,listOf(first),remembered=-1),
                        collect(a,listOf(first),unclear=true,remembered=0))){
      val other=ContactSurvey(apps)
      other.add(stale)
      assertEquals(b,other.pending)
      other.add(collect(b,listOf(first),remembered=-1))
      assertNull(other.automatic)
    }
  }
  @Test fun returningToAnAppCanReuseOnlyItsObservedAlias(){
    val survey=ContactSurvey(apps)
    val draft=MessageRequest("吴夏","明天见",channel=a,surface="background",searchApps=apps)
    val run=ContactTransfer(draft){""}
    val box=Page(5,searchText="",field=Source(12))
    assertEquals(Job.QUERY,run.next(box).job)
    val empty=box.copy(searchText="吴夏")
    run.assessed(empty,ContactReasoning.Answer("search",value="编辑组"))
    assertEquals("编辑组",run.next(empty).text)
    val rows=box.copy(searchText="编辑组",contacts=listOf(first))
    run.assessed(rows,ContactReasoning.Answer("choices",listOf(0)))
    assertEquals(Job.REVIEW,run.next(rows).job)
    survey.add(run)
    val row=survey.options.single()
    val fresh=ContactTransfer(draft){""}
    assertFalse(survey.resume(fresh,row))
    survey.add(collect(b,emptyList()))
    assertFalse(survey.resume(fresh,row.copy(term="无关词")))
    assertFalse(survey.resume(ContactTransfer(draft.copy(channel=b)){""},row))
    assertTrue(survey.resume(fresh,row))
    assertEquals(Command(Job.QUERY,text="编辑组"),fresh.next(box))
    assertFalse(survey.resume(fresh,row))
    assertFalse(survey.rebind(fresh,row,true))
    fresh.assessed(rows,ContactReasoning.Answer("choices",listOf(0)))
    assertEquals(Job.REVIEW,fresh.next(rows).job)
    assertTrue(survey.rebind(fresh,row,true))
    assertFalse(fresh.sent)
  }
  @Test fun aSurveyCannotEnterChatBeforeTheLastChannel(){
    val survey=ContactSurvey(apps)
    val run=collect(a,listOf(first))
    survey.add(run)
    assertFalse(run.select(0))
    assertNull(survey.automatic)
    val row=survey.options.single()
    assertFalse(survey.rebind(run,row,true))
    survey.add(collect(b,emptyList()))
    assertEquals(row,survey.automatic)
    assertFalse(survey.rebind(collect(b,listOf(first)),row,true))
    assertFalse(survey.rebind(collect(a,listOf(first.copy(description="商会"))),row,true))
    assertFalse(survey.rebind(collect(a,listOf(first,first.copy(source=Source(5)))),row,true))
    val fresh=collect(a,listOf(first.copy(top=90,source=Source(42))))
    assertTrue(survey.rebind(fresh,row,false))
    assertFalse(fresh.surveying)
    assertFalse(survey.rebind(fresh,row,false))
  }
  @Test fun collisionsAndPartialReadsRequireAPick(){
    for(alternate in listOf(collect(b,listOf(first)),collect(b,emptyList(),true),
      collect(b,emptyList(),feedback=SearchFeedback.UNKNOWN),
      collect(b,listOf(first,first.copy(source=Source("duplicate")))))){
      val survey=ContactSurvey(apps)
      val run=collect(a,listOf(first))
      survey.add(run)
      survey.add(alternate)
      assertNull(survey.automatic)
      val row=survey.options.first()
      assertFalse(survey.rebind(run,row,false))
      assertTrue(survey.rebind(run,row,true))
    }
    val strict=ContactSurvey(apps)
    strict.add(collect(a,listOf(first),check=MessageCheck()))
    strict.add(collect(b,emptyList()))
    assertNull(strict.automatic)
    assertNull(collect(a,listOf(first),true).automatic)
  }
  @Test fun reviewsBindNameWithRemarkAndChannelAcrossReordering(){
    val shadow=first.copy(description="校友",top=90,source=Source(8))
    val survey=ContactSurvey(apps)
    survey.add(collect(a,listOf(first,shadow)))
    survey.add(collect(b,listOf(shadow)))
    assertEquals(3,survey.options.size)
    assertEquals(3,survey.options.map{it.display(false)}.distinct().size)
    val fresh=collect(a,listOf(shadow,first))
    assertTrue(survey.rebind(fresh,survey.options.first(),true))
    val current=Page(5,searchText="吴夏",contacts=listOf(shadow,first),field=Source(12))
    assertEquals(Command(Job.CONTACT,1),fresh.next(current))
  }
  @Test fun aNewNameOnTheCombinedPickerStartsInTheCurrentOwnedField(){
    val survey=ContactSurvey(apps)
    val initial=collect(a,listOf(first))
    val active=collect(b,listOf(first))
    survey.add(initial)
    assertNull(survey.revise(initial,"午夏"))
    survey.add(active)
    assertNull(survey.automatic)
    assertNull(survey.narrow("吴夏"))
    assertEquals(a,survey.narrow(a.label))
    assertNull(survey.revise(active,"吴夏"))
    assertNull(survey.revise(active,"编辑组"))
    assertNull(survey.revise(active,"QQ"))
    assertNull(survey.revise(active,"备注叫午夏还是吴夏"))
    val revised=checkNotNull(survey.revise(active,"备注叫午夏"))
    assertEquals(listOf(b,a),revised.draft.searchApps)
    assertEquals(active.draft.content,revised.draft.content)
    assertTrue(revised.surveying)
    assertTrue(revised.updatedByUser)
    assertNotNull(revised.draft.check)
    assertNull(revised.previous)
    assertTrue(revised.candidates.isEmpty())
    val own=Page(5,searchText="吴夏",field=Source(12))
    assertEquals(Command(Job.QUERY,text="午夏"),revised.next(own))
    val updated=own.copy(searchText="午夏",contacts=listOf(first.copy(name="午夏")))
    repeat(2){assertEquals(Job.WAIT,revised.next(updated).job)}
    assertEquals(Job.REVIEW,revised.next(updated).job)
    assertFalse(revised.select(0))
    val next=ContactSurvey(revised.draft.searchApps)
    next.add(revised)
    assertEquals(a,next.pending)
    assertEquals("午夏",next.options.single().person.name)
    val other=ContactTransfer(revised.draft.copy(channel=a)){""}
    other.requireUpdatedChoice()
    assertEquals(Job.QUERY,other.next(own.copy(searchText="")).job)
    repeat(3){assertEquals(Job.WAIT,other.next(updated.copy(contacts=emptyList(),searchFeedback=SearchFeedback.EMPTY)).job)}
    assertEquals(Job.REVIEW,other.next(updated.copy(contacts=emptyList(),searchFeedback=SearchFeedback.EMPTY)).job)
    next.add(other)
    assertNull(next.automatic)
    assertFalse(revised.sent)
    assertFalse(other.sent)
    val changed=checkNotNull(survey.revise(active,"午夏"))
    assertEquals(Job.STOP,changed.next(own.copy(field=Source(23))).job)
  }
  @Test fun aMissingTreeCannotEraseAPreviousMatchOrAuthorizeIt(){
    val survey=ContactSurvey(apps)
    val firstApp=collect(a,listOf(first))
    val second=ContactTransfer(firstApp.draft.copy(channel=b)){""}
    assertFalse(survey.missing(second,DisplayArrival.Gap.EMPTY))
    survey.add(firstApp)
    assertTrue(survey.missing(second,DisplayArrival.Gap.EMPTY))
    assertEquals(Job.QUERY,second.next(Page(5,searchText="",field=Source("box"))).job)
    assertTrue(survey.missing(second,DisplayArrival.Gap.UNREADABLE,5))
    assertFalse(survey.missing(second,DisplayArrival.Gap.UNREADABLE,7))
    for(gap in listOf(DisplayArrival.Gap.COVERED,DisplayArrival.Gap.NO_GROUP,DisplayArrival.Gap.QUERY_FAILED))
      assertFalse(survey.missing(second,gap))
    assertEquals(Job.STOP,second.stop("empty").job)
    survey.add(second)
    assertNull(survey.pending)
    assertNull(survey.automatic)
    assertEquals(listOf(b),survey.incomplete)
    val row=survey.options.single()
    assertEquals(a,row.app)
    assertFalse(survey.rebind(firstApp,row,false))
    assertFalse(survey.missing(firstApp,DisplayArrival.Gap.EMPTY))
    assertTrue(survey.rebind(firstApp,row,true))
    assertFalse(firstApp.sent)
    assertFalse(second.sent)
  }
}
