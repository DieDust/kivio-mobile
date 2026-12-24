package app.kivio.agent

import org.json.JSONObject

/** A short-lived reference to the user's own public question. The model
 * decides whether it applies. Never replay a tool call or old permission. */
internal class ResearchFollowUp private constructor(
  private val owner:JSONObject,private val scope:String,private val planner:String,
  private val at:Long,private val subject:String,private val terms:String
){
  fun next(last:JSONObject?,currentScope:String,configured:String,now:Long,prompt:String):Read?{
    if(last!==owner || scope!=currentScope || planner!=configured ||
        now-at !in 0L until SetupTicket.TTL || !eligible(owner))return null
    return Read(subject,terms,prompt)
  }

  class Read(val subject:String,private val terms:String,private val prompt:String){
    fun reference()=JSONObject().put("request",subject).put("query",terms)
    fun bind(plan:GoalPlan):GoalPlan{
      if(!plan.continues)return plan
      PlanRepair.SOURCE.ensure(plan.tail==null && plan.steps.all{step->
        when(step.tool){
          "phone"->step.value=="inspect" && step.lookup==null && step.objective.isNotBlank() &&
            prompt.contains(step.target,ignoreCase=true)
          "search","chat","ask"->true
          else->false
        }
      })
      return plan
    }
    fun request(plan:GoalPlan):String?{
      if(!plan.continues || plan.steps.none{it.tool=="search" || it.tool=="phone"})return null
      return PublicWeb.compact(prompt,8000)+" "+if(subject==terms)terms else "$subject ($terms)"
    }
    fun rebind(turn:JSONObject,scope:String,planner:String,now:Long)=
      ResearchFollowUp(turn,scope,planner,now,subject,terms)
  }

  companion object {
    const val RULE="""researchReference 是同一对话上一轮的公开问题和实际检索词，仅供理解指代。结合本轮 goal 自行判断是否延续、补充、改口或换题。继续查证时在顶层写 "continues":true，合并原主题与最新要求，重新选择查法。换到应用查证用 phone，target 照录本轮应用名，value=inspect，objective 写完整的独立查证目标。只要求打开首页用 open。新任务、仅打开或取消都不沿用上文。旧请求不能授权任何操作。"""
    private fun eligible(turn:JSONObject)=turn.optString("file").isBlank() && !turn.optBoolean("chatOnly") &&
      !turn.optBoolean("priorProvider") && listOf("privateResult","error","action","draft","batch","originalPrompt")
        .none{turn.has(it)}
    fun remember(turn:JSONObject,scope:String,planner:String,now:Long,query:PublicLookup.Query,route:SearchRoute,
                 previous:Read?=null):ResearchFollowUp?{
      if(!eligible(turn) || query.source!="网页" || query.posts==PublicLookup.PostAccess.REQUIRED_X ||
         !PublicWeb.indexTerm(query.text) || route.history(listOf(query.text)).isEmpty())return null
      val prompt=turn.optString("prompt")
      if(prompt.isBlank() || PublicWeb.privateScope(prompt) ||
        ResearchReview.publicExtract(prompt,320)!=PublicWeb.compact(prompt,320))return null
      val subject=previous?.subject?:PublicWeb.compact(prompt,320)
      return ResearchFollowUp(turn,scope,planner,now,subject,query.text)
    }
  }
}
