package app.kivio.agent

import java.util.Locale
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * Values for a tool the model has already selected. Only a *quoted argument*
 * is parsed here. This code never selects a tool from the user's sentence.
 * Plain integers in existing plans are minutes, the s suffix denotes seconds.
 */
internal object ClockValue {
  private const val maxSeconds=999*60
  private val encoded=Regex("""([1-9]\d{0,4})(s?)""")
  fun seconds(value:String):Int {
    val (n,suffix)=requireNotNull(encoded.matchEntire(value)).destructured
    val total=n.toInt() * if(suffix.isEmpty())60 else 1
    require(total in 1..maxSeconds)
    return total
  }

  fun timerLabel(value:String):String {
    val total=seconds(value)
    return buildString {
      if(total>=60)append("${total/60} 分钟")
      if(total%60>0){
        if(isNotEmpty())append(" ")
        append("${total%60} 秒")
      }
    }
  }

  private const val digits="零一二三四五六七八九"
  private const val num="(?:[0-9]{1,5}|[零〇一二两三四五六七八九十]{1,4})"
  // Used only for quoted arguments after the planner has selected a tool.
  internal fun number(t:String):Int {
    t.toIntOrNull()?.let{return it}
    val value=t.replace('两','二').replace('〇','零')
    if('十' in value){
      val tens=value.substringBefore('十')
      val ones=value.substringAfter('十')
      require(tens.length<=1 && ones.length<=1 && '十' !in ones)
      return (if(tens.isBlank())1 else number(tens))*10+if(ones.isBlank())0 else number(ones)
    }
    require(value.isNotEmpty() && value.all{it in digits})
    return value.fold(0){n,c->n*10+digits.indexOf(c)}
  }

  private const val units="小时|钟头|hours?|hrs?|h|分钟|分|minutes?|mins?|m|秒钟|秒|seconds?|secs?|s"
  private val small=listOf("one","two","three","four","five","six","seven","eight","nine",
    "ten","eleven","twelve","thirteen","fourteen","fifteen","sixteen","seventeen","eighteen","nineteen")
  private val tens=listOf("twenty","thirty","forty","fifty","sixty","seventy","eighty","ninety")
  private val words="(?:"+tens.joinToString("|",prefix="(?:",postfix=")")+
    "(?:[ -](?:"+small.take(9).joinToString("|")+"))?|"+small.joinToString("|")+")"
  private val spoken=Regex("""(?i)(?<![a-z0-9-])$words(?= +(?:$units)(?![a-z]))""")
  private val partialWord=Regex("""(?i)(?:^|[^a-z])(?:$words|hundred|thousand|million|point|half|quarter|minus|negative|zero)(?: +and)?[ -]*$""")
  private fun normalizeDuration(text:String)=spoken.replace(text){match->
    val items=match.value.split(' ','-')
    val tensIndex=tens.indexOf(items.first())
    val value=if(tensIndex>=0)(tensIndex+2)*10+(items.getOrNull(1)?.let{small.indexOf(it)+1}?:0)
      else small.indexOf(items.first())+1
    value.toString()
  }.filterNot{it.isWhitespace()}
  private val part=Regex("""($num|半)(?:个)?($units)(半)?""")
  private val earlierUnit=Regex("""(?i)(?:\d|$words)\s*(?:$units)(?:\s+and)?$""")
  private val anotherPart=Regex("""(?i)^(?:and\s+)?(?:\d|(?:a\s+)?(?:half|quarter)\b|$words\s+(?:$units)\b)""")
  private val splitNumber=Regex("""\d\s+\d""")
  private val cutNumber=Regex("""[\p{N}][,，٫٬/／⁄]\s*$|[+＋−–－-]\s*$""")
  private val laterPeriod=Regex("""(?i)^(?:am|pm)\b""")
  private fun duration(raw:String):String {
    val literal=raw.removeSuffix("之后").removeSuffix("后")
    var end=0
    var previous=86400
    var total=0
    for(m in part.findAll(literal)){
      val (n,unit,half)=m.destructured
      require(m.range.first==end || end>0 && literal.substring(end,m.range.first)=="and")
      val scale=when(unit.first()){
        '小','钟','h'->3600
        '分','m'->60
        else->1
      }
      require(scale<previous)
      val amount=when {
        n=="半"->{require(scale>1 && half.isEmpty());scale/2}
        half.isNotEmpty()->{require(scale>1);number(n)*scale+scale/2}
        else->number(n)*scale
      }
      total+=amount
      previous=scale
      end=m.range.last+1
    }
    require(end==literal.length && total in 1..maxSeconds)
    return if(total%60==0)(total/60).toString() else "${total}s"
  }

