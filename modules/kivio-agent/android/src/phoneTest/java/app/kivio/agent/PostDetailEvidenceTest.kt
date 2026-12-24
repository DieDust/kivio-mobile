package app.kivio.agent

import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import org.junit.Assert.*
import org.junit.Test

class PostDetailEvidenceTest {
  private val app=TargetApp("com.twitter.android","X")
  private val goal="Use the virtual display to check X for the newest public post about Acme browser updates. Summarize changes and date in Chinese. Read only."
  private val author="@acmebrowser"
  private val text="新版落地页已上线，浏览器现在可以在网页内运行。"
  private val today=LocalDate.now()
  private fun date(d:LocalDate)=d.format(DateTimeFormatter.ofPattern("yy年M月d日"))+", 2:14 · 8.2K 次浏览"
  private fun page(vararg fields:String):ObservedPage {
    val labels=fields.toList()
    val node=Control(1,text,"TextView","body",false,"20 200 420 240","tap")
    return ObservedPage(app.packageId,1,listOf(node),labels,hasEditor=true,
      positions=labels.mapIndexed{i,label->ScreenLine(label,20,i*50,420,i*50+40)})
  }
  private val valid=page("Acme",author,"9小时前","翻译帖子",text,date(today),"@someone","Replies")
  private fun proof()=TaskEvidence().apply{start(listOf(TaskEvidence.Item(app,goal)));observe(app,valid)}

  @Test fun publishedTranslationCanBeReadBesideAnEmptyReplyBox(){
    assertFalse(PostNavigation.safe(valid))
    val proof=proof()
    val claim=proof.references(app,valid,emptyList()).single()
    assertEquals(author,claim.author)
    assertEquals(text,claim.quote)
    assertEquals(today.toString(),claim.posted)
    proof.accept(app,valid,valid,listOf(claim))
    assertEquals(1,proof.count)
    assertTrue(proof.review("页面显示 ${claim.posted}，新版可在网页内运行浏览器。").missing.isEmpty())
  }

  @Test fun estimatedLocalDayRequiresTheWholeDisplayedAgeIntervalToAgree(){
    val noon=ZonedDateTime.parse("2026-12-24T13:05:00+08:00[Asia/Shanghai]")
    for(age in listOf("10小时前","10小时","10 小时","10h","10 hours ago","5分钟","6s")){
      assertEquals(age,"2026-12-24",PostEvidence.localPostDate(age,noon))
    }
    assertNull(PostEvidence.localPostDate("10小时",noon.withHour(10)))
    assertEquals("2026-12-23",PostEvidence.localPostDate("10h",noon.withHour(9)))
    assertNull(PostEvidence.localPostDate("5分钟前",noon.withHour(0)))
    assertEquals("2026-12-23",PostEvidence.localPostDate("昨天",noon))
    for(age in listOf("","运行10小时","1d","1mo","刚刚","721h","2026-12-23","10小时或12小时"))
      assertNull(age,PostEvidence.localPostDate(age,noon))
    // Clock skips 02:00. At 03:15, two elapsed hours ago was 00:15.
    val spring=ZonedDateTime.parse("2026-03-08T03:15:00-04:00[America/New_York]")
    assertNull(PostEvidence.localPostDate("2h",spring))
  }

