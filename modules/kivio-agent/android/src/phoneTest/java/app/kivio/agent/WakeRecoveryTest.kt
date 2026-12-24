package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class WakeRecoveryTest {
  private val wake=WakeRecovery()
  @Test fun repairOnlyOurAssignedDisconnectedServiceAndThrottle(){
    val reconnect=AssistantReconnect()
    assertFalse(reconnect.request(20,false,true,false))
    assertFalse(reconnect.request(21,true,false,false))
    assertFalse(reconnect.request(22,true,true,true))
    assertTrue(reconnect.request(23,true,true,false))
    assertFalse(reconnect.request(3000,true,true,false))
    assertFalse(reconnect.request(30022,true,true,false))
    assertTrue(reconnect.request(30023,true,true,false))
    assertFalse(reconnect.request(90000,true,true,true))
  }
  @Test fun onlyOneRetryForMatchingFailure(){
    wake.request(3,false,11)
    assertNull(wake.failed(1,20))
    val token=checkNotNull(wake.failed(3,30))
    assertNull(wake.failed(3,32))
    assertTrue(wake.claim(token,144,true))
    assertFalse(wake.claim(token,147,true))
    wake.request(4,true,171)
    assertNull(wake.failed(4,201))
    assertEquals("rejected",wake.status(202))
  }
  @Test fun cannotResurrectAfterNewRequestDeliveryOrDismissal(){
    for(i in 0..3){
      wake.request(8,false,900)
      val t=checkNotNull(wake.failed(8,930))
      when(i){
        0->wake.delivered(8,940)
        1->wake.request(9,false,945)
        2->wake.close(8)
      }
      assertFalse(wake.claim(t,980,i!=3))
    }
  }
  @Test fun recoveryStatusIsEphemeralAndReportsRealVisibility(){
    wake.request(14,false,42)
    assertTrue(wake.claim(checkNotNull(wake.failed(14,110)),210,true))
    wake.request(15,true,240)
    wake.delivered(15,332)
    assertEquals("showing",wake.status(335))
    wake.visible()
    wake.close(15)
    assertEquals("recovered",wake.status(366))
    assertEquals("",wake.status(1000000))
  }
  @Test fun noRequestNoRetryNoStaleRequest(){
    assertNull(wake.failed(1,300))
    wake.request(-1,false,300)
    assertNull(wake.failed(-1,310))
    wake.request(2,false,310)
    assertEquals("undelivered",wake.status(4400))
    assertNull(wake.failed(2,4500))
    wake.request(7,false,4600)
    val t=checkNotNull(wake.failed(7,4650))
    assertFalse(wake.claim(t,8800,true))
  }
}
