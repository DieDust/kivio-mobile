package app.kivio.agent

/** Keep the raw loading signal for ordinary reads. A spinner in the last
 * visible list item may be fetching the next page, but only an owned
 * search with fresh, complete post rows may use the preceding results. */
internal class PostPagination {
  private var footer:Int?=null
  private var ambiguous=false
  private val status=mutableListOf<ScreenLine>()

  fun observe(role:String,labels:List<String>,lastItem:Boolean,box:ScreenLine,viewport:List<Int>,standalone:Boolean=true){
    if(standalone && status.size<12){
      if(role=="ProgressBar")status.add(box.copy(text=""))
      else if(role=="TextView" && labels.size==1)status.add(box.copy(text=labels.first()))
    }
    if(ambiguous)return
    if(role!="ProgressBar"){
      if(role=="TextView" && labels.any{word->
        SearchFeedback.Signals().apply{see(role,word,true)}.result(false)!=SearchFeedback.UNKNOWN
      })ambiguous=true
      return
    }
    val (left,top,right,bottom)=viewport
    val height=bottom-top
    if(footer!=null || !lastItem || box.top<top+height*2/3 || box.bottom>bottom ||
      box.bottom-box.top !in 1..height/8 || box.right-box.left !in 1..(right-left)/3 ||
      (left+right)/2 !in box.left..box.right)ambiguous=true
    else footer=box.top
  }

  // On the results activity the editor can be replaced by a toolbar title.
  // The ordinary collector only sees signals below an editable field. Do
  // not treat words inside a post or a stale banner for another query as
  // the outcome of this one.
  fun feedback(page:ObservedPage):SearchFeedback {
    if(page.searchFeedback!=SearchFeedback.UNKNOWN || status.isEmpty() ||
       page.nodes.any{it.kind=="search"} || page.rows.isNotEmpty())return page.searchFeedback
    val query=PostResultPage.query(page)?:return page.searchFeedback
    val bottom=page.nodes.singleOrNull{it.selected && it.kind=="tap" && it.role=="Tab"}
      ?.bounds?.split(" ")?.getOrNull(3)?.toIntOrNull()?:return page.searchFeedback
    val signal=SearchFeedback.Signals()
    for(line in status){
      if(line.top<bottom || line.bottom<=line.top)continue
      val label=line.text.trim().trimEnd('。','.','…')
      val exact=listOf("No results for “$query”","No results for \"$query\"","未找到“$query”的结果",
        "没有找到“$query”的相关结果","未找到与“$query”相关的结果").any{it.equals(label,true)}
      signal.see(if(line.text.isEmpty())"ProgressBar" else "TextView",if(exact)"No results" else label,true)
    }
    return signal.result(false)
  }

  fun indicators():Map<String,Set<String>> {
    val y=footer?.takeUnless{ambiguous}?:return emptyMap()
    return mapOf(FOOTER to setOf(y.toString()))
  }

  companion object {
    private const val FOOTER="post_list_footer"
    private val handle=Regex("""@[A-Za-z0-9_]{1,15}""")

    fun readable(before:ObservedPage,page:ObservedPage,goal:String):ObservedPage{
      if(page.searchFeedback!=SearchFeedback.LOADING || !PostNavigation.safe(page) ||
        before.app!=page.app || before.window!=page.window || !PublicQuery.supports(page.app,goal))return page
      val footer=page.indicators[FOOTER]?.singleOrNull()?.toIntOrNull()?:return page
      if(page.rows.isEmpty() || page.viewport.size!=4)return page
      val today=java.time.LocalDate.now()
      val old=before.text.mapTo(mutableSetOf(),PublicQuery::key)
      val bodies=mutableSetOf<String>()
      for(row in page.rows){
        val author=row.indices.singleOrNull{handle.matches(row[it])}?:return page
        val body=row.getOrNull(author+2)?:return page
        if(PublicQuery.key(body) in old || PostEvidence.excerptTime(row,author+1,today)==null ||
          row.any{word->word !in page.text || page.positions.none{
            it.text==word && it.top>=page.viewport[1] && it.bottom in (it.top+1)..footer
          }})return page
        bodies.add(body)
      }
      val visible=page.copy(searchFeedback=SearchFeedback.UNKNOWN)
      val evidence=PostEvidence.evidence(visible,goal)
      if(evidence.keys.any{it !in bodies})return page
      return if(evidence.isNotEmpty() || PostExcerpt.read(visible,goal,false)!=null)visible else page
    }
  }
}
