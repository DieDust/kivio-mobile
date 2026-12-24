package app.kivio.transport

import java.net.Inet4Address
import java.net.InetAddress

/** Numeric addresses only. DNS-SD supplies hints, never a trusted route. */
internal data class LanAddress private constructor(val ip:Inet4Address, val port:Int) {
  val address get()=ip.hostAddress+":"+port
  fun sameSubnet(local:InetAddress,prefix:Int):Boolean {
    if(local !is Inet4Address || local==ip || prefix !in 1..31)return false
    val a=local.address
    val b=ip.address
    for(i in 0 until prefix){
      val bit=1 shl (7-i%8)
      if((a[i/8].toInt() xor b[i/8].toInt()) and bit!=0)return false
    }
    if(prefix==31)return true
    // Exclude subnet and broadcast addresses.
    fun all(one:Boolean)=(prefix..31).all{
      ((b[it/8].toInt() and (1 shl (7-it%8)))!=0)==one
    }
    return !all(true) && !all(false)
  }

  companion object {
    private val address=Regex("""([0-9]{1,3}(?:\.[0-9]{1,3}){3}):([1-9][0-9]{0,4})""")
    fun of(ip:InetAddress?,port:Int):LanAddress? {
      if(ip !is Inet4Address || !ip.isSiteLocalAddress || port !in 1..65535)return null
      return LanAddress(ip,port)
    }
    fun parse(raw:String):LanAddress? {
      val parts=address.matchEntire(raw)?.groupValues?:return null
      val bytes=parts[1].split('.').map{
        val n=it.toInt()
        if(n>255 || it!=n.toString())return null
        n.toByte()
      }.toByteArray()
      return of(InetAddress.getByAddress(bytes),parts[2].toInt())
    }
  }
}
