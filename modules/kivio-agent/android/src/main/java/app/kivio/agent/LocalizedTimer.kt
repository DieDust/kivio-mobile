package app.kivio.agent

import android.icu.text.MeasureFormat
import android.icu.text.MessageFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

/** Verify a duration already proposed by the planner by formatting the number
 * back into the language of the literal. No translated alias can select a tool.
 * ICU MeasureFormat is a formatter only. Its parseObject is unsupported. */
internal object LocalizedTimer {
  private val tag=Regex("[A-Za-z]{2,3}(?:-[A-Za-z]{4})?(?:-(?:[A-Za-z]{2}|[0-9]{3}))?")
  private val spaces=Regex("""[\p{Z}\s]+""")
  private val besideDigit=Regex("""(?<=\d) (?=\p{L})|(?<=\p{L}) (?=\d)""")
  private val digits=Regex("[0-9]+")
  private val extraNumber=Regex("""[\p{N}:%‰/／⁄]""")
  private val unsafePrefix=Regex("""[.．+＋\-−－–/⁄٫٬]$""")
  private val unsafeSuffix=Regex("""^[+＋\-−－–/⁄]""")
  fun locale(code:String):Locale? {
    if(!tag.matches(code))return null
    return Locale.forLanguageTag(code).takeIf{it.language.isNotBlank() && it.language!="und"}
  }

  internal fun containsTerm(text:String,locale:Locale,names:Sequence<String>):Boolean {
    val words=BreakIterator.getWordInstance(locale).apply{setText(text)}
    for(name in names.filter{it.isNotBlank()}){
      var at=text.indexOf(name,ignoreCase=true)
      while(at>=0){
        if(words.isBoundary(at) && words.isBoundary(at+name.length))return true
        at=text.indexOf(name,at+1,ignoreCase=true)
      }
    }
    return false
  }

  // Another component may be spelled out rather than written in digits.
  // Sample singular and plural unit words from the device's locale data.
  private fun unitNames(wide:MeasureFormat)=sequence {
    for(unit in listOf(MeasureUnit.HOUR,MeasureUnit.MINUTE,MeasureUnit.SECOND)){
      for(n in listOf(1,2,5)){
        val name=normalized(wide.formatMeasures(Measure(n,unit))).filterNot{it.isDigit()}.trim()
        if(name.isNotBlank())yield(name)
      }
    }
  }.distinct()

  /** Normalize decimal scripts and typography, never remove decimal marks,
   * signs, unit boundaries between digits or letters from the source. */
  internal fun normalized(text:String):String {
    val value=buildString{
      for(c in Normalizer.normalize(text,Normalizer.Form.NFC).lowercase(Locale.ROOT)){
        when {
          c.isDigit()->append(c.digitToInt())
          c!='\u200e' && c!='\u200f' && c!='\u061c'->append(c)
        }
      }
    }
    return besideDigit.replace(spaces.replace(value," ").trim(),"")
  }

  // A locale hint never permits taking a suffix of an amount or picking
  // one of several quantities. Quoted material must be present exactly once.
  internal fun literal(goal:String,quote:String):Boolean {
    if(quote.length !in 2..64 || quote.any(Char::isISOControl))return false
    val start=goal.indexOf(quote,ignoreCase=true)
    if(start<0 || goal.lastIndexOf(quote,ignoreCase=true)!=start)return false
    val before=goal.take(start)
    val after=goal.drop(start+quote.length)
    if(extraNumber.containsMatchIn(before) || extraNumber.containsMatchIn(after) ||
       unsafePrefix.containsMatchIn(before.trimEnd()) || unsafeSuffix.containsMatchIn(after.trimStart()))return false
    // A Latin/Greek/Cyrillic word may not be taken from inside a larger word.
    fun joined(a:Char?,b:Char?):Boolean {
      if(a==null || b==null || !a.isLetterOrDigit() || !b.isLetterOrDigit())return false
      fun spaced(c:Char)=Character.UnicodeScript.of(c.code) in setOf(
        Character.UnicodeScript.LATIN,Character.UnicodeScript.CYRILLIC,Character.UnicodeScript.GREEK)
      return spaced(a) || spaced(b)
    }
    return !joined(before.lastOrNull(),quote.first()) && !joined(quote.last(),after.firstOrNull())
  }

  fun label(code:String,value:String):String? {
    val locale=locale(code)?:return null
    if(locale.language=="zh")return null
    return runCatching{
      MeasureFormat.getInstance(locale,MeasureFormat.FormatWidth.WIDE)
        .formatMeasures(*measures(ClockValue.seconds(value)).first().toTypedArray())
    }.getOrNull()
  }

  private fun measures(seconds:Int):List<List<Measure>> {
    val parts=buildList{
      if(seconds>=3600)add(Measure(seconds/3600,MeasureUnit.HOUR))
      if(seconds/60%60!=0)add(Measure(seconds/60%60,MeasureUnit.MINUTE))
      if(seconds%60!=0)add(Measure(seconds%60,MeasureUnit.SECOND))
    }
    return buildList{
      add(parts)
      if(seconds>=60 && seconds%60==0)add(listOf(Measure(seconds/60,MeasureUnit.MINUTE)))
      if(seconds>=60)add(listOf(Measure(seconds,MeasureUnit.SECOND)))
    }.distinct()
  }

  fun verify(goal:String,source:String,code:String,value:String):String? {
    val locale=locale(code)?:return null
    // Never route a rejected built-in grammar through a more liberal parser.
    if(locale.language=="en" || locale.language=="zh")return null
    val quote=source.trim()
    if(!literal(goal,quote))return null
    val total=runCatching{ClockValue.seconds(value)}.getOrNull()?:return null
    val expected=normalized(quote)
    if(expected.isBlank())return null
    val matches=runCatching {
      val wide=MeasureFormat.getInstance(locale,MeasureFormat.FormatWidth.WIDE)
      val start=goal.indexOf(quote,ignoreCase=true)
      val remainder=goal.replaceRange(start,start+quote.length," ")
      if(remainder.any{it.isLetter()} && containsTerm(remainder,locale,unitNames(wide)))return null
      val spell by lazy{MessageFormat("{0,spellout}",locale)}
      measures(total).any{parts->
        val rendered=wide.formatMeasures(*parts.toTypedArray())
        if(normalized(rendered)==expected)return@any true
        if(expected.any(Char::isDigit))return@any false
        val words=digits.replace(rendered.map{if(it.isDigit())it.digitToInt().digitToChar() else it}.joinToString("")){
          spell.format(arrayOf(it.value.toInt()))
        }
        normalized(words)==expected
      }
    }.getOrDefault(false)
    return if(!matches)null else if(total%60==0)(total/60).toString() else "${total}s"
  }
}
