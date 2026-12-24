import EventKit
import MessageUI
import UIKit

/// Fixed, user-initiated system actions. Neither action reads contacts, message
/// history, a reminder list, nor the edits the user makes in the system UI.
@MainActor
final class KivioLocalActions {
  static func availability() -> [String: Bool] {
    var reminders = false
    if #available(iOS 17.0, *) {
      reminders = EKEventStore.authorizationStatus(for: .reminder) != .restricted
    }
    return ["reminders": reminders, "messages": MFMessageComposeViewController.canSendText()]
  }

  @available(iOS 17.0, *)
  static func addReminder(title: String, due: Double) async -> String {
    guard !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, title.utf16.count <= 180,
          title.rangeOfCharacter(from: .controlCharacters) == nil,
          due.isFinite, due > Date().timeIntervalSince1970, due <= 4133980800,
          UIApplication.shared.applicationState == .active else { return "invalid" }
    let store = EKEventStore()
    switch EKEventStore.authorizationStatus(for: .reminder) {
    case .notDetermined:
      do {
        guard try await store.requestFullAccessToReminders() else { return "denied" }
      } catch { return "denied" }
    case .fullAccess: break
    default: return "denied"
    }
    guard UIApplication.shared.applicationState == .active,
          due > Date().timeIntervalSince1970, let calendar = store.defaultCalendarForNewReminders(),
          calendar.allowsContentModifications else { return "unavailable" }
    let item = EKReminder(eventStore: store)
    let date = Date(timeIntervalSince1970: due)
    item.calendar = calendar
    item.title = title
    var clock = Calendar(identifier: .gregorian)
    clock.timeZone = .current
    item.dueDateComponents = clock.dateComponents([.year, .month, .day, .hour, .minute, .timeZone], from: date)
    item.addAlarm(EKAlarm(absoluteDate: date))
    do {
      try store.save(item, commit: true)
      return "saved"
    } catch { return "uncertain" }
  }
}

/// iOS controls the recipient picker, confirmation and transport. The delegate
/// result "sent" means submitted to Messages, never a delivery receipt.
@MainActor
final class KivioMessageDraft: NSObject, MFMessageComposeViewControllerDelegate, UIAdaptivePresentationControllerDelegate {
  private var completion: ((String) -> Void)?

  func present(_ controller: UIViewController, phone: String, text: String, finish: @escaping (String) -> Void) -> Bool {
    guard completion == nil, controller.viewIfLoaded?.window != nil,
          controller.presentedViewController == nil, UIApplication.shared.applicationState == .active,
          MFMessageComposeViewController.canSendText(), !text.isEmpty, text.utf16.count <= 500,
          text.rangeOfCharacter(from: .controlCharacters) == nil,
          phone.isEmpty || phone.range(of: #"^\+?[0-9]{5,15}$"#, options: .regularExpression) != nil
    else { return false }
    let editor = MFMessageComposeViewController()
    editor.messageComposeDelegate = self
    if !phone.isEmpty { editor.recipients = [phone] }
    editor.body = text
    completion = finish
    controller.present(editor, animated: true)
    editor.presentationController?.delegate = self
    return true
  }

  private func close(_ value: String) {
    let callback = completion
    completion = nil
    callback?(value)
  }

  func messageComposeViewController(_ controller: MFMessageComposeViewController,
                                    didFinishWith result: MessageComposeResult) {
    let value = result == .sent ? "submitted" : result == .cancelled ? "cancelled" : "failed"
    controller.dismiss(animated: true) { [weak self] in self?.close(value) }
  }

  func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
    close("cancelled")
  }
}
