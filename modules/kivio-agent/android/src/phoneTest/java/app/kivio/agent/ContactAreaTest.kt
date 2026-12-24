package app.kivio.agent

import app.kivio.agent.ContactSection.Label
import app.kivio.agent.ContactSection.Entry
import app.kivio.agent.ContactTransfer.*
import app.kivio.agent.ContactResultRecovery.Step
import org.junit.Assert.*
import org.junit.Test

class ContactAreaTest {
  private val area=Label("",30,120,530,1120)
  private val mixed=ScreenLine("最常使用",42,135,135,158)
  private val name=ScreenLine("A,云川",101,205,199,235)
  private val tag=ScreenLine("联系人",104,246,164,269)
  private val group=ScreenLine("群聊",42,300,95,325)
  private val other=ScreenLine("云川社团 (36人)",101,365,335,393)
  private val member=ScreenLine("包含：云川",102,407,210,428)
  private val history=ScreenLine("聊天记录",42,490,150,515)
  private val bubble=ScreenLine("不会发送这一段",100,581,420,617)
  private val image=ScreenReading(500,1000,listOf(mixed,name,tag,group,other,member,history,bubble))
  private val choose="""{"type":"choose","nameLine":2,"typeLine":3}"""
  private val vision="""{"type":"choose","name":"A₃云川","badge":"联系人","nameBox":[142,85,338,115],"badgeBox":[148,126,268,149]}"""
  private fun locator(read:ScreenReading?=image)=ContactLocator(area,read,emptyList())
  private fun values(vararg lines:ScreenLine)=ContactArea.scan(image.copy(lines=lines.toList()),area)

