package app.kivio.transport

import expo.modules.kotlin.Promise
import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

class KivioTransportModule : Module() {
  private val io = Executors.newFixedThreadPool(10)
  private val storage = Executors.newSingleThreadExecutor()
  private val timer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
  private val files by lazy { PrivateFiles.shared(checkNotNull(appContext.reactContext).noBackupFilesDir) }
  private val wire = Wire()
  private val resumePool = ResumePool(wire::discardIdleConnections)
  private val proxyLoaded = AtomicBoolean(false)
  private val accounts by lazy {
    Accounts(files, wire, ::close, ::detach) { body ->
      sendEvent("linkDirectoryChanged", body)
    }
  }
  private val push by lazy { UnifiedPush(checkNotNull(appContext.reactContext).applicationContext, files, wire, accounts) }
  private val sessions = ConcurrentHashMap<String, Stream>()
  private val keyLocks = ConcurrentHashMap<String, Any>()
  private val timerLock = Any()
  private var tickTask: ScheduledFuture<*>? = null
  private var pushTask: ScheduledFuture<*>? = null

  private fun ensureProxyLoaded() {
    if (proxyLoaded.compareAndSet(false, true)) {
      runCatching {
        files.loadProxy()?.let { raw ->
          wire.configureProxy(NetworkProxyConfig.from(JSONObject(raw)))
        }
      }
    }
  }

  private fun syncTimers() {
    synchronized(timerLock) {
      if (timer.isShutdown) return
      val hasSessions = sessions.isNotEmpty()
      if (hasSessions && tickTask == null) {
        tickTask = timer.scheduleAtFixedRate({
          if (sessions.isEmpty()) {
            syncTimers()
            return@scheduleAtFixedRate
          }
          for (stream in sessions.values) runCatching { stream.tick() }
        }, 5, 5, TimeUnit.SECONDS)
      } else if (!hasSessions && tickTask != null) {
        tickTask?.cancel(false)
        tickTask = null
      }
      val shouldRenewPush = UnifiedPush.foreground && hasSessions
      if (shouldRenewPush && pushTask == null) {
        pushTask = timer.scheduleWithFixedDelay({
          if (!UnifiedPush.foreground || sessions.isEmpty()) {
            syncTimers()
            return@scheduleWithFixedDelay
          }
          if (sessions.any { it.value.active }) {
            io.execute { runCatching { push.renewDue { id -> sessions[id]?.active == true } } }
          }
        }, 30, 30, TimeUnit.SECONDS)
      } else if (!shouldRenewPush && pushTask != null) {
        pushTask?.cancel(false)
        pushTask = null
      }
    }
  }

