import CryptoKit
import Foundation

struct PushPermission {
  var configured = false
  var asked = false
  var permitted = false
  var bundle = ""
  var environment = ""
}

#if !os(iOS)
  enum AppleHooks {
    static func permission() async -> PushPermission { PushPermission() }
    static func token(ask: Bool) async throws -> String { throw Fault("DENIED") }
    static func clear(_ route: String) async {}
    static func clearNotice(routes: Set<String>, notice: String) async {}
    static func syncNotices(routes: Set<String>, keepUnread: Set<String>) async {}
  }
#endif

struct PushHooks {
  let permission: () async -> PushPermission
  let token: (Bool) async throws -> String
  let clear: (String) async -> Void
  let clearNotice: (Set<String>, String) async -> Void
  let syncNotices: (Set<String>, Set<String>) async -> Void

  init(
    permission: @escaping () async -> PushPermission,
    token: @escaping (Bool) async throws -> String,
    clear: @escaping (String) async -> Void,
    clearNotice: @escaping (Set<String>, String) async -> Void = { _, _ in },
    syncNotices: @escaping (Set<String>, Set<String>) async -> Void = { _, _ in }
  ) {
    self.permission = permission
    self.token = token
    self.clear = clear
    self.clearNotice = clearNotice
    self.syncNotices = syncNotices
  }

  static let system = PushHooks(
    permission: { await AppleHooks.permission() },
    token: { try await AppleHooks.token(ask: $0) },
    clear: { await AppleHooks.clear($0) },
    clearNotice: { await AppleHooks.clearNotice(routes: $0, notice: $1) },
    syncNotices: { await AppleHooks.syncNotices(routes: $0, keepUnread: $1) })
}

private func pushExpiry(_ host: Row, _ settings: Row) -> Int {
  let lease = (try? settings.int("leaseUntil")) ?? 0
  if host["kind"] as? String == "link", settings.flag("independent") { return lease }
  return min(lease, (try? host.row("grant").int("expires")) ?? 0)
}

private func leaseSeconds(_ host: Row, _ link: Row) -> Int? {
  guard let hostLimit = try? host.int("pushLeaseLimit"), hostLimit > 0,
    let linkLimit = try? link.int("maxLeaseSeconds"), linkLimit > 0
  else { return nil }
  return min(86400, hostLimit, linkLimit)
}

extension Hub {
  private func apple(_ host: Row, owner: Row, args: Row, config: PushPermission) async throws -> Row
  {
    let env = try host.text("environmentId")
    let base = try owner.text("relay")
    guard try host.text("kind") == "link", try host.text("base") == linkRoute(base, env) else {
      throw Fault("DENIED")
    }
    var body = args
    body["channel"] = "apns"
    body["bundleId"] = config.bundle
    body["environment"] = config.environment
    return try await wire.json(
      base, "/api/v1/environments/" + env + "/mobile-push", body,
      key: Proof(stored: host.text("proof")), token: owner.text("access"), link: true, timeout: 6)
  }

  private func clearNotices(_ settings: Row) async {
    if let route = settings["route"] as? String { await hooks.clear(route) }
    for route in (settings["previousRoutes"] as? [String: Int] ?? [:]).keys {
      await hooks.clear(route)
    }
  }

  // This runs after removing the local mapping, even if the associated stream was closed.
  private func removeRoute(_ host: Row, owner: Row?, settings: Row) async -> Bool {
    await clearNotices(settings)
    guard let route = settings["route"] as? String else {
      return settings["status"] as? String != "pending"
    }
    var removed = false
    if let owner {
      let config = await hooks.permission()
      let reply: Row?
      if let ownerId = owner["id"] as? String, account?["id"] as? String == ownerId {
        reply = try? await withRelayAuth(expectedAccountId: ownerId) { freshOwner in
          try await apple(
            host, owner: freshOwner, args: ["action": "remove", "route": route], config: config)
        }
      } else {
        reply = try? await apple(
          host, owner: owner, args: ["action": "remove", "route": route], config: config)
      }
      removed = reply?.flag("removed") == true
    }
    let args: Row = ["nativeUnifiedPush": true, "linkManaged": true, "endpoint": route]
    let reply = try? await wire.request(
      host.text("base"), "/api/v1/rpc",
      body: ["cmd": "device_push_unsubscribe", "args": args],
      key: Proof(stored: host.text("proof")), token: host.row("grant").text("access"), timeout: 6)
    return removed && reply?.value == "null"
  }

