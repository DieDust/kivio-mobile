package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BotOriginTest {
  private fun bind(device: String = "laptop") = JSONObject().put("id","alice")
    .put("name","资料整理").put("memory","手机记忆").put("paused",false)
    .put("origin", JSONObject().put("device",device).put("bot","writer")
      .put("version","version1").put("follow",true))
  private val data = JSONObject().put("alice",bind())

  @Test fun independentDevicesCanHaveIdenticalBotIds() {
    assertNotNull(BotOrigin.checked(data, bind("other"), null))
    assertThrows(IllegalStateException::class.java) { BotOrigin.checked(data, bind(), null) }
    assertNull(BotOrigin.checked(data, JSONObject(), null))
  }

  @Test fun localChangesAreNotLostAndOtherComputersCannotRebind() {
    val edit = bind().put("previous",bind()).put("role","新说明")
    assertTrue(BotOrigin.checked(data,edit,bind())!!.getBoolean("follow"))
    assertThrows(IllegalStateException::class.java) { BotOrigin.checked(data, edit, bind().put("memory","刚做的更改")) }
    assertThrows(IllegalStateException::class.java) { BotOrigin.checked(data, edit, bind().put("paused",true)) }
    assertThrows(IllegalStateException::class.java) {
      BotOrigin.checked(data,bind("other").put("previous",bind()),bind())
    }
  }
}
