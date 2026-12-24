package app.kivio.agent

import app.kivio.agent.ContactTransfer.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Synthetic identities from the offline phone scenarios. Replay the observed
 * decision kinds and vary the ordering and display. No network or Android UI. */
class ContactReplayTest {
  private val box=Page(12,searchText="",field=Source("search"))
  private fun sound(value:String)=value.map{when(it){
    '韩','寒','含'->"han"
    '宁','凝'->"ning"
    '何','河'->"he"
    '川'->"chuan"
    '知','之','芝'->"zhi"
    '萌','盟'->"meng"
    else->it.toString()
  }}.joinToString("")
  private fun begin(name:String,display:String,remark:String="",voice:Boolean=true)=
    ContactTransfer(MessageRequest(name,"明天见",channel=MessageChannel.QQ,surface=display,
      dictated=voice,detail=remark),::sound).also{
      assertEquals(Command(Job.QUERY,text=name),it.next(box))
    }
  private fun ContactTransfer.answer(page:Page,type:String,ids:List<Int>,term:String=""):Command{
    repeat(NameEvidence.EMPTY_OBSERVATIONS){
      if(!needsAssessment(page))assertEquals(Job.WAIT,next(page).job)
    }
    assertTrue(needsAssessment(page))
    val raw=JSONObject().put("type",type).put("ids",JSONArray(ids)).put("term",term)
    assessed(page,ContactReasoning.parse(raw,false,page.contacts.size,false))
    return next(page)
  }

  @Test fun theObservedChoicesSurviveReorderingAndBothDisplays(){
    val examples=listOf(
      Triple("韩凝","hanning",listOf("寒凝" to "读书会","摄影7队韩宁" to "后期","含宁" to "绘画班","韩宁" to "校友")),
      Triple("河川","hechuan",listOf("何川" to "木工坊")),
      Triple("Alex","Alex",listOf("Alex Chen" to "Studio","Alex Lin" to "Library")))
    var runs=0
    for(display in listOf("visible","background"))for((heard,query,rows) in examples){
      for(order in permutations(rows)){
        val run=begin(heard,display)
        if(query!=heard){
          val blank=box.copy(searchText=heard)
          assertEquals(Command(Job.QUERY,text=query),run.answer(blank,"search",emptyList(),query))
        }
        val contacts=order.mapIndexed{i,row->Contact(row.first,row.second,i*90,Source(i))}
        val view=box.copy(searchText=query,contacts=contacts)
        val ids=rows.map{order.indexOf(it)+1}
        assertEquals(Job.REVIEW,run.answer(view,"choices",ids).job)
        assertEquals(rows,run.candidates.map{it.name to it.description})
        assertNull(run.userPick)
        assertFalse(run.sent)
        assertEquals(listOf(heard,query).distinct(),run.searchHistory.toList())
        ++runs
      }
    }
    assertEquals(54,runs)
  }

  @Test fun nicknamesWithAVisibleQualifierAreStillCheckedInTheChat(){
    for(display in listOf("visible","background")){
      val run=begin("之萌",display)
      val person=Contact("CO₂ 之萌","插画",15,Source("row"))
      val view=box.copy(searchText="之萌",contacts=listOf(person))
      assertEquals(Job.CONTACT,run.answer(view,"choose",listOf(1)).job)
      val chat=Page(7,title=person.name,editor="",field=Source("composer"))
      assertTrue(run.needsAssessment(chat))
      run.assessed(chat,ContactReasoning.Answer("same",value=person.name))
      assertEquals(Job.WAIT,run.next(chat).job)
      assertEquals(Command(Job.WRITE,text="明天见"),run.next(chat))
      val ready=chat.copy(editor="明天见",send=true)
      assertEquals(Job.WAIT,run.next(ready).job)
      assertEquals(Job.SEND,run.next(ready).job)
      val receipt=chat.copy(outgoing=1)
      assertEquals(Job.WAIT,run.next(receipt).job)
      assertEquals(Job.DONE,run.next(receipt).job)
      assertEquals(Job.STOP,run.next(ready).job)
    }
  }

  @Test fun dictationCanSpellTheWrongPersonExactlyButAnExplicitRemarkCanResolveIt(){
    val literal=Contact("芝盟","同学",source=Source(1))
    val other=Contact("之萌","插画",source=Source(2))
    for(display in listOf("visible","background"))for(rows in permutations(listOf(literal,other))){
      val view=box.copy(searchText="芝盟",contacts=rows)
      for(pick in rows.indices){
        val run=begin("芝盟",display)
        assertEquals(Job.REVIEW,run.answer(view,"choose",listOf(pick+1)).job)
        assertEquals(rows,run.candidates)
        assertFalse(run.sent)
        val detailed=begin("芝盟",display,"插画")
        val expected=if(rows[pick]==other)Job.CONTACT else Job.REVIEW
        assertEquals(expected,detailed.answer(view,"choose",listOf(pick+1)).job)
      }
      val typed=begin("芝盟",display,voice=false)
      assertEquals(Job.CONTACT,typed.answer(view,"choose",listOf(rows.indexOf(literal)+1)).job)
    }
  }

  private fun <T> permutations(rows:List<T>):List<List<T>> =
    if(rows.size<2)listOf(rows) else rows.indices.flatMap{i->
      permutations(rows.filterIndexed{j,_->j!=i}).map{listOf(rows[i])+it}
    }
}
