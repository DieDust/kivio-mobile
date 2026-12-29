package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Public model protocol. The host supplies capabilities for the *current*
 * packet. A model cannot supply a URL, provider, offset or cached body. */
internal object WebTools {
  const val SEARCH="search_web"
  const val READ="read_source"

  // Offer the same typed proposal with a smaller catalogue. A task beyond
  // this menu can request the ordinary planner in the existing second slot.
  const val HANDOFF="""{"tool":"request_current_task"}"""
  private const val PLAN=ResolutionPolicy.SEARCH_PURPOSE+"""按 goal 提议查阅方式。只返回 JSON {"steps":[{"tool":"search_web","query":"","objective":"","requireBody":true}]}。query 填独立公开关键词，objective 写明对象与待核实的事实。优先一手来源。同页多项合在一步，不同查法可并列。只需摘要时 requireBody 为 false。需实际制图时顶层加 "deliverable":"image"。"""
  private const val OPTIONS="""查官网或指定网站时用 site 填域名，query 只写公开关键词。需要其他能力时返回 """+HANDOFF
  private const val DOCUMENT="""用户指定了原文。选这份原文回答 goal 时原样返回 {"tool":"read_source","source_id":1}。如需其他操作或不应读取，返回 """+HANDOFF

  private const val RETRY="""根据 goal 生成独立公开检索词，返回 {"tool":"search_web","query":"","requireBody":true}。"""
  private const val CONTINUE="""若延续上次查阅，保留 goal 的主体和来源要求，按 update 只查仍缺的项，返回 {"tool":"search_web","continues":true,"query":"","objective":"","requireBody":true}。换题省略 continues。"""

  // One allowed site, one invalid keyword argument. The next provider
  // gets the user's task, never the previous proposal or its destination.
  // Only the keyword value can change. The result still goes through
  // normal plan decoding, scope binding and the public query checks.
  class KeywordEdit(private val site:String,private val requireBody:Boolean,private val continued:Boolean){
    fun prepare(packet:JSONObject){
      val input=JSONObject(packet.getString("input"))
      // This packet edits a search, never a direct read or a new topic
      // using the previous topic's subject.
      PlanRepair.WEB_FORMAT.ensure(!input.has("providedDocumentSite") && !input.has("source_id") &&
        (!continued || input.has("update")))
      if(!continued && input.has("update")){
        input.put("goal",input.remove("update"))
        input.remove("researchReference")
        packet.put("input",input.toString())
      }
      packet.put("system","""按 goal 和 update 填站内查询。只返回 JSON {"tool":"search_web","query":""}。query 填独立公开关键词，包含主体和缺项，站点已固定。""")
      AgentTiming.PLAN_WEB_TERMS.mark()
    }
    fun proposal(text:String):String{
      val reply=runCatching{PlanWire.envelope(text) as? JSONObject}.getOrNull()
      val words=(reply?.opt("query") as? String)?.trim()
      if(reply?.length()!=2 || reply.opt("tool")!=SEARCH || words==null || !PublicLookup.valid("网页",words))
        throw PlanRepair.Invalid(PlanRepair.WEB_FORMAT)
      return JSONObject().put("tool",SEARCH).put("site",site).put("query",words)
        .put("requireBody",requireBody).apply{if(continued)put("continues",true)}.toString()
    }
  }

  fun planning(turn:JSONObject,repair:Boolean=false):JSONObject?{
    val goal=turn.optString("goal")
    if(goal.length !in 2..800 || turn.optBoolean("wakeContext") || PublicWeb.privateScope(goal) ||
        listOf("previous","speech","requestedSteps","explicitSkill","recentDialogue","appChecks",
          "skillGuides","localReadings","previousReadingFields","routeHint").any(turn::has))return null
    val prior=turn.optJSONObject("researchReference")
    if(prior==null){
      if(!PublicSearch.needsPlanner(goal))return null
    }else if(!prior.optBoolean("unresolved") || !prior.has("targets") || !PublicSearch.mayClarify(goal) ||
        prior.has("calendar"))return null
    val document=if(prior==null)PublicSearch.requestedHost(goal) else null
    val input=JSONObject().put("goal",document?.let{PublicSearch.question(goal,it)}?:goal)
      .put("clock",turn.opt("clock")).put("researchReference",prior).put("providedDocumentSite",document)
    val system=when{
      document!=null && original(goal)!=null->{input.put("source_id",1);DOCUMENT}
      prior!=null->{
        // A short correction can be meaningless on its own. Present
        // the goal and the update separately without mutating the
        // reference used for ownership, binding or a subsequent turn.
        val reference=JSONObject(prior.toString())
        val request=(reference.remove("request") as? String)?.takeIf{it.isNotBlank()}?:return null
        input.put("goal",request).put("update",goal).put("researchReference",reference)
        CONTINUE+OPTIONS
      }
      repair->RETRY+OPTIONS
      else->PLAN+OPTIONS
    }
    return JSONObject().put("system",system).put("input",input.toString())
  }

