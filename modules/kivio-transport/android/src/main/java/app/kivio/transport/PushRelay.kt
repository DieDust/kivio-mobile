package app.kivio.transport

import org.json.JSONObject

private fun positive(value: Any?): Long? = when (value) {
  is Int -> value.toLong()
  is Long -> value
  else -> null
}?.takeIf { it > 0 }

internal fun leaseSeconds(host: Any?, link: Any?): Long? {
  val hostLimit = positive(host) ?: return null
  val linkLimit = positive(link) ?: return null
  return minOf(hostLimit, linkLimit, 86400L)
}

internal fun pushExpiry(host: JSONObject, push: JSONObject): Long {
  if (host.isLink() && push.optBoolean("managed") && push.optBoolean("independent")) {
    return push.optLong("leaseUntil", 0L)
  }
  return minOf(host.getJSONObject("grant").getLong("expires"), push.optLong("leaseUntil", Long.MAX_VALUE))
}

internal data class PushRoute(val endpoint: String, val seconds: Long?, val until: Long) {
  fun subscribe(push: JSONObject): JSONObject {
    val keys = push.getJSONObject("keys")
    val subscription = json("endpoint" to endpoint,
      "keys" to json("auth" to keys.text("auth"), "p256dh" to keys.text("p256dh")))
    val args = json("subscription" to subscription, "zh" to push.getBoolean("zh"),
      "completed" to push.getBoolean("completed"))
    if (seconds != null) {
      args.put("leaseSeconds", seconds)
      subscription.put("expirationTime", until)
    }
    return args
  }

  fun confirm(status: JSONObject): Long {
    if (status.opt("registered") != true) fail("DENIED")
    val deadline = if (seconds == null) until else minOf(until, positive(status.opt("leaseUntil")) ?: fail("INVALID"))
    if (deadline <= System.currentTimeMillis()) fail("EXPIRED")
    return deadline
  }
}

/** Link manages endpoint leases. Only the opaque route and encryption key reach the host. */
internal class PushRelay(
  private val files: AuthorizationStore,
  private val wire: Wire,
  private val accounts: Accounts = Accounts(files, wire, {}, {})
) {
  private fun send(host: JSONObject, account: JSONObject, body: JSONObject, current: () -> Unit): JSONObject {
    if (!host.isLink()) fail("DENIED")
    val base = account.text("relay")
    val environment = host.text("environmentId")
    if (host.text("base") != linkRoute(base, environment)) fail("MISMATCH")
    val result = wire.request(base, "/api/v1/environments/$environment/mobile-push",
      body.put("channel", "unifiedPush"), host.key(), account.text("access"), link = true, timeoutSeconds = 5, current = current)
    return JSONObject(result.text)
  }

  private fun request(host: JSONObject, body: JSONObject, token: String? = null): JSONObject {
    return accounts.withRelayAuth { account ->
      send(host, account, JSONObject(body.toString())) {
        val vault = files.vault()
        if (vault.optJSONObject("link")?.optString("id") != account.text("id")) fail("STALE")
        val current = vault.host(host.text("id"))
        if (token != null && current.optJSONObject("push")?.text("token") != token) fail("STALE")
      }
    }
  }

  fun status(host: JSONObject, route: String? = null): JSONObject {
    val body = json("action" to "status")
    if (route?.startsWith("urn:kivio:push:") == true) body.put("route", route)
    return request(host, body)
  }

  /** Never downgrade an active Link lease to a host-managed subscription on a transient outage. */
  fun configure(host: JSONObject, capabilities: JSONObject) {
    if (!host.isLink()) return
    val previous = host.optBoolean("pushManaged")
    val managed = if (capabilities.opt("nativePushRelay") == 1) {
      try { status(host, host.optJSONObject("push")?.opt("endpoint") as? String).opt("available") == true } catch (e: Exception) {
        if ((e as? Failure)?.status == 404) false else previous
      }
    } else false
    val limit = if (managed) positive(capabilities.opt("mobilePushLeaseSeconds")) else null
    fun apply(row: JSONObject) {
      row.put("pushManaged", managed)
      row.put("pushLeaseLimit", limit)
    }
    if (managed != previous || positive(host.opt("pushLeaseLimit")) != limit) {
      files.update { vault -> apply(vault.host(host.text("id"))) }
    }
    apply(host)
    if (managed) capabilities.put("unifiedPush", true)
  }

  fun register(host: JSONObject, endpoint: String): PushRoute {
    val push = host.getJSONObject("push")
    val control = host.getJSONObject("grant").getLong("expires")
    val info = status(host, push.opt("endpoint") as? String)
    if (!host.optBoolean("pushManaged") || info.opt("available") != true) fail("DENIED")
    val seconds = leaseSeconds(host.opt("pushLeaseLimit"), info.opt("maxLeaseSeconds"))
    val now = System.currentTimeMillis()
    val lease = seconds ?: ((control - now) / 1000).coerceAtMost(3600)
    if (control <= now || lease <= 0) fail("SESSION")
    val result = request(host, json("action" to "register", "endpoint" to endpoint, "lease" to lease),
      push.text("token"))
    val route = result.text("route")
    if (result.opt("available") != true || !route.matches(Regex("urn:kivio:push:[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}"))) fail("INVALID")
    val linked = positive(result.opt("leaseUntil")) ?: if (seconds == null) now + lease * 1000 - 1000 else fail("INVALID")
    val until = minOf(linked, now + lease * 1000)
    if (until <= System.currentTimeMillis()) fail("EXPIRED")
    return PushRoute(route, seconds, until)
  }

  fun revoke(host: JSONObject, account: JSONObject): Boolean {
    val route = host.optJSONObject("push")?.optString("endpoint") ?: return true
    if (!route.startsWith("urn:kivio:push:")) return true
    val accountId = account.optString("id")
    val activeMatches = accountId.isNotEmpty() && files.vault().optJSONObject("link")?.optString("id") == accountId
    val reply = if (activeMatches) {
      accounts.withRelayAuth(expectedAccountId = accountId) { fresh ->
        send(host, fresh, json("action" to "remove", "route" to route)) {}
      }
    } else {
      send(host, account, json("action" to "remove", "route" to route)) {}
    }
    return reply.opt("removed") == true
  }
}
