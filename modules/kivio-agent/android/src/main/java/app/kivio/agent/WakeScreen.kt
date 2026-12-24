package app.kivio.agent

import android.app.assist.AssistStructure
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.View
import com.google.mlkit.vision.common.InputImage
import java.util.UUID

/** One ephemeral system-provided screen, never persisted. Traversal and
 * compression run on demand on the worker, not on the assistant UI. */
internal object WakeScreen {
  private class Capture(val id:String, val started:Long) {
    val until=started+WakeReading.TTL
    val arrival=WakeArrival(started,SystemClock::elapsedRealtime)
    @Volatile var structure:AssistStructure? = null
    @Volatile var pixels:WakeResource<Bitmap>? = null
  }
  private val main = Handler(Looper.getMainLooper())
  @Volatile private var current: Capture? = null
  fun mode(context:Context) = context.getSharedPreferences("kivio-device",0).getString("screenMode","auto")
  data class Frame(val started:Long,val until:Long,val hasImage:Boolean,val hasText:Boolean,val pendingImage:Boolean){
    val available get()=hasImage || hasText
  }
  @Synchronized fun snapshot(id:String):Frame?=get(id)?.let{
    Frame(it.started,it.until,it.pixels!=null,it.structure!=null,it.arrival.pendingImage)
  }
  fun packageId(id:String):String?{
    val item=get(id)?:return null
    val app=runCatching{item.structure?.activityComponent?.packageName}.getOrNull()
    return app?.takeIf{it.isNotBlank() && get(id)===item}
  }
  fun await(id:String,imageFirst:Boolean,alive:()->Boolean):Frame?{
    val capture=get(id)?:return null
    if(!capture.arrival.await(imageFirst){get(id)===capture && alive()})return null
    return snapshot(id)?.takeIf{it.available}
  }
  fun discard(id:String)=forget(id)
  @Synchronized fun clear(){current?.let{forget(it.id)}}
  @Synchronized fun begin(context:Context):String {
    clear()
    if(mode(context)!="auto" || context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)return ""
    val id=UUID.randomUUID().toString()
    current=Capture(id,SystemClock.elapsedRealtime())
    main.postDelayed({forget(id)},WakeReading.TTL)
    return id
  }
  private fun get(id:String) = current?.takeIf{it.id==id && SystemClock.elapsedRealtime()<it.until}
  @Synchronized fun structure(id:String,value:AssistStructure?) {
    val capture=get(id)?.takeIf{it.arrival.accepts(false)}?:return
    capture.structure=value
    capture.arrival.delivered(false,value!=null)
  }
  @Synchronized fun image(id:String,value:Bitmap?) {
    val capture=get(id)?.takeIf{it.arrival.accepts(true)}
    if(value==null || value.isRecycled){capture?.arrival?.delivered(true,false);return}
    val shot=value
    // A repeated framework callback must not release a bitmap that is
    // still owned by this invocation, including during asynchronous OCR.
    if(current?.pixels?.owns(shot)==true)return
    if(capture==null){shot.recycle();return}
    val (w,h)=WakeTiming.size(shot.width,shot.height)
    val scaled=runCatching{Bitmap.createScaledBitmap(shot,w,h,true)}.getOrNull()
    if(scaled!==shot)shot.recycle()
    capture.pixels=scaled?.let{WakeResource(it){image->if(!image.isRecycled)image.recycle()}}
    capture.arrival.delivered(true,scaled!=null)
  }
  @Synchronized fun forget(id:String){
    val item=current?.takeIf{it.id==id}?:return
    current=null
    item.arrival.close()
    item.structure=null
    item.pixels?.close()
    item.pixels=null
  }
  fun <T> withImage(id:String,work:(Bitmap)->T):T?{
    val asset=get(id)?.pixels?:return null
    val bitmap=asset.borrow()?:return null
    return try{if(get(id)!=null)work(bitmap) else null}finally{asset.release()}
  }
  fun systemText(id:String):WakeReading.Words?{
    val capture=get(id)?:return null
    val structure=capture.structure?:return null
    return runCatching{extract(structure)}.getOrNull()?.takeIf{get(id)===capture}
  }
  fun localText(context:Context,id:String,image:Boolean,done:(String?)->Unit){
    val capture=get(id)?:return done(null)
    fun valid()=get(id)===capture && mode(context)=="auto" &&
      !context.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
    if(!valid())return done(null)
    val asset=capture.pixels?:return done(null)
    val bitmap=asset.borrow()?:return done(null)
    val finished=java.util.concurrent.atomic.AtomicBoolean()
    fun finish(value:String?){
      if(!finished.compareAndSet(false,true))return
      asset.release()
      done(value?.takeIf{valid()})
    }
    runCatching {
      val source=InputImage.fromBitmap(bitmap,0)
      if(image)describe(source,::finish) else recognize(source,::finish)
    }.onFailure {finish(null)}
  }
  // Recognition is local and may require a Play Services module. The raw image is never handed to JS.
  private fun describe(input:InputImage,done:(String?)->Unit) {
    val labeler=runCatching{
      com.google.mlkit.vision.label.ImageLabeling.getClient(
        com.google.mlkit.vision.label.defaults.ImageLabelerOptions.Builder()
          .setConfidenceThreshold(.60f).build())
    }.getOrNull() ?:return recognize(input,done)
    runCatching{
      labeler.process(input).addOnCompleteListener { task->
        labeler.close()
        val hints=if(task.isSuccessful)task.result.sortedByDescending{it.confidence}.take(5)
          .joinToString("、"){it.text+" "+(it.confidence*100).toInt()+"%"} else ""
        recognize(input){text->
          val result=listOfNotNull(
            hints.takeIf{it.isNotBlank()}?.let{"本机推测的图像类别（可能有误）\n"+it},
            text?.takeIf{it.isNotBlank()}?.let{"画面中的文字\n"+it}
          ).joinToString("\n\n")
          done(result.take(8000).takeIf{it.isNotBlank()})
        }
      }
    }.onFailure{labeler.close();recognize(input,done)}
  }
  private fun extract(structure:AssistStructure):WakeReading.Words {
    val parts=linkedSetOf<String>()
    var body=false
    var clipped=false
    var protectedImage=false
    var length=0
    var budget=2400
    fun collect(node:AssistStructure.ViewNode,level:Int) {
      if(level>40 || length>=8000 || --budget<0){clipped=true;return}
      if(node.visibility!=View.VISIBLE)return
      if(node.isAssistBlocked){protectedImage=true;return}
      if(node.inputType!=InputType.TYPE_NULL || node.className?.endsWith("EditText")==true){
        val field=node.inputType and InputType.TYPE_MASK_CLASS
        val variation=node.inputType and InputType.TYPE_MASK_VARIATION
        if(field==InputType.TYPE_CLASS_TEXT && variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
             InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) ||
            field==InputType.TYPE_CLASS_NUMBER && variation==InputType.TYPE_NUMBER_VARIATION_PASSWORD ||
            !node.text.isNullOrBlank())protectedImage=true
        return
      }
      val text=node.text?.toString()?.trim().orEmpty()
      if(text.isNotBlank()){
        if(!node.isClickable && node.className?.endsWith("Button")!=true)body=true
        if(text.length>2000)clipped=true
        if(parts.add(text.take(2000)))length+=text.length.coerceAtMost(2000)+1
      }
      for(i in 0 until node.childCount){
        if(budget<=0 || length>=8000){clipped=true;break}
        collect(node.getChildAt(i),level+1)
      }
    }
    for(i in 0 until structure.windowNodeCount)collect(structure.getWindowNodeAt(i).rootViewNode,0)
    return WakeReading.Words(parts.joinToString("\n").take(8000),!body,clipped || length>8001,protectedImage)
  }
}
