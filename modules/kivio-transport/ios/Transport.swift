import Foundation

typealias Directory = [String: Row]

// Invoke inside Hub.update to serialize first pins across concurrent routes.
func bindIdentity(_ hosts: Directory, _ env: String, _ pin: String?) throws {
  for host in hosts.values where host["environmentId"] as? String == env {
    if let known = host["hostKeyId"] as? String, known != pin { throw Fault("MISMATCH") }
  }
}

actor Hub {
  static let shared = Hub()
  let hooks: PushHooks
  let files: Vault
  let wire: Wire
  var loaded = false
  var account: Row?
  var devices: Directory = [:]
  var pending: Row?
  var authEpoch = identifier()
  var refreshing: (tag: String, accountId: String, task: Task<Row, Error>)?
  var rotations: [String: (tag: String, hostId: String, task: Task<Row, Error>)] = [:]
  var sessions: [String: Stream] = [:]
  var discoveryTask: (tag: String, accountId: String, resetIgnored: Bool, task: Task<Row, Error>)?
  var linkEventsDesired = false
  var appInForeground = true
  var sseActive = false
  var sseGeneration = 0
  var sseAttempt = 0
  var sseTask: Task<Void, Never>?
  var sseUnsupportedAccountId: String?
  var emit: ((String, Row) -> Void)?

  init(files: Vault = Vault(), wire: Wire = Wire(), hooks: PushHooks = .system) {
    self.hooks = hooks
    self.files = files
    self.wire = wire
  }

  func start(_ emitter: @escaping (String, Row) -> Void) { emit = emitter }
  func stop() {
    emit = nil
    stopLinkEvents(clearDesire: true)
    for session in sessions.values { session.cancel() }
    sessions.removeAll()
    wire.close()
  }

  func load() throws {
    if loaded { return }
    if let saved = try files.read() {
      let value = try object(saved)
      guard try value.int("schema") == 1, let hosts = value["hosts"] as? Directory else {
        throw Fault("STORAGE")
      }
      devices = hosts
      account = value["link"] as? Row
    }
    if let proxyRaw = try? files.readAuthFile("network-proxy"),
      let proxyObj = try? object(proxyRaw),
      let proxyCfg = try? NetworkProxyConfig.from(proxyObj)
    {
      try? wire.configureProxy(proxyCfg)
    }
    loaded = true
  }

  func update(_ edit: (inout Directory, inout Row?) throws -> Void) throws {
    var next = devices
    var link = account
    try edit(&next, &link)
    var record: Row = ["schema": 1, "hosts": next]
    record["link"] = link
    try files.write(raw(record))
    devices = next
    account = link
  }

  func device(_ id: String) throws -> Row {
    guard let host = devices[id] else { throw Fault("STALE") }
    return host
  }

  func create(kind: String, base: String, env: String, label: String, proof: String? = nil) throws -> Row {
    try [
      "id": identifier(), "kind": kind, "base": base, "environmentId": env, "label": label,
      "proof": proof ?? Proof().stored,
    ]
  }

  func exposed(_ host: Row) throws -> Row {
    var result: Row = [:]
    for key in ["id", "environmentId", "label", "kind", "base", "hostKeyId"] {
      result[key] = host[key]
    }
    if let platform = optPlatform(host) { result["platform"] = platform }
    if host.flag("learned") { result["learned"] = true }
    if let fp = host["tlsFingerprint"] as? String, !fp.isEmpty {
      result["tlsFingerprint"] = fp
    }
    if let presence = host["presence"] as? String, ["online", "offline"].contains(presence) {
      result["presence"] = presence
    }
    result["subjectId"] = try Proof(stored: host.text("proof")).thumbprint
    return result
  }

  func catalog(discovery: [String: Row] = [:]) throws -> Row {
    // Link directory health is transient and never belongs to a direct connection.
    let hosts = try devices.values.map { host -> Row in
      var result = try exposed(host)
      guard host["kind"] as? String == "link",
        let row = discovery[try host.text("environmentId")] else { return result }
      let status = try row.text("status")
      result["relayStatus"] = status
      if status == "offline" {
        if let reason = row["offlineReason"] as? String,
          ["tunnel_released", "health_timeout", "health_failed", "health_invalid_proof"].contains(reason) {
          result["offlineReason"] = reason
        }
        if let failure = row["endpointFailure"] as? String,
          ["tunnel_down", "timeout", "tunnel_protocol_error", "health_check_rejected",
           "invalid_health_response", "invalid_health_proof"].contains(failure) {
          result["endpointFailure"] = failure
        }
      }
      return result
    }
    var data: Row = [
      "account": NSNull(),
      "hosts": hosts,
      "ignoredCount": (account?["ignored"] as? [String])?.count ?? 0,
    ]
    if let account {
      var info: Row = try ["email": account.text("email"), "relay": account.text("relay")]
      if let userId = account["user"] as? String,
        !userId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
      {
        info["userId"] = userId
      }
      data["account"] = info
    }
    return data
  }

  func pair(_ params: Row) async throws -> Row {
    let origin = try secureBase(params.text("base"))
    let env = try params.text("expectedEnvironmentId")
    let code = try params.text("code").trimmingCharacters(in: .whitespacesAndNewlines)
    let tlsFingerprint = try optTlsFingerprint(params)
    guard code.range(of: "^[A-Za-z0-9_-]{16}([A-Za-z0-9_-]{8})?$", options: .regularExpression) != nil
    else { throw Fault("PAIRING") }
    let descriptor = try await wire.probe(origin, expected: env, tlsFingerprint: tlsFingerprint)
    var entry = try create(kind: "direct", base: origin, env: env, label: descriptor.text("label"))
    if let tlsFingerprint { entry["tlsFingerprint"] = tlsFingerprint }
    entry["platform"] = descriptor["platform"]
    entry["grant"] = try await wire.issue(entry, code)
    let pin = try await wire.hostKey(entry)
    entry["hostKeyId"] = pin
    let previous = devices.filter {
      $0.value["kind"] as? String == "direct" && $0.value["environmentId"] as? String == env
        && $0.value["base"] as? String == origin
    }
    try update { hosts, _ in
      try bindIdentity(hosts, env, pin)
      for id in previous.keys { hosts.removeValue(forKey: id) }
      hosts[try entry.text("id")] = entry
    }
    for id in previous.keys { close(id) }
    return try exposed(entry)
  }

  @discardableResult
  func forget(_ id: String, ignoreEnvironment: Bool = false) throws -> [Row] {
    let host = try device(id)
    let owner = account
    close(id)
    var siblingGone: Directory = [:]
    var removed = [host]
    try update { hosts, link in
      if isCloudManaged(host) {
        let env = try host.text("environmentId")
        if ignoreEnvironment {
          var ignored = link?["ignored"] as? [String] ?? []
          if !ignored.contains(env) { ignored.append(env) }
          link?["ignored"] = ignored
        }
        for (oid, other) in hosts where oid != id && isCloudManaged(other) && other["environmentId"] as? String == env {
          siblingGone[oid] = other
          removed.append(other)
          hosts.removeValue(forKey: oid)
        }
      }
      hosts.removeValue(forKey: id)
    }
    for (oid, other) in siblingGone {
      close(oid)
      retirePush(other, owner)
    }
    retirePush(host, owner)
    return removed
  }

  func remove(_ id: String, revoke: Bool) async throws -> Bool {
    let removed = try forget(id, ignoreEnvironment: true)
    if !revoke { return false }
    var confirmedAccess = Set<String>()
    var ok = false
    for record in removed {
      guard let grant = record["grant"] as? Row,
        let access = try? grant.text("access"),
        !confirmedAccess.contains(access)
      else { continue }
      let result = try? await wire.json(
        record.text("base"), "/api/v1/auth/logout", [:],
        key: Proof(stored: record.text("proof")), token: access,
        tlsFingerprint: optTlsFingerprint(record))
      if result?.flag("ok") == true {
        confirmedAccess.insert(access)
        ok = true
      }
    }
    return ok
  }

  func response(_ action: String, input: String) async -> String {
    do {
      let result = try await execute(action, object(input))
      if let content = result as? Raw { return try raw(["raw": content.value]) }
      return try raw(["value": result])
    } catch {
      let reason: Fault
      if let failure = error as? Fault {
        reason = failure
      } else if let network = error as? URLError {
        if network.code == .userAuthenticationRequired {
          reason = Fault("PROXY_AUTH", 407)
        } else {
          reason = Fault((-1206 ... -1200).contains(network.errorCode) ? "HTTPS" : "NETWORK")
        }
      } else {
        reason = Fault("INVALID")
      }
      var payload: Row = ["error": reason.code, "status": reason.status]
      if let retryAfter = reason.retryAfter, retryAfter > 0 {
        payload["retryAfter"] = retryAfter
      }
      return (try? raw(payload))
        ?? "{\"error\":\"INVALID\"}"
    }
  }

  func execute(_ action: String, _ p: Row) async throws -> Any {
    func base() throws -> String { try secureBase(p.text("base")) }
    let id = p["id"] as? String ?? ""
    let generation = p["generation"] as? String ?? ""
    switch action {
    case "read": return try files.read(p.text("key")) as Any? ?? NSNull()
    case "write":
      guard let value = p["value"] as? String else { throw Fault("INVALID") }
      try files.write(value, key: p.text("key"))
      return NSNull()
    case "removeFile":
      try files.write(nil, key: p.text("key"))
      return NSNull()
    default: try load()
    }
    switch action {
    case "catalog": return try catalog()
    case "networkProxyGet": return wire.currentProxy().row
    case "networkProxySet":
      let next = try NetworkProxyConfig.from(p)
      try files.writeAuthFile("network-proxy", value: try raw(next.row))
      try wire.configureProxy(next)
      for active in Array(sessions.values) { ended(active, revoked: false) }
      restartLinkEventsIfActive()
      return next.row
    case "networkProxyTest":
      let candidate = try NetworkProxyConfig.from(p)
      let probeSuffix = (p["targetKind"] as? String) == "direct" ? "/api/v1/descriptor" : "/api/v1/status"
      let target: String
      if let explicit = p["target"] as? String, !explicit.isEmpty {
        target = try secureBase(explicit) + probeSuffix
      } else if let relay = account?["relay"] as? String, let clean = try? secureBase(relay) {
        target = clean + "/api/v1/status"
      } else {
        target = "https://link.kivio-desktop.xyz/api/v1/status"
      }
      let latencyMs = try await wire.testProxy(
        candidate, target: target, tlsFingerprint: try optTlsFingerprint(p))
      return ["latencyMs": latencyMs]
    case "fetchPreview":
      return try await wire.fetchPreview(
        base(), p.text("path"), tlsFingerprint: try optTlsFingerprint(p))
    case "setLinkEventsActive":
      setLinkEventsActive(p.flag("active"))
    case "verificationCode": return try Proof(stored: device(id).text("proof")).verification
    case "probe", "pair":
      // Android's QR-only public-key route cannot be treated as ordinary HTTPS.
      guard p["lan"] == nil, URLComponents(string: try base())?.host?.lowercased().hasSuffix(".kivio.invalid") != true
      else { throw Fault("LAN_IDENTITY") }
      if action == "pair" { return try await pair(p) }
      return try await wire.probe(base(), tlsFingerprint: try optTlsFingerprint(p))
    case "remove": return try await remove(id, revoke: p.flag("revoke"))
    case "linkStatus": return try await status(base())
    case "startDeviceAuth": return try await begin(base())
    case "pollDeviceAuth": return try await poll(id)
    case "cancelDeviceAuth":
      if pending?["id"] as? String == id { resetAuth() }
    case "login": try await login(base(), p)
    case "logout": try logout()
    case "refreshLink": return try await discover(resetIgnored: p.flag("resetIgnored"))
    case "connect": return try await connect(id, generation)
    case "disconnect":
      if sessions[id]?.generation == generation { close(id) }
    case "ack", "subscribe", "workspaceWatch", "reportView", "checkConnection", "shell", "rpc":
      guard let stream = sessions[id], stream.generation == generation, stream.ready else {
        throw Fault("STALE")
      }
      return try await perform(action, p, stream)
    default: return try await pushAction(action, p)
    }
    return NSNull()
  }
}
