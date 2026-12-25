package app.kivio.transport

import okhttp3.Call
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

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
  (this@publicHost.optJSONObject("lan")?.opt("address") as? String)?.let { put("lanAddress", it) }
  if (this@publicHost.isLearned()) put("learned", true)
  optPlatform(this@publicHost)?.let { put("platform", it) }
  (this@publicHost.opt("hostKeyId") as? String)?.let { put("hostKeyId", it) }
  (this@publicHost.opt("tlsFingerprint") as? String)?.takeIf { it.isNotEmpty() }?.let {
    put("tlsFingerprint", it)
  }
  (this@publicHost.opt("presence") as? String)?.takeIf { it == "online" || it == "offline" }?.let {
    put("presence", it)
  }
}

internal fun JSONObject.cloudLockKey(hostId: String): String {
  val peek = host(hostId)
  return if (peek.isCloudManaged()) "cloud:${peek.text("environmentId")}:${peek.key().thumbprint}" else hostId
}

internal fun JSONObject.propagateCloudGrant(hostId: String, expectedThumbprint: String, next: JSONObject): JSONObject {
  val current = host(hostId)
  val thumb = current.key().thumbprint
  if (thumb != expectedThumbprint) fail("STALE")
  current.put("grant", JSONObject(next.toString()))
  if (current.isCloudManaged()) {
    val env = current.text("environmentId")
    for (other in hosts().records()) {
      if (other.text("id") != hostId && other.isCloudManaged() &&
        other.text("environmentId") == env && other.key().thumbprint == thumb) {
        other.put("grant", JSONObject(next.toString()))
      }
    }
  }
  return current
}

