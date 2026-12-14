#if os(iOS)
  import ExpoModulesCore

  public final class KivioTransportModule: Module {
    public func definition() -> ModuleDefinition {
      Name("KivioTransport")
      Events("frame", "pushUrl")
      OnCreate { [weak self] in
        Task {
          await Hub.shared.start { [weak self] event, body in
            self?.sendEvent(event, body)
          }
        }
      }
      AsyncFunction("request") { (action: String, input: String) async -> String in
        await Hub.shared.response(action, input: input)
      }
      OnDestroy {
        Task { await Hub.shared.stop() }
      }
    }
  }
#endif
