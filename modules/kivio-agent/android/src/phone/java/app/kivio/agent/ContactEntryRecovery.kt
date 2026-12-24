package app.kivio.agent

import app.kivio.agent.ContactTransfer.Job
import app.kivio.agent.ContactTransfer.Page
import app.kivio.agent.ContactTransfer.Source

/** Local, per-request navigation. A fresh observation may suggest another
 * way to the field. It never licenses another edit or message operation. */
internal class ContactEntryRecovery {
  private val opened=mutableSetOf<Pair<Int,Source?>>()
  private var switched=false
  private var pending:Job?=null
  val started get()=opened.isNotEmpty() || switched
  var guided=false
    private set

  fun leavingChat(){
    pending=Job.RETURN
    guided=false
  }

  fun route(page:Page,attempts:Int,repeats:Int):Job?{
    // A focus change can take several frames. A tab is a fallback only
    // after the original entry had time to open, not a second simultaneous tap.
    val target=page.window to page.entrySource
    if(page.searchButton && target !in opened && opened.size<2 &&
        (opened.isEmpty() || attempts>=3 && repeats>=1)){
      opened.add(target)
      pending=Job.SEARCH
      guided=false
      return pending
    }
    if(page.directorySource!=null && !switched && repeats>=1 &&
        (opened.isEmpty() || attempts>=4)){
      switched=true
      pending=Job.DIRECTORY
      guided=false
      return pending
    }
    return null
  }
  fun navigationMiss(job:Job):Boolean{
    if(pending!=job || guided)return false
    pending=null
    return true
  }
  fun guide(){
    guided=true
    pending=null
  }
  fun resume(){
    guided=false
    // Keep the used targets. Tapping Resume alone cannot repeat a click.
  }
}
