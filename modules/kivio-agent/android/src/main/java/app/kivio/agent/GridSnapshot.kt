package app.kivio.agent

import org.json.JSONObject

/** One immutable visible PTY frame. The full scrollback stays in the Rust parser. */
internal class GridSnapshot(raw: String) {
  private val source = JSONObject(raw)
  val cols = source.getInt("cols")
  val rows = source.getInt("rows")
  val x = source.getInt("x")
  val y = source.getInt("y")
  val cursor = source.getBoolean("cursor")
  val wrapped = source.getBoolean("wrapped")
  val alternate = source.getBoolean("alternate")
  val bracketed = source.getBoolean("bracketed")
  val application = source.getBoolean("application")
  val offset = source.getInt("offset")
  val total = source.getInt("total")
  val wraps = BooleanArray(rows) { source.getJSONArray("wraps").optBoolean(it) }
  internal class Span(val left: Int, val right: Int, val foreground: Int, val background: Int, val flags: Int, val text: String)
  val lines = Array(rows) { y ->
    val row = source.getJSONArray("lines").getJSONArray(y)
    Array(row.length()) { i ->
      val s = row.getJSONArray(i)
      Span(s.getInt(0), s.getInt(1), s.getInt(2), s.getInt(3), s.getInt(4), s.getString(5))
    }
  }

  /** Merge soft wraps only. Never include undisplayed history or OSC titles. */
  fun copy(start: Int = 0, end: Int = rows-1): String {
    val first = minOf(start,end).coerceIn(0,rows-1)
    val last = maxOf(start,end).coerceIn(first,rows-1)
    return buildString {
      for (row in first..last) {
        if (row > first && !wraps[row-1]) append('\n')
        var col = 0
        lines[row].forEach {
          if (it.left > col) append(" ".repeat(it.left-col))
          append(it.text)
          col = it.right
        }
        if (!wraps[row]) while (lastOrNull() == ' ') deleteCharAt(lastIndex)
      }
    }.trimEnd()
  }
}

internal object GridMetrics {
  // ConPTY's standard directory listing reserves most of a narrow portrait
  // terminal for metadata. Recover a readable name column without reducing
  // text height, clipping CJK cells, or changing large accessibility sizes.
  fun cell(available:Float, natural:Float, font:Int, windows:Boolean):Float{
    if(!windows || font>13 || available<=0f || natural<=0f)return natural
    val target=if(font<=11)80 else 68
    val fitted=available/(target+.02f)
    return fitted.coerceIn(natural*.865f,natural)
  }
}

internal object GridInput {
  // Pasted text can contain line breaks and control bytes even when the user
  // didn't tap our Paste button. The same review policy applies to IME commits.
  fun needsReview(value: String) = value.length > 512 ||
    value.any { it < ' ' || it in '\u007f'..'\u009f' || it == '\u2028' || it == '\u2029' }
  fun paste(text: String, bracketed: Boolean): String? {
    if (text.isEmpty() || text.length > 16384 || text.any { it < ' ' && it !in "\t\r\n" || it in '\u007f'..'\u009f' })
      return null
    val clean = text.replace("\r\n","\r").replace('\n','\r')
    return if (bracketed) "\u001b[200~$clean\u001b[201~" else clean
  }
  fun key(char: Int, ctrl: Boolean, alt: Boolean): String? {
    if (char <= 0 || !Character.isValidCodePoint(char) || char in 0xd800..0xdfff) return null
    val value = when {
      ctrl && (char in 64..95 || char in 97..122 || char == 32) -> (char and 31).toChar().toString()
      ctrl && char == 63 -> "\u007f"
      else -> String(Character.toChars(char))
    }
    return if (alt) "\u001b$value" else value
  }
}