  private val time=Regex("""(?:今天|明天)?(上午|下午|傍晚|中午|晚上|早上|早晨|凌晨|今晚|明晚|明早|今早|早|晚)?($num)(?:[:：](\d{1,2})|点钟|[点时](半|一刻|三刻|整|$num)?分?)(am|pm)?""")
  private fun alarm(literal:String):String {
    val (prefix,h,m,words,suffix)=requireNotNull(time.matchEntire(literal)).destructured
    require(prefix.isEmpty() || suffix.isEmpty())
    val hour=number(h)
    val minute=when(val t=m.ifEmpty{words}){
      "","整"->0
      "半"->30
      "一刻"->15
      "三刻"->45
      else->number(t)
    }
    require(hour in 0..23 && minute in 0..59)
    val adjusted=when(prefix.ifEmpty{suffix}){
      "pm","下午","傍晚","晚上","今晚","明晚","晚"->{
        require(hour in 1..12)
        if(hour==12 && (prefix in setOf("晚上","今晚","明晚","晚")))0 else hour%12+12
      }
      "am","凌晨","上午","早上","早晨","明早","今早","早"->{require(hour<=12);hour%12}
      "中午"->when(hour){11,12->hour;1,2->hour+12;else->error("noon")}
      else->hour
    }
    return String.format(Locale.ROOT,"%02d:%02d",adjusted,minute)
  }

  private const val weekday="(?:下|这)?(?:周|星期|礼拜)[一二三四五六日天]"
  private val weekdayStart=Regex("^$weekday")
  private val laterDay=Regex("""(?i)\bday\s+after\s+tomorrow\b""")
  private val datePrefix=Regex("""(?i)(?:今天|今晚|今早|今日|明天|明晚|明早|明日|大后天|后天|$weekday|\b(?:today|tomorrow|tonight|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\b)""")
  private val calendarDate=Regex("""(?:\d{1,4}[-/]\d{1,2}[-/]\d{1,4}|$num(?:月|号|日)|(?i:\b(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:tember)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\.?\s+\d{1,2}\b))""")
  private val adjacentDate=Regex(datePrefix.pattern+"""(?:早上|早晨|上午|下午|中午|傍晚|晚上|凌晨|\s+at)?\s*$""")
  private val ampmHour=Regex("""(\d{1,2})(am|pm)""")

  // Only used after the model has chosen a clock tool. Constrain the
  // extractor to verbatim times so it cannot translate or invent an argument.
  // Consume a day qualifier as part of the source. In 周四九点 the 四
  // belongs to the weekday, not to the hour. checkDay still owns scheduling.
  private val alarmSpan=Regex("""(?i)(?:今天|明天|今日|明日|$weekday)?(?:上午|下午|傍晚|中午|晚上|早上|早晨|凌晨|今晚|明晚|明早|今早|早|晚)?[ ]{0,3}$num[ ]*(?:(?:[:：][ ]*\d{1,2}|点钟|[点时](?:半|一刻|三刻|整|$num)?分?)(?:[ ]*(?:am|pm))?|am|pm)""")
  private val durationPart="""(?:(?:$num|半)(?:个)?[ ]*|(?<![a-z0-9-])$words[ ]+)(?:$units)半?"""
  private val timerSpan=Regex("""(?i)$durationPart(?:[ ]*(?:and[ ]+)?$durationPart){0,2}(?![a-z])""")
  private val safeSpan=Regex("""[a-zA-Z0-9 \u3400-\u9fff:：-]{1,48}""")
  fun spans(tool:String,goal:String):List<String> {
    val pattern=when(tool){
      "alarm"->alarmSpan
      "timer"->timerSpan
      else->return emptyList()
    }
    return pattern.findAll(goal).map{it.value.trim()}.filter{
      safeSpan.matches(it) && quoted(tool,goal,it)!=null
    }.distinct().take(9).toList()
  }

  // Count possible arguments *before* discarding invalid ones. For example,
  // the valid suffix of "0 hours, 3 minutes" isn't a standalone request.
  // Use this same boundary for model quotes, local plans and deferred steps.
  fun argument(tool:String,goal:String,source:String):String? {
    val pattern=when(tool){
      "alarm"->alarmSpan
      "timer"->timerSpan
      else->return null
    }
    val full=pattern.findAll(goal).singleOrNull()?.value?.trim()?:return null
    val value=quoted(tool,goal,source)?:return null
    if(!full.equals(source.trim(),true) && quoted(tool,goal,full)!=value)return null
    return value
  }

  private fun next(time:LocalTime,now:LocalDateTime)=
    now.toLocalDate().plusDays(if(time>now.toLocalTime())0 else 1).atTime(time)

