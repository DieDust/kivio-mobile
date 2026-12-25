package app.kivio.agent

/** Direction evidence for a container that advertises only forward/back.
 * Collect direct child rectangles in the existing accessibility walk.
 * No labels, descendants, actions or node handles enter this calculation. */
internal class ScrollGeometry(private val left:Int,private val top:Int,private val right:Int,private val bottom:Int){
  data class Axes(val vertical:Boolean,val horizontal:Boolean,val rtl:Boolean)
  private data class Cell(val left:Int,val top:Int,val right:Int,val bottom:Int,val row:Int?,val column:Int?)
  private val cells=ArrayList<Cell>()

  fun add(x0:Int,y0:Int,x1:Int,y1:Int,row:Int?=null,column:Int?=null){
    val l=maxOf(left,x0)
    val t=maxOf(top,y0)
    val r=minOf(right,x1)
    val b=minOf(bottom,y1)
    if(l<r && t<b)cells.add(Cell(l,t,r,b,row?.takeIf{it>=0},column?.takeIf{it>=0}))
  }

  /** A multi-row grid is not a carousel just because the viewport shows
   * one row. A single visible page requires native collection evidence.
   * Reject conflicting column order rather than reverse the requested move. */
  fun resolve(rows:Int?,columns:Int?,rtl:Boolean):Axes?{
    val declared=collection(rows,columns,rtl)
    if((rows?:0)>1 || cells.size<2)return declared
    val sorted=cells.sortedBy{it.left}
    val overlap=sorted.minOf{it.bottom}.toLong()-sorted.maxOf{it.top}
    val aligned=overlap*2>=sorted.minOf{it.bottom.toLong()-it.top} &&
      sorted.zipWithNext().all{(a,b)->a.right<=b.left}
    if(!aligned || sorted.mapNotNull{it.row}.distinct().size>1)
      return if(declared.horizontal)null else declared
    if(columns==1)return null
    // A short toolbar in the corner of a generic container is insufficient.
    if(!declared.horizontal && (sorted.last().right.toLong()-sorted.first().left)*2<right.toLong()-left)
      return declared
    val indices=sorted.mapNotNull{it.column}
    val reversed=when{
      indices.size<2->rtl
      indices.zipWithNext().all{(a,b)->a<b}->false
      indices.zipWithNext().all{(a,b)->a>b}->true
      else->return null
    }
    return Axes(vertical=false,horizontal=true,rtl=reversed)
  }

  companion object {
    fun collection(rows:Int?,columns:Int?,rtl:Boolean)=Axes(
      vertical=(rows?:0)>1 && (columns?:0)<=1,
      horizontal=rows==1 && (columns?:0)>1,
      rtl=rtl)
  }
}
