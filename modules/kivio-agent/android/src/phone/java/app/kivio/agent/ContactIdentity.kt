package app.kivio.agent

import java.text.Normalizer

/** A comparison key for a display label, never an identifier for choosing a
 * row. Preserve digits, punctuation and word boundaries. Full NFKC would
 * also erase subscripts, superscripts and other meaningful distinctions. */
internal object ContactIdentity {
  private val blanks=Regex("""[\p{Zs}\t]+""")
  fun displayKey(raw:String):String{
    val clean=Normalizer.normalize(raw,Normalizer.Form.NFC).replace(blanks," ").trim()
    return buildString{
      for(c in clean)append(when(c){
        in 'Ａ'..'Ｚ',in 'ａ'..'ｚ',in '０'..'９'->c-0xfee0
        '’','＇'->'\''
        else->c
      })
    }
  }
}