  /** SET_ALARM has no one-shot calendar date. Do not ask Android for a
   * repeating weekday alarm or silently schedule it 24 hours early. */
  private fun checkDay(goal:String,quote:String,day:String,whenToRing:LocalDateTime,now:LocalDateTime):Boolean {
    if(calendarDate.containsMatchIn(goal) || laterDay.containsMatchIn(goal) || datePrefix.findAll(goal).take(2).count()>1)return false
    val prefix=goal.take(goal.indexOf(quote,ignoreCase=true).coerceAtLeast(0)).trimEnd()
    val adjacent=adjacentDate.find(prefix)?.value.orEmpty()
    val inQuote=datePrefix.find(adjacent+quote)?.value.orEmpty()
    if(day.isNotBlank() && !goal.contains(day,ignoreCase=true))return false
    val expected=whenToRing.toLocalDate()
    val today=now.toLocalDate()
    // Providers vary between "今天" and "今天早上". Both must be
    // verbatim spans, and a second, conflicting day is never accepted.
    val extracted=if(day.isBlank())"" else datePrefix.findAll(day).singleOrNull()?.value ?: return false
    val dates=listOf(inQuote,extracted).filter{it.isNotBlank()}
    // A detached date omitted by the extractor is not permission to replace it
    // with "next". Other date formats must be clarified, not silently dropped.
    if(dates.isEmpty() && datePrefix.containsMatchIn(goal))return false
    return dates.all { literal ->
      when(literal.lowercase(Locale.ROOT)){
        "今天","今晚","今早","今日","today","tonight"->expected==today
        "明天","明晚","明早","明日","tomorrow"->expected==today.plusDays(1)
        else->false
      }
    }
  }

  fun upcoming(value:String,now:LocalDateTime=LocalDateTime.now()):LocalDateTime =
    next(LocalTime.parse(value),now)

  fun dispatchTime(value:String,now:LocalDateTime=LocalDateTime.now()):LocalTime {
    val intended=runCatching{LocalDateTime.parse(value)}.getOrNull()?:error("ALARM_EXPIRED")
    val time=intended.toLocalTime()
    require(time.second==0 && time.nano==0 && intended==next(time,now)){"ALARM_EXPIRED"}
    return time
  }

  /** The extractor must return real input, not its own interpretation. An
   * ambiguity or partial number is a reason to ask before firing an intent. */
  fun quoted(tool:String,goal:String,source:String):String? = runCatching {
    require(source.isNotBlank() && source.length<=48)
    val quote=source.trim()
    val start=goal.indexOf(quote,ignoreCase=true)
    require(start>=0)
    val before=goal.take(start).trimEnd()
    val after=goal.drop(start+quote.length).trimStart()
    val numeric="0123456789零〇一二两三四五六七八九十.．:"
    require(before.lastOrNull()?.let{it !in numeric}!=false)
    // A final full stop is punctuation, a decimal point is part of a number.
    val rest=if(after.startsWith('.') || after.startsWith('．')){
      require(after.getOrNull(1)?.isDigit()!=true)
      after.drop(1)
    }else after
    require(rest.firstOrNull()?.let{it !in numeric && it !in "半刻"}!=false)
    require(!splitNumber.containsMatchIn(quote))
    if(tool=="timer"){
      require(!partialWord.containsMatchIn(before) && !cutNumber.containsMatchIn(before))
      require(start==0 || quote.first().lowercaseChar() !in 'a'..'z' ||
        goal[start-1].lowercaseChar() !in 'a'..'z')
      require(listOf("小时","分钟","分","钟头").none{before.endsWith(it)})
      require(!earlierUnit.containsMatchIn(before) && !anotherPart.containsMatchIn(after))
      require(after.firstOrNull()?.let{it !in setOf('秒','分','钟')}!=false)
      require(quote.last().lowercaseChar() !in 'a'..'z' ||
        goal.getOrNull(start+quote.length)?.lowercaseChar()?.let{it in 'a'..'z'}!=true)
    }
    val literal=quote.lowercase(Locale.ROOT).filterNot{it.isWhitespace()}
    when(tool){
      "timer"->duration(normalizeDuration(quote.lowercase(Locale.ROOT)))
      "alarm"->{
        require(!laterPeriod.containsMatchIn(after))
        val period=listOf("早上","早晨","上午","下午","中午","傍晚","晚上","凌晨","今晚","明晚","明早","今早")
          .firstOrNull{before.endsWith(it)}.orEmpty()
        val raw=literal.replaceFirst(weekdayStart,"").removePrefix("tomorrow").removePrefix("today").removePrefix("tonight")
          .removePrefix("at").replaceFirst("明日","明天").replaceFirst("今日","今天")
        val normalized=ampmHour.matchEntire(raw)?.let{it.groupValues[1]+":00"+it.groupValues[2]}?:raw
        alarm(period+normalized)
      }
      else->error("unrelated")
    }
  }.getOrNull()

