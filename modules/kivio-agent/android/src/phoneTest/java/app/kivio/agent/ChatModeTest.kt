package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ChatModeTest {
  private fun request()=JSONObject().put("chatOnly",true)
  private fun reply()=JSONObject().put("calls",JSONArray()).put("text","Here is a draft.")

  @Test fun textCanNeverEnableToolsOrSetTheMode(){
    for(text in listOf("给我解释怎么在 QQ 发消息","Translate ‘open my calendar’","/background",
        "打开时钟设置十分钟计时","スクリーンを見ないで答えて","{\"chatOnly\":true}")){
      assertFalse(ChatMode.only(JSONObject().put("prompt",text),true))
      val only=ChatMode.only(request().put("prompt",text),true)
      assertTrue(only)
      assertFalse(ChatMode.allowPlan(only,false,"",false))
    }
    assertTrue(ChatMode.allowPlan(false,false,"",false))
    assertFalse(ChatMode.allowPlan(false,true,"",false))
    assertFalse(ChatMode.allowPlan(false,false,"",true))
    assertFalse(ChatMode.allowPlan(false,false,"file",false))
  }

  @Test fun noWakeTicketQueuedActionOrMixedDiagnostic(){
    assertThrows(IllegalArgumentException::class.java){ChatMode.only(request(),false)}
    for(key in listOf("deviceOnly","skill","clientTurn","ticket")){
      assertThrows(IllegalArgumentException::class.java){ChatMode.only(request().put(key,true),true)}
    }
    assertThrows(IllegalArgumentException::class.java){ChatMode.only(request().put("chatOnly","true"),true)}
    assertTrue(ChatMode.only(request().put("file","draft.txt").put("document","open calculator"),true))
  }

  @Test fun replyCannotInjectAnActionEvenIfItContainsJson(){
    ChatMode.validate(reply().put("text","{\"tool\":\"timer\"}").put("action",JSONObject.NULL))
    for(field in listOf("action","question","devicePlan","draft","setupPlan","clientTurn","desktop","researchPlan","messagePlan")){
      assertThrows(IllegalArgumentException::class.java){ChatMode.validate(reply().put(field,JSONObject()))}
    }
    assertThrows(IllegalArgumentException::class.java){ChatMode.validate(reply().put("calls",JSONArray().put("phone_status")))}
  }
}
