package app.kivio.agent

import app.kivio.agent.ContactResultRecovery.Step.*
import app.kivio.agent.ContactTransfer.*
import org.junit.Assert.*
import org.junit.Test

/** These are policy and transfer tests. No bitmap or model is simulated. */
class ContactResultRecoveryTest {
  private val blank=Page(3,searchText="青河",field=Source("search"))
  private val unreadable=blank.copy(unreadableContacts=true)
  private val row=Contact("青河","一组",72,Source("row"),visual=true)
  private val recovery=ContactResultRecovery()
  private fun step(key:Long?=1L,answer:String?=null,page:Page=blank,eligible:Boolean=true,
                   read:Boolean=true,look:Boolean=true)=recovery.next(page,eligible,key,read,look,answer)

  @Test fun anEmptyTreeAndAnUnreadableRowBothGetLocalEvidenceBeforeVision(){
    for(page in listOf(blank,unreadable)){
      recovery.restart()
      assertEquals(OCR,step(page=page))
      assertEquals(PASS,step(page=page))
      assertEquals(LOOK,step(answer="unknown",page=page))
      assertEquals(RESAMPLE,step(answer="unknown",page=page))
      repeat(5){
        assertEquals(PASS,step(page=page))
        assertEquals(PASS,step(answer="look",page=page))
      }
      assertEquals(OCR,step(2,page=page))
      assertEquals(PASS,step(2,"unknown",page))
      assertEquals(PASS,step(3,page=page))
    }
  }

  @Test fun readableAndExplicitAppStatesStayInTheTransfer(){
    for(page in listOf(blank.copy(searchFeedback=SearchFeedback.LOADING),
        blank.copy(searchFeedback=SearchFeedback.EMPTY),blank.copy(contacts=listOf(row)),
        blank.copy(field=null),blank.copy(searchText=" "),blank.copy(searchText=null),
        blank.copy(window=-1),blank.copy(editor=""),blank.copy(title="青河"),
        blank.copy(openChat=true),blank.copy(send=true),blank.copy(failed=true))){
      assertEquals(PASS,step(page=page))
      assertEquals(PASS,step(answer="look",page=page))
    }
    assertEquals(OCR,step())
    // The just-merged row is enough. No upload even if the read had been inconclusive.
    assertEquals(PASS,step(answer="unknown",page=blank.copy(contacts=listOf(row))))
    assertEquals(PASS,step(answer="unknown"))
  }

  @Test fun revokedAccessOrNoBoundTargetCannotStartOrResumeAPictureRequest(){
    assertEquals(PASS,step(eligible=false))
    assertEquals(PASS,step(read=false))
    assertEquals(OCR,step())
    assertEquals(PASS,step(answer="look",read=false))
    assertEquals(PASS,step(answer="look"))
    assertEquals(OCR,step(2))
    assertEquals(PASS,step(2,"unknown",eligible=false))
    assertEquals(PASS,step(2,"unknown"))
  }

  @Test fun aTextOnlyProviderDoesNotPreventALocalRereadOnNewPixels(){
    assertEquals(OCR,step(look=false))
    assertEquals(RESAMPLE,step(answer="unknown",look=false))
    assertEquals(PASS,step(answer="unknown"))
    assertEquals(PASS,step(look=false))
    assertEquals(OCR,step(2,look=false))
    assertEquals(PASS,step(2,"look",look=false))
    assertEquals(PASS,step(3))
  }

  @Test fun missingFrameMayWaitOnceWithoutConsumingAnOcrSlot(){
    assertEquals(PASS,step(null,eligible=false))
    assertEquals(PASS,step(null,read=false))
    assertEquals(RESAMPLE,step(null))
    repeat(12){assertEquals(PASS,step(null))}
    assertEquals(OCR,step(0))
    assertEquals(PASS,step(0,"unknown",look=false))
    assertEquals(OCR,step(-1))
  }

  @Test fun invalidAndWaitRepliesCannotAuthorizeImagesOrRepeatTheRead(){
    for(type in listOf("unusable","wait")){
      recovery.restart()
      assertEquals(OCR,step())
      assertEquals(RESAMPLE,step(answer=type))
      assertEquals(PASS,step(answer="unknown"))
      assertEquals(PASS,step())
      assertEquals(OCR,step(2))
      assertEquals(PASS,step(2,type))
    }
  }

  @Test fun lateEvidenceCannotSurviveFrameFieldWindowOrQueryChanges(){
    assertEquals(PASS,step(answer="look"))
    assertEquals(OCR,step())
    assertEquals(OCR,step(2))
    assertEquals(PASS,step(1,"look"))
    assertEquals(PASS,step(2,"look",blank.copy(window=5)))
    assertEquals(PASS,step(2,"look",blank.copy(field=Source("another"))))
    val corrected=blank.copy(searchText="清禾")
    assertEquals(OCR,step(2,page=corrected))
    assertEquals(PASS,step(2,"unknown",blank))
    assertEquals(PASS,step(2,"unknown",blank.copy(contacts=listOf(row)),eligible=false))
    assertEquals(LOOK,step(2,"look",corrected))
    recovery.restart()
    assertEquals(PASS,step(2,"look",corrected))
    assertEquals(OCR,step(2,page=corrected))
    assertEquals(PASS,step(2,"choose",corrected))
    assertEquals(PASS,step(2,"unknown",corrected))
  }

