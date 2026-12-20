package app.kivio.transport

import org.json.JSONArray
import org.json.JSONObject

internal fun JSONObject.hosts() = getJSONObject("hosts")
internal fun JSONObject.host(hostId: String) = hosts().optJSONObject(hostId) ?: fail("STALE")
internal fun JSONObject.isLink() = optString("kind") == "link"
internal fun JSONObject.isLearned() = optBoolean("learned")
internal fun JSONObject.isCloudManaged() = isLink() || isLearned()
internal fun JSONObject.key() = ProofKey(getJSONObject("proof"))
internal fun JSONObject.publicHost() = json(
  "id" to text("id"), "kind" to text("kind"), "base" to text("base"),
  "environmentId" to text("environmentId"), "label" to text("label"),
  "subjectId" to key().thumbprint
).apply {
  optPlatform(this@publicHost)?.let { put("platform", it) }
  (this@publicHost.opt("hostKeyId") as? String)?.let { put("hostKeyId", it) }
}

// Called inside AuthorizationStore.update. A second route may pin the same
// authenticated Host key, but must never silently replace an existing pin.
internal fun JSONObject.bindIdentity(host: JSONObject, pin: String?) {
  val env = host.text("environmentId")
  val pinned = hosts().records().any {
    it.text("environmentId") == env && it.has("hostKeyId") && it.text("hostKeyId") != pin
  }
  if (pinned) fail("MISMATCH")
  if (pin != null) host.put("hostKeyId", pin)
}

private fun optPlatform(row: JSONObject): JSONObject? {
  val p = row.optJSONObject("platform") ?: return null
  return json("arch" to p.text("arch"), "os" to p.text("os"), "machine" to (p.opt("machine") as? String))
}

internal fun JSONObject.catalog() = json(
  "hosts" to JSONArray(hosts().records().map { it.publicHost() }),
  "account" to optJSONObject("link")?.let { json("email" to it.text("email"), "relay" to it.text("relay")) }
)

internal fun JSONObject.newHost(kind: String, base: String, env: String, label: String): JSONObject {
  val host = json(
    "kind" to kind, "base" to base, "environmentId" to env, "id" to id(),
    "proof" to ProofKey.create(), "label" to label
  )
  hosts().put(host.text("id"), host)
  return host
}

internal fun linkRoute(relay: String, environmentId: String): String {
  if (!environmentId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) fail("INVALID")
  return "$relay/t/$environmentId"
}

private fun validateEndpoint(row: JSONObject, expected: String) {
  val managed = row.getJSONObject("endpoint")
  if (secureBase(managed.text("httpBaseUrl")) != expected ||
    managed.text("wsBaseUrl").trimEnd('/') != expected.replaceFirst("https://", "wss://")) fail("MISMATCH")
}

internal fun learnedDirectBases(descriptor: JSONObject?, relay: String): List<String> {
  val entries = descriptor?.optJSONArray("directEndpoints") ?: return emptyList()
  val cleanRelay = relay.trimEnd('/')
  val out = ArrayList<String>(2)
  for (i in 0 until entries.length()) {
    if (out.size >= 2) break
    val item = entries.optJSONObject(i) ?: continue
    val rawHttp = (item.opt("httpBaseUrl") as? String)?.trim().orEmpty()
    if (rawHttp.isEmpty()) continue
    val base = runCatching { secureBase(rawHttp) }.getOrNull() ?: continue
    val host = runCatching { endpoint(base, "/api/v1/descriptor").host }.getOrNull() ?: continue
    if (isLoopbackHost(host)) continue
    if (base == cleanRelay || base.startsWith("$cleanRelay/")) continue
    val rawWs = (item.opt("wsBaseUrl") as? String)?.trim().orEmpty()
    if (rawWs.isNotEmpty() && rawWs.trimEnd('/') != base.replaceFirst("https://", "wss://")) continue
    if (base !in out) out.add(base)
  }
  return out
}

/** Discovery is authoritative only after the full response has been validated. */
internal fun validateDiscovery(response: JSONObject, relay: String): Map<String, JSONObject> {
  if (response.optBoolean("hasMore") || response.optBoolean("partial") ||
    (!response.isNull("nextCursor") && response.optString("nextCursor").isNotBlank()) ||
    !response.optBoolean("ok", true)) fail("INVALID")
  val rows = linkedMapOf<String, JSONObject>()
  for (row in response.getJSONArray("environments").objects()) {
    val env = row.text("environmentId")
    if (rows.put(env, row) != null) fail("INVALID")
    row.text("label")
    if (row.text("status") !in listOf("online", "offline")) fail("INVALID")
    validateEndpoint(row, linkRoute(relay, env))
    row.optJSONObject("descriptor")?.let { descriptor ->
      if (descriptor.text("environmentId") != env) fail("MISMATCH")
    }
  }
  return rows
}

