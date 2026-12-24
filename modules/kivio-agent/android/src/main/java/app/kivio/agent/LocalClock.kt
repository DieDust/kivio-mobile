package app.kivio.agent

/** Reconsider a small model's proposed tool before dispatch, never by
 * searching the user's sentence for an app name. A display request cannot
 * supply a timer value or authorize starting an existing timer. */
internal object LocalClock {
  private val purpose=LocalQuestion(
    "读完整要求。分清时钟计时和计算器算数。打开指定页面与设置新计时或闹钟是不同目的。明确不切屏时才选后台。用法、否定、回忆和翻译选不执行。",
    listOf(
      "打开时钟给我看" to "打开时钟",
      "带我去计算器" to "打开计算器",
      "切到时钟里的秒表" to "查看秒表",
      "我要看闹钟列表" to "查看闹钟",
      "切换到计时器" to "查看计时器",
      "给我定个五分钟的计时器" to "创建计时器",
      "设置早晨七点闹钟" to "创建闹钟",
      "如何设置两分钟计时器" to "不执行",
      "在副屏打开计算器" to "后台计算器",
      "在后台查看闹钟列表" to "后台闹钟列表",
      "在副屏打开时钟" to "后台时钟",
      "在后台切到秒表页面" to "后台秒表",
      "后台打开倒计时页" to "后台计时器",
      "打开计时器让我自己定" to "查看计时器",
      "想用一下秒表" to "查看秒表",
      "在时钟里进入闹钟" to "查看闹钟",
      "请不要设三分钟倒计时" to "不执行",
      "不用打开，说明怎么用秒表" to "不执行",
      "把闹钟调出来，让我自己设置" to "查看闹钟",
      "请教我定闹钟" to "不执行",
      "定倒计时" to "创建计时器",
      "请定个闹钟" to "创建闹钟",
      "Start a timer" to "创建计时器",
      "Set my alarm" to "创建闹钟",
      "去计时器页面，不要启动" to "查看计时器",
      "用计算器算2乘6" to "计算",
      "计算 7+9" to "计算",
      "在计算器中输入34÷2" to "计算",
      "Open Calculator and evaluate 2x5" to "计算",
      "Launch my calculator" to "打开计算器",
      "Open my clock" to "打开时钟",
      "Show me the timer page" to "查看计时器",
      "Open the alarms screen" to "查看闹钟",
      "Take me to the stopwatch" to "查看秒表",
      "Set an alarm for 6:00 am" to "创建闹钟",
      "Start a 30 second timer" to "创建计时器",
      "How do I use a timer?" to "不执行",
      "How do I set an alarm for 5:30?" to "不执行",
      "Do not start a countdown." to "不执行"
    ),
    "root ::= \"打开时钟\" | \"打开计算器\" | \"计算\" | \"查看闹钟\" | \"查看计时器\" | \"查看秒表\" | \"不执行\" | \"创建计时器\" | \"创建闹钟\" | \"后台时钟\" | \"后台计时器\" | \"后台秒表\" | \"后台闹钟列表\" | \"后台计算器\"",
    "","目的：")

  private val commit=LocalQuestion(
    "仅用户要求立即设置可执行。条件尚未发生、等事件触发属于有条件。只输入数字交给本人选填写。否定或只讨论问法选禁止。",
    listOf(
      "Set a 5 minute timer." to "现在",
      "Start a 6 minute countdown if I finish work." to "有条件",
      "Do not start the 1 minute countdown." to "禁止",
      "Get the timer ready for 4 minutes. I will hit start." to "填写",
      "If the door closes, set an alarm for 5 pm." to "有条件",
      "Would you set my alarm for 6:00 tomorrow?" to "现在",
      "When I go home, start a timer for ten minutes" to "有条件",
      "Type in 13 seconds without running the timer." to "填写",
      "How can I set a 21 minute timer?" to "禁止",
      "Please start a timer for 7 seconds now." to "现在",
      "Only if I call should you set a timer." to "有条件",
      "Set a 3 minute timer but leave it stopped." to "填写",
      "If the rain stops, start a 13 second timer." to "有条件",
      "Please give me an 8 minute timer." to "现在",
      "Count down twenty seconds" to "现在",
      "Set the timer to 2 minutes, wait before starting." to "填写",
      "Once he comes back, start a 30 minute timer." to "有条件",
      "Start a 10 second timer for me." to "现在",
      "Set a timer for 2 hours, 7 minutes, do not start." to "填写",
      "Stop a timer for 7 minutes" to "禁止",
      "给我设个闹钟，早上七点半" to "现在",
      "我想计时4分钟，怎么开始？" to "禁止",
      "等我喊你再帮我计时20秒" to "有条件",
      "现在给我计时两分半钟" to "现在",
      "先填好14分钟，开始时我自己按" to "填写",
      "如果下雨，定一个16分钟的计时器" to "有条件",
      "设置10秒的计时器" to "现在",
      "你先把倒计时填成8分钟，先不启动" to "填写",
      "把这句话翻成日语：设7秒倒计时" to "禁止",
      "给我定个早上五点的闹铃" to "现在",
      "要是你听到了声音才开始计时15秒" to "有条件",
      "设个27秒倒计时，要怎么弄？" to "禁止",
      "把它改成开始计时11分钟" to "现在",
      "定好2分钟倒计时就停在那里，不用开始" to "填写",
      "早上五点半叫我起床" to "现在",
      "明天要下雨才定下午两点钟的闹钟" to "有条件",
      "我做好准备再计时六十秒" to "有条件"
    ),
    "root ::= \"现在\" | \"有条件\" | \"填写\" | \"禁止\"",
    "","")

