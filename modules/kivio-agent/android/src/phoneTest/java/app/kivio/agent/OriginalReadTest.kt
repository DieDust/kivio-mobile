package app.kivio.agent

import java.io.EOFException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLHandshakeException
import kotlinx.coroutines.CancellationException
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test

class OriginalReadTest {
  private val host="aurorabay.dev"
  private val link="https://$host/visitor"
  private val prompt="Read the AuroraBay visitor guide $link and explain access."
  private val query=PublicLookup.Query("网页","site:$host AuroraBay visitor guide",objective="Check the visitor guide",
    posts=PublicLookup.PostAccess.DENIED,requireBody=true,requiredSite=host)
  private val body="<main>Visitors may walk the garden paths during opening hours.</main>"
  private val requests=CopyOnWriteArrayList<Request>()
  private val route=SearchRoute.global()
  private fun page(request:Request,code:Int=200,text:String=body,header:Pair<String,String>?=null)=
    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
      .apply{header?.let{header(it.first,it.second)}}.body(text.toResponseBody("text/html".toMediaType())).build()

  private fun execute(q:PublicLookup.Query=query,r:SearchRoute=route,limit:Long=16000L,
                      picks:List<PublicHit> =checkNotNull(r.originals(prompt,listOf(q))).single().hits,
                      check:()->Unit={},reply:(Request,Int)->Response):PublicPage{
    requests.clear()
    val client=OkHttpClient.Builder().addInterceptor{chain->
      val request=chain.request()
      requests.add(request)
      reply(request,requests.count{it.url==request.url})
    }.build()
    try{return PublicLookup(client,limit,r,check).readResults(q,picks)}
    finally{client.dispatcher.executorService.shutdownNow();client.connectionPool.evictAll()}
  }

  @Test fun onlyAnInterruptedBodyGetCanSpendOneReconnectAtTheSameDestination(){
    for(kind in listOf("eof","timeout","service","again")){
      val result=execute(r=SearchRoute.global()){req,n->
        when{
          kind=="again"->page(req,504)
          n==2->page(req)
          kind=="timeout"->throw SocketTimeoutException()
          kind=="service"->page(req,503)
          else->throw EOFException()
        }
      }
      assertEquals(kind,listOf(link,link),requests.map{it.url.toString()})
      assertTrue(requests.all{it.method=="GET" && it.header("Cookie")==null && it.header("Authorization")==null})
      assertEquals(kind,kind!="again",result.hasReadableContent)
      if(kind=="again")assertEquals(PublicLookup.Failure.DOCUMENT_TIMEOUT,result.readIssues[link])
      else assertTrue(result.readIssues.isEmpty())
    }
  }

  @Test(timeout=12000) fun realPeerClosingBeforeHeadersPermitsOneFreshOriginalGet(){
    // The fixture's client only contacts its own loopback server. Bind and
    // target IPv4 loopback explicitly so dual-stack localhost on Linux does
    // not postpone 127.0.0.1 in the fixture's RouteDatabase toward an unbound ::1.
    MockWebServer().use{server->
      server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
      server.enqueue(MockResponse().setHeader("Content-Type","text/html").setBody(body))
      val loopback=java.net.InetAddress.getByAddress(byteArrayOf(127,0,0,1))
      server.start(loopback,0)
      val fixture=OkHttpClient.Builder().retryOnConnectionFailure(false)
        .callTimeout(3,TimeUnit.SECONDS).build()
      try{
        val result=execute{request,_->
          require(request.url.toString()==link && request.method=="GET")
          val target=server.url(request.url.encodedPath).newBuilder().host("127.0.0.1").build()
          fixture.newCall(Request.Builder().url(target).build()).execute()
        }
        assertTrue("issues=${result.readIssues} unavailable=${result.unavailable}",result.hasReadableContent)
        assertEquals(2,server.requestCount)
        assertEquals(listOf(link,link),requests.map{it.url.toString()})
        repeat(2){assertEquals("/visitor",server.takeRequest(1,TimeUnit.SECONDS)?.path)}
      }finally{
        fixture.dispatcher.executorService.shutdownNow()
        fixture.connectionPool.evictAll()
      }
    }
  }

  @Test fun interruptedWrappedReadsRetainTheSameGrantAndOnlyOneReconnect(){
    for(failure in listOf(EOFException(),java.net.SocketException(),SocketTimeoutException())){
      val result=execute(r=SearchRoute.global()){request,index->
        if(index==1)throw java.io.IOException(java.io.IOException(failure))
        page(request)
      }
      assertTrue(result.hasReadableContent)
      assertEquals(listOf(link,link),requests.map{it.url.toString()})
      assertTrue(requests.all{it.method=="GET" && it.header("Cookie")==null && it.header("Authorization")==null})
    }
    val result=execute{_,_->throw java.io.IOException(EOFException())}
    assertEquals(2,requests.size)
    assertFalse(result.hasReadableContent)
  }

