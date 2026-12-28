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

    // Native references are rendered inline as <https://...>. Remove the
    // address before testing a literal, not the whole sentence it annotates.
    private val citation=Regex("""<https://[^<>\s]+>""")
    private val markup=Regex("""[{}<>]|(?:sk-|gh[pousr]_)[\w-]{12,}""")
    fun literal(source:String,name:String):String? {
      if(!MemoryPolicy.mayLearn(source) || PublicWeb.privateScope(source))return null
      return source.lineSequence().firstNotNullOfOrNull{raw->
        val line=raw.replace(citation," ")
        if(markup.containsMatchIn(line) || unsafe.containsMatchIn(line))null
        else ProposalReview.literal(ResearchReview.publicExtract(line,line.length),name)?.takeIf(::publicName)
      }
    }

    // Route only. resolve() still validates the app, name and playback
    // independently before granting the current request a subject.
    fun requestsLookup(goal:String)=!noLookup.containsMatchIn(goal) && !cancelledLookup.containsMatchIn(goal) &&
      (search.containsMatchIn(goal) || play.containsMatchIn(goal) && !noPlayback.containsMatchIn(goal))

    private fun single(raw:String):JSONObject? {
      val value=PlanWire.envelope(raw)
      val steps=when(value){
        is JSONObject->if(value.has("tool"))return value else value.optJSONArray("steps")?:value.optJSONArray("plan")
        is JSONArray->value
        else->null
      }
      return steps?.takeIf{it.length()==1}?.optJSONObject(0)
    }

    fun resolve(plan:GoalPlan,raw:String,goal:String,profile:String,context:JSONArray?,
                recent:RecentDialogue?=null):GoalPlan {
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
      val current=ProposalReview.literal(goal,name)
      val resolved=if(current!=null)current else {
        // A user can explicitly request the lookup while declining playback.
        // A stale name cannot turn a cancellation into a new search.
        PlanRepair.SUBJECT.ensure(!noPlayback.containsMatchIn(goal) || search.containsMatchIn(goal))
        val rows=context?:throw PlanRepair.Invalid(PlanRepair.SUBJECT)
        // Keep the spelling that was actually shown, even when the model
        // changes capitalization. A partial answer is not itself evidence.
        (rows.length()-1 downTo 0).firstNotNullOfOrNull{i->
          val row=rows.getJSONObject(i)
          val prompt=RecentDialogue.safeQuestion(row.getString("prompt"))?:return@firstNotNullOfOrNull null
          val text=row.getString("text")
          literal(prompt,name)?:when{
            !text.startsWith(RecentDialogue.PUBLIC_INCOMPLETE)->literal(text,name)
            i==rows.length()-1 && requestsLookup(goal)->recent?.bodyName(profile)?.takeIf{it.equals(name,true)}
            else->null
          }
        }?:throw PlanRepair.Invalid(PlanRepair.SUBJECT)
      }
      // A historical answer must not supply an objective, a skill or a
      // continuation. Transport just the name. Keep the current goal verbatim.
      PlanRepair.SUBJECT.ensure(publicName(resolved) && !resolved.equals(step.target,true))
      val subject=DeviceSubject(resolved,playback,profile,goal,step.target)
      return if(context==null)plan.copy(subject=subject) else
        GoalPlan(listOf(GoalStep("phone",step.target,"inspect",RecentDialogue.excerpt(goal,320),step.surface)),subject=subject)
    }
  }
}
