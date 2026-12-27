package app.kivio.agent

import app.kivio.agent.WebActivity.Step
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class WebActivityTest {
  private fun page(body:String)=PublicPage("网页","private prompt",
    listOf(PublicHit("private title","https://example.org/secret","private snippet",body)))

  @Test fun aSnippetIsNotAReadAndAnOriginalIsNotVerification(){
    val log=WebActivity()
    assertNull(log.label(false))
    log.during(Step.SEARCH){assertEquals("正在搜索网页",log.label(false));page("unused")}
    log.reading(Step.READ){
      assertEquals("正在读取原文",log.label(false))
      page("")
    }
    val copy=page("sensitive text")
    assertSame(copy,log.reading(Step.COPY){
      assertEquals("正在读取网页副本 · 暂未取得正文",log.label(false))
      copy
    })
    log.during(Step.SELECT){
      assertEquals("正在核对原文依据 · 取得 1 份材料",log.label(false))
      assertEquals("Checking passages · 1 read with content",log.label(true))
    }
    assertNull(log.label(true))
  }

  @Test fun twoParallelReadsKeepTheHeaderUntilTheLastOneFinishes(){
    val log=WebActivity()
    val entered=CountDownLatch(1)
    val release=CountDownLatch(1)
    val worker=thread{
      log.reading(Step.READ){entered.countDown();release.await(5,TimeUnit.SECONDS);page("one")}
    }
    try{
      assertTrue(entered.await(3,TimeUnit.SECONDS))
      log.during(Step.REVIEW){
        log.reading(Step.READ){page("two")}
        assertEquals("正在读取原文 · 取得 1 份材料",log.label(false))
        release.countDown()
        worker.join(3000)
        assertFalse(worker.isAlive)
        assertEquals("正在核对来源 · 取得 2 份材料",log.label(false))
      }
    }finally{release.countDown();worker.join(3000)}
    assertNull(log.label(false))
  }

  @Test fun cancellationAndLateResultsCannotResurrectWork(){
    val log=WebActivity()
    val next=WebActivity()
    log.reading(Step.READ){
      log.close()
      assertNull(log.label(false))
      page("late")
    }
    log.during(Step.REVIEW){assertNull(log.label(false))}
    next.during(Step.REVIEW){assertEquals("Checking sources",next.label(true))}
  }

  @Test fun aThrownReadDoesNotSwallowOrLeakTheError(){
    val log=WebActivity()
    val failure=IllegalStateException("private error")
    val caught=runCatching{log.reading(Step.RELEASE){throw failure}}.exceptionOrNull()
    assertSame(failure,caught)
    assertNull(log.label(false))
    log.during(Step.REVIEW){assertEquals("正在核对来源",log.label(false))}
  }
}
