package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class MemoryProposalRetryTest {
  private val prompt="Please remember for future chats that the sample mascot of my Kivio QA sandbox is a lilac otter. This only applies to that sandbox."
  private val body=prompt.substringAfter("that ")
  private val note="""[["sample mascot","$body",0,"QA"]]"""
  private val action=""""tool":"chat","value":"update_memory""""
  private val empty=GoalPlan.decode("""{"steps":[{$action}]}""")
  @Test fun acceptsOneUnambiguousProposalAtEitherLevel(){
    val inside="""{"steps":[{$action,"note":$note}]}"""
    for(payload in listOf(inside,"""{"steps":[{$action}],"note":$note}""","""[{$action,"note":$note}]""")){
      val plan=GoalPlan.decode(payload)
      val edits=MemoryShelf.extractAll(plan.note,prompt,emptyList())
      assertEquals(body,edits.single().body)
      assertFalse(MemoryTurn.needsReview(plan,emptyList(),edits))
    }
    assertNull(GoalPlan.decode("""{"steps":[{$action,"note":$note}],"note":[]}""").note)
  }
  @Test fun intentWithoutValidContentGetsOneScopedReviewAndNoBlindWrite(){
    assertTrue(MemoryTurn.needsReview(empty,emptyList(),emptyList()))
    assertFalse(MemoryTurn.needsReview(GoalPlan.decode("""{"tool":"chat"}"""),emptyList(),emptyList()))
    var calls=0
    val retry=MemoryTurn.independent(prompt,empty,emptyList(),true,{true}){calls++;"""{"note":$note}"""}
    assertEquals(1,calls)
    assertEquals(body,retry.edits.single().body)
    assertFalse(MemoryTurn.needsReview(empty,retry.hints,retry.edits))
    for(input in listOf("Never remember this","请不要记录","My password is test")){
      assertEquals(MemoryTurn(),MemoryTurn.independent(input,empty,emptyList(),true,{true}){error("unexpected review")})
    }
  }
  @Test fun consistentNormalizationDoesNotApproveAnUnrequestedReplacement(){
    val prior=Recall.Book(null,System.currentTimeMillis())
    val edit=MemoryShelf.Edit("sample mascot",body,null)
    prior.archive.apply(edit,System.currentTimeMillis())
    fun check(value:String)=MemoryReceipt.commit(true,true,prior,"t",emptyList(),listOf(edit.copy(body=value))){fail()}
    assertEquals(MemoryReceipt.PRESENT,check(body.uppercase()))
    assertEquals(MemoryReceipt.CONFLICT,check(body.substringBefore('.')))
    assertEquals(body,prior.archive.entries().single().body)
  }
}
