package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import app.kivio.agent.ChatHeader.Line
import app.kivio.agent.ContactSection.Label
import org.junit.Assert.*
import org.junit.Test

class ContactVisibilityTest {
  private val draft=MessageRequest("青禾","下班见",channel=MessageChannel.QQ)
  private val result=Page(4,searchText="青禾",field=Source("search"))
  private val match=result.copy(contacts=listOf(Contact("青禾","社团",40,Source("person"))))
  private fun started(hint:SearchHint=SearchHint.UNKNOWN)=ContactTransfer(draft){word->when(word){
    "青禾"->"qinghe"
    "青"->"qing"
    "禾"->"he"
    else->word
  }}.also{assertEquals(Job.QUERY,it.next(result.copy(searchText="",searchHint=hint)).job)}
  private fun ContactTransfer.settle(page:Page):Command {
    repeat(24){val command=next(page);if(command.job!=Job.WAIT)return command}
    error("did not settle")
  }

  @Test fun aDelayedFirstResultBeatsAStableEmptyPlaceholder(){
    val run=started()
    repeat(7){assertEquals(Job.WAIT,run.next(result).job)}
    assertEquals(Job.CONTACT,run.settle(match).job)
    assertEquals("find_contact",run.searchEvent)
  }
  @Test fun aFlickerNeverBecomesAnAliasQueryOrAStaleTap(){
    val run=started()
    assertEquals(Job.WAIT,run.next(match).job)
    assertEquals(Job.REVIEW,run.settle(result).job)
    assertEquals(ContactRefresh.CHANGED,run.refresh)
    assertTrue(run.candidates.isEmpty())
    assertFalse(run.select(0))
    assertTrue(run.retryResults())
    assertFalse(run.retryResults())
    assertEquals(Job.REVIEW,run.settle(match).job)
    assertEquals(listOf("青禾"),run.searchHistory.toList())
    assertNull(run.refresh)
    assertEquals(match.contacts,run.candidates)
    assertFalse(run.sent)
  }
  @Test fun anEmptyListAllowsPhoneticQueriesButTheyAreLabelledSeparately(){
    val run=started()
    assertEquals("qinghe",run.settle(result).text)
    assertEquals("contact_pinyin",run.searchEvent)
    assertEquals("QH",run.settle(result.copy(searchText="qinghe")).text)
    assertEquals("contact_initials",run.searchEvent)
  }
  @Test fun searchBoxSupportIsScopedToThatFieldAndDoesNotReplaceIdentity(){
    assertEquals(SearchHint.INITIALS,SearchHint.of("按拼音首字母搜索"))
    assertEquals(SearchHint.INITIALS,SearchHint.of("Search by initials"))
    assertEquals(SearchHint.BOTH,SearchHint.of("全拼或首字母"))
    assertEquals(SearchHint.FULL,SearchHint.of("通过姓名、拼音搜索"))
    assertEquals(SearchHint.NO_INITIALS,SearchHint.of("不支持首字母"))
    assertEquals(SearchHint.NO_PINYIN,SearchHint.of("No pinyin"))
    val run=started(SearchHint.INITIALS)
    assertEquals("QH",run.settle(result).text)
    assertEquals("contact_initials",run.searchEvent)
    assertEquals("qinghe",run.settle(result.copy(searchText="QH")).text)
    assertEquals(Job.REVIEW,run.settle(result.copy(searchText="qinghe")).job)
    assertEquals("青禾",run.requestedName)
    assertFalse(run.sent)
    val literal=started(SearchHint.of("仅支持中文搜索"))
    assertEquals(Job.REVIEW,literal.settle(result).job)
    assertEquals(1,literal.searchHistory.size)
    assertEquals(Job.CONTACT,started(SearchHint.INITIALS).settle(match).job)
  }
  @Test fun actionReceiptsSeparateOpeningSearchFromTypingAndReadingAnImage(){
    val trace=RunTrace()
    for(job in listOf(Job.SEARCH,Job.QUERY,Job.CONTACT))ContactDelivery.record(trace,job,draft)
    trace.add("chat_image",target=draft.app)
    ContactDelivery.record(trace,Job.WRITE,draft)
    val saved=trace.snapshot()
    assertEquals(listOf("navigate","find_contact","open_chat","chat_image","compose_text"),
      List(saved.length()){saved.getJSONObject(it).getString("kind")})
    assertEquals("done",saved.getJSONObject(0).getString("state"))
    assertEquals("done",saved.getJSONObject(2).getString("state"))
    assertEquals("failed",saved.getJSONObject(4).getString("state"))
  }
  @Test fun titleRunsStayInsideOneNavigationContainer(){
    fun read(vararg lines:Line)=ChatHeader.read(lines.toList(),1400,10..86)
    val prefix=Line("OR",20,65,left=100,right=142,parent=1)
    val mark=Line("₂ ",34,65,left=143,right=170,parent=1)
    val name=Line("小风",20,65,left=170,right=247,parent=1)
    val presence=Line("在线",30,58,left=265,right=310,parent=2)
    assertEquals("OR₂ 小风",read(presence,prefix,mark,name))
    assertNull(read(prefix,name))
    assertNull(read(prefix,mark,name.copy(parent=2)))
    assertNull(read(prefix.copy(heading=true),mark,name.copy(heading=true)))
    assertNull(read(name,name.copy(left=255,right=332)))
  }
  @Test fun visualEvidenceCannotSelectARowOrBypassAnIdentityCheck(){
    val run=started()
    val person=match.contacts.single().copy(visual=true)
    val page=match.copy(contacts=listOf(person),unreadableContacts=true)
    assertEquals(Job.REVIEW,run.settle(page).job)
    assertTrue(run.select(0))
    assertEquals(Job.CONTACT,run.next(page).job)
    assertEquals(Job.STOP,run.next(Page(7,title="陈燕",editor="",imageTitle=true)).job)
    assertFalse(run.sent)
  }
  @Test fun changedEvidenceDuringComposeNeverTapsSend(){
    val run=started()
    assertEquals(Job.CONTACT,run.settle(match).job)
    val page=Page(6,title="青禾",editor="",imageTitle=true)
    assertEquals(Job.WRITE,run.settle(page).job)
    assertEquals(Job.STOP,run.next(page.copy(editor=draft.content,imageTitle=false,send=true)).job)
    assertFalse(run.sent)
  }
  @Test fun imageLabelNeedsOneNameNoGroupAndOnlyKnownPresence(){
    val name=Label("周南",100,4,170,40)
    val status=Label("在线",120,50,166,78)
    fun header(vararg lines:Label)=ContactImage.parse(lines.toList(),90,false)?.name
    assertEquals(name.text,header(name,status))
    assertNull(header(name,status.copy(text="阿乔")))
    assertNull(header(name,status.copy(text="群聊 (8)")))
    assertNull(header(name.copy(top=-2)))
    assertNull(header(name.copy(text="消息记录")))
    val row=ContactImage.parse(listOf(name,status.copy(text="花艺组")),90,true)
    assertEquals("周南",row?.name)
    assertEquals("花艺组",row?.detail)
  }
}
