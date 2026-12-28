package app.kivio.agent

import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

/** In-memory address bytes and application-interceptor replies only. */
class PublicPageDnsTest {
  private val host="updates.publisher.dev"
  private fun ip(text:String)=InetAddress.getByAddress(text.split('.').map{it.toInt().toByte()}.toByteArray())
  private fun fixed(vararg ips:String)=object:Dns{
    override fun lookup(hostname:String)=ips.map(::ip)
  }
  private val answer=listOf(ip("1.1.1.1"))

  @Test fun pairedMobileVpnAnswersUsePublicRecordsButOtherLocalAddressesNeverLeaveTheDevice(){
    val v4=ip("198.18.2.17")
    val v6=InetAddress.getByName("fdfe:dcba:9876::211")
    val calls=mutableListOf<String>()
    fun lookup(vararg ips:InetAddress)=PublicPageDns.guarded(object:Dns{
      override fun lookup(hostname:String)=ips.toList()
    }){calls+=it;answer}.lookup(host)
    assertEquals(answer,lookup(v4,v6))
    assertEquals(answer,lookup(v6,v4))
    assertThrows(UnknownHostException::class.java){lookup(v6)}
    for(other in listOf("fdfe:dcba:9876:0:0:1::1","fd00::1","::1","10.0.0.1","1.1.1.1")){
      assertThrows(UnknownHostException::class.java){lookup(v4,v6,InetAddress.getByName(other))}
    }
    assertEquals(listOf(host,host),calls)
  }

  @Test fun onlyAnEntirelySyntheticAnswerCanUseTheSecondResolver(){
    val calls=mutableListOf<String>()
    fun lookup(vararg ips:String)=PublicPageDns.guarded(fixed(*ips)){calls+=it;answer}.lookup(host)
    assertEquals(answer,lookup("198.18.0.0","198.19.255.255"))
    assertEquals(listOf(ip("198.17.255.255"),ip("198.20.0.0")),lookup("198.17.255.255","198.20.0.0"))
    for(ips in listOf(emptyArray<String>(),arrayOf("10.0.0.1"),arrayOf("198.18.0.2","1.1.1.1"),
        arrayOf("198.19.0.2","192.168.1.2"),arrayOf("1.1.1.1","127.0.0.1"))){
      assertThrows(UnknownHostException::class.java){lookup(*ips)}
    }
    assertEquals(listOf(host),calls)
  }

  @Test fun invalidHostsNeverReachEitherResolverAndFallbackResultsAreGuardedAgain(){
    val never=object:Dns{override fun lookup(hostname:String):List<InetAddress> = error("unexpected lookup")}
    val guarded=PublicPageDns.guarded(never){error("unexpected fallback")}
    for(name in listOf("localhost","router.lan","127.0.0.1","bad..dev","$host/path","$host:443")){
      assertThrows(name,UnknownHostException::class.java){guarded.lookup(name)}
    }
    for(rows in listOf(emptyList(),listOf(ip("198.19.0.7")),answer+ip("169.254.169.254"))){
      assertThrows(UnknownHostException::class.java){PublicPageDns.guarded(fixed("198.18.1.1")){rows}.lookup(host)}
    }
  }

  @Test fun dohTransportAndTimeoutErrorsStayDistinctFromNonPublicAddress(){
    val timeoutDns=PublicPageDns.guarded(fixed("198.18.1.1")){throw java.io.InterruptedIOException("timeout")}
    assertThrows(java.io.InterruptedIOException::class.java){timeoutDns.lookup(host)}
    val failedDns=PublicPageDns.guarded(fixed("198.18.1.1")){throw UnknownHostException("doh 503")}
    val err=assertThrows(UnknownHostException::class.java){failedDns.lookup(host)}
    assertFalse(err is PublicDocument.NonPublicAddress)
    val blockedDns=PublicPageDns.guarded(fixed("198.18.1.1")){throw PublicDocument.NonPublicAddress()}
    assertThrows(PublicDocument.NonPublicAddress::class.java){blockedDns.lookup(host)}
  }

  private fun record(data:String,name:String=host,type:Int=1)="""{"name":"$name.","type":$type,"TTL":60,"data":"$data"}"""
  private fun response(records:String,question:String=host,ali:Boolean=false):String{
    val q="""{"name":"$question.","type":1}"""
    return """{"Status":0,"TC":false,"Question":${if(ali)q else "[$q]"},"Answer":[$records]}"""
  }

  @Test fun aliAndGoogleAcceptBoundARecordsAndCnameChainsWithoutNetworkAccess(){
    val alias="edge.publisher.dev"
    val direct=record("1.1.1.1")
    val aliased=listOf(record("$alias.",type=5),record("1.1.1.1",alias),record("1.1.1.1",alias)).joinToString(",")
    for(domestic in listOf(true,false)){
      val endpoint=if(domestic)"dns.alidns.com" else "dns.google"
      val body=response(if(domestic)direct else aliased,ali=domestic)
      val client=OkHttpClient.Builder().dns(fixed("198.19.2.3")).addInterceptor{chain->
        val request=chain.request()
        assertEquals("https://$endpoint/resolve?name=$host&type=A",request.url.toString())
        assertEquals("GET",request.method)
        assertNull(request.body)
        for(header in listOf("Cookie","Authorization","Referer"))assertNull(request.header(header))
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
          .body(body.toResponseBody()).build()
      }.build()
      try{
        assertEquals(answer,PublicPageDns.resolver(client,domestic){true}.lookup(host))
      }finally{
        client.dispatcher.executorService.shutdownNow()
        client.connectionPool.evictAll()
      }
    }
  }

  @Test fun noPartialAnswerSurvivesUnrelatedPrivateTruncatedOrMissingRecords(){
    val valid=record("1.1.1.1")
    for(raw in listOf("","{}",response(""),response(valid,"other.dev"),response(valid,"$host.bad"),
        response(valid).replace("\"TC\":false","\"TC\":true"),response(valid).replace("\"Status\":0","\"Status\":3"),
        response(record("1.1.1.1","unrelated.dev")),
        response(record("router.local.",type=5)+","+record("1.1.1.1","router.local")),
        response(record("alias.dev.",type=5)+","+record("$host.","alias.dev",5)+","+valid),
        response("$valid,"+record("10.0.0.8")),response(record("198.18.1.2")),response(record("127.0.0.1")),
        response(record("001.1.1.1")),response(record("1.2.3.256")),response(record("other.dev")))){
      assertTrue(raw,PublicPageDns.addresses(host,raw).isEmpty())
    }
  }
}