  // The initial read uses the same local representation as a typed lookup.
  // Only the current user request supplies the address and the objective.
  private fun original(goal:String):String?{
    val site=PublicSearch.requestedHost(goal)?:return null
    val publisher=PublicSearch.namedPublisher(goal,site)?:return null
    val objective=PublicSearch.question(goal,site)?.takeIf{it.length<=320}?:return null
    val step=GoalStep("search","网页",publisher,objective,requiredSite=site,requireBody=true)
    val q=PublicSearch.planned(step,goal)
    if(q.canSwitchIndex || q.allowService || PublicSearch.requestedSource(goal,q)==null)return null
    return JSONObject().put("tool",SEARCH).put("site",site).put("query",publisher)
      .put("objective",objective).put("requireBody",true).toString()
  }

  fun proposal(raw:String,continued:Boolean,images:Boolean,documentGoal:String?=null):String{
    fun rejected(mark:AgentTiming=AgentTiming.PLAN_WEB_FORMAT):Nothing{
      mark.mark()
      throw PlanRepair.Invalid(PlanRepair.WEB_FORMAT)
    }
    if(documentGoal!=null){
      val envelope=runCatching{PlanWire.envelope(raw) as? JSONObject}.getOrNull()
      // The general planner wraps its choice in steps. Accept the same
      // single action, without discarding any extra fields or actions.
      val choice=envelope?.takeIf{it.length()==1}?.optJSONArray("steps")
        ?.takeIf{it.length()==1}?.optJSONObject(0)?.takeIf{it.opt("tool")==READ}?:envelope
      val tool=choice?.opt("tool") as? String
      if(!continued && tool!="request_current_task" && (tool==null || !GoalPlan.otherCapability(tool))){
        original(documentGoal)?.let{
          if(choice?.length()==2 && choice.opt("tool")==READ && choice.opt("source_id")==1)return it
          rejected(AgentTiming.PLAN_WEB_ARGUMENT)
        }
      }
      AgentTiming.PLAN_WEB_HANDOFF.mark()
      return HANDOFF
    }
    val plan=try{GoalPlan.decode(raw)}catch(e:Exception){
      val tool=runCatching{(PlanWire.envelope(raw) as? JSONObject)?.opt("tool")}.getOrNull()
      // Only the capability request survives. Never pass a destination
      // or any other rejected argument into a broader plan.
      if(tool=="request_current_task" || tool==READ || tool is String && GoalPlan.otherCapability(tool)){
        AgentTiming.PLAN_WEB_HANDOFF.mark()
        return HANDOFF
      }
      rejected(if((e as? PlanRepair.Invalid)?.issue==PlanRepair.SOURCE)AgentTiming.PLAN_WEB_ARGUMENT
        else AgentTiming.PLAN_WEB_FORMAT)
    }
    if(continued && plan.continues && ProposalReview.plain(plan.copy(continues=false)))return raw
    if(plan.continues && !continued || plan.imageAfterSearch && !images ||
        plan!=GoalPlan(plan.steps,continues=plan.continues,imageAfterSearch=plan.imageAfterSearch) ||
        plan.steps.any{it.tool!="search" || it.target!="网页"}){
      AgentTiming.PLAN_WEB_HANDOFF.mark()
      return HANDOFF
    }
    return raw
  }

