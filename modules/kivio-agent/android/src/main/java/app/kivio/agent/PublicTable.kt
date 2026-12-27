package app.kivio.agent

import org.jsoup.nodes.Element

/** Preserve header ownership in an otherwise plain-text public document.
 * Only structural HTML supplies the mapping. Leave ambiguous grids alone. */
internal object PublicTable {
  private val identity=Regex("""(?i)^(?:name|project|product|名称|项目|产品|产品名称)$""")
  private val version=Regex("""(?i)^(?:version|version number|release version|版本号?)$""")
  private val headings=setOf("h1","h2","h3","h4","h5","h6")
  private val cells=setOf("th","td")
  const val END=" |。"

  // A row key belongs to its column. Reference versions in the header or
  // decimal measurements elsewhere in the row do not identify that row.
  fun rowVersions(row:String):Set<String>{
    val fields=row.removePrefix("| ").split(" | ")
    val column=fields.singleOrNull{version.matches(it.substringBefore(": "))}
    return ReleaseEvidence.versions(column?.substringAfter(": ")?:row)
  }

  // Never borrow an adjacent row just because the same page mentions the
  // requested entity. Keep all matching rows, including disagreements.
  fun rowsFor(text:String,owner:String,names:Set<String>):String? {
    if(END !in text || text.length>200_000)return null
    val keep=mutableListOf<String>()
    val pieces=text.split(END)
    for((i,piece) in pieces.withIndex()){
      val at=piece.indexOf("| ")
      if(i==pieces.lastIndex || at<0){
        if(ReleaseTargets.matches(piece,owner))return null
        continue
      }
      if(ReleaseTargets.matches(piece.take(at),owner))return null
      val row=piece.substring(at+2)
      if(!ReleaseTargets.matches(row,owner))continue
      val key=row.substringBefore(" | ")
      if(!identity.matches(key.substringBefore(": ")) || !key.substringAfter(": ","").equals(owner,true) ||
          names.any{it!=owner && ReleaseTargets.matches(row,it)})return null
      keep+="| "+row+END
    }
    return keep.takeIf{it.isNotEmpty()}?.joinToString(" ")
  }

  // One structural table, one version column and a literal date cell.
  // Keep only typed values. Repeated keys (including malformed rows)
  // cannot be resolved by row order. Text resembling a grid is never input.
  class Dates(private val days:Map<String,String>,private val keys:Set<String>?=null){
    operator fun get(key:String)=days[key]
    // Only the key column must be completely readable to exclude an
    // entry. Duplicates and invalid dates still block a positive join.
    fun absent(key:String)=keys!=null && key !in keys
  }
  fun text(main:Element,capture:((Dates)->Unit)?=null):String? {
    val tables=main.select("table")
    val lists=main.select("div + ol,div + ul")
    if(tables.isEmpty() && lists.isEmpty())return null
    // Bound expansion across the document, not individually per table.
    var left=200_000
    var changed=false
    for(table in tables.take(32)){
      if(table.parents().any{it.normalName()=="table"} || table.selectFirst("table table")!=null)continue
      val rendered=render(table,left,capture?.takeIf{tables.size==1 && lists.isEmpty()})?:continue
      left-=rendered.length
      table.text(rendered)
      changed=true
    }
    for(list in lists.take(32)){
      if(left<=0 || list.parents().any{it.normalName() in setOf("table","ol","ul")})continue
      val rendered=render(asGrid(list)?:continue,left)?:continue
      left-=rendered.length
      list.text(rendered)
      changed=true
    }
    return if(changed)main.text() else null
  }

  // Some directories have a visible header followed by a list of records.
  // Use only the repeated structure. CSS names can align columns but are
  // never read as data or inserted in the source.
  private fun asGrid(list:Element):Element?{
    val header=list.previousElementSibling()?:return null
    if(header.childrenSize() !in 2..16 || list.childrenSize() !in 2..1000 ||
        list.select("table,ol,ul").any{it!==list} || header.ownText().isNotBlank())return null
    val columns=header.children()
    val layout=columns.map{it.classNames()}
    if(layout.any{it.isEmpty()} || layout.distinct().size!=layout.size)return null
    val table=Element("table")
    val head=table.appendElement("tr")
    columns.forEach{head.appendElement("th").text(it.text())}
    for(item in list.children()){
      if(item.normalName()!="li" || item.ownText().isNotBlank() || item.childrenSize()!=columns.size)return null
      val row=table.appendElement("tr")
      for((i,cell) in item.children().withIndex()){
        if(cell.normalName()!=columns[i].normalName() || cell.classNames()!=layout[i])return null
        row.appendElement("td").text(cell.text())
      }
    }
    return table
  }

  // Expand only a rectangular header. A span in a data row could attach
  // a value to the wrong owner and is deliberately left as plain text.
  private fun labels(headers:List<Element>):List<String>?{
    if(headers.size !in 1..4)return null
    val grid=Array(headers.size){arrayOfNulls<Element>(16)}
    var width=0
    for((y,row) in headers.withIndex()){
      var x=0
      for(cell in row.children()){
        if(cell.normalName() !in cells || cell.attr("scope").equals("row",true))return null
        while(x<16 && grid[y][x]!=null)x++
        val w=if(cell.hasAttr("colspan"))cell.attr("colspan").toIntOrNull()?:return null else 1
        val h=if(cell.hasAttr("rowspan"))cell.attr("rowspan").toIntOrNull()?:return null else 1
        if(w !in 1..(16-x) || h !in 1..(headers.size-y))return null
        for(dy in y until y+h)for(dx in x until x+w){
          if(grid[dy][dx]!=null)return null
          grid[dy][dx]=cell
        }
        x+=w
        width=maxOf(width,x)
      }
    }
    if(width<2)return null
    return (0 until width).map{x->
      grid.map{it[x]?:return null}.distinct().joinToString(" / "){it.text().trim()}
    }
  }

