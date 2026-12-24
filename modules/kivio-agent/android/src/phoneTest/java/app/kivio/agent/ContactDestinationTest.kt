package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.junit.Assert.*
import org.junit.Test

/** No device, provider, dispatcher or transport. Every command stays in memory. */
class ContactDestinationTest {
  private val target="松石"
  private val name="A₃松石"
  private val body="QA67"
  private val channel=MessageChannel("Synthetic QA","app.kivio.qa67.synthetic")
  private val start=Page(17,searchText="",field=Source("search"))
  private val results=start.copy(searchText=target)
  private val chat=Page(20,title=name,editor="",field=Source("compose"),backToList=true)
  private val filled=chat.copy(editor=body,send=true,submit=Source("send"))

  // A JVM android.jar cannot capture a second Bitmap. Simulate only the
  // identical-frame recheck that plan() performs on the device. Never set a
  // transfer's selected contact, phase, approval or send capability here.
  private fun rechecked(reader:ContactResultReader){
    ContactResultReader::class.java.getDeclaredField("pending").apply {
      isAccessible=true
      setBoolean(reader,false)
    }
  }

  private fun located():Pair<ContactTransfer,Contact>{
    val run=ContactTransfer(MessageRequest(target,body,channel=channel,surface="background")){it}
    assertEquals(Command(Job.QUERY,text=target),run.next(start))
    assertEquals(Job.WAIT,run.next(results).job)
    val area=ContactSection.Label("",0,240,1344,1614)
    val reading=ScreenReading(area.width,area.height,listOf(
      ScreenLine("最常使用",50,272,256,324),
      ScreenLine(name,229,390,405,452),
      ScreenLine("联系人",230,481,364,529),
      ScreenLine("群聊",47,594,154,642)
    ))
    val answer=ContactLocator(area,reading,emptyList()).decode(
      """{"type":"choose","nameLine":2,"typeLine":3}""",false)
    assertEquals("choose",answer.type)
    val pair=requireNotNull(answer.pair)
    val stamp=ContactResultFrame.Stamp(results,area,emptyList(),emptyList(),List(32){7.toByte()})
    val row=Contact(pair.name.text,"",pair.name.top,Source(ContactArea.Binding(pair,stamp)),true)
    val reader=run.resultReader
    reader.accept(ContactResultReader.Evidence(stamp,emptyList(),reading,areas=listOf(pair),
      answer=answer.type,proposed=pair))
    assertFalse(reader.proposed(row))
    rechecked(reader)
    assertTrue(reader.proposed(row))
    return run to row
  }

  private fun opened():ContactTransfer{
    val (run,row)=located()
    val command=run.next(results.copy(contacts=listOf(row)))
    assertEquals(Job.CONTACT,command.job)
    assertEquals(row.source,command.contactSource)
    assertEquals(row,run.selectedRow)
    assertNull(run.userPick)
    assertFalse(run.sent)
    assertFalse(run.confirmDestination(0,null))
    return run
  }

  private fun awaiting(page:Page=chat):ContactTransfer{
    val run=opened()
    assertEquals(Job.WAIT,run.next(page).job)
    assertEquals(Job.REVIEW,run.next(page).job)
    assertEquals(page.title,run.confirmingTitle)
    assertTrue(run.reviewing)
    assertFalse(run.sent)
    return run
  }

  private fun writing():ContactTransfer{
    val run=awaiting()
    assertTrue(run.confirmDestination(0,null))
    assertFalse(run.confirmDestination(0,null))
    assertEquals(Command(Job.WRITE,text=body),run.next(chat))
    assertFalse(run.sent)
    assertNull(run.confirmingTitle)
    return run
  }

  @Test fun mismatchedAccessibleResultDoesNotVetoAnotherDrawnRow(){
    val run=ContactTransfer(MessageRequest(target,body,channel=channel)){it}
    val other=results.copy(contacts=listOf(Contact("竹影",source=Source(1))))
    assertEquals(Job.QUERY,run.next(start).job)
    assertFalse(run.inspectResults(other))
    assertEquals(Job.WAIT,run.next(other).job)
    assertTrue(run.inspectResults(other))
    assertEquals(ContactResultRecovery.Step.OCR,run.resultRecovery.next(other,run.inspectResults(other),9L,true,true))
    assertFalse(run.inspectResults(other.copy(contacts=listOf(Contact(target,source=Source(2))))))
    assertFalse(run.inspectResults(other.copy(contacts=listOf(Contact(target,visual=true)))))
    assertFalse(run.inspectResults(other.copy(searchFeedback=SearchFeedback.EMPTY)))
  }

  @Test fun aBriefEmptyWindowCanBeWaitedOutOnlyBeforeReview(){
    val opened=opened()
    assertTrue(opened.awaitingNavigation)
    assertEquals(Job.WAIT,opened.next(chat).job)
    assertEquals(Job.REVIEW,opened.next(chat).job)
    assertFalse(opened.awaitingNavigation)
    assertFalse(writing().awaitingNavigation)
    assertFalse(submitted().awaitingNavigation)
  }

