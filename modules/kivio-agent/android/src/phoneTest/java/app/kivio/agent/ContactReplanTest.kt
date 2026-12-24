package app.kivio.agent

import app.kivio.agent.ContactResultReader.Evidence
import app.kivio.agent.ContactTransfer.*
import app.kivio.agent.ContactResultRecovery.Step.*
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

/** Android-independent model exchange and release decision. A new key
 * represents a new capture. No phone, credentials or actions are used. */
class ContactReplanTest {
  private val area=ContactSection.Label("",0,160,720,1280)
  private val query="清河"
  private val field=Source("search")
  private val page=Page(17,searchText=query,field=field)
  private fun spoken(word:String)=word.map{when(it){
    '清','青'->"qing"
    '河','禾'->"he"
    '竹'->"zhu"
    '影'->"ying"
    else->"x"
  }}.joinToString("")
  private fun started(hint:SearchHint=SearchHint.UNKNOWN,voice:Boolean=true,visible:Boolean=false):ContactTransfer{
    val run=ContactTransfer(MessageRequest(query,"这段正文不能出现在判断请求",dictated=voice,
      surface=if(visible)"visible" else "background",channel=MessageChannel.QQ),::spoken)
    assertEquals(Command(Job.QUERY,text=query),run.next(page.copy(searchText="",searchHint=hint)))
    assertEquals(Job.WAIT,run.next(page).job)
    return run
  }

  private fun sample(text:String="竹影",key:Int=1,seen:Page=page):Evidence{
    val capture=ContactResultFrame.Stamp(seen,area,emptyList(),emptyList(),List(32){key.toByte()})
    val lines=ScreenReading(area.width,area.height,listOf(ScreenLine("最常用",32,171,146,217),
      ScreenLine(text,124,255,210,297), ScreenLine("联系人",124,314,230,345)))
    return Evidence(capture,emptyList(),lines,areas=listOf(ContactArea.scan(lines,area).single()))
  }
  private fun ContactTransfer.step(read:Evidence,text:Boolean=true,image:Boolean=true,allow:Boolean=true)=
    resultReader.planRead(this,read.stamp.page,read.stamp,read.stamp.fingerprint.first().toLong(),text,image){allow}

  @Test fun replacingAnInFlightReadCanUseFreshPixelsWithoutASecondTextCall(){
    for(authorized in listOf(false,true)){
      val run=started()
      val a=sample()
      val b=sample(key=2)
      assertEquals(OCR,run.step(a))
      run.resultReader.accept(a)
      assertEquals(CHECK,run.step(a))
      run.resultReader.accept(a.copy(answer="choose",proposed=a.areas.single()))
      assertEquals(OCR,run.step(b))
      run.resultReader.accept(b)
      assertEquals(if(authorized)LOOK else PASS,run.step(b,image=authorized))
      assertEquals(PASS,run.step(b))
      assertNull(run.selectedRow)
      assertFalse(run.sent)
    }
  }