  func retirePush(_ host: Row, _ owner: Row?) {
    guard let settings = host["push"] as? Row else { return }
    Task { _ = await removeRoute(host, owner: owner, settings: settings) }
  }

  func pushCapabilities(_ host: Row, _ source: Row) async throws -> Row {
    var result = source
    result.removeValue(forKey: "apnsPush")
    guard host["kind"] as? String == "link", let id = host["id"] as? String,
      let stream = sessions[id]
    else { return result }
    let managed = (try? source.int("nativePushRelay")) == 1
    let limit = managed ? try? source.int("mobilePushLeaseSeconds") : nil
    if limit != host["pushLeaseLimit"] as? Int || managed != host.flag("pushManaged") {
      try update { hosts, _ in
        hosts[id]?["pushLeaseLimit"] = limit
        hosts[id]?["pushManaged"] = managed
      }
    }
    guard managed else {
      if host["push"] != nil { _ = try? await disablePush(id) }
      return result
    }
    let config = await hooks.permission()
    guard config.configured else { return result }
    let push = host["push"] as? Row
    if push != nil, config.asked, !config.permitted {
      _ = try? await disablePush(id)
    }
    var request: Row = ["action": "status"]
    request["route"] = push?["route"]
    let statusRequest = request
    guard
      let status = try? await withRelayAuth({ owner in
        try await apple(host, owner: owner, args: statusRequest, config: config)
      })
    else { return result }
    try check(stream)
    guard status.flag("available") else {
      if push != nil { _ = try? await disablePush(id) }
      return result
    }
    result["apnsPush"] = true
    if let push, config.permitted {
      Task {
        do {
          let token = try await hooks.token(false)
          try check(stream)
          guard let current = devices[id]?["push"] as? Row,
            current["epoch"] as? String == push["epoch"] as? String
          else { return }
          let independent = leaseSeconds(try device(id), status) != nil
          var registered = false
          if status.flag("registered"), let route = current["route"] as? String {
            let args: Row = ["nativeUnifiedPush": true, "linkManaged": true, "endpoint": route]
            if let key = try await perform("rpc", ["cmd": "device_push_key", "args": args], stream)
              as? Raw
            {
              let response = try object(key.value)
              registered = response.flag("registered")
              if independent {
                let until =
                  min((try? status.int("leaseUntil")) ?? 0, (try? response.int("leaseUntil")) ?? 0)
                  / 1000
                if until < pushExpiry(host, current) { registered = false }
              }
            }
          }
          if !registered || current["status"] as? String != "enabled"
            || current["tokenHash"] as? String != token.digest
            || pushExpiry(host, current) <= now() + 60 || independent != current.flag("independent")
            || (!independent
              && current["session"] as? String != (host["grant"] as? Row)?["sessionId"] as? String)
          {
            try await registerApple(stream, token: token, options: current)
          }
        } catch {
          if pushExpiry(host, push) <= now() {
            try? setPushStatus(id, epoch: push["epoch"] as? String, status: "failed")
          }
        }
      }
    }
    return result
  }

  func renewApple(_ session: Stream) async {
    let id = session.host
    guard let host = devices[id], let push = host["push"] as? Row,
      push["status"] as? String == "enabled",
      pushExpiry(host, push) <= now() + 60,
      (try? host.row("grant").int("expires")) ?? 0 > now() + 120
    else { return }
    if let token = try? await hooks.token(false) {
      try? await registerApple(session, token: token, options: push)
    }
  }

  func rotateApple(_ token: String) async {
    try? load()
    for (id, host) in devices {
      guard let settings = host["push"] as? Row, let session = sessions[id], session.ready,
        settings["status"] as? String == "enabled", settings["tokenHash"] as? String != token.digest
      else { continue }
      try? await registerApple(session, token: token, options: settings)
    }
  }

