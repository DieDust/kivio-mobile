package app.kivio.agent

/** Keep associations lost by a flat, unique string list. Only siblings
 * aligned on one line qualify. No positions, raw tree or editable content
 * leave this pass. Groups are hints, never new clickable or citable items. */
internal class ReadingRows {
  private data class Cell(val text:String,val left:Int,val top:Int,val right:Int,val bottom:Int){
    fun nextTo(next:Cell):Boolean {
      val overlap=minOf(bottom,next.bottom)-maxOf(top,next.top)
      return right<=next.left && overlap*2>=minOf(bottom-top,next.bottom-next.top)
    }
  }
  private val groups=linkedMapOf<Int,MutableList<Cell>>()
  private var count=0
  fun add(parent:Int,text:String,left:Int,top:Int,right:Int,bottom:Int){
    if(parent<=0 || count>=160 || left>=right || top>=bottom || text.isBlank())return
    count++
    groups.getOrPut(parent){mutableListOf()}.add(Cell(text,left,top,right,bottom))
  }
  fun visible(allowed:Set<String>):List<List<String>>{
    val lines=mutableListOf<List<Cell>>()
    for(siblings in groups.values){
      if(siblings.size<2)continue
      val remaining=siblings.filter{it.text in allowed}.sortedBy{it.top}.toMutableList()
      while(remaining.size>=2){
        val seed=remaining.removeAt(0)
        val peers=remaining.filter{seed.nextTo(it) || it.nextTo(seed)}
        if(peers.isEmpty())continue
        remaining.removeAll(peers.toSet())
        val row=(peers+seed).sortedBy{it.left}
        if(row.size in 2..5 && row.zipWithNext().all{(a,b)->a.nextTo(b)} &&
          row.sumOf{it.text.length}<=220 && row.map{it.text}.distinct().size>=2)lines.add(row)
      }
    }
    return lines.sortedBy{it.minOf{c->c.top}}.takeLast(12).map{row->row.map{it.text}}
  }

  companion object {
    /** Restrict to labels which are actually present in the text budget.
     * Keep repeated names, prices, etc. even if one is also the title. */
    fun hints(rows:List<List<String>>,visible:String):List<List<String>>{
      if(rows.isEmpty())return emptyList()
      val lines=visible.lines().toSet()
      val out=mutableListOf<List<String>>()
      var budget=560
      for(row in rows.asReversed()){
        val words=row.map(ScreenPrivacy::scrub)
        if(words.any{it.isBlank() || it !in lines || it.contains("[号码已隐藏]")})continue
        budget-=words.sumOf{it.length}
        if(budget<0)break
        out.add(words)
      }
      return out.asReversed()
    }
  }
}
