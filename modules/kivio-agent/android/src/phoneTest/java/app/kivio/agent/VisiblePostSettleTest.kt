package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class VisiblePostSettleTest {
  private val goal="在网上和 X 上查 Ardia 更新了什么"
  private val search=Control(1,"Search","Button","search_button",false,"0 0 240 55","tap")
  private val counter=Control(2,"12 likes","TextView","likes",false,"100 300 170 345","tap",inCollection=true)
  private val home=ObservedPage("com.twitter.android",14,listOf(search,counter),listOf(counter.label))
  private val change=home.copy(nodes=listOf(search,counter.copy(label="21 likes")),text=listOf("21 likes"))

  @Test fun waitForFreshQuietSamplesAndBoundContinuouslyChangingPages(){
    val settle=VisiblePostSettle()
    for((action,timing) in mapOf("" to (90L to 300L),"tap" to (110L to 480L),
        "type" to (100L to 420L),"scroll" to (140L to 650L))){
      val (quiet,limit)=timing
      settle.reset(action)
      assertEquals(quiet,settle.delay(home,0))
      assertEquals(1L,settle.delay(home,quiet-1))
      assertEquals(0L,settle.delay(home,quiet))
      assertFalse(settle.moving)
      settle.reset(action)
      assertEquals(quiet,settle.delay(home,0))
      assertEquals(quiet,settle.delay(change,quiet))
      assertTrue(settle.moving)
      assertEquals(1L,settle.delay(home,limit-1))
      assertEquals(0L,settle.delay(change,limit))
      assertEquals(quiet,settle.delay(change.copy(window=15),limit+1))
      assertFalse(settle.moving)
    }
  }

  @Test fun noEditorWaitIsShortenedWhenTheEntranceAppears(){
    val settle=VisiblePostSettle()
    val blank=home.copy(nodes=emptyList())
    settle.reset(seek=true)
    assertEquals(160L,settle.delay(blank,0))
    assertEquals(160L,settle.delay(blank,160))
    assertEquals(90L,settle.delay(home,320))
    assertEquals(0L,settle.delay(home,410))
    settle.reset(seek=true)
    val loading=home.copy(searchFeedback=SearchFeedback.LOADING)
    assertEquals(160L,settle.delay(loading,0))
    assertEquals(10L,settle.delay(loading,640))
    assertEquals(0L,settle.delay(loading,650))
  }

  @Test fun aFixedControlSurvivesFeedUpdatesButNeverWindowEditorOrEvidenceChanges(){
    val step=Decision("tap",1)
    fun valid(now:ObservedPage,d:Decision=step)=VisiblePostSettle.stableRoute(home,now,d,goal,null)
    assertNotEquals(home.actionState,change.actionState)
    assertTrue(valid(change))
    for(other in listOf(change.copy(window=2),change.copy(app="someone.else"),change.copy(blocked=true),
        change.copy(hasDraft=true),change.copy(hasEditor=true),change.copy(searchFeedback=SearchFeedback.LOADING),
        change.copy(headings=setOf("Private messages")),change.copy(selectedTabs=setOf("Latest")),
        change.copy(viewport=listOf(0,0,100,200)),change.copy(text=listOf("Sign in")),
        change.copy(nodes=change.nodes+search.copy(id=3)),
        change.copy(nodes=change.nodes+search.copy(id=3,kind="search",context="previous user query")),
        change.copy(nodes=listOf(search.copy(id=9),counter)),
        change.copy(nodes=listOf(search.copy(bounds="2 0 242 55"),counter)),
        change.copy(nodes=listOf(search.copy(label="Publish"),counter)))){
      assertFalse(valid(other))
    }
    assertFalse(valid(change,step.copy(reason="vision")))
    assertFalse(valid(change,step.copy(checks=listOf(TaskEvidence.Claim(1,"12 likes")))))
    assertFalse(valid(change,Decision("done")))
    assertFalse(valid(change,Decision("ask",reason=PostNavigation.GAP)))
    assertFalse(valid(change,Decision("tap",2)))
    assertFalse(VisiblePostSettle.stableRoute(home,change,step,"给朋友发消息",null))
  }

  @Test fun aMovingTimelineNeverRestoresSpentSearchKeysOrTakesOverAPreviousEdit(){
    val field=search.copy(kind="search",role="EditText",key="search_src_text")
    val entry=home.copy(nodes=listOf(field,counter))
    val edit=Decision("type",1,"Ardia")
    val query=VisibleQuery(entry,edit)
    val form=field.copy(context=edit.value,imeSearch="Search")
    val filled=entry.copy(nodes=listOf(form,counter))
    val newer=change.copy(nodes=listOf(form,change.nodes.last()))
    val key=Decision("tap",1)
    assertTrue(VisiblePostSettle.stableRoute(filled,newer,key,goal,query))
    assertFalse(VisiblePostSettle.stableRoute(filled,newer,key,goal,null))
    assertFalse(VisiblePostSettle.stableRoute(filled,newer,key,goal,query.submitted()))
    assertFalse(VisiblePostSettle.stableRoute(filled,newer,edit,goal,query.submitted()))
    val next=edit.copy(value="Ardia release")
    assertTrue(VisiblePostSettle.stableRoute(filled,newer,next,goal,query.submitted()))
    assertFalse(VisiblePostSettle.stableRoute(filled,newer,next,goal,null))
    val replaced=newer.copy(nodes=listOf(form.copy(context="Someone else"),counter))
    assertFalse(VisiblePostSettle.stableRoute(filled,replaced,next,goal,query.submitted()))
  }
}
