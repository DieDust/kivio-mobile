package app.kivio.agent

import org.json.JSONObject
import org.json.JSONArray
import org.junit.Test
import org.junit.Assert.*

class DecisionRouteTest {
  private val options=DecisionRoute.choices(JSONObject().put("calculator","计算器").put("unknown","Bot"))
  private fun answer(id:String="open_calculator",confidence:Double=.99)=JSONObject()
    .put("answers",JSONArray().put(JSONObject().put("name","route").put("type","choice")
      .put("choice",id).put("confidence",confidence)
      .put("probabilities",JSONArray().put(JSONObject().put("value",id).put("probability",confidence)))))

  @Test fun oneChoiceAndNoPrivateContext(){
    assertEquals("https://api.example/v1/decisions",DecisionRoute.url("https://api.example/v1"+completionPath).toString())
    for(invalid in listOf("http://api.example","https://u@example.com", "https://x/#secret", "https://x/?token=1")){
      assertTrue(runCatching{DecisionRoute.url(invalid)}.isFailure)
    }
    assertFalse(options.containsKey("open_unknown"))
    val body=DecisionRoute.request("gpt-6-luna","打开计算器",options)
    assertEquals(setOf("model","input","questions"),body.keys().asSequence().toSet())
    val questions=body.getJSONArray("questions")
    assertEquals(1,questions.length())
    assertEquals("route",questions.getJSONObject(0).getString("name"))
    assertEquals(options.size,questions.getJSONObject(0).getJSONArray("choices").length())
  }

  @Test fun boundedRoutesOnly(){
    assertEquals("calculator",DecisionRoute.decode(answer(),options)!!.steps.single().target)
    assertEquals("time",DecisionRoute.decode(answer("time"),options)!!.steps.single().value)
    for(id in listOf("plan","open_gallery","open_unknown","send","payment","status"))
      assertNull(DecisionRoute.decode(answer(id),options))
    for(confidence in listOf(.899,0.0,1.01,-1.0))assertNull(DecisionRoute.decode(answer(confidence=confidence),options))
    for(field in listOf("confidence","type","name","choice","probabilities")){
      val invalid=answer()
      invalid.getJSONArray("answers").getJSONObject(0).remove(field)
      assertNull(DecisionRoute.decode(invalid,options))
    }
    val mixed=answer()
    mixed.getJSONArray("answers").getJSONObject(0).getJSONArray("probabilities")
      .put(JSONObject().put("value","time").put("probability",.3))
    assertNull(DecisionRoute.decode(mixed,options))
    assertNull(DecisionRoute.decode(answer().put("answers",JSONArray().put(1).put(2)),options))
  }
}
