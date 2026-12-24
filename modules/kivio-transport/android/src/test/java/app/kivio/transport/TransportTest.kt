package app.kivio.transport

import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.math.BigInteger
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import java.security.spec.ECPrivateKeySpec

class TransportTest {
  private class Socket(kind: String, watch: Any? = true) : WebSocket {
    val frames = mutableListOf<JSONObject>()
    val sent = mutableListOf<JSONObject>()
    var time = 0L
    var current = true
    var stopped = false
    val stream = Stream("host", "gen", { current }, { _, _ -> stopped = true },
      { _, _, data -> frames.add(JSONObject(data)) }, { time })

    init {
      val host = json("hosts" to JSONObject()).newHost(kind, "https://example.test", "env", "label")
      host.put("grant", json("sessionId" to "session"))
      stream.open(WebSocket.Factory { _, listener ->
        val hello = json("type" to "hello", "sessionId" to "session", "environmentId" to "env", "protocolVersion" to 1)
        if (watch != null) hello.put("workspaceWatch", watch)
        listener.onMessage(this, hello.toString())
        this
      }, host, "ticket")
    }

    fun tick(seconds: Long) {
      time = seconds * 1000L
      stream.tick()
    }

    override fun request(): Request = error("unused")
    override fun queueSize() = 0L
    override fun send(text: String) = sent.add(JSONObject(text))
    override fun send(bytes: ByteString) = error("unused")
    override fun cancel() {}
    override fun close(code: Int, reason: String?) = true
  }

  @Test fun onlyMatchingRepliesClearAProbeAndTheDeadlineDependsOnTheRoute() {
    val link = Socket("link")
    val direct = Socket("direct")
    for (socket in listOf(link, direct)) {
      socket.tick(4)
      assertFalse(socket.sent.any { it.optString("_tag") == "ServerProbe" })
      socket.tick(5)
      assertEquals("1", socket.sent.last().text("probeId"))
      for (second in 10L..20L step 5) {
        socket.stream.onMessage(socket, json("type" to "shell_events").toString())
        socket.stream.onMessage(socket, json("type" to "probe_ack", "probeId" to "wrong").toString())
        socket.tick(second)
      }
      socket.tick(23)
    }
    assertTrue(direct.stopped)
    assertFalse(link.stopped)
    link.tick(30)
    link.stream.onMessage(link, json("_tag" to "ServerProbeAck", "probeId" to "1").toString())
    link.tick(35)
    assertEquals("2", link.sent.last().text("probeId"))
    for (second in 40L..60L step 5) link.tick(second)
    assertFalse(link.stopped)
    link.tick(65)
    assertTrue(link.stopped)
  }

  @Test fun suspensionReprobesAndAnOldAcknowledgementCannotMaskTheNewDeadline() {
    val direct = Socket("direct")
    direct.tick(5)
    direct.tick(45)
    assertFalse(direct.stopped)
    assertEquals(2, direct.sent.count { it.optString("_tag") == "ServerProbe" })
    direct.stream.onMessage(direct, json("_tag" to "ServerProbeAck", "probeId" to "1").toString())
    for (second in 50L..65L step 5) direct.tick(second)
    assertTrue(direct.stopped)
  }

  @Test fun handoffProbesImmediatelyAndDoesNotDuplicateAnOutstandingProbe() {
    val link = Socket("link")
    link.tick(1)
    link.stream.tick(checkRoute = true)
    link.stream.tick(checkRoute = true)
    assertEquals(1, link.sent.count { it.optString("_tag") == "ServerProbe" })
    link.stream.onMessage(link, json("type" to "probe_ack", "id" to "1").toString())
    link.tick(2)
    link.stream.onMessage(link, json("type" to "shell_events").toString())
    link.tick(6)
    assertEquals(1, link.sent.count { it.optString("_tag") == "ServerProbe" })
    link.tick(7)
    assertEquals("2", link.sent.last().text("probeId"))
  }

  @Test fun onlyNegotiatedWorkspaceActivityIsDelivered() {
    for (watch in listOf(true, null, false, "true", 1)) {
      val socket = Socket("link", watch)
      val activity = json("type" to "workspace_activity", "id" to 21, "state" to "ready")
      socket.stream.onMessage(socket, activity.toString())
      assertEquals(if (watch == true) 1 else 0, socket.frames.size)
    }
  }

  @Test fun watchReplacesOnlyTheCurrentSessionSubscription() {
    val socket = Socket("link")
    val params = json("watchId" to 31, "workdir" to "C:/Repo", "paths" to JSONArray(listOf("sub")))
    socket.stream.watch(params)
    val watch = socket.sent.last()
    assertEquals("workspace_watch", watch.text("type"))
    assertEquals(31, watch.getInt("id"))
    assertEquals("sub", watch.getJSONArray("paths").getString(0))
    assertEquals("C:/Repo", watch.text("workdir"))
    socket.stream.watch(json("watchId" to 0))
    assertEquals("workspace_unwatch", socket.sent.last().text("type"))
    assertEquals("UPGRADE", assertThrows(Failure::class.java) { Socket("direct", null).stream.watch(params) }.code)
    assertEquals("INVALID", assertThrows(Failure::class.java) { socket.stream.watch(json("watchId" to -1)) }.code)
    socket.current = false
    assertEquals("STALE", assertThrows(Failure::class.java) { socket.stream.watch(params) }.code)
    socket.stream.onMessage(socket, json("type" to "workspace_activity", "id" to 31, "state" to "changed").toString())
    assertTrue(socket.frames.isEmpty())
    assertEquals("workspace_unwatch", socket.sent.last().text("type"))
  }

