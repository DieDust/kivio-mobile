package app.kivio.agent

import android.util.Log

/** Local, opt-in timing for Android field tests. Only fixed stage names and
 * elapsed milliseconds can be emitted. No prompt, account, target, URL,
 * image, returned text or exception is accepted by this interface.
 * Calls can overlap. A timing sample is never proof that a step succeeded. */
internal enum class AgentTiming {
  TURN, CHOICE, PLAN, PLAN_CHAT, PLAN_AUX, SKILL_READ, APP_LOOKUP,
  PLAN_NETWORK, PLAN_TIMEOUT, PLAN_PARSE, PLAN_EMPTY, PLAN_SCHEMA, PLAN_SOURCE, PLAN_LOOKUP,
  PLAN_RECONNECT, PLAN_ROUTE_HINT, PLAN_ROUTE_DOWN,
  RECALL_CHECK, RECALL_USED, MEMORY_REVIEW, MEMORY_WRITE,
  SEARCH, SEARCH_INDEX, SEARCH_READ, SEARCH_EXTRACT, RESEARCH, ANSWER,
  SEARCH_REVIEW_TIMEOUT, SEARCH_REVIEW_EMPTY, SEARCH_REVIEW_ERROR,
  SEARCH_SHORTER, SEARCH_INVALID, SEARCH_DECLINED, SEARCH_SOURCE_GAP,
  SEARCH_PASSAGE, SEARCH_NO_PASSAGE, SEARCH_BODY_SELECTED, SEARCH_SNIPPET_SELECTED, SEARCH_UNCONFIRMED,
  DISPLAY, TREE, FOREGROUND_TREE, FOREGROUND_IDLE, OCR, VISION, CONTROLS, TAP, INPUT, SCROLL,
  HORIZONTAL_SMALL, HORIZONTAL_FINE, HORIZONTAL_LEFT, HORIZONTAL_RIGHT, HORIZONTAL_MOVED, HORIZONTAL_UNVERIFIED,
  NAVIGATION_MATCH, ACTION_FORMAT, ACTION_TARGET, ACTION_KIND, ACTION_EDITOR, ACTION_QUERY,
  RETRY, CHECK, DISPLAY_GONE, CONTROLS_GONE;

  fun mark()=emit(0L)
  private fun emit(ms:Long){
    if(enabled)Log.d(TAG,"${name} ${ms.coerceAtLeast(0)}ms")
  }
  inline fun <T> measure(block:()->T):T {
    if(!enabled)return block()
    val start=System.nanoTime()
    try{return block()}finally{emit((System.nanoTime()-start)/1_000_000L)}
  }
  companion object {
    private const val TAG="KivioTiming"
    // A live field test can start or end without restarting the user's app.
    private val enabled get()=runCatching{Log.isLoggable(TAG,Log.DEBUG)}.getOrDefault(false)
  }
}
