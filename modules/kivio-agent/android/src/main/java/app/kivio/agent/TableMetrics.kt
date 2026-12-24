package app.kivio.agent

/** Inert, unit-preserving projections of an ordinary Markdown table.
 * The original table remains available unchanged. See tableMetrics.ts. */
internal object TableMetrics {
  private val scalar=Regex("""^([￥¥$€£]?)([+-]?(?:(?:[1-9]\d{0,2}(?:,\d{3})+)|(?:0|[1-9]\d*))(?:\.\d{1,8})?)[ \u00a0]*([%\u2030\u00b0\u2103\u4e00-\u9fffA-Za-z²³]{0,8})$""")
  private val bold=Regex("""^\*\*([^*\n]+)\*\*$""")
  private val beforeCurrency=Regex("""^([+-])([￥¥$€£])(?=[0-9])""")
  private val raw=Regex("""[<>\x00-\x1f\x7f\u202a-\u202e\u2066-\u2069\x60*\[\]]|://|www\.""",RegexOption.IGNORE_CASE)
  private fun plain(s:String)=s.trim().replace(bold,"$1").trim()
  private fun short(s:String)=s.length in 1..40 && !raw.containsMatchIn(s)
  // Match tableMetrics.ts. Keep annotations and unknown units in the title.
  private val suffix=Regex("""^[^()（）]+?[ \t]*(?:\(([^()（）]{1,12})\)|（([^()（）]{1,12})）)$""")
  private val unitPattern=Regex("""(?:[%‰￥¥$€£℃]|°[CF]|USD|CNY|EUR|GBP|JPY|[kMGTP]?i?B|[kcm]?m[²³]?|[km]?g|ms|s|min|h|[mM]?L|[kMG]?Wh|[亿万]?元|[亿万]?人|次|件|个|杯|台|套|份|小时|分钟|天|秒|公里|千克|克|米)(?:/(?:[smh]|人|杯|次|件|小时|天|月|年))?""")
  private fun headerUnit(title:String):String{
    val match=suffix.matchEntire(title)?:return ""
    val unit=(match.groups[1]?:match.groups[2])?.value.orEmpty().trim()
    return unit.takeIf{unitPattern.matches(it)}.orEmpty()
  }
  private val year=Regex("[1-9][0-9]{3}年")
  private val plainYear=Regex("[1-9][0-9]{3}")
  private val month=Regex("(0?[1-9]|1[0-2])月")
  private val iso=Regex("([1-9][0-9]{3})-([0-9]{2})(?:-([0-9]{2}))?")
  private val date=Regex("([1-9][0-9]{3})年([0-9]{1,2})月(?:([0-9]{1,2})日)?")
  private fun period(text:String,axis:String):Pair<String,Int>?{
    if(year.matches(text) || (plainYear.matches(text) && axis.lowercase() in setOf("年","年份","年度","year")))
      return "year" to text.take(4).toInt()
    if(month.matches(text))return "month" to text.dropLast(1).toInt()
    val m=iso.matchEntire(text)?:date.matchEntire(text)?:return null
    val y=m.groupValues[1].toInt()
    val n=m.groupValues[2].toInt()
    if(n !in 1..12)return null
    val day=m.groups[3]?.value?.toInt()?:return "year-month" to y*12+n
    return try{"date" to java.time.LocalDate.of(y,n,day).toEpochDay().toInt()}
      catch(_:java.time.DateTimeException){null}
  }
  data class Selection(val column:Int,val row:Int)
  private val id=Regex("[ab][0-7]")
  fun encode(state:Map<String,Selection>)=org.json.JSONObject().apply{
    for((key,item)in state)put(key,org.json.JSONArray().put(item.column).put(item.row))
  }
  fun validated(view:MobilePresentation.Result,raw:org.json.JSONObject?):Map<String,Selection>{
    if(raw==null||raw.length()==0)return emptyMap()
    require(raw.length()<=16)
    val before by lazy{ReplyBlocks.split(view.body).filterIsInstance<ReplyBlocks.Table>()}
    val after by lazy{ReplyBlocks.split(view.suffix).filterIsInstance<ReplyBlocks.Table>()}
    return raw.keys().asSequence().associateWith{key->
      require(id.matches(key))
      val selection=raw.getJSONArray(key)
      require(selection.length()==2)
      val col=selection.get(0) as Number
      val row=selection.get(1) as Number
      require(col.toDouble()==col.toInt().toDouble() && row.toDouble()==row.toInt().toDouble())
      val table=(if(key.first()=='a')before else after)[key.last().digitToInt()]
      val visual=columns(table.rows).getValue(col.toInt())
      require(row.toInt() in visual.items.indices)
      Selection(col.toInt(),row.toInt())
    }
  }
  fun columns(rows:List<List<String>>):Map<Int,MobilePresentation.Visual>{
    val cols=rows.firstOrNull()?.size?:return emptyMap()
    if(rows.size !in 3..11 || cols !in 2..8 || rows.any{it.size!=cols})return emptyMap()
    val labels=rows.drop(1).map{plain(it.first())}
    if(!labels.all(::short)||labels.distinct().size!=labels.size)return emptyMap()
    val axis=plain(rows[0][0])
    val first=period(labels.first(),axis)
    val ordered=first!=null && labels.indices.all{i->period(labels[i],axis)==(first.first to first.second+i)}
    val out=mutableMapOf<Int,MobilePresentation.Visual>()
    for(j in 1 until cols){
      val title=plain(rows[0][j])
      if(!short(title))continue
      val items=mutableListOf<MobilePresentation.Item>()
      var unit:String?=null
      for(i in 1 until rows.size){
        val cell=plain(rows[i][j])
        if(cell.length>38)break
        val m=scalar.matchEntire(cell.replace(beforeCurrency,"$2$1"))?.groupValues?:break
        if(m[1].isNotEmpty()&&m[3].isNotEmpty())break
        val suffix=m[1].ifEmpty{m[3]}
        if(unit!=null && unit!=suffix)break
        unit=suffix
        val n=m[2].replace(",","")
        val v=n.toDoubleOrNull()?:break
        if(!v.isFinite() || kotlin.math.abs(v)>9007199254740991.0 || n.count(Char::isDigit)>15)break
        items.add(MobilePresentation.Item(labels[i-1],n.toBigDecimal().stripTrailingZeros().let{
          if(it.scale()<0)it.setScale(0)else it
        }))
      }
      if(items.size!=labels.size)continue
      val declared=headerUnit(title)
      val cells=unit.orEmpty()
      if(cells.isNotEmpty() && declared.isNotEmpty() && cells.replace('￥','¥')!=declared.replace('￥','¥'))continue
      out[j]=MobilePresentation.Visual(if(ordered)"line" else "bar",title,items,cells.ifEmpty{declared})
    }
    return out
  }
}
