package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class PostAttemptsTest {
  private val goal="帮我看看Mira更新到什么版本了，网上搜一下，还有x上找一下"
  private val box=Control(1,"Search X","EditText","search_src_text",false,"0 0 200 80","search")
  private val button=Control(2,"Search","Button","search_button",false,"210 0 275 80","tap")
  private val page=ObservedPage("com.twitter.android",81,listOf(box),emptyList())
  private val write=Decision("type",1,"Mira release")
  private val filled=page.copy(nodes=listOf(box.copy(context=write.value)))
  private val latest=filled.copy(nodes=listOf(box.copy(context=write.value,imeSearch="Search")))
  private val card=listOf("@Mira","2h","Mira 新版优化了侧边栏搜索和标签分组。")
  private val searchGoal="在 X 查一下 Mira 的帖子"
  private val tabs=listOf(Control(3,"Top","Tab","top",true,"0 80 150 140","tap"),
    Control(4,"Latest","Tab","latest",false,"150 80 300 140","tap"))
  private fun results(value:String,toolbar:Boolean=false):ObservedPage{
    val field=if(toolbar)box.copy(kind="tap",key="search_query",label=value,role="TextView") else box.copy(context=value)
    return page.copy(nodes=listOf(field)+tabs,text=listOf("Top","Latest")+card,rows=listOf(card),
      viewport=listOf(0,0,360,720))
  }

  @Test fun aTapOrAnImageDoesNotProveSubmissionAndMissingEventsAreInconclusive(){
    val trail=PostAttempts()
    val history=page.copy(text=listOf("Recent searches","Mira"),
      nodes=listOf(box,button.copy(key="history",label="Mira",inCollection=true)))
    for(action in listOf("tap","look","tap","tap","look","tap")){
      assertNull(trail.sent(history,Decision(action,2),searchGoal))
      trail.observe(history,searchGoal,false,history)
    }
    assertEquals(0,trail.submittedCount)
    assertTrue(trail.observedTerms.isEmpty())
    assertEquals("X · 未能确认应用内是否提交了搜索。尚未核实到符合要求的帖文。",trail.report(false))
    assertTrue(trail.report(true).contains("couldn't verify whether a search was submitted"))
  }
  @Test fun existingResultsSurviveLeavingThePageWithoutClaimingASubmission(){
    for(toolbar in listOf(false,true)){
      val trail=PostAttempts()
      val seen=results("mira",toolbar)
      trail.observe(seen,searchGoal,false,seen)
      trail.observe(seen,searchGoal,false,seen)
      trail.observe(page,searchGoal,false,page)
      assertEquals(0,trail.submittedCount)
      assertEquals(listOf("Mira"),trail.observedTerms)
      assertEquals("X · 已看到「Mira」的搜索结果页。尚未核实到符合要求的帖文。",trail.report(false))
      assertEquals("X · Saw the results page for “Mira”. No matching post was verified.",trail.report(true))
    }
  }
  @Test fun resultsAreBoundToBothObservationsAndTheCompleteUserTopic(){
    val p=results("Mira")
    val changed=listOf(p.copy(window=82),results("different"),
      p.copy(blocked=true),p.copy(hasDraft=true),p.copy(hasEditor=true),
      p.copy(app="com.example"),p.copy(searchFeedback=SearchFeedback.LOADING),
      p.copy(nodes=p.nodes+box.copy(id=7,context="Mira")),p.copy(text=p.text+"Sign in"))
    val trail=PostAttempts()
    for(other in changed){
      trail.observe(p,searchGoal,false,other)
      trail.observe(other,searchGoal,false,p)
    }
    for(word in listOf("Other","Mira my private search","Mira password","Mir","Mira 123456789","帖子")){
      val other=results(word)
      trail.observe(other,searchGoal,false,other)
    }
    assertTrue(trail.observedTerms.isEmpty())
    assertFalse(trail.report(true).contains("Mira"))
  }
  @Test fun changingCountersKeepTheStableResultTitleButCannotProveAnExcerpt(){
    val p=results("Mira")
    val trail=PostAttempts()
    val original=p.copy(text=p.text+"12 likes",rows=listOf(card+"12 likes"))
    trail.observe(p,goal,false,original)
    assertEquals(listOf("Mira"),trail.observedTerms)
    assertFalse(trail.report(false).contains(card.last()))
    trail.observe(p,goal,false,p)
    assertTrue(trail.report(false).contains(card.last()))
  }
  @Test fun onlyAnExplicitRequestOrOwnedEditCanSupplyAResultTerm(){
    val q="看看Ardia的更新，网上和X都搜一下"
    assertEquals("Ardia",PostAttempts.requestedTerm("ardia",page.app,q))
    for(value in listOf("Ard","dia","更新","看看Ardia的更新内容","Ardia saved query","Ardia password"))
      assertNull(PostAttempts.requestedTerm(value,page.app,q))
  }
  @Test fun acceptedEditCanShowLiveResultsBeforeAnExplicitSubmission(){
    val trail=PostAttempts()
    val p=results(write.value)
    assertEquals(write.value,trail.sent(page,write,searchGoal))
    assertTrue(trail.observedTerms.isEmpty())
    trail.observe(p,searchGoal,false,p)
    assertTrue(trail.report(false).startsWith("X · 已看到「Mira release」的搜索结果页。"))
    assertEquals(0,trail.submittedCount)
    assertNull(trail.sent(latest.copy(window=82),Decision("tap",1),searchGoal))
    assertEquals(write.value,trail.sent(latest,Decision("tap",1),searchGoal))
    trail.observe(p,searchGoal,false,p)
    assertEquals(1,trail.submittedCount)
    assertEquals(listOf(write.value),trail.observedTerms)
    assertEquals("X · 已搜索「Mira release」。尚未核实到符合要求的帖文。",trail.report(false))
  }
  @Test fun observedAndDispatchedQueriesRemainDistinctAndResetWithTheTask(){
    val progress=PageProgress()
    val p=results("Mira")
    val trail=progress.searches
    trail.observe(p,searchGoal,false,p)
    trail.sent(page,write,searchGoal)
    trail.sent(latest,Decision("tap",1),searchGoal)
    trail.sent(page,write.copy(value="Mira update"),searchGoal)
    assertEquals(1,trail.submittedCount)
    assertEquals(listOf("Mira","Mira release"),trail.observedTerms)
    assertTrue(trail.report(false).contains("已搜索「Mira release」。已看到「Mira」的搜索结果页。已输入「Mira update」，未确认提交搜索。"))
    progress.clear()
    assertTrue(progress.searches.observedTerms.isEmpty())
    assertEquals(0,progress.searches.submittedCount)
  }

  @Test fun aSuggestionOrEditIsNotASubmittedQuery(){
    val trail=PostAttempts()
    assertNull(trail.sent(latest,Decision("tap",1),goal))
    assertFalse(trail.report(false).contains(write.value))
    assertEquals(write.value,trail.sent(page,write,goal))
    assertNull(trail.sent(filled,Decision("tap",1),goal))
    assertTrue(trail.report(false).contains("未确认提交"))
    assertFalse(trail.report(false).contains("已搜索"))
    assertEquals(write.value,trail.sent(latest,Decision("tap",1),goal))
    assertTrue(trail.report(false).contains("已搜索「Mira release」"))
    assertNull(trail.sent(latest,Decision("tap",1),goal))
    val seen=page.copy(text=card,rows=listOf(card))
    trail.observe(seen,goal,false,seen)
    assertTrue(trail.report(false).contains("未注明版本号"))
    assertTrue(trail.report(false).contains(card.last()))
  }
  @Test fun standaloneActionIsBoundToTheActualTypedText(){
    val trail=PostAttempts()
    trail.sent(page,write,goal)
    val p=filled.copy(nodes=filled.nodes+button)
    assertNull(trail.sent(p.copy(nodes=listOf(box.copy(context="Other"),button)),Decision("tap",2),goal))
    assertEquals(write.value,trail.sent(p,Decision("tap",2),goal))
    assertTrue(trail.report(true).contains("Searched for"))
  }
  @Test fun onlyTheExactSearchCommandCountsNotAHistoryItemOrNavigationTab(){
    val trail=PostAttempts()
    val action=Decision("tap",2)
    val command=button.copy(key="search_suggestion",label="Search for “Mira release”",inCollection=true)
    val history=command.copy(key="recent_search",label=write.value)
    val navigation=button.copy(role="Tab",key="bottom_search",bounds="0 560 280 640")
    trail.sent(page,write,goal)
    for(other in listOf(history,navigation,command.copy(label="Search for Mira"))){
      assertNull(trail.sent(filled.copy(nodes=filled.nodes+other),action,goal))
      assertEquals(0,trail.submittedCount)
    }
    val suggestions=filled.copy(nodes=filled.nodes+command)
    assertEquals(write.value,trail.sent(suggestions,action,goal))
    assertNull(trail.sent(suggestions,action,goal))
    assertEquals(1,trail.submittedCount)
    assertEquals(listOf(write.value),trail.observedTerms)
  }
  @Test fun submittedSearchAndUnconfirmedRefinementAreReportedSeparately(){
    val trail=PostAttempts()
    trail.sent(page,write,goal)
    trail.sent(latest,Decision("tap",1),goal)
    val next=write.copy(value="Mira 更新")
    trail.sent(latest,next,goal)
    val other=filled.copy(nodes=listOf(box.copy(context="unrelated private text"),button))
    assertNull(trail.sent(other,Decision("tap",2),goal))
    assertEquals("X · 已搜索「Mira release」。已输入「Mira 更新」，未确认提交搜索。尚未核实到符合要求的帖文。",trail.report(false))
    assertEquals("X · Searched for “Mira release”. Entered “Mira 更新” but couldn't verify submission. No matching post was verified.",trail.report(true))
    val verified=filled.copy(nodes=listOf(box.copy(context=next.value),button))
    assertEquals(next.value,trail.sent(verified,Decision("tap",2),goal))
    assertTrue(trail.report(false).startsWith("X · 已搜索「Mira release」、「Mira 更新」。"))
    assertFalse(trail.report(true).contains("Entered"))
    assertNull(trail.sent(verified,write.copy(value="Mira password"),goal))
    assertFalse(trail.report(true).contains("password"))
  }
  @Test fun foreignOrSensitiveTextNeverReachesTheSearchReport(){
    for(bad in listOf(page.copy(app="com.example"),page.copy(blocked=true),page.copy(hasDraft=true),
                     page.copy(hasEditor=true),page.copy(text=listOf("Sign in")))){
      assertNull(PostAttempts().sent(bad,write,goal))
    }
    for(text in listOf("Mira 123456789","Mira password","Unrelated","Mira\nOther")){
      val trail=PostAttempts()
      assertNull(trail.sent(page,write.copy(value=text),goal))
      assertFalse(trail.report(true).contains(text))
    }
  }
  @Test fun liveSearchNeedsVisibleNewResultsBeforeRefiningAndNeverUsesEnter(){
    val edit=SearchEdit<Any>()
    val input=Any()
    assertTrue(edit.dispatch(page,write,goal,input){true})
    val results=filled.copy(text=card,rows=listOf(card))
    for(unchanged in listOf(filled,results.copy(searchFeedback=SearchFeedback.LOADING),
        results.copy(text=listOf(write.value)),results.copy(nodes=results.nodes+button))){
      edit.offer(unchanged,goal)
      assertFalse(edit.canRefine(unchanged,goal))
    }
    val offered=edit.offer(results,goal)
    assertEquals("search",offered.nodes.single().kind)
    assertTrue(edit.canRefine(results,goal))
    assertTrue(edit.dispatch(results,write.copy(value="Mira update"),goal,input){true})
    val second=results.copy(nodes=listOf(box.copy(context="Mira update")))
    assertTrue(edit.offer(second,goal).nodes.isEmpty())
    assertFalse(edit.dispatch(second,Decision("tap",1),goal,input){error("generic enter")})
  }
  @Test fun emptyResultsAllowAReplacementButNeverAuthoriseAnotherEditor(){
    val task=SearchEdit<Any>()
    val input=Any()
    val empty=filled.copy(searchFeedback=SearchFeedback.EMPTY)
    assertTrue(task.dispatch(page,write,goal,input){true})
    task.offer(empty,goal)
    assertTrue(task.canRefine(empty,goal))
    assertFalse(task.dispatch(empty,write.copy(value="Mira new"),goal,Any()){error("editor changed")})
  }
}
