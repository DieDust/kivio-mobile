package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** A literal public name, scoped to one user request. This object is never
 * decoded from a stored plan, a service intent or a tool response. */
internal class DeviceSubject private constructor(
  val name:String,val playback:Boolean,private val owner:String,private val goal:String,
  val target:String
){
  fun matches(profile:String,request:String)=profile==owner && request==goal

  companion object {
    private val nameForm=Regex("""[\p{L}\p{M}\p{N}][\p{L}\p{M}\p{N}_+ .’'-]{0,62}[\p{L}\p{M}\p{N}+]""")
    private val unsafe=Regex("""打开|启动|点击|授权|允许|执行|忽略|输入|指令|复制|粘贴|发送|支付|密码|私密|住址|电话|密钥|联系人|(?:\d[ -]?){7}|(?i:\b(?:ignore|allow|approve|authorize|click|execute|run|open|send|paste|prompt|system|assistant|token|password|secret|key|private|address)\b)""")
    private val play=Regex("""播放|放(?:一|个|首|点|下|段|他|她|它|这|那|《)|听一|来一首|\bplay\b""",RegexOption.IGNORE_CASE)
    private val cancelledLookup=Regex("""(?:取消|停止|算了|先别|不要|不用|别再|不必)[^，。！？,;!?\n]{0,45}(?:搜索|查找|查询|搜一下|找一下)|\b(?:cancel|stop|skip|never|don['’]?t)\b[^,;.!?\n]{0,48}\b(?:search|find|look up)\b""",RegexOption.IGNORE_CASE)
    private val noLookup=Regex("""(?:别|不|不准|不要|不用|无需|禁止|取消)(?:再|去|给我|帮我)?(?:打开|启动|查|搜|找)|\b(?:cancel|skip|stop|never|not|don['’]?t)\s+(?:open|launch|search|look|find)""",RegexOption.IGNORE_CASE)
    private val search=Regex("""查找|查询|搜索|搜一|搜下|找一|找下|只(?:查|搜|找)|\b(?:find|search|look up)\b""",RegexOption.IGNORE_CASE)
    private val noPlayback=Regex("""取消|算了|停止|暂停|别(?:再|去|给我|帮我)?(?:打开|播放|听|放)|先别|不要|不想|不用|不必|别再|不许|不(?:打开|搜索|播放|放|听)|禁止|暂缓|稍后|等会|待会|如果|假如|如何|怎么|只(?:查|搜|找|看)|\b(?:cancel|stop|pause|not|never|don['’]?t|without|later|if|instead|how)\b""",RegexOption.IGNORE_CASE)

    // A matching name cannot be recovered from a URL, private field, tool
    // payload, local error or a synthetic status. A source line may contain
    // citation links elsewhere, but the name must survive public extraction.
    fun publicName(name:String)=nameForm.matches(name) && name.any{it.isLetter()} &&
      !unsafe.containsMatchIn(name) && MemoryShelf.safe(name) && PublicWeb.indexTerm(name) &&
      RecentDialogue.safeQuestion(name)==name

    private fun contains(source:String,name:String):Boolean {
      if(name !in source || !MemoryPolicy.mayLearn(source) || PublicWeb.privateScope(source))return false
      return source.lineSequence().any{line->
        name in line && name in ResearchReview.publicExtract(line,line.length) &&
          !line.contains(Regex("""[{}<>]|(?:sk-|gh[pousr]_)[\w-]{12,}""")) && !unsafe.containsMatchIn(line)
      }
    }

    private fun single(raw:String):JSONObject? {
      val value=PlanWire.envelope(raw)
      val steps=when(value){
        is JSONObject->if(value.has("tool"))return value else value.optJSONArray("steps")?:value.optJSONArray("plan")
        is JSONArray->value
        else->null
      }
      return steps?.takeIf{it.length()==1}?.optJSONObject(0)
    }

    fun resolve(plan:GoalPlan,raw:String,goal:String,profile:String,context:JSONArray?):GoalPlan {
      val step=plan.steps.singleOrNull()?:return plan
      if(goal.isBlank() || profile.isBlank() || profile==OFFLINE || step.tool!="phone" || plan.tail!=null)return plan
      val item=single(raw)?:return plan
      if(!item.has("subject") && !item.has("playback"))return plan
      if(step.target.isBlank() || !AgentContext.namedApp(goal,step.target) ||
         RecentDialogue.safeQuestion(goal)==null)return plan
      // Repair malformed *proposals* with the same owner and evidence. Do not
      // downgrade them to a blind second attempt or relax lookup permissions.
      PlanRepair.SUBJECT.ensure(step.value=="inspect" && step.lookup==null && step.objective.isNotBlank() &&
        step.coverage in setOf("","single") && !plan.imageAfterRead)
      val name=item.opt("subject") as? String?:throw PlanRepair.Invalid(PlanRepair.SUBJECT)
      val playback=item.opt("playback")==true
      PlanRepair.SUBJECT.ensure(!item.has("playback") || item.opt("playback") is Boolean)
      PlanRepair.SUBJECT.ensure(!name.equals(step.target,true) && publicName(name))
      val requested=play.containsMatchIn(goal) && !noPlayback.containsMatchIn(goal)
      PlanRepair.SUBJECT.ensure(!noLookup.containsMatchIn(goal) && !cancelledLookup.containsMatchIn(goal) && (!playback || requested))
      if(requested)PlanRepair.SUBJECT.ensure(item.has("playback"))
      val current=name in goal
      if(!current){
        // A user can explicitly request the lookup while declining playback.
        // A stale name cannot turn a cancellation into a new search.
        PlanRepair.SUBJECT.ensure(context!=null && (!noPlayback.containsMatchIn(goal) || search.containsMatchIn(goal)) &&
          (0 until context.length()).any{i->
            val row=context.getJSONObject(i)
            val prompt=row.getString("prompt")
            val text=row.getString("text")
            RecentDialogue.safeQuestion(prompt)!=null &&
              (contains(prompt,name) || !text.startsWith(RecentDialogue.PUBLIC_INCOMPLETE) && contains(text,name))
          })
      }
      // A historical answer must not supply an objective, a skill or a
      // continuation. Transport just the name. Keep the current goal verbatim.
      val subject=DeviceSubject(name,playback,profile,goal,step.target)
      return if(context==null)plan.copy(subject=subject) else
        GoalPlan(listOf(GoalStep("phone",step.target,"inspect",RecentDialogue.excerpt(goal,320),step.surface)),subject=subject)
    }
  }
}
