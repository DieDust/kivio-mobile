package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime

class ClockValueTest {
  @Test fun timerUsesOneGroundedDurationEvenWhenTheModelOmitsOrReformatsItsQuote(){
    fun resolve(goal:String,model:String):GoalStep{
      val plan=GoalPlan.decode(model)
      return ClockValue.bind(plan,goal,plan.steps.single().objective).steps.single()
    }
    val seconds="""{"tool":"timer","duration_seconds":900}"""
    for(goal in listOf("帮我计时15分钟","我都说了帮我计时15分钟","倒计时１５分钟","计时十五分钟","Start a timer for fifteen minutes.")){
      val step=resolve(goal,seconds)
      assertEquals(goal,"timer",step.tool)
      assertEquals(900,ClockValue.seconds(step.value))
    }
    val goal="帮我计时15分钟"
    for(quote in listOf("","15 分钟","计时15分钟","900秒","15","十五分钟")){
      val raw="""{"tool":"timer","value":"15","objective":"$quote","timeLocale":"zh_CN"}"""
      assertEquals(quote,GoalStep("timer",value="15"),resolve(goal,raw))
    }
    for(raw in listOf("""{"tool":"timer","value":"900s"}""",
        """{"tool":"timer","duration_seconds":900,"value":"15"}""",
        """{"tool":"timer","duration_seconds":"900","objective":"15分钟"}""")){
      assertEquals(GoalStep("timer",value="15"),resolve(goal,raw))
    }
    for(bad in listOf("0","-5","900.1","900s","60000","null","true")){
      assertTrue(bad,runCatching{GoalPlan.decode("""{"tool":"timer","duration_seconds":$bad}""")}.isFailure)
    }
    assertTrue(runCatching{GoalPlan.decode("""{"tool":"timer","value":"1","duration_seconds":900}""")}.isFailure)
    for(other in listOf("帮我计时","计时0.15分钟","15分钟还是10分钟","计时15分钟10秒","先等5分钟，再计时15分钟",
      "倒计时-15分钟","15 minutes or fifteen minutes","1 15分钟","计时5分钟")){
      assertEquals(other,"ask",resolve(other,seconds).tool)
    }
    assertEquals("ask",resolve(goal,"""{"tool":"timer","value":"15","objective":"5分钟"}""").tool)
    assertEquals("ask",resolve(goal,"""{"tool":"timer","value":"15s"}""").tool)
    assertEquals("chat",resolve(goal,"""{"tool":"chat"}""").tool)
    assertNull(PlanSequence.timer(GoalStep("timer",value="15"),goal,null))
  }
  @Test fun oneRequestedTimeCannotBePickedOutOfAListOrAnInvalidCompound(){
    val p=GoalPlan(listOf(GoalStep("timer")))
    for((goal,quote) in listOf(
      "定3分钟还是8分钟还没想好" to "3分钟",
      "别设4秒，4秒还不够" to "4秒",
      "set a timer for 0 hours, 4 minutes and 18 seconds" to "4 minutes and 18 seconds",
      "计时0.5小时，30秒" to "30秒",
      "Start a 1 minute, 20 second countdown" to "1 minute")){
      assertEquals(goal,"ask",ClockValue.bind(p,goal,quote).steps.single().tool)
    }
    assertEquals("80s",ClockValue.argument("timer","Start a 1 minute and 20 second countdown","1 minute and 20 second"))
    assertEquals("30s",ClockValue.argument("timer","提醒我30秒后","30秒后"))
    assertEquals("120",ClockValue.argument("timer","Give me two hours.","two hours"))
    assertNull(ClockValue.argument("timer","3 minutes or 4 minutes","4 minutes"))
  }

  @Test fun doNotDropAnUnsupportedOrConflictingDayOrTime(){
    val p=GoalPlan(listOf(GoalStep("alarm")))
    val now=LocalDateTime.of(2026,12,21,2,20)
    for((original,expected) in mapOf("周四九点" to "09:00","星期一七点半" to "07:30","下周二下午三点" to "15:00")){
      val request="提醒我"+original+"出发"
      assertEquals(listOf(original),ClockValue.spans("alarm",request))
      assertEquals(expected,ClockValue.argument("alarm",request,original))
      assertEquals("ask",ClockValue.bind(p,request,original,now).steps.single().tool)
    }
    for((goal,quote) in listOf("明天还是今天早上7点" to "今天早上7点",
      "早上7点还是8点起床" to "早上7点",
      "12月24号早上7点" to "早上7点",
      "Wake me up at 7 am on Sunday" to "7 am",
      "Wake me up on Dec 24 at 7 am" to "7 am",
      "Wake me on 2026-12-24 at 7 am" to "7 am")){
      assertEquals(goal,"ask",ClockValue.bind(p,goal,quote,now).steps.single().tool)
    }
    assertEquals("alarm",ClockValue.bind(p,"May I have an alarm at 7 am?","7 am",now).steps.single().tool)
  }