  @Test fun obsoleteConnectionsDoNotAccumulateRenewals() {
    val timer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    val socket = Socket("link")
    val expires = System.currentTimeMillis() + 3_600_000L
    try {
      socket.stream.scheduleRenewal(timer, expires) {}
      assertEquals(1, timer.queue.size)
      socket.stream.stop(notify = false)
      assertTrue(timer.queue.isEmpty())
      // An in-flight renewal may return after the user switched devices.
      socket.stream.scheduleRenewal(timer, expires) {}
      assertTrue(timer.queue.isEmpty())
    } finally {
      timer.shutdownNow()
    }
  }

  @Test fun es256SignatureAndCanonicalHtu() {
    val record = ProofKey.create()
    val key = ProofKey(record)
    val url = endpoint("https://host.example/t/a", "/api/v1/shell?resumeFrom=1")
    val jwt = key.proof(url, "GET", "fixture").split('.')
    val payload = JSONObject(jwt[1].decodeBase64()!!.utf8())
    assertEquals("https://host.example/t/a/api/v1/shell", payload.getString("htu"))
    assertEquals("fixture".sha256(), payload.getString("ath"))
    assertEquals("GET", payload.getString("htm"))
    val header = JSONObject(jwt[0].decodeBase64()!!.utf8())
    assertEquals("ES256", header.getString("alg"))
    assertFalse(header.getJSONObject("jwk").has("d"))
    val params = AlgorithmParameters.getInstance("EC")
    params.init(ECGenParameterSpec("secp256r1"))
    val jwk = record.getJSONObject("public")
    fun integer(name: String) = BigInteger(1, jwk.text(name).decodeBase64()!!.toByteArray())
    val spec = ECPublicKeySpec(ECPoint(integer("x"), integer("y")), params.getParameterSpec(ECParameterSpec::class.java))
    val publicKey = KeyFactory.getInstance("EC").generatePublic(spec)
    val validator = Signature.getInstance("SHA256withECDSAinP1363Format")
    validator.initVerify(publicKey)
    validator.update((jwt[0] + "." + jwt[1]).toByteArray())
    assertTrue(validator.verify(jwt[2].decodeBase64()!!.toByteArray()))
    assertNotEquals(jwt, key.proof(url, "GET", "fixture").split('.'))
    assertEquals(key.verificationCode, ProofKey(JSONObject(record.toString())).verificationCode)
  }

  @Test fun hostKeyPinsAreIndependentFromPairingKeysAndSurviveColdStart() {
    val vault = json("hosts" to JSONObject())
    val link = vault.newHost("link", "https://link.example/t/A", "A", "same")
    val direct = vault.newHost("direct", "https://host.example", "A", "same")
    val other = vault.newHost("direct", "https://host.example/base", "B", "same")
    val a = "p256:" + "first host".sha256()
    val b = "p256:" + "second host".sha256()
    assertFalse(link.publicHost().has("hostKeyId"))
    vault.bindIdentity(link, a)
    assertEquals("MISMATCH", assertThrows(Failure::class.java) { vault.bindIdentity(direct, b) }.code)
    assertFalse(direct.publicHost().has("hostKeyId"))
    vault.bindIdentity(direct, a)
    vault.bindIdentity(other, b)
    val cold = JSONObject(vault.toString())
    val restored = cold.host(direct.text("id"))
    assertEquals(a, restored.publicHost().text("hostKeyId"))
    assertNotEquals(link.publicHost().text("subjectId"), restored.publicHost().text("subjectId"))
    assertEquals("MISMATCH", assertThrows(Failure::class.java) { cold.bindIdentity(restored, b) }.code)
    assertEquals(a, restored.publicHost().text("hostKeyId"))
    assertFalse(restored.publicHost().has("verificationCode"))
  }

  @Test fun onlyCanonicalHostPublicKeysCanBecomePins() {
    val key = PushCrypto.credentials().text("p256dh")
    assertEquals("p256:" + key.sha256(), hostKeyId(key))
    for (invalid in listOf(key + "=", "B" + "A".repeat(86), (byteArrayOf(4) + ByteArray(64)).url64())) {
      assertEquals("MISMATCH", assertThrows(Failure::class.java) { hostKeyId(invalid) }.code)
    }
  }

  @Test fun definitiveRunConflictsAreNeverConfusedWithPendingCommands() {
    for (error in listOf("Run already finished", "This request is no longer pending", "Request expired")) {
      assertTrue(staleRun(409, error))
    }
    assertTrue(staleRun(400, "The requested automation run is no longer active"))
    assertFalse(staleRun(409, "Command pending"))
    assertFalse(staleRun(500, "Request expired"))
  }

