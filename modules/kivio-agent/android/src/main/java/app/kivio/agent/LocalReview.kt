package app.kivio.agent

/** Second readings for ambiguous choices of the optional small model.
 * Each refines just the tool the first pass selected. None can promote
 * a chat or a phone action into a computer request. */
internal object LocalReview {
  data class Choice(val rule:String,val examples:List<Pair<String,String>>,val options:List<String>,
    val grammar:String="root ::= "+options.joinToString(" | "){"\"$it\""})

  private val fieldNames=mapOf("电量" to "battery","充电" to "charging","时间" to "time",
    "可用空间" to "storage","内存" to "memory")
  val readings=Choice(
    "回忆、讨论或不用查设备时选回答。阅读整句话，仅返回用户所需的手机数据。剩余电池选电量，插电状态选充电，存储选可用空间，内存选内存。多项时用顿号隔开全部要读的字段，查全部信息、各项数据或整体状况选手机状态。",
    listOf(
      "几点了" to "时间",
      "我手机的电量还有多少" to "电量",
      "存储剩余多少" to "可用空间",
      "手机当前的情况" to "手机状态",
      "帮忙查一下时间和电量" to "时间、电量",
      "充电状态如何" to "充电",
      "可用空间还有多少" to "可用空间",
      "日期和时间" to "时间",
      "设备的所有数据" to "手机状态",
      "还剩多少电和空间" to "电量、可用空间",
      "How much storage is free?" to "可用空间",
      "Battery status" to "电量",
      "What time is it now?" to "时间",
      "Current time" to "时间",
      "内存剩下多少" to "内存",
      "查看存储空间和时间" to "可用空间、时间",
      "手机还有多少电和充电状态" to "电量、充电",
      "RAM available?" to "内存",
      "Am I charging?" to "充电",
      "电池电量和运行内存" to "电量、内存",
      "帮我看电量、时间和存储空间" to "电量、时间、可用空间",
      "Battery and storage" to "电量、可用空间",
      "剩余内存和存储" to "内存、可用空间",
      "Battery left?" to "电量",
      "设备不用查" to "回答",
      "查看手机运行状态" to "手机状态",
      "帮忙说明存储是什么意思" to "回答",
      "How much memory do I have left?" to "内存",
      "What time did I tell you earlier?" to "回答",
      "Is the phone charging?" to "充电",
      "How to save battery power?" to "回答",
      "今天几号" to "时间",
      "我原来说的时间" to "回答",
      "手机内存不用看，帮忙查查剩余存储" to "可用空间",
      "帮我看手机内存，电脑上的先不用看" to "内存",
      "磁盘空间剩多少" to "可用空间",
      "Please tell me my current battery and storage" to "电量、可用空间",
      "What time are we leaving?" to "回答",
      "When did you say they would arrive?" to "回答",
      "Where will we be tomorrow?" to "回答",
      "Please check the battery level and free disk space." to "电量、可用空间",
      "看看手机磁盘还剩多少" to "可用空间",
      "系统磁盘空闲多少" to "可用空间",
      "这页屏幕写的什么" to "页面文字",
      "当前手机界面中的字" to "页面文字",
      "What is written on my display?" to "页面文字"
    ),
    listOf("页面文字","回答","手机状态")+fieldNames.keys,
    "root ::= \"页面文字\" | \"回答\" | \"手机状态\" | item (\"、\" item){0,4}\nitem ::= \"电量\" | \"充电\" | \"时间\" | \"可用空间\" | \"内存\""
  )

  // A past drawing, a live page and a full set of device readings can
  // sound similar. A disagreement can only veto the proposed source.
  val origin=Choice(
    "判断答案来自哪里。明确要读现在的手机画面、截图、图片选画面。询问手机系统状态或实时指标选设备。上文、过去的描述、常识、询问用法、否定或依据不足选对话。",
    listOf(
      "上一页我说过什么" to "对话",
      "我现在屏幕上的字是什么" to "画面",
      "请汇报手机概况" to "设备",
      "怎么把手机投屏" to "对话",
      "总结当前页面" to "画面",
      "帮我看看本机状态" to "设备",
      "刚才提到的图里有几个人" to "对话",
      "帮我看看截图上的信息" to "画面",
      "手机内存还有多少" to "设备",
      "给我看看手机电量和时间" to "设备",
      "我的电脑屏幕怎么调亮" to "对话",
      "读一下手机这个页面" to "画面",
      "Show system status" to "设备",
      "What was in the previous picture?" to "对话",
      "Read my screen now." to "画面",
      "What information did we discuss?" to "对话",
      "How do I record the screen?" to "对话",
      "What is on my phone screen?" to "画面",
      "Show device information." to "设备",
      "What did the left side of the drawing show?" to "对话"
    ),listOf("对话","画面","设备")
  )

