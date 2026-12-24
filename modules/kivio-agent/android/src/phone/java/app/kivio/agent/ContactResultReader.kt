package app.kivio.agent

import app.kivio.agent.ContactResultRecovery.Step
import app.kivio.agent.ContactVisualRows.Read
import org.json.JSONObject

/** Only a fresh view of the same search may use an observation. The
 * owner retains text until its decision, never a bitmap or a gesture. */
internal class ContactResultReader {
  data class Evidence @JvmOverloads constructor(
    val stamp:ContactResultFrame.Stamp,val labels:List<Read>,
    val reading:ScreenReading?=null,val checkedImage:Boolean=false,
    val areas:List<ContactArea> = emptyList(),val answer:String?=null,
    val proposed:ContactArea?=null,val proposedId:Int?=null,val suggestedQuery:String?=null
  )
  private var evidence:Evidence?=null
  private var pending=false
  private var recipient=""
  private var detail=""
  private var retry:ContactLocator.Retry?=null
  private var misses=0
  private var windowsLeft=12
  var usingWindow=false
    private set
  // No image buffer in a static virtual display. From this point on,
  // compare like with like for this query, including after confirmation.
  fun requestWindow():Boolean{
    if(windowsLeft==0)return false
    usingWindow=true
    windowsLeft--
    return true
  }
  var readAttempted=false
    private set
  var imageAttempted=false
    private set
  var foundText=false
    private set
  var noTargets=false
    private set
  var unboundPerson=false
    private set

  fun clear(){
    pending=false
    evidence=null
    recipient=""
    detail=""
    retry=null
    misses=0
    usingWindow=false
    readAttempted=false
    imageAttempted=false
    foundText=false
    noTargets=false
    unboundPerson=false
  }
  fun accept(sample:Evidence){
    evidence=sample
    readAttempted=true
    val locator=ContactLocator(sample.stamp.area,sample.reading,sample.stamp.headings)
    foundText=locator.usable && sample.reading?.lines?.isNotEmpty()==true ||
      sample.labels.isNotEmpty() || sample.areas.isNotEmpty()
    noTargets=sample.stamp.rows.isEmpty() && sample.areas.isEmpty()
    unboundPerson=locator.usable && locator.hasType && sample.areas.isEmpty() &&
      sample.labels.isEmpty() && locator.lines.any{ContactArea.validName(it.text)}
    imageAttempted=imageAttempted || sample.checkedImage
    pending=true
  }
  private fun Evidence.locator()=ContactLocator(stamp.area,reading,stamp.headings)
  private fun Evidence.needsImage(session:ContactTransfer):Boolean{
    if(checkedImage || answer=="unusable" || answer=="replanned" || proposed!=null)return false
    if(answer=="look" || answer=="unknown")return true
    return session.needsVisualReview(labels) &&
      areas.none{ContactIdentity.displayKey(it.name.text)==ContactIdentity.displayKey(session.requestedName)}
  }
  fun wantsImage(session:ContactTransfer,frame:ContactResultFrame):Boolean{
    val sample=evidence?:return false
    if(!pending || sample.stamp!=frame.stamp() || sample.checkedImage)return false
    val locator=sample.locator()
    return locator.canSee && (locator.hasType || sample.needsImage(session) &&
      (locator.inspectList || sample.answer!=null || sample.stamp.rows.isEmpty() && !locator.hasHeading ||
        frame.layout.prompt(sample.reading).getJSONArray("regions").length()>0))
  }

  fun next(session:ContactTransfer,view:ContactWindow,frame:ContactResultFrame?,canLook:Boolean):Step=
    plan(session,view,frame,false,canLook)

  fun plan(session:ContactTransfer,view:ContactWindow,frame:ContactResultFrame?,canText:Boolean,canLook:Boolean):Step=
    planRead(session,view.page,frame?.stamp(),frame?.key,canText,canLook){
      frame!=null && wantsImage(session,frame)
    }