  @Test fun authorizationNeverAppearsInCatalog() {
    val vault = json("hosts" to JSONObject())
    val direct = vault.newHost("direct", "https://host.example", "A", "same")
    direct.put("grant", json("access" to "credential"))
    val linked = vault.newHost("link", "https://link.example/t/B", "B", "same")
    vault.put("link", json("relay" to "https://link.example", "email" to "user@example.test", "refresh" to "fixture"))
    val catalog = vault.catalog()
    val rendered = catalog.toString()
    for (field in listOf("credential", "proof", "private", "fixture", "grant", "refresh", "access")) {
      assertFalse(rendered.contains(field))
    }
    assertNotEquals(direct.text("id"), linked.text("id"))
    assertEquals(2, catalog.getJSONArray("hosts").length())
  }

  @Test fun noCredentialsRedirectsOrPathTraversal() {
    listOf("http://host", "https://user@host", "https://host?pair=test", "https://host#pair=test",
      "https://host/a/../target", "https://host/%2e%2e/target", "https://host/\\other", "file:///text"
    ).forEach { value -> assertThrows(Failure::class.java) { secureBase(value) } }
    assertEquals("https://host.example:8443/relay", secureBase("https://host.example:8443/relay/"))
    assertThrows(Failure::class.java) { linkRoute("https://relay", "../other") }
    with(Wire().client) {
      assertFalse(followRedirects)
      assertFalse(followSslRedirects)
      assertFalse(retryOnConnectionFailure)
      assertNull(cache)
    }
  }

  @Test fun onlyAnAuthenticatedLinkRefreshCarriesAllowlistedHostHealth() {
    val base = "https://relay.example"
    val vault = json("hosts" to JSONObject())
    val link = vault.newHost("link", "$base/t/a", "a", "PC")
    vault.newHost("direct", "https://desktop.example", "a", "PC")
    val row = json("environmentId" to "a", "label" to "PC", "status" to "offline",
      "offlineReason" to "tunnel_released", "endpointFailure" to "tunnel_down",
      "endpoint" to json("httpBaseUrl" to "$base/t/a", "wsBaseUrl" to "wss://relay.example/t/a"))
    fun refresh(): JSONObject {
      val data = validateDiscovery(json("environments" to JSONArray().put(row)), base)
      val hosts = vault.catalog(data).getJSONArray("hosts").objects()
      assertFalse(hosts.single { !it.isLink() }.has("relayStatus"))
      return hosts.single { it.isLink() }.also { assertEquals(link.text("id"), it.text("id")) }
    }
    val offline = refresh()
    assertEquals("offline", offline.text("relayStatus"))
    assertEquals("tunnel_released", offline.text("offlineReason"))
    assertEquals("tunnel_down", offline.text("endpointFailure"))
    row.put("status", "online")
    val online = refresh()
    assertEquals("online", online.text("relayStatus"))
    assertFalse(online.has("offlineReason") || online.has("endpointFailure"))
    row.put("status", "offline").put("offlineReason", "untrusted message").put("endpointFailure", "untrusted status")
    assertFalse(refresh().toString().contains("untrusted"))
    assertFalse(vault.toString().contains("relayStatus"))
    assertFalse(vault.catalog().toString().contains("relayStatus"))
  }

  @Test fun qrChannelsDoNotFallbackToLinkLeafPinsOrLeakIntoLearnedRoutes() {
    val pin = "a1".repeat(32)
    val base = "https://k" + pin.take(40) + ".kivio.invalid:4946"
    val fingerprint = "sha256:" + "b2".repeat(32)
    val peer = LanPeer.read(json("pin" to pin, "address" to "192.168.2.4:4946",
      "environmentId" to "env-a"), base)
    val wire = Wire()
    try {
      assertEquals("LAN_IDENTITY", assertThrows(Failure::class.java) { wire.webSocketFactory(base) }.code)
      wire.bindLan(peer) {}
      val qrClient = wire.webSocketFactory(base)
      assertNotSame(wire.client, qrClient)
      assertEquals("LAN_IDENTITY", assertThrows(Failure::class.java) {
        wire.webSocketFactory(base, fingerprint)
      }.code)
      val learnedBase = "https://192.168.2.4:4946"
      val pinnedClient = wire.webSocketFactory(learnedBase, fingerprint)
      assertNotSame(qrClient, pinnedClient)
      assertNotSame(wire.client, pinnedClient)
      val descriptor = json("directEndpoints" to JSONArray()
        .put(json("kind" to "lan", "httpBaseUrl" to base))
        .put(json("kind" to "lan", "httpBaseUrl" to learnedBase, "tlsFingerprint" to fingerprint)))
      assertEquals(listOf(LearnedDirect(learnedBase, fingerprint)), learnedDirectBases(descriptor, "https://relay.example"))
      wire.discardIdleConnections()
      assertSame(qrClient, wire.webSocketFactory(base))
      wire.dropLan(base)
      assertThrows(Failure::class.java) { wire.webSocketFactory(base) }
      assertSame(pinnedClient, wire.webSocketFactory(learnedBase, fingerprint))
    } finally {
      wire.close()
    }
  }

