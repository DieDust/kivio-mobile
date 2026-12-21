import ActivityKit
import AVFoundation
import ExpoModulesCore
import Speech
import UIKit
import WidgetKit

public final class KivioSystemModule: Module {
  private let speech = MobileSpeech()
  private let work = WorkSummary()
  private let selectHaptic = UISelectionFeedbackGenerator()
  private let confirmHaptic = UIImpactFeedbackGenerator(style: .light)
  private var shortcut: NSObjectProtocol?
  private var unifiedShortcut: NSObjectProtocol?

  public func definition() -> ModuleDefinition {
    Name("KivioSystem")
    Events("commandPalette", "shortcut", "imagePaste")
    AsyncFunction("setImagePasteEnabled") { (_: Bool) in }
    OnStartObserving {
      self.shortcut = NotificationCenter.default.addObserver(
        forName: .init("KivioCommandPalette"), object: nil, queue: .main
      ) { [weak self] _ in self?.sendEvent("commandPalette", [:]) }
      self.unifiedShortcut = NotificationCenter.default.addObserver(
        forName: .init("KivioShortcut"), object: nil, queue: .main
      ) { [weak self] note in
        guard let action = note.userInfo?["action"] as? String else { return }
        self?.sendEvent("shortcut", ["action": action])
      }
    }
    OnStopObserving { self.removeShortcut() }
    AsyncFunction("haptic") { (confirm: Bool) in
      DispatchQueue.main.async {
        guard UIApplication.shared.applicationState == .active else { return }
        if confirm {
          self.confirmHaptic.prepare()
          self.confirmHaptic.impactOccurred()
          self.confirmHaptic.prepare()
        } else {
          self.selectHaptic.prepare()
          self.selectHaptic.selectionChanged()
          self.selectHaptic.prepare()
        }
      }
    }
    AsyncFunction("navigationAppearance") { (dark: Bool, followSystem: Bool?) in
      DispatchQueue.main.async {
        let style: UIUserInterfaceStyle = (followSystem == true) ? .unspecified : (dark ? .dark : .light)
        let bg = dark
          ? UIColor(red: 12.0 / 255.0, green: 12.0 / 255.0, blue: 14.0 / 255.0, alpha: 1.0)
          : UIColor(red: 252.0 / 255.0, green: 251.0 / 255.0, blue: 249.0 / 255.0, alpha: 1.0)
        let appWindow: UIWindow? = UIApplication.shared.delegate?.window ?? nil
        for scene in UIApplication.shared.connectedScenes {
          guard let windowScene = scene as? UIWindowScene else { continue }
          let sceneWindow: UIWindow? = (windowScene.delegate as? UIWindowSceneDelegate)?.window ?? nil
          for window in windowScene.windows {
            // Never paint UIKit overlay windows (UITextEffectsWindow, UIRemoteKeyboardWindow, etc.);
            // setting an opaque backgroundColor on them covers the entire app in a solid curtain.
            let isAppWindow =
              window === sceneWindow
              || window === appWindow
              || (window.windowLevel == .normal && type(of: window) == UIWindow.self)
            guard isAppWindow else { continue }
            window.overrideUserInterfaceStyle = style
            window.backgroundColor = bg
          }
        }
      }
    }
    AsyncFunction("dictation") { (promise: Promise) in
      DispatchQueue.main.async { self.speech.start(promise) }
    }
    AsyncFunction("cancelDictation") {
      DispatchQueue.main.async { self.speech.finish("") }
    }
    AsyncFunction("enable") { (enabled: Bool) async in
      await self.work.enable(enabled)
    }
    AsyncFunction("notificationState") { () async -> String in
      await self.work.state()
    }
    AsyncFunction("publish") { (label: String, time: String, route: String, active: Bool, payloadJson: String?) async in
      let decoded: KivioActivity.Payload? = payloadJson
        .flatMap { $0.data(using: .utf8) }
        .flatMap { try? JSONDecoder().decode(KivioActivity.Payload.self, from: $0) }
      let item = KivioActivity.ContentState(
        summary: decoded?.summary ?? label,
        attention: decoded?.attention ?? "",
        compactLabel: decoded?.compactLabel ?? "",
        staleLabel: decoded?.staleLabel ?? "Out of date",
        time: time,
        route: route,
        active: active,
        activeCount: decoded?.activeCount ?? (active ? 1 : 0),
        startedAt: decoded?.startedAt,
        rows: Array((decoded?.rows ?? []).prefix(5))
      )
      guard item.url != nil else { return }
      await self.work.update(item)
    }
    OnDestroy {
      self.removeShortcut()
      let active = self.speech
      DispatchQueue.main.async { active.finish("") }
    }
  }
  private func removeShortcut() {
    if let shortcut { NotificationCenter.default.removeObserver(shortcut) }
    shortcut = nil
    if let unifiedShortcut { NotificationCenter.default.removeObserver(unifiedShortcut) }
    unifiedShortcut = nil
  }
}

