package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ClockLocaleTest {
  @Test fun verifyLocalClockDigitsAndRejectConflictingOrDetachedTimes(){
    assertEquals("07:30",LocalizedAlarm.time("７：３０に設定","７：３０","07:30"))
    assertEquals("07:30",LocalizedAlarm.time("الساعة ٧:٣٠","٧:٣٠","07:30"))
    assertNull(LocalizedAlarm.time("7:30 de la tarde","7:30","19:30"))
    assertNull(LocalizedAlarm.time("07:30 ou 09:30","07:30","07:30"))
    assertNull(LocalizedAlarm.time("27:30","27:30","27:30"))
    assertNull(LocalizedAlarm.time("７：３０","7:30","07:30"))
    for(code in listOf("es","fr","ja","ar")){
      val locale=java.util.Locale.forLanguageTag(code)
      val weekday=java.text.DateFormatSymbols.getInstance(locale).weekdays[3]
      assertTrue(LocalizedAlarm.calendarName("$weekday 07:30",locale))
      assertFalse(LocalizedAlarm.matchesDay("$weekday 07:30","",locale,true))
    }
    assertFalse(LocalizedAlarm.calendarName("Réveille-moi demain à 7:30.",java.util.Locale.FRENCH))
    assertTrue(LocalizedAlarm.calendarName("Réveille-moi en mai à 7:30.",java.util.Locale.FRENCH))
    assertTrue(LocalizedAlarm.calendarName("Demain ou le 3 mai ?",java.util.Locale.FRENCH))
  }

  @Test fun localNumbersAreNormalizedWithoutChangingTheUnitOrTheValue(){
    for((raw,canonical) in listOf(
      "４５秒" to "45秒"," ३\u00a0मिनट " to "3मिनट","٣ دقائق" to "3دقائق",
      "۲ دقیقه" to "2دقیقه","FÜNF Minuten" to "fünf minuten","12 minutes" to "12minutes"
    ))assertEquals(canonical,LocalizedTimer.normalized(raw))
    assertNotEquals("15minutos",LocalizedTimer.normalized("1,5 minutos"))
    assertNotEquals("12minutos",LocalizedTimer.normalized("1 2 minutos"))
    assertEquals("es",LocalizedTimer.locale("es-MX")!!.language)
    assertEquals("zh",LocalizedTimer.locale("zh-Hant-TW")!!.language)
    for(bad in listOf("x","und","/en","es_MX","en-u-ca-japanese","英语","en\n"))
      assertNull(LocalizedTimer.locale(bad))
  }

  @Test fun translatingOrDroppingPartOfAQuoteCannotSelectAnAmount(){
    for((goal,quote) in listOf(
      "Pon dos minutos" to "2 minutos","Stelle fünfundzwanzig Minuten" to "zwanzig Minuten",
      "Timer 1,5 minutos" to "5 minutos","Timer -3 Minuten" to "3 Minuten",
      "3 minutes et 15 secondes" to "3 minutes","3 minutes et 15 secondes" to "15 secondes",
      "٣ دقائق أو ٥ دقائق" to "٣ دقائق","dos minutos o dos minutos" to "dos minutos",
      "timer ３５秒" to "５秒","٣ دقائق" to "3 دقائق","3 minutos" to "3 minuto"
    ))assertFalse(goal,LocalizedTimer.literal(goal,quote))
    for((goal,quote) in listOf("Pon dos minutos." to "dos minutos",
      "タイマーを２分にして" to "２分","3분 타이머" to "3분",
      "Lance un minuteur de 3 minutes et 15 secondes." to "3 minutes et 15 secondes"))
      assertTrue(goal,LocalizedTimer.literal(goal,quote))
    assertNull(LocalizedTimer.verify("1.5 minutes","5 minutes","en-US","5"))
    assertNull(LocalizedTimer.verify("timer 2 minutos","2 minutos","es","-2"))
  }

  @Test fun clockLocaleIsMetadataAndDoesNotAuthorizeAnotherTool(){
    val timer=GoalPlan.decode("""{"tool":"timer","timeLocale":"en","value":"7","objective":"7 minutes"}""")
    assertEquals("en",timer.timeLocale)
    assertFalse(timer.encode().contains("timeLocale"))
    assertEquals("7",ClockValue.bind(timer,"Timer for 7 minutes","7 minutes").steps.single().value)
    val invalid=ClockValue.bind(timer,"Only 3 minutes","7 minutes").steps.single()
    assertEquals("ask",invalid.tool)
    assertTrue(invalid.value.contains("How long"))
    val chat=GoalPlan.decode("""{"tool":"chat","timeLocale":"it","value":"7"}""")
    assertSame(chat,ClockValue.bind(chat,"7 minuti","7 minuti"))
  }

  @Test fun sharedUnitWordsCannotHideTheRestOfAnotherLanguagesDuration(){
    assertTrue(LocalizedTimer.containsTerm("et quinze secondes.",java.util.Locale.FRENCH,sequenceOf("secondes")))
    assertFalse(LocalizedTimer.containsTerm("minuteur",java.util.Locale.FRENCH,sequenceOf("minute")))
    val partial=GoalStep("timer",value="3",objective="3 minutes")
    for(goal in listOf("Lance 3 minutes et 15 secondes.","Programme 1,3 minutes.","3 minutes ou 5 secondes.")){
      val plan=GoalPlan(listOf(partial),timeLocale="fr-FR")
      assertEquals("ask",ClockValue.bind(plan,goal,partial.objective).steps.single().tool)
      assertNull(PlanSequence.timer(partial,goal,null,plan.timeLocale))
    }
    for(prefix in listOf("1,","3/","1⁄","−","–","＋","1٫","５，")){
      assertNull(ClockValue.argument("timer","Timer for ${prefix}3 minutes","3 minutes"))
    }
    assertEquals("3",ClockValue.timerArgument("Start a timer, 3 minutes.","3 minutes","en","3"))
  }
}