  @Test fun discoveryMustBeCompleteUniqueAndOnOriginalRelay() {
    val base = "https://relay.example/prefix"
    val rowA = json("environmentId" to "a", "label" to "A", "status" to "online",
      "endpoint" to json("httpBaseUrl" to "$base/t/a/", "wsBaseUrl" to "wss://relay.example/prefix/t/a/"))
    val rowB = json("environmentId" to "b", "label" to "B", "status" to "offline",
      "endpoint" to json("httpBaseUrl" to "$base/t/b/", "wsBaseUrl" to "wss://relay.example/prefix/t/b/"))
    val good = json("environments" to JSONArray().put(rowA).put(rowB))
    assertEquals(setOf("a", "b"), validateDiscovery(good, base).keys)
    for (flag in listOf("partial", "hasMore", "nextCursor")) {
      assertThrows(Failure::class.java) { validateDiscovery(JSONObject(good.toString()).put(flag, true), base) }
    }
    // Fail-closed atomic directory validation: any duplicate, wrong-relay, malformed status,
    // or descriptor mismatch rejects the entire snapshot so existing hosts are never silently purged.
    val badRelay = json("environmentId" to "bad-relay", "label" to "Bad", "status" to "online",
      "endpoint" to json("httpBaseUrl" to "https://other.example/t/bad-relay/", "wsBaseUrl" to "wss://other.example/t/bad-relay/"))
    val badStatus = json("environmentId" to "bad-status", "label" to "Bad2", "status" to "weird",
      "endpoint" to json("httpBaseUrl" to "$base/t/bad-status/", "wsBaseUrl" to "wss://relay.example/prefix/t/bad-status/"))
    val badDesc = json("environmentId" to "bad-desc", "label" to "Bad3", "status" to "offline",
      "endpoint" to json("httpBaseUrl" to "$base/t/bad-desc/", "wsBaseUrl" to "wss://relay.example/prefix/t/bad-desc/"),
      "descriptor" to json("environmentId" to "other-env"))
    for (bad in listOf(
      json("environments" to JSONArray().put(rowA).put(JSONObject(rowA.toString()))),
      json("environments" to JSONArray().put(rowA).put(badRelay)),
      json("environments" to JSONArray().put(rowA).put(badStatus)),
      json("environments" to JSONArray().put(rowA).put(badDesc)),
      json("environments" to JSONArray().put(rowA).put("not-an-object"))
    )) {
      assertEquals("MISMATCH", assertThrows(Failure::class.java) { validateDiscovery(bad, base) }.code)
    }
  }

  @Test fun publicHostExposesLearnedFlagSharedProofPresenceUserIdAndIgnoredCount() {
    val vault = json("hosts" to JSONObject())
    val link = vault.newHost("link", "https://link.example/t/env-1", "env-1", "Mac")
      .put("presence", "online")
    val learned = vault.newHost("direct", "https://mac.tail.ts.net", "env-1", "Mac", link.getJSONObject("proof"))
      .put("learned", true)
      .put("presence", "online")
    val manual = vault.newHost("direct", "https://home.example", "env-2", "Home")
    vault.put("link", json("user" to "usr-42", "relay" to "https://link.example", "email" to "a@example.test",
      "ignored" to json("env-hidden" to true)))

    val pubLink = link.publicHost()
    val pubLearned = learned.publicHost()
    val pubManual = manual.publicHost()
    assertEquals(pubLink.text("subjectId"), pubLearned.text("subjectId"))
    assertFalse(pubLink.optBoolean("learned"))
    assertTrue(pubLearned.optBoolean("learned"))
    assertFalse(pubManual.optBoolean("learned"))
    assertEquals("online", pubLink.text("presence"))
    assertEquals("online", pubLearned.text("presence"))
    assertFalse(pubManual.has("presence"))
    val catalog = vault.catalog()
    assertEquals(1, catalog.getInt("ignoredCount"))
    assertEquals("usr-42", catalog.getJSONObject("account").text("userId"))
  }

  @Test fun sharedCloudSiblingGrantPropagatesAndExpiresOnlyMatchingAccess() {
    val vault = json("hosts" to JSONObject())
    val link = vault.newHost("link", "https://link.example/t/env-1", "env-1", "Mac")
    val learned = vault.newHost("direct", "https://mac.tail.ts.net", "env-1", "Mac", link.getJSONObject("proof"))
      .put("learned", true)
    val otherEnv = vault.newHost("link", "https://link.example/t/env-2", "env-2", "Linux")
    val manualSameEnv = vault.newHost("direct", "https://manual.example", "env-1", "Mac Manual")

    // Link and learned siblings share the exact same cloud lock key; manual/other envs stay distinct.
    assertEquals(vault.cloudLockKey(link.text("id")), vault.cloudLockKey(learned.text("id")))
    assertNotEquals(vault.cloudLockKey(link.text("id")), vault.cloudLockKey(otherEnv.text("id")))
    assertNotEquals(vault.cloudLockKey(link.text("id")), vault.cloudLockKey(manualSameEnv.text("id")))

    val g1 = json("access" to "tok-1", "expires" to System.currentTimeMillis() + 600_000L,
      "sessionId" to "sess-1", "scopes" to JSONArray(listOf("environment:full")))
    vault.propagateCloudGrant(link.text("id"), link.key().thumbprint, g1)
    assertEquals("tok-1", link.getJSONObject("grant").text("access"))
    assertEquals("tok-1", learned.getJSONObject("grant").text("access"))
    assertFalse(otherEnv.has("grant"))
    assertFalse(manualSameEnv.has("grant"))

    // Rotating on learned propagates to link without sharing mutable JSONObject references.
    val g2 = json("access" to "tok-2", "expires" to System.currentTimeMillis() + 900_000L,
      "sessionId" to "sess-1", "scopes" to JSONArray(listOf("environment:full")))
    vault.propagateCloudGrant(learned.text("id"), learned.key().thumbprint, g2)
    assertEquals("tok-2", link.getJSONObject("grant").text("access"))
    assertEquals("tok-2", learned.getJSONObject("grant").text("access"))

    // A stale 401 for tok-1 MUST NOT expire tok-2 on either route.
    vault.expireMatchingGrant(link.text("id"), "tok-1")
    assertTrue(link.getJSONObject("grant").getLong("expires") > 0L)
    assertTrue(learned.getJSONObject("grant").getLong("expires") > 0L)

    // A 401 matching tok-2 expires both siblings together.
    vault.expireMatchingGrant(learned.text("id"), "tok-2")
    assertEquals(0L, link.getJSONObject("grant").getLong("expires"))
    assertEquals(0L, learned.getJSONObject("grant").getLong("expires"))
  }