  @Test fun compactHourLabelNeedsItsOwnPublicationHeaderAndPreservesTheOriginalQuote(){
    val visible=page(author,"10小时",text)
    val proof=proof()
    val claim=proof.references(app,visible,emptyList()).single()
    assertEquals("10小时",claim.posted)
    assertEquals(author,claim.author)
    assertEquals(text,claim.quote)
    proof.accept(app,visible,page(author,"11小时",text),listOf(claim))
    assertEquals(0,proof.count)
    proof.accept(app,visible,visible,listOf(claim))
    assertTrue(proof.review("该帖显示约 10 小时前发布，介绍了新的浏览器功能。").missing.isEmpty())
    fun card(vararg fields:String)=fields.toList().let{row->
      ObservedPage(app.packageId,1,emptyList(),row,rows=listOf(row),entries=row.toSet())
    }
    assertEquals("10小时",PostEvidence.sources(card(author,"10小时",text),goal)[text]?.posted)
    for(p in listOf(page(author,text,"10小时"),page(author,"721小时",text),
        page(author,text,"@another","10小时"),card(author,"浏览器连续运行10小时后依然流畅。"),
        card(author,"浏览器连续运行 10h 后依然流畅。"),card(author,"浏览器在10小时前进行测试。"),
        card(author,text,"10小时"),card(author,"10小时","2h",text))){
      assertTrue(p.text.toString(),PostEvidence.sources(p,goal).isEmpty())
    }
  }

  @Test fun protectedDraftUnpositionedAndMisattributedFieldsCannotProveAPost(){
    for(p in listOf(valid.copy(hasDraft=true),valid.copy(blocked=true),valid.copy(positions=emptyList()),
        valid.copy(rows=listOf(listOf(author),listOf(text,date(today)))),
        page(author,text,"@other",date(today)),page(author,text,date(today.minusYears(1))),
        page(author,"广告",text,date(today)),page(author,"登录",text,date(today)),
        page(author,"回复 @someone",text,date(today)),page("@unrelated",text,date(today)),
        page(author,"我在上周提到过 ${date(today)}",text))){
      assertTrue(p.toString(),proof().references(app,p,emptyList()).isEmpty())
    }
  }

  @Test fun aCollaboratorInsideTheBodyDoesNotReplaceTheAuthorOrHideTheFooter(){
    val sentence="@designer 和社区刚刚为 Acme 带来了一系列界面优化，这是第一批改进。"
    val visible=page("Acme",author,"显示原文","怎样让浏览器更好用？",sentence,date(today),"@next")
    val proof=proof()
    val claim=proof.references(app,visible,emptyList()).single()
    assertEquals(author,claim.author)
    assertEquals(today.toString(),claim.posted)
    assertEquals(sentence,claim.quote)
    proof.accept(app,visible,page(author,sentence,date(today.minusDays(1))),listOf(claim))
    assertEquals(0,proof.count)
    proof.accept(app,visible,visible,listOf(claim))
    assertEquals(1,proof.count)
    for(other in listOf(page(author,sentence),page(author,sentence,"@other",date(today)),
        page(author,"@other · 2h",sentence,date(today)),page(author,"回复 @other",sentence,date(today)),
        page(author,"@other",sentence,date(today)),page(author,sentence,date(today.minusDays(40))),
        visible.copy(rows=listOf(listOf(author),listOf(sentence,date(today)))))){
      assertTrue(other.text.toString(),proof().references(app,other,emptyList()).isEmpty())
    }
  }

  @Test fun changingAuthorOrDateRequiresANewReference(){
    val proof=proof()
    val claim=proof.references(app,valid,emptyList()).single()
    for(p in listOf(page("@acme",text,date(today)),page(author,text,date(today.minusDays(1))))){
      assertEquals(text,proof.references(app,p,emptyList()).single().quote)
      proof.accept(app,valid,p,listOf(claim))
      assertEquals(0,proof.count)
    }
  }

  @Test fun headerTimeCanAlsoIdentifyASinglePositionedPublication(){
    val body="Our new editor now supports bilingual documents."
    val p=page("@Newly","2h",body)
    val sources=PostEvidence.sources(p,"Find the latest post about Newly updates.")
    assertEquals(mapOf(body to PostEvidence.Source("2h","@Newly")),sources)
    assertEquals(sources,PostEvidence.sources(page("Newly · @Newly · 2h",body),"Find the latest post about Newly updates."))
  }

  private val counter=Control(2,"12 likes","Button","likes",false,"20 600 120 650","tap")

