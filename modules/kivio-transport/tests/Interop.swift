import Foundation
import Security

// Process-local test CA. Never installed into the system keychain or included in the app.
final class TestWire: Wire, @unchecked Sendable {
  private let lock = NSLock()
  private var rotations = 0
  var renewals: Int { lock.withLock { rotations } }
  override func issue(_ host: Row, _ credential: String, renew: Bool = false) async throws -> Row {
    if renew {
      lock.withLock { rotations += 1 }
      try await Task.sleep(nanoseconds: 75_000_000)
    }
    return try await super.issue(host, credential, renew: renew)
  }
  let certificate: SecCertificate
  init(pem: String) throws {
    let data = try String(contentsOfFile: pem, encoding: .utf8)
    let lines = data.split(separator: "\n").filter { !$0.hasPrefix("--") }.joined()
    guard let der = Data(base64Encoded: lines),
      let certificate = SecCertificateCreateWithData(nil, der as CFData)
    else { throw Fault("CERT") }
    self.certificate = certificate
    super.init()
  }
  func urlSession(
    _ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
  ) {
    var issue: CFError?
    guard challenge.protectionSpace.host == "127.0.0.1",
      let trust = challenge.protectionSpace.serverTrust,
      SecTrustSetAnchorCertificates(trust, [certificate] as CFArray) == errSecSuccess,
      SecTrustSetAnchorCertificatesOnly(trust, true) == errSecSuccess,
      SecTrustEvaluateWithError(trust, &issue)
    else {
      print(
        "TLS check", challenge.protectionSpace.host == "127.0.0.1", issue.map(CFErrorGetCode) ?? 0)
      completionHandler(.cancelAuthenticationChallenge, nil)
      return
    }
    completionHandler(.useCredential, URLCredential(trust: trust))
  }
}

final class Recorder: @unchecked Sendable {
  private let lock = NSLock()
  private var events = [String: Set<String>]()
  func record(_ name: String, _ row: Row) {
    guard name == "frame", let key = row["id"] as? String, let text = row["frame"] as? String,
      let frame = try? object(text), let kind = frame["type"] as? String
    else { return }
    lock.lock()
    events[key, default: []].insert(kind)
    if kind == "workspace_activity", frame["id"] as? Int == 1, let state = frame["state"] as? String {
      events[key, default: []].insert("watch:" + state)
    }
    lock.unlock()
  }
  func has(_ key: String, _ type: String) -> Bool {
    lock.lock()
    defer { lock.unlock() }
    return events[key]?.contains(type) ?? false
  }
}

