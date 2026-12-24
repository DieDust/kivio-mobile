import Foundation

// Keep the same grant while replacing the connection, then deliver the old RPC's 401.
private final class DelayedError: Wire, @unchecked Sendable {
  weak var hub: Hub?
  override func request(
    _ base: String, _ path: String, body: Row? = nil, key: Proof? = nil, token: String? = nil,
    link: Bool = false, binary: Bool = false, timeout: Double = 30,
    tlsFingerprint: String? = nil
  ) async throws -> Raw {
    await hub?.replaceConnection()
    throw Fault("SESSION", 401)
  }
}

private extension Hub {
  func replaceConnection() {
    close("host")
    sessions["host"] = Stream("host", "new")
  }

  func verifyStaleResponse() async throws {
    let expires = now() + 3600
    let grant: Row = ["expires": expires, "access": "test"]
    devices["host"] = try [
      "base": "https://example.invalid", "proof": Proof().stored, "grant": grant,
    ]
    let old = Stream("host", "old")
    sessions["host"] = old
    old.socket = URLSession.shared.webSocketTask(with: URL(string: "wss://example.invalid")!)
    old.ready = true
    do {
      _ = try await perform("shell", [:], old)
      throw Fault("EXPECTED_FAILURE")
    } catch let fault as Fault where fault.code == "STALE" {}
    guard sessions["host"]?.generation == "new",
      try device("host").row("grant").int("expires") == expires
    else { throw Fault("INVALIDATED_CURRENT_GRANT") }
  }
}

// Mock Wire for testing Hub.discover() single-flight, shared proof/grant, reactive 401 refresh, and sibling revoke.
private final class DiscoveryWire: Wire, @unchecked Sendable {
  var payload: Row = [:]
  var calls = 0
  var connectCalls = 0
  var tokenCalls = 0
  var refreshCalls = 0
  var logoutTokens = [String]()
  var failFirstDiscoveryWithLogin = false
  var failTokenOnBase: String?
  var nextSessionId = "sess-shared"
  var delayNs: UInt64 = 0
  override func request(
    _ base: String, _ path: String, body: Row? = nil, key: Proof? = nil, token: String? = nil,
    link: Bool = false, binary: Bool = false, timeout: Double = 30,
    tlsFingerprint: String? = nil
  ) async throws -> Raw {
    if delayNs > 0 { try await Task.sleep(nanoseconds: delayNs) }
    if path == "/api/v1/environments" {
      calls += 1
      if failFirstDiscoveryWithLogin {
        failFirstDiscoveryWithLogin = false
        throw Fault("LOGIN", 401)
      }
      return try Raw(value: raw(payload))
    }
    if path == "/oauth/token", body?["grant_type"] as? String == "refresh_token" {
      refreshCalls += 1
      return try Raw(
        value: raw([
          "access_token": "tok-refreshed-\(refreshCalls)",
          "refresh_token": "ref-\(refreshCalls + 1)",
          "expires_in": 3600,
        ]))
    }
    if path.hasPrefix("/api/v1/environments/"), path.hasSuffix("/connect") {
      connectCalls += 1
      let env = String(
        path.dropFirst("/api/v1/environments/".count).dropLast("/connect".count))
      return try Raw(
        value: raw([
          "environmentId": env,
          "credential": "cred-\(connectCalls)",
          "endpoint": [
            "httpBaseUrl": "\(base)/t/\(env)",
            "wsBaseUrl": "wss://\(base.dropFirst(8))/t/\(env)",
          ],
        ]))
    }
    if path == "/oauth/token" {
      if let blocked = failTokenOnBase, base == blocked {
        throw Fault("NETWORK")
      }
      tokenCalls += 1
      return try Raw(
        value: raw([
          "token_type": "DPoP",
          "access_token": "host-tok-\(tokenCalls)",
          "expires_in": 3600,
          "sessionId": nextSessionId,
          "scope": "environment:full",
        ]))
    }
    if path == "/api/v1/auth/logout" {
      if let token { logoutTokens.append(token) }
      return try Raw(value: raw(["ok": true]))
    }
    throw Fault("INVALID")
  }
}

