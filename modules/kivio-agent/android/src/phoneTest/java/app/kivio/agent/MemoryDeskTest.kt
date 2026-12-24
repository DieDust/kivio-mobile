package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MemoryDeskTest {
  private val now=7441184L
  private val book=Recall.Book(null,now)
  private fun add(title:String,body:String,topic:String="设备"):String{
    assertTrue(book.archive.apply(MemoryShelf.Edit(title,body,null,topic),now))
    return book.archive.entries().single{it.title==title}.id
  }
  private fun question(q:String="用什么系统？",focus:String="")=
    MemoryDesk.page(book,JSONObject().put("question",q).put("focus",focus))
  private fun rejected(block:()->Unit){
    val encoded=book.encoded()
    assertTrue(runCatching(block).isFailure)
    assertEquals(encoded,book.encoded())
  }
  @Test fun modelCanOnlyProposeAndTheAnswerCitesLocalIds(){
    val id=add("手机系统","手机系统是 Android 16")
    book.rememberChoice("a".repeat(64),"z".repeat(64))
    val initial=book.encoded()
    val page=question()
    assertFalse(page.input.contains(id))
    assertFalse(page.input.contains("zzzz"))
    val answer=page.preview(JSONObject("""{"op":"answer","text":"Android 16","refs":[1]}"""),book,now)
    assertEquals(id,answer.getJSONArray("ids").getString(0))
    rejected {MemoryDesk.apply(book,answer,now)}
    val correction=page.preview(JSONObject("""{"op":"update","ref":1,"title":"手机","body":"系统已升级到 Android 17"}"""),book,now)
    assertEquals(initial,book.encoded())
    MemoryDesk.apply(book,correction,now)
    val edited=book.archive.entries().single()
    assertEquals(id,edited.id)
    assertEquals("设备",edited.topic)
    assertTrue(edited.body.endsWith("17"))
    assertTrue(book.known("a".repeat(64)))
  }
  @Test fun preferenceAndForgetRequireTypedKeys(){
    val edit=question("以后对比用表格").preview(JSONObject("""{"op":"prefer","key":"compare","value":"table"}"""),book,now)
    assertTrue(book.labels().isEmpty())
    MemoryDesk.apply(book,edit,now)
    assertEquals("table",book.labels()["compare"])
    val page=question("忘记这个偏好","compare")
    val forget=page.preview(JSONObject("""{"op":"forget","ref":1}"""),book,now)
    rejected{MemoryDesk.apply(book,JSONObject("""{"op":"forget","id":"friends"}"""),now)}
    rejected{page.preview(JSONObject("""{"op":"prefer","key":"approval","value":"auto"}"""),book,now)}
    MemoryDesk.apply(book,forget,now)
    assertTrue(book.labels().isEmpty())
  }
  @Test fun focusSendsOnlyTheSelectedMemoryToTheLightModel(){
    val phone=add("手机系统","手机系统使用安卓")
    add("演示机","演示机使用英文")
    book.applyHints(listOf(Recall.Hint("compare","list",true)),"demo")
    val selected=question("改一下",phone)
    assertEquals(listOf(phone),selected.rows)
    assertFalse(selected.input.contains("演示机"))
    assertFalse(selected.input.contains("compare"))
    val pref=question("改一下","compare")
    assertEquals(listOf("compare"),pref.rows)
    assertFalse(pref.input.contains("手机系统"))
    assertFalse(pref.input.contains("演示机"))
  }
  @Test fun noInventedOrOutOfScopeRows(){
    val key=add("系统","使用安卓")
    add("编程","使用 Kotlin","工作")
    val selected=question("改一下",key)
    for(body in listOf(
      """{"op":"forget","ref":"1"}""","""{"op":"forget","ref":2}""","""{"op":"forget","ref":1.5}""",
      """{"op":"update","title":"系统","body":"我的新验证码 287051","ref":1}""",
      """{"op":"prefer","key":"compare","value":"table"}""","""{"op":"organize","groups":[["其他",[1]]]}""",
      """{"op":"answer","text":"no","refs":[8]}""","""{"op":"add","title":"A","body":"test"}""",
      """{"op":"update","ref":1,"title":"编程","body":"使用 C 语言"}"""
    )) rejected{selected.preview(JSONObject(body),book,now)}
  }
  @Test fun organizeChangesOnlyCategoriesAndExplicitMergeIsAtomic(){
    val a=add("技术栈","项目主要使用 Kotlin","")
    val b=add("平台","项目是 Android 应用","")
    val original=book.archive.entries()
    val view=MemoryDesk.page(book,JSONObject().put("mode","organize"))
    for(text in listOf("""{"op":"forget","ref":1}""","""{"op":"organize","groups":[["工作",[1]]]}""",
      """{"op":"organize","groups":[["工作",[1,1]],["项目",[2]]]}"""))rejected{view.preview(JSONObject(text),book,now)}
    val groups=view.preview(JSONObject("""{"op":"organize","groups":[["应用开发",[1,2]]]}"""),book,now)
    assertEquals(original,book.archive.entries())
    MemoryDesk.apply(book,groups,now)
    assertEquals(original.map{it.copy(topic="应用开发")},book.archive.entries())
    val page=question("合并技术栈和平台这两条")
    val merge=page.preview(JSONObject("""{"op":"merge","title":"技术栈","body":"用 Kotlin 开发 Android 应用","refs":[1,2]}"""),book,now)
    assertEquals(2,book.archive.entries().size)
    MemoryDesk.apply(book,merge,now)
    assertTrue(book.archive.entries().single().id in listOf(a,b))
    rejected{MemoryDesk.apply(book,merge,now)}
  }
  @Test fun anUnrelatedQuestionCannotReadOrProposeDeletionOfTheWholeBook(){
    add("手机系统","手机系统是 Android 16")
    add("饮品","泡茶常用白瓷杯","个人")
    book.applyHints(listOf(Recall.Hint("compare","table",true)),"demo")
    val unknown=question("合并这两条")
    val body=JSONObject(unknown.input)
    assertTrue(unknown.rows.isEmpty())
    assertEquals(0,body.getJSONArray("notes").length())
    assertEquals(0,body.getJSONArray("styles").length())
    assertTrue(body.getBoolean("partial"))
    rejected{unknown.preview(JSONObject("""{"op":"forget","ref":1}"""),book,now)}
    rejected{unknown.preview(JSONObject("""{"op":"merge","refs":[1,2],"title":"甲乙","body":"首次合并"}"""),book,now)}
    val phone=question()
    assertEquals(1,phone.rows.size)
    assertTrue(phone.input.contains("Android 16"))
    assertFalse(phone.input.contains("白瓷杯"))
    assertFalse(phone.input.contains("compare"))
    val style=question("对比用表格还是列表？")
    assertEquals(listOf("compare"),style.rows)
    assertFalse(style.input.contains("Android 16"))
    val grouping=MemoryDesk.page(book,JSONObject().put("mode","organize"))
    assertEquals(2,grouping.rows.size)
    assertFalse(grouping.input.contains("compare"))
  }
  @Test fun aSharedPrefixOrAmbiguousEndingDoesNotRevealUnrelatedNotes(){
    add("我的手机","我的手机使用安卓")
    assertTrue(question("我的年龄是多少").rows.isEmpty())
    add("手机系统","手机系统使用 Android")
    add("桌面系统","桌面系统使用 Linux")
    val ambiguous=question("我用什么系统？")
    assertTrue(ambiguous.rows.isEmpty())
    assertFalse(ambiguous.input.contains("Linux"))
    assertFalse(ambiguous.input.contains("Android"))
    val exact=question("我的桌面系统是什么？")
    assertEquals(1,exact.rows.size)
    assertTrue(exact.input.contains("Linux"))
    assertFalse(exact.input.contains("Android"))
  }
  @Test fun enforceBudgetAndKeepFocus(){
    val choices=List(64){i->add("我的项目名称以及具体安排"+i,"复习".repeat(80)+i,"近期工作学习与计划")}
    val f=choices.last()
    val view=question("学习",f)
    val json=JSONObject(view.input)
    assertTrue(json.getBoolean("partial"))
    assertEquals(f,view.rows[json.getInt("focus")-1])
    assertTrue(MemoryShelf.bytes(view.input)<=8192)
    val index=MemoryDesk.page(book,JSONObject().put("mode","organize"))
    assertTrue(MemoryShelf.bytes(index.input)<=8192)
    assertEquals(64,index.rows.size)
    assertTrue(MemoryShelf.bytes(index.system)<=4800)
    assertFalse(book.archive.apply(MemoryShelf.Edit("额外","额外的一条记录",null),now))
  }
  @Test fun topicsWorkAlongsideOldThreeItemNotes(){
    val phrase="本机系统是 Android 16"
    val old=MemoryShelf.extract(JSONArray(listOf("系统",phrase,0)),phrase,emptyList())!!
    val modern=MemoryShelf.extract(JSONArray(listOf("系统",phrase,0,"移动设备")),phrase,emptyList())!!
    assertEquals(old.copy(topic="移动设备"),modern)
    assertTrue(book.archive.apply(modern,now))
    add("项目","项目用 Rust","工作")
    val ranked=MemoryShelf.directory("移动设备",book.archive.entries())
    assertEquals("移动设备",ranked.first().topic)
    assertFalse(MemoryShelf.headings(ranked).toString().contains("Android"))
  }
}
