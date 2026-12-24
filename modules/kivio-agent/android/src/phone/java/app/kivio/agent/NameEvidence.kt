package app.kivio.agent

import java.text.Normalizer

/** Compare actual labels on one surface. Equality is the sole automatic
 * match. Sound, an alias and a typo are suggestions, not proof of identity. */
internal class NameEvidence(val heard:String,private val romanize:(String)->String,private val file:Boolean=false){
  enum class Match { EXACT, FORM, SOUND, NEAR, NONE }
  companion object {
    // A stable empty placeholder commonly precedes the first real results.
    // Positive results may settle earlier, without waiting for this budget.
    const val EMPTY_OBSERVATIONS=9
    // Count before truncating. Two canonically equivalent rows with the
    // same visible remark cannot be distinguished by position alone.
    fun <T> distinguishable(rows:List<T>,visible:Iterable<T> = rows,identity:(T)->Pair<String,String>):List<T>{
      fun key(row:T)=identity(row).let{(name,detail)->
        ContactIdentity.displayKey(name) to ContactIdentity.displayKey(detail)
      }
      // A model may return only one of two identical rows. Count the
      // complete observation before filtering it down to proposed matches.
      val counts=visible.groupingBy(::key).eachCount()
      return rows.filter{counts[key(it)]==1}.take(6)
    }
  }
  private fun han(c:Char)=Character.UnicodeScript.of(c.code)==Character.UnicodeScript.HAN
  private val basic=Regex("""[\p{IsHan}a-zA-Z0-9 ]+""")
  private val spellings=mutableMapOf<String,String>()
  private fun sound(name:String)=if(name.length !in 2..48 || !basic.matches(name))"" else
    spellings.getOrPut(name){romanize(name).lowercase().filter{it in 'a'..'z' || it in '0'..'9'}}
  private fun stem(value:String)=if(file && value.substringAfterLast('.', "").let{
    it.length in 1..8 && it.all(Char::isLetterOrDigit)})value.substringBeforeLast('.') else value
  private val literal=stem(heard)
  private val ascii by lazy{sound(literal)}
  private fun compact(value:String)=value.lowercase().filterNot(Char::isWhitespace)
  val section by lazy{
    val lead=if(literal.firstOrNull()?.let(::han)==true)ascii.firstOrNull() else literal.firstOrNull()?.lowercaseChar()
    lead?.takeIf{it in 'a'..'z'}?.uppercase().orEmpty()
  }
  val queries by lazy{
    val extra=if(literal.length in 2..12 && literal.all(::han) && ascii.length in 3..48){
      val initials=literal.mapNotNull{romanize(it.toString()).lowercase().firstOrNull()}.joinToString("")
      listOf(ascii,initials).filter{q->q.length>=2 && q.all{it in 'a'..'z'}}
    }else emptyList()
    (listOf(heard)+extra).distinct()
  }
  // Only use these broader matches inside a messaging app's friend results.
  // General document and page lookup still use match() below.
  // Comparison only. Search, confirmation and final chat verification keep
  // the original text. Width, accents and punctuation are not identity proof.
  private fun contactForm(value:String)=buildString{
    for(c in Normalizer.normalize(value,Normalizer.Form.NFC).lowercase())append(when(c){
      in 'ａ'..'ｚ',in '０'..'９'->c-0xfee0
      in '₀'..'₉'->'0'+(c-'₀')
      '’','＇'->'\''
      else->c
    })
  }
  private val term by lazy{contactForm(heard).filterNot(Char::isWhitespace)}
  private fun containsName(candidate:String):Boolean{
    val form=contactForm(candidate)
    val key=form.filterNot(Char::isWhitespace)
    if(!term.any(Char::isLetterOrDigit) || term !in key)return false
    // A standalone initial can have a remark, but shouldn't match inside
    // every longer word. Keep complete digit sequences, including zeroes.
    if(term.length==1 && term[0].isLetter() && !han(term[0])){
      fun adjacent(i:Int)=form.getOrNull(i)?.let{it.isLetterOrDigit() && !han(it)}==true
      return form.indices.any{form[it]==term[0] && !adjacent(it-1) && !adjacent(it+1)}
    }
    return term.none(Char::isDigit) || term.filter(Char::isDigit)==key.filter(Char::isDigit)
  }
  private val readings=mutableMapOf<Char,String>()
  private fun syllable(c:Char)=if(!han(c))"" else readings.getOrPut(c){
    romanize(c.toString()).lowercase().takeIf{part->part.all{it in 'a'..'z'}}.orEmpty()
  }
  private val spoken by lazy{
    if(file || term.length !in 2..12 || !term.all(::han))null
    else term.map(::syllable).takeIf{parts->parts.none{it.isEmpty()}}
  }
  val contactQueries by lazy{
    // Keep the original transcription for the first search, including spaces.
    // Don't silently drop an unpronounceable character from the next queries.
    val parts=spoken
    if(parts==null)listOf(heard) else {
      val full=sound(term)
      if(full.length !in 3..48 || full.any{it !in 'a'..'z'})listOf(heard)
      else listOf(heard,full,parts.joinToString(""){it.first().uppercase()}).distinct()
    }
  }
  fun searchEvent(query:String)=when{
    query==heard->"find_contact"
    query.equals(contactQueries.getOrNull(1),ignoreCase=true)->"contact_pinyin"
    query.equals(contactQueries.getOrNull(2),ignoreCase=true)->"contact_initials"
    else->"find_contact"
  }
  private fun initials(name:String)=name.map{c->
    when {
      han(c)->syllable(c).take(1).ifBlank{" "}
      c.lowercaseChar() in 'a'..'z'->c.lowercaseChar().toString()
      else->" "
    }
  }.joinToString("")

