package app.kivio.agent

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayPhaseTest {
  @Test fun leaseAndUnverifiedPixelsCannotAnnounceReadiness() {
    for (leased in listOf(false,true)) for (launched in listOf(false,true))
      for (verified in listOf(false,true)) for (frame in listOf(false,true)) {
        val phase = DisplayPhase.of(leased,launched,verified,frame,false)
        assertEquals(leased && launched && verified && frame, phase == DisplayPhase.LIVE)
        assertEquals(phase, DisplayPhase.from(phase.wire))
        assertEquals(DisplayPhase.DONE, DisplayPhase.of(leased,launched,verified,frame,true))
      }
  }

  @Test fun switchAppReturnsToOpeningAndDoesNotClaimThePreviousFrame() {
    assertEquals(DisplayPhase.CREATING, DisplayPhase.from("unexpected"))
    assertEquals(DisplayPhase.PLANNING, DisplayPhase.of(true,false,false,false,false))
    assertEquals(DisplayPhase.OPENING, DisplayPhase.of(true,true,false,true,false))
    assertEquals(DisplayPhase.OPENING, DisplayPhase.of(true,true,true,false,false))
  }
}
