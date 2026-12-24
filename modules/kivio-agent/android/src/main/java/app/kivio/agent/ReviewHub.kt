package app.kivio.agent

import android.app.*
import android.content.*
import android.os.*
import android.view.View
import java.lang.ref.WeakReference

/** The key and the callback are held only in this process. Notifications
 * carry neither the decision nor a draft, and cannot approve anything. */
internal data class FriendChoice(val name:String,val detail:String)

// One ticket can contain either a row index or a typed correction. The
// previous match is display-only and is never supplied as an initial index.
internal class ReviewInput(private val count:Int,val requiresChoice:Boolean,private val suggestOnlyRow:Boolean=true){
  var draft=""
    private set
  var selected=if(requiresChoice && suggestOnlyRow && count==1)0 else -1
    private set

  fun choose(index:Int):Boolean{
    if(!requiresChoice || index !in 0 until count)return false
    draft=""
    selected=index
    return true
  }
  fun edit(text:String){
    draft=text
    if(text.isNotBlank())selected=-1
    else if(requiresChoice && suggestOnlyRow && count==1)selected=0
  }
  fun answer():Pair<Int,String?>?=when{
    draft.isNotBlank()->ReviewSpec.SUPPLEMENT to draft.trim()
    !requiresChoice->0 to null
    selected in 0 until count->selected to null
    else->null
  }
  fun clear(){draft="";selected=-1}
}

internal class ReviewSpec(
  val key:String,val chat:String,val title:String,val body:String,
  val choices:List<FriendChoice> = emptyList(),val contact:Boolean=false,
  val recipient:String="",val onScreen:Boolean=false,val offer:Boolean=false,val controls:Boolean=false,
  val previous:Int=-1,val lookupApp:String="",val spelling:Boolean=false,
  val help:TaskHelp?=null,val explanation:String="",val messageApp:MessageChannel?=null,
  val onStale:(()->Unit)?=null,val chooseOnly:Boolean=false,val recheck:Boolean=false,val reselect:Boolean=false,
  val contactProfile:String="",private val preference:WakePreference?=null,
  val valid:()->Boolean,val reply:(Int,String?)->Boolean
){
  // Transient editing state follows this ticket between the sheet, inline
  // chat and heads-up window. It never survives cancellation or a new ticket.
  val input=ReviewInput(choices.size,contact || spelling || lookupApp.isNotBlank() || help?.retry==false,!reselect && !recheck)
  val showEditor get()=input.requiresChoice || help!=null
  val answerPreference get()=preference!=null && preference.chat==chat && preference.help===help &&
    !contact && !spelling && !offer && !controls && !onScreen && !recheck && !reselect && !chooseOnly &&
    messageApp==null && recipient.isBlank() && lookupApp.isBlank() && contactProfile.isBlank()
  val inChatOnly get()=answerPreference && preference?.inChatOnly==true
  fun visibleOn(priority:Int)=!inChatOnly || priority==2
  companion object {
    const val DECLINE=-1
    const val SUPPLEMENT=-2
  }
}

