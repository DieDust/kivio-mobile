import Foundation

private let events = [
  "device-notifications-changed", "bots-changed", "scheduled-tasks-changed",
  "automation-run", "automation-changed", "bot-peer-changed", "bot-direct-message-changed",
  "chat-protocol-channel-reset", "subagent-irc",
]
private let shell = Set([
  "chat_protocol", "shell_snapshot", "shell_events", "shell_changes", "shell_ancestor_backfill",
  "shell_event", "shell_reset", "shell_error",
])

final class Parts {
  private var buffers = [String: String]()
  private var bytes = 0
  private var shellID = ""
  private var total = 0
  private var index = 0

  func decode(_ data: String) throws -> (Row, String)? {
    let frame = try object(data)
    let chunk: String
    let key: String
    let final: Bool
    if frame["type"] as? String == "shell_chunk" {
      key = try frame.text("chunkId")
      if index == 0 {
        shellID = key
        total = try frame.int("total")
      }
      guard shellID == key, (1...4096).contains(total), try frame.int("index") == index,
        try frame.int("total") == total, let value = frame["data"] as? String
      else { throw Fault("INVALID") }
      index += 1
      final = index == total
      if final { index = 0 }
      chunk = value
    } else if frame["_tag"] as? String == "FramePart" {
      key = try frame.text("partId")
      guard let value = frame["chunk"] as? String, let end = frame["final"] as? Bool else {
        throw Fault("INVALID")
      }
      chunk = value
      final = end
    } else {
      return (frame, data)
    }
    bytes += chunk.utf8.count
    guard bytes <= 24 * 1024 * 1024, buffers.count < 8 || buffers[key] != nil else {
      throw Fault("TOO_LARGE")
    }
    buffers[key, default: ""].append(contentsOf: chunk)
    guard final, let completed = buffers.removeValue(forKey: key) else { return nil }
    bytes -= completed.utf8.count
    return (try object(completed), completed)
  }
}

final class Stream {
  let host: String
  let generation: String
  var socket: URLSessionWebSocketTask?
  var ready = false
  var openedSessionId: String?
  var openedScopes: [String]?
  var reader: Task<Void, Never>?
  var heartbeat: Task<Void, Never>?
  var renewal: Task<Void, Never>?
  var probeWrite: Task<Void, Never>?
  private var last = ProcessInfo.processInfo.systemUptime
  private var lastTick = ProcessInfo.processInfo.systemUptime
  private var probeAt: Double?
  private var probeId = 0
  private var replyTimeout = 18.0
  private(set) var workspaceWatch = false
  let parts = Parts()

  init(_ host: String, _ generation: String) {
    self.host = host
    self.generation = generation
  }

  func started(_ hello: Row, link: Bool, at time: Double = ProcessInfo.processInfo.systemUptime) {
    replyTimeout = link ? 30 : 18
    lastTick = time
    last = time
    probeAt = nil
    if let value = hello["workspaceWatch"] as? NSNumber {
      workspaceWatch = CFGetTypeID(value) == CFBooleanGetTypeID() && value.boolValue
    }
  }

  func watch(_ params: Row) throws -> Row {
    guard workspaceWatch else { throw Fault("UPGRADE") }
    let id = try params.int("watchId")
    guard (0...9_007_199_254_740_991).contains(id) else { throw Fault("INVALID") }
    if id == 0 { return ["type": "workspace_unwatch"] }
    let dir = try params.text("workdir")
    guard dir.utf8.count <= 4096, let paths = params["paths"] as? [String],
      paths.count <= 16, paths.allSatisfy({ $0.utf8.count <= 4096 })
    else { throw Fault("INVALID") }
    return ["type": "workspace_watch", "id": id, "workdir": dir, "paths": paths]
  }

  func received(_ frame: Row?, at time: Double = ProcessInfo.processInfo.systemUptime) {
    last = time
    // A busy inbound stream can coexist with a broken uplink.
    if let frame, probeAt != nil,
      frame["_tag"] as? String == "ServerProbeAck" || frame["type"] as? String == "probe_ack",
      (frame["probeId"] ?? frame["id"]) as? String == String(probeId)
    {
      probeAt = nil
    }
  }

  enum Tick: Equatable { case idle, probe(String), timeout }

  func tick(at time: Double, checkRoute: Bool = false) -> Tick {
    let resumed = time - lastTick >= 15
    lastTick = time
    if !resumed, let probeAt { return time - probeAt >= replyTimeout ? .timeout : .idle }
    guard resumed || checkRoute || time - last >= 5 else { return .idle }
    probeAt = time
    probeId += 1
    return .probe(String(probeId))
  }