  override fun definition() = ModuleDefinition {
    Name("KivioTransport")
    Events("frame", "linkDirectoryChanged")

    OnActivityEntersForeground {
      UnifiedPush.foreground = true
      syncTimers()
      accounts.setAppForeground(true)
    }
    OnActivityEntersBackground {
      resumePool.onBackground()
      UnifiedPush.foreground = false
      syncTimers()
      accounts.setAppForeground(false)
    }

    OnCreate { syncTimers() }

    AsyncFunction("request") { operation: String, raw: String, promise: Promise ->
      // Register generations in call order before dispatching to the I/O pool.
      val params = try {
        JSONObject(raw)
      } catch (_: Exception) {
        promise.resolve(json("error" to "INVALID").toString())
        return@AsyncFunction
      }
      val hostId = params.optString("id")
      val generation = params.optString("generation")
      val stream = when (operation) {
        "connect" -> {
          val next = Stream(hostId, generation, { sessions[it.hostId] === it }, ::ended, ::deliver)
          sessions.put(hostId, next)?.stop(notify = false)
          syncTimers()
          next
        }
        "disconnect" -> {
          sessions[hostId]?.takeIf { it.generation == generation }?.let {
            sessions.remove(hostId, it)
            it.stop(notify = false)
          }
          syncTimers()
          null
        }
        "remove" -> { close(hostId); null }
        else -> sessions[hostId]?.takeIf { it.generation == generation }
      }
      val queue = if (operation in listOf("read", "write", "removeFile", "catalog", "networkProxyGet", "networkProxySet", "setLinkEventsActive", "ack", "subscribe", "workspaceWatch", "reportView", "syncPushNotices", "checkConnection")) storage else io
      queue.execute {
        val response = try {
          val value = execute(operation, params, stream)
          if (value is RawJson) json("raw" to value.text) else json("value" to if (value == Unit) null else value)
        } catch (exception: Exception) {
          if (operation == "connect" && stream != null) {
            sessions.remove(hostId, stream)
            stream.stop(notify = false)
            syncTimers()
          }
          val reason = when (exception) {
            is Failure -> exception.code
            is SSLException -> if (params.has("lan")) "LAN_IDENTITY" else "HTTPS"
            is IOException -> if (params.has("lan")) "LAN_UNREACHABLE" else if (operation in listOf("read", "write", "removeFile", "catalog")) "STORAGE" else "NETWORK"
            is android.system.ErrnoException -> "STORAGE"
            else -> "INVALID"
          }
          val failure = exception as? Failure
          if (reason == "NETWORK" && (failure?.status ?: 0) == 0 && stream != null) resumePool.onTransportLoss()
          json("error" to reason, "status" to (failure?.status ?: 0)).also { obj ->
            failure?.retryAfter?.takeIf { it > 0 }?.let { obj.put("retryAfter", it) }
          }
        }
        promise.resolve(response.toString())
      }
    }

    OnDestroy {
      synchronized(timerLock) {
        tickTask?.cancel(false)
        pushTask?.cancel(false)
        tickTask = null
        pushTask = null
      }
      timer.shutdownNow()
      accounts.stopLinkEvents(clearDesire = true)
      sessions.keys.toList().forEach(::close)
      wire.close()
      storage.shutdown()
      io.shutdownNow()
    }
  }

