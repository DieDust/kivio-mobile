package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MenuRecommendationsTest {
  private val browser = "org.mozilla.firefox"
  private val search = "com.google.android.googlequicksearchbox"
  private val installed = linkedMapOf(search to "Google", browser to "Firefox")

  @Test fun onlyRequestsInstalledAndNotYetCheckedApps() {
    val r = MenuRecommendations(installed, setOf(search, "some.other.app"))
    assertEquals(1, r.granted)
    assertTrue(r.matches(listOf(browser)))
    assertFalse(r.matches(listOf(browser, search)))
    assertFalse(r.matches(listOf(browser, browser)))
    assertFalse(r.matches(listOf("android")))
    val ui = JSONObject(r.toJson())
    assertTrue(ui.getBoolean("verified"))
    assertEquals(2, ui.getInt("total"))
    val missing = ui.getJSONArray("missing")
    assertEquals(1, missing.length())
    assertEquals("Firefox", missing.getJSONObject(0).getString("name"))
  }

  @Test fun neverRequestsFromAStaleOrDisconnectedScreen() {
    val old = MenuRecommendations(installed, emptySet()).missing
    assertTrue(MenuRecommendations(installed, emptySet()).matches(old))
    assertFalse(MenuRecommendations(installed, null).matches(old))
    assertFalse(MenuRecommendations(installed, setOf(search)).matches(old))
    assertFalse(MenuRecommendations(installed - search, emptySet()).matches(old))
    assertFalse(MenuRecommendations(installed + ("org.fossify.notes" to "Notes"), emptySet()).matches(old))
    assertFalse(MenuRecommendations(emptyMap(), emptySet()).matches(emptyList()))
    assertFalse(MenuRecommendations(installed, installed.keys).matches(emptyList()))
    assertFalse(JSONObject(MenuRecommendations(installed, null).toJson()).getBoolean("verified"))
  }
}