internal class Accounts(
  private val files: AuthorizationStore,
  private val wire: Wire,
  private val close: (String) -> Unit,
  private val unregister: (JSONObject) -> Unit
) {
  private val authLock = Any()
  private val tokenLock = Any()
  private val deviceRequests = mutableMapOf<String, JSONObject>()
  private var loginEpoch = 0L

  fun status(base: String): JSONObject {
    val data = JSONObject(wire.request(base, "/api/v1/status", link = true).text)
    if (data.opt("ok") != true) fail("INVALID")
    val providers = data.optJSONArray("oauthProviders")?.objects().orEmpty()
      .filter { it.opt("enabled") == true }
      .map { it.text("id") }.filter { it in setOf("google", "github") }
    return json("providers" to JSONArray(providers), "passwordAuthEnabled" to (data.opt("passwordAuthEnabled") == true))
  }

  private fun next(): Long = synchronized(authLock) {
    deviceRequests.clear()
    ++loginEpoch
  }

  fun start(base: String): JSONObject {
    val epoch = next()
    val data = JSONObject(wire.request(base, "/oauth/device", json(
      "client_id" to "kivio-mobile", "scope" to "environment:connect environment:status"
    ), link = true).text)
    val code = data.text("user_code")
    val uri = data.text("verification_uri_complete")
    if (!code.matches(Regex("[a-zA-Z0-9-]{4,40}")) || uri != "$base/device?user_code=$code") fail("INVALID")
    val ref = id()
    val ttl = data.getLong("expires_in")
    val interval = data.getInt("interval").coerceAtLeast(1)
    if (ttl !in 1L..3600L) fail("INVALID")
    synchronized(authLock) {
      if (loginEpoch != epoch) fail("STALE")
      deviceRequests[ref] = json(
        "code" to data.text("device_code"), "base" to base,
        "expires" to System.currentTimeMillis() + ttl * 1000,
        "next" to System.currentTimeMillis() + interval * 1000L, "interval" to interval
      )
    }
    return json(
      "id" to ref, "userCode" to code, "verificationUriComplete" to uri, "expiresIn" to ttl, "interval" to interval
    )
  }

  fun cancel(ref: String) {
    synchronized(authLock) {
      if (deviceRequests.remove(ref) != null) loginEpoch++
    }
  }

  fun poll(ref: String): String {
    val (epoch, request) = synchronized(authLock) {
      val current = deviceRequests[ref] ?: fail("EXPIRED")
      val now = System.currentTimeMillis()
      if (current.getLong("expires") <= now) {
        deviceRequests.remove(ref)
        fail("EXPIRED")
      }
      if (current.getLong("next") > now || current.optBoolean("busy")) return "pending"
      current.put("busy", true)
      loginEpoch to current
    }
    val base = request.text("base")
    try {
      val token = JSONObject(wire.request(base, "/oauth/token", json(
        "grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "device_code" to request.text("code")
      ), link = true).text)
      val user = JSONObject(wire.request(base, "/api/v1/auth/me", token = token.text("access_token"), link = true).text)
      install(epoch, base, user.optJSONObject("user") ?: user, token)
      return "approved"
    } catch (e: Failure) {
      when (e.code) {
        "PENDING" -> return "pending"
        "SLOW" -> {
          request.put("interval", request.getInt("interval") + 5)
          return "slow_down"
        }
        else -> throw e
      }
    } finally {
      synchronized(authLock) {
        request.put("next", System.currentTimeMillis() + request.getLong("interval") * 1000)
        request.put("busy", false)
      }
    }
  }

  fun login(base: String, email: String, password: String) {
    val epoch = next()
    if (!status(base).getBoolean("passwordAuthEnabled")) fail("DENIED")
    val token = JSONObject(wire.request(base, "/api/v1/auth/login",
      json("email" to email.trim(), "password" to password), link = true).text)
    install(epoch, base, token.getJSONObject("user"), token)
  }

  private fun clearLink(vault: JSONObject) {
    vault.hosts().records().filter { it.isCloudManaged() }.forEach {
      val hostId = it.text("id")
      close(hostId)
      unregister(it)
      vault.hosts().remove(hostId)
    }
    vault.remove("link")
  }

  private fun install(epoch: Long, relay: String, user: JSONObject, token: JSONObject) {
    val owner = user.text("id")
    val account = json(
      "id" to id(), "user" to owner, "email" to user.text("email"), "relay" to relay,
      "access" to if (token.has("access_token")) token.text("access_token") else token.text("accessToken"),
      "ignored" to JSONObject()
    )
    if (token.has("refresh_token")) {
      account.put("refresh", token.text("refresh_token"))
      account.put("expires", System.currentTimeMillis() + 1000 * token.getLong("expires_in"))
    }
    synchronized(authLock) {
      if (loginEpoch != epoch) fail("STALE")
      files.update { vault ->
        val old = vault.optJSONObject("link")
        if (old?.optString("user") != owner || old.optString("relay") != relay) {
          clearLink(vault)
        } else {
          // A manual sign-in resets local exclusions, without changing active proof keys.
          vault.hosts().records().filter { it.isCloudManaged() }.forEach { close(it.text("id")) }
        }
        vault.put("link", account)
      }
      next()
    }
  }

  fun logout() {
    synchronized(authLock) {
      next()
      files.update { clearLink(it) }
    }
  }

  private fun account(): JSONObject = synchronized(tokenLock) {
    val link = files.vault().optJSONObject("link") ?: fail("LOGIN")
    if (link.has("refresh") && link.getLong("expires") < System.currentTimeMillis() + 120000) {
      val next = JSONObject(wire.request(link.text("relay"), "/oauth/token", json(
        "grant_type" to "refresh_token", "refresh_token" to link.text("refresh")
      ), link = true).text)
      return files.update { latest ->
        val fresh = latest.optJSONObject("link") ?: fail("STALE")
        if (fresh.text("id") != link.text("id")) fail("STALE")
        fresh.put("access", next.text("access_token")).put("refresh", next.text("refresh_token"))
          .put("expires", System.currentTimeMillis() + next.getLong("expires_in") * 1000)
      }
    }
    link
  }

  private val discoveryLock = Any()
  fun discover(): JSONObject = synchronized(discoveryLock) {
    if (!files.vault().has("link")) return files.vault().catalog()
    val link = account()
    val relay = link.text("relay")
    val raw = JSONObject(wire.request(relay, "/api/v1/environments", token = link.text("access"), link = true).text)
    val rows = validateDiscovery(raw, relay)
    files.update { latest ->
      val active = latest.optJSONObject("link") ?: fail("STALE")
      if (active.text("id") != link.text("id")) fail("STALE")
      val ignored = active.getJSONObject("ignored")
      val allHosts = latest.hosts().records()
      val knownLink = allHosts.filter { it.isLink() }.associateBy { it.text("environmentId") }
      val knownLearned = allHosts.filter { it.isLearned() }.associateBy { "${it.text("environmentId")}|${it.text("base")}" }
      val manualDirectKeys = allHosts.filter { !it.isCloudManaged() }
        .mapTo(HashSet()) { "${it.text("environmentId")}|${it.text("base")}" }
      val activeLearnedKeys = HashSet<String>()
      for ((env, row) in rows) {
        if (ignored.has(env)) continue
        val label = row.text("label")
        val descriptor = row.optJSONObject("descriptor")
        val platform = descriptor?.let(::optPlatform)
        val host = knownLink[env] ?: latest.newHost("link", linkRoute(relay, env), env, label)
        host.put("label", label)
        if (platform != null) host.put("platform", platform)
        for (directBase in learnedDirectBases(descriptor, relay)) {
          val composite = "$env|$directBase"
          if (composite in manualDirectKeys) continue
          activeLearnedKeys.add(composite)
          val learned = knownLearned[composite] ?: latest.newHost("direct", directBase, env, label).put("learned", true)
          learned.put("label", label)
          if (platform != null) learned.put("platform", JSONObject(platform.toString()))
        }
      }
      for ((env, host) in knownLink) if (!rows.containsKey(env) || ignored.has(env)) {
        close(host.text("id"))
        unregister(host)
        latest.hosts().remove(host.text("id"))
      }
      for ((composite, host) in knownLearned) if (composite !in activeLearnedKeys) {
        close(host.text("id"))
        unregister(host)
        latest.hosts().remove(host.text("id"))
      }
      latest.catalog()
    }
  }

  fun grant(host: JSONObject, current: () -> Unit): JSONObject {
    val link = account()
    val env = host.text("environmentId")
    val relay = link.text("relay")
    val key = host.key()
    val tunnelBase = linkRoute(relay, env)
    val targetBase = host.text("base")
    if (host.isLink()) {
      if (targetBase != tunnelBase) fail("MISMATCH")
    } else if (host.isLearned()) {
      val clean = secureBase(targetBase)
      val cleanRelay = relay.trimEnd('/')
      if (clean != targetBase || clean == cleanRelay || clean.startsWith("$cleanRelay/")) fail("MISMATCH")
    } else {
      fail("MISMATCH")
    }
    current()
    val response = JSONObject(wire.request(relay, "/api/v1/environments/$env/connect",
      json("clientProofKeyThumbprint" to key.thumbprint), key, link.text("access"), link = true, current = current).text)
    if (response.text("environmentId") != env) fail("MISMATCH")
    validateEndpoint(response, tunnelBase)
    current()
    return wire.issue(targetBase, key, response.text("credential"))
  }
}