@main struct Interop {
  static func main() async {
    var stage = "input"
    do {
      guard let line = readLine() else { throw Fault("MISSING") }
      let input = try object(line)
      let relay = try input.text("base")
      let account = try input.row("account")
      let folder = FileManager.default.temporaryDirectory.appendingPathComponent(
        identifier(), isDirectory: true)
      defer { try? FileManager.default.removeItem(at: folder) }
      let files = Vault(directory: folder)
      let wire = try TestWire(pem: CommandLine.arguments[1])
      defer { wire.close() }
      let nonce = input["nonce"] as? String
      let fakeToken = identifier().digest.utf8.map { String(format: "%02x", $0) }.prefix(32)
        .joined()
      let mock = PushHooks(
        permission: {
          PushPermission(
            configured: true, asked: true, permitted: true, bundle: "app.kivio.transport.lab",
            environment: "development")
        }, token: { _ in fakeToken }, clear: { _ in })
      let hub = Hub(files: files, wire: wire, hooks: nonce == nil ? .system : mock)
      let recorded = Recorder()
      await hub.start(recorded.record)
      @discardableResult
      func call(_ action: String, _ args: Row = [:]) async throws -> Any {
        stage = action
        return try await hub.execute(action, args)
      }
      func row(_ action: String, _ args: Row = [:]) async throws -> Row {
        guard let result = try await call(action, args) as? Row else { throw Fault("INVALID_ROW") }
        return result
      }
      let hosts = input["hosts"] as! [Row]
      try await call("write", ["key": "../../auth/authorizations", "value": "fixture"])
      guard try await call("read", ["key": "../../auth/authorizations"]) as? String == "fixture",
        try files.read() == nil
      else { throw Fault("STORAGE") }
      try await call("removeFile", ["key": "../../auth/authorizations"])
      var kept: Row?
      var directKeys = [String: String]()
      var subjects = Set<String>()
      for fixture in hosts {
        let base = try fixture.text("direct")
        let paired = try await row(
          "pair",
          [
            "base": base, "expectedEnvironmentId": fixture.text("environmentId"),
            "code": fixture.text("code"),
          ])
        let attempt: Row = try ["id": paired.text("id"), "generation": identifier()]
        let connected = try await row("connect", attempt)
        directKeys[try fixture.text("environmentId")] = try connected.text("hostKeyId")
        guard try subjects.insert(paired.text("subjectId")).inserted,
          paired["verificationCode"] == nil
        else {
          throw Fault("SUBJECT")
        }
        _ = try await call("checkConnection", attempt)
        _ = try await call("subscribe", attempt)
        let projects =
          try await call(
            "rpc", attempt.merging(["cmd": "chat_get_projects", "args": Row()]) { _, new in new })
          as? Raw
        guard projects?.value.contains("proj_shared") == true else { throw Fault("PROJECT") }
        if kept == nil { kept = attempt } else { _ = try await call("disconnect", attempt) }
      }
      print("PASS Swift private partition, direct DPoP, TLS, WS and project retrieval")
      try await call(
        "login",
        ["base": relay, "email": account.text("email"), "password": account.text("password")])
      let device = try await row("startDeviceAuth", ["base": relay])
      let owner = await hub.account!
      _ = try await wire.json(
        relay, "/oauth/device/approve", ["userCode": device.text("userCode")],
        token: owner.text("access"), link: true)
      try await Task.sleep(nanoseconds: UInt64(device.int("interval") + 1) * 1_000_000_000)
      guard try await call("pollDeviceAuth", ["id": device.text("id")]) as? String == "approved"
      else { throw Fault("OAUTH") }
      let catalog = try await row("refreshLink")
      let remote = (catalog["hosts"] as! [Row]).filter { $0["kind"] as? String == "link" }
      guard remote.count == 2 else { throw Fault("DISCOVERY") }
      for host in remote {
        let env = try host.text("environmentId")
        let fixture = hosts.first { $0["environmentId"] as? String == env }!
        let id = try host.text("id")
        let attempt: Row = ["id": id, "generation": identifier()]
        let descriptor = try await row("connect", attempt)
        guard try descriptor.text("hostKeyId") == directKeys[env],
          try subjects.insert(host.text("subjectId")).inserted
        else { throw Fault("HOST_KEY") }
        print("PASS Swift same Host on direct and Link, independent DPoP subjects")
        try await call("checkConnection", attempt)
        try await call("subscribe", attempt)
        if nonce != nil {
          guard try descriptor.row("capabilities").flag("apnsPush") else {
            throw Fault("APPLE_CAPS")
          }
          let options: Row = ["id": id, "distributor": "APNs", "zh": true, "completed": true]
          try await call("enablePush", options)
          let firstRoute = try await hub.device(id).row("push").text("route")
          try await call("enablePush", options)
          let renewed = try await hub.device(id).row("push")
          guard try renewed.text("route") == firstRoute, renewed.flag("independent"),
            (86380...86400).contains(try renewed.int("leaseUntil") - now())
          else { throw Fault("LEASE") }
          print("PASS Swift independent 24h APNs lease with same-route renewal")
        }
        for _ in 0..<60 {
          if recorded.has(id, "shell_snapshot") { break }
          try await Task.sleep(nanoseconds: 100_000_000)
        }
        guard recorded.has(id, "shell_snapshot") else { throw Fault("SNAPSHOT") }
        func rpc(_ cmd: String, _ args: Row = [:], write: Bool = false) async throws -> String {
          var options = attempt
          options["cmd"] = cmd
          options["args"] = args
          if write { options["commandId"] = identifier() }
          guard let result = try await call("rpc", options) as? Raw else { throw Fault("RPC") }
          return result.value
        }
        if ProcessInfo.processInfo.environment["KIVIO_LAB_WATCH"] == "1" {
          guard descriptor.flag("workspaceWatch"),
            let projects = try await object(rpc("chat_get_projects"))["projects"] as? [Row],
            let project = projects.first(where: { $0["id"] as? String == "proj_shared" })
          else { throw Fault("WORKSPACE") }
          let workdir = try project.text("root_path")
          func waitWatch(_ state: String) async throws {
            for _ in 0..<80 {
              if recorded.has(id, "watch:" + state) { return }
              try await Task.sleep(nanoseconds: 100_000_000)
            }
            throw Fault("WATCH_" + state)
          }
          var watch = attempt
          watch["watchId"] = 1
          watch["workdir"] = workdir
          watch["paths"] = ["src"]
          try await call("workspaceWatch", watch)
          try await waitWatch("ready")
          let path = "src/native-watch.txt"
          _ = try await rpc("dock_fs_create", ["workdir": workdir, "path": path, "kind": "file"], write: true)
          try await waitWatch("changed")
          let files = try await object(rpc("dock_fs_list", ["workdir": workdir, "path": "src"]))
          guard let entries = files["entries"] as? [Row], entries.contains(where: { $0["path"] as? String == path })
          else { throw Fault("MISSING_FILE") }
          watch["watchId"] = 0
          try await call("workspaceWatch", watch)
          print("PASS Swift Link watch ready, live file creation, authorized listing and unwatch")
        }
        if ProcessInfo.processInfo.environment["KIVIO_LINK_CATALOG_LAB"] == "1" {
          let snapshot = try await object(rpc("get_model_database"))
          guard try !snapshot.row("database").isEmpty,
            try await rpc("get_model_database", ["knownSnapshotId": snapshot.text("snapshotId")]) == "null"
          else { throw Fault("SNAPSHOT_MISS") }
          print("PASS Swift Link catalog and conditional read")
        }
        var operation = attempt
        operation["cmd"] = "chat_send_message"
        operation["commandId"] = identifier()
        operation["args"] =
          try [
            "conversationId": fixture.text("conversationId"), "content": "LAB_SEND_SWIFT",
            "userMessageId": "msg_" + identifier(), "attachments": [Row](),
          ] as Row
        _ = try await call("rpc", operation)
        _ = try await call("rpc", operation)
        guard recorded.has(id, "chat_protocol") else { throw Fault("CHAT") }
        if let nonce {
          stage = "appleDelivery"
          var payload: Row?
          for _ in 0..<55 {
            let received = try await wire.json(
              "https://127.0.0.1:18458", "/receive", token: nonce, link: true)
            payload = received["message"] as? Row
            if payload != nil { break }
            try await Task.sleep(nanoseconds: 250_000_000)
          }
          guard let payload else { throw Fault("DELIVERY") }
          let route = try payload.text("route")
          let notice = try payload.text("notice")
          let replacementToken = identifier().digest.utf8.map { String(format: "%02x", $0) }.prefix(
            32
          ).joined()
          await hub.rotateApple(replacementToken)
          guard try await hub.device(id).row("push").text("route") != route else {
            throw Fault("ROTATION")
          }
          let original = try await hub.device(id)
          let deadline = try original.row("push").int("leaseUntil")
          try await hub.update { hosts, _ in
            var grant = try original.row("grant")
            grant["expires"] = now() - 3700
            hosts[id]?["grant"] = grant
          }
          let state = try await row("pushState")
          guard try state.row("leaseUntil").int(id) == deadline * 1000,
            try state.row("hosts").text(id) == "enabled"
          else { throw Fault("LEASE_CONTROL") }
          await hub.acceptTap(route: route, notice: notice)
          await hub.acceptTap(route: route, notice: notice)
          try await hub.update { hosts, _ in
            var push = try hosts[id]!.row("push")
            push["leaseUntil"] = now() - 1
            hosts[id]?["push"] = push
          }
          await hub.acceptTap(route: route, notice: identifier())
          let expired = try await row("pushState")
          guard try expired.row("hosts").text(id) == "unavailable" else { throw Fault("EXPIRED") }
          try await hub.update { hosts, _ in
            var push = try hosts[id]!.row("push")
            push["leaseUntil"] = deadline
            hosts[id]?["push"] = push
            hosts[id]?["grant"] = original["grant"]
          }
          let cold = Hub(files: files, wire: wire, hooks: mock)
          guard let queue = try await cold.execute("pendingPush", [:]) as? [String],
            queue.count == 1,
            let ref = queue[0].split(separator: "/").last
          else { throw Fault("PENDING") }
          let resolved = try await row("resolvePush", ["ref": String(ref)])
          guard try resolved.text("hostId") == id, try resolved.text("notificationId") == notice
          else { throw Fault("OWNER") }
          guard try await call("disablePush", ["id": id]) as? Bool == true else {
            throw Fault("DISABLE")
          }
          await hub.acceptTap(route: route, notice: identifier())
          guard let afterRemoval = try await call("pendingPush") as? [String], afterRemoval.isEmpty
          else { throw Fault("REMOVED") }
          // Reconnect and ensure a removed mapping cannot be recreated without a new opt-in.
          try await call("disconnect", attempt)
          let replacement: Row = ["id": id, "generation": identifier()]
          _ = try await call("connect", replacement)
          guard try await row("pushState").row("hosts").text(id) == "off" else {
            throw Fault("REBOUND")
          }
          // Simulate a Host that advertises the relay but has no independent lease capability.
          try await hub.update { hosts, _ in hosts[id]?.removeValue(forKey: "pushLeaseLimit") }
          try await call(
            "enablePush", ["id": id, "distributor": "APNs", "zh": true, "completed": false])
          let legacy = try await hub.device(id)
          let short = try legacy.row("push")
          guard !short.flag("independent"),
            try short.int("leaseUntil") <= legacy.row("grant").int("expires"),
            try short.int("leaseUntil") <= now() + 3600,
            try await call("disablePush", ["id": id]) as? Bool == true
          else { throw Fault("LEGACY") }
          print(
            "PASS Swift control expiry, duplicate tap, rotated route, lease expiry, revocation, reconnect and short legacy lease"
          )
        }
      }
      try await call("logout")
      if let kept {
        let id = try kept.text("id")
        if input.flag("longIdle") {
          stage = "idle"
          try await Task.sleep(nanoseconds: 46_000_000_000)
        }
        let args = kept.merging(["cmd": "chat_get_projects", "args": Row()]) { _, new in new }
        _ = try await call("rpc", args)
        let original = try await hub.device(id)
        try await hub.update { devices, _ in
          var grant = try original.row("grant")
          grant["expires"] = 0
          devices[id]?["grant"] = grant
        }
        async let one = hub.execute("rpc", args)
        async let two = hub.execute("rpc", args)
        _ = try await (one, two)
        let rotated = try await hub.device(id)
        guard wire.renewals == 1,
          try rotated.row("grant").text("access") != original.row("grant").text("access"),
          try rotated.row("grant").text("sessionId") == original.row("grant").text("sessionId")
        else { throw Fault("RENEWAL") }
        print("PASS Swift concurrent reads share a single signed renewal on the original session")
        if let nonce {
          stage = "restart"
          _ = try await wire.json("https://127.0.0.1:18458", "/restart", token: nonce, link: true)
          guard recorded.has(id, "disconnected") else { throw Fault("NO_DISCONNECT") }
          let replacement: Row = ["id": id, "generation": identifier()]
          try await call("connect", replacement)
          do {
            _ = try await call("rpc", args)
            throw Fault("OLD_GENERATION")
          } catch let failure as Fault where failure.code == "STALE" {}
          try await call("subscribe", replacement)
          _ = try await call(
            "rpc",
            replacement.merging(["cmd": "chat_get_projects", "args": Row()]) { _, new in new })
          print("PASS Swift direct host restart, generation fence and resubscription")
        }
      }
      let restored = Hub(files: files, wire: wire)
      let after = try await restored.execute("catalog", [:]) as! Row
      guard after["account"] is NSNull, (after["hosts"] as? [Row])?.count == 2 else {
        throw Fault("LOGOUT")
      }
      guard let retained = after["hosts"] as? [Row],
        Set(retained.compactMap { $0["hostKeyId"] as? String }) == Set(directKeys.values),
        Set(directKeys.values).count == 2 else { throw Fault("PINS") }
      do {
        try bindIdentity(await restored.devices, retained[0].text("environmentId"), retained[1].text("hostKeyId"))
        throw Fault("PIN_REPLACED")
      } catch let issue as Fault where issue.code == "MISMATCH" {}
      print("PASS Swift cold-start Host pins reject same-environment key changes")
      print(
        "PASS Swift device authorization, dual Link hosts, WS chat, idempotency, isolation and cold reload"
      )
      await hub.stop()
    } catch {
      let fault = error as? Fault
      print(
        "FAIL", stage, fault?.code ?? String(describing: type(of: error)),
        fault?.status ?? (error as NSError).code)
      exit(1)
    }
  }
}
