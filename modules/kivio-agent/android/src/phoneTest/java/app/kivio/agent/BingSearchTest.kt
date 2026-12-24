package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class BingSearchTest{
  private fun results(list:String,query:String="Mira browser")=
    BingSearch.results("""<ol id="b_results">$list</ol>""",query)
  private fun row(url:String,title:String="Mira",preview:String="result")="""
    <li class=b_algo><div class=b_algoheader><a href="$url"><h2>$title</h2></a></div>
    <div class=b_caption><p class=b_lineclamp3>$preview</p></div></li>"""
  @Test fun twoObservedLayoutsKeepEachSnippetAttachedToItsOwnResult(){
    val hits=results(row("https://mira.dev/help?utm_source=campaign","Mira <strong>Browser</strong>","Read this first")+
      """<li class=b_algo><h2><a href="https://docs.mira.dev/changelog">Updates</a></h2>
      <div class=b_caption><p>Second result</p></div></li>"""+
      row("https://mira.dev/help","Duplicate","Third result")+
      """<li class="b_algo b_ad"><h2><a href="https://sponsor.mira.dev/">Ad</a></h2></li>""")
    assertEquals(listOf(PublicHit("Mira Browser","https://mira.dev/help","Read this first"),
      PublicHit("Updates","https://docs.mira.dev/changelog","Second result")),hits)
    assertFalse(PublicPage("网页","Mira",hits).verified)
  }
  @Test fun noWrappersAdsPrivatePathsOrCrossPlatformAnswers(){
    val invalid=listOf("https://cn.bing.com/ck/a?target=ignored","http://mira.dev","https://mira.dev:8200/",
      "https://mira.dev/login","https://mira.dev/?token=x","https://127.0.0.1/","https://u@private.dev/",
      "https://x.com/mira","https://bing.com/help","https://mira.dev/secret","https://docs.mira.dev/file.apk")
    assertTrue(results(invalid.joinToString(""){row(it)}).isEmpty())
    val hits=results(row("https://mira.dev/")+row("https://twitter.com/mira/status/123?s=1"),"site:x.com Mira")
    assertEquals(listOf("https://x.com/mira/status/123"),hits.map{it.url})
    assertTrue(results("<li class=b_no>No results</li>").isEmpty())
    assertThrows(PublicWeb.Unreadable::class.java){results("<li class=b_algo>Changed layout</li>")}
    assertThrows(PublicWeb.Unreadable::class.java){results("<div class=b_ans>"+row("https://mira.dev")+"</div>")}
  }
  @Test fun challengeOrLoginIsNotAnEmptySuccessfulPage(){
    for(page in listOf("<title>安全验证</title>","<form id=challenge-form></form>","<h1>Verify you are human</h1>")){
      assertEquals(PublicLookup.Failure.CHALLENGE,
        assertThrows(PublicWeb.Unreadable::class.java){BingSearch.results(page,"a")}.failure)
    }
    assertEquals(PublicLookup.Failure.LOGIN_REQUIRED,assertThrows(PublicWeb.Unreadable::class.java){
      BingSearch.results("<title>请登录</title>","a")
    }.failure)
  }
  @Test fun anOptionalAccountLinkDoesNotTurnZeroMatchesIntoARefusal(){
    val page="<div id=b_header><a href='/login'>Sign in</a></div><ol id=b_results><li class=b_no>No results</li></ol>"
    assertTrue(BingSearch.results(page,"one").isEmpty())
    assertEquals(PublicLookup.Failure.LOGIN_REQUIRED,assertThrows(PublicWeb.Unreadable::class.java){
      BingSearch.results(page+"<main>Sign in to continue</main>","one")
    }.failure)
    assertEquals(PublicLookup.Failure.BLOCKED,assertThrows(PublicWeb.Unreadable::class.java){
      BingSearch.results(page+"<main>Access denied</main>","one")
    }.failure)
  }
  @Test fun onlySameQueryCanonicalizationIsAllowed(){
    val initial=BingSearch.url("Mira browser","w")
    val canonical=initial.newBuilder().addQueryParameter("rdr","1").build()
    assertEquals("Mira browser",canonical.queryParameter("q"))
    assertEquals(canonical,BingSearch.canonical(initial,canonical.toString()))
    for(change in listOf(canonical.toString()+"&q=other",canonical.toString()+"&new=1",canonical.toString()+"#fragment",
      canonical.toString().replace("https:","http:"),canonical.toString().replace("cn.bing.com","redirect.test"),
      canonical.toString().replace("cn.bing.com","name@cn.bing.com"),"/search?q=other&rdr=1","/challenge"))
      assertNull(BingSearch.canonical(initial,change))
  }
}
