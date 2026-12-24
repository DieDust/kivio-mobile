package app.kivio.agent

import java.time.Instant
import java.time.ZoneId
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ScheduleBookTest {
  private val utc=ZoneId.of("UTC")
  private fun instant(v:String)=Instant.parse(v).toEpochMilli()
  private val friday=instant("2026-09-04T19:00:00Z")
  private val monday=instant("2026-09-07T08:00:00Z")
  private val storage=JSONArray()
  private val book=ScheduleBook(storage)
  private fun item(id:String)=JSONObject().put("id",id)
  private fun form(freq:String="once")=JSONObject().put("repeat",freq).put("kind","status").put("time","08:00")
  private fun save(data:JSONObject)=book.command("save",data,friday,utc,"binding")
  private fun fails(action:()->Any?){assertTrue(runCatching{action()}.isFailure)}

  @Test fun clockHandlesWeekendsAndTheExactBoundary(){
    assertEquals(monday,ScheduleClock.next("weekdays","08:00",friday,utc))
    assertEquals(monday,ScheduleClock.next("once","08:00",monday-1,utc))
    assertEquals(monday+86_400_000,ScheduleClock.next("daily","08:00",monday,utc))
    assertEquals(monday+60_000,ScheduleClock.next("weekdays","08:01",monday,utc))
  }
  @Test fun dstGapAndRepeatedWallHourOnlyRunOnce(){
    val ny=ZoneId.of("America/New_York")
    assertEquals(instant("2026-03-08T07:15:00Z"),ScheduleClock.next("daily","02:15",instant("2026-03-08T01:00:00Z"),ny))
    val first=instant("2026-11-01T05:15:00Z")
    assertEquals(first,ScheduleClock.next("daily","01:15",first-1000L,ny))
    assertEquals(instant("2026-11-02T06:15:00Z"),ScheduleClock.next("daily","01:15",first+1L,ny))
  }
  @Test fun minuteShortcutPersistsAClaimAndCannotRunTwice(){
    val id=save(form().put("inMinute",true))
    assertEquals(friday+60_000,book.upcoming())
    assertNull(book.claim(friday+59_999,utc))
    val run=book.claim(friday+60_000,utc)!!
    assertEquals(id,run.id)
    assertNull(book.upcoming())
    assertNull(book.claim(friday+61_000,utc))
    fails{book.claim(friday+61_000,utc,id)}
    fails{book.command("delete",item(id),friday,utc)}
    assertFalse(book.complete(run.copy(run="stale"),ScheduleOutcome("ok")))
    assertTrue(book.complete(run,ScheduleOutcome("ok","result")))
    assertFalse(book.complete(run,ScheduleOutcome("failed")))
    val last=book.view().getJSONObject(0)
    assertFalse(last.getBoolean("enabled"))
    assertEquals("result",last.getString("result"))
  }
  @Test fun restartSkipsBacklogAndRetainsTheNextRepeat(){
    save(form("weekdays"))
    book.claim(monday+3*86_400_000,utc)!!
    val after=ScheduleBook(JSONArray(storage.toString()))
    assertTrue(after.recover())
    assertFalse(after.recover())
    assertEquals("interrupted",after.view().getJSONObject(0).getString("status"))
    assertNull(after.claim(monday+3*86_400_000,utc))
    assertEquals(monday+4*86_400_000,after.upcoming())
  }
  @Test fun manualCheckDoesNotConsumeFutureTime(){
    val id=save(form("weekdays"))
    val claim=book.claim(friday,utc,id)!!
    assertNull(book.upcoming())
    assertTrue(book.complete(claim,ScheduleOutcome("review","","approval")))
    assertEquals(monday,book.upcoming())
    assertEquals(id,book.claim(monday,utc)!!.id)
  }
  @Test fun togglingAndTimeZoneChangesRespectDisabledItems(){
    val id=save(form("weekdays"))
    val tokyo=ZoneId.of("Asia/Tokyo")
    book.rebase(friday,tokyo)
    assertEquals(monday-9*3600_000,book.upcoming())
    book.command("toggle",item(id).put("enabled",false),friday,tokyo)
    assertNull(book.upcoming())
    book.rebase(monday,utc)
    book.command("toggle",item(id).put("enabled",true),monday+1,utc)
    assertEquals(monday+86_400_000,book.upcoming())
    book.command("delete",item(id),monday,utc)
    assertEquals(0,book.view().length())
  }
  @Test fun recordsContainOnlySelectedFieldsAndTheViewNeverExposesTheBinding(){
    val id=save(form("daily").put("kind","agent").put("model","Test").put("profile","A").put("decisionProfile","B").put("prompt","Hello").put("apiKey","unused"))
    assertFalse(storage.toString().contains("unused"))
    assertFalse(book.view().getJSONObject(0).has("binding"))
    book.view().getJSONObject(0).put("enabled",false)
    assertTrue(book.view().getJSONObject(0).getBoolean("enabled"))
    save(form().put("kind","reminder").put("prompt"," Read ").put("id",id))
    assertEquals(1,storage.length())
    assertFalse(storage.getJSONObject(0).has("binding"))
    assertEquals("Read",book.view().getJSONObject(0).getString("prompt"))
  }
  @Test fun runningItemsTakePriorityThenUpcomingThenTheLastCompleted(){
    val soon=save(form("daily"))
    val later=save(form("daily").put("time","10:00"))
    val old=save(form().put("inMinute",true))
    val newer=save(form().put("inMinute",true))
    fun order(): List<String> {
      val view=book.view()
      return (0 until view.length()).map{view.getJSONObject(it).getString("id")}
    }
    assertEquals(old,book.claim(friday+60_000,utc)!!.also{
      book.complete(it,ScheduleOutcome("ok"))
    }.id)
    val next=book.claim(friday+62_000,utc)!!
    assertEquals(newer,order().first())
    book.complete(next,ScheduleOutcome("ok"))
    assertEquals(listOf(soon,later,newer,old),order())
    book.claim(friday+70_000,utc,later)
    assertEquals(listOf(later,soon,newer,old),order())
  }

  @Test fun nextClaimDropsOldReplyAndLinksEvenWhenTheNewRunStops(){
    val id=save(form("daily"))
    val first=book.claim(friday+1000,utc,id)!!
    val link=JSONObject().put("label","Reference").put("url","https://example.org")
    assertTrue(book.complete(first,ScheduleOutcome("ok","reply",
      metrics=JSONArray().put(JSONObject().put("value","33%")),sources=JSONArray().put(link))))
    val previous=book.view().getJSONObject(0)
    assertEquals("Reference",previous.getJSONArray("sources").getJSONObject(0).getString("label"))
    assertEquals(1,previous.getJSONArray("metrics").length())
    val second=book.claim(friday+2000,utc,id)!!
    for(key in listOf("metrics","sources","result","reason")){
      assertFalse(second.request.has(key))
      assertFalse(book.view().getJSONObject(0).has(key))
    }
    assertFalse(book.complete(first,ScheduleOutcome("ok","late response")))
    assertTrue(book.complete(second,ScheduleOutcome("stopped")))
    val stopped=book.view().getJSONObject(0)
    assertEquals("stopped",stopped.getString("status"))
    assertTrue(stopped.getBoolean("enabled"))
    assertFalse(stopped.has("sources"))
    assertFalse(stopped.has("metrics"))
    assertEquals("",stopped.getString("result"))
  }

  @Test fun invalidTimesAndRequestsAreNotStored(){
    for(value in listOf("24:00","-1:00","13:72","02:02:01","7:20"))fails{save(form().put("time",value))}
    fails{save(form().put("kind","agent").put("prompt",""))}
    fails{save(form("hourly"))}
    fails{save(form().put("kind","launch"))}
    assertEquals(0,storage.length())
  }
}
