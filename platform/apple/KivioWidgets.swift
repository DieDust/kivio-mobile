import ActivityKit
import SwiftUI
import WidgetKit

// MARK: - Kivio Brand Vector Mark (viewBox 0 0 100 100, matches src/ui/kit.tsx)

private struct KivioMarkShape: Shape {
  private static let upperWave: [(CGFloat, CGFloat)] = [
    (58.95, 24.69), (55.38, 25.45), (52.20, 26.58), (49.00, 28.25),
    (46.31, 30.16), (44.12, 32.05), (40.08, 36.14), (31.11, 45.61),
    (30.90, 45.92), (30.96, 46.28), (32.43, 48.05), (33.70, 48.95),
    (35.33, 49.41), (37.10, 49.14), (37.99, 48.70), (39.05, 47.86),
    (44.20, 42.70), (47.29, 40.10), (48.96, 39.06), (50.82, 38.22),
    (52.45, 37.69), (54.27, 37.34), (56.17, 37.26), (58.07, 37.36),
    (61.26, 38.21), (64.65, 39.95), (68.04, 42.54), (73.43, 47.46),
    (76.15, 49.62), (78.69, 51.13), (81.22, 52.12), (82.75, 52.47),
    (85.46, 52.73), (97.65, 52.72), (98.00, 52.58), (97.92, 52.25),
    (88.95, 41.16), (83.91, 35.35), (80.56, 31.91), (77.41, 29.37),
    (75.27, 27.98), (73.14, 26.87), (71.02, 26.01), (68.33, 25.20),
    (64.31, 24.57), (61.87, 24.51),
  ]

  private static let lowerWave: [(CGFloat, CGFloat)] = [
    (2.04, 46.95), (1.94, 47.15), (2.10, 47.45), (11.18, 59.80),
    (15.38, 65.09), (18.44, 68.27), (21.12, 70.49), (24.78, 72.78),
    (28.59, 74.37), (32.07, 75.20), (35.84, 75.49), (39.32, 75.19),
    (43.13, 74.16), (46.83, 72.44), (49.74, 70.48), (52.09, 68.49),
    (54.91, 65.61), (62.42, 57.40), (66.44, 53.00), (67.04, 52.13),
    (65.93, 50.62), (64.45, 49.39), (62.95, 48.94), (61.35, 49.04),
    (60.39, 49.40), (59.43, 50.07), (52.20, 57.49), (50.18, 59.27),
    (48.27, 60.60), (45.88, 61.76), (43.35, 62.43), (40.99, 62.62),
    (38.87, 62.45), (36.94, 61.95), (35.41, 61.33), (32.21, 59.40),
    (29.55, 57.16), (22.92, 50.78), (21.05, 49.40), (18.76, 48.15),
    (16.57, 47.39), (13.82, 46.93),
  ]

  func path(in rect: CGRect) -> Path {
    var path = Path()
    let sx = rect.width / 100.0
    let sy = rect.height / 100.0
    func addPolygon(_ pts: [(CGFloat, CGFloat)]) {
      guard let first = pts.first else { return }
      path.move(to: CGPoint(x: rect.minX + first.0 * sx, y: rect.minY + first.1 * sy))
      for pt in pts.dropFirst() {
        path.addLine(to: CGPoint(x: rect.minX + pt.0 * sx, y: rect.minY + pt.1 * sy))
      }
      path.closeSubpath()
    }
    addPolygon(Self.upperWave)
    addPolygon(Self.lowerWave)
    return path
  }
}

private struct KivioMark: View {
  let height: CGFloat
  let color: Color

  var body: some View {
    KivioMarkShape()
      .fill(color)
      .frame(width: height * 1.42, height: height)
      .accessibilityHidden(true)
  }
}

// MARK: - T3 Semantic Phase Palette & Symbols

private struct PhaseVisuals {
  let colorScheme: ColorScheme
  let isLuminanceReduced: Bool
  let renderingMode: WidgetRenderingMode

  private var isLight: Bool { colorScheme == .light }
  private var monochrome: Bool { renderingMode == .accented || renderingMode == .vibrant }

