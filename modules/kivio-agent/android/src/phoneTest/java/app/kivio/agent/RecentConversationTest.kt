package app.kivio.agent

import app.kivio.agent.ContactEntry.Item
import app.kivio.agent.ContactTransfer.*
import app.kivio.agent.LookupRun.Action
import org.junit.Assert.*
import org.junit.Test

/** Synthetic QQ observations. No message or account leaves this test. */
class RecentConversationTest {
  private val wanted="晴川"
  private val alias="CO₂ 晴川"
  private val body="周六见"
  private val request=MessageRequest(wanted,body,channel=MessageChannel.QQ)
  private val start=listOf(
    Item(0,48,360,96,text="搜索",clickable=true),
    Item(0,746,120,800,text="消息（99+）",selected=true,clickable=true),
    Item(120,746,240,800,text="联系人",clickable=true),
    Item(0,96,360,746,role="RecyclerView",forbidden=true,history=true))
  private val row=Item(0,104,360,180,3,role="FrameLayout",clickable=true,history=true,row=0)
  private val icon=Item(10,115,64,169,4,description="好友头像",role="ImageView",history=true)
  private val title=Item(76,114,216,138,4,text=alias,key="nickname",role="TextView",history=true)
  private val time=Item(278,114,344,136,4,text="11:26",key="timestamp",role="TextView",history=true)
  private val preview=Item(76,142,276,167,4,text="来自上一条消息的内容",key="preview",role="TextView",history=true)
  private val tree=start+listOf(row,icon,title,time,preview)
  private fun rows(items:List<Item>)=RecentConversation.find(items,360,800,ContactEntry.find(items,360,800))
  private fun page(items:List<Item> = tree)=Page(8,searchButton=true,entrySource=Source("search"),
    directorySource=Source("contacts"),contacts=rows(items).map{
      Contact(it.name,top=items[it.match.target].top,source=Source(it.match.target),recent=true)
    })
  private val chat=Page(9,title=alias,editor="",field=Source("composer"),backToList=true)
  private fun transfer(draft:MessageRequest=request)=ContactTransfer(draft){it}
  private fun opened():ContactTransfer=transfer().also{run->
    val p=page()
    val open=run.next(p)
    assertEquals(Job.CONTACT,open.job)
    assertEquals(p.contacts.single().source,open.contactSource)
    assertEquals(wanted,run.requestedName)
    assertEquals(alias,run.name)
    assertFalse(run.sent)
  }

  @Test fun bindsOnlyTheVisibleRowNotThePreviewOrTheSearchControl(){
    val hit=rows(tree).single()
    assertEquals(alias,hit.name)
    assertEquals(4,hit.match.target)
    assertTrue(hit.match.evidence.containsAll(listOf(1,2,4,6)))
    assertTrue(page().contacts.single().description.isEmpty())
    val other=tree.toMutableList().apply{set(6,title.copy(text="星河"));set(8,preview.copy(text=wanted))}
    assertEquals(Job.SEARCH,transfer().next(page(other)).job)
    assertEquals(Job.SEARCH,transfer().next(page(tree-title+preview.copy(text=wanted))).job)
    assertEquals(Job.SEARCH,transfer().next(page(tree-title+title.copy(key="message_content"))).job)
  }

  @Test fun normalRowsAndAccessibleCompoundRowsKeepTheOriginalDisplayName(){
    assertEquals(alias,rows(tree.map{it.copy(key="")}).single().name)
    assertEquals(alias,rows(start+row.copy(description="$alias\n刚刚的消息\n11:26")).single().name)
    assertTrue(rows(start+row.copy(description="11:26\n$alias")).isEmpty())
    assertTrue(rows(start+row.copy(description="这条预览提到$wanted")).isEmpty())
    val exact=page(tree-title+title.copy(text=wanted))
    assertEquals(Job.CONTACT,transfer().next(exact).job)
    assertEquals(Job.CONTACT,transfer(request.copy(recipient=alias)).next(page()).job)
  }