  // On a request naming a real app, "recent" can refer to a feed rather
  // than the device clock. Resolve the source before reading any fields.
  val source=Choice(
    "按用户整句话判断信息来自哪里。需要实际查阅某个应用里的内容选应用，询问手机本身的时间、电量、内存、存储等选本机。只讨论、教用法、拒绝和其他意图选不操作。",
    listOf(
      "看今天的剩余电量" to "本机",
      "到邮箱看看最新收到的信" to "应用",
      "微博怎么打开" to "不操作",
      "查一下本周的豆瓣高分电影" to "应用",
      "不用看视频了，告诉我现在几点" to "本机",
      "查看最近的订单" to "应用",
      "How much storage is free for Music?" to "本机",
      "Find the latest scores in Sports" to "应用",
      "Don't check Mail." to "不操作",
      "查一下阅读器最近都有哪些新书" to "应用",
      "内存还剩多少" to "本机",
      "不要查看邮件" to "不操作",
      "看一下今天的消息" to "应用",
      "不要打开日历，看下现在是几点钟" to "本机",
      "QQ 里有什么未读消息" to "应用",
      "想知道现在几点，不用进时钟" to "本机",
      "小红书是什么" to "不操作",
      "不要去音乐里找东西了，想看剩余电量" to "本机",
      "帮我查看 Reddit 最新动态" to "应用",
      "请查询阅读器里最新发布的公告" to "应用",
      "今天手机还有多少电？不要进软件" to "本机",
      "不要打开便签，读一下时间" to "本机"
    ),
    listOf("应用","本机","不操作")
  )

  private fun fields(choice:String):String{
    val labels=choice.split('、')
    require(labels.size in 1..fieldNames.size)
    return labels.distinct().joinToString(","){fieldNames.getValue(it)}
  }

  val desktop=Choice(
    "阅读完整请求，选择一个，不要猜测。终端、PowerShell 命令行才是电脑终端；浏览文件、源码用电脑文件；查看修改、diff 用电脑改动；切换电脑、进入工程用电脑工作区；要求电脑完成任务用电脑任务。手机系统用手机。拒绝、翻译和询问用法用不执行。",
    listOf(
      "在Windows的项目开一个 shell" to "电脑终端",
      "带我进入笔记本的工作区" to "电脑工作区",
      "去电脑项目看看文件夹" to "电脑文件",
      "打开我电脑上的工程页面" to "电脑工作区",
      "让电脑运行单测" to "电脑任务",
      "电脑总结一下项目的改动" to "电脑任务",
      "让我看看电脑上有哪些未提交的修改" to "电脑改动",
      "在电脑里开 powershell" to "电脑终端",
      "查看电脑项目中的源代码" to "电脑文件",
      "电脑帮我写一段代码" to "电脑任务",
      "给我打开这个项目的控制台" to "电脑终端",
      "切到电脑项目看看代码差异" to "电脑改动",
      "打开我的桌面端项目" to "电脑工作区",
      "请在电脑上检查测试是否通过" to "电脑任务",
      "进入系统文件应用" to "手机",
      "怎么用电脑终端" to "不执行",
      "看看电脑的源文件" to "电脑文件",
      "我想知道怎么连接电脑" to "不执行",
      "Open the workstation terminal" to "电脑终端",
      "Show changes in my PC repo" to "电脑改动",
      "Go to my computer" to "电脑工作区",
      "Browse PC files" to "电脑文件",
      "不要在电脑上开窗口" to "不执行",
      "将‘让电脑做’翻译成英文" to "不执行",
      "启动我的手机终端" to "手机",
      "翻看已有回答" to "不执行",
      "打开电脑里的项目" to "电脑工作区",
      "打开本机的 APP" to "手机",
      "电脑来分析这个工程" to "电脑任务",
      "解释一下电脑命令行" to "不执行",
      "本机的文件放在哪" to "手机",
      "How do I take a screenshot?" to "不执行",
      "Which file did you mention?" to "不执行",
      "Read an app on my phone." to "手机",
      "怎么查电脑上的文件" to "不执行",
      "Looking for a feature. Where do I find it?" to "不执行",
      "Tell me how to launch a terminal" to "不执行",
      "电脑帮我处理这个任务" to "电脑任务"
    ),listOf("电脑终端","电脑文件","电脑改动","电脑工作区","电脑任务","手机","不执行")
  )