  func tint(for phase: KivioActivity.Phase?) -> Color {
    if isLuminanceReduced { return .secondary }
    if monochrome { return .primary }
    switch phase {
    case .waitingForApproval:
      return isLight
        ? Color(red: 0.851, green: 0.467, blue: 0.024) // #d97706
        : Color(red: 0.988, green: 0.827, blue: 0.302) // #fcd34d
    case .waitingForInput:
      return isLight
        ? Color(red: 0.310, green: 0.275, blue: 0.898) // #4f46e5
        : Color(red: 0.647, green: 0.706, blue: 0.988) // #a5b4fc
    case .failed:
      return isLight
        ? Color(red: 0.863, green: 0.149, blue: 0.149) // #dc2626
        : Color(red: 0.988, green: 0.647, blue: 0.647) // #fca5a5
    case .completed:
      return isLight
        ? Color(red: 0.020, green: 0.588, blue: 0.412) // #059669
        : Color(red: 0.431, green: 0.906, blue: 0.718) // #6ee7b7
    case .stale:
      return .secondary
    case .starting, .running, .none:
      return isLight
        ? Color(red: 0.008, green: 0.518, blue: 0.780) // #0284c7
        : Color(red: 0.490, green: 0.827, blue: 0.988) // #7dd3fc
    }
  }

  static func symbol(for phase: KivioActivity.Phase) -> String {
    switch phase {
    case .waitingForApproval: return "exclamationmark.circle.fill"
    case .waitingForInput: return "questionmark.circle.fill"
    case .failed: return "xmark.octagon.fill"
    case .completed: return "checkmark.circle.fill"
    case .starting: return "circle.dotted"
    case .stale: return "clock.arrow.circlepath"
    case .running: return "circle.dashed"
    }
  }
}

// MARK: - Resolved Presentation Model (Stale-safe & Priority-ordered)

private struct ResolvedActivity {
  let state: KivioActivity.ContentState
  let isStale: Bool
  let rows: [KivioActivity.Row]
  let attentionRow: KivioActivity.Row?
  let failedRow: KivioActivity.Row?
  let heroRow: KivioActivity.Row?

  init(state: KivioActivity.ContentState, isStale: Bool) {
    self.state = state
    self.isStale = isStale
    let adjusted = isStale
      ? state.rows.map { row -> KivioActivity.Row in
          row.phase.isInFlight
            ? KivioActivity.Row(
                title: row.title,
                context: row.context,
                phase: .stale,
                status: state.staleLabel
              )
            : row
        }
      : state.rows
    let ordered = adjusted.sorted { $0.phase.priority < $1.phase.priority }
    self.rows = ordered
    self.attentionRow = ordered.first {
      $0.phase == .waitingForApproval || $0.phase == .waitingForInput
    }
    self.failedRow = ordered.first { $0.phase == .failed }
    self.heroRow = attentionRow ?? failedRow ?? ordered.first
  }

  var allDone: Bool { state.activeCount == 0 && !state.active }
  var showCompactGlyph: Bool {
    attentionRow == nil && failedRow == nil && !allDone && !isStale && state.active
  }

  var headerSummary: String {
    if isStale && !allDone { return state.staleLabel }
    return state.summary
  }

  var compactTrailingText: String {
    if isStale && !allDone { return state.staleLabel }
    if !state.compactLabel.isEmpty { return state.compactLabel }
    if state.activeCount > 0 { return "\(state.activeCount)" }
    return state.summary
  }

  var startedDate: Date? {
    guard let ts = state.startedAt, ts > 0, !isStale, state.active else { return nil }
    return Date(timeIntervalSince1970: ts)
  }
}

// MARK: - Shared Compact Row & Banner Views

private struct ActivityRowView: View {
  let row: KivioActivity.Row
  let visuals: PhaseVisuals
  var compact: Bool = false

  var body: some View {
    HStack(spacing: 6) {
      Text(row.title)
        .font(.system(size: compact ? 12 : 13, weight: .semibold))
        .foregroundStyle(.primary)
        .lineLimit(1)
      if !compact && !row.context.isEmpty {
        Text(row.context)
          .font(.system(size: 11))
          .foregroundStyle(.secondary)
          .lineLimit(1)
      }
      Spacer(minLength: 6)
      Text(row.status)
        .font(.system(size: 11, weight: .semibold))
        .foregroundStyle(visuals.tint(for: row.phase))
        .lineLimit(1)
        .layoutPriority(1)
    }
  }
}

