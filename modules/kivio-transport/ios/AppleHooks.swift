#if os(iOS)
  import ExpoModulesCore
  import UIKit
  import UserNotifications

  @MainActor
  enum AppleHooks {
    private static var waiting: [UUID: CheckedContinuation<String, Error>] = [:]

    static func permission() async -> PushPermission {
      let bundle = Bundle.main
      let environment = bundle.object(forInfoDictionaryKey: "KivioAPNsEnvironment") as? String ?? ""
      let settings = await UNUserNotificationCenter.current().notificationSettings()
      let allowed: Bool
      switch settings.authorizationStatus {
      case .authorized, .provisional, .ephemeral: allowed = true
      default: allowed = false
      }
      return PushPermission(
        configured: ["development", "production"].contains(environment),
        asked: settings.authorizationStatus != .notDetermined, permitted: allowed,
        bundle: bundle.bundleIdentifier ?? "", environment: environment)
    }

    static func token(ask: Bool) async throws -> String {
      let status = await permission()
      guard status.configured else { throw Fault("DENIED") }
      if !status.permitted {
        guard ask, !status.asked,
          try await UNUserNotificationCenter.current().requestAuthorization(options: [
            .alert, .sound,
          ])
        else {
          throw Fault("DENIED")
        }
      }
      return try await withCheckedThrowingContinuation { continuation in
        let id = UUID()
        let first = waiting.isEmpty
        waiting[id] = continuation
        if first { UIApplication.shared.registerForRemoteNotifications() }
        Task {
          try? await Task.sleep(nanoseconds: 20_000_000_000)
          waiting.removeValue(forKey: id)?.resume(throwing: Fault("NETWORK"))
        }
      }
    }

    static func received(_ data: Data?) {
      let requests = waiting
      waiting.removeAll()
      guard let data, !data.isEmpty else {
        for request in requests.values { request.resume(throwing: Fault("DENIED")) }
        return
      }
      let token = data.map { String(format: "%02x", $0) }.joined()
      for request in requests.values { request.resume(returning: token) }
      if requests.isEmpty { Task { await Hub.shared.rotateApple(token) } }
    }

    static func clear(_ route: String) async {
      let center = UNUserNotificationCenter.current()
      let removed = await center.deliveredNotifications().filter {
        $0.request.content.userInfo["route"] as? String == route
      }
      center.removeDeliveredNotifications(withIdentifiers: removed.map { $0.request.identifier })
    }

    static func clearNotice(routes: Set<String>, notice: String) async {
      guard !routes.isEmpty else { return }
      let center = UNUserNotificationCenter.current()
      let removed = await center.deliveredNotifications().filter {
        guard let r = $0.request.content.userInfo["route"] as? String,
          let n = $0.request.content.userInfo["notice"] as? String
        else { return false }
        return routes.contains(r) && n == notice
      }
      if !removed.isEmpty {
        center.removeDeliveredNotifications(withIdentifiers: removed.map { $0.request.identifier })
      }
    }

    static func syncNotices(routes: Set<String>, keepUnread: Set<String>) async {
      guard !routes.isEmpty else { return }
      let center = UNUserNotificationCenter.current()
      let removed = await center.deliveredNotifications().filter {
        guard let r = $0.request.content.userInfo["route"] as? String,
          let n = $0.request.content.userInfo["notice"] as? String
        else { return false }
        return routes.contains(r) && !keepUnread.contains(n)
      }
      if !removed.isEmpty {
        center.removeDeliveredNotifications(withIdentifiers: removed.map { $0.request.identifier })
      }
    }
  }

  public final class KivioPushDelegate: ExpoAppDelegateSubscriber, UNUserNotificationCenterDelegate
  {
    private var backgroundTaskId: UIBackgroundTaskIdentifier = .invalid

    @MainActor
    private func endBackgroundKeepalive(_ application: UIApplication) {
      let id = backgroundTaskId
      guard id != .invalid else { return }
      backgroundTaskId = .invalid
      application.endBackgroundTask(id)
    }

    public func application(
      _ application: UIApplication,
      didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
      UNUserNotificationCenter.current().delegate = self
      return true
    }

    @MainActor
    public func applicationDidEnterBackground(_ application: UIApplication) {
      Task { await Hub.shared.setAppForeground(false) }
      endBackgroundKeepalive(application)
      backgroundTaskId = application.beginBackgroundTask(withName: "kivio-keepalive") { [weak self, weak application] in
        Task { @MainActor in
          guard let self, let app = application else { return }
          self.endBackgroundKeepalive(app)
        }
      }
    }

    @MainActor
    public func applicationWillEnterForeground(_ application: UIApplication) {
      Task { await Hub.shared.setAppForeground(true) }
      endBackgroundKeepalive(application)
    }

    @MainActor
    public func applicationDidBecomeActive(_ application: UIApplication) {
      Task { await Hub.shared.setAppForeground(true) }
      endBackgroundKeepalive(application)
    }

    public func application(
      _ application: UIApplication,
      didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data
    ) {
      AppleHooks.received(deviceToken)
    }

    public func application(
      _ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error
    ) {
      AppleHooks.received(nil)
    }

    public func application(
      _ application: UIApplication,
      didReceiveRemoteNotification userInfo: [AnyHashable: Any],
      fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void
    ) {
      guard userInfo["kind"] as? String == "dismiss",
        let route = userInfo["route"] as? String,
        let notice = userInfo["notice"] as? String
      else {
        completionHandler(.noData)
        return
      }
      Task {
        await Hub.shared.dismissRemoteNotice(route: route, notice: notice)
        completionHandler(.newData)
      }
    }

    nonisolated public func userNotificationCenter(
      _ center: UNUserNotificationCenter, willPresent notification: UNNotification,
      withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
      let remote = notification.request.content.userInfo["route"] != nil
      completionHandler(remote ? [] : [.banner, .list])
    }

    nonisolated public func userNotificationCenter(
      _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
      withCompletionHandler completionHandler: @escaping () -> Void
    ) {
      let request = response.notification.request
      let fields = request.content.userInfo
      if response.actionIdentifier == UNNotificationDefaultActionIdentifier,
         request.trigger is UNCalendarNotificationTrigger || request.trigger is UNTimeIntervalNotificationTrigger,
         let id = fields["kivioSchedule"] as? String, UUID(uuidString: id) != nil,
         request.identifier.hasPrefix("kivio.schedule." + id + ".") {
        // The JS bridge may not have started yet on a cold launch. Pass just
        // an opaque local id, never the notification body or a command.
        UserDefaults.standard.set(["id": id, "at": Date().timeIntervalSince1970],
                                  forKey: "kivio.schedule.open")
        DispatchQueue.main.async {
          NotificationCenter.default.post(name: .init("KivioIntentReady"), object: nil)
        }
        completionHandler()
        return
      }
      guard response.actionIdentifier == UNNotificationDefaultActionIdentifier,
        let route = fields["route"] as? String, let notice = fields["notice"] as? String
      else {
        completionHandler()
        return
      }
      Task {
        await Hub.shared.acceptTap(route: route, notice: notice)
        completionHandler()
      }
    }
  }
#endif
