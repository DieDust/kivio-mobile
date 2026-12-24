package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

/** Synthetic, with the same actions and leases used by the two display
 * controllers. There is no Android service, SDK request or live account. */
class PostResultPageTest {
  private val app="com.twitter.android"
  private val request="帮我看看Mira更新到什么版本了，网上搜一下，还有x上找一下"
  private val box=Control(1,"Search X","EditText","search_src_text",false,"0 0 260 70","search")
  private val bar=Control(2,"Mira","TextView","search_query",false,"0 0 260 70","tap")
  private val top=Control(3,"Top","Tab","top",true,"0 72 120 124","tap")
  private val latest=Control(4,"Latest","Tab","latest",false,"120 72 240 124","tap")
  private val recent=Control(5,"Mira","View","recent_search",false,"0 150 360 235","tap",inCollection=true)
  private val command=recent.copy(key="search_for",label="Search for “Mira”")
  private val home=ObservedPage(app,9,listOf(box),listOf("Search X"))
  private val result=home.copy(nodes=listOf(bar,top,latest),text=listOf("Mira","Top","Latest"))
  private val opened=home.copy(window=10,nodes=listOf(box.copy(context="Mira",imeSearch="Search")))
  private val write=Decision("type",1,"Mira")
  private val refine=write.copy(value="Mira (update OR release)")
  private val tap=Decision("tap",bar.id)
  private val submit=Decision("tap",box.id)
  private val native=Any()

  @Test fun oneVerifiedResultsBarIsDifferentFromHistoryAProfileOrAPost(){
    assertEquals("Mira",PostResultPage.query(result))
    assertEquals(bar,PostResultPage.reopen(result,request))
    assertEquals("Edit search",VisibleNavigation.offered(result,bar,request,null)?.title)
    assertEquals("Edit search",SearchEdit<Any>().offer(result,request).nodes.first().title)
    val localized=result.copy(nodes=listOf(bar.copy(key="search_bar",role="ViewGroup",label="搜索 X · Mira"),
      top.copy(label="热门"),latest.copy(label="最新")))
    assertEquals("Mira",PostResultPage.query(localized))
    val editor=opened.copy(nodes=opened.nodes+listOf(top,latest))
    assertEquals("Mira",PostResultPage.query(editor))
    assertNull(PostResultPage.reopen(editor,request))
    val heading=home.copy(nodes=emptyList(),headings=setOf("Search results for “Mira”"))
    assertEquals("Mira",PostResultPage.query(heading))
    assertNull(PostResultPage.reopen(heading,request))
    for(page in listOf(result.copy(nodes=listOf(top,latest)),result.copy(nodes=listOf(bar,top)),
        result.copy(nodes=listOf(bar,top,latest.copy(selected=true))),
        result.copy(nodes=listOf(bar,top,latest.copy(bounds="0 130 130 200"))),
        result.copy(nodes=listOf(bar,top,latest.copy(label="Delete"))),
        result.copy(nodes=listOf(bar.copy(inCollection=true),top,latest)),
        result.copy(nodes=listOf(bar.copy(bounds="0 150 360 250"),top,latest)),
        result.copy(nodes=listOf(bar.copy(key="profile_title"),top,latest)),
        result.copy(nodes=result.nodes+bar.copy(id=8)),result.copy(nodes=result.nodes+command),
        result.copy(nodes=result.nodes+recent),
        result.copy(nodes=result.nodes+box.copy(context="Another")),
        result.copy(headings=setOf("搜索结果：Other")),result.copy(searchFeedback=SearchFeedback.LOADING),
        home.copy(text=listOf("Search results for Mira","Latest","Top")),
        result.copy(text=listOf("Log in")),result.copy(blocked=true),result.copy(hasEditor=true),
        result.copy(hasDraft=true),result.copy(app="other"))){
      assertNull(page.toString(),PostResultPage.query(page))
      assertNull(PostResultPage.reopen(page,request))
    }
  }

  @Test fun existingResultsCanReopenAndOnlyChangeTheQueryAfterTheExactTap(){
    val lease=SearchEdit<Any>()
    val routes=PostNavigation()
    assertTrue(VisibleNavigation.allowed(result,tap,request))
    assertFalse(lease.canRefine(opened,request))
    lease.leavingResults(result,tap,request)
    lease.observed(result,tap,opened,request,routes){id->assertEquals(1,id);native}
    val exposed=lease.offer(opened,request).nodes.single()
    assertEquals("search",exposed.kind)
    assertTrue(exposed.context.isEmpty())
    val receipt=checkNotNull(lease.retained(opened,request))
    assertFalse(VisibleNavigation.allowed(opened,write,request,receipt))
    assertFalse(VisibleNavigation.allowed(opened,submit,request,receipt))
    assertTrue(VisibleNavigation.allowed(opened,refine,request,receipt))
    assertTrue(lease.dispatch(opened,refine,request,native){true})
    val edited=opened.copy(nodes=listOf(opened.nodes.first().copy(context=refine.value)))
    assertTrue(lease.dispatch(edited,submit,request,native){true})
    assertFalse(lease.dispatch(edited,submit,request,native){error("duplicate submission")})
  }

