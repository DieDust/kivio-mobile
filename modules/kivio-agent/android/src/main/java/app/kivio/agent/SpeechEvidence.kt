package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded retrieval for dictation. The model sees only matching spellings
 * from this profile, never the address book, note bodies or unrelated turns.
 * These hints do not set an intent, select a recipient, or grant permission.
 */
internal data class SpeechEvidence(
  val dictated:Boolean=false,
  val alternatives:List<String> = emptyList(),
  val spellings:Map<String,String> = emptyMap(),
  val offset:Int=0
) {
  fun spoken(prompt:String)=if(dictated && offset in prompt.indices)prompt.substring(offset) else ""
  fun hints()=JSONObject().apply{
    if(offset>0)put("mixed",true)
    if(alternatives.isNotEmpty())put("heard",JSONArray(alternatives))
    if(spellings.isNotEmpty())put("spellings",JSONArray(spellings.map{JSONArray(listOf(it.key,it.value))}))
  }

  companion object{
    // The app composer passes only the boundary of a final transcript.
    // Wake hypotheses are accepted exclusively from the native recognizer.
    fun source(request:JSONObject,prompt:String,fromWake:Boolean):Int?{
      if(fromWake)return if(request.optJSONArray("dictated")!=null)0 else null
      val start=request.opt("voiceFrom") as? Int?:return null
      if(request.optString("clientTurn").length !in 1..60 || start !in prompt.indices ||
        start>0 && !prompt[start-1].isWhitespace() || prompt[start].isWhitespace() || prompt[start].isLowSurrogate())return null
      return start
    }
    private val word=Regex("""(?<![A-Za-z0-9_/@.])[A-Za-z]{3,20}(?![A-Za-z0-9_@/])""")
    private val repeated=Regex("""([a-z])\1+""")
    private fun sound(value:String)=repeated.replace(value.lowercase().replace('c','k'),"$1")
      .let{if(it.endsWith("y"))it.dropLast(1)+"i" else it}

    fun collect(prompt:String,alternatives:List<String>,assistant:String,known:List<String>,offset:Int=0):SpeechEvidence {
      if(offset !in prompt.indices)return SpeechEvidence()
      val heard=alternatives.asSequence().map(String::trim).filter{it!=prompt && it.length in 2..180 &&
        it.none{c->c.isISOControl()} && MemoryShelf.safe(it)}.distinct().take(2).toList()
      val query=word.findAll(prompt.substring(offset).take(1200)).map{it.value}.distinct().take(8).toList()
      if(query.isEmpty())return SpeechEvidence(true,heard,offset=offset)
      val names=(listOf(assistant)+known.take(12)).flatMap{line->
        if(!MemoryShelf.safe(line))emptyList() else word.findAll(line.take(480))
          .map{it.value}.filter{it[0].isUpperCase() && (it.any(Char::isLowerCase) || it==assistant || it.length>=4)}.toList()
      }.distinct()
      val pairs=linkedMapOf<String,String>()
      for(origin in query) {
        if(origin in names)continue
        val candidate=names.singleOrNull{sound(it)==sound(origin)}?:continue
        pairs[origin]=candidate
        if(pairs.size==4)break
      }
      return SpeechEvidence(true,heard,pairs,offset)
    }
  }
}

/**
 * Bind the semantic slots selected by the model to the actual user turn.
 * The execution state is built from the original text. A model rewrite is
 * presented once for review instead of losing both slots in a generic ask.
 */
