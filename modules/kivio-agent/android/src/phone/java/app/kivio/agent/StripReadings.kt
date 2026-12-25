package app.kivio.agent

import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** A bounded set of original, independently rechecked callouts. Lives for
 * one ordinary read on one strip, never a memory, selector or action permit. */
internal class StripReadings(private val elapsed:()->Long={System.nanoTime()/1_000_000L}){
  data class Review(val step:Int,val goal:String,val verified:Boolean)
  private data class Scope(val app:String,val window:Int,val viewport:List<Int>,val headings:Set<String>,
    val tabs:Set<String>,val selected:Set<Int>,val key:String,val bounds:String,val step:Int,val goal:String)
  private data class Tip(val time:Int,val value:String,val unit:String,val line:String)
  private data class Record(val tip:Tip,val x:Int,val at:Long)
  private data class Surface(val scope:Scope,val drawing:ScrollRegion.Drawing)
  private data class Candidate(val area:Int,val surface:Surface,val tip:Tip?)
  private var current:Candidate?=null
  private var expected:ScrollRegion.Drawing?=null
  private var wanted=emptyMap<Int,String>()
  private var pending:Record?=null
  private val saved=linkedMapOf<Int,Record>()
  private var confirmed=false
  private var gap=false
  @Synchronized fun discard(){
    pending=null
    confirmed=false
  }
  @Synchronized fun clear(){
    current=null
    expected=null
    pending=null
    wanted=emptyMap()
    saved.clear()
    confirmed=false
    gap=false
  }

  private fun surface(page:ObservedPage,key:String,bounds:String,step:Int,goal:String):Surface?{
    if(!VisibleNavigation.horizontalRead(page) || ScreenPrivacy.shouldHideImage(page) ||
       page.searchFeedback!=SearchFeedback.UNKNOWN || page.nodes.none{it.horizontalScroll &&
        it.role=="HorizontalScrollView" && it.key==key && it.bounds==bounds && it.navigationSafe(page.app)})return null
    val drawing=page.nativeStrips.singleOrNull{it.key==key && it.bounds==bounds}?.drawing?.takeIf{it.reliable}?:return null
    val selected=page.nodes.filter{it.selected}.mapTo(mutableSetOf()){it.copy(id=0).hashCode()}
    return Surface(Scope(page.app,page.window,page.viewport,page.headings,page.selectedTabs,selected,
      key,bounds,step,goal),drawing)
  }
  private fun surface(page:ObservedPage,scope:Scope)=surface(page,scope.key,scope.bounds,scope.step,scope.goal)
  private fun expire(){saved.entries.removeAll{elapsed()-it.value.at !in 0..120_000L}}

  // Only activate on an explicit list of points and a self-contained,
  // unambiguous measurement on this canvas. Other read tasks keep their
  // normal evidence protocol, including ranges and single readings.
  @Synchronized fun prepare(state:JSONObject,page:ObservedPage,reading:ScreenReading?,appIndex:Int){
    confirmed=false
    pending=null
    val areas=state.optJSONArray("scrollAreas")?:return clear()
    val requirements=state.optJSONArray("requirements")?:return clear()
    val item=(0 until requirements.length()).map{requirements.getJSONObject(it)}
      .firstOrNull{it.optInt("app")==appIndex && !it.optBoolean("checked")}?:return clear()
    if(item.optBoolean("openOnly") || item.optBoolean("postBody") || item.has("resolvedTarget") ||
       reading?.privateImage==true)return clear()
    val step=item.optInt("step")
    val goal=item.optString("goal")
    val targets=targets(goal)?:return clear()
    val old=current?.surface?.scope
    val options=(0 until areas.length()).mapNotNull{i->
      val area=areas.getJSONObject(i)
      if(!area.optBoolean("noNativeText") || area.optString("axis")!="x")return@mapNotNull null
      val node=page.nodes.singleOrNull{it.id==area.getJSONArray("ids").optInt(0)}?:return@mapNotNull null
      val here=surface(page,node.key,node.bounds,step,goal)?:return@mapNotNull null
      val tips=reading?.let{ScrollRegion.callouts(page,node,it).mapNotNull{row->tip(row.text)}}.orEmpty()
      if(tips.size!=1 && old!=here.scope)return@mapNotNull null
      Candidate(i+1,here,tips.singleOrNull())
    }
    val candidate=options.singleOrNull()?:return clear()
    val drawing=candidate.surface.drawing
    val last=expected
    if(candidate.surface.scope!=old || last!=null && (last.width!=drawing.width || last.height!=drawing.height ||
       abs(last.x-drawing.x)>maxOf(6,drawing.width/24)))clear()
    current=candidate
    expected=drawing
    wanted=targets
    expire()
    val now=candidate.tip
    if(now!=null){
      // Never fall back to an earlier value when the current callout disagrees.
      val prior=saved[now.time]
      if(prior!=null && (prior.tip!=now || abs(prior.x-drawing.x)>maxOf(6,drawing.width/24)) ||
          saved.values.any{it.tip.unit!=now.unit || it.tip.time!=now.time && abs(it.x-drawing.x)<6})
        saved.clear()
    }
    val previous=saved.filterKeys{it!=now?.time}
    val missing=wanted.filterKeys{it !in previous && it!=now?.time}.values
    state.put("pointReadings",JSONObject().put("area",candidate.area).put("step",step)
      .put("current",now?.line).put("previous",JSONArray(previous.values.map{it.tip.line}))
      .put("missing",JSONArray(missing)).apply{if(gap)put("recheck",true)})
  }