  // Use the closest visible heading within a section. A transparent
  // wrapper can surround the table. Do not cross another data region.
  private fun section(table:Element):String{
    var item=table
    if(item.previousElementSibling()==null && item.parent()?.normalName() in setOf("center","div","figure"))
      item=item.parent()?:return ""
    repeat(8){
      item=item.previousElementSibling()?:return ""
      if(item.normalName() in headings)return item.text().trim()
        .takeIf{it.length in 1..80 && '|' !in it && ReleaseEvidence.versions(it).isEmpty()}.orEmpty()
      if(item.normalName() !in setOf("p","br","hr","div") ||
          item.selectFirst("table,h1,h2,h3,h4,h5,h6,figure,section,article")!=null)return ""
    }
    return ""
  }

  private fun render(table:Element,limit:Int,capture:((Dates)->Unit)?=null):String? {
    if(limit<=0 || table.selectFirst("table > caption table, tfoot")!=null)return null
    val rows=table.select("tr")
    if(rows.size !in 2..1001)return null
    val headers=rows.takeWhile{it.parent()?.normalName()=="thead" ||
      it.children().isNotEmpty() && it.children().all{c->c.normalName()=="th"}}
    if(headers.size==rows.size)return null
    val titles=labels(headers)?:return null
    val named=titles.indices.filter{titles[it].isNotEmpty()}
    if(named.size<2 || titles.any{it.length>64 || '|' in it} ||
        named.distinctBy{titles[it].lowercase()}.size!=named.size)return null
    // Never shift cells when an icon or a repeated action has no label.
    // An unlabelled column with different data may be an identity column.
    val unnamed=titles.indices-named.toSet()
    val actions=mutableMapOf<Int,String>()
    val caption=table.children().firstOrNull{it.normalName()=="caption"}?.text()?.trim().orEmpty()
    if(caption.length>120 || '|' in caption)return null
    // Keep identity columns with the data even when the source orders a
    // date before the key. No implied subject from a search title or host.
    val keys=titles.indices.filter{identity.matches(titles[it])}
    val order=named.sortedBy{when{
      it in keys->0
      version.matches(titles[it])->1
      else->2
    }}
    val key=order.firstOrNull{version.matches(titles[it])}
    val heading=section(table)
    val out=StringBuilder()
    val index=capture?.takeIf{keys.isEmpty() && titles.count(version::matches)==1}
    val days=mutableMapOf<String,String>()
    val seen=mutableSetOf<String>()
    var parsed=0
    for(row in rows.drop(headers.size)){
      val columns=row.children()
      if(columns.size!=titles.size || row.parent()?.normalName()=="thead" ||
          columns.any{it.normalName() !in cells || it.attr("scope").equals("col",true) ||
            it.hasAttr("rowspan") || it.hasAttr("colspan")} ||
          columns.all{it.normalName()=="th"})return null
      val values=columns.map{it.text().trim()}
      if(values.any{it.length>1500 || '|' in it} || keys.any{values[it].isEmpty()})return null
      for(i in unnamed){
        val value=values[i]
        if(value.length>40 || value.any{it.isDigit()} || columns[i].normalName()!="td" ||
            actions.getOrPut(i){value}!=value)return null
      }
      if(out.isNotEmpty())out.append(' ')
      val start=out.length
      out.append("| ")
      if(keys.isEmpty()){
        val label=caption.ifEmpty{heading.takeIf{key!=null && bareVersion(values[key])}.orEmpty()}
        if(label.isNotEmpty())out.append(label).append(" | ")
      }
      out.append(order.joinToString(" | "){i->titles[i]+": "+values[i]})
      for(i in unnamed)if(values[i].isNotEmpty())out.append(" | ").append(values[i])
      out.append(END)
      if(out.length>limit)return null
      if(index!=null && key!=null){
        val item=ReleaseEvidence.mentions(values[key]).singleOrNull()?:continue
        val code=item.second
        if(item.first.first==0 && item.first.last==values[key].lastIndex)parsed++
        if(!seen.add(code)){days.remove(code);continue}
        if(item.first.first!=0 || item.first.last!=values[key].lastIndex)continue
        val date=named.mapNotNull{ReleaseDates.cell(values[it])}.singleOrNull()?:continue
        val record=out.substring(start)
        if(ReleaseDates.published(record)==setOf(date) && ReleaseDates.stated(record,true)==setOf(date))
          days[code]=date
      }
    }
    if(days.size>=2)index?.invoke(Dates(days.toMap(),seen.takeIf{parsed==rows.size-headers.size}?.toSet()))
    return out.toString()
  }

  private fun bareVersion(value:String):Boolean{
    val item=ReleaseEvidence.mentions(value).singleOrNull()?:return false
    return item.first.first==0 && item.first.last==value.lastIndex
  }
}