  func cancel() {
    ready = false
    reader?.cancel()
    heartbeat?.cancel()
    renewal?.cancel()
    probeWrite?.cancel()
    socket?.cancel(with: .goingAway, reason: nil)
  }
}

extension Hub {
  func check(_ session: Stream) throws {
    if sessions[session.host] !== session { throw Fault("STALE") }
  }

  func close(_ id: String) {
    sessions.removeValue(forKey: id)?.cancel()
  }

  func ended(_ session: Stream, revoked: Bool = false) {
    guard sessions[session.host] === session else { return }
    let notify = session.ready
    close(session.host)
    if revoked { _ = try? forget(session.host, ignoreEnvironment: false) }
    if notify {
      let value = revoked ? "session_revoked" : "disconnected"
      emit?(
        "frame",
        ["id": session.host, "generation": session.generation, "frame": "{\"type\":\"\(value)\"}"])
    }
  }

  private func ensureStreamMatchesGrant(_ session: Stream, _ grant: Row) throws {
    if session.ready
      && (session.openedSessionId != (grant["sessionId"] as? String)
        || session.openedScopes != (grant["scopes"] as? [String]))
    {
      ended(session)
      throw Fault("STALE")
    }
  }

  func fresh(_ session: Stream, force: Bool = false, staleAccess: String? = nil) async throws -> Row {
    try check(session)
    let id = session.host
    let initial = try device(id)
    let cloudManaged = isCloudManaged(initial)
    let env = (initial["environmentId"] as? String) ?? ""
    let proof = (initial["proof"] as? String) ?? ""
    let rotationKey = cloudManaged ? "cloud:\(env):\(proof)" : id
    var waitedTag: String?
    while let current = rotations[rotationKey], current.tag != waitedTag {
      waitedTag = current.tag
      if current.hostId == id {
        _ = try await current.task.value
      } else {
        do {
          _ = try await current.task.value
        } catch let fault as Fault
          where fault.code == "REVOKED" || fault.code == "LOGIN" || fault.code == "APPROVAL"
        {
          throw fault
        } catch {
          // Sibling route transport/stale failure — let this route try its own base.
        }
      }
      try check(session)
      let refreshed = try device(id)
      if let g = refreshed["grant"] as? Row, try g.int("expires") > now() + 120,
        !force || (staleAccess != nil && g["access"] as? String != staleAccess)
      {
        try ensureStreamMatchesGrant(session, g)
        return refreshed
      }
    }
    try check(session)
    let host = try device(id)
    let previous = host["grant"] as? Row
    if let previous, try previous.int("expires") > now() + 120,
      !force || (staleAccess != nil && previous["access"] as? String != staleAccess)
    {
      try ensureStreamMatchesGrant(session, previous)
      return host
    }
    let tag = identifier()
    let task = Task { () throws -> Row in
      defer {
        if self.rotations[rotationKey]?.tag == tag {
          self.rotations.removeValue(forKey: rotationKey)
        }
      }
      let next: Row
      do {
        if cloudManaged {
          next = try await issueLink(host, session)
        } else {
          next = try await wire.issue(host, host.row("grant").text("access"), renew: true)
        }
      } catch let issue as Fault where issue.code == "REVOKED" || !cloudManaged && issue.code == "SESSION" {
        ended(session, revoked: true)
        throw Fault("REVOKED", issue.status)
      }
      guard devices[id]?["proof"] as? String == host["proof"] as? String else {
        throw Fault("STALE")
      }
      if !cloudManaged && previous?["sessionId"] as? String != next["sessionId"] as? String {
        throw Fault("MISMATCH")
      }
      try update { hosts, _ in
        hosts[id]?["grant"] = next
        if cloudManaged {
          for (oid, other) in hosts
          where oid != id && isCloudManaged(other)
            && other["environmentId"] as? String == env
            && other["proof"] as? String == proof
          {
            hosts[oid]?["grant"] = next
          }
        }
      }
      try check(session)
      try ensureStreamMatchesGrant(session, next)
      return try device(id)
    }
    rotations[rotationKey] = (tag: tag, hostId: id, task: task)
    defer { if rotations[rotationKey]?.tag == tag { rotations.removeValue(forKey: rotationKey) } }
    return try await task.value
  }

  private func ticket(_ host: Row) async throws -> String {
    try await wire.json(
      host.text("base"), "/api/v1/auth/ws-ticket", [:],
      key: Proof(stored: host.text("proof")), token: host.row("grant").text("access"),
      tlsFingerprint: try optTlsFingerprint(host)
    ).text("ticket")
  }

