package app.kivio.agent

import android.content.Context

internal object LookupReview{
  fun show(context:Context,key:String,turn:PhoneHost.TaskTurn,run:LookupRun,foreground:Boolean,english:Boolean,profile:String,
           active:()->Boolean,stop:(String)->Unit,resume:()->Unit){
    val options=run.choices
    val desired=run.wanted
    val who=run.target.contact
    val retry=run.refresh
    val one=options.singleOrNull()?.name
    val title=retry?.title(desired,english)?:when{
      options.isEmpty()->if(english)"What name should I look for instead of “$desired”?" else "没找到唯一的「$desired」，换个名称？"
      one!=null->if(english)"Did you mean “$one” instead of “$desired”?" else "你说的「$desired」是「$one」吗？"
      who->if(english)"Which contact is “$desired”?" else "「$desired」是哪位联系人？"
      else->if(english)"Which item is “$desired”?" else "「$desired」指的是哪一项？"
    }
    val host=PhoneHost.get(context)
    val prior=if(desired!=run.target.name || retry!=null)null else host.recalledLookup(turn,run.app.packageId,run.target,options)
    val rows=if(retry==null)options else listOf(FriendChoice(if(english)"Read again" else "重新查看",""))
    ReviewHub.offer(context,ReviewSpec(key,turn.chatId,title,"",rows,recipient=desired,onScreen=foreground,
      lookupApp=run.app.title,previous=prior?:-1,contactProfile=if(who)profile else "",
      explanation=if(retry!=null){
        if(english)"Read the current list again or enter a different saved name." else "要重新查看当前列表吗？也可以输入其他备注名。"
      }else if(options.isNotEmpty())"" else if(who){
        if(english)"No unique contact was verified. Try the saved name." else "还不能确定是哪位联系人。可以补充好友备注名。"
      }else if(english)"Try the full title, including any file extension." else "可以补充完整标题或带扩展名的文件名。",
      valid={active() && run.reviewing},
      onStale={if(active() && run.reviewing)stop(if(english)"Selection expired" else "选择已过期")}
    ){index,words->
      if(index==ReviewSpec.DECLINE)stop(if(english)"Cancelled" else "已取消查找")
      else if(run.select(index,words))resume() else return@ReviewSpec false
      true
    })
  }
}
