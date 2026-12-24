package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SourcePresentationTest {
  private val link="https://github.com/example/Acme/releases/tag/v4.3.21"
  private fun release():PublicHit{
    val row=JSONObject().put("draft",false).put("prerelease",false).put("tag_name","v4.3.21")
      .put("html_url",link).put("published_at","2025-10-11T14:38:15Z")
      .put("body","## Features\nA better menu with new themes. "+"Other notes. ".repeat(30))
    return PublicDocument.release("example/Acme",row.toString())!!.hit
  }
  private fun read(hit:PublicHit,short:Boolean)=TaskSources.collect(GoalEvidence().apply{
    add(PublicPage("网页","Acme version changelog",listOf(hit)))
  },versionOnly=short)

  @Test fun versionHasAShortBilingualReceiptWithoutClippingTheEvidence(){
    val result=read(release(),true)
    val roundTrip=TaskSources.restore(JSONObject(result.attach(JSONObject()).toString()))
    assertEquals("网页 · Acme 当前版本 4.3.21 · 2025-10-11 发布\n$link",roundTrip.report("",false))
    assertEquals("Web · Acme · Current version 4.3.21 · Released 2025-10-11\n$link",roundTrip.report("",true))
    assertTrue(roundTrip.text.contains("new themes"))
    assertTrue(read(release(),false).report("",false).contains("new themes"))
    assertTrue(read(release().copy(release=null),true).report("",true).contains("new themes"))
    assertTrue(ReleaseEvidence.wantsChanges("What version is it, and what's new?"))
    assertTrue(ReleaseEvidence.wantsChanges("看一下具体版本号和更新内容"))
    assertFalse(ReleaseEvidence.wantsChanges("看看 Acme 更新到什么版本了，网上搜一下，还有 X 上找一下"))
  }
  @Test fun aCardOnlyOwnsItsIdenticalLastQuestion(){
    val ready=read(release(),true)
    val help="Which source should I read next?"
    val verified="Earlier app result"
    for(english in listOf(true,false)){
      val full=ready.report("$verified\n$help",english)
      val short=ready.reviewBody("$verified\n$help",help,english)
      assertEquals(full,short+"\n"+help)
      assertTrue(verified in short && link in short && help !in short)
      assertEquals(ready.report("",english),ready.reviewBody(help,help,english))
      assertEquals(full,ready.reviewBody("$verified\n$help","read next?",english))
      assertEquals(ready.report("$help\n$verified",english),ready.reviewBody("$help\n$verified",help,english))
    }
  }
}
