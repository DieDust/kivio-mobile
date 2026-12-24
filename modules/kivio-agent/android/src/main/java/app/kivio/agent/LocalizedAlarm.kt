package app.kivio.agent

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.AbsoluteUnit
import android.icu.text.RelativeDateTimeFormatter.Direction
import java.text.DateFormatSymbols
import java.util.Locale

/** Verify a proposed one-shot alarm. Android's clock intent has no one-shot
 * date field. A translated date or an unsupported weekday cannot be dropped. */
internal object LocalizedAlarm {
  private val time=Regex("""([0-9]{1,2})[:：]([0-9]{2})""")

  fun time(goal:String,quote:String,value:String):String? {
    if(!LocalizedTimer.literal(goal,quote))return null
    val (h,m)=time.matchEntire(LocalizedTimer.normalized(quote))?.destructured?:return null
    if(h.toInt()>23 || m.toInt()>59)return null
    // A separate period word (e.g. "in the afternoon") could change the
    // hour. A disagreement with the model therefore requires clarification.
    return value.takeIf{it==h.padStart(2,'0')+":"+m}
  }

  internal fun calendarName(goal:String,locale:Locale):Boolean {
    val symbols=DateFormatSymbols.getInstance(locale)
    val calendarNames=symbols.weekdays.asSequence()+symbols.months.asSequence()
    // A month may be embedded in an unrelated word ("mai" in "demain").
    // Word boundaries come from the locale, not a split on ASCII spaces.
    return LocalizedTimer.containsTerm(goal,locale,calendarNames)
  }

  fun matchesDay(goal:String,day:String,locale:Locale,tomorrow:Boolean):Boolean {
    return runCatching{
      if(calendarName(goal,locale))return false
      val format=RelativeDateTimeFormatter.getInstance(locale)
      fun word(direction:Direction)=format.format(direction,AbsoluteUnit.DAY)?.takeIf{it.isNotBlank()}
      for(direction in listOf(Direction.LAST_2,Direction.LAST,Direction.NEXT_2)){
        if(word(direction)?.let{goal.contains(it,true)}==true)return false
      }
      val today=word(Direction.THIS)?:return false
      val next=word(Direction.NEXT)?:return false
      val expected=if(tomorrow)next else today
      val other=if(tomorrow)today else next
      if(goal.contains(other,true))return false
      if(day.isBlank())return !goal.contains(expected,true)
      day.equals(expected,true) && goal.contains(day,true) &&
        goal.indexOf(day,ignoreCase=true)==goal.lastIndexOf(day,ignoreCase=true)
    }.getOrDefault(false)
  }
}