  @Test fun existingEditableResultsNeedAnActivationAndTheSamePhysicalNode(){
    val field=box.copy(context="Mira")
    val existing=home.copy(nodes=listOf(field,top,latest))
    val focus=Decision("tap",box.id)
    val expanded=home.copy(nodes=listOf(field.copy(imeSearch="Search")))
    val suggestions=home.copy(nodes=listOf(field,command))
    assertFalse(VisibleNavigation.allowed(existing,refine,request))
    assertTrue(VisibleNavigation.allowed(existing,focus,request))
    assertFalse(VisibleNavigation.submitButton(existing,focus))
    assertNull(PostAttempts().sent(existing,focus,request))
    val offered=VisibleNavigation.offered(existing,field,request,null)
    assertEquals("Edit search",offered?.title)
    assertEquals("tap",offered?.kind)
    assertTrue(offered?.context.isNullOrBlank())
    assertTrue(offered?.imeSearch.isNullOrBlank())
    for(after in listOf(expanded,suggestions)){
      val transitions=PostEditorTransition()
      assertTrue(PostResultPage.activated(existing,focus,after))
      val receipt=checkNotNull(transitions.after(existing,focus,after,request,null))
      assertTrue(receipt.confirmed(after,box.id))
      assertFalse(VisibleNavigation.allowed(after,submit,request,receipt))
      assertTrue(VisibleNavigation.allowed(after,refine,request,receipt))
      for(replaced in listOf(false,true)){
        val lease=SearchEdit<Any>()
        assertEquals("tap",lease.offer(existing,request).nodes.single{it.id==1}.kind)
        assertTrue(lease.dispatch(existing,focus,request,native){true})
        lease.observed(existing,focus,after,request,PostNavigation()){if(replaced)Any() else native}
        assertEquals(!replaced,lease.canRefine(after,request))
        assertEquals(!replaced,lease.dispatch(after,refine,request,native){true})
      }
    }
    for(before in listOf(existing.copy(nodes=listOf(field)),existing.copy(hasDraft=true),
        existing.copy(nodes=existing.nodes+recent),existing.copy(nodes=listOf(field.copy(context="Mira private"),top,latest)),
        existing.copy(nodes=listOf(field.copy(imeSearch="Send"),top,latest)))){
      assertFalse(VisibleNavigation.allowed(before,focus,request))
      assertFalse(VisibleNavigation.allowed(before,refine,request))
    }
    for(after in listOf(existing,expanded.copy(window=99),expanded.copy(blocked=true),
      expanded.copy(nodes=listOf(field.copy(imeSearch="Send"))),expanded.copy(nodes=listOf(field.copy(context="Mira secret"))))){
      assertNull(PostEditorTransition().after(existing,focus,after,request,null))
    }
  }

  @Test fun reentryRejectsAnUnownedHistoryTermAReplacedEditorAndDifferentApps(){
    val changed=opened.nodes.single()
    fun rejected(before:ObservedPage=result,step:Decision=tap,after:ObservedPage=opened){
      assertNull(PostEditorTransition().after(before,step,after,request,null))
    }
    rejected(step=Decision("tap",latest.id))
    rejected(before=result.copy(nodes=listOf(bar)))
    rejected(before=result.copy(nodes=listOf(bar.copy(label="Mira saved"),top,latest)),
      after=opened.copy(nodes=listOf(changed.copy(context="Mira saved"))))
    for(page in listOf(opened.copy(app="other"),opened.copy(hasDraft=true),opened.copy(hasEditor=true),
        opened.copy(text=listOf("Sign in")),opened.copy(blocked=true),
        opened.copy(nodes=opened.nodes+changed.copy(id=8)))+
        listOf(changed.copy(context="Mira update"),changed.copy(key="new_message"),
          changed.copy(role="Switch"),changed.copy(label="Message"),changed.copy(imeSearch="Send"),
          changed.copy(inCollection=true)).map{opened.copy(nodes=listOf(it))})rejected(after=page)
    val lease=SearchEdit<Any>()
    lease.observed(result,tap,opened,request,PostNavigation())
    assertFalse(lease.canRefine(opened,request))
    lease.observed(result,tap,opened,request,PostNavigation()){native}
    assertFalse(lease.dispatch(opened,refine,request,Any()){error("replaced editor")})
    assertFalse(lease.dispatch(opened,refine,request,native){error("stale receipt")})
  }