  @Test fun rfc8291AppendixADecryptsAndRejectsCorruption() {
    val params = AlgorithmParameters.getInstance("EC")
    params.init(ECGenParameterSpec("secp256r1"))
    // Public test vector from RFC 8291 Appendix A.
    val scalar = BigInteger(1, "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94".decodeBase64()!!.toByteArray())
    val privateKey = KeyFactory.getInstance("EC").generatePrivate(
      ECPrivateKeySpec(scalar, params.getParameterSpec(ECParameterSpec::class.java)))
    val keys = json(
      "private" to privateKey.encoded.url64(), "auth" to "BTBZMqHH6r4Tts7J_aSIgg",
      "p256dh" to "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4"
    )
    val encrypted = ("DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml" +
      "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8").decodeBase64()!!.toByteArray() +
      ("8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEs" +
      "bI_0LpXMuGvnzQ").decodeBase64()!!.toByteArray()
    assertEquals("V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24", PushCrypto.open(encrypted, keys).url64())
    assertThrows(Exception::class.java) { PushCrypto.open(encrypted, PushCrypto.credentials()) }
    encrypted[100] = (encrypted[100].toInt() xor 1).toByte()
    assertThrows(Exception::class.java) { PushCrypto.open(encrypted, keys) }
  }

  @Test fun notificationReferencesAreOpaqueDeduplicatedAndHostBound() {
    val host = json("environmentId" to "A", "push" to json("references" to JSONObject(), "completed" to false))
    val event = json("environmentId" to "B", "kind" to "question", "id" to id())
    assertNull(pushLocator(event, host))
    event.put("environmentId", "A").put("kind", "completed")
    assertNull(pushLocator(event, host))
    event.put("kind", "question")
    val reference = pushLocator(event, host)
    assertNotNull(reference)
    assertNotEquals(reference, event.text("id"))
    assertNull(pushLocator(event, host))
    event.put("id", id()).put("kind", "run_command")
    assertNull(pushLocator(event, host))
  }

  @Test fun shellChunksReassembleInOrderOrForceRecovery() {
    val parts = Parts()
    fun fragment(index: Int, data: String) = json("type" to "shell_chunk", "chunkId" to "A",
      "total" to 2, "index" to index, "data" to data).toString()
    assertNull(parts.decode(fragment(0, "{\"type\":\"shell_")))
    assertEquals("shell_snapshot", parts.decode(fragment(1, "snapshot\"}"))?.text("type"))
    assertThrows(Failure::class.java) { parts.decode(fragment(1, "invalid")) }
  }

  @Test fun networkProxyParsesAddressesAndMatchesBypassRules() {
    val parsed = parseProxyAddress("socks5://alice:p%40ss+1@192.168.1.5:1080/")
    assertNotNull(parsed)
    assertEquals("socks5", parsed!!.scheme)
    assertEquals("192.168.1.5", parsed.host)
    assertEquals(1080, parsed.port)
    assertEquals("alice", parsed.username)
    assertEquals("p@ss+1", parsed.password)

    assertEquals(443, parseProxyAddress("https://proxy.example.com")?.port)
    assertEquals("fd00::1", parseProxyAddress("socks5h://[fd00::1]:1081")?.host)
    assertNull(parseProxyAddress("http://127.0.0.1:99999"))
    assertNull(parseProxyAddress("ftp://127.0.0.1:21"))
    assertNull(parseProxyAddress("http://127.0.0.1:7890/path"))

    assertTrue(shouldBypassProxy("localhost", ""))
    assertTrue(shouldBypassProxy("127.0.0.1", ""))
    assertTrue(shouldBypassProxy("::1", ""))
    assertTrue(shouldBypassProxy("api.corp.local", "*.corp.local, 192.168.0.0/16"))
    assertFalse(shouldBypassProxy("corp.local", "*.corp.local"))
    assertTrue(shouldBypassProxy("192.168.12.34", "*.corp.local, 192.168.0.0/16"))
    assertFalse(shouldBypassProxy("10.0.0.1", "192.168.0.0/16"))
    assertTrue(shouldBypassProxy("fd12::1", "fd00::/8"))
    assertFalse(shouldBypassProxy("link.kivio-desktop.xyz", "*.corp.local, 192.168.0.0/16"))

    val wire = Wire()
    wire.configureProxy(NetworkProxyConfig("custom", "http://127.0.0.1:7890", "*.corp.local"))
    assertEquals("custom", wire.currentProxy().mode)
    assertEquals("http://127.0.0.1:7890", wire.currentProxy().url)
    wire.close()

    assertEquals(canonicalProxyHost("[fd00::1]"), canonicalProxyHost("FD00:0000:0000:0000:0000:0000:0000:0001"))
  }

