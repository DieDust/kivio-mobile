package app.kivio.agent

import android.graphics.Bitmap

/** Local OCR only. The conversation image never reaches the planner. The
 * provider sees no message history, expected text, crop or receipt here. */
internal object ContactReceiptFrame {
  fun read(image:Bitmap,viewport:List<Int>,region:List<Int>,expected:String):ContactReceipt.Sample?{
    if(region.size!=4 || viewport.size!=4 || expected.isBlank())return null
    val crop=ContactResultFrame.crop(image,viewport,region)?:return null
    return try{inspect(crop,region,expected)}finally{crop.recycle()}
  }

  fun inspect(crop:Bitmap,region:List<Int>,expected:String):ContactReceipt.Sample?{
    if(crop.isRecycled || region.size!=4)return null
    val (l,t,r,b)=region
    if(r<=l || b<=t)return null
    fun x(v:Int)=((v-l).toLong()*crop.width/(r-l)).toInt()
    fun y(v:Int)=((v-t).toLong()*crop.height/(b-t)).toInt()
    fun local(line:ScreenLine)=ScreenLine(line.text,x(line.left),y(line.top),x(line.right),y(line.bottom))
    val reading=ScreenReading.read(crop,region)?:return null
    if(!reading.complete || reading.privateImage)return null
    if(reading.lines.any{ContactReceipt.possibleError(it.text) && redCaption(crop,region,it)} ||
        ReceiptIndicator.failed(crop.width,crop.height,reading.lines.map(::local),crop::getPixel))
      return ContactReceipt.Sample(0,blocked=true)
    fun inspectRows(lines:List<ScreenLine>)=ContactReceipt.inspect(lines,region,expected,ocr=true){line->
      ReceiptAuthor.right(crop.width,crop.height,local(line),crop::getPixel)
    }.apply{
      emptyFrame=reading.lines.none{it.text.isNotBlank()}
    }
    val first=inspectRows(reading.lines)
    if(!first.reliable || first.blocked || first.pending)return first
    val revised=ReceiptRecheck.refine(reading.lines,expected){line,position,count->
      localRead(crop,local(line),position,count)
    }
    return if(revised===reading.lines)first else inspectRows(revised)
  }

  // Never retry the action. When the full read has a single ambiguous Han
  // glyph, independently read its neighbours and an isolated contrast crop.
  // Both are derived from this exact frame and neither leaves the device.
  private fun localRead(crop:Bitmap,row:ScreenLine,position:Int,count:Int):Pair<String,String>?{
    val height=row.bottom-row.top
    if(height !in 16..192 || row.right<crop.width*3/5 ||
       row.left+row.right<crop.width-crop.width/12)return null
    val pad=height/8
    val x=row.left-pad
    val y=row.top-pad
    val w=row.right-row.left+2*pad
    val h=height+2*pad
    if(x<0 || y<0 || w !in 32..4096 || x+w>crop.width || y+h>crop.height)return null
    val pixels=IntArray(w*h)
    val cut=try{
      crop.getPixels(pixels,0,w,x,y,w,h)
      ReceiptGlyph.extract(pixels,w,h,position,count)
    }finally{pixels.fill(0)}?:return null
    fun read(data:IntArray,width:Int,zoom:Boolean):String?{
      val raw=Bitmap.createBitmap(data,width,cut.height,Bitmap.Config.ARGB_8888)
      try{
        val image=if(zoom)Bitmap.createScaledBitmap(raw,width*2,cut.height*2,true) else raw
        val local=try{ScreenReading.read(image,listOf(0,0,width,cut.height))}
          finally{if(image!==raw)image.recycle()}?:return null
        if(!local.complete || local.privateImage)return null
        val line=local.lines.singleOrNull()?:return null
        if(line.right-line.left<width*(if(zoom)3 else 6)/10 || line.bottom-line.top<cut.height/3)return null
        return line.text.trim()
      }finally{raw.recycle()}
    }
    return try{
      val phrase=read(cut.phrase,cut.width,false)?:return null
      val glyph=read(cut.glyph,cut.width/2,true)?:return null
      phrase to glyph
    }finally{cut.close()}
  }

  private fun redCaption(crop:Bitmap,region:List<Int>,line:ScreenLine):Boolean{
    val (left,top,right,bottom)=region
    if(right<=left || bottom<=top)return false
    fun x(v:Int)=((v-left).toLong()*crop.width/(right-left)).toInt().coerceIn(0,crop.width)
    fun y(v:Int)=((v-top).toLong()*crop.height/(bottom-top)).toInt().coerceIn(0,crop.height)
    val l=x(line.left)
    val t=y(line.top)
    val w=x(line.right)-l
    val h=y(line.bottom)-t
    if(w<4 || h<4)return false
    var total=0
    var red=0
    for(j in t until t+h step maxOf(1,h/24))for(i in l until l+w step maxOf(1,w/72)){
      val color=crop.getPixel(i,j)
      val r=android.graphics.Color.red(color)
      if(r>120 && r-android.graphics.Color.green(color)>55 && r-android.graphics.Color.blue(color)>45)red++
      total++
    }
    return red>=4 && red*25>=total
  }
}
