package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class UiLanguageTest {
  @Test fun statusReceiptsFollowTheDisplayLanguageWithoutTranslatingSearchTerms(){
    val fields=DeviceReadings.all.joinToString("、"){SkillRecipes.titled(it)}
    val events=org.json.JSONArray().put(org.json.JSONObject().put("kind","status").put("target",fields).put("state","done"))
      .put(org.json.JSONObject().put("kind","search").put("target","本机时间").put("state","done"))
    val turn=org.json.JSONObject().put("activity",events)
    val english=OverlayReply.entries(turn,english=true)
    assertEquals("Battery, Charging status, Free storage, Available memory, Device time",english[0].target)
    assertEquals("本机时间",english[1].target)
    assertEquals(fields,OverlayReply.entries(turn,english=false)[0].target)
    assertEquals(fields,events.getJSONObject(0).getString("target"))
  }

  @Test fun questionsUseTheUiLanguageWhenThePlannerOmitsALocale(){
    val plan=GoalPlan(listOf(GoalStep("timer",value="2")))
    val ask=ClockValue.bind(plan,"Not sure","",defaultEnglish=true).steps.single()
    assertEquals("ask",ask.tool)
    assertTrue(ask.value.contains("How long"))
  }

  @Test fun chooseSystemOnFirstLaunchAndRespectAnExistingOverride(){
    for(system in listOf("en","fr","ko","ar","zh",null)){
      val english=system!="zh"
      assertEquals(english,UiLanguage.english(null,system))
      assertEquals(english,UiLanguage.english("system",system,!english))
      assertTrue(UiLanguage.english("en",system,false))
      assertFalse(UiLanguage.english("zh",system,true))
      assertTrue(UiLanguage.english(null,system,true))
      assertFalse(UiLanguage.english(null,system,false))
    }
  }

  @Test fun appLanguageDoesNotChangeAnOperationOrItsApproval(){
    val han=Regex("[\u3400-\u9fff]")
    val apps=listOf(TargetApp("com.android.deskclock","Clock"),TargetApp("org.example.reader","Reader"),
      TargetApp("org.fossify.math","Calculator"))
    for(step in listOf(GoalStep("open","clock"),GoalStep("phone","clock","timers"),
        GoalStep("phone","Reader","inspect","Read the heading"),GoalStep("calculate",value="19*8"))){
      for(mode in listOf("auto","visible","background")){
        val plan=GoalPlan(listOf(step.copy(surface=mode)))
        for(setup in SetupStep.values())for(controls in listOf(SetupStep.READY,SetupStep.CONTROLS,SetupStep.RECONNECT)){
          fun reply(english:Boolean)=DeviceRoute.direct("Read the heading in Reader",plan,apps,setup,
            controls,ScreenSharing("example model","once"),english=english)
          val zh=reply(false)
          val en=reply(true)
          if(zh==null){assertNull(en);continue}
          requireNotNull(en)
          assertFalse(en.toString(),han.containsMatchIn(en.getString("text")))
          val action=en.optJSONObject("action")
          if(action!=null){
            assertFalse(han.containsMatchIn(action.getString("label")))
            if(en.optString("sharing")=="once"){
              assertTrue(action.getBoolean("manual"))
              assertTrue(en.getString("text").contains("example model"))
              assertTrue(en.getString("text").contains("visible text"))
            }
          }
          for(obj in listOf(zh,en)){
            obj.remove("text")
            obj.optJSONObject("action")?.remove("label")
          }
          assertEquals(zh.toString(),en.toString())
        }
      }
    }
  }

  @Test fun allSettingsLabelsExistInBothLanguagesWithoutAddingDestinations(){
    for(key in SystemPage.labels.keys){
      val label=SystemPage.label(key,true)
      assertTrue(label.isNotBlank())
      assertFalse(Regex("[\u3400-\u9fff]").containsMatchIn(label))
      assertNotEquals(label,SystemPage.label(key))
    }
    assertTrue(runCatching{SystemPage.label("unknown",true)}.isFailure)
  }
}
