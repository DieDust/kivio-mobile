import AppIntents
import Foundation
internal import KivioSystem
import UniformTypeIdentifiers

/// These are destinations, never commands. Computer access is checked again
/// by the mobile client after the app opens.
enum KivioDestination: String, AppEnum {
  case new, terminal, files, diff, projects, sets, bots, tasks, pending, computers

  static var typeDisplayRepresentation: TypeDisplayRepresentation = "Kivio 页面"
  static var caseDisplayRepresentations: [KivioDestination: DisplayRepresentation] = [
    .new: "新建对话", .terminal: "电脑终端", .files: "电脑文件", .diff: "项目改动",
    .projects: "项目", .sets: "项目集", .bots: "数字员工", .tasks: "任务",
    .pending: "待处理", .computers: "已配对的电脑"
  ]
}

struct OpenKivioPage: AppIntent {
  static var title: LocalizedStringResource = "打开 Kivio 页面"
  static var openAppWhenRun: Bool { true }
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }

  @Parameter(title: "页面") var destination: KivioDestination
  static var parameterSummary: some ParameterSummary {
    Summary("打开 \(\.$destination)")
  }

  @MainActor
  func perform() async throws -> some IntentResult {
    try KivioIntentInbox.open(destination.rawValue)
    return .result()
  }
}

struct TalkToKivio: AppIntent {
  static var title: LocalizedStringResource = "打开 Kivio 语音助手"
  static var description = IntentDescription("打开手机助手并开始听写。说完后用当前模型处理这句话。")
  static var openAppWhenRun: Bool { true }
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }

  @MainActor
  func perform() async throws -> some IntentResult {
    try KivioIntentInbox.open("voice")
    return .result()
  }
}

struct PrepareKivioPhoneDraft: AppIntent {
  static var title: LocalizedStringResource = "交给 Kivio 手机助手"
  static var description = IntentDescription("把所选文字、听写或上一步的结果带到 iPhone 上的手机助手。核对草稿后手动发送。")
  static var openAppWhenRun: Bool { true }
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }

  @Parameter(title: "草稿内容", requestValueDialog: "想交给手机助手什么内容？")
  var text: String

  static var parameterSummary: some ParameterSummary {
    Summary("将 \(\.$text) 交给 Kivio 手机助手")
  }

  @MainActor
  func perform() async throws -> some IntentResult {
    try KivioIntentInbox.open("device", text: text)
    return .result()
  }
}

struct PrepareKivioTask: AppIntent {
  static var title: LocalizedStringResource = "在 Kivio 准备任务"
  static var description = IntentDescription("把口述内容、所选文本或上一步的结果带入项目草稿。核对电脑和内容后手动发送。")
  static var openAppWhenRun: Bool { true }
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }

  @Parameter(title: "任务内容", requestValueDialog: "你想让 Kivio 做什么？")
  var text: String

  static var parameterSummary: some ParameterSummary {
    Summary("在 Kivio 起草 \(\.$text)")
  }

  @MainActor
  func perform() async throws -> some IntentResult {
    try KivioIntentInbox.open("new", text: text)
    return .result()
  }
}

struct KivioActivityCount: AppIntent {
  static var title: LocalizedStringResource = "读取 Kivio 活跃任务数"
  static var description = IntentDescription("读取最近 15 分钟内同步过的任务数量。可在快捷指令中用这个数字判断下一步。")
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }

  @MainActor
  func perform() async throws -> some IntentResult & ReturnsValue<Int> & ProvidesDialog {
    let count = try KivioIntentInbox.activeCount()
    return .result(value: count, dialog: "最近同步的活跃任务有 \(count) 个。")
  }
}