  // Binding a duration does not establish that its start condition is met.
  // Only a proposed write reaches this independent veto. It can never turn
  // a refusal, draft, navigation or request for help into a new timer.
  private val trigger=LocalQuestion(
    "此要求是否要等某个事件或条件发生才生效？只说明时长、闹钟时间选直接。有前置条件选等事件。",
    listOf(
      "明早五点叫醒我" to "直接",
      "仅当快递到了，计时4分钟" to "等事件",
      "给我设个闹钟早晨5点" to "直接",
      "计时一分钟" to "直接",
      "等工作做完开始计时20秒" to "等事件",
      "来个九十秒定时器" to "直接",
      "如果他答应了就定个7:00的闹钟" to "等事件",
      "设置九点闹钟" to "直接",
      "给我打开计时器" to "直接",
      "假如我睡着了，给我设闹钟" to "等事件",
      "Set my alarm for 8 am." to "直接",
      "Only if I say go, set a timer." to "等事件",
      "Count down 4 minutes." to "直接",
      "Once the oven is ready start the countdown for me." to "等事件",
      "上午9点叫我起床，定个闹钟。" to "直接",
      "Please set an alarm for 7:55 pm." to "直接",
      "If the mail comes, set a timer." to "等事件",
      "Get me an 8 minute timer please." to "直接",
      "When she is ready, set a five second timer." to "等事件",
      "Start a 32 second timer right now" to "直接",
      "Set a 5 minute timer after I leave." to "等事件",
      "Start a timer for two minutes and ten seconds" to "直接"
    ),
    "root ::= \"直接\" | \"等事件\"",
    "","")

  private val kind=LocalQuestion(
    "确定用户点名的功能。只打开应用选时钟，倒计时选计时器，秒表单列。",
    listOf(
      "只要时钟应用" to "时钟",
      "时钟的秒表" to "秒表",
      "进入倒计时" to "计时器",
      "把计时器打开" to "计时器",
      "秒表给我看一下" to "秒表",
      "带我到时钟" to "时钟",
      "我想用下时钟" to "时钟",
      "只切到秒表，不要启动" to "秒表",
      "去计时器页面先不要计时" to "计时器",
      "请打开时钟" to "时钟",
      "Go to the stopwatch" to "秒表",
      "Switch to the clock app" to "时钟",
      "Show me the countdown timer in my clock" to "计时器",
      "Let me see the stopwatch in Clock" to "秒表",
      "Open Stopwatch in my clock app" to "秒表",
      "Just show me the clock, no alarms" to "时钟"
    ),
    "root ::= \"时钟\" | \"秒表\" | \"计时器\"",
    "","名称：")

  private val displayReview=LocalQuestion(
    "判断用户要求的位置。打开应用、交给自己操作都默认前台。要求副屏、后台、不切走或不打扰才用后台。只询问方法不执行。",
    listOf(
      "在后台打开时钟" to "后台",
      "切到时钟里面的闹钟列表，不要启动" to "前台",
      "副屏看看计时器" to "后台",
      "在后台看看秒表" to "后台",
      "打开计时器让我自己用" to "前台",
      "用小窗看时钟" to "后台",
      "去秒表页面，不需要开始" to "前台",
      "我想自己设闹钟，怎么操作" to "不执行",
      "时钟放到后台去" to "后台",
      "时钟在哪个页面能设置闹钟" to "不执行",
      "帮我调出计时器" to "前台",
      "在后台使用计时器" to "后台",
      "时钟让我用一下" to "前台",
      "在后台打开手机时钟" to "后台",
      "打开音乐，不用切到前台" to "后台",
      "请用小窗打开倒计时" to "后台",
      "想定上午8点的闹钟从哪里设置" to "不执行",
      "想用10秒计时要去哪里设置" to "不执行",
      "Let me have the timers page" to "前台",
      "Open the clock on the secondary screen" to "后台",
      "Open stopwatch, leave it stopped" to "前台",
      "Show my alarms in the background" to "后台",
      "How to view my alarms?" to "不执行"
    ),
    "root ::= \"后台\" | \"前台\" | \"不执行\"",
    "","")

