package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** One snapshot for the compact owner request and its reply. The SDK only
 * proposes work. The ordinary discovery, plan and permission checks still
 * receive the entire proposal, never a subset of its steps. */
internal class TurnOffer(turn:JSONObject) {
  enum class Read { WEB, DEVICE, DISCOVERY, MEMORY }

  private val controls=turn.optBoolean("appControl")
  private val apps=turn.optBoolean("canFindApps")
  private val methods=turn.optJSONArray("readableSkills")
  private val memory=turn.optJSONArray("memory")
  private val capabilities=turn.optJSONObject("capabilities")
  private val skills=turn.optJSONArray("skills")
  val context=JSONObject().put("clock",turn.opt("clock"))
    .put("memory",memory)
    .put("skills",skills?.takeIf{it.length()>0})
    .put("readableSkills",methods)
    .put("previousSources",turn.optJSONArray("previousSources")?.takeIf{controls})

  fun guide()=buildString {
    if(controls){
      append(PublicScope.RULE).append(AgentContext.APP_TARGET)
      append("\n独立网页和应用查阅可并列。设备资料不进入网页查询。").append(GoalPlan.SURFACE_GUIDE)
      append("\n可用功能 ID：").append(capabilities?.keys()?.asSequence()?.sorted()?.joinToString().orEmpty())
    }
    if(apps)append(AgentContext.DISCOVERY)
    if(methods!=null)append(AgentContext.SKILL_DISCOVERY)
    if(apps || methods!=null)append("\n查工具时也用 propose_tasks，steps 里只放这一个查询。")
    if(context.has("skills"))append("\nskills 仅供参考，可选顶层 skill 编号。方法不提供参数或授权。")
    if(memory!=null)append("\nmemory 仅为本轮可用的标题。如需读内容，用 {\"steps\":[{\"tool\":\"chat\",\"value\":\"read_memory\"}],\"recall\":[序号]}，最多三条。")
  }

  fun read(plan:JSONObject,steps:JSONArray):Read? {
    if(steps.length() !in 1..32)return null
    val only=steps.optJSONObject(0)?.takeIf{steps.length()==1}
    when(only?.opt("tool")){
      "find_apps"->return Read.DISCOVERY.takeIf{apps && plan.length()==1}
      "read_skill"->return Read.DISCOVERY.takeIf{plan.length()==1 && methods?.containsId(only.opt("id"))==true}
      "chat"->{
        val refs=plan.optJSONArray("recall")?:return null
        if(memory==null || plan.length()!=2 || only.length()!=2 || only.opt("value")!="read_memory" ||
            refs.length() !in 1..3 || (0 until refs.length()).any{!memory.containsId(refs.opt(it))})return null
        return Read.MEMORY
      }
    }
    if(plan.has("continues") && plan.opt("continues")!=false ||
        plan.has("skill") && skills?.containsId(plan.opt("skill"))!=true ||
        plan.keys().asSequence().any{it !in options})return null
    var device=false
    for(i in 0 until steps.length()){
      val step=steps.optJSONObject(i)?:return null
      when(step.opt("tool")){
        WebTools.SEARCH,"search"->{
          // Apply the same alias and destination rules as GoalPlan. This
          // JSON belongs to the proposal reader, not the original wire.
          if(runCatching{WebTools.initial(step)}.isFailure || step.opt("target")!="网页" ||
              step.opt("value") !is String || step.keys().asSequence().any{it !in webFields})return null
        }
        "phone"->{
          if(!controls || step.opt("value")!="inspect" ||
              (step.opt("target") as? String).isNullOrBlank() ||
              (step.opt("objective") as? String).isNullOrBlank() ||
              step.keys().asSequence().any{it !in deviceFields})return null
          device=true
        }
        else->return null
      }
    }
    if(plan.has("topic") && !device)return null
    return if(device)Read.DEVICE else Read.WEB
  }

  private fun JSONArray.containsId(id:Any?)=id!=null && (0 until length()).any{
    (optJSONArray(it)?.opt(0)?:opt(it))==id
  }

  private companion object {
    val options=setOf("steps","continues","topic","skill","deliverable")
    val readFields=setOf("tool","target","value","objective","deliverable")
    val deviceFields=readFields+setOf("surface","coverage","topic")
    val webFields=readFields+setOf("requiredSite","requireBody","ifEmpty","purpose","searchPriority")
  }
}
