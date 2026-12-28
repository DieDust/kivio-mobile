package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.junit.Assert.*
import org.junit.Test

class MessageLookupTest {
  @Test fun quotedFollowUpUsesTheWholeOriginalAndStillRequiresReviewAfterARewrite(){
    val words="我晚十分钟到"
    for(raw in listOf("给小林发「$words」","给小林发“$words”。","给小林发送：\"$words\"")){
      for(guess in listOf("我晚三十分钟到","十分钟","我晚十分钟到")){
        val result=MessageBinding.resolve(MessageRequest("小林",guess,channel=MessageChannel.QQ),
          raw,"帮我给我的 QQ 好友发个消息",continued=true)
        assertEquals(words,result.draft?.content)
        assertTrue(result.review)
      }
    }
    val guess=MessageRequest("小林","润色后的草稿",channel=MessageChannel.QQ)
    val rewrite=MessageBinding.resolve(guess,"请用 QQ 帮我润色后给小林发「我晚十分钟到」")
    assertEquals(guess.content,rewrite.draft?.content)
    assertTrue(rewrite.review)
    assertNull(MessageBinding.resolve(guess,"给小林发「请看 QQ」").draft)
    val direct=MessageBinding.resolve(guess,"用 QQ 给小林发「请看微信，十分钟就到。」")
    assertEquals("请看微信，十分钟就到。",direct.draft?.content)
    assertTrue(direct.review)
  }

  @Test fun aFullLiteralNameAndRemarkMustIdentifyOneStableRow(){
    val message=MessageRequest("乔雨","明天见",detail="策划组",channel=MessageChannel.QQ)
    val a=Contact("乔雨","美术组",10,Source(1))
    val b=Contact("乔雨","策划组",30,Source(2))
    val page=Page(3,searchText=message.recipient,contacts=listOf(a,b),field=Source(3))
    val run=session(message)
    assertEquals(Command(Job.CONTACT,1),run.search(page))
    assertFalse(run.sent)
    for(other in listOf(a.copy(description=""),a.copy(description=b.description),
      a.copy(name="乔雨同学"),a.copy(source=b.source),a.copy(name="乔宇"),a.copy(source=null))){
      assertEquals(Job.REVIEW,session(message).search(page.copy(contacts=listOf(other,b))).job)
    }
    assertEquals(Job.REVIEW,session(message.copy(detail="策划")).search(page).job)
    assertEquals(Job.REVIEW,session(message.copy(detail="")).search(page).job)
    assertEquals(Job.REVIEW,session(message.copy(check=MessageCheck())).search(page).job)
    assertEquals(Job.REVIEW,session(message).apply{previous={-1}}.search(page).job)
  }
  @Test fun aSpokenLabelRanksRealPeopleWithoutApprovingOne(){
    val parsed=GoalPlan.decode("""{"tool":"message","target":"QQ","objective":"阿岚","contactDetail":"登山队","value":"一起走吧"}""")
    val proposed=MessageRequest.decode(parsed)!!
    val bound=MessageBinding.resolve(proposed,"QQ 给登山队的阿岚发「一起走吧」")
    assertFalse(bound.review)
    val request=MessageRequest.decode(GoalPlan.decode(bound.draft!!.plan().encode()))!!
    assertEquals("登山队",request.detail)
    val first=Contact("阿岚","编辑部")
    val second=Contact("阿岚","登山队")
    val results=Page(3,searchText="阿岚",contacts=listOf(first,second))
    val run=session(request)
    assertEquals(Job.REVIEW,run.search(results).job)
    assertEquals(listOf(second,first),run.candidates)
    assertTrue(run.select(0))
    assertEquals(Command(Job.CONTACT,1),run.next(results))
    assertEquals(Job.REVIEW,session(request).search(results.copy(contacts=listOf(first))).job)
    assertEquals(Job.CONTACT,session(request).search(results.copy(contacts=listOf(second))).job)
  }
  @Test fun aQualifierMustComeFromTheRequestAndNotTheBody(){
    val d=MessageRequest("岚","问一下项目组",detail="项目组",channel=MessageChannel.QQ)
    for(proposed in listOf(d,d.copy(detail="研究所"))){
      val bound=MessageBinding.resolve(proposed,"用QQ给岚发「问一下项目组」")
      assertTrue(bound.review)
      assertEquals("",bound.draft!!.detail)
    }
    val extra=d.copy(detail="夜班")
    val bound=MessageBinding.resolve(extra,"QQ","给夜班的岚发「问一下项目组」",continued=true)
    assertEquals("夜班",bound.draft!!.detail)
    assertFalse(bound.review)
  }
  private val request="帮我打开QQ给芝萌发一个你好，然后告诉她是用Kivi发的。"
  private val body="你好，是用Kivi发的。"
  private val draft=MessageRequest("芝萌",body,channel=MessageChannel.QQ)
  private val parts=listOf("你好","是用Kivi发的。")
  private val row=Contact("芝萌","设计组",20,Source("contact"))
  private val page=Page(7,searchText="芝萌",contacts=listOf(row),field=Source("search"))
  private fun session(message:MessageRequest)=ContactTransfer(message){"zhimeng"}
  private fun ContactTransfer.search(results:Page=page):Command{
    assertEquals(Job.SEARCH,next(Page(1,searchButton=true)).job)
    assertEquals(Job.QUERY,next(results.copy(searchText="",contacts=emptyList())).job)
    repeat(2){assertEquals(Job.WAIT,next(results).job)}
    return next(results)
  }

