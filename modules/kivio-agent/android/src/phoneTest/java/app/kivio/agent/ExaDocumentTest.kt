package app.kivio.agent

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExaDocumentTest {
  private val url="https://docs.mira.dev/changelog/native"
  private val hit=PublicHit("Exa · Mira","$url","Exa 摘要 · Preview of 9.8.7")
  private val title="Mira Browser | Mira Help Center"
  private val footer="[Showing characters 0 to 3498. Call web_fetch_exa with this URL and offset=3498 to read more.]"
  private val body="$title\n\n# Mira Browser\n\n## v2.4.1\n\n- Improved tab loading.\n\n$footer"
  private fun document(value:String=body,link:String=url)="# $title\nURL: $link\n\n$value"
  private fun block(text:String)=JSONObject().put("type","text").put("text",text)
    .put("_meta",JSONObject().put("searchTime",11.04).put("text","Not part of the page"))
  private fun rpc(vararg parts:JSONObject)=JSONObject().put("id",1).put("jsonrpc","2.0")
    .put("result",JSONObject().put("content",JSONArray(parts.toList()))).toString()
  private fun parse(text:String)=ExaDocument.parse(hit,rpc(block(text)))

  @Test fun singleDocumentWorksForJsonAndSseWithoutPromotingThePreviewOrInferringAVersion(){
    val message=rpc(block(document().replace("\n","\r\n")))
    for(raw in listOf(message,"event: message\r\ndata: $message\r\n\r\n")){
      val page=checkNotNull(ExaDocument.parse(hit,raw))
      assertEquals(url,page.url)
      assertTrue(page.body.startsWith("Exa 提取的网页正文（可能缓存）"))
      assertTrue("v2.4.1" in page.body && "Improved tab loading." in page.body)
      for(extra in listOf("9.8.7","Showing characters","web_fetch_exa","offset=","Not part of the page","已读原文"))
        assertFalse(extra,extra in page.body)
      assertTrue(page.snippet.isEmpty())
      assertNull(page.currentVersion)
      assertNull(page.listedVersion)
      assertNull(page.release)
    }
    assertTrue(checkNotNull(parse(document("1 USD = 7.12 CNY"))).body.endsWith("7.12 CNY"))
    assertTrue(checkNotNull(parse(document("这是简短的正文内容。"))).body.endsWith("这是简短的正文内容。"))
    assertTrue(checkNotNull(parse(document("文".repeat(5000)))).body.length<=3200)
  }

  @Test fun optionalPublicationFieldsAndPrintedPageBreaksKeepReadableContinuations(){
    val date="Published: 2025-10-09"
    val author="Author: Editor"
    fun formatted(meta:String,value:String)="# $title\nURL: $url\n$meta\n\n$value"
    val article="Opening paragraph.\n"+"more prose ".repeat(350)+"\u000CClosing section."
    for(meta in listOf(date,author,"$date\n$author")){
      val result=checkNotNull(parse(formatted(meta,article)))
      assertTrue("Opening paragraph." in result.body)
      assertTrue(result.remainingText.endsWith("Closing section."))
      assertFalse("Editor" in result.body || "2025-10-09" in result.body)
    }
    for(meta in listOf("$date\n$date","$author\n$author","$date\nURL: $url","Highlights: text","Source: Other"))
      assertNull(parse(formatted(meta,article)))
    for(value in listOf("403 Forbidden","Sign in to read",article+"\u000CURL: $url",article+"\u0000data"))
      assertNull(parse(formatted(date,value)))
    assertNull(parse(formatted(date,"")))
  }

  @Test fun duplicateAndMixedBlocksAreRejectedEvenWhenTheSecondHeaderIsPastTheExcerpt(){
    val first=block(document())
    assertNull(ExaDocument.parse(hit,rpc(first,first)))
    assertNull(ExaDocument.parse(hit,rpc(first,JSONObject().put("type","image"))))
    assertNull(ExaDocument.parse(hit,rpc(first.put("type","resource"))))
    for(link in listOf(url,"https://other.dev/notes")){
      assertNull(parse(document()+"\n\n"+document(link=link)))
      assertNull(parse(document("x".repeat(4800))+"\n\n"+document(link=link)))
    }
    assertNull(parse(document(body.replace("offset=3498","offset=3499"))))
    assertNull(parse(document("Read more using web_fetch_exa with offset=12.")))
  }

  @Test fun onlyTheExactPreviouslyDiscoveredPublicUrlCanOwnARead(){
    for(link in listOf("$url/","$url?utm_source=test","$url#notes","https://other.dev/","$url ")){
      assertNull(parse(document(link=link)))
    }
    for(link in listOf("https://exa.ai/news","https://mcp.exa.ai/","http://mira.dev/notes",
        "https://127.0.0.1/","https://docs.mira.dev/login","$url?utm_source=test")){
      assertNull(ExaDocument.parse(hit.copy(url=link),rpc(block(document(link=link)))))
    }
    assertNull(ExaDocument.parse(hit.copy(label="Other provider"),rpc(block(document()))))
    assertNull(ExaDocument.parse(hit.copy(currentVersion="9.8.7"),rpc(block(document()))))
    assertNull(parse("Title: $title\nURL: $url\n\n$body"))
    assertNull(parse("# $title\nAuthor: Other\nURL: $url\n\n$body"))
  }

  @Test fun providerTextMetadataHeadingsRedirectsAndAccessScreensAreNotDocuments(){
    for(text in listOf("",title,"$title\n# Mira\n## v2.4.1","$title\n\n$footer",
        "Author: Mira\nPublished: 2026-12-24\nUpdated: today","Highlights:\nSnippet text only",
        "Metadata: 5 results", "Summary: A second preview","Read more","https://docs.mira.dev/",
        "Redirecting to https://other.dev/","301 Moved Permanently","<meta http-equiv=refresh>text",
        "Sign in to read the full page","Please verify you are human","Security check","验证码",
        "Failed to fetch URL","Error: unreadable","403 Forbidden","<script>text</script>",
        "<input type=password>Login","<h1>Title</h1><nav>Menu only</nav>")){
      assertNull(text,parse(document(text)))
    }
    assertNull(parse(document().replaceFirst(title,"Access denied")))
    val failed=JSONObject(rpc(block(document())))
    failed.getJSONObject("result").put("isError",true)
    assertThrows(PublicWeb.Unreadable::class.java){ExaDocument.parse(hit,failed.toString())}
  }
}
