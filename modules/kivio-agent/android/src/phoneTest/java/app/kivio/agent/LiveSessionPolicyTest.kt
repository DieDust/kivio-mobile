package app.kivio.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSessionPolicyTest {
  @Test fun switchingAppsKeepsAnActiveSystemLiveTurn() {
    assertEquals(
      LiveSessionAction.KEEP,
      LiveSessionPolicy.onSystemDialogs(
        systemSession = true,
        live = true,
        locked = false,
        microphoneGranted = true,
      ),
    )
  }

  @Test fun safetyStatesStopInsteadOfKeepingTheSession() {
    val cases = listOf(
      "locked" to LiveSessionPolicy.onSystemDialogs(true, true, true, true),
      "revoked" to LiveSessionPolicy.onSystemDialogs(true, true, false, false),
      "nonSystem" to LiveSessionPolicy.onSystemDialogs(false, true, false, true),
      "idle" to LiveSessionPolicy.onSystemDialogs(true, false, false, true),
    )
    for ((name, action) in cases) assertEquals(name, LiveSessionAction.STOP, action)
  }

  @Test fun anInterruptedLiveCaptionDoesNotBecomeADraftOrForceAnExit() {
    val caption = "帮我打开"
    assertTrue(LiveSessionPolicy.discardFailedPreview(true, false, caption, caption))
    assertFalse(LiveSessionPolicy.discardFailedPreview(true, false, "", caption))
    assertFalse(LiveSessionPolicy.discardFailedPreview(true, false, "", ""))
  }

  @Test fun aRecognitionErrorDoesNotEraseManualEditsOrOrdinaryDictation() {
    val caption = "帮我打开"
    assertFalse(LiveSessionPolicy.discardFailedPreview(true, true, caption, caption))
    assertFalse(LiveSessionPolicy.discardFailedPreview(true, false, caption, "帮我打开另一个"))
    assertFalse(LiveSessionPolicy.discardFailedPreview(true, false, caption, "帮我打开 "))
    assertFalse(LiveSessionPolicy.discardFailedPreview(false, false, caption, caption))
  }
}
