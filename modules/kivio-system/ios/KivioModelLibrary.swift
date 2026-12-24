import Foundation

/// Stored in a single, device-only Keychain item. The public catalog is projected
/// explicitly, so neither credentials nor the raw Keychain record reach JS.
struct KivioModelLibrary: Codable {
  enum Issue: Error { case invalid, missing, changed }
  static func decisionsOnly(_ model: String) -> Bool {
    let tail = model.components(separatedBy: "/").last ?? ""
    let slug = tail.components(separatedBy: ":").first ?? ""
    return slug.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() == "gpt-6-luna"
  }
  struct Entry: Codable {
    var canGenerate: Bool { !KivioModelLibrary.decisionsOnly(model) }
    let id: String
    let model: String
    let levels: String
  }
  struct Group: Codable {
    let id: String
    let name: String
    let base: String
    let key: String
    let entries: [Entry]
  }
  struct Connection {
    let base: String
    let key: String
  }
  private struct Legacy: Decodable {
    let base: String
    let key: String
    let model: String
    let decision: String
    let enabled: Bool
    let levels: String?
    let light: String?
    let lightLevels: String?
    let lightOff: Bool?
  }
  private struct ModelInput: Decodable {
    let model: String
    let levels: String?
  }
  private struct PublicGroup: Encodable {
    let id: String
    let name: String
    let base: String
    let entries: [Entry]
  }
  private var groups: [Group] = []
  private var chat = ""
  private var decision = ""
  private var light = ""
  private var lightOff = false
  private var enabled = false
  private var revision = "initial"

  static func decode(_ data: Data) throws -> Self {
    let decoder = JSONDecoder()
    if var decoded = try? decoder.decode(Self.self, from: data) {
      decoded.repairRoles()
      return decoded
    }
    let old = try decoder.decode(Legacy.self, from: data)
    var library = Self()
    var entries: [Entry] = []
    func register(_ model: String, _ levels: String?) -> String {
      guard !model.isEmpty else { return "" }
      if let existing = entries.first(where: { $0.model == model }) { return existing.id }
      // Deterministic until the first new write, even after restarting the app.
      let id = "legacy-\(entries.count)"
      entries.append(Entry(id: id, model: model, levels: levels ?? ""))
      return id
    }
    library.chat = register(old.model, old.levels)
    library.light = register(old.light ?? "", old.lightLevels)
    library.decision = register(old.decision, nil)
    library.lightOff = old.lightOff == true
    library.enabled = old.enabled
    let name = URLComponents(string: old.base)?.host ?? old.base
    library.groups = [Group(id: "legacy", name: name, base: old.base, key: old.key, entries: entries)]
    library.repairRoles()
    return library
  }

  // Previously a decisions-only model could become the first chat assignment.
  // Leave its group intact, but never silently switch servers or disclose a new prompt.
  private mutating func repairRoles() {
    if find(chat)?.entry.canGenerate != true { chat = ""; enabled = false }
    if find(decision) == nil { decision = "" }
    if !light.isEmpty, find(light)?.entry.canGenerate != true { light = ""; lightOff = true }
  }

  private func find(_ id: String) -> (group: Group, entry: Entry)? {
    guard !id.isEmpty else { return nil }
    for group in groups {
      if let entry = group.entries.first(where: { $0.id == id }) { return (group, entry) }
    }
    return nil
  }

  func settings(edited: String? = nil) throws -> [String: String] {
    let safe = groups.map { PublicGroup(id: $0.id, name: $0.name, base: $0.base, entries: $0.entries) }
    let data = try JSONEncoder().encode(safe)
    let main = find(chat)
    let fast = find(decision)
    let small = find(light)
    var result = [
      "support": "rust", "catalog": String(decoding: data, as: UTF8.self), "revision": revision,
      "chatId": chat, "decisionId": decision, "lightId": light, "lightOff": lightOff ? "yes" : "no",
      "enabled": enabled ? "yes" : "no",
      "base": main?.group.base ?? "", "model": main?.entry.model ?? "",
      "levels": main?.entry.levels ?? "", "decision": fast?.entry.model ?? "",
      "lightBase": small?.group.base ?? "", "light": small?.entry.model ?? "",
      "lightLevels": small?.entry.levels ?? ""
    ]
    if let edited { result["edited"] = edited }
    return result
  }