  // A decision depends on the identity of the fresh frame. It does not
  // own or retain pixels while waiting for the next observation.
  internal fun planRead(session:ContactTransfer,page:ContactTransfer.Page,stamp:ContactResultFrame.Stamp?,
                        key:Long?,canText:Boolean,canLook:Boolean,mayShow:()->Boolean):Step{
    val eligible=session.inspectResults(page)
    val prior=evidence
    // A screenshot may hit Android's capture interval. Keep the previous
    // evidence for a bounded recheck, but never bind or act on a null frame.
    if(stamp==null && eligible && prior?.stamp?.page==page && ++misses<=2)return Step.RESAMPLE
    misses=0
    val same=prior?.takeIf{eligible && key!=null && it.stamp==stamp && it.stamp.page==page}
    if(same==null){
      evidence=null
      pending=false
      retry=null
      foundText=false
      noTargets=false
      unboundPerson=false
      return session.resultRecovery.next(page,eligible,key,true,false)
    }
    if(!pending)return Step.PASS
    val locator=same.locator()
    val check=canText && locator.usable && !same.checkedImage && same.answer==null &&
      locator.hasName && (locator.inspectList || same.stamp.rows.isEmpty())
    val permitted=canLook && same.needsImage(session) && mayShow()
    recipient=session.requestedName
    detail=session.draft.detail
    pending=false
    val previous=retry
    retry=null
    // The spelling suggestion expires on a change of frame, permissions,
    // search term, or contact evidence. Only the native search field can
    // be acted on. The old result rows must not become action targets.
    if(same.answer=="replanned" && same.suggestedQuery!=null && previous!=null &&
        canText && (!same.checkedImage || canLook) && locator.usable &&
        previous==session.visualRetry(same) && same.suggestedQuery in previous.options){
      session.assessed(page,ContactReasoning.Answer("search",value=same.suggestedQuery))
      evidence=null
      return session.resultRecovery.next(page,eligible,key,true,false,"resolved")
    }
    // A fresh look at a missing name has priority over changing a query.
    // Invalid responses or transport errors never grant another action.
    if(canText && !check && !permitted && locator.usable && (!same.checkedImage || canLook) &&
        same.answer=="unknown")retry=session.visualRetry(same)
    val answer=when{
      check->"check"
      retry!=null->"replan"
      same.answer=="unusable"->"unusable"
      same.needsImage(session)->"unknown"
      else->"resolved"
    }
    val action=session.resultRecovery.next(page,eligible,key,true,permitted,answer)
    if(action!=Step.CHECK)retry=null
    if(action!=Step.LOOK && action!=Step.CHECK)evidence=same.copy(reading=null)
    return action
  }

