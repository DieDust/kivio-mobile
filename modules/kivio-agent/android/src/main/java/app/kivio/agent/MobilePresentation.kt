package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Same inert data contract as phoneVisual.present. Only the local host can add tool receipts. */
internal object MobilePresentation {
  private val start=Regex("""(?:^|\n)[ \t]*```kivio[ \t]*\r?\n""")
  private val end=Regex("""\r?\n[ \t]*```[ \t]*(?:\r?\n|$)""")
  private val code=Regex("""(?m)^[ \t]*```""")
  private val unsafe=Regex("""[<>\x00-\x1f\x7f\u202a-\u202e\u2066-\u2069]|://|www\.""",RegexOption.IGNORE_CASE)
  private fun JSONObject.string(key:String,limit:Int,optional:Boolean=false):String {
    if(optional && isNull(key))return ""
    val text=get(key) as String
    require((optional || text.isNotBlank()) && text.length<=limit && !unsafe.containsMatchIn(text))
    return text
  }

  data class Item(val label:String,val value:Number?=null,val detail:String="",val unit:String="")
  data class Visual(val type:String,val title:String,val items:List<Item>,val unit:String="",
                    val axis:String="",val metric:String="",val table:Boolean=false,
                    val base:Int=0,val count:Int=0) {
    fun quantity(item:Item,servings:Int):String {
      val n=servings.takeIf{it in 1..99}?:count
      val total=Math.round(requireNotNull(item.value).toDouble()*1000)*n
      val milli=Math.round(total.toDouble()/base)
      val value=java.math.BigDecimal.valueOf(milli,3).stripTrailingZeros().toPlainString()
      return when { milli==0L->"＜0.001"; total%base!=0L->"≈$value"; else->value }
    }
    val numeric get()=type=="line" || type=="bar"
    val focus get()=if(type=="line")items.lastIndex else items.indices.maxByOrNull{number(it)}?:0
    fun number(i:Int)=items[i].value?.toDouble()?:0.0
    fun format(amount:String,measure:String=unit,compact:Boolean=false):String {
      val u=measure.trim()
      if(u.isEmpty() || amount=="—")return amount
      if(u.length==1 && u.first() in "￥¥$€£"){
        val sign=amount.take(1).takeIf{it=="-" || it=="+"}.orEmpty()
        return sign+u+amount.drop(sign.length)
      }
      return amount+(if(compact || u.first() in "%‰°℃")"" else " ")+u
    }
    fun label(i:Int)=format(items[i].value.toString())
    fun difference(i:Int):String {
      if(i==0)return "—"
      val a=items[i].value!!.toString().toBigDecimal()
      val b=items[i-1].value!!.toString().toBigDecimal()
      val d=(a-b).stripTrailingZeros()
      val amount=d.toPlainString().takeIf{it.length<=40}?:d.toString()
      return (if(d.signum()>0)"+" else "")+amount
    }
    fun describe(marked:Set<Int>,servings:Int=0):String {
      if(type=="recipe"){
        val n=servings.takeIf{it in 1..99}?:count
        val header=title+" · $n "+unit+if(n==base)"" else "（原配方 $base $unit）"
        return items.joinToString("\n",prefix=header+"\n"){it.label+"  "+quantity(it,n)+" "+it.unit}
      }
      return items.mapIndexed{i,item->
      if(numeric)item.label+"  "+format(item.value.toString(),compact=true) else{
        val prefix=when {type=="timeline"->"";i in marked->"☑ ";else->"☐ "}
        prefix+item.label+if(item.detail.isEmpty())"" else "  "+item.detail
      }
    }.joinToString("\n",prefix=title+"\n")
    }
  }
  data class Result(val body:String,val chart:Visual?=null,val suffix:String=""){
    fun plain(done:Set<Int>,servings:Int=0)=listOf(body,chart?.describe(done,servings).orEmpty(),suffix).filter{it.isNotBlank()}.joinToString("\n\n")
  }
  fun marks(items:JSONArray?)=if(items==null)emptySet() else
    (0 until minOf(10,items.length())).map{items.optInt(it,-1)}.filter{it in 0..9}.toSet()
  fun plain(raw:String,marked:JSONArray?=null,servings:Int=0)=present(raw).plain(marks(marked),servings)
  // A completed card may be followed by more prose. Never surface half a JSON
  // object as selectable UI. Invalid responses remain visible as ordinary text.
  fun live(raw:String):Result {
    val open=start.find(raw)?:return Result(raw)
    val before=raw.substring(0,open.range.first)
    if(code.findAll(before).count()%2!=0)return Result(raw)
    if(end.find(raw,open.range.last+1)!=null)return present(raw)
    if(raw.length-open.range.last>6101)return Result(raw)
    return Result(before.trimEnd().ifBlank{"正在整理结果…"})
  }

