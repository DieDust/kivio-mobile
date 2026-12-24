package app.kivio.agent

import app.kivio.agent.ContactSection.Entry
import app.kivio.agent.ContactSection.Label
import org.junit.Assert.*
import org.junit.Test

/** Synthetic labels, with a separate real target for each click area. */
class ContactBadgeTest {
  private fun heading(value:String,y:Int,semantics:Boolean=false):Entry<Int>{
    val title=Label(value,12,y,244,y+24,heading=semantics)
    return Entry(null,title,listOf(title))
  }
  private fun item(id:Int,y:Int,name:String="林夏",kind:String="联系人"):Entry<Int>{
    val box=Label("",0,y,360,y+68)
    return Entry(id,box,listOf(Label(name,54,y+4,245,y+32),Label(kind,54,y+36,205,y+60)))
  }
  private fun whole(id:Int,y:Int,text:String,description:String=""):Entry<Int>{
    val box=Label(text,0,y,360,y+68,description=description)
    return Entry(id,box,listOf(box))
  }
  private fun scan(vararg entries:Entry<Int>)=ContactSection.scan(entries.toList())

  @Test fun aLowerTypeBadgeOnlyQualifiesItsOwnClickableRow(){
    for(semantics in listOf(false,true)){
      val read=scan(heading("最常使用",0,semantics),item(1,30),whole(2,100,"林夏"),
        item(3,170,"画室","包含：林夏"),heading("群聊（2）",240),item(4,270),
        heading("聊天记录",340),item(5,370))
      assertEquals(listOf(1),read.contacts.map{it.target})
      assertEquals("林夏" to "",read.contacts.single().let{it.name to it.detail})
      assertNull(read.rows.single{it.target==2}.section)
      assertEquals(listOf(3,4,5),read.rows.filter{it.excluded}.map{it.target})
      assertEquals(listOf("最常使用","群聊（2）","聊天记录"),read.boundaries.map{it.box.text})
      assertTrue(read.unreadable.isEmpty())
    }
  }

  @Test fun highlightedSpansEmojiAndAClockRetainTheExactDisplayName(){
    for(scale in 1..4){
      fun label(text:String,x:Int,y:Int,r:Int,b:Int)=Label(text,x*scale,y*scale,r*scale,b*scale)
      val box=label("",0,28,360,100)
      val labels=listOf(label("头像",6,32,51,96).copy(icon=true),label("11:03",280,30,353,88),
        label("夏🌿",132,32,177,59),label("林",107,32,131,59),label("Lab",55,32,93,59),
        label("₃ ",95,44,105,59),label("联系人",55,64,154,90))
      val read=scan(Entry(1,box,labels))
      assertEquals(listOf("Lab₃ 林夏🌿"),read.contacts.map{it.name})
      assertEquals(labels,read.rows.single().labels)
    }
  }

  @Test fun mixedHeadingsResetPriorScopeButDoNotAuthorizeAnUntypedRow(){
    for(title in listOf("最常使用","常用（2）","Frequently used","Most used")){
      val read=scan(heading("联系人",0,true),whole(1,30,"林夏"),heading(title,100),
        whole(2,130,"林夏"),heading("群聊",200),heading(title,230,true),
        item(3,260,"Asha","Contact"),whole(4,330,"Asha"))
      assertEquals(title,listOf(1,3),read.contacts.map{it.target})
      assertTrue(read.sectioned)
    }
    assertTrue(scan(heading("其他结果",0,true),item(1,30)).contacts.isEmpty())
  }

  @Test fun wholeSemanticLabelsSeparateTypeAndPositionWithoutSplittingNames(){
    val result=scan(whole(1,0,"林夏\n联系人"),whole(2,70,"林夏，联系人，列表第 1 项，共 3 项"),
      whole(3,140,"Lin, Xia, Contact, 1 of 3"),whole(4,210,"Asha","Asha, Friend, position 2 of 4"),
      whole(5,280,"林夏","联系人"),whole(6,350,"林夏，联系人，位置：1/3"))
    assertEquals(listOf("林夏","林夏","Lin, Xia","Asha","林夏","林夏"),result.contacts.map{it.name})
    assertTrue(result.contacts.all{it.detail.isEmpty()})
    assertTrue(result.boundaries.isEmpty())
  }

  @Test fun parentAndChildEvidenceCanCompleteButCannotContradictOneAnother(){
    val title=Label("林夏",54,4,245,32,heading=true)
    val child=Entry(1,Label("",0,0,360,68),listOf(title.copy(description="林夏，联系人")))
    val owner=item(2,70).let{it.copy(box=it.box.copy(text="林夏"),labels=it.labels.takeLast(1))}
    val position=item(3,140).let{it.copy(box=it.box.copy(description="林夏，联系人"),
      labels=it.labels.take(1)+Label("第1项，共3项",254,148,350,193))}
    val desc=item(4,210).let{it.copy(box=it.box.copy(text="林夏\n联系人"),labels=it.labels.takeLast(1))}
    val read=scan(child,owner,position,desc)
    assertEquals(listOf(1,2,3,4),read.contacts.map{it.target})
    assertTrue(read.contacts.all{it.name=="林夏" && it.detail==""})
    assertTrue(scan(child.copy(labels=listOf(title.copy(description="林夕，联系人"))),
      owner.copy(box=owner.box.copy(description="林夕，联系人")),whole(9,140,"林夏","林夕，联系人")).contacts.isEmpty())
  }

