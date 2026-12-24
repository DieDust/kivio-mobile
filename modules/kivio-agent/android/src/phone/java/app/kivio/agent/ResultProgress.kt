package app.kivio.agent

/**
 * Negative evidence only. A selected control can change while the list of
 * results stays the same. Compare two real trees before the planner projection
 * removes the selected control and editor values. Never retain an element id.
 */
internal class ResultProgress {
  private data class Choice(val role:String,val key:String,val label:String)
  private data class Scope(val app:String,val window:Int,val query:String,val field:String,val choices:Set<Choice>)
  private data class View(val scope:Scope,val selected:Choice,val content:Set<String>)
  private var previous:View?=null
  private val visited=mutableSetOf<Choice>()

  private fun identity(node:Control)=Choice(node.role,node.key,PublicQuery.key(node.label))
  private fun view(page:ObservedPage):View?{
    if(page.blocked || page.hasEditor || page.hasDraft || page.searchFeedback==SearchFeedback.LOADING)return null
    val fields=page.nodes.filter{it.kind=="search"}
    if(fields.size>1)return null
    val field=fields.singleOrNull()
    val query=field?.context?.takeIf{it.isNotBlank() && !field.inCollection}
      ?:PostResultPage.query(page)?:return null
    val choices=page.nodes.filter{it.kind=="tap" && !it.inCollection && it.imeSearch.isEmpty() &&
      (it.role=="Tab" || VisibleNavigation.resultTab(it.copy(selected=false),page.app))}
    val selected=choices.singleOrNull{it.selected}?:return null
    val keys=choices.map(::identity).toSet()
    if(keys.size!=choices.size || keys.size<2 || keys.any{it.label.isEmpty() && it.key.isEmpty()})return null
    val scope=Scope(page.app,page.window,PublicQuery.key(query),field?.let{it.role+"/"+it.key}.orEmpty(),keys)
    val lines=page.rows.flatten()+page.readingRows.flatten()+page.text+
      page.nodes.filter{it.inCollection}.map{it.label}
    val content=lines.asSequence().map{PublicQuery.key(it)}.filter{line->
      line.isNotBlank() && keys.none{it.label==line} && !counter.matches(line)
    }.toSet()
    return View(scope,identity(selected),content)
  }

  fun clear(){previous=null;visited.clear()}

  fun observed(before:ObservedPage,step:Decision,after:ObservedPage){
    if(step.type!="tap")return clear()
    val target=before.nodes.singleOrNull{it.id==step.id && it.kind=="tap" && !it.selected && !it.inCollection}
      ?:return clear()
    val start=view(before)?:return clear()
    val end=view(after)?:return clear()
    if(start.scope!=end.scope || end.selected!=identity(target) || start.selected==end.selected ||
       !start.content.containsAll(end.content))return clear()
    if(previous!=start)clear()
    visited.add(start.selected)
    previous=end
  }

  fun options(page:ObservedPage):List<Control>{
    val last=previous?:return page.nodes
    val current=view(page)
    if(current!=last){
      clear()
      return page.nodes
    }
    return page.nodes.filterNot{it.kind=="tap" && !it.inCollection && !it.selected && identity(it) in visited}
  }

  companion object {
    val counter=Regex("""(?i)(?:\d+[\d.,]*\s*(?:k|m|万|亿)?\s*(?:views?|likes?|replies|reposts?|次浏览|赞|评论)?|\d+\s*(?:s|m|h|d|秒|分钟|小时|天|minutes?|hours?|days?)\s*(?:ago|前)?|\d{1,2}:\d{2}(?::\d{2})?)""")
  }
}
