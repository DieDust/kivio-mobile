import ActivityKit
import SwiftUI
import WidgetKit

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
private struct Summary: View {
  let state: KivioActivity.ContentState
  var body: some View {
    HStack(spacing: 12) {
      Image(systemName: state.active ? "bubble.left.and.exclamationmark.bubble.right" : "tray")
        .font(.title2).foregroundStyle(.blue)
      VStack(alignment: .leading, spacing: 4) {
        if state.summary != "Kivio" { Text("Kivio").font(.caption.weight(.semibold)).foregroundStyle(.secondary) }
        Text(state.summary).font(.headline).lineLimit(2)
        if !state.time.isEmpty { Text(state.time).font(.caption).foregroundStyle(.secondary) }
      }
      Spacer(minLength: 0)
    }.widgetURL(state.url)
  }
}
private struct StatusWidget: Widget {
  var body: some WidgetConfiguration {
    StaticConfiguration(kind: KivioActivity.kind, provider: Provider()) { item in
      if #available(iOSApplicationExtension 17.0, *) {
        Summary(state: item.model).containerBackground(.background, for: .widget)
      } else {
        Summary(state: item.model).padding()
      }
    }
    .configurationDisplayName("Kivio")
    .description("Work status")
    .supportedFamilies([.systemSmall, .systemMedium])
  }
}
private struct WorkActivity: Widget {
  var body: some WidgetConfiguration {
    ActivityConfiguration(for: KivioActivity.self) { context in
      Summary(state: context.state).padding().opacity(context.isStale ? 0.65 : 1)
    } dynamicIsland: { context in
      DynamicIsland {
        DynamicIslandExpandedRegion(.leading) {
          Label("Kivio", systemImage: context.state.active ? "sparkles" : "tray")
            .font(.caption.weight(.semibold))
            .foregroundStyle(.blue)
        }
        DynamicIslandExpandedRegion(.trailing) {
          Text(context.state.time)
            .font(.caption)
            .monospacedDigit()
            .foregroundStyle(.secondary)
        }
        DynamicIslandExpandedRegion(.bottom) {
          Text(context.state.summary)
            .font(.subheadline.weight(.semibold))
            .lineLimit(2)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
      } compactLeading: {
        Image(systemName: "bubble.left.fill").foregroundStyle(.blue)
      } compactTrailing: {
        Text(context.state.summary.split(separator: " ").last.map(String.init) ?? "K")
          .font(.caption.weight(.semibold))
          .monospacedDigit()
          .lineLimit(1)
      } minimal: {
        Text("K").font(.headline)
      }.widgetURL(context.state.url)
    }
  }
}
@main
struct KivioWidgets: WidgetBundle {
  var body: some Widget {
    StatusWidget()
    WorkActivity()
  }
}