  @Test fun localContactReadNeverUpgradesToSharingWithoutTheRightGrant(){
    for(grant in listOf("once","device","text","image")){
      assertTrue(ContactForeground.localRead(34,true,grant))
      assertFalse(ContactForeground.localRead(33,true,grant))
      assertFalse(ContactForeground.localRead(36,false,grant))
      assertEquals(grant=="text" || grant=="image",ContactForeground.shareText(grant))
    }
    assertFalse(ContactForeground.localRead(36,true,""))
    assertFalse(ContactForeground.localRead(36,true,"unknown"))
  }

  private fun submitted():ContactTransfer{
    val run=writing()
    assertEquals(Job.WAIT,run.next(filled).job)
    assertEquals(Job.SEND,run.next(filled).job)
    assertTrue(run.sent)
    assertFalse(run.confirmDestination(0,null))
    return run
  }

  @Test fun aProposalCannotFollowAnotherRowOrObservation(){
    val (run,row)=located()
    val binding=requireNotNull(row.source?.area())
    val changed=binding.stamp.copy(fingerprint=List(32){8.toByte()})
    for(other in listOf(row.copy(name="A₃松时"),row.copy(visual=false),
        row.copy(source=Source("other")),row.copy(source=Source(binding.copy(stamp=changed))))){
      assertFalse(run.resultReader.proposed(other))
    }
    val rival=row.copy(name="B松石",source=Source("rival"))
    assertEquals(Job.REVIEW,run.next(results.copy(contacts=listOf(row,rival))).job)
    assertNull(run.selectedRow)
    assertFalse(run.confirmDestination(0,null))
    assertFalse(run.sent)
  }

  @Test fun aModelVoteCanOnlyNavigateEvenWhenTheVisibleTitleIsExact(){
    for(page in listOf(chat,chat.copy(title="B松石"),chat.copy(imageTitle=true))){
      val run=awaiting(page)
      assertFalse(run.confirmDestination(7,null))
      assertFalse(run.select(0))
      repeat(12){
        run.assessed(page,ContactReasoning.Answer("same"))
        assertEquals(Job.REVIEW,run.next(page).job)
        assertEquals(page.title,run.confirmingTitle)
        assertFalse(run.sent)
      }
    }
  }

  @Test fun anIncorrectModelVoteCannotOverrideMissingConflictingOrWrongTitles(){
    for(page in listOf(chat.copy(title="A₃松时"),chat.copy(title="A₃松石 (32人)"),
        chat.copy(title=null),chat.copy(title=null,headerLines=listOf(ScreenLine(name,10,10,80,50))),
        chat.copy(headerIssue=ChatHeader.Issue.CONFLICT))){
      val run=opened()
      repeat(9){
        run.assessed(page,ContactReasoning.Answer("same"))
        assertTrue(run.next(page).job in setOf(Job.WAIT,Job.REVIEW,Job.STOP))
        assertNull(run.confirmingTitle)
        assertFalse(run.confirmDestination(0,null))
        assertFalse(run.sent)
      }
    }
  }

  @Test fun aPreexistingDraftIncludingTheRequestedBodyIsNeverOverwrittenOrSent(){
    for(text in listOf(body,"未发草稿"," ")){
      val run=opened()
      assertEquals(Job.STOP,run.next(filled.copy(editor=text)).job)
      assertFalse(run.confirmDestination(0,null))
      assertEquals(Job.STOP,run.next(chat).job)
      assertFalse(run.sent)
    }
  }

  @Test fun noApprovalForAnUnboundComposerOrFailedChat(){
    for(page in listOf(chat.copy(field=null),chat.copy(failed=true),chat.copy(openChat=true))){
      val run=opened()
      repeat(3){
        assertTrue(run.next(page).job in setOf(Job.WAIT,Job.STOP))
        assertNull(run.confirmingTitle)
        assertFalse(run.confirmDestination(0,null))
        assertFalse(run.sent)
      }
    }
  }

  @Test fun cancellationBeforeOrAfterApprovalRevokesAllCommands(){
    for(approved in listOf(false,true)){
      val run=awaiting()
      if(approved)assertTrue(run.confirmDestination(0,null))
      assertEquals(Job.STOP,run.stop("取消").job)
      assertFalse(run.confirmDestination(0,null))
      for(page in listOf(chat,filled,filled))assertEquals(Job.STOP,run.next(page).job)
      assertFalse(run.sent)
    }
    val run=writing()
    assertEquals(Job.STOP,run.stop("取消").job)
    repeat(3){assertEquals(Job.STOP,run.next(filled).job)}
    assertFalse(run.sent)
  }

  @Test fun reselectingOrCorrectingDoesNotAuthorizeTheOldChat(){
    for(correction in listOf(null,"松时")){
      val run=awaiting()
      assertTrue(run.confirmDestination(1,correction))
      assertFalse(run.confirmDestination(0,null))
      assertEquals(Job.RETURN,run.next(chat).job)
      assertNull(run.selectedRow)
      assertEquals(Command(Job.QUERY,text=correction?:target),run.next(start))
      assertFalse(run.sent)
    }
  }

