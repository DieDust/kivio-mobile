package app.kivio.agent

/** One per transfer, called on the display owner's thread. A dispatched
 * search is not evidence of a result. This policy can ask for another
 * observation, never a row selection, a new query or a message action.
 *
 * As in google/artemis' validator/execution_loop.py, check structured
 * evidence first and distinguish a fresh observation from a prior one.
 * No pixels, model responses or action targets are cached for replay.
 */
internal class ContactResultRecovery {
  enum class Step { PASS, OCR, CHECK, LOOK, RESAMPLE }

  private class Search(val query:String,val window:Int,val field:ContactTransfer.Source){
    val frames=mutableSetOf<Long>()
    var pending:Long?=null
    var looked:Long?=null
    var checked:Long?=null
    var replanned=false
    var resampled=false
  }

  private var search:Search?=null
  // The per-transfer ceiling survives spelling changes and manual rereads.
  private var readsLeft=6
  private var checksLeft=3
  private var looksLeft=3
  private var resamplesLeft=4

  /** Call after an accepted manual reread or a new submission of the same
   * term. A changed live query already starts a new search automatically. */
  fun restart(){search=null}

  private fun resample(current:Search):Step {
    current.pending=null
    if(current.resampled || resamplesLeft==0 || readsLeft==0 || current.frames.size>=2)return Step.PASS
    current.resampled=true
    resamplesLeft--
    return Step.RESAMPLE
  }

  /** eligible includes a stable, owned RESULTS field. A result can be
   * entirely painted. frameKey identifies pixels, not a capture time.
   * Call with no answer for a new observation. After merging any labels,
   * pass the answer with its original key, only after rechecking the task,
   * live window, pixels and permissions. PASS resumes the normal transfer.
   */
  fun next(page:ContactTransfer.Page,eligible:Boolean,frameKey:Long?,canRead:Boolean,
           canLook:Boolean,answer:String?=null):Step {
    val query=page.searchText
    val field=page.field
    var current=search
    // A late callback, including a successful read of an older name,
    // must not start a search or cancel the current read after a correction.
    if(answer!=null && (current==null || frameKey==null || current.pending!=frameKey ||
        current.window!=page.window || current.field!=field || current.query!=query))return Step.PASS
    // LOADING belongs to the render wait. EMPTY belongs to the existing
    // fresh-banner check. Neither is an excuse to read or upload an image.
    if(!eligible || !canRead || query.isNullOrBlank() || field==null || page.window<0 ||
        page.editor!=null || page.title!=null || page.openChat || page.send || page.failed ||
        page.searchFeedback!=SearchFeedback.UNKNOWN || page.contacts.any{it.visual}){
      current?.pending=null
      return Step.PASS
    }
    if(current==null || current.query!=query){
      current=Search(query,page.window,field)
      search=current
    }
    if(current.window!=page.window || current.field!=field){
      current.pending=null
      return Step.PASS
    }

    if(answer==null){
      if(frameKey==null)return resample(current)
      if(readsLeft==0 || current.frames.size>=2 || !current.frames.add(frameKey))return Step.PASS
      readsLeft--
      current.pending=frameKey
      return Step.OCR
    }
    if(answer=="check" && current.checked==null && checksLeft>0){
      checksLeft--
      current.checked=frameKey
      return Step.CHECK
    }
    // A spelling proposal is a different question, not a retry of an
    // identical prompt. It consumes the same text budget as localization.
    if(answer=="replan" && !current.replanned && checksLeft>0 &&
        (current.checked==frameKey || current.looked==frameKey)){
      checksLeft--
      current.replanned=true
      return Step.CHECK
    }
    // Only a live, authorized, inconclusive read can change modality.
    // Invalid model output is never an instruction to transmit a picture.
    // A changed frame supersedes an in-flight text decision. Don't drop
    // the fresh evidence just because the old frame used the text check.
    // canLook here means both authorized and still inconclusive.
    val replaced=answer=="check" && current.checked!=frameKey && canLook
    if(answer=="unknown" || answer=="look" || replaced){
      if(!canLook || current.looked!=null || looksLeft==0)return resample(current)
      current.looked=frameKey
      looksLeft--
      return Step.LOOK
    }
    if(answer=="unusable" || answer=="wait")return resample(current)
    current.pending=null
    return Step.PASS
  }
}
