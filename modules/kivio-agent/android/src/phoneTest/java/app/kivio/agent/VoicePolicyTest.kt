package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class VoicePolicyTest {
  @Test fun defaultRecognitionIsUnrestrictedWhileExplicitLanguageTagsAreValidated(){
    for(tag in listOf(null,""," ","und","en_US","\nzh-CN","fr/CA","q".repeat(65)))assertNull(speechTag(tag))
    for(tag in listOf("en-GB","es-MX","ko-KR","zh-Hant-TW","ar","de","hi-IN"))assertEquals(tag,speechTag(tag))
    assertEquals("pt-BR",speechTag("pt-br"))
  }
  @Test fun systemRecognitionNeedsAnExplicitChoice() {
    assertEquals(VoicePolicy.Engine.LOCAL,VoicePolicy.engine(true,true,false))
    assertEquals(VoicePolicy.Engine.NONE,VoicePolicy.engine(false,true,false))
    assertEquals(VoicePolicy.Engine.SYSTEM,VoicePolicy.engine(false,true,true))
    assertEquals(VoicePolicy.Engine.NONE,VoicePolicy.engine(false,false,true))
  }

  @Test fun neverListenWhileLockedBusyOrWithoutConsent() {
    val local=VoicePolicy.Engine.LOCAL
    assertTrue(VoicePolicy.canStart(true,false,false,true,local))
    assertFalse(VoicePolicy.canStart(false,false,false,true,local))
    assertFalse(VoicePolicy.canStart(true,true,false,true,local))
    assertFalse(VoicePolicy.canStart(true,false,true,true,local))
    assertFalse(VoicePolicy.canStart(true,false,false,false,local))
    assertFalse(VoicePolicy.canStart(true,false,false,true,VoicePolicy.Engine.NONE))
  }
}