  private fun one(step:GoalStep)=GoalPlan(listOf(step))
  private fun clarify(english:Boolean)=one(GoalStep("ask",value=if(english)"Open the clock or set a time? Nothing has changed." else "想打开时钟页面，还是需要新设置时间？尚未更改时钟。"))
  private fun chat()=one(GoalStep("chat"))
  private fun draft(tool:String,english:Boolean)=one(GoalStep("ask",value=if(tool=="timer")
    if(english)"The system timer may start immediately. Shall I just open the timer page? Nothing has started." else "系统计时器可能直接开始计时。只打开页面让你填写吗？尚未启动。"
    else if(english)"A new alarm may turn on immediately. Shall I just open the alarm list? No alarm was set." else "系统闹钟可能直接启用。只打开闹钟列表让你填写吗？尚未设置。"))

  // An exact source span is cheaper and stronger than converting the
  // planner's invented time back to text. Multiple spans never get merged.
  private fun create(tool:String,goal:String,quotes:List<String>,english:Boolean,select:(LocalQuestion)->String):GoalPlan {
    val plan=ClockValue.bind(one(GoalStep(tool)),goal,quotes.singleOrNull().orEmpty(),defaultEnglish=english)
    // Skip an inference when even an unambiguous instruction to proceed
    // could not resolve the value, calendar day or unit.
    if(plan.steps.single().tool=="ask")return plan
    return when(select(commit.copy(input=goal))){
      "禁止","有条件"->chat()
      "填写"->draft(tool,english)
      "现在"->when(select(trigger.copy(input=goal))){
        "直接"->plan
        "等事件"->chat()
        else->clarify(english)
      }
      else->clarify(english)
    }
  }

  fun candidate(code:String):Boolean = code.startsWith("设置计时器：") || code.startsWith("设置闹钟：") ||
    listOf("打开","在后台打开","操作","在后台操作").any{prefix->
      code.startsWith(prefix) && code.removePrefix(prefix).lowercase() in setOf("时钟","计算器","clock","calculator")
    }

  fun review(code:String,goal:String,select:(LocalQuestion)->String,english:Boolean=false,math:()->GoalPlan):GoalPlan {
    require(candidate(code))
    // If the proposed time has no evidence in the request, re-evaluate the
    // destination instead. The model may have meant "go to the timers page".
    val proposed=when {
      code.startsWith("设置计时器：")->"timer"
      code.startsWith("设置闹钟：")->"alarm"
      else->null
    }
    val times=mutableMapOf<String,List<String>>()
    fun evidence(tool:String)=times.getOrPut(tool){ClockValue.spans(tool,goal)}
    if(proposed!=null && evidence(proposed).isNotEmpty())return create(proposed,goal,evidence(proposed),english,select)
    val decision=select(purpose.copy(input=goal))
    val isolated=code.startsWith("在后台")
    // A request for a different tab or for a stopped clock is not by
    // itself a request to run on another display. Resolve disagreement
    // before dispatch, never promote an isolated action to the main screen.
    val display=when {
      isolated->"background"
      !decision.startsWith("后台")->"visible"
      else->when(select(displayReview.copy(input=goal))){
        "后台"->"background"
        "前台"->"visible"
        "不执行"->return chat()
        else->return clarify(english)
      }
    }
    fun open(name:String)=one(GoalStep("open",name,surface=display))
    fun page(name:String)=one(GoalStep("phone","clock",name,surface=display))
    return when(decision){
      "打开时钟","后台时钟"->open("clock")
      "打开计算器","后台计算器"->open("calculator")
      "查看闹钟","后台闹钟列表"->page("alarms")
      "查看秒表","后台秒表"->page("stopwatch")
      "查看计时器","后台计时器"->{
        // A generic Clock launch and a timer tab disagree about scope.
        // Resolve only that disagreement, leaving the display constraint intact.
        if(code.endsWith("时钟") || code.endsWith("clock",true) || decision=="后台计时器")when(select(kind.copy(input=goal))){
          "时钟"->open("clock")
          "计时器"->page("timers")
          "秒表"->page("stopwatch")
          else->clarify(english)
        }else page("timers")
      }
      "计算"->math()
      "创建计时器","创建闹钟"->{
        if(isolated)return clarify(english)
        val tool=if(decision=="创建计时器")"timer" else "alarm"
        create(tool,goal,evidence(tool),english,select)
      }
      "不执行"->{
        // A read-only decision can only be narrowed to a clarification.
        // Never let a contradictory second inference initiate a write.
        val type=listOf("timer","alarm").firstOrNull{evidence(it).isNotEmpty()}
        if(type!=null && select(commit.copy(input=goal))=="填写")draft(type,english) else chat()
      }
      else->clarify(english)
    }
  }
}
