package app.kivio.agent

import app.kivio.agent.ContactHighlight.Span
import app.kivio.agent.ContactSection.Label
import org.junit.Assert.*
import org.junit.Test

/** Synthetic strokes and a local OCR double. No bitmap, account, target
 * string or mobile OCR runtime is required to exercise the boundaries. */
class ContactHighlightTest {
  private val viewport=listOf(40,80,400,480)
  private val title=ScreenLine("常用",55,82,112,103)
  private val name=ScreenLine("X₆ ||)✓",100,125,180,149)
  private val badge=ScreenLine("|联系人",98,154,165,172)
  private val group=ScreenLine("|群聊",54,193,137,218)
  private val member=ScreenLine("包含：河谷",95,235,258,263)
  private val full=ScreenReading(360,400,listOf(title,name,badge,group,member))
  private val dark=0xff171724.toInt()
  private val light=0xfff3f5f8.toInt()
  private val accent=0xffd0407c.toInt()

  private fun raster(box:Label,scale:Int,bg:Int,tone:Int,before:Int=30,after:Int=10,
                     second:Int=tone,split:Boolean=false):IntArray{
    val neutral=if(bg==dark)light else dark
    return IntArray(box.width*box.height){i->
      val x=(box.left+i%box.width)/scale-60
      val y=((box.top+i/box.width)/scale-47).mod(100)
      when{
        y !in 0 until 20->bg
        x in 0 until before || x in before+40 until before+40+after->neutral
        x !in before until before+40->bg
        split && x in before+10 until before+28->bg
        (x-before)%5>1 && y%9>0->bg
        x<before+20->tone
        else->second
      }
    }
  }
  private fun recognized(span:Span,text:String)=ScreenReading(span.width,span.height,
    listOf(ScreenLine(text,3,5,span.width-8,span.height-6)))
  private fun read(all:ScreenReading=full,scale:Int=1,
                   sample:(Label)->IntArray={raster(it,scale,dark,accent)},
                   recognize:(Span)->ScreenReading?={recognized(it,"河谷")})=
    ContactHighlight.read(all.width*scale,all.height*scale,viewport,all,sample,
      {s->s.codePointCount(0,s.length)*.5f},recognize)

  @Test fun sameStrokesAcrossScalesAndThemesKeepBothSidesAndEveryOtherLine(){
    for(scale in listOf(1,2,3))for(bg in listOf(dark,light))for(tone in listOf(accent,0xff3daa78.toInt())){
      var calls=0
      var sampled:IntArray?=null
      var patch:IntArray?=null
      val result=read(scale=scale,sample={raster(it,scale,bg,tone).also{p->sampled=p}}){span->
        calls++
        patch=span.pixels
        assertEquals(20*scale,span.inkHeight)
        assertTrue(span.pixels.all{it==tone || it==bg})
        assertTrue(span.pixels.any{it==tone})
        recognized(span,"河谷")
      }
      assertEquals(1,calls)
      assertEquals(full.copy(lines=listOf(title,name.copy(text="X₆ 河谷✓"),badge.copy(text="联系人"),
        group,member)),result)
      assertTrue(sampled!!.all{it==0})
      assertTrue(patch!!.all{it==0})
    }
  }

  @Test fun noPrefixOrSuffixIsInventedAndExistingTextIsNotDuplicated(){
    fun run(raw:String,before:Int,after:Int):String{
      val source=full.copy(lines=listOf(name.copy(text=raw),badge))
      return read(source,sample={raster(it,1,dark,accent,before,after)}).lines.first().text
    }
    assertEquals("R₈,河谷",run("R₈,B)||",30,0))
    assertEquals("河谷✨",run("I)O✨",0,10))
    assertEquals("舟河谷✨",run("舟河谷✨",10,10))
    assertEquals("🍃河谷✨",run("🍃V)✨",10,10))
    assertEquals("R",run("R",30,0))
  }