  private func setPushStatus(_ id: String, epoch: String?, status: String) throws {
    guard var current = devices[id]?["push"] as? Row, current["epoch"] as? String == epoch else {
      return
    }
    current["status"] = status
    try update { hosts, _ in hosts[id]?["push"] = current }
  }

  private func registerApple(_ session: Stream, token: String, options: Row) async throws {
    let id = session.host
    let config = await hooks.permission()
    let expectedAccountId = try await identity().text("id")
    try check(session)
    let host = try device(id)
    let grant = try host.row("grant")
    let control = try grant.int("expires")
    guard config.configured, config.permitted, control > now(), host["kind"] as? String == "link",
      host.flag("pushManaged"),
      (grant["scopes"] as? [String])?.contains("environment:full") == true
    else { throw Fault("DENIED") }
    if let expected = options["epoch"] as? String,
      (host["push"] as? Row)?["epoch"] as? String != expected
    {
      throw Fault("STALE")
    }
    let previous = host["push"] as? Row
    var request: Row = ["action": "status"]
    request["route"] = previous?["route"]
    let statusRequest = request
    let status = try await withRelayAuth(expectedAccountId: expectedAccountId) { owner in
      try await apple(host, owner: owner, args: statusRequest, config: config)
    }
    guard status.flag("available") else { throw Fault("DENIED") }
    let seconds = leaseSeconds(host, status)
    let preflight: Row = ["nativeUnifiedPush": true, "linkManaged": true]
    guard
      let key = try await perform("rpc", ["cmd": "device_push_key", "args": preflight], session)
        as? Raw,
      try object(key.value).flag("unifiedPush")
    else { throw Fault("UPGRADE") }
    try check(session)
    guard
      (devices[id]?["push"] as? Row)?["epoch"] as? String == (host["push"] as? Row)?["epoch"]
        as? String
    else {
      throw Fault("STALE")
    }
    let started = now()
    let lease = seconds ?? min(3600, control - started)
    guard control > started, lease > 0 else { throw Fault("SESSION") }
    let epoch = identifier()
    var settings: Row = try [
      "status": "pending", "epoch": epoch, "tokenHash": token.digest,
      "completed": options.flag("completed"), "zh": options.flag("zh"),
      "session": grant.text("sessionId"),
      "references": Directory(),
    ]
    if let previous {
      settings["references"] = previous["references"]
      settings["route"] = previous["route"]
      var prior = (previous["previousRoutes"] as? [String: Int] ?? [:]).filter { $0.value > now() }
      if let route = previous["route"] as? String, pushExpiry(host, previous) > now() {
        prior[route] = pushExpiry(host, previous)
      }
      settings["previousRoutes"] = prior
    }
    try update { hosts, _ in hosts[id]?["push"] = settings }
    do {
      let answer = try await withRelayAuth(expectedAccountId: expectedAccountId) { owner in
        try await apple(
          host, owner: owner,
          args: [
            "action": "register", "endpoint": token,
            "zh": options.flag("zh"), "lease": lease,
          ], config: config)
      }
      let route = try answer.text("route")
      guard answer.flag("available"), route.hasPrefix("urn:kivio:push:"),
        UUID(uuidString: String(route.dropFirst("urn:kivio:push:".count))) != nil
      else { throw Fault("INVALID") }
      try check(session)
      guard (devices[id]?["push"] as? Row)?["epoch"] as? String == epoch else {
        throw Fault("STALE")
      }
      let limit = started + lease
      let returned = try? answer.int("leaseUntil")
      guard seconds == nil || returned != nil else { throw Fault("INVALID") }
      let linkUntil = min(limit, returned.map { $0 / 1000 } ?? (limit - 1))
      guard linkUntil > now() else { throw Fault("EXPIRED") }
      settings["route"] = route
      settings["independent"] = seconds != nil
      settings["leaseUntil"] = linkUntil
      settings["references"] = (devices[id]?["push"] as? Row)?["references"]
      try update { hosts, _ in hosts[id]?["push"] = settings }
      // Reuse the host outbox cryptographic envelope. APNs receives only a category and opaque identifiers.
      let point = P256.KeyAgreement.PrivateKey().publicKey.x963Representation
      let salt = Data((0..<16).map { _ in UInt8.random(in: 0...255) })
      var keys: Row = ["auth": salt.encoded, "p256dh": point.encoded]
      if previous?["route"] as? String == route, let oldKeys = previous?["keys"] as? Row {
        keys = oldKeys
      }
      settings["keys"] = keys
      var subscription: Row = ["endpoint": route, "keys": keys]
      var args: Row = [
        "nativeUnifiedPush": true, "linkManaged": true,
        "completed": options.flag("completed"), "zh": options.flag("zh"),
      ]
      if let seconds {
        subscription["expirationTime"] = linkUntil * 1000
        args["leaseSeconds"] = seconds
      }
      args["subscription"] = subscription
      let reply = try await perform("rpc", ["cmd": "device_push_subscribe", "args": args], session)
      guard (reply as? Raw)?.value == "null" else { throw Fault("INVALID") }
      let query: Row = ["nativeUnifiedPush": true, "linkManaged": true, "endpoint": route]
      guard
        let confirmation = try await perform(
          "rpc", ["cmd": "device_push_key", "args": query], session) as? Raw
      else { throw Fault("INVALID") }
      let verified = try object(confirmation.value)
      guard verified.flag("registered"),
        (devices[id]?["push"] as? Row)?["epoch"] as? String == epoch
      else { throw Fault("STALE") }
      let deadline =
        seconds == nil ? linkUntil : min(linkUntil, try verified.int("leaseUntil") / 1000)
      guard deadline > now() else { throw Fault("EXPIRED") }
      settings["leaseUntil"] = deadline
      settings["status"] = "enabled"
      settings["references"] = (devices[id]?["push"] as? Row)?["references"]
      try update { hosts, _ in
        hosts[id]?["push"] = settings
        hosts[id]?.removeValue(forKey: "pushRemovalUntil")
      }
    } catch {
      try? setPushStatus(id, epoch: epoch, status: "failed")
      throw error
    }
  }