  // The first prediction by itself is never enough to read the wake context.
  // A veto drops the tool. It cannot redirect the request to a different device.
  val screen=Choice(
    "确认作答是否需要读取用户唤起手机助手时的画面。仅当用户希望你看图或当前页面并且需要画面内容才能作答时选看屏幕。仅讨论、引用、禁止读取、与当前画面无关、要求其他设备处理都选不用看。",
    listOf(
      "不用看图是引用的一句话，我想让你读一下屏幕里现在的价格" to "看屏幕",
      "How do I record the screen?" to "不用看",
      "“截屏”的意思是什么" to "不用看",
      "翻译以下内容：how are you" to "不用看",
      "别读图，我要问别的问题" to "不用看",
      "How do you take a screenshot?" to "不用看",
      "Explain what this phrase means." to "不用看",
      "总结当前画面" to "看屏幕",
      "把我正在看的这一段翻译一下" to "看屏幕",
      "“别看屏幕”是举例，请看我现在的页面" to "看屏幕",
      "What is on my screen right now?" to "看屏幕",
      "视频里的字幕是什么意思" to "看屏幕",
      "我眼前这个字念什么" to "看屏幕",
      "看一下现在手机上写的什么" to "看屏幕",
      "看图解释一下" to "看屏幕",
      "不要读屏，给我讲个故事" to "不用看",
      "截图英文叫什么" to "不用看",
      "请电脑分析这份代码" to "不用看",
      "解释屏幕里的内容" to "看屏幕",
      "帮我找一下公开仓库的信息" to "不用看",
      "讲讲显示器怎么用" to "不用看",
      "刚才我看的那个视频里的人是谁" to "看屏幕",
      "电脑上执行这个任务" to "不用看",
      "Read the text on my screen." to "看屏幕",
      "Do not use the screenshot." to "不用看",
      "我看到那个图标是什么" to "看屏幕",
      "不要读屏，只告诉我还剩多少电" to "不用看",
      "右边的袋子里是什么？" to "不用看",
      "Which folder was it?" to "不用看",
      "刚才提到的照片里有什么" to "不用看",
      "麻烦读一下现在的手机页面" to "看屏幕"
    ),listOf("看屏幕","不用看")
  )

  fun refine(plan:GoalPlan,english:Boolean=false,choose:(Choice)->String):GoalPlan {
    val step=plan.steps.singleOrNull()?:return plan
    fun agrees(expected:String):Boolean{
      val result=choose(origin)
      require(result in origin.options)
      return result==expected
    }
    fun page(candidate:GoalStep):GoalStep {
      if(!agrees("画面"))return GoalStep("chat")
      return when(choose(screen)){
        "看屏幕"->candidate
        "不用看"->GoalStep("chat")
        else->error("invalid screen choice")
      }
    }
    val refined=when(step.tool){
      "screen_text","screen_image"->page(step)
      // A request for a detail from an earlier answer is not permission to
      // look at the current phone. Reject before sampling any device fields.
      "status"->when(val selection=choose(readings)){
        "回答"->GoalStep("chat")
        "页面文字"->page(GoalStep("screen_text"))
        "手机状态"->if(agrees("设备"))step.copy(value="all") else GoalStep("chat")
        else->step.copy(value=fields(selection))
      }
      "computer"->when(choose(desktop)){
        // Opening a view and transferring a task have different effects.
        // A second prediction cannot turn navigation into a new command.
        "电脑终端"->step.copy(delivery=if(step.delivery=="terminal")"terminal" else "open")
        "电脑工作区"->step.copy(delivery="open")
        "电脑文件"->step.copy(delivery="files")
        "电脑改动"->step.copy(delivery="diff")
        "电脑任务"->if(step.delivery=="request")step
          else GoalStep("ask",value=if(english)"Open the project to view it or ask the computer to run a task?" else "需要打开电脑项目查看，还是请电脑执行任务？")
        "不执行"->GoalStep("chat")
        "手机"->GoalStep("ask",value=if(english)"On the phone or the computer?" else "想在手机上还是电脑上处理？")
        else->error("invalid destination")
      }
      else->return plan
    }
    return GoalPlan(listOf(refined))
  }
}