  private fun execute(action: String, params: JSONObject, stream: Stream?): Any? {
    fun base() = secureBase(params.text("base"))
    fun resume() = if (params.has("resumeFrom")) params.getLong("resumeFrom").also { if (it < 0) fail("INVALID") } else null
    if (action !in setOf("read", "write", "removeFile")) ensureProxyLoaded()
    when (action) {
      "read" -> return files.load(params.text("key"))
      "write" -> return files.save(params.text("key"), params.getString("value"))
      "removeFile" -> return files.save(params.text("key"), null)
      "catalog" -> return files.vault().catalog()
      "findNearby" -> return NearbyComputers.browse(checkNotNull(appContext.reactContext)).also(::rediscover)
      "networkProxyGet" -> return wire.currentProxy().toJson()
      "networkProxySet" -> {
        val next = NetworkProxyConfig.from(params)
        files.saveProxy(next.toJson().toString())
        wire.configureProxy(next)
        sessions.values.toList().forEach { it.stop() }
        accounts.restartLinkEventsIfActive()
        return next.toJson()
      }
      "networkProxyTest" -> {
        val candidate = NetworkProxyConfig.from(params)
        val explicit = (params.opt("target") as? String)?.trim().orEmpty()
        val probeSuffix = if (params.optString("targetKind") == "direct") "/api/v1/descriptor" else "/api/v1/status"
        val target = when {
          explicit.isNotEmpty() -> secureBase(explicit) + probeSuffix
          else -> {
            val relay = runCatching { files.vault().optJSONObject("link")?.optString("relay") }.getOrNull()
            val clean = relay?.let { runCatching { secureBase(it) }.getOrNull() }
            (clean ?: "https://link.kivio-desktop.xyz") + "/api/v1/status"
          }
        }
        return json("latencyMs" to wire.testProxy(candidate, target, tlsFingerprint = params.optTlsFingerprint()))
      }
      "fetchPreview" -> return wire.fetchPreview(base(), params.text("path"), tlsFingerprint = params.optTlsFingerprint())
      "setLinkEventsActive" -> {
        accounts.setLinkEventsActive(params.optBoolean("active", false))
        return Unit
      }
      "verificationCode" -> return files.vault().host(params.text("id")).key().verificationCode
      "pushState" -> return push.state()
      "enablePush" -> {
        if (sessions[params.text("id")]?.active != true) fail("NETWORK")
        return push.enable(params)
      }
      "disablePush" -> return push.disable(params.text("id"))
      "resolvePush" -> return push.resolve(params.text("ref"))
      "syncPushNotices" -> {
        val rawIds = params.optJSONArray("unreadNoticeIds")
        val keep = buildSet {
          if (rawIds != null) {
            for (i in 0 until rawIds.length()) {
              (rawIds.opt(i) as? String)?.takeIf { it.isNotEmpty() }?.let(::add)
            }
          }
        }
        push.syncNotices(params.text("id"), keep)
        return Unit
      }
      "refreshLink" -> return accounts.discover(params.optBoolean("resetIgnored", false))
      "linkStatus" -> return accounts.status(base())
      "startDeviceAuth" -> return accounts.start(base())
      "pollDeviceAuth" -> return accounts.poll(params.text("id"))
      "cancelDeviceAuth" -> return accounts.cancel(params.text("id"))
      "login" -> return accounts.login(base(), params.text("email"), params.text("password"))
      "logout" -> return accounts.logout()
      "probe", "pair" -> {
        val origin = base()
        val expected = if (action == "pair") params.text("expectedEnvironmentId") else null
        val peer = if (params.has("lan")) LanPeer.read(params.getJSONObject("lan"), origin, expected) else null
        val tlsFingerprint = params.optTlsFingerprint()
        if (peer != null && tlsFingerprint != null) fail("LAN_IDENTITY")
        if (peer == null && endpoint(origin, "/").host.endsWith(".kivio.invalid")) fail("LAN_IDENTITY")
        // Never allow a cancelled scan to reconfigure an existing trusted origin.
        val channel = if (peer == null) wire else Wire()
        try {
          if (peer != null) {
            checkLocal(peer.endpoint)
            channel.bindLan(peer, ::checkLocal)
          }
          return if (expected == null) channel.probe(origin, peer?.environment, tlsFingerprint = tlsFingerprint)
          else pair(channel, origin, params.text("code"), expected, peer, tlsFingerprint)
        } finally {
          if (peer != null) channel.close()
        }
      }
      "remove" -> return remove(params.text("id"), params.getBoolean("revoke"))
      "disconnect" -> return Unit
    }
    if (stream == null) fail("STALE")
    stream.checkCurrent()
    when (action) {
      "connect" -> return connect(stream)
      "checkConnection" -> return stream.tick(checkRoute = true)
      "subscribe" -> return stream.subscribe(resume(), params.optBoolean("includeAll"))
      "workspaceWatch" -> return stream.watch(params)
      "reportView" -> {
        val cid = if (params.isNull("conversationId")) null else (params.opt("conversationId") as? String)?.takeIf { it.isNotEmpty() }
        if (cid != null && cid.toByteArray().size > 256) fail("INVALID")
        return stream.reportView(cid)
      }
      "ack" -> return stream.ack(params.getLong("sequence"))
      "shell" -> {
        val query = listOfNotNull(resume()?.let { "resumeFrom=$it" },
          if (params.optBoolean("includeAll")) "omitOlderSettled=false" else null)
        return authorized(stream, "/api/v1/shell" + if (query.isEmpty()) "" else query.joinToString("&", "?"))
      }
      "rpc" -> {
        val body = json("cmd" to params.text("cmd"), "args" to params.getJSONObject("args"))
        if (params.has("commandId")) body.put("commandId", params.text("commandId"))
        return authorized(stream, "/api/v1/rpc", body)
      }
      else -> fail("INVALID")
    }
  }

  private fun deliver(hostId: String, generation: String, text: String) {
    sendEvent("frame", mapOf("id" to hostId, "generation" to generation, "frame" to text))
  }

  private fun close(hostId: String) {
    sessions.remove(hostId)?.stop(notify = false)
    syncTimers()
  }