  // Canonical form keeps persisted plans, approvals and phone/PC clients
  // compatible. There are no document handles before initial discovery.
  fun initial(step:JSONObject){
    if(step.opt("tool")!=SEARCH)return
    PlanRepair.SOURCE.ensure(listOf("url","source_id","source_ids","source","fallback","site_source",
      "mode","find","passage","keep").none(step::has) && step.opt("target") in listOf(null,"网页"))
    fun alias(name:String,key:String){
      if(!step.has(name))return
      val value=step.opt(name)
      PlanRepair.SOURCE.ensure(value is String && value.isNotBlank() && (!step.has(key) || step.opt(key)==value))
      step.put(key,value)
      step.remove(name)
    }
    alias("query","value")
    alias("site","requiredSite")
    PlanRepair.SOURCE.ensure(step.opt("value") is String &&
      (!step.has("requireBody") || step.opt("requireBody") is Boolean))
    step.put("tool","search").put("target","网页")
  }

  // Project a fresh, model-bound copy. Internal receipt names and spent
  // handles are useful to the host, but are not callable tool examples.
  fun present(packet:JSONObject):JSONObject{
    val attempts=packet.optJSONArray("attempts")?:return packet
    if(packet.optBoolean("selectionOnly"))return packet
    val rows=packet.optJSONArray("sources")?:return packet
    // Keep the link between a successful read and the text that can
    // still be cited. A spent handle alone is not an available action.
    val bodies=(0 until rows.length()).mapNotNull{i->
      rows.getJSONObject(i).takeIf{it.optString("body").isNotBlank()}?.opt("id") as? Int
    }.toSet()
    val history=JSONArray()
    for(i in 0 until attempts.length()){
      val past=attempts.optJSONObject(i)?:continue
      val action=JSONObject()
      if(past.opt("tool")=="search"){
        action.put("searched",past.opt("query"))
        for(key in listOf("engines","sameUrlsOnly","noNewEvidence"))action.put(key,past.opt(key))
      }else{
        val results=past.optJSONArray("results")
        val outcomes=JSONArray()
        if(results!=null)for(j in 0 until results.length()){
          val record=results.optJSONObject(j)?:continue
          val status=record.opt("outcome")?:continue
          val id=record.opt("id") as? Int
          if(status=="PASSAGE" && id!=null && id in bodies)outcomes.put(JSONObject().put("id",id).put("outcome",status))
          else outcomes.put(status)
        }
        action.put("read",outcomes)
      }
      history.put(action.put("issue",past.opt("issue")))
    }
    packet.put("attempts",history)
    if(packet.optBoolean("requireBody") && !packet.optBoolean("identify")){
      val available=JSONArray()
      for(i in 0 until rows.length()){
        val row=rows.getJSONObject(i)
        if(row.optString("body").isNotBlank() || row.optBoolean("canSearchSite") ||
            readModes.keys.any{row.optBoolean(it)})available.put(row)
      }
      packet.put("sources",available)
    }
    return packet
  }

  private val readModes=mapOf("canRead" to "auto","canReadMore" to "auto",
    "canExtract" to "extract","canReadRelease" to "release")

  // Errors describe the capability that failed. Do not echo a rejected
  // parameter, an arbitrary tool name or a page-supplied value into a retry.
  enum class Rejection(val marker:AgentTiming,val reason:String){
    SHAPE(AgentTiming.SEARCH_TOOL_SHAPE,"需要当前工具的一项 JSON 动作"),
    FIELDS(AgentTiming.SEARCH_TOOL_FIELDS,"参数缺失、多余或互斥"),
    SOURCE(AgentTiming.SEARCH_TOOL_SOURCE,"来源编号应为当前列表内的整数"),
    CAPABILITY(AgentTiming.SEARCH_TOOL_CAPABILITY,"所选操作已不可用"),
    QUERY(AgentTiming.SEARCH_TOOL_QUERY,"只填新的公开关键词，站点范围由本机保留")
  }

  // A model can repeat the current site filter while narrowing its
  // terms. Strip exactly the authorized scope before the usual refinement
  // checks. Pinned version keys still require the original product.
  private fun withinScope(raw:String,packet:JSONObject):String?{
    val site=packet.optString("site").takeIf{it.isNotBlank()}?:return null
    val initial=packet.optString("originalQuery")
    val first=PublicWeb.scopedWords(initial)?.takeIf{it.first==site}?.second?:return null
    if(initial==raw)return first
    val approved=ReleaseEvidence.versions(first)
    val terms=PublicWeb.scopedWords(raw)?.takeIf{it.first==site}?.second?:return null
    if(approved.isEmpty()){
      val topic=PublicWeb.Topic(first)
      return terms.takeIf{topic.hasTerms && topic.matches(it) && ReleaseEvidence.versions(it).isEmpty()}
    }
    val brand=PublicDocument.url("https://$site/")?.topPrivateDomain()?.substringBefore('.')?:return null
    val keys=ReleaseEvidence.versions(terms)
    if(keys.isEmpty() || !approved.containsAll(keys))return null
    // A request for just an already mentioned key is a subset of the
    // original public query. It need not repeat a name inside a site filter.
    if(terms.split(' ').all{ReleaseGap.literal(it) in approved})return terms
    if(brand.length<3 || PublicWeb.genericWord(brand) || !ReleaseTargets.matches(first,brand) ||
        !ReleaseTargets.matches(terms,brand))return null
    return terms
  }

