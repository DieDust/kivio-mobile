package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.junit.Assert.*
import org.junit.Test

class ContactEntryRecoveryTest {
  private val draft=MessageRequest("青禾","合成消息",channel=MessageChannel.QQ)
  private val blank=Page(4)
  private val home=blank.copy(searchButton=true,entrySource=Source("toolbar"),directorySource=Source("tab"))
  private val alternate=Page(5,searchButton=true,entrySource=Source("new toolbar"))
  private val field=Page(6,searchText="",field=Source("field"))
  private val match=field.copy(searchText=draft.recipient,contacts=listOf(Contact(draft.recipient,"同事",40,Source("row"))))
  private fun run(surface:String="background")=ContactTransfer(draft.copy(surface=surface)){it}
  private fun ContactTransfer.action(page:Page):Command{
    repeat(18){
      val command=next(page)
      if(command.job!=Job.WAIT)return command
    }
    error("No recovery decision")
  }

  @Test fun tenSlowFramesThenDirectoryAndAnActualEditor(){
    for(surface in listOf("visible","background")){
      val r=run(surface)
      repeat(10){
        assertFalse(r.needsAssessment(blank))
        assertEquals(Job.WAIT,r.next(blank).job)
      }
      val tabs=home.copy(searchButton=false,entrySource=null)
      assertEquals(Job.WAIT,r.next(tabs).job)
      assertEquals(Job.DIRECTORY,r.next(tabs).job)
      assertTrue(r.awaitingNavigation)
      assertFalse(r.beforeLookup())
      assertEquals(Job.SEARCH,r.action(alternate).job)
      assertEquals(Command(Job.QUERY,text=draft.recipient),r.next(field))
      assertFalse(r.awaitingNavigation)
      assertFalse(r.navigationMiss(Job.QUERY))
      assertFalse(r.sent)
    }
  }

  @Test fun aClickThatDoesNothingRetiresTheRouteAndTriesAnotherTabOnce(){
    val r=run()
    assertEquals(Job.SEARCH,r.next(home).job)
    repeat(3){assertEquals(Job.WAIT,r.next(home).job)}
    assertEquals(Job.DIRECTORY,r.next(home).job)
    repeat(3){assertEquals(Job.WAIT,r.next(home).job)}
    assertEquals(Job.SEARCH,r.action(alternate).job)
    assertEquals(Job.GUIDE,r.action(alternate).job)
    assertTrue(r.canGuideEntry)
    r.resumeEntry()
    assertFalse(r.canGuideEntry)
    assertEquals(Job.GUIDE,r.action(home).job)
    assertEquals(Job.GUIDE,r.next(alternate).job)
    assertFalse(r.sent)
  }

  @Test fun firstTabOnLastFrameGetsItsOwnFreshRead(){
    val r=run()
    repeat(11){assertEquals(Job.WAIT,r.next(blank).job)}
    val tabs=home.copy(searchButton=false,entrySource=null)
    assertEquals(Job.WAIT,r.next(tabs).job)
    assertEquals(Job.DIRECTORY,r.next(tabs).job)
  }

  @Test fun changedLauncherRequiresReobservationAndNeverReplaysAnEdit(){
    val r=run()
    assertEquals(Job.SEARCH,r.next(home).job)
    assertFalse(r.navigationMiss(Job.DIRECTORY))
    assertTrue(r.navigationMiss(Job.SEARCH))
    assertFalse(r.navigationMiss(Job.SEARCH))
    assertFalse(r.beforeLookup())
    assertEquals(Job.WAIT,r.next(alternate).job)
    assertEquals(Job.SEARCH,r.action(alternate).job)
    assertEquals(Job.QUERY,r.next(field).job)
    for(job in Job.entries)assertFalse(r.navigationMiss(job))
    assertEquals(Job.CONTACT,r.action(match).job)
    val chat=Page(9,title=draft.recipient,editor="",field=Source("body"))
    assertEquals(Job.WRITE,r.action(chat).job)
    assertFalse(r.navigationMiss(Job.WRITE))
    val ready=chat.copy(editor=draft.content,send=true)
    assertEquals(Job.SEND,r.action(ready).job)
    for(job in Job.entries)assertFalse(r.navigationMiss(job))
    assertEquals(Job.STOP,r.action(ready).job)
    assertTrue(r.sent)
  }

