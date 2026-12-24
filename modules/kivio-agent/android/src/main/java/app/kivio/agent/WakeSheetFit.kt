package app.kivio.agent

/** Height above the IME in dp. Keep the live EditText in place during rotation. */
internal data class WakeSheetFit(val grip:Boolean, val composerOnly:Boolean) {
  companion object {
    fun measure(height:Int, editing:Boolean, review:Boolean, hasContent:Boolean):WakeSheetFit {
      if(review) return WakeSheetFit(height>=250,false)
      // The sheet margins, input padding and header take 78dp before the
      // multiline field. During typing the keyboard can leave just 120dp.
      val focus=editing && height < (if(hasContent) 250 else 168)
      return WakeSheetFit(!focus && height>=206,focus)
    }
  }
}
