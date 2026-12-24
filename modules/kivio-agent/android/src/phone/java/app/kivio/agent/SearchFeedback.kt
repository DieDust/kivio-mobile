package app.kivio.agent

/** Negative evidence can shorten a wait, never validate an identity. Only
 * the search collector supplies these observations, below the live field. */
internal enum class SearchFeedback {
  UNKNOWN, LOADING, EMPTY;

  companion object {
    private val empty=setOf("未找到联系人","没有找到联系人","没有找到相关联系人","无匹配联系人",
      "未找到相关联系人","未找到相关结果","没有找到相关结果","没有搜索结果","暂无搜索结果",
      "未找到匹配结果","没有结果","无搜索结果","no results","no results found",
      "no contacts found","no matching contacts","no matches found","no matching results")
    private val pending=setOf("正在查找","搜索中","正在搜索","加载中","正在加载","searching","loading")
  }
  class Signals {
    private var loading=false
    private var noResults=false
    fun see(role:String?,text:String,standalone:Boolean){
      if(role=="ProgressBar")loading=true
      if(!standalone || role!="TextView" || text.length !in 2..48)return
      val label=text.trim().trimEnd('.','。','…').lowercase()
      if(label in pending)loading=true
      if(label in empty)noResults=true
    }
    fun result(hasRows:Boolean)=when {
      loading->LOADING
      noResults && !hasRows->EMPTY
      else->UNKNOWN
    }
  }

  /** An empty banner may survive the input edit. Require a transition on
   * our query, then several matching observations. An ordinary blank frame
   * keeps the full budget even when it looks stable. */
  class Wait {
    private var fresh=false
    fun start(previous:SearchFeedback){fresh=previous!=EMPTY}
    fun observe(current:SearchFeedback){
      if(current!=EMPTY)fresh=true
    }
    fun ready(current:SearchFeedback,reads:Int,stable:Int)=current!=LOADING &&
      (reads>=NameEvidence.EMPTY_OBSERVATIONS || fresh && current==EMPTY && stable>=4)
  }
}