  private func disablePush(_ id: String) async throws -> Bool {
    let host = try device(id)
    guard let push = host["push"] as? Row else {
      return (host["pushRemovalUntil"] as? Int ?? 0) <= now()
    }
    let previousOwner = account
    try update { hosts, _ in
      hosts[id]?["pushRemovalUntil"] = pushExpiry(host, push)
      hosts[id]?.removeValue(forKey: "push")
    }
    let refreshed = try? await identity()
    let owner =
      refreshed?["id"] as? String == previousOwner?["id"] as? String ? refreshed : previousOwner
    let removed = await removeRoute(host, owner: owner, settings: push)
    if removed, devices[id]?["push"] == nil {
      try update { hosts, _ in hosts[id]?.removeValue(forKey: "pushRemovalUntil") }
    }
    return removed
  }

  func acceptTap(route: String, notice: String) {
    guard UUID(uuidString: notice) != nil else { return }
    do {
      try load()
      guard
        let (id, host) = devices.first(where: { item in
          guard let current = item.value["push"] as? Row, current["status"] as? String == "enabled",
            pushExpiry(item.value, current) > now()
          else { return false }
          let old = (current["previousRoutes"] as? [String: Int])?[route] ?? 0
          return old > now() || current["route"] as? String == route
        }), var settings = host["push"] as? Row
      else { return }
      var refs = settings["references"] as? Directory ?? [:]
      refs = refs.filter { ($0.value["time"] as? Int ?? 0) > now() - 7 * 86400 }
      guard !refs.values.contains(where: { $0["notice"] as? String == notice }) else { return }
      if refs.count >= 128,
        let oldest = refs.min(by: {
          ($0.value["time"] as? Int ?? 0) < ($1.value["time"] as? Int ?? 0)
        })?.key
      {
        refs.removeValue(forKey: oldest)
      }
      let ref = identifier()
      refs[ref] = ["time": now(), "notice": notice, "pending": true]
      settings["references"] = refs
      try update { hosts, _ in hosts[id]?["push"] = settings }
      emit?("pushUrl", ["url": "kiviomobile://notice/" + ref])
    } catch { return }
  }

