package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class PostEditorRecoveryTest {
  private val goal="在 X 上查 Ardia 更新到什么版本了"
  private val box=Control(1,"Search X","EditText","search_src_text",false,"0 0 200 80","search")
  private val button=Control(2,"Search","ImageButton","search_button",false,"210 0 270 80","tap")
  private val row=Control(3,"@Ardia","View","person",false,"0 90 220 160","tap",inCollection=true)
  private val start=ObservedPage("com.twitter.android",8,listOf(box),emptyList())
  private val suggestions=start.copy(nodes=listOf(box.copy(context="Ardia"),button,row),text=listOf("@Ardia"))
  private val child=start.copy(window=9,nodes=emptyList(),text=listOf("@Ardia","Posts"))
  private val native=Any()
  private val write=Decision("type",1,"Ardia")
  private val change=write.copy(value="Ardia release")
  private val choose=Decision("tap",3)
  private val submit=Decision("tap",2)
  private fun entered()=SearchEdit<Any>().apply{
    assertTrue(dispatch(start,write,goal,native){true})
  }

  private fun returnFromAccount(edit:SearchEdit<Any>,page:ObservedPage,returned:ObservedPage=page){
    val routes=PostNavigation()
    edit.leavingResults(page,choose,goal)
    edit.observed(page,choose,child,goal,routes)
    assertFalse(edit.canRefine(page,goal))
    assertTrue(routes.consume(child))
    edit.observed(child,Decision("back"),returned,goal,routes)
  }

  @Test fun suggestionsWithoutAnImeKeyOrBeforeSubmittingCanReturnAndRefine(){
    for(ime in listOf("","Search")){
      val page=suggestions.copy(nodes=listOf(box.copy(context="Ardia",imeSearch=ime),row))
      val edit=entered()
      if(ime.isEmpty())assertFalse(edit.offer(page,goal).nodes.any{it.id==1})
      returnFromAccount(edit,page)
      assertEquals("search",edit.offer(page,goal).nodes.single{it.id==1}.kind)
      assertTrue(edit.dispatch(page,change,goal,native){true})
      val replay=entered()
      returnFromAccount(replay,page)
      assertFalse(replay.dispatch(page,Decision("tap",1),goal,native){error("reused search key")})
    }
  }

  @Test fun aStandaloneSearchButtonUsesTheSameReceiptAndCanLeadToAnAccount(){
    val edit=entered()
    assertTrue(VisibleNavigation.submitButton(suggestions,submit))
    edit.leavingResults(suggestions,submit,goal)
    assertTrue(edit.confirmButton(suggestions,submit,goal,native))
    val results=suggestions.copy(text=listOf("Latest","@Ardia"))
    edit.observed(suggestions,submit,results,goal,PostNavigation())
    assertFalse(edit.offer(results,goal).nodes.any{it.id==2})
    assertTrue(edit.canRefine(results,goal))
    returnFromAccount(edit,results)
    assertTrue(edit.dispatch(results,change,goal,native){true})
  }

  @Test fun eachNewQueryCanUseTheSameButtonOrImeWithoutBypassingTheLoopGuard(){
    for(ime in listOf(false,true)){
      val loop=LoopWatch()
      val edit=SearchEdit<Any>()
      val press=if(ime)Decision("tap",box.id) else submit
      var page=start
      for(term in listOf("Ardia","Ardia update","Ardia 更新","Ardia release")){
        val type=write.copy(value=term)
        assertTrue(edit.dispatch(page,type,goal,native){true})
        val input=box.copy(context=term,imeSearch=if(ime)"Search" else "")
        page=start.copy(nodes=if(ime)listOf(input) else listOf(input,button))
        assertTrue(edit.offer(page,goal).nodes.any{it.id==press.id && it.kind=="tap"})
        // Background dispatch has no spent receipt until the tap. The
        // foreground path supplies the original, unspent query.
        val unspent=VisibleQuery(start,type)
        val route=VisibleNavigation.routeState(page,press,goal,edit.retained(page,goal))
        assertEquals(route,VisibleNavigation.routeState(page,press,goal,unspent))
        assertTrue(term,loop.accept(route,press))
        val same=page.copy(nodes=page.nodes.map{
          if(it.kind=="search")it.copy(context=term.uppercase().replace(" ","  ")) else it
        })
        val duplicate=VisibleNavigation.routeState(same,press,goal,null)
        assertEquals(route,duplicate)
        assertTrue(loop.accept(duplicate,press))
        assertFalse(loop.accept(duplicate,press))
        if(ime)assertTrue(edit.dispatch(page,press,goal,native){true})
        else{
          edit.leavingResults(page,press,goal)
          assertTrue(edit.confirmButton(page,press,goal,native))
        }
        assertTrue(edit.canRefine(page,goal))
      }
    }
  }

  @Test fun unrelatedReplacementAndDuplicateButtonSubmissionsAreRejected(){
    for(changed in listOf(suggestions.copy(window=11),suggestions.copy(hasDraft=true),
      suggestions.copy(nodes=suggestions.nodes+button.copy(id=10)),
      suggestions.copy(nodes=listOf(button)),
      suggestions.copy(nodes=listOf(box.copy(context="other"),button)),
      suggestions.copy(nodes=listOf(box.copy(context="Ardia"),button.copy(key="other"))))){
      val edit=entered()
      edit.leavingResults(suggestions,submit,goal)
      assertFalse(edit.confirmButton(changed,submit,goal,native))
      assertFalse(edit.confirmButton(suggestions,submit,goal,native))
    }
    for(input in listOf(native,Any())){
      val edit=entered()
      edit.leavingResults(suggestions,submit,goal)
      assertEquals(input===native,edit.confirmButton(suggestions,submit,goal,input))
      assertFalse(edit.confirmButton(suggestions,submit,goal,native))
    }
    val other=entered()
    returnFromAccount(other,suggestions)
    assertFalse(other.dispatch(suggestions,change,goal,Any()){error("new editor")})
    val noReceipt=SearchEdit<Any>()
    val routes=PostNavigation()
    noReceipt.leavingResults(suggestions,choose,goal)
    noReceipt.observed(suggestions,choose,child,goal,routes)
    assertFalse(routes.consume(child))
    assertFalse(VisibleNavigation.submitButton(suggestions.copy(nodes=listOf(box,button)),submit))
    assertFalse(VisibleNavigation.submitButton(suggestions.copy(nodes=listOf(
      box.copy(context="Ardia"),button.copy(label="Enter"))),submit))
  }
}