  func connect(_ id: String, _ generation: String) async throws -> Row {
    close(id)
    let session = Stream(id, generation)
    sessions[id] = session
    do {
      let initial = try device(id)
      let env = try initial.text("environmentId")
      let tlsFingerprint = try optTlsFingerprint(initial)
      var descriptor = try await wire.probe(
        initial.text("base"), expected: env, tlsFingerprint: tlsFingerprint)
      var host = try await fresh(session)
      let usedAccess = (host["grant"] as? Row)?["access"] as? String
      let auth: String
      do { auth = try await ticket(host) } catch let error as Fault where error.code == "SESSION" {
        try check(session)
        // Session expiry alone does not imply revocation of a direct grant.
        host = try await fresh(session, force: true, staleAccess: usedAccess)
        auth = try await ticket(host)
      }
      try check(session)
      let grant = try host.row("grant")
      let pin = try await wire.hostKey(host)
      try check(session)
      descriptor["hostKeyId"] = pin
      descriptor["subjectId"] = try Proof(stored: host.text("proof")).thumbprint
      let socket = try wire.socket(host, ticket: auth, tlsFingerprint: tlsFingerprint)
      session.socket = socket
      socket.resume()
      let timeout = Task {
        try await Task.sleep(nanoseconds: 14_000_000_000)
        socket.cancel(with: .goingAway, reason: nil)
      }
      defer { timeout.cancel() }
      let incoming = try await socket.receive()
      timeout.cancel()
      try check(session)
      guard case .string(let data) = incoming else { throw Fault("INVALID") }
      let hello = try object(data)
      guard try hello.text("type") == "hello", try hello.text("environmentId") == env,
        try hello.text("sessionId") == grant.text("sessionId")
      else { throw Fault("MISMATCH") }
      guard try hello.int("protocolVersion") == 1 else { throw Fault("UPGRADE") }
      for event in events {
        try await socket.send(.string(raw(["type": "listen", "event": event])))
      }
      try check(session)
      try update { hosts, _ in
        try bindIdentity(hosts, env, pin)
        hosts[id]?["hostKeyId"] = pin
        hosts[id]?["platform"] = descriptor["platform"]
        if !isCloudManaged(initial) { hosts[id]?["label"] = descriptor["label"] }
      }
      session.started(hello, link: initial["kind"] as? String == "link")
      descriptor["workspaceWatch"] = session.workspaceWatch
      session.openedSessionId = try grant.text("sessionId")
      session.openedScopes = grant["scopes"] as? [String]
      session.ready = true
      session.reader = Task { await receive(session, socket) }
      session.heartbeat = Task { await tick(session, socket) }
      descriptor["scopes"] = grant["scopes"]
      descriptor["capabilities"] = try await pushCapabilities(
        host, try descriptor.row("capabilities"))
      try check(session)
      return descriptor
    } catch {
      if sessions[id] === session { close(id) }
      throw error
    }
  }

  private func receive(_ session: Stream, _ socket: URLSessionWebSocketTask) async {
    do {
      while !Task.isCancelled {
        guard case .string(let text) = try await socket.receive() else { throw Fault("INVALID") }
        try check(session)
        let decoded = try session.parts.decode(text)
        session.received(decoded?.0)
        guard let (frame, data) = decoded else { continue }
        let type = frame["type"] as? String ?? ""
        if type == "session_revoked" {
          ended(session, revoked: frame["reason"] as? String != "session_expired")
          return
        }
        if type == "hello" { throw Fault("MISMATCH") }
        if shell.contains(type)
          || type == "workspace_activity" && session.workspaceWatch
          || type == "tauri_event" && events.contains(frame["event"] as? String ?? "")
        {
          emit?("frame", ["id": session.host, "generation": session.generation, "frame": data])
        }
      }
    } catch {
      let reason = socket.closeReason.map { String(decoding: $0, as: UTF8.self) }
      ended(session, revoked: socket.closeCode == .policyViolation && reason == "session_revoked")
    }
  }

  // A slow write or a lease renewal must not block the next deadline check.
  private func checkHeartbeat(_ session: Stream, _ socket: URLSessionWebSocketTask, checkRoute: Bool) {
    switch session.tick(at: ProcessInfo.processInfo.systemUptime, checkRoute: checkRoute) {
    case .idle: break
    case .timeout: ended(session)
    case .probe(let id):
      session.probeWrite?.cancel()
      session.probeWrite = Task {
        do {
          try Task.checkCancellation()
          try await socket.send(.string(raw([
            "_tag": "ServerProbe", "type": "probe", "probeId": id, "id": id,
          ])))
        } catch { if !Task.isCancelled { ended(session) } }
      }
    }
  }

