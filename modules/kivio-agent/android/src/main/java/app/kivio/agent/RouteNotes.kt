package app.kivio.agent

import org.json.JSONObject

/** One task's tentative navigation preferences. Only the role of a successful
 * route can survive the task. No page text, account, node ID, launch intent,
 * user parameter, coordinates or approval is representable here. */
internal class RouteNotes {
  enum class Way { FILTER, ROOT, DRAWER, TAB, SHOW }
  class Key private constructor(val code:String, val handler:String, val version:Long) {
    fun permits(way:Way)=when(way){
      Way.SHOW,Way.TAB -> code=="clock.timers" || code=="clock.alarms"
      Way.FILTER -> code in setOf("files.images","files.videos","files.audio","files.documents")
      Way.ROOT,Way.DRAWER -> code.startsWith("files.")
    }
    companion object {
      private val handlers=mapOf("com.android.documentsui" to "af","com.google.android.documentsui" to "gf",
        "com.android.deskclock" to "ac","com.google.android.deskclock" to "gc")
      fun of(app:String,page:String,version:Long):Key? {
        if(version<=0)return null
        val handler=handlers[app]?:return null
        val code=if(handler.last()=='c'){
          if(page !in setOf("timers","alarms"))return null
          "clock.$page"
        }else{
          if(page !in setOf("downloads","recent","images","videos","audio","documents"))return null
          "files.$page"
        }
        return Key(code,handler,version)
      }
    }
    val id get()=code+"/"+handler
  }

  class Attempt internal constructor(internal val key:Key,val preferred:Way?) {
    internal var missed=false
      private set
    internal var result:Way?=null
      private set
    fun rejected(way:Way){if(way==preferred)missed=true}
    fun verified(way:Way){if(key.permits(way))result=way}
  }

  private val attempts=linkedMapOf<String,Attempt>()
  fun begin(book:JSONObject,codes:List<String>,key:Key,now:Long=System.currentTimeMillis()):Attempt? {
    if(!book.optBoolean("remember") || key.code !in codes || attempts.size>=8)return null
    val patterns=book.optJSONArray("patterns")?:return null
    val preferred=(0 until minOf(12,patterns.length())).firstNotNullOfOrNull { index->
      val pattern=patterns.optJSONObject(index)?:return@firstNotNullOfOrNull null
      if(key.code !in pattern.optString("key").split('|'))return@firstNotNullOfOrNull null
      val row=pattern.optJSONObject("routes")?.optJSONObject(key.id)?:return@firstNotNullOfOrNull null
      if(row.optLong("v")!=key.version || !live(row,now))return@firstNotNullOfOrNull null
      Way.entries.firstOrNull{it.name==row.optString("way") && key.permits(it)}
    }
    return Attempt(key,preferred).also{attempts[key.id]=it}
  }

  /** Only the host may commit a verified preference, after the whole task is
   * saved. A failed task may invalidate a stale hint but can never create one. */
  fun record(book:JSONObject,completed:Boolean,now:Long=System.currentTimeMillis()):Boolean {
    if(!book.optBoolean("remember") || attempts.isEmpty())return false
    val patterns=book.optJSONArray("patterns")?:return false
    val target=if(completed)patterns.optJSONObject(0) else null
    var changed=false
    for((id,attempt) in attempts){
      val way=attempt.result?.takeIf{target!=null && attempt.key.code in target.optString("key").split('|')}
      if(!attempt.missed && way==null)continue
      for(i in 0 until minOf(12,patterns.length())){
        val item=patterns.optJSONObject(i)?:continue
        val routes=item.optJSONObject("routes")?:continue
        if(routes.remove(id)!=null)changed=true
        if(routes.length()==0)item.remove("routes")
      }
      if(way!=null && target!=null){
        val routes=target.optJSONObject("routes")?:JSONObject().also{target.put("routes",it)}
        routes.put(id,JSONObject().put("v",attempt.key.version).put("way",way.name).put("at",now))
        changed=true
      }
    }
    return changed
  }
  companion object {
    fun live(row:JSONObject,now:Long):Boolean {
      val saved=row.optLong("at",-1)
      return saved>0L && now>=saved && now-saved<14L*86_400_000L
    }
  }
}