  @Test fun aVerifiedCollectionBodyRemainsCitableAfterScrolling(){
    val row=listOf(author,"2h",text)
    val card=ObservedPage(app.packageId,1,emptyList(),row,rows=listOf(row),entries=row.toSet())
    val next=ObservedPage(app.packageId,1,emptyList(),listOf("Other results"))
    val memory=TaskMemory().apply{remember(app,card)}.read(listOf(app),next)
    val proof=proof()
    assertEquals(listOf(row.joinToString(" · ")),PageFacts.records(card))
    assertEquals(text,proof.references(app,card,emptyList()).single().quote)
    proof.record(app,card,card.copy(searchFeedback=SearchFeedback.LOADING))
    assertTrue(proof.references(app,next,memory).isEmpty())
    proof.record(app,card,card)
    val saved=proof.references(app,next,memory).single()
    assertEquals(TaskEvidence.Claim(1,text,1,"2h",author=author),saved)
    proof.accept(app,next,next,listOf(saved),memory)
    assertTrue(proof.review("新版可在网页内运行浏览器。").missing.isEmpty())
  }

  private val before=valid.copy(nodes=valid.nodes+counter)
  private val after=before.copy(nodes=listOf(before.nodes.first().copy(id=4),counter.copy(id=5,label="13 likes")))
  private fun done(proof:TaskEvidence)=Decision("done",value="新版可在网页内运行浏览器。",
    checks=proof.references(app,before,emptyList()))

  @Test fun unrelatedCounterAndRenumberedNodesAllowRecheckingOnlyTheVerifiedRead(){
    val proof=proof()
    val done=done(proof)
    assertFalse(after.stillApplies(before,done))
    assertTrue(proof.stablePostResult(app,before,after,done))
    assertTrue(proof.stablePostResult(app,before,before.copy(nodes=before.nodes.map{it.copy(id=it.id+1)}),done))
    assertEquals(0,proof.count)
    proof.accept(app,before,after,done.checks)
    assertTrue(proof.review(done.value).missing.isEmpty())
    assertFalse(proof.stablePostResult(app,before,after,done))
  }

  @Test fun changedOrProtectedPagesAndOtherDecisionsRetainStrictChecks(){
    val proof=proof()
    val done=done(proof)
    val claim=done.checks.single()
    for(action in listOf("tap","scroll","type","open","search","back","ask","look","wait")){
      assertFalse(action,proof.stablePostResult(app,before,after,done.copy(type=action)))
    }
    for(invalid in listOf(done.copy(reason="vision"),done.copy(checks=emptyList()),
        done.copy(checks=listOf(claim.copy(page=1))),done.copy(checks=listOf(claim.copy(step=2))),
        done.copy(checks=listOf(claim.copy(quote=text.take(10)))),done.copy(checks=listOf(claim.copy(author=""))),
        done.copy(checks=listOf(claim.copy(posted=""))),done.copy(checks=listOf(claim,claim)))){
      assertFalse(invalid.toString(),proof.stablePostResult(app,before,after,invalid))
    }
    for(changed in listOf(after.copy(window=2),after.copy(app="other"),after.copy(blocked=true),
        after.copy(hasDraft=true),after.copy(hasEditor=false),after.copy(selectedTabs=setOf("Other")),
        after.copy(searchFeedback=SearchFeedback.LOADING),after.copy(text=after.text+"登录"),
        after.copy(text=after.text+"验证码"),after.copy(text=after.text+"1234567890123456"),
        after.copy(nodes=valid.nodes+counter.copy(label="Follow")),
        page("@acme",text,date(today)).copy(nodes=after.nodes),
        page(author,text,date(today.minusDays(1))).copy(nodes=after.nodes),
        page(author,"新版新增了自动翻译功能。",date(today)).copy(nodes=after.nodes))){
      assertFalse(changed.toString(),proof.stablePostResult(app,before,changed,done))
    }
    assertEquals(0,proof.count)
  }
}
