package app.kivio.agent

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class MemoryReceiptTest {
  private val prompt="Please remember for future chats that the sample mascot of my Kivio QA sandbox is a lilac otter. This only applies to that sandbox."
  private val body=prompt.substringAfter("that ")
  private val note=MemoryShelf.Edit("sample mascot",body,null,"QA")
  private val write=GoalPlan.decode("""{"steps":[{"tool":"chat","value":"update_memory"}]}""")
  private val mixed=GoalPlan.decode("""{"steps":[{"tool":"chat","value":"update_memory_and_reply"}]}""")
  private val empty=Recall.Book(null,System.currentTimeMillis())
  private fun commit(notes:List<MemoryShelf.Edit> = listOf(note),enabled:Boolean=true,current:Boolean=true,
                     previous:Recall.Book=empty,save:(Recall.Book)->Unit)=
    MemoryReceipt.commit(enabled,current,previous,"t",emptyList(),notes,save)

  @Test fun onlyAnExplicitStandaloneMemoryActionReplacesTheReply(){
    assertEquals(MemoryReceipt.Request.ONLY,MemoryReceipt.request(write))
    assertEquals(MemoryReceipt.Request.WITH_REPLY,MemoryReceipt.request(mixed))
    for(plan in listOf(GoalPlan.decode("""{"tool":"chat"}"""),write.copy(continues=true),
        write.copy(skill="x"),write.copy(tail=GoalStep("timer",value="10")),
        GoalPlan(listOf(GoalStep("phone","clock","update_memory")))))
      assertEquals(MemoryReceipt.Request.NONE,MemoryReceipt.request(plan))
  }
  @Test fun bothPlannerRoutesPreserveTheFactAndItsScopeForANewChat(){
    val rows=JSONArray().put(JSONArray(listOf(note.title,note.body,0,note.topic)))
    assertEquals(listOf(note),MemoryShelf.extractAll(rows,prompt,emptyList()))
    for(plan in listOf(write,mixed)){
      val turn=MemoryTurn.independent(prompt,plan,emptyList(),true,{true}){"""{"note":$rows}"""}
      var stored:String?=null
      val receipt=commit(turn.edits){stored=it.encoded()}
      assertEquals(MemoryReceipt.SAVED,receipt)
      assertFalse(receipt.text(true).contains("otter"))
      assertTrue(empty.archive.entries().isEmpty())
      val next=Recall.Book(checkNotNull(stored),System.currentTimeMillis())
      val query="What sample mascot do I use in my Kivio QA sandbox? Check saved memory. If unknown say unknown."
      val directory=MemoryShelf.directory(query,next.archive.entries())
      assertEquals(listOf(body),MemoryShelf.read(directory,JSONArray().put(1)))
      assertEquals(MemoryReceipt.PRESENT,commit(previous=next){fail("duplicate write")})
    }
  }
  @Test fun failedCommitsAndDisabledOrStaleMemoryDoNotClaimSuccess(){
    assertEquals(MemoryReceipt.DISABLED,commit(enabled=false){fail()})
    assertEquals(MemoryReceipt.UNCONFIRMED,commit(current=false){fail()})
    assertEquals(MemoryReceipt.REJECTED,commit(emptyList()){fail()})
    assertEquals(MemoryReceipt.UNCONFIRMED,commit{error("storage unavailable")})
    assertTrue(empty.archive.entries().isEmpty())
    val conflicting=note.copy(body="A different sample mascot")
    assertEquals(MemoryReceipt.PARTIAL,commit(listOf(note,conflicting)){
      assertEquals(note.body,it.archive.entries().single().body)
    })
  }
}