  // Advertise only operations that this same packet can actually execute.
  fun targets(packet:JSONObject):Map<Int,String>{
    if(!packet.optBoolean("canQuery") || packet.optInt("remaining")<2 || packet.optBoolean("selectionOnly"))return emptyMap()
    val rows=packet.optJSONArray("openObjectives")?:return emptyMap()
    val offers=linkedMapOf<Int,String>()
    for(i in 0 until rows.length()){
      val row=rows.optJSONObject(i)?:continue
      val id=row.opt("target_id") as? Int?:continue
      val words=row.opt("suggestedQuery") as? String?:continue
      if(id !in 1..5 || !PublicWeb.indexTerm(words) || offers.put(id,words)!=null)return emptyMap()
    }
    return offers
  }
  // Repair a malformed refinement after a partial selection with the
  // remaining user objectives alone. No prior argument or web text is
  // carried over. A decline is final. The original query budget still applies.
  fun targetChoice(packet:JSONObject):String?{
    if(targets(packet).isEmpty())return null
    return JSONObject().put("goal",packet.opt("goal")).put("chooseTarget",true)
      .put("openObjectives",packet.getJSONArray("openObjectives")).put("sources",JSONArray())
      .put("canQuery",true).put("remaining",packet.getInt("remaining")).toString()
  }
  fun correction(packet:JSONObject,issue:Rejection):String?{
    if(packet.optBoolean("selectionOnly") || packet.optInt("remaining")<=0)return null
    val rows=packet.getJSONArray("sources")
    val options=JSONArray()
    fun offer(action:JSONObject){
      if(decode(action,packet)!=null)options.put(action)
    }
    for((flag,mode) in readModes){
      val row=(0 until rows.length()).map{rows.getJSONObject(it)}.firstOrNull{it.optBoolean(flag)}?:continue
      offer(JSONObject().put("tool",READ).put("source_id",row.getInt("id")).put("mode",mode))
    }
    if(packet.optBoolean("canSwitchIndex"))offer(JSONObject().put("tool",SEARCH).put("fallback",true))
    val query=packet.optBoolean("canQuery")
    if(options.length()==0 && !query)return null
    // There is nothing left to pick from. Old terms and inaccessible
    // snippets anchor small models to the same failed search. Keep the
    // host's immutable scope, deduplication and budget outside this prompt.
    if(options.length()==0 && packet.optBoolean("requireBody") && !packet.optBoolean("identify") &&
        !packet.optBoolean("inferName") && packet.optString("goal").isNotBlank() &&
        (0 until rows.length()).none{rows.getJSONObject(it).optBoolean("canSearchSite")}){
      return JSONObject().put("goal",packet.getString("goal")).put("rephrase",true)
        .put("canQuery",true).put("remaining",packet.getInt("remaining")).put("sources",JSONArray()).toString()
    }
    val note=buildString{
      append("未执行，").append(issue.reason).append("。")
      if(options.length()>0)append("可用动作示例 ").append(options).append("。")
      if(query)append("换词时用 search_web，以用户问题中的缺项改写 query，不重复 attempts。")
      append("无合适操作用 {} 结束。")
    }
    return JSONObject(packet.toString()).put("feedback",note).toString()
  }

