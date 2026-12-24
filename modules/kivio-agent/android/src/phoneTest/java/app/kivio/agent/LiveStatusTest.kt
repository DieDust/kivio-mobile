package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class LiveStatusTest {
  @Test fun approvalHasPriorityAndNeverLeaksTaskContents(){
    assertEquals("待确认", LiveStatus.task(true,true,12))
    assertEquals("已暂停",LiveStatus.task(false,true,12))
    assertEquals("执行中",LiveStatus.task(false,false,0))
    assertEquals("第 4 步", LiveStatus.task(false,false,4))
  }
}