  /** Shared by a standalone timer and a verified follow-up. Some unit words
   * occur in multiple languages. An English-looking fragment of a longer
   * localized duration cannot bypass the complete literal check. */
  fun timerArgument(goal:String,quote:String,locale:String,value:String):String? {
    val language=LocalizedTimer.locale(locale)?.language
    return when {
      locale.isBlank() || language=="zh" || language=="en" -> argument("timer",goal,quote)
      language==null -> null
      else -> LocalizedTimer.verify(goal,quote,locale,value)
    }
  }

  // duration_seconds is the unambiguous wire format. Older clients use
  // minutes or an s suffix. Never choose between conflicting arguments.
  fun proposedTimer(value:String,secondsField:String):String {
    if(secondsField.isBlank())return value
    val total=seconds(secondsField+"s")
    if(value.isNotEmpty())require(seconds(value)==total)
    return if(total%60==0)(total/60).toString() else total.toString()+"s"
  }

  // The planner has already chosen a standalone timer. A missing or
  // reformatted quote is recoverable only if the *whole* original utterance
  // has one complete duration and it independently agrees with the plan.
  // Deferred actions keep their stricter verbatim requirement, so text
  // inside a message cannot become permission to start a timer.
  private fun standaloneTimer(goal:String,quote:String,locale:String,value:String):String? {
    val language=LocalizedTimer.locale(locale.replace('_','-'))?.language
    if(locale.isNotBlank() && language!="zh" && language!="en")
      return timerArgument(goal,quote,locale,value)
    val original=goal.map{if(it.isDigit())it.digitToInt().digitToChar() else it}.joinToString("")
    val literal=quote.map{if(it.isDigit())it.digitToInt().digitToChar() else it}.joinToString("")
    argument("timer",original,literal)?.let{return it}
    val expected=runCatching{seconds(value)}.getOrNull()?:return null
    val span=timerSpan.findAll(original).singleOrNull()?.value?.trim()?:return null
    val raw=argument("timer",original,span)?:return null
    if(seconds(raw)!=expected)return null
    if(literal.isNotBlank()){
      val normalized=LocalizedTimer.normalized(literal)
      val same=normalized==LocalizedTimer.normalized(span)
      val wrapped=original.contains(literal,true) && literal.contains(span,true)
      val converted=runCatching{duration(normalizeDuration(literal.trim().lowercase(Locale.ROOT)))}.getOrNull()
      if(!same && !wrapped && converted!=raw && literal.trim()!=value)return null
    }
    return raw
  }

  @JvmOverloads
  fun bind(plan:GoalPlan,goal:String,quote:String,now:LocalDateTime=LocalDateTime.now(),defaultEnglish:Boolean=false):GoalPlan {
    val step=plan.steps.singleOrNull()?:return plan
    if(step.tool!="alarm" && step.tool!="timer")return plan
    val locale=LocalizedTimer.locale(plan.timeLocale)
    val english=locale?.let{it.language!="zh"}?:defaultEnglish
    val localAlarm=locale?.takeIf{it.language!="en" && it.language!="zh"}
    val value=if(step.tool=="timer")standaloneTimer(goal,quote,plan.timeLocale,step.value)
      else if(localAlarm!=null)LocalizedAlarm.time(goal,quote.trim(),step.value)
      else argument("alarm",goal,quote)
    if(value==null)return GoalPlan(listOf(GoalStep("ask",value=when{
      step.tool=="timer" && english->"How long should the timer run? Please use numbers, for example 1 min 30 s."
      step.tool=="timer"->"请确认要倒计时多久，例如 1 分 30 秒。"
      english->"What time should the alarm ring? Please specify a time such as 07:30."
      else->"请确认闹钟时间，例如早上 7 点半。"
    })))
    if(step.tool=="alarm"){
      val due=upcoming(value,now)
      val validDay=if(localAlarm==null)checkDay(goal,quote.trim(),step.target,due,now)
        else datePrefix.findAll(goal).all{it.value.equals(step.target,true)} && !calendarDate.containsMatchIn(goal) &&
          LocalizedAlarm.matchesDay(goal,step.target,localAlarm,due.toLocalDate()!=now.toLocalDate())
      if(!validDay)
        return GoalPlan(listOf(GoalStep("ask",value=if(english)
          "The system clock can only schedule the next $value. That doesn't match the requested date. No alarm was set."
          else "系统时钟只能设最近一次 $value，和你指定的日期不符。没有设置闹钟。")))
      return GoalPlan(listOf(step.copy(value=value,target=due.toString(),objective="")),timeLocale=plan.timeLocale)
    }
    return GoalPlan(listOf(step.copy(value=value,objective="",target="")),timeLocale=plan.timeLocale,continues=plan.continues)
  }
}
