package app.kivio.agent

/** A result activity can own a different editor than the one used for
 * submission. Bind that editor only on a verified transition. The caller
 * captures the actual Android node from this same post-action inspection
 * and the normal pre-dispatch identity checks still apply. */
internal class PostEditorTransition {
  private var term:String?=null
  private var original:VisibleQuery?=null
  fun clear(){
    term=null
    original=null
  }

  fun after(before:ObservedPage,step:Decision,after:ObservedPage,request:String,
            previous:VisibleQuery?):VisibleQuery? {
    if(!PostNavigation.safe(before) || !PostNavigation.safe(after) || !PublicQuery.supports(before.app,request)){
      clear()
      return null
    }
    val button=before.nodes.singleOrNull{it.id==step.id}
    val bar=if(step.type=="tap")PostResultPage.reopen(before,request) else null
    val opened=bar!=null && bar==button
    val prior=term
    val origin=original
    val search=before.nodes.singleOrNull{it.kind=="search"}
    if(previous==null && search!=null && PostResultPage.activated(before,step,after) &&
       PostResultPage.activate(before,search,request)){
      clear()
      return VisibleQuery.reopened(after,after.nodes.single{it.kind=="search"},null)
    }
    val submit=step.type=="tap" && search!=null && previous?.matches(before,search)==true &&
      (search.id==step.id && VisibleNavigation.searchAction(search.imeSearch) ||
        VisibleNavigation.submitButton(before,step))
    if(prior!=null && before.window==after.window && PostResultPage.query(before)==prior &&
       PostResultPage.query(after)==prior && (step.type=="scroll" ||
         step.type=="tap" && !opened && button?.let{VisibleNavigation.resultTab(it,before.app)}==true))return null
    clear()
    if(step.type!="tap" || button==null || !button.navigationSafe(before.app))return null
    val expected=when {
      opened->PostResultPage.query(before)?.takeIf{
        it==prior || PostAttempts.requestedTerm(it,before.app,request)!=null
      }
      submit->search?.context
      else->PostResultPage.selectedTerm(before,button,request)
    }?:return null
    if(!PublicQuery.allowed(before.app,request,expected))return null
    if(!opened){
      // Remember only a real submission or a caller-provided word selected
      // from the empty search screen. Never remember an unrelated result.
      if(after.searchFeedback!=SearchFeedback.LOADING &&
         PostResultPage.query(after)?.equals(expected,true)!=true)return null
      term=expected
      original=if(submit)previous else null
      if(submit && before.window==after.window || after.searchFeedback==SearchFeedback.LOADING)return null
    }
    val field=after.nodes.singleOrNull{it.kind=="search"}?:return null
    if(!PostResultPage.editField(field) || !field.context.equals(expected,true) ||
       !VisibleNavigation.canEditSearch(field.imeSearch) || after.searchFeedback==SearchFeedback.LOADING)return null
    return VisibleQuery.reopened(after,field,if(opened)origin else original)
  }
}
