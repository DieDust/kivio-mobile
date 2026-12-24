package app.kivio.agent

import android.animation.ValueAnimator
import android.text.TextUtils
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import org.json.JSONObject

/** Small live equivalent of the chat display card. No screenshots or
 * accessibility text enter the assistant's view hierarchy. */
internal class WakeStage(private val ui:SheetViews) {
  val root=ui.column()
  private val title=ui.label("",15,ui.ink,true)
  private val counter=ui.label("",13,ui.blue,true)
  private val note=ui.label("",13,ui.secondary)
  private var last:JSONObject?=null
  private var paused=false
  private fun TextView.compact(n:Int=1) {maxLines=n;ellipsize=TextUtils.TruncateAt.END}
  init {
    with(ui) {
      root.visibility=View.GONE
      root.background=outline(Corners.CARD)
      root.setPadding(px(13),px(11),px(13),px(10))
      root.isFocusable=true
      val header=root.put(row(),-2)
      header.put(icon(VoiceIcon("list",px(19),blue)).apply {
        background=fill(soft,Corners.INSET)
        scaleType=android.widget.ImageView.ScaleType.CENTER
      },36,36)
      val titles=header.put(column(),-2,0,1f,start=10)
      titles.put(title)
      titles.put(note,top=1)
      title.compact()
      note.compact()
      header.put(counter,-2,-2,start=6)
      header.put(VoiceButton(ui.context,"expand",ui),36,36,start=3)
    }
  }
  fun clear(){
    last=null
    root.animate().cancel()
    root.visibility=View.GONE
    title.text=""
    note.text=""
    title.animate().cancel()
    title.alpha=1f;title.translationY=0f
    counter.text=""
    root.contentDescription=null
  }
  fun show(stage:JSONObject,held:Boolean){
    if(stage===last && paused==held && root.visibility==View.VISIBLE)return
    val fresh=root.visibility!=View.VISIBLE
    last=stage
    val goals=stage.optJSONArray("steps")?:stage.optJSONArray("goals")
    val list=(0 until (goals?.length()?:0)).mapNotNull{goals?.optJSONObject(it)}
    val next=list.firstOrNull{it.optString("state")=="active"}?:list.firstOrNull{it.optString("state")!="done"}
    val n=list.size
    val cursor=if(next==null)n else list.indexOf(next)+1
    with(ui){
      val phase=DisplayPhase.from(stage.optString("display"))
      val hidden=stage.optBoolean("protectedPage")
      val caption=if(hidden && held)t("已隐藏预览","Preview hidden") else stageTitle(phase,held)
      val app=stage.optString("app")
      val step=next?.optString("goal").orEmpty()
      val live=!hidden && !held && phase in listOf(DisplayPhase.OPENING,DisplayPhase.LIVE)
      val focus=if(live && step.isNotBlank()) step else caption
      if(title.text!=focus){
        title.text=focus
        if(!fresh && ValueAnimator.areAnimatorsEnabled()){
          title.animate().cancel()
          title.alpha=.42f
          title.translationY=px(3).toFloat()
          title.animate().translationY(0f).alpha(1f).setDuration(180)
            .setInterpolator(DecelerateInterpolator(1.6f)).start()
        }
      }
      note.maxLines=if(hidden || held)3 else 1
      val display=t("独立副屏","Background display")
      note.text=when{
        hidden || held->stage.optString("detail").ifBlank{display}
        app.isNotBlank() && !focus.contains(app)->if(focus==display)app else "$display · $app"
        else->display
      }
      note.visibility=if(note.text==focus)View.GONE else View.VISIBLE
      counter.text=if(n>0 && !hidden) "$cursor / $n" else ""
      counter.visibility=if(counter.text.isNotBlank())View.VISIBLE else View.GONE
      paused=held
      root.contentDescription=listOf(title.text,note.text,counter.text,t("查看副屏","View display"))
        .filter{it.isNotBlank()}.joinToString("，")
      root.visibility=View.VISIBLE
      if(fresh){
        root.animate().cancel()
        val animate=ValueAnimator.areAnimatorsEnabled()
        root.alpha=if(animate).42f else 1f
        root.translationY=if(animate)px(8).toFloat() else 0f
        if(animate)root.animate().translationY(0f).alpha(1f).setDuration(185)
          .setInterpolator(DecelerateInterpolator(1.6f)).start()
      }
    }
  }
}