  @Test fun separateLiteralPassagesAreGroundedWithoutReaskingBeforeLookup(){
    val plan=GoalPlan.decode("""{"tool":"message","target":"QQ","objective":"芝萌","value":"$body","parts":["你好","是用Kivi发的。"]}""")
    assertEquals(parts,plan.messageParts)
    val bound=MessageBinding.resolve(MessageRequest.decode(plan)!!,request,parts=plan.messageParts)
    assertEquals(body,bound.draft!!.content)
    assertFalse(bound.review)
    assertEquals(Job.CONTACT,session(bound.draft).search().job)
    assertTrue(MessageBinding.resolve(draft,request).review)
  }
  @Test fun choosingTheMissingChannelKeepsOrderedQuotesFromOneRequest(){
    val earlier="给黎音带句话，先说「快到了」，再说「带上水壶」。"
    val spans=listOf("快到了","带上水壶")
    for(channel in MessageChannel.aliases){
      val proposed=MessageRequest("黎音",spans.joinToString("，"),channel=channel)
      fun resolve(text:String,source:String=earlier,live:Boolean=true,words:List<String> = spans)=
        MessageBinding.resolve(proposed.copy(content=words.joinToString("，")),text,source,
          parts=words,continued=live)
      val result=resolve(channel.label)
      assertEquals(proposed,result.draft)
      assertFalse(result.review)
      assertTrue(resolve(channel.label,live=false).review)
      assertTrue(resolve(channel.label,words=spans.reversed()).review)
      assertTrue(resolve(channel.label,words=listOf("快到了","带上保温杯")).review)
      assertTrue(resolve(channel.label+"，等一下").review)
      assertTrue(resolve(channel.label,earlier.replace("，再说","，\n再说")).review)
      assertTrue(resolve(channel.label,earlier+"\n先不要发").review)
      assertTrue(resolve(channel.label,MessageChannel.aliases.first{it!=channel}.label+earlier).review)
    }
  }

