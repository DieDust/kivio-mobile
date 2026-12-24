package app.kivio.agent

/** Merely opening the sheet never arms virtual-display input. */
internal data class StageControls(
  val paused:Boolean,val ready:Boolean,val handoff:Boolean,val protectedPage:Boolean,
  val choosing:Boolean,val messaging:Boolean,val guideEntry:Boolean,val manual:Boolean
){
  val showTake get()=!manual && !protectedPage && !choosing && (!messaging || guideEntry)
  val showToggle get()=!handoff && !choosing
  val toggleEnabled get()=showToggle && ready
}

/** Scroll only when the cursor actually leaves the readable area. */
internal object StepLocation {
  fun offset(old:Int,viewport:Int,top:Int,bottom:Int,total:Int,fade:Int):Int {
    val limit=(total-viewport).coerceAtLeast(0)
    if(limit==0)return 0
    val padding=minOf(fade,viewport/6)
    if(top>=old+padding && bottom<=old+viewport-padding)return old.coerceIn(0,limit)
    if(top<=old && old<bottom && bottom-top>=viewport)return old.coerceIn(0,limit)
    return (top-(viewport-(bottom-top)).coerceAtLeast(0)/2).coerceIn(0,limit)
  }
}

/**
 * Use the actual inset-adjusted parent, never a device-size classification.
 * A tall display scrolls its evidence above a pinned footer. In landscape the
 * live surface keeps its own column while the checklist scrolls alongside.
 */
internal data class StageLayout(val spec:DisplaySpec,val width:Int,val height:Int,val split:Boolean){
  val sheetWidth get()=when{split->minOf(width,710);width>=600->520;else->width}
  val rowHeight get()=(height-54).coerceIn(126,582)
  fun frameHeight(enlarged:Boolean,editing:Boolean):Int{
    if(split)return minOf((rowHeight-24).coerceIn(102,if(enlarged)558 else PREVIEW_HEIGHT),spec.frameHeight(sheetWidth-372))
    val available=height-(if(editing)302 else 232)
    val preferred=when{enlarged->(height*.77).toInt();editing->minOf(PREVIEW_HEIGHT,(height*.32).toInt());else->PREVIEW_HEIGHT}
    val byWidth=spec.frameHeight((sheetWidth-76).coerceAtLeast(60))
    return minOf(preferred.coerceAtLeast(124),available.coerceAtLeast(124),byWidth)
  }
  // The step log has its own viewport. Budget for the title, handle, input,
  // action bar and a usable preview even when the activity log is expanded.
  fun stepHeight(editing:Boolean):Int {
    if(split) {
      val available=rowHeight-63-(if(rowHeight<380)48 else 56)-(if(editing)66 else 0)
      return available.coerceIn(54,318)
    }
    val available=height-156-63-124-(if(editing)64 else 0)
    return minOf(height/4,available).coerceIn(62,196)
  }
  fun sideWidth(enlarged:Boolean)=maxOf(154,spec.frameWidth(frameHeight(enlarged,false))+32)
  companion object{
    const val PREVIEW_HEIGHT=336
    fun fit(spec:DisplaySpec,width:Int,height:Int,preview:Boolean)=StageLayout(spec,width,height,preview && height>=180 &&
      ((width>=596 && width>height) || width>=726))
  }
}