private struct LockScreenBannerView: View {
  let resolved: ResolvedActivity
  @Environment(\.colorScheme) private var colorScheme
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let visuals = PhaseVisuals(
      colorScheme: colorScheme,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    let headerTint = visuals.tint(for: resolved.heroRow?.phase)
    VStack(alignment: .leading, spacing: 6) {
      HStack(spacing: 6) {
        KivioMark(height: 13, color: resolved.state.active ? headerTint : .primary)
        Spacer(minLength: 4)
        HStack(spacing: 5) {
          Text(resolved.headerSummary)
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(resolved.allDone ? headerTint : .primary)
            .lineLimit(1)
          if !resolved.isStale && !resolved.state.attention.isEmpty {
            Text("·")
              .font(.system(size: 13))
              .foregroundStyle(.secondary)
            Text(resolved.state.attention)
              .font(.system(size: 13, weight: .semibold))
              .foregroundStyle(headerTint)
              .lineLimit(1)
          }
        }
        Spacer(minLength: 4)
        if let started = resolved.startedDate, resolved.attentionRow == nil {
          Text(started, style: .timer)
            .font(.caption.monospacedDigit())
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.trailing)
            .frame(maxWidth: 46, alignment: .trailing)
        } else if !resolved.state.time.isEmpty {
          Text(resolved.state.time)
            .font(.caption.monospacedDigit())
            .foregroundStyle(.secondary)
            .lineLimit(1)
        }
      }

      if resolved.rows.isEmpty {
        if !resolved.state.time.isEmpty && resolved.startedDate != nil {
          Text(resolved.state.time)
            .font(.caption)
            .foregroundStyle(.secondary)
            .lineLimit(1)
        }
      } else {
        VStack(alignment: .leading, spacing: 4) {
          ForEach(Array(resolved.rows.prefix(5).enumerated()), id: \.offset) { _, row in
            ActivityRowView(row: row, visuals: visuals)
          }
        }
      }
    }
    .padding(14)
    .opacity(resolved.isStale ? 0.72 : 1)
    .widgetURL(resolved.state.url)
  }
}

// MARK: - Home Screen Widget (Small & Medium)

private struct Entry: TimelineEntry {
  let date: Date
  let model: KivioActivity.ContentState
}

private struct Provider: TimelineProvider {
  func placeholder(in context: Context) -> Entry { Entry(date: Date(), model: .idle) }
  func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) { completion(load()) }
  func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
    completion(Timeline(entries: [load()], policy: .never))
  }
  private func load() -> Entry {
    let state = KivioActivity.shared?.data(forKey: KivioActivity.key).flatMap {
      try? JSONDecoder().decode(KivioActivity.ContentState.self, from: $0)
    }
    return Entry(date: Date(), model: state ?? .idle)
  }
}

private struct HomeWidgetView: View {
  let state: KivioActivity.ContentState
  @Environment(\.widgetFamily) private var family
  @Environment(\.colorScheme) private var colorScheme
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let resolved = ResolvedActivity(state: state, isStale: false)
    let visuals = PhaseVisuals(
      colorScheme: colorScheme,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    let tint = visuals.tint(for: resolved.heroRow?.phase)
    let isSmall = family == .systemSmall

    VStack(alignment: .leading, spacing: isSmall ? 8 : 7) {
      HStack(spacing: 6) {
        KivioMark(height: isSmall ? 14 : 15, color: state.active ? tint : .primary)
        Text(resolved.headerSummary)
          .font(.system(size: 13, weight: .semibold))
          .foregroundStyle(state.active ? tint : .primary)
          .lineLimit(1)
        Spacer(minLength: 0)
        if !isSmall && !state.time.isEmpty {
          Text(state.time)
            .font(.caption2.monospacedDigit())
            .foregroundStyle(.secondary)
            .lineLimit(1)
        }
      }

      if resolved.rows.isEmpty {
        Spacer(minLength: 0)
        Text(state.time.isEmpty ? "Kivio" : state.time)
          .font(.caption)
          .foregroundStyle(.secondary)
          .lineLimit(2)
      } else {
        VStack(alignment: .leading, spacing: 5) {
          ForEach(Array(resolved.rows.prefix(isSmall ? 2 : 3).enumerated()), id: \.offset) { _, row in
            ActivityRowView(row: row, visuals: visuals, compact: isSmall)
          }
        }
        Spacer(minLength: 0)
      }
    }
    .widgetURL(state.url)
  }
}

