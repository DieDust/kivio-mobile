package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class RunSampleTest {
  @Test fun independentTimelinesKeepFirstMilestonesAndCountDecisions(){
    var now=100L
    val chat=RunSample{now}
    chat.event(AgentTiming.ANSWER)
    now+=11
    chat.text()
    now+=7
    chat.text()
    val direct=chat.end(RunSample.End.ANSWER)!!
    assertTrue("firstTextMs=11" in direct && "totalMs=18" in direct && "selector=0 plan=0 answer=1" in direct)
    assertNull(chat.end(RunSample.End.ERROR))
    val web=RunSample{now}
    web.event(AgentTiming.CHOICE)
    web.event(AgentTiming.PLAN_CHAT)
    now+=31
    web.evidence()
    val summary=web.end(RunSample.End.PARTIAL)!!
    assertTrue("firstEvidenceMs=31" in summary && "extraDecisions=1" in summary)
    val read=RunSample{now}
    now+=20
    read.action()
    read.event(AgentTiming.DISPLAY,20)
    now+=40
    read.evidence()
    assertTrue("firstActionMs=20 firstEvidenceMs=60" in read.end(RunSample.End.RELEASED)!!)
    val manual=RunSample{now}
    manual.pause(true)
    now+=60
    manual.pause(true)
    now+=40
    assertTrue("pausedMs=100" in manual.end(RunSample.End.CANCELLED)!!)
  }
}
