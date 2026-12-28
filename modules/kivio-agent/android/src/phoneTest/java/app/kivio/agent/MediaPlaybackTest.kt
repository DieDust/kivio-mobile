package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class MediaPlaybackTest {
  private val app=TargetApp("test.player","Player")
  private val name="North Wind"
  private val prompt="在 Player 播放 North Wind"
  private val profile="owner"
  private fun target(play:Boolean=true):DeviceSubject {
    val plan=GoalPlan(listOf(GoalStep("phone",app.title,"inspect",prompt)))
    val raw="""{"tool":"phone","subject":"$name","playback":$play}"""
    return checkNotNull(DeviceSubject.resolve(plan,raw,prompt,profile,null).subject)
  }
  private fun control(label:String="Play Daybreak by North Wind",key:String="play_button",id:Int=1)=
    Control(id,label,"ImageButton",key,false,"10 20 120 70","tap",inCollection=true)
  private fun page(vararg controls:Control)=ObservedPage(app.packageId,11,controls.toList(),
    controls.map{it.label},positions=controls.map{ScreenLine(it.label,10,20,120,70)},viewport=listOf(0,0,360,720))
  private fun request()=MediaPlayback(app,target())

  @Test fun targetAndActionMustBelongToOneNativeButton(){
    val media=request()
    val pick=control()
    val current=page(pick)
    assertEquals(1,media.single(current)?.id)
    assertFalse(VisibleNavigation.allowed(current,Decision("tap",1),"play a song"))
    assertFalse(media.allows(current,Decision("type",1)))
    assertFalse(media.allows(current,Decision("tap",2)))
    for(node in listOf(control("Play"),control("North Wind"),control("Play Daybreak by North Winds"),
      control("Replay North Wind"),control("Play all by North Wind"),control("Playlist North Wind"),
      control("Play ad by North Wind"),control("Play Daybreak by North Wind","sponsored_ad"),
      control("Play Daybreak by North Wind","adButton"),control("Play Daybreak by North Wind","play_and_subscribe"),
      control("播放 会员专享 - North Wind"),control("播放 广告 - North Wind"),control("播放 付费 - North Wind"),
      control("播放 登录 - North Wind"),control("播放 收藏 - North Wind"),control("Play Join - North Wind"),
      control("Play Confirm - North Wind"),control("Play North Wind","checkout"),control("Play North Wind","share"),
      pick.copy(role="EditText"),pick.copy(selected=true),pick.copy(kind="search"),pick.copy(kind="down"))){
      val view=page(node).copy(text=listOf(name,node.label))
      assertNull(node.toString(),media.single(view))
    }
    assertNull(media.single(current.copy(positions=emptyList())))
    assertNull(media.single(current.copy(positions=listOf(current.positions.single().copy(paired=true)))))
    assertNull(media.single(current.copy(positions=current.positions+ScreenLine("广告",140,21,166,37))))
    assertNull(media.single(current.copy(positions=current.positions+ScreenLine("Log In",140,35,170,55))))
    assertEquals(1,media.single(current.copy(positions=current.positions+ScreenLine("广告",140,130,166,160)))?.id)
    assertNull(media.single(page(pick,pick.copy(id=2))))
    val multiple=page(pick,control("Play Sunrise by North Wind",id=2))
    assertNull(media.single(multiple))
    assertTrue(media.allows(multiple,Decision("tap",2)))
  }

  @Test fun changedWindowAppTargetOrPrivatePageCannotDispatch(){
    val media=request()
    val pick=control()
    val first=page(pick)
    for(next in listOf(first.copy(blocked=true),first.copy(hasEditor=true),first.copy(hasDraft=true),
      first.copy(app="other"),first.copy(window=77),first.copy(viewport=emptyList()),
      first.copy(selectedTabs=setOf("Other")),first.copy(text=first.text+"验证码"),
      first.copy(text=first.text+"1234567890123456"),page(pick.copy(label="Buy North Wind")),
      page(pick.copy(bounds="15 20 120 70")),page(pick.copy(key="sponsored")))){
      assertEquals(PageDispatch.BLOCKED,media.dispatch(first,next,pick,500){error("no click")})
    }
    assertFalse(media.attempted)
    assertFalse(media.confirmed(page(control("Pause Daybreak by North Wind")).copy(app="other"),200))
    assertFalse(media.confirmed(page(control("Pause Daybreak by North Wind")).copy(blocked=true),200))
  }

  @Test fun oneAttemptEvenWhenSystemReportsFailureOrThrows(){
    val pick=control()
    val first=page(pick)
    for(result in listOf(true,false,null)){
      val media=request()
      var clicks=0
      val receipt=media.dispatch(first,first,pick,100){
        clicks++
        assertTrue(media.attempted)
        result?:error("lost reply")
      }
      assertEquals(if(result==true)PageDispatch.ISSUED else PageDispatch.UNKNOWN,receipt)
      assertFalse(media.confirmed(first,150))
      assertFalse(media.confirmed(page(control("Pause Daybreak by North Wind","pause")),100))
      assertFalse(media.confirmed(page(control("Pause Sunrise by North Wind")),300))
      assertFalse(media.confirmed(page(control("Pause Daybreak by East Wind")),300))
      assertFalse(media.confirmed(first.copy(text=first.text+"Now playing North Wind"),310))
      assertTrue(media.confirmed(page(control("Pause Daybreak by North Wind","pause")),400))
      assertEquals(PageDispatch.BLOCKED,media.dispatch(first,first,pick,420){clicks++;true})
      assertEquals(1,clicks)
      assertFalse(media.confirmed(page(control("Pause Daybreak by North Wind","pause")),5100))
    }
  }

  @Test fun navigationAndTheOwnedSearchActionRemainDistinctFromPlayback(){
    val search=control("Search","search").copy(kind="search",role="EditText",inCollection=false)
    val first=page(search)
    val request="Find North Wind and play one song"
    val action=Decision("type",1,name)
    val editing=SearchEdit<Any>()
    val node=Any()
    assertTrue(editing.dispatch(first,action,request,node){true})
    val results=page(search.copy(context=name,imeSearch="Search"))
    val key=editing.offer(results,request).nodes.single()
    assertEquals("tap",key.kind)
    assertFalse(MediaPlayback.transport(key))
    val tap=Decision("tap",key.id)
    assertTrue(VisibleNavigation.allowed(results,tap,request,editing.pendingSearch()))
    assertTrue(editing.dispatch(results,tap,request,node){true})
    assertFalse(editing.dispatch(results,tap,request,node){error("repeat submit")})
    assertTrue(MediaPlayback.transport(control()))
    assertTrue(MediaPlayback.transport(control("","btn_play_pause")))
    assertFalse(MediaPlayback.transport(control("Next","next")))
  }

  @Test fun existingPlayerIsNotToggledOff(){
    val media=request()
    val page=page(control("暂停：North Wind - 日出","pause"),control(id=2))
    assertTrue(media.confirmed(page,0))
    assertTrue(media.offered(page).isEmpty())
    assertFalse(media.attempted)
    assertFalse(media.confirmed(page(control("暂停","pause")).copy(text=listOf("暂停",name)),0))
  }

  @Test fun ordinaryReadAndModelDoneCannotVerifyPlayback(){
    val proof=TaskEvidence()
    val item=TaskEvidence.Item(app,"Play their song",request=prompt)
    val subject=target()
    val view=page(control()).copy(text=listOf(name,"Daybreak","Play Daybreak by North Wind"))
    proof.start(listOf(item))
    assertNull(proof.playback)
    assertFalse(proof.bindPlayback(app,null,profile))
    assertFalse(proof.bindPlayback(app,target(false),profile))
    assertFalse(proof.bindPlayback(app,subject,"other"))
    assertTrue(proof.bindPlayback(app,subject,profile))
    assertFalse(proof.bindPlayback(app,subject,profile))
    proof.observe(app,view)
    val claims=listOf(TaskEvidence.Claim(1,name))
    val done=Decision("done",value="Playing",checks=claims)
    proof.acceptDecision(app,view,view,done)
    proof.accept(app,view,view,claims)
    assertFalse(proof.acceptExcerpt(app,view,view,done.copy(reason=LocalPageRead.EXCERPT)))
    assertFalse(proof.verifyPlayback(app,view,5))
    assertEquals(listOf(1),proof.review(done.value).missing)
    assertEquals(0,proof.count)
    assertTrue(proof.verifyPlayback(app,page(control("Pause Daybreak by North Wind","pause")),9))
    assertEquals(1,proof.count)
    assertTrue(proof.remaining.isEmpty())
    proof.start(listOf(item,item))
    assertNull(proof.playback)
    assertFalse(proof.bindPlayback(app,subject,profile))
    proof.start(listOf(item.copy(opening=true)))
    assertFalse(proof.bindPlayback(app,subject,profile))
    proof.start(listOf(item.copy(request=prompt+"，算了")))
    assertFalse(proof.bindPlayback(app,subject,profile))
    proof.start(listOf(item))
    proof.observe(app,view)
    assertFalse(proof.bindPlayback(app,subject,profile))
  }
}