  func connection(_ input: [String: String]) throws -> Connection {
    let base = (input["base"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    guard base.utf8.count <= 2048, base.hasPrefix("https://"),
          let parts = URLComponents(string: base), parts.scheme == "https",
          let host = parts.host, !host.isEmpty, parts.user == nil, parts.password == nil,
          parts.query == nil, parts.fragment == nil, !base.contains("\\"),
          parts.url?.absoluteString == base, !base.hasSuffix("/"),
          !parts.path.split(separator: "/").contains(where: { $0 == ".." || $0 == "." }),
          parts.percentEncodedPath == parts.path else { throw Issue.invalid }
    var key = input["key"] ?? ""
    if key.isEmpty {
      guard let id = input["group"], let saved = groups.first(where: { $0.id == id }),
            saved.base == base, input["revision"] == revision else { throw Issue.missing }
      key = saved.key
    }
    guard !key.isEmpty, key.utf8.count <= 8192, key.utf8.allSatisfy({ (33...126).contains($0) }),
          !base.contains(key) else { throw Issue.invalid }
    return Connection(base: base, key: key)
  }

  private mutating func changeGroup(_ input: [String: String]) throws -> String? {
    let id = input["group"] ?? ""
    let index = groups.firstIndex(where: { $0.id == id })
    guard id.isEmpty || index != nil else { throw Issue.missing }
    let hadModels = groups.contains { group in group.entries.contains(where: { $0.canGenerate }) }
    var edited: String?
    if input["action"] == "remove" {
      guard let index else { throw Issue.invalid }
      groups.remove(at: index)
    } else {
      let origin = try connection(input)
      let name = (input["name"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
      guard !name.isEmpty, name.count <= 80, !name.contains(origin.key),
            name.rangeOfCharacter(from: .controlCharacters) == nil,
            index != nil || groups.count < 64,
            let encoded = input["entries"], encoded.utf8.count <= 256 * 1024 else { throw Issue.invalid }
      let items = try JSONDecoder().decode([ModelInput].self, from: Data(encoded.utf8))
      guard items.count <= 256 else { throw Issue.invalid }
      let previous = index.map { groups[$0] }
      let sameEndpoint = previous?.base == origin.base
      let keepIds = sameEndpoint && previous?.key == origin.key
      var replacements: [String: String] = [:]
      var entries: [Entry] = []
      var seen = Set<String>()
      for entry in items {
        let model = entry.model
        guard !model.isEmpty, model.utf8.count <= 256, !model.contains(origin.key),
              model.rangeOfCharacter(from: .whitespacesAndNewlines.union(.controlCharacters)) == nil,
              seen.insert(model).inserted else { throw Issue.invalid }
        let old = sameEndpoint ? previous?.entries.first(where: { $0.model == model }) : nil
        let levels = entry.levels ?? old?.levels ?? ""
        guard levels.utf8.count <= 2048, !levels.contains(origin.key) else { throw Issue.invalid }
        // Re-select pinned models on a key rotation, but isolate history,
        // cached briefs and prior grants belonging to the previous account.
        let stable = keepIds ? old?.id : nil
        let next = stable ?? UUID().uuidString
        if let old { replacements[old.id] = next }
        entries.append(Entry(id: next, model: model, levels: levels))
      }
      let group = Group(id: previous?.id ?? UUID().uuidString, name: name, base: origin.base,
                        key: origin.key, entries: entries)
      if let index { groups[index] = group } else { groups.append(group) }
      edited = group.id
      chat = replacements[chat] ?? chat
      decision = replacements[decision] ?? decision
      light = replacements[light] ?? light
      if !hadModels, let first = entries.first(where: { $0.canGenerate }) {
        chat = first.id
        enabled = true
      }
    }
    // Removing a model must never redirect the user's chats to a different provider.
    repairRoles()
    return edited
  }

  mutating func apply(_ input: [String: String]) throws -> String? {
    guard input["revision"] == revision else { throw Issue.changed }
    let id = input["id"] ?? ""
    var edited: String?
    switch input["action"] {
    case "group", "remove": edited = try changeGroup(input)
    case "chat":
      if id == "device" { enabled = false }
      else {
        guard find(id)?.entry.canGenerate == true else { throw Issue.missing }
        chat = id
        enabled = true
      }
    case "decision":
      guard id.isEmpty || find(id) != nil else { throw Issue.missing }
      decision = id
    case "light":
      guard id.isEmpty || id == "off" || find(id)?.entry.canGenerate == true else { throw Issue.missing }
      lightOff = id == "off"
      light = lightOff ? "" : id
    default: throw Issue.invalid
    }
    revision = UUID().uuidString
    return edited
  }

  mutating func useOnline(_ on: Bool) throws {
    guard !on || find(chat)?.entry.canGenerate == true else { throw Issue.missing }
    enabled = on
    revision = UUID().uuidString
  }

  enum Role { case chat, decision, light }
  func selected(_ role: Role, expected: [String: String]) throws -> (connection: Connection, model: String, main: Bool) {
    guard enabled, let primary = find(chat), primary.entry.canGenerate, expected["revision"] == revision,
          expected["chatId"] == chat, expected["model"] == primary.entry.model,
          expected["base"] == primary.group.base else { throw Issue.changed }
    let id: String
    switch role {
    case .chat: id = chat
    case .decision:
      guard expected["decisionId"] == decision else { throw Issue.changed }
      id = decision.isEmpty ? chat : decision
    case .light:
      guard !lightOff, expected["lightId"] == light else { throw Issue.changed }
      id = light.isEmpty ? chat : light
    }
    guard let target = find(id), role == .decision || target.entry.canGenerate else { throw Issue.missing }
    return (Connection(base: target.group.base, key: target.group.key), target.entry.model, id == chat)
  }
}
