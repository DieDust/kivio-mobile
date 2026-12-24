package app.kivio.agent

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WakeReadTest {
  private val answer="""{"state":"answer","text":"翻译完成"}"""
  private val ask="""{"state":"ask","text":"Can you show the rest?"}"""
  private val look="""{"state":"look"}"""
  private val text="Pane e pomodoro €8 · Fresh bread and tomatoes"
  private val words=WakeReading.Words(text)
  private val nav=WakeReading.Words("Accueil\nFermer",controlsOnly=true)

  private inner class Fixture {
    var live=true
    var available=true
    var offered=true
    var offline=false
    var textOnly=false
    var imageFirst=false
    var current:WakeReading.Words?=words
    var ocr:String?=text
    var model=mutableListOf(answer)
    var visual:String?=answer
    var onText:()->Unit={}
    var onOcr:()->Unit={}
    var onWait:()->Unit={}
    var onImage:()->Unit={}
    var waits=0
    var scans=0
    var images=0
    val prompts=mutableListOf<Pair<String,Boolean>>()
    val run=WakeRead()
    fun read()=run.run(imageFirst,textOnly,offline,offered,{live},{current},
      {waits++;onWait();available},{scans++;onOcr();ocr},
      {body,canLook->prompts.add(body to canLook);onText();model.removeAt(0)},
      {images++;onImage();visual})
    fun sources()=run.sources.map{it.key}
  }

  @Test fun textFirstDoesNotSealTheStillExpectedPicture(){
    var age=8L
    val arrival=WakeArrival(0){age}
    arrival.delivered(false,true)
    assertTrue(arrival.await(false){true})
    assertTrue(arrival.pendingImage)
    assertTrue(arrival.accepts(true))
    age=WakeReading.ARRIVAL-1
    assertTrue(arrival.accepts(true))
    arrival.delivered(true,true)
    assertTrue(arrival.await(true){true})
    assertFalse(arrival.pendingImage)
    assertFalse(arrival.accepts(true))
    assertFalse(arrival.accepts(false))
    arrival.close()
    assertFalse(arrival.await(false){true})
  }
  @Test fun noCallbackCanReopenAReadAfterItsOriginalDeadline(){
    var age=0L
    val arrival=WakeArrival(0){age}
    arrival.delivered(false,true)
    assertTrue(arrival.await(false){true})
    age=WakeReading.ARRIVAL
    assertFalse(arrival.pendingImage)
    assertFalse(arrival.accepts(true))
    assertTrue(arrival.await(true){true})
    // A null screenshot is definitive. No full delay when text exists.
    val missing=WakeArrival(0){1}
    missing.delivered(true,false)
    missing.delivered(false,true)
    assertTrue(missing.await(true){true})
    assertFalse(missing.accepts(true))
    assertFalse(missing.pendingImage)
  }
  @Test fun closingATicketOrCompletingItsPictureWakesOnlyItsOwnWorker(){
    for(close in listOf(true,false)){
      val arrival=WakeArrival(0){10}
      if(close)arrival.delivered(false,true)
      val entered=CountDownLatch(1)
      val finished=CountDownLatch(1)
      var active:Boolean?=null
      val reader=thread(isDaemon=true){
        active=arrival.await(true){entered.countDown();true}
        finished.countDown()
      }
      assertTrue(entered.await(2,TimeUnit.SECONDS))
      if(close)arrival.close() else {
        arrival.delivered(true,true)
        assertFalse(finished.await(25,TimeUnit.MILLISECONDS))
        arrival.delivered(false,true)
      }
      assertTrue(finished.await(1,TimeUnit.SECONDS))
      reader.join()
      assertEquals(!close,active)
    }
  }
  @Test fun fullTextUsesNoImageNoOcrAndNoWait(){
    val f=Fixture()
    assertFalse(f.read()!!.ask)
    assertEquals(listOf(text to true),f.prompts)
    assertEquals(listOf("screen_system"),f.sources())
    assertEquals(0,f.waits+f.images+f.scans)
    assertNull(f.read())
    assertEquals(1,f.prompts.size)
  }
  @Test fun aModelCanRequestALateImageOnceWhenOrderOrCoverageIsUnclear(){
    for(initial in listOf(look,ask)){
      val f=Fixture().apply{available=false;onText={available=true};model=mutableListOf(initial)}
      assertFalse(f.read()!!.ask)
      assertEquals(1,f.images)
      assertEquals(1,f.waits)
      assertEquals(0,f.scans)
      assertEquals(listOf("screen_system","screen_vision"),f.sources())
      assertNull(f.read())
      assertEquals(1,f.images)
    }
  }
  @Test fun clippedCorruptAndDetachedMenuColumnsAreNotSentAsReliableProse(){
    for(sample in listOf(nav,WakeReading.Words("навигация\uFFFC"),
        WakeReading.Words("un texto cortado",truncated=true),
        WakeReading.Words("麺類\nもりそば\n天ぷらそば\n¥650\n¥980"),
        WakeReading.Words("Café\nLatte\n€3.20\n€4.00"),
        WakeReading.Words("صحن الفلافل\nسلطة\n١٢\n١٧"))){
      val f=Fixture().apply{current=sample}
      assertTrue(sample.text,sample.incomplete)
      assertFalse(f.read()!!.ask)
      assertEquals(1,f.images)
      assertEquals(0,f.scans)
      assertTrue(f.prompts.isEmpty())
    }
    for(value in listOf("こんにちは","خصم ٢٠٪","a + b = 17","Miso soup ¥600\nEdamame ¥350"))
      assertFalse(value,WakeReading.Words(value).incomplete)
  }
  @Test fun explicitImageRequestsHaveOneAttemptAndCanRecoverOnATextEndpoint(){
    val f=Fixture().apply{imageFirst=true;current=nav;visual=null}
    assertFalse(f.read()!!.ask)
    assertEquals(1,f.images)
    assertEquals(1,f.scans)
    assertEquals(listOf(text to false),f.prompts)
    assertEquals(listOf("screen_system","screen_fallback","screen_ocr"),f.sources())
  }
  @Test fun textOnlyOfflineAndTextOnlyConsentCannotShareALateImage(){
    for(mode in listOf("textOnly","offline","offer")){
      val f=Fixture().apply{
        current=nav;imageFirst=true
        textOnly=mode=="textOnly";offline=mode=="offline";offered=mode!="offer"
      }
      val result=f.read()!!
      assertEquals(0,f.images)
      assertEquals(1,f.scans)
      if(f.offline){
        assertEquals(text,result.text)
        assertTrue(f.prompts.isEmpty())
      }else assertEquals(listOf(text to false),f.prompts)
    }
  }
  @Test fun doNotRetryAQuestionOnIdenticalOcrAndNeverRepeatTheOriginalImage(){
    val f=Fixture().apply{model=mutableListOf(ask);visual=null}
    assertTrue(f.read()!!.ask)
    assertEquals(1,f.prompts.size)
    assertEquals(1,f.scans)
    assertEquals(1,f.images)
    val changed=Fixture().apply{model=mutableListOf(look,answer);visual=null;ocr="Fresh bread and tomatoes €8\nSoup €5"}
    assertFalse(changed.read()!!.ask)
    assertEquals(2,changed.prompts.size)
    assertFalse(changed.prompts.last().second)
    assertEquals(1,changed.images)
    assertEquals(1,changed.scans)
  }
  @Test fun cancellationExpiryAndSensitiveLateTreesInvalidateImageSharingAndLateResults(){
    for(point in listOf("start","text","wait","ocr","vision")){
      val f=Fixture().apply{
        model=mutableListOf(look)
        when(point){
          "start"->live=false
          "text"->onText={live=false}
          "wait"->onWait={live=false}
          "ocr"->{current=null;onOcr={live=false}}
          "vision"->onImage={live=false}
        }
      }
      assertNull(point,f.read())
      assertEquals(point,if(point=="vision")1 else 0,f.images)
      assertTrue(f.prompts.size<=1)
    }
    for(late in listOf(true,false)){
      val f=Fixture().apply{
        val safe=nav.copy(protectedImage=true)
        current=if(late)null else safe
        onWait={current=safe}
      }
      f.read()
      assertEquals(0,f.scans+f.images)
      assertTrue(f.prompts.all{!it.second})
    }
  }
  @Test fun observationsAreLocalizedAndNeverContainTextOrPixels(){
    val f=Fixture().apply{model=mutableListOf(look)}
    assertNotNull(f.read())
    val events=RunTrace().apply{screen(f.run,true)}.snapshot()
    assertEquals(2,events.length())
    for(i in 0 until events.length())assertEquals(setOf("kind","state"),events.getJSONObject(i).keys().asSequence().toSet())
    val turn=JSONObject().put("activity",events)
    assertEquals(listOf("读取系统文字","模型查看截图"),OverlayReply.entries(turn).map{it.title})
    assertEquals(listOf("Read system text","Model checked the screenshot"),OverlayReply.entries(turn,english=true).map{it.title})
    val denied=RunTrace().apply{screen(WakeRead(),false)}.snapshot()
    assertEquals("screen_read",denied.getJSONObject(0).getString("kind"))
    assertEquals("failed",denied.getJSONObject(0).getString("state"))
  }
  @Test fun protectedInputDiscoveredDuringOcrDropsTheResultBeforeItCanReachTheModel(){
    val f=Fixture().apply{
      current=null
      ocr="uncleared private field"
      onOcr={current=nav.copy(protectedImage=true)}
    }
    f.read()
    assertEquals(listOf(nav.text to false),f.prompts)
    assertEquals(0,f.images)
    assertEquals(listOf("screen_system"),f.sources())
  }
  @Test fun imageOnlyScreensGetLocalOcrFirstAndNeverRepeatItOnAnEmptyResult(){
    val clear=Fixture().apply{current=null}
    assertEquals("翻译完成",clear.read()!!.text)
    assertEquals(listOf("screen_ocr"),clear.sources())
    assertEquals(0,clear.images)
    val empty=Fixture().apply{current=null;ocr=null}
    assertEquals("翻译完成",empty.read()!!.text)
    assertEquals(1,empty.scans)
    assertEquals(1,empty.images)
    assertEquals(listOf("screen_vision"),empty.sources())
  }
  @Test fun imageOnlyMenuWithBrokenOcrColumnsCanSkipASpeculativeTextAnswer(){
    val f=Fixture().apply{current=null;ocr="Soup\nTea\n€8.50\n€3.00"}
    assertEquals("翻译完成",f.read()!!.text)
    assertEquals(listOf("screen_ocr","screen_vision"),f.sources())
    assertEquals(1,f.scans)
    assertEquals(1,f.images)
    assertTrue(f.prompts.isEmpty())
  }
  @Test fun missingOcrContentCanTriggerOneLookAndInvalidWireDoesNotGrantAVisionRequest(){
    val asked=Fixture().apply{current=null;ocr="Just a heading";model=mutableListOf(look)}
    assertEquals("翻译完成",asked.read()!!.text)
    assertEquals(1,asked.prompts.size)
    assertEquals(1,asked.images)
    val invalid=Fixture().apply{model=mutableListOf("bad JSON",answer);ocr="Other information"}
    assertEquals("翻译完成",invalid.read()!!.text)
    assertEquals(0,invalid.images)
    assertEquals(2,invalid.prompts.size)
    assertFalse(invalid.prompts.last().second)
  }
}
