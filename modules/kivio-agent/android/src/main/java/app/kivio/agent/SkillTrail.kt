package app.kivio.agent

import org.json.JSONObject

/** The caller establishes continuity and scope. Only catalog identifiers
 * from the supplied receipt can leave this function, never an app, query,
 * message, parameter, or prior permission. */
internal object SkillTrail {
  // Only the exact predecessor can pass on its verified method. A pending
  // clarification carries the prior method without adding a proposed step.
  class Anchor(turn:JSONObject,private val scope:String,private val model:String,
               private val at:Long,private val pending:List<String> = emptyList()){
    private val owner=java.lang.ref.WeakReference(turn)
    fun read(last:JSONObject?,current:String,planner:String,now:Long,question:Boolean):List<String>{
      if(last==null || owner.get()!==last || scope!=current || model!=planner ||
        now-at !in 0L until SetupTicket.TTL)return emptyList()
      if(question)return pending.takeIf{SkillRecipes.valid(it) && !last.has("error") &&
        !last.optBoolean("privateResult") && !last.optBoolean("completed")}.orEmpty()
      return previous(last)
    }
  }
  fun previous(turn:JSONObject?):List<String>{
    if(turn==null || turn.opt("completed")!=true ||
      turn.has("task") && turn.opt("reported")!=true ||
      turn.optBoolean("privateResult") || turn.optBoolean("priorProvider") ||
      turn.optBoolean("chatOnly") || turn.optBoolean("habitExcluded") ||
      turn.optString("file").isNotBlank() ||
      listOf("error","action","draft","batch","question","attachment","guidance","originalPrompt")
        .any{turn.has(it)} || !MemoryPolicy.mayLearn(turn.optString("prompt")))return emptyList()
    val rows=turn.optJSONArray("procedure")?:return emptyList()
    if(rows.length() !in 1..9)return emptyList()
    val codes=List(rows.length()){rows.opt(it) as? String?:return emptyList()}
    return codes.takeIf(SkillRecipes::valid).orEmpty()
  }

  // Preserve the order of dependent operations. Only entire contiguous
  // sequences and the common suffix/prefix can be counted once.
  fun merge(prior:List<String>,current:List<String>):List<String>{
    if(!SkillRecipes.valid(current) || !SkillRecipes.valid(prior))return current
    val left=prior.dropLastWhile{it.startsWith(":")}
    val right=current.dropLastWhile{it.startsWith(":")}
    val actions=when{
      right.windowed(left.size).contains(left)->right
      left.windowed(right.size).contains(right)->left
      else->{
        val overlap=(minOf(left.size,right.size) downTo 0).first{left.takeLast(it)==right.take(it)}
        left+right.drop(overlap)
      }
    }
    return (actions+current.drop(right.size)).takeIf(SkillRecipes::valid)?:current
  }
}
