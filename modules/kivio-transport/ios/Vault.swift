import CryptoKit
import Darwin
import Foundation

typealias Row = [String: Any]
struct Fault: Error {
  let code: String
  let status: Int
  let retryAfter: Int?
  init(_ code: String, _ status: Int = 0, retryAfter: Int? = nil) {
    self.code = code
    self.status = status
    self.retryAfter = retryAfter
  }
}
func identifier() -> String { UUID().uuidString.lowercased() }
func now() -> Int { Int(Date().timeIntervalSince1970) }
func raw(_ value: Any) throws -> String {
  let bytes = try JSONSerialization.data(
    withJSONObject: value, options: [.fragmentsAllowed, .withoutEscapingSlashes])
  return String(decoding: bytes, as: UTF8.self)
}
func object(_ input: String) throws -> Row {
  guard let row = try JSONSerialization.jsonObject(with: Data(input.utf8)) as? Row else {
    throw Fault("INVALID")
  }
  return row
}
extension Dictionary where Key == String, Value == Any {
  func text(_ name: String) throws -> String {
    guard let value = self[name] as? String,
      !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    else { throw Fault("INVALID") }
    return value
  }
  func int(_ name: String) throws -> Int {
    guard let value = self[name] as? NSNumber, CFGetTypeID(value) != CFBooleanGetTypeID(),
      value.doubleValue == Double(value.intValue)
    else { throw Fault("INVALID") }
    return value.intValue
  }
  func row(_ name: String) throws -> Row {
    guard let value = self[name] as? Row else { throw Fault("INVALID") }
    return value
  }
  func flag(_ name: String) -> Bool { self[name] as? Bool == true }
}
extension Data {
  var encoded: String {
    base64EncodedString().replacingOccurrences(of: "=", with: "")
      .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "+", with: "-")
  }
}
extension String {
  var digest: String { Data(SHA256.hash(data: Data(utf8))).encoded }
}

// All access is serialized by the transport actor. No OS keychain, backup or shared defaults.
struct Vault {
  let root: URL
  init(directory: URL? = nil) {
    let base =
      directory
      ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
    root = base.appendingPathComponent("KivioTransport", isDirectory: true)
  }

  private func exclude(_ path: URL) throws {
    var target = path
    var values = URLResourceValues()
    values.isExcludedFromBackup = true
    try target.setResourceValues(values)
    #if os(iOS)
      try FileManager.default.setAttributes(
        [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication],
        ofItemAtPath: path.path)
    #endif
  }

  private func authLocation(_ name: String) throws -> URL {
    let dir = root.appendingPathComponent("auth", isDirectory: true)
    for folder in [root, dir] {
      try FileManager.default.createDirectory(
        at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
      guard chmod(folder.path, 0o700) == 0 else { throw Fault("STORAGE") }
      try exclude(folder)
    }
    return dir.appendingPathComponent(name + ".json")
  }

  private func location(_ key: String?) throws -> URL {
    guard let key else { return try authLocation("authorizations") }
    let dir = root.appendingPathComponent("data", isDirectory: true)
    for folder in [root, dir] {
      try FileManager.default.createDirectory(
        at: folder, withIntermediateDirectories: true, attributes: [.posixPermissions: 0o700])
      guard chmod(folder.path, 0o700) == 0 else { throw Fault("STORAGE") }
      try exclude(folder)
    }
    return dir.appendingPathComponent(key.digest + ".json")
  }

  private func readFile(_ file: URL) throws -> String? {
    do {
      if !FileManager.default.fileExists(atPath: file.path) { return nil }
      guard chmod(file.path, 0o600) == 0 else { throw Fault("STORAGE") }
      return try String(contentsOf: file, encoding: .utf8)
    } catch { throw Fault("STORAGE") }
  }

  private func writeFile(_ value: String?, to file: URL) throws {
    do {
      let dir = file.deletingLastPathComponent()
      let tmp = file.appendingPathExtension("new")
      _ = unlink(tmp.path)
      if let value {
        let fd = open(tmp.path, O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW, 0o600)
        guard fd >= 0 else { throw Fault("STORAGE") }
        defer {
          close(fd)
          unlink(tmp.path)
        }
        try exclude(tmp)
        try Data(value.utf8).withUnsafeBytes { bytes in
          var position = 0
          while position < bytes.count {
            let n = Darwin.write(
              fd, bytes.baseAddress!.advanced(by: position), bytes.count - position)
            if n < 0 && errno == EINTR { continue }
            guard n > 0 else { throw Fault("STORAGE") }
            position += n
          }
        }
        guard fsync(fd) == 0, rename(tmp.path, file.path) == 0 else { throw Fault("STORAGE") }
      } else if unlink(file.path) != 0 && errno != ENOENT {
        throw Fault("STORAGE")
      }
      let parent = open(dir.path, O_RDONLY)
      guard parent >= 0 else { throw Fault("STORAGE") }
      defer { close(parent) }
      guard fsync(parent) == 0 else { throw Fault("STORAGE") }
    } catch { throw Fault("STORAGE") }
  }

  func read(_ key: String? = nil) throws -> String? {
    try readFile(try location(key))
  }

  func write(_ value: String?, key: String? = nil) throws {
    try writeFile(value, to: try location(key))
  }

  func readAuthFile(_ name: String) throws -> String? {
    try readFile(try authLocation(name))
  }

  func writeAuthFile(_ name: String, value: String?) throws {
    try writeFile(value, to: try authLocation(name))
  }
}

struct Proof {
  private let key: P256.Signing.PrivateKey
  let jwk: [String: String]
  let thumbprint: String
  let verification: String

  init(stored: String? = nil) throws {
    if let stored {
      guard let data = Data(base64Encoded: stored) else { throw Fault("STORAGE") }
      key = try P256.Signing.PrivateKey(rawRepresentation: data)
    } else {
      key = P256.Signing.PrivateKey()
    }
    let point = key.publicKey.x963Representation
    let x = point.subdata(in: 1..<33).encoded
    let y = point.subdata(in: 33..<65).encoded
    jwk = ["crv": "P-256", "kty": "EC", "x": x, "y": y]
    let canonical = try JSONSerialization.data(
      withJSONObject: jwk, options: [.sortedKeys, .withoutEscapingSlashes])
    let hash = Data(SHA256.hash(data: canonical))
    thumbprint = hash.encoded
    let alphabet = Array("ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_")
    let code = Array("23456789ABCDEFGHJKLMNPQRSTUVWXYZ")
    let letters = thumbprint.prefix(8).map { code[(alphabet.firstIndex(of: $0) ?? 0) % 32] }
    verification = String(letters.prefix(4)) + "-" + String(letters.suffix(4))
  }

  var stored: String { key.rawRepresentation.base64EncodedString() }

  func sign(_ url: URL, method: String, token: String?) throws -> String {
    guard var target = URLComponents(url: url, resolvingAgainstBaseURL: false) else {
      throw Fault("HTTPS")
    }
    target.query = nil
    target.fragment = nil
    guard let htu = target.string else { throw Fault("HTTPS") }
    let header: Row = ["typ": "dpop+jwt", "alg": "ES256", "jwk": jwk]
    var payload: Row = ["htu": htu, "htm": method, "iat": now(), "jti": identifier()]
    if let token { payload["ath"] = token.digest }
    let input = try Data(raw(header).utf8).encoded + "." + Data(raw(payload).utf8).encoded
    return input + "." + (try key.signature(for: Data(input.utf8))).rawRepresentation.encoded
  }
}
