package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ModelChoicesTest {
  @Test fun oneCatalogueSurvivesPartialRefreshAndReversiblePicks() {
    val data=ModelChoices(listOf("ask","old","ask"))
    data.fetched(listOf("new","ask","new","gpt-6-luna"))
    val original=listOf("ask","old","new","gpt-6-luna")
    assertEquals(original,data.matching(""))
    data.selected.remove("old")
    data.selected.add("new")
    assertEquals(original,data.matching(""))
    assertEquals(listOf("ask","new"),data.matching("",true))
    data.add("custom")
    data.add("custom")
    assertEquals(5,data.size)
    assertEquals(listOf("custom"),data.matching("cust",true))
    data.fetched(emptyList())
    assertTrue(data.matching("").containsAll(listOf("new","ask","old","custom")))
    assertFalse("gpt-6-luna" in data.matching(""))
  }

  @Test fun roleLookupMatchesKnownCapabilityAndSelectionSeparately() {
    val data=ModelChoices(listOf("chat-mini","openai/gpt-6-luna"))
    data.fetched(listOf("whisper-1","tts-1","gpt-live-1.2","gpt-6-luna"))
    for(q in listOf("DECISION","决策","OpenAI Decisions","luna","轻量模型","Lightweight")){
      assertEquals(listOf("openai/gpt-6-luna","gpt-6-luna"),data.matching(q))
      assertEquals(listOf("openai/gpt-6-luna"),data.matching(q,true))
    }
    assertEquals(listOf("whisper-1"),data.matching("语音识别"))
    assertEquals(listOf("tts-1"),data.matching("TTS"))
    assertEquals(listOf("gpt-live-1.2"),data.matching("实时对话"))
    assertTrue(data.matching("qwen").isEmpty())
    assertEquals(2,data.selected.size)
  }
}
