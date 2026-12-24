package app.kivio.agent

import org.junit.Test
import org.junit.Assert.*

class ResultProgressTest{
  private val first=Control(2,"Recent","Tab","a",true,"0 52 150 92","tap")
  private val second=Control(3,"Popular","Tab","b",false,"151 52 310 92","tap")
  private val edit=Control(6,"Search","EditText","query",false,"0 0 300 52","search","Mira",imeSearch="Search")
  private val body=listOf("Mira version 1.5")
  private val before=ObservedPage("example.catalog",9,listOf(edit,first,second),body+listOf("Recent","2h","51"))
  private val after=before.copy(nodes=listOf(edit,first.copy(id=7,selected=false,bounds="2 52 152 92"),
      second.copy(id=8,selected=true)),text=body+listOf("Popular","3h","62"))
  private val tap=Decision("tap",3)
  private val down=Control(10,"Items","RecyclerView","items",false,"0 96 300 700","down")
  private val up=down.copy(id=11,kind="up")
  private val list=before.copy(nodes=before.nodes+listOf(down,up))
  @Test fun renumberedScrollOnTheSameContentReplansWithoutAnotherDispatch(){
    val trail=PageProgress()
    val watch=LoopWatch()
    for(i in 0..2){
      val current=list.copy(nodes=list.nodes.map{it.copy(id=it.id+i*100)},text=body+listOf("Recent","${2+i}h","${51+i} views"))
      val scroll=Decision("scroll",10+i*100)
      val key=checkNotNull(VisibleNavigation.readScroll(current,scroll))
      val route=VisibleNavigation.routeState(current,scroll,"Read recent items",null,key)
      assertEquals(i<2,watch.permits(route,scroll,key))
      if(i<2){
        assertTrue(watch.accept(route,scroll,key))
        continue
      }
      assertTrue(trail.stalledScroll(key))
      assertFalse(trail.stalledScroll(key))
      assertEquals(current.nodes.filterNot{it.kind=="down"},trail.liveOptions(current))
      assertEquals(210,scroll.id)
    }
    assertEquals(list.nodes-down,trail.liveOptions(list))
    for(changed in listOf(list.copy(text=body+"New item"),list.copy(window=17),list.copy(app="app.other"),
        list.copy(nodes=list.nodes.map{if(it==edit)it.copy(context="Other") else it}),
        list.copy(nodes=list.nodes.map{if(it==first)it.copy(selected=false) else it}))){
      assertEquals(changed.nodes,trail.liveOptions(changed))
    }
    trail.clear()
    assertEquals(list.nodes,trail.liveOptions(list))
  }
  @Test fun readScrollNeverRebindsAnActionOrAnUnsafeList(){
    val scroll=Decision("scroll",down.id)
    for(action in listOf(tap,Decision("tap",down.id),Decision("scroll",3),Decision("type",6))){
      assertNull(VisibleNavigation.readScroll(list,action))
    }
    for(page in listOf(list.copy(hasEditor=true),list.copy(hasDraft=true),list.copy(blocked=true),
        list.copy(text=listOf("登录")),list.copy(searchFeedback=SearchFeedback.LOADING),
        list.copy(nodes=list.nodes+down.copy(id=25)),list.copy(nodes=listOf(down.copy(role="SeekBar"))))){
      assertNull(VisibleNavigation.readScroll(page,scroll))
    }
    val watch=LoopWatch()
    assertTrue(watch.accept(1,tap,22))
    assertTrue(watch.accept(1,tap,22))
    assertFalse(watch.permits(1,tap,22))
    assertTrue(watch.permits(1,tap.copy(id=2),22))
    assertTrue(watch.permits(1,tap.copy(id=2)))
  }
  @Test fun selectionChangesAndCountersDoNotProveNewResults(){
    val trail=PageProgress()
    trail.progressed(before,tap,after)
    assertEquals(listOf(6,8),trail.liveOptions(after).map{it.id})
    val next=after.copy(nodes=after.nodes.map{it.copy(id=it.id+50)})
    assertEquals(listOf(56,58),trail.liveOptions(next).map{it.id})
    trail.clear()
    assertEquals(after.nodes,trail.liveOptions(after))
  }
  @Test fun progressOrLossOfIdentityReleasesRestrictions(){
    for(next in listOf(after.copy(app="other"),after.copy(window=12),after.copy(hasEditor=true),
        after.copy(hasDraft=true),after.copy(blocked=true),after.copy(text=body+"New content"),
        after.copy(nodes=after.nodes.drop(1)),after.copy(nodes=after.nodes.map{if(it==edit)it.copy(context="Nova") else it}))){
      val trail=PageProgress()
      trail.progressed(before,tap,next)
      assertEquals(next.nodes,trail.liveOptions(next))
      trail.progressed(before,tap,after)
      assertEquals(next.nodes,trail.liveOptions(next))
    }
  }
}
