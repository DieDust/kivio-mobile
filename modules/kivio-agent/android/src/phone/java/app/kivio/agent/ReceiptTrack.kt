package app.kivio.agent

import kotlin.math.abs

/** Compare positions in the same conversation. A compositor can expose older
 * rows above the viewport or push an old occurrence away while appending an
 * identical message. Retain only a few rectangles, never conversation data. */
internal data class ReceiptTrack @JvmOverloads constructor(
  val area:List<Int>,val matches:List<List<Int>>,val landmarks:List<List<Int>>,val uncertainBottom:Int?=null
){
  private val slack get()=maxOf(4,(area[2]-area[0])/125)

  private fun aligned(a:List<Int>,b:List<Int>)=abs(a[0]-b[0])<=slack &&
    abs(a[2]-b[2])<=slack && abs((a[3]-a[1])-(b[3]-b[1]))<=slack

  private fun settled(other:ReceiptTrack)=compatible(area,other.area) &&
    abs(area[1]-other.area[1])<=slack && abs(area[3]-other.area[3])<=slack

  // Used only after the single send action. Every row must still be
  // present in order, with at most a few pixels of inset/animation drift.
  fun sameSnapshot(other:ReceiptTrack):Boolean {
    fun near(a:List<List<Int>>,b:List<List<Int>>)=a.size==b.size && a.indices.all{i->
      a[i].size==4 && b[i].size==4 && a[i].indices.all{j->abs(a[i][j]-b[i][j])<=slack}
    }
    return settled(other) && uncertainBottom==other.uncertainBottom &&
      near(matches,other.matches) && near(landmarks,other.landmarks)
  }

  fun stable(other:ReceiptTrack):Boolean {
    val a=matches.lastOrNull()?:return false
    val b=other.matches.lastOrNull()?:return false
    return settled(other) && aligned(a,b) && abs(a[1]-b[1])<=slack && abs(a[3]-b[3])<=slack
  }

  fun appendedTo(before:ReceiptTrack):Boolean {
    val latest=matches.lastOrNull()?:return false
    if(!compatible(before.area,area) || latest[1]<maxOf(before.area[1],area[1]))return false
    // Require consistent motion of two different, unambiguous rows. Do
    // not infer scrolling from a lone timestamp or a list of equal bubbles.
    val anchors=before.landmarks.mapNotNull{old->
      if(before.landmarks.count{aligned(old,it)}!=1)return@mapNotNull null
      val row=landmarks.singleOrNull{aligned(old,it)}?:return@mapNotNull null
      old to (row[1]-old[1])
    }
    val shift=if(anchors.size>=2 && anchors.maxOf{it.second}-anchors.minOf{it.second}<=slack*2 &&
      anchors.maxOf{it.first[1]}-anchors.minOf{it.first[1]}>slack*4)anchors.last().second else null
    before.uncertainBottom?.let{edge->
      val offset=shift?:maxOf(0,area[3]-before.area[3])
      if(latest[1]<edge+offset-slack)return false
    }
    val old=before.matches.lastOrNull()
    if(matches.size<=before.matches.size){
      // Count stayed flat. Only a previously later row still visible *above*
      // the new match can distinguish an append from the old match moving.
      if(shift==null || old==null || shift>=-slack || old[3]+shift>area[1]+slack ||
          anchors.none{it.first[1]>old[3]})return false
    }
    if(shift!=null){
      val end=maxOf(before.landmarks.maxOfOrNull{it[3]}?:before.area[1],old?.get(3)?:before.area[1])
      return latest[1]>=end+shift-slack
    }
    if(old==null)return area[3]<=before.area[3]+slack ||
      latest[1]>=before.area[1]+area[3]-before.area[3]-slack
    // If the keyboard disappeared an older duplicate can become visible
    // *above* the old tail. An unchanged tail is not a new message.
    if(area[3]>before.area[3]+slack)return latest[1]>=old[3]+area[3]-before.area[3]-slack
    // Without independent landmarks a reappearing older copy above an
    // unchanged (or slightly displaced) last bubble is not an append.
    return latest[1]>=old[3]-slack
  }

  companion object {
    fun compatible(a:List<Int>,b:List<Int>)=a.size==4 && b.size==4 && a[0]==b[0] && a[2]==b[2] &&
      minOf(a[3],b[3])-maxOf(a[1],b[1])>=32 && abs(a[1]-b[1])<=(a[2]-a[0])/12
    fun capture(lines:List<ScreenLine>,area:List<Int>,boxes:List<List<Int>>,uncertainBottom:Int?=null):ReceiptTrack {
      val anchors=lines.asSequence().filter{line->
        line.top>=area[1] && line.bottom<=area[3] && line.left>=area[0] && line.right<=area[2] &&
          line.bottom>line.top && line.right-line.left>line.bottom-line.top && line.text.length>=2 &&
          boxes.none{minOf(it[3],line.bottom)>maxOf(it[1],line.top)}
      }.map{listOf(it.left,it.top,it.right,it.bottom)}.distinct().sortedBy{it[1]}.toList().takeLast(12)
      return ReceiptTrack(area,boxes,anchors,uncertainBottom)
    }
  }
}
