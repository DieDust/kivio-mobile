package app.kivio.agent

internal enum class LiveSessionAction { KEEP, STOP }

internal object LiveSessionPolicy {
  fun onSystemDialogs(
    systemSession: Boolean,
    live: Boolean,
    locked: Boolean,
    microphoneGranted: Boolean,
  ): LiveSessionAction = if (systemSession && live && !locked && microphoneGranted)
    LiveSessionAction.KEEP else LiveSessionAction.STOP

  // Only an unedited, provisional live caption belongs to a failed recognition.
  // A dictation draft, a correction or a final result stays with the editor.
  fun discardFailedPreview(live:Boolean, focused:Boolean, partial:String, draft:String) =
    live && !focused && partial.isNotBlank() && partial == draft
}
