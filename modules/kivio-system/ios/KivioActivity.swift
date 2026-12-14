import ActivityKit
import Foundation

// Shared between the extension and app. No device IDs, message bodies or credentials.
struct KivioActivity: ActivityAttributes {
  struct ContentState: Codable, Hashable {
    let summary: String
    let time: String
    let route: String
    let active: Bool
    var url: URL? {
      guard route.isEmpty || (route.count == 64 && route.allSatisfy({ $0.isHexDigit })) else { return nil }
      return URL(string: "kiviomobile://activity/" + route)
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
