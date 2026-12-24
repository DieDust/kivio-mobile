package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject

/** Each objective has its own cursor over the downloaded text. Return only
 * windows actually shown to the reviewer, even when it skips to the end. */
internal class ArticleWindows(private val first:PublicHit) {
  companion object {
    // Grow a requested document in memory. Leave room for the other
    // selected source, the tool history and JSON in the 24 KB request.
    fun opening(hit:PublicHit,count:Int):PublicHit{
      if(hit.body.isBlank() || hit.remainingText.isEmpty())return hit
      val text=hit.body+hit.remainingText
      val cap=minOf(12_000,14_000/count.coerceAtLeast(1))
      var end=minOf(cap,text.length)
      while(end>hit.body.length){
        val chunk=text.take(end).dropLastWhile{it.isHighSurrogate()}
        val bytes=JSONObject.quote(chunk).toByteArray().size
        if(bytes<=cap+2){
          if(chunk.length==text.length)return hit.copy(body=chunk,remainingText="")
          // Prefer a sentence ending near the cut, never skip its tail.
          val stop=chunk.takeLast(300).indexOfLast{it in "。！？.!?"}
          val cut=if(stop<0)chunk.length else maxOf(hit.body.length,chunk.length-299+stop)
          return hit.copy(body=text.take(cut),remainingText=text.drop(cut))
        }
        end=minOf(end-1,end*cap/bytes)
      }
      return hit
    }
  }
  private val heading=Regex("""^\s+\d{1,3}\.\s+\p{Lu}[\p{L}-]{1,48}(?=\s|$)""")
  private fun boundary(text:String,nominal:Int):Int{
    if(nominal>=text.length)return text.length
    if(text[nominal-1].isHighSurrogate())return nominal-1
    // Don't absorb the next block after a long unbroken identifier.
    if(text.substring(nominal-100,nominal).none{it.isWhitespace() || it.code>=0x3000})return nominal
    val end=minOf(text.length,nominal+200)
    for(i in nominal-1 until end){
      val mark=text[i]
      if(mark !in ".!?。！？")continue
      if(mark in ".!?" && i+1<text.length && !text[i+1].isWhitespace())continue
      // A numbered heading, decimal or version is not a sentence break.
      if(mark=='.' && text[i-1].isDigit())continue
      val cut=i+1
      val title=heading.find(text.substring(cut,end))?.value
      return cut+(title?.length?:0)
    }
    return nominal
  }
  private val parts=buildList {
    add(first.body)
    // Anchor every boundary to the original text so extensions never
    // accumulate and inserted context never enters the receipt twice.
    val rest=first.remainingText
    var start=0
    var nominal=2500
    while(start<rest.length){
      val end=boundary(rest,nominal)
      add(rest.substring(start,end))
      start=end
      nominal+=2500
    }
  }
  private val viewed=sortedSetOf(1)
  private val saved=linkedSetOf<String>()
  private var current=1
  private val unread get()=(1..parts.size).filter{it !in viewed}
  fun describe(row:JSONObject){
    row.put("passage",current).put("passages",parts.size)
      .put("totalChars",first.body.length+first.remainingText.length)
      .put("returnedChars",parts[current-1].length)
    if(viewed.size<parts.size)row.put("canReadMore",true).put("unread",JSONArray(unread))
    if(saved.isNotEmpty())row.put("kept",JSONArray(saved))
  }
  fun next(request:JSONObject?):Int?{
    // Resolve a heading or phrase inside this download. A miss never
    // promotes a different passage or sends the phrase to a search engine.
    if(request?.has("find")==true){
      val term=(request.opt("find") as? String)?.trim()?:return null
      if(request.has("passage") || term.length !in 2..100 || term.none(Char::isLetterOrDigit))return null
      return unread.firstOrNull{parts[it-1].contains(term,ignoreCase=true)}
    }
    if(request==null || !request.has("passage"))return unread.firstOrNull{it>current}?:unread.firstOrNull()
    return (request.opt("passage") as? Int)?.takeIf{it in unread}
  }
  fun keep(raw:Any?){
    val quote=(raw as? String)?.trim()?:return
    if(saved.size<6 && quote.length in 4..180 && quote.any(Char::isLetterOrDigit) &&
        quote in parts[current-1])saved+=quote
  }
  fun show(page:Int):PublicHit{
    require(page in unread)
    viewed.add(page)
    current=page
    val lead=first.body.take(minOf(680,3200-3-parts[page-1].length)).dropLastWhile{it.isHighSurrogate()}
    return first.copy(body=lead+" … "+parts[page-1],remainingText="")
  }
  fun receipt():PublicHit{
    if(viewed.size==1 && saved.isEmpty())return first.copy(remainingText="")
    val read=viewed.map{page->
      val part=parts[page-1]
      if(first.extracted && page==1)part.removePrefix(first.extractPrefix) else part
    }
    val text=buildString{
      var last=0
      for(page in viewed){
        if(page!=last+1)append(" … ")
        append(parts[page-1])
        last=page
      }
    }
    return first.copy(body=text,remainingText="",passages=ReadPassages(read,saved.toList()))
  }
}

/** The final synthesis has a fixed budget across all sources. Use exact
 * selected quotes first, then share the space across the read windows. */
internal data class ReadPassages(val parts:List<String>,val saved:List<String>){
  fun render(text:String,limit:Int):String{
    if(text.length<=limit)return text
    val result=StringBuilder()
    fun add(piece:String,size:Int){
      if(size<1)return
      if(result.isNotEmpty())result.append(" … ")
      if(piece.length<=size)result.append(piece)
      else{
        val head=(size-1)*3/4
        result.append(piece.take(head).dropLastWhile{it.isHighSurrogate()}).append('…')
        result.append(piece.takeLast(size-1-head).dropWhile{it.isLowSurrogate()})
      }
    }
    for(quote in saved){
      if(result.length+quote.length+3>limit/2)break
      add(quote,quote.length)
    }
    for((index,part) in parts.withIndex()){
      val left=parts.size-index
      val space=(limit-result.length-3*(left-if(result.isEmpty())1 else 0))/left
      add(part,space)
    }
    return result.toString()
  }
}