private struct StatusWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: KivioActivity.kind, provider: Provider()) { item in
      if #available(iOSApplicationExtension 17.0, *) {
        HomeWidgetView(state: item.model)
          .containerBackground(.background, for: .widget)
      } else {
        HomeWidgetView(state: item.model)
          .padding(14)
      }
    }
    .configurationDisplayName("Kivio")
    .description("Agent & task status")
    .supportedFamilies([.systemSmall, .systemMedium])
  }
}

// MARK: - Private, destination-only shortcuts

// This widget has no access to the contents of the activity timeline. Links
// open screens; the user still chooses the host and connects to the terminal.
private struct QuickEntry: TimelineEntry {
  let date = Date()
}

private struct QuickProvider: TimelineProvider {
  func placeholder(in context: Context) -> QuickEntry { QuickEntry() }
  func getSnapshot(in context: Context, completion: @escaping (QuickEntry) -> Void) {
    completion(QuickEntry())
  }
  func getTimeline(in context: Context, completion: @escaping (Timeline<QuickEntry>) -> Void) {
    completion(Timeline(entries: [QuickEntry()], policy: .never))
  }
}

private struct QuickLinks: View {
  @Environment(\.locale) private var locale

  @ViewBuilder
  private func item(_ action: String, _ icon: String, _ zh: String, _ en: String) -> some View {
    let title = locale.language.languageCode?.identifier == "zh" ? zh : en
    if let url = URL(string: "kiviomobile://quick/\(action)") {
      Link(destination: url) {
        HStack(spacing: 8) {
          Image(systemName: icon)
            .font(.system(size: 16, weight: .medium))
            .foregroundStyle(.blue)
            .widgetAccentable()
            .frame(width: 21)
          Text(title)
            .font(.system(size: 14, weight: .semibold))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
        }
        .foregroundStyle(.primary)
        .padding(.horizontal, 12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        .background(Color.primary.opacity(0.055), in: RoundedRectangle(cornerRadius: 16, style: .continuous))
        .contentShape(Rectangle())
      }
      .accessibilityLabel(Text(title))
    }
  }

  var body: some View {
    VStack(spacing: 8) {
      HStack(spacing: 8) {
        item("new", "square.and.pencil", "新建对话", "New chat")
        item("terminal", "terminal", "电脑终端", "Terminal")
      }
      HStack(spacing: 8) {
        item("projects", "folder", "项目", "Projects")
        item("pending", "checkmark.circle", "待处理", "Needs you")
      }
    }
    .widgetURL(URL(string: "kiviomobile://quick/computers"))
  }
}

private struct QuickWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: "app.kivio.mobile.quick", provider: QuickProvider()) { _ in
      if #available(iOSApplicationExtension 17.0, *) {
        QuickLinks().containerBackground(.background, for: .widget)
      } else {
        QuickLinks().padding(14)
      }
    }
    .configurationDisplayName("Kivio · Quick actions")
    .description("New chat, terminal, projects and approvals")
    .supportedFamilies([.systemMedium])
  }
}

// MARK: - Live Activity & Dynamic Island (T3 Code Mobile Discipline)

private struct DynamicIslandLeadingView: View {
  let resolved: ResolvedActivity
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let visuals = PhaseVisuals(
      colorScheme: .dark,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    let tint = visuals.tint(for: resolved.heroRow?.phase)
    HStack(spacing: 5) {
      KivioMark(height: 14, color: tint)
      Text(
        resolved.allDone || resolved.isStale
          ? resolved.compactTrailingText
          : "\(max(1, resolved.state.activeCount))"
      )
      .font(.system(size: 13, weight: .bold).monospacedDigit())
      .foregroundStyle(tint)
      .lineLimit(1)
    }
    .padding(.leading, 4)
    .padding(.vertical, 2)
  }
}

