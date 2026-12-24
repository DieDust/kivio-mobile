package app.kivio.agent

import org.junit.Assert.*
import org.junit.Test

class ReviewInputTest {
  private val rows=listOf(FriendChoice("A",""),FriendChoice("B",""))
  private fun spec(contact:Boolean=false,lookup:String="",spelling:Boolean=false,
                   help:TaskHelp?=null,choices:List<FriendChoice> = emptyList())=
    ReviewSpec("ticket","chat","title","",choices,contact=contact,lookupApp=lookup,spelling=spelling,
      help=help,previous=1,valid={true}){_,_->error("rendering must never submit")}

  @Test fun choiceCardsOfferTextImmediatelyWithoutPreselectingPreviousMatch(){
    for(card in listOf(spec(contact=true,choices=rows),spec(lookup="Files",choices=rows),
      spec(spelling=true,choices=rows),spec(help=TaskHelp("Which?",choices=rows),choices=rows))){
      assertTrue(card.showEditor)
      assertNull(card.input.answer())
      assertFalse(card.input.choose(-1))
      assertFalse(card.input.choose(rows.size))
      assertNull(card.input.answer())
      assertTrue(card.input.choose(1))
      assertEquals(1 to null,card.input.answer())
    }
  }
  @Test fun aCorrectionAndARowCannotBeSubmittedTogether(){
    val input=spec(contact=true,choices=rows).input
    input.choose(0)
    input.edit("  Another  ")
    assertEquals(-1,input.selected)
    assertEquals(ReviewSpec.SUPPLEMENT to "Another",input.answer())
    input.edit(" ")
    assertNull(input.answer())
    input.edit("Another")
    assertTrue(input.choose(1))
    input.edit("") // Android fires a watcher when the card clears its field.
    assertEquals("",input.draft)
    assertEquals(1 to null,input.answer())
    input.clear()
    assertNull(input.answer())
  }
  @Test fun aSingleSuggestionCanStillBeConfirmedOrCorrected(){
    val input=spec(lookup="Files",choices=rows.take(1)).input
    assertEquals(0 to null,input.answer())
    input.edit("File")
    assertEquals(ReviewSpec.SUPPLEMENT to "File",input.answer())
    input.edit("")
    assertEquals(0 to null,input.answer())
  }
  @Test fun eachTicketRetainsItsOwnDraftAndEmptySearchDoesNotApprove(){
    val card=spec(contact=true)
    assertTrue(card.showEditor)
    assertNull(card.input.answer())
    card.input.edit("Other")
    assertEquals("Other",card.input.draft)
    assertNull(spec(contact=true).input.answer())
    card.input.clear()
    assertEquals("",card.input.draft)
    assertNull(card.input.answer())
  }
  @Test fun confirmationAndRetryKeepTheirOriginalActions(){
    val ordinary=spec()
    assertFalse(ordinary.showEditor)
    assertEquals(0 to null,ordinary.input.answer())
    val retry=spec(help=TaskHelp("Retry?",retry=true))
    assertTrue(retry.showEditor)
    assertEquals(0 to null,retry.input.answer())
    retry.input.edit("More")
    assertEquals(ReviewSpec.SUPPLEMENT to "More",retry.input.answer())
  }
}
