import Foundation
import UserNotifications

/// iOS reminders share the phone editor. No model runs or polling in the
/// background. The notification center owns delivery even after app exit.
actor KivioSchedule {
  static let shared = KivioSchedule()
  private let prefix = "kivio.schedule."
  private let center = UNUserNotificationCenter.current()
  private var writing = false

  static func takeOpen() -> String? {
    let key = "kivio.schedule.open"
    guard let raw = UserDefaults.standard.dictionary(forKey: key) else { return nil }
    UserDefaults.standard.removeObject(forKey: key)
    guard let id = raw["id"] as? String, UUID(uuidString: id) != nil,
          let at = raw["at"] as? Double, (0..<300).contains(Date().timeIntervalSince1970 - at)
    else { return nil }
    return id
  }

  private struct Entry: Codable {
    var id: String
    var kind = "reminder"
    var prompt: String
    var time: String
    var frequency: String
    var enabled: Bool
    var nextAt: Int64
    var lastAt: Int64?
    var status: String?
    enum CodingKeys: String, CodingKey {
      case id, kind, prompt, time, enabled, nextAt, lastAt, status
      case frequency = "repeat"
    }
  }

  private struct Snapshot: Encodable {
    let items: [Entry]
    let blocked: Bool
    let armed: Bool
    let exact = true
    var issue: String?
  }
  private enum Failure: Error { case invalid, busy, limit, permission }

  private func path() throws -> URL {
    let manager = FileManager.default
    let base = try manager.url(for: .applicationSupportDirectory, in: .userDomainMask,
                               appropriateFor: nil, create: true)
    var folder = base.appendingPathComponent("KivioReminders", isDirectory: true)
    try manager.createDirectory(at: folder, withIntermediateDirectories: true)
    var attrs = URLResourceValues()
    attrs.isExcludedFromBackup = true
    try folder.setResourceValues(attrs)
    return folder.appendingPathComponent("reminders-v1.json")
  }

  private func store(_ items: [Entry]) throws {
    try JSONEncoder().encode(items).write(to: path(), options: [.atomic, .completeFileProtection])
  }

  private func calendar() -> Calendar {
    var result = Calendar(identifier: .gregorian)
    result.timeZone = .current
    return result
  }
  private func parts(_ clock: String) throws -> DateComponents {
    let pair = clock.split(separator: ":", omittingEmptySubsequences: false)
    guard pair.count == 2, pair.allSatisfy({ $0.count == 2 }),
          let hour = Int(pair[0]), let minute = Int(pair[1]), (0..<24).contains(hour),
          (0..<60).contains(minute), clock == String(format: "%02d:%02d", hour, minute)
    else { throw Failure.invalid }
    return DateComponents(hour: hour, minute: minute, second: 0)
  }
  private func next(_ item: Entry, _ now: Date) throws -> Int64 {
    let clock = try parts(item.time)
    let cal = calendar()
    var start = now
    for _ in 0..<8 {
      guard let date = cal.nextDate(after: start, matching: clock, matchingPolicy: .nextTime,
                                    repeatedTimePolicy: .first) else { break }
      if item.frequency != "weekdays" || (2...6).contains(cal.component(.weekday, from: date)) {
        return Int64(date.timeIntervalSince1970 * 1000)
      }
      start = date
    }
    throw Failure.invalid
  }

  private func request(_ item: Entry, suffix: String, trigger: UNNotificationTrigger)
    -> UNNotificationRequest {
    let content = UNMutableNotificationContent()
    content.title = "Kivio"
    content.body = item.prompt
    content.sound = .default
    content.userInfo = ["kivioSchedule": item.id]
    return UNNotificationRequest(identifier: prefix + item.id + "." + suffix,
                                 content: content, trigger: trigger)
  }
  private func requests(_ item: Entry) throws -> [UNNotificationRequest] {
    guard item.enabled else { return [] }
    if item.frequency == "once" {
      let seconds = Double(item.nextAt) / 1000 - Date().timeIntervalSince1970
      guard seconds > 0 else { return [] }
      return [request(item, suffix: "once", trigger: UNTimeIntervalNotificationTrigger(
        timeInterval: max(1, seconds), repeats: false))]
    }
    let clock = try parts(item.time)
    let days = item.frequency == "weekdays" ? Array(2...6) : [0]
    return days.map { day in
      var pattern = clock
      if day > 0 { pattern.weekday = day }
      return request(item, suffix: "day" + String(day),
                     trigger: UNCalendarNotificationTrigger(dateMatching: pattern, repeats: true))
    }
  }

  private func permission(_ ask: Bool) async throws -> Bool {
    let settings = await center.notificationSettings()
    if settings.authorizationStatus == .notDetermined {
      if !ask { return true }
      return try await center.requestAuthorization(options: [.alert, .sound])
    }
    return settings.authorizationStatus != .denied
  }

  // A weekday reminder owns five requests. Never clear other local notices
  // or remote activity. Reuse identifiers and roll back a partial update.
  private func replace(_ id: String, with item: Entry?, in rows: [Entry]) async throws {
    let scope = prefix + id + "."
    let pending = await center.pendingNotificationRequests()
    let previous = pending.filter { $0.identifier.hasPrefix(scope) }
    let desired = try item.map { try requests($0) } ?? []
    let keep = Set(desired.map(\.identifier))
    let old = Set(previous.map(\.identifier))
    guard desired.isEmpty || pending.count - old.count + desired.count <= 60 else {
      throw Failure.limit
    }
    do {
      for entry in desired { try await center.add(entry) }
      try store(rows)
    } catch {
      center.removePendingNotificationRequests(withIdentifiers: Array(keep.subtracting(old)))
      for entry in previous { try? await center.add(entry) }
      throw error
    }
    center.removePendingNotificationRequests(withIdentifiers: Array(old.subtracting(keep)))
    if item == nil {
      let delivered = await center.deliveredNotifications()
      let matches = delivered.map(\.request.identifier).filter { $0.hasPrefix(scope) }
      center.removeDeliveredNotifications(withIdentifiers: matches)
    }
  }

  private func update(_ op: String, _ body: [String: Any], _ rows: [Entry]) async throws -> [Entry] {
    let original = body["id"] as? String
    let id = original ?? UUID().uuidString
    let current = rows.first { $0.id == id }
    guard (current != nil && original != nil) || (op == "save" && original == nil)
    else { throw Failure.invalid }
    var after = rows.filter { $0.id != id }
    if op == "delete" {
      try await replace(id, with: nil, in: after)
      return after
    }
    if op == "run", let current {
      guard try await permission(true) else { throw Failure.permission }
      try await center.add(request(current, suffix: "test",
                                   trigger: UNTimeIntervalNotificationTrigger(timeInterval: 1, repeats: false)))
      return rows
    }
    let turnOn = op == "save" || body["enabled"] as? Bool == true
    if turnOn {
      guard try await permission(true) else { throw Failure.permission }
    }
    var item: Entry
    if op == "save" {
      guard after.count < 60 else { throw Failure.limit }
      guard body["kind"] as? String == "reminder",
            let cadence = body["repeat"] as? String, ["once", "daily", "weekdays"].contains(cadence),
            let label = (body["prompt"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
            !label.isEmpty, label.utf16.count <= 2000,
            let time = body["time"] as? String else { throw Failure.invalid }
      item = Entry(id: id, prompt: label, time: time, frequency: cadence, enabled: true, nextAt: 0)
    } else if op == "toggle", let previous = current, body["enabled"] is Bool {
      item = previous
      item.enabled = turnOn
      item.status = nil
      item.lastAt = nil
    } else { throw Failure.invalid }
    if turnOn {
      let now = Date()
      if op == "save" && item.frequency == "once" && body["inMinute"] as? Bool == true {
        let start = now.addingTimeInterval(60)
        let cal = calendar()
        item.nextAt = Int64(start.timeIntervalSince1970 * 1000)
        item.time = String(format: "%02d:%02d", cal.component(.hour, from: start), cal.component(.minute, from: start))
      } else { item.nextAt = try next(item, now) }
    }
    after.append(item)
    try await replace(id, with: item, in: after)
    return after
  }

  func handle(_ op: String, _ payload: String) async throws -> String {
    // Actors can re-enter while the notification picker is on screen.
    guard !writing else { throw Failure.busy }
    writing = true
    defer { writing = false }
    let url = try path()
    var rows = FileManager.default.fileExists(atPath: url.path)
      ? try JSONDecoder().decode([Entry].self, from: Data(contentsOf: url)) : []
    var issue: String?
    if op != "list" {
      guard let body = try JSONSerialization.jsonObject(with: Data(payload.utf8)) as? [String: Any]
      else { throw Failure.invalid }
      do { rows = try await update(op, body, rows) }
      catch Failure.permission { issue = "permission" }
      catch Failure.limit { issue = "limit" }
    }
    let allowed = try await permission(false)
    let now = Date()
    let stamp = Int64(now.timeIntervalSince1970 * 1000)
    var expired = false
    for i in rows.indices where rows[i].enabled {
      if rows[i].frequency != "once" {
        rows[i].nextAt = try next(rows[i], now)
      } else if rows[i].nextAt <= stamp {
        // The deadline passed. iOS Focus settings decide when it is seen.
        rows[i].enabled = false
        rows[i].lastAt = rows[i].nextAt
        rows[i].status = "elapsed"
        expired = true
      }
    }
    if expired { try store(rows) }
    var armed = true
    if allowed && op == "list" {
      let pending = await center.pendingNotificationRequests()
      let ids = Set(pending.map(\.identifier))
      for item in rows where item.enabled {
        for entry in try requests(item) where !ids.contains(entry.identifier) {
          do { try await center.add(entry) }
          catch { armed = false }
        }
      }
    }
    rows.sort {
      if $0.enabled != $1.enabled { return $0.enabled }
      return $0.enabled ? $0.nextAt < $1.nextAt : ($0.lastAt ?? 0) > ($1.lastAt ?? 0)
    }
    let snapshot = Snapshot(items: rows, blocked: !allowed, armed: armed, issue: issue)
    return String(decoding: try JSONEncoder().encode(snapshot), as: UTF8.self)
  }
}
