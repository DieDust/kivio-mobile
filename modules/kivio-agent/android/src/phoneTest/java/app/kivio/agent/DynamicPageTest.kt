package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

/** Simulate new accessibility snapshots arriving while the planner is busy.
 * An unrelated carousel updates both an actionable label and its text run. */
class DynamicPageTest {
  private val app=TargetApp("org.example.weather","天气")
  private val goal="看一下杭州今天的天气和空气质量"
  private val forecast="杭州今天 晴转多云 17℃"
  private val air="空气质量 优"
  private val today=Control(1,"今天","Tab","today",false,"48 180 300 300","tap")
  private val banner=Control(2,"花粉季出行指南","View","banner",false,"48 660 1032 820","tap",inCollection=true)
  private val tap=Decision("tap",today.id)
  private val before=ObservedPage(app.packageId,17,listOf(today,banner),
    listOf("杭州",today.label,forecast,air,banner.label),headings=setOf("杭州"),
    viewport=listOf(0,0,1080,2200),positions=listOf(
      ScreenLine(forecast,48,320,980,400),ScreenLine(air,48,420,980,500),
      ScreenLine(banner.label,48,660,1032,820)))
  private fun rotate(label:String)=before.copy(nodes=listOf(today,banner.copy(label=label)),
    text=before.text.dropLast(1)+label,positions=before.positions.dropLast(1)+before.positions.last().copy(text=label))
  private val after=rotate("周末赏花地图")
  private fun proof(page:ObservedPage=before)=TaskEvidence().apply{
    start(listOf(TaskEvidence.Item(app,goal)))
    observe(app,page)
  }
  private fun done(proof:TaskEvidence,page:ObservedPage=before)=Decision("done",value="$forecast，$air",
    checks=proof.references(app,page,emptyList()).filter{it.quote==forecast || it.quote==air})

  @Test fun aMovingBannerDoesNotCancelAPassiveRequestOrVerifyAnything(){
    val proof=proof()
    val ask=Decision("ask",value="要查看哪一天？")
    for(d in listOf(ask,ask.copy(reason=PageProgress.NOT_FOUND),ask.copy(reason=PageProgress.REVISIT),
        Decision("wait"),Decision("look"))){
      assertTrue(proof.stableReadControl(app,before,after,d))
      assertFalse(proof.stableReadResult(app,before,after,d))
      assertFalse(proof.stableReadRoute(app,before,after,d,goal))
      for(invalid in listOf(d.copy(id=1),d.copy(checks=done(proof).checks),d.copy(reason="vision")))
        assertFalse(proof.stableReadControl(app,before,after,invalid))
      for(unsafe in listOf(after.copy(window=18),after.copy(blocked=true),after.copy(hasDraft=true),
          after.copy(hasEditor=true),after.copy(headings=setOf("宁波")),after.copy(text=after.text+"验证码")))
        assertFalse(proof.stableReadControl(app,before,unsafe,d))
    }
    for(type in listOf("done","tap","type","open","scroll","back","search"))
      assertFalse(proof.stableReadControl(app,before,after,Decision(type)))
    assertEquals(0,proof.count)
  }

  @Test fun waitAndLookShareTheirOwnLimitAcrossRotationsButNotOtherWindows(){
    val proof=proof()
    val watch=LoopWatch()
    for(type in listOf("look","wait")){
      val d=Decision(type)
      fun take(page:ObservedPage)=watch.accept(proof.readLoopState(app,page,d),d)
      assertTrue(take(before))
      assertTrue(take(after))
      assertFalse(take(rotate("穿衣建议")))
      assertFalse(take(rotate("出行提醒")))
      assertTrue(take(after.copy(window=18)))
    }
  }

  @Test fun aCompleteVisibleLineBelowTheReferenceLimitStillNeedsItsOwnStablePosition(){
    val proof=proof()
    val padding=List(14){"其他条目 $it"}
    val initial=before.copy(text=padding+before.text)
    val fresh=after.copy(text=padding+after.text)
    val quote=TaskEvidence.Claim(1,forecast)
    val result=Decision("done",value=forecast,checks=listOf(quote))
    assertFalse(quote in proof.references(app,initial,emptyList()))
    assertTrue(proof.stableReadResult(app,initial,fresh,result))
    for(bad in listOf(quote.copy(quote="晴转多云"),quote.copy(page=1),quote.copy(step=2),
        quote.copy(quote="杭州"),quote.copy(quote=today.label)))
      assertFalse(proof.stableReadResult(app,initial,fresh,result.copy(checks=listOf(bad))))
    for(moved in listOf(fresh.copy(positions=emptyList()),fresh.copy(positions=fresh.positions+fresh.positions.first()),
        fresh.copy(positions=fresh.positions.map{it.copy(top=it.top+1)}),fresh.copy(text=fresh.text-forecast)))
      assertFalse(proof.stableReadResult(app,initial,moved,result))
    assertNotNull(proof.readRetryHint(app,initial,fresh,result))
    assertNull(proof.readRetryHint(app,initial,fresh.copy(blocked=true),result))
    assertEquals(0,proof.count)
    proof.accept(app,initial,fresh,result.checks)
    assertEquals(1,proof.count)
  }