  @Test fun missingSelectedFlagNeedsAnIndependentFixedHeadingOrAnExplicitTabState(){
    val unset=tree.map{it.copy(selected=false)}
    val header=Item(70,0,212,42,text="消息",heading=true)
    assertTrue(rows(unset).isEmpty())
    assertTrue(rows(unset+header.copy(history=true)).isEmpty())
    assertEquals(alias,rows(unset+header).single().name)
    val selected=unset.map{if(it.text.startsWith("消息"))it.copy(text="消息，已选中，标签，1/4") else it}
    assertEquals(alias,rows(selected).single().name)
    assertTrue(rows(unset.map{if(it.text=="联系人")it.copy(text="联系人，已选中") else it}+header).isEmpty())
    assertTrue(rows(unset.map{if(it.text.startsWith("消息"))it.copy(text="消息，未选中") else it}+header).isEmpty())
  }

  @Test fun foreignSurfacesGroupRowsAndInterleavedActionsNeverBecomeRecipients(){
    val noTabs=tree.map{if(it.text=="联系人")it.copy(text="设置") else it}
    val wrongTab=tree.map{it.copy(selected=it.text=="联系人")}
    for(bad in listOf(noTabs,wrongTab,tree-icon+icon.copy(description="群头像"),
      tree-title+title.copy(text="$wanted（8）"),tree-title+title.copy(text="$wanted、星河"),
      tree-title+title.copy(text="星河 和 $wanted"),tree-title+title.copy(text="星河 & $wanted"),
      tree-preview+preview.copy(text="星河：明天见"),tree+time.copy(text="群聊"),
      tree.map{if(it==row)it.copy(enabled=false) else it},
      tree.map{if(it==row)it.copy(bottom=810) else it},
      tree.map{if(it==row)it.copy(forbidden=true) else it},
      tree+preview.copy(clickable=true,text="删除"),tree+title.copy(text="星河"),
      tree.map{if(it==title)it.copy(parent=3) else it})){
      assertEquals(bad.toString(),Job.SEARCH,transfer().next(page(bad)).job)
    }
  }

  @Test fun duplicateTitlesSimilarAlternativesAndUnboundRowsFallBackToSearch(){
    val base=page()
    val hit=base.contacts.single()
    for(second in listOf(alias,wanted,"晴川工作室")){
      val collision=base.copy(contacts=listOf(hit,hit.copy(name=second,source=Source("another"))))
      assertEquals(Job.SEARCH,transfer().next(collision).job)
    }
    val covered=hit.copy(source=null)
    assertEquals(Job.SEARCH,transfer().next(base.copy(contacts=listOf(hit,covered))).job)
    assertEquals(Job.CONTACT,transfer().next(base.copy(contacts=listOf(hit,covered.copy(name="星河")))).job)
    for(other in listOf(hit.copy(name="晴川工作室"),hit.copy(name="晴"),hit.copy(recent=false),
      hit.copy(source=null),hit.copy(visual=true),hit.copy(description="来自预览"))){
      assertEquals(Job.SEARCH,transfer().next(base.copy(contacts=listOf(other))).job)
    }
    for(draft in listOf(request.copy(channel=MessageChannel.WECHAT),request.copy(detail="同事"),
      request.copy(fromMemory=true),request.copy(searchApps=listOf(MessageChannel.QQ,MessageChannel.WECHAT)))){
      assertEquals(Job.SEARCH,transfer(draft).next(base).job)
    }
  }

  @Test fun rowClickCanOnlyNavigateAndEvenAnAffirmativeModelVoteCannotAuthorizeIt(){
    val run=opened()
    assertFalse(run.needsAssessment(chat))
    run.assessed(chat,ContactReasoning.Answer("same",value=alias))
    assertEquals(Job.WAIT,run.next(chat).job)
    assertEquals(Job.REVIEW,run.next(chat).job)
    assertEquals(alias,run.confirmingTitle)
    assertTrue(run.confirmDestination(0,null))
    assertFalse(run.confirmDestination(0,null))
    assertEquals(Command(Job.WRITE,text=body),run.next(chat))
    assertFalse(run.sent)
    assertNull(run.verifiedContact)
  }