  fun decode(action:JSONObject,packet:JSONObject,rejected:(Rejection)->Unit={}):JSONObject?{
    fun refuse(reason:Rejection):JSONObject?{rejected(reason);return null}
    if(!action.has("tool"))return if(packet.optBoolean("chooseTarget"))refuse(Rejection.SHAPE) else action
    if(packet.optBoolean("selectionOnly"))return refuse(Rejection.CAPABILITY)
    if(packet.optBoolean("chooseTarget") && (action.opt("tool")!=SEARCH || !action.has("target_id")))
      return refuse(Rejection.CAPABILITY)
    val rows=packet.getJSONArray("sources")
    fun lookup(id:Any?):JSONObject?{
      if(id !is Int || id<1)return null
      return (0 until rows.length()).map{rows.getJSONObject(it)}.singleOrNull{it.opt("id")==id}
    }
    fun only(vararg keys:String)=action.keys().asSequence().all{it=="tool" || it in keys}
    val out=JSONObject()
    when(action.opt("tool")){
      SEARCH->{
        if(!packet.optBoolean("canQuery") || packet.optInt("remaining")<=0)return refuse(Rejection.CAPABILITY)
        if(action.has("target_id")){
          val id=action.opt("target_id") as? Int?:return refuse(Rejection.FIELDS)
          if(!only("target_id"))return refuse(Rejection.FIELDS)
          return out.put("query",targets(packet)[id]?:return refuse(Rejection.CAPABILITY))
        }
        if(action.has("fallback"))return if(only("fallback") && action.opt("fallback")==true &&
          packet.optBoolean("canSwitchIndex"))out.put("otherIndex",true) else refuse(Rejection.CAPABILITY)
        if(!only("query","site_source"))return refuse(Rejection.FIELDS)
        val raw=(action.opt("query") as? String)?.trim()?:return refuse(Rejection.FIELDS)
        // Some models echo the displayed site filter. Strip only an
        // already-authorized scope, never import a site from an action.
        val text=if(PublicWeb.indexTerm(raw))raw else {
          if(action.has("site_source"))return refuse(Rejection.QUERY)
          withinScope(raw,packet)?:return refuse(Rejection.QUERY)
        }
        if(!action.has("site_source"))return out.put("query",text)
        val row=lookup(action.opt("site_source"))?:return refuse(Rejection.SOURCE)
        if(!row.optBoolean("canSearchSite"))return refuse(Rejection.CAPABILITY)
        return out.put("searchSite",JSONObject().put("id",row.getInt("id")).put("query",text))
      }
      READ->{
        if(action.has("source_ids")){
          if(!only("source_ids"))return refuse(Rejection.FIELDS)
          val ids=action.optJSONArray("source_ids")?:return refuse(Rejection.FIELDS)
          // Submit the complete, ordered pair or nothing. Independent
          // articles can be reserved atomically by the existing reader.
          if(ids.length()!=2 || ids.opt(0)==ids.opt(1) ||
              (0..1).any{lookup(ids.opt(it))?.optBoolean("canRead")!=true})return refuse(Rejection.CAPABILITY)
          return out.put("read",ids)
        }
        if(!only("source_id","find","passage","keep","mode"))return refuse(Rejection.FIELDS)
        val id=action.opt("source_id") as? Int?:return refuse(Rejection.SOURCE)
        val row=lookup(id)?:return refuse(Rejection.SOURCE)
        val mode=if(action.has("mode"))action.opt("mode") else "auto"
        val more=action.has("find") || action.has("passage") || action.has("keep")
        if(more || mode=="auto" && row.optBoolean("canReadMore")){
          if(mode!="auto" || packet.optInt("remaining")<=0 || !row.optBoolean("canReadMore") ||
              action.has("find") && action.has("passage"))return refuse(Rejection.CAPABILITY)
          val next=JSONObject().put("id",id)
          for(key in listOf("find","keep"))if(action.has(key)){
            val value=(action.opt(key) as? String)?.trim()?:return refuse(Rejection.FIELDS)
            if(value.length !in 1..180)return refuse(Rejection.FIELDS)
            next.put(key,value)
          }
          if(action.has("passage")){
            val number=action.opt("passage") as? Int?:return refuse(Rejection.FIELDS)
            if(number<1)return refuse(Rejection.FIELDS)
            next.put("passage",number)
          }
          return out.put("readMore",next)
        }
        return when{
          mode=="release" && packet.optInt("remaining")>0 && row.optBoolean("canReadRelease")->out.put("readRelease",id)
          mode in setOf("auto","original") && row.optBoolean("canRead")->out.put("read",JSONArray().put(id))
          mode in setOf("auto","extract") && row.optBoolean("canExtract")->out.put("extract",id)
          else->refuse(Rejection.CAPABILITY)
        }
      }
    }
    return refuse(Rejection.SHAPE)
  }
}