  @Test fun socks5ProxyAuthenticatesCredentialsOverLoopbackSocket() {
    val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
    val receivedUser = java.util.concurrent.atomic.AtomicReference("")
    val receivedPass = java.util.concurrent.atomic.AtomicReference("")
    val worker = Thread {
      try {
        server.accept().use { client ->
          val input = client.getInputStream()
          val output = client.getOutputStream()
          val ver = input.read()
          val nMethods = input.read()
          if (ver == 5 && nMethods > 0) {
            input.readNBytes(nMethods)
            // Select RFC 1929 username/password auth (0x02)
            output.write(byteArrayOf(5, 2))
            output.flush()
            val subVer = input.read()
            if (subVer == 1) {
              val uLen = input.read()
              val user = String(input.readNBytes(uLen), Charsets.UTF_8)
              val pLen = input.read()
              val pass = String(input.readNBytes(pLen), Charsets.UTF_8)
              receivedUser.set(user)
              receivedPass.set(pass)
              output.write(byteArrayOf(1, 0))
              output.flush()
              // Read CONNECT header and reply success so Socket.connect finishes cleanly
              val header = input.readNBytes(4)
              if (header.size == 4) {
                when (header[3].toInt()) {
                  1 -> input.readNBytes(4 + 2)
                  3 -> {
                    val dLen = input.read()
                    input.readNBytes(dLen + 2)
                  }
                  4 -> input.readNBytes(16 + 2)
                }
                output.write(byteArrayOf(5, 0, 0, 1, 127, 0, 0, 1, 0, 80))
                output.flush()
              }
            }
          }
        }
      } catch (_: Exception) {}
    }
    worker.start()
    val wire = Wire(NetworkProxyConfig("custom", "socks5://kivio_user:s3cr%2Bet@127.0.0.1:${server.localPort}", ""))
    try {
      java.net.Socket(java.net.Proxy(java.net.Proxy.Type.SOCKS, java.net.InetSocketAddress.createUnresolved("127.0.0.1", server.localPort))).use { sock ->
        sock.connect(java.net.InetSocketAddress.createUnresolved("example.com", 443), 3000)
      }
      worker.join(2000)
      assertEquals("kivio_user", receivedUser.get())
      assertEquals("s3cr+et", receivedPass.get())
    } finally {
      wire.close()
      runCatching { server.close() }
    }
  }

  @Test fun retryAfterSecondsParsesAndClampsValidValues() {
    assertEquals(12, parseRetryAfterSeconds("12"))
    assertEquals(45, parseRetryAfterSeconds("  45 "))
    assertEquals(300, parseRetryAfterSeconds("999"))
    assertNull(parseRetryAfterSeconds("0"))
    assertNull(parseRetryAfterSeconds("-1"))
    assertNull(parseRetryAfterSeconds("abc"))
    assertNull(parseRetryAfterSeconds(null))
    val failure = Failure("RATE_LIMITED", 429, 18)
    assertEquals(18, failure.retryAfter)
  }

  @Test fun learnedDirectBasesAcceptsOnlyVerifiedNonLoopbackHttpsEndpoints() {
    val relay = "https://link.kivio-desktop.xyz"
    val validFp = "sha256:" + "ab".repeat(32)
    val descriptor = json(
      "directEndpoints" to JSONArray()
        .put(json("httpBaseUrl" to "http://192.168.1.10:3773", "wsBaseUrl" to "ws://192.168.1.10:3773"))
        .put(json("httpBaseUrl" to "https://127.0.0.1:3773", "wsBaseUrl" to "wss://127.0.0.1:3773"))
        .put(json("httpBaseUrl" to "$relay/t/env-1", "wsBaseUrl" to "wss://link.kivio-desktop.xyz/t/env-1"))
        .put(json("httpBaseUrl" to "https://mac.tail123.ts.net/", "wsBaseUrl" to "wss://evil.example/"))
        .put(json("httpBaseUrl" to "https://192.168.1.99:3774", "wsBaseUrl" to "wss://192.168.1.99:3774", "kind" to "lan", "tlsFingerprint" to "sha256:bad"))
        .put(json("httpBaseUrl" to "https://mac.tail123.ts.net/", "wsBaseUrl" to "wss://mac.tail123.ts.net/"))
        .put(json("httpBaseUrl" to "https://mac.tail123.ts.net"))
        .put(json("httpBaseUrl" to "https://home.kivio.example:8443/"))
        .put(json("httpBaseUrl" to "https://192.168.1.50:3774/", "wsBaseUrl" to "wss://192.168.1.50:3774/", "kind" to "lan", "tlsFingerprint" to "SHA256:" + "AB".repeat(32)))
        .put(json("httpBaseUrl" to "https://third.kivio.example"))
    )
    assertEquals(
      listOf(
        LearnedDirect("https://mac.tail123.ts.net", null),
        LearnedDirect("https://192.168.1.50:3774", validFp)
      ),
      learnedDirectBases(descriptor, relay)
    )
  }

