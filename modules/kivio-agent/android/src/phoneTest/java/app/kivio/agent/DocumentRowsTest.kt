package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class DocumentRowsTest {
  private fun body(table:String):String{
    val html="<html><main><h1>Records</h1><table>$table</table><p>Afterwards</p></main></html>"
    val hit=PublicHit("Misleading title","https://catalog.dev/list")
    return checkNotNull(PublicDocument.observe(hit,html){}).hit.body
  }
  @Test fun tableColumnsTravelWithTheirRowsWithoutChangingTheSourceOrTheirScope(){
    val text=body("""<thead><tr><th>Release date</th><th>Project</th><th>Version</th><th>Last updated</th></tr></thead>
      <tbody><tr><td>February 7, 2024</td><td>Northwind</td><td>2.8.0</td><td>2026-09-09</td></tr>
      <tr><td>2025-01-19</td><td>Daybreak</td><td>1.1.0</td><td>2025-01-20</td></tr></tbody>""")
    assertTrue(text,text.contains("Records") && text.contains("Afterwards"))
    fun dates(name:String,v:String)=ReleaseDates.published(ReleaseDates.section(text,name,v))
    assertEquals(text,setOf("2024-02-07"),dates("Northwind","2.8.0"))
    assertEquals(text,setOf("2025-01-19"),dates("Daybreak","1.1.0"))
    assertEquals(text,emptySet<String>(),dates("Northwind","1.1.0"))
  }

  @Test fun captionIsVisibleInTheRowAndAdjacentEmptyOrUpdatedDatesCannotFillIt(){
    val text=body("""<caption>Riverlight</caption>
      <tr><th>版本</th><th>发布日期</th><th>更新日期</th></tr>
      <tr><th scope="row">1.0.0</th><td></td><td>2025-08-01</td></tr>
      <tr><th scope="row">1.5.0</th><td>2025年10月9日</td><td>2026-01-10</td></tr>""")
    assertEquals(text,emptySet<String>(),ReleaseDates.published(ReleaseDates.section(text,"Riverlight","1.0.0")))
    assertEquals(text,setOf("2025-10-09"),ReleaseDates.published(ReleaseDates.section(text,"Riverlight","1.5.0")))
    assertFalse(text.contains("Misleading"))
  }

  @Test fun theSameRepresentationWorksForOtherSubjectsAndAvoidsGuessingAmbiguousGrids(){
    val head="<tr><th>Room</th><th>Seats</th></tr>"
    val good=body(head+"<tr><td>Blue</td><td>42</td></tr><tr><td>Red</td><td>23</td></tr>")
    assertTrue(good,good.contains("Room: Blue | Seats: 42") && good.contains("Room: Red | Seats: 23"))
    for(bad in listOf("<tr><td colspan='2'>Blue 42</td></tr>","<tr><td>Blue 42</td></tr>",
        "<tr><td>Blue</td><td><table><tr><td>42</td></tr></table></td></tr>",
        "<tr><td>Blue</td><td>42</td><td>99</td></tr>")){
      val plain=body(head+bad)
      assertTrue(plain,plain.contains("Blue") && !plain.contains("Seats:"))
    }
  }
  @Test fun clearWebRequestsNeedAnActualPlannerWithoutAClosedInventoryChoice(){
    for(s in listOf("读大学官网介绍图书馆","从北湖官网查两份公告","Search the web for purple trees",
      "Read the original article about rain","全网搜索消息来源","Check the official site for opening hours"))
      assertTrue(s,PublicSearch.needsPlanner(s))
    for(s in listOf("看电量","打开地图","几点了","不要联网搜索天气","别读原文","把联系人发给我的朋友","只在应用里看官网消息"))
      assertFalse(s,PublicSearch.needsPlanner(s))
  }

  @Test fun aBareVersionCanUseAnAdjacentHeadingAndAnEmptyActionHeaderDoesNotShiftDates(){
    fun from(key:String,data:String):String{
      val html="<main><h2>Clear.bay releases</h2><table><tr><th>Last updated</th><th>$key</th>"+
        "<th>First released</th><th></th></tr>"+
        "<tr><td>2026-01-01</td><td>v3.7.0</td><td>Feb 26, 2025</td><td>View</td></tr>"+
        "<tr><td>2025-01-02</td><td>v1.2.0</td><td>2023-04-09</td><td>$data</td></tr></table></main>"
      return checkNotNull(PublicDocument.observe(PublicHit("Wrong","https://clearbay.dev/list"),html){}).hit.body
    }
    for(key in listOf("Clear.bay","Version")){
      val table=from(key,"View")
      assertTrue(table,"First released: Feb 26, 2025" in table && "Last updated: 2026-01-01" in table)
      assertEquals(setOf("2023-04-09"),ReleaseDates.published(ReleaseDates.section(table,"Clearbay","1.2.0")))
      assertEquals(setOf("2025-02-26"),ReleaseDates.published(ReleaseDates.section(table,"Clearbay","3.7.0")))
      assertEquals("",ReleaseDates.section(table,"Wrong","1.2.0"))
      assertEquals("",ReleaseDates.section(table,"Clearbay","3.7.1"))
    }
    assertFalse("First released:" in from("Version","Other project"))
  }

  @Test fun anExactReleaseAndASeriesAreSeparateKeysEvenWhenDatesMatch(){
    val head="<tr><th>Last updated</th><th>Version</th><th>First released</th><th>Project</th></tr>"
    fun line(key:String,day:String)="<tr><td>2026-06-27</td><td>$key</td><td>$day</td><td>Juniper</td></tr>"
    val rows=line("v4","May 18, 2024")+line("v5","7 January 2025")
    val question="从 Juniper 官网核实 4.0.0 和 5.0.0 的首次发布日期。"
    fun coverage(rows:String):GoalCoverage{
      val text=body(head+rows)
      val hit=PublicHit("History","https://juniper.dev/releases",body=text)
      val page=PublicPage("网页","site:juniper.dev Juniper releases",listOf(hit),
        selectedByModel=true,requiredSite="juniper.dev")
      return GoalEvidence(question).apply{add(page)}.coverage()
    }
    val series=body(head+rows)
    assertEquals(setOf("2024-05-18"),ReleaseDates.published(ReleaseDates.section(series,"Juniper","4")))
    assertEquals(setOf("2025-01-07"),ReleaseDates.published(ReleaseDates.section(series,"Juniper","5")))
    assertEquals(2,coverage(rows).missing.count{it.level==GoalCoverage.Level.MISSING})
    val first=rows+line("v4.0.0","May 18, 2024")
    assertEquals(1,coverage(first).confirmed)
    val both=first+line("v5.0.0","7 January 2025")
    assertTrue(coverage(both).complete)
    val conflict=coverage(both+line("v5.0.0","9 January 2025"))
    assertEquals(1,conflict.confirmed)
    assertEquals(GoalCoverage.Level.CONFLICT,conflict.missing.single().level)
  }

  @Test fun oneDirectoryCanSupportTwoSubjectsButCannotSwapTheirDates(){
    val goal="查 Northwind 和 Daybreak 的版本号、发布日期"
    val text=body("""<tr><th>Project</th><th>Version</th><th>Release date</th></tr>
      <tr><td>Northwind</td><td>2.8.0</td><td>2024-02-07</td></tr>
      <tr><td>Daybreak</td><td>1.1.0</td><td>2025-01-19</td></tr>""")
    val link="https://catalog.dev/releases"
    val both=PublicPage("网页","Northwind Daybreak",listOf(PublicHit("Directory",link,body=text)),selectedByModel=true)
    val evidence=GoalEvidence(goal).apply{add(both)}
    assertEquals(listOf(both),evidence.pages())
    val pages=evidence.assessmentPages()
    assertEquals(2,pages.size)
    val coverage=evidence.coverage()
    assertEquals(coverage.checks.toString(),4,coverage.confirmed)
    assertTrue(coverage.delivered(pages,"Northwind 2.8.0 2024-02-07\nDaybreak 1.1.0 2025-01-19").complete)
    assertFalse(coverage.delivered(pages,"Northwind 2.8.0 2025-01-19\nDaybreak 1.1.0 2024-02-07").complete)
    val split=listOf("Northwind","Daybreak").map{both.copy(term=it)}
    assertTrue(GoalCoverage.public(goal,split).complete)
    val wrong="Northwind 1.1.0 2025-01-19"
    assertFalse(link in ClaimSources(split,true,goal).citation(wrong,wrong.length,link))
    assertFalse(link in ClaimSources(listOf(both),true,goal).citation(wrong,wrong.length,link))
    val right="Daybreak 1.1.0 2025-01-19"
    assertTrue(link in ClaimSources(listOf(both),true,goal).citation(right,right.length,link))
    assertFalse(GoalEvidence(goal).apply{add(both.copy(selectedByModel=false))}.coverage().complete)
  }

  @Test fun oneSelectedPageAnswersMultipleKeysOnlyWhenEachHasACorrectRow(){
    val question="从 Riverlight 官网查 1.2.0 和 2.0.0 的发布日期，只列版本和日期。"
    val url="https://riverlight.dev/history"
    fun assess(text:String,site:String="riverlight.dev"):GoalEvidence{
      val hit=PublicHit("Riverlight",url,body=text)
      return GoalEvidence(question).apply{add(PublicPage("网页","site:$site Riverlight release history",listOf(hit),
        selectedByModel=true,requiredSite=site))}
    }
    val first="Riverlight 1.2.0 release date: 2022-05-08."
    val both="$first Riverlight 2.0.0 release date: 2024-02-17."
    val e=assess(both)
    assertEquals(1,e.pages().size)
    assertEquals(2,e.assessmentPages().size)
    assertEquals("1.2.0  2022-05-08 <$url>\n2.0.0  2024-02-17 <$url>",
      VerifiedFields.render(question,e.assessmentPages(),e.coverage(),listOf(url)))
    assertFalse(assess(first).coverage().complete)
    val partial=assess(first)
    assertEquals(2,partial.publicProgress().size)
    partial.add("non-public material")
    assertTrue(partial.publicProgress().isEmpty())
    assertFalse(assess(both+" Riverlight 2.0.0 release date: 2024-02-18.").coverage().complete)
    assertFalse(assess(both,"other.dev").coverage().complete)
    assertFalse(assess(both.replace("Riverlight 2","Eastwind 2")).coverage().complete)
    val mixed="查 Riverlight 1.2.0 和 Eastwind 2.0.0 的发布日期，只列版本和日期。"
    assertEquals(e.pages(),ReleaseTargets.assessment(mixed,e.pages()))
  }

  @Test fun nestedHeadersAreRectangularAndParentLabelsCannotBecomeRowValues(){
    val head="""<tr><th rowspan=2>#</th><th rowspan=2>Version</th><th rowspan=2>Date</th>
      <th rowspan=2>Since 5.6.7</th><th colspan=2>Delta</th><th colspan=2>Total</th></tr>
      <tr><th>Days</th><th>Changes</th><th>Days</th><th>Changes</th></tr>"""
    fun row(v:String,day:String)="<tr><td>45</td><td>$v</td><td>$day</td><td>1.8 years</td>"+
      "<td>7</td><td>2</td><td>456</td><td>757</td></tr>"
    val rows=row("1.2.0","Mar&nbsp;18&nbsp;2023")+row("6.0.0","Feb 1 2024")
    val text=body("<caption>Daybreak releases</caption>$head$rows")
    assertTrue(text,"Delta / Days: 7" in text && "Total / Days: 456" in text)
    val terms=listOf("Daybreak 1.2.0","Daybreak 6.0.0")
    val read=checkNotNull(ReleaseTargets.passages(text,terms,terms.toSet(),true)){text}
    val goal="从 Daybreak 官网查 1.2.0 和 6.0.0 的发布日期。"
    val url="https://daybreak.dev/history"
    val doc=PublicPage("网页","site:daybreak.dev Daybreak releases",listOf(PublicHit("",url,body=read)),
      selectedByModel=true,requiredSite="daybreak.dev")
    val coverage=GoalEvidence(goal).apply{add(doc)}.coverage()
    assertTrue(coverage.checks.toString(),coverage.complete)
    assertEquals(listOf("2023-03-18","2024-02-01"),coverage.checks.filter{it.field==GoalCoverage.Field.DATE}.map{it.value})
    for(bad in listOf(head.replaceFirst("rowspan=2","rowspan=3"),head.replaceFirst("colspan=2","colspan=1"),
        head.replaceFirst("colspan=2","colspan=2147483647"),head.replaceFirst("rowspan=2","rowspan=0")))
      assertFalse(body(bad+rows).contains("Total / Days:"))
  }

  @Test fun aColumnAlignedListRetainsLabelsAndRejectsChangedOrUnlabelledLayouts(){
    val url="https://riverlight.dev/directory"
    fun cells(key:String,date:String)="<span class='a'>$key</span><span class='b'>$date</span>"
    val head="<div>"+cells("Release version","Release date")+"</div>"
    val rows="<ol><li>"+cells("Riverlight 4.0.0","May 17, 2022")+"</li>"+
      "<li>"+cells("Riverlight 5.0.0","Mar. 4, 2025")+"</li></ol>"
    fun extract(html:String)=checkNotNull(PublicDocument.observe(PublicHit("",url),"<main>$html</main>"){}).hit.body
    val actual=extract(head+rows)
    assertTrue(actual,"Release version: Riverlight 5.0.0 | Release date: Mar. 4, 2025" in actual)
    assertEquals(setOf("2022-05-17"),ReleaseDates.published(ReleaseDates.section(actual,"Riverlight","4.0.0")))
    assertEquals(setOf("2025-03-04"),ReleaseDates.published(ReleaseDates.section(actual,"Riverlight","5.0.0")))
    for(broken in listOf(rows,head+rows.replaceFirst("class='a'","class='b'"),
        head+rows.replaceFirst("<li>","<li>another label"),head+rows.replaceFirst("<li>","<li><em>x</em>")))
      assertFalse(PublicTable.END in extract(broken))
  }

  @Test fun aVisibleReleaseHeadingCanQualifyAGenericDateWithoutGrantingMissingRows(){
    val rows="<tr><th>Date</th><th>Version</th></tr><tr><td>2023-02-12</td><td>2.5.0</td></tr>"
    val html="<h1>History of Daybreak Releases</h1><center><table>$rows</table></center>"
    val url="https://daybreak.dev/archive"
    fun read(raw:String)=checkNotNull(PublicDocument.observe(PublicHit("Not a release",url),raw){}).hit
    fun dates(raw:String)=ReleaseDates.published(ReleaseDates.section(read(raw).body,"Daybreak","2.5.0"))
    assertEquals(setOf("2023-02-12"),dates(html))
    assertTrue(dates(html.replace("Releases","Meetings")).isEmpty())
    assertTrue(dates(html.replace("Date","Last updated")).isEmpty())
    assertTrue(dates(html.replace("Releases","Planned Releases")).isEmpty())
    assertTrue(dates(html.replace("</h1>","</h1><h2>Other meetings</h2>")).isEmpty())
    val goal="请读 Daybreak 官网的发布历史 $url ，列出 2.5.0 和 2.5.8 的发布日期。"
    val q=PublicSearch.planned(GoalStep("search","网页","Daybreak releases","两次的发布日期"),goal)
    val shared=checkNotNull(SharedReadReview.create(listOf(q),goal))
    shared.reading(q,url)
    val long=read(html.replace("</table>","<tr><td>2022-02-11</td><td>1.0.0</td></tr>".repeat(150)+"</table>"))
    assertTrue(long.remainingText.isNotEmpty())
    val approved=checkNotNull(shared.select(q,long,{}){
      assertFalse(it,"1.0.0" in it)
      assertTrue(it,it.contains("\"supported\":[1]"))
      """{"supported":[1]}"""
    }?.accepted)
    val coverage=GoalEvidence(goal).apply{add(PublicPage(q.source,q.text,listOf(approved),
      selectedByModel=true,requiredSite=q.requiredSite))}.coverage()
    assertTrue(coverage.forPage(0).complete)
    assertFalse(coverage.forPage(1).complete)
    assertTrue(coverage.forPage(1).checks.none{it.value!=null})
  }
}
