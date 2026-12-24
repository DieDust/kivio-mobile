package app.kivio.transport

import java.net.InetAddress
import org.junit.Assert.*
import org.junit.Test

class LanAddressTest {
  private fun ip(s:String)=InetAddress.getByName(s)
  @Test fun acceptsOnlyLiteralLanOrigins(){
    for(address in listOf("10.0.2.2:3773","192.168.1.7:80","172.16.0.3:443","172.31.0.7:65535")){
      val parsed=checkNotNull(LanAddress.parse(address))
      assertEquals(address,parsed.address)
    }
    for(address in listOf("127.0.0.1:3773","169.254.169.254:80","172.32.9.1:80","10.0.0.256:3773",
        "192.168.1.1:0","192.168.1.1:65536","192.168.1.1:0080","010.0.0.1:80","bad:3773",
        "10.0.2.2:80/#pair=injected","10.0.2.2:80?token=secret","10.0.2.2:80@other.invalid","10.0.2.2:80\n")){
      assertNull(LanAddress.parse(address))
    }
  }
  @Test fun requireMatchingNetworkAndRejectBroadcastLocalAndNetworkAddresses(){
    val host=checkNotNull(LanAddress.parse("10.0.2.2:3773"))
    assertTrue(host.sameSubnet(ip("10.0.2.16"),24))
    assertFalse(host.sameSubnet(ip("10.0.2.2"),24))
    assertFalse(host.sameSubnet(ip("10.0.2.17"),28))
    assertTrue(host.sameSubnet(ip("10.0.2.14"),28))
    assertFalse(host.sameSubnet(ip("10.1.2.3"),16))
    assertFalse(host.sameSubnet(ip("10.0.2.3"),0))
    assertFalse(host.sameSubnet(ip("::1"),64))
    for(last in listOf(0,255)){
      val addr=checkNotNull(LanAddress.parse("10.0.2."+last+":3773"))
      assertFalse(addr.sameSubnet(ip("10.0.2.16"),24))
    }
  }
}
