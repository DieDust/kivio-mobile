package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class WakeScreenConsentTest {
  private val offer=WakeScreenConsent.Offer("source","示例",60000)
  @Test fun onlyTheCurrentScreenAndChatProviderMayBeApproved(){
    val gate=WakeScreenConsent("a")
    assertNull(gate.pending("a",0))
    assertTrue(gate.ask(offer,8))
    assertNull(gate.pending("b",10))
    assertSame(offer,gate.pending("a",10))
    assertFalse(gate.approve("a",WakeScreenConsent.Offer("source","示例",60000),"source",10){fail()})
    assertFalse(gate.approve("b",offer,"source",10){fail()})
    assertFalse(gate.approve("a",offer,"other",10){fail()})
    gate.dismiss("other")
    assertFalse(gate.responded(1))
    assertTrue(gate.approve("a",offer,"source",22,null))
    assertTrue(gate.once)
    assertTrue(gate.responded(1))
    assertNull(gate.pending("a",23))
    assertFalse(gate.approve("a",offer,"source",24){fail()})
    assertFalse(gate.ask(offer,25))
  }

  @Test fun expiryDismissAndStopDoNotPersistOrShare(){
    val gate=WakeScreenConsent("a")
    assertFalse(WakeScreenConsent("").ask(offer,35))
    assertFalse(gate.ask(offer,60000))
    assertTrue(gate.ask(offer,40))
    assertNull(gate.pending("a",60000))
    assertFalse(gate.approve("a",offer,"source",60001){fail()})
    gate.dismiss("a")
    assertTrue(gate.responded(1))
    assertFalse(gate.once)
    assertNull(gate.pending("a",45))
    val gone=WakeScreenConsent("b")
    gone.close()
    assertFalse(gone.ask(offer,22))
    assertFalse(gone.once)
  }
  @Test fun persistentChoiceIsSeparateFromTemporaryChoice(){
    val gate=WakeScreenConsent("a")
    var writes=0
    assertTrue(gate.ask(offer,111))
    assertTrue(gate.approve("a",offer,"source",500){writes++})
    assertFalse(gate.once)
    assertTrue(gate.responded(1))
    assertFalse(gate.approve("a",offer,"source",999){writes++})
    assertEquals(1,writes)
  }
}
