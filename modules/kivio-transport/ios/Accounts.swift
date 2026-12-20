import Foundation

func isCloudManaged(_ host: Row) -> Bool {
  host["kind"] as? String == "link" || host.flag("learned")
}

func learnedDirectBases(_ descriptor: Row?, relay: String) -> [String] {
  guard let entries = descriptor?["directEndpoints"] as? [Row] else { return [] }
  var cleanRelay = relay
  while cleanRelay.hasSuffix("/") { cleanRelay.removeLast() }
  var out = [String]()
  for item in entries {
    if out.count >= 2 { break }
    guard let rawHttp = (item["httpBaseUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
      !rawHttp.isEmpty,
      let base = try? secureBase(rawHttp),
      let host = URLComponents(string: base)?.host,
      !isLoopbackHost(host),
      base != cleanRelay,
      !base.hasPrefix(cleanRelay + "/")
    else { continue }
    if let rawWs = (item["wsBaseUrl"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
      !rawWs.isEmpty
    {
      let expectedWs = "wss://" + base.dropFirst(8)
      if ![expectedWs, expectedWs + "/"].contains(rawWs) { continue }
    }
    if !out.contains(base) { out.append(base) }
  }
  return out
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
    if token["refresh_token"] != nil {
      next["refresh"] = try token.text("refresh_token")
      next["expires"] = try now() + token.int("expires_in")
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
  }

  func identity() async throws -> Row {
    guard let owner = account else { throw Fault("LOGIN") }
    let id = try owner.text("id")
    guard owner["refresh"] != nil, try owner.int("expires") < now() + 120 else { return owner }
    if let (active, task) = refreshing, active == id { return try await task.value }
    let task = Task { () throws -> Row in
      let token = try await wire.json(
        owner.text("relay"), "/oauth/token",
        ["grant_type": "refresh_token", "refresh_token": owner.text("refresh")], link: true)
      // A device can be forgotten during refresh. Preserve the latest exclusions.
      guard var next = account, next["id"] as? String == id else { throw Fault("STALE") }
      next["refresh"] = try token.text("refresh_token")
      next["access"] = try token.text("access_token")
      next["expires"] = try now() + token.int("expires_in")
      try update { _, link in link = next }
      return next
    }
    refreshing = (id, task)
    defer { if refreshing?.0 == id { refreshing = nil } }
    return try await task.value
  }

  func discover() async throws -> Row {
    guard account != nil else { return try catalog() }
    let token = identifier()
    discovery = token
    let owner = try await identity()
    let base = try owner.text("relay")
    let result = try await wire.json(
      base, "/api/v1/environments", token: owner.text("access"), link: true)
    guard discovery == token, account?["id"] as? String == owner["id"] as? String else {
      throw Fault("STALE")
    }
    guard let entries = result["environments"] as? [Row], !result.flag("partial"),
      !result.flag("hasMore"),
      (result["nextCursor"] as? String ?? "").isEmpty, result["ok"] as? Bool != false
    else { throw Fault("INVALID") }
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
    var visible = Set<String>()
    var activeLearnedKeys = Set<String>()
    let ignored = Set(account?["ignored"] as? [String] ?? [])
    var gone: Directory = [:]
    try update { hosts, _ in
      for entry in entries {
        let env = try entry.text("environmentId")
        let label = try entry.text("label")
        let route = try linkRoute(base, env)
        guard visible.insert(env).inserted,
          ["online", "offline"].contains(try entry.text("status"))
        else { throw Fault("INVALID") }
        try endpointMatches(entry, route)
        let descriptor = entry["descriptor"] as? Row
        if let descriptor, try descriptor.text("environmentId") != env { throw Fault("MISMATCH") }
        if ignored.contains(env) { continue }
        let cleanPlatform = (descriptor?["platform"] as? Row)?.filter {
          ["os", "arch", "machine"].contains($0.key) && $0.value is String
        }
        var host = try knownLink[env] ?? create(kind: "link", base: route, env: env, label: label)
        host["label"] = label
        if let cleanPlatform { host["platform"] = cleanPlatform }
        hosts[try host.text("id")] = host

        for directBase in learnedDirectBases(descriptor, relay: base) {
          let composite = env + "|" + directBase
          if manualDirectKeys.contains(composite) { continue }
          activeLearnedKeys.insert(composite)
          var learned = try knownLearned[composite] ?? {
            var created = try create(kind: "direct", base: directBase, env: env, label: label)
            created["learned"] = true
            return created
          }()
          learned["label"] = label
          if let cleanPlatform { learned["platform"] = cleanPlatform }
          hosts[try learned.text("id")] = learned
        }
      }
      for (env, row) in knownLink where !visible.contains(env) || ignored.contains(env) {
        let key = try row.text("id")
        gone[key] = row
        hosts.removeValue(forKey: key)
      }
      for (composite, row) in knownLearned where !activeLearnedKeys.contains(composite) {
        let key = try row.text("id")
        gone[key] = row
        hosts.removeValue(forKey: key)
      }
    }
    for (id, host) in gone {
      close(id)
      retirePush(host, owner)
    }
    return try catalog()
  }

  func issueLink(_ host: Row, _ stream: Stream) async throws -> Row {
    let owner = try await identity()
    let base = try owner.text("relay")
    let environment = try host.text("environmentId")
    let key = try Proof(stored: host.text("proof"))
    let expected = try linkRoute(base, environment)
    let targetBase = try host.text("base")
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
    try check(stream)
    let response = try await wire.json(
      base, "/api/v1/environments/" + environment + "/connect",
      ["clientProofKeyThumbprint": key.thumbprint], key: key, token: owner.text("access"),
      link: true)
    guard try response.text("environmentId") == environment else { throw Fault("MISMATCH") }
    try endpointMatches(response, expected)
    try check(stream)
    return try await wire.issue(host, response.text("credential"))
  }
}
