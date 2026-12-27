package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReleaseHeadingTest{
  private val goal="在 Meadow 官网核对 6.2.5 的发布日期"
  private val base=PublicHit("Meadow releases","https://meadow.dev/news/notes")
  private val title="<h1>Meadow 6.2.5</h1>"
  private val label="<h2><a>March 10, 2025 — Version 6.2.5</a></h2>"
  private val event="<p>We announce the release of Meadow 6.2.5! Details and fixes.</p>"
  private val article=title+label+event
  private fun hit(body:String)=checkNotNull(PublicDocument.observe(base,
    "<title>Meadow notes</title><main>$body</main>",{fail()})).hit
  private fun page(hit:PublicHit)=PublicPage("网页","Meadow 6.2.5",listOf(hit),
    requiredSite="meadow.dev",selectedByModel=true)
  private fun check(hit:PublicHit)=GoalCoverage.public(goal,listOf(page(hit))).checks.single{it.field==GoalCoverage.Field.DATE}
  private fun cited(hit:PublicHit):Boolean{
    val claim="Meadow 6.2.5 发布于 2025-03-10"
    return hit.url in ClaimSources(listOf(page(hit)),false,goal).citation(claim,claim.length,hit.url)
  }

  @Test fun datesRequireAnActualReleaseWithMatchingHeadingVersionSubjectAndVisibleContext(){
    val doc=hit(article)
    assertEquals("2025-03-10",check(doc).value)
    assertEquals(GoalCoverage.Level.BODY,check(doc).level)
    assertTrue(cited(doc))
    for(other in listOf(doc.copy(extracted=true),doc.copy(publication=null),doc.copy(sourceTruncated=true),
        doc.copy(url=base.url+"/other"),doc.copy(body=doc.body.substringBefore("We announce")),
        doc.copy(body="",snippet=doc.body))){
      assertNotEquals(other.toString(),GoalCoverage.Level.BODY,check(other).level)
      assertFalse(cited(other))
    }
  }

  @Test fun onlyAnEntireVisibleAnnouncementSurvivesAnUnrelatedTruncatedTail(){
    fun prefix(text:String)=PublicDocument.observe(base.copy(sourceTruncated=true),
      "<title>Meadow notes</title><main>"+text,{fail()})?.hit
    val doc=checkNotNull(prefix(article+"<h2>Changes</h2><p>"+"details ".repeat(600)))
    assertTrue(doc.sourceTruncated)
    assertTrue(doc.remainingText.isNotEmpty())
    assertTrue(cited(doc))
    assertEquals("2025-03-10",check(doc).value)
    val other=listOf(prefix(article.substringBefore("</p>")),
      prefix(article.replace("</p>","<p>unrelated")),
      prefix(article.replace("</h2>","")),
      prefix(article.replace("</h1>","")),
      prefix(article.replace("<p>","<p hidden>")+"<p>public text</p>"),
      doc.copy(sourceTruncated=false),doc.copy(url=doc.url+"/other"),
      doc.copy(body=doc.body.substringBefore("We announce")),doc.copy(extracted=true))
    // If the only paragraph was swallowed by a broken heading, there
    // may be no readable document at all. Otherwise it must not attest.
    for(item in other.filterNotNull()){
      assertFalse(item.body.take(195),cited(item))
      assertNotEquals(GoalCoverage.Level.BODY,check(item).level)
    }
  }

  @Test fun groupMilestonesCannotSupplyPublicationDatesOfOtherMembers(){
    fun record(key:String,body:String):Set<String>{
      val hit=hit("<h1>Meadow $key</h1><p>$body</p>")
      val term="Meadow $key"
      return ReleaseDates.publications(hit,term,key,ReleaseDates.section(hit.body,term,key))
    }
    val branch="First released May 14, 2024 Last updated Mar 10, 2025 Minor versions 5"
    assertEquals(setOf("2024-05-14"),record("3.0.0",branch))
    for(key in listOf("3.1.0","3.0.1","3.2.5"))assertTrue(record(key,branch).isEmpty())
    assertTrue(record("3.4.1","首次发布 2024年5月14日 最后更新 2025年3月10日 补丁版本数 9").isEmpty())
    assertEquals(setOf("2024-09-22"),record("3.2.5",branch+" Release date: Sep 22, 2024"))
    assertEquals(setOf("2024-05-14"),record("3.2.5","was first released May 14, 2024."))
    assertTrue(record("3.2.5","Last updated Jun 2, 2025. Minor versions 3").isEmpty())
  }

  @Test fun noGuessFromUnlabelledTextOtherEditionsOrAnUnrelatedEvent(){
    for(body in listOf(title+label+"<p>A status meeting.</p>",
        title+label+event.replace("Meadow","Another"),
        title+label+event.replace("6.2.5","6.3.0"),title+label.replace("6.2.5","6.3.0")+event,
        title+label.replace("March","Last updated March")+event,
        title+label.replace("March","Planned March")+event,
        title+label+event.replace("announce","do not announce"),
        title+label+event+label.replace("March","April")+event,
        title+label.replace("h2","p")+event,article.replace("h1","p"))){
      val doc=hit(body)
      assertNotEquals(body,GoalCoverage.Level.BODY,check(doc).level)
      assertFalse(body,cited(doc))
    }
  }

  @Test fun theHeadingCannotOverruleAConflictingLabelledDate(){
    val doc=hit(article+"<p>Meadow 6.2.5 release date: 2025-03-11.</p>")
    assertEquals(GoalCoverage.Level.CONFLICT,check(doc).level)
    assertFalse(cited(doc))
  }
}
