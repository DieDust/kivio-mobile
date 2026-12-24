package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class PhoneUXTest {
  @Test fun powerAndNavigationHaveSeparateDestinations(){
    val power=AssistantRoutes.destinations(true,0)
    val nav=AssistantRoutes.destinations(false,0)
    assertTrue(power.intersect(nav.toSet()).isEmpty())
    assertEquals("PowerMenuSettings",power.first())
    assertEquals("ButtonNavigationSettings",nav.first())
    assertEquals("GestureNavigationSettings",AssistantRoutes.destinations(false,2).first())
    assertEquals("NavigationModeSettings",AssistantRoutes.destinations(false,-1).first())
  }
  @Test fun controlStateNeverEchoesUserOrModelText(){
    val hidden="登录我的账户 12345"
    val active=TaskNotice.phone("正在判断下一步 $hidden",3,false,false,true,3,0)
    assertEquals("暂停",active.action)
    assertTrue(active.label.contains("第 3 步"))
    assertFalse(active.toString().contains(hidden))
    assertEquals("继续",TaskNotice.phone(hidden,3,true,false,true,4,1).action)
    val approval=TaskNotice.phone(hidden,3,true,true,true,4,1)
    assertEquals("待确认",approval.label)
    assertNull(approval.action)
    assertNull(TaskNotice.phone(hidden,0,false,false,false,0,0).action)
  }
}