  func dismissRemoteNotice(route: String, notice: String) async {
    guard UUID(uuidString: notice) != nil else { return }
    do {
      try load()
      guard
        let (_, host) = devices.first(where: { item in
          guard let current = item.value["push"] as? Row, current["status"] as? String == "enabled",
            pushExpiry(item.value, current) > now()
          else { return false }
          let old = (current["previousRoutes"] as? [String: Int])?[route] ?? 0
          return old > now() || current["route"] as? String == route
        }), let settings = host["push"] as? Row
      else { return }
      var validRoutes = Set<String>()
      if let activeRoute = settings["route"] as? String { validRoutes.insert(activeRoute) }
      for (priorRoute, expiry) in (settings["previousRoutes"] as? [String: Int] ?? [:])
      where expiry > now() {
        validRoutes.insert(priorRoute)
      }
      await hooks.clearNotice(validRoutes, notice)
    } catch { return }
  }

  func pushAction(_ action: String, _ p: Row) async throws -> Any {
    switch action {
    case "pushState":
      let config = await hooks.permission()
      let usable = config.configured && (!config.asked || config.permitted)
      var entries = [String: String]()
      var leases = [String: Int]()
      var unconfirmed = [String: Bool]()
      for (id, host) in devices {
        if (host["pushRemovalUntil"] as? Int ?? 0) > now() { unconfirmed[id] = true }
        if let current = host["push"] as? Row {
          let valid = pushExpiry(host, current)
          if current["status"] as? String == "enabled" { leases[id] = valid * 1000 }
          entries[id] =
            usable && (valid > now() || current["status"] as? String != "enabled")
            ? (current["status"] as? String ?? "failed") : "unavailable"
        } else {
          entries[id] = "off"
        }
      }
      return [
        "hosts": entries, "leaseUntil": leases, "permitted": config.permitted,
        "removalUnconfirmed": unconfirmed,
        "asked": config.asked, "distributors": usable ? ["APNs"] : [],
      ] as Row
    case "enablePush":
      guard try p.text("distributor") == "APNs", let stream = sessions[try p.text("id")],
        stream.ready
      else { throw Fault("DENIED") }
      let token = try await hooks.token(true)
      try await registerApple(stream, token: token, options: p)
      return NSNull()
    case "disablePush": return try await disablePush(p.text("id"))
    case "pendingPush", "resolvePush":
      var urls = [String]()
      for (id, host) in devices {
        guard var settings = host["push"] as? Row, var refs = settings["references"] as? Directory
        else { continue }
        for (ref, row) in refs where (row["time"] as? Int ?? 0) > now() - 7 * 86400 {
          if action == "pendingPush" && row.flag("pending") {
            urls.append("kiviomobile://notice/" + ref)
          }
          if action == "resolvePush", p["ref"] as? String == ref {
            refs[ref]?["pending"] = false
            settings["references"] = refs
            try update { hosts, _ in hosts[id]?["push"] = settings }
            return try ["hostId": id, "notificationId": row.text("notice")]
          }
        }
      }
      if action == "pendingPush" { return urls }
      return NSNull()
    case "syncPushNotices":
      let id = try p.text("id")
      guard let host = devices[id] else { return NSNull() }
      var targets = [Row]()
      if let settings = host["push"] as? Row {
        targets.append(settings)
      } else if isCloudManaged(host), let env = host["environmentId"] as? String {
        let pin = host["hostKeyId"] as? String
        for other in devices.values
        where other["kind"] as? String == "link"
          && other["environmentId"] as? String == env
        {
          if let pin, let otherPin = other["hostKeyId"] as? String, otherPin != pin { continue }
          if let settings = other["push"] as? Row { targets.append(settings) }
        }
      }
      guard !targets.isEmpty else { return NSNull() }
      var routes = Set<String>()
      for settings in targets {
        if let activeRoute = settings["route"] as? String { routes.insert(activeRoute) }
        for (priorRoute, expiry) in (settings["previousRoutes"] as? [String: Int] ?? [:])
        where expiry > now() {
          routes.insert(priorRoute)
        }
      }
      let keep = Set((p["unreadNoticeIds"] as? [String]) ?? [])
      await hooks.syncNotices(routes, keep)
      return NSNull()
    default: throw Fault("INVALID")
    }
  }
}
