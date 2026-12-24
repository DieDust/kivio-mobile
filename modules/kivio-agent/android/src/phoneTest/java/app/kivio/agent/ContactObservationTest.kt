package app.kivio.agent

import app.kivio.agent.ContactSection.Entry
import app.kivio.agent.ContactSection.Label
import org.junit.Assert.*
import org.junit.Test

/** One synthetic observation. No real account, platform nodes or action dispatch. */
class ContactObservationTest {
  private val viewport=Label("",0,60,360,780)
  private fun loose(value:String,y:Int,left:Int=12,right:Int=135,heading:Boolean=false):Entry<Int>{
    val text=Label(value,left,y,right,y+24,heading=heading)
    return Entry(null,text,listOf(text))
  }
  private fun row(id:Int,y:Int,vararg words:Label,caption:String="")=
    Entry(id,Label(caption,0,y,360,y+60),words.toList())
  private fun named(id:Int,y:Int)=row(id,y,Label("清禾",45,y+7,162,y+36))
  private fun scan(vararg items:Entry<Int>)=ContactSection.scan(items.toList(),viewport)

  @Test fun untypedAndCompletelyBlankRowsAreObservableButNotContacts(){
    val narrow=row(4,278).copy(box=Label("",8,278,72,338))
    val read=scan(named(1,93),row(2,154),row(3,753),narrow)
    assertTrue(read.contacts.isEmpty())
    assertTrue(read.unreadable.isEmpty())
    assertFalse(read.hasUnreadableContacts)
    assertEquals(listOf(1,2),read.rows.map{it.target})
    assertEquals(listOf("清禾",null),read.rows.map{it.name})
    assertTrue(read.rows.all{it.section==null && !it.excluded})
    assertEquals(2,read.diagnostics.unclassified)
  }

  @Test fun countAndMoreChildrenDoNotHideAParentHeading(){
    val header=row(10,63,Label("（2）",150,75,210,102),Label("查看更多联系人",230,75,352,102),caption="联系人")
    val other=row(20,268,Label("（1）",150,277,188,310),caption="群聊")
    val read=scan(named(4,420),named(3,330),other,named(2,194),named(1,128),header,loose("聊天记录",393))
    assertEquals(listOf(1,2),read.contacts.map{it.target})
    assertEquals(listOf(true,false,false),read.boundaries.map{it.friend})
    assertEquals(listOf(3,4),read.rows.filter{it.excluded}.map{it.target})
    assertTrue(read.rows.filter{it.excluded}.all{it.name==null})
    assertEquals(2,read.diagnostics.excluded)
  }

  @Test fun countedHeadingsCanBeMadeOfSeparateNodes(){
    val header=row(10,63,Label("QQ 联系人",5,72,126,105),Label("（1）",130,72,180,105),
      Label("查看全部",239,72,344,105))
    val read=scan(header,named(1,130),loose("群",206,8,25),loose("聊",206,25,42),
      named(2,246),loose("聊天记",316,7,90),loose("录",316,90,106),named(3,353))
    assertEquals(listOf(1),read.contacts.map{it.target})
    assertEquals(listOf(true,false,false),read.boundaries.map{it.friend})
  }

  @Test fun splitUnattachedHeadingsCanOnlyRestoreSectionEvidence(){
    val read=scan(loose("联",68,10,30),loose("系",68,31,51),loose("人",68,51,71),
      loose("清禾",103,40,95),row(1,100),loose("群聊",174),loose("清禾",210,40,95))
    assertTrue(read.contacts.isEmpty())
    assertEquals(setOf(1),read.unreadable)
    assertTrue(read.hasUnreadableContacts)
    assertEquals(1,read.diagnostics.unbound)
    assertEquals(1,read.diagnostics.unreadable)
    assertNull(read.rows.single().name)
    assertTrue(scan(loose("好友",69),loose("清禾",104)).hasUnreadableContacts)
    assertFalse(scan(loose("群聊",69),loose("清禾",104)).hasUnreadableContacts)
  }

  @Test fun joinedHighlightedNameMustAgreeWithOverlaidWholeText(){
    val one=Label("清",46,111,75,138)
    val two=Label("禾",74,111,103,138)
    val complete=Label("清禾",44,109,108,141)
    val note=Label("来自分组：同学",48,144,230,168)
    val read=scan(loose("好友",68),row(1,109,two,one,complete,note))
    assertEquals("清禾",read.contacts.single().name)
    assertEquals("来自分组：同学",read.contacts.single().detail)
    val unsafe=scan(loose("好友",68),row(1,109,two,one,complete.copy(text="青禾"),note))
    assertTrue(unsafe.contacts.isEmpty())
    assertEquals(setOf(1),unsafe.unreadable)
  }

  @Test fun mixedTabsAndUnknownSectionsCannotAuthorizeTheFollowingList(){
    val read=scan(loose("群聊",68,150,220),loose("联系人",69,8,94),named(1,111),
      loose("联系人（2）",186),named(2,225),loose("更多类别",302,heading=true),named(3,340))
    assertEquals(listOf(2),read.contacts.map{it.target})
    assertEquals(listOf(1,3),read.rows.filter{it.excluded}.map{it.target})
    assertEquals(listOf(false,false,true,false),read.boundaries.map{it.friend})
  }

  @Test fun exactTitleAndTypeBadgeCannotOverrideExplicitHistoryOrGroupEvidence(){
    val read=scan(loose("联系人",68),
      row(1,100,Label("清禾",40,110,160,135,description="群聊：清禾")),
      row(2,164,Label("清禾",40,175,160,200),Label("联系人",185,175,300,200),caption="聊天记录：清禾"),
      row(3,228,Label("清禾",40,235,160,262),Label("发送",185,235,300,262)),
      loose("群聊（3） 查看更多群聊",310),named(4,340),
      loose("消息记录",413),named(5,452))
    assertTrue(read.contacts.isEmpty())
    assertTrue(read.rows.all{it.excluded && it.name==null})
    assertEquals(listOf(1,2,3,4,5),read.rows.map{it.target})
    assertFalse(read.hasUnreadableContacts)
  }

  @Test fun aStandaloneClickableNameCannotOpenAnUntypedList(){
    val title=row(1,65,Label("好友",42,72,110,108))
    assertTrue(scan(title,named(2,135)).contacts.isEmpty())
    assertTrue(scan(loose("群聊",65),loose("好友",101),named(2,135)).contacts.isEmpty())
    assertTrue(scan(loose("联系人 查看更多群聊",65),named(2,135)).contacts.isEmpty())
    assertTrue(scan(loose("联系人",65),row(3,109,Label("清禾",45,113,206,148,
      description="清禾，聊天记录"))).contacts.isEmpty())
  }

  @Test fun aSharedOwnerCannotSilentlyDropAdditionalNames(){
    val shared=row(1,110,Label("清禾",45,110,175,130),Label("摄影组",45,130,175,150),
      Label("青禾",45,150,175,170))
    val observed=scan(loose("联系人",66),shared)
    assertTrue(observed.contacts.isEmpty())
    assertEquals(setOf(1),observed.unreadable)
    assertNull(observed.rows.single().name)
    val expected="清禾" to "来自分组：摄影组 · 备注：老同学"
    assertEquals(expected,ContactSection.row(listOf(Label("清禾",45,110,175,130),
      Label("来自分组：摄影组",45,130,235,150),Label("备注：老同学",45,150,200,170))))
    assertEquals(expected,ContactSection.row(listOf(Label("清禾\n来自分组：摄影组\n备注：老同学",0,110,340,170))))
  }
}