  @Test fun changedTitleWrongPersonGroupDraftAndChangedAuthorizationCannotWrite(){
    for(now in listOf(chat.copy(title="星河"),chat.copy(title="画室 晴川"),
      chat.copy(title="CO2 晴川"),chat.copy(title="晴川（6）"),chat.copy(headerIssue=ChatHeader.Issue.CONFLICT),
      chat.copy(field=null),chat.copy(editor="草稿"),chat.copy(openChat=true),chat.copy(failed=true))){
      val run=opened()
      run.assessed(now,ContactReasoning.Answer("same",value=now.title.orEmpty()))
      repeat(3){assertTrue(run.next(now).job in setOf(Job.WAIT,Job.STOP,Job.REVIEW,Job.RETURN))}
      assertNull(run.confirmingTitle)
      assertFalse(run.confirmDestination(0,null))
      assertFalse(run.sent)
    }
    val run=opened()
    run.next(chat)
    assertEquals(Job.REVIEW,run.next(chat).job)
    assertTrue(run.confirmDestination(0,null))
    assertEquals(Job.STOP,run.next(chat.copy(field=Source("another editor"))).job)
  }

  @Test fun originalNameCanBeComparedToTheSelectedDisplayNameWithoutDroppingThePrefix(){
    val run=opened()
    val original=chat.copy(title=wanted)
    assertEquals(Job.WAIT,run.next(original).job)
    assertEquals(Job.REVIEW,run.next(original).job)
    assertEquals(wanted,run.confirmingTitle)
    assertEquals(alias,run.name)
    assertEquals(wanted,run.requestedName)
    assertFalse(run.sent)
  }

  @Test fun staleOrIgnoredRowFallsBackToSearchWithoutReplayingTheTap(){
    val run=opened()
    assertTrue(run.openingMiss(Job.CONTACT))
    assertFalse(run.openingMiss(Job.CONTACT))
    assertFalse(run.beforeLookup())
    assertEquals(Job.SEARCH,run.next(page()).job)
    assertEquals(Command(Job.QUERY,text=wanted),run.next(Page(8,searchText="",field=Source("f"))))
    val ignored=opened()
    val actions=List(7){ignored.next(page()).job}
    assertEquals(Job.SEARCH,actions.first{it!=Job.WAIT})
    assertFalse(Job.CONTACT in actions)
    assertFalse(ignored.sent)
  }

  @Test fun rejectedCandidateAndUserCorrectionRetireTheOriginalShortcut(){
    val run=opened()
    run.next(chat)
    assertEquals(Job.REVIEW,run.next(chat).job)
    assertTrue(run.confirmDestination(1,"星河"))
    assertEquals(Job.RETURN,run.next(chat).job)
    assertEquals(Job.SEARCH,run.next(page()).job)
    assertEquals(Command(Job.QUERY,text="星河"),run.next(Page(8,searchText="",field=Source("field"))))
    assertFalse(run.sent)
  }

  @Test fun differentDestinationWithAValidReturnControlReplansWithoutWriting(){
    val run=opened()
    val wrong=chat.copy(title="星河",returnSource=Source("return"))
    assertEquals(Job.RETURN,run.next(wrong).job)
    assertEquals(Job.SEARCH,run.next(page()).job)
    assertNull(run.selectedRow)
    assertFalse(run.sent)
  }

  @Test fun confirmationBindsToOneMessageAndNeverInventsASendReceipt(){
    val run=opened()
    assertEquals(Job.WAIT,run.next(chat).job)
    assertEquals(Job.REVIEW,run.next(chat).job)
    assertTrue(run.confirmDestination(0,null))
    assertEquals(Job.WRITE,run.next(chat).job)
    val filled=chat.copy(editor=body,send=true,submit=Source("send"))
    val commands=List(4){run.next(filled).job}
    assertEquals(1,commands.count{it==Job.SEND})
    assertTrue(run.sent)
    assertFalse(run.openingMiss(Job.CONTACT))
    assertFalse(run.verifiedSend)
    val proof=chat.copy(outgoing=1)
    assertEquals(Job.WAIT,run.next(proof).job)
    assertEquals(Job.DONE,run.next(proof).job)
    assertTrue(run.verifiedSend)
    assertNull(run.verifiedContact)
    assertEquals(Job.STOP,run.next(chat).job)
  }

