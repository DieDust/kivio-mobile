package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** No network, device, account, parent prompt or live provider. */
class ResearchReviewTest {
  private val query=PublicLookup.Query("网页","Ardia latest version",true,PublicLookup.PostAccess.DENIED)
  private val excerpt="Ardia v2.10.3-beta.4 now supports dark pages."
  private val text="Latest preview. $excerpt Other changes are listed below."
  private val article=PublicHit("Ardia preview","https://ardia.dev/releases","Stale summary v1.0.0",text)
  private val snippet=PublicHit("Unverified title","https://other.dev/article","Ardia v9.9.9 was announced.")
  private val page=PublicPage(query.source,query.text,listOf(snippet,article))
  private fun reply(answer:String="v2.10.3-beta.4",source:Int=2,quote:String=excerpt)=
    JSONObject().put("answer",answer).put("source",source).put("quote",quote).toString()
  private fun retry(value:String)=JSONObject().put("retry",true).put("query",value).toString()
  private fun accept(raw:String=reply(),from:PublicPage=page)=ResearchReview.accept(query,from,true,raw)

  @Test fun sendOnlyBoundedPublicExtractsWithStableNumbers(){
    val sensitive=article.copy(label="DO_NOT_SEND_TITLE",body="$text @smith alice@private.dev https://private.dev/owner")
    val records=listOf(snippet,sensitive,article.copy(body="username: PrivateName"),article.copy(url="https://x.com/user/status/22"))
    val wire=ResearchReview.input(query,page.copy(hits=records,unavailable="PRIVATE_ERROR"),true)
    val json=JSONObject(wire)
    assertEquals(query.text,json.getString("query"))
    assertTrue(json.getBoolean("latest"))
    assertTrue(json.getBoolean("requestVersion"))
    assertFalse(json.getBoolean("canVerify"))
    for(secret in listOf("DO_NOT_SEND_TITLE","PRIVATE_ERROR","Stale summary","smith","alice","private.dev",
        "https","PrivateName","Unverified title","x.com","username:")){
      assertFalse(secret,wire.contains(secret))
    }
    val sources=json.getJSONArray("sources")
    assertEquals(2,sources.length())
    assertEquals(2,sources.getJSONObject(0).getInt("source"))
    assertTrue(sources.getJSONObject(0).getString("body").contains(excerpt))
    assertFalse(sources.getJSONObject(0).has("snippet"))
    assertEquals(1,sources.getJSONObject(1).getInt("source"))
    assertEquals(snippet.snippet,sources.getJSONObject(1).getString("snippet"))
    assertFalse(sources.getJSONObject(1).has("body"))
  }

  @Test fun anAcceptedAnswerReturnsOnlyTheOriginalPassageAndLocalCitation(){
    val result=checkNotNull(accept())
    assertEquals(page.copy(hits=listOf(article.copy(snippet="",body=excerpt))),result)
    assertTrue(result.verified)
    assertTrue(result.render(1200).contains(article.url))
    assertFalse(result.render(1200).contains("Stale summary"))
    assertEquals(text,page.hits[1].body)
  }

  @Test fun neverAdoptGuessedSourcesOrRewriteTheSourceWithGeneratedText(){
    for(raw in listOf("not json","{}","[]",reply()+"{}",reply(source=0),reply(source=1),reply(source=3),
      reply(answer="Ardia v8.1.0"),reply(answer="v2.10.3"),reply(quote="Ardia v2.10.3-beta.4 was announced."),
      reply(quote=snippet.snippet,answer="v9.9.9"),reply(quote="Stale summary v1.0.0",answer="v1.0.0"),
      reply(answer="v2.10.3",quote="Ardia v2.10.3"),retry("Ardia release notes"),
      JSONObject(reply()).put("url","https://other.dev/").toString(),JSONObject(reply()).put("source","2").toString())){
      assertNull(raw,accept(raw))
    }
    assertNull(accept(from=page.copy(unavailable="Could not verify the latest release")))
    assertNull(accept(from=page.copy(hits=listOf(snippet))))
    val conflict=article.copy(url="https://other.dev/releases",body="Ardia v4.1.2 is the latest release.")
    for(hits in listOf(listOf(conflict,article),listOf(snippet,article.copy(body=text+" "+conflict.body)))){
      val disputed=page.copy(hits=hits)
      assertNull(accept(from=disputed))
      assertFalse(JSONObject(ResearchReview.input(query,disputed,true)).getBoolean("canVerify"))
    }
  }

  @Test fun featureTextCanAnswerAChangelogButNeverARequestForAVersion(){
    val q=query.copy(text="Ardia release notes",latest=false)
    val body="Ardia added a dark mode and improved startup."
    val from=PublicPage(q.source,q.text,listOf(article.copy(body=body)))
    val exact=reply("a dark mode",1,body)
    assertNotNull(ResearchReview.accept(q,from,false,exact))
    assertNull(ResearchReview.accept(q,from,true,exact))
    assertNull(ResearchReview.accept(q,from,false,reply("added remote sync",1,body)))
    for(line in listOf("Ardia supports Android 14.1","Ardia rating 4.8","Ardia released on 2026.12.23")){
      val data=from.copy(hits=listOf(article.copy(body=line)))
      assertNull(ResearchReview.accept(q,data,true,reply(line.substringAfterLast(' '),1,line)))
    }
  }

