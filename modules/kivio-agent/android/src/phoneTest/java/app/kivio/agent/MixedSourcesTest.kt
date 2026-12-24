package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MixedSourcesTest {
  private val prompt="帮我看看ardia更新到什么版本了，网上搜一下，还有x上找一下"
  private val web=GoalStep("search","网页","Ardia latest version")
  private val app=GoalStep("phone","x","inspect","核实 Ardia 最新版本","background")
  private val merged=web.copy(value="site:x.com Ardia version")
  private fun plan(vararg steps:GoalStep)=GoalPlan(steps.toList())
  private fun select(first:GoalPlan,next:GoalPlan=first,goal:String=prompt,expected:Int=2):GoalPlan{
    val replies=mutableListOf<PlanRepair?>()
    val result=GoalPlan.decide("cloud","cloud",{false},{false},PublicSearch.parallel(goal)){_,issue->
      replies+=issue
      if(issue==null)first.encode() else next.encode()
    }
    assertEquals(goal,expected,replies.size)
    if(expected==2)assertEquals(listOf(null,PlanRepair.SOURCES),replies)
    return result
  }

  @Test fun validateTheTwoIndependentSourcesBeforeDispatch(){
    val both=plan(web,app)
    for(first in listOf(plan(app),plan(web),plan(merged),plan(web,merged),plan(merged,app))){
      val fixed=select(first,both)
      assertEquals(both,fixed)
      assertNull(PublicSearch.missing(fixed,prompt,false))
    }
    assertEquals(both,select(both,expected=1))
    assertEquals(both,select(plan(app.copy(target="Twitter"),web),expected=1))
    assertTrue(PlanRepair.SOURCES.instruction.length in 10..110)
    assertFalse(PlanRepair.SOURCES.instruction.contains("Ardia",true))
    assertTrue(GoalPlan.rule.contains("并列"))
  }

  @Test fun complementaryProposalsCanSupplyBothWithoutCreatingTerms(){
    assertEquals(plan(web,app),select(plan(web),plan(app)))
    assertEquals(plan(web,app),select(plan(app),plan(web)))
    val appOnly=select(plan(app),plan(web.copy(value="OtherBrand latest version")))
    assertEquals(plan(app),appOnly)
    assertEquals("网页检索尚未完成。",PublicSearch.missing(appOnly,prompt,false))
    assertEquals("Web search is still pending.",PublicSearch.missing(appOnly,prompt,true))
    for(unrelated in listOf("虚构产品 版本","Ardia 99.81")){
      assertEquals(plan(app),select(plan(app),plan(web.copy(value=unrelated))))
    }
    val chinese=web.copy(value="飞书 最新版本")
    val inspect=app.copy(objective="核实飞书最新版本")
    assertEquals(plan(chinese,inspect),select(plan(inspect),plan(chinese),prompt.replace("ardia","飞书")))
    val webOnly=select(plan(web))
    assertEquals(plan(web),webOnly)
    assertEquals("尚未从 x 核实结果。",PublicSearch.missing(webOnly,prompt,false))
    assertFalse(PublicSearch.missing(webOnly,prompt,true)!!.contains("ardia",true))
  }

  @Test fun partialRepliesCannotWidenAuthorityOrReplaceAnAlreadyValidPart(){
    for(second in listOf(GoalStep("open","X"),GoalStep("phone","Reddit","inspect"),
      GoalStep("search","网页","UnrelatedProduct"),GoalStep("timer",value="3"))){
      assertEquals(plan(web),select(plan(web),plan(second)))
    }
    for(reason in listOf("network","locked","cancelled","format")){
      var attempts=0
      val result=runCatching{GoalPlan.decide("cloud","cloud",{false},{false},PublicSearch.parallel(prompt)){_,issue->
        attempts++
        if(issue==null)plan(app).encode() else if(reason=="format")"bad response" else throw PlanFailure(reason)
      }}
      assertEquals(2,attempts)
      if(reason in setOf("locked","cancelled"))assertEquals(reason,(result.exceptionOrNull() as PlanFailure).kind)
      else assertEquals(plan(app),result.getOrThrow())
    }
  }

  @Test fun mixedWebSearchMustNotRedirectToOrCountTheSamePost(){
    for(single in listOf(true,false)){
      val query=PublicSearch.query(web,prompt,single)
      assertEquals(PublicLookup.PostAccess.DENIED,query.posts)
      assertEquals(web.value,query.text)
    }
    val request=plan(web)
    assertTrue(PublicSearch.candidates(request,prompt).isEmpty())
    assertSame(request,PublicSearch.route(request,prompt,listOf("X")))
    assertEquals(PublicLookup.PostAccess.REQUIRED_X,PublicSearch.query(web,"在 X 上搜 Ardia").posts)
  }

  @Test fun aSecondLookupAfterItsSourceCannotEraseTheWebStep(){
    for(goal in listOf("网上搜一下 Ardia 更新到什么版本了，X 上也找一下",
      "X 上找 Ardia 更新，网上也查一下","查 Ardia，网上搜一下，X 上搜一下",
      "在 X 上看 Ardia 更新，网上再帮我查查","帮我看 Ardia，网上查一下，X 上也帮我核实一下")){
      val x=app.copy(target="X")
      val only=plan(web)
      assertSame(goal,only,PublicSearch.route(only,goal,listOf("X")))
      assertEquals(goal,plan(web,x),select(only,plan(x),goal))
      assertEquals(goal,plan(web,x),select(plan(x),only,goal))
      assertEquals(goal,PublicLookup.PostAccess.DENIED,PublicSearch.query(web,goal).posts)
      assertEquals(goal,PublicLookup.PostAccess.DENIED,TaskResearch.queries(plan(x,web),goal).single().posts)
      assertNotNull(goal,PublicSearch.missing(only,goal,false))
    }
    for(goal in listOf("网上查找 Ardia，X 上也有人说过这个版本","在网上搜 Ardia，X 上没搜到再说",
      "在 X 上搜索 Ardia，网上也没有结果","在网上查 Ardia 或 X 上找一下","网上搜不到 Ardia 再去 X 上找一下")){
      assertNull(goal,PublicSearch.parallel(goal))
      val only=plan(web)
      assertSame(goal,only,PublicSearch.route(only,goal,listOf("X")))
      assertNotEquals(goal,PublicLookup.PostAccess.REQUIRED_X,PublicSearch.query(web,goal).posts)
    }
    for(goal in listOf("在 X 上搜 Ardia 最近的更新，别上网查。","查 Ardia，只在 X 上搜，不上网查",
        "在 X 上搜 Ardia，无需上网查","Check Ardia on X, no web search")){
      assertNull(goal,PublicSearch.parallel(goal))
      assertEquals(plan(app),select(plan(app),goal=goal,expected=1))
      assertNull(goal,PublicSearch.missing(plan(app),goal,false))
    }
  }

  @Test fun currentVersionCanUseAValidatedReleaseProviderWithoutDroppingTheApp(){
    val repo=web.copy(target="GitHub 仓库",value="ardia-browser/ardia")
    val search=web.copy(target="GitHub",value="Ardia")
    for(step in listOf(repo,search,repo.copy(target="GitHub Release"))){
      val both=select(plan(app),plan(step))
      assertEquals(plan(step,app),both)
      assertNull(PublicSearch.missing(both,prompt,false))
      val query=TaskResearch.queries(both,prompt).single()
      if(step.target!="GitHub Release")assertTrue(query.latest)
    }
    assertEquals(plan(app),select(plan(app),plan(repo.copy(value="Unknown/other"))))
    assertEquals(plan(app),select(plan(app),plan(search.copy(value="OtherSoftware"))))
  }

  @Test fun onlyExplicitParallelSourcesNeedASecondPlan(){
    for(goal in listOf("帮我在网上和 X 上查 Ardia 更新","在 X 上找 Ardia 帖子，然后上网查最新版本",
      "查查 Ardia，网上搜一下，还要在微博上查一下","查 Ardia 版本，在网页和小红书上分别找一下",
      "在网上和 X 上分别查一下 Ardia","在 X 和网上分别搜一下 Ardia",
      "Check Ardia on the web and X","Search for Ardia on Reddit and online",
      "Check Ardia browser updates on X and the web")){
      assertNotNull(goal,PublicSearch.parallel(goal))
    }
    for(goal in listOf("在 X 上搜 Ardia 网页版和手机版","用浏览器在 X 里查 Ardia","在 X 上搜 Ardia",
      "在网上搜索 Ardia","在网上查 Ardia，或者在 X 上找找","在网上和 Xbox 上查 Ardia",
      "查查 Ardia，网上搜不到再去 X 上找","不要上网，同时在 X 上查 Ardia","如何在网上和 X 上查 Ardia",
      "只在 X 上查 Ardia，也不要上网","帮我翻译“在网上和 X 上查 Ardia”","网上查 Ardia 和 X 型号",
      "Search the web or X for Ardia","Search the web for Ardia on X","Check only X and the web for Ardia",
      "Check Ardia on X and Reddit","Search Ardia on the web and check X only if needed")){
      assertNull(goal,PublicSearch.parallel(goal))
      assertNull(PublicSearch.missing(plan(web),goal,false))
      assertEquals(plan(web),select(plan(web),goal=goal,expected=1))
    }
    for(step in listOf(GoalStep("ask",value="What version?"),GoalStep("open","Gallery"),
      GoalStep("phone","files","inspect","Find PDF"))){
      assertEquals(plan(step),select(plan(step),expected=1))
      assertNull(PublicSearch.missing(plan(step),prompt,false))
    }
  }

  @Test fun coordinatedVerbsAndResponsePreferencesStillRequireBothReads(){
    for(goal in listOf("让他上网搜和用x搜 Ardia 最新的版本","用X搜和上网搜 Ardia 的更新",
        "上网搜一下和用 X 搜一下 Ardia","用网络和 X 分别查 Ardia 版本",
        "在 X 和网上查 Ardia 更新，只用英语回复","只用英文回答，分别上网和在 X 上搜 Ardia",
        "在網上和 X 上分別查 Ardia，僅用英文回答",
        "Search the web and use X to check Ardia, answer only in English.",
        "Check Ardia on X and the web. Reply in French only.",
        "Only respond in Japanese. Search for Ardia on the web and in X.")){
      val step=app.copy(target=if("x" in goal)"x" else "X")
      val both=plan(web,step)
      assertEquals(goal,both,select(plan(step),plan(web),goal))
      assertEquals(goal,both,select(plan(web),plan(step),goal))
      assertEquals(goal,both,select(both,goal=goal,expected=1))
      assertNotNull(goal,PublicSearch.missing(plan(step),goal,false))
      assertNotNull(goal,PublicSearch.missing(plan(web),goal,true))
      val provider=TaskResearch.queries(both,goal).single()
      assertTrue(goal,provider.allowBackup)
      assertEquals(goal,PublicLookup.PostAccess.DENIED,provider.posts)
    }
    val subject=PublicWeb.Topic("Check Ardia updates on X and the web, answer in English only.")
    assertTrue(subject.namesProduct("Ardia"))
    assertFalse(subject.mentions("English updates"))
    val onlyX="Check Ardia updates on X. Reply in English only."
    assertNull(PublicSearch.parallel(onlyX))
    assertEquals(listOf("X"),PublicSearch.candidates(plan(web),onlyX))
    assertEquals(PublicLookup.PostAccess.REQUIRED_X,PublicSearch.query(web,onlyX).posts)
    assertTrue(PublicSearch.candidates(plan(web),"How to search X for Ardia?").isEmpty())
  }

  @Test fun answerPreferencesCannotDisguiseASourceVetoOrQuotedExample(){
    for(goal in listOf("只用英文回复，只用 X 搜 Ardia，别上网搜","不要上网搜和用 X 搜 Ardia，只用英文回复",
        "只用网页搜索 Ardia 和 X 型号","上网搜 Ardia 和 X 型号","查一下网络和 X 型号","上网搜 Ardia 和用 X 的方法",
        "帮我打开 X","能不能告诉我怎么在 X 和网上搜 Ardia","告诉我如何上网搜和用 X 搜 Ardia",
        "请复述‘上网搜和用 X 搜 Ardia’","他说「在网上和 X 上查 Ardia」",
        "Reply in English only. Do not search the web and X.",
        "Only search X and the web for Ardia. Reply in English only.",
        "How can I check Ardia on X and the web?","Quote 'Search X and the web for Ardia'.",
        "Explain how to check X and the web","Search online or check X for Ardia, answer in English.",
        "Find Ardia online and on X only if necessary.","Search online for Ardia and use X as the example.")){
      assertNull(goal,PublicSearch.parallel(goal))
      val chat=plan(GoalStep("chat"))
      assertEquals(goal,chat,select(chat,goal=goal,expected=1))
    }
  }

  @Test fun openingTheAppOrTalkingAboutLookupDoesNotSatisfyEitherSource(){
    val open=GoalStep("open","X")
    val talk=GoalStep("chat")
    val ask=GoalStep("ask",value="Which platform release?")
    for(first in listOf(plan(talk),plan(open),plan(web,open),plan(app.copy(objective="")),
        plan(app.copy(lookup=LookupTarget("item","Ardia"))))){
      assertEquals(plan(web,app),select(first,plan(web,app)))
      assertNotNull(PublicSearch.missing(first,prompt,false))
      assertEquals(plan(ask),select(first,plan(ask)))
    }
    assertEquals(plan(web,app),select(plan(web,open),plan(app)))
    assertEquals(plan(ask),select(plan(ask),expected=1))
    assertEquals(plan(ask),select(plan(app),plan(ask)))
    assertEquals(plan(web),select(plan(web),plan(talk)))
    assertNotNull(PublicSearch.missing(plan(merged,app),prompt,false))
    for(first in listOf(plan(talk),plan(open))){
      val reason=assertThrows(PlanFailure::class.java){select(first)}
      assertEquals("sources",reason.kind)
    }
    val other=GoalStep("phone","files","inspect","Find PDF")
    assertEquals(plan(web,other),select(plan(web,other),expected=1))
    assertNotNull(PublicSearch.missing(plan(web,other),prompt,false))
    assertNull(PublicSearch.missing(plan(web,app,other),prompt,false))
  }

  @Test fun onlyASameQuestionReadCanRetainItsPublicSubject(){
    val question=TurnQuestion(JSONObject(),"chat","a","selector",50,prompt,"用什么语言回答？")
    val x=plan(app).copy(continues=true)
    val pair=plan(web,app).copy(continues=true)
    for(reply in listOf("只用英语回复","请用英文回答。","用英文","英文","In English","Reply in Spanish only.",
        "继续搜索","重新搜一下","再试一次","try again","Please retry.")){
      val sources=checkNotNull(question.research("selector",reply)){reply}
      val attempts=mutableListOf<PlanRepair?>()
      val result=GoalPlan.decide("selector","selector",{false},{false},sources){_,issue->
        attempts+=issue
        (if(issue==null)app else web).json().put("continues",true).toString()
      }
      assertEquals(reply,listOf(null,PlanRepair.SOURCES),attempts)
      assertEquals(reply,pair,result)
      val original=question.continuation("selector",pair,reply)
      assertTrue(reply,original.startsWith(prompt))
      assertTrue(reply,question.continuation("selector",x,reply).startsWith(prompt))
      assertNotNull(reply,PublicSearch.missing(x,original,false))
      assertNull(reply,PublicSearch.missing(pair,original,false))
      val query=TaskResearch.queries(pair,original).single()
      assertTrue(reply,query.latest)
      assertTrue(reply,query.allowBackup)
      assertEquals(reply,web.value,query.text)
      assertEquals(reply,PublicLookup.PostAccess.DENIED,query.posts)
      assertNull(question.research("chat",reply))
      assertEquals(reply,question.continuation("chat",pair,reply))
      assertEquals(reply,question.continuation("selector",pair.copy(continues=false),reply))
      val newTask=GoalPlan.decide("selector","selector",{false},{false},sources){_,issue->
        assertNull(issue)
        web.json().toString()
      }
      assertEquals(plan(web),newTask)
    }
  }

  @Test fun aWithdrawalPrivateContextOrNewSubjectCannotBringBackTheOldSources(){
    fun pending(goal:String=prompt,limit:TaskHelp.Limit?=null)=
      TurnQuestion(JSONObject(),"owner","","owner",10,goal,"重试吗？",limit=limit)
    val pair=plan(web,app).copy(continues=true)
    val original=pending()
    for(reply in listOf("算了","停","不要查了","不搜了，只回答已有内容","只查 X","不要上网","查一下别的浏览器",
        "改成 Mira","取消","再试一次，只用网页","用英语回复，不要查 X","use the web instead",
        "English only, skip X","Only reply in private","No thanks","Cancel","please don't retry")){
      assertNull(reply,original.research("owner",reply))
      assertEquals(reply,original.continuation("owner",pair,reply))
      assertEquals(reply,original.continuation("owner",plan(app).copy(continues=true),reply))
    }
    for(suffix in listOf("，查我的联系人","，包含聊天记录","，账号密码","，附上私信","，发给朋友",
        ", use my account",", token=abcd",", include private messages",", email alice@example.org")){
      val q=pending(prompt+suffix)
      assertNull(suffix,q.research("owner","继续搜"))
      assertEquals(suffix,"继续搜",q.continuation("owner",pair,"继续搜"))
    }
    for(limit in listOf(TaskHelp.Limit(),TaskHelp.Limit("X")))
      assertNull(pending(limit=limit).research("owner","继续搜"))
    val changed=original.further(JSONObject(),"owner",20,"只看 X","再试吗？")!!
    assertNull(changed.research("owner","再试一次"))
    val mixed="Search for Ardia on X and the web. Please reply in English only."
    assertNotNull(PublicSearch.missing(plan(app,web.copy(value="English latest version")),mixed,true))
    assertFalse(PublicSearch.query(web.copy(value="English latest version"),mixed,false).allowBackup)
    assertTrue(PublicWeb.Topic("Find an answer in April").mentions("April"))
  }
}
