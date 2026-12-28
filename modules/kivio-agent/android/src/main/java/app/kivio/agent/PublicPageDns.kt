package app.kivio.agent

import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Some mobile VPNs answer every public hostname with a synthetic address
 * in 198.18.0.0/15, sometimes paired with a synthetic IPv6 address.
 * Never connect to either address. For public web results and publishers
 * explicitly named in a public read, ask for A records over HTTPS, then apply
 * the same address policy at socket resolution. No paths, search terms,
 * credentials or cookies go to the resolver.
 */
internal object PublicPageDns {
  private fun syntheticV4(ip:InetAddress):Boolean{
    val bytes=ip.address
    return bytes.size==4 && bytes[0].toInt() and 255==198 && bytes[1].toInt() in 18..19
  }

  // Only recognize the paired fake-IP pool fdfe:dcba:9876::/96.
  // A ULA by itself, another prefix, or a mixed answer is never a reason
  // to send a name to an external resolver.
  private fun pairedV6(ip:InetAddress):Boolean{
    val bytes=ip.address
    return bytes.size==16 && syntheticPrefix.indices.all{bytes[it]==syntheticPrefix[it]}
  }
  private val syntheticPrefix=byteArrayOf(-3,-2,-36,-70,-104,118,0,0,0,0,0,0)

  fun guarded(system:Dns,resolve:(String)->List<InetAddress>):Dns =
    PublicDocument.guardedDns(object:Dns{
      override fun lookup(hostname:String):List<InetAddress>{
        val local=system.lookup(hostname)
        if(local.none(::syntheticV4) || !local.all{syntheticV4(it) || pairedV6(it)})return local
        AgentTiming.SEARCH_PUBLIC_RESOLVE.mark()
        return try{resolve(hostname)}catch(e:PublicDocument.NonPublicAddress){throw e}
          catch(e:java.io.InterruptedIOException){throw e}
          catch(e:UnknownHostException){throw e}
          catch(_:Exception){throw UnknownHostException("Public DNS lookup failed")}
      }
    })

  fun addresses(host:String,raw:String):List<InetAddress>{
    if(!PublicDocument.publicHost(host) || raw.length !in 1..16384)return emptyList()
    val reply=try{JSONObject(raw)}catch(_:org.json.JSONException){return emptyList()}
    if(reply.optInt("Status",-1)!=0 || reply.optBoolean("TC"))return emptyList()
    val question=when(val q=reply.opt("Question")){
      is JSONArray->if(q.length()==1)q.optJSONObject(0) else null
      is JSONObject->q
      else->null
    }?:return emptyList()
    fun name(row:JSONObject)=row.optString("name").removeSuffix(".").lowercase()
    if(name(question)!=host || question.optInt("type")!=1)return emptyList()
    val answers=reply.optJSONArray("Answer")?:return emptyList()
    if(answers.length() !in 1..32)return emptyList()
    val names=mutableSetOf(host)
    val found=mutableListOf<InetAddress>()
    for(i in 0 until answers.length()){
      val row=answers.optJSONObject(i)?:return emptyList()
      if(name(row) !in names)return emptyList()
      val data=row.optString("data")
      when(row.optInt("type")){
        5->{
          val alias=data.removeSuffix(".").lowercase()
          if(!PublicDocument.publicHost(alias) || !names.add(alias))return emptyList()
        }
        1->{
          // Parse only canonical decimal IPv4 literals. Never resolve a
          // second hostname supplied as record data.
          val parts=data.split('.')
          if(parts.size!=4)return emptyList()
          val bytes=parts.map{part->
            val n=part.toIntOrNull()?:return emptyList()
            if(n !in 0..255 || n.toString()!=part)return emptyList()
            n.toByte()
          }.toByteArray()
          val ip=InetAddress.getByAddress(host,bytes)
          if(!PublicDocument.publicAddress(ip))return emptyList()
          found+=ip
        }
        else->return emptyList()
      }
    }
    return found.distinct().take(4)
  }

  fun resolver(client:OkHttpClient,domestic:Boolean,live:()->Boolean):Dns{
    val endpoint=(if(domestic)"https://dns.alidns.com/resolve" else "https://dns.google/resolve").toHttpUrl()
    val http=client.newBuilder().callTimeout(2200,TimeUnit.MILLISECONDS).build()
    return guarded(client.dns){name->
      if(!live())throw UnknownHostException()
      val url=endpoint.newBuilder().addQueryParameter("name",name).addQueryParameter("type","A").build()
      val request=Request.Builder().url(url).header("Accept","application/dns-json, application/json").build()
      http.newCall(request).execute().use{response->
        if(response.code!=200 || !live())throw UnknownHostException()
        val stream=checkNotNull(response.body).source()
        if(stream.request(16385))throw UnknownHostException()
        addresses(name,stream.readUtf8()).ifEmpty{throw PublicDocument.NonPublicAddress()}
      }
    }
  }
}