  @Test fun unverifiableLookupsCanAskForARewordingWithoutGrantingOtherAccess(){
    val empty=page.copy(hits=emptyList())
    assertEquals(0,JSONObject(ResearchReview.input(query,empty,true)).getJSONArray("sources").length())
    for(next in listOf("Ardia release notes","Ardia 官方更新","Ardia GitHub releases")){
      assertEquals(query.copy(text=next),ResearchReview.refine(query,empty,retry(next)))
    }
    val zh=query.copy(text="飞书 版本号",latest=false,posts=PublicLookup.PostAccess.EXPLICIT)
    assertEquals(zh.copy(text="飞书 更新日志"),ResearchReview.refine(zh,empty.copy(term=zh.text),retry("飞书 更新日志")))
    val newer=zh.copy(text="飞书 最新版本")
    assertNull(ResearchReview.refine(newer,empty.copy(term=newer.text),retry("另一个产品 最新版本")))
    for(next in listOf(query.text,"ARDIA    latest version","Unrelated release","ArdiaOther","latest updates",
      "Ardia @person","Ardia 版本 12345678","Ardia 官网 https://unrelated.dev","Ardia other.dev",
      "site:other.dev Ardia","Ardia X","Ardia Twitter","Ardia 去推特查","Ardia 99.12.8","Ardia 密码",
      "Ardia 账号: Person","Ardia 账号 个人昵称","Ardia\nupdate","Ardia token")){
      assertNull(next,ResearchReview.refine(query,empty,retry(next)))
    }
    for(raw in listOf(reply(),"""{"retry":"true","query":"Ardia notes"}""",
      """{"retry":true,"query":"Ardia notes","latest":false}""",retry("Ardia notes")+"{}")){
      assertNull(raw,ResearchReview.refine(query,empty,raw))
    }
  }

  @Test fun theModelSeesBoundedFailureCodesAndAnAccessBarrierClosesTheProvider(){
    val empty=page.copy(hits=emptyList())
    val cases=mapOf("" to "NO_HITS","超时" to "TIMEOUT","访问受限" to "BLOCKED",
      "搜索网站要求人工验证" to "CHALLENGE","搜索网站要求登录或限制访问" to "LOGIN_REQUIRED",
      "搜索服务未返回结果（HTTP 202）" to "SEARCH_INCOMPLETE","PRIVATE_ERROR" to "UNAVAILABLE")
    for((reason,expected) in cases){
      val input=empty.copy(unavailable=reason)
      val wire=ResearchReview.input(query,input,true)
      assertEquals(expected,JSONObject(wire).getString("outcome"))
      assertFalse(wire.contains("PRIVATE_ERROR"))
      if(expected in setOf("BLOCKED","CHALLENGE","LOGIN_REQUIRED","SEARCH_INCOMPLETE"))
        assertNull(ResearchReview.refine(query,input,retry("Ardia release notes")))
    }
  }

  @Test fun aNewQualifierNeedsPublicSupportAndMayNotReplaceTheSubject(){
    val q=query.copy(text="Ardia 最新版本 更新日志")
    val a=PublicHit("Ardia","https://example.org/versions","Ardia supports macOS")
    val b=PublicHit("Ardia","https://example.org/notes","适用于 macOS 的版本说明")
    val material=page.copy(term=q.text,hits=listOf(a,b))
    val text="Ardia macOS latest release notes changelog"
    assertEquals(q.copy(text=text),ResearchReview.refine(q,material,retry(text)))
    assertNull(ResearchReview.refine(q,material.copy(hits=listOf(a)),retry(text)))
    assertNull(ResearchReview.refine(q,material.copy(hits=listOf(a,a)),retry(text)))
    assertNull(ResearchReview.refine(q,material,retry("macOS latest release")))
    assertNull(ResearchReview.refine(q,material,retry("Ardia AnotherBrand latest release")))
    assertNull(ResearchReview.refine(q,material,retry("Ardia macOS release 4.8")))
  }

  @Test fun wrongTaskOrProviderCannotSupplyTheChildsContext(){
    for(q in listOf(query.copy(source="GitHub"),query.copy(posts=PublicLookup.PostAccess.REQUIRED_X),
      query.copy(text="Ardia @private"),query.copy(text="Ardia site:x.com"),query.copy(text="Ardia 聊天记录"))){
      val matching=page.copy(source=q.source,term=q.text)
      assertTrue(ResearchReview.input(q,matching,true).isEmpty())
      assertNull(ResearchReview.refine(q,matching,retry("Ardia latest")))
      assertNull(ResearchReview.accept(q,matching,true,reply()))
    }
    for(stale in listOf(page.copy(term="Another lookup"),page.copy(source="GitHub"))){
      assertTrue(ResearchReview.input(query,stale,true).isEmpty())
      assertNull(ResearchReview.refine(query,stale,retry("Ardia release notes")))
      assertNull(accept(from=stale))
    }
  }
}
