package app.kivio.agent

import android.icu.lang.UScript
import android.icu.util.ULocale
import java.util.Locale

/** Pick a voice for an already generated answer, without sending the text to
 * a language detector. A shared script alone cannot distinguish e.g. French
 * and Spanish. For a tie keep the user's language order. */
internal object PlaybackLocales {
  fun ranked(text:String,preferred:List<Locale>):List<Locale> {
    val counts=mutableMapOf<Int,Int>()
    var offset=0
    while(offset<text.length && offset<1024){
      val point=text.codePointAt(offset)
      offset+=Character.charCount(point)
      if(!Character.isLetter(point))continue
      val script=UScript.getScript(point)
      if(script!=UScript.COMMON && script!=UScript.INHERITED && script!=UScript.UNKNOWN)
        counts[script]=(counts[script]?:0)+1
    }
    // ICU supplies locale/script relationships, including locales which
    // use multiple writing systems. A single Han character is not decisive.
    val candidates=preferred.toMutableList()
    for(script in counts.keys){
      val hint=ULocale.forLanguageTag("und-"+UScript.getShortName(script))
      val likely=ULocale.addLikelySubtags(hint)
      candidates.add(Locale.Builder().setLanguage(likely.language).setRegion(likely.country).build())
    }
    return candidates.filter{it.language.isNotBlank() && it.language!="und"}.distinct()
      .map{locale->
        val scripts=UScript.getCode(locale)?:intArrayOf()
        locale to scripts.sumOf{counts[it]?:0}
      }.sortedByDescending{it.second}.map{it.first}
  }
}
