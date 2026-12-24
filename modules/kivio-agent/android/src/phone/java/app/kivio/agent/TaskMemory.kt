package app.kivio.agent

/** Only keep text already supplied to the current task's planner. Never
 * copy controls or images between windows, and never persist this buffer. */
internal class TaskMemory {
  data class Source(val app:TargetApp, val text:String)
  private val pages=ArrayDeque<Source>()

  fun remember(app:TargetApp,page:ObservedPage){
    if(page.blocked || page.app!=app.packageId)return
    val text=PageFacts.text(page)
    if(text.isBlank())return
    val source=Source(app,text)
    pages.remove(source)
    pages.addLast(source)
    while(pages.size>5)pages.removeFirst()
  }

  fun read(scope:List<TargetApp>,current:ObservedPage):List<Source> {
    val text=PageFacts.text(current)
    return pages.filter{it.app in scope && (it.app.packageId!=current.app || it.text!=text)}.takeLast(4)
  }

  fun forget(app:TargetApp){pages.removeAll{it.app==app}}
  fun clear()=pages.clear()
}
