package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class SetupTicketTest {
  private val ticket = SetupTicket("turn", "LINK", 120L, "main", "decision", "decision", "bot", "sensitive")

  @Test fun oneReviewIsScopedToOnlyTheBoundMessagingApp(){
    val manual=ticket.copy(step="CONTROLS",approval="always",visibleApps=listOf(MessageChannel.QQ.packageId))
    val confirmed=manual.copy(reviewedMessage=true,messagePackage=MessageChannel.QQ.packageId)
    assertFalse(manual.openOnTap("READY"))
    assertTrue(confirmed.openOnTap("READY"))
    assertTrue(confirmed.openOnTap("CONTROLS"))
    assertFalse(confirmed.openOnTap("ROOT"))
    assertFalse(confirmed.copy(step="LINK").openOnTap("LINK"))
    assertFalse(confirmed.copy(visibleApps=listOf("reader")).openOnTap("READY"))
    assertFalse(confirmed.copy(visibleApps=emptyList()).openOnTap("READY"))
    assertFalse(confirmed.copy(visibleApps=listOf(MessageChannel.QQ.packageId,"extra")).openOnTap("READY"))
  }

  @Test fun rechecksTimeModelBotAndPolicy() {
    fun valid(t:SetupTicket=ticket, token:String="turn", now:Long=121L, owner:String="main",
              decision:String="decision", bot:String="bot", approval:String="sensitive") =
      t.valid(token, now, owner, decision, bot, approval)
    assertTrue(valid())
    assertTrue(valid(ticket.copy(profile="main")))
    assertFalse(valid(ticket.copy(profile="different")))
    assertFalse(valid(token=""))
    assertFalse(valid(token="other"))
    assertFalse(valid(now=119L))
    assertTrue(valid(now=300119L))
    assertFalse(valid(now=300120L))
    assertFalse(valid(owner="other"))
    assertFalse(valid(decision="new"))
    assertFalse(valid(bot="personal"))
    assertFalse(valid(approval="full"))
  }

  @Test fun opensOnlyTheExpectedPermissionAndNeverEscalates() {
    for(s in SetupStep.values()) {
      val t=ticket.copy(step=s.name)
      assertFalse(t.openOnTap("ROOT"))
      assertFalse(t.openOnTap("GET_SERVICE"))
      assertTrue(t.openOnTap("READY"))
      assertFalse(t.copy(approval="always").openOnTap(s.name))
      if (s!=SetupStep.CONTROLS) assertFalse(t.openOnTap("CONTROLS"))
      if (s in setOf(SetupStep.CONTROLS, SetupStep.RECONNECT, SetupStep.NOTIFICATIONS, SetupStep.LINK, SetupStep.START_SERVICE))
        assertTrue(t.openOnTap(s.name))
    }
    assertFalse(ToolApproval.automatic("prepareTask", "full"))
  }
}
