package app.kivio.agent

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PublisherTargetsTest {
  private val goal="Check the official Riverlight website for the release dates of 4.8.1 and 4.2.6. Give just versions and dates."
  private val site="riverlight.dev"
  private val step=GoalStep("search","网页","Riverlight 4.8.1 release date",goal,requiredSite=site)
  private val q=PublicSearch.planned(step,goal)
  private val page=q.scoped(PublicPage(q.source,q.text))
  private val keys=listOf("riverlight 4.8.1","riverlight 4.2.6")

  @Test fun instructionsAndNarrowSearchTermsDoNotReplaceTheOriginalTargets(){
    assertTrue(PublicSearch.needsPlanner(goal))
    assertFalse(PublicSearch.needsPlanner("Do not search online. $goal"))
    assertNotNull(WebTools.planning(JSONObject().put("goal",goal)))
    assertTrue(q.siteAllowed() && q.requireBody)
    assertEquals(keys,ReleaseTargets.objectives(goal,page))
    assertEquals(keys,ReleaseTargets.assessment(goal,listOf(page)).map{it.term})
    val evidence=GoalEvidence(goal).apply{add(page)}
    assertEquals(0,evidence.coverage().confirmed)
    assertEquals(keys,evidence.publicProgress().map{it.term})
    assertNull(ReleaseTargets.objectives(goal.replace("and 4.","and Skyfield 4."),page))
    assertNull(ReleaseTargets.objectives(goal,page.copy(term="site:$site Riverlight 5.0.0")))
  }

  @Test fun aReleaseNoticeAndAnUpdateInAnotherVersionDoNotGetMixedUp(){
    val hits=listOf("4.8.1" to "2024-09-30","4.2.6" to "2024-02-29").map{(v,d)->
      PublicHit("Release Riverlight $v","https://$site/releases/$v",body=
        "Riverlight $v Note: Riverlight $v has been superseded by Riverlight 4.9.0. Release date: $d This is the official release.")
    }
    val read=page.copy(hits=hits.reversed(),selectedByModel=true)
    val pages=ReleaseTargets.assessment(goal,listOf(read))
    val checked=GoalCoverage.public(goal,pages)
    assertTrue(checked.toString(),checked.complete)
    val rendered=checkNotNull(VerifiedFields.render(goal,pages,checked,hits.map{it.url}))
    assertEquals(listOf("4.8.1  2024-09-30 <"+hits[0].url+">","4.2.6  2024-02-29 <"+hits[1].url+">"),rendered.lines())
    assertNull(VerifiedFields.render(goal.replace("Check","Sort and check"),pages,checked,hits.map{it.url}))
  }
}
