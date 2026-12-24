package app.kivio.agent

import android.graphics.*
import android.view.*
import android.widget.*
import kotlin.math.*

internal class VoiceDataCard(
  private val ui:SheetViews,
  private val box:LinearLayout,
  private val data:MobilePresentation.Visual,
  private var state:OverlayReply.DisplayState,
  private val showSource:(()->Unit)?=null,
  private val persist:(OverlayReply.DisplayState)->Boolean
) {
  private val ordered=data.type=="line"
  private val low=data.items.indices.minOf(data::number).coerceAtMost(0.0)
  private val high=data.items.indices.maxOf(data::number).coerceAtLeast(0.0)
  private val maxIndex=data.items.indices.maxByOrNull(data::number)?:0
  private val distinct=data.items.any{it.value?.toDouble()!=data.number(maxIndex)}
  private val start=if(high==low)0f else (-low/(high-low)).toFloat()
  private val amounts=FloatArray(data.items.size){if(high==low)0f else ((data.number(it)-low)/(high-low)).toFloat()}
  private val detail=ui.column()
  private val caption=ui.label("",13,ui.faint)
  private val value=ui.label("",23,ui.ink,true)
  private val switch=ui.label("",13,ui.blue,true)
  private val indicators=mutableListOf<(Int)->Unit>()
  private val deltaUnit get()=if(data.unit.trim()=="%")ui.t("个百分点","pp") else data.unit
  private fun change(i:Int)=if(i==0)ui.t("首个数据点","First point") else
    ui.t("较上项 ","Change ")+data.format(data.difference(i),deltaUnit)
  private var available=0
  private val fontScale get()=max(1f,ui.context.resources.configuration.fontScale)
  private val compact get()=available>0 && available<ui.px(215)*fontScale
  private fun stackRows(table:Boolean):Boolean=with(ui){
    if(available<=0)return false
    val columns=table && ordered
    val cell=(available-px(if(columns)32 else 25))/(if(columns)3.35f else 2.35f)
    val name=label("",14).paint
    val amount=label("",15,ink,true).paint
    cell<px(62)*fontScale || data.items.indices.any{i->
      name.measureText(data.items[i].label)>cell*2 ||
        amount.measureText(if(table)data.items[i].value.toString() else data.label(i))>cell*1.35f ||
        columns && name.measureText(data.difference(i))>cell
    }
  }
  private fun update(next:OverlayReply.DisplayState):Boolean{
    if(next==state)return true
    if(!persist(next)){
      caption.text=ui.t("本次选择未保存","Couldn’t save this selection.")
      caption.announceForAccessibility(caption.text)
      return false
    }
    state=next
    box.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    return true
  }
  private fun recipe()=with(ui){
    val controls=box.put(row(),top=9)
    controls.gravity=Gravity.CENTER_VERTICAL
    val group=controls.put(row(),-2,-2)
    group.gravity=Gravity.CENTER
    group.background=fill(soft,Corners.CARD)
    val minus=group.put(label("−",21,blue,true),44,44)
    val text=group.put(label("",17,blue,true),44,-2)
    val plus=group.put(label("+",21,blue,true),44,44)
    val reset=controls.put(label("",13,blue),44,0,1f,start=9)
    text.minimumWidth=px(55)
    text.gravity=Gravity.CENTER
    text.setFontFeatureSettings("tnum")
    text.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    reset.gravity=Gravity.END or Gravity.CENTER_VERTICAL
    minus.contentDescription=ui.t("减少一份","Decrease")
    plus.contentDescription=ui.t("增加一份","Increase")
    for(button in listOf(minus,plus)){
      button.isFocusable=true
      button.gravity=Gravity.CENTER
    }
    val cells=data.items.mapIndexed{i,item->
      box.put(View(context).apply{setBackgroundColor(ui.line)},1,top=if(i==0)8 else 0)
      val line=box.put(row())
      line.gravity=Gravity.CENTER_VERTICAL
      line.minimumHeight=px(43)
      line.setPadding(0,px(8),0,px(8))
      line.put(label(item.label,15),-2,0,1f)
      val qty=line.put(label("",16,ink,true),-2,-2,start=8)
      qty.setFontFeatureSettings("tnum")
      line.put(label(item.unit,14,secondary),-2,-2,start=5)
      qty
    }
    fun redraw(animate:Boolean){
      val count=state.servings.takeIf{it in 1..99}?:data.count
      text.text="$count "+data.unit
      minus.isEnabled=count>1
      plus.isEnabled=count<99
      for(button in listOf(minus,plus))button.alpha=if(button.isEnabled)1f else .28f
      reset.isEnabled=count!=data.base
      reset.text=if(reset.isEnabled)ui.t("还原 ","Reset to ")+data.base+" "+data.unit else ui.t("原配方","Original")
      reset.setTextColor(if(reset.isEnabled)blue else secondary)
      reset.compoundDrawablePadding=px(5)
      reset.setCompoundDrawablesRelative(null,null,if(reset.isEnabled)VoiceIcon("reset",px(14),blue)else null,null)
      cells.forEachIndexed{i,cell->
        cell.text=data.quantity(data.items[i],count)
        if(animate){
          cell.alpha=.68f
          cell.animate().alpha(1f).setDuration(185L).start()
        }
      }
    }
    fun pick(n:Int){
      if(n in 1..99 && update(state.copy(servings=n)))redraw(true)
    }
    minus.setKivioClickListener{pick(state.servings-1)}
    plus.setKivioClickListener{pick(state.servings+1)}
    reset.setKivioClickListener{pick(data.base)}
    redraw(false)
  }
  fun show()=with(ui){
    if(data.type=="recipe"){recipe();return@with}
    if(!data.numeric){sequence();return@with}
    val header=box.put(row(),top=7)
    val labels=header.put(column(),-2,0,1f)
    labels.put(caption)
    value.setFontFeatureSettings("tnum")
    value.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    labels.put(value,top=1)
    header.put(switch,-2,-2,start=7)
    switch.apply{
      background=fill(soft,Corners.CARD)
      minimumHeight=px(44)
      minimumWidth=px(44)
      gravity=Gravity.CENTER
      setPadding(px(12),px(6),px(12),px(6))
      isFocusable=true
      setKivioClickListener{
        if(!state.table && showSource!=null){
          box.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
          showSource.invoke()
          return@setKivioClickListener
        }
        if(update(state.copy(table=!state.table))){
          plot()
          detail.alpha=.45f
          detail.animate().alpha(1f).setDuration(160).start()
        }
      }
    }
    box.put(detail,top=6)
    // Use the measured card, not the physical display. A fold, split window
    // or changed font setting can leave the value much less space.
    val maxValue=data.items.indices.maxOf{value.paint.measureText(data.label(it))}
    detail.addOnLayoutChangeListener{_,l,_,r,_,_,_,_,_->
      if(r<=l || r-l==available)return@addOnLayoutChangeListener
      available=r-l
      detail.post{
        if(!detail.isAttachedToWindow)return@post
        plot()
        val limit=if(compact)px(44).toFloat() else px(44)+listOf(
          ui.t("表格","Table"),ui.t("趋势图","Line chart"),ui.t("条形图","Bar chart")
        ).maxOf{switch.paint.measureText(it)}
        val wrap=maxValue+limit+px(10)>available
        if(wrap && value.parent===labels){
          labels.removeView(value)
          box.addView(value,box.indexOfChild(detail),LinearLayout.LayoutParams(-1,-2))
        }else if(!wrap && value.parent===box){
          box.removeView(value)
          labels.put(value,top=1)
        }
      }
    }
    plot()
  }
  private fun highlight(i:Int) {
    caption.text=data.items[i].label
    value.text=data.label(i)
    indicators.forEach{it(i)}
  }
  private fun select(i:Int){
    if(update(state.copy(index=i)))highlight(i)
  }
  private fun plot()=with(ui){
    val toggle=when{!state.table->ui.t("表格","Table");ordered->ui.t("趋势图","Line chart");else->ui.t("条形图","Bar chart")}
    switch.text=if(compact)"" else toggle
    switch.setCompoundDrawables(VoiceIcon(if(state.table)"plot" else "table",px(15),blue),null,null,null)
    switch.compoundDrawablePadding=if(compact)0 else px(5)
    switch.contentDescription=ui.t("切换为","Switch to ")+toggle
    detail.removeAllViews()
    indicators.clear()
    when{
      state.table -> table()
      ordered -> graph()
      else -> bars()
    }
    highlight(state.index)
  }
  private fun rowFor(i:Int):LinearLayout=with(ui){
    val r=detail.put(row())
    r.minimumHeight=px(44)
    r.setPadding(px(7),px(8),px(7),px(8))
    r.isFocusable=true
    r.setKivioClickListener{select(i)}
    indicators.add{n->r.isSelected=n==i;r.background=if(n==i)fill(soft,Corners.INSET) else null}
    r
  }
  private fun table()=with(ui){
    val stacked=stackRows(true)
    val axis=data.axis.ifBlank{if(ordered)ui.t("时间","Time") else ui.t("项目","Item")}
    val metric=data.metric.ifBlank{ui.t("数值","Value")}+if(data.unit.isBlank())"" else " ("+data.unit+")"
    val heading=detail.put(row())
    heading.setPadding(px(7),px(6),px(7),px(7))
    if(stacked)heading.put(label("$axis · $metric",12,faint))else{
      heading.put(label(axis,12,faint),-2,0,1f)
      heading.put(label(metric,12,faint).apply{gravity=Gravity.END},-2,0,1.35f,start=5)
      val unitBreak=if(available<px(370)*fontScale)"\n" else ui.t(""," ")
      val delta=ui.t("较上项","Change")+if(data.unit.trim()=="%")unitBreak+ui.t("（百分点）","(pp)")else ""
      if(ordered)heading.put(label(delta,12,faint).apply{gravity=Gravity.END},-2,0,1f,start=5)
    }
    data.items.forEachIndexed{i,it->
      detail.put(View(context).apply{setBackgroundColor(line)},1)
      val r=rowFor(i)
      val peak=distinct && data.number(i)==data.number(maxIndex)
      val tint=if(peak)blue else ink
      r.contentDescription=it.label+" · "+data.label(i)+if(ordered && i>0)" · "+change(i)else ""
      if(stacked){
        val values=r.put(column())
        values.put(label(it.label,14,tint))
        values.put(label(data.label(i),15,tint,true).apply{setFontFeatureSettings("tnum")},top=3)
        values.put(ruler(i,peak),3,top=4)
        if(ordered && i>0)values.put(label(change(i),13,if(data.number(i)<data.number(i-1))warning else faint),top=3)
        return@forEachIndexed
      }
      r.put(label(it.label,14,tint),-2,0,1f)
      val stack=r.put(column(),-2,0,1.35f,start=5)
      stack.put(label(it.value.toString(),15,tint,true).apply{gravity=Gravity.END;setFontFeatureSettings("tnum")})
      stack.put(ruler(i,peak),3,top=3)
      if(ordered)r.put(label(data.difference(i),14,if(i>0 && data.number(i)<data.number(i-1))warning else faint).apply{
        gravity=Gravity.END;setFontFeatureSettings("tnum")
      },-2,0,1f,start=5)
    }
  }
  private fun ruler(i:Int,solid:Boolean,interactive:Boolean=false)=object:View(ui.context) {
    val brush=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
      val w=width.toFloat()
      val h=height.toFloat()
      val end=amounts[i]
      brush.color=ui.line
      c.drawRoundRect(0f,0f,w,h,h/2,h/2,brush)
      brush.color=if(data.number(i)<0)ui.warning else ui.blue
      val emphasized=if(interactive)isSelected else solid
      brush.alpha=if(emphasized)255 else 148
      c.drawRoundRect(min(start,end)*w,0f,max(start,end)*w,h,h/2,h/2,brush)
      if(interactive && start>0f){
        brush.color=ui.faint
        brush.strokeWidth=ui.px(1).toFloat()
        c.drawLine(start*w,0f,start*w,h,brush)
      }
    }
  }
  private fun bars()=with(ui){
    val stacked=stackRows(false)
    data.items.forEachIndexed{i,item->
      val stack=rowFor(i).put(column())
      val r=if(stacked)stack else stack.put(row())
      val name=label(item.label,14)
      if(stacked)r.put(name) else r.put(name,-2,0,1f)
      val amount=label(data.label(i),14,ink,true).apply{
        if(!stacked)gravity=Gravity.END
        setFontFeatureSettings("tnum")
      }
      if(stacked)r.put(amount,top=3) else r.put(amount,-2,0,1f,start=6)
      val meter=stack.put(ruler(i,false,interactive=true),7,top=6)
      indicators.add{n->
        name.setTextColor(if(i==n)ink else faint)
        amount.setTextColor(if(i==n)blue else ink)
        meter.isSelected=i==n
        meter.invalidate()
      }
    }
  }
  private fun graph()=with(ui){
    val minIndex=data.items.indices.minByOrNull(data::number)?:0
    val min=data.number(minIndex)
    val max=data.number(maxIndex)
    val points=FloatArray(data.items.size){if(!distinct).5f else ((data.number(it)-min)/(max-min)).toFloat()}
    val zero=if(distinct && min<=0 && max>=0)(-min/(max-min)).toFloat() else null
    val delta=detail.put(label("",13,secondary))
    val lower=data.items[minIndex].value.toString()
    val upper=data.items[maxIndex].value.toString()
    val wide=available>0 && maxOf(delta.paint.measureText(lower),delta.paint.measureText(upper))>available*.26f
    if(wide && distinct)detail.put(label(ui.t("最低 ","Min ")+data.label(minIndex)+
      " · "+ui.t("最高 ","Max ")+data.label(maxIndex),12,faint),top=5)
    val plot=detail.put(row(),top=6)
    val height=maxOf(114,(78+28*fontScale).toInt())
    if(!wide){
      val scale=plot.put(column(),height,-2)
      scale.gravity=Gravity.END or Gravity.CENTER_VERTICAL
      if(distinct){
        scale.put(label(upper,12,faint),-2,-2)
        scale.put(View(context),0,1,1f)
      }
      scale.put(label(lower,12,faint),-2,-2)
    }
    val graph=plot.put(VoiceTrend(ui,points,zero,::select),height,0,1f,start=if(wide)0 else 8)
    val footer=detail.put(row())
    val dense=available>0 && available<px(44)*points.size+if(wide)0 else px(46)
    fun step(offset:Int){
      val button=footer.put(ImageView(context),44,44)
      button.setImageDrawable(VoiceIcon(if(offset<0)"back" else "next",px(19),blue))
      button.scaleType=ImageView.ScaleType.CENTER
      button.contentDescription=if(offset<0)ui.t("上一项","Previous point") else ui.t("下一项","Next point")
      button.isFocusable=true
      button.setKivioClickListener{
        val i=state.index+offset
        if(i in points.indices)select(i)
      }
      indicators.add{i->
        button.isEnabled=i+offset in points.indices
        button.alpha=if(button.isEnabled)1f else .35f
      }
    }
    if(dense)step(-1)
    for(i in listOf(0,points.lastIndex))footer.put(label(data.items[i].label,12,faint).apply{
      if(i>0)gravity=Gravity.END
      maxLines=1
      ellipsize=android.text.TextUtils.TruncateAt.END
    },-2,0,1f)
    if(dense)step(1)
    graph.setKivioClickListener{select((state.index+1)%amounts.size)}
    indicators.add{i->
      delta.text=change(i)
      graph.active=i
      graph.contentDescription=data.items[i].label+" "+data.label(i)+" · "+delta.text+ui.t("，轻触选择下一项",", tap for next")
    }
  }
  private fun sequence()=with(ui){
    val checklist=data.type=="checklist"
    val refresh=mutableListOf<()->Unit>()
    if(checklist){
      val head=box.put(row(),top=9)
      val track=head.put(object:View(context){
        val brush=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c:Canvas){
          val h=height.toFloat()
          brush.color=ui.soft
          c.drawRoundRect(0f,0f,width.toFloat(),h,h/2,h/2,brush)
          brush.color=ui.success
          c.drawRoundRect(0f,0f,width.toFloat()*state.marked.size/data.items.size,h,h/2,h/2,brush)
        }
      },4,0,1f)
      caption.textSize=12f
      head.put(caption,-2,-2,start=10)
      refresh.add{caption.text=ui.t("已勾选 ","Checked ")+state.marked.size+"/"+data.items.size;track.invalidate()}
    }
    data.items.forEachIndexed{i,item->
      if(i>0)box.put(View(context).apply{setBackgroundColor(line)},1)
      val r=box.put(row())
      r.minimumHeight=px(48)
      r.setPadding(0,px(9),0,px(9))
      val mark=r.put(label(if(checklist)"" else (i+1).toString(),13,blue,true).apply{
        gravity=Gravity.CENTER;background=fill(soft,Corners.PILL)
      },22,22)
      val labels=r.put(column(),-2,0,1f,start=11)
      val title=labels.put(label(item.label,15,ink,true))
      if(item.detail.isNotBlank())labels.put(label(item.detail,13,faint),top=3)
      if(checklist){
        refresh.add{
          val done=i in state.marked
          mark.background=if(done)fill(success,Corners.PILL) else fill(card,Corners.PILL,strong)
          mark.text=if(done)"✓" else ""
          mark.setTextColor(card)
          title.setTextColor(if(done)faint else ink)
          title.paintFlags=if(done)title.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
          r.isSelected=done
          r.contentDescription=item.label+if(done)ui.t("，已完成",", complete") else ui.t("，未完成",", incomplete")
        }
        r.isFocusable=true
        r.setKivioClickListener{
          val marked=if(i in state.marked)state.marked-i else state.marked+i
          if(update(state.copy(marked=marked))){
            refresh.forEach{it()}
            mark.scaleX=.76f;mark.scaleY=.76f
            mark.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
          }
        }
      }
    }
    refresh.forEach{it()}
  }
}

