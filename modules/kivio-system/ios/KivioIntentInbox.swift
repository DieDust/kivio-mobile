import Foundation

/// In-process handoff. Shortcut input does not go in a custom URL, a clipboard,
/// the group shared with WidgetKit or a notification payload.
@MainActor
public enum KivioIntentInbox {
  static let ready = Notification.Name("KivioIntentReady")
  private static var pending: (id: UUID, time: TimeInterval, payload: [String: String])?
  private static let lifetime: TimeInterval = 300

  private static func expire() {
    guard let item = pending else { return }
    let expiry: TimeInterval = item.payload["action"] == "voice" ? 12 : lifetime
    if ProcessInfo.processInfo.systemUptime - item.time >= expiry {
      pending = nil
    }
  }

  public static func open(_ action: String, text: String? = nil) throws {
    expire()
    guard pending == nil else { throw IntentIssue.busy }
    guard action != "device" || text != nil else { throw IntentIssue.invalid }
    var item = ["action": action]
    if let text {
      let draft = text.trimmingCharacters(in: .whitespacesAndNewlines)
      guard action == "new" || action == "device",
            !draft.isEmpty, draft.utf16.count <= 12000, !draft.utf8.contains(0)
      else { throw IntentIssue.invalid }
      item["draft"] = draft
    }
    let id = UUID()
    pending = (id, ProcessInfo.processInfo.systemUptime, item)
    DispatchQueue.main.asyncAfter(deadline: .now() + lifetime) {
      if pending?.id == id { pending = nil }
    }
    NotificationCenter.default.post(name: ready, object: nil)
  }

  static func take() -> [String: String] {
    expire()
    guard let item = pending else { return [:] }
    pending = nil
    return item.payload
  }

  // No project names, credentials or message bodies are exposed to Shortcuts.
  public static func activeCount() throws -> Int {
    guard let info = KivioActivity.shared?.dictionary(forKey: "shortcut-count-v1"),
          let stamp = info["at"] as? Double,
          (0.0..<900.0).contains(Date().timeIntervalSince1970 - stamp / 1000),
          let raw = info["count"] as? Double,
          let count = Int(exactly: raw), count >= 0
    else { throw IntentIssue.stale }
    return count
  }
}

private enum IntentIssue: LocalizedError {
  case busy, invalid, stale

  var errorDescription: String? {
    let chinese = Locale.preferredLanguages.first?.hasPrefix("zh") == true
    switch self {
    case .busy:
      return chinese ? "请先回到 Kivio 处理上一条快捷指令。" : "Open Kivio to finish the previous shortcut."
    case .invalid:
      return chinese ? "请输入不超过 12000 个字符的任务。" : "Enter a task of up to 12,000 characters."
    case .stale:
      return chinese ? "请先打开 Kivio 刷新任务状态。" : "Open Kivio to refresh task status."
    }
  }
}