  @Test fun spokenDurationsKeepTheOriginalQuoteAndNeverTakeTheLastFewWordsOfANumber(){
    for((quote,expected) in mapOf("four minutes" to "4","Twenty-Five seconds" to "25s",
      "one minute and forty two seconds" to "102s","two hours 3 minutes" to "123",
      "fifteen minutes" to "15","NINETY NINE MINUTES" to "99")){
      val goal="Please set a timer for $quote instead."
      assertEquals(goal,listOf(quote),ClockValue.spans("timer",goal))
      assertEquals(goal,expected,ClockValue.quoted("timer",goal,quote))
    }
    for((goal,quote) in listOf("one hundred and four minutes" to "four minutes",
      "twenty-five minutes" to "five minutes","someone minute" to "one minute",
      "one minute and ten seconds" to "one minute","two hours five minutes" to "five minutes",
      "nine minutes and a half" to "nine minutes","minus six seconds" to "six seconds",
      "one point five minutes" to "five minutes","-20 seconds" to "20 seconds")){
      assertNull(goal,ClockValue.quoted("timer",goal,quote))
    }
    assertTrue(ClockValue.spans("timer","one hundred and four minutes").isEmpty())
    assertNull(ClockValue.quoted("timer","four minutes","4 minutes"))
    assertNull(ClockValue.quoted("alarm","four minutes","four minutes"))
  }
  @Test fun aClockModelCanOnlySelectVerbatimCompleteArgumentsOrAbstain(){
    val timer="Set a timer for 35 seconds."
    assertEquals(listOf("35 seconds"),ClockValue.spans("timer",timer))
    assertEquals("35s",ClockValue.quoted("timer",timer,"35 seconds"))
    assertNull(ClockValue.quoted("timer",timer,"35 s"))
    assertEquals("35s",ClockValue.bind(GoalPlan(listOf(GoalStep("timer"))),timer,
      ClockValue.spans("timer",timer).single()).steps.single().value)
    assertEquals(listOf("明早七点"),ClockValue.spans("alarm","设个明早七点的闹钟"))
    assertEquals(listOf("晚上九点钟"),ClockValue.spans("alarm","定个晚上九点钟的闹钟"))
    assertEquals("21:00",ClockValue.quoted("alarm","定个晚上九点钟的闹钟","晚上九点钟"))
    assertEquals(listOf("7:15 pm"),ClockValue.spans("alarm","Set the alarm at 7:15 pm."))
    assertNull(ClockValue.quoted("alarm","Set it for 7:15 pm.","7:15"))
    assertNull(ClockValue.quoted("alarm","Set it for 7:15.5.","7:15"))
    for (q in listOf("1 minute 45 seconds","1 minute and 45 seconds")){
      assertEquals(listOf(q),ClockValue.spans("timer",q))
      assertEquals("105s",ClockValue.quoted("timer",q,q))
      assertNull(ClockValue.quoted("timer",q,"45 seconds"))
      assertNull(ClockValue.quoted("timer",q,"1 minute"))
    }
    assertEquals(listOf("10秒","二分钟"),ClockValue.spans("timer","把10秒改为二分钟"))
    assertTrue(ClockValue.spans("timer","计时0.5分钟").isEmpty())
    assertTrue(ClockValue.spans("timer","稍后提醒我").isEmpty())
    assertTrue(ClockValue.spans("chat","10秒后").isEmpty())
    assertEquals(listOf("15秒"),ClockValue.spans("timer","用 15秒 \" | \"anything\""))
  }

  @Test fun elapsedTimeRespectsUnitsAndKeepsOldMinutes() {
    assertEquals(300,ClockValue.seconds("5"))
    assertEquals(5,ClockValue.seconds("5s"))
    assertEquals("1 分钟 30 秒",ClockValue.timerLabel("90s"))
    assertEquals("5 分钟",ClockValue.timerLabel("5"))
    assertEquals("20 秒",ClockValue.timerLabel("20s"))
    for((literal,expected) in mapOf("90秒" to 90,"二十五分钟" to 1500,"一分二十秒" to 80,
      "1小时30分钟" to 5400,"半个小时" to 1800,"一分半" to 90,"10 minutes" to 600,
      "60 seconds" to 60,"2 min 5 sec" to 125,"九十秒钟" to 90,"1 分 5 秒" to 65)){
      val field=ClockValue.quoted("timer","请帮忙计时 "+literal,literal)
      assertEquals(literal,expected,ClockValue.seconds(checkNotNull(field){literal}))
    }
    for(text in listOf("0","0s","-10s","300m","1000","30.5","100000s","999999999999s","60sx","s")){
      assertTrue(text,runCatching{ClockValue.seconds(text)}.isFailure)
    }
    assertEquals("90s",GoalPlan.decode("""{"tool":"timer","value":"90s"}""").steps.single().value)
    assertEquals("90s",LocalGoal.decode("设置计时器：90秒","计时90秒",emptyList()){""}.steps.single().value)
  }