  private fun missed(run:ContactTransfer,frame:Evidence,image:Boolean=true):Evidence {
    assertEquals(OCR,run.step(frame))
    run.resultReader.accept(frame)
    assertEquals(CHECK,run.step(frame,image=image))
    var result=frame.copy(answer="unknown")
    run.resultReader.accept(result)
    if(image){
      assertEquals(LOOK,run.step(frame))
      result=result.copy(checkedImage=true)
      run.resultReader.accept(result)
    }
    return result
  }
  private fun suggest(plan:ContactLocator.Retry,response:String):String?{
    var calls=0
    val client=AgentPlanner{request->
      calls++
      val messages=request.getJSONArray("messages")
      val system=messages.getJSONObject(0).getString("content")
      val user=JSONObject(messages.getJSONObject(1).get("content") as String)
      assertTrue("\"search\"" in system)
      assertFalse("\"choose\"" in system || "\"look\"" in system)
      assertTrue(user.getString("lastSearchIssue").isNotBlank())
      assertEquals(query,user.getString("recipient"))
      assertEquals(0,user.getJSONArray("contactRows").length())
      assertFalse("竹影" in user.toString() || "正文" in user.toString() || user.has("message"))
      JSONObject().put("choices",JSONArray().put(JSONObject().put("message",JSONObject().put("content",response))))
    }
    return plan.suggest(client,JSONObject().put("model","test")).also{assertEquals(1,calls)}
  }
  @Test fun anUnrelatedRowCanLeadToAChangedQueryAndAFreshReview(){
    for(image in listOf(true,false))for(visible in listOf(true,false)){
      val run=started(visible=visible)
      val miss=missed(run,sample(),image)
      assertEquals(CHECK,run.step(miss,image=image))
      val plan=requireNotNull(run.visualRetry(miss))
      assertEquals(listOf("qinghe","QH"),plan.options)
      val selected=suggest(plan,"""{"type":"search","term":"qh"}""")
      assertEquals("QH",selected)
      run.resultReader.accept(miss.copy(answer="replanned",suggestedQuery=selected))
      assertEquals(PASS,run.step(miss,image=image))
      assertFalse(run.needsAssessment(page))
      assertEquals(Command(Job.QUERY,text="QH"),run.next(page))
      assertEquals(listOf(query,"QH"),run.searchHistory.toList())
      val fresh=page.copy(searchText="QH",contacts=listOf(Contact("青禾",source=Source("new"))))
      repeat(2){assertEquals(Job.WAIT,run.next(fresh).job)}
      assertEquals(Job.REVIEW,run.next(fresh).job)
      assertEquals("青禾",run.candidates.single().name)
      assertNull(run.selectedRow)
      assertFalse(run.sent)
    }
  }

  @Test fun aRetryCannotChooseSomeoneInventANameOrUseAForbiddenSpelling(){
    val run=started(SearchHint.INITIALS_ONLY)
    val miss=missed(run,sample())
    val plan=requireNotNull(run.visualRetry(miss))
    assertEquals(listOf("QH"),plan.options)
    assertFalse(plan.state().getJSONObject("pronunciation").has("pinyin"))
    for(raw in listOf("""{"type":"choose","ids":[1]}""","""{"type":"search","term":"qinghe"}""",
        """{"type":"search","term":"清"}""","""{"type":"send"}""","""{"type":"look"}""",
        """{"type":"search","term":"竹影"}""","""{"type":"unknown"}""","{}")){
      assertNull(raw,suggest(plan,raw))
    }
    assertNull(started(SearchHint.NO_PINYIN).visualRetry(miss))
    assertNull(started(voice=false).visualRetry(miss))
    assertNull(started().visualRetry(sample("青禾")))
    assertNull(started().visualRetry(sample(query)))
    assertNull(started().visualRetry(sample(seen=page.copy(unreadableContacts=true))))
    assertNull(started().visualRetry(sample(seen=page.copy(contacts=listOf(Contact("青禾"))))))
  }

  @Test fun revokedOrStalePlanningResultsCannotChangeTheField(){
    for(reason in listOf("text","image","frame","term","window")){
      val run=started()
      val miss=missed(run,sample())
      assertEquals(CHECK,run.step(miss))
      run.resultReader.accept(miss.copy(answer="replanned",suggestedQuery=if(reason=="term")"清" else "QH"))
      val next=when(reason){
        "frame"->sample(key=2)
        "window"->sample(seen=page.copy(window=29))
        else->miss
      }
      assertEquals(if(reason=="frame")OCR else PASS,run.step(next,text=reason!="text",image=reason!="image"))
      assertEquals(Job.WAIT,run.next(page).job)
      assertEquals(listOf(query),run.searchHistory.toList())
      assertFalse(run.sent)
    }
  }

  @Test fun invalidOrAmbiguousEvidenceNeverIssuesANewSearch(){
    for(answer in listOf("unusable","unknown","look")){
      val run=started()
      val frame=sample("青禾")
      assertEquals(OCR,run.step(frame))
      run.resultReader.accept(frame)
      assertEquals(CHECK,run.step(frame))
      run.resultReader.accept(frame.copy(answer=answer))
      assertEquals(RESAMPLE,run.step(frame,image=false))
      repeat(3){assertEquals(PASS,run.step(frame,image=false))}
      assertEquals(listOf(query),run.searchHistory.toList())
      assertFalse(run.sent)
    }
  }
}
