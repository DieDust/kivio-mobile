package app.kivio.agent

/** Shared by on-device app lookup and public spelling recovery. A reading
 * is a hint, never proof of identity or permission to use a destination. */
internal object NameSounds {
  private val latin by lazy {
    android.icu.text.Transliterator.getInstance("Han-Latin; NFD; [:Nonspacing Mark:] Remove; NFC; Lower")
  }
  @Synchronized fun romanize(name:String):String {
    if(name.all{it.code<128})return name.lowercase().filter(Char::isLetterOrDigit)
    if(android.os.Build.VERSION.SDK_INT<29)return ""
    return runCatching{latin.transliterate(name).filter{it in 'a'..'z' || it.isDigit()}}.getOrDefault("")
  }
}