  @Test fun verifyAClockReadingWithoutInventingMinutesOrAMPM(){
    for((literal,expected) in mapOf("晚上八点半" to "20:30","明天早上六点" to "06:00",
      "下午3点" to "15:00","凌晨一点" to "01:00","早晨7点半" to "07:30","5:15 pm" to "17:15",
      "12:01 AM" to "00:01","明天下午三点一刻" to "15:15","十点零五" to "10:05",
      "中午十二点" to "12:00","20：19" to "20:19","22:03" to "22:03")){
      assertEquals(literal,expected,ClockValue.quoted("alarm","叫我起床，"+literal,literal))
    }
    assertEquals("19:30",ClockValue.quoted("alarm","明晚7点半设个闹钟","7点半"))
    assertNull(ClockValue.quoted("alarm","七点半设个闹钟","七点"))
    assertNull(ClockValue.quoted("alarm","七点半设个闹钟","19:30"))
    for(text in listOf("24:00","七点六十分","1点80分","17:92","-","周三","一分二十秒","1:20pm noon"))
      assertNull(text,ClockValue.quoted("alarm",text,text))
  }

  @Test fun singleAlarmMustReallyMatchTheRequestedDayAndTime(){
    val morning=LocalDateTime.of(2026,12,20,3,12)
    val late=morning.plusHours(18)
    fun resolve(goal:String,quote:String,now:LocalDateTime,day:String=""):GoalStep{
      val plan=GoalPlan(listOf(GoalStep("alarm",target=day,value="00:00")))
      return ClockValue.bind(plan,goal,quote,now).steps.single()
    }
    val goal="帮忙在明晚7点半设个闹钟"
    assertEquals("ask",resolve(goal,"明晚7点半",morning).tool)
    assertEquals("ask",resolve(goal,"7点半",morning).tool)
    assertEquals("ask",resolve("明天，七点半叫我","七点半",morning).tool)
    assertEquals("ask",resolve("周三早上七点半叫我","七点半",morning,"周三").tool)
    assertEquals("ask",resolve("周三早上七点半叫我","七点半",morning).tool)
    assertEquals("ask",resolve("今天早上七点","今天早上七点",late).tool)
    assertEquals("ask",resolve("今天早上七点","七点",morning,"明天").tool)
    assertEquals("ask",resolve("please wake me tomorrow at 7 am","7 am",morning).tool)
    assertEquals("07:00",resolve("please wake me tomorrow at 7 am","tomorrow at 7 am",late).value)
    assertEquals("ask",resolve("Wake me the day after tomorrow at 7 am","7 am",late,"tomorrow").tool)
    assertEquals("07:30",resolve("今天早上七点半叫醒我","今天早上七点半",morning,"今天早上").value)
    assertEquals("ask",resolve("今天早上七点半叫醒我","今天早上七点半",late,"今天早上").tool)
    assertEquals("ask",resolve("今天明天七点半","七点半",late,"今天明天").tool)
    val ok=resolve(goal,"7点半",late,"明晚")
    assertEquals("alarm",ok.tool)
    assertEquals("19:30",ok.value)
    assertEquals("2026-12-21T19:30",ok.target)
    assertEquals(LocalTime.of(19,30),ClockValue.dispatchTime(ok.target,late))
    assertEquals(LocalTime.of(19,30),ClockValue.dispatchTime(ok.target,morning.plusDays(1)))
    assertTrue(runCatching{ClockValue.dispatchTime(ok.target,morning)}.isFailure)
    assertTrue(runCatching{ClockValue.dispatchTime(ok.target,late.plusDays(1))}.isFailure)
    assertTrue(runCatching{ClockValue.dispatchTime("19:30",late)}.isFailure)
    assertEquals("2026-12-20T07:00",resolve("今天早上七点","七点",morning).target)
    assertEquals("2026-12-21T07:00",resolve("早上七点","早上七点",late).target)
    val roundtrip=GoalPlan.decode(GoalPlan(listOf(ok)).encode())
    assertEquals(ok,roundtrip.steps.single())
  }

  @Test fun onlyAcceptACompleteVerbatimArgumentBoundToTheSelectedTool(){
    val plan=GoalPlan(listOf(GoalStep("timer",value="90")))
    assertEquals("90s",ClockValue.bind(plan,"请计时90秒","90秒").steps.single().value)
    assertEquals("ask",ClockValue.bind(plan,"请计时90秒","90分钟").steps.single().tool)
    assertEquals("ask",ClockValue.bind(plan,"计时一分二十秒","二十秒").steps.single().tool)
    assertEquals("ask",ClockValue.bind(plan,"计时一分二十秒","一分").steps.single().tool)
    assertEquals("ask",ClockValue.bind(plan,"倒数30秒","0秒").steps.single().tool)
    assertEquals("ask",ClockValue.bind(plan,"计时0.5分钟","5分钟").steps.single().tool)
    assertEquals("ask",ClockValue.bind(plan,"下午七点","下午七点").steps.single().tool)
    val chat=GoalPlan(listOf(GoalStep("chat")))
    assertSame(chat,ClockValue.bind(chat,"帮我翻译计时90秒","90秒"))
  }
}