private class VoiceTrend(private val ui:SheetViews,private val series:FloatArray,private val zero:Float?,
                         private val choose:(Int)->Unit):View(ui.context) {
  private val d=resources.displayMetrics.density
  private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
  private val path=Path()
  private val dash=DashPathEffect(floatArrayOf(3*d,5*d),0f)
  private var pressing=-1
  var active=0
    set(value){field=value;invalidate()}
  init{isFocusable=true}
  private fun x(i:Int):Float{
    val inset=min(22*d,width.toFloat()/series.size/2)
    return inset+(width-2*inset)*i/(series.size-1)
  }
  private fun y(t:Float)=height-12*d-(height-24*d)*t
  override fun onTouchEvent(e:MotionEvent):Boolean {
    when(e.actionMasked){
      MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE->{
        pressing=series.indices.minByOrNull{abs(e.x-x(it))}?:0
        invalidate()
      }
      MotionEvent.ACTION_CANCEL->{pressing=-1;invalidate()}
      MotionEvent.ACTION_UP->performClick()
    }
    return true
  }
  override fun performClick():Boolean{
    if(pressing<0)return super.performClick()
    val index=pressing
    pressing=-1
    choose(index)
    invalidate()
    return true
  }
  override fun onDraw(c:Canvas){
    val idx=if(pressing<0)active else pressing
    p.color=ui.line;p.strokeWidth=d;p.style=Paint.Style.STROKE;p.pathEffect=dash
    if(series.all{it==.5f})c.drawLine(0f,y(.5f),width.toFloat(),y(.5f),p)
    else for(i in 0..1)c.drawLine(0f,y(i.toFloat()),width.toFloat(),y(i.toFloat()),p)
    c.drawLine(x(idx),y(0f),x(idx),y(1f),p)
    p.pathEffect=null
    if(zero!=null){
      p.color=ui.strong
      c.drawLine(0f,y(zero),width.toFloat(),y(zero),p)
    }
    path.rewind()
    series.forEachIndexed{i,t->if(i==0)path.moveTo(x(i),y(t)) else path.lineTo(x(i),y(t))}
    p.color=ui.blue;p.alpha=255;p.strokeWidth=2.3f*d;p.style=Paint.Style.STROKE
    c.drawPath(path,p)
    p.style=Paint.Style.FILL
    series.forEachIndexed{i,t->
      p.color=ui.blue
      if(i==idx){
        p.alpha=38
        c.drawCircle(x(i),y(t),11*d,p)
        p.alpha=255
      }
      c.drawCircle(x(i),y(t),d*if(i==idx)5 else 3,p)
      p.color=ui.bg
      c.drawCircle(x(i),y(t),d*if(i==idx)2.4f else 1.5f,p)
    }
  }
}
