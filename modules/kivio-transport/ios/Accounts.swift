import Foundation

func isCloudManaged(_ host: Row) -> Bool {
  host["kind"] as? String == "link" || host.flag("learned")
}

struct LearnedDirect: Equatable, Sendable {
  let base: String
  let tlsFingerprint: String?
}

func learnedDirectBases(_ descriptor: Row?, relay: String) -> [LearnedDirect] {
  guard let entries = descriptor?["directEndpoints"] as? [Row] else { return [] }
  var cleanRelay = relay
  while cleanRelay.hasSuffix("/") { cleanRelay.removeLast() }
  var seen = Set<String>()
  var preferred = [LearnedDirect]()
  var fallback = [LearnedDirect]()
  for item in entries {
    guard let rawHttp = (item["httpBaseUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
      !rawHttp.isEmpty,
      let base = try? secureBase(rawHttp),
      let host = URLComponents(string: base)?.host,
      !isLoopbackHost(host),
      !host.lowercased().hasSuffix(".kivio.invalid"),
      base != cleanRelay,
      !base.hasPrefix(cleanRelay + "/")
    else { continue }
    if let rawWs = (item["wsBaseUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
      !rawWs.isEmpty
    {
      let expectedWs = "wss://" + base.dropFirst(8)
      if ![expectedWs, expectedWs + "/"].contains(rawWs) { continue }
    }
    var fp: String? = nil
    if let rawFp = item["tlsFingerprint"], !(rawFp is NSNull) {
      guard let rawFpStr = rawFp as? String else { continue }
      let trimmedFp = rawFpStr.trimmingCharacters(in: .whitespacesAndNewlines)
      if !trimmedFp.isEmpty {
        guard let normalized = try? normalizeTlsFingerprint(trimmedFp) else { continue }
        fp = normalized
      }
    }
    guard seen.insert(base).inserted else { continue }
    let kind = (item["kind"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() ?? ""
    let entry = LearnedDirect(base: base, tlsFingerprint: fp)
    if kind == "lan" || fp != nil || host.lowercased().hasSuffix(".ts.net") {
      preferred.append(entry)
    } else {
      fallback.append(entry)
    }
  }
  return Array((preferred + fallback).prefix(2))
}

func linkRoute(_ base: String, _ env: String) throws -> String {
  guard env.range(of: "^[a-zA-Z0-9_-]{1,128}$", options: .regularExpression) != nil else {
    throw Fault("INVALID")
  }
  return base + "/t/" + env
}

func endpointMatches(_ row: Row, _ expected: String) throws {
  let route = try row.row("endpoint")
  let ws = "wss://" + expected.dropFirst(8)
  guard try secureBase(route.text("httpBaseUrl")) == expected,
    [ws, ws + "/"].contains(try route.text("wsBaseUrl"))
  else { throw Fault("MISMATCH") }
}

func optPlatform(_ row: Row?) -> Row? {
  guard let p = row?["platform"] as? Row,
    let os = (p["os"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !os.isEmpty,
    let arch = (p["arch"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !arch.isEmpty
  else { return nil }
  var out: Row = ["os": os, "arch": arch]
  if let machine = (p["machine"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
    !machine.isEmpty
  {
    out["machine"] = machine
  }
  return out
}

func validateDiscovery(_ result: Row, relay base: String) throws -> [(String, Row)] {
  let cursor = result["nextCursor"]
  guard cursor == nil || cursor is NSNull
    || (cursor as? String)?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == true
  else { throw Fault("MISMATCH") }
  guard let rawEntries = result["environments"] as? [Any], !result.flag("partial"),
    !result.flag("hasMore"), result["ok"] as? Bool != false
  else { throw Fault("INVALID") }
  var seen = Set<String>()
  var valid = [(String, Row)]()
  for item in rawEntries {
    guard let entry = item as? Row,
      let env = try? entry.text("environmentId"),
      !seen.contains(env),
      (try? entry.text("label")) != nil,
      let status = try? entry.text("status"),
      ["online", "offline"].contains(status),
      let route = try? linkRoute(base, env),
      (try? endpointMatches(entry, route)) != nil
    else { throw Fault("MISMATCH") }
    if let rawDescriptor = entry["descriptor"], !(rawDescriptor is NSNull) {
      guard let descriptor = rawDescriptor as? Row,
        (try? descriptor.text("environmentId")) == env
      else { throw Fault("MISMATCH") }
    }
    seen.insert(env)
    valid.append((env, entry))
  }
  return valid
}

extension Hub {
  func status(_ base: String) async throws -> Row {
    let data = try await wire.json(base, "/api/v1/status", link: true)
    guard data.flag("ok") else { throw Fault("INVALID") }
    let providers = (data["oauthProviders"] as? [Row] ?? []).filter { $0.flag("enabled") }
      .compactMap { $0["id"] as? String }.filter { ["github", "google"].contains($0) }
    return ["passwordAuthEnabled": data.flag("passwordAuthEnabled"), "providers": providers]
  }

  func resetAuth() {
    authEpoch = identifier()
    pending = nil
  }

  func begin(_ base: String) async throws -> Row {
    resetAuth()
    let epoch = authEpoch
    let data = try await wire.json(
      base, "/oauth/device",
      ["client_id": "kivio-mobile", "scope": "environment:connect environment:status"], link: true)
    let user = try data.text("user_code")
    let url = try data.text("verification_uri_complete")
    let ttl = try data.int("expires_in")
    let interval = max(1, try data.int("interval"))
    guard epoch == authEpoch else { throw Fault("STALE") }
    guard user.range(of: "^[A-Za-z0-9-]{4,40}$", options: .regularExpression) != nil,
      url == base + "/device?user_code=" + user, (1...3600).contains(ttl), interval <= ttl
    else { throw Fault("INVALID") }
    let id = identifier()
    pending = try [
      "id": id, "code": data.text("device_code"), "expires": now() + ttl, "next": now() + interval,
      "interval": interval, "base": base,
    ]
    return [
      "id": id, "userCode": user, "verificationUriComplete": url, "expiresIn": ttl,
      "interval": interval,
    ]
  }

  func poll(_ id: String) async throws -> String {
    guard let request = pending, try request.text("id") == id, try request.int("expires") > now()
    else { throw Fault("EXPIRED") }
    guard try request.int("next") <= now(), !request.flag("busy") else { return "pending" }
    let epoch = authEpoch
    let base = try request.text("base")
    var interval = try request.int("interval")
    pending?["busy"] = true
    defer {
      if authEpoch == epoch {
        pending?["next"] = now() + interval
        pending?["interval"] = interval
        pending?["busy"] = false
      }
    }
    do {
      let token = try await wire.json(
        base, "/oauth/token",
        [
          "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
          "device_code": request.text("code"),
        ], link: true)
      let result = try await wire.json(
        base, "/api/v1/auth/me", token: token.text("access_token"), link: true)
      try install(epoch, base, result["user"] as? Row ?? result, token)
      return "approved"
    } catch let error as Fault where error.code == "SLOW" || error.code == "PENDING" {
      if error.code == "SLOW" {
        interval += 5
        return "slow_down"
      }
      return "pending"
    }
  }

  func login(_ base: String, _ p: Row) async throws {
    resetAuth()
    let epoch = authEpoch
    guard try await status(base).flag("passwordAuthEnabled") else { throw Fault("DENIED") }
    let token = try await wire.json(
      base, "/api/v1/auth/login",
      [
        "email": p.text("email").trimmingCharacters(in: .whitespacesAndNewlines),
        "password": p.text("password"),
      ], link: true)
    try install(epoch, base, token.row("user"), token)
  }

  private func install(_ epoch: String, _ base: String, _ user: Row, _ token: Row) throws {
    guard epoch == authEpoch else { throw Fault("STALE") }
    let owner = try user.text("id")
    let access = try token.text(token["access_token"] == nil ? "accessToken" : "access_token")
    var next: Row = try [
      "id": identifier(), "user": owner, "relay": base, "email": user.text("email"),
      "access": access, "ignored": [String](),
    ]
    let refresh = (try? token.text("refresh_token")) ?? (try? token.text("refreshToken"))
    if let refresh {
      let ttl = (try? token.int("expires_in")) ?? (try? token.int("expiresIn")) ?? 900
      next["refresh"] = refresh
      next["expires"] = now() + ttl
    }
    try replaceAccount(
      next, retain: account?["user"] as? String == owner && account?["relay"] as? String == base)
    resetAuth()
  }

  func logout() throws {
    resetAuth()
    try replaceAccount(nil, retain: false)
  }

  private func replaceAccount(_ next: Row?, retain: Bool) throws {
    let previous = account
    let old = devices.filter { isCloudManaged($0.value) }
    try update { hosts, owner in
      if !retain { for id in old.keys { hosts.removeValue(forKey: id) } }
      owner = next
    }
    for (id, host) in old {
      close(id)
      if !retain { retirePush(host, previous) }
    }
    refreshing = nil
    discoveryTask?.task.cancel()
    discoveryTask = nil
    sseUnsupportedAccountId = nil
    stopLinkEvents(clearDesire: next == nil)
    if next != nil { reconcileLinkEvents() }
  }

  func setLinkEventsActive(_ active: Bool) {
    linkEventsDesired = active
    reconcileLinkEvents()
  }

  func setAppForeground(_ foreground: Bool) {
    guard appInForeground != foreground else { return }
    appInForeground = foreground
    reconcileLinkEvents()
  }

  private func reconcileLinkEvents() {
    guard linkEventsDesired && appInForeground,
      let owner = account, let accountId = owner["id"] as? String, !accountId.isEmpty
    else {
      stopLinkEvents(clearDesire: false)
      return
    }
    guard sseUnsupportedAccountId != accountId else { return }
    if sseActive, sseTask != nil { return }
    sseActive = true
    sseGeneration += 1
    let generation = sseGeneration
    sseTask = Task { [weak self] in
      await self?.runLinkEvents(generation: generation)
    }
  }

  func stopLinkEvents(clearDesire: Bool = false) {
    if clearDesire { linkEventsDesired = false }
    let wasActive = sseActive
    sseActive = false
    sseGeneration += 1
    sseTask?.cancel()
    sseTask = nil
    if wasActive {
      emitLinkEvent(type: "disconnected", connected: false)
    }
  }

  func restartLinkEventsIfActive() {
    guard linkEventsDesired && appInForeground else { return }
    stopLinkEvents(clearDesire: false)
    reconcileLinkEvents()
  }

  private func emitLinkEvent(
    type: String, connected: Bool, reason: String? = nil, unsupported: Bool = false
  ) {
    var payload: Row = ["type": type, "connected": connected]
    if let reason { payload["reason"] = reason }
    if unsupported { payload["unsupported"] = true }
    emit?("linkDirectoryChanged", payload)
  }

  private func handleLinkSseFrame(generation: Int, eventName: String, data: String) {
    guard sseActive && sseGeneration == generation && !Task.isCancelled else { return }
    let payload = try? object(data)
    let kind = eventName.isEmpty ? (payload?["type"] as? String ?? "") : eventName
    if kind == "connected" {
      sseAttempt = 0
      emitLinkEvent(type: "connected", connected: true, reason: "connected")
    } else if kind == "directory_changed" {
      sseAttempt = 0
      let rawReason = (payload?["reason"] as? String)?
        .trimmingCharacters(in: .whitespacesAndNewlines)
      let reason = (rawReason?.isEmpty == false) ? rawReason! : "directory_changed"
      emitLinkEvent(type: "directory_changed", connected: true, reason: reason)
    }
  }

  private func runLinkEvents(generation: Int) async {
    sseAttempt = 0
    while sseActive && sseGeneration == generation && !Task.isCancelled {
      var retryAfterMs: UInt64?
      var immediateRetry = false
      do {
        let owner: Row
        do {
          owner = try await identity()
        } catch let fault as Fault where fault.code == "LOGIN" {
          if sseGeneration == generation {
            stopLinkEvents(clearDesire: false)
          }
          return
        }
        guard sseActive && sseGeneration == generation && !Task.isCancelled else { return }
        let accountId = try owner.text("id")
        let relay = try owner.text("relay")
        let access = try owner.text("access")
        if sseUnsupportedAccountId == accountId {
          stopLinkEvents(clearDesire: false)
          return
        }
        let outcome = try await wire.streamEvents(
          relay, "/api/v1/environments/events", token: access
        ) { [weak self] eventName, data in
          await self?.handleLinkSseFrame(
            generation: generation, eventName: eventName, data: data)
        }
        guard sseActive && sseGeneration == generation && !Task.isCancelled else { return }
        switch outcome {
        case .unauthorized:
          let hasRefresh =
            (owner["refresh"] as? String)
            .map { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty } ?? false
          guard hasRefresh else {
            stopLinkEvents(clearDesire: false)
            return
          }
          do {
            let refreshed = try await identity(forceRefreshForAccess: access)
            guard refreshed["id"] as? String == accountId,
              refreshed["access"] as? String != access
            else {
              stopLinkEvents(clearDesire: false)
              return
            }
            sseAttempt = 0
            immediateRetry = true
          } catch let fault as Fault where fault.code == "LOGIN" || fault.code == "STALE" {
            stopLinkEvents(clearDesire: false)
            return
          }
        case .unsupported:
          sseUnsupportedAccountId = accountId
          sseActive = false
          sseGeneration += 1
          sseTask = nil
          emitLinkEvent(type: "disconnected", connected: false, unsupported: true)
          return
        case .httpError(_, let retryAfter):
          if let secs = retryAfter {
            retryAfterMs = UInt64(secs) * 1000
          }
          emitLinkEvent(type: "disconnected", connected: false)
        case .eof:
          emitLinkEvent(type: "disconnected", connected: false)
        }
      } catch is CancellationError {
        return
      } catch {
        if !(sseActive && sseGeneration == generation && !Task.isCancelled) { return }
        emitLinkEvent(type: "disconnected", connected: false)
      }
      if immediateRetry { continue }
      guard sseActive && sseGeneration == generation && !Task.isCancelled else { return }
      let exp = min(sseAttempt, 5)
      let baseMs = min(UInt64(1000) << exp, 30_000)
      sseAttempt += 1
      let jitterFactor = Double.random(in: 0.8...1.2)
      let waitMs = retryAfterMs ?? min(30_000, max(800, UInt64(Double(baseMs) * jitterFactor)))
      try? await Task.sleep(nanoseconds: waitMs * 1_000_000)
    }
    if sseGeneration == generation {
      sseTask = nil
    }
  }

  func identity(forceRefreshForAccess: String? = nil) async throws -> Row {
    guard let initialOwner = account else { throw Fault("LOGIN") }
    let id = try initialOwner.text("id")
    var waitedTag: String?
    while let current = refreshing, current.accountId == id, current.tag != waitedTag {
      waitedTag = current.tag
      let refreshed = try await current.task.value
      if forceRefreshForAccess == nil || refreshed["access"] as? String != forceRefreshForAccess {
        return refreshed
      }
    }
    guard let owner = account else { throw Fault("LOGIN") }
    guard owner["id"] as? String == id else { throw Fault("STALE") }
    let refreshToken = (owner["refresh"] as? String)?
      .trimmingCharacters(in: .whitespacesAndNewlines)
    let hasRefresh = refreshToken != nil && !(refreshToken?.isEmpty ?? true)
    let needsProactive = hasRefresh && ((try? owner.int("expires")) ?? 0) < now() + 120
    let needsReactive =
      hasRefresh && forceRefreshForAccess != nil
      && owner["access"] as? String == forceRefreshForAccess
    guard needsProactive || needsReactive, let refreshToken else { return owner }
    let tag = identifier()
    let task = Task { () throws -> Row in
      defer {
        if self.refreshing?.tag == tag { self.refreshing = nil }
      }
      let token = try await wire.json(
        owner.text("relay"), "/oauth/token",
        ["grant_type": "refresh_token", "refresh_token": refreshToken], link: true)
      // A device can be forgotten during refresh. Preserve the latest exclusions.
      guard var next = account, next["id"] as? String == id else { throw Fault("STALE") }
      next["refresh"] = try token.text("refresh_token")
      next["access"] = try token.text("access_token")
      next["expires"] = try now() + token.int("expires_in")
      try update { _, link in link = next }
      return next
    }
    refreshing = (tag: tag, accountId: id, task: task)
    defer { if refreshing?.tag == tag { refreshing = nil } }
    return try await task.value
  }

  func withRelayAuth<T>(
    expectedAccountId: String? = nil,
    _ work: (Row) async throws -> T
  ) async throws -> T {
    let owner = try await identity()
    if let expectedAccountId, owner["id"] as? String != expectedAccountId {
      throw Fault("STALE")
    }
    do {
      return try await work(owner)
    } catch let fault as Fault where fault.code == "LOGIN" {
      let failedAccess = try owner.text("access")
      let hasRefresh =
        (owner["refresh"] as? String)
        .map { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty } ?? false
      guard hasRefresh else { throw fault }
      let refreshed = try await identity(forceRefreshForAccess: failedAccess)
      if let expectedAccountId, refreshed["id"] as? String != expectedAccountId {
        throw Fault("STALE")
      }
      guard refreshed["access"] as? String != failedAccess else { throw fault }
      return try await work(refreshed)
    }
  }

  func discover(resetIgnored: Bool = false) async throws -> Row {
    guard let currentAccount = account else { return try catalog() }
    let accountId = try currentAccount.text("id")
    if resetIgnored {
      try update { _, link in
        guard link?["id"] as? String == accountId else { return }
        link?["ignored"] = [String]()
      }
    }
    var waitedTag: String?
    while let existing = discoveryTask, existing.accountId == accountId, existing.tag != waitedTag {
      waitedTag = existing.tag
      if !resetIgnored || existing.resetIgnored {
        return try await existing.task.value
      }
      _ = try? await existing.task.value
      guard account?["id"] as? String == accountId else { throw Fault("STALE") }
    }
    let tag = identifier()
    let task = Task { () throws -> Row in
      defer {
        if self.discoveryTask?.tag == tag { self.discoveryTask = nil }
      }
      return try await self.runDiscovery(expectedAccountId: accountId)
    }
    discoveryTask = (tag: tag, accountId: accountId, resetIgnored: resetIgnored, task: task)
    defer { if discoveryTask?.tag == tag { discoveryTask = nil } }
    return try await task.value
  }

  private func runDiscovery(expectedAccountId: String) async throws -> Row {
    let (owner, base, result) = try await withRelayAuth(expectedAccountId: expectedAccountId) {
      owner in
      let base = try owner.text("relay")
      let result = try await wire.json(
        base, "/api/v1/environments", token: owner.text("access"), link: true)
      return (owner, base, result)
    }
    guard account?["id"] as? String == expectedAccountId else {
      throw Fault("STALE")
    }
    let entries = try validateDiscovery(result, relay: base)
    var knownLink: Directory = [:]
    var knownLearned: Directory = [:]
    var manualDirectKeys = Set<String>()
    for row in devices.values {
      let env = try row.text("environmentId")
      if row["kind"] as? String == "link" {
        knownLink[env] = row
      } else if row.flag("learned") {
        knownLearned[env + "|" + (try row.text("base"))] = row
      } else {
        manualDirectKeys.insert(env + "|" + (try row.text("base")))
      }
    }
    var visible: Directory = [:]
    var activeLearnedKeys = Set<String>()
    var gone: Directory = [:]
    var fingerprintChanged = [String]()
    try update { hosts, link in
      guard link?["id"] as? String == expectedAccountId else { throw Fault("STALE") }
      let ignored = Set(link?["ignored"] as? [String] ?? [])
      for (env, entry) in entries {
        visible[env] = entry
        if ignored.contains(env) { continue }
        let label = try entry.text("label")
        let presence = try entry.text("status")
        let route = try linkRoute(base, env)
        let descriptor = entry["descriptor"] as? Row
        let cleanPlatform = optPlatform(descriptor)
        var host = try knownLink[env] ?? create(kind: "link", base: route, env: env, label: label)
        let sharedProof = try host.text("proof")
        host["label"] = label
        host["presence"] = presence
        if let cleanPlatform { host["platform"] = cleanPlatform }
        hosts[try host.text("id")] = host

        for direct in learnedDirectBases(descriptor, relay: base) {
          let directBase = direct.base
          let composite = env + "|" + directBase
          if manualDirectKeys.contains(composite) { continue }
          activeLearnedKeys.insert(composite)
          var learned: Row
          let existed: Bool
          if let existing = knownLearned[composite], existing["proof"] as? String == sharedProof {
            learned = existing
            existed = true
          } else {
            existed = false
            if let existing = knownLearned[composite] {
              let oldKey = try existing.text("id")
              gone[oldKey] = existing
              hosts.removeValue(forKey: oldKey)
            }
            var created = try create(
              kind: "direct", base: directBase, env: env, label: label, proof: sharedProof)
            created["learned"] = true
            learned = created
          }
          let prevFp = (learned["tlsFingerprint"] as? String).flatMap { $0.isEmpty ? nil : $0 }
          if let fp = direct.tlsFingerprint {
            learned["tlsFingerprint"] = fp
          } else {
            learned.removeValue(forKey: "tlsFingerprint")
          }
          if existed && prevFp != direct.tlsFingerprint {
            fingerprintChanged.append(try learned.text("id"))
          }
          learned["label"] = label
          learned["presence"] = presence
          if let cleanPlatform { learned["platform"] = cleanPlatform }
          if let g = host["grant"] as? Row, learned["grant"] == nil {
            learned["grant"] = g
          }
          hosts[try learned.text("id")] = learned
        }
      }
      for (env, row) in knownLink where visible[env] == nil || ignored.contains(env) {
        let key = try row.text("id")
        gone[key] = row
        hosts.removeValue(forKey: key)
      }
      for (composite, row) in knownLearned where !activeLearnedKeys.contains(composite) {
        let key = try row.text("id")
        gone[key] = row
        hosts.removeValue(forKey: key)
      }
      if let rawIgnored = link?["ignored"] as? [String], !rawIgnored.isEmpty {
        let activeIgnored = rawIgnored.filter { visible[$0] != nil }
        if activeIgnored.count != rawIgnored.count {
          link?["ignored"] = activeIgnored
        }
      }
    }
    for id in fingerprintChanged { close(id) }
    for (id, host) in gone {
      close(id)
      retirePush(host, owner)
    }
    return try catalog(discovery: visible)
  }

  func issueLink(_ host: Row, _ stream: Stream) async throws -> Row {
    let environment = try host.text("environmentId")
    let key = try Proof(stored: host.text("proof"))
    let targetBase = try host.text("base")
    let response = try await withRelayAuth { owner in
      let base = try owner.text("relay")
      let expected = try linkRoute(base, environment)
      if host["kind"] as? String == "link" {
        guard targetBase == expected else { throw Fault("MISMATCH") }
      } else if host.flag("learned") {
        var cleanRelay = base
        while cleanRelay.hasSuffix("/") { cleanRelay.removeLast() }
        let cleanTarget = try secureBase(targetBase)
        guard cleanTarget == targetBase, cleanTarget != cleanRelay,
          !cleanTarget.hasPrefix(cleanRelay + "/")
        else { throw Fault("MISMATCH") }
      } else {
        throw Fault("MISMATCH")
      }
      try self.check(stream)
      let res = try await wire.json(
        base, "/api/v1/environments/" + environment + "/connect",
        ["clientProofKeyThumbprint": key.thumbprint], key: key, token: owner.text("access"),
        link: true)
      guard try res.text("environmentId") == environment else { throw Fault("MISMATCH") }
      try endpointMatches(res, expected)
      return res
    }
    try check(stream)
    return try await wire.issue(host, response.text("credential"))
  }
}