  @Test fun aCanceledObservationCannotResumeOrReactToLateContent(){
    val r=run()
    assertEquals(Job.GUIDE,r.action(blank).job)
    assertTrue(r.canGuideEntry)
    r.stop("取消")
    r.resumeEntry()
    assertFalse(r.awaitingEntry)
    assertFalse(r.canGuideEntry)
    assertEquals(Job.STOP,r.next(field).job)
    assertFalse(r.sent)
  }

  @Test fun handoffKeepsTheMessageAndRequiresAFreshPickEvenForAnExactName(){
    for(surface in listOf("visible","background")){
      val r=run(surface)
      assertEquals(Job.GUIDE,r.action(blank).job)
      assertEquals(Job.GUIDE,r.next(blank).job)
      if(surface=="background")r.resumeEntry()
      assertEquals(Command(Job.QUERY,text=draft.recipient),r.next(field))
      assertFalse(r.canGuideEntry)
      assertEquals(Job.REVIEW,r.action(match).job)
      assertEquals(draft.content,r.draft.content)
      assertEquals(match.contacts,r.candidates)
      assertFalse(r.sent)
    }
  }

  @Test fun aReturnMissPermitsObservationButNeverASecondReturn(){
    val r=run()
    val chat=Page(3,editor="",backToList=true,field=Source("box"),returnSource=Source("back"))
    assertEquals(Job.RETURN,r.action(chat).job)
    assertTrue(r.navigationMiss(Job.RETURN))
    assertFalse(r.navigationMiss(Job.RETURN))
    assertEquals(Job.GUIDE,r.action(chat).job)
    assertEquals(Job.SEARCH,r.next(home).job)
    assertEquals(Job.QUERY,r.next(field).job)
  }

  @Test fun foreignDraftAndUnverifiedConversationAreNeverSearchDestinations(){
    for(page in listOf(home.copy(editor="旧草稿"),field.copy(searchText="已有文字"))){
      val r=run()
      assertEquals(Job.SEARCH,r.next(home).job)
      assertEquals(Job.STOP,r.next(page).job)
      assertFalse(r.canGuideEntry)
      assertFalse(r.sent)
    }
    for(page in listOf(home.copy(send=true),home.copy(openChat=true),home.copy(title="另一个人"))){
      val r=run()
      assertEquals(Job.GUIDE,r.action(page).job)
      assertFalse(r.sent)
    }
  }

  @Test fun missingEntryIsAnIncompleteSurveyAndCannotChooseInAnotherApp(){
    val channels=listOf(MessageChannel.QQ,MessageChannel.WECHAT)
    val survey=ContactSurvey(channels)
    fun scan(app:MessageChannel)=ContactTransfer(draft.copy(channel=app,searchApps=channels)){it}
    val first=scan(channels.first())
    assertEquals(Job.GUIDE,first.action(blank).job)
    assertFalse(first.canGuideEntry)
    survey.add(first)
    assertEquals(channels.last(),survey.pending)
    val second=scan(channels.last())
    assertEquals(Job.QUERY,second.next(field).job)
    assertEquals(Job.REVIEW,second.action(match).job)
    survey.add(second)
    assertNull(survey.pending)
    assertEquals(1,survey.options.size)
    assertEquals(listOf(channels.first()),survey.incomplete)
    assertNull(survey.automatic)
  }

  @Test fun anEntryAloneCannotMakeTheTraceClaimSuccess(){
    val trace=RunTrace()
    fun record(job:Job)=ContactDelivery.record(trace,job,draft)
    record(Job.SEARCH)
    record(Job.DIRECTORY)
    assertEquals("failed",trace.snapshot().getJSONObject(0).getString("state"))
    record(Job.QUERY)
    val actions=trace.snapshot()
    assertEquals("done",actions.getJSONObject(0).getString("state"))
    assertEquals("find_contact",actions.getJSONObject(1).getString("kind"))
    assertFalse(actions.toString().contains(draft.content))
    assertFalse(actions.toString().contains("message_verified"))
  }
}
