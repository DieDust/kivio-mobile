package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class VisibleReadFocusTest {
  private val app="com.twitter.android"
  private val shade="com.android.systemui"

  @Test fun notificationPeekKeepsAnOutstandingReadButRequiresFreshEvidence(){
    val focus=VisibleReadFocus()
    assertTrue(focus.initial)
    assertFalse(focus.settling(false))
    assertFalse(focus.initial)
    repeat(8){focus.cover()}
    assertTrue(focus.settling(pending=true))
    assertFalse(focus.settling(pending=true))
    assertTrue(focus.takeRecheck())
    assertFalse(focus.takeRecheck())
    focus.cover()
    assertTrue(focus.settling(pending=false))
    assertFalse(focus.takeRecheck())
  }

  @Test fun shadeAndBriefLostFocusWaitButOrdinaryAppSwitchEndsTheRead(){
    val focus=VisibleReadFocus()
    assertFalse(focus.leftDuringPreview("launcher",app))
    focus.settling(false)
    assertTrue(focus.waitForFocus(shade,app,200L))
    assertTrue(focus.waitForFocus(shade,app,22_000L))
    assertTrue(focus.waitForFocus(null,app,22_100L))
    assertTrue(focus.waitForFocus(app,app,22_220L))
    assertFalse(focus.waitForFocus("other.app",app,22_250L))
    for(owner in listOf(null,app,shade))assertFalse(focus.leftDuringPreview(owner,app))
    for(owner in listOf("other.app","app.kivio","launcher","com.android.permissioncontroller"))
      assertTrue(focus.leftDuringPreview(owner,app))
    assertFalse(focus.waitForFocus(null,app,23_000L))
    assertFalse(focus.waitForFocus(app,app,23_001L))
  }

  @Test fun previewDoesNotSpendOrRegrantTheSearchKey(){
    val page=ObservedPage(app,17,listOf(Control(1,"Search X","EditText","search_src_text",
      false,"0 0 240 60","search")),listOf("Search X"))
    val task="在 X 上查 Mira 更新到什么版本"
    val input=Decision("type",1,"Mira release")
    val edited=page.copy(nodes=listOf(page.nodes.single().copy(context=input.value,imeSearch="Search")))
    val visible=VisibleQuery(page,input)
    val focus=VisibleReadFocus()
    val submit=Decision("tap",1)
    assertTrue(visible.confirmed(edited,1))
    focus.settling(false)
    focus.cover()
    assertTrue(focus.settling(pending=true))
    assertTrue(focus.takeRecheck())
    assertTrue(VisibleNavigation.allowed(edited,submit,task,visible))
    val submitted=visible.submitted()
    focus.cover()
    assertTrue(focus.settling(pending=false))
    assertFalse(VisibleNavigation.allowed(edited,submit,task,submitted))
    assertFalse(visible.confirmed(edited.copy(window=33),1))
    assertFalse(visible.confirmed(edited,null))
  }

  @Test fun manualPausePreservesReceiptsOnlyForOneReadAndNeverRestoresTheEditor(){
    val task="在 X 上查 Mira 更新到什么版本"
    val node=Control(1,"Search X","EditText","search_src_text",false,"0 0 240 60","search")
    val page=ObservedPage(app,17,listOf(node),listOf("Search X"))
    val term="Mira release"
    val input=Decision("type",1,term)
    val edited=page.copy(nodes=listOf(node.copy(context=term,imeSearch="Search")))
    val submitted=Decision("tap",1)
    val results=page.copy(nodes=emptyList(),headings=setOf("Search results for Mira"))
    val owner=Any()
    val first=PageProgress(owner)
    first.searches.observe(results,task,false,results)
    assertEquals(term,first.searches.sent(page,input,task))
    assertEquals(term,first.searches.sent(edited,submitted,task))
    first.add(JSONObject().put("publicSearch",true),"planned type")
    first.progressed(input)
    first.answeredImage(first.fingerprint(byteArrayOf(1,2,3)))
    first.postQuery="Mira new"
    first.appSearch.prepare(page,task){true}
    first.searches.sent(page,input.copy(value="Mira unsent"),task)
    val again=first.afterPause(owner).afterPause(owner)
    val seen=checkNotNull(again.searches.feedback(page,task))
    assertEquals("Mira",seen.getJSONArray("observedTerms").getString(0))
    assertEquals(term,seen.getJSONArray("submittedTerms").getString(0))
    assertEquals(1,again.searches.submittedCount)
    assertTrue(again.tried("MIRA   Release"))
    assertFalse(seen.has("enteredOnly"))
    assertNull(again.searches.sent(edited,submitted,task))
    assertFalse(again.appSearch.available(page,task))
    assertFalse(again.seenImage(again.fingerprint(byteArrayOf(1,2,3))))
    assertNull(again.postQuery)
    val state=JSONObject().put("publicSearch",true)
    again.include(state)
    assertFalse(state.has("pastPages"))
    // A cancelled client's late response cannot mutate the resumed task.
    first.clear()
    assertTrue(again.searches.tried(term))
    assertTrue(first.afterPause(owner).searches.observedTerms.isEmpty())
    for(clean in listOf(again.afterPause(Any()),PageProgress(owner),PageProgress().afterPause(owner))){
      assertTrue(clean.searches.observedTerms.isEmpty())
      assertEquals(0,clean.searches.submittedCount)
      assertFalse(clean.tried(term))
    }
  }
}
