package app.kivio.agent

import org.json.JSONObject

/** One independent invocation owns one conversation. Android can reuse the
 * session and its views even after hide. Only live work or a live decision
 * may claim a new window. Opening the microphone never creates a DB row. */
internal class WakeConversation {
  data class Target(val chat:String,val bot:String,val profile:String)
  class Window(val bot:String,val resumed:Boolean,internal var target:Target){
    internal var attached=resumed
  }
  enum class Route { NEW, CONTINUE, CHANGED }
  enum class Start { ACCEPTED, NO_MODEL, CHANGED }

  private var visible:Window?=null

  fun owns(target:Target)=target.chat.isNotEmpty() && visible?.let{it.attached && it.target==target}==true

  fun show(preferred:String,current:Target,held:Boolean):Window {
    return Window(if(held)current.bot else preferred,held,current).also{visible=it}
  }

  fun current(window:Window,target:Target)=visible===window && window.target==target

  fun route(window:Window,target:Target,bot:String,held:Boolean):Route {
    if(!current(window,target))return Route.CHANGED
    if(owns(target) && target.bot==bot)return Route.CONTINUE
    // Work or a review can arrive after the microphone was opened.
    if(held)return Route.CHANGED
    return Route.NEW
  }

  fun bound(window:Window,target:Target){
    check(visible===window)
    window.target=target
    window.attached=true
  }

  fun release(window:Window){
    if(visible!==window)return
    visible=null
  }
}

/** A writing preference can stay in the chat while a new invocation listens.
 * Keep a text-only anchor, never a chat, a screen ticket or a live callback. */
internal class WakePreference private constructor(
  val chat:String,private val scope:String,val help:TaskHelp,private val anchor:TurnQuestion
){
  @Volatile var inChatOnly=false
    private set

  fun leaveInChat(current:String,explicitReview:Boolean,busy:Boolean):Boolean {
    if(current!=chat || explicitReview || busy || inChatOnly)return false
    inChatOnly=true
    return true
  }

  fun resume(current:String,stamp:String,last:JSONObject,provider:String,bot:String,selector:String,now:Long):TurnQuestion? {
    if(!inChatOnly || current!=chat || stamp!=scope || !plain(last))return null
    return anchor.answerCopy(last)?.takeIf{it.current(last,provider,bot,selector,now)}
  }

  companion object {
    private fun plain(turn:JSONObject)=turn.opt("receipt")==true && turn.opt("completed")==false &&
      turn.optJSONArray("calls")?.length()==0 && turn.optString("file").isEmpty() &&
      listOf("action","device","draft","task","webResult","privateResult","error","batch","originalPrompt").none(turn::has)
    fun create(chat:String,stamp:String,turn:JSONObject,help:TaskHelp,owner:TurnQuestion):WakePreference?{
      if(!help.answerOnly || help.retry || chat.isBlank() || stamp.isBlank() || !plain(turn) ||
        turn.opt("text")!=help.title || turn.optString("prompt").isBlank())return null
      val copy=JSONObject().put("recordId",turn.opt("recordId")).put("prompt",turn.opt("prompt")).put("text",help.title)
      return WakePreference(chat,stamp,help,owner.answerCopy(copy)?:return null)
    }
  }
}
