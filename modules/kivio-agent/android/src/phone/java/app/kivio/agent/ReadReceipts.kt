package app.kivio.agent

/** Ownership of ordinary page readings within one task. A ref, a substring
 * and an accessibility child can all point at the same underlying record.
 * Only values that have already passed the live / retained page checks enter
 * this class. Never use the proposed answer as a source. */
internal class ReadReceipts(private val items:List<TaskEvidence.Item>) {
  private val groups=items.indices.filter{items[it].ordinary}.groupBy{items[it].app}
  private val labels=mutableMapOf<Int,Set<String>>()
  private val used=mutableMapOf<Int,Set<String>>()

  init {
    for(group in groups.values){
      if(group.size<2)continue
      val all=group.associateWith{terms(items[it].brief()).keys}
      // Shared query words cannot identify a row. Names are derived only
      // from this task, before seeing any candidate answer.
      val common=all.values.flatten().groupingBy{it}.eachCount()
      for(i in group)labels[i]=all.getValue(i).filterTo(mutableSetOf()){common[it]==1}
    }
  }

  fun scoped(i:Int)=i in labels
  fun reserve(i:Int,rows:Set<String>){if(scoped(i))used[i]=rows}
  fun clear()=used.clear()

  /** A change of scope or wording invalidates the affected assignment. */
  fun revised(next:List<TaskEvidence.Item>)=ReadReceipts(next).also{result->
    for((old,rows) in used){
      val i=next.indexOfFirst{it===items[old]}
      if(i>=0)result.reserve(i,rows)
    }
  }

  inner class Surface(app:TargetApp,allowed:Set<String>){
    private val group=groups[app].orEmpty()
    private val rows=if(group.size<2)emptySet() else allowed
    private val children=rows.filter{" · " in it}.flatMap{it.split(" · ")}.toSet()
    private fun owners(text:String):List<Int>{
      val words=terms(text)
      return group.filter{i->labels[i].orEmpty().any{it in words}}
    }
    private val tagged=rows.associateWith(::owners)
    private val reserved=group.flatMap{used[it].orEmpty()}.toSet()
    private val identified=tagged.values.any{it.isNotEmpty()} || reserved.any{owners(it).isNotEmpty()}

    fun source(i:Int,quote:String):String?{
      if(!scoped(i))return quote
      if(i !in group || quote.isBlank())return null
      // Resolve the physical row *before* filtering by desired subject.
      // An ambiguous bare value cannot choose between two identical cells.
      val values=numbers(quote)
      val row=rows.singleOrNull{it !in children && (it==quote ||
        quote.length>=3 && quote in it && numbers(it).containsAll(values))}?:return null
      if(row in reserved || identified && tagged[row]?.singleOrNull()!=i)return null
      // A heading clipped off a result is not its measurement.
      if(identified && quote!=row && values.isEmpty() && number.containsMatchIn(row))return null
      return row
    }
  }

  /** Preserve a faithful summary. If numbers are missing, invented or moved
   * between subjects, render the already checked excerpts locally instead
   * of asking for another observation or trusting the model's rewrite. */
  fun faithful(answer:String,excerpts:Map<Int,String>):Boolean{
    if(excerpts.size<2 || excerpts.size!=items.size)return true
    val expected=excerpts.mapValues{numbers(it.value)}
    val values=expected.values.flatten().toSet()
    if(numbers(answer)!=values)return false
    if(values.isEmpty())return true
    // App identities and ordinals need not occur verbatim in prose. When
    // cross-app association cannot be checked, keep the separate receipts.
    if(groups.size>1)return false
    val words=terms(answer)
    for(group in groups.values){
      if(group.size<2)continue
      val parts=group.map{i->
        val start=labels[i].orEmpty().mapNotNull{words[it]}.minOrNull()?:return false
        start to expected.getValue(i)
      }.sortedBy{it.first}
      if(parts.map{it.second}.distinct().size==1)continue
      for((n,part) in parts.withIndex()){
        val end=parts.getOrNull(n+1)?.first?:answer.length
        if(numbers(answer.substring(part.first,end))!=part.second)return false
      }
    }
    return true
  }

  companion object {
    private val number=Regex("""[+-]?\d+(?:[.:/,-]\d+)*[%％]?""")
    private fun numbers(text:String)=number.findAll(text).map{it.value.replace('％','%')}.toSet()
    private val word=Regex("""[\p{IsHan}]+|[\p{L}\p{M}\d&&[^\p{IsHan}]]+""")
    // CJK labels need not have whitespace boundaries. Keep adjacent pairs
    // instead of letting a common single character own an unrelated row.
    private fun terms(text:String):Map<String,Int> = buildMap {
      for(m in word.findAll(text)){
        val s=m.value
        if(s.length>1 && Character.UnicodeScript.of(s[0].code)==Character.UnicodeScript.HAN){
          for(j in 0 until s.lastIndex)putIfAbsent(s.substring(j,j+2),m.range.first+j)
        }else putIfAbsent(s.lowercase(),m.range.first)
      }
    }
  }
}
