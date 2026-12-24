package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReleaseEvidenceTest {
  private val request="帮我看看ardia更新到什么版本了，网上搜一下，还有x上找一下"

  @Test fun distinguishAskingForTheVersionFromReadingAboutTheChanges(){
    for(goal in listOf(request,"查一下 Ardia 版本号","现在是哪个版本","Ardia 更新到第几版了",
        "查 Ardia 的最新版本","Which version of Ardia is current?",
        "What version is Ardia on?","Check the latest version of Ardia on X")){
      assertTrue(goal,ReleaseEvidence.needsVersion(goal))
    }
    for(goal in listOf("查最近更新了什么","新版本有啥变化","查最新版有什么新功能",
        "最新版本更新了什么","不用版本号，查有哪些改动","Latest browser updates",
        "What changed in the latest version?","Check the latest version release notes",
        "When was the latest version released?", "最新版本什么时候发布的？")){
      assertFalse(goal,ReleaseEvidence.needsVersion(goal))
      assertFalse(ReleaseEvidence.incomplete("新增侧边栏搜索功能。",goal))
    }
  }

  @Test fun identifyActualVersionTokensWithoutDatesUrlsOrPerformanceFigures(){
    for(text in listOf("今天 14:28 更新","2026-12-23","2026.12.23 发布","12.23.2026","12 月 23 日",
        "性能提高了 1.5 倍，耗时 2.8 秒","3.2% faster","2.5 MB · 340 views",
        "https://example.org/release/v1.2.3","@Ardia · 2h · 2,560 followers","发布于 2026/12/23",
        "Release 2026.12.23","发布于 12.23","评分 4.8","Ardia 支持 Android 14.1",
        "Compatible with Host v3.4.5", "Price: £2.50")){
      assertTrue(text,ReleaseEvidence.versions(text).isEmpty())
    }
    assertEquals(setOf("2.10.13"),ReleaseEvidence.versions("版本号 v2.10.13。"))
    assertEquals(setOf("2.10.13-rc.2"),ReleaseEvidence.versions("Ardia v2.10.13-RC.2 is available!"))
    assertEquals(setOf("23"),ReleaseEvidence.versions("Version 23"))
    assertEquals(setOf("123.0.4567.89"),ReleaseEvidence.versions("更新至 123.0.4567.89。"))
    assertEquals(setOf("51"),ReleaseEvidence.versions("更新到第 51 版。"))
    assertEquals(setOf("1.0.2"),ReleaseEvidence.versions("Ardia 1.0.2 现支持 OS v14.2"))
  }

  @Test fun anUnverifiedNumberCannotAnswerTheQuestion(){
    for(text in listOf("所查帖子未注明版本号，无法从 X 核实最新版本及其发布时间",
        "看到了 1.2.3，但无法核实最新版本。","版本号不详。旧版为 1.0.0。",
        "I cannot verify the current version. Old build v1.4.5.",
        "This post did not specify a version number. Previous v1.2.0.")){
      assertTrue(text,ReleaseEvidence.incomplete(text,request))
    }
    assertFalse(ReleaseEvidence.incomplete("Ardia v1.2.0 已发布",request))
  }
}
