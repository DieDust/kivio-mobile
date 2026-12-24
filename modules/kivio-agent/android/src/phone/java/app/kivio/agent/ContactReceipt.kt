package app.kivio.agent

/**
 * Read-only evidence for a single outgoing message. Neither edited text nor
 * a tap proves a result. No history text or pixels survive an observation.
 */
internal class ContactReceipt {
  data class Sample(val matches:Int,val blocked:Boolean=false,val pending:Boolean=false,
                    val last:Boolean=false,val reliable:Boolean=true){
    var boxes:List<List<Int>> = emptyList()
    var track:ReceiptTrack?=null
    var emptyFrame=false
  }
  enum class Read { BEFORE, AFTER }
  private var baseline:Sample?=null
  private var bounds:List<Int> = emptyList()
  private var beforeReads=0
  private var beforeAttempt=-1
  private var emptyBounds:List<Int>?=null
  private var postReads=0
  private var comparedReads=0
  private var lastCount=0
  private var lastTrack:ReceiptTrack?=null
  private var consecutive=0
  var blocked=false
    private set
  var cleared=false
    private set
  var pending=false
    private set
  val compared get()=comparedReads>0
  fun retryBefore(attempt:Int)=beforeReads==1 && baseline==null && attempt==beforeAttempt+1
  val confirmed get()=consecutive>=2 && !blocked

  fun plan(after:Boolean,region:List<Int>,attempt:Int):Read?{
    if(region.size!=4 || region[2]-region[0]<32 || region[3]-region[1]<32 || blocked || confirmed)return null
    if(!after){
      // A stale frame or an OCR timeout may cost one pre-send read, not
      // the whole comparison. A retry must belong to a new live tree.
      if(beforeReads>=2 || attempt<=beforeAttempt || baseline!=null || postReads>0)return null
      beforeReads++
      beforeAttempt=attempt
      bounds=region.toList()
      return Read.BEFORE
    }
    if(baseline==null || postReads>=3 && (postReads>=4 || consecutive==0) || !ReceiptTrack.compatible(bounds,region) ||
       attempt<1 || postReads>0 && consecutive==0 && attempt<postReads*3)return null
    postReads++
    return Read.AFTER
  }

  fun accept(step:Read,sample:Sample?){
    if(step==Read.BEFORE){
      // An empty transition frame is not a trustworthy zero. A genuinely
      // empty conversation can be observed twice in the same viewport.
      baseline=sample?.takeIf{it.reliable && !it.blocked && !it.pending &&
        (!it.emptyFrame || emptyBounds==bounds)}
      emptyBounds=if(sample?.emptyFrame==true)bounds else null
      return
    }
    if(sample?.blocked==true)blocked=true
    if(sample?.pending==true)pending=true
    else if(sample?.reliable==true && !sample.emptyFrame)pending=false
    val prior=baseline
    if(prior!=null && sample?.reliable==true)comparedReads++
    val current=sample?.track
    val previous=prior?.track
    if(sample==null || prior==null || blocked || !sample.reliable || sample.pending ||
        !sample.last || !(if(current!=null && previous!=null)current.appendedTo(previous)
          else sample.matches>prior.matches)){
      consecutive=0
      return
    }
    val stable=current?.let{track->lastTrack?.let(track::stable)}?: (lastTrack==null && current==null)
    consecutive=if(lastCount==sample.matches && stable)consecutive+1 else 1
    lastCount=sample.matches
    lastTrack=current
  }

  fun note(page:ContactTransfer.Page){
    if(page.failed)blocked=true
    if(page.editor=="")cleared=true
  }

  companion object {
    // Only a veto. A short, visibly red error label may contain one bad
    // glyph. Never apply this tolerance to a recipient, body or success.
    private val errorLabels=listOf("发送失败","消息发送失败","重新发送","发送不成功","failedtosend","sendfailed","notsent","resend")
    fun possibleError(text:String):Boolean{
      val word=text.filterNot{it.isWhitespace()}.lowercase().trimEnd('!','！','。','.')
      return errorLabels.any{label->
        label.length==word.length && label.indices.count{label[it]!=word[it]}<=1
      }
    }
    @JvmOverloads
    fun inspect(lines:List<ScreenLine>,region:List<Int>,expected:String,ocr:Boolean=false,
                rightPortrait:((ScreenLine)->Boolean)?=null):Sample=
      ReceiptLayout.inspect(lines,region,expected,ocr,rightPortrait)
  }
}