// Both actions return plain text so the next step can use Apple's own
// Reminders, Notes, Translate or Share actions without launching Kivio.
@available(iOS 18.0, *)
struct KivioReadImage: AppIntent {
  static var title: LocalizedStringResource = "用 Kivio 提取图片文字"
  static var description = IntentDescription("在本机识别一张照片或截屏。可从共享表单或上一项操作接收图片。")
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }

  @Parameter(title: "图片", supportedContentTypes: [.image])
  var image: IntentFile

  static var parameterSummary: some ParameterSummary {
    Summary("识别 \(\.$image) 中的文字")
  }

  func perform() async throws -> some IntentResult & ReturnsValue<String> {
    if let file = image.fileURL,
       let length = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
       length > 32 * 1024 * 1024 {
      throw CocoaError(.fileReadTooLarge)
    }
    let result = try await KivioDeviceTools.recognize(image.data)
    return .result(value: result)
  }
}

@available(iOS 18.0, *)
struct KivioReadDocument: AppIntent {
  static var title: LocalizedStringResource = "用 Kivio 读取文稿"
  static var description = IntentDescription("提取 PDF 文字层或 UTF-8 文本。最多 24 页，合计 12000 个字符。")
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }
  @Parameter(title: "文稿", supportedContentTypes: [.pdf, .plainText, .json, .commaSeparatedText])
  var document: IntentFile
  static var parameterSummary: some ParameterSummary {
    Summary("从 \(\.$document) 读取文字")
  }
  func perform() async throws -> some IntentResult & ReturnsValue<String> {
    if let file = document.fileURL,
       let length = try? file.resourceValues(forKeys: [.fileSizeKey]).fileSize,
       length > 32 * 1024 * 1024 {
      throw CocoaError(.fileReadTooLarge)
    }
    let result = try await KivioDeviceTools.readDocument(document.data)
    return .result(value: result)
  }
}

#if canImport(FoundationModels)
@available(iOS 26.0, *)
enum KivioTextMode: String, AppEnum {
  case summary, actions, rewrite, ask

  static var typeDisplayRepresentation: TypeDisplayRepresentation = "文本操作"
  static var caseDisplayRepresentations: [KivioTextMode: DisplayRepresentation] = [
    .summary: "摘要", .actions: "提取待办", .rewrite: "润色", .ask: "问答"
  ]
}

@available(iOS 26.0, *)
struct KivioProcessText: AppIntent {
  static var title: LocalizedStringResource = "用 Kivio 在本机处理文字"
  static var description = IntentDescription("需要可用的 Apple 智能。返回文字，可接入其他快捷指令操作。")
  static var authenticationPolicy: IntentAuthenticationPolicy { .requiresAuthentication }

  @Parameter(title: "文字") var text: String
  @Parameter(title: "操作", default: .summary) var mode: KivioTextMode

  static var parameterSummary: some ParameterSummary {
    Summary("对 \(\.$text) 进行\(\.$mode)")
  }

  func perform() async throws -> some IntentResult & ReturnsValue<String> {
    let result = try await KivioDeviceTools.complete(text, mode: mode.rawValue)
    return .result(value: result)
  }
}
#endif

struct KivioPhoneShortcuts: AppShortcutsProvider {
  static var appShortcuts: [AppShortcut] {
    AppShortcut(
      intent: TalkToKivio(),
      phrases: ["打开 \(.applicationName) 语音助手", "和 \(.applicationName) 说话"],
      shortTitle: "语音助手",
      systemImageName: "waveform"
    )
    AppShortcut(
      intent: PrepareKivioPhoneDraft(),
      phrases: ["交给 \(.applicationName) 手机助手", "在 \(.applicationName) 起草手机消息"],
      shortTitle: "手机助手草稿",
      systemImageName: "iphone"
    )
    AppShortcut(
      intent: PrepareKivioTask(),
      phrases: ["让 \(.applicationName) 帮我做件事", "在 \(.applicationName) 起草任务"],
      shortTitle: "准备任务",
      systemImageName: "square.and.pencil"
    )
    AppShortcut(
      intent: OpenKivioPage(),
      phrases: ["打开 \(.applicationName) 的\(\.$destination)", "用 \(.applicationName) 查看\(\.$destination)"],
      shortTitle: "打开页面",
      systemImageName: "square.grid.2x2"
    )
    AppShortcut(
      intent: KivioActivityCount(),
      phrases: ["\(.applicationName) 有几个任务在运行"],
      shortTitle: "任务数量",
      systemImageName: "checklist"
    )
  }
}
