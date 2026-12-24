package app.kivio.agent

import app.kivio.agent.ContactSection.Entry
import app.kivio.agent.ContactSection.Label
import org.junit.Assert.*
import org.junit.Test

class ContactFirstSearchTest {
  private fun header(text:String,y:Int):Entry<Int>{
    val title=Label(text,12,y,256,y+34,true)
    return Entry(null,title,listOf(title))
  }
  private fun read(vararg entries:Entry<Int>)=ContactSection.scan(listOf(header("联系人",0))+entries)
  private fun box(y:Int,text:String="")=Label(text,0,y,340,y+64)

  @Test fun firstLiteralQueryFindsTheWholeNameAcrossGapsAndLowerSubscripts(){
    for(scale in listOf(1,2,3,4)){
      fun piece(text:String,x:Int,top:Int,end:Int,bottom:Int)=
        Label(text,x*scale,top*scale,end*scale,bottom*scale)
      val row=Entry(7,piece("",0,40,340,104),listOf(
        piece("10:28",265,41,329,101),piece("萌",119,45,138,76),piece("之",98,45,117,76),
        piece("CO",52,45,81,76),piece("₂ ",82,52,96,76),
        piece("来自分组: ",52,76,124,99),piece("我的好友",126,76,218,99)))
      val result=read(row)
      assertTrue(result.unreadable.isEmpty())
      val friend=result.contacts.single()
      assertEquals("CO₂ 之萌",friend.name)
      assertEquals("来自分组: 我的好友",friend.detail)
      val evidence=NameEvidence("之萌",{it})
      assertEquals(NameEvidence.Match.FORM,evidence.contactRank(friend.name,evidence.heard))
    }
    assertEquals("Cy₇阿溪" to "",ContactSection.row(listOf(
      Label("Cy",4,0,31,32),Label("₇",34,21,42,32),Label("阿溪",45,0,95,32))))
  }

  @Test fun rowHeadingAndAClockAreLocalButSectionTitlesAreStillBoundaries(){
    fun person(id:Int,y:Int)=Entry(id,box(y),listOf(Label("阿岚",44,y+4,201,y+31,heading=true),
      Label("登山队",44,y+33,201,y+57),Label("18:22",241,y,321,y+60)))
    val results=read(person(1,40),person(2,108),header("群聊 (2)",177),person(3,214),
      header("聊天记录",280),person(4,316))
    assertEquals(listOf(1,2),results.contacts.map{it.target})
    assertEquals(listOf("阿岚","阿岚"),results.contacts.map{it.name})
    assertTrue(results.unreadable.isEmpty())
    assertTrue(read(header("其他结果",39),person(5,78)).contacts.isEmpty())
  }

  @Test fun aWholeDescriptionAndItsOnlyReadableCaptionStayOnTheSameTarget(){
    val described=Entry(1,box(40,"林夏\n摄影组"),listOf(Label("摄影组",34,74,304,100)))
    val drawn=Entry(2,box(110,"林夏\n写作班"),listOf(Label("12:34",265,111,324,166)))
    val qualified=Entry(3,box(180,"Lin, Xia，来自分组：合唱队"),emptyList())
    val name=box(250,"Ravi").copy(description="Ravi\nBook club")
    val both=Entry(4,name,listOf(name))
    val badge=Entry(5,box(320,"罗星\n我的好友"),listOf(Label("我的好友",34,354,304,382)))
    val results=read(described,drawn,qualified,both,badge)
    assertEquals(listOf("林夏" to "摄影组","林夏" to "写作班","Lin, Xia" to "来自分组：合唱队",
      "Ravi" to "Book club","罗星" to "我的好友"),results.contacts.map{it.name to it.detail})
    assertTrue(results.unreadable.isEmpty())
  }

  @Test fun missingOrContradictoryNamesStayUnreadableEvenWhenAWordMatches(){
    val onlyRemark=Entry(2,box(40),listOf(Label("李月",34,74,290,98)))
    val conflict=Entry(3,box(112,"李月\n飞行组"),listOf(Label("李越",34,116,270,144),Label("飞行组",34,145,270,169)))
    val clipped=Entry(4,box(179),listOf(Label("李月…",34,180,290,212)))
    val ambiguous=Entry(5,box(246),listOf(Label("李月",34,247,208,271,heading=true),
      Label("李越",34,276,208,300,heading=true)))
    val lost=Entry(6,box(316),listOf(Label("来自分组: 李月",34,323,302,351)))
    val history=Entry(7,box(430),emptyList())
    val results=read(onlyRemark,conflict,clipped,ambiguous,lost,header("群聊",390),history)
    assertTrue(results.contacts.isEmpty())
    assertEquals(setOf(2,3,4,5,6),results.unreadable)
  }
}