  fun contactCandidate(candidate:String,query:String)=contactRank(candidate,query)!=Match.NONE
  fun contactRank(candidate:String,query:String):Match{
    if(file || !LookupTarget.accepts(candidate) || candidate.length>48)return Match.NONE
    if(query!=heard && query !in contactQueries)return Match.NONE
    if(candidate==heard)return Match.EXACT
    if(containsName(candidate))return Match.FORM
    if(match(candidate)!=Match.NONE)return Match.SOUND
    val name=compact(candidate)
    // Even the first results can mix an exact name with longer homophones.
    // Match contiguous, complete syllables inside the displayed name. A flat
    // pinyin substring could conflate two syllables with a single different one.
    val parts=spoken
    if(parts!=null && (0..(name.length-parts.size)).any{start->
      parts.indices.all{syllable(name[start+it])==parts[it]}
    })return Match.SOUND
    val key=compact(query)
    if(key.length<2 || key.any{it !in 'a'..'z'})return Match.NONE
    if(key in name)return Match.SOUND
    // Initials alone are considered only during an initials search.
    val hit=if(query==contactQueries.getOrNull(2) || query==heard && key.length==2)
      key in initials(name)
      else query==heard && key.length>=3 && key in sound(name)
    return if(hit)Match.SOUND else Match.NONE
  }
  fun match(candidate:String):Match {
    if(!LookupTarget.accepts(candidate))return Match.NONE
    if(candidate==heard)return Match.EXACT
    val label=stem(candidate)
    if(file && literal!=heard && !candidate.endsWith(heard.substring(literal.length),true))return Match.NONE
    if(compact(literal)==compact(label))return Match.FORM
    if(literal.length !in 2..48 || label.length !in 2..48)return Match.NONE
    if(literal.filter(Char::isDigit)!=label.filter(Char::isDigit))return Match.NONE
    if(ascii.isBlank() || section.isBlank())return Match.NONE
    val here=sound(label)
    if(here.isBlank())return Match.NONE
    val bothHan=literal.all(::han) && label.all(::han)
    if(bothHan && literal.length!=label.length)return Match.NONE
    if(here==ascii && ascii.length>=3)return Match.SOUND
    if(ascii.length<5 || here.length<5 || here.first()!=ascii.first())return Match.NONE
    if(kotlin.math.abs(here.length-ascii.length)>1)return Match.NONE
    // At most one edit of the pronunciation inside this initial, never an
    // arbitrary nearest neighbour. Don't suggest an unrelated numeric ID.
    val shorter=if(here.length<=ascii.length)here else ascii
    val longer=if(here.length>ascii.length)here else ascii
    val i=shorter.commonPrefixWith(longer).length
    return if(longer.drop(i+1)==shorter.drop(if(longer.length==shorter.length)i+1 else i))
      Match.NEAR else Match.NONE
  }
}
