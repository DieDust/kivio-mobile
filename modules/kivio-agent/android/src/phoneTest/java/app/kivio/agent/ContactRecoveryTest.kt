package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.junit.Assert.*
import org.junit.Test

/** Synthetic observations only. No app, contact store, or message transport. */
class ContactRecoveryTest {
  private val draft=MessageRequest("青河","明早九点在北门见。",surface="visible",dictated=true,
    channel=MessageChannel.QQ,detail="旧分组",fromMemory=true)
  private val field=Source("search")
  private val box=Page(3,searchText="",field=field)
  private val old=box.copy(searchText="青河",contacts=listOf(Contact("青河","旧分组",58,Source("a"))))
  private val empty=box.copy(searchText="清禾")
  private val match=empty.copy(contacts=listOf(Contact("清禾","同事",58,Source("b"))))
  private val restored=Page(2,editor="",field=Source("composer"),backToList=true,returnSource=Source("back"))
  private fun session(surface:String="visible")=ContactTransfer(draft.copy(surface=surface)){word->
    when(word){
      "青河","清禾"->"qinghe"
      "青","清"->"qing"
      "河","禾"->"he"
      else->word
    }
  }
  private fun ContactTransfer.settle(p:Page):Command {
    repeat(24){val c=next(p);if(c.job!=Job.WAIT)return c}
    error("Unbounded wait")
  }
  private fun pending(surface:String="visible")=session(surface).also{run->
    assertEquals(Command(Job.QUERY,text="青河"),run.next(box))
    assertEquals(Job.REVIEW,run.settle(old).job)
    run.previous={0}
    assertTrue(run.correct("清禾"))
    assertFalse(run.select(0))
  }
  private fun corrected(surface:String="visible")=pending(surface).also{run->
    assertEquals(Command(Job.QUERY,text="清禾"),run.next(old.copy(contacts=emptyList())))
    assertEquals("清禾",run.draft.recipient)
    assertEquals(draft.content,run.draft.content)
    assertEquals("",run.draft.detail)
    assertFalse(run.draft.fromMemory)
    assertFalse(run.draft.dictated)
    assertNull(run.previous)
    assertEquals(listOf("清禾"),run.searchHistory.toList())
    assertTrue(run.candidates.isEmpty())
  }

  @Test fun replacementWaitsOutReusedRowsAndTransientBlankFramesOnBothSurfaces(){
    for(surface in listOf("visible","background")){
      val run=corrected(surface)
      val ghost=empty.copy(contacts=listOf(old.contacts.single().copy(top=95,source=Source("recycled"))))
      for(frame in listOf(ghost,ghost,ghost,Page(3),empty.copy(searchFeedback=SearchFeedback.LOADING),
          match,empty,match,match)){
        assertFalse(run.needsAssessment(frame))
        assertEquals(Job.WAIT,run.next(frame).job)
      }
      assertFalse(run.needsAssessment(match))
      assertEquals(Job.REVIEW,run.next(match).job)
      assertEquals(match.contacts,run.candidates)
      assertTrue(run.select(0))
      assertEquals(Job.CONTACT,run.next(match).job)
      val chat=Page(4,title="清禾",editor="",field=Source("chat"))
      assertEquals(Command(Job.WRITE,text=draft.content),run.settle(chat))
      val filled=chat.copy(send=true,editor=draft.content)
      assertEquals(Job.SEND,run.settle(filled).job)
      assertEquals(Job.DONE,run.settle(chat.copy(outgoing=1)).job)
      assertEquals(Job.STOP,run.next(filled).job)
      assertEquals("清禾",run.verifiedContact?.name)
    }
  }

  @Test fun recheckIsReadOnlyAndNeverFallsBackToTheOldSelection(){
    for((reason,page) in listOf(
      ContactRefresh.LOADING to empty.copy(searchFeedback=SearchFeedback.LOADING),
      ContactRefresh.MISSING_FIELD to Page(3),
      ContactRefresh.UNREADABLE to empty.copy(unreadableContacts=true),
      ContactRefresh.CHANGED to empty.copy(contacts=old.contacts),
      ContactRefresh.BLANK to empty,
      ContactRefresh.EMPTY to empty.copy(searchFeedback=SearchFeedback.EMPTY)
    )){
      val run=corrected()
      assertEquals(Job.REVIEW,run.settle(page).job)
      assertEquals(reason,run.refresh)
      assertTrue(run.reviewing)
      assertFalse(run.select(0))
      assertTrue(run.retryResults())
      assertFalse(run.retryResults())
      assertFalse(run.correct("别的名字"))
      assertEquals(Job.WAIT,run.next(empty).job)
      assertEquals(Job.REVIEW,run.settle(match).job)
      assertNull(run.refresh)
      assertEquals(match.contacts,run.candidates)
      assertEquals(listOf("清禾"),run.searchHistory.toList())
      assertFalse(run.sent)
    }
  }

