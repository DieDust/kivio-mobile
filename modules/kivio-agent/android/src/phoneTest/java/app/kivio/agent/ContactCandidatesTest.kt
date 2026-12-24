package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import app.kivio.agent.LookupRun.Action
import org.junit.Assert.*
import org.junit.Test

class ContactCandidatesTest {
  private val app=TargetApp("example.local","本地通讯录")
  private fun roman(text:String)=text.map{when(it){
    '青','清'->"qing"
    '禾','和'->"he"
    else->it.lowercase()
  }}.joinToString("")
  private fun Page.results(run:ContactTransfer):Command{
    assertEquals(Command(Job.QUERY,text=run.requestedName),run.next(copy(searchText="",contacts=emptyList())))
    repeat(9){val action=run.next(this);if(action.job!=Job.WAIT)return action}
    error("No result")
  }
  private fun person(id:Int,title:String,detail:String="",section:String="people")=
    Control(id,title,"TextView","",false,"0 0 120 44","tap",title=title,detail=detail,
      section=section,inCollection=true)
  private fun page(vararg people:Control)=ObservedPage(app.packageId,8,people.toList(),emptyList())
  private fun locate(name:String)=LookupRun(app,LookupTarget("contact",name,true),::roman)
  private fun LookupRun.settle(page:ObservedPage):Action{
    repeat(14){val action=next(page);if(action!=Action.Wait)return action}
    error("No result")
  }

  @Test fun otherPlausibleRowsAlwaysPreventADirectSend(){
    for((word,alias) in listOf("314" to "Studio 314","岑" to "阿岑","A" to "A · 编辑",
      "Mo 7" to "Ｍｏ ７","O'Neil" to "O’Neil","Éva" to "E\u0301va · 西区")){
      val run=ContactTransfer(MessageRequest(word,"周六见",channel=MessageChannel.QQ),::roman)
      val other=Contact(alias,"工作")
      val exact=Contact(word,"朋友")
      val results=Page(8,searchText=word,contacts=listOf(other,exact))
      assertEquals(word,Job.REVIEW,results.results(run).job)
      assertEquals(listOf(exact,other),run.candidates)
      assertFalse(run.sent)
      assertTrue(run.select(1))
      assertEquals(Command(Job.CONTACT,0),run.next(results))
    }
  }

  @Test fun cosmeticVariantsMustBePickedAndNumbersMustRemainWhole(){
    for((word,expected,rejected) in listOf(Triple("104","部门 １０４","部门 1048"),
      Triple("A7","A７","A71"),Triple("A","A · 团队","Aaron"))){
      val run=ContactTransfer(MessageRequest(word,"请看附件",channel=MessageChannel.QQ),::roman)
      val result=Page(8,searchText=word,contacts=listOf(Contact(rejected),Contact(expected)))
      assertEquals(Job.REVIEW,result.results(run).job)
      assertEquals(listOf(Contact(expected)),run.candidates)
      assertFalse(run.sent)
    }
    assertEquals(NameEvidence.Match.NONE,NameEvidence("314",::roman,true).match("Studio 314"))
  }

  @Test fun aLocateOnlyRequestNeverFallsIntoReadingAnAlreadyOpenConversation(){
    val run=locate("Nora")
    val current=page().copy(headings=setOf("Nora"),hasEditor=true,hasDraft=true,text=listOf("private text"))
    assertEquals(Action.Located("本地通讯录 · Nora"),run.settle(current))
    assertFalse(run.verified)
    assertFalse(run.valid(current))
    assertNull(run.approvedIdentity)
  }

  @Test fun findingInRecentChatsDoesNotExposeTheMessagePreview(){
    val run=locate("Jade")
    val recent=page(person(3,"Jade","private text",""))
    assertEquals(Action.Located("本地通讯录 · Jade"),run.settle(recent))
    assertFalse(run.verified)
  }

  @Test fun locateUsesFriendlyNamesAndNeverOpensTheChosenRow(){
    val run=locate("青禾")
    val list=page(person(1,"乐团·清和","鼓手"),person(2,"青禾","同事"),person(3,"店长青禾","花店"),
      person(4,"青禾","群聊"),person(5,"其他","青禾"))
    assertEquals(Action.Ask,run.settle(list))
    assertEquals(listOf("青禾","店长青禾","乐团·清和"),run.choices.map{it.name})
    assertTrue(run.select(2,null))
    assertEquals(Action.Located("本地通讯录 · 乐团·清和 · 鼓手"),run.next(list))
    assertFalse(run.verified)
  }

  @Test fun whenSomeRowsAreDuplicatesKeepSixOtherRealChoicesAndRejectStaleSelections(){
    val run=locate("309")
    val rows=(1..8).map{person(it,"309","组$it")}+person(9,"309","组1")
    val list=page(*rows.toTypedArray())
    assertEquals(Action.Ask,run.settle(list))
    assertEquals((2..7).map{"组$it"},run.choices.map{it.detail})
    assertTrue(run.select(4,null))
    assertTrue(run.next(list.copy(nodes=rows.reversed())) is Action.Stop)
  }

  @Test fun countedGroupSectionsCannotBeMistakenForTheFriendList(){
    for(label in listOf("群聊（4）","聊天记录 (2)","Group Chats 7"))assertEquals("other",LookupRun.section(label))
    for(label in listOf("好友（3）","Contacts (7)"))assertEquals("people",LookupRun.section(label))
    val group=page().copy(hasEditor=true,headings=setOf("Nora","Group Chats 7"))
    assertTrue(locate("Nora").settle(group) is Action.Stop)
  }
}
