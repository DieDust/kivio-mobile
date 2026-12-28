package app.kivio.agent

/** Ephemeral work in a single online lookup. Never publish a URL, a query,
 * model output, or a claim of verification from this counter. Multiple
 * objectives can be running concurrently and can finish in any order. */
internal class WebActivity {
  enum class Step(val zh:String,val en:String) {
    READ("正在读取原文","Reading sources"),
    COPY("正在读取网页副本","Reading a page copy"),
    RELEASE("正在读取发布记录","Reading release records"),
    SEARCH("正在搜索网页","Searching the web"),
    SELECT("正在核对原文依据","Checking passages"),
    REVIEW("正在核对来源","Checking sources")
  }

  private val active=mutableMapOf<Step,Int>()
  private var closed=false
  private var read=0
  private var empty=0

  // Keep the typed page inside this boundary, even when the caller only
  // consumes the completion of a child job and discards its return value.
  fun reading(step:Step, block:()->PublicPage?):PublicPage? = during(step){
    val page=block()
    val count=page?.hits?.count{it.body.isNotBlank() || it.release!=null}?:0
    synchronized(this) {
      if(!closed) {
        if(count>0) read+=count else empty++
      }
    }
    page
  }

  fun <T> during(step:Step, block:()->T):T {
    synchronized(this) {
      if(!closed)active[step]=(active[step]?:0)+1
    }
    try {
      return block()
    } finally {
      synchronized(this) {
        val n=active[step]?:0
        if(n<=1)active.remove(step) else active[step]=n-1
      }
    }
  }

  @Synchronized fun label(english:Boolean):String? {
    if(closed || active.isEmpty())return null
    // Prefer a concrete read to a concurrent model review.
    val step=Step.entries.first{it in active}
    val title=if(english)step.en else step.zh
    return when {
      read>0 -> if(english)"$title · $read read${if(read==1)"" else "s"} with content" else "$title · 取得 $read 份材料"
      empty>0 -> if(english)"$title · No page text yet" else "$title · 暂未取得正文"
      else -> title
    }
  }

  @Synchronized fun close() {
    closed=true
    active.clear()
  }
}
