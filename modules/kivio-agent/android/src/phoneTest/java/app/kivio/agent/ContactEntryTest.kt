package app.kivio.agent

import app.kivio.agent.ContactEntry.Item
import org.junit.Assert.*
import org.junit.Test

/** Synthetic trees use display-relative bounds. No app or account is needed. */
class ContactEntryTest {
  private val bar=Item(0,48,360,94,clickable=true,role="FrameLayout")
  private val icon=Item(165,56,195,86,0,description="搜索好友/群聊/聊天记录",role="ImageView")
  private val messages=Item(0,744,120,800,clickable=true,selected=true)
  private val contacts=Item(120,744,240,800,clickable=true)
  private val tabs=listOf(messages.copy(text="消息（99+）"),contacts.copy(description="联系人，标签，2/4"))
  private fun tree(vararg items:Item)=ContactEntry.find(items.toList(),360,800)

  @Test fun scrollingHeaderAndContactTabRemainIndependentlyAvailable(){
    val nodes=listOf(
      Item(0,48,360,744,role="ScrollView",forbidden=true,history=true),
      bar.copy(parent=0,history=true,row=0),
      icon.copy(parent=1,history=true),
      messages,messages.copy(parent=3,clickable=false,text="消息"),
      contacts,contacts.copy(parent=5,clickable=false,text="联系人")
    )
    val options=ContactEntry.find(nodes,360,800)
    assertEquals(ContactEntry.Match(1,listOf(1,2)),options.search)
    assertEquals(5,options.directory?.target)
    assertEquals(setOf(3,4,5,6),options.directory?.evidence?.toSet())
    assertEquals(1,ContactEntry.find(nodes.take(3),360,800).search?.target)
  }

  @Test fun usesIndependentDescriptionHintAndSemanticButtonId(){
    assertEquals(0,tree(bar,icon.copy(text="🔍")).search?.target)
    assertEquals(0,tree(bar.copy(hint="搜索好友、群聊和聊天记录")).search?.target)
    assertEquals(0,tree(bar,icon.copy(description="",key="iv_search")).search?.target)
    assertEquals(0,tree(bar.copy(text="搜索，按钮")).search?.target)
    assertEquals(0,tree(bar.copy(description="Search contacts, groups, messages")).search?.target)
    assertNull(tree(bar,icon.copy(description="",key="unknown")).search)
  }

  @Test fun tabPairRequiresVisibleIndependentAlignedControls(){
    assertEquals(1,ContactEntry.find(tabs,360,800).directory?.target)
    val one=messages.copy(text="Chats",selected=false,row=0)
    val two=contacts.copy(text="Contacts",selected=true,row=0)
    assertEquals(0,tree(one,two).directory?.target)
    assertNull(tree(two).directory)
    assertNull(tree(one.copy(selected=true),two).directory)
    assertNull(tree(one,two.copy(left=100)).directory)
    assertNull(tree(one,two.copy(top=630,bottom=700)).directory)
    assertNull(tree(one,two.copy(enabled=false)).directory)
    assertNull(tree(one,two.copy(row=4)).directory)
    assertNull(tree(one,two,two.copy(left=240,right=360)).directory)
  }

  @Test fun rejectsAmbiguousSharedAndStateChangingControls(){
    val add=Item(225,49,354,93,0,text="添加好友")
    assertNull(tree(bar,icon.copy(description="搜索"),add).search)
    assertNull(tree(bar,icon,add.copy(clickable=true)).search)
    assertNull(tree(bar.copy(key="add_friend"),icon).search)
    assertNull(tree(bar.copy(forbidden=true),icon).search)
    assertNull(tree(bar.copy(enabled=false),icon).search)
    assertNull(tree(bar.copy(text="搜索"),bar.copy(text="搜索")).search)
    assertNull(tree(bar.copy(text="搜索",top=320,bottom=365)).search)
    assertNull(tree(bar.copy(text="搜索",parent=0)).search)
    assertNull(tree(bar.copy(text="搜索群聊",key="search")).search)
    assertNull(tree(bar.copy(text="搜索",description="发送")).search)
  }

  @Test fun ambiguousLaunchersDoNotHideAnIndependentDirectoryRoute(){
    val pages=ContactEntry.find(listOf(bar.copy(text="搜索"),bar.copy(text="Search"))+tabs,360,800)
    assertNull(pages.search)
    assertEquals(3,pages.directory?.target)
  }

  @Test fun rejectsChatRowsAndHistoryContent(){
    val row=bar.copy(history=true,row=0)
    val title=icon.copy(text="搜索",description="",role="TextView")
    val time=Item(288,50,340,72,0,text="19:31")
    assertNull(tree(row,title,time).search)
    assertNull(tree(row,title).search)
    assertNull(tree(row,title,icon.copy(description="",key="avatar")).search)
    assertNull(tree(row.copy(row=3),icon).search)
    assertNull(tree(row,icon.copy(description="搜索聊天记录")).search)
    assertNull(tree(bar.copy(key="message_item"),icon).search)
  }

  @Test fun scopedSearchDoesNotTurnOtherEditorsIntoContactSearch(){
    assertTrue(ContactEntry.field("","搜索好友/群聊/聊天记录",null,false))
    assertTrue(ContactEntry.field("",null,"Search contacts",false))
    assertTrue(ContactEntry.field("",null,null,true))
    assertTrue(ContactEntry.field("search_input","好友 / 群聊 / 聊天记录",null,true))
    for(value in listOf("搜索聊天记录","聊天记录","Search chat history","搜索群聊","添加好友","搜索网络")){
      assertFalse(value,ContactEntry.field("search",value,null,true))
    }
    assertFalse(ContactEntry.field("history_search","搜索",null,true))
    assertFalse(ContactEntry.field("","输入备注",null,true))
  }

  @Test fun pronunciationHintsOnlyQualifyARecognizedEditor(){
    assertTrue(ContactEntry.field("","Search by initials",null,true))
    assertTrue(ContactEntry.field("search_input","按拼音首字母搜索",null,false))
    assertTrue(ContactEntry.field("","搜索好友（支持拼音）",null,true))
    assertFalse(ContactEntry.field("","Search by initials",null,false))
    assertFalse(ContactEntry.field("search","搜索群聊（支持拼音）",null,true))
    assertFalse(ContactEntry.field("search","Search groups by initials",null,true))
  }

  @Test fun englishMessagesTabDoesNotOpenAConversation(){
    val nav=tree(messages.copy(text="Messages",description="Messages, selected, tab 1 of 4"),
      contacts.copy(text="Contacts",description="Contacts, not selected, tab 2 of 4"))
    assertEquals(1,nav.directory?.target)
    assertFalse(ContactEntry.profileAction("Messages",bottom=true,home=nav.directory!=null))
    assertFalse(ContactEntry.profileAction("Messages",bottom=true,home=false))
    assertTrue(ContactEntry.profileAction("Message",bottom=true,home=false))
    assertTrue(ContactEntry.profileAction("发消息",bottom=true,home=false))
  }
}
