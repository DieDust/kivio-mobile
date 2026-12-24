package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Only menu targets the app declares and can open are eligible. An unreadable
 * scope is different from an empty one. Never infer a grant from a callback. */
internal class MenuRecommendations(
  private val installed: Map<String, String>,
  private val checked: Set<String>?,
) {
  val missing = installed.keys.filterNot { checked?.contains(it) == true }
  val granted = installed.size - missing.size
  private val known = checked != null

  // Refuse stale screens after an install, another manager edit or a failed read.
  fun matches(expected: List<String>) =
    known && expected.isNotEmpty() && missing == expected && expected.distinct() == expected

  fun toJson(): String = JSONObject()
    .put("verified", known)
    .put("granted", granted)
    .put("total", installed.size)
    .put("missing", JSONArray(missing.map { id ->
      JSONObject().put("id", id).put("name", installed.getValue(id))
    })).toString()
}