  @Test fun memberMatchesAndHistoryAreExcludedEvenUnderAContactHeader(){
    for(caption in listOf("包含：林夏","包含成员: 林夏","群成员：林夏","Contains: 林夏",
      "Group members: 林夏","2 条相关聊天记录","3条聊天记录")){
      val entry=item(1,30,"画室",caption)
      val other=item(2,100).let{it.copy(box=it.box.copy(description="画室，$caption"))}
      val read=scan(heading("联系人",0),entry,other,whole(3,170,"林夏"))
      assertEquals(caption,listOf(3),read.contacts.map{it.target})
      assertTrue(read.rows.take(2).all{it.excluded})
    }
    val split=item(1,30).let{it.copy(labels=it.labels.take(1)+listOf(
      Label("包含",54,66,96,90),Label("：林夏",97,66,174,90)))}
    assertTrue(scan(heading("联系人",0),split).contacts.isEmpty())
  }

  @Test fun namesRemarksActionsAndPositionsAreNeverTypes(){
    for(value in listOf("我的好友","我的联系人","联系人（2）","查看更多联系人","第1项，共3项",
      "联系人备注","林夏的联系人","1 of 3","11:03","发送","群聊")){
      assertTrue(value,scan(item(1,0,"林夏",value),whole(2,80,"林夏\n$value")).contacts.isEmpty())
    }
    assertTrue(scan(whole(1,0,"林夏 联系人"),whole(2,80,"林夏，联系人，其他信息"),
      whole(3,160,"林夏，联系人，群聊")).contacts.isEmpty())
    val note=scan(heading("好友",0),item(1,30,"林夏","我的好友")).contacts.single()
    assertEquals("我的好友",note.detail)
  }

  @Test fun noBorrowingAcrossTargetsOrColumnsAndNoCaptionAsName(){
    val row=item(1,0)
    val only=row.copy(labels=row.labels.takeLast(1))
    val neighbor=row.copy(labels=listOf(row.labels.first().copy(right=124),row.labels.last().copy(left=240,right=320)))
    val unrelated=row.copy(labels=row.labels+Label("林夕",238,36,330,60))
    val avatar=row.copy(labels=listOf(row.labels.first().copy(icon=true),row.labels.last()))
    for(entry in listOf(only,neighbor,unrelated,avatar)){
      assertTrue(scan(entry,whole(2,80,"林夏")).contacts.isEmpty())
    }
    assertTrue(scan(whole(1,0,"林夏"),whole(2,80,"联系人"),whole(3,160,"林夏")).contacts.isEmpty())
    assertTrue(scan(heading("最常使用",0,true),heading("林夏",30),heading("联系人",60)).contacts.isEmpty())
  }

  @Test fun aDetachedSubtitleCannotBecomeASectionForTheNextResult(){
    val name=heading("林夏",30)
    val type=heading("联系人",60)
    val next=whole(3,90,"林夏")
    val mixed=heading("最常使用",0,true)
    val noTarget=scan(mixed,name,type,next)
    assertTrue(noTarget.contacts.isEmpty())
    assertTrue(noTarget.hasUnreadableContacts)
    assertTrue(noTarget.boundaries.none{it.friend})
    val box=Label("",0,28,360,88)
    val separate=scan(Entry(1,box,listOf(name.box)),type,next)
    assertTrue(separate.contacts.isEmpty())
    assertTrue(separate.sectioned)
    val unread=scan(Entry(1,box,listOf(type.box.copy(heading=true))),next)
    assertTrue(unread.contacts.isEmpty())
    assertNull(unread.rows.single{it.target==1}.name)
    assertNull(unread.rows.single{it.target==1}.section)
    // A genuine heading with a distinct role may start a new section.
    assertEquals(3,scan(mixed,name,heading("联系人",60,true),next).contacts.single().target)
  }

  @Test fun aBadgeCannotCertifyTwoNamesAnOffRowLabelOrCompetingHeadings(){
    val base=item(1,30)
    val two=base.copy(labels=listOf(base.labels.first().copy(right=126),
      Label("林夕",220,34,295,62),base.labels.last()))
    val outside=base.copy(labels=listOf(base.labels.first().copy(top=0,bottom=24),base.labels.last()))
    val conflict=base.copy(box=base.box.copy(text="林夏",description="林夕"))
    val local=base.copy(labels=listOf(base.labels.first().copy(description="林夕"),base.labels.last()))
    for(entry in listOf(two,outside,conflict,local)){
      assertTrue(entry.toString(),scan(entry).contacts.isEmpty())
      assertTrue(scan(heading("联系人",0),entry).contacts.isEmpty())
    }
    val mixed=heading("最常使用",0,true)
    val group=heading("群聊",0,true)
    assertTrue(scan(group,mixed,base).contacts.isEmpty())
    assertTrue(scan(mixed,group,base).contacts.isEmpty())
  }

  @Test fun mixedAndBadgePredicatesHaveDistinctRoles(){
    assertNull(ContactSection.boundary("最常使用",true))
    assertTrue(ContactSection.mixedSection("｜最常使用 （3）"))
    assertTrue(ContactSection.contactBadge(" Contact "))
    for(value in listOf("最常使用","联系人（1）","我的好友","更多联系人","好友分组","我的联系人")){
      assertFalse(value,ContactSection.contactBadge(value))
    }
    val split=scan(heading("好友",0),heading("最常",30).let{
      it.copy(box=it.box.copy(right=46),labels=listOf(it.box.copy(right=46)))},
      heading("使用",30).let{it.copy(box=it.box.copy(left=46),labels=listOf(it.box.copy(left=46)))},
      whole(1,60,"林夏"),item(2,130))
    assertEquals(listOf(2),split.contacts.map{it.target})
  }
}
