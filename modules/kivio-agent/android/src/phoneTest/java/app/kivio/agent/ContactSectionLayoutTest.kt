package app.kivio.agent

import app.kivio.agent.ContactSection.Entry
import app.kivio.agent.ContactSection.Label
import org.junit.Assert.*
import org.junit.Test

class ContactSectionLayoutTest {
  private fun heading(text:String,y:Int):Entry<Int>{
    val label=Label(text,4,y,220,y+30)
    return Entry(null,label,listOf(label))
  }
  private fun more(text:String,y:Int)=Label(text,222,y,320,y+30).let{Entry(100+y,it,listOf(it))}
  private fun item(id:Int,y:Int,vararg parts:Label)=Entry(id,Label("",0,y,320,y+60),parts.toList())
  private fun text(id:Int,y:Int,value:String)=item(id,y,Label(value,42,y,260,y+50))

  @Test fun disclosureIsLocalToItsHeadingEvenOutOfTreeOrder(){
    for((people,action,group,history) in listOf(
      listOf("联系人 (2)","更多 >","群聊（3）","聊天记录"),
      listOf("Contacts","More","Group chats","Chat history"))){
      val rows=listOf(more(action,2),heading(people,0),text(1,32,"Alex Chen"),
        more(action,97),heading(group,99),text(2,130,"Alex Chen"),
        heading(history,201),text(3,244,"Alex Chen"))
      val results=ContactSection.scan(rows.reversed())
      assertEquals(listOf(1),results.contacts.map{it.target})
      assertTrue(results.unreadable.isEmpty())
    }
    assertEquals(true,ContactSection.boundary("好友（2） 更多 >"))
    assertEquals(false,ContactSection.boundary("群聊 更多 >"))
    val closed=ContactSection.scan(listOf(heading("好友",0),text(1,33,"Asha"),
      more("更多",108),text(2,142,"Asha")))
    assertEquals(listOf(1),closed.contacts.map{it.target})
  }

  @Test fun horizontalRunsKeepExactSpacesAndNeverAppendTheClock(){
    val prefix=Label("CO₂ ",50,36,94,65)
    val suffix=Label("之萌",94,36,138,65)
    val clock=Label("10:28",261,35,310,75)
    val category=Label("来自分组: ",50,66,138,88)
    val remark=Label("我的好友",138,66,244,88)
    val avatar=Label("头像",4,37,43,83,icon=true)
    val split=item(7,32,remark,clock,suffix,prefix,avatar,category)
    val found=ContactSection.scan(listOf(heading("联系人",0),more("更多",0),split)).contacts.single()
    assertEquals("CO₂ 之萌",found.name)
    assertEquals("来自分组: 我的好友",found.detail)
    assertEquals("李沐风" to "",ContactSection.row(listOf(
      Label("沐",28,0,49,24),Label("风",49,0,72,24),Label("李",0,0,28,24))))
    assertEquals("A007" to "",ContactSection.row(listOf(
      Label("A",0,0,18,24),Label("00",18,0,44,24),Label("7",44,0,58,24))))
  }

  @Test fun descriptionOnlyRowsKeepDuplicateNamesAndSeparateGroups(){
    val result=ContactSection.scan(listOf(heading("联系人",0),
      text(31,33,"林夏\n摄影组"),text(32,100,"林夏\n摄影组"),text(33,172,"林夏\n乐团"),
      text(34,248,"林夏\n群聊"),heading("聊天记录",313),text(35,349,"林夏\n历史")))
    assertEquals(listOf(31,32,33),result.contacts.map{it.target})
    assertEquals(listOf("摄影组","摄影组","乐团"),result.contacts.map{it.detail})
    assertEquals(listOf(33),NameEvidence.distinguishable(result.contacts){it.name to it.detail}.map{it.target})
  }

  @Test fun typographicDigitsOnlySuggestTheCompleteNumber(){
    val evidence=NameEvidence("Lab 27",{it.lowercase()})
    assertEquals(NameEvidence.Match.FORM,evidence.contactRank("Lab ₂₇","Lab 27"))
    assertEquals(NameEvidence.Match.NONE,evidence.contactRank("Lab ₂₇₀","Lab 27"))
    assertEquals(NameEvidence.Match.NONE,evidence.match("Lab ₂₇"))
  }

  @Test fun emptyUnlabelledAndConflictingEntriesCannotAuthorizeAnExactMatch(){
    val empty=ContactSection.scan(listOf(heading("好友",0),heading("群聊",42),text(1,75,"林夏")))
    assertTrue(empty.contacts.isEmpty())
    assertTrue(empty.unreadable.isEmpty())
    val result=ContactSection.scan(listOf(heading("好友",0),item(2,36),
      item(3,98,Label("赵",8,104,92,127),Label("赵言",9,104,90,127)),
      text(4,162,"林\u202E夏\n同事"),text(5,226,"林夏"),
      heading("群聊",298),item(6,330),text(7,396,"林夏")))
    assertEquals(setOf(2,3,4),result.unreadable)
    assertEquals(listOf(5),result.contacts.map{it.target})
    assertTrue(ContactSection.scan(listOf(text(8,0,"林夏"))).contacts.isEmpty())
  }

  @Test fun aTypeBadgeDoesNotLeakToOtherRowsOrOverrideGroupEvidence(){
    fun row(id:Int,y:Int,badge:String)=item(id,y,Label("马吉",22,y,85,y+24),
      Label(badge,144,y,280,y+24))
    val result=ContactSection.scan(listOf(row(1,0,"联系人"),text(2,65,"马吉"),row(3,128,"群聊"),
      heading("群聊",202),row(4,244,"联系人"),text(5,310,"好友"),text(6,375,"马吉")))
    assertEquals(listOf(1),result.contacts.map{it.target})
    val conflict=item(8,35,Label("马吉",20,40,155,67,excluded=true))
    assertTrue(ContactSection.scan(listOf(heading("联系人",0),conflict)).contacts.isEmpty())
  }
}
