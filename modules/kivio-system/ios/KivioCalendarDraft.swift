import EventKit
import EventKitUI
import ExpoModulesCore
import UIKit

/// On iOS 17+ the system can review and save a draft without granting
/// Kivio access to the user's calendars or any existing appointment.
@available(iOS 17.0, *)
@MainActor
final class KivioCalendarDraft: NSObject, EKEventEditViewDelegate, UIAdaptivePresentationControllerDelegate {
  private var complete: ((Bool) -> Void)?

  func present(_ controller: UIViewController, title: String, location: String, start: Double, end: Double,
               completion: @escaping (Bool) -> Void) -> Bool {
    guard complete == nil, controller.viewIfLoaded?.window != nil, controller.presentedViewController == nil,
          UIApplication.shared.applicationState == .active,
          !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, title.utf16.count <= 180,
          location.utf16.count <= 260, !title.utf8.contains(0), !location.utf8.contains(0),
          start.isFinite, end.isFinite, end > start, end - start <= 86400 * 7,
          start >= 946684800, end <= 4133980800 else { return false }

    let store = EKEventStore()
    let event = EKEvent(eventStore: store)
    event.title = title
    event.location = location.isEmpty ? nil : location
    event.startDate = Date(timeIntervalSince1970: start)
    event.endDate = Date(timeIntervalSince1970: end)
    let editor = EKEventEditViewController()
    editor.eventStore = store
    editor.event = event
    editor.editViewDelegate = self
    complete = completion
    editor.presentationController?.delegate = self
    controller.present(editor, animated: true)
    return true
  }

  private func finish(_ saved: Bool) {
    let done = complete
    complete = nil
    done?(saved)
  }
  func eventEditViewController(_ controller: EKEventEditViewController, didCompleteWith action: EKEventEditViewAction) {
    controller.dismiss(animated: true) { [weak self] in self?.finish(action == .saved) }
  }
  func presentationControllerDidDismiss(_ presentationController: UIPresentationController) {
    finish(false)
  }
}