  @Test fun anotherEditCanRecoverFromAConfirmedMissButNeverReplaceForeignInput(){
    val run=corrected()
    val miss=empty.copy(searchFeedback=SearchFeedback.EMPTY)
    assertEquals(Job.REVIEW,run.settle(miss).job)
    assertTrue(run.correct("项目组清禾"))
    assertEquals(Command(Job.QUERY,text="项目组清禾"),run.next(empty))
    assertEquals(draft.content,run.draft.content)
    for(other in listOf(old.copy(window=19),old.copy(field=Source("different")),
        old.copy(searchText="用户输入"),old.copy(editor="旧草稿"))){
      val stale=pending()
      assertEquals(Job.STOP,stale.next(other).job)
      assertFalse(stale.sent)
    }
    for(other in listOf(empty.copy(window=20),empty.copy(field=Source("different")),empty.copy(searchText="别动"))){
      val stale=corrected()
      assertEquals(Job.REVIEW,stale.settle(miss).job)
      assertTrue(stale.retryResults())
      assertEquals(Job.STOP,stale.next(other).job)
      assertFalse(stale.sent)
    }
  }

  @Test fun reorderedNamesRequireANewSelectionAndAChangedChatCannotBeWritten(){
    val run=corrected()
    val rows=match.copy(contacts=match.contacts+Contact("清禾","同学",158,Source("c")))
    assertEquals(Job.REVIEW,run.settle(rows).job)
    assertTrue(run.select(0))
    val reordered=rows.copy(contacts=rows.contacts.reversed())
    assertEquals(Job.WAIT,run.next(reordered).job)
    assertEquals(Job.REVIEW,run.settle(reordered).job)
    assertTrue(run.select(1))
    assertEquals(Command(Job.CONTACT,1),run.next(reordered))
    assertEquals(Job.STOP,run.next(Page(4,title="青河",editor="")).job)
    assertFalse(run.sent)
  }

  @Test fun aMixedListCannotReintroduceARejectedHomophoneEvenWithAStaleModelSuggestion(){
    val mixed=match.copy(contacts=old.contacts+match.contacts)
    val view=ContactReasoning.state("",corrected(),mixed,ObservedPage("test",3,emptyList(),emptyList()),emptyList())
    val options=view.getJSONArray("contactRows")
    assertTrue(options.getJSONObject(0).getBoolean("excluded"))
    assertFalse(options.getJSONObject(1).has("excluded"))
    assertEquals(2,options.getJSONObject(1).getInt("id"))
    assertTrue(ContactReasoning.rules(view).contains("excluded"))
    for(proposed in listOf(false,true)){
      val run=corrected()
      if(proposed)run.assessed(mixed,ContactReasoning.Answer("choose",listOf(0)))
      assertEquals(Job.REVIEW,run.settle(mixed).job)
      assertEquals(match.contacts,run.candidates)
      assertTrue(run.select(0))
      assertEquals(Command(Job.CONTACT,1),run.next(mixed))
      assertFalse(run.sent)
    }
  }
  @Test fun losingTheWholeTreeAfterATapRequiresAFreshSelection(){
    val run=corrected()
    assertTrue(run.waitingForSearch(3))
    assertFalse(run.waitingForSearch(4))
    assertEquals(Job.REVIEW,run.settle(match).job)
    assertTrue(run.select(0))
    assertEquals(Job.WAIT,run.next(Page(3)).job)
    assertEquals(Job.REVIEW,run.settle(match).job)
    assertTrue(run.select(0))
    assertEquals(Job.CONTACT,run.next(match).job)
    assertFalse(run.waitingForSearch(3))
  }
  @Test fun modelAgreementCannotRestoreAnExplicitlyRejectedTitle(){
    fun opened()=corrected().also{run->
      assertEquals(Job.REVIEW,run.settle(match).job)
      assertTrue(run.select(0))
      assertEquals(Job.CONTACT,run.next(match).job)
    }
    val wrong=restored.copy(title="青河")
    val split=restored.copy(headerIssue=ChatHeader.Issue.CONFLICT,headerLines=listOf(
      ScreenLine("青河",20,16,104,48),ScreenLine("仅在电脑端活跃",20,51,178,80)))
    for(page in listOf(wrong,split)){
      val run=opened()
      run.assessed(page,ContactReasoning.Answer("same",value="清禾"))
      assertEquals(Job.REVIEW,run.next(page).job)
      assertTrue(run.checkingAgain)
      assertTrue(run.reconsider(1,null))
      assertEquals(Job.RETURN,run.next(page).job)
      assertFalse(run.sent)
    }
    val run=opened()
    val alias=restored.copy(title="清禾 🌱")
    run.assessed(alias,ContactReasoning.Answer("same",value=alias.title!!))
    assertEquals(Job.WRITE,run.settle(alias).job)
  }

