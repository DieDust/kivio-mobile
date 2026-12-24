package app.kivio.agent

import android.content.Context
import android.os.SystemClock
import org.json.JSONObject
import org.json.JSONArray
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Only a new goal may switch from a separate planner to chat. A reply and
 * any repair belong to the profile that asked, even when that was chat.
 * Select the actual provider object by its configured id, never by attempt. */
internal class PlanProfiles(private val selector:JSONObject,private val chat:JSONObject,question:TurnQuestion?){
  private val configured=selector.getString("id")
  val normal=chat.getString("id")
  val first=if(question==null)configured else question.plannerFor(normal,configured)?:throw PlanFailure("cancelled")
  val retry=if(question==null)normal else first
  fun provider(id:String):JSONObject {
    if(id!=first && id!=retry)throw PlanFailure("cancelled")
    return if(id==configured)selector else chat
  }
}

/** Per-turn dispatcher. Only the original goal and a vocabulary of tools go to
 * the selector, plus at most one matching unanswered question. No screen or full chat. */
internal class GoalWorker(private val context:Context, private val selector:JSONObject,
                          private val chat:JSONObject,private val ticket:String,origin:String,
                          val searchRoute:SearchRoute=SearchRoute.resolve("auto",java.util.Locale.getDefault()),
                          private val scheduledGuard:(()->Unit)?=null){
  var classifier:DecisionRoute?=null
  var dialogue:DialogueTurn?=null
  var messageReference:MessageFollowUp?=null
  var research:ResearchFollowUp.Read?=null
  var previousMethod=false
  private var discovery:AgentContext.Discovery?=null
  private val appNames=AppNameRecovery()
  fun deviceGoal(prompt:String,plan:GoalPlan)=appNames.bind(discovery?.bind(prompt,plan)?:prompt,plan)
  fun appQuestion(gap:TaskHelp)=appNames.question(gap,english)
  var referenced:TurnQuestion?=null
    private set
  var speech=SpeechEvidence()
  var steering=false
  var repeatedReading:GoalPlan?=null
  var offerReading=false
  var allowRecall=false
  var directory:List<MemoryShelf.Entry> = emptyList()
  val consent=WakeScreenConsent(origin)
  val meter=ReplyMeter()
  private val english=context.englishUi()
  @Volatile var stage=if(english)"Thinking" else "正在思考"
  @Volatile private var cancelled=false
  @Volatile private var decisionId=0L
  @Volatile private var inspector:WakeVision?=null
  private val lookup=PublicLookup(route=searchRoute,checkLive=::checkLive)
  @Volatile private var webReview:TaskResearch.Online?=null
  var searchEvents:RunTrace?=null
  var searchRecovered=false
    private set
  var searchRecorded=false
    private set
  private val offline get()=selected==OFFLINE
  @Volatile var selected=selector.getString("id")
    private set
  private val usage=PlanUsage()
  val planRole get()=usage.role
  val planFallback get()=usage.fallback
  fun cancel(){
    cancelled=true
    classifier?.cancel()
    consent.close()
    lookup.cancel()
    webReview?.cancel()
    inspector?.cancel()
    if(decisionId!=0L)NativeAgent.stopDecision(decisionId)
    if(offline && scheduledGuard==null)LocalModel.stop()
  }
  private fun checkLive(){
    scheduledGuard?.invoke()
    if(cancelled)throw PlanFailure("cancelled")
    if(context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)throw PlanFailure("locked")
  }
  private fun ask(provider:JSONObject,body:String,repair:PlanRepair?,afterCompletion:Boolean,historyAvailable:Boolean):String{
    checkLive()
    usage.model(provider.getString("id"),chat.getString("id"),classifier?.failed==true)
    if(provider.getString("id")==OFFLINE){
      LocalModel.prepare()
      checkLive()
      return LocalModel.planGoal(context,JSONObject(body).getString("goal"),afterCompletion,steering){zh,en->
        checkLive()
        stage=if(english)en else zh
      }
    }
    val turn=JSONObject(body)
    val memory=when{
      !allowRecall->""
      selected==chat.getString("id")->Recall.RULE+MemoryShelf.RULE
      chat.getString("id")==OFFLINE->Recall.RULE
      else->MemoryTurn.ROUTING
    }
    val extra=(if(turn.has("researchReference"))"\n"+ResearchFollowUp.RULE else "")+
      (if(previousMethod && !turn.has("previous") && !turn.has("researchReference"))
        "\n上一轮有已核实的步骤。仅当本句明确要在同一任务上接着做或修正时，顶层标记 continues=true，供本机汇总技能。独立请求、另做一次或换题不要标记。仅规划本轮要求，不重做旧步骤或继承授权。" else "")+
      (if(turn.optBoolean("canFindApps"))AgentContext.DISCOVERY else "")+
      (if(turn.optBoolean("wakeContext"))WakeReading.RULE else "")+
      (if(turn.has("speech"))GoalPlan.speechRule else "")+memory+GoalPlan.contextRule(afterCompletion,historyAvailable)+
      (if(offerReading)ReadingShortcut.RULE else "")+
      (if(turn.has("previous"))"\n"+GoalPlan.clarificationRule else "")+repair?.instruction.orEmpty()
    if(repair==null && !turn.has("appChecks") && research==null && scheduledGuard==null && !steering && !afterCompletion && !turn.has("previous") &&
        classifier==null && selected==chat.getString("id")){
      dialogue?.let { first->
        val attempt=first.first(body,GoalPlan.taskRules+extra,meter){
          checkLive()
          NativeAgent.run(it)
        }
        checkLive()
        if(attempt!=null)return attempt
        if(first.withoutTools)usage.isolated()
        stage=if(english)"Checking the task" else "正在核对任务"
      }
    }
    val reference=messageReference?.takeIf{
      dialogue?.requestedTools==true && selected==chat.getString("id") && !turn.has("previous")
    }
    val prior=reference?.context(selected)
    val rules=if(prior==null)GoalPlan.rule+extra else GoalPlan.rule+extra+"\n"+MessageFollowUp.RULE
    val args=JSONObject().put("provider",PlanWire.provider(provider)).put("system",rules)
      .put("input",if(prior==null)body else turn.put("messageReference",prior).toString())
    // Only a separate first pass can time out into the configured chat model.
    // Rust owns this deadline and reports "timeout". stopDecision stays a
    // terminal cancellation (including replacement by another task).
    if(repair==null && provider.getString("id")!=chat.getString("id"))args.put("selector",true)
    return textStep(args)
  }

  // Only the chat profile may review a scoped memory proposal. Reuse the
  // cancellable, tool-free planner transport with its shorter deadline.
  // No proposal is passed to the device planner or placed in chat history.
  fun proposeMemory(body:String):String{
    checkLive()
    check(allowRecall && chat.getString("id")!=OFFLINE && scheduledGuard==null)
    val args=JSONObject().put("provider",PlanWire.provider(chat)).put("system",MemoryTurn.REVIEW)
      .put("input",body).put("selector",true)
    return try{textStep(args)}catch(e:PlanFailure){
      if(!e.canFallback)throw e
      "{}"
    }.also{checkLive()}
  }

  private fun textStep(args:JSONObject):String {
    decisionId=synchronized(NativeAgent){if(scheduledGuard!=null)NativeAgent.prepareScheduledDecision() else NativeAgent.prepareDecision()}
    return try{
      checkLive()
      val result=JSONObject(NativeAgent.plan(decisionId,args.toString()))
      meter.add(result.optJSONObject("performance"))
      PlanWire.answer(result)
    }finally{decisionId=0L}
  }
  fun plan(prompt:String,skills:JSONArray=JSONArray(),explicitSkill:String="",afterCompletion:Boolean=false,historyAvailable:Boolean=false,question:TurnQuestion?=null):GoalPlan{
    checkLive()
    if(research==null && selected==chat.optString("id") && question==null && !afterCompletion && !steering &&
       ticket.isBlank() && explicitSkill.isEmpty() && scheduledGuard==null && classifier==null){
      val fields=repeatedReading?.steps?.let(DeviceReadings::direct)
      if(fields!=null){
        usage.direct(rule=true)
        stage=if(english)"Reading current values" else "正在读取最新数据"
        return GoalPlan(listOf(GoalStep("status",value=fields.joinToString(","))))
      }
    }
    val controls=AssistantTasks.controlConnected()
    val capabilities=AgentContext.availableApps{AssistantTasks.capabilities(context)}
    checkLive()
    val profiles=PlanProfiles(selector,chat,question)
    val sources=when{
      profiles.first!=OFFLINE || explicitSkill.isNotEmpty() || scheduledGuard!=null->null
      question==null->PublicSearch.parallel(prompt)
      else->question.research(profiles.first,prompt)
    }
    if(research==null && sources==null && question==null && !afterCompletion && explicitSkill.isEmpty() && scheduledGuard==null){
      val quick=classifier?.tryPlan(prompt,capabilities)
      checkLive()
      if(quick!=null){
        usage.direct(rule=false)
        return quick
      }
    }
    val index=MobileSkills.Index(skills,explicitSkill)
    val base=JSONObject().put("goal",prompt).put("clock",AgentContext.clock()).put("wakeContext",ticket.isNotBlank())
      .put("appControl",controls)
      .put("canFindApps",controls && scheduledGuard==null && question==null && ticket.isBlank() && !steering && explicitSkill.isBlank())
      .put("skills",index.rows).put("explicitSkill",index.explicit)
      .put("requestedSteps",MobileSkills.requestedSteps(skills,explicitSkill))
      .put("capabilities",capabilities).toString()
    val normal=profiles.normal
    val started=SystemClock.elapsedRealtime()
    fun reconnect():Boolean {
      if(SystemClock.elapsedRealtime()-started>=12000L || scheduledGuard!=null ||
        ModelLink.current(context) in setOf(ModelLink.NO_DEFAULT,ModelLink.SIGN_IN))return false
      stage=if(english)"Reconnecting to the model" else "正在重新连接模型"
      repeat(4){checkLive();Thread.sleep(100)}
      checkLive()
      return true
    }
    var remainingChecks=AgentContext.MAX_REPLANS
    val resolved=GoalPlan.decide(profiles.first,profiles.retry,{cancelled},::reconnect,sources,research){id,repair->
      val retry=repair!=null
      val switched=profiles.first!=id
      if(retry && (switched || repair!=PlanRepair.FALLBACK))stage=if(switched){if(english)"Checking with the chat model" else "正在用对话模型复核"}
        else if(english)"Checking proposed steps" else "正在复核任务步骤"
      selected=id
      val provider=profiles.provider(id)
      val sections=if(allowRecall && id==normal && directory.isNotEmpty())MemoryShelf.headings(directory) else null
      val previous=question?.context(id)
      val evidence=if(!speech.dictated)null else if(id==normal)speech.hints()
        else JSONObject().apply{if(speech.offset>0)put("mixed",true)}
      val reference=research?.takeIf{!switched}?.reference()
      val input=if(previous==null && sections==null && evidence==null && reference==null)base else
        JSONObject(base).put("researchReference",reference).put("previous",previous).put("memory",sections).put("speech",evidence).toString()
      discovery=null
      if(id!=OFFLINE && JSONObject(input).optBoolean("canFindApps")){
        // A repaired plan cannot replenish its budget. A different profile
        // gets a fresh, empty view of installed-app checks.
        val apps=AgentContext.Discovery(remainingChecks)
        var raw=ask(provider,input,repair,afterCompletion,historyAvailable)
        while(apps.inspect(raw){names->checkLive();AssistantTasks.options(context,names)}){
          remainingChecks=apps.remaining
          checkLive()
          stage=words("正在核对可用应用","Checking available apps")
          raw=ask(provider,apps.attach(JSONObject(input)).toString(),null,afterCompletion,historyAvailable)
        }
        discovery=apps
        raw
      }else if(retry || id==normal || id!=OFFLINE)ask(provider,input,repair,afterCompletion,historyAvailable)
      else {
        // Only the local, optional selector uses the local inference timer.
        val lock=Any()
        var done=false
        var expired=false
        val timer=java.util.Timer("decision-deadline",true)
        timer.schedule(object:java.util.TimerTask(){
          override fun run(){
            synchronized(lock){
              if(!done){
                expired=true
                if(scheduledGuard==null)LocalModel.stop()
              }
            }
          }
        },12000L)
        try {
          val outcome=try { ask(provider,input,null,afterCompletion,historyAvailable) }
          catch(e:Exception){
            checkLive()
            if(synchronized(lock){expired})throw PlanFailure("timeout")
            throw e
          }
          synchronized(lock){
            done=true
            if(expired)throw PlanFailure("timeout")
          }
          outcome
        } finally { synchronized(lock){done=true};timer.cancel() }
      }
    }.also{checkLive()}.let{it.copy(skill=index.resolve(it.skill))}.let{
      ContactAnswer.lookups(it,prompt,english)
    }.let{plan ->
      val step=plan.steps.singleOrNull()
      if((step?.tool=="alarm" || step?.tool=="timer") && selected!=OFFLINE)
        ClockValue.bind(plan,prompt,step.objective,defaultEnglish=english) else plan
    }
    if(selected!=profiles.first || !resolved.continues)research=null
    val link=messageReference?.takeIf{dialogue?.requestedTools==true && it.matches(resolved) &&
      selected==chat.getString("id") && it.context(selected)!=null}
    referenced=link?.user
    // A re-used draft can add a check, never skip one.
    if(link!=null)return resolved.copy(composed=true)
    if(!controls || question!=null || scheduledGuard!=null || ticket.isNotBlank() || steering ||
       explicitSkill.isNotBlank() || research!=null || resolved.device.isEmpty())return resolved
    return try{
      appNames.resolve(prompt,resolved,{name->
        checkLive()
        AssistantTasks.options(context,listOf(name)).isNotEmpty()
      },{name->
        checkLive()
        stage=words("正在核对本机应用名称","Checking app names on this phone")
        AssistantTasks.confirmedApp(context,name)
      },{names->AssistantTasks.appMatches(context,names)}){name->
        if(offline || remainingChecks<=0 || discovery==null)return@resolve emptyList()
        val input=AppNameRecovery.request(name,java.util.Locale.getDefault().toLanguageTag())
        val args=JSONObject().put("provider",PlanWire.provider(profiles.provider(selected)))
          .put("system",AppNameRecovery.RULE).put("input",input).put("selector",true)
        val answer=try{textStep(args)}catch(e:PlanFailure){
          if(!e.canFallback)throw e
          return@resolve emptyList()
        }
        val options=mutableListOf<String>()
        AgentContext.Discovery(1).inspect(answer){names->
          checkLive()
          AssistantTasks.options(context,names).filter{it in names}.also{options.addAll(it)}
        }
        options
      }
    }catch(_:SecurityException){resolved}.also{checkLive()}
  }

  fun discard(){
    consent.close()
    if(ticket.isNotBlank())WakeScreen.discard(ticket)
  }
  val wakeRead=WakeRead()
  var clarifyScreen=false
    private set
  private fun words(zh:String,en:String)=if(english)en else zh
  var screenError=words("没收到刚才那页的内容。能把题目或要看的部分贴过来，或在目标页面重新唤醒吗？",
    "I didn't receive the page. Could you paste the relevant part or invoke me again on that page?")
    private set
  private fun awake()=!cancelled && WakeScreen.mode(context)=="auto" &&
    !context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
  fun wakePackage():String?=if(ticket.isNotBlank() && awake())WakeScreen.packageId(ticket) else null
  fun approve(turn:String,offer:WakeScreenConsent.Offer,current:String,save:(()->Unit)?):Boolean {
    if(!awake() || WakeScreen.snapshot(ticket)?.available!=true)return false
    return consent.approve(turn,offer,current,SystemClock.elapsedRealtime(),save)
  }

  fun screen(prompt:String,step:GoalStep):String? {
    val textOnly=step.value=="text_only"
    try{return readScreen(prompt,step.tool=="screen_image" && !textOnly,textOnly)}
    catch(e:WakeVision.Failure){
      screenError=ModelLink.describe(e.kind,e.status,english){ModelLink.current(context)}
        ?:words("模型未能读取这次画面。可以贴出要看的内容吗？",
          "The model couldn't read this screen. Could you paste the relevant content?")
      return null
    }catch(e:IllegalStateException){
      if(!awake() || WakeScreen.snapshot(ticket)==null)return null
      throw e
    }finally{inspector=null;discard()}
  }

  private fun readScreen(prompt:String,image:Boolean,textOnly:Boolean):String? {
    checkLive()
    if(ticket.isBlank() || !awake()){
      if(WakeScreen.mode(context)!="auto")screenError=words("已关闭自动读屏。可以贴出要看的内容，或开启后在目标页面重新唤醒吗？",
        "Automatic screen reading is off. Could you paste the content or turn it on and invoke me again?")
      return null
    }
    val profile=chat.getString("id")
    val grant=context.getSharedPreferences("kivio-device",0)
    fun allowed()=awake() && WakeScreen.snapshot(ticket)!=null &&
      (profile==OFFLINE || consent.once || grant.getString("wakeScreenProvider","")==profile)
    val data=WakeScreen.await(ticket,image,::awake)?:return null
    // A text-only offer must remain text-only even if a screenshot arrives
    // during consent. A pending image is named explicitly before any grant.
    val imageOffered=!textOnly && (data.hasImage || data.pendingImage)
    if(!allowed()){
      screenError=words("未分享页面内容。可以直接把想看的部分贴过来。","Nothing was shared. You can paste the relevant part instead.")
      val model=chat.optString("model").take(55)
      val domain=android.net.Uri.parse(chat.optString("endpoint")).host.orEmpty().take(70)
      val recipient=listOf(model,domain).filter{it.isNotBlank()}.joinToString(" · ")
      val content=if(imageOffered)words("唤醒时的页面文字或截图","text or a screenshot from that page")
        else words("唤醒时的页面文字","text from that page")
      val offer=WakeScreenConsent.Offer(profile,words("允许把"+content+"交给 "+recipient+"？",
        "Share "+content+" with "+recipient+"?"),data.until)
      stage=words("等待确认读屏权限","Waiting for your permission")
      if(!consent.ask(offer,SystemClock.elapsedRealtime()))return null
      try {
        while(!consent.responded(180)){
          if(!awake() || SystemClock.elapsedRealtime()>=data.until || WakeScreen.snapshot(ticket)==null){
            screenError=words("刚才的画面已过期，未发送。可以在目标页面重新唤醒，或把内容贴过来吗？",
              "The screen expired without being shared. Could you reopen me on that page or paste the content?")
            return null
          }
        }
      } finally { consent.close() }
      if(!allowed())return null
    }
    checkLive()
    if(PhoneHost.get(context).configuration().optString("id")!=profile)return null
    screenError=words("没读清要看的内容。能把相关部分贴过来，或让它完整显示后再唤醒吗？",
      "I couldn't make that out. Could you paste the relevant part or show it fully and invoke me again?")
    stage=words("正在看刚才的页面","Reading the page you were viewing")
    val client=WakeVision(context,profile,data.until,consent.once,ticket)
    inspector=client
    fun active():Boolean{
      checkLive()
      return allowed() && (profile==OFFLINE || client.allowed())
    }
    fun scan(describe:Boolean):String?{
      stage=words("正在本机识别画面文字","Recognizing text on this device")
      val gate=CountDownLatch(1)
      var text:String?=null
      WakeScreen.localText(context,ticket,describe){text=it;gate.countDown()}
      for(i in 1..60){
        if(!active())return null
        if(gate.await(150,TimeUnit.MILLISECONDS))return text?.takeIf{active()}
      }
      return null
    }
    val result=wakeRead.run(image,textOnly,profile==OFFLINE,imageOffered,
      allowed=::active,system={WakeScreen.systemText(ticket)},
      pixels={WakeScreen.await(ticket,true,::active)?.hasImage==true},local=::scan,
      read={body,canLook->
        stage=words("正在核对页面文字","Checking the screen text")
        client.read(prompt,body,canLook)
      },see={
        stage=words("正在用模型查看唤醒画面","Checking the original screen with the model")
        try{client.see(prompt)}catch(e:WakeVision.Failure){
          if(e.status !in listOf(400,413,415,422))throw e
          null
        }
      })?:return null
    if(!active())return null
    clarifyScreen=result.ask
    return result.text
  }
  fun search(steps:List<GoalStep>,prompt:String,single:Boolean=steps.size==1,
             current:(()->JSONObject?)?=null):List<PublicPage>{
    checkLive()
    val started=SystemClock.elapsedRealtime()
    val interactive=scheduledGuard==null && !offline && current!=null
    val queries=steps.map{if(interactive)PublicSearch.planned(it,prompt) else PublicSearch.query(it,prompt,single)}
      .distinct()
    val pages=lookup.discover(queries){done,count->
      stage=when {
        done==count -> words("正在核对查询结果","Checking results")
        count==1 -> words("正在检索 "+queries.first().source,"Searching public sources")
        else -> words("查询公开资料 · $done/$count","Searching public sources · $done/$count")
      }
    }.also{checkLive()}
    if(!interactive || current==null || queries.none{it.objective!=null})return pages
    val engine=TaskResearch.Online(searchRoute){checkLive();current()}
    webReview=engine
    return try{
      checkLive()
      stage=words("正在核对检索结果","Reviewing search results")
      val left=65_000L-(SystemClock.elapsedRealtime()-started)
      val answer=TaskResearch.reviewAll(queries,pages,engine,left,searchEvents,{
        stage=words("正在补查并核对来源","Checking additional sources")
      },{searchRecovered=true})
      searchRecorded=searchEvents!=null
      checkLive()
      answer
    }finally{
      webReview=null
      engine.cancel()
      meter.add(engine.performance())
    }
  }
}
