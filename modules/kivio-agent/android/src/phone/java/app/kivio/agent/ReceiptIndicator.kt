package app.kivio.agent

/** A local veto, never evidence of success. An outgoing bubble may have
 * only a small red (!) on its left, which text recognition often drops or
 * merges into the body. Ignore avatars, reactions and ordinary red text. */
internal object ReceiptIndicator {
  fun failed(width:Int,height:Int,rows:List<ScreenLine>,pixel:(Int,Int)->Int):Boolean {
    if(width<64 || height<24)return false
    val unit=maxOf(1,width/500)
    val visible=rows.filter{it.right<=width && it.left>=0 && it.right>it.left &&
      it.bottom<=height && it.top>=0 && it.bottom-it.top in 8..width/6 && it.text.any(Char::isLetterOrDigit)}
    val tail=ReceiptLayout.baselines(visible).filter{it.right>=width*3/5 &&
      (it.left+it.right>width || it.right-it.left>=width*2/5 && it.left+it.right>=width-width/12)}
      .sortedByDescending{it.bottom}.take(4)
    fun red(c:Int):Boolean {
      val r=c ushr 16 and 255
      val g=c ushr 8 and 255
      val b=c and 255
      return r>=145 && r-g>=70 && r-b>=60
    }
    fun white(c:Int)=(c ushr 16 and 255)>195 && (c ushr 8 and 255)>195 && (c and 255)>195
    for(row in tail){
      val h=row.bottom-row.top
      // A white ! can itself be part of the OCR rectangle. Bound the
      // search by the first glyph and by the bubble's baseline.
      val left=maxOf(width/32,row.left-4*h)
      val top=maxOf(0,row.top-h)
      // OCR may include the whole icon as the first glyph. Keep the
      // entire component, including its far edge, before testing shape.
      val w=(minOf(row.left+h*2,width)-left)/unit
      val n=(minOf(row.bottom+h,height)-top)/unit
      if(w<5 || n<5)continue
      val colors=IntArray(w*n){pixel(left+(it%w)*unit,top+(it/w)*unit)}
      val seen=BooleanArray(w*n)
      val queue=IntArray(w*n)
      for(index in colors.indices){
        if(seen[index] || !red(colors[index]))continue
        var x0=w
        var x1=0
        var y0=n
        var y1=0
        var cursor=0
        var count=1
        seen[index]=true
        queue[0]=index
        fun push(i:Int){
          if(!seen[i] && red(colors[i])){seen[i]=true;queue[count++]=i}
        }
        while(cursor<count){
          val point=queue[cursor++]
          val x=point%w
          val y=point/w
          x0=minOf(x,x0);x1=maxOf(x,x1);y0=minOf(y,y0);y1=maxOf(y,y1)
          if(x>0)push(point-1)
          if(x+1<w)push(point+1)
          if(y>0)push(point-w)
          if(y+1<n)push(point+w)
        }
        val dx=x1-x0+1
        val dy=y1-y0+1
        if(dx<5 || dy<5 || dx*unit !in maxOf(width/65,h/3)..minOf(width/9,h*2) ||
           dx*4<dy*3 || dy*4<dx*3 || count*100 !in dx*dy*48..dx*dy*86 ||
           // ML Kit can include blank padding before an icon-shaped first
           // glyph. Keep its centre within the leading glyph, not the body.
           left+unit*x0>row.left+h/3+unit || left+unit*(x0+x1)/2>row.left+h ||
           left+unit*x1>=row.right-h)continue
        var stem=0
        for(y in y0+dy/6..y1-dy/7){
          if((x0+dx*3/8..x1-dx*3/8).any{white(colors[y*w+it])})stem++
        }
        if(stem*4>=dy && stem*5<=dy*4)return true
      }
    }
    return false
  }
}
