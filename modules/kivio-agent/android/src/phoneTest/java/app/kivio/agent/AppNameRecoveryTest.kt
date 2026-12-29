package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AppNameRecoveryTest {
  private val name="Moji Weather"
  private val local="墨迹天气"
  private val prompt="在副屏用 Moji Weather 查看杭州今天和明天的气温"
  private val read=GoalStep("phone",name,"inspect","核对杭州今天和明天的气温",surface="background")
  private val plan=GoalPlan(listOf(read),skill="weather-check",format="table")
  private val gap=TaskHelp("桌面上叫什么？",hint="补充名称")

  @Test fun aUniqueLocalIdentityChangesOnlyTheTargetAndRequiresNoModelCall(){
    val recovery=AppNameRecovery()
    val resolved=recovery.resolve(prompt,plan,{false},{assertEquals(name,it);local},
      {error("No candidate search")},{error("No spelling request")})
    assertEquals(plan.copy(steps=listOf(read.copy(target=local))),resolved)
    assertEquals(name,plan.steps.single().target)
    assertEquals("$prompt $local",recovery.bind(prompt,resolved))
    assertEquals(prompt,recovery.bind(prompt,plan))
    assertEquals(prompt,recovery.bind(prompt,resolved.copy()))
    assertSame(gap,recovery.question(gap,false))
  }

  @Test fun weakMatchesOnlyProduceChoicesEvenWhenThereIsJustOne(){
    for(choices in listOf(listOf(local),listOf(local,"墨迹天气极速版"))){
      val recovery=AppNameRecovery()
      val resolved=recovery.resolve(prompt,plan,{false},{null},{
        assertEquals(listOf(name),it)
        mapOf(name to choices,"Unrequested" to listOf("其他应用"))
      },{error("Local choices already exist")})
      assertSame(plan,resolved)
      assertEquals(prompt,recovery.bind(prompt,resolved))
      assertEquals(choices,recovery.question(gap,false).choices.map{it.name})
    }
  }

  @Test fun noLocalCandidatesAllowsOneSpellingRequestWithoutSendingTheTask(){
    val recovery=AppNameRecovery()
    val second=read.copy(target="Other Forecast",objective="比较预报")
    val both=plan.copy(steps=listOf(read,second))
    val words="$prompt，再与 Other Forecast 对照"
    val calls=mutableListOf<String>()
    val result=recovery.resolve(words,both,{false},{null},{emptyMap()}){missing->
      calls.add(missing)
      val data=JSONObject(AppNameRecovery.request(missing,"zh-CN"))
      assertEquals(2,data.length())
      assertEquals(name,data.getString("name"))
      assertEquals("zh-CN",data.getString("locale"))
      listOf(local)
    }
    assertEquals(listOf(name),calls)
    assertSame(both,result)
    assertEquals(words,recovery.bind(words,result))
    assertEquals(local,recovery.question(gap,false).supplement(0,null))
  }

  @Test fun alreadyResolvedUnmentionedAndNonReadTasksNeverSeekAnotherName(){
    val recovery=AppNameRecovery()
    val steps=listOf(read.copy(tool="message"),read.copy(tool="open",value=""),
      read.copy(tool="search"),read.copy(tool="approve_message"),read.copy(value="today"),
      read.copy(lookup=LookupTarget("contact","小林")),read.copy(lookup=LookupTarget("file","预报")),
      read.copy(target="Unmentioned"),read.copy(target="QQ"),read.copy(objective=""))
    val plans=steps.map{plan.copy(steps=listOf(it))}+listOf(plan.copy(continues=true),
      plan.copy(tail=GoalStep("timer")),plan.copy(steps=listOf(read,GoalStep("message","微信"))))
    for(input in plans+plan){
      val words="$prompt QQ"
      val result=recovery.resolve(words,input,{input===plan},{error("No alternate binding")},
        {error("No inventory query")},{error("No spelling request")})
      assertSame(input,result)
      assertEquals(words,recovery.bind(words,result))
      assertSame(gap,recovery.question(gap,true))
    }
  }

  @Test fun oneApplicationCannotReplaceTwoDifferentRequestedApplications(){
    val recovery=AppNameRecovery()
    val both=plan.copy(steps=listOf(read,read.copy(target="Other Forecast",objective="核对气温差异")))
    val words="$prompt 和 Other Forecast"
    val result=recovery.resolve(words,both,{false},{local},{error("No lookup")},{error("No request")})
    assertSame(both,result)
    assertEquals(words,recovery.bind(words,result))
  }

  @Test fun manualOptionsMergeExistingChoicesFirstAndNeverExceedFive(){
    val recovery=AppNameRecovery()
    val original=TaskHelp.appChoice("请选择",listOf("First",local),false)
    val result=recovery.resolve(prompt,plan,{false},{null},{emptyMap()}){
      listOf("QQ","com.example.app","first",local,"B","b","C","D","E","F")
    }
    assertSame(plan,result)
    val question=recovery.question(original,true)
    assertEquals(listOf("First",local,"B","C","D"),question.choices.map{it.name})
    assertNull(question.supplement(5,null))
    assertEquals(prompt,recovery.bind(prompt,result))
  }

  @Test fun aTypedLauncherCanFillAnEmptySlotButNeverAuthorizeAnUnrelatedInput(){
    val help=TaskHelp.appChoice("which",emptyList(),false)
    val pending=checkNotNull(AppContinuation.capture(plan,prompt,"owner",help){error("no options")})
    assertNull(pending.bind("owner","Reader"){_,_->"p.reader"})
    assertNull(pending.typed("unrelated"){null})
    assertNull(pending.typed("Grant access"){error("unsafe selection reached lookup")})
    val typed=checkNotNull(pending.typed("Reader"){"p.reader"})
    assertNull(typed.bind("owner","Reader"){_,_->"p.changed"})
    val bound=checkNotNull(typed.bind("owner","Reader"){_,_->"p.reader"})
    assertEquals(read.copy(target="Reader"),bound.steps.single())
  }

  @Test fun aLiveAppSelectionBindsTheMissingSlotWithoutPlanningAgain(){
    val help=TaskHelp.appChoice("choose",listOf(local,"Cloud Reader"),false)
    val ids=mapOf(local to "example.weather","Cloud Reader" to "example.books")
    val pending=checkNotNull(AppContinuation.capture(plan,prompt,"provider",help,ids::get))
    var checked=""
    val result=checkNotNull(pending.bind("provider",local){label,q->checked=q;ids[label]})
    assertEquals(guidedPrompt(prompt,local),checked)
    assertEquals(listOf(read.copy(target=local)),result.steps)
    assertEquals("table",result.format)
    assertTrue(result.continues)
    assertNull(pending.bind("other",local){_,_->error("foreign")})
    assertNull(pending.bind("provider","Unknown"){_,_->error("unoffered")})
    assertNull(pending.bind("provider",local){_,_->"swapped.package"})
    assertNull(pending.bind("provider",local){_,_->null})
  }

  @Test fun aContinuationIsNotAnApprovalOrAWayToReplayOtherWork(){
    val choice=TaskHelp.appChoice("pick",listOf("Library"),false)
    for(other in listOf(plan.copy(tail=read),GoalPlan(listOf(read,read)),
        plan.copy(steps=listOf(read.copy(tool="message"))),plan.copy(imageAfterRead=true),
        plan.copy(steps=listOf(read.copy(value="tap"))),plan.copy(remember=org.json.JSONArray()))){
      assertNull(AppContinuation.capture(other,prompt,"p",choice){error("must not resolve")})
    }
    assertNull(AppContinuation.capture(plan,prompt,"p",choice){null})
  }
}
