package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class SpeechPulseTest {
  @Test fun eyesStayClearAndMouthFollowsSpeechThenStopsDrawing() {
    val mouth = VoiceMouth()
    assertFalse(mouth.advance(0, false, 1f, true))
    assertTrue(mouth.advance(16, true, .3f, true))
    assertTrue(mouth.open in 0.01f..0.3f)
    mouth.advance(120, true, .3f, true)
    val soft = mouth.height(0, 120, true)
    mouth.advance(210, true, .95f, true)
    assertTrue(mouth.height(0, 120, true) > soft)
    for (t in 210L..3100L step 31L) {
      mouth.advance(t, true, 1f, true)
      for (i in -2..2) {
        val half = mouth.height(i, t, true)
        assertTrue(half in 0.4f..5.7f)
        val y = 40.5f - i * .21f
        assertTrue(y - half - 1.55f > 30f && y + half + 1.55f < 50f)
      }
    }
    assertTrue(mouth.advance(3130, false, 0f, true))
    assertTrue(mouth.open < 1f)
    assertFalse(mouth.advance(3290, false, 0f, true))
    assertEquals(0f, mouth.height(0, 3290, true), 0f)
  }

  @Test fun reducedMotionDoesNotScheduleFramesOrAnimateOnSilence() {
    val mouth = VoiceMouth()
    assertFalse(mouth.advance(100, true, 1f, false))
    val fixed = mouth.height(1, 100, false)
    assertFalse(mouth.advance(400, true, Float.NaN, false))
    assertEquals(fixed, mouth.height(1, 400, false), 0f)
    assertFalse(mouth.advance(420, false, 0f, false))
    assertEquals(0f, mouth.open, 0f)
    mouth.advance(500, true, 1f, true)
    mouth.reset()
    assertEquals(0f, mouth.open, 0f)
  }

  @Test fun silenceAndIsolatedClickKeepTheNormalFace() {
    val pulse = SpeechPulse()
    for (i in 0..25) assertFalse(pulse.sample(0f, i * 100L))
    assertFalse(pulse.sample(9f, 2600))
    assertFalse(pulse.sample(Float.NaN, 2700))
    assertFalse(pulse.sample(3f, 3000))
    assertFalse(pulse.sample(4f, 3400))
  }
  @Test fun activityIsDebouncedAndReturnsToIdleEvenIfCallbacksStop() {
    val pulse = SpeechPulse()
    assertFalse(pulse.sample(3f, 300))
    assertTrue(pulse.sample(5f, 410))
    assertTrue(pulse.sample(2f, 480))
    assertTrue(pulse.sample(0f, 850))
    assertFalse(pulse.sample(0f, 861))
    assertTrue(pulse.sample(0f, 950, recognized = true))
    assertTrue(pulse.energy > 0f)
    pulse.reset()
    assertFalse(pulse.sample(0f, 960))
    assertEquals(0f, pulse.energy, 0f)
  }
}