  @Synchronized fun needsFrame(d:Decision)=d.type in setOf("done","scroll") && current?.tip?.time in wanted.keys
  @Synchronized fun active()=current!=null
  @Synchronized fun confirm(unchanged:Boolean){confirmed=unchanged}

  // Called only after the existing screen-source and permission checks.
  // The old and new native views must still refer to this exact position.
  @Synchronized fun review(before:ObservedPage,now:ObservedPage,d:Decision):Review?{
    val candidate=current?:return null
    val view=candidate.surface
    val scope=view.scope
    val rejected=Review(scope.step,scope.goal,false)
    if(!now.sameReadSurface(before) || surface(before,scope)!=view || surface(now,scope)!=view){
      clear()
      return rejected
    }
    expire()
    val observed=candidate.tip
    val record=if(confirmed && observed!=null && observed.time in wanted)
      Record(observed,view.drawing.x,elapsed()) else null
    confirmed=false
    if(d.type=="scroll"){
      val target=before.nodes.singleOrNull{it.id==d.id && it.horizontalScroll}
      if(target?.key==scope.key && target.bounds==scope.bounds)pending=record
      return rejected
    }
    if(d.type!="done")return rejected
    if(record!=null)save(record)
    val lines=saved.values.map{TaskEvidence.Claim(scope.step,it.tip.line)}
    val checks=d.checks.filter{it.step==scope.step}
    val matched=record!=null && saved.keys==wanted.keys &&
      checks.size==lines.size && checks.toSet()==lines.toSet() && agrees(d.value)
    gap=!matched
    return Review(scope.step,scope.goal,matched)
  }

  // A proposed scroll or a second model call alone cannot preserve a row.
  @Synchronized fun moved(before:ObservedPage,step:Decision,after:ObservedPage){
    val old=current?.surface?:return
    val scope=old.scope
    val node=before.nodes.singleOrNull{it.id==step.id && it.horizontalScroll}
    val fresh=surface(after,scope)
    if(step.type!="scroll" || node?.key!=scope.key || node.bounds!=scope.bounds ||
       surface(before,scope)!=old || fresh?.scope!=scope ||
       !ScrollRegion.detectMove(before,after,node))return clear()
    expected=fresh.drawing
    pending?.let(::save)
    pending=null
    confirmed=false
  }
  private fun save(record:Record){
    saved[record.tip.time]=record
  }
  private fun agrees(answer:String):Boolean{
    val text=normalized(answer)
    val times=time.findAll(text).toList()
    if(times.size!=wanted.size || times.map{minute(it)}.toSet()!=wanted.keys)return false
    return times.withIndex().all{(i,found)->
      val tail=text.substring(found.range.last+1,times.getOrNull(i+1)?.range?.first?:text.length)
      val value=measure.findAll(tail).singleOrNull()?:return@all false
      amount(value)==saved[minute(found)]?.tip?.value
    }
  }

  companion object {
    private val time=Regex("""(?<!\d)(?<!\d[.:])([01]?\d|2[0-3])\s*(?::([0-5]\d)(?!\d)|[点时](?!半|间|段|\d{1,2}\s*分))""")
    private val join=Regex("""(?:[、,和及与&]|以及|and|\s)+""",RegexOption.IGNORE_CASE)
    private val measure=Regex("""(?<![\d.+-])([+-]?\d{1,6}(?:\.\d+)?)\s*(°(?:[CF])?|%|‰|[A-Za-z]{1,6}(?:/[A-Za-z]{1,4})?|度)(?![a-zA-Z\d])""")
    private fun normalized(text:String)=Normalizer.normalize(text,Normalizer.Form.NFKC).replace('−','-')
    private fun minute(match:MatchResult)=match.groupValues[1].toInt()*60+(match.groupValues[2].toIntOrNull()?:0)
    private fun amount(match:MatchResult)=match.groupValues[1]+match.groupValues[2]
    private fun targets(goal:String):Map<Int,String>?{
      val text=normalized(goal)
      val all=time.findAll(text).toList()
      if(all.size !in 2..6 || all.zipWithNext().any{(a,b)->!join.matches(text.substring(a.range.last+1,b.range.first))})return null
      return all.associate{minute(it) to it.value}.takeIf{it.size==all.size}
    }
    private fun tip(line:String):Tip?{
      val text=normalized(line).trim()
      val clock=time.findAll(text).singleOrNull()?:return null
      val value=measure.findAll(text).singleOrNull()?:return null
      if(clock.range.first!=0 || value.range.last!=text.lastIndex || clock.range.last>=value.range.first)return null
      val middle=text.substring(clock.range.last+1,value.range.first)
      if(middle.length>14 || middle.any{it.isDigit() || it in "+-…"})return null
      return Tip(minute(clock),amount(value),value.groupValues[2],line)
    }
  }
}