private final class CapturedRoutes: @unchecked Sendable {
  var routes = Set<String>()
}

private extension Hub {
  func seedLinkAccount(relay: String = "https://relay.example", withRefresh: Bool = false) throws {
    try update { _, link in
      var account: Row = [
        "id": "acct-1",
        "user": "user-1",
        "email": "alice@example.test",
        "relay": relay,
        "access": "tok-1",
        "ignored": [String](),
      ]
      if withRefresh {
        account["refresh"] = "ref-1"
        account["expires"] = now() + 3600
      }
      link = account
    }
  }

  func seedStream(_ id: String, _ generation: String) -> Stream {
    let stream = Stream(id, generation)
    sessions[id] = stream
    return stream
  }

  func seedPushOnHost(_ id: String, route: String) throws {
    try update { hosts, _ in
      hosts[id]?["push"] = ["route": route, "status": "enabled"] as Row
    }
  }

  func clearGrantOnHost(_ id: String) throws {
    try update { hosts, _ in
      hosts[id]?.removeValue(forKey: "grant")
    }
  }

  func grantAccessFor(_ id: String) -> String? {
    (devices[id]?["grant"] as? Row)?["access"] as? String
  }
}

@main struct StreamTest {
  static func main() async throws {
    let direct = Stream("id", "direct")
    direct.started([:], link: false, at: 0)
    precondition(direct.tick(at: 4) == .idle)
    precondition(direct.tick(at: 5) == .probe("1"))
    precondition(direct.tick(at: 45) == .probe("2"), "Reprobe after suspension")
    direct.received(["_tag": "ServerProbeAck", "probeId": "1"], at: 46)
    for second in stride(from: 50.0, through: 60.0, by: 5) {
      direct.received(["type": "shell_events"], at: second)
      precondition(direct.tick(at: second) == .idle)
    }
    precondition(direct.tick(at: 63) == .timeout)
    let link = Stream("host", "new")
    link.started(["workspaceWatch": true], link: true, at: 0)
    precondition(link.tick(at: 1, checkRoute: true) == .probe("1"))
    precondition(link.tick(at: 2, checkRoute: true) == .idle)
    for second in stride(from: 5.0, through: 25.0, by: 5) {
      precondition(link.tick(at: second) == .idle)
    }
    link.received(["type": "probe_ack", "id": "1"], at: 26)
    precondition(link.tick(at: 30) == .idle)
    precondition(link.tick(at: 31) == .probe("2"))
    for second in stride(from: 36.0, through: 56.0, by: 5) {
      precondition(link.tick(at: second) == .idle)
    }
    precondition(link.tick(at: 61) == .timeout)
    print("PASS Swift handoff, suspension, numbered heartbeat, direct and Link deadlines")

    let params: Row = ["watchId": 3, "workdir": "C:/Repo", "paths": ["src"]]
    let watch = try link.watch(params)
    let unwatch = try link.watch(["watchId": 0])
    guard try watch.text("type") == "workspace_watch", try watch.int("id") == 3,
      try watch.text("workdir") == "C:/Repo", watch["paths"] as? [String] == ["src"],
      try unwatch.text("type") == "workspace_unwatch"
    else { throw Fault("WATCH") }
    guard (try? link.watch(["watchId": -1])) == nil else { throw Fault("BAD_ID") }
    for value: Any in [NSNull(), false, "true", 1] {
      let old = Stream("host", "old")
      old.started(["workspaceWatch": value], link: false)
      guard !old.workspaceWatch, (try? old.watch(params)) == nil else { throw Fault("LEGACY") }
    }
    print("PASS Swift workspace watch, cancellation and older hosts")

    let root = FileManager.default.temporaryDirectory.appendingPathComponent(identifier())
    defer { try? FileManager.default.removeItem(at: root) }
    let wire = DelayedError()
    let hub = Hub(files: Vault(directory: root), wire: wire)
    wire.hub = hub
    try await hub.verifyStaleResponse()
    print("PASS Swift late 401 cannot expire the replacement connection")

    let parsed = ParsedProxy.parse("socks5://alice:p%40ss@192.168.1.5:1080/")
    precondition(parsed?.scheme == "socks5" && parsed?.host == "192.168.1.5" && parsed?.port == 1080)
    precondition(parsed?.username == "alice" && parsed?.password == "p@ss")
    precondition(ParsedProxy.parse("https://proxy.example.com")?.port == 443)
    precondition(ParsedProxy.parse("socks5h://[fd00::1]:1081")?.host == "fd00::1")
    precondition(ParsedProxy.parse("http://127.0.0.1:99999") == nil)
    precondition(ParsedProxy.parse("ftp://127.0.0.1:21") == nil)
    precondition(ParsedProxy.parse("http://127.0.0.1:7890/path") == nil)

    precondition(shouldBypassProxy("localhost", bypass: ""))
    precondition(shouldBypassProxy("127.0.0.1", bypass: ""))
    precondition(shouldBypassProxy("::1", bypass: ""))
    precondition(shouldBypassProxy("api.corp.local", bypass: "*.corp.local, 192.168.0.0/16"))
    precondition(!shouldBypassProxy("corp.local", bypass: "*.corp.local"))
    precondition(shouldBypassProxy("192.168.12.34", bypass: "*.corp.local, 192.168.0.0/16"))
    precondition(!shouldBypassProxy("10.0.0.1", bypass: "192.168.0.0/16"))
    precondition(shouldBypassProxy("fd12::1", bypass: "fd00::/8"))
    precondition(!shouldBypassProxy("link.kivio-desktop.xyz", bypass: "*.corp.local, 192.168.0.0/16"))

    let proxyHub = Hub(files: Vault(directory: root))
    let saved = try await proxyHub.execute("networkProxySet", [
      "mode": "custom", "url": "http://127.0.0.1:7890", "bypass": "*.corp.local",
    ]) as? Row
    precondition(saved?["mode"] as? String == "custom" && saved?["url"] as? String == "http://127.0.0.1:7890")
    let reloaded = Hub(files: Vault(directory: root))
    let loaded = try await reloaded.execute("networkProxyGet", [:]) as? Row
    precondition(loaded?["mode"] as? String == "custom" && loaded?["bypass"] as? String == "*.corp.local")
    print("PASS Swift network proxy parsing, bypass CIDR/wildcard matching, and vault persistence")

    precondition(parseRetryAfterSeconds("12") == 12)
    precondition(parseRetryAfterSeconds("  45  ") == 45)
    precondition(parseRetryAfterSeconds("999") == 300)
    precondition(parseRetryAfterSeconds("0") == nil)
    precondition(parseRetryAfterSeconds("-5") == nil)
    precondition(parseRetryAfterSeconds("Wed, 21 Oct 2026 07:28:00 GMT") == nil)
    precondition(parseRetryAfterSeconds(nil) == nil)
    let rateFault = Fault("RATE_LIMITED", 429, retryAfter: 18)
    precondition(rateFault.retryAfter == 18)
    print("PASS Swift Retry-After parsing and Fault propagation")

    // Fail-closed validateDiscovery + top-level completeness check
    let relay = "https://relay.example"
    let healthyRow: Row = [
      "environmentId": "env-a",
      "label": "MacBook",
      "status": "online",
      "endpoint": ["httpBaseUrl": "\(relay)/t/env-a", "wsBaseUrl": "wss://relay.example/t/env-a"],
      "descriptor": [
        "environmentId": "env-a",
        "directEndpoints": [
          ["httpBaseUrl": "https://mac.tail.ts.net", "wsBaseUrl": "wss://mac.tail.ts.net"] as Row
        ],
      ],
    ]
    let badRelayRow: Row = [
      "environmentId": "env-evil",
      "label": "Evil",
      "status": "online",
      "endpoint": ["httpBaseUrl": "https://evil.example/t/env-evil", "wsBaseUrl": "wss://evil.example/t/env-evil"],
    ]
    let badStatusRow: Row = [
      "environmentId": "env-bad",
      "label": "Broken",
      "status": "bogus",
      "endpoint": ["httpBaseUrl": "\(relay)/t/env-bad", "wsBaseUrl": "wss://relay.example/t/env-bad"],
    ]
    let validated = try validateDiscovery(["environments": [healthyRow]], relay: relay)
    precondition(validated.count == 1 && validated[0].0 == "env-a")
    for invalidPayload: Row in [
      ["environments": [healthyRow, healthyRow]],
      ["environments": [healthyRow, badRelayRow]],
      ["environments": [healthyRow, badStatusRow]],
      ["environments": [healthyRow], "partial": true],
      ["environments": [healthyRow], "nextCursor": true],
      ["environments": [healthyRow], "nextCursor": 123],
      ["environments": [healthyRow], "nextCursor": "cursor-2"],
    ] {
      precondition((try? validateDiscovery(invalidPayload, relay: relay)) == nil)
    }
    precondition(optPlatform(["platform": ["os": "darwin", "arch": "arm64", "machine": "Mac"]]) != nil)
    precondition(optPlatform(["platform": ["os": "darwin"]]) == nil)
    precondition(optPlatform(["platform": ["arch": "arm64"]]) == nil)
    precondition(optPlatform(["platform": [:] as Row]) == nil)

    // Hub.discover single-flight coalescing, shared proof/grant, fail-closed preservation, reactive 401 refresh,
    // sibling syncPushNotices, and sibling revoke logout.
    let dRoot = FileManager.default.temporaryDirectory.appendingPathComponent(identifier())
    defer { try? FileManager.default.removeItem(at: dRoot) }
    let dWire = DiscoveryWire()
    dWire.payload = ["environments": [healthyRow]]
    dWire.delayNs = 100_000_000
    let captured = CapturedRoutes()
    let hooks = PushHooks(
      permission: { PushPermission() },
      token: { _ in throw Fault("DENIED") },
      clear: { _ in },
      syncNotices: { routes, _ in captured.routes = routes })
    let dHub = Hub(files: Vault(directory: dRoot), wire: dWire, hooks: hooks)
    try await dHub.seedLinkAccount(relay: relay, withRefresh: true)
    async let d1 = dHub.discover()
    async let d2 = dHub.discover()
    let (cat1, cat2) = try await (d1, d2)
    precondition(dWire.calls == 1, "Concurrent discover() for same account must coalesce")
    let hosts1 = cat1["hosts"] as? [Row] ?? []
    let hosts2 = cat2["hosts"] as? [Row] ?? []
    precondition(hosts1.count == 2 && hosts2.count == 2)
    let linkRow = hosts1.first { $0["kind"] as? String == "link" }!
    let learnedRow = hosts1.first { $0.flag("learned") }!
    let linkId = try linkRow.text("id")
    let learnedId = try learnedRow.text("id")
    let linkSubjectId = try linkRow.text("subjectId")
    let learnedSubjectId = try learnedRow.text("subjectId")
    precondition(linkSubjectId == learnedSubjectId)
    precondition(linkRow["presence"] as? String == "online")
    precondition(learnedRow["presence"] as? String == "online")
    precondition(linkRow["relayStatus"] as? String == "online")
    precondition(learnedRow["relayStatus"] == nil)
    precondition((cat1["account"] as? Row)?["userId"] as? String == "user-1")
    precondition(cat1["ignoredCount"] as? Int == 0)

    // Directory diagnostics belong only to this refresh of the Link route.
    var offlineRow = healthyRow
    offlineRow["status"] = "offline"
    offlineRow["offlineReason"] = "tunnel_released"
    offlineRow["endpointFailure"] = "tunnel_down"
    dWire.payload = ["environments": [offlineRow]]
    let offline = try await dHub.discover()
    let offlineHosts = offline["hosts"] as? [Row] ?? []
    let offlineLink = offlineHosts.first { $0["kind"] as? String == "link" }
    precondition(offlineLink?["relayStatus"] as? String == "offline")
    precondition(offlineLink?["offlineReason"] as? String == "tunnel_released")
    precondition(offlineLink?["endpointFailure"] as? String == "tunnel_down")
    precondition(offlineHosts.first { $0.flag("learned") }?["relayStatus"] == nil)

    // Malformed row rejects snapshot fail-closed and preserves existing stored hosts
    dWire.delayNs = 0
    dWire.payload = ["environments": [healthyRow, badRelayRow]]
    do {
      _ = try await dHub.discover()
      preconditionFailure("Expected fail-closed MISMATCH")
    } catch let fault as Fault where fault.code == "MISMATCH" {}
    let preserved = try await dHub.catalog()
    precondition((preserved["hosts"] as? [Row] ?? []).count == 2)
    precondition((preserved["hosts"] as? [Row] ?? []).allSatisfy { $0["relayStatus"] == nil })

    // Reactive 401 refresh recovers discover() transparently once
    dWire.payload = ["environments": [healthyRow]]
    dWire.failFirstDiscoveryWithLogin = true
    _ = try await dHub.discover()
    precondition(dWire.refreshCalls == 1)

    // Concurrent fresh() across link & learned siblings coalesces under shared rotationKey and shares grant
    dWire.delayNs = 50_000_000
    let linkStream = await dHub.seedStream(linkId, "g-link")
    let learnedStream = await dHub.seedStream(learnedId, "g-learned")
    async let f1 = dHub.fresh(linkStream)
    async let f2 = dHub.fresh(learnedStream)
    _ = try await (f1, f2)
    precondition(dWire.connectCalls == 1 && dWire.tokenCalls == 1, "Siblings must not mint competing grants")
    let sharedToken = await dHub.grantAccessFor(linkId)
    let learnedToken = await dHub.grantAccessFor(learnedId)
    precondition(sharedToken == "host-tok-1" && learnedToken == sharedToken)

    // Forced rotation with staleAccess matching an already-superseded token reuses the fresh sibling grant
    dWire.delayNs = 0
    _ = try await dHub.fresh(learnedStream, force: true, staleAccess: "older-token")
    precondition(dWire.tokenCalls == 1, "Stale forced retry must reuse sibling's fresh grant")

    // Active WebSocket openedSessionId/openedScopes pinning across sibling grant propagation
    learnedStream.openedSessionId = "sess-shared"
    learnedStream.openedScopes = ["environment:full"]
    learnedStream.ready = true
    dWire.nextSessionId = "sess-rotated"
    _ = try await dHub.fresh(linkStream, force: true)
    do {
      _ = try await dHub.fresh(learnedStream)
      preconditionFailure("Expected STALE when sibling propagated a new sessionId")
    } catch let fault as Fault where fault.code == "STALE" {}
    precondition(!learnedStream.ready, "Stale active sibling stream must be ended")

    // Cross-route error bleed guard: learned route NETWORK failure must not abort link route
    let freshLinkStream = await dHub.seedStream(linkId, "g-link-recover")
    let freshLearnedStream = await dHub.seedStream(learnedId, "g-learned-fail")
    try await dHub.clearGrantOnHost(linkId)
    try await dHub.clearGrantOnHost(learnedId)
    dWire.delayNs = 40_000_000
    dWire.failTokenOnBase = "https://mac.tail.ts.net"
    async let failLearned: Row? = try? await dHub.fresh(freshLearnedStream)
    try await Task.sleep(nanoseconds: 10_000_000)
    async let succeedLink = dHub.fresh(freshLinkStream)
    let (learnedRes, linkRes) = (await failLearned, try await succeedLink)
    precondition(learnedRes == nil)
    precondition((linkRes["grant"] as? Row)?["access"] as? String != nil)
    dWire.failTokenOnBase = nil
    dWire.delayNs = 0
    dWire.nextSessionId = "sess-shared"

    // syncPushNotices called on learned route resolves sibling link route's push settings
    try await dHub.seedPushOnHost(linkId, route: "urn:kivio:push:00000000-0000-0000-0000-000000000001")
    _ = try await dHub.execute("syncPushNotices", ["id": learnedId, "unreadNoticeIds": []])
    precondition(captured.routes.contains("urn:kivio:push:00000000-0000-0000-0000-000000000001"))

    // Automatic revocation cleanup (ignoreEnvironment: false) does NOT blacklist environmentId
    _ = try await dHub.forget(linkId, ignoreEnvironment: false)
    let afterRevokeCat = try await dHub.catalog()
    precondition((afterRevokeCat["hosts"] as? [Row] ?? []).isEmpty)
    precondition(afterRevokeCat["ignoredCount"] as? Int == 0)
    let afterRediscover = try await dHub.discover()
    precondition((afterRediscover["hosts"] as? [Row] ?? []).count == 2)

    // Revoking from learned route when learned lacks grant still logs out via sibling link grant
    let rediscoveredHosts = afterRediscover["hosts"] as? [Row] ?? []
    let newLinkId = try rediscoveredHosts.first { $0["kind"] as? String == "link" }!.text("id")
    let newLearnedId = try rediscoveredHosts.first { $0.flag("learned") }!.text("id")
    let newLinkStream = await dHub.seedStream(newLinkId, "g-link-2")
    _ = try await dHub.fresh(newLinkStream)
    try await dHub.clearGrantOnHost(newLearnedId)
    let revokedOk = try await dHub.remove(newLearnedId, revoke: true)
    precondition(revokedOk && dWire.logoutTokens.count == 1)

    let hiddenCat = try await dHub.discover()
    precondition((hiddenCat["hosts"] as? [Row] ?? []).isEmpty)
    precondition(hiddenCat["ignoredCount"] as? Int == 1)
    let restoredCat = try await dHub.discover(resetIgnored: true)
    precondition((restoredCat["hosts"] as? [Row] ?? []).count == 2)
    precondition(restoredCat["ignoredCount"] as? Int == 0)
    print("PASS Swift fail-closed discovery, shared sibling grant, reactive 401 refresh, sibling push/revoke, and ignored recovery")

    // TLS fingerprint normalization, decoding, constant-time equality, and learned LAN HTTPS extraction
    let sampleHex = String(repeating: "aB", count: 32)
    let canonicalFp = try normalizeTlsFingerprint("  SHA256:" + sampleHex + " ")
    precondition(canonicalFp == "sha256:" + sampleHex.lowercased())
    let decodedBytes = try decodeTlsFingerprintBytes(canonicalFp)
    precondition(decodedBytes.count == 32 && decodedBytes[0] == 0xab)
    precondition(constantTimeEqual(decodedBytes, Data(repeating: 0xab, count: 32)))
    precondition(!constantTimeEqual(decodedBytes, Data(repeating: 0xac, count: 32)))
    for badFp in ["", "md5:" + sampleHex, "sha256:short", "sha256:" + String(repeating: "z", count: 64)] {
      precondition((try? normalizeTlsFingerprint(badFp)) == nil)
    }
    let mixedDescriptor: Row = [
      "directEndpoints": [
        ["httpBaseUrl": "https://other.example:8443", "wsBaseUrl": "wss://other.example:8443"] as Row,
        [
          "httpBaseUrl": "https://192.168.1.99:3774",
          "wsBaseUrl": "wss://192.168.1.99:3774",
          "kind": "lan",
          "tlsFingerprint": "sha256:bad",
        ] as Row,
        [
          "httpBaseUrl": "https://192.168.1.50:3774",
          "wsBaseUrl": "wss://192.168.1.50:3774",
          "kind": "lan",
          "tlsFingerprint": "SHA256:" + sampleHex,
        ] as Row,
        [
          "httpBaseUrl": "https://mac.tail.ts.net",
          "wsBaseUrl": "wss://mac.tail.ts.net",
        ] as Row,
      ]
    ]
    let learnedEndpoints = learnedDirectBases(mixedDescriptor, relay: relay)
    precondition(learnedEndpoints.count == 2)
    precondition(learnedEndpoints[0] == LearnedDirect(base: "https://192.168.1.50:3774", tlsFingerprint: canonicalFp))
    precondition(learnedEndpoints[1] == LearnedDirect(base: "https://mac.tail.ts.net", tlsFingerprint: nil))
    print("PASS Swift TLS fingerprint pinning helpers and learned LAN HTTPS extraction")
  }
}
