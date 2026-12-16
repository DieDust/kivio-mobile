import Foundation

// Keep the same grant while replacing the connection, then deliver the old RPC's 401.
private final class DelayedError: Wire, @unchecked Sendable {
  weak var hub: Hub?
  override func request(
    _ base: String, _ path: String, body: Row? = nil, key: Proof? = nil, token: String? = nil,
    link: Bool = false, binary: Bool = false, timeout: Double = 30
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
  }
}