  @Test fun eachCarouselTransitionKeepsTheOriginalReadAndTheSeparateTodayTab(){
    val proof=proof()
    val reply=done(proof)
    assertEquals(listOf(forecast,air),reply.checks.map{it.quote})
    for(label in listOf("周末赏花地图","防晒指数","出行提醒","晨练指南","春游路线","穿衣建议")){
      val fresh=rotate(label)
      assertNotEquals(before.actionState,fresh.actionState)
      assertTrue(fresh.sameReadSurface(before))
      assertTrue(proof.stableReadResult(app,before,fresh,reply))
      assertTrue(proof.stableReadRoute(app,before,fresh,tap,goal))
      assertFalse(proof.stableReadRoute(app,before,fresh,Decision("tap",banner.id),goal))
      assertEquals(0,proof.count)
    }
    proof.accept(app,before,after,reply.checks)
    assertTrue(proof.review(reply.value).missing.isEmpty())
    assertFalse(proof.stableReadResult(app,before,after,reply))
    assertFalse(proof.stableReadRoute(app,before,after,tap,goal))
  }

  @Test fun everyClaimMustStillBeACompleteCurrentReferenceInTheSamePlace(){
    val proof=proof()
    val reply=done(proof)
    val claim=reply.checks.first()
    for(ref in listOf(claim.copy(page=1),claim.copy(step=2),claim.copy(quote="晴转多云"),
        claim.copy(quote=today.label),claim.copy(quote=banner.label),claim.copy(quote="杭州"))){
      assertFalse(ref.toString(),proof.stableReadResult(app,before,after,reply.copy(checks=listOf(ref))))
    }
    for(other in listOf(reply.copy(checks=emptyList()),reply.copy(reason="vision"),reply.copy(value=""),
        reply.copy(type="ask"),reply.copy(type="tap"),reply.copy(reason=LocalPageRead.EXCERPT))){
      assertFalse(other.toString(),proof.stableReadResult(app,before,after,other))
    }
    // The first reference survives, but it cannot prove a stale second claim.
    val changed=after.copy(text=after.text.map{if(it==air)"空气质量 良" else it},
      positions=after.positions.map{if(it.text==air)it.copy(text="空气质量 良") else it})
    assertFalse(proof.stableReadResult(app,before,changed,reply))
    assertTrue(proof.stableReadResult(app,before,changed,reply.copy(value=forecast,checks=listOf(claim))))
    assertFalse(proof.stableReadResult(app,before,after.copy(text=after.text+air),reply))
    val moved=after.copy(positions=after.positions.map{if(it.text==air)it.copy(top=520,bottom=600) else it})
    assertFalse(proof.stableReadResult(app,before,moved,reply))
    val oldRow=before.copy(readingRows=listOf(listOf("杭州",air)))
    val wrongRow=after.copy(readingRows=listOf(listOf("宁波",air)))
    assertFalse(proof.stableReadResult(app,oldRow,wrongRow,reply))
    assertEquals(0,proof.count)
  }

  @Test fun swappingForecastsBetweenCitiesCannotBeHiddenByAnUnchangedSetOfWords(){
    val rows=listOf(listOf("杭州","17℃"),listOf("宁波","12℃"))
    val initial=before.copy(rows=rows,entries=rows.flatten().toSet(),text=before.text+rows.flatten())
    val fresh=initial.copy(nodes=after.nodes,text=after.text+rows.flatten())
    val proof=proof(initial)
    val ref=proof.references(app,initial,emptyList()).single{it.quote=="杭州 · 17℃"}
    val reply=Decision("done",value=ref.quote,checks=listOf(ref))
    assertTrue(proof.stableReadResult(app,initial,fresh,reply))
    val swapped=fresh.copy(rows=listOf(listOf("杭州","12℃"),listOf("宁波","17℃")))
    assertFalse(proof.stableReadResult(app,initial,swapped,reply))
  }

  @Test fun aFrameReferenceRequiresTheEntireObservationToSurvive(){
    val frame=PageFacts.Observation(listOf(forecast,air),emptyList(),listOf(today.label))
    val initial=before.copy(observation=frame)
    val fresh=after.copy(observation=frame)
    val proof=proof(initial)
    val ref=proof.references(app,initial,emptyList()).single{it.observation!=null}
    val reply=Decision("done",value=forecast,checks=listOf(ref))
    assertTrue(proof.stableReadResult(app,initial,fresh,reply))
    assertFalse(proof.stableReadResult(app,initial,fresh.copy(observation=frame.copy(values=listOf(air))),reply))
    assertFalse(proof.stableReadResult(app,initial,fresh.copy(observation=null),reply))
  }

