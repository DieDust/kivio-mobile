package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Only catalog IDs survive the end of a task. The optional final ":format" describes
 * what the user wanted from a source, never a new tool call. */
internal object SkillRecipes {
  private val guide by lazy {
    val input=requireNotNull(javaClass.getResourceAsStream("/skill-recipes.json"))
    input.bufferedReader().use{JSONObject(it.readText())}
  }
  private val guides get()=guide.getJSONObject("steps")
  private val formats get()=guide.getJSONObject("formats")
  private fun names(key:String)=guide.getJSONArray(key).let{rows->List(rows.length()){rows.getString(it)}}
  private val independent by lazy{names("independent")}
  private val broad by lazy{names("broad").toSet()}
  private fun row(code:String)=if(code.startsWith(":"))formats.getJSONArray(code.drop(1)) else guides.getJSONArray(code)
  fun format(id:String)=id.isNotEmpty() && formats.has(id)
  fun formatNames()=formats.keys().asSequence().sorted().joinToString("/")
  fun titled(code:String)=row(code).getString(0)
  fun instructions(code:String)=row(code).getString(2)
  fun starter(code:String)=row(code).getString(3)
  fun withFormat(steps:List<String>,form:String):List<String> =
    if(steps.any{it in broad} && format(form)) steps + ":$form" else steps
  fun valid(codes:List<String>):Boolean {
    if(codes.isEmpty() || codes.size>9 || codes.joinToString("|").length>200)return false
    val method=codes.dropLast(if(codes.last().startsWith(":"))1 else 0)
    return method.size in 1..8 && method.all{guides.has(it)} &&
      (method.size==codes.size || method.any{it in broad} && format(codes.last().drop(1)))
  }
  // Read-only status requests commute. Never reorder navigation or discard an
  // intermediate verification in a sequence of dependent actions.
  fun identity(source:String):String {
    val codes=source.split('|')
    if(!valid(codes))return ""
    return if(codes.all{it in independent})independent.filter{it in codes}.joinToString("|") else source
  }
  fun ambiguous(a:String,b:String):Boolean {
    if(a.isEmpty() || b.isEmpty())return false
    if(a.contains("|:") && b.contains("|:"))return false
    return a.substringBefore("|:")==b.substringBefore("|:")
  }
  fun same(a:String,b:String):Boolean {
    val id=identity(a)
    return id.isNotEmpty() && id==identity(b)
  }
  // Repeating an identical operation is not a workflow. A successful
  // change of method, recorded separately by the host, can be learned.
  // Selecting a source and shaping its output are distinct stages.
  fun workflow(source:String)=identity(source).split('|').distinct().size>=2
  fun make(codes:List<String>):JSONObject? {
    if(!valid(codes))return null
    val ordered=identity(codes.joinToString("|")).split('|')
    val labels=ordered.map(::titled)
    val form=ordered.last().startsWith(":")
    val pair=guide.getJSONObject("combinations").optJSONArray(ordered.joinToString("|"))
    val title=when{
      pair!=null -> pair.getString(0)
      labels.size==1 -> labels.first()
      labels.size==2 -> labels.joinToString("与")
      form -> labels.first()+" · "+labels.last()
      else -> labels.take(2).joinToString("与")+"等 "+labels.size+" 项"
    }
    val purpose=pair?.getString(1)?:ordered.joinToString("，"){row(it).getString(1)}
    val starter=pair?.getString(2)?:ordered.joinToString("，"){row(it).getString(3)}
    val instructions=ordered.mapIndexed{i,k->
      (if(ordered.size>1)"${i+1}. " else "")+row(k).getString(2)
    }.joinToString("\n")
    return JSONObject().put("name",title.take(36)).put("brief",purpose.take(92))
      .put("instructions",instructions).put("starter",starter.take(239)+"。")
  }
  fun equivalent(book:JSONObject,codes:List<String>):JSONObject? {
    val source=codes.joinToString("|")
    val list=book.optJSONArray("custom")?:return null
    return (0 until list.length()).mapNotNull{list.optJSONObject(it)}.firstOrNull{matches(it,source)}
  }
  fun matches(item:JSONObject,source:String):Boolean =
    same(item.optString("from"),source) || item.optJSONArray("also")?.let{rows->
      (0 until rows.length()).any{same(rows.optString(it),source)}
    }==true
}