  @Test fun aRestoredChatMayHaveNoTitleButStillHasOneVerifiedWayToTheList(){
    val run=session()
    assertEquals(Job.WAIT,run.next(restored).job)
    assertEquals(Job.RETURN,run.next(restored).job)
    assertTrue(run.awaitingNavigation)
    repeat(3){assertEquals(Job.WAIT,run.next(restored).job)}
    assertEquals(Job.SEARCH,run.next(Page(8,searchButton=true)).job)
    assertEquals(Job.QUERY,run.next(box).job)
    assertFalse(run.sent)
    for(uncertain in listOf(restored.copy(field=null),restored.copy(returnSource=null),restored.copy(backToList=false))){
      val guided=session()
      repeat(10){assertEquals(Job.WAIT,guided.next(uncertain).job)}
      assertTrue(guided.waitingForList)
      assertEquals(Job.SEARCH,guided.next(Page(8,searchButton=true)).job)
      assertFalse(guided.waitingForList)
    }
    assertEquals(Job.STOP,session().next(restored.copy(editor="已有输入")).job)
  }

  @Test fun onlyToolbarNavigationAndNetworkStatusAreRecognized(){
    assertTrue(ChatNavigation.labelled("返回 (99+)"))
    assertTrue(ChatNavigation.labelled("返回，3条未读消息"))
    assertTrue(ChatNavigation.marker("","iv_back",icon=true,bar=true))
    assertFalse(ChatNavigation.marker("","iv_back",icon=true,bar=false))
    assertFalse(ChatNavigation.marker("视频通话","iv_back",icon=true,bar=true))
    assertFalse(ChatNavigation.labelled("返回并发送"))
    assertTrue(ChatNavigation.inCorner(12,80,100,176,1080,2400))
    assertFalse(ChatNavigation.inCorner(12,800,100,896,1080,2400))
    assertFalse(ChatNavigation.inCorner(12,80,960,176,1080,2400))
    fun header(subtitle:String)=ChatHeader.read(listOf(ChatHeader.Line("清禾",20,52,true),
      ChatHeader.Line(subtitle,54,80)),1200,10..90)
    assertEquals("清禾",header("在线 - 5G"))
    assertEquals("清禾",header("Online · Wi-Fi"))
    assertNull(header("在线 - 青河"))
  }
  @Test fun searchLauncherCanDescribeSeveralScopesButMustIncludePeople(){
    for(value in listOf("搜索","搜索好友、群聊、聊天记录…","搜索联系人 / 群 / 消息","Search friends, groups, messages"))
      assertTrue(value,ContactWindow.searchLabel(value))
    for(value in listOf("搜索群聊","Search chat history","搜索好友并添加","搜索好友、转账","搜索网络"))
      assertFalse(value,ContactWindow.searchLabel(value))
  }
  @Test fun foregroundResumeReclaimsOneCancelledReadAndDoesNotRefocusWhilePaused(){
    val app=draft.packageId
    val ticket=SetupTicket("session","READY",10L,"main","model","model","bot","sensitive",
      visibleApps=listOf(app),messagePackage=app)
    val flow=ContactForeground<Any>(ticket)
    val read=Any()
    flow.pending=read
    assertSame(read,flow.cancelRead())
    assertNull(flow.cancelRead())
    val next=Any()
    flow.pending=next
    assertNotSame(read,flow.pending)
    assertSame(next,flow.cancelRead())
    flow.reviewed()
    assertFalse(flow.resumeReview(true))
    assertTrue(flow.resumeReview(false))
    assertFalse(flow.resumeReview(false))
    assertTrue(flow.permits(draft))
    assertFalse(flow.permits(draft.copy(surface="background")))
    assertFalse(flow.permits(draft.copy(channel=MessageChannel.WECHAT)))
    for(invalid in listOf(ticket.copy(messagePackage="other"),ticket.copy(visibleApps=listOf(app,"other")),
        ticket.copy(sharing="image"),ticket.copy(approval="always",reviewedMessage=true)))
      assertFalse(ContactForeground<Any>(invalid).permits(draft))
    val strict=ContactForeground<Any>(ticket.copy(approval="always",reviewedMessage=true,contactCheck=true))
    assertFalse(strict.permits(draft))
    assertTrue(strict.permits(draft.copy(check=MessageCheck())))
  }
}
