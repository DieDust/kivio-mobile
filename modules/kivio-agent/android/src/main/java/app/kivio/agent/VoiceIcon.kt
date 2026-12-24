package app.kivio.agent

import android.graphics.*
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser
import org.json.JSONObject

/** Same Lucide strokes as the chat renderer. See scripts/build-voice-icons.mjs. */
internal class VoiceIcon(id:String,side:Int,color:Int):Drawable() {
  private val size=side
  private val path=paths[id]?:paths.getValue("unknown")
  private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply{
    this.color=color
    style=Paint.Style.STROKE
    strokeWidth=2f
    strokeCap=Paint.Cap.ROUND
    strokeJoin=Paint.Join.ROUND
  }
  init{setBounds(0,0,size,size)}
  override fun getIntrinsicWidth()=size
  override fun getIntrinsicHeight()=size
  override fun draw(canvas:Canvas){
    canvas.save()
    canvas.translate(bounds.left.toFloat(),bounds.top.toFloat())
    canvas.scale(bounds.width()/24f,bounds.height()/24f)
    canvas.drawPath(path,paint)
    canvas.restore()
  }
  override fun setAlpha(alpha:Int){paint.alpha=alpha}
  override fun setColorFilter(filter:ColorFilter?){paint.colorFilter=filter}
  @Deprecated("Deprecated in Android")override fun getOpacity()=PixelFormat.TRANSLUCENT
  companion object{
    private val paths by lazy{
      val icons=VoiceIcon::class.java.getResourceAsStream("/phone-icons.json")?.bufferedReader()?.use{JSONObject(it.readText())}?:JSONObject()
      val result=mutableMapOf("unknown" to Path())
      for(id in icons.keys()){
        val strokes=icons.getJSONArray(id)
        val path=Path()
        for(i in 0 until strokes.length()){
          val node=strokes.getJSONArray(i)
          val attrs=node.getJSONObject(1)
          fun n(key:String)=attrs.optDouble(key,0.0).toFloat()
          when(node.getString(0)){
            "path"->PathParser.createPathFromPathData(attrs.getString("d"))?.let{path.addPath(it)}
            "line"->{path.moveTo(n("x1"),n("y1"));path.lineTo(n("x2"),n("y2"))}
            "rect"->path.addRoundRect(n("x"),n("y"),n("x")+n("width"),n("y")+n("height"),n("rx"),n("rx"),Path.Direction.CW)
            "circle"->path.addCircle(n("cx"),n("cy"),n("r"),Path.Direction.CW)
          }
        }
        result[id]=path
      }
      result
    }
  }
}
