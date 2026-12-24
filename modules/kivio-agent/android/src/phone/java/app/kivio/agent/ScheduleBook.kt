package app.kivio.agent

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Calendar recurrence uses the current local time zone. At DST overlap use
 * only the earlier offset; skip missed repeats instead of running a backlog. */
internal object ScheduleClock {
  fun next(cadence:String,hhmm:String,now:Long,zone:ZoneId):Long {
    require(cadence in setOf("once","daily","weekdays"))
    require(Regex("[0-2][0-9]:[0-5][0-9]").matches(hhmm))
    val time=LocalTime.parse(hhmm)
    val day=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    for(offset in 0L..7L){
      val date=day.plusDays(offset)
      if(cadence=="weekdays" && date.dayOfWeek.value>5)continue
      val at=date.atTime(time).atZone(zone).withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
      if(at>now)return at
    }
    error("No occurrence")
  }
}

internal data class ScheduleClaim(val id:String,val run:String,val request:JSONObject)
internal data class ScheduleOutcome(val state:String,val text:String="",val reason:String="",val metrics:JSONArray?=null,
  val sources:JSONArray?=null)

/** Each command operates on a newly read private file, under a single process
 * lock. The caller must persist a claim before running any model request. */
internal class ScheduleBook(private val rows:JSONArray) {
  private fun items()=(0 until rows.length()).map{rows.getJSONObject(it)}
  private fun row(id:String)=items().single{it.getString("id")==id}
  private fun copy(row:JSONObject)=JSONObject(row.toString())
  fun view():JSONArray=JSONArray().apply{
    val order=compareByDescending<JSONObject>{it.optString("status")=="running"}
      .thenBy{if(it.optBoolean("enabled"))it.getLong("nextAt") else Long.MAX_VALUE}
      .thenByDescending{it.optLong("lastAt")}
    for(item in items().sortedWith(order)){
      val value=copy(item)
      value.remove("binding")
      value.remove("run")
      put(value)
    }
  }
  private fun pending()=items().filter{it.optBoolean("enabled") && it.optString("status")!="running"}
  fun upcoming():Long?=pending().minOfOrNull{it.getLong("nextAt")}
  fun nextKind():String?=pending().minByOrNull{it.getLong("nextAt")}?.getString("kind")
  fun recover():Boolean{
    val running=items().filter{it.optString("status")=="running"}
    for(task in running){
      task.remove("run")
      task.put("status","interrupted").put("reason","interrupted")
    }
    return running.isNotEmpty()
  }
  fun rebase(now:Long,zone:ZoneId) {
    for(item in items()){
      if(!item.optBoolean("enabled") || item.getString("repeat")=="once")continue
      item.put("nextAt",ScheduleClock.next(item.getString("repeat"),item.getString("time"),now,zone))
    }
  }
  fun command(op:String,body:JSONObject,now:Long,zone:ZoneId,binding:String=""):String {
    val id=body.optString("id")
    if(op=="save"){
      val previous=id.takeIf{it.isNotEmpty()}?.let{row(it)}
      require(previous!=null || rows.length()<100)
      require(previous==null || previous.optString("status")!="running")
      val kind=body.getString("kind")
      require(kind in setOf("status","reminder","agent"))
      val repeat=body.getString("repeat")
      val time=body.getString("time")
      val prompt=if(kind=="status")"" else body.getString("prompt").trim().also{require(it.length in 1..2000)}
      val whenDue=if(repeat=="once" && body.optBoolean("inMinute"))now+60000L
        else ScheduleClock.next(repeat,time,now,zone)
      val key=id.ifEmpty{UUID.randomUUID().toString()}
      val task=JSONObject().put("id",key).put("kind",kind).put("prompt",prompt)
        .put("repeat",repeat).put("time",if(body.optBoolean("inMinute")&&repeat=="once")
          Instant.ofEpochMilli(whenDue).atZone(zone).toLocalTime().toString().take(5) else time)
        .put("enabled",true).put("nextAt",whenDue)
      if(kind=="agent"){
        require(binding.isNotBlank())
        task.put("binding",binding).put("model",body.getString("model").take(150))
          .put("profile",body.getString("profile")).put("decisionProfile",body.getString("decisionProfile"))
      }
      if(previous==null)rows.put(task) else rows.put(items().indexOf(previous),task)
      return key
    }
    val task=row(id)
    require(task.optString("status")!="running")
    when(op){
      "delete"->rows.remove(items().indexOf(task))
      "toggle"->{
        val enable=body.getBoolean("enabled")
        if(enable && (!task.optBoolean("enabled") && task.getString("repeat")!="once" || task.getLong("nextAt")<=now))task.put("nextAt",
          ScheduleClock.next(task.getString("repeat"),task.getString("time"),now,zone))
        task.put("enabled",enable)
      }
      else->error("Unknown command")
    }
    return id
  }

  fun claim(now:Long,zone:ZoneId,manual:String?=null):ScheduleClaim? {
    val task=if(manual!=null)row(manual) else items().filter{
      it.optBoolean("enabled") && it.getLong("nextAt")<=now && it.optString("status")!="running"
    }.minByOrNull{it.getLong("nextAt")}?:return null
    require(task.optString("status")!="running")
    if(task.optBoolean("enabled") && task.getLong("nextAt")<=now) {
      val cadence=task.getString("repeat")
      if(cadence=="once")task.put("enabled",false)
      else task.put("nextAt",ScheduleClock.next(cadence,task.getString("time"),now,zone))
    }
    val run=UUID.randomUUID().toString()
    task.put("run",run).put("status","running").put("lastAt",now)
    task.remove("reason")
    task.remove("result")
    task.remove("metrics")
    task.remove("sources")
    return ScheduleClaim(task.getString("id"),run,copy(task))
  }
  fun complete(claim:ScheduleClaim,outcome:ScheduleOutcome):Boolean{
    val current=items().firstOrNull{it.getString("id")==claim.id && it.optString("run")==claim.run}?:return false
    current.remove("run")
    current.put("status",outcome.state).put("result",outcome.text.take(8000).dropLastWhile{it.isHighSurrogate()})
      .put("reason",outcome.reason)
    if(outcome.metrics!=null)current.put("metrics",outcome.metrics)
    if(outcome.sources!=null)current.put("sources",outcome.sources)
    return true
  }
}