  private fun locate(prior:Evidence,frame:ContactResultFrame,provider:JSONObject,client:AgentPlanner,
                     target:String,note:String,image:Boolean):Evidence{
    val locator=prior.locator()
    val response=runCatching{client.locateContact(provider,locator,target,note,if(image)frame.image else null)}
      .getOrElse{ContactLocator.Answer("unusable")}
    val result=prior.copy(checkedImage=image,answer=response.type)
    val pair=response.pair?:return result
    val owner=frame.layout.owner(pair,prior.reading)
    val standalone=frame.layout.standalone(pair,prior.reading)
    if(owner==null && !standalone)return result.copy(answer="unusable")
    // Preserve other people, including indistinguishable duplicates.
    val labels=if(owner==null)prior.labels else
      (prior.labels.filterNot{it.id==owner.id}+owner).sortedBy{it.id}
    val areas=if(!standalone)prior.areas else
      (prior.areas.filterNot{it.name.sharesLine(pair.name)}+pair).sortedBy{it.name.top}
    // The user may have corrected dictation. Never rewrite an OCR line
    // to match the query. A spelling conflict needs independent evidence.
    val matches=ContactIdentity.displayKey(pair.name.text).contains(ContactIdentity.displayKey(target),true)
    return result.copy(labels=labels,areas=areas,answer=if(matches)"choose" else "unknown",
      proposed=pair.takeIf{matches},proposedId=owner?.id)
  }
  fun work(step:Step,frame:ContactResultFrame,provider:JSONObject?,client:AgentPlanner):()->Evidence{
    val stamp=frame.stamp()
    val local=evidence?.takeIf{it.stamp==stamp}
    val target=recipient
    val note=detail
    val plan=retry
    require(step==Step.OCR || (step==Step.CHECK || step==Step.LOOK) && local!=null && provider!=null)
    return {
      frame.use{
        if(step==Step.OCR){
          val raw=runCatching{it.read()}.getOrNull()
          val labels=raw?.let(it.layout::read).orEmpty()
          val areas=if(raw==null)emptyList() else ContactArea.scan(raw,stamp.area).filter{a->it.layout.standalone(a,raw)}
          Evidence(stamp,labels,raw,areas=areas)
        }else{
          val prior=requireNotNull(local)
          if(step==Step.CHECK && plan!=null){
            val suggestion=runCatching{plan.suggest(client,requireNotNull(provider))}.getOrNull()
            prior.copy(answer="replanned",suggestedQuery=suggestion)
          }else if(step==Step.CHECK || stamp.rows.isEmpty() || prior.answer!=null || prior.locator().inspectList){
            locate(prior,it,requireNotNull(provider),client,target,note,step==Step.LOOK)
          }else{
            val prompt=it.layout.prompt(prior.reading)
            val values=runCatching{
              val height=prompt.getJSONArray("size").getInt(1)
              val area=stamp.area
              require(height in 1..area.height)
              val shot=if(height==area.height)it.image else requireNotNull(ContactResultFrame.crop(
                it.image,it.viewport,listOf(area.left,area.top,area.right,area.top+height)))
              try{client.readContactRows(requireNotNull(provider),prompt,shot)}
              finally{if(shot!==it.image)shot.recycle()}
            }.getOrNull()
            val checked=it.layout.validate(values.orEmpty(),prior.reading)
            prior.copy(labels=checked.ifEmpty{prior.labels},checkedImage=true,
              answer=if(checked.isNotEmpty() && checked.size==values?.size)"unknown" else null)
          }
        }
      }
    }
  }

  fun proposed(row:ContactTransfer.Contact):Boolean{
    val read=evidence?:return false
    val selected=read.proposed?:return false
    if(pending || !row.visual || row.name!=selected.name.text || read.answer!="choose")return false
    val id=read.proposedId
    if(id!=null){
      val owner=read.stamp.rows.getOrNull(id-1)?:return false
      return row.source==ContactTransfer.Source(owner.target to owner.box)
    }
    return row.source?.area()==ContactArea.Binding(selected,read.stamp)
  }

  fun bind(view:ContactWindow,stamp:ContactResultFrame.Stamp?):ContactWindow{
    val read=evidence?:return view
    if(pending || stamp==null || stamp!=read.stamp || stamp.page!=view.page ||
        stamp.window!=view.resultLayout?.area)return view
    val visible=view.visibleResults(stamp.area.bottom)
    val layout=visible.resultLayout?:return view
    if(visible.page!=stamp.page || stamp.area!=layout.area || stamp.hidden!=layout.hidden || stamp.rows!=layout.rows ||
        stamp.headings!=layout.boundaries)return view
    return visible.withVisual(read.labels).withAreas(read.areas,stamp)
  }

  fun matching(english:Boolean)=when{
    retry!=null && english->"Checking which other spelling to try"
    retry!=null->"当前结果没有匹配，正在判断还能用什么线索查找"
    english->"Matching names with contact labels"
    else->"正在核对姓名和联系人标记"
  }
  fun progress(english:Boolean,look:Boolean):String=when{
    look && english->"Checking contact rows in the image"
    look->"正在用模型复核好友列表画面"
    english->"Reading contact rows on this device"
    else->"正在本机识别好友分组和姓名"
  }

  fun explanation(english:Boolean):String=when{
    imageAttempted->if(english)"I checked the list and its image but couldn't verify a personal contact."
      else "已检查列表和画面，仍未核实到个人联系人。"
    unboundPerson->if(english)"The name and contact label could not be matched to the same row."
      else "姓名和联系人标记没能对应到同一行。"
    readAttempted->if(english)"I checked the screen text but couldn't verify a personal contact."
      else "已在本机识别列表文字，仍未核实到个人联系人。"
    else->""
  }
}
