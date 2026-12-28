package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

class FrameReadingsTest {
  private val page=ObservedPage("sample.read",3,emptyList(),emptyList(),viewport=listOf(0,0,640,960))
  private val line=ScreenLine("History",40,90,170,131)
  private val frame=ScreenReading(640,960,listOf(line))
  private var clock=0L
  private val trail=PageProgress()
  private val frames=FrameReadings{clock}
  private var calls=0
  private fun read(on:ObservedPage=page,pixel:Int=1,body:ScreenReading?=frame,cache:FrameReadings=frames)=
    cache.reuse(on,640,960,on.viewport,{byteArrayOf(pixel.toByte())}){calls++;body}

  @Test fun aStaticFrameSharesOnlyDerivedTextWithinOneWindowAndDeadline(){
    val first=read()
    repeat(4){val next=read();assertEquals(first,next);assertNotSame(first,next)}
    assertEquals(1,calls)
    clock=4001L
    read()
    read(pixel=2)
    read(page.copy(window=5),2)
    read(page.copy(app="other",window=5),2)
    read(page.copy(viewport=listOf(1,0,641,960)),2)
    assertEquals(6,calls)
    read(cache=trail.frames)
    trail.clear()
    read(cache=trail.frames)
    assertEquals(8,calls)
  }

  @Test fun protectedLoadingFailedOrPartialFramesCannotSeedOrRestoreCache(){
    for(blocked in listOf(page.copy(blocked=true),page.copy(hasDraft=true),page.copy(hasEditor=true),
        page.copy(searchFeedback=SearchFeedback.LOADING))){
      read();val n=calls
      read(blocked);read(blocked);read()
      assertEquals(n+3,calls)
    }
    for(unsafe in listOf(null,frame.copy(complete=false),frame.copy(lines=emptyList()),
        frame.copy(lines=listOf(line.copy(text="passcode"))),frame.copy(height=958))){
      frames.clear()
      val n=calls
      read(body=unsafe);read(body=unsafe);read()
      assertEquals(n+3,calls)
    }
    frames.clear()
    frames.reuse(page,640,960,page.viewport,{byteArrayOf(1)}){frames.clear();frame}
    val n=calls
    read()
    assertEquals(n+1,calls)
  }

  @Test fun secondGapNeedsTheSamePixelsGoalAndNoOtherRoute(){
    for(change in listOf("none","content","goal","route","loading")){
      val progress=PageProgress()
      fun observe(on:ObservedPage=page,route:Boolean=false){
        progress.observeOptions(on,on.nodes,false,canRead=route,readOnlyPage=true)
      }
      observe()
      val state=JSONObject().put("goal","Read History")
      val key=checkNotNull(progress.emptyFrameKey(page,state))
      read(cache=progress.frames)
      val answer=Decision("ask",reason=PageProgress.CONTROL_GAP)
      progress.answeredImage(byteArrayOf(9))
      progress.rememberEmpty(key,answer)
      assertTrue(progress.recoverWithImage(answer,true))
      val next=if(change=="loading")page.copy(searchFeedback=SearchFeedback.LOADING) else page
      observe(next,change=="route")
      if(change=="goal")state.put("goal","Read Details")
      val reading=read(next,if(change=="content")2 else 1,cache=progress.frames)
      val newKey=progress.emptyFrameKey(next,state)
      assertEquals(change,change=="none",progress.repeatedGap(newKey,reading))
      assertFalse(progress.repeatedGap(newKey,reading))
    }
  }
}