internal object ReviewHub {
  const val ID="app.kivio.REVIEW_ID"
  private const val ALERT=3413
  private const val CHANNEL="kivio_review"
  private val main=Handler(Looper.getMainLooper())
  private var current:ReviewSpec?=null
  private var pendingAt=0L
  private var offscreenSince=0L
  private var topRequested=false
  private var alerted=false
  private var resolving=false
  private val views=mutableListOf<WeakReference<ReviewCard>>()
  private var app:Context?=null
  private val tick=Runnable{refresh()}
  private fun clock()=SystemClock.elapsedRealtime()
  private fun all()=views.mapNotNull{it.get()}
  fun attach(view:ReviewCard){
    if(all().none{it===view})views.add(WeakReference(view))
    refresh()
  }
  fun detach(view:ReviewCard){
    views.removeAll{it.get()==null || it.get()===view}
    view.bind(null)
    if(current!=null)refresh()
  }
  fun offer(context:Context,spec:ReviewSpec){
    main.post{
      if(!runCatching{spec.valid()}.getOrDefault(false))return@post
      current?.let{
        if(it.key==spec.key || spec.answerPreference && !it.answerPreference && ready())return@post
        abandon(it)
      }
      app=context.applicationContext
      current=spec
      topRequested=false
      alerted=false
      pendingAt=clock()
      offscreenSince=pendingAt
      refresh()
    }
  }
  fun dismiss(key:String){
    if(Looper.myLooper()!=Looper.getMainLooper()){main.post{dismiss(key)};return}
    if(current?.key==key)clear()
  }
  fun available(key:String?)=key!=null && current?.key==key && pending() && ready()
  fun pending()=current?.inChatOnly==false
  fun refreshPreference(){if(current?.answerPreference==true)refresh()}
  fun focused(chat:String)=Looper.myLooper()==Looper.getMainLooper() && all().any{
    it.active && it.priority==2 && it.chat==chat && it.isAttachedToWindow && it.hasWindowFocus() &&
      it.windowVisibility==View.VISIBLE && (it.parent as? View)?.isShown==true
  }
  private fun ready()=runCatching{
    val ctx=app?:return false
    !ctx.getSystemService(KeyguardManager::class.java).isKeyguardLocked &&
      ctx.getSystemService(PowerManager::class.java).isInteractive && current?.valid?.invoke()==true
  }.getOrDefault(false)
  private fun cancelNotice(){
    if(alerted)runCatching{app?.getSystemService(NotificationManager::class.java)?.cancel(ALERT)}
    alerted=false
  }
  private fun abandon(spec:ReviewSpec){
    clear()
    if(!resolving)spec.onStale?.invoke()
  }
  private fun clear(){
    current?.input?.clear()
    current=null
    main.removeCallbacks(tick)
    cancelNotice()
    all().forEach{it.bind(null)}
  }
  fun canAnswer(card:ReviewCard,spec:ReviewSpec,index:Int,words:String?):Boolean{
    if(resolving || current!==spec || card.bound!==spec || !spec.visibleOn(card.priority) || !card.isShown || !ready())return false
    if(!card.top && !card.hasWindowFocus())return false
    return if(index==ReviewSpec.DECLINE)words==null else spec.input.answer()==(index to words)
  }
  fun answer(card:ReviewCard,spec:ReviewSpec,index:Int,words:String?,parsed:String?=null):Boolean{
    if(!canAnswer(card,spec,index,words))return false
    // Recheck both the live ticket and the exact submitted text after an
    // asynchronous interpretation. A model cannot submit a candidate index.
    val reply=if(parsed==null)words else {
      if(index!=ReviewSpec.SUPPLEMENT || words==null || spec.contactProfile.isBlank())return false
      val span=ContactAnswer.extract(words,parsed)?:return false
      "「$span」".takeIf{ContactAnswer.name(it,80)==span}?:return false
    }
    resolving=true
    val ok=try{runCatching{spec.reply(index,reply)}.getOrDefault(false)}finally{resolving=false}
    if(ok && current===spec)clear() else refresh()
    return ok
  }
  fun refresh(){
    if(Looper.myLooper()!=Looper.getMainLooper()){main.post{refresh()};return}
    main.removeCallbacks(tick)
    val spec=current?:return
    val ctx=app?:return
    if(!ready() || clock()-pendingAt>SetupTicket.TTL){
      abandon(spec)
      return
    }
    val surfaces=all()
    val slot=surfaces.filter{spec.visibleOn(it.priority) && it.accepts(spec)}.maxByOrNull{it.priority}
    surfaces.forEach{it.bind(if(it===slot)spec else null)}
    if(spec.inChatOnly){
      cancelNotice()
    }else if(slot!=null){
      cancelNotice()
      offscreenSince=clock()
      if(!slot.top)topRequested=false
    }else{
      val since=clock()-offscreenSince
      if(!topRequested && since>=480L){
        topRequested=true
        if(!KivioVoiceService.presentReview(spec.key))notify(ctx)
      }else if(topRequested && !alerted && since>1800L)notify(ctx)
    }
    if(current===spec)main.postDelayed(tick,300)
  }
  private fun notify(c:Context){
    if(alerted)return
    alerted=true
    runCatching{
      val manager=c.getSystemService(NotificationManager::class.java)
      if(!manager.areNotificationsEnabled())return
      manager.createNotificationChannel(NotificationChannel(CHANNEL,c.uiText("待核对","Needs review"),NotificationManager.IMPORTANCE_HIGH)
        .apply{lockscreenVisibility=Notification.VISIBILITY_SECRET})
      val intent=Intent(c,TryAssistantActivity::class.java).putExtra("reviewOnly",true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
      val open=PendingIntent.getActivity(c,ALERT,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
      manager.notify(ALERT,Notification.Builder(c,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(c.uiText("Kivio · 等你核对","Kivio · Review needed"))
        .setVisibility(Notification.VISIBILITY_SECRET)
        .setContentText(c.uiText("点按查看待处理事项","Tap to review the request."))
        .setContentIntent(open).setOnlyAlertOnce(true).setAutoCancel(true).setTimeoutAfter(120000).build())
    }
  }
}
