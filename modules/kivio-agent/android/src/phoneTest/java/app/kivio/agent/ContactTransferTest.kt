package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ContactTransferTest {
  private val request=MessageRequest("芝萌","你好",channel=MessageChannel.QQ)
  private val search=Page(4,searchText="芝萌",contacts=listOf(Contact("芝萌","备注 1",40)))
  private val chat=Page(7,title="芝萌",editor="")
  private val ready=chat.copy(editor="你好",send=true)
  private fun session()=ContactTransfer(request){if(it in setOf("芝萌","之萌"))"zhimeng" else it}
  private fun ContactTransfer.find(page:Page=search):Command{
    assertEquals(Job.SEARCH,next(Page(1,searchButton=true)).job)
    assertEquals(Command(Job.QUERY,text=request.recipient),next(Page(4,searchText="")).copy())
    repeat(2){assertEquals(Job.WAIT,next(page).job)}
    return next(page)
  }
  @Test fun aSubtitleOnATallPhoneDoesNotHideOrOverrideAnAccessibleHeading(){
    fun title(vararg values:String)=ChatHeader.read(values.mapIndexed{i,v->
      ChatHeader.Line(v.removePrefix("#"),i*30,i*30+30,v.startsWith("#"))
    },1000,null)
    assertEquals("芝萌",title("#芝萌","设备在线"))
    assertEquals("其他人",title("#其他人","芝萌"))
    assertNull(title("#芝萌","#其他人"))
    assertNull(title("芝萌","其他人"))
    assertEquals("芝萌",title("芝萌"))
  }
  @Test fun lateBarEditorAndSendAreReadOnlyWaits(){
    val run=session()
    assertEquals(Job.CONTACT,run.find().job)
    repeat(12){assertEquals(Job.WAIT,run.next(Page(5)).job)}
    repeat(3){assertEquals(Job.WAIT,run.next(chat.copy(editor=null)).job)}
    assertEquals(Job.WAIT,run.next(chat).job)
    assertEquals(Job.WRITE,run.next(chat).job)
    repeat(13){assertEquals(Job.WAIT,run.next(ready.copy(send=false)).job)}
    for(button in listOf("a","b","c"))assertEquals(Job.WAIT,run.next(ready.copy(submit=Source(button))).job)
    assertEquals(Job.SEND,run.next(ready.copy(submit=Source("c"))).job)
    assertEquals(Job.STOP,run.next(ready.copy(title=null)).job)
  }
  @Test fun aProfileMayRestoreAnOldThreadButOnlyTheChosenStableChatCanBeWritten(){
    val run=session()
    assertEquals(Job.CONTACT,run.find().job)
    assertEquals(Job.CHAT,run.next(chat.copy(editor=null,openChat=true)).job)
    repeat(5){assertEquals(Job.WAIT,run.next(chat.copy(title="旧窗口")).job)}
    assertEquals(Job.WAIT,run.next(chat).job)
    assertEquals(Job.WRITE,run.next(chat).job)
    assertEquals(Job.STOP,run.next(ready.copy(title="旧窗口")).job)
    assertFalse(run.sent)
  }
  @Test fun checkmarksRequireFollowUpEvidence(){
    val trace=RunTrace()
    fun record(job:Job)=ContactDelivery.record(trace,job,request)
    fun states()=trace.snapshot().let{a->List(a.length()){a.getJSONObject(it).getString("state")}}
    record(Job.CONTACT)
    record(Job.CHAT)
    assertEquals(listOf("failed"),states())
    record(Job.WRITE)
    assertEquals(listOf("done","failed"),states())
    record(Job.SEND)
    assertEquals(listOf("done","done","sent"),states())
  }
  @Test fun resumeOldChatRequiresOneLabeledReturnAndSearchEvenIfTheTitleMatches(){
    val old=chat.copy(backToList=true)
    val restored=session()
    assertEquals(Job.WAIT,restored.next(old).job)
    assertEquals(Job.RETURN,restored.next(old).job)
    assertEquals(Job.SEARCH,restored.next(Page(9,searchButton=true)).job)
    val stuck=session()
    val attempts=List(20){stuck.next(old).job}
    assertEquals(1,attempts.count{it==Job.RETURN})
    assertEquals(Job.GUIDE,attempts.last())
    assertTrue(stuck.awaitingEntry)
    assertEquals(Job.SEARCH,stuck.next(Page(9,searchButton=true)).job)
    assertFalse(stuck.sent)
    val noControl=session()
    assertTrue(List(15){noControl.next(chat).job}.all{it==Job.WAIT || it==Job.GUIDE})
    assertTrue(noControl.awaitingEntry)
    assertEquals(Job.STOP,session().next(old.copy(editor="existing draft")).job)
  }
  @Test fun directUniqueLiteralLocallyAndNoReplay(){
    val run=session()
    assertEquals(Job.CONTACT,run.find().job)
    assertEquals(Job.WAIT,run.next(chat).job)
    assertEquals(Command(Job.WRITE,text="你好"),run.next(chat))
    assertEquals(Job.WAIT,run.next(ready).job)
    assertEquals(Job.SEND,run.next(ready).job)
    assertTrue(run.sent)
    assertEquals(Job.WAIT,run.next(ready).job)
    assertEquals(Job.WAIT,run.next(chat.copy(outgoing=1)).job)
    assertEquals(Job.DONE,run.next(chat.copy(outgoing=1)).job)
    assertEquals(Job.STOP,run.next(ready).job)
  }
  @Test fun previousChoiceNeverAuthorizesAnotherMessage(){
    for(value in listOf(0,-1)){
      val run=session()
      run.previous={value}
      assertEquals(Job.REVIEW,run.find().job)
      assertEquals(Job.REVIEW,run.next(search).job)
      assertNull(run.userPick)
      assertTrue(run.select(0))
      assertEquals(Job.CONTACT,run.next(search).job)
      assertEquals(search.contacts.single(),run.userPick)
      assertFalse(run.sent)
    }
  }
  @Test fun homophonesAndDistinctDuplicatesNeedATap(){
    for(options in listOf(listOf(Contact("之萌")),listOf(Contact("芝萌","研发"),Contact("芝萌","行政")))){
      val run=session()
      val page=search.copy(contacts=options)
      assertEquals(Job.REVIEW,run.find(page).job)
      assertEquals(options,run.candidates)
      assertFalse(run.select(-1))
      assertFalse(run.select(options.size))
      assertTrue(run.select(options.lastIndex))
      assertFalse(run.select(0))
      assertEquals(Command(Job.CONTACT,options.lastIndex),run.next(page))
    }
  }
  @Test fun ambiguousUsersAndReorderedRowsAreNeverGuessed(){
    val pair=listOf(Contact("芝萌","甲"),Contact("芝萌","乙"))
    val a=session()
    val same=search.copy(contacts=listOf(pair[0],pair[0].copy(top=420)))
    assertEquals(Job.REVIEW,a.find(same).job)
    assertTrue(a.candidates.isEmpty())
    assertTrue(a.ambiguous)
    assertFalse(a.select(0))
    assertTrue(a.correct("芝萌设计"))
    assertEquals(Command(Job.QUERY,text="芝萌设计"),a.next(same))
    val b=session()
    b.find(search.copy(contacts=pair))
    b.select(1)
    assertEquals(Job.STOP,b.next(search.copy(contacts=pair.reversed())).job)
  }
  @Test fun refineOnlyFromAnActiveReview(){
    val run=session()
    val revised=search.copy(contacts=listOf(Contact("之萌")))
    assertFalse(run.correct("小灿"))
    assertEquals(Job.REVIEW,run.find(revised).job)
    assertTrue(run.correct("小灿"))
    assertEquals(Command(Job.QUERY,text="小灿"),run.next(revised))
    val updated=search.copy(searchText="小灿",contacts=listOf(Contact("小灿")))
    repeat(2){run.next(updated)}
    assertEquals(Job.REVIEW,run.next(updated).job)
    assertFalse(run.sent)
  }
  @Test fun refuseExistingDraftWrongWindowOrDifferentText(){
    for(other in listOf(chat.copy(title="同名群"),chat.copy(editor="旧草稿"))){
      val run=session()
      run.find()
      assertEquals(Job.STOP,run.next(other).job)
      assertFalse(run.sent)
    }
    for(other in listOf(ready.copy(window=9),ready.copy(title="别人"),ready.copy(editor="你好！"),ready.copy(outgoing=1))){
      val run=session()
      run.find()
      repeat(2){run.next(chat)}
      assertEquals(Job.STOP,run.next(other).job)
      assertFalse(run.sent)
    }
  }
  @Test fun noReceiptAndFailureNeverMeanSuccessOrAnotherSend(){
    for(view in listOf(ready,chat,chat.copy(outgoing=1,failed=true),chat.copy(window=3,outgoing=1))){
      val run=session()
      run.find()
      repeat(2){run.next(chat)}
      repeat(2){run.next(ready)}
      repeat(12){assertTrue(run.next(view).job in setOf(Job.WAIT,Job.STOP))}
    }
  }
  @Test fun matchingTitleAndTextCannotValidateAReplacementComposer(){
    val original=chat.copy(field=Source("first"))
    for(afterTap in listOf(false,true)){
      val run=session()
      assertEquals(Job.CONTACT,run.find().job)
      assertEquals(Job.WAIT,run.next(original).job)
      assertEquals(Job.WRITE,run.next(original).job)
      val written=ready.copy(field=Source("first"))
      assertEquals(Job.WAIT,run.next(written).job)
      if(afterTap)assertEquals(Job.SEND,run.next(written).job)
      val replacement=if(afterTap)chat.copy(outgoing=1) else written
      assertEquals(Job.STOP,run.next(replacement.copy(field=Source("other"))).job)
      assertEquals(afterTap,run.sent)
      assertEquals(Job.STOP,run.next(written).job)
    }
  }
  @Test fun editedDraftPreservesTheRequestedDisplayButNeverConfersApproval(){
    val first=GoalPlan.decode("""{"tool":"message","target":"QQ","objective":"芝萌","value":"你好","surface":"background"}""")
    val background=checkNotNull(MessageRequest.decode(first))
    val edit=MessageRequest("芝萌","下午好",learnChoice=true,channel=MessageChannel.QQ)
    assertEquals("background",edit.inherit(background).surface)
    assertEquals("visible",edit.copy(surface="visible").inherit(background).surface)
    assertEquals("",edit.inherit(null).surface)
    assertEquals(background,MessageRequest.decode(GoalPlan.decode(background.plan().encode())))
    assertEquals(edit,MessageRequest.decode(edit.plan()))
    assertEquals("background",background.hint().getString("surface"))
    assertFalse(MessageRequest.approves(first,"确认"))
    assertTrue(runCatching{GoalPlan.decode("""{"tool":"approve_message","surface":"visible"}""")}.isFailure)
    assertTrue(runCatching{GoalPlan.decode(first.encode().replace("background","unsupported"))}.isFailure)
  }

  @Test fun messageSurfaceIsResolvedBeforeTheConfirmationAndRecheckedOnResume(){
    val offer=MessageRoute("READY",offer=true)
    val visible=offer.resolved(request)
    assertTrue(offer.visible)
    assertTrue(offer.offer)
    assertEquals("visible",visible.surface)
    assertEquals("background",MessageRoute().resolved(request).surface)
    assertEquals(DeviceRoute.Entry.VISIBLE,DeviceRoute.entry(visible.surface,"auto",SetupStep.READY))
    assertEquals(DeviceRoute.Entry.BACKGROUND,DeviceRoute.entry("background","visible",SetupStep.GET_SERVICE))
    assertTrue(MessageRoute("CONTROLS").needsControls)
    assertFalse(offer.needsControls)
    assertFalse(MessageRoute().needsControls)
  }

  @Test fun modelMustExtractExactUserWordsNoBatchOrScript(){
    val plan=GoalPlan.decode("""{"tool":"message","target":"QQ","objective":"芝萌","value":"你好"}""")
    assertEquals(request,MessageRequest.decode(plan))
    assertTrue(request.grounded("帮我在QQ给芝萌发一条你好的消息。"))
    assertFalse(request.grounded("帮我在QQ给小刚发一条你好的消息。"))
    assertFalse(request.grounded("帮我在QQ给芝萌发一条消息。"))
    assertFalse(request.grounded("给芝萌发你好。"))
    assertTrue(runCatching{GoalPlan.decode("""[{"tool":"message","target":"QQ","objective":"芝萌","value":"你好"},{"tool":"open","target":"QQ"}]""")}.isFailure)
    assertFalse(MessageRequest.validDraft("芝萌","hello\u202Ehello"))
  }
  @Test fun answersAreBoundToOneUserOneTurnAndOneSelector(){
    val turn=JSONObject()
    val reminder=TurnQuestion(turn,"provider","bot","model",90,"请发","",request)
    assertTrue(reminder.current(turn,"provider","bot","model",90))
    assertFalse(reminder.current(JSONObject(),"provider","bot","model",90))
    assertFalse(reminder.current(turn,"provider","bot","model",90+SetupTicket.TTL))
    assertFalse(reminder.current(turn,"provider","bot","other",90))
    assertFalse(reminder.current(turn,"provider","other","model",90))
    assertFalse(reminder.current(turn,"other","bot","model",90))
    assertNull(reminder.context("another"))
    assertNotNull(reminder.context("model"))
    val yes=GoalPlan.decode("""{"tool":"approve_message"}""")
    val no=GoalPlan.decode("""{"tool":"cancel_message"}""")
    assertTrue(MessageRequest.approves(yes,"确认。"))
    assertFalse(MessageRequest.approves(no,"确认"))
    assertFalse(MessageRequest.approves(yes,"先别确认，等等"))
    assertFalse(MessageRequest.approves(yes,"确认什么？"))
  }
}