  @Test fun aFlushHighlightedRunCanAnchorOnTheOtherEdgeWhenPunctuationLostWidth(){
    fun amend(before:String,after:String):String{
      val source=full.copy(lines=listOf(name.copy(text=before),badge))
      val out=ContactHighlight.read(360,400,viewport,source,{raster(it,1,dark,accent,40,0)},
        {s->s.sumOf{ch->when(ch){'A','B'->65;','->20;else->100}}/100f}){recognized(it,after)}
      return out.lines.first().text
    }
    assertEquals("AB,河谷",amend("AB,何谷","河谷"))
    assertEquals("AB,何谷",amend("AB,何谷","山川"))
    assertEquals("AB,何谷",amend("AB,何谷","流星山川"))
  }

  @Test fun privateIncompleteUnboundOrNegativeRowsAreNotSampled(){
    val images=listOf(full.copy(complete=false),full.copy(lines=full.lines+member.copy(text="验证码")),
      full.copy(lines=listOf(title.copy(text="群聊"),name,badge)),
      full.copy(lines=listOf(title.copy(text="聊天记录"),name,badge)),
      full.copy(lines=listOf(name,badge.copy(text="我的好友"))),
      full.copy(lines=listOf(name,badge.copy(text="群聊"))),
      full.copy(lines=listOf(name,badge.copy(top=223,bottom=248))),
      full.copy(lines=listOf(name.copy(text="添加好友"),badge)),full.copy(lines=listOf(name)),
      full.copy(lines=listOf(name,badge,member.copy(top=152,bottom=174))))
    for(all in images){
      val result=read(all,sample={throw AssertionError("unexpected crop")}){throw AssertionError("unexpected OCR")}
      assertEquals(all.lines.map{it.text}.filterNot{ContactArea.tag(it)},
        result.lines.map{it.text}.filterNot{ContactArea.tag(it)})
    }
  }

  @Test fun noSecondReadingForNeutralTextMultipleColoursOrDisjointAccents(){
    var calls=0
    for(style in 0..3){
      val result=read(sample={box->when(style){
        0->raster(box,1,dark,light)
        1->raster(box,1,dark,accent,second=0xff2070de.toInt())
        2->raster(box,1,dark,accent,split=true)
        else->IntArray(box.width*box.height){accent}
      }}){calls++;recognized(it,"河谷")}
      assertEquals(name,result.lines[1])
      assertEquals("联系人",result.lines[2].text)
    }
    assertEquals(0,calls)
  }

  @Test fun aDangerousOrIncompleteCropStopsTheReadAndDoesNotEraseEvidence(){
    for(word in listOf("群聊","相关聊天记录","包含：河谷","验证码","添加好友","河谷")){
      val result=read{recognized(it,word).copy(complete=word!="河谷")}
      assertFalse(word,result.complete)
      assertEquals(full.lines,result.lines)
    }
    assertEquals(name,read{null}.lines[1])
    assertEquals(name,read{recognized(it,"河谷").copy(lines=listOf(name,badge))}.lines[1])
    assertEquals(name,read{recognized(it,"河谷").copy(lines=listOf(name.copy(left=-1)))}.lines[1])
    assertEquals(name,read{recognized(it,"河谷").copy(lines=listOf(ScreenLine("河",4,11,22,29)))}.lines[1])
  }

  @Test fun onlyTwoBoundedReadsAndNoTextSubstitutionFromAnotherRow(){
    val rows=(0..2).flatMap{i->listOf(name.copy(top=name.top+i*100,bottom=name.bottom+i*100),
      badge.copy(top=badge.top+i*100,bottom=badge.bottom+i*100))}
    var calls=0
    val output=read(full.copy(lines=rows)){calls++;recognized(it,if(calls==1)"河谷" else "丘陵")}
    assertEquals(2,calls)
    assertEquals(listOf("X₆ 河谷✓","X₆ 丘陵✓",name.text),output.lines.filterIndexed{i,_->i%2==0}.map{it.text})
  }
}