  @Test fun pinnedTlsMatchesExpectedFingerprintAndFailsClosedOnMismatch() {
    val validHex = "a1b2c3d4".repeat(8)
    assertEquals("sha256:$validHex", normalizeTlsFingerprint("  SHA256:${validHex.uppercase()} "))
    assertEquals(32, decodeTlsFingerprintBytes("sha256:$validHex").size)
    for (bad in listOf("", "md5:$validHex", "sha256:1234", "sha256:${"g".repeat(64)}")) {
      assertEquals("INVALID", assertThrows(Failure::class.java) { normalizeTlsFingerprint(bad) }.code)
    }

    // Generate an ephemeral self-signed EC P-256 certificate via JDK keytool (CN only, no 127.0.0.1 SAN)
    val tmpDir = java.nio.file.Files.createTempDirectory("kivio-tls-test").toFile()
    val ksFile = java.io.File(tmpDir, "server.p12")
    val pass = "testpass".toCharArray()
    val keytool = java.io.File(System.getProperty("java.home"), "bin/keytool" +
      if (System.getProperty("os.name").orEmpty().lowercase().contains("win")) ".exe" else "")
    val proc = ProcessBuilder(
      keytool.absolutePath, "-genkeypair", "-alias", "server",
      "-keyalg", "EC", "-groupname", "secp256r1", "-sigalg", "SHA256withECDSA",
      "-validity", "1", "-dname", "CN=kivio-test-lan",
      "-storetype", "PKCS12", "-keystore", ksFile.absolutePath,
      "-storepass", String(pass), "-keypass", String(pass)
    ).redirectErrorStream(true).start()
    val keytoolOut = proc.inputStream.bufferedReader().readText()
    assertEquals("keytool failed: $keytoolOut", 0, proc.waitFor())

    val ks = java.security.KeyStore.getInstance("PKCS12").apply {
      ksFile.inputStream().use { load(it, pass) }
    }
    val cert = ks.getCertificate("server")
    val sha = java.security.MessageDigest.getInstance("SHA-256").digest(cert.encoded)
    val expectedFp = "sha256:" + sha.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    val wrongFp = "sha256:" + "00".repeat(32)

    val kmf = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply {
      init(ks, pass)
    }
    val sslContext = javax.net.ssl.SSLContext.getInstance("TLS").apply {
      init(kmf.keyManagers, null, java.security.SecureRandom())
    }
    val server = sslContext.serverSocketFactory.createServerSocket(0, 8, java.net.InetAddress.getLoopbackAddress()) as javax.net.ssl.SSLServerSocket
    val running = java.util.concurrent.atomic.AtomicBoolean(true)
    val body = json(
      "environmentId" to "env-lan",
      "label" to "LAN Mac",
      "protocolVersion" to 1,
      "serverVersion" to "4.0",
      "platform" to json("os" to "darwin", "arch" to "arm64"),
      "capabilities" to json()
    ).toString()
    val worker = Thread {
      while (running.get()) {
        try {
          val sock = server.accept() as javax.net.ssl.SSLSocket
          Thread {
            sock.use { s ->
              runCatching {
                s.soTimeout = 3000
                s.startHandshake()
                val reader = s.inputStream.bufferedReader()
                while (true) {
                  val line = reader.readLine() ?: break
                  if (line.isEmpty()) break
                }
                val bytes = body.toByteArray(Charsets.UTF_8)
                val response = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                s.outputStream.write(response.toByteArray(Charsets.UTF_8))
                s.outputStream.write(bytes)
                s.outputStream.flush()
              }
            }
          }.start()
        } catch (_: Exception) {
          break
        }
      }
    }
    worker.isDaemon = true
    worker.start()

    val wire = Wire(NetworkProxyConfig("none", "", ""))
    val base = "https://127.0.0.1:${server.localPort}"
    try {
      // 1. Matching SHA-256 fingerprint succeeds even over IP literal without SAN
      val probed = wire.probe(base, expected = "env-lan", tlsFingerprint = expectedFp)
      assertEquals("env-lan", probed.text("environmentId"))
      assertEquals("LAN Mac", probed.text("label"))

      // 2. Mismatched SHA-256 fingerprint MUST fail closed with SSLException
      assertThrows(javax.net.ssl.SSLException::class.java) {
        wire.probe(base, expected = "env-lan", tlsFingerprint = wrongFp)
      }

      // 3. Unpinned request to self-signed server MUST still fail strict system CA verification
      assertThrows(javax.net.ssl.SSLException::class.java) {
        wire.probe(base, expected = "env-lan", tlsFingerprint = null)
      }
    } finally {
      running.set(false)
      wire.close()
      runCatching { server.close() }
      tmpDir.deleteRecursively()
    }
  }

