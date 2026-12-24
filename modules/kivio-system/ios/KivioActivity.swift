import ActivityKit
import Foundation

// Shared between the extension and app. No device IDs, message bodies or credentials.
struct KivioActivity: ActivityAttributes {
  enum Phase: String, Codable, Hashable {
    case waitingForApproval = "waiting_for_approval"
    case waitingForInput = "waiting_for_input"
    case failed = "failed"
    case starting = "starting"
    case running = "running"
    case completed = "completed"
    case stale = "stale"

    var priority: Int {
      switch self {
      case .waitingForApproval, .waitingForInput: return 0
      case .failed: return 1
      case .running, .starting: return 2
      case .completed, .stale: return 3
      }
    }

    var isInFlight: Bool {
      switch self {
      case .waitingForApproval, .waitingForInput, .running, .starting: return true
      case .failed, .completed, .stale: return false
      }
    }
  }

  struct Row: Codable, Hashable, Identifiable {
    let title: String
    let context: String
    let phase: Phase
    let status: String

    var id: String { "\(phase.rawValue)|\(title)|\(context)" }
  }

  struct Payload: Codable, Hashable {
    let sourceSyncMs: Double?
    let summary: String
    let attention: String
    let compactLabel: String
    let staleLabel: String
    let activeCount: Int
    let startedAt: Double?
    let rows: [Row]
  }

  struct ContentState: Codable, Hashable {
    let summary: String
    let attention: String
    let compactLabel: String
    let staleLabel: String
    let time: String
    let route: String
    let active: Bool
    let activeCount: Int
    let startedAt: Double?
    let rows: [Row]

    var url: URL? {
      guard route.isEmpty || (route.count == 64 && route.allSatisfy({ $0.isHexDigit })) else { return nil }
      return URL(string: "kiviomobile://activity/" + route)
    }

    init(
      summary: String,
      attention: String = "",
      compactLabel: String = "",
      staleLabel: String = "Out of date",
      time: String,
      route: String,
      active: Bool,
      activeCount: Int = 0,
      startedAt: Double? = nil,
      rows: [Row] = []
    ) {
      self.summary = summary
      self.attention = attention
      self.compactLabel = compactLabel
      self.staleLabel = staleLabel
      self.time = time
      self.route = route
      self.active = active
      self.activeCount = activeCount
      self.startedAt = startedAt
      self.rows = rows
    }

    enum CodingKeys: String, CodingKey {
      case summary, attention, compactLabel, staleLabel, time, route, active, activeCount, startedAt, rows
    }

    init(from decoder: Decoder) throws {
      let c = try decoder.container(keyedBy: CodingKeys.self)
      self.summary = try c.decodeIfPresent(String.self, forKey: .summary) ?? "Kivio"
      self.attention = try c.decodeIfPresent(String.self, forKey: .attention) ?? ""
      self.compactLabel = try c.decodeIfPresent(String.self, forKey: .compactLabel) ?? ""
      self.staleLabel = try c.decodeIfPresent(String.self, forKey: .staleLabel) ?? "Out of date"
      self.time = try c.decodeIfPresent(String.self, forKey: .time) ?? ""
      self.route = try c.decodeIfPresent(String.self, forKey: .route) ?? ""
      self.active = try c.decodeIfPresent(Bool.self, forKey: .active) ?? false
      self.activeCount = try c.decodeIfPresent(Int.self, forKey: .activeCount) ?? (self.active ? 1 : 0)
      self.startedAt = try c.decodeIfPresent(Double.self, forKey: .startedAt)
      self.rows = try c.decodeIfPresent([Row].self, forKey: .rows) ?? []
    }

    static let idle = Self(summary: "Kivio", time: "", route: "", active: false)
  }

  var name = "Kivio"
  static let kind = "app.kivio.mobile.status"
  static let key = "work-summary-v1"
  static var shared: UserDefaults? {
    guard let group = Bundle.main.object(forInfoDictionaryKey: "KivioAppGroup") as? String,
      !group.isEmpty, FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) != nil
    else { return nil }
    return UserDefaults(suiteName: group)
  }
}