internal object MessageBinding {
  // Only the live ticket owns the two complete spellings. No model output,
  // saved chat or platform intent can fabricate a second selectable body.
  data class Spelling(val heard:String,val known:String,val alternate:String)
  data class Result(val draft:MessageRequest?,val question:String="",val review:Boolean=false,val spelling:Spelling?=null,val missingApp:Boolean=false)
  private fun token(text:String,name:String):IntRange? {
    val regex=Regex("(?<![A-Za-z0-9_/@.])"+Regex.escape(name)+"(?![A-Za-z0-9_@/])")
    return regex.findAll(text).singleOrNull()?.range
  }
  private fun compareSpeech(body:String,line:String,speech:SpeechEvidence):Pair<String,Spelling>?{
    if(!speech.dictated)return null
    return speech.spellings.mapNotNull{(heard,known)->
      if(token(line,heard)==null || token(line,known)!=null)return@mapNotNull null
      // The planner might return either spelling. Recover the quote from
      // this utterance before constructing a single-word alternative.
      val raw=token(body,known)?.let{body.replaceRange(it,heard)}?:body
      val literal=original(line,raw)?:return@mapNotNull null
      val where=token(literal,heard)?:return@mapNotNull null
      val alternate=literal.replaceRange(where,known)
      if(literal==alternate || alternate.length>220)return@mapNotNull null
      literal to Spelling(heard,known,alternate)
    }.singleOrNull()
  }
  private val endings=setOf('。','！','？','.',',','，','!','?')
  private val finalQuote=Regex("""(?:发(?:送)?(?:一条)?(?:消息)?|说)\s*[:：]?\s*(?:「([^「」\r\n]+)」|“([^“”\r\n]+)”|"([^"\r\n]+)")\s*[。.!！]?\s*$""")
  private val rewrite=Regex("""润色|改写|委婉|转述|翻译|帮我写|改成|换成|别发|不要发|先别""")
  // An explicit, single quoted message is user input. In particular, a
  // shorter substring proposed by the planner is not the complete quote.
  private fun verbatim(line:String,recipient:String):String? {
    val match=finalQuote.find(line)?:return null
    val lead=line.take(match.range.first).trimEnd()
    if(!lead.endsWith(recipient) || rewrite.containsMatchIn(lead) ||
       lead.any{it in "「」“”\""})return null
    return match.groupValues.drop(1).singleOrNull{it.isNotEmpty()}
  }
  // A provider can identify separate quoted passages within one utterance.
  // The list is only evidence. Never use it to replace an inconsistent body.
  fun parts(array:JSONArray?):List<String>{
    if(array==null || array.length() !in 2..4)return emptyList()
    return List(array.length()){i->
      val s=array.opt(i) as? String?:return emptyList()
      if(s.length !in 2..220 || s.trim()!=s || s.none(Char::isLetterOrDigit) ||
        s.any{it.isISOControl()})return emptyList()
      s
    }
  }
  private fun compose(line:String,recipient:String,body:String,parts:List<String>):String? {
    if(parts.size !in 2..4 || line.length>1200 || parts.joinToString("，")!=body)return null
    // Only whole, ordered, distinct source spans in separate clauses can
    // qualify. Preserve spaces, names, numbers and punctuation from the user.
    var end=0
    for((index,part) in parts.withIndex()){
      val start=line.indexOf(part,end)
      if(start<0 || start!=line.lastIndexOf(part) || part==recipient)return null
      val next=start+part.length
      fun latin(c:Char?)=c!=null && (c.isDigit() || c in 'a'..'z' || c in 'A'..'Z' || c=='_')
      if(latin(part.first()) && latin(line.getOrNull(start-1)))return null
      if(latin(part.last()) && latin(line.getOrNull(next)))return null
      if(index>0 && line.substring(end,start).none{it in "，,。！？!?、；;：:「“\""})return null
      if(next<line.length && line[next] !in " ，,。！？!?、；;：:」”\".　")return null
      end=next
    }
    return body
  }
  private fun han(c:Char)=Character.UnicodeScript.of(c.code)==Character.UnicodeScript.HAN
  private fun collapse(text:String):Pair<String,List<Int>>{
    val out=StringBuilder()
    val indices=ArrayList<Int>()
    var i=0
    while(i<text.length){
      val start=i
      val c=text[i++]
      if(c==' ' || c=='　'){
        while(i<text.length && (text[i]==' ' || text[i]=='　'))i++
        if(start>0 && i<text.length && (han(text[start-1]) || han(text[i])))continue
        // Never turn two Latin words, a number, or a line break into one token.
        out.append(text,start,i)
        for(a in start until i)indices.add(a)
      }else{
        out.append(c)
        indices.add(start)
      }
    }
    return out.toString() to indices
  }
  private fun original(line:String,guess:String):String?{
    if(guess.isBlank())return null
    if(guess in line)return guess
    val (text,indices)=collapse(line)
    val compact=collapse(guess).first
    val short=compact.trimEnd{it in endings}
    for(key in listOf(compact,short).distinct()){
      if(key.isEmpty())continue
      val pos=text.indexOf(key)
      if(pos<0)continue
      return line.substring(indices[pos],indices[pos+key.length-1]+1)
    }
    return null
  }
  fun resolve(proposed:MessageRequest,current:String,earlier:String="",speech:SpeechEvidence=SpeechEvidence(),
              english:Boolean=false,parts:List<String> = emptyList(),continued:Boolean=false,
              available:List<MessageChannel> = emptyList(),localChoice:Boolean=false,earlierVoice:String=""):Result{
    val inputs=listOf(current,earlier).filter{it.isNotBlank()}
    val channel=proposed.channel
    val channels=(MessageChannel.aliases+available+channel).distinct()
    val quoted=if(parts.isEmpty() && !speech.dictated)verbatim(current,proposed.recipient) else null
    val now=MessageDestinations.instruction(current,quoted?:proposed.content,parts)
    val prior=MessageDestinations.instruction(earlier,proposed.content,parts)
    val named=channels.filter{it.namedIn(now)}
    if((named.isNotEmpty() && channel !in named) || !localChoice && !channel.namedIn(now) && !channel.namedIn(prior))
      return Result(null,if(english)"Which app should I use?" else "要用哪个应用发送？",missingApp=true)
    val slot=inputs.firstNotNullOfOrNull{original(it,proposed.recipient)}
    // If the planner echoed the previous target after an explicit correction,
    // the old name is no longer evidence. Only consider a standalone answer
    // here, never a new message body or an already approved draft.
    val replacing=earlier.isNotEmpty() && proposed.content in earlier && current==now &&
      ContactAnswer.introducesName(current.trim())
    val recipient=(if(replacing)ContactAnswer.name(current.trim())
      else slot?.let{ContactAnswer.initial(it,if(it in now)now else prior)})
      ?:return Result(null,if(english)"What is the friend's name in ${channel.title(true)}?" else "这位好友在 ${channel.label} 里叫什么？",review=slot!=null)
    // Contact spellings can only come from the user or an explicit selection
    // from live contacts. Spelling hints for the body never change the target.
    val comparison=compareSpeech(proposed.content,current,speech)
    val joined=compose(current,recipient,proposed.content,parts)
    val reply=current.trim()
    val appOnly=channel.accepts(reply.trimEnd{it in endings})
    // A channel-only answer can finish one live request with several quoted
    // passages. Never join across turns, a channel change or an edited draft.
    val earlierParts=if(continued && appOnly && '\n' !in earlier && '\r' !in earlier &&
      recipient in earlier && channels.none{it.namedIn(prior)})
      compose(earlier,recipient,proposed.content,parts) else null
    val literal=quoted?:comparison?.first?:joined?:earlierParts?:inputs.firstNotNullOfOrNull{original(it,proposed.content)}
    val content=literal?:proposed.content
    if(!MessageRequest.validDraft(recipient,content))
      return Result(null,if(english)"What should I send to $recipient?" else "要给「$recipient」发什么？")
    // A label is search evidence only. Never let an invented or quoted
    // qualifier influence ranking or remove a required user decision.
    val detail=proposed.detail.takeIf{hint->
      hint.isNotBlank() && hint !in content && hint !in recipient && LookupTarget.accepts(hint) &&
        (hint in current || continued && hint in earlier && recipient in earlier)
    }.orEmpty()
    // A typed name followed by a dictated body is still a typed name. A
    // clarification that supplies only the app must preserve a spoken name.
    val dictated=if(recipient in current)recipient in speech.spoken(current)
      else recipient in earlier && recipient in earlierVoice
    val adjusted=replacing || recipient!=slot
    val resolved=proposed.copy(recipient=recipient,content=content,dictated=dictated,
      detail=if(adjusted)"" else detail,fromMemory=proposed.fromMemory && !adjusted)
    val selfContained=(named.singleOrNull()==channel || localChoice && named.isEmpty()) && current.contains(recipient) &&
      (current.contains(content) || joined!=null)
    // A name supplied in reply to a missing-recipient question completes the
    // original, literal request. A new body, mixed channels or a spelling edit
    // still needs review. The live contacts screen verifies identity separately.
    val suppliedName=earlier.isNotBlank() && current.trim().trimEnd{it in endings}==recipient &&
      earlier.contains(content) && (localChoice || channel.namedIn(prior)) &&
      channels.none{it!=channel && (it.namedIn(prior) || it.namedIn(now))}
    // A missing channel or a quoted body may also be the final short answer.
    // Never fill a slot from an unrelated turn, a proposed edit or another app.
    val singleChannel=channels.none{it!=channel && (it.namedIn(prior) || it.namedIn(now))}
    val completed=continued && earlier.isNotBlank() && earlier.contains(recipient) && singleChannel &&
      ((earlier.contains(content) || earlierParts!=null) && appOnly ||
       (localChoice || channel.namedIn(prior)) && (reply==content || reply=="「$content」" || reply=="“$content”"))
    return Result(resolved,review=adjusted || literal==null || quoted!=null && quoted!=proposed.content || detail!=proposed.detail ||
      !(selfContained || suppliedName || completed) || comparison!=null,spelling=comparison?.second)
  }
}