  private fun ended(stream: Stream, revoked: Boolean) {
    if (!sessions.remove(stream.hostId, stream)) return
    if (!revoked) resumePool.onTransportLoss()
    syncTimers()
    if (revoked) runCatching { forget(stream.hostId, ignoreEnvironment = false) }
    val event = if (revoked) "session_revoked" else "disconnected"
    deliver(stream.hostId, stream.generation, json("type" to event).toString())
  }

  // Never use an mDNS name to select an account or transfer its credentials.
  // A new IP is just a hint. Require the previously paired public key in a
  // throwaway client, then the same public descriptor, before touching state.
  private fun rediscover(rows: org.json.JSONArray) {
    val until = android.os.SystemClock.elapsedRealtime() + 3000
    var attempts = 0
    val hosts = files.vault().hosts().records().filter { !it.isCloudManaged() && it.has("lan") }
    for (host in hosts) {
      val id = host.text("id")
      val base = host.text("base")
      val env = host.text("environmentId")
      val old = runCatching { LanPeer.read(host.getJSONObject("lan"), base, env) }.getOrNull() ?: continue
      for (index in 0 until rows.length()) {
        val hint = rows.getJSONObject(index)
        val candidate = old.candidate(hint) ?: continue
        if (++attempts > 2 || android.os.SystemClock.elapsedRealtime() >= until) return
        val verified = runCatching {
          checkLocal(candidate.endpoint)
          val temporary = Wire()
          try {
            temporary.bindLan(candidate, ::checkLocal)
            temporary.probe(base, env, timeoutSeconds = 2)
          } finally {
            temporary.close()
          }
          checkLocal(candidate.endpoint)
          files.update { vault ->
            val current = vault.host(id)
            if (current.isCloudManaged() || current.text("base") != base || current.text("environmentId") != env ||
                LanPeer.read(current.getJSONObject("lan"), base, env) != old) fail("STALE")
            current.put("lan", candidate.record())
            Unit
          }
        }.isSuccess
        if (verified) {
          hint.put("relocated", true)
          break
        }
      }
    }
  }

  private fun checkLocal(endpoint: LanAddress) {
    NearbyComputers.checkLocal(checkNotNull(appContext.reactContext), endpoint)
  }

  private fun pair(
    channel: Wire, base: String, code: String, expected: String, peer: LanPeer?, tlsFingerprint: String?
  ): JSONObject {
    // Browser master tokens must never be exchanged as phone pairings.
    if (!code.trim().matches(Regex("[A-Za-z0-9_-]{16}([A-Za-z0-9_-]{8})?"))) fail("PAIRING")
    if (peer != null && code.length != 16) fail("PAIRING")
    val descriptor = channel.probe(base, expected, tlsFingerprint = tlsFingerprint)
    val temp = json("hosts" to JSONObject())
    val host = temp.newHost("direct", base, expected, descriptor.text("label"))
    if (tlsFingerprint != null) host.put("tlsFingerprint", tlsFingerprint)
    host.put("platform", descriptor.getJSONObject("platform"))
    peer?.let { host.put("lan", it.record()) }
    host.put("grant", channel.issue(base, host.key(), code.trim(), tlsFingerprint = tlsFingerprint))
    val pin = channel.hostKey(host)
    return files.update { vault ->
      vault.bindIdentity(host, pin)
      for (old in vault.hosts().records()) {
        if (!old.isLink() && old.text("environmentId") == expected && old.text("base") == base) {
          close(old.text("id"))
          vault.hosts().remove(old.text("id"))
        }
      }
      vault.hosts().put(host.text("id"), host)
      host.publicHost()
    }
  }

  private fun detach(host: JSONObject) {
    push.detach(host)
    if (host.has("push")) {
      val account = files.vault().optJSONObject("link")
      io.execute { runCatching { push.retire(host, account) } }
    }
  }

