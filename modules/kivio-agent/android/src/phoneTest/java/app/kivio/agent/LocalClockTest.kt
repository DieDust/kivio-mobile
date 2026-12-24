package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class LocalClockTest {
  @Test fun localClockClarifiesInTheUiLanguageWithoutChangingTheTool(){
    for(english in listOf(true,false)){
      val plan=LocalClock.review("设置计时器：5分钟","Only fill out 5 minutes.",{"填写"},english){error("math")}
      val step=plan.steps.single()
      assertEquals("ask",step.tool)
      assertEquals(english,step.value.contains("timer"))
      assertEquals(!english,step.value.contains("计时器"))
    }
  }
  private fun review(code:String, goal:String, vararg replies:String):GoalStep {
    val queue=replies.iterator()
    val plan=LocalClock.review(code,goal,{q->
      assertEquals(goal,q.input)
      assertTrue("Unexpected inference for $goal under ${q.policy}",queue.hasNext())
      queue.next()
    }){error("Unexpected math")}
    assertFalse(queue.hasNext())
    return plan.steps.single()
  }
  @Test fun reconsiderTheModelToolUsingTheWholeRequest() {
    val step=review("打开计算器","让我进时钟的倒计时页面","查看计时器")
    assertEquals(GoalStep("phone","clock","timers",surface="visible"),step)
    assertEquals(step,review("打开时钟","让我进时钟的倒计时页面","查看计时器","计时器"))
    assertEquals(GoalStep("open","clock",surface="visible"),
      review("打开时钟","请调出时钟","查看计时器","时钟"))
    assertEquals(GoalStep("open","calculator",surface="visible"),
      review("打开时钟","计算器应用","打开计算器"))
    assertEquals("alarms",review("操作时钟","闹钟待会自己设","查看闹钟").value)
    assertEquals("stopwatch",review("操作Clock","Enter the stopwatch page.","查看秒表").value)
  }

  @Test fun noWriteForExplanationCancellationAmbiguityOrDraft() {
    for(s in listOf("取消5分钟计时","请解释如何计时5分钟","回想昨天那个5分钟计时")){
      assertEquals("chat",review("设置计时器：5分钟",s,"禁止").tool)
      assertEquals("chat",review("打开计算器",s,"不执行","现在").tool)
    }
    assertEquals("ask",review("设置计时器：5分钟","先填5分钟别开始","填写").tool)
    assertEquals("chat",review("设置计时器：5分钟","等车到了再设5分钟倒计时","有条件").tool)
    assertEquals("chat",review("设置计时器：5分钟","锅里的水煮开了再计时5分钟","现在","等事件").tool)
    assertEquals("chat",review("打开时钟","Set an alarm for 9 am once I confirm.","创建闹钟","现在","等事件").tool)
    assertEquals("ask",review("设置计时器：5分钟","现在计时5分钟","现在","?").tool)
    assertEquals("ask",review("设置计时器：3分钟","计时0小时，3分钟").tool)
    assertEquals("ask",review("设置计时器：5分钟","先填5分钟别开始","?").tool)
    assertEquals("ask",review("设置计时器：3分钟","计时1分钟或2分钟").tool)
    for(s in listOf("计时一会儿","计时0.5分钟")){
      assertEquals("ask",review("设置计时器：3分钟",s,"创建计时器").tool)
    }
    assertEquals("ask",review("设置闹钟：09:00","周四上午九点的闹钟").tool)
    assertEquals("ask",review("设置闹钟：09:00","周四九点的闹钟").tool)
    assertEquals("ask",review("打开时钟","显示时间","?").tool)
  }

  @Test fun readOnlyTheCurrentArgumentAndNeverUseTheProposedNumber() {
    assertEquals(GoalStep("timer",value="37s"),review("设置计时器：5分钟","改为计时37秒","现在","直接"))
    assertEquals(GoalStep("timer",value="7"),review("打开计算器","改计时七分钟","创建计时器","现在","直接"))
    assertEquals("18:45",review("设置闹钟：09:00","定个下午六点三刻的闹铃","现在","直接").value)
    assertEquals("ask",review("设置闹钟：09:00","改为七分钟","创建闹钟").tool)
    assertEquals("ask",review("打开计算器","先填入九秒，不要启动","不执行","填写").tool)
    assertEquals("timers",review("设置计时器：30秒","带我到计时器","查看计时器").value)
  }

  @Test fun preserveIsolationAndSkipOtherTools() {
    val step=GoalStep("phone","clock","timers",surface="background")
    assertEquals(step,review("在后台操作时钟","在副屏显示倒计时","查看计时器","计时器"))
    assertEquals(step,review("打开计算器","在副屏显示倒计时","后台计时器","后台","计时器"))
    assertEquals("ask",review("在后台打开时钟","在后台设置9分钟倒计时","创建计时器").tool)
    for(code in listOf("回答问题","搜索网页：闹钟","打开文件","打开我的时钟工具","计算：55/5","请用户确认")){
      assertFalse(code,LocalClock.candidate(code))
    }
  }

  @Test fun resolveOnlyConflictingFieldsAndRespectARefusal(){
    val watch=GoalStep("phone","clock","stopwatch",surface="visible")
    assertEquals(watch,review("打开时钟","Open stopwatch","查看计时器","秒表"))
    assertEquals(watch,review("打开计算器","我要看秒表，不计时","后台计时器","前台","秒表"))
    assertEquals(watch.copy(surface="background"),
      review("在后台操作时钟","副屏打开秒表","后台计时器","秒表"))
    assertEquals("chat",review("打开时钟","如何找到计时器入口？","后台计时器","不执行").tool)
    assertEquals("ask",review("打开时钟","怎么用闹铃","后台闹钟列表","?").tool)
    assertEquals("ask",review("打开时钟","先开时钟","查看计时器","?").tool)
  }
}
