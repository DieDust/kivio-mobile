package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

/** The host owns task identity and durable completion. The receipt owns
 * only the first matching tag pair and never a FriendChoice or a callback. */
class ChoiceReceiptTest {
  private val scope="profile/bot/project"
  private val query="a".repeat(64)
  private val selected="b".repeat(64)
  private val different="c".repeat(64)
  private fun staged()=ChoiceReceipt(scope,7).apply{stage(query,selected)}

  @Test fun verifiedWholeTaskCommitsTheFirstProvenPairOnce(){
    val store=Recall.Book(null,300L)
    val receipt=staged()
    receipt.stage(query,different)
    assertTrue(receipt.current(scope,7))
    assertTrue(store.noChoices)
    receipt.finish(scope,7,true,store::rememberChoice)
    assertEquals(1,store.suggested(query,listOf(different,selected)))
    assertFalse(receipt.current(scope,7))
    receipt.stage(query,different)
    receipt.finish(scope,7,true){_,_->fail("replayed completion")}
    assertEquals(1,store.publicState().getInt("friends"))
  }

  @Test fun partialCancelledAndStaleTasksCannotLearnOrBeReplayed(){
    for((owner,stamp,verified) in listOf(Triple(scope,7L,false),Triple(scope,8L,true),
        Triple("other/bot/project",7L,true),Triple("profile/bot/other",7L,true))){
      val receipt=staged()
      val store=Recall.Book(null,300L)
      receipt.finish(owner,stamp,verified,store::rememberChoice)
      receipt.finish(scope,7,true,store::rememberChoice)
      assertTrue(store.noChoices)
    }
  }

  @Test fun unselectedAndPlaintextInputsNeverBecomeTags(){
    val receipt=ChoiceReceipt(scope,7)
    for(text in listOf("unverified name","", "g".repeat(64), "0".repeat(63))){
      assertTrue(runCatching{receipt.stage(query,text)}.isFailure)
      assertTrue(runCatching{receipt.stage(text,selected)}.isFailure)
    }
    receipt.finish(scope,7,true){_,_->fail("no candidate")}
    receipt.stage(query,selected)
    receipt.finish(scope,7,true){_,_->fail("late arrival")}
  }

  @Test fun aWriteErrorDoesNotRetainACandidateForASecondAttempt(){
    val receipt=staged()
    assertTrue(runCatching{receipt.finish(scope,7,true){_,_->error("write failed")}}.isFailure)
    receipt.finish(scope,7,true){_,_->fail("replayed after write failure")}
  }
}