  @Test fun correctionFromOpenedChatOnlyReplacesItsOwnRestoredSearchField(){
    for(restored in listOf(results,results.copy(window=23),results.copy(field=Source("foreign")),results.copy(searchText="外部输入"))){
      val run=awaiting()
      assertFalse(run.confirmDestination(0,"备注叫新叶还是旧叶"))
      assertTrue(run.confirmDestination(ReviewSpec.SUPPLEMENT,"备注叫新叶"))
      assertFalse(run.confirmDestination(0,null))
      assertEquals(Job.RETURN,run.next(chat).job)
      assertEquals("新叶",run.draft.recipient)
      assertEquals(body,run.draft.content)
      assertNull(run.selectedRow)
      assertNull(run.confirmingTitle)
      val next=run.next(restored)
      if(restored==results)assertEquals(Command(Job.QUERY,text="新叶"),next) else assertEquals(Job.STOP,next.job)
      assertFalse(run.sent)
    }
  }

  @Test fun anotherWindowFieldTitleOrDraftInvalidatesPendingAndGrantedApproval(){
    for(approved in listOf(false,true))for(change in listOf(chat.copy(window=21),
        chat.copy(field=Source("second")),chat.copy(title="A₃松时"),chat.copy(title="B松石"),
        chat.copy(editor="未发草稿"),chat.copy(headerIssue=ChatHeader.Issue.CONFLICT))){
      val run=awaiting()
      if(approved)assertTrue(run.confirmDestination(0,null))
      assertEquals(Job.STOP,run.next(change).job)
      assertFalse(run.confirmDestination(0,null))
      assertEquals(Job.STOP,run.next(chat).job)
      assertFalse(run.sent)
    }
  }

  private fun cannotSend(change:Page){
    val run=writing()
    repeat(3){
      val job=run.next(change).job
      assertTrue("Unexpected $job for $change",job in setOf(Job.WAIT,Job.STOP))
      assertFalse(run.sent)
    }
  }

  @Test fun aChangedComposerOrBodyAfterWritingCannotTriggerSend(){
    for(change in listOf(filled.copy(window=21),filled.copy(field=Source("second")),
        filled.copy(title="A₃松时"),filled.copy(editor="编辑中"),filled.copy(outgoing=1)))cannotSend(change)
  }

  @Test fun aFailureMarkerAfterWritingCannotTriggerSend()=cannotSend(filled.copy(failed=true))

  @Test fun aConflictingTitleAfterWritingCannotTriggerSend()=
    cannotSend(filled.copy(headerIssue=ChatHeader.Issue.CONFLICT))

  @Test fun aConflictingTitleCannotVerifyAReceipt(){
    val run=submitted()
    val receipt=chat.copy(outgoing=1,headerIssue=ChatHeader.Issue.CONFLICT)
    repeat(12){
      val job=run.next(receipt).job
      assertTrue("Unexpected $job on a conflicting receipt",job in setOf(Job.WAIT,Job.STOP))
    }
  }

  @Test fun oneApprovalAllowsOneWriteAndOneSendAndNeedsAStableReceipt(){
    val run=submitted()
    assertEquals(Job.WAIT,run.next(filled).job)
    val receipt=chat.copy(outgoing=1)
    assertEquals(Job.WAIT,run.next(receipt).job)
    assertEquals(Job.DONE,run.next(receipt).job)
    assertNull(run.verifiedContact)
    for(page in listOf(receipt,chat,filled))assertEquals(Job.STOP,run.next(page).job)
  }

  @Test fun aMissingImageTitleMayDelayObservationButCannotRepeatCommands(){
    val visible=chat.copy(imageTitle=true)
    val run=awaiting(visible)
    assertTrue(run.confirmDestination(0,null))
    assertEquals(Command(Job.WRITE,text=body),run.next(visible))
    repeat(2){assertEquals(Job.WAIT,run.next(filled.copy(title=null)).job)}
    val updated=filled.copy(imageTitle=true)
    assertEquals(Job.WAIT,run.next(updated).job)
    assertEquals(Job.SEND,run.next(updated).job)
    val receipt=visible.copy(outgoing=1)
    repeat(2){assertEquals(Job.WAIT,run.next(chat.copy(title=null,outgoing=1)).job)}
    assertEquals(Job.WAIT,run.next(receipt).job)
    assertEquals(Job.DONE,run.next(receipt).job)
    assertEquals(Job.STOP,run.next(receipt).job)
  }

  @Test fun noReceiptOrFailedReceiptNeverRepeatsSendOrClaimsSuccess(){
    for(page in listOf(chat,filled,chat.copy(outgoing=1,failed=true),
        chat.copy(title="A₃松时",outgoing=1),chat.copy(window=21,outgoing=1))){
      val run=submitted()
      repeat(12){assertTrue(run.next(page).job in setOf(Job.WAIT,Job.STOP))}
      assertEquals(Job.STOP,run.next(chat.copy(outgoing=1)).job)
      assertNull(run.verifiedContact)
    }
  }
}