  @Test fun losingTheLiveFieldCancelsOutstandingEvidenceWithoutGrantingMoreReads(){
    assertEquals(OCR,step())
    assertEquals(PASS,step(page=blank.copy(field=Source("new field"))))
    assertEquals(PASS,step(answer="unknown"))
    assertEquals(PASS,step())
    assertEquals(OCR,step(2))
    assertEquals(PASS,step(2,page=blank.copy(window=6)))
    assertEquals(PASS,step(2,"look"))
    assertEquals(PASS,step(3))
  }

  @Test fun aLoadingOrEmptyBannerSupersedesAnOutstandingRead(){
    for(status in listOf(SearchFeedback.LOADING,SearchFeedback.EMPTY)){
      recovery.restart()
      assertEquals(OCR,step())
      assertEquals(PASS,step(page=blank.copy(searchFeedback=status)))
      assertEquals(PASS,step(answer="unknown"))
      assertEquals(PASS,step())
      assertEquals(OCR,step(2))
    }
  }

  @Test fun queryChangesAndExplicitRereadsShareTheOriginalTransferCeilings(){
    repeat(6){n->
      if(n%2==1)recovery.restart()
      val page=blank.copy(searchText="分组${n/2}")
      assertEquals(OCR,step(page=page))
      if(n<3)assertEquals(LOOK,step(answer="unknown",page=page))
      assertEquals(if(n<4)RESAMPLE else PASS,step(answer="unknown",page=page))
    }
    recovery.restart()
    assertEquals(PASS,step(99))
    assertEquals(PASS,step(null))
    assertEquals(PASS,step(99,"look"))
  }

  @Test fun aCorrectedVisibleNameStillNeedsTheUsersChoiceOnEitherDisplay(){
    for(surface in listOf("visible","background")){
      val run=ContactTransfer(MessageRequest("青河","明早九点见",surface=surface,
        channel=MessageChannel.QQ)){it}
      val policy=ContactResultRecovery()
      assertEquals(Job.QUERY,run.next(blank.copy(searchText="")).job)
      assertEquals(OCR,policy.next(blank,true,5,true,true))
      val original=blank.copy(contacts=listOf(row))
      repeat(2){assertEquals(Job.WAIT,run.next(original).job)}
      assertEquals(Job.REVIEW,run.next(original).job)
      assertTrue(run.correct("清禾"))
      assertEquals(Command(Job.QUERY,text="清禾"),run.next(original))
      val corrected=blank.copy(searchText="清禾")
      assertEquals(OCR,policy.next(corrected,true,5,true,true))
      val name=row.copy(name="清禾",source=Source("new row"))
      val fresh=corrected.copy(contacts=listOf(name))
      assertEquals(PASS,policy.next(fresh,true,5,true,true,"unknown"))
      repeat(2){assertEquals(Job.WAIT,run.next(fresh).job)}
      assertEquals(Job.REVIEW,run.next(fresh).job)
      assertEquals(listOf(name),run.candidates)
      assertEquals(listOf("清禾"),run.searchHistory.toList())
      assertNull(run.selectedRow)
      assertFalse(run.sent)
    }
  }

  @Test fun anExplicitRereadMayCheckTheSamePixelsButCannotReissueTheQuery(){
    val run=ContactTransfer(MessageRequest("青河","明早九点见",surface="visible",
      channel=MessageChannel.QQ)){it}
    assertEquals(Job.QUERY,run.next(blank.copy(searchText="")).job)
    assertEquals(OCR,step())
    assertEquals(RESAMPLE,step(answer="unusable"))
    assertEquals(PASS,step())
    run.assessed(blank,ContactReasoning.Answer("unusable"))
    assertEquals(Job.REVIEW,run.next(blank).job)
    assertEquals(ContactRefresh.BLANK,run.refresh)
    assertTrue(run.retryResults())
    recovery.restart()
    assertEquals(Job.WAIT,run.next(blank).job)
    assertEquals(OCR,step())
    val fresh=blank.copy(contacts=listOf(row))
    assertEquals(PASS,step(answer="unknown",page=fresh))
    repeat(2){assertEquals(Job.WAIT,run.next(fresh).job)}
    assertEquals(Job.REVIEW,run.next(fresh).job)
    assertEquals(listOf(row),run.candidates)
    assertEquals(listOf("青河"),run.searchHistory.toList())
    assertFalse(run.sent)
  }
}
