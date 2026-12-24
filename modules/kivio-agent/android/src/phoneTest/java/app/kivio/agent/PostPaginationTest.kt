package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class PostPaginationTest {
  private val goal="在 X 上查 Mira 更新到什么版本了"
  private val viewport=listOf(0,0,480,900)
  private val spinner=ScreenLine("",220,800,260,840)
  private val field=Control(1,"Search X","EditText","search_src_text",false,"0 0 480 80","search")
  private val start=ObservedPage("com.twitter.android",9,listOf(field),listOf("Search X"),viewport=viewport)
  private val edit=Decision("type",1,"Mira update")
  private val card=listOf("@Mira","2h","Mira 发布了 v3.2.4，改进了侧栏分组。")
  private fun footer()=PostPagination().apply{observe("ProgressBar",emptyList(),true,spinner,viewport)}
  private fun results(row:List<String> = card)=start.copy(nodes=listOf(field.copy(context=edit.value)),
    text=row,rows=listOf(row),positions=row.mapIndexed{i,line->ScreenLine(line,10,100+i*60,450,145+i*60)},
    indicators=footer().indicators(),searchFeedback=SearchFeedback.LOADING)

  @Test fun onlyASingleBottomSpinnerInsideTheLastCollectionItemQualifies(){
    assertTrue(footer().indicators().isNotEmpty())
    for(box in listOf(spinner.copy(top=10,bottom=60),spinner.copy(top=0,bottom=900),
        spinner.copy(left=10,right=20),spinner.copy(bottom=935),spinner.copy(left=0,right=480))){
      val signal=PostPagination()
      signal.observe("ProgressBar",emptyList(),true,box,viewport)
      assertTrue(signal.indicators().isEmpty())
      assertTrue(footer().apply{observe("ProgressBar",emptyList(),true,box,viewport)}.indicators().isEmpty())
    }
    assertTrue(PostPagination().apply{observe("ProgressBar",emptyList(),false,spinner,viewport)}.indicators().isEmpty())
    assertTrue(footer().apply{observe("TextView",listOf("Loading"),false,spinner,viewport)}.indicators().isEmpty())
  }

  @Test fun toolbarOnlyResultsExposeAStandaloneEmptyOrLoadingBanner(){
    val title=field.copy(kind="tap",role="TextView",key="search_query",label="Mira")
    val top=Control(2,"Top","Tab","top",true,"0 90 210 152","tap")
    val latest=Control(3,"Latest","Tab","latest",false,"220 90 440 152","tap")
    val page=start.copy(nodes=listOf(title,top,latest))
    fun read(label:String,role:String="TextView",standalone:Boolean=true,box:ScreenLine=spinner,
             on:ObservedPage=page)=PostPagination().apply{
      observe(role,listOf(label),false,box,viewport,standalone)
    }.feedback(on)
    assertEquals(SearchFeedback.EMPTY,read("No results for “Mira”"))
    assertEquals(SearchFeedback.EMPTY,read("未找到“MiRa”的结果"))
    assertEquals(SearchFeedback.LOADING,read("正在搜索…"))
    assertEquals(SearchFeedback.LOADING,read("","ProgressBar"))
    assertEquals(SearchFeedback.UNKNOWN,read("No results for “Other”"))
    assertEquals(SearchFeedback.UNKNOWN,read("No results",standalone=false))
    assertEquals(SearchFeedback.UNKNOWN,read("No results",box=spinner.copy(top=22,bottom=40)))
    assertEquals(SearchFeedback.UNKNOWN,read("No results",on=page.copy(rows=listOf(card))))
    assertEquals(SearchFeedback.UNKNOWN,read("No results",on=page.copy(text=listOf("Log in"))))
    assertEquals(SearchFeedback.UNKNOWN,read("No results",on=page.copy(nodes=listOf(title,top))))
  }

  @Test fun newlyObservedPostCanBeCheckedOnBothDisplaysWithoutChangingTheRawSignal(){
    val raw=results()
    val visible=VisibleQuery(start,edit)
    val isolated=SearchEdit<Any>()
    assertEquals(raw,isolated.readable(raw,goal))
    assertTrue(isolated.dispatch(start,edit,goal,Any()){true})
    for(page in listOf(visible.readable(raw,goal),isolated.readable(raw,goal),visible.submitted().readable(raw,goal))){
      assertEquals(SearchFeedback.UNKNOWN,page.searchFeedback)
      assertEquals(mapOf(card.last() to "2h"),PostEvidence.evidence(page,goal))
    }
    assertEquals(SearchFeedback.LOADING,raw.searchFeedback)
    assertTrue(PostEvidence.evidence(raw,goal).isEmpty())
    val text=results(card.dropLast(1)+"Mira 新版改进了标签页分组。")
    val excerpt=visible.readable(text,goal)
    assertNotNull(PostExcerpt.read(excerpt,goal,false))
    assertTrue(PostEvidence.evidence(excerpt,goal).isEmpty())
  }

  @Test fun earlierBodiesUnrelatedOrIncompleteCardsAndForeignFieldsRemainLoading(){
    val page=results()
    val stale=VisibleQuery(start.copy(text=card),edit)
    assertSame(page,stale.readable(page,goal))
    val visible=VisibleQuery(start,edit)
    for(other in listOf(page.copy(window=101),page.copy(app="com.tencent.mobileqq"),
        page.copy(hasDraft=true),page.copy(blocked=true),page.copy(indicators=emptyMap()),
        page.copy(rows=emptyList()),page.copy(positions=emptyList()),
        page.copy(positions=page.positions.map{it.copy(bottom=850)}),
        page.copy(nodes=listOf(field.copy(context="Mira"))),
        results(listOf("@Other","2h","Other 发布了 v8.9.0。")),
        results(listOf("@Mira","2020-01-01",card.last())),results(listOf("@Mira",card.last())))){
      assertSame(other,visible.readable(other,goal))
    }
  }
}