  private fun JSONObject.portions(key:String):Int {
    val number=get(key) as Number
    val n=number.toInt()
    require(n in 1..99 && n.toDouble()==number.toDouble())
    return n
  }
  private fun row(data:Any,type:String):JSONObject {
    if(data is JSONObject)return data
    val arr=data as JSONArray
    val item=JSONObject().put("label",arr.get(0))
    when(type){
      "recipe"->{require(arr.length()==3);item.put("value",arr.get(1)).put("unit",arr.get(2))}
      "line","bar"->{require(arr.length()==2);item.put("value",arr.get(1))}
      else->{require(arr.length() in 1..2);if(arr.length()==2)item.put("detail",arr.get(1))}
    }
    return item
  }
  fun present(raw:String):Result {
    val original=Result(raw)
    val open=start.find(raw)?:return original
    val before=raw.substring(0,open.range.first)
    if(code.findAll(before).count()%2!=0)return original
    val first=open.range.last+1
    val close=end.find(raw,first)?:return original
    if(close.range.first-first>6100)return original
    val tail=raw.substring(close.range.last+1)
    val after=tail.trim()
    if(after.isNotEmpty() && !after.startsWith("未获取 · ") && !tail.trimStart(' ','\t','\r').startsWith("\n"))return original
    if(start.containsMatchIn(after))return original
    return runCatching {
      val view=JSONObject(raw.substring(first,close.range.first))
      val type=view.string("type",12)
      val numeric=type in setOf("line","bar")
      val recipe=type=="recipe"
      require(numeric || recipe || type in setOf("timeline","checklist"))
      val fields=when{
        numeric -> setOf("type","title","unit","items","axis","metric","view")
        recipe -> setOf("type","title","unit","items","base","count")
        else -> setOf("type","title","unit","items")
      }
      require(view.keys().asSequence().all{it in fields})
      val base=if(recipe)view.portions("base") else 0
      val count=if(recipe && view.has("count"))view.portions("count") else base
      val unit=if(recipe){if(!view.has("unit") || view.isNull("unit"))"份" else view.string("unit",6)}
        else view.string("unit",14,true)
      val mode=view.string("view",6,true)
      require(mode in setOf("","chart","table") && (numeric || recipe || unit.isEmpty()))
      val items=view.getJSONArray("items")
      require(items.length() in 2..10)
      val labels=mutableSetOf<String>()
      val allowed=when {
        recipe->setOf("label","value","unit")
        numeric->setOf("label","value")
        else->setOf("label","detail")
      }
      val rows=List(items.length()){i->
        val item=row(items.get(i),type)
        require(item.keys().asSequence().all{it in allowed})
        val label=item.string("label",40)
        require(labels.add(label.trim()))
        if(numeric || recipe){
          val value=item.get("value") as Number
          require(kotlin.math.abs(value.toDouble())<=9007199254740991.0)
          val decimal=value.toString().toBigDecimal()
          require(decimal.scale() in -324..350 && decimal.precision()<=40)
          if(recipe){
            require(value.toDouble() in 0.001..1_000_000.0 && decimal.stripTrailingZeros().scale()<=3)
            Item(label,value,unit=item.string("unit",10))
          }else Item(label,value)
        }else Item(label,detail=item.string("detail",160,true))
      }
      val card=Visual(type,view.string("title",64),rows,unit,
        view.string("axis",12,true),view.string("metric",14,true),mode=="table",base,count)
      Result(before.trimEnd(),card,after)
    }.getOrDefault(original)
  }
}
