package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class DeviceRouteTest {
  private val apps=listOf(TargetApp("com.android.deskclock","Clock"),
    TargetApp("org.example.reader","阅读器"), TargetApp("org.fossify.math","Calculator"))
  private fun direct(step:GoalStep,setup:SetupStep=SetupStep.GET_SERVICE,pref:String="auto")=
    DeviceRoute.direct("我想看看阅读器",GoalPlan(listOf(step)),apps,setup,preference=pref)
  @Test fun aCompletedTurnCannotStealFocusOrOutliveUserConsent() {
    fun can(kind:String="visibleApp",age:Long=0,focused:Boolean=true,unlocked:Boolean=true,
            level:String="sensitive",manual:Boolean=false)=ToolApproval.canHandOff(kind,level,age,focused,unlocked,manual)
    assertTrue(can(age=44999))
    assertFalse(can(age=45000))
    assertFalse(can(age=-1))
    assertFalse(can(focused=false))
    assertFalse(can(unlocked=false))
    assertFalse(can(level="always"))
    assertFalse(can(manual=true))
    assertFalse(can("timer"))
    assertTrue(can("timer",level="full"))
    for(kind in listOf("root","permissions","accessibility","shizuku","background","app","stopTask","install")) {
      assertFalse(can(kind,level="full"))
    }
  }

  @Test fun explicitForegroundOpenDoesNotRequireSpecialPrivileges(){
    for(setup in SetupStep.values()){
      val result=direct(GoalStep("open","clock",surface="visible"),setup)!!.getJSONObject("action")
      assertEquals("visibleApp",result.getString("kind"))
      assertEquals("com.android.deskclock",result.getString("value"))
      assertFalse(result.getBoolean("manual"))
    }
    assertEquals("org.example.reader",direct(GoalStep("open","阅读器",surface="visible"))!!.getJSONObject("action").getString("value"))
    for(target in listOf("org.example.reader","ClockX","http://example.invalid","系统设置")){
      assertFalse(direct(GoalStep("open",target))!!.has("action"))
    }
  }
  @Test fun handOffOpenUnlessThePlannerExplicitlyChoseBackground(){
    for(surface in listOf("","auto","visible"))for(s in SetupStep.values()){
      val response=direct(GoalStep("open","clock",surface=surface),s)!!
      assertEquals("visibleApp",response.getJSONObject("action").getString("kind"))
      assertFalse(response.has("visibleApps"))
      assertFalse(response.has("setupStep"))
    }
  }
  @Test fun autoUsesIsolationWhenReadyAndOnlyOffersTheMainScreenAfterServiceLoss(){
    for(surface in listOf("","auto"))for(tool in listOf("phone","calculate")){
      val step=if(tool=="phone")GoalStep(tool,"clock","timers",surface=surface)
        else GoalStep(tool,"calculator","8*8",surface=surface)
      val plan=GoalPlan(listOf(step))
      for(s in SetupStep.values()){
        val response=DeviceRoute.direct("请帮我查一下",plan,apps,s,SetupStep.READY)
        if(s==SetupStep.READY){assertNull(response);continue}
        assertTrue(response!!.has("visibleApps"))
        val action=response.getJSONObject("action")
        assertEquals("onScreen",action.getString("kind"))
        assertTrue(action.getBoolean("manual"))
        assertFalse(ToolApproval.canHandOff("onScreen","full",50,true,true,action.getBoolean("manual")))
        val setup=direct(step,s)!!
        assertEquals("CONTROLS",setup.getString("setupStep"))
        assertTrue(setup.getJSONObject("action").getBoolean("manual"))
        if(tool=="calculate")assertTrue(setup.getString("text").contains("64"))
      }
    }
  }
  @Test fun userPreferenceIsNotPermissionToMoveAnExplicitlyIsolatedTask(){
    val clock=GoalStep("phone","clock","stopwatch")
    fun check(step:GoalStep,pref:String,s:SetupStep=SetupStep.READY)=
      DeviceRoute.direct("查看秒表",GoalPlan(listOf(step)),apps,s,SetupStep.READY,preference=pref)
    for(pref in listOf("auto","visible","background")){
      assertNull(check(clock.copy(surface="background"),pref))
      assertFalse(check(clock.copy(surface="background"),pref,SetupStep.GET_SERVICE)!!.has("visibleApps"))
      val explicit=check(clock.copy(surface="visible"),pref)!!
      assertFalse(explicit.getJSONObject("action").getBoolean("manual"))
      assertTrue(explicit.has("visibleApps"))
    }
    assertFalse(check(clock,"visible")!!.getJSONObject("action").getBoolean("manual"))
    assertNull(check(clock,"auto"))
    val request=GoalPlan(listOf(GoalStep("phone","阅读器","inspect",objective="读最新一条")))
    val once=DeviceRoute.direct("帮我看看阅读器",request,apps,SetupStep.GET_SERVICE,SetupStep.READY,
      ScreenSharing("demo","once"),"visible")!!
    assertTrue(once.getJSONObject("action").getBoolean("manual"))
    assertTrue(once.getString("text").contains("demo"))
  }

  @Test fun backgroundPreferenceUsesTheSecondaryDisplayOrOffersSetupOnly(){
    for(surface in listOf("","auto","background")){
      for(tool in if(surface=="background") listOf("open","phone") else listOf("phone")){
        val step=GoalStep(tool,"clock",if(tool=="phone")"timers" else "",surface=surface)
        for(s in SetupStep.values()){
          val response=DeviceRoute.direct("打开时钟",GoalPlan(listOf(step)),apps,s,SetupStep.READY,preference="background")
          if(s==SetupStep.READY) assertNull(response)
          else{
            assertNotNull(response)
            assertFalse(response!!.has("visibleApps"))
            response.optJSONObject("action")?.let{
              assertEquals("prepareTask",it.getString("kind"))
              assertTrue(it.getBoolean("manual"))
            }
          }
        }
      }
    }
  }
  @Test fun backgroundOnlyNeverStealsForeground(){
    for(tool in listOf("open","phone")){
      val step=GoalStep(tool,"clock",surface="background")
      for(s in SetupStep.values()){
        val result=direct(step,s)
        if(s==SetupStep.READY)assertNull(result) else {
          assertNotNull(result)
          val action=result!!.optJSONObject("action")?:continue
          assertNotEquals("visibleApp",action.optString("kind"))
          assertTrue(action.getBoolean("manual"))
        }
      }
    }
    assertNull(direct(GoalStep("phone","clock"),SetupStep.READY))
    assertTrue(direct(GoalStep("phone","clock"))!!.getJSONObject("action").getBoolean("manual"))
    assertFalse(ToolApproval.automatic("phoneSetup","full"))
    assertFalse(ToolApproval.automatic("notifications","full"))
    assertFalse(ToolApproval.automatic("visibleApp","always"))
    assertTrue(ToolApproval.automatic("visibleApp","sensitive"))
    assertFalse(ToolApproval.automatic("alarm","sensitive"))
    assertTrue(ToolApproval.automatic("alarm","full"))
  }
  @Test fun calculatorFallbackReportsOnlyLocalResult(){
    val step=GoalStep("calculate",value="9*9")
    assertNull(direct(step,SetupStep.READY))
    val result=direct(step,pref="background")!!
    assertTrue(result.getString("text").contains("81"))
    assertEquals("GET_SERVICE",result.getString("setupStep"))
    val unavailable=DeviceRoute.direct("计算",GoalPlan(listOf(step)),emptyList(),SetupStep.READY)!!
    assertTrue(unavailable.getString("text").contains("未操作"))
    assertFalse(unavailable.getBoolean("completed"))
    assertFalse(direct(step.copy(value="9;123"))!!.optString("text").contains("81"))
  }
  @Test fun explicitCalculatorVerificationCanContinueAfterGrantWithoutOpeningInFront(){
    val step=GoalStep("calculate","calculator","17*23",surface="background")
    for(setup in SetupStep.values()){
      val result=direct(step,setup)
      if(setup==SetupStep.READY){ assertNull(result);continue }
      assertTrue(result!!.getString("text").contains("391"))
      if(setup==SetupStep.UNSUPPORTED) assertFalse(result.has("action"))
      else {
        assertEquals(setup.name,result.optString("setupStep"))
        assertEquals("prepareTask",result.getJSONObject("action").getString("kind"))
        assertTrue(result.getJSONObject("action").getBoolean("manual"))
      }
    }
    assertFalse(DeviceRoute.direct("算一下",GoalPlan(listOf(step)),emptyList(),SetupStep.LINK)!!.has("action"))
    for(surface in listOf("","auto")) {
      for(setup in SetupStep.values()){
        val fallback=direct(step.copy(surface=surface),setup,"background")
        if(setup==SetupStep.READY){assertNull(fallback);continue}
        assertTrue(fallback!!.getString("text").contains("391"))
        if(setup==SetupStep.UNSUPPORTED)assertFalse(fallback.getBoolean("completed"))
        else {
          assertEquals(setup.name,fallback.getString("setupStep"))
          assertEquals("prepareTask",fallback.getJSONObject("action").getString("kind"))
          assertTrue(fallback.getJSONObject("action").getBoolean("manual"))
          assertFalse(fallback.has("visibleApps"))
        }
      }
    }
  }

  @Test fun failedBindingDoesNotTrainASkillOrClaimCompletion(){
    val missing=direct(GoalStep("open","Unavailable"),SetupStep.READY)!!
    assertFalse(missing.getBoolean("completed"))
    assertFalse(missing.has("action"))
    val plan=GoalPlan(listOf(GoalStep("open","clock",surface="background"),
      GoalStep("open","calculator",surface="visible")))
    val conflict=DeviceRoute.direct("处理两项",plan,apps,SetupStep.READY)!!
    assertFalse(conflict.getBoolean("completed"))
    assertFalse(conflict.has("action"))
  }

  @Test fun setupRetainsAValidatedBackgroundChoiceIncludingNegativeConstraints(){
    val step=GoalStep("open","clock",surface="background")
    for(q in listOf("在后台打开时钟，不要打断我","别看主屏，后台打开时钟","请查时钟，不用动我当前的应用","Open the clock without interrupting me")){
      assertTrue(TaskRouter.accepts(q))
      val blocked=DeviceRoute.direct(q,GoalPlan(listOf(step)),apps,SetupStep.START_SERVICE)!!
      assertEquals("START_SERVICE",blocked.getString("setupStep"))
      assertEquals("prepareTask",blocked.getJSONObject("action").getString("kind"))
      assertTrue(blocked.getJSONObject("action").getBoolean("manual"))
      assertNull(DeviceRoute.direct(q,GoalPlan(listOf(step)),apps,SetupStep.READY))
    }
    assertFalse(TaskRouter.accepts("  "))
    assertFalse(TaskRouter.accepts("a".repeat(8001)))
    assertFalse(TaskRouter.accepts("abc\u0000def"))
  }

  @Test fun computerHandoffPreservesTheEntireOriginalInstruction(){
    val q="我写的那个 Kivio 项目，在 Studio 上打开终端就行，别运行命令。"
    val plan=GoalPlan.decode("""{"tool":"computer","target":"Kivio","entity":"project","machine":"Studio","delivery":"terminal"}""")
    assertEquals(plan,GoalPlan.decode(plan.encode()))
    val value=plan.steps.single().handoff(q)
    assertEquals(q,value.getString("prompt"))
    assertEquals("terminal",value.getString("delivery"))
    assertFalse(value.has("value"))
    for(bad in listOf("""{"tool":"computer","delivery":"exec"}""",
      """{"tool":"computer","entity":"account"}""","""{"tool":"open","target":"clock","surface":"root"}""",
      """{"tool":"chat","delivery":"terminal"}""")){
      assertTrue(runCatching{GoalPlan.decode(bad)}.isFailure)
    }
  }
}
