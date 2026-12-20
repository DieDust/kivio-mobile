package app.kivio.transport

import org.junit.Assert.*
import org.junit.Test

class PushLeaseTest {
  @Test fun leaseNegotiatesBothLimitsOrFallsBackToControl() {
    assertEquals(86400L, leaseSeconds(90000, 86410L))
    assertEquals(1200L, leaseSeconds(1200, 86400))
    assertEquals(360L, leaseSeconds(7200, 360))
    for (invalid in listOf(null, 0, -1, 1.5, true, "86400")) {
      assertNull(leaseSeconds(invalid, 86400))
      assertNull(leaseSeconds(86400, invalid))
    }
    val host = json("kind" to "link", "grant" to json("expires" to 3600000L))
    val push = json("managed" to true, "leaseUntil" to 86400000L)
    assertEquals(3600000L, pushExpiry(host, push))
    push.put("independent", true)
    assertEquals(86400000L, pushExpiry(host, push))
    host.put("kind", "direct")
    assertEquals(3600000L, pushExpiry(host, push))
    host.put("kind", "link")
    push.remove("leaseUntil")
    assertEquals(0L, pushExpiry(host, push))
  }

  @Test fun hostRegistrationIsRequiredAndEarliestDeadlineWins() {
    val now = System.currentTimeMillis()
    val route = PushRoute("opaque", 86400L, now + 7200000L)
    val args = route.subscribe(json("zh" to true, "completed" to false, "keys" to PushCrypto.credentials()))
    assertEquals(86400L, args.getLong("leaseSeconds"))
    assertEquals(now + 7200000L, args.getJSONObject("subscription").getLong("expirationTime"))
    assertFalse(args.toString().contains("private"))
    assertThrows(Failure::class.java) { route.confirm(json("registered" to false)) }
    assertThrows(Failure::class.java) { route.confirm(json("registered" to true)) }
    assertThrows(Failure::class.java) { route.confirm(json("registered" to true, "leaseUntil" to now)) }
    assertEquals(now + 7200000L, route.confirm(json("registered" to true, "leaseUntil" to now + 86400000L)))
    assertEquals(now + 6000000L, route.confirm(json("registered" to true, "leaseUntil" to now + 6000000L)))
  }

  @Test fun dismissLocatorCancelsShownNoticeAndSuppressesOutOfOrderAlerts() {
    val host = json(
      "environmentId" to "env-1",
      "push" to json("completed" to true, "references" to org.json.JSONObject())
    )
    val notice1 = "11111111-1111-4111-8111-111111111111"
    val ref1 = pushLocator(json("environmentId" to "env-1", "kind" to "approval", "id" to notice1), host)
    assertNotNull(ref1)
    assertEquals(ref1, dismissLocator(json("environmentId" to "env-1", "kind" to "dismiss", "id" to notice1), host))
    assertNull(dismissLocator(json("environmentId" to "env-1", "kind" to "dismiss", "id" to notice1), host))

    val notice2 = "22222222-2222-4222-8222-222222222222"
    assertNull(dismissLocator(json("environmentId" to "env-1", "kind" to "dismiss", "id" to notice2), host))
    assertNull(pushLocator(json("environmentId" to "env-1", "kind" to "approval", "id" to notice2), host))
  }
}
