package app.kivio.agent

import kotlin.math.abs

/** A wide bubble can straddle the middle of the screen. On a canvas the
 * avatar has no text. Look for a separate, compact portrait at the leading
 * line, using the local margin as background. No colour means "sent". */
internal object ReceiptAuthor {
  fun right(width:Int,height:Int,line:ScreenLine,pixel:(Int,Int)->Int):Boolean {
    val h=line.bottom-line.top
    val cy=(line.top+line.bottom)/2
    val depth=minOf(width/5,line.left,width-line.right)
    if(width<180 || h !in width/50..width/10 || depth<width/10 ||
        cy<width/16 || cy+width/16>=height)return false
    val step=maxOf(1,width/300)
    val top=maxOf(0,cy-width/8)
    val bottom=minOf(height,cy+width/8)
    val w=depth/step
    val n=(bottom-top)/step
    fun different(a:Int,b:Int)=abs((a ushr 16 and 255)-(b ushr 16 and 255))>32 ||
      abs((a ushr 8 and 255)-(b ushr 8 and 255))>32 || abs((a and 255)-(b and 255))>32
    fun portrait(right:Boolean):Boolean {
      fun x(i:Int)=if(right)width-1-i*step else i*step
      val bg=pixel(x(1),cy)
      val mask=BooleanArray(w*n)
      val columns=IntArray(w)
      for(j in 0 until n){
        val y=top+j*step
        if(different(bg,pixel(x(1),y)))return false
        for(i in 2 until w)if(different(bg,pixel(x(i),y))){
          mask[j*w+i]=true
          columns[i]++
        }
      }
      val start=columns.indexOfFirst{it*step>=width/40}
      if(start*step<width/80)return false
      // Require a visible gap between the portrait and the bubble.
      var end=start
      while(end<w && columns[end]>1)end++
      val span=end-start
      if(span*step !in maxOf(width/16,h)..width/7 || end+2>=w ||
          columns[end+1]>1 || columns[end+2]>1)return false
      var y0=n
      var y1=0
      var count=0
      for(j in 0 until n){
        var ink=0
        for(i in start until end)if(mask[j*w+i])ink++
        if(ink*6<span)continue
        count+=ink
        y0=minOf(y0,j)
        y1=maxOf(y1,j)
      }
      val rows=y1-y0+1
      if(y0<=0 || y1>=n-1 || rows*4<span*3 || rows*3>span*4)return false
      if(abs(top+(y0+y1)*step/2-cy)>rows*step/3)return false
      // Sparse glyphs, long bars and solid rectangular controls do not
      // provide a usable side marker.
      return count*100 in span*rows*52..span*rows*94
    }
    return portrait(true) && !portrait(false)
  }
}
