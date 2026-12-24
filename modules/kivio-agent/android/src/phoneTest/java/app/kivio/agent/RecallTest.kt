package app.kivio.agent

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class RecallTest {
  private fun update(v:String="brief",explicit:Boolean=false)=listOf(Recall.Hint("length",v,explicit))
  @Test fun supportedGroundedSuggestionsOnly(){
    val plan=GoalPlan.decode("""{"tool":"chat","remember":[["length","brief","回答简短",2],["lang","en","not there",2],["text","send","回答简短",2],["code","first",false,1]]}""")
    assertEquals(update(explicit=true),Recall.extract(plan.remember,"以后回答简短点"))
    assertTrue(Recall.extract(plan.remember,"hello").isEmpty())
    assertEquals("chat",GoalPlan.decode("""{"tool":"chat","remember":false}""").steps.single().tool)
    val conflict=JSONArray("""[["length","brief","简短",2],["length","detail","详细",1]]""")
    assertTrue(Recall.extract(conflict,"简短还是详细？").isEmpty())
    assertFalse(plan.encode().contains("回答简短"))
  }
  @Test fun aChatSuggestionCannotRemovePreferencesOrLearnThroughANegativeInstruction(){
    val book=Recall.Book(null,200)
    book.applyHints(update("brief",true),"first")
    val forged=JSONArray("""[["length","forget","weather",2]]""")
    assertFalse(book.applyHints(Recall.extract(forged,"What is the weather today?"),"later"))
    assertEquals("brief",book.labels()["length"])
    val oneOff=JSONArray("""[["length","detail","详细",2]]""")
    assertTrue(Recall.extract(oneOff,"仅限本次，详细说明。").isEmpty())
  }
  @Test fun noSameTurnPromotionAndExplicitWins(){
    val book=Recall.Book(null,100)
    book.applyHints(update(),"a")
    book.applyHints(update(),"a")
    assertTrue(book.labels().isEmpty())
    book.applyHints(update(),"b")
    assertTrue(book.labels().isEmpty())
    assertEquals("简短回答",book.tentativeItems().single().title)
    book.applyHints(update("detail",true),"c")
    book.applyHints(update(),"d")
    book.applyHints(update(),"e")
    assertEquals("detail",book.labels()["length"])
    assertEquals("",book.instructions(update()))
    book.applyHints(update("forget",true),"f")
    assertTrue(book.labels().isEmpty())
  }
  @Test fun validScopeOnlyAndNoAuthorizationFields(){
    val book=Recall.Book(null,800)
    book.applyHints(listOf(Recall.Hint("approval","full",true),Recall.Hint("lang","read screen",true)),"a")
    assertTrue(book.labels().isEmpty())
    book.applyHints(update(explicit=true),"b")
    assertTrue(Recall.Book(book.encoded(),880).instructions().contains("简短"))
    assertEquals("",Recall.Book(book.encoded(),100).instructions())
    assertEquals("",Recall.Book(book.encoded(),366*86400000L).instructions())
  }
  @Test fun orderIndependentUniqueRecommendationExpiresAndNeverLeaksToModel(){
    val book=Recall.Book(null,200)
    val q="0".repeat(64)
    val tag="1".repeat(64)
    book.rememberChoice(q,tag)
    assertEquals(1,book.suggested(q,listOf(q,tag)))
    assertEquals(0,book.suggested(q,listOf(tag,q)))
    assertEquals(-1,book.suggested(q,listOf(tag,tag)))
    assertEquals(-1,book.suggested(tag,listOf(tag)))
    assertEquals("",book.instructions())
    assertFalse(book.publicState().toString().contains(tag))
    assertFalse(Recall.Book(book.encoded(),46L*86400000).known(q))
    book.forget("friends")
    assertTrue(book.noChoices)
  }
}