  @Test fun aNestedCloseCannotOverrideAPolicyProtocolOrIdentityFailure(){
    for(failure in listOf(SSLHandshakeException("test"),java.net.ProtocolException(),UnknownHostException(),
        PublicDocument.NonPublicAddress(),java.io.InterruptedIOException())){
      failure.initCause(EOFException())
      val result=execute(r=SearchRoute.global()){_,_->throw java.io.IOException(failure)}
      assertEquals(1,requests.size)
      assertFalse(result.hasReadableContent)
    }
    val unknown=execute{_,_->throw java.io.IOException("unexpected close")}
    assertFalse(unknown.hasReadableContent)
    assertEquals(1,requests.size)
  }

  @Test fun equivalentCoroutineWrappersDoNotChangeTheRetryDecision(){
    val closed=EOFException().apply{initCause(EOFException())}
    val result=execute(r=SearchRoute.global()){request,n->if(n==1)throw closed else page(request)}
    assertTrue(result.hasReadableContent)
    assertEquals(2,requests.size)
    val unsafe=EOFException().apply{initCause(SSLHandshakeException("test"))}
    assertFalse(execute{_,_->throw unsafe}.hasReadableContent)
    assertEquals(1,requests.size)
  }

  @Test fun retryDoesNotTurnAnAccessOrIdentityFailureIntoANewRequest(){
    for(kind in listOf("identity","dns","blocked","signin","refused","missing","quota","challenge","later","redirect")){
      val result=execute(r=SearchRoute.global()){req,_->when(kind){
        "identity"->throw SSLHandshakeException("test")
        "dns"->throw UnknownHostException()
        "blocked"->throw PublicDocument.NonPublicAddress()
        "signin"->page(req,401)
        "refused"->page(req,403)
        "missing"->page(req,404)
        "quota"->page(req,429)
        "challenge"->page(req,200,"<main><form id=challenge-form>one more step</form></main>")
        "later"->page(req,503,header="Retry-After" to "120")
        else->page(req,302,header="Location" to "https://different.dev/visitor")
      }}
      assertEquals(kind,listOf(link),requests.map{it.url.toString()})
      assertFalse(result.hasReadableContent)
    }
  }

  @Test fun directoryAndRetriesShareOneWindowWithoutLosingTheOriginalReceipt(){
    val result=execute{req,n->when{
      req.url.toString()==link && n==1->throw SocketTimeoutException()
      req.url.toString()==link->page(req,301,header="Location" to "/visitor/")
      else->page(req,502)
    }}
    assertEquals(listOf(link,link,"$link/"),requests.map{it.url.toString()})
    assertEquals(setOf(link),result.readIssues.keys)
    assertFalse(result.hasReadableContent || route.canExtract(link))
  }

  @Test fun indexedDocumentsRetainTheirAlternativeAndNeverReplayTheSuccessfulSibling(){
    val q=PublicLookup.Query("网页","Coastal path",objective="Public guide",requireBody=true,indexTerms="Coastal path")
    val first=PublicHit("Coastal map",link)
    val second=PublicHit("Coastal guide","https://beachpath.dev/guide")
    val picks=listOf(first,second)
    route.remember(picks)
    route.fromExa(listOf(first))
    val result=execute(q,picks=picks){req,_->if(req.url.host==host)throw SocketTimeoutException() else page(req)}
    assertEquals(2,requests.size)
    assertEquals(mapOf(link to PublicLookup.Failure.DOCUMENT_TIMEOUT),result.readIssues)
    assertTrue(route.canExtract(link))
    assertEquals(listOf(second.url),result.hits.filter{it.body.isNotBlank()}.map{it.url})
  }

  @Test fun aStopDuringAnEarlyFailureAndAnExhaustedBudgetBothSuppressTheSecondGet(){
    val sent=CountDownLatch(1)
    assertThrows(CancellationException::class.java){
      execute(check={if(sent.await(0,TimeUnit.MILLISECONDS))throw CancellationException()}){
        _,_->sent.countDown();throw EOFException()
      }
    }
    assertEquals(1,requests.size)
    val result=execute(limit=180){_,_->throw SocketTimeoutException()}
    assertTrue(requests.size<=1)
    assertFalse(result.hasReadableContent)
    assertEquals(PublicLookup.Failure.DOCUMENT_TIMEOUT,result.readIssues[link])
  }
}
