package app.kivio.agent

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions

/** Ephemeral, device-only OCR for bounded holes in an accessible window.
 * It cannot supply action coordinates, an editor, a section or a button.
 * A result is consulted only after re-reading both the tree and its crops. */
internal class ContactImage private constructor(
  private val window:Int,private val zones:List<Zone>,private val samples:List<Bitmap>
){
  data class Zone(val bounds:Rect,val row:ContactTransfer.Source?=null)
  data class Label(val name:String?,val detail:String="",val issue:ChatHeader.Issue=ChatHeader.Issue.MISSING)
  private val answers=mutableListOf<Label?>()
  val complete get()=answers.size==samples.size
  fun matches(other:ContactImage)=window==other.window && zones==other.zones &&
    samples.indices.all{samples[it].sameAs(other.samples[it])}
  fun apply(view:ContactWindow)=if(complete && view.page.window==window && view.regions==zones)
    view.withLabels(answers) else view

  // A read from the full page can fill the bound title region if local
  // recognition returned no text. Bind that reading to the exact pixels.
  fun supplyTitle(title:String):Boolean{
    if(!complete || zones.size!=1 || zones[0].row!=null ||
      answers[0]?.issue==ChatHeader.Issue.CONFLICT || answers[0]?.name!=null)return false
    answers[0]=Label(title)
    return true
  }

  // The default ML Kit completion listener and the display owner both run
  // on the main looper. Queue one bounded crop at a time and stop on revoke.
  fun read(active:()->Boolean,done:()->Unit){
    fun fail(){
      while(!complete)answers.add(null)
      done()
    }
    val reader=runCatching{TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())}
      .getOrNull()?:return fail()
    fun step(){
      if(!active() || complete){
        reader.close()
        done()
        return
      }
      val i=answers.size
      val crop=samples[i]
      runCatching{
        val image=if(crop.height>=160)crop else Bitmap.createScaledBitmap(crop,crop.width*2,crop.height*2,true)
        reader.process(InputImage.fromBitmap(image,0)).addOnCompleteListener{task->
          val lines=runCatching{
            task.result.textBlocks.flatMap{it.lines}.map{line->
              val r=requireNotNull(line.boundingBox)
              ContactSection.Label(line.text,r.left,r.top,r.right,r.bottom)
            }
          }.getOrNull().orEmpty()
          val label=runCatching{parse(lines,image.height,zones[i].row!=null)}.getOrNull()
          answers.add(label)
          step()
        }
      }.onFailure{reader.close();fail()}
    }
    step()
  }

  companion object {
    /** Foreground window coordinates may be offset. Read only the title
     * band and discard it before returning to the Android main thread. */
    fun titleCrop(view:ContactWindow,frame:Bitmap,viewport:List<Int>):Bitmap?{
      val page=view.page
      if(viewport.size!=4 || page.title!=null || page.headerIssue!=ChatHeader.Issue.MISSING ||
          page.editor==null || page.searchText!=null || page.field==null || page.failed)return null
      val zone=view.regions.singleOrNull()?.takeIf{it.row==null}?:return null
      val b=zone.bounds
      if(b.height() !in 16..(viewport[3]-viewport[1])/6)return null
      return ContactResultFrame.crop(frame,viewport,listOf(b.left,b.top,b.right,b.bottom))
    }
    fun readTitle(image:Bitmap):Label?{
      val reading=ScreenReading.read(image,listOf(0,0,image.width,image.height))?:return null
      if(!reading.complete || reading.privateImage || reading.lines.isEmpty())return null
      return parse(reading.lines.map{ContactSection.Label(it.text,it.left,it.top,it.right,it.bottom)},image.height,false)
    }
    fun capture(view:ContactWindow,frame:Bitmap,spec:DisplaySpec):ContactImage?{
      if(view.regions.size !in 1..4 || frame.width!=spec.imageWidth || frame.height!=spec.imageHeight)return null
      val samples=view.regions.map{zone->
        val r=zone.bounds
        if(r.left<0 || r.top<0 || r.right>spec.width || r.bottom>spec.height || r.height()>spec.height/6)return null
        val left=r.left*frame.width/spec.width
        val top=r.top*frame.height/spec.height
        val width=r.right*frame.width/spec.width-left
        val height=r.bottom*frame.height/spec.height-top
        if(width<32 || height<16)return null
        Bitmap.createBitmap(frame,left,top,width,height)
      }
      return ContactImage(view.page.window,view.regions,samples)
    }

    // Neither the requested name nor message text is input to recognition.
    fun parse(lines:List<ContactSection.Label>,height:Int,row:Boolean):Label?{
      if(lines.isEmpty() || height<1 || lines.any{it.top<0 || it.bottom>height || it.bottom<=it.top ||
          it.text.isBlank() || it.right<=it.left || ChatHeader.blocked(it.text)})
        return if(lines.isEmpty())null else Label(null,issue=ChatHeader.Issue.CONFLICT)
      if(row){
        if(lines.size>2)return null
        val sorted=lines.sortedBy{it.top}
        if(sorted.size==2 && sorted.first().middle>=sorted.last().top)return null
        val (name,detail)=ContactSection.row(sorted)?:return null
        return Label(name,detail)
      }
      val result=ChatHeader.assess(lines.map{
        ChatHeader.Line(it.text,it.top,it.bottom,left=it.left,right=it.right)
      },height*6,0 until height)
      return Label(result.name?.takeIf(LookupTarget::accepts),issue=result.issue)
    }
  }
}