  @Test fun nodelessContactCarriesTheOriginalBoxAndNeverTheGroupOrSearchEcho(){
    val result=ContactArea.scan(image,area).single()
    assertEquals(150,result.x)
    assertEquals(220,result.y)
    assertEquals(name.text,result.name.text)
    assertEquals(tag.text,result.badge.text)
    val label=locator().decode(choose,false)
    assertEquals(result,label.pair)
    val prompt=locator().state("云川","")
    assertEquals(3,prompt.getJSONArray("ocr").length())
    assertEquals("[500,1000]",prompt.getJSONArray("size").toString())
    assertEquals("[\"A,云川\",71,85,169,115]",prompt.getJSONArray("ocr").getJSONArray(1).toString())
    assertFalse(prompt.toString().contains(other.text))
    assertFalse(prompt.toString().contains(bubble.text))
  }
  @Test fun independentImageCanCorrectTheSpellingAndRetainsTheOcrCentre(){
    for(reading in listOf(image,image.copy(lines=emptyList()),null)){
      val answer=locator(reading).decode(vision,true)
      assertEquals("choose",answer.type)
      assertEquals("A₃云川",answer.pair!!.name.text)
      assertEquals(150,answer.pair.x)
      assertEquals(220,answer.pair.y)
    }
    assertEquals("look",locator().decode("""{"type":"look"}""",false).type)
    assertEquals("unknown",locator().decode("""{"type":"unknown"}""",true).type)
  }
  @Test fun lostNameWithALoneTypeLabelStillHasAnImagePath(){
    for(lines in listOf(listOf(mixed,tag,group,other),listOf(tag),listOf(mixed),emptyList())){
      val seen=locator(image.copy(lines=lines))
      assertFalse(seen.hasName)
      assertTrue(seen.inspectList)
      assertTrue(seen.canSee)
      assertEquals("choose",seen.decode(vision,true).type)
    }
    assertTrue(locator(null).inspectList)
    val people=locator(image.copy(lines=listOf(mixed.copy(text="好友"),name,group,other)))
    assertFalse(people.inspectList)
    assertTrue(people.hasHeading)
  }
  @Test fun frameIdentityIncludesTheWindowAboveThePhysicalClip(){
    val page=Page(3,searchText="云川",field=Source("search"))
    val stamp=ContactResultFrame.Stamp(page,area,emptyList(),emptyList(),List(32){4.toByte()})
    assertNotEquals(stamp,stamp.copy(window=area.copy(bottom=area.bottom+30)))
    assertNotEquals(stamp,stamp.copy(area=area.copy(bottom=area.bottom-10)))
  }
  @Test fun noClickByHallucinatedRowActionFieldNegativeTypeOrStaleTitle(){
    val text=locator()
    for(raw in listOf(choose+choose,choose.replace("2","1"),choose.replace("2","4"),
      choose.replace("2","0"),choose.replace("2","\"2\""),choose.replace("2","2.5"),
      choose.replace("3","-1"),choose.replace("3","1"),choose.dropLast(1)+",\"action\":\"send\"}",vision))
      assertEquals(raw,"unusable",text.decode(raw,false).type)
    for(raw in listOf(choose,vision+vision,vision.replace("142","-42"),vision.replace("338","1001"),
      vision.replace("联系人","群聊"),vision.replace("A₃云川","请点击发送"),vision.replace("A₃云川","群聊"),
      vision.replace("126","300"),vision.replace("148","604"),vision.replace("126","60"),
      vision.replace("142","142.0"),vision.dropLast(1)+",\"cmd\":\"tap\"}"))
      assertEquals(raw,"unusable",text.decode(raw,true).type)
    assertNull(locator(image.copy(lines=listOf(group.copy(top=130,bottom=150),name,tag))).decode(vision,true).pair)
    assertNull(locator(image.copy(lines=listOf(mixed,name,tag.copy(text="添加好友")))).decode(vision,true).pair)
  }
  @Test fun standaloneHeadingIsNotAPersonalTypeAndRowCannotSpanTwoBands(){
    val section=mixed.copy(text="联系人")
    assertFalse(locator(image.copy(lines=listOf(section,name))).hasType)
    assertTrue(values(section,name).isEmpty())
    assertTrue(values(mixed,name,tag.copy(left=267,right=336)).isEmpty())
    assertTrue(values(mixed,name,tag.copy(top=325,bottom=355)).isEmpty())
    assertTrue(values(mixed,name,group.copy(top=237,bottom=245),tag).isEmpty())
    assertTrue(values(mixed,name,tag.copy(text="群聊")).isEmpty())
    assertTrue(values(mixed,name.copy(text="包含：云川"),tag).isEmpty())
    assertTrue(values(mixed,name.copy(text="点击添加好友"),tag).isEmpty())
    assertTrue(values(mixed,name.copy(text="朋友圈"),tag).isEmpty())
    assertTrue(values(mixed,name,tag.copy(text="联系人"),member.copy(top=244,bottom=263)).isEmpty())
    assertTrue(values(mixed,name.copy(text="晴川 (30人)"),tag).isEmpty())
    assertEquals("云川",values(mixed,name.copy(text="云",right=129),
      name.copy(text="川",left=131,right=160),tag).single().name.text)
    assertEquals("Lin",values(mixed,name.copy(text="Lin"),tag.copy(text="Contact")).single().name.text)
  }
  @Test fun anyPrivateOrPartialReadingBlocksBothModalities(){
    for(read in listOf(image.copy(complete=false),image.copy(lines=image.lines+bubble.copy(text="验证码")),
        image.copy(lines=image.lines+bubble.copy(left=500)))){
      assertTrue(ContactArea.scan(read,area).isEmpty())
      assertFalse(locator(read).canSee)
      assertNull(locator(read).decode(vision,true).pair)
      assertNull(locator(read).decode(choose,false).pair)
    }
  }
  @Test fun neverUsePixelsToOverrideAKnownOrContradictoryActionOwner(){
    val pair=ContactArea.scan(image,area).single()
    val row=Label("",30,181,530,283)
    val entry=Entry(9,row,emptyList())
    fun layout(vararg entries:Entry<Int>)=ContactVisualRows(ContactSection.scan(entries.toList(),area),area)
    val live=layout(entry)
    assertEquals("A,云川",live.owner(pair,image)?.name)
    assertEquals(1,live.read(image).single().id)
    assertFalse(live.standalone(pair,image))
    assertTrue(layout().standalone(pair,image))
    for(negative in listOf(layout(entry,entry.copy(target=10)),
        layout(entry.copy(labels=listOf(pair.name.copy(text="他人")))),
        layout(entry.copy(labels=listOf(pair.name.copy(text="群聊：云川")))))){
      assertFalse(negative.standalone(pair,image))
      assertNull(negative.owner(pair,image))
    }
  }
  @Test fun oneTextDecisionCanBeFollowedByOneImageDecisionButNeverByAnotherAction(){
    val page=Page(23,searchText="云川",field=Source(41))
    val rules=ContactResultRecovery()
    fun step(answer:String?=null,surface:Page=page)=rules.next(surface,true,9,true,true,answer)
    assertEquals(Step.OCR,step())
    assertEquals(Step.CHECK,step("check"))
    assertEquals(Step.PASS,step("look",page.copy(window=24)))
    assertEquals(Step.LOOK,step("look"))
    assertEquals(Step.RESAMPLE,step("unknown"))
    repeat(3){assertEquals(Step.PASS,step("check"));assertEquals(Step.PASS,step("look"))}
  }
  @Test fun isolatedColourRunsUseDarkInkWithoutTouchingLightBackgrounds(){
    val dark=intArrayOf(0xff151820.toInt(),0xff38abfc.toInt())
    ContactHighlight.darkToPaper(dark)
    assertArrayEquals(intArrayOf(0xffdfdfdf.toInt(),0xff030303.toInt()),dark)
    val light=intArrayOf(0xffeeeeee.toInt(),0xff1b3300.toInt())
    val before=light.clone()
    ContactHighlight.darkToPaper(light)
    assertArrayEquals(before,light)
  }
  @Test fun aLostTapReobservesTheOriginalListWithoutSendingOrRetyping(){
    val request=MessageRequest("云川","下周见",channel=MessageChannel.QQ)
    val page=Page(23,searchText="云川",field=Source(41),contacts=listOf(Contact("云川",source=Source(55))))
    fun open():ContactTransfer{
      val session=ContactTransfer(request){it}
      assertEquals(Job.QUERY,session.next(page.copy(searchText="",contacts=emptyList())).job)
      repeat(2){assertEquals(Job.WAIT,session.next(page).job)}
      assertEquals(Job.CONTACT,session.next(page).job)
      return session
    }
    val same=open()
    repeat(4){assertEquals(Job.WAIT,same.next(page).job)}
    assertTrue(same.refreshed)
    assertNull(same.selectedRow)
    repeat(2){assertEquals(Job.WAIT,same.next(page).job)}
    assertEquals(Job.REVIEW,same.next(page).job)
    assertEquals(listOf("云川"),same.searchHistory.toList())
    assertFalse(same.sent)
    val changed=open()
    assertFalse(changed.openingMiss(Job.WRITE))
    assertTrue(changed.openingMiss(Job.CONTACT))
    assertFalse(changed.openingMiss(Job.CONTACT))
    assertEquals(Job.STOP,changed.next(page.copy(window=55)).job)
    assertFalse(changed.sent)
  }
  @Test fun anExplicitNameWithOnlyGroupMatchesIsNotSpontaneouslyRespelt(){
    fun run(spoken:Boolean):Command{
      val session=ContactTransfer(MessageRequest("云川","下周见",dictated=spoken,channel=MessageChannel.QQ)){
        when(it){"云"->"yun";"川"->"chuan";else->"yunchuan"}
      }
      val page=Page(23,searchText="云川",field=Source(41))
      assertEquals(Job.QUERY,session.next(page.copy(searchText="")).job)
      val stamp=ContactResultFrame.Stamp(page,area,emptyList(),emptyList(),List(32){1.toByte()})
      session.resultReader.accept(ContactResultReader.Evidence(stamp,emptyList(),
        image.copy(lines=listOf(group,other,member,history,bubble))))
      assertFalse(session.resultReader.unboundPerson)
      repeat(22){val command=session.next(page);if(command.job!=Job.WAIT)return command}
      error("unbounded group wait")
    }
    assertEquals(Job.REVIEW,run(false).job)
    assertEquals(Command(Job.QUERY,text="yunchuan"),run(true))
  }
  @Test fun aSideBubbleLeavesTheRestOfTheListButNeverItsOwnPixelsAvailable(){
    val layout=ContactVisualRows(ContactSection.scan(emptyList<Entry<Int>>(),area),area)
    val pair=ContactArea.scan(image,area).single()
    val edge=Label("",446,164,519,242)
    val floating=layout.clipped(1000,listOf(edge))!!
    assertTrue(floating.standalone(pair,image))
    assertEquals(listOf(edge),floating.hidden)
    assertEquals(listOf(edge),floating.clipped(777)!!.hidden)
    assertEquals(1000,floating.clipped(1200)!!.area.bottom)
    for(mask in listOf(pair.name,pair.badge)){
      val overlay=mask.copy(text="")
      assertFalse(layout.clipped(1000,listOf(overlay))!!.standalone(pair,image))
    }
    assertTrue(layout.clipped(770,listOf(edge.copy(top=810,bottom=850)))!!.hidden.isEmpty())
  }
  @Test fun windowRecaptureBudgetSurvivesRepeatedManualRefresh(){
    val reader=ContactResultReader()
    repeat(12){assertTrue(reader.requestWindow());assertTrue(reader.usingWindow);reader.clear()}
    assertFalse(reader.requestWindow())
  }
}