private struct DynamicIslandTrailingView: View {
  let resolved: ResolvedActivity
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let visuals = PhaseVisuals(
      colorScheme: .dark,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    let tint = visuals.tint(for: resolved.heroRow?.phase)
    Group {
      if !resolved.isStale && !resolved.state.attention.isEmpty {
        Text(resolved.state.attention)
          .font(.system(size: 12, weight: .semibold))
          .foregroundStyle(tint)
          .lineLimit(1)
      } else if let started = resolved.startedDate {
        Text(started, style: .timer)
          .font(.caption.weight(.medium).monospacedDigit())
          .foregroundStyle(.secondary)
          .multilineTextAlignment(.trailing)
          .frame(maxWidth: 50, alignment: .trailing)
      } else if !resolved.state.time.isEmpty {
        Text(resolved.state.time)
          .font(.caption.monospacedDigit())
          .foregroundStyle(.secondary)
          .lineLimit(1)
      }
    }
    .padding(.trailing, 4)
    .padding(.vertical, 2)
  }
}

private struct DynamicIslandBottomView: View {
  let resolved: ResolvedActivity
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let visuals = PhaseVisuals(
      colorScheme: .dark,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    VStack(alignment: .leading, spacing: 5) {
      if resolved.rows.isEmpty {
        Text(resolved.headerSummary)
          .font(.subheadline.weight(.semibold))
          .foregroundStyle(.primary)
          .lineLimit(2)
          .frame(maxWidth: .infinity, alignment: .leading)
      } else {
        ForEach(Array(resolved.rows.prefix(3).enumerated()), id: \.offset) { _, row in
          ActivityRowView(row: row, visuals: visuals)
        }
      }
    }
    .padding(.horizontal, 6)
    .padding(.vertical, 2)
  }
}

private struct DynamicIslandCompactLeadingView: View {
  let resolved: ResolvedActivity
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let visuals = PhaseVisuals(
      colorScheme: .dark,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    KivioMark(height: 13, color: visuals.tint(for: resolved.heroRow?.phase))
      .padding(.leading, 2)
  }
}

private struct DynamicIslandCompactTrailingView: View {
  let resolved: ResolvedActivity
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let visuals = PhaseVisuals(
      colorScheme: .dark,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    let tint = visuals.tint(for: resolved.heroRow?.phase)
    if resolved.showCompactGlyph {
      Image(systemName: PhaseVisuals.symbol(for: resolved.heroRow?.phase ?? .running))
        .font(.system(size: 13, weight: .semibold))
        .foregroundStyle(tint)
        .padding(.trailing, 2)
    } else {
      Text(resolved.compactTrailingText)
        .font(.system(size: 11, weight: .semibold).monospacedDigit())
        .foregroundStyle(tint)
        .lineLimit(1)
        .minimumScaleFactor(0.55)
        .padding(.trailing, 2)
    }
  }
}

private struct DynamicIslandMinimalView: View {
  let resolved: ResolvedActivity
  @Environment(\.isLuminanceReduced) private var isLuminanceReduced
  @Environment(\.widgetRenderingMode) private var renderingMode

  var body: some View {
    let visuals = PhaseVisuals(
      colorScheme: .dark,
      isLuminanceReduced: isLuminanceReduced,
      renderingMode: renderingMode
    )
    if let hero = resolved.heroRow {
      Image(systemName: PhaseVisuals.symbol(for: hero.phase))
        .font(.system(size: 12.5, weight: .semibold))
        .foregroundStyle(visuals.tint(for: hero.phase))
    } else {
      KivioMark(height: 11, color: visuals.tint(for: nil))
    }
  }
}

private struct WorkActivity: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: KivioActivity.self) { context in
      LockScreenBannerView(
        resolved: ResolvedActivity(state: context.state, isStale: context.isStale)
      )
    } dynamicIsland: { context in
      let resolved = ResolvedActivity(state: context.state, isStale: context.isStale)
      return DynamicIsland {
        DynamicIslandExpandedRegion(.leading) {
          DynamicIslandLeadingView(resolved: resolved)
        }
        DynamicIslandExpandedRegion(.trailing) {
          DynamicIslandTrailingView(resolved: resolved)
        }
        DynamicIslandExpandedRegion(.bottom) {
          DynamicIslandBottomView(resolved: resolved)
        }
      } compactLeading: {
        DynamicIslandCompactLeadingView(resolved: resolved)
      } compactTrailing: {
        DynamicIslandCompactTrailingView(resolved: resolved)
      } minimal: {
        DynamicIslandMinimalView(resolved: resolved)
      }
      .widgetURL(context.state.url)
    }
  }
}

@main
struct KivioWidgets: WidgetBundle {
  var body: some Widget {
    StatusWidget()
    QuickWidget()
    WorkActivity()
  }
}
