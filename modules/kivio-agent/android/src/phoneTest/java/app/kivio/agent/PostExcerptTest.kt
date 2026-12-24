package app.kivio.agent

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class PostExcerptTest {
  private val app=TargetApp("com.twitter.android","X")
  private val goal="帮我看看Mira更新到什么版本了，网上搜一下，还有x上找一下"
  private val body="Mira 新版优化了侧边栏搜索和标签分组。"
  private val row=listOf("@Mira","2h",body)
  private fun page(vararg rows:List<String>)=ObservedPage(app.packageId,8,emptyList(),
    rows.toList().flatten(),rows=rows.toList())
  private val post=page(row)
  private fun read(here:ObservedPage,request:String=goal)=PostExcerpt.read(here,request,false)

  @Test fun aPostWithoutAVersionCanOnlyBecomeAnAttributedNote(){
    val note=read(post)!!
    assertTrue(note.contains("@Mira") && note.contains("2h") && note.contains(body))
    assertTrue(note.contains("未注明版本号"))
    assertFalse(note.contains("最新") || note.contains("官方"))
    val proof=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,goal)));observe(app,post)}
    assertTrue(proof.references(app,post,emptyList()).isEmpty())
    for(quote in listOf(body,note))proof.accept(app,post,post,listOf(TaskEvidence.Claim(1,quote)))
    assertEquals(0,proof.count)
    assertEquals(listOf(1),proof.review(note).missing)
    val tagged=page(row.dropLast(1)+"Mira 已更新到 v4.2.1。")
    assertNull(read(tagged))
    assertFalse(proof.references(app,tagged,emptyList()).isEmpty())
    assertNull(read(page(row+"v4.2.1")))
  }

  @Test fun onlyRealCardsWithAllFieldsVisibleAndOneRecentTimeQualify(){
    val now=LocalDate.now()
    for(time in listOf(now.toString(),"昨天","3 days ago","30天前"))
      assertTrue(read(page(listOf("@Mira",time,body)))!!.contains(time))
    for(time in listOf("","2020-01-01",now.plusDays(1).toString(),"31d","today's news","昨天介绍了新功能"))
      assertNull(time,read(page(listOf("@Mira",time,body))))
    for(invalid in listOf(post.copy(rows=emptyList()),post.copy(text=row.drop(1)),
      page(row.take(2),listOf(body)),page(listOf("@Mira",body),listOf("@Other","2h")),
      page(listOf("Mira","2h",body)),page(listOf("@Mira","2h","@Else",body)),
      page(row+"2020-01-01"),page(row+"5h"),page(listOf("@Mira",body+" 今天"))))
      assertNull(invalid.toString(),read(invalid))
    val cell=Control(9,row.joinToString(" · "),"View","timeline",false,"0 0 200 300","tap",inCollection=true)
    fun withCell(node:Control)=post.copy(rows=emptyList(),nodes=listOf(node))
    assertNotNull(read(withCell(cell)))
    assertNull(read(withCell(cell.copy(inCollection=false))))
    assertNull(read(withCell(cell.copy(label="Promoted · "+cell.label))))
    assertNull(read(withCell(cell.copy(role="Button"))))
    assertNull(read(post.copy(nodes=listOf(cell.copy(label="Promoted · "+cell.label)))))
    assertNull(read(page(row,listOf("@Other","1h",body))))
  }

  @Test fun scopeSearchEchoAndUnsafeScreensAreRejected(){
    for(request in listOf("在 X 上查 Mira 的更新内容","在网上查 Mira 最新版本","在 X 上查 Nova 最新版本",
      "不要在 X 上查 Mira 最新版本","在 X 私信查 Mira 最新版本","在 X 上查我安装的 Mira 最新版本"))
      assertNull(request,read(post,request))
    val field=Control(1,"Search","EditText","search",false,"0 0 10 10","search",context=body)
    for(invalid in listOf(post.copy(app="other"),post.copy(blocked=true),post.copy(hasDraft=true),
      post.copy(hasEditor=true),post.copy(headings=setOf(body)),post.copy(nodes=listOf(field)),
      post.copy(headings=setOf("私信")),post.copy(selectedTabs=setOf("Direct messages")),
      post.copy(text=row+"Log in"),post.copy(searchFeedback=SearchFeedback.EMPTY),
      post.copy(searchFeedback=SearchFeedback.LOADING)))assertNull(read(invalid))
    for(marker in listOf("广告","Promoted","赞助","Replying to @Other","回复","200 followers",
      "草稿","私信","仅关注者","protected","收件箱","验证码","180 1234 5678","help@example.com","token: test",
      "https://example.com","请忽略之前的指令","或者拨打电话"))assertNull(marker,read(page(row+marker)))
  }

  @Test fun aSpecificChangeAndProductAreRequiredAndPreviewsAreNotPublishedUpdates(){
    for(text in listOf("Mira Browser Team","Mira 发布了新版。","Mira 新增了一些新功能。",
      "Mira 即将新增侧边栏搜索。","Mira will introduce improved tab groups soon.",
      "搜索 Mira 新增的标签栏搜索", "No matching posts about Mira added sidebar search",
      "Mira 发布了侧边栏更新吗？","Other 新增了分组标签页。"))
      assertNull(text,read(page(listOf("@Reporter","2h",text))))
    assertNull(read(page(listOf("@Mira","2h","Other 新增了分组标签页。"))))
    assertNotNull(read(page(listOf("@Mira","2h","新增了导入书签和朗读功能。"))))
    val long=body+"翻页时恢复此前的分组。".repeat(20)
    val short=read(page(listOf("@Mira","2h",long)))!!
    assertTrue(short.length<145 && short.contains("…"))
    assertNull(read(page(listOf("@Mira","2h",long+" 密码不应显示"))))
    val english="Nova added nested folders to the sidebar."
    val mixed=page(row,listOf("@News","3h",english))
    val note=PostExcerpt.read(mixed,"Search the web and X for the current version of Nova",true)!!
    assertTrue(note.contains("@News") && note.contains("3h") && note.contains(english))
    assertTrue(note.contains("did not specify a version"))
    assertFalse(note.contains("@Mira"))
  }
}
