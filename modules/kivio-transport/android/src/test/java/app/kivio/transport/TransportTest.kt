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

  @Test fun discoveryMustBeCompleteUniqueAndOnOriginalRelay() {
    val base = "https://relay.example/prefix"
    val row = json("environmentId" to "a", "label" to "A", "status" to "online",
      "endpoint" to json("httpBaseUrl" to "$base/t/a/", "wsBaseUrl" to "wss://relay.example/prefix/t/a/"))
    val good = json("environments" to JSONArray().put(row))
    assertEquals(setOf("a"), validateDiscovery(good, base).keys)
    for (flag in listOf("partial", "hasMore", "nextCursor")) {
      assertThrows(Failure::class.java) { validateDiscovery(JSONObject(good.toString()).put(flag, true), base) }
    }
    assertThrows(Failure::class.java) { validateDiscovery(json("environments" to JSONArray().put(row).put(row)), base) }
    row.getJSONObject("endpoint").put("httpBaseUrl", "https://other.example/t/a/")
    assertThrows(Failure::class.java) { validateDiscovery(good, base) }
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
    val descriptor = json(
      "directEndpoints" to JSONArray()
        .put(json("httpBaseUrl" to "http://192.168.1.10:3773", "wsBaseUrl" to "ws://192.168.1.10:3773"))
        .put(json("httpBaseUrl" to "https://127.0.0.1:3773", "wsBaseUrl" to "wss://127.0.0.1:3773"))
        .put(json("httpBaseUrl" to "$relay/t/env-1", "wsBaseUrl" to "wss://link.kivio-desktop.xyz/t/env-1"))
        .put(json("httpBaseUrl" to "https://mac.tail123.ts.net/", "wsBaseUrl" to "wss://evil.example/"))
        .put(json("httpBaseUrl" to "https://mac.tail123.ts.net/", "wsBaseUrl" to "wss://mac.tail123.ts.net/"))
        .put(json("httpBaseUrl" to "https://mac.tail123.ts.net"))
        .put(json("httpBaseUrl" to "https://home.kivio.example:8443/"))
        .put(json("httpBaseUrl" to "https://third.kivio.example"))
    )
    assertEquals(
      listOf("https://mac.tail123.ts.net", "https://home.kivio.example:8443"),
      learnedDirectBases(descriptor, relay)
    )
  }
}
