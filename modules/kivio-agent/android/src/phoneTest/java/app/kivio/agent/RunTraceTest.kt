package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RunTraceTest {
  @Test fun joiningAPhoneHandoffAndTheWebReplacesOnlyTheSameReceipt(){
    val display=RunTrace(scoped=true)
    display.checking("nodes","X")
    val handoff=display.live()
    val event=handoff.getJSONObject(0)
    display.verified("nodes","X")
    display.add("scroll",target="X")
    val web=RunTrace(scoped=true).apply{add("search",target="网页")}
    val legacy=RunTrace().apply{repeat(2){add("tap")}}.snapshot()
    val both=RunTrace.concat(RunTrace.concat(handoff,legacy),RunTrace.concat(display.snapshot(),web.snapshot()))
    assertEquals(5,both.length())
    assertEquals("running",event.getString("state"))
    assertEquals(event.getString("id"),both.getJSONObject(0).getString("id"))
    assertEquals("done",both.getJSONObject(0).getString("state"))
    assertEquals(listOf("nodes","tap","tap","scroll","search"),List(5){both.getJSONObject(it).getString("kind")})
  }

  @Test fun interleavedChecksKeepTheirOwnIdentityAndImmutableFrames(){
    var changed=0
    val events=RunTrace(scoped=true){changed++}
    events.checking("open_chat","QQ")
    val first=events.live().getJSONObject(0)
    val read=TaskRead(events,"QQ",true)
    events.retry("stale_content")
    events.checking("open_chat","QQ")
    assertEquals(3,events.live().length())
    assertEquals("failed",events.snapshot().getJSONObject(0).getString("state"))
    events.verified("open_chat","other")
    assertEquals("running",events.live().getJSONObject(0).getString("state"))
    events.verified("open_chat","QQ")
    read.finish(true)
    val done=events.snapshot()
    assertEquals("running",first.getString("state"))
    assertEquals(first.getString("id"),done.getJSONObject(0).getString("id"))
    assertEquals("done",done.getJSONObject(0).getString("state"))
    assertEquals("done",done.getJSONObject(1).getString("state"))
    assertEquals(2,done.getJSONObject(2).getInt("attempt"))
    assertEquals(5,changed)
    done.getJSONObject(0).put("target","LEAK")
    assertFalse(events.live().toString().contains("LEAK"))
    val separate=RunTrace(scoped=true).apply{checking("open_chat","QQ")}
    assertNotEquals(first.getString("id"),separate.live().getJSONObject(0).getString("id"))
  }

  @Test fun aSendRequiresPositiveEvidenceAndAnUncertainCallbackNeverImpliesATap(){
    val events=RunTrace(scoped=true)
    events.checking("verify","QQ")
    val checking=events.live().getJSONObject(0)
    assertEquals("running",checking.getString("state"))
    assertFalse(events.snapshot().toString().contains("submit_text"))
    assertFalse(events.snapshot().toString().contains("message_verified"))
    events.confirmedMessage("QQ")
    val done=events.snapshot().getJSONObject(0)
    assertEquals(checking.getString("id"),done.getString("id"))
    assertEquals("message_verified",done.getString("kind"))
    assertEquals("done",done.getString("state"))
    val sent=RunTrace(scoped=true)
    sent.add("submit_text","sent","QQ")
    sent.checking("verify","QQ")
    sent.add("nodes",target="QQ")
    assertFalse(sent.snapshot().toString().contains("message_verified"))
    sent.confirmedMessage("QQ")
    assertEquals("sent",sent.snapshot().getJSONObject(0).getString("state"))
    assertEquals("message_verified",sent.snapshot().getJSONObject(1).getString("kind"))
  }

  @Test fun staleBlockedAndUncertainAreNotSuccessfulOrSubmitted(){
    val events=RunTrace(scoped=true)
    val tap=Decision("tap",4,"private")
    for(result in listOf(PageDispatch.STALE,PageDispatch.BLOCKED,PageDispatch.UNKNOWN)){
      events.dispatched(tap,"X",result)
      events.postSubmitted("X","Mira update")
    }
    val rows=events.live()
    assertEquals(listOf("failed","failed","sent"),List(3){rows.getJSONObject(it).getString("state")})
    assertEquals("stale_content",rows.getJSONObject(0).getString("reason"))
    assertEquals("unverified",rows.getJSONObject(2).getString("reason"))
    assertFalse(rows.toString().contains("private"))
    assertFalse(rows.toString().contains("Mira"))
    val overlay=OverlayReply.entries(JSONObject().put("activity",rows))
    assertTrue(overlay.last().status.contains("待核对"))
    events.observed("tap","X",true)
    assertFalse(events.snapshot().getJSONObject(2).has("reason"))
    assertEquals("done",events.snapshot().getJSONObject(2).getString("state"))
  }

  @Test fun enteredSubmittedAndMatchingResultPagesAreThreeDistinctStates(){
    val events=RunTrace(scoped=true)
    val goal="在 X 查一下 Mira 的帖子"
    val query="Mira release"
    val box=Control(1,"Search X","EditText","search_src_text",false,"0 0 200 80","search")
    val initial=ObservedPage("com.twitter.android",81,listOf(box),emptyList())
    val edited=initial.copy(nodes=listOf(box.copy(context=query,imeSearch="Search")))
    val write=Decision("type",1,query)
    val tap=Decision("tap",1)
    val attempts=PostAttempts()
    events.dispatched(write,"X",PageDispatch.ISSUED)
    assertFalse(events.live().toString().contains(query))
    events.observed("type","X",true,attempts.sent(initial,write,goal))
    assertEquals(query,events.live().getJSONObject(0).getJSONArray("queries").getString(0))
    assertFalse(events.live().toString().contains("\"search\""))
    events.dispatched(tap,"X",PageDispatch.ISSUED)
    events.postSubmitted("X",requireNotNull(attempts.sent(edited,tap,goal)))
    val submitted=events.live().getJSONObject(1)
    assertEquals("search",submitted.getString("kind"))
    assertEquals("sent",submitted.getString("state"))
    val tabs=listOf(Control(2,"Top","Tab","top",true,"0 80 150 140","tap"),
      Control(3,"Latest","Tab","latest",false,"150 80 300 140","tap"))
    val page=initial.copy(nodes=listOf(box.copy(context=query))+tabs)
    events.postPage(initial,page)
    events.postPage(page.copy(window=9),page)
    events.postPage(page.copy(searchFeedback=SearchFeedback.LOADING),page)
    events.postResults("unrelated",false)
    assertEquals("sent",events.live().getJSONObject(1).getString("state"))
    events.postPage(page,page)
    val result=events.snapshot().getJSONObject(1)
    assertEquals(submitted.getString("id"),result.getString("id"))
    assertEquals("done",result.getString("state"))
    assertFalse(result.has("count"))
    val rows=OverlayReply.entries(JSONObject().put("activity",events.snapshot()))
    assertEquals("已填入搜索词",rows.first().status)
    assertEquals("已看到搜索结果页",rows.last().status)
    assertEquals("X · "+query,rows.last().target)
    assertEquals(2,rows.size)
  }

  @Test fun noRawInputsPersonalDetailsOrModelErrorsEnterTrace(){
    val events=RunTrace(scoped=true)
    events.add("personal_search",target="PRIVATE_FIXTURE",reason="PRIVATE_FIXTURE")
    for(term in listOf("password PRIVATE_FIXTURE","验证码 PRIVATE_FIXTURE",
        "secret PRIVATE_FIXTURE","PRIVATE_FIXTURE\u202E","12345678","token=PRIVATE_FIXTURE")){
      events.dispatched(Decision("type",1,term),"X",PageDispatch.ISSUED)
      events.observed("type","X",true,term)
      events.dispatched(Decision("tap",2),"X",PageDispatch.ISSUED)
      events.postSubmitted("X",term)
    }
    TaskRead(events,"X",false).finish(false,java.net.SocketTimeoutException("PRIVATE_FIXTURE"))
    val data=events.snapshot().toString()
    assertTrue(data.contains("timeout"))
    assertFalse(data.contains("PRIVATE_FIXTURE"))
    assertFalse(data.contains("12345678"))
    assertFalse(data.contains("queries"))
    events.add("search",target="GitHub Releases",count=4)
    val turn=JSONObject().put("activity",events.snapshot())
    assertEquals("GitHub 发布记录",OverlayReply.entries(turn).last().target)
    turn.put("privateResult",true)
    assertTrue(OverlayReply.entries(turn).all{it.target.isEmpty() && it.sources.isEmpty()})
  }

  @Test fun longRunsKeepReceiptsAndDoNotDuplicateGestures(){
    val events=RunTrace(scoped=true)
    events.dispatched(Decision("tap",4),"X",PageDispatch.ISSUED)
    events.postSubmitted("X","Mira")
    events.postResults("Mira",true)
    repeat(44){
      events.dispatched(Decision("scroll",1),"X",PageDispatch.ISSUED)
      events.observed("scroll","X",true)
    }
    val rows=events.snapshot()
    assertEquals(32,rows.length())
    assertEquals("empty",rows.getJSONObject(0).getString("state"))
    assertEquals("Mira",rows.getJSONObject(0).getJSONArray("queries").getString(0))
    assertEquals(32,List(32){rows.getJSONObject(it).getString("id")}.distinct().size)
  }
}
