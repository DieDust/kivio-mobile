package app.kivio.agent

/** A mismatch can select a crop for a second reading, never authorize a
 * correction. Keep all other words, bounding boxes and status lines. */
internal object ReceiptRecheck {
  private fun han(c:Char)=Character.UnicodeScript.of(c.code)==Character.UnicodeScript.HAN

  fun refine(lines:List<ScreenLine>,expected:String,
             read:(ScreenLine,Int,Int)->Pair<String,String>?):List<ScreenLine>{
    val prefix=expected.takeWhile(::han)
    if(prefix.length !in 4..24 || expected.count(Char::isLetterOrDigit)<7)return lines
    var attempts=0
    var revised:MutableList<ScreenLine>?=null
    for(i in lines.indices.reversed().take(12)){
      val row=lines[i]
      val raw=row.text
      val run=raw.takeWhile(::han)
      if(run.length!=prefix.length)continue
      val pos=run.indices.singleOrNull{run[it]!=prefix[it]}?:continue
      if(pos==0 || pos==run.lastIndex)continue
      // The remaining prefix, words and digits must already agree.
      val check=expected.filterNot(Char::isWhitespace)
      val actual=raw.filterNot(Char::isWhitespace)
      if(!check.startsWith(actual.substring(pos+1),pos+1))continue
      if(++attempts>2)break
      val (phrase,glyph)=read(row,pos,run.length)?:continue
      if(phrase!=prefix.substring(pos-1,pos+2) || glyph!=phrase[1].toString())continue
      if(revised==null)revised=lines.toMutableList()
      revised[i]=row.copy(text=raw.replaceRange(pos,pos+1,glyph))
    }
    return revised?:lines
  }
}