  private val app=TargetApp(MessageChannel.QQ.packageId,"QQ")
  private fun find(locate:Boolean=true)=LookupRun(app,LookupTarget("contact",wanted,locate)){it}
  private fun observed(items:List<Item> = tree,bind:Boolean=true):ObservedPage{
    val source=RecentConversation.Observation<String>()
    val nodes=mutableListOf<Control>()
    val targets=mutableMapOf<Int,String>()
    for((i,v) in items.withIndex()){
      // The observation uses sparse traversal ids, not control ordinals.
      source.add(i*3+5,if(v.parent<0)0 else v.parent*3+5,"node-$i"){v.copy(parent=it)}
      if(v.clickable){
        val id=nodes.size+1
        val label=if(v.history)"旧消息内容" else v.text
        nodes.add(Control(id,label,v.role,v.key,v.selected,"0 0 360 72","tap",inCollection=v.history,
          title=label,detail=if(v.history)"消息预览" else ""))
        targets[id]="node-$i"
      }
    }
    if(bind)source.bind(360,800,nodes,targets)
    return ObservedPage(app.packageId,8,nodes,emptyList())
  }
  private fun LookupRun.settle(p:ObservedPage):Action{
    repeat(14){val a=next(p);if(a!=Action.Wait)return a}
    error("no action")
  }
  @Test fun readOnlyLookupChecksTheSameRowsBeforeOpeningTheDirectory(){
    val screen=observed(tree-title+title.copy(text=wanted))
    val entry=screen.nodes.single{it.section==RecentConversation.SECTION}
    assertEquals("",entry.detail)
    assertEquals(wanted,entry.label)
    assertEquals(Action.Located("QQ · $wanted"),find().settle(screen))
    val read=find(false)
    assertEquals(Decision("tap",entry.id),(read.settle(screen) as Action.Use).decision)
    val target=screen.copy(window=11,nodes=emptyList(),headings=setOf(wanted),hasEditor=true)
    assertEquals(Action.Read,read.settle(target))
    assertTrue(read.valid(target))
    assertFalse(read.valid(target.copy(headings=setOf(alias))))
    assertFalse(read.valid(target.copy(headings=setOf(wanted,"群聊"))))
    assertNull(read.approvedIdentity)
  }
  @Test fun anAliasInReadOnlyLookupNeedsAChoiceAndNeverExposesAPreview(){
    val read=find(false)
    val list=observed()
    assertEquals(Action.Ask,read.settle(list))
    assertEquals(listOf(FriendChoice(alias,"")),read.choices)
    assertTrue(read.select(0,null))
    assertTrue(read.next(list.copy(nodes=list.nodes.reversed())) is Action.Stop)
    val locate=find()
    assertEquals(Action.Ask,locate.settle(list))
    assertTrue(locate.select(0,null))
    assertEquals(Action.Located("QQ · $alias"),locate.next(list))
    assertNull(locate.approvedIdentity)
  }
  @Test fun unverifiedOrStaleRowsAndIgnoredTapsUseTheIndependentDirectoryRoute(){
    val screen=observed(tree-title+title.copy(text=wanted))
    val read=find(false)
    val directory=screen.nodes.single{it.label=="联系人"}
    val entry=screen.nodes.single{it.section==RecentConversation.SECTION}
    assertEquals(entry.id,(read.settle(screen) as Action.Use).decision.id)
    assertEquals(directory.id,(read.settle(screen) as Action.Use).decision.id)
    for(now in listOf(observed(bind=false),observed(tree-title+title.copy(text="星河")),
      screen.copy(nodes=screen.nodes+entry.copy(id=5)))){
      assertEquals(directory.id,(find().settle(now) as Action.Use).decision.id)
    }
  }
}