  @Test fun accountsSseBackgroundPauseEmitsDisconnectedAndForegroundResumeReArms() {
    val saved = json(
      "hosts" to JSONObject(),
      "link" to json(
        "id" to "acct-1",
        "user" to "u1",
        "email" to "alice@example.test",
        "relay" to "https://127.0.0.1:1",
        "access" to "tok-1",
        "ignored" to JSONObject()
      )
    )
    val store = object : AuthorizationStore {
      override fun vault(): JSONObject = JSONObject(saved.toString())
      override fun <T> update(block: (JSONObject) -> T): T = block(saved)
    }
    val events = java.util.concurrent.CopyOnWriteArrayList<Map<String, Any>>()
    val wire = Wire(NetworkProxyConfig("none", "", ""))
    val accounts = Accounts(store, wire, {}, {}, onLinkEvent = { events.add(it) })
    try {
      // Starting in foreground activates SSE
      accounts.setLinkEventsActive(true)
      // Entering background pauses SSE without clearing linkEventsDesired and emits disconnected
      accounts.setAppForeground(false)
      assertTrue(
        "Expected disconnected event on background pause, got $events",
        events.any { it["type"] == "disconnected" && it["connected"] == false }
      )
      events.clear()
      // Returning to foreground re-arms SSE because linkEventsDesired remained true
      accounts.setAppForeground(true)
      // Stopping on background again emits disconnected -> proving foreground resumed SSE
      accounts.setAppForeground(false)
      assertTrue(
        "Expected foreground resume to restart SSE before second pause, got $events",
        events.any { it["type"] == "disconnected" && it["connected"] == false }
      )
    } finally {
      accounts.stopLinkEvents(clearDesire = true)
      wire.close()
    }
  }

  @Test fun optPlatformHandlesPartialMetadataWithoutThrowing() {
    val valid = json("platform" to json("os" to "darwin", "arch" to "arm64", "machine" to "Mac"))
    val parsed = optPlatform(valid)
    assertNotNull(parsed)
    assertEquals("darwin", parsed!!.text("os"))
    assertEquals("arm64", parsed.text("arch"))
    assertEquals("Mac", parsed.text("machine"))

    val noMachine = optPlatform(json("platform" to json("os" to "linux", "arch" to "x64")))
    assertNotNull(noMachine)
    assertEquals("linux", noMachine!!.text("os"))
    assertFalse(noMachine.has("machine"))

    for (partial in listOf(
      json(),
      json("platform" to json()),
      json("platform" to json("os" to "darwin")),
      json("platform" to json("arch" to "arm64")),
      json("platform" to json("os" to " ", "arch" to "arm64")),
      json("platform" to "not-an-object")
    )) {
      assertNull(optPlatform(partial))
    }
  }

  @Test fun activeStreamPinsOpenedSessionIdAndScopesAgainstSiblingGrantPropagation() {
    val socket = object : WebSocket {
      var stopped = false
      val stream = Stream("learned", "g1", { true }, { _, _ -> stopped = true }, { _, _, _ -> })
      override fun request(): Request = error("unused")
      override fun queueSize() = 0L
      override fun send(text: String) = true
      override fun send(bytes: ByteString) = error("unused")
      override fun cancel() {}
      override fun close(code: Int, reason: String?) = true
    }
    val host = json("hosts" to JSONObject()).newHost("direct", "https://mac.tail.ts.net", "env", "Mac")
    val initialGrant = json("sessionId" to "sess-1", "scopes" to JSONArray(listOf("environment:full")))
    host.put("grant", initialGrant)
    socket.stream.open(WebSocket.Factory { _, listener ->
      listener.onMessage(socket, json("type" to "hello", "sessionId" to "sess-1", "environmentId" to "env", "protocolVersion" to 1).toString())
      socket
    }, host, "ticket")
    assertEquals("sess-1", socket.stream.openedSessionId)
    assertEquals(JSONArray(listOf("environment:full")).toString(), socket.stream.openedScopes)

    // Matching grant passes
    ensureStreamMatchesGrant(socket.stream, initialGrant)
    assertFalse(socket.stopped)

    // Sibling propagated a different sessionId -> stops active stream and throws STALE
    val rotatedSession = json("sessionId" to "sess-2", "scopes" to JSONArray(listOf("environment:full")))
    assertEquals("STALE", assertThrows(Failure::class.java) {
      ensureStreamMatchesGrant(socket.stream, rotatedSession)
    }.code)
    assertTrue(socket.stopped)

    // Scope change also triggers STALE
    val socket2 = object : WebSocket {
      var stopped = false
      val stream = Stream("learned", "g2", { true }, { _, _ -> stopped = true }, { _, _, _ -> })
      override fun request(): Request = error("unused")
      override fun queueSize() = 0L
      override fun send(text: String) = true
      override fun send(bytes: ByteString) = error("unused")
      override fun cancel() {}
      override fun close(code: Int, reason: String?) = true
    }
    socket2.stream.open(WebSocket.Factory { _, listener ->
      listener.onMessage(socket2, json("type" to "hello", "sessionId" to "sess-1", "environmentId" to "env", "protocolVersion" to 1).toString())
      socket2
    }, host, "ticket")
    val reducedScope = json("sessionId" to "sess-1", "scopes" to JSONArray(listOf("access:read")))
    assertEquals("STALE", assertThrows(Failure::class.java) {
      ensureStreamMatchesGrant(socket2.stream, reducedScope)
    }.code)
    assertTrue(socket2.stopped)
  }
}
