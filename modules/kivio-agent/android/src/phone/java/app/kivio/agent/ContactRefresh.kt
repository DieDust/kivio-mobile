package app.kivio.agent

/** Only the app's explicit empty state is a confirmed miss. A recycled
 * row, a blank list and a list whose labels were lost are different. */
internal enum class ContactRefresh {
  CHANGED, LOADING, UNREADABLE, BLANK, EMPTY, MISSING_FIELD;

  fun title(name:String,english:Boolean)=if(english)when(this){
    CHANGED->"The results for “$name” changed before I could verify them."
    LOADING->"The results for “$name” are still loading."
    UNREADABLE->"I couldn’t read the contact names in this list."
    BLANK->"I couldn't read any results for “$name” yet."
    EMPTY->"The app found no matching contacts for “$name”."
    MISSING_FIELD->"The app’s search box is temporarily unavailable."
  }else when(this){
    CHANGED->"「$name」的搜索结果变了，还没核实到联系人"
    LOADING->"「$name」的搜索结果还在加载"
    UNREADABLE->"看到了联系人列表，但没能读清姓名"
    BLANK->"暂时没读到「$name」的搜索结果"
    EMPTY->"应用显示没有与「$name」匹配的联系人"
    MISSING_FIELD->"暂时没读到原来的搜索框，请回到搜索结果页"
  }
}

/** After an edit the field can echo the new query while a recycled list
 * still shows the previous results. Row numbers, bounds, nodes and an
 * old model opinion must never cross that boundary. */
internal class ContactTransition {
  private var before=emptySet<Pair<String,String>>()
  private fun key(label:String,detail:String)=ContactIdentity.displayKey(label) to ContactIdentity.displayKey(detail)
  fun remember(rows:Collection<Pair<String,String>>){before=rows.map{key(it.first,it.second)}.toSet()}
  fun clear(){before=emptySet()}
  fun recycled(name:String,label:String,detail:String):Boolean{
    if(before.isEmpty())return false
    val row=key(label,detail)
    if(row !in before)return false
    val wanted=ContactIdentity.displayKey(name)
    return !row.first.contains(wanted,true) && !row.second.contains(wanted,true)
  }
  fun unchanged(name:String,rows:List<Pair<String,String>>)=
    rows.isNotEmpty() && rows.all{recycled(name,it.first,it.second)}
  fun rejectedTitle(wanted:String,selected:String,title:String):Boolean{
    val label=ContactIdentity.displayKey(title)
    if(label.isEmpty() || label==ContactIdentity.displayKey(selected))return false
    return before.any{it.first==label && recycled(wanted,it.first,it.second)}
  }
}
