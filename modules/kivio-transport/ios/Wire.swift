import Foundation
import CryptoKit
import Darwin
import Network

func secureBase(_ input: String) throws -> String {
  var base = input.trimmingCharacters(in: .whitespacesAndNewlines)
  while base.hasSuffix("/") { base.removeLast() }
  guard base.lowercased().hasPrefix("https://"),
    !base.contains(where: { $0.isWhitespace || $0.asciiValue ?? 127 < 32 || "\\?#%@".contains($0) }
    ),
    var url = URLComponents(string: base), let host = url.host, !host.isEmpty,
    url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
    url.path == url.percentEncodedPath, !url.path.contains("//"),
    url.path.split(separator: "/").allSatisfy({ $0 != ".." && $0 != "." }),
    (1...65535).contains(url.port ?? 443)
  else { throw Fault("HTTPS") }
  url.scheme = "https"
  url.host = host.lowercased()
  if url.port == 443 { url.port = nil }
  guard let normalized = url.url?.absoluteString else { throw Fault("HTTPS") }
  return normalized
}

struct Raw { let value: String }

struct NetworkProxyConfig: Equatable {
  let mode: String
  let url: String
  let bypass: String

  static let system = NetworkProxyConfig(mode: "system", url: "", bypass: "")

  var row: Row { ["mode": mode, "url": url, "bypass": bypass] }

