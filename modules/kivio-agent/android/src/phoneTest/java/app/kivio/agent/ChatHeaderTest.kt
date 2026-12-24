package app.kivio.agent

import app.kivio.agent.ChatHeader.Line
import org.junit.Assert.*
import org.junit.Test

class ChatHeaderTest {
  private fun bar(vararg lines:Line)=ChatHeader.read(lines.toList(),1200,32..105)
  @Test fun nameAndPresenceOnOneOrTwoNodes(){
    val name=Line("周芹",36,70)
    assertEquals("周芹",bar(name,Line("手机在线",70,100)))
    assertEquals("周芹",bar(name.copy(textView=false)))
    assertEquals("周芹",bar(name.copy(text="周芹\n在线",textView=false)))
    assertEquals("Avery",bar(Line("Avery\nTyping…",39,96,false,false)))
    assertEquals("周芹",bar(name.copy(heading=true),name))
    assertNull(bar(Line("周芹\n陈静",37,98,false,false)))
    assertNull(bar(Line("在线",70,94)))
    assertNull(bar(Line("在线",40,66),Line("周芹",70,98)))
  }
  @Test fun onlyOneUnambiguousPersonInsideToolbar(){
    val heading=Line("柠檬",35,69,true)
    val other=Line("蓝莓",70,96,true)
    val history=Line("蓝莓",111,142,true)
    assertEquals("柠檬",bar(heading,history))
    assertNull(bar(history))
    assertNull(bar(heading,other))
    assertNull(bar(heading,other.copy(text="柠檬")))
    assertNull(bar(heading,other.copy(text="群聊 (12)",heading=false)))
    assertNull(bar(heading.copy(text="柠檬\n群成员")))
    assertNull(bar(heading.copy(text="柠檬（25）")))
    assertNull(ChatHeader.read(listOf(heading.copy(textView=false,heading=false)),1200,null))
  }
  @Test fun explicitProfileNeedsOneHeadingAboveTheChatAction(){
    val profile=Line("个人资料",35,100)
    val name=Line("柏安",320,400,true)
    fun read(vararg lines:Line)=ChatHeader.read(listOf(profile,*lines),1200,32..105,610)
    assertEquals("柏安",read(name,Line("模型组",415,445)))
    assertNull(read(name.copy(heading=false)))
    assertNull(read(name,name.copy(text="赵杰")))
    assertNull(read(name.copy(top=680,bottom=740)))
  }
}
