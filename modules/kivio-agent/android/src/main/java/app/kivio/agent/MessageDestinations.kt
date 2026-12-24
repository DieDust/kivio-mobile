package app.kivio.agent

/** No package, capability or prior selection is supplied by the planner.
 * Memories only narrow the search. The live row still decides identity. */
internal data class MessageDestinations(
  val options:List<MessageChannel>,val selected:MessageChannel?=null,
  val inferred:Boolean=false,val remembered:Boolean=false,val survey:Boolean=false,
  val fromWakeApp:Boolean=false
){
  fun help(english:Boolean,lookup:Boolean=false):TaskHelp {
    val title=when{
      options.isEmpty()->if(english)"I couldn’t verify a messaging app. Which installed app should I check?" else "暂时没识别出可用的通信应用。要查找哪个已安装的应用？"
      lookup->if(english)"Where should I look for this contact?" else "在哪个应用查找联系人？"
      else->if(english)"Which app should I use?" else "用哪个应用发送？"
    }
    return TaskHelp.appChoice(title,options.map{it.label},english)
  }
  companion object {
    // A bounded local search, never an unbounded sweep through the launcher.
    const val MAX_APPS=5
    // Mask only the actual message span. A repeated word can be both
    // the requested channel and part of the text the user wants to send.
    fun instruction(words:String,body:String,parts:List<String>):String {
      if(body.isBlank())return words
      val spans=if(body in words)listOf(body) else parts.asReversed()
      var end=words.length
      var result=words
      for(span in spans){
        if(span.isBlank())continue
        val start=result.lastIndexOf(span,end-span.length)
        if(start<0)continue
        end=start
        result=result.replaceRange(start,start+span.length," ")
      }
      return result
    }
    fun resolve(step:GoalStep,words:String,apps:List<MessageChannel>,known:List<MessageChannel>,
                hints:List<String> = emptyList(),parts:List<String> = emptyList(),wakeApp:String?=null):MessageDestinations{
      val person=step.lookup?.name?:step.objective
      val installed=apps.distinctBy{it.packageId}.filter{a->apps.count{it.accepts(a.label)}==1}
      val remembered=known.intersect(installed.toSet())
      // User notes can order visible choices. They do not authorize a route.
      val preferred=MemoryShelf.prioritize(installed,hints){a,line->line.contains(person,true) && a.namedIn(line)}
      val order=preferred.sortedByDescending{it in remembered}
      val ask=MessageDestinations(order)
      if(order.isEmpty())return ask
      val target=step.target
      val input=if(step.tool=="message")instruction(words,step.value,parts) else words
      if(target.isNotBlank()){
        val explicit=installed.singleOrNull{it.accepts(target)}?:return ask
        return if(explicit.namedIn(input))ask.copy(selected=explicit) else ask
      }
      // A missing target cannot promote a guessed app, or widen an explicit
      // instruction naming an unavailable app. Exclude literal message text.
      val mentioned=(installed+MessageChannel.aliases).distinct().filter{it.namedIn(input)}
      if(mentioned.isNotEmpty()){
        val named=mentioned.singleOrNull()?.takeIf{it in installed}?:return ask
        return ask.copy(selected=named)
      }
      if(!words.contains(person,true))return ask
      // A focused app is evidence of where to search, never whom to
      // contact. Don't use it to widen permission to read a conversation.
      val current=installed.singleOrNull{it.packageId==wakeApp}
      if(current!=null && (step.tool=="message" || step.lookup?.locate==true)){
        if(remembered.any{it!=current})return ask
        return ask.copy(selected=current,inferred=true,remembered=current in remembered,fromWakeApp=true)
      }
      val saved=remembered.singleOrNull()
      if(saved!=null)return ask.copy(selected=saved,inferred=true,remembered=true)
      if(order.size==1)return ask.copy(selected=order.first(),inferred=true)
      // Only a locate-only contact request may search multiple apps.
      // A request to read a conversation requires one bound destination.
      if(step.tool!="message" && step.lookup?.let{it.contact && it.locate}!=true || order.size>MAX_APPS)return ask
      return ask.copy(selected=order.first(),inferred=true,survey=true)
    }
  }
}
