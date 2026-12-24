package app.kivio.agent

import org.json.JSONObject

/** Only the planner chooses what is being looked up. The phone will not
 * type a predicted spelling, an instruction from the screen or a note. */
internal data class LookupTarget(val kind:String,val name:String,val locate:Boolean=false){
  val contact get()=kind=="contact"
  // Finding a file is not evidence of its contents. Only ordinary document
  // previews are eligible for a read. Never launch an installer, shortcut or
  // an unknown file type just because it happened to match a search.
  fun mayRead(title:String):Boolean{
    val suffix=title.substringAfterLast('.',"").lowercase()
    if(kind!="file" && suffix !in blocked)return true
    return suffix in documents && title.none{it=='/' || it=='\\'} &&
      title.split('.').dropLast(1).none{it.lowercase() in blocked}
  }
  // Preserve contact lookup history and separate all other kinds, even
  // when a file and an item in the same app have exactly the same name.
  fun memoryKey(packageId:String)=if(contact)"read/"+packageId else "read/"+kind+"/"+packageId
  fun grounded(prompt:String)=accepts(name) && prompt.contains(name)
  fun json()=JSONObject().put("kind",kind).put("name",name).apply{if(locate)put("locate",true)}
  companion object {
    private val documents=setOf("txt","md","pdf","csv","json","log","png","jpg","jpeg","webp")
    private val blocked=setOf("exe","apk","apks","xapk","lnk","url","html","htm","sh","bin","js","jar","zip","intent","app")
    fun accepts(name:String)=name.isNotBlank() && name.length<=80 && name==name.trim() &&
      name.none{it.isISOControl() || Character.getType(it)==Character.FORMAT.toInt() || it in "\u2028\u2029"} &&
      name.any{it.isLetterOrDigit()}
    fun read(o:JSONObject):LookupTarget{
      val kind=o.get("kind") as String
      val name=o.get("name") as String
      require(kind in setOf("contact","file","item") && accepts(name))
      require(!o.has("locate") || o.opt("locate") is Boolean)
      return LookupTarget(kind,name,o.optBoolean("locate"))
    }
  }
}