private actor WorkSummary {
  private let setting = "KivioLiveActivitiesEnabled"
  private var item = KivioActivity.ContentState.idle
  func state() -> String {
    guard ActivityAuthorizationInfo().areActivitiesEnabled else { return "denied" }
    return UserDefaults.standard.bool(forKey: setting) ? "granted" : "available"
  }
  func enable(_ enabled: Bool) async {
    UserDefaults.standard.set(enabled, forKey: setting)
    await update(item)
  }
  func update(_ next: KivioActivity.ContentState) async {
    item = next
    if let prefs = KivioActivity.shared, let data = try? JSONEncoder().encode(next),
      prefs.data(forKey: KivioActivity.key) != data {
      prefs.set(data, forKey: KivioActivity.key)
      WidgetCenter.shared.reloadTimelines(ofKind: KivioActivity.kind)
    }
    let enabled = next.active && state() == "granted"
    let content = ActivityContent(state: next, staleDate: Date().addingTimeInterval(900))
    var previous = Activity<KivioActivity>.activities
    if enabled, let current = previous.popLast() {
      await current.update(content)
    } else if enabled, await MainActor.run(body: { UIApplication.shared.applicationState == .active }) {
      if item == next && state() == "granted" {
        _ = try? Activity.request(attributes: KivioActivity(), content: content, pushType: nil)
      }
    }
    for old in previous { await old.end(nil, dismissalPolicy: .immediate) }
  }
}

// The microphone stream never leaves the device. Require an installed language model.
private final class MobileSpeech {
  private let engine = AVAudioEngine()
  private var tap = false
  private var audioActive = false
  private var result: Promise?
  private var generation = UUID()
  private var recognizer: SFSpeechRecognizer?
  private var request: SFSpeechAudioBufferRecognitionRequest?
  private var task: SFSpeechRecognitionTask?
  private var partial = ""
  private var timer: Timer?
  private var observer: NSObjectProtocol?

  func start(_ promise: Promise) {
    guard result == nil else { promise.reject("BUSY", "Dictation in progress"); return }
    let id = UUID()
    generation = id
    result = promise
    partial = ""
    SFSpeechRecognizer.requestAuthorization { status in
      DispatchQueue.main.async {
        guard self.generation == id else { return }
        guard status == .authorized else { self.finish(nil); return }
        AVAudioSession.sharedInstance().requestRecordPermission { allowed in
          DispatchQueue.main.async {
            guard self.generation == id else { return }
            guard allowed else { self.finish(nil); return }
            do { try self.listen(id) } catch { self.finish(nil) }
          }
        }
      }
    }
  }

  private func listen(_ id: UUID) throws {
    guard UIApplication.shared.applicationState == .active,
      let speech = SFSpeechRecognizer(locale: .current), speech.supportsOnDeviceRecognition,
      speech.isAvailable else { finish(nil); return }
    let session = AVAudioSession.sharedInstance()
    try session.setCategory(.record, mode: .measurement)
    try session.setActive(true)
    audioActive = true
    let node = engine.inputNode
    let format = node.outputFormat(forBus: 0)
    guard format.sampleRate > 0, format.channelCount > 0 else { finish(nil); return }
    recognizer = speech
    let input = SFSpeechAudioBufferRecognitionRequest()
    input.requiresOnDeviceRecognition = true
    input.shouldReportPartialResults = true
    request = input
    observer = NotificationCenter.default.addObserver(
      forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
    ) { [weak self] _ in self?.finish("") }
    node.installTap(onBus: 0, bufferSize: 1024, format: format) { buffer, _ in input.append(buffer) }
    tap = true
    engine.prepare()
    try engine.start()
    task = speech.recognitionTask(with: input) { [weak self] value, error in
      DispatchQueue.main.async {
        guard let self, self.generation == id else { return }
        if let value {
          self.partial = value.bestTranscription.formattedString
          if value.isFinal { self.finish(self.partial); return }
          self.stopAfter(2.5)
        }
        if error != nil { self.finish(self.partial) }
      }
    }
    stopAfter(15)
  }
  private func stopAfter(_ seconds: Double) {
    timer?.invalidate()
    timer = Timer.scheduledTimer(withTimeInterval: seconds, repeats: false) { [weak self] _ in
      guard let self else { return }
      self.finish(self.partial)
    }
  }
  func finish(_ text: String?) {
    guard let promise = result else { return }
    generation = UUID()
    result = nil
    if let observer { NotificationCenter.default.removeObserver(observer) }
    observer = nil
    timer?.invalidate()
    timer = nil
    if tap { engine.inputNode.removeTap(onBus: 0); tap = false }
    engine.stop()
    request?.endAudio()
    task?.cancel()
    task = nil
    request = nil
    recognizer = nil
    partial = ""
    if audioActive {
      try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
      audioActive = false
    }
    if let text { promise.resolve(text) }
    else { promise.reject("UNAVAILABLE", "On-device speech unavailable") }
  }
}
