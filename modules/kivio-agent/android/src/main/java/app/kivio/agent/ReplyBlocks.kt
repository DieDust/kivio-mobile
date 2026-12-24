package app.kivio.agent

import kotlin.math.ceil

/** Inert Markdown blocks for the cold-start assistant. Kept in parity with
 * src/ui/markdown.ts and the column sizing used by the chat transcript. */
internal object ReplyBlocks {
  sealed interface Block
  data class Text(val body: String): Block
  data class Code(val language: String, val body: String): Block
  data class Table(val rows: List<List<String>>): Block {
    data class Column(val label: String, val detail: String, val width: Int)
    fun fit(columns:List<Column>,available:Int,fontScale:Float,numeric:Boolean=false):List<Int>? {
      val n=columns.size
      val min=ceil(80.0*fontScale.coerceAtLeast(1f)).toInt()
      if(n !in 2..4 || columns.sumOf{it.width}<=available)return null
      // Same rule as metricWidths: only the name can shrink. A long
      // currency amount must keep its sign, decimals and unit together.
      if(numeric){
        val rest=columns.drop(1).map{it.width}
        val first=available-rest.sum()
        if(first>=min)return listOf(first)+rest
        if(first+6*rest.size>=min)return listOf(first+6*rest.size)+rest.map{it-6}
        val pair=available-rest.first()
        return if(pair>=min && pair<columns.first().width)listOf(pair)+rest else null
      }
      if(available<min*n)return null
      val weights=columns.map{maxOf(1,it.width-min)}
      val sum=weights.sum()
      var used=0
      return weights.mapIndexed{i,w->
        val size=if(i==n-1)available-used else min+(available-min*n)*w/sum
        used+=size
        size
      }
    }
    fun layout(fontScale: Float, titles: Map<Int,String> = emptyMap()): List<Column> {
      val scale = fontScale.coerceAtLeast(1f)
      val compact = titles.isNotEmpty() && rows.first().size >= 3
      return rows.first().mapIndexed { col, raw ->
        val title = titles[col]
        val original = title ?: raw
        val match = if (compact && title != null) suffix.matchEntire(title) else null
        val label = match?.groupValues?.get(1)?.trim()?.ifEmpty { original } ?: original
        val detail = if (label == original || match == null) "" else
          match.groupValues[2].ifEmpty { match.groupValues[3] }.trim()
        var span = units(label) * 1.06 * 8.5
        if (compact && title != null) span = maxOf(span, units(detail) * 7) + 18
        for (i in 1 until rows.size) span = maxOf(span, units(rows[i][col]) * 8.5)
        val base = if (compact) maxOf(61.0, 18 + span) else maxOf(92.0, 28 + span)
        val width = ceil(minOf(220.0, base) * scale).toInt() + if (!compact && title != null) 17 else 0
        Column(label, detail, width)
      }
    }
  }
  private val suffix = Regex("""^([^()（）]+?)[ \t]*(?:\(([^()（）]{1,12})\)|（([^()（）]{1,12})）)$""")
  private fun units(raw: String): Double {
    val text = markdownLabel.replace(raw.trim(), "$1")
    var size = 0.0
    for (c in text) {
      if (c == '*' || c == '~' || c == '`') continue
      size += if (c.code > 0x024f) 1.85 else 1.0
    }
    return size
  }
  private val markdownLabel = Regex("""!?\[([^\]\n]*)\]\([^)\n]*\)""")
  private val opener = Regex("""^[ \t]{0,3}(`{3,}|~{3,})[ \t]*([\w+#.\-]{0,32})""")
  private val separator = Regex(""":?-{3,}:?""")
  private fun cells(row: String): List<String> =
    row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

  private fun table(lines: List<String>, start: Int): Table? {
    if (!lines[start].contains('|') || start+1 >= lines.size || !lines[start+1].contains("---")) return null
    val rule = cells(lines[start+1])
    if (rule.size !in 2..12 || !rule.all { separator.matches(it) }) return null
    val result = mutableListOf<List<String>>()
    var index = start
    while (index < lines.size && lines[index].contains('|')) {
      if (index - start >= 60 || lines[index].contains("\\|")) return null
      val values = cells(lines[index])
      if (values.size != rule.size) return null
      if (index != start+1) result.add(values)
      index++
    }
    return Table(result)
  }

  fun split(raw: String): List<Block> {
    if (!raw.contains('|') && !raw.contains("```") && !raw.contains("~~~")) return listOf(Text(raw))
    val lines = raw.lines()
    val list = mutableListOf<Block>()
    var pos = 0
    var begin = 0
    fun flush() {
      if (pos <= begin) return
      val body = lines.subList(begin, pos).joinToString("\n").trim('\n')
      if (body.isNotBlank()) list.add(Text(body))
    }
    while (pos < lines.size) {
      val fence = opener.find(lines[pos])
      if (fence != null) {
        flush()
        val marker = fence.groupValues[1]
        val start = ++pos
        while (pos < lines.size) {
          val end = lines[pos].trim()
          if (end.startsWith(marker) && end.all { it == marker.first() }) break
          pos++
        }
        list.add(Code(fence.groupValues[2],lines.subList(start, pos).joinToString("\n")))
        if (pos < lines.size) pos++
        begin = pos
      } else {
        val values = table(lines,pos)
        if (values == null) pos++
        else {
          flush()
          list.add(values)
          pos += values.rows.size+1
          begin = pos
        }
      }
    }
    flush()
    return list
  }
}
