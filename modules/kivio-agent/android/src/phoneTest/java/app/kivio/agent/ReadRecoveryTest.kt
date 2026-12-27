package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReadRecoveryTest {
  private val app=TargetApp("example.reader","Reader")
  private val page=ObservedPage(app.packageId,12,emptyList(),listOf("推荐"),
    viewport=listOf(0,0,720,1280))
  private val goal="阅读当前产品的详细说明"
  private fun ask(trail:PageProgress,main:Boolean,reason:String,text:String,screen:ObservedPage=page,
                  references:List<TaskEvidence.Claim> = emptyList()):Decision{
    val stub=JSONObject().put("type","ask").put("value",text).put("reason",reason)
    val model=AgentPlanner {
      val reply=JSONObject().put("content",stub.toString())
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",reply)))
    }
    val rules=JSONArray().put(JSONObject().put("app",1).put("step",1).put("goal",goal))
    return model.decide(JSONObject().put("model","fixture"),goal,listOf(app),app,screen,emptyList(),true,null,
      requirements=rules,foreground=main,trail=trail,references=references,visual=VisualNavigation.offer(screen,null,goal))
  }

  @Test fun anAvailableReceiptGetsOneReviewBeforePixelsOrAQuestion(){
    for(main in listOf(false,true)){
      val trail=PageProgress()
      fun decide()=ask(trail,main,"user","没有找到结果？",references=listOf(TaskEvidence.Claim(1,"推荐")))
      assertEquals(PageProgress.Recovery.ALTERNATIVE,trail.resolveAsk(decide(),true))
      assertEquals(PageProgress.Recovery.IMAGE,trail.resolveAsk(decide(),true))
      assertEquals(PageProgress.Recovery.UNVERIFIED,trail.resolveAsk(decide(),false))
      assertEquals(PageProgress.Recovery.ASK,trail.resolveAsk(ask(trail,main,"user","请选择收件人"),true))
      val other=PageProgress()
      val step=ask(other,main,"user","没有找到结果？",references=listOf(TaskEvidence.Claim(2,"推荐")))
      assertEquals(PageProgress.Recovery.IMAGE,other.resolveAsk(step,true))
    }
  }

  @Test fun punctuationAndAskingForDirectionsCannotTurnAnObservationIntoAUserDecision(){
    for(main in listOf(true,false))for(reason in listOf("user","missing_control","not_found")){
      for(text in listOf("没有找到详情按钮。","没有找到详情按钮？","没有找到详情按钮，请问在哪里？",
        "入口在什么位置？","No control is visible?","Where is the search field?")){
        val trail=PageProgress()
        val step=ask(trail,main,reason,text)
        assertTrue(text,trail.recoverWithImage(step,true))
        assertFalse(trail.recoverWithImage(step,true))
      }
    }
  }

  @Test fun aMislabeledHumanDecisionNeverPermitsASecondRouteOrLookingAtPixels(){
    for(main in listOf(true,false))for(reason in listOf("user","auth","restricted","missing_control","not_found")){
      for(text in listOf("未找到按钮，请确认是否授权？","没有可用入口，需要登录。","没有按钮，要发给谁？",
        "请选择一个账户","没有按钮，您想用哪个版本？","Which recipient?","No control. Please enter your password.")){
        val trail=PageProgress()
        val step=ask(trail,main,reason,text)
        assertFalse(text,trail.recoverWithImage(step,true))
        assertFalse(text,trail.reconsider(step))
        repeat(AgentContext.MAX_REPLANS){assertTrue(trail.retry())}
      }
    }
  }

  @Test fun noChangeCannotSpendTheEntireBudgetOnIdenticalClaims(){
    val trail=PageProgress()
    val review=TaskEvidence.Review(listOf(1,2),null,true)
    fun check(p:ObservedPage,r:TaskEvidence.Review):Boolean{
      trail.observeOptions(p,p.nodes,true,canRead=true,readOnlyPage=true)
      return trail.inconclusive(r)
    }
    assertTrue(check(page,review))
    assertTrue(check(page,review))
    assertFalse(check(page,review.copy(retry=false)))
    assertTrue(check(page,review.copy(missing=listOf(2))))
    assertTrue(check(page.copy(text=listOf("不同的内容")),review.copy(retry=false)))
    assertFalse(check(page,review.copy(retry=false)))
  }

  @Test fun aRecycledCardNeedsNewLocalContentBeforeItCanBeOfferedAgain(){
    val target=Control(5,"详情","Button","detail",false,"0 40 480 240","tap",inCollection=true)
    fun card(name:String,tick:String="12:30",banner:String="推荐",id:Int=5)=page.copy(
      nodes=listOf(target.copy(id=id)),text=listOf(name,tick,banner),entries=setOf(name,tick,banner),
      positions=listOf(ScreenLine(name,20,45,400,95),ScreenLine(tick,30,135,400,180),
        ScreenLine(banner,10,300,450,350)))
    val first=card("展览一")
    val progress=PageProgress()
    assertTrue(progress.unchanged(first,Decision("tap",5),first))
    assertTrue(progress.options(card("展览一","12:31","新活动",23)).isEmpty())
    assertTrue(progress.options(first.copy(positions=emptyList())).isEmpty())
    val next=card("展览二",id=23)
    assertEquals(next.nodes,progress.options(next))
    assertTrue(progress.unchanged(next,Decision("tap",23),next))
    assertTrue(progress.options(first).isEmpty())
    assertTrue(progress.options(next).isEmpty())
  }
}
