#if os(iOS)
  import ExpoModulesCore

  public final class KivioTransportModule: Module {
    public func definition() -> ModuleDefinition {
      Name("KivioTransport")
      Events("frame", "pushUrl", "linkDirectoryChanged")
      OnCreate { [weak self] in
        Task { @MainActor in
          KivioKeyboardCoordinator.shared.start()
        }
        Task {
          await Hub.shared.start { [weak self] event, body in
            self?.sendEvent(event, body)
          }
        }
      }
      Function("setKeyboardModalScopeDepth") { (depth: Int) in
        KivioKeyboardCoordinator.shared.setJsModalScopeDepth(depth)
      }
      Function("getKeyboardOverlap") { () -> Double in
        Double(KivioKeyboardCoordinator.shared.currentOverlapValue())
      }
      AsyncFunction("request") { (action: String, input: String) async -> String in
        await Hub.shared.response(action, input: input)
      }
      OnDestroy {
        Task { await Hub.shared.stop() }
      }
      View(KivioKeyboardSpacerView.self) {
        Prop("baseInset") { (view: KivioKeyboardSpacerView, value: Double) in
          view.setBaseInset(value)
        }
        Prop("active") { (view: KivioKeyboardSpacerView, value: Bool) in
          view.active = value
        }
        Prop("inModal") { (view: KivioKeyboardSpacerView, value: Bool) in
          view.setInModal(value)
        }
        Prop("reduceMotion") { (view: KivioKeyboardSpacerView, value: Bool) in
          view.reduceMotion = value
        }
        OnViewDidUpdateProps { (view: KivioKeyboardSpacerView) in
          view.syncFromCurrentState(animated: false)
        }
      }
    }
  }
#endif