  @Test fun aMissingAppPreservesTheDraftForLocalDiscoveryButCannotBecomeAStoredCommand(){
    val raw="""{"tool":"message","objective":"小川","value":"在车站见"}"""
    var attempts=0
    val plan=GoalPlan.decide("main","main",{false}){_,_->attempts++;raw}
    assertEquals(1,attempts)
    assertEquals("message",plan.steps.single().tool)
    assertEquals("",plan.steps.single().target)
    assertTrue(plan.appOptions.isEmpty())
    assertNull(MessageRequest.decode(plan))
    assertTrue(runCatching{GoalPlan.decode(raw)}.isFailure)
    assertTrue(runCatching{GoalPlan.decide("main","main",{false}){_,_->raw.replace("小川","")}}.isFailure)
  }
  @Test fun substitutionsAndUnrelatedPassagesRequireReview(){
    for(edited in listOf(listOf("你好","是用Kivio发的。"),parts.reversed(),listOf("你好","vi发的。"),
      listOf("你好","是用Kivi"),listOf("芝萌","是用Kivi发的。"),listOf("你好","你好"))){
      val proposed=draft.copy(content=edited.joinToString("，"))
      assertTrue(MessageBinding.resolve(proposed,request,parts=edited).review)
    }
    assertTrue(MessageBinding.resolve(draft.copy(content="你好，改了内容"),request,parts=parts).review)
    assertTrue(MessageBinding.resolve(draft,request.replace("，然后","然后"),parts=parts).review)
  }
  @Test fun aStrictOrEditedMessageSearchesFirstAndOnlyNeedsOneFreshDecision(){
    for(check in listOf(MessageCheck(),MessageCheck(edited=true))){
      val run=session(draft.copy(check=check))
      assertEquals(Job.REVIEW,run.search().job)
      assertEquals(listOf(row),run.candidates)
      assertFalse(run.sent)
      assertTrue(run.select(0))
      assertFalse(run.select(0))
      assertEquals(Job.CONTACT,run.next(page).job)
      val conversation=Page(8,title=row.name,editor="")
      assertEquals(Job.WAIT,run.next(conversation).job)
      assertEquals(Command(Job.WRITE,text=body),run.next(conversation))
    }
  }
  @Test fun spellingIsCheckedAfterSearchingAndCannotApproveAStaleRow(){
    val check=MessageCheck(true,MessageBinding.Spelling("Kivi","Kiwi","你好，是用Kiwi发的。"))
    val run=session(draft.copy(check=check))
    assertFalse(run.spell(0,null))
    assertEquals(Job.REVIEW,run.search().job)
    assertEquals(row,run.spellingFor)
    assertTrue(run.spell(0,null))
    assertFalse(run.spell(1,null))
    assertEquals(Job.WAIT,run.next(page.copy(contacts=listOf(row.copy(description="另一位")))).job)
    assertNull(run.spellingFor)
    assertEquals(body,run.draft.content)
    assertFalse(run.sent)
  }
  @Test fun pickingAContactDoesNotAlsoPickASpelling(){
    val check=MessageCheck(true,MessageBinding.Spelling("Kivi","Kiwi","你好，是用Kiwi发的。"))
    val run=session(draft.copy(check=check))
    val rows=page.copy(contacts=listOf(row,row.copy(description="同学",source=Source("other"))))
    assertEquals(Job.REVIEW,run.search(rows).job)
    assertNull(run.spellingFor)
    assertTrue(run.select(1))
    assertEquals(Job.REVIEW,run.next(rows).job)
    assertFalse(run.select(0))
    assertEquals("同学",run.spellingFor?.description)
    assertTrue(run.spell(0,null))
    assertEquals(Command(Job.CONTACT,1),run.next(rows))
    assertEquals(check.spelling!!.alternate,run.draft.content)
  }
  @Test fun anUntrustedPlanCannotCarryTheLocalCheckOrReplaceARequiredCheck(){
    val live=draft.copy(surface="visible",check=MessageCheck())
    val stored=live.plan()
    assertEquals(live,MessageRequest.decode(stored))
    assertFalse(stored.encode().contains("contactCheck"))
    val untrusted=GoalPlan.decode(stored.encode())
    assertNull(untrusted.contactCheck)
    val ticket=SetupTicket("nonce","READY",0L,"p","p","p","","always",listOf(live.packageId),contactCheck=true)
    assertTrue(ticket.permitsLookup(live))
    assertFalse(ticket.permitsLookup(MessageRequest.decode(untrusted)!!))
    assertFalse(ticket.copy(contactCheck=false).permitsLookup(live.copy(check=null)))
    assertFalse(ticket.permitsLookup(live.copy(channel=MessageChannel.WECHAT)))
  }
  @Test fun fillingTheFinalSlotRequiresAnUnbrokenContinuation(){
    val req="给芝萌发「你好」。"
    val msg=draft.copy(content="你好")
    assertFalse(MessageBinding.resolve(msg,"QQ",req,continued=true).review)
    assertTrue(MessageBinding.resolve(msg,"QQ",req).review)
    assertTrue(MessageBinding.resolve(msg,"QQ","微信给芝萌发「你好」。",continued=true).review)
    assertFalse(MessageBinding.resolve(msg,"你好","用QQ发消息\n芝萌",continued=true).review)
    assertNull(MessageBinding.resolve(msg,"微信",req,continued=true).draft)
    assertTrue(MessageBinding.resolve(msg,req).missingApp)
  }
  @Test fun changingDisplaysIsOnlyOfferedBeforeAnySearchAndNeverForUncertainDispatch(){
    val run=session(draft.copy(surface="background"))
    assertTrue(run.beforeLookup())
    assertEquals(Job.SEARCH,run.next(Page(1,searchButton=true)).job)
    assertFalse(run.beforeLookup())
    assertFalse(session(draft.copy(surface="visible")).beforeLookup())
    val state=DisplayArrival()
    for(reason in listOf(DisplayTasks.DENIED,DisplayTasks.COMMAND_TIMEOUT,DisplayTasks.NO_ACK,
      DisplayTasks.TRANSPORT,DisplayTasks.OK,DisplayTasks.CONFIRMED,DisplayTasks.STALE)){
      assertFalse(state.mayOfferMain(reason))
    }
    assertTrue(state.mayOfferMain(DisplayTasks.ACTIVE))
    assertTrue(state.mayOfferMain(DisplayTasks.BLOCKED))
  }
}
