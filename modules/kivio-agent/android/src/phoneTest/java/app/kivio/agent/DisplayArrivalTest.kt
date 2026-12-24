package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class DisplayArrivalTest {
  @Test fun launchAndSlowReadsShareOneDeadlineEvenWhenAWindowAppearsBriefly(){
    val wait=DisplayArrival()
    assertEquals(13000L,wait.dueBy(1000,true))
    assertEquals(13000L,wait.dueBy(6100,true))
    assertNotNull(wait.waitFor(8100,true,false))
    wait.readable(true)
    assertEquals(0,wait.misses)
    assertEquals(13000L,wait.dueBy(12970,true))
    assertEquals(30L,wait.waitFor(12970,true,false))
    assertNull(wait.waitFor(13000,true,false))
  }

  @Test fun firstReadCanExhaustBudgetAndOnlyVerificationOrInvalidationStartsANewOne(){
    val wait=DisplayArrival()
    assertEquals(12000L,wait.dueBy(0,true))
    assertNull(wait.waitFor(12100,true,true))
    wait.clear()
    assertEquals(20200L,wait.dueBy(15000,false))
    assertEquals(10L,wait.waitFor(20190,false,false))
    wait.readable(false)
    assertEquals(25400L,wait.dueBy(20200,false))
    assertNull(wait.waitFor(25400,false,false))
    wait.clear()
    assertEquals(44000L,wait.dueBy(32000,true))
  }

  @Test fun coldStartUsesElapsedTimeNotAnObservationCount() {
    val wait=DisplayArrival()
    repeat(30){assertNotNull(wait.waitFor(1000L+it*240,true,false))}
    assertNotNull(wait.waitFor(9900,true,false))
    assertEquals(1L,wait.waitFor(12999,true,false))
    assertNull(wait.waitFor(13000,true,false))
    wait.clear()
    assertEquals(0,wait.misses)
    assertNotNull(wait.waitFor(15000,false,false))
    assertNull(wait.waitFor(20200,false,false))
  }

  @Test fun missesNeverImplyACreationFailureOrACompletedAction(){
    val titles=DisplayArrival.Gap.entries.map{DisplayArrival().report("测试",it,true,false)}
    assertEquals(DisplayArrival.Gap.entries.size,titles.distinct().size)
    assertTrue(titles.all{"副屏已创建" in it && "测试" in it && "主屏" in it})
  }

  @Test fun decisionRejectsTwoCommandsInOneResponse(){
    val one="""{"use":["clock"],"objectives":["查看秒表"]}"""
    fun planner(raw:String)=AgentPlanner{org.json.JSONObject().put("choices",org.json.JSONArray().put(
      org.json.JSONObject().put("message",org.json.JSONObject().put("content",raw))))}
    fun route(raw:String)=planner(raw).route(org.json.JSONObject().put("model","fixture"),"打开时钟",listOf("clock"))
    assertEquals(listOf("clock"),route(one))
    assertTrue(runCatching{route(one+one)}.isFailure)
    assertTrue(runCatching{route(one+" extra")}.isFailure)
  }

  @Test fun explicitMainScreenSurvivesMessageValidation(){
    val plan=GoalPlan.decode("""{"tool":"message","target":"微信","surface":"visible","objective":"小本","value":"你好"}""")
    val request=checkNotNull(MessageRequest.decode(plan))
    val bound=checkNotNull(MessageBinding.resolve(request,"在主屏打开微信给小本发一条你好。","").draft)
    assertEquals("visible",bound.surface)
    assertEquals("visible",GoalPlan.decode(bound.plan().encode()).steps.single().surface)
  }

  @Test fun bindUsesTheSelectedChannelNotTheOtherAppsLabel(){
    val a=TargetApp("com.tencent.mm","Weixin")
    val b=TargetApp("com.tencent.mobileqq","QQ")
    val alias=TargetApp("org.other","微信")
    val all=listOf(a,b,alias)
    assertEquals(a,TaskRouter.bind("WeChat",all,"请打开微信"))
    assertEquals(a,TaskRouter.bind("微信",all,"Open Weixin"))
    assertEquals(a,TaskRouter.bind("微信",all,"打开微信"))
    assertEquals(b,TaskRouter.bind("QQ",all,"请打开 Q Q"))
    assertNull(TaskRouter.bind("微信",listOf(alias),"打开微信"))
    assertNull(TaskRouter.bind("QQ",all,"请打开微信"))
  }

  @Test fun messageChannelSurvivesPlanApprovalAndCorrections(){
    val raw="""{"tool":"message","target":"WeChat","objective":"小本","value":"你好","surface":"background"}"""
    val draft=checkNotNull(MessageRequest.decode(GoalPlan.decode(raw)))
    assertEquals(MessageChannel.WECHAT,draft.channel)
    assertEquals("com.tencent.mm",draft.packageId)
    assertTrue(draft.grounded("请打开微信给小本发一条你好。"))
    assertFalse(draft.grounded("在 QQ 给小本发一条你好"))
    assertNull(MessageBinding.resolve(draft,"用QQ给小本发你好","在微信给小本发你好").draft)
    assertEquals(draft,MessageRequest.decode(GoalPlan.decode(draft.plan().encode())))
    assertEquals("微信",draft.hint().getString("app"))
    assertTrue(draft.preview().startsWith("微信"))
    assertTrue(MessageBinding.resolve(draft,"微信和QQ都给小本发你好").review)
    assertTrue(runCatching{GoalPlan.decode(raw.replace("WeChat","com.other.app"))}.isFailure)
    val approved=SetupTicket("test","READY",100L,"a","b","b","bot","always",
      listOf(draft.packageId),reviewedMessage=true,messagePackage=draft.packageId)
    assertTrue(approved.openOnTap("READY"))
    assertFalse(approved.copy(visibleApps=listOf(draft.packageId,"other")).openOnTap("READY"))
  }
}
