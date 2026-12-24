package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class WakeBehaviorTest {
  @Test fun liveModeDoesNotWaitForTheSilenceWindowTwice(){
    assertEquals(2500L,WakeTiming.endpoint(false))
    assertEquals(1000L,WakeTiming.endpoint(true))
    assertEquals(2500L,WakeTiming.afterFinal(100,100,false,true))
    assertEquals(160L,WakeTiming.afterFinal(100,110,true,true))
    assertEquals(160L,WakeTiming.afterFinal(100,3000,true,false))
    assertEquals(800L,WakeTiming.afterFinal(100,300,true,false))
    assertEquals(450L,WakeTiming.afterFinal(0,300,true,false))
    val voice=VoiceSpec("openai","OpenAI",false,"https://example.org/v1","gpt-4o-transcribe")
    fun silence(live:Boolean)=voice.startSession(WakeTiming.endpoint(live)).getJSONObject("session")
      .getJSONObject("audio").getJSONObject("input").getJSONObject("turn_detection").getLong("silence_duration_ms")
    assertEquals(1000L,silence(true))
    assertEquals(2500L,silence(false))
  }

  @Test fun bufferedSpeechAndScreenLimits(){
    assertEquals(2500L,WakeTiming.remaining(100,100))
    assertEquals(1600L,WakeTiming.remaining(100,1000))
    assertEquals(400L,WakeTiming.remaining(100,3100))
    for((w,h) in listOf(720 to 1560,1344 to 2992,3840 to 2160,1440 to 1440)){
      val (a,b)=WakeTiming.size(w,h)
      assertTrue(a<=w && b<=h && maxOf(a,b)<=1600 && minOf(a,b)<=1080)
      assertEquals(w.toDouble()/h,a.toDouble()/b,0.004)
    }
  }
  @Test fun requireExplicitElevatedIdentity(){
    assertEquals("OK",RootCheck.payload("notice\nKIVIO_UID=0\r\nOK"))
    for(s in listOf("0","KIVIO_UID=10","KIVIO_UID=0x","KIVIO_UID=2000\nKIVIO_UID=0","denied"))
      assertNull(RootCheck.payload(s))
  }
  @Test fun planIsDrivenByProviderNotKeywordOrSourceOrder(){
    val raw="""{"steps":[{"tool":"phone","target":"clock","objective":"读秒表"},{"tool":"phone","target":"files","objective":"读取下载目录"}]}"""
    val route=GoalPlan.decode(raw)
    assertEquals(listOf("clock","files"),route.device.map{it.target})
    assertEquals(route,GoalPlan.decode(route.encode()))
    assertEquals("screen_image",GoalPlan.decode("""{"plan":[{"tool":"screen_image"}]}""").steps.single().tool)
    assertTrue(GoalPlan.decode("""{"tool":"chat"}""").device.isEmpty())
    assertEquals("GitHub",GoalPlan.decode("""[{"tool":"search","target":"GitHub","value":"android_world"}]""").steps.single().target)
  }
  @Test fun rejectAnEntirePartialPlanBeforeActing(){
    for(raw in listOf("[]","not json","{}",
      """[{"tool":"phone","target":"clock"},{"tool":"shell"}]""",
      """[{"tool":"search","target":"GitHub","value":"API key"}]""",
      """[{"tool":"search","target":"other","value":"hello"}]""",
      """[{"tool":"alarm","value":"99:99"}]""",
      """[{"tool":"computer"},{"tool":"phone","target":"files"}]"""))
      assertTrue(runCatching{GoalPlan.decode(raw)}.isFailure)
  }
  @Test fun decisionAndChatProvidersShareOneContract(){
    val log=mutableListOf<String>()
    val plan="""{"steps":[{"tool":"screen_text"}]}"""
    for(id in listOf("chat","fast")){
      log.clear()
      assertEquals("screen_text",GoalPlan.decide(id,"chat",{false}){provider,_->log.add(provider);plan}.steps.single().tool)
      assertEquals(listOf(id),log)
    }
    log.clear()
    GoalPlan.decide("fast","chat",{false}){provider,retry->log.add(provider);if(retry!=null)plan else "broken"}
    assertEquals(listOf("fast","chat"),log)
    log.clear()
    assertTrue(runCatching{GoalPlan.decide("fast","chat",{true}){provider,_->log.add(provider);plan}}.isFailure)
    assertTrue(log.isEmpty())
  }
  @Test fun appsBindOnlyToUniqueLocalNamesOrRegisteredFunctions(){
    val a=TargetApp("third.party","Harmonic")
    val installed=listOf(a)
    assertEquals(a,TaskRouter.bind("Harmonic",installed,"Harmonic 前三条"))
    assertNull(TaskRouter.bind("Harmonic",installed,"打开日历"))
    assertNull(TaskRouter.bind("Harmonic",installed+a.copy(packageId="b"),"打开 Harmonic"))
    assertNull(TaskRouter.bind("third.party",installed,"third.party"))
  }
  @Test fun calculatorChoosesPlatformDefaultBeforeGuessingVendorNames(){
    val other=TargetApp("com.android.calculator2","Calculator")
    val system=TargetApp("vendor.math","计算",true)
    val branded=TargetApp("vendor.extra","科学计算器")
    assertEquals(system,CalculatorGoal.resolve(listOf(other,system)))
    assertEquals(branded,CalculatorGoal.resolve(listOf(branded)))
    assertNull(CalculatorGoal.resolve(listOf(branded,branded.copy(packageId="alt"))))
    assertNull(CalculatorGoal.resolve(emptyList()))
  }
  @Test fun requireVerifiedEquationAndLiveOutput(){
    val goal=CalculatorGoal.formula("9*9")!!
    assertEquals("9×9 = 81",goal.summary)
    val page=ObservedPage("org.fossify.math",3,emptyList(),emptyList(),mathInput="9 × 9",mathResult="81")
    assertTrue(goal.verified(page,true))
    assertFalse(goal.verified(page,false))
    assertFalse(goal.verified(page.copy(mathInput="80+1"),true))
    assertFalse(goal.verified(page.copy(mathResult="82"),true))
    assertFalse(goal.verified(page.copy(blocked=true),true))
    assertEquals("2.5×4 = 10",CalculatorGoal.formula("2.5×4")?.summary)
    for(q in listOf("9×9是多少","不要打开计算器算9×9","计算器计算1/0","打开计算器算9×9再发给他",
      "1/0","9×9=81","计算器9*9","9;9","1+2+3"))assertNull(q,CalculatorGoal.formula(q))
  }
  @Test fun changingCounterDoesNotInvalidateUnchangedPauseControl(){
    val t=Control(1,"01:40","TextView","stopwatch_time",false,"0 0 10 20","text")
    val pause=Control(2,"Pause","Button","fab",false,"10 20 30 40","tap")
    val old=ObservedPage("com.android.deskclock",3,listOf(t,pause),emptyList())
    val now=old.copy(nodes=listOf(t.copy(label="01:42"),pause))
    val d=Decision("tap",2)
    assertTrue(now.stillApplies(old,d))
    assertTrue(now.stillApplies(old,Decision("done")))
    assertFalse(now.copy(window=4).stillApplies(old,d))
    assertFalse(now.copy(blocked=true).stillApplies(old,d))
    assertFalse(now.copy(nodes=listOf(t,pause.copy(label="Start"))).stillApplies(old,d))
    assertFalse(now.copy(nodes=now.nodes+pause.copy(id=3)).stillApplies(old,d))
  }
}