  private fun forget(hostId: String, ignoreEnvironment: Boolean = false): List<JSONObject> {
    close(hostId)
    val siblingIds = mutableListOf<String>()
    val removed = files.update { vault ->
      val host = vault.host(hostId)
      val list = mutableListOf(host)
      if (host.isCloudManaged()) {
        val env = host.text("environmentId")
        if (ignoreEnvironment) {
          val link = vault.optJSONObject("link")
          if (link != null) {
            val ignored = link.optJSONObject("ignored") ?: JSONObject().also { link.put("ignored", it) }
            ignored.put(env, true)
          }
        }
        for (other in vault.hosts().records()) {
          val oid = other.text("id")
          if (oid != hostId && other.isCloudManaged() && other.text("environmentId") == env) {
            siblingIds.add(oid)
            list.add(other)
            vault.hosts().remove(oid)
            detach(other)
          }
        }
      }
      vault.hosts().remove(hostId)
      detach(host)
      list
    }
    siblingIds.forEach(::close)
    for (record in removed) if (record.has("lan")) wire.dropLan(record.text("base"))
    return removed
  }

  private fun bindSaved(host: JSONObject, channel: Wire = wire) {
    if (!host.has("lan")) return
    if (host.isCloudManaged() || host.optTlsFingerprint() != null) fail("INVALID")
    val peer = LanPeer.read(host.getJSONObject("lan"), host.text("base"), host.text("environmentId"))
    checkLocal(peer.endpoint)
    channel.bindLan(peer, ::checkLocal)
  }

  private fun remove(hostId: String, revoke: Boolean): Boolean {
    val removed = forget(hostId, ignoreEnvironment = true)
    if (!revoke) return false
    val confirmedAccess = HashSet<String>()
    var ok = false
    for (record in removed) {
      val access = record.optJSONObject("grant")?.optString("access")?.takeIf { it.isNotEmpty() } ?: continue
      if (access in confirmedAccess) continue
      val confirmed = runCatching {
        // A final logout must not restore a forgotten QR route in the shared pool.
        val channel = if (record.has("lan")) Wire() else wire
        try {
          bindSaved(record, channel)
          val result = channel.request(
            record.text("base"), "/api/v1/auth/logout", JSONObject(), record.key(), access,
            tlsFingerprint = record.optTlsFingerprint()
          )
          JSONObject(result.text).opt("ok") == true
        } finally {
          if (channel !== wire) channel.close()
        }
      }.getOrDefault(false)
      if (confirmed) {
        confirmedAccess.add(access)
        ok = true
      }
    }
    return ok
  }

  private fun fresh(stream: Stream, force: Boolean = false, staleAccess: String? = null): JSONObject {
    val lockKey = files.vault().cloudLockKey(stream.hostId)
    return synchronized(keyLocks.getOrPut(lockKey) { Any() }) {
      val host = files.vault().host(stream.hostId)
      stream.checkCurrent()
      val old = host.optJSONObject("grant")
      if (old != null && old.getLong("expires") > System.currentTimeMillis() + 120000 &&
        (!force || (staleAccess != null && old.optString("access") != staleAccess))) {
        ensureStreamMatchesGrant(stream, old)
        return host
      }
      val cloudManaged = host.isCloudManaged()
      val next = try {
        if (cloudManaged) accounts.grant(host, stream::checkCurrent)
        else wire.issue(
          host.text("base"), host.key(), host.getJSONObject("grant").text("access"),
          renew = true, tlsFingerprint = host.optTlsFingerprint()
        )
      } catch (e: Failure) {
        stream.checkCurrent()
        if (e.code == "REVOKED" || e.code == "SESSION" && !cloudManaged) {
          if (stream.active) stream.stop(revoked = true) else forget(stream.hostId, ignoreEnvironment = false)
          fail("REVOKED", e.status)
        }
        throw e
      }
      if (!cloudManaged && old?.text("sessionId") != next.text("sessionId")) fail("MISMATCH")
      // A direct renewal can rotate the bearer even if the caller leaves the
      // screen. Keep the rotation only in matching authorization records.
      val expectedThumb = host.key().thumbprint
      val updated = files.update { latest ->
        latest.propagateCloudGrant(stream.hostId, expectedThumb, next)
      }
      stream.checkCurrent()
      ensureStreamMatchesGrant(stream, next)
      updated
    }
  }

