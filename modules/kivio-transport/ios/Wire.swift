import Foundation
import CryptoKit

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
class Wire: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
  private lazy var client: URLSession = {
    let config = URLSessionConfiguration.ephemeral
    config.httpCookieStorage = nil
    config.httpShouldSetCookies = false
    config.urlCache = nil
    config.urlCredentialStorage = nil
    config.requestCachePolicy = .reloadIgnoringLocalCacheData
    config.timeoutIntervalForRequest = 30
    config.timeoutIntervalForResource = 40
    config.waitsForConnectivity = false
    return URLSession(configuration: config, delegate: self, delegateQueue: nil)
  }()

  func close() { client.invalidateAndCancel() }

  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse,
    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void
  ) {
    completionHandler(nil)
  }

  private func fault(_ status: Int, _ body: String, _ link: Bool) -> Fault {
    let response = try? object(body)
    let code = response?["error"] as? String ?? ""
    let reason = response?["reason"] as? String
    if (300...399).contains(status) { return Fault("REDIRECT", status) }
    if status >= 500 || status == 408 { return Fault("NETWORK", status) }
    if (status == 409 && ["Run already finished", "This request is no longer pending", "Request expired"].contains(code))
      || (status == 400 && code == "The requested automation run is no longer active")
    { return Fault("STALE_RUN", status) }
    if status == 400 && code == "Command previously rejected" { return Fault("REQUEST_REJECTED", status) }
    if status == 409 { return Fault("CONFLICT", status) }
    if status == 429 { return Fault("RATE_LIMITED", status) }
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
    let (data, reply) = try await client.data(for: request)
    guard let http = reply as? HTTPURLResponse else { throw Fault("NETWORK") }
    if !(200...299).contains(http.statusCode) {
      throw fault(http.statusCode, String(decoding: data.prefix(65536), as: UTF8.self), link)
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
    let task = client.webSocketTask(with: address)
    task.maximumMessageSize = 24 * 1024 * 1024
    return task
  }
}