  static func from(_ row: Row) throws -> NetworkProxyConfig {
    let mode = (row["mode"] as? String ?? "system").trimmingCharacters(in: .whitespacesAndNewlines)
    guard ["system", "none", "custom"].contains(mode) else { throw Fault("INVALID") }
    let url = (row["url"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    let bypass = (row["bypass"] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    if mode == "custom", ParsedProxy.parse(url) == nil { throw Fault("INVALID") }
    return NetworkProxyConfig(mode: mode, url: url, bypass: bypass)
  }
}

struct ParsedProxy: Equatable {
  let scheme: String
  let host: String
  let port: UInt16
  let username: String?
  let password: String?

  static func parse(_ raw: String) -> ParsedProxy? {
    var trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    guard !trimmed.isEmpty,
      !trimmed.contains(where: { $0.isWhitespace || ($0.asciiValue ?? 127) < 32 || $0 == "?" || $0 == "#" })
    else { return nil }
    if trimmed.hasSuffix("/") { trimmed.removeLast() }
    guard let sep = trimmed.range(of: "://") else { return nil }
    let scheme = trimmed[..<sep.lowerBound].lowercased()
    guard ["http", "https", "socks5", "socks5h"].contains(scheme) else { return nil }
    var authority = String(trimmed[sep.upperBound...])
    guard !authority.isEmpty, !authority.contains("/") else { return nil }

    var username: String?
    var password: String?
    if let at = authority.lastIndex(of: "@") {
      let userInfo = String(authority[..<at])
      authority = String(authority[authority.index(after: at)...])
      guard !authority.isEmpty else { return nil }
      if let colon = userInfo.firstIndex(of: ":") {
        let uRaw = String(userInfo[..<colon])
        let pRaw = String(userInfo[userInfo.index(after: colon)...])
        guard let u = uRaw.removingPercentEncoding, let p = pRaw.removingPercentEncoding else { return nil }
        username = u
        password = p
      } else {
        guard let u = userInfo.removingPercentEncoding else { return nil }
        username = u
      }
    }

    let host: String
    let portStr: String
    if authority.hasPrefix("[") {
      guard let close = authority.firstIndex(of: "]") else { return nil }
      host = String(authority[authority.index(after: authority.startIndex)..<close]).lowercased()
      let rest = authority[authority.index(after: close)...]
      if rest.isEmpty {
        portStr = ""
      } else if rest.hasPrefix(":") {
        portStr = String(rest.dropFirst())
      } else {
        return nil
      }
      guard parseIPv6Bytes(host) != nil else { return nil }
    } else {
      if let colon = authority.lastIndex(of: ":") {
        host = String(authority[..<colon]).lowercased()
        portStr = String(authority[authority.index(after: colon)...])
      } else {
        host = authority.lowercased()
        portStr = ""
      }
      guard !host.isEmpty, !host.hasPrefix("."), !host.hasSuffix("."), !host.contains(".."),
        host.allSatisfy({ ("a"..."z").contains($0) || ("0"..."9").contains($0) || $0 == "." || $0 == "-" })
      else { return nil }
    }

    let defaultPort: UInt16 = scheme == "http" ? 80 : scheme == "https" ? 443 : 1080
    let port: UInt16
    if portStr.isEmpty {
      port = defaultPort
    } else {
      guard portStr.count <= 5, portStr.allSatisfy(\.isNumber),
        let parsed = Int(portStr), (1...65535).contains(parsed)
      else { return nil }
      port = UInt16(parsed)
    }
    return ParsedProxy(scheme: scheme, host: host, port: port, username: username, password: password)
  }
}

private func parseIPv4Bytes(_ input: String) -> [UInt8]? {
  var addr = in_addr()
  guard input.withCString({ inet_pton(AF_INET, $0, &addr) }) == 1 else { return nil }
  let val = UInt32(bigEndian: addr.s_addr)
  return [
    UInt8((val >> 24) & 0xff),
    UInt8((val >> 16) & 0xff),
    UInt8((val >> 8) & 0xff),
    UInt8(val & 0xff),
  ]
}

private func parseIPv6Bytes(_ input: String) -> [UInt8]? {
  var clean = input.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
  if clean.hasPrefix("[") && clean.hasSuffix("]") { clean = String(clean.dropFirst().dropLast()) }
  if let zone = clean.firstIndex(of: "%") { clean = String(clean[..<zone]) }
  var addr = in6_addr()
  guard clean.withCString({ inet_pton(AF_INET6, $0, &addr) }) == 1 else { return nil }
  return withUnsafeBytes(of: &addr) { Array($0) }
}

private func matchCIDR(_ ip: [UInt8], _ base: [UInt8], _ prefix: Int) -> Bool {
  guard ip.count == base.count, prefix >= 0, prefix <= ip.count * 8 else { return false }
  let fullBytes = prefix / 8
  let remBits = prefix % 8
  for i in 0..<fullBytes where ip[i] != base[i] { return false }
  if remBits > 0 {
    let mask = UInt8(0xff << (8 - remBits))
    if (ip[fullBytes] & mask) != (base[fullBytes] & mask) { return false }
  }
  return true
}

func isLoopbackHost(_ rawHost: String) -> Bool {
  var host = rawHost.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
  if host.hasPrefix("[") && host.hasSuffix("]") { host = String(host.dropFirst().dropLast()) }
  guard !host.isEmpty else { return false }
  if host == "localhost" || host.hasSuffix(".localhost") { return true }
  if let v4 = parseIPv4Bytes(host) { return v4[0] == 127 }
  if let v6 = parseIPv6Bytes(host) {
    if v6 == [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1] { return true }
    if v6.prefix(12) == [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0xff, 0xff] && v6[12] == 127 { return true }
  }
  return false
}

func shouldBypassProxy(_ rawHost: String?, bypass: String) -> Bool {
  guard let rawHost else { return false }
  var host = rawHost.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
  if host.hasPrefix("[") && host.hasSuffix("]") { host = String(host.dropFirst().dropLast()) }
  guard !host.isEmpty else { return false }
  if isLoopbackHost(host) { return true }

  let rules = bypass.split(whereSeparator: { $0 == "," || $0 == ";" || $0.isWhitespace })
    .map { $0.lowercased() }
  guard !rules.isEmpty else { return false }

  let hostV4 = parseIPv4Bytes(host)
  let hostV6 = hostV4 == nil ? parseIPv6Bytes(host) : nil

  for rawRule in rules {
    if rawRule == "*" { return true }
    if let slash = rawRule.firstIndex(of: "/") {
      let addr = String(rawRule[..<slash])
      let prefixStr = String(rawRule[rawRule.index(after: slash)...])
      guard let prefix = Int(prefixStr) else { continue }
      if let v4 = hostV4, let base = parseIPv4Bytes(addr), matchCIDR(v4, base, prefix) { return true }
      if let v6 = hostV6, let base = parseIPv6Bytes(addr), matchCIDR(v6, base, prefix) { return true }
      continue
    }
    var rule = rawRule
    if rule.hasPrefix("[") && rule.hasSuffix("]") {
      rule = String(rule.dropFirst().dropLast())
    } else if !rule.contains("::"), let colon = rule.firstIndex(of: ":") {
      let suffix = rule[rule.index(after: colon)...]
      if !suffix.isEmpty && suffix.allSatisfy(\.isNumber) { rule = String(rule[..<colon]) }
    }
    if rule.hasPrefix("*.") {
      let suffix = String(rule.dropFirst())
      if suffix.count > 1 && host.hasSuffix(suffix) { return true }
    } else if rule.hasPrefix(".") {
      let bare = String(rule.dropFirst())
      if !bare.isEmpty && (host == bare || host.hasSuffix(rule)) { return true }
    } else if host == rule {
      return true
    }
  }
  return false
}

class Wire: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
  private let proxyLock = NSLock()
  private var proxyConfig: NetworkProxyConfig
  private var parsedProxy: ParsedProxy?
  private var activeSession: URLSession?
  private var directSession: URLSession?

  init(proxy: NetworkProxyConfig = .system) {
    self.proxyConfig = proxy
    self.parsedProxy = proxy.mode == "custom" ? ParsedProxy.parse(proxy.url) : nil
    super.init()
  }

  func currentProxy() -> NetworkProxyConfig {
    proxyLock.lock()
    defer { proxyLock.unlock() }
    return proxyConfig
  }

  func configureProxy(_ next: NetworkProxyConfig) throws {
    let parsed: ParsedProxy?
    if next.mode == "custom" {
      guard let p = ParsedProxy.parse(next.url) else { throw Fault("INVALID") }
      parsed = p
    } else {
      parsed = nil
    }
    proxyLock.lock()
    let oldActive = activeSession
    let oldDirect = directSession
    proxyConfig = next
    parsedProxy = parsed
    activeSession = nil
    directSession = nil
    proxyLock.unlock()
    oldActive?.finishTasksAndInvalidate()
    oldDirect?.finishTasksAndInvalidate()
  }

  private func baseConfiguration() -> URLSessionConfiguration {
    let config = URLSessionConfiguration.ephemeral
    config.httpCookieStorage = nil
    config.httpShouldSetCookies = false
    config.urlCache = nil
    config.urlCredentialStorage = nil
    config.requestCachePolicy = .reloadIgnoringLocalCacheData
    config.timeoutIntervalForRequest = 30
    config.timeoutIntervalForResource = 40
    config.waitsForConnectivity = false
    return config
  }

  private func makeSession(config: NetworkProxyConfig, parsed: ParsedProxy?, forceDirect: Bool) -> URLSession {
    let cfg = baseConfiguration()
    if forceDirect || config.mode == "none" {
      cfg.connectionProxyDictionary = [:]
    } else if config.mode == "custom", let p = parsed {
      if #available(iOS 17.0, macOS 14.0, *), let port = NWEndpoint.Port(rawValue: p.port) {
        let endpoint = NWEndpoint.hostPort(host: NWEndpoint.Host(p.host), port: port)
        let proxy: ProxyConfiguration
        switch p.scheme {
        case "https":
          proxy = ProxyConfiguration(httpCONNECTProxy: endpoint, tlsOptions: NWProtocolTLS.Options())
        case "socks5", "socks5h":
          proxy = ProxyConfiguration(socksv5Proxy: endpoint)
        default:
          proxy = ProxyConfiguration(httpCONNECTProxy: endpoint, tlsOptions: nil)
        }
        if let user = p.username, !user.isEmpty {
          proxy.applyCredential(username: user, password: p.password ?? "")
        }
        cfg.proxyConfigurations = [proxy]
      } else {
        var dict: [AnyHashable: Any] = [:]
        if p.scheme == "socks5" || p.scheme == "socks5h" {
          dict["SOCKSEnable"] = 1
          dict["SOCKSProxy"] = p.host
          dict["SOCKSPort"] = Int(p.port)
          if let user = p.username, !user.isEmpty {
            dict["SOCKSUser"] = user
            dict["SOCKSPass"] = p.password ?? ""
          }
        } else {
          dict["HTTPEnable"] = 1
          dict["HTTPProxy"] = p.host
          dict["HTTPPort"] = Int(p.port)
          dict["HTTPSEnable"] = 1
          dict["HTTPSProxy"] = p.host
          dict["HTTPSPort"] = Int(p.port)
          if let user = p.username, !user.isEmpty {
            dict["HTTPProxyUsername"] = user
            dict["HTTPProxyPassword"] = p.password ?? ""
          }
        }
        cfg.connectionProxyDictionary = dict
      }
    }
    return URLSession(configuration: cfg, delegate: self, delegateQueue: nil)
  }

  private func session(for url: URL) -> URLSession {
    proxyLock.lock()
    defer { proxyLock.unlock() }
    if proxyConfig.mode == "custom", shouldBypassProxy(url.host, bypass: proxyConfig.bypass) {
      if let directSession { return directSession }
      let created = makeSession(config: proxyConfig, parsed: nil, forceDirect: true)
      directSession = created
      return created
    }
    if let activeSession { return activeSession }
    let created = makeSession(config: proxyConfig, parsed: parsedProxy, forceDirect: false)
    activeSession = created
    return created
  }

  func close() {
    proxyLock.lock()
    let oldActive = activeSession
    let oldDirect = directSession
    activeSession = nil
    directSession = nil
    proxyLock.unlock()
    oldActive?.invalidateAndCancel()
    oldDirect?.invalidateAndCancel()
  }

  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    didReceive challenge: URLAuthenticationChallenge,
    completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
  ) {
    if challenge.protectionSpace.isProxy(), challenge.previousFailureCount == 0 {
      proxyLock.lock()
      let creds = parsedProxy
      proxyLock.unlock()
      if let user = creds?.username, !user.isEmpty {
        completionHandler(
          .useCredential,
          URLCredential(user: user, password: creds?.password ?? "", persistence: .none))
        return
      }
    }
    completionHandler(.performDefaultHandling, nil)
  }

  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse,
    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void
  ) {
    completionHandler(nil)
  }

  private func fault(_ status: Int, _ body: String, _ link: Bool, retryAfter: Int? = nil) -> Fault {
    let response = try? object(body)
    let code = response?["error"] as? String ?? ""
    let reason = response?["reason"] as? String
    if (300...399).contains(status) { return Fault("REDIRECT", status) }
    if status == 407 { return Fault("PROXY_AUTH", status) }
    if status >= 500 || status == 408 {
      return Fault("NETWORK", status, retryAfter: status == 503 ? retryAfter : nil)
    }
    if (status == 409 && ["Run already finished", "This request is no longer pending", "Request expired"].contains(code))
      || (status == 400 && code == "The requested automation run is no longer active")
    { return Fault("STALE_RUN", status) }
    if status == 400 && code == "Command previously rejected" { return Fault("REQUEST_REJECTED", status) }
    if status == 409 { return Fault("CONFLICT", status) }
    if status == 429 { return Fault("RATE_LIMITED", status, retryAfter: retryAfter) }
    if response?["dpopFailureReason"] as? String == "clock_skew" { return Fault("CLOCK", status) }
    if reason == "environment_link_not_found" || code == "session_revoked" {
      return Fault("REVOKED", status)
    }
    if ["session_expired_or_revoked", "invalid_or_expired_token", "session_expired"].contains(code)
    {
      return Fault("SESSION", status)
    }
    let reasons = [
      "invalid_dpop_proof": "PROOF", "invalid_dpop": "PROOF", "authorization_pending": "PENDING",
      "slow_down": "SLOW", "approval_pending": "APPROVAL", "invalid_credential": "PAIRING",
      "already_used": "PAIRING",
      "expired_token": "EXPIRED", "access_denied": "DENIED",
    ]
    if let known = reasons[code] { return Fault(known, status) }
    if link && (status == 401 || code == "invalid_grant") { return Fault("LOGIN", status) }
    if status == 401 { return Fault("DENIED", status) }
    return Fault(
      [400, 403, 422].contains(status) && !code.isEmpty ? "REJECTED" : "INVALID", status)
  }

  func request(
    _ base: String, _ path: String, body: Row? = nil, key: Proof? = nil, token: String? = nil,
    link: Bool = false, binary: Bool = false, timeout: Double = 30
  ) async throws -> Raw {
    guard let url = URL(string: base + path), url.scheme == "https" else { throw Fault("HTTPS") }
    var request = URLRequest(url: url, timeoutInterval: timeout)
    request.setValue("1", forHTTPHeaderField: "X-Remote-Client")
    request.setValue("application/json", forHTTPHeaderField: "Accept")
    request.httpMethod = body == nil ? "GET" : "POST"
    if let token {
      request.setValue((link ? "Bearer " : "DPoP ") + token, forHTTPHeaderField: "Authorization")
    }
    if let key {
      request.setValue(
        try key.sign(url, method: body == nil ? "GET" : "POST", token: token),
        forHTTPHeaderField: "DPoP")
    }
    if let body {
      let data = try JSONSerialization.data(
        withJSONObject: body, options: [.withoutEscapingSlashes])
      guard data.count <= 16 * 1024 * 1024 else { throw Fault("TOO_LARGE") }
      request.httpBody = data
      request.setValue("application/json", forHTTPHeaderField: "Content-Type")
    }
    let (data, reply) = try await session(for: url).data(for: request)
    guard let http = reply as? HTTPURLResponse else { throw Fault("NETWORK") }
    if !(200...299).contains(http.statusCode) {
      let retryAfter = parseRetryAfterSeconds(http.value(forHTTPHeaderField: "Retry-After"))
      throw fault(
        http.statusCode, String(decoding: data.prefix(65536), as: UTF8.self), link,
        retryAfter: retryAfter)
    }
    guard data.count <= 32 * 1024 * 1024 else { throw Fault("TOO_LARGE") }
    if binary && http.mimeType == "application/octet-stream" {
      return try Raw(value: raw(["__rawBase64": data.base64EncodedString()]))
    }
    guard http.mimeType == "application/json", let value = String(data: data, encoding: .utf8),
      !value.isEmpty
    else { throw Fault("INVALID") }
    return Raw(value: value)
  }

  func json(
    _ base: String, _ path: String, _ body: Row? = nil, key: Proof? = nil, token: String? = nil,
    link: Bool = false, timeout: Double = 30
  ) async throws -> Row {
    try await object(
      request(base, path, body: body, key: key, token: token, link: link, timeout: timeout).value)
  }

  func probe(_ base: String, expected: String? = nil) async throws -> Row {
    let desc = try await json(base, "/api/v1/descriptor")
    let env = try desc.text("environmentId")
    if let expected, expected != env { throw Fault("MISMATCH") }
    guard try desc.int("protocolVersion") == 1 else { throw Fault("UPGRADE") }
    let platform = try desc.row("platform")
    return try [
      "environmentId": env, "serverVersion": desc.text("serverVersion"),
      "label": desc.text("label"),
      "protocolVersion": 1, "capabilities": desc.row("capabilities"),
      "platform": [
        "os": platform.text("os"), "arch": platform.text("arch"),
        "machine": platform["machine"] as? String ?? "",
      ],
    ]
  }

  // Read the Host's persisted public signing key over the authorized route.
  // This works without enabling notifications, and never registers a device.
  func hostKey(_ host: Row) async throws -> String? {
    let grant = try host.row("grant")
    guard (grant["scopes"] as? [String])?.contains("environment:full") == true else { return nil }
    let answer = try await json(
      host.text("base"), "/api/v1/rpc", ["cmd": "device_push_key", "args": Row()],
      key: Proof(stored: host.text("proof")), token: grant.text("access"))
    let key = try answer.text("publicKey")
    let encoded = key.replacingOccurrences(of: "-", with: "+").replacingOccurrences(of: "_", with: "/")
    guard key.utf8.count == 87, let bytes = Data(base64Encoded: encoded + "="),
      bytes.encoded == key, (try? P256.Signing.PublicKey(x963Representation: bytes)) != nil
    else { throw Fault("MISMATCH") }
    return "p256:" + key.digest
  }

  func issue(_ host: Row, _ credential: String, renew: Bool = false) async throws -> Row {
    let access = "urn:ietf:params:oauth:token-type:access_token"
    let grant = try await json(
      host.text("base"), "/oauth/token",
      [
        "grant_type": renew
          ? "urn:kivio:params:oauth:grant-type:dpop-renewal"
          : "urn:ietf:params:oauth:grant-type:token-exchange",
        "subject_token_type": renew
          ? access : "urn:kivio:params:oauth:token-type:environment-bootstrap",
        "subject_token": credential, "requested_token_type": access, "client_label": "Kivio Mobile",
        "client_device_type": "phone", "client_os": "ios",
      ], key: Proof(stored: host.text("proof")), token: renew ? credential : nil)
    let ttl = try grant.int("expires_in")
    guard try grant.text("token_type") == "DPoP", (1...86400).contains(ttl) else {
      throw Fault("INVALID")
    }
    return try [
      "access": grant.text("access_token"), "expires": now() + ttl,
      "sessionId": grant.text("sessionId"),
      "scopes": grant.text("scope").split(separator: " ").map(String.init),
    ]
  }

  func socket(_ host: Row, ticket: String) throws -> URLSessionWebSocketTask {
    guard var target = try URLComponents(string: host.text("base") + "/ws/v1"), let url = target.url
    else { throw Fault("HTTPS") }
    let proof = try Proof(stored: host.text("proof")).sign(url, method: "GET", token: ticket)
    target.scheme = "wss"
    target.queryItems = ["ticket": ticket, "dpop": proof, "ackWindow": "16", "frameParts": "1"].map
    { URLQueryItem(name: $0.key, value: $0.value) }
    guard let address = target.url else { throw Fault("INVALID") }
    let task = session(for: address).webSocketTask(with: address)
    task.maximumMessageSize = 24 * 1024 * 1024
    return task
  }

  func fetchPreview(_ base: String, _ path: String, timeout: Double = 30) async throws -> String {
    guard path.hasPrefix("/api/v1/preview/signed/"),
      !path.contains(where: { $0.isWhitespace || ($0.asciiValue ?? 127) < 32 }),
      let url = URL(string: base + path), url.scheme == "https"
    else { throw Fault("INVALID") }
    var request = URLRequest(url: url, timeoutInterval: timeout)
    request.setValue("1", forHTTPHeaderField: "X-Remote-Client")
    request.setValue("text/html, text/plain, */*", forHTTPHeaderField: "Accept")
    request.httpMethod = "GET"
    let (data, reply) = try await session(for: url).data(for: request)
    guard let http = reply as? HTTPURLResponse else { throw Fault("NETWORK") }
    if http.statusCode == 407 { throw Fault("PROXY_AUTH", 407) }
    if (300...399).contains(http.statusCode) { throw Fault("REDIRECT", http.statusCode) }
    let retryAfter = parseRetryAfterSeconds(http.value(forHTTPHeaderField: "Retry-After"))
    if http.statusCode == 429 { throw Fault("RATE_LIMITED", 429, retryAfter: retryAfter) }
    guard (200...299).contains(http.statusCode) else {
      throw Fault("NETWORK", http.statusCode, retryAfter: http.statusCode == 503 ? retryAfter : nil)
    }
    guard data.count <= 16 * 1024 * 1024, let text = String(data: data, encoding: .utf8)
    else { throw Fault("TOO_LARGE") }
    return text
  }

  func testProxy(_ candidate: NetworkProxyConfig, target: String) async throws -> Int {
    if candidate.mode == "custom", ParsedProxy.parse(candidate.url) == nil { throw Fault("INVALID") }
    guard let url = URL(string: target), url.scheme == "https", url.host != nil else {
      throw Fault("HTTPS")
    }
    let probeWire = Wire(proxy: candidate)
    defer { probeWire.close() }
    var request = URLRequest(url: url, timeoutInterval: 15)
    request.setValue("1", forHTTPHeaderField: "X-Remote-Client")
    request.httpMethod = "GET"
    let start = DispatchTime.now().uptimeNanoseconds
    let (_, reply) = try await probeWire.session(for: url).data(for: request)
    let elapsed = Int((DispatchTime.now().uptimeNanoseconds &- start) / 1_000_000)
    guard let http = reply as? HTTPURLResponse else { throw Fault("NETWORK") }
    if http.statusCode == 407 { throw Fault("PROXY_AUTH", 407) }
    let retryAfter = parseRetryAfterSeconds(http.value(forHTTPHeaderField: "Retry-After"))
    if http.statusCode == 429 { throw Fault("RATE_LIMITED", 429, retryAfter: retryAfter) }
    guard (200...299).contains(http.statusCode) else {
      throw Fault("NETWORK", http.statusCode, retryAfter: http.statusCode == 503 ? retryAfter : nil)
    }
    return max(1, elapsed)
  }
}

func parseRetryAfterSeconds(_ raw: String?) -> Int? {
  guard let text = raw?.trimmingCharacters(in: .whitespacesAndNewlines),
    !text.isEmpty, text.count <= 6, text.allSatisfy(\.isNumber),
    let secs = Int(text), secs > 0
  else { return nil }
  return min(secs, 300)
}