internal fun JSONObject.expireMatchingGrant(hostId: String, staleAccess: String) {
  val savedHost = host(hostId)
  val saved = savedHost.optJSONObject("grant") ?: return
  if (saved.optString("access") != staleAccess) return
  saved.put("expires", 0)
  if (savedHost.isCloudManaged()) {
    val env = savedHost.text("environmentId")
    val thumb = savedHost.key().thumbprint
    for (other in hosts().records()) {
      if (other.text("id") != hostId && other.isCloudManaged() &&
        other.text("environmentId") == env && other.key().thumbprint == thumb) {
        val otherGrant = other.optJSONObject("grant")
        if (otherGrant?.optString("access") == staleAccess) {
          otherGrant.put("expires", 0)
        }
      }
    }
  }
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

internal fun optPlatform(row: JSONObject): JSONObject? {
  val p = row.optJSONObject("platform") ?: return null
  val os = (p.opt("os") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  val arch = (p.opt("arch") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  val machine = (p.opt("machine") as? String)?.trim()?.takeIf { it.isNotEmpty() }
  return json("arch" to arch, "os" to os).apply {
    if (machine != null) put("machine", machine)
  }
}

// Fresh relay diagnostics belong to the result of this discovery. Keep
// them out of the durable credential store and unrelated direct routes.
internal fun JSONObject.catalog() = catalog(emptyMap())
internal fun JSONObject.catalog(discovery: Map<String, JSONObject>) = json(
  "hosts" to JSONArray(hosts().records().map { host ->
    host.publicHost().apply {
      val row = if (host.isLink()) discovery[host.text("environmentId")] else null
      if (row != null) {
        val status = row.text("status")
        put("relayStatus", status)
        if (status == "offline") {
          (row.opt("offlineReason") as? String)?.takeIf { it in offlineReasons }?.let { put("offlineReason", it) }
          (row.opt("endpointFailure") as? String)?.takeIf { it in endpointFailures }?.let { put("endpointFailure", it) }
        }
      }
    }
  }),
  "account" to optJSONObject("link")?.let {
    json("email" to it.text("email"), "relay" to it.text("relay")).apply {
      (it.opt("user") as? String)?.takeIf { u -> u.isNotBlank() }?.let { u -> put("userId", u) }
    }
  },
  "ignoredCount" to (optJSONObject("link")?.optJSONObject("ignored")?.length() ?: 0)
)

private val offlineReasons = setOf("tunnel_released", "health_timeout", "health_failed", "health_invalid_proof")
private val endpointFailures = setOf("tunnel_down", "timeout", "tunnel_protocol_error", "health_check_rejected",
  "invalid_health_response", "invalid_health_proof")

internal fun JSONObject.newHost(
  kind: String,
  base: String,
  env: String,
  label: String,
  proof: JSONObject = ProofKey.create()
): JSONObject {
  val host = json(
    "kind" to kind, "base" to base, "environmentId" to env, "id" to id(),
    "proof" to JSONObject(proof.toString()), "label" to label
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

internal data class LearnedDirect(val base: String, val tlsFingerprint: String?)

internal fun learnedDirectBases(descriptor: JSONObject?, relay: String): List<LearnedDirect> {
  val entries = descriptor?.optJSONArray("directEndpoints") ?: return emptyList()
  val cleanRelay = relay.trimEnd('/')
  val seen = HashSet<String>()
  val preferred = ArrayList<LearnedDirect>()
  val fallback = ArrayList<LearnedDirect>()
  for (i in 0 until entries.length()) {
    val item = entries.optJSONObject(i) ?: continue
    val rawHttp = (item.opt("httpBaseUrl") as? String)?.trim().orEmpty()
    if (rawHttp.isEmpty()) continue
    val base = runCatching { secureBase(rawHttp) }.getOrNull() ?: continue
    val host = runCatching { endpoint(base, "/api/v1/descriptor").host }.getOrNull() ?: continue
    // The synthetic QR origin is reserved for a locally paired public key.
    if (isLoopbackHost(host) || host.endsWith(".kivio.invalid")) continue
    if (base == cleanRelay || base.startsWith("$cleanRelay/")) continue
    val rawWs = (item.opt("wsBaseUrl") as? String)?.trim().orEmpty()
    if (rawWs.isNotEmpty() && rawWs.trimEnd('/') != base.replaceFirst("https://", "wss://")) continue
    val rawFp = item.opt("tlsFingerprint")
    val fp = when {
      rawFp == null || rawFp === JSONObject.NULL -> null
      rawFp is String && rawFp.trim().isEmpty() -> null
      rawFp is String -> runCatching { normalizeTlsFingerprint(rawFp) }.getOrNull() ?: continue
      else -> continue
    }
    if (!seen.add(base)) continue
    val kind = (item.opt("kind") as? String)?.trim()?.lowercase().orEmpty()
    val entry = LearnedDirect(base, fp)
    if (kind == "lan" || fp != null || host.lowercase().endsWith(".ts.net")) {
      preferred.add(entry)
    } else {
      fallback.add(entry)
    }
  }
  return (preferred + fallback).take(2)
}

/** Discovery is atomic and fail-closed: any malformed, duplicate, or mismatched row rejects the snapshot. */
internal fun validateDiscovery(response: JSONObject, relay: String): Map<String, JSONObject> {
  if (response.optBoolean("hasMore") || response.optBoolean("partial") ||
    (!response.isNull("nextCursor") && response.optString("nextCursor").isNotBlank()) ||
    !response.optBoolean("ok", true)) fail("INVALID")
  val array = response.optJSONArray("environments") ?: fail("INVALID")
  val rows = linkedMapOf<String, JSONObject>()
  for (i in 0 until array.length()) {
    val row = array.optJSONObject(i) ?: fail("MISMATCH")
    val env = runCatching { row.text("environmentId") }.getOrNull() ?: fail("MISMATCH")
    if (rows.containsKey(env)) fail("MISMATCH")
    runCatching { row.text("label") }.getOrNull() ?: fail("MISMATCH")
    val status = runCatching { row.text("status") }.getOrNull() ?: fail("MISMATCH")
    if (status !in listOf("online", "offline")) fail("MISMATCH")
    val expected = runCatching { linkRoute(relay, env) }.getOrNull() ?: fail("MISMATCH")
    runCatching { validateEndpoint(row, expected) }.getOrElse { fail("MISMATCH") }
    if (!row.isNull("descriptor")) {
      val descriptor = row.optJSONObject("descriptor") ?: fail("MISMATCH")
      val descEnv = runCatching { descriptor.text("environmentId") }.getOrNull() ?: fail("MISMATCH")
      if (descEnv != env) fail("MISMATCH")
    }
    rows[env] = row
  }
  return rows
}

internal class Accounts(
  private val files: AuthorizationStore,
  private val wire: Wire,
  private val close: (String) -> Unit,
  private val unregister: (JSONObject) -> Unit,
  private val onLinkEvent: (Map<String, Any>) -> Unit = {}
) {
  private val authLock = Any()
  private val tokenLock = Any()
  private val sseLock = Any()
  private val deviceRequests = mutableMapOf<String, JSONObject>()
  private var loginEpoch = 0L
  private var linkEventsDesired = false
  private var appInForeground = true
  private var sseActive = false
  private var sseGeneration = 0L
  private var sseCall: Call? = null
  private var sseThread: Thread? = null
  private var sseUnsupportedAccountId: String? = null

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
    val refresh = (token.opt("refresh_token") as? String)?.trim()?.ifEmpty { null }
      ?: (token.opt("refreshToken") as? String)?.trim()?.ifEmpty { null }
    if (refresh != null) {
      val ttl = when {
        token.has("expires_in") && !token.isNull("expires_in") -> token.getLong("expires_in")
        token.has("expiresIn") && !token.isNull("expiresIn") -> token.getLong("expiresIn")
        else -> 900L
      }
      account.put("refresh", refresh)
      account.put("expires", System.currentTimeMillis() + 1000 * ttl)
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
      synchronized(discoveryLock) { activeDiscovery = null }
      synchronized(sseLock) { sseUnsupportedAccountId = null }
      stopLinkEvents(clearDesire = false)
      reconcileLinkEvents()
      next()
    }
  }

  fun logout() {
    synchronized(authLock) {
      next()
      synchronized(discoveryLock) { activeDiscovery = null }
      synchronized(sseLock) { sseUnsupportedAccountId = null }
      stopLinkEvents(clearDesire = true)
      files.update { clearLink(it) }
    }
  }

  fun setLinkEventsActive(active: Boolean) {
    synchronized(sseLock) {
      linkEventsDesired = active
    }
    reconcileLinkEvents()
  }

  fun setAppForeground(foreground: Boolean) {
    synchronized(sseLock) {
      if (appInForeground == foreground) return
      appInForeground = foreground
    }
    reconcileLinkEvents()
  }

  private fun reconcileLinkEvents() {
    val shouldRun = synchronized(sseLock) { linkEventsDesired && appInForeground }
    if (!shouldRun) {
      stopLinkEvents(clearDesire = false)
      return
    }
    val link = runCatching { files.vault().optJSONObject("link") }.getOrNull() ?: return
    val accountId = link.optString("id")
    synchronized(sseLock) {
      if (!linkEventsDesired || !appInForeground) return
      if (accountId.isEmpty() || sseUnsupportedAccountId == accountId) return
      if (sseActive && sseThread?.isAlive == true) return
      sseActive = true
      val gen = ++sseGeneration
      val worker = Thread({ runSseLoop(gen) }, "kivio-link-sse").apply { isDaemon = true }
      sseThread = worker
      worker.start()
    }
  }

  fun restartLinkEventsIfActive() {
    val shouldRestart = synchronized(sseLock) { linkEventsDesired && appInForeground }
    if (!shouldRestart) return
    stopLinkEvents(clearDesire = false)
    reconcileLinkEvents()
  }

  fun stopLinkEvents(clearDesire: Boolean = false) {
    val call: Call?
    val thread: Thread?
    val wasActive: Boolean
    synchronized(sseLock) {
      if (clearDesire) linkEventsDesired = false
      wasActive = sseActive
      if (!sseActive && sseCall == null && sseThread == null) return
      sseActive = false
      sseGeneration++
      call = sseCall
      sseCall = null
      thread = sseThread
      sseThread = null
    }
    runCatching { call?.cancel() }
    thread?.interrupt()
    if (wasActive) emitLinkEvent(type = "disconnected", connected = false)
  }

  private fun isSseCurrent(gen: Long): Boolean = synchronized(sseLock) {
    sseActive && sseGeneration == gen
  }

  // Register atomically with the generation check. Cancel a stale call
  // outside the monitor, as stopLinkEvents does.
  private fun registerSseCall(gen: Long, call: Call): Boolean = synchronized(sseLock) {
    if (sseActive && sseGeneration == gen) {
      sseCall = call
      true
    } else false
  }

  // Keep this lock outside runSseLoop's inlined finally paths. In minified
  // builds ART rejected the duplicated field access without a catch-all.
  private fun releaseSseCall(call: Call) {
    synchronized(sseLock) { if (sseCall === call) sseCall = null }
  }

  private fun stopSseIfCurrent(gen: Long) {
    synchronized(sseLock) {
      if (sseGeneration == gen) {
        sseActive = false
        sseCall = null
        sseThread = null
      }
    }
  }

  private fun emitLinkEvent(
    type: String, connected: Boolean, reason: String? = null, unsupported: Boolean = false
  ) {
    val payload = LinkedHashMap<String, Any>(4)
    payload["type"] = type
    payload["connected"] = connected
    if (reason != null) payload["reason"] = reason
    if (unsupported) payload["unsupported"] = true
    runCatching { onLinkEvent(payload) }
  }

  private fun runSseLoop(gen: Long) {
    var attempt = 0
    while (isSseCurrent(gen)) {
      var retryAfterMs: Long? = null
      var immediateRetry = false
      try {
        val link = try {
          account()
        } catch (e: Failure) {
          if (e.code == "LOGIN") {
            emitLinkEvent(type = "disconnected", connected = false)
            stopSseIfCurrent(gen)
            return
          }
          throw e
        }
        val accountId = link.text("id")
        val relay = link.text("relay")
        val access = link.text("access")
        val unsupported = synchronized(sseLock) { sseUnsupportedAccountId == accountId }
        if (unsupported) {
          stopSseIfCurrent(gen)
          return
        }
        val url = endpoint(relay, "/api/v1/environments/events")
        val call = wire.sseCall(url, access)
        if (!registerSseCall(gen, call)) {
          runCatching { call.cancel() }
          return
        }
        try {
          call.execute().use { response ->
            if (!isSseCurrent(gen)) return
            when {
              response.code == 401 -> {
                val hasRefresh = (link.opt("refresh") as? String)?.trim()?.isNotEmpty() == true
                if (!hasRefresh) {
                  emitLinkEvent(type = "disconnected", connected = false)
                  stopSseIfCurrent(gen)
                  return
                }
                val refreshed = try {
                  account(forceRefreshForAccess = access)
                } catch (e: Failure) {
                  if (e.code == "LOGIN" || e.code == "STALE") {
                    emitLinkEvent(type = "disconnected", connected = false)
                    stopSseIfCurrent(gen)
                    return
                  }
                  throw e
                }
                if (refreshed.optString("id") != accountId || refreshed.optString("access") == access) {
                  emitLinkEvent(type = "disconnected", connected = false)
                  stopSseIfCurrent(gen)
                  return
                }
                attempt = 0
                immediateRetry = true
                return@use
              }
              response.code in setOf(404, 405, 501) -> {
                synchronized(sseLock) { sseUnsupportedAccountId = accountId }
                emitLinkEvent(type = "disconnected", connected = false, unsupported = true)
                stopSseIfCurrent(gen)
                return
              }
              !response.isSuccessful -> {
                val retryAfter = parseRetryAfterSeconds(response.header("Retry-After"))
                if ((response.code == 429 || response.code == 503) && retryAfter != null) {
                  retryAfterMs = retryAfter * 1000L
                }
                emitLinkEvent(type = "disconnected", connected = false)
              }
              else -> {
                val body = response.body
                val contentType = body?.contentType()?.let { "${it.type}/${it.subtype}".lowercase() }
                if (contentType == "text/html") {
                  synchronized(sseLock) { sseUnsupportedAccountId = accountId }
                  emitLinkEvent(type = "disconnected", connected = false, unsupported = true)
                  stopSseIfCurrent(gen)
                  return
                }
                val source = body?.source() ?: return@use
                var eventName = ""
                val dataLines = StringBuilder()
                while (isSseCurrent(gen)) {
                  val line = source.readUtf8Line() ?: break
                  if (line.isEmpty()) {
                    if (dataLines.isNotEmpty()) {
                      val payload = runCatching { JSONObject(dataLines.toString()) }.getOrNull()
                      val kind = eventName.ifEmpty { payload?.optString("type").orEmpty() }
                      if (kind == "connected") {
                        attempt = 0
                        emitLinkEvent(type = "connected", connected = true, reason = "connected")
                      } else if (kind == "directory_changed") {
                        attempt = 0
                        val reason = payload?.optString("reason")?.takeIf { it.isNotBlank() } ?: "directory_changed"
                        emitLinkEvent(type = "directory_changed", connected = true, reason = reason)
                      }
                    }
                    eventName = ""
                    dataLines.setLength(0)
                  } else if (line.startsWith(":")) {
                    // SSE keep-alive comment
                  } else if (line.startsWith("event:")) {
                    eventName = line.substring(6).trim()
                  } else if (line.startsWith("data:")) {
                    val part = line.substring(5).let { if (it.startsWith(" ")) it.substring(1) else it }
                    if (dataLines.isNotEmpty()) dataLines.append('\n')
                    dataLines.append(part)
                  }
                }
                if (isSseCurrent(gen)) emitLinkEvent(type = "disconnected", connected = false)
              }
            }
          }
        } finally {
          releaseSseCall(call)
        }
        if (immediateRetry && isSseCurrent(gen)) continue
      } catch (_: IOException) {
        if (!isSseCurrent(gen)) return
        emitLinkEvent(type = "disconnected", connected = false)
      } catch (_: Exception) {
        if (!isSseCurrent(gen)) return
        emitLinkEvent(type = "disconnected", connected = false)
      }
      if (!isSseCurrent(gen)) return
      val baseMs = (1000L shl attempt.coerceAtMost(5)).coerceAtMost(30_000L)
      attempt++
      val waitMs = retryAfterMs ?: (baseMs * (0.8 + Math.random() * 0.4)).toLong().coerceIn(800L, 30_000L)
      try {
        Thread.sleep(waitMs)
      } catch (_: InterruptedException) {
        return
      }
    }
  }

  private fun account(forceRefreshForAccess: String? = null): JSONObject = synchronized(tokenLock) {
    val link = files.vault().optJSONObject("link") ?: fail("LOGIN")
    val refresh = (link.opt("refresh") as? String)?.trim()?.ifEmpty { null }
    val needsProactive = refresh != null && link.optLong("expires", 0L) < System.currentTimeMillis() + 120000
    val needsReactive = refresh != null && forceRefreshForAccess != null && link.optString("access") == forceRefreshForAccess
    if (needsProactive || needsReactive) {
      val next = JSONObject(wire.request(link.text("relay"), "/oauth/token", json(
        "grant_type" to "refresh_token", "refresh_token" to refresh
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

  internal fun <T> withRelayAuth(expectedAccountId: String? = null, block: (JSONObject) -> T): T {
    val link = account()
    if (expectedAccountId != null && link.text("id") != expectedAccountId) fail("STALE")
    return try {
      block(link)
    } catch (e: Failure) {
      val hasRefresh = (link.opt("refresh") as? String)?.trim()?.isNotEmpty() == true
      if (e.code != "LOGIN" || !hasRefresh) throw e
      val failedAccess = link.text("access")
      val refreshed = account(forceRefreshForAccess = failedAccess)
      if (expectedAccountId != null && refreshed.text("id") != expectedAccountId) fail("STALE")
      if (refreshed.text("access") == failedAccess) throw e
      block(refreshed)
    }
  }

  private class InFlightDiscovery(val accountId: String, val resetIgnored: Boolean) {
    private val done = java.util.concurrent.CountDownLatch(1)
    @Volatile private var result: JSONObject? = null
    @Volatile private var error: Throwable? = null

    fun complete(value: JSONObject) {
      result = value
      done.countDown()
    }

    fun failWith(t: Throwable) {
      error = t
      done.countDown()
    }

    fun await(): JSONObject {
      done.await()
      error?.let { throw it }
      return checkNotNull(result)
    }
  }

  private val discoveryLock = Any()
  private var activeDiscovery: InFlightDiscovery? = null

  fun discover(resetIgnored: Boolean = false): JSONObject {
    val initialLink = files.vault().optJSONObject("link") ?: return files.vault().catalog()
    val accountId = initialLink.text("id")
    if (resetIgnored) {
      files.update { latest ->
        val active = latest.optJSONObject("link")
        if (active?.optString("id") == accountId) active.put("ignored", JSONObject())
      }
    }
    var joined: InFlightDiscovery? = null
    var mine: InFlightDiscovery? = null
    synchronized(discoveryLock) {
      val existing = activeDiscovery
      if (existing != null && existing.accountId == accountId) {
        joined = existing
      } else {
        mine = InFlightDiscovery(accountId, resetIgnored)
        activeDiscovery = mine
      }
    }
    val existing = joined
    if (existing != null) {
      if (!resetIgnored || existing.resetIgnored) return existing.await()
      runCatching { existing.await() }
      val latestLink = files.vault().optJSONObject("link") ?: return files.vault().catalog()
      if (latestLink.optString("id") != accountId) fail("STALE")
      return discover(resetIgnored = false)
    }
    val current = checkNotNull(mine)
    return try {
      val catalog = runDiscovery(accountId)
      synchronized(discoveryLock) { if (activeDiscovery === current) activeDiscovery = null }
      current.complete(catalog)
      catalog
    } catch (t: Throwable) {
      synchronized(discoveryLock) { if (activeDiscovery === current) activeDiscovery = null }
      current.failWith(t)
      throw t
    }
  }

  private fun runDiscovery(expectedAccountId: String): JSONObject {
    val (relay, raw) = withRelayAuth(expectedAccountId) { link ->
      val r = link.text("relay")
      r to JSONObject(wire.request(r, "/api/v1/environments", token = link.text("access"), link = true).text)
    }
    val rows = validateDiscovery(raw, relay)
    return files.update { latest ->
      val active = latest.optJSONObject("link") ?: fail("STALE")
      if (active.text("id") != expectedAccountId) fail("STALE")
      val ignored = active.optJSONObject("ignored") ?: JSONObject().also { active.put("ignored", it) }
      val allHosts = latest.hosts().records()
      val knownLink = allHosts.filter { it.isLink() }.associateBy { it.text("environmentId") }
      val knownLearned = allHosts.filter { it.isLearned() }.associateBy { "${it.text("environmentId")}|${it.text("base")}" }
      val manualDirectKeys = allHosts.filter { !it.isCloudManaged() }
        .mapTo(HashSet()) { "${it.text("environmentId")}|${it.text("base")}" }
      val activeLearnedKeys = HashSet<String>()
      for ((env, row) in rows) {
        if (ignored.has(env)) continue
        val label = row.text("label")
        val presence = row.text("status")
        val descriptor = row.optJSONObject("descriptor")
        val platform = descriptor?.let(::optPlatform)
        val host = knownLink[env] ?: latest.newHost("link", linkRoute(relay, env), env, label)
        val sharedProof = host.getJSONObject("proof")
        val sharedThumbprint = host.key().thumbprint
        host.put("label", label)
        host.put("presence", presence)
        if (platform != null) host.put("platform", platform)
        val hostGrant = host.optJSONObject("grant")
        for (direct in learnedDirectBases(descriptor, relay)) {
          val directBase = direct.base
          val composite = "$env|$directBase"
          if (composite in manualDirectKeys) continue
          activeLearnedKeys.add(composite)
          val existingLearned = knownLearned[composite]
          val learned = if (existingLearned != null && existingLearned.key().thumbprint == sharedThumbprint) {
            existingLearned
          } else {
            if (existingLearned != null) {
              close(existingLearned.text("id"))
              unregister(existingLearned)
              latest.hosts().remove(existingLearned.text("id"))
            }
            latest.newHost("direct", directBase, env, label, sharedProof).put("learned", true)
          }
          val prevFp = (learned.opt("tlsFingerprint") as? String)?.takeIf { it.isNotEmpty() }
          if (direct.tlsFingerprint != null) {
            learned.put("tlsFingerprint", direct.tlsFingerprint)
          } else {
            learned.remove("tlsFingerprint")
          }
          if (existingLearned != null && prevFp != direct.tlsFingerprint) {
            close(learned.text("id"))
          }
          learned.put("label", label)
          learned.put("presence", presence)
          if (platform != null) learned.put("platform", JSONObject(platform.toString()))
          if (hostGrant != null && learned.optJSONObject("grant") == null) {
            learned.put("grant", JSONObject(hostGrant.toString()))
          }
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
      val staleIgnored = ignored.keys().asSequence().filter { !rows.containsKey(it) }.toList()
      for (env in staleIgnored) ignored.remove(env)
      latest.catalog(rows)
    }
  }

  fun grant(host: JSONObject, current: () -> Unit): JSONObject {
    val env = host.text("environmentId")
    val key = host.key()
    val targetBase = host.text("base")
    val response = withRelayAuth { link ->
      val relay = link.text("relay")
      val tunnelBase = linkRoute(relay, env)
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
      val res = JSONObject(wire.request(relay, "/api/v1/environments/$env/connect",
        json("clientProofKeyThumbprint" to key.thumbprint), key, link.text("access"), link = true, current = current).text)
      if (res.text("environmentId") != env) fail("MISMATCH")
      validateEndpoint(res, tunnelBase)
      res
    }
    current()
    return wire.issue(targetBase, key, response.text("credential"), tlsFingerprint = host.optTlsFingerprint())
  }
}
