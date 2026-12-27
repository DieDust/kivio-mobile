package app.kivio.agent

/** Choose the source of an answer before exposing device arguments to a small
 * model. Examples are static and local. Neither the current question nor
 * prior exchanges are part of the reusable model prefix. */
internal object LocalIntent {
  const val rule="先弄清用户需要的结果。对话、翻译、说明、回忆或否定用回答。必须看手机实时数据用查询。要操作设备、读屏、计算或找外部信息用操作。"
  const val grammar="root ::= \"回答\" | \"查询\" | \"操作\""
  val examples=listOf(
    "之前说的时间是几点" to "回答",
    "告诉我此刻几点了" to "查询",
    "我的猫叫什么" to "回答",
    "我手机电量如何" to "查询",
    "你说的电量是多少" to "回答",
    "查一下内存和存储" to "查询",
    "如何修改手机时间" to "回答",
    "充电了吗" to "查询",
    "把这段话翻译成日语" to "回答",
    "看看屏幕上是什么" to "操作",
    "如何打开相册" to "回答",
    "打开相机" to "操作",
    "不要读屏了" to "回答",
    "查一下QQ里的未读消息" to "操作",
    "写一封邮件草稿" to "回答",
    "在计算器里算2+6" to "操作",
    "改成在八点见面" to "回答",
    "帮我计时五分钟" to "操作",
    "总结一下刚才的结果" to "回答",
    "在电脑上查文件" to "操作",
    "我之前提到的地点在哪" to "回答",
    "网上查天气预报" to "操作",
    "请解释内存的作用" to "回答",
    "现在是几月几号" to "查询",
    "查一下手机状态" to "查询",
    "报时" to "查询",
    "查看运存和电量" to "查询",
    "查询存储" to "查询",
    "这张图里有什么" to "操作",
    "读一下此刻屏幕里的文字" to "操作",
    "交给电脑处理" to "操作",
    "现在手机显示几点了" to "查询",
    "我还剩多少电和运行内存呢" to "查询",
    "我想看下时间，还有电量" to "查询",
    "总结当前屏幕" to "操作",
    "旁边的书包里有什么" to "回答",
    "How can I enable voice input?" to "回答",
    "Report the current charge and storage" to "查询",
    "What was his name?" to "回答",
    "How much storage do I have left?" to "查询",
    "How do I check my battery?" to "回答",
    "Battery level now" to "查询",
    "Explain how to set an alarm" to "回答",
    "Read the display" to "操作",
    "Translate this into Chinese." to "回答",
    "Start a timer" to "操作",
    "What year did I say?" to "回答",
    "Time and date please" to "查询",
    "What is the population of Europe?" to "回答",
    "Open the calendar" to "操作",
    "When is our next class?" to "回答",
    "Is the phone charging?" to "查询",
    "What does a CPU do?" to "回答",
    "Free RAM" to "查询"
  )

  private val changes=listOf(
    "不需要了，告诉我怎么设置" to "回答",
    "我改主意了，开个两分钟的计时器" to "操作",
    "改成查一下运行内存" to "查询",
    "Actually, tell me the current time." to "查询",
    "No, just explain it." to "回答",
    "请换成设一个7点的闹钟" to "操作",
    "我想改为看一下时间和电量" to "查询"
  )

  @JvmOverloads
  fun question(goal:String,steering:Boolean=false)=LocalQuestion(rule,examples,grammar,goal,
    extraExamples=if(steering)changes else emptyList())

  // Scope of the local readings vocabulary, including the screen fallback.
  // A generic quantity or comparison alone gives no device field to read.
  // Leave other languages to the normal review rather than forcing a route.
  private val measurement=Regex("""(?i)电[池量源]|充电|剩.*电|多少电|手机|本机|设备|系统|内存|运存|存储|空间|容量|硬盘|磁盘|时间|日期|报时|几点|几月|几号|星期|周几|屏幕|画面|截图|界面|\b(?:battery|power|charg\w*|plugged|device|phone|system|status|memory|ram|storage|space|disk|capacity|time|clock|date|day|screen|display|screenshot)\b""")
  private val otherLanguage=Regex("""[\p{L}&&[^\p{IsHan}a-zA-Z]]""")
  fun hasReadingSubject(goal:String)=otherLanguage.containsMatchIn(goal) || measurement.containsMatchIn(goal)

  // A text request can never reach the action planner. A reading still needs
  // a second, field-specific choice, which may reject a live read altogether.
  fun resolve(choice:String,read:(LocalReview.Choice)->String):GoalPlan?=when(choice){
    "回答"->GoalPlan(listOf(GoalStep("chat")))
    "查询"->LocalReview.refine(GoalPlan(listOf(GoalStep("status"))),choose=read)
    "操作"->null
    else->error("invalid local intent")
  }
}