  @Test fun changedSurfaceDraftOrDialogCannotReuseAReadOrAnAction(){
    val proof=proof()
    val reply=done(proof)
    val popup=Control(3,"允许","Button","allow",false,today.bounds,"tap")
    val field=Control(3,"搜索","EditText","search_text",false,"40 900 800 980","search")
    for(fresh in listOf(after.copy(app="other.weather"),after.copy(window=18),after.copy(blocked=true),
        after.copy(headings=setOf("宁波")),after.copy(selectedTabs=setOf("其他")),
        after.copy(viewport=listOf(0,0,1080,1200)),after.copy(hasEditor=true),after.copy(hasDraft=true),
        after.copy(mathInput="8+9"),after.copy(mathResult="17"),after.copy(text=after.text+"验证码"),
        after.copy(nodes=after.nodes+popup,text=after.text+"允许"),after.copy(nodes=after.nodes+field))){
      assertFalse(fresh.toString(),proof.stableReadResult(app,before,fresh,reply))
      assertFalse(fresh.toString(),proof.stableReadRoute(app,before,fresh,tap,goal))
    }
    val unopened=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,goal)))}
    assertFalse(unopened.stableReadRoute(app,before,after,tap,goal))
    assertFalse(unopened.stableReadResult(app,before,after,reply))
    assertEquals(0,proof.count)
  }

  @Test fun revalidatingOneTapNeverAuthorizesAnotherControlOrAnEdit(){
    val proof=proof()
    for(changed in listOf(today.copy(id=8),today.copy(bounds="40 300 260 380"),today.copy(key="other"),
        today.copy(label="首页"),today.copy(selected=true),today.copy(role="Switch"),today.copy(kind="search"),
        today.copy(imeSearch="Search"),today.copy(inCollection=true))){
      val fresh=after.copy(nodes=listOf(changed,after.nodes.last()))
      assertFalse(changed.toString(),proof.stableReadRoute(app,before,fresh,tap,goal))
    }
    val duplicate=after.copy(nodes=after.nodes+today.copy(id=3))
    assertFalse(proof.stableReadRoute(app,before,duplicate,tap,goal))
    for(step in listOf(tap.copy(reason="vision"),tap.copy(checks=done(proof).checks),
        tap.copy(type="type",value="杭州"),tap.copy(type="scroll"),tap.copy(type="open"),tap.copy(id=97))){
      assertFalse(step.toString(),proof.stableReadRoute(app,before,after,step,goal))
    }
  }

  @Test fun storeCarouselCanChangeWithoutApprovingAProductPriceOrCheckout(){
    val search=Control(1,"搜索","Button","search_entry",false,"48 100 1032 220","tap")
    val details=Control(2,"商品详情","Button","details",false,"48 260 1032 380","tap")
    val card=banner.copy(id=3,label="红豆奶茶 ¥16",key="product")
    val advert=banner.copy(id=4,label="本周新品",bounds="48 450 1032 600")
    fun store(vararg controls:Control)=ObservedPage("org.example.store",28,controls.toList(),
      controls.map{it.label},headings=setOf("商城"),viewport=before.viewport)
    val first=store(search,details,card,advert)
    val fresh=store(search,details,card,advert.copy(label="饮品推荐"))
    assertTrue(fresh.sameReadSurface(first))
    for(entry in listOf(search,details))assertTrue(fresh.stableNavigation(first,Decision("tap",entry.id)))
    val pick=Decision("tap",card.id)
    assertFalse(fresh.stableNavigation(first,pick))
    for(label in listOf("红豆奶茶 ¥19","芝士奶茶 ¥16")){
      val changed=store(search,details,card.copy(label=label),advert)
      assertFalse(changed.stableNavigation(first,pick))
      // Product tiles may be exposed as ordinary buttons with no list metadata.
      val product=details.copy(label=card.label)
      val old=store(search,product,card,advert)
      val now=store(search,product.copy(label=label),card,advert)
      assertFalse(now.stableNavigation(old,Decision("tap",product.id)))
    }
    for(label in listOf("提交订单","立即购买","确认付款","支付 ¥16")){
      val payment=details.copy(label=label)
      val old=store(search,payment,card,advert)
      val now=store(search,payment,card,advert.copy(label="新品推荐"))
      assertFalse(label,now.stableNavigation(old,Decision("tap",payment.id)))
    }
  }

  @Test fun extraResizedOrMissingCardsDoNotInvalidateUnrelatedEvidenceOrResetWaits(){
    val proof=proof()
    val reply=done(proof)
    val other=banner.copy(id=22,key="carousel",label="户外时间",bounds="0 660 1032 910")
    val watch=LoopWatch()
    val wait=Decision("wait")
    assertTrue(watch.accept(proof.readLoopState(app,before,wait),wait))
    for((i,nodes) in listOf(listOf(other,today,banner),listOf(today),listOf(today,other)).withIndex()){
      val now=after.copy(nodes=nodes)
      assertTrue(now.sameReadSurface(before))
      assertTrue(proof.stableReadResult(app,before,now,reply))
      assertTrue(proof.stableReadRoute(app,before,now,tap,goal))
      assertEquals(i==0,watch.accept(proof.readLoopState(app,now,wait),wait))
    }
    val shifted=after.copy(nodes=listOf(other,today.copy(id=8)))
    assertTrue(proof.stableReadResult(app,before,shifted,reply))
    assertFalse(proof.stableReadRoute(app,before,shifted,tap,goal))
  }
}