  private fun connect(stream: Stream): JSONObject {
    resumePool.beforeDial()
    val row = files.vault().host(stream.hostId)
    val base = row.text("base")
    bindSaved(row)
    val tlsFingerprint = row.optTlsFingerprint()
    val descriptor = wire.probe(base, row.text("environmentId"), tlsFingerprint = tlsFingerprint)
    var host = fresh(stream)
    val usedAccess = host.optJSONObject("grant")?.optString("access")
    val ticket = try {
      requestTicket(host, stream)
    } catch (error: Failure) {
      // An early 401 can be clock drift or sleep. Only a failed signed
      // renewal establishes that the direct authorization has ended.
      if (error.code != "SESSION") throw error
      host = fresh(stream, force = true, staleAccess = usedAccess)
      requestTicket(host, stream)
    }
    val pin = wire.hostKey(host, stream::checkCurrent)
    val grant = host.getJSONObject("grant")
    val subject = host.key().thumbprint
    files.update { latest ->
      stream.checkCurrent()
      val entry = latest.host(stream.hostId)
      if (entry.key().thumbprint != subject ||
        entry.getJSONObject("grant").text("sessionId") != grant.text("sessionId")) fail("STALE")
      latest.bindIdentity(entry, pin)
      entry.put("platform", descriptor.getJSONObject("platform"))
      if (!entry.isCloudManaged()) entry.put("label", descriptor.text("label"))
      Unit
    }
    if (pin != null) descriptor.put("hostKeyId", pin)
    descriptor.put("subjectId", subject)
    stream.open(wire.webSocketFactory(base, tlsFingerprint), host, ticket)
    stream.scheduleRenewal(timer, grant.getLong("expires"), ::renew)
    stream.checkCurrent()
    push.relay.configure(host, descriptor.getJSONObject("capabilities"))
    stream.checkCurrent()
    if (host.has("push")) io.execute {
      runCatching {
        stream.checkCurrent()
        if (descriptor.getJSONObject("capabilities").opt("unifiedPush") == true) push.verify(host)
        else push.disable(stream.hostId, host.getJSONObject("push").text("token"))
      }
    }
    return descriptor.put("scopes", grant.getJSONArray("scopes")).put("workspaceWatch", stream.workspaceWatch)
  }

  private fun renew(stream: Stream) {
    if (sessions[stream.hostId] !== stream) return
    io.execute {
      try {
        val updated = fresh(stream)
        stream.scheduleRenewal(timer, updated.getJSONObject("grant").getLong("expires"), ::renew)
      } catch (e: Exception) {
        stream.stop(revoked = (e as? Failure)?.code == "REVOKED")
      }
    }
  }

  private fun requestTicket(host: JSONObject, stream: Stream): String {
    val token = host.getJSONObject("grant").text("access")
    val response = wire.request(
      host.text("base"), "/api/v1/auth/ws-ticket", JSONObject(),
      host.key(), token, tlsFingerprint = host.optTlsFingerprint(), current = stream::checkCurrent
    )
    return JSONObject(response.text).text("ticket")
  }

  private fun authorized(stream: Stream, path: String, body: JSONObject? = null): RawJson {
    if (!stream.active) fail("STALE")
    val host = fresh(stream)
    val grant = host.getJSONObject("grant")
    try {
      return wire.request(
        host.text("base"), path, body, host.key(), grant.text("access"),
        binary = body != null, tlsFingerprint = host.optTlsFingerprint(), current = stream::checkCurrent
      )
    } catch (e: Failure) {
      if (e.code == "SESSION" || e.code == "REVOKED") {
        stream.checkCurrent()
        val current = files.vault().host(stream.hostId).getJSONObject("grant")
        if (current.text("access") == grant.text("access")) {
          if (e.code == "SESSION") {
            // Never replay the failed RPC. Reconnect with a fresh grant, then
            // let the original subject reconcile any outstanding command.
            files.update { latest ->
              latest.expireMatchingGrant(stream.hostId, grant.text("access"))
            }
            stream.stop()
          } else {
            stream.stop(revoked = true)
            fail("REVOKED", e.status)
          }
        }
      }
      throw e
    }
  }
}
