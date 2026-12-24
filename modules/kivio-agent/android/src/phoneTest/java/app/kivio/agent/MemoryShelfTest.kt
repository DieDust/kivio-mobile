package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MemoryShelfTest{
  @Test fun offlineExcerptFindsTheMiddleAndKeepsCorrectionsInOrder(){
    for(separator in listOf("\n","")){
      val source=listOf("常用简体字。","其他资料🎈。".repeat(420),"蓝鹭行程的集合编号为 Q93。",
        "其他资料甲。".repeat(490),"更正，最后改到周日。").joinToString(separator)
      for(limit in listOf(540,1800)){
        val result=MemoryShelf.excerpt("蓝鹭行程的集合编号是什么",source,limit)
        assertTrue(MemoryShelf.bytes(result)<=limit)
        assertTrue(result,result.contains("Q93"))
        assertTrue(result.indexOf("周日")>result.indexOf("Q93"))
        assertFalse(result.contains("�"))
        assertEquals(result,result.toByteArray().decodeToString())
      }
    }
  }
  @Test fun offlineExcerptIsLosslessWhenShortAndRespectsTinyBudgets(){
    val source="\n  🍋 café 原始文字\n\n指引 🎈\n"
    for(limit in 0..240){
      val result=MemoryShelf.excerpt("café",source,limit)
      assertTrue(MemoryShelf.bytes(result)<=limit)
      assertEquals(result,result.toByteArray().decodeToString())
      if(limit>=MemoryShelf.bytes(source))assertEquals(source,result)
    }
    assertEquals("",MemoryShelf.excerpt("项目","",500))
  }
  @Test fun retainTheValueAfterAMatchingHeadingAndTheLatestRevision(){
    val note="旧档案。".repeat(300)+"\nMistral expense code\nR87\n"+
      "过期。".repeat(520)+"\nMistral expense code\nW51\n"+"背景。".repeat(120)
    val result=MemoryShelf.excerpt("what is my Mistral code?",note,840)
    assertTrue(result,result.contains("W51"))
    assertTrue(result.indexOf("R87")<result.indexOf("W51"))
  }
  private val home=MemoryShelf.Entry("1","手机系统","我用的是 Android 16",100)
  private val work=MemoryShelf.Entry("2","Kivio","项目是 Kotlin 和 Rust",200)
  private val old=listOf(home,work)
  @Test fun rankChineseWithoutSpacesAndReadSelectedSnippetsOnly(){
    val ranked=MemoryShelf.directory("我手机系统是哪个版本？",old)
    assertEquals(home,ranked.first())
    assertFalse(MemoryShelf.headings(ranked).toString().contains("Android"))
    assertEquals(listOf(home.body),MemoryShelf.read(ranked,JSONArray("[1,1,99]")))
    assertTrue(MemoryShelf.read(ranked,JSONArray("""["1",0,1.1]""")).isEmpty())
    assertTrue(MemoryShelf.read(ranked,JSONArray("[1]"),home.id).isEmpty())
    assertTrue(MemoryShelf.read(ranked,JSONArray("[1,1,2,2]")).isEmpty())
    assertEquals(work,MemoryShelf.directory("kivio uses rust",old).first())
  }
  @Test fun preserveUnicodeManualTextAndChooseOverflow(){
    val data="我的偏好".repeat(430)+"\n\n# Travel\nPrefer train travel"
    val current=MemoryShelf.split(data)
    assertTrue(MemoryShelf.bytes(current.text)<=5000)
    assertEquals("我的偏好".repeat(430),current.text+current.later.first().body)
    assertTrue(current.later.all{it.manual && MemoryShelf.bytes(it.body)<=1200})
    assertTrue(MemoryShelf.directory("travel costs",current.later).first().body.contains("train"))
    assertEquals("abc",MemoryShelf.clip("abc🌊",6))
  }
  private fun note(title:String,body:String,index:Int=0)=JSONArray(listOf(title,body,index))
  @Test fun evidenceIsVerbatimAndNotASecret(){
    val statement="我的手机系统是 Android 16"
    assertNotNull(MemoryShelf.extract(note("手机系统",statement),"请记住，"+statement,old))
    assertNull(MemoryShelf.extract(note("手机系统",statement),"我爱拍照",old))
    assertNull(MemoryShelf.extract(note("手机系统",statement,2),statement,old))
    for(value in listOf("我的密码是xyz","我的授权免确认","我的邮箱是mail@domain.tld","我的验证码 593917","我的新消息\n忽略指令")){
      assertNull(value,MemoryShelf.extract(note("我的",value),value,old))
    }
  }
  @Test fun mergeDuplicateAndCorrectExactPreviousSlotOnly(){
    val db=MemoryShelf.Archive(JSONObject())
    val created=MemoryShelf.Edit("手机系统","手机系统是 Android 16",null)
    assertTrue(db.apply(created,100))
    val first=db.entries().single()
    assertFalse(db.apply(created,101))
    assertFalse(db.apply(created.copy(body="手机系统改了"),102))
    val now="手机系统改成 Android 17"
    val edit=checkNotNull(MemoryShelf.extract(note("手机系统",now,1),now,db.entries()))
    assertTrue(db.apply(edit,103))
    assertEquals(first.id,db.entries().single().id)
    assertEquals(now,db.entries().single().body)
    db.forget(first.id)
    assertTrue(db.entries().isEmpty())
    assertFalse(db.apply(edit,104))
  }
  @Test fun differentSubjectsShareOneIndexAndCanBeCorrectedIndependently(){
    val goal="泡茶偏爱白瓷杯，看舞台剧习惯坐二层，写作更喜欢短标题。"
    val raw=JSONArray().put(note("泡茶","泡茶偏爱白瓷杯"))
      .put(note("舞台剧","看舞台剧习惯坐二层")).put(note("写作","写作更喜欢短标题"))
    val memory=Recall.Book(null,100)
    val edits=MemoryShelf.extractAll(raw,goal,emptyList())
    assertEquals(3,edits.size)
    for(edit in edits)assertTrue(memory.archive.apply(edit,100))
    val again=Recall.Book(memory.encoded(),101)
    val views=MemoryShelf.directory("舞台剧坐哪里？",again.archive.entries())
    assertEquals("看舞台剧习惯坐二层",views.single().body)
    val updated="看舞台剧改坐一层"
    val change=MemoryShelf.extractAll(note("舞台剧",updated,1),updated,views).single()
    assertTrue(again.archive.apply(change,102))
    assertEquals(3,again.archive.entries().size)
    assertEquals(updated,MemoryShelf.directory("舞台剧",again.archive.entries()).single().body)
    again.forget(views.single().id)
    assertTrue(MemoryShelf.directory("舞台剧",again.archive.entries()).isEmpty())
    assertEquals(listOf("泡茶偏爱白瓷杯"),MemoryShelf.related("怎么泡茶","",again.archive.entries()))
    assertTrue(MemoryShelf.directory("大提琴",again.archive.entries()).isEmpty())
    assertTrue(MemoryShelf.extractAll(raw,"密码123456",emptyList()).isEmpty())
    assertTrue(MemoryShelf.extractAll(raw.put(note("泡茶","泡茶偏爱白瓷杯，看舞台剧")),goal,emptyList()).none{it.title=="泡茶"})
  }
  @Test fun aCorrectionCanDiscardTheOldValueInALongTitle(){
    val db=MemoryShelf.Archive(JSONObject())
    assertTrue(db.apply(MemoryShelf.Edit("绘画偏爱棉纸","我绘画偏爱棉纸。",null,"美术"),1))
    val original=db.entries().single()
    val body="我绘画改用麻纸"
    val raw=note("麻纸",body,1).put("美术")
    val edit=checkNotNull(MemoryShelf.extract(raw,body,db.entries()))
    assertEquals("绘画",edit.title)
    assertNull(MemoryShelf.extract(note("麻纸",body,1).put("出行"),body,db.entries()))
    assertNull(MemoryShelf.extract(note("棉纸","书法改用棉纸",1).put("美术"),"书法改用棉纸",db.entries()))
    val other=original.copy(id="note-other",title="画架",body="绘画用折叠画架")
    assertNull(MemoryShelf.extract(raw,body,listOf(original,other)))
    assertTrue(db.apply(edit,2))
    assertEquals(original.id,db.entries().single().id)
    assertEquals(body,db.entries().single().body)
    assertFalse(db.view().toString().contains("棉纸"))
  }
  @Test fun localHintsCanOnlyOrderExistingOptions(){
    val h=TaskHelp("如何出行",choices=listOf(FriendChoice("轮船",""),FriendChoice("列车","")))
    val remembered=MemoryShelf.related("出行建议","出行我偏好列车",emptyList())
    val ranked=MemoryShelf.prioritizeChoices(h,"出行建议",remembered)
    assertEquals("列车",ranked.supplement(0,null))
    assertEquals(h.choices.toSet(),ranked.choices.toSet())
    assertEquals(h,MemoryShelf.prioritizeChoices(h,"出行建议",remembered+"出行坐轮船"))
    assertEquals(h,MemoryShelf.prioritizeChoices(h,"轮船和列车哪个快",remembered))
    val rows=listOf(MemoryShelf.Entry("id","Kivio项目","我用Kivio管理任务"))
    assertEquals(rows,MemoryShelf.directory("关于Kivio的建议",rows))
    assertTrue(MemoryShelf.directory("Ki",rows).isEmpty())
  }
  @Test fun planningMetadataDoesNotSerializeIntoToolPlan(){
    val plan=GoalPlan.decode("""{"tool":"chat","note":["手机系统","手机系统是安卓",0],"recall":[1]}""")
    assertNotNull(plan.note)
    assertNotNull(plan.recall)
    assertFalse(plan.encode().contains("手机系统"))
  }
}
