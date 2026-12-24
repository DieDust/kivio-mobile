package app.kivio.agent

import android.view.accessibility.AccessibilityWindowInfo
import android.view.accessibility.AccessibilityNodeInfo

/** Checks current Android window regions, the live query and the actual
 * controls underneath an optical result. No gesture is dispatched here. */
@android.annotation.TargetApi(34)
internal object ContactHit {
  fun accepts(owner:AccessibilityWindowInfo,others:List<AccessibilityWindowInfo>,app:String,
              page:ContactTransfer.Page,pair:ContactArea):Boolean{
    val win=owner
    val list=others.filter{it.displayId==win.displayId}
    if(win.type!=AccessibilityWindowInfo.TYPE_APPLICATION || win.isInPictureInPictureMode ||
        win.id!=page.window || list.firstOrNull{it.type==AccessibilityWindowInfo.TYPE_APPLICATION}?.id!=win.id ||
        list.count{it.id==win.id}!=1 || page.searchText.isNullOrBlank() || page.editor!=null ||
        page.openChat || page.send || page.failed || page.searchFeedback!=SearchFeedback.UNKNOWN)return false
    val binding=page.contacts.singleOrNull{it.visual && it.source?.area()?.area==pair}?.source?.area()?:return false
    if(binding.stamp.page.window!=page.window || binding.stamp.page.searchText!=page.searchText ||
        binding.stamp.page.field!=page.field || !ContactArea.paired(pair.name,pair.badge,binding.stamp.area))return false
    val root=win.root?:return false
    if(root.packageName?.toString()!=app || root.windowId!=page.window || !root.isVisibleToUser)return false
    val region=android.graphics.Region()
    win.getRegionInScreen(region)
    for(other in list){
      if(other.id==win.id || other.layer<win.layer)continue
      val covered=android.graphics.Region()
      other.getRegionInScreen(covered)
      region.op(covered,android.graphics.Region.Op.DIFFERENCE)
    }
    val bounds=android.graphics.Rect(pair.name.left,pair.name.top,pair.name.right,pair.name.bottom)
    val clipped=android.graphics.Region(bounds)
    clipped.op(region,android.graphics.Region.Op.DIFFERENCE)
    if(!clipped.isEmpty || !region.contains(pair.x,pair.y))return false
    val tag=android.graphics.Region(pair.badge.left,pair.badge.top,pair.badge.right,pair.badge.bottom)
    tag.op(region,android.graphics.Region.Op.DIFFERENCE)
    if(!tag.isEmpty)return false
    var field=false
    var visited=0
    fun safe(node:AccessibilityNodeInfo,depth:Int):Boolean{
      if(!node.isVisibleToUser)return true
      if(++visited>1100 || depth>40 || node.windowId!=page.window || node.packageName?.toString()!=app ||
          node.isPassword || node.isAccessibilityDataSensitive)return false
      val b=android.graphics.Rect().also(node::getBoundsInScreen)
      if(node.isEditable){
        if(field || !node.isEnabled || node.isShowingHintText || node.text?.toString()!=page.searchText ||
            page.field!=ContactTransfer.Source(node) || b.bottom>pair.name.top)return false
        field=true
      }
      if(android.graphics.Rect.intersects(b,bounds) &&
          (node.isEditable || node.isCheckable || node.isContextClickable || node.isClickable ||
            node.actionList.any{it.id==AccessibilityNodeInfo.ACTION_CLICK} || node.rangeInfo!=null ||
            node.className?.toString()?.endsWith("Button")==true ||
            node.text?.let{ContactArea.unsafe(it.toString())}==true ||
            node.contentDescription?.let{ContactArea.unsafe(it.toString())}==true))return false
      for(i in 0 until node.childCount)if(!safe(node.getChild(i)?:return false,depth+1))return false
      return true
    }
    return safe(root,0) && field
  }

  // Window screenshots omit the system IME. Its area is still unavailable
  // to the user. Clip the result region, not the image's coordinate mapping.
  data class Coverage(val bottom:Int,val hidden:List<ContactSection.Label>)
  fun coverage(win:AccessibilityWindowInfo,others:List<AccessibilityWindowInfo>,listTop:Int):Coverage{
    val display=android.graphics.Rect().also(win::getBoundsInScreen)
    if(display.isEmpty)return Coverage(listTop,emptyList())
    var bottom=display.bottom
    val hidden=mutableListOf<ContactSection.Label>()
    for(other in others){
      if(other.displayId!=win.displayId || other.id==win.id || other.layer<win.layer)continue
      val region=android.graphics.Region()
      other.getRegionInScreen(region)
      val bounds=region.bounds
      if(bounds.isEmpty && other.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD)
        other.getBoundsInScreen(bounds)
      if(bounds.bottom<=listTop || !bounds.intersect(display))continue
      // A narrow floating control does not cover the rest of the list.
      // Redact its footprint locally and exclude overlapping candidates.
      if(other.type==AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
          other.type==AccessibilityWindowInfo.TYPE_APPLICATION ||
          bounds.width()>=display.width()/2)bottom=minOf(bottom,bounds.top)
      else hidden.add(ContactSection.Label("",bounds.left,bounds.top,bounds.right,bounds.bottom))
    }
    return Coverage(bottom.coerceAtLeast(listTop),hidden)
  }
}
