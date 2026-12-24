package app.kivio.agent

import java.text.Normalizer

/** A property of an identified search editor, never a command or a source
 * of names. "Supports" is a preference. "Only" and "unsupported" constrain
 * phonetic expansions, including ones proposed by a remote planner. */
internal enum class SearchHint(val signal:String,private val allowFull:Boolean=true,private val allowShort:Boolean=true) {
  UNKNOWN(""), FULL("pinyin"), INITIALS("initials"), BOTH("pinyin+initials"),
  FULL_ONLY("pinyin-only",allowShort=false), INITIALS_ONLY("initials-only",allowFull=false),
  NO_FULL("no-full-pinyin",allowFull=false), NO_INITIALS("no-initials",allowShort=false),
  NO_PINYIN("no-pinyin",false,false), LITERAL("literal-only",false,false);

  /** A field advertising one specific mode is different from an ordinary
   * editor with no hint. An observed alias remains usable evidence. */
  val constrained get()=this==NO_PINYIN || this==LITERAL || this==FULL_ONLY || this==INITIALS_ONLY

  companion object {
    private val initials=Regex("""(?:拼音)?首字母|(?:pinyin\s+)?\binitials\b""",RegexOption.IGNORE_CASE)
    private val full=Regex("""全拼|拼音|\bpinyin\b""",RegexOption.IGNORE_CASE)
    private val literal=Regex("""(?:仅|只)(?:支持|限)?(?:姓名|中文|原名|汉字)(?:搜索|查找)?|(?:exact|literal) name only""",RegexOption.IGNORE_CASE)
    private val negated=Regex("""不支持|不能|不含|未支持|无法|禁止|\b(?:no|not|without|unavailable|unsupported)\b""",RegexOption.IGNORE_CASE)
    private val exclusive=Regex("""仅(?:支持|限|可|用)?|只(?:支持|能|可|用|限)|\bonly\b""",RegexOption.IGNORE_CASE)
    private val clauses=Regex("""[,，；;。]|但是?|(?=(?:不支持|不含|未支持|无法|禁止))|\bbut\b""",RegexOption.IGNORE_CASE)
    fun of(label:CharSequence?):SearchHint {
      val hint=label?.toString()?.trim()?.takeIf{it.length in 2..64 && it.none(Char::isISOControl)}?:return UNKNOWN
      if(literal.matches(hint))return LITERAL
      var yesFull=false
      var yesShort=false
      var noFull=false
      var noShort=false
      var noPinyin=false
      for(part in clauses.split(hint)){
        val short=initials.containsMatchIn(part)
        val rest=initials.replace(part," ")
        val long=full.containsMatchIn(rest)
        if(negated.containsMatchIn(part)){
          if(short)noShort=true
          if(long)noFull=true
          if(long && "全拼" !in rest && !rest.contains("full",true))noPinyin=true
        }else{
          if(short)yesShort=true
          if(long)yesFull=true
        }
      }
      // "No pinyin" excludes both forms unless the field explicitly
      // advertises initials separately. Never invent a positive capability.
      val only=exclusive.containsMatchIn(hint)
      return when{
        noFull && (noShort || noPinyin && !yesShort)->NO_PINYIN
        noFull->if(yesShort)INITIALS_ONLY else NO_FULL
        noShort->if(yesFull)FULL_ONLY else NO_INITIALS
        yesShort && yesFull->BOTH
        yesShort->if(only)INITIALS_ONLY else INITIALS
        yesFull->if(only)FULL_ONLY else FULL
        else->UNKNOWN
      }
    }
    // Compare attempted spellings only. Never use this key to match people.
    fun queryKey(term:String)=Normalizer.normalize(term,Normalizer.Form.NFKC)
      .lowercase().filterNot{it.isWhitespace() || it=='\'' || it=='-'}
  }

  fun options(queries:List<String>,tried:Collection<String>):List<String> {
    val candidates=listOfNotNull(queries.getOrNull(1)?.takeIf{allowFull},queries.getOrNull(2)?.takeIf{allowShort})
    val remaining=candidates.filter{candidate->tried.none{queryKey(it)==queryKey(candidate)}}
    return if(this==INITIALS)remaining.asReversed() else remaining
  }
  fun alternative(queries:List<String>,tried:Collection<String>)=options(queries,tried).firstOrNull()
}