  @Test fun explicitSuggestionUsesTheVerifiedTextAndConsumesOnlyOneSubmission(){
    val press=Decision("tap",command.id)
    for(label in listOf("Search for “Mira”","Search for Mira","搜索「Mira」","搜索 Mira")){
      val lease=SearchEdit<Any>()
      val item=command.copy(label=label)
      val page=home.copy(nodes=listOf(box.copy(context="Mira"),item))
      assertTrue(lease.dispatch(home,write,request,native){true})
      assertTrue(VisibleNavigation.submitButton(page,press))
      assertFalse(VisibleNavigation.allowed(page,press,request))
      assertEquals("Submit search",lease.offer(page,request).nodes.single{it.id==5}.title)
      lease.leavingResults(page,press,request)
      assertTrue(lease.confirmButton(page,press,request,native))
      assertFalse(lease.confirmButton(page,press,request,native))
    }
    val field=box.copy(context="Mira")
    val bottom=command.copy(role="Button",key="search",label="Search",inCollection=false)
    for(candidate in listOf(command.copy(label="Mira"),command.copy(label="Search for Mir"),
        command.copy(label="Search for Mira · Follow"),command.copy(key="tweet"),command.copy(key="send"),
        command.copy(selected=true),command.copy(role="Switch"),bottom,bottom.copy(role="Tab",bounds=box.bounds),
        bottom.copy(key="bottom_nav",bounds=box.bounds),bottom.copy(key="search_tab",bounds=box.bounds))){
      assertFalse(candidate.toString(),VisibleNavigation.submitButton(home.copy(nodes=listOf(field,candidate)),press))
    }
    assertFalse(VisibleNavigation.submitButton(home.copy(nodes=listOf(field,command,command.copy(id=6))),press))
  }

  @Test fun aSubmittedLongerQuerySurvivesTheNonEditableResultsActivity(){
    val lease=SearchEdit<Any>()
    val input=box.copy(context=refine.value,imeSearch="Search")
    val entries=home.copy(nodes=listOf(input))
    val results=result.copy(window=17,nodes=listOf(bar.copy(label=refine.value),top,latest))
    val edited=opened.copy(window=19,nodes=listOf(input))
    val routes=PostNavigation()
    assertTrue(lease.dispatch(home,refine,request,native){true})
    assertTrue(lease.dispatch(entries,submit,request,native){true})
    lease.observed(entries,submit,results,request,routes)
    lease.offer(results,request)
    assertFalse(lease.canRefine(results,request))
    lease.leavingResults(results,tap,request)
    val rebound=Any()
    lease.observed(results,tap,edited,request,routes){rebound}
    assertTrue(lease.canRefine(edited,request))
    assertTrue(lease.dispatch(edited,write.copy(value="Mira 最新版本"),request,rebound){true})
    assertNull(PostEditorTransition().after(results,tap,edited,request,null))
  }

  @Test fun aClickFromAnEmptyEditorNeedsTheRequestedTermAndNewResults(){
    val data=home.copy(nodes=listOf(box,recent))
    val pressed=Decision("tap",recent.id)
    val results=opened.copy(nodes=opened.nodes+listOf(top,latest))
    assertTrue(VisibleNavigation.allowed(data,pressed,request))
    val receipt=checkNotNull(PostEditorTransition().after(data,pressed,results,request,null))
    assertTrue(receipt.confirmed(results,box.id))
    assertTrue(VisibleNavigation.allowed(results,refine,request,receipt))
    assertNull(PostEditorTransition().after(data,pressed,opened,request,null))
    for(item in listOf(recent.copy(label="Mir"),recent.copy(label="更新"),recent.copy(label="Mira private"),
      recent.copy(key="person"),recent.copy(inCollection=false))) {
      val other=data.copy(nodes=listOf(box,item))
      assertNull(PostResultPage.selectedTerm(other,item,request))
      assertNull(PostEditorTransition().after(other,pressed,results,request,null))
    }
  }

  @Test fun searchWordsAreDataOnlyOnSearchControlsAndHintsCanDisappear(){
    for(term in listOf("Mira 更新","Mira 发布 版本")){
      val title=bar.copy(label=term)
      assertTrue(title.navigationSafe(app))
      assertFalse(title.copy(key="new_post").navigationSafe(app))
      assertFalse(title.copy(inCollection=true).navigationSafe(app))
      assertFalse(title.navigationSafe("other"))
      assertFalse(title.copy(label="$term · 删除").navigationSafe(app))
      assertTrue(command.copy(label="搜索「$term」").navigationSafe(app))
    }
    val proof=VisibleQuery(home,write)
    val dynamic=home.copy(nodes=listOf(box.copy(label="",context=write.value,imeSearch="Search")))
    assertTrue(proof.confirmed(dynamic,box.id))
    assertFalse(proof.confirmed(dynamic.copy(nodes=listOf(dynamic.nodes.single().copy(key="new_search"))),box.id))
  }
}
