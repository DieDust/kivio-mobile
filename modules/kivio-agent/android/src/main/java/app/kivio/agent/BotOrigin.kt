package app.kivio.agent

import org.json.JSONObject

/** Compare the exact local Bot the editor read before a synced role, memory, or edit can commit. */
internal object BotOrigin {
  private fun same(before: JSONObject, current: JSONObject): Boolean {
    val a = before.optJSONObject("origin")
    val b = current.optJSONObject("origin")
    return listOf("id", "name", "role", "memory", "items", "mascot", "portrait").all { before.optString(it) == current.optString(it) }
      && before.optBoolean("paused") == current.optBoolean("paused")
      && listOf("device", "bot", "version").all { a?.optString(it) == b?.optString(it) }
      && a?.optBoolean("follow") == b?.optBoolean("follow")
  }

  fun checked(data: JSONObject, body: JSONObject, old: JSONObject?): JSONObject? {
    val previous = body.optJSONObject("previous")
    if (previous != null) check(old != null && same(previous, old))
    val link = body.optJSONObject("origin")
    val original = old?.optJSONObject("origin")
    if (link == null) {
      check(original == null)
      return null
    }
    val device = link.getString("device")
    val bot = link.getString("bot")
    val version = link.getString("version")
    val follow = link.getBoolean("follow")
    require(device.length in 1..4096 && bot.length in 1..512 && version.length <= 160)
    if (old != null) {
      check(previous != null && original?.optString("device") == device && original.optString("bot") == bot)
    } else {
      check(data.keys().asSequence().none { id ->
        val existing = data.optJSONObject(id)?.optJSONObject("origin")
        existing?.optString("device") == device && existing.optString("bot") == bot
      })
    }
    return JSONObject().put("device", device).put("bot", bot).put("version", version).put("follow", follow)
  }
}
