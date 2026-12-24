package app.kivio.agent

import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import org.json.JSONObject

/** The wake window stays open during preview, edit, duplicate check and save. */
internal class VoiceSkillCard(
  private val ui:SheetViews,
  initial:SkillTicket,
  head:LinearLayout,
  parent:LinearLayout,
  private val showTop:()->Unit,
  private val check:(String,(String?)->Unit)->Unit,
  private val write:(SkillTicket,JSONObject,String)->SkillTicket?,
) {
  private var ticket=initial
  private val panel=with(ui){parent.put(column(),top=5)}
  private val entry=ui.label("",13,ui.blue,true)
  private var request=0
  private var draft=JSONObject(initial.row)
  private var busy=false
  private var tab="preview"
  init{
    with(ui){
      if(head.childCount==0 || (head.getChildAt(head.childCount-1).layoutParams as? LinearLayout.LayoutParams)?.weight==0f)
        head.put(View(context),1,0,1f)
      head.put(entry,42,-2,start=6)
      entry.isFocusable=true
      entry.setPadding(px(6),0,px(5),0)
      entry.setKivioClickListener{
        if(!back()){
          draft=JSONObject(ticket.row)
          preview()
        }
      }
      panel.background=outline(Corners.CARD)
      panel.setPadding(px(14),px(12),px(14),px(13))
      panel.visibility=View.GONE
      update()
    }
  }
  private fun update():Unit=with(ui){
    entry.text=if(ticket.saved)ui.t("查看技能","View skill") else ui.t("存为技能","Save skill")
    entry.setCompoundDrawables(VoiceIcon(if(ticket.saved)"star" else "save",px(15),blue),null,null,null)
    entry.compoundDrawablePadding=px(5)
  }
  fun back():Boolean{
    if(panel.visibility!=View.VISIBLE)return false
    if(tab=="preview" || tab=="saved" || busy)close()
    else if(tab=="refine")editor() else preview()
    return true
  }
  fun close(){
    request++
    busy=false
    hideKeyboard()
    panel.visibility=View.GONE
    panel.removeAllViews()
  }
  private fun hideKeyboard(){
    val field=panel.findFocus()?:return
    ui.context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken,0)
    field.clearFocus()
  }
  private fun start(page:String,caption:String):Unit=with(ui){
    request++
    tab=page
    busy=false
    hideKeyboard()
    panel.visibility=View.VISIBLE
    panel.removeAllViews()
    val heading=panel.put(row())
    heading.put(label(caption,14,secondary,true),-2,0,1f)
    heading.put(label(ui.t("关闭","Close"),14,blue).apply{
      gravity=Gravity.CENTER
      isFocusable=true
      setKivioClickListener{close()}
    },40,48)
    panel.alpha=.72f
    panel.animate().alpha(1f).setDuration(135).start()
    panel.post{if(panel.isAttachedToWindow && panel.visibility==View.VISIBLE)showTop()}
  }
  private fun card(value:JSONObject):Unit=with(ui){
    panel.put(label(value.getString("name"),17,ink,true),top=2)
    val brief=value.optString("brief")
    if(brief.isNotEmpty() && brief!=value.optString("name"))
      panel.put(label(brief,13,secondary),top=4)
    panel.put(label(value.getString("instructions"),15,ink).apply{setLineSpacing(px(5).toFloat(),1f)},top=10)
    value.optString("starter").takeIf{it.isNotBlank()}?.let{example->
      val sample=panel.put(column(),top=10)
      sample.background=fill(soft,Corners.INSET)
      sample.setPadding(px(12),px(10),px(12),px(10))
      sample.put(label(ui.t("下次可以这样说","Try saying"),13,secondary))
      sample.put(label(example,14,ink),top=4)
    }
  }
  private fun buttons(main:String,other:String,primary:()->Unit,extra:()->Unit):Unit=with(ui){
    val actions=panel.put(row(),top=14)
    actions.put(chip(other){if(!busy)extra()},43,0,1f)
    actions.put(chip(main,true){if(!busy)primary()},43,0,1.35f,start=8)
  }
  private fun preview(error:String=""):Unit=with(ui){
    start("preview",if(ticket.saved)ui.t("我的技能","My skill") else ui.t("存为技能","Save skill"))
    if(error.isNotEmpty())panel.put(label(error,14,warning))
    card(draft)
    if(ticket.saved && draft.toString()==ticket.row)
      buttons(ui.t("编辑内容","Edit"),ui.t("完成","Done"),{editor()},{close()})
    else buttons(ui.t("保存技能","Save skill"),ui.t("编辑内容","Edit"),{inspect("save")},{editor()})
  }
  private fun editor():Unit=with(ui){
    start("edit",if(ticket.saved)ui.t("编辑技能","Edit skill") else ui.t("新建技能","New skill"))
    fun input(key:String,title:String,cap:Int){
      panel.put(label(title,13,secondary,true),top=13)
      panel.put(field(title).apply{
        contentDescription=title
        setPadding(px(14),px(11),px(14),px(11))
        if(key=="name")setSingleLine() else {
          setSingleLine(false)
          minLines=if(key=="instructions")3 else 1
          maxLines=if(key=="instructions")10 else 4
        }
        filters=arrayOf(InputFilter.LengthFilter(cap))
        setText(draft.optString(key))
        addTextChangedListener(object:android.text.TextWatcher{
          override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
          override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
          override fun afterTextChanged(s:android.text.Editable?){draft.put(key,s?.toString()?.trim().orEmpty())}
        })
      },top=5)
    }
    input("name",ui.t("名称","Name"),36)
    input("brief",ui.t("适用场景","When to use"),92)
    input("instructions",ui.t("步骤与输出","Steps and output"),1200)
    input("starter",ui.t("示例指令","Example prompt"),240)
    if(ticket.online){
      panel.put(label(ui.t("智能精简会将当前技能交给模型","Refining sends this skill to the model."),13,secondary),top=8)
      panel.put(chip(ui.t("智能精简","Refine")){inspect("refine")},42,top=6)
    }
    buttons(ui.t("保存技能","Save skill"),ui.t("取消","Cancel"),{inspect("save")},{draft=JSONObject(ticket.row);preview()})
  }
  private fun inspect(mode:String):Unit=with(ui){
    if(busy)return@with
    if(draft.optString("name").isBlank() || draft.optString("instructions").isBlank()){
      preview(ui.t("请填写名称和步骤","Enter a name and steps."))
      return@with
    }
    if(mode=="save" && ticket.saved && draft.toString()==ticket.row){
      preview()
      return@with
    }
    start("pending",if(mode=="refine")ui.t("正在精简…","Refining…") else ui.t("正在检查已有技能…","Checking your skills…"))
    card(draft)
    busy=true
    val current=request
    check(ticket.check(mode,draft)){raw->
      if(request!=current || !panel.isAttachedToWindow)return@check
      busy=false
      val result=raw?.let{runCatching{JSONObject(it)}.getOrNull()}
      when(result?.optString("action")){
        "save"->commit(draft,"save")
        "reuse"->{
          start("duplicate",ui.t("已经有这项技能","Already saved"))
          card(result.optJSONObject("original")?:draft)
          panel.put(chip(ui.t("完成","Done"),true){close()},43,top=12)
        }
        "refine","merge","compare"->compare(result)
        "unavailable"->preview(ui.t("暂时无法精简，已保留原文","Couldn’t refine. Original kept."))
        else->preview(ui.t("技能库已变化，请重新打开","The library has changed. Reopen it."))
      }
    }
  }
  private fun compare(result:JSONObject,originals:Boolean=false):Unit=with(ui){
    val proposal=result.optJSONObject("proposal")
    val refine=result.optString("action")=="refine"
    val original=result.optJSONObject("original")
    start(if(refine)"refine" else "compare",when{
      refine->ui.t("精简预览","Refined skill")
      proposal!=null->ui.t("建议合并","Merge suggestion")
      else->ui.t("请对比两份技能","Compare skills")
    })
    if(proposal!=null)card(proposal)
    else panel.put(label(ui.t("步骤顺序或长度不适合直接合并。","The length or order of steps makes an automatic merge unsafe."),14,secondary))
    if(proposal!=null)panel.put(label(if(originals)ui.t("收起原文","Hide original") else ui.t("查看原文","Show original"),14,blue).apply{
      isFocusable=true
      setKivioClickListener{compare(result,!originals)}
    },42,top=6)
    if(originals || proposal==null){
      if(original!=null){
        panel.put(label(ui.t("原有技能","Existing skill"),13,blue,true),top=10)
        card(original)
      }
      panel.put(label(if(refine)ui.t("精简前","Before") else ui.t("本次内容","New content"),13,blue,true),top=10)
      card(draft)
    }
    if(proposal!=null){
      buttons(if(refine)ui.t("采用并编辑","Edit proposal") else ui.t("确认合并","Merge"),ui.t("取消","Cancel"),{
        if(refine){draft=proposal;editor()}else commit(proposal,"merge")
      },{if(refine)editor()else preview()})
    }
    if(!refine && original!=null && !SkillRecipes.matches(original,ticket.source)){
      panel.put(chip(if(ticket.saved)ui.t("仅更新当前技能","Update this skill only") else ui.t("分开保存","Save separately")){commit(draft,"save")},43,top=10)
    }
  }
  private fun commit(value:JSONObject,mode:String):Unit=with(ui){
    val next=write(ticket,value,mode)
    if(next==null){
      preview(ui.t("未能保存，请在技能库确认版本与剩余空间","Check the skill version and storage before saving again."))
      return@with
    }
    ticket=next
    update()
    draft=JSONObject(next.row)
    if(mode=="undo"){preview();return@with}
    start("saved",if(mode=="merge")ui.t("已合并","Merged") else ui.t("已保存","Saved"))
    card(draft)
    if(mode=="merge")buttons(ui.t("完成","Done"),ui.t("撤销合并","Undo merge"),{close()},{commit(draft,"undo")})
    else panel.put(chip(ui.t("完成","Done"),true){close()},43,top=14)
  }
}
