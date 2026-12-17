#if os(iOS)
  import ExpoModulesCore
  import UIKit
  import os

  /// Tracks iOS UIKeyboard notifications directly on the UIKit main thread so
  /// `KivioKeyboardSpacerView` commits a single synchronous Fabric Yoga layout pass
  /// inside `UIView.animate` using Apple's exact private keyboard animation curve
  /// (`UIKeyboardAnimationCurveUserInfoKey`, curve 7) at locked 120fps with zero
  /// per-frame JS callbacks or per-frame Yoga relayouts.
  final class KivioKeyboardCoordinator: NSObject, @unchecked Sendable {
    static let shared = KivioKeyboardCoordinator()

    private final class WeakSpacer {
      weak var value: KivioKeyboardSpacerView?
      init(_ value: KivioKeyboardSpacerView) {
        self.value = value
      }
    }

    private let jsModalDepthLock = OSAllocatedUnfairLock<Int>(initialState: 0)
    private let overlapLock = OSAllocatedUnfairLock<Double>(initialState: 0)

    @MainActor private var started = false
    @MainActor private var modalSpacerCount = 0
    @MainActor private var spacers: [WeakSpacer] = []

    func setJsModalScopeDepth(_ depth: Int) {
      let clamped = max(0, depth)
      jsModalDepthLock.withLock { $0 = clamped }
    }

    func currentOverlapValue() -> CGFloat {
      CGFloat(overlapLock.withLock { $0 })
    }

    @MainActor
    var effectiveModalDepth: Int {
      let jsDepth = jsModalDepthLock.withLock { $0 }
      return max(jsDepth, modalSpacerCount)
    }

    @MainActor
    func start() {
      guard !started else { return }
      started = true
      let nc = NotificationCenter.default
      nc.addObserver(
        self,
        selector: #selector(handleWillChangeFrame(_:)),
        name: UIResponder.keyboardWillChangeFrameNotification,
        object: nil
      )
      nc.addObserver(
        self,
        selector: #selector(handleWillShow(_:)),
        name: UIResponder.keyboardWillShowNotification,
        object: nil
      )
      nc.addObserver(
        self,
        selector: #selector(handleWillHide(_:)),
        name: UIResponder.keyboardWillHideNotification,
        object: nil
      )
      nc.addObserver(
        self,
        selector: #selector(handleDidHide(_:)),
        name: UIResponder.keyboardDidHideNotification,
        object: nil
      )
    }

    @MainActor
    func register(_ spacer: KivioKeyboardSpacerView) {
      start()
      spacers.removeAll { $0.value == nil || $0.value === spacer }
      spacers.append(WeakSpacer(spacer))
    }

    @MainActor
    func unregister(_ spacer: KivioKeyboardSpacerView) {
      spacers.removeAll { $0.value == nil || $0.value === spacer }
    }

    @MainActor
    func adjustModalSpacerCount(_ delta: Int) {
      modalSpacerCount = max(0, modalSpacerCount + delta)
    }

    @objc private func handleWillChangeFrame(_ notification: Notification) {
      MainActor.assumeIsolated {
        self.dispatch(notification: notification, isHide: false, animated: true)
      }
    }

    @objc private func handleWillShow(_ notification: Notification) {
      MainActor.assumeIsolated {
        self.dispatch(notification: notification, isHide: false, animated: true)
      }
    }

    @objc private func handleWillHide(_ notification: Notification) {
      MainActor.assumeIsolated {
        self.dispatch(notification: notification, isHide: true, animated: true)
      }
    }

    @objc private func handleDidHide(_ notification: Notification) {
      MainActor.assumeIsolated {
        self.dispatch(notification: notification, isHide: true, animated: false)
      }
    }

    @MainActor
    private func dispatch(notification: Notification, isHide: Bool, animated: Bool) {
      let userInfo = notification.userInfo
      let rawEndFrame = (userInfo?[UIResponder.keyboardFrameEndUserInfoKey] as? NSValue)?.cgRectValue
      let duration =
        (userInfo?[UIResponder.keyboardAnimationDurationUserInfoKey] as? NSNumber)?.doubleValue
        ?? (animated ? 0.25 : 0.0)
      let curveRaw =
        (userInfo?[UIResponder.keyboardAnimationCurveUserInfoKey] as? NSNumber)?.intValue ?? 7
      let curveOption = UIView.AnimationOptions(rawValue: UInt(max(0, curveRaw)) << 16)

      if isHide {
        overlapLock.withLock { $0 = 0 }
      } else if let rawEndFrame, let keyWindow = Self.activeKeyWindow() {
        let globalOverlap = Self.computeOverlap(rawEndFrame: rawEndFrame, in: keyWindow)
        overlapLock.withLock { $0 = Double(globalOverlap) }
      }

      spacers.removeAll { $0.value == nil }
      for box in spacers {
        guard let spacer = box.value, let window = spacer.window else { continue }
        let overlap: CGFloat
        if isHide {
          overlap = 0
        } else if let rawEndFrame {
          overlap = Self.computeOverlap(rawEndFrame: rawEndFrame, in: window)
        } else {
          overlap = currentOverlapValue()
        }
        spacer.applyKeyboardFrame(
          overlap: overlap,
          duration: duration,
          curveOption: curveOption,
          animated: animated
        )
      }
    }

    @MainActor
    private static func activeKeyWindow() -> UIWindow? {
      for scene in UIApplication.shared.connectedScenes {
        guard let windowScene = scene as? UIWindowScene else { continue }
        if let key = windowScene.windows.first(where: \.isKeyWindow) {
          return key
        }
      }
      for scene in UIApplication.shared.connectedScenes {
        guard let windowScene = scene as? UIWindowScene else { continue }
        if let first = windowScene.windows.first {
          return first
        }
      }
      return nil
    }

    @MainActor
    static func computeOverlap(rawEndFrame: CGRect, in window: UIWindow) -> CGFloat {
      let winHeight = window.bounds.height
      guard winHeight.isFinite, winHeight > 0 else { return 0 }
      let converted = window.convert(rawEndFrame, from: window.screen.coordinateSpace)
      guard
        converted.origin.y.isFinite,
        converted.size.height.isFinite,
        converted.size.height > 0
      else {
        return 0
      }

      // iOS Accessibility "Prefer Cross-Fade Transitions" reports origin.y == 0 while visible.
      if converted.origin.y == 0 && converted.size.height < winHeight {
        return converted.size.height.rounded()
      }

      let rawOverlap = (winHeight - converted.origin.y).rounded()
      if rawOverlap <= 0 { return 0 }
      return min(winHeight.rounded(), rawOverlap)
    }
  }

  public final class KivioKeyboardSpacerView: ExpoView {
    var baseInset: CGFloat = 0
    var active: Bool = true
    var reduceMotion: Bool = false

    private var inModal: Bool = false
    private var wasCountedInModal: Bool = false
    private var hasAppliedHeight: Bool = false
    private var appliedHeight: CGFloat = 0

    public required init(appContext: AppContext? = nil) {
      super.init(appContext: appContext)
      isUserInteractionEnabled = false
    }

    @MainActor
    func setBaseInset(_ next: Double) {
      baseInset = next.isFinite && next > 0 ? CGFloat(next) : 0
    }

    @MainActor
    func setInModal(_ next: Bool) {
      guard inModal != next else { return }
      inModal = next
      reconcileModalCounter()
    }

    public override func willMove(toWindow newWindow: UIWindow?) {
      super.willMove(toWindow: newWindow)
      if newWindow == nil {
        MainActor.assumeIsolated {
          if self.wasCountedInModal {
            self.wasCountedInModal = false
            KivioKeyboardCoordinator.shared.adjustModalSpacerCount(-1)
          }
          KivioKeyboardCoordinator.shared.unregister(self)
        }
      }
    }

    public override func didMoveToWindow() {
      super.didMoveToWindow()
      MainActor.assumeIsolated {
        self.reconcileModalCounter()
        if self.window != nil {
          KivioKeyboardCoordinator.shared.register(self)
          self.syncFromCurrentState(animated: false)
        }
      }
    }

    @MainActor
    private func reconcileModalCounter() {
      let shouldCount = inModal && window != nil
      if shouldCount && !wasCountedInModal {
        wasCountedInModal = true
        KivioKeyboardCoordinator.shared.adjustModalSpacerCount(1)
      } else if !shouldCount && wasCountedInModal {
        wasCountedInModal = false
        KivioKeyboardCoordinator.shared.adjustModalSpacerCount(-1)
      }
    }

    @MainActor
    func syncFromCurrentState(animated: Bool) {
      let coordinator = KivioKeyboardCoordinator.shared
      let overlap = coordinator.currentOverlapValue()
      if !inModal && coordinator.effectiveModalDepth > 0 && overlap > 0 {
        return
      }
      let target = active && overlap > 0 ? max(baseInset, overlap) : baseInset
      applyHeight(target, duration: 0, curveOption: [], animated: animated)
    }

    @MainActor
    func applyKeyboardFrame(
      overlap: CGFloat,
      duration: TimeInterval,
      curveOption: UIView.AnimationOptions,
      animated: Bool
    ) {
      guard active else { return }
      let coordinator = KivioKeyboardCoordinator.shared
      // Keep underlying screens steady when a modal Sheet opens the keyboard on top,
      // while always allowing collapse back to baseInset when the keyboard dismisses.
      if !inModal && coordinator.effectiveModalDepth > 0 && overlap > 0 {
        return
      }
      let target = overlap > 0 ? max(baseInset, overlap) : baseInset
      applyHeight(target, duration: duration, curveOption: curveOption, animated: animated)
    }

    @MainActor
    private func applyHeight(
      _ target: CGFloat,
      duration: TimeInterval,
      curveOption: UIView.AnimationOptions,
      animated: Bool
    ) {
      let clamped = max(0, target.rounded())
      if hasAppliedHeight && abs(clamped - appliedHeight) < 0.5 {
        return
      }
      appliedHeight = clamped
      hasAppliedHeight = true

      let shouldAnimate =
        animated
        && !reduceMotion
        && !UIAccessibility.isReduceMotionEnabled
        && duration > 0.001
        && window != nil

      let commit: () -> Void = {
        MainActor.assumeIsolated {
          self.setStyleSize(nil, height: NSNumber(value: Double(clamped)))
          if let container = self.superview {
            Self.flushContainerLayouts(in: container, depth: 0)
          }
        }
      }

      if shouldAnimate {
        UIView.animate(
          withDuration: duration,
          delay: 0,
          options: [curveOption, .beginFromCurrentState, .allowUserInteraction],
          animations: commit,
          completion: nil
        )
      } else {
        UIView.performWithoutAnimation(commit)
      }
    }

    /// Flushes pending UIKit `layoutIfNeeded()` calls on layout containers and scroll
    /// wrappers (e.g. `RCTScrollViewComponentView` -> `UIScrollView` autoresizing) INSIDE
    /// the active `UIView.animate` transaction so inverted `FlatList` bounds animate on the
    /// GPU in 1:1 lockstep with Composer and the keyboard, without walking scroll content cells.
    @MainActor
    private static func flushContainerLayouts(in view: UIView, depth: Int) {
      view.layoutIfNeeded()
      if depth >= 8 || view is UIScrollView {
        return
      }
      for subview in view.subviews where !subview.subviews.isEmpty {
        flushContainerLayouts(in: subview, depth: depth + 1)
      }
    }
  }
#endif