  private func tick(_ session: Stream, _ socket: URLSessionWebSocketTask) async {
    do {
      while !Task.isCancelled {
        try await Task.sleep(nanoseconds: 5_000_000_000)
        try check(session)
        checkHeartbeat(session, socket, checkRoute: false)
        if session.ready && session.renewal == nil {
          session.renewal = Task {
            defer { session.renewal = nil }
            do {
              _ = try await fresh(session)
              await renewApple(session)
            } catch { ended(session) }
          }
        }
      }
    } catch { ended(session) }
  }

  func perform(_ action: String, _ params: Row, _ session: Stream) async throws -> Any {
    try check(session)
    guard let socket = session.socket else { throw Fault("STALE") }
    if action == "checkConnection" {
      checkHeartbeat(session, socket, checkRoute: true)
      return NSNull()
    }
    let resume: Int? = params["resumeFrom"] == nil ? nil : try params.int("resumeFrom")
    if let resume, resume < 0 { throw Fault("INVALID") }
    let all = params.flag("includeAll")
    if action == "ack" || action == "subscribe" || action == "workspaceWatch" || action == "reportView" {
      var frame: Row
      if action == "workspaceWatch" {
        frame = try session.watch(params)
      } else if action == "reportView" {
        let cid = (params["conversationId"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        if let cid, cid.utf8.count > 256 { throw Fault("INVALID") }
        frame = ["type": "report_view", "conversationId": cid as Any? ?? NSNull(), "viewing": cid != nil]
      } else if action == "ack" {
        frame = try ["type": "shell_ack", "sequence": params.int("sequence")]
      } else {
        frame = ["type": "subscribe_shell", "ackWindow": 16, "chunkBytes": 131072]
        if let resume {
          frame["resumeFrom"] = resume
          frame["afterSequence"] = resume
        }
        if all { frame["omitOlderSettled"] = false }
      }
      do { try await socket.send(.string(raw(frame))) } catch {
        ended(session)
        throw Fault("NETWORK")
      }
      try check(session)
      return NSNull()
    }
    let host = try await fresh(session)
    let token = try host.row("grant").text("access")
    var path = "/api/v1/shell"
    var payload: Row?
    if action == "shell" {
      var query = [String]()
      if let resume { query.append("resumeFrom=\(resume)") }
      if all { query.append("omitOlderSettled=false") }
      if !query.isEmpty { path += "?" + query.joined(separator: "&") }
    } else {
      path = "/api/v1/rpc"
      payload = try ["cmd": params.text("cmd"), "args": params.row("args")]
      if params["commandId"] != nil { payload?["commandId"] = try params.text("commandId") }
    }
    try check(session)
    do {
      let response = try await wire.request(
        host.text("base"), path, body: payload,
        key: Proof(stored: host.text("proof")), token: token, binary: payload != nil,
        tlsFingerprint: try optTlsFingerprint(host))
      try check(session)
      return response
    } catch let error as Fault where error.code == "SESSION" || error.code == "REVOKED" {
      try check(session)
      if (try? device(session.host).row("grant").text("access")) == token {
        let revoked = error.code == "REVOKED"
        if !revoked {
          // Invalidate only the bearer. A reconnect will rotate it without
          // replaying the failed RPC or changing the proof key.
          try update { hosts, _ in
            guard let currentHost = hosts[session.host],
              var grant = currentHost["grant"] as? Row,
              grant["access"] as? String == token
            else { return }
            grant["expires"] = 0
            hosts[session.host]?["grant"] = grant
            if isCloudManaged(currentHost) {
              let env = (currentHost["environmentId"] as? String) ?? ""
              let proof = (currentHost["proof"] as? String) ?? ""
              for (oid, other) in hosts
              where oid != session.host && isCloudManaged(other)
                && other["environmentId"] as? String == env
                && other["proof"] as? String == proof
              {
                if var siblingGrant = other["grant"] as? Row,
                  siblingGrant["access"] as? String == token
                {
                  siblingGrant["expires"] = 0
                  hosts[oid]?["grant"] = siblingGrant
                }
              }
            }
          }
        }
        ended(session, revoked: revoked)
        if revoked { throw Fault("REVOKED", error.status) }
      }
      throw error
    }
  }
}
