package app.kivio.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.*
import android.widget.*
import android.speech.*
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.views.ExpoView
import expo.modules.kotlin.viewevent.EventDispatcher

/** The inline and heads-up hosts render the very same control tree. */
internal class ReviewCard(context:Context,val priority:Int):LinearLayout(context){
  val top get()=priority==1
  var bound:ReviewSpec?=null
    private set
  var chat=""
  var extraSpace=0
    set(value){if(value!=field){field=value;requestLayout()}}
  var ownerResumed:()->Boolean={false}
  var active=false
    set(value){
      field=value
      if(isAttachedToWindow)ReviewHub.refresh()
    }
  var onUpdate:(()->Unit)?=null
  var onClosed:(()->Unit)?=null
  var onFocus:(()->Unit)?=null
  var onChange:(()->Unit)?=null
  var returnToApp:(()->Unit)?=null
  var onExpand:(()->Unit)?=null
  private var capture:WakeRecognizer?=null
  private var interpreting:TaskResearch.Online?=null
  private fun cancelInterpretation(){
    val pending=interpreting?:return
    interpreting=null
    pending.cancel()
  }
  private var speaker:VoiceMark?=null
  private var onVoiceEnd:(()->Unit)?=null
  private var fit:((Int,Int)->Unit)?=null
  override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int){
    val available=if(MeasureSpec.getMode(heightMeasureSpec)==MeasureSpec.UNSPECIFIED)Int.MAX_VALUE
      else MeasureSpec.getSize(heightMeasureSpec)
    fit?.invoke(MeasureSpec.getSize(widthMeasureSpec),available)
    super.onMeasure(widthMeasureSpec,heightMeasureSpec)
  }
  private val end=Runnable{stopVoice()}
  init{
    orientation=VERTICAL
    visibility=GONE
    filterTouchesWhenObscured=true
    isSaveEnabled=false
    importantForAutofill=IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
  }
  fun accepts(spec:ReviewSpec)=active && isAttachedToWindow && windowVisibility==VISIBLE &&
    (parent as? View)?.isShown==true &&
    // An in-app modal takes focus from React without leaving the conversation.
    // Keep its existing card in place until the activity is actually paused.
    (top || hasWindowFocus() || (priority==2 && bound===spec && ownerResumed())) &&
    (priority!=2 || chat==spec.chat)
  override fun onAttachedToWindow(){
    super.onAttachedToWindow()
    ReviewHub.attach(this)
  }
  override fun onDetachedFromWindow(){
    active=false
    if(closingTicket){removeCallbacks(finishClose);finishClose.run()}
    ReviewHub.detach(this)
    super.onDetachedFromWindow()
  }
  override fun onWindowFocusChanged(hasWindowFocus:Boolean){
    super.onWindowFocusChanged(hasWindowFocus)
    if(!hasWindowFocus)stopVoice()
    if(isAttachedToWindow)ReviewHub.refresh()
  }
  // Hold the occupied hit area for the tail of a double tap. Immediately
  // collapsing a resolved card puts Pause, or another app, under the thumb.
  private var resolving=false
  private var closingTicket=false
  private val finishClose=Runnable{
    if(bound==null){
      closingTicket=false
      removeAllViews()
      visibility=GONE
      onClosed?.invoke()
      onUpdate?.invoke()
    }
  }
  override fun dispatchTouchEvent(e:android.view.MotionEvent):Boolean =
    closingTicket || super.dispatchTouchEvent(e)
  fun bind(spec:ReviewSpec?){
    if(bound===spec)return
    cancelInterpretation()
    val closing=bound!=null
    if(closing && hasWindowFocus()){
      (findFocus() as? EditText)?.let{ editor->
        if(android.os.Build.VERSION.SDK_INT>=30)
          editor.windowInsetsController?.hide(android.view.WindowInsets.Type.ime())
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
          ?.hideSoftInputFromWindow(editor.windowToken,0)
        editor.clearFocus()
      }
    }
    onVoiceEnd=null
    fit=null
    stopVoice()
    speaker=null
    bound=spec
    removeCallbacks(finishClose)
    animate().cancel()
    closingTicket=spec==null && closing && resolving && isAttachedToWindow
    if(closingTicket){
      if(android.animation.ValueAnimator.areAnimatorsEnabled())
        animate().alpha(.12f).translationY(if(top)-10f else 8f).setDuration(230).start()
      postDelayed(finishClose,310)
      return
    }
    removeAllViews()
    visibility=if(spec==null)GONE else VISIBLE
    if(spec==null){
      if(closing)onClosed?.invoke()
      onUpdate?.invoke()
      return
    }
    with(SheetViews(context)){
      val root=this@ReviewCard
      val inset=if(priority==3)5 else 17
      val compact=resources.configuration.screenHeightDp in 1..440
      root.background=when{
        top->fill(card,Corners.SHEET)
        priority==3->null
        else->outline(Corners.DIALOG)
      }
      root.setPadding(px(inset),px(if(priority==3)0 else if(compact)11 else 16),
        px(inset),px(if(priority==3)4 else if(compact)10 else 15))
      val lookup=spec.lookupApp.isNotBlank()
      val help=spec.help
      val input=spec.input
      val select=input.requiresChoice
      val channel=!lookup && spec.recipient.isNotEmpty()
      val friend=spec.choices.singleOrNull()
      val target=friend?.name?:spec.recipient
      val options=mutableListOf<LinearLayout>()
      val heading=root.put(row())
      val host=PhoneHost.get(context)
      val actor=host.currentBot()
      val name=if(actor.isEmpty())"Kivio" else host.wakeChoices()[actor]?.name?:"Kivio"
      val tint=androidx.core.graphics.ColorUtils.blendARGB(card,blue,if(android.graphics.Color.luminance(card)>.4).09f else .21f)
      fun TextView.clean(){
        includeFontPadding=false
        setLineSpacing(0f,1.04f)
      }
      speaker=heading.put(VoiceMark(context,blue,onBlue),30,30)
      heading.put(label(name,14,ink,true).apply{
        clean()
        maxLines=1
        ellipsize=android.text.TextUtils.TruncateAt.END
        maxWidth=minOf(px(152),resources.displayMetrics.widthPixels/3)
      },-2,-2,start=8)
      heading.put(View(context).apply{background=fill(faint,Corners.PILL);alpha=.55f},3,3,start=9)
      val messageApp=spec.messageApp
      val subtitle=when{
        help!=null->if(help.retry)t("尚未执行","Not started") else t("需要补充","More details")
        lookup->spec.lookupApp
        spec.contact && messageApp==null->t("联系人","Contacts")
        spec.onScreen && messageApp!=null->t("${messageApp.label} · 主屏","${messageApp.title(true)} · On screen")
        channel && messageApp!=null->t("${messageApp.label} 消息","${messageApp.title(true)} message")
        else->t("待确认","Review")
      }
      heading.put(label(subtitle,14,faint).apply{
        clean()
        maxLines=1
        ellipsize=android.text.TextUtils.TruncateAt.END
      },-2,0,1f,start=8)
      if(priority==3)heading.put(VoiceButton(context,"expand",this).apply{
        update("expand",t("展开对话","Open chat"))
        setKivioClickListener{onExpand?.invoke()}
      },38,42)
      val details=column()
      val scroll=object:ScrollView(context){
        override fun dispatchTouchEvent(event:MotionEvent):Boolean{
          // Keep a drag on long choices inside this card instead of moving
          // the surrounding chat or dismissing the assistant sheet.
          if(event.actionMasked==MotionEvent.ACTION_DOWN && (canScrollVertically(-1)||canScrollVertically(1)))
            parent?.requestDisallowInterceptTouchEvent(true)
          return super.dispatchTouchEvent(event)
        }
        override fun onMeasure(w:Int,h:Int){
          // Only this child has weight. Respect the exact space left after
          // LinearLayout measures the editor, actions and heading.
          if(MeasureSpec.getMode(h)==MeasureSpec.EXACTLY){
            super.onMeasure(w,h)
            return
          }
          // Floating choices can use the available screen above the fixed
          // editor and buttons. A fixed chat-sized viewport clipped the last
          // remark even on tall phones. AT_MOST keeps short cards compact.
          val cap=px(when {
            compact -> 125
            select && priority!=2 -> (resources.configuration.screenHeightDp*3/5).coerceAtLeast(314)
            this@ReviewCard.top -> 370
            else -> 314
          })
          val height=if(MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED)cap
            else minOf(MeasureSpec.getSize(h),cap)
          super.onMeasure(w,MeasureSpec.makeMeasureSpec(height,MeasureSpec.AT_MOST))
          if(priority==3 && extraSpace>0){
            val space=if(MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED)measuredHeight+extraSpace
              else MeasureSpec.getSize(h)
            super.onMeasure(w,MeasureSpec.makeMeasureSpec(minOf(space,measuredHeight+extraSpace),MeasureSpec.EXACTLY))
          }
        }
      }
      scroll.addView(details)
      scroll.isFillViewport=false
      scroll.isVerticalScrollBarEnabled=true
      scroll.kivioBar(this)
      scroll.overScrollMode=View.OVER_SCROLL_IF_CONTENT_SCROLLS
      root.put(scroll,weight=1f,top=if(compact||priority==3)6 else 14)
      val headline=when{
        help!=null || lookup || spec.spelling || spec.contact->spec.title
        spec.offer->t("在主屏查找「$target」并发送？","Find $target and send on screen?")
        channel->t("发给「$target」吗？","Send to $target?")
        else->spec.title
      }
      val titleRow=details.put(row())
      titleRow.put(label(headline,if(compact)18 else 20,ink,true).apply{
        clean()
        if(android.os.Build.VERSION.SDK_INT>=28)typeface=android.graphics.Typeface.create(typeface,610,false)
        if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
      },-2,0,1f)
      if(!spec.contact && friend!=null && friend.detail.isNotBlank()){
        val badge=friend.detail.length<=8 && resources.configuration.fontScale<=1.22f &&
          target.length<=10 && resources.configuration.screenWidthDp>=356
        if(badge)titleRow.put(label(friend.detail,13,faint,true).apply{
          clean()
          gravity=Gravity.CENTER
          setPadding(px(10),px(4),px(10),px(4))
          background=fill(soft,Corners.PILL)
        },-2,-2,start=8)
        else details.put(label(friend.detail,14,faint).apply{clean()},top=4)
      }
      if(spec.explanation.isNotBlank())details.put(label(spec.explanation,14,faint).apply{
        clean()
        setLineSpacing(px(2).toFloat(),1f)
      },top=5)
      val preview=details.put(row(),top=if(compact)7 else 12)
      if(spec.body.isBlank())preview.visibility=GONE
      preview.background=fill(soft,Corners.FIELD)
      preview.setPadding(px(12),px(if(compact)7 else 11),px(12),px(if(compact)7 else 11))
      preview.put(View(context).apply{background=fill(blue,Corners.PILL);alpha=.78f},-1,3)
      preview.put(label(spec.body,16,ink).apply{
        clean()
        setLineSpacing(px(3).toFloat(),1f)
      },-2,0,1f,start=10)
      val note=label("",13,faint).apply{visibility=GONE}
      root.put(note)
      // A correction belongs to this ticket. Keep it below the scrollable
      // choices on all three surfaces, including a single suggested match.
      val alternatives=spec.choices.isNotEmpty()
      val edit=field(when{
        help!=null->help.hint.ifBlank{t("补充信息…","Add details…")}.let{
          if(alternatives)t("其他，$it","Other · $it") else it
        }
        lookup && alternatives->t("其他，输入准确名称","Other name…")
        spec.contact && messageApp==null->t("输入应用名、姓名或分组","App, name or group")
        spec.contact && alternatives->t("其他，输入好友备注名","Other saved name…")
        spec.spelling->t("其他，输入完整正文","Other message text…")
        lookup->t("输入准确名称","Enter a name")
        spec.contact->t("输入好友备注名","Friend’s exact name")
        else->t("补充或修改…","Add details…")
      })
      edit.visibility=if(spec.showEditor || input.draft.isNotBlank())VISIBLE else GONE
      // Do not truncate a spoken correction to a valid-looking partial
      // name. Apply the actual name limit after interpreting the reply.
      edit.filters=arrayOf(android.text.InputFilter.LengthFilter(if(spec.contact || spec.contactProfile.isNotBlank())1200 else if(lookup)80 else if(spec.spelling)220 else 1200))
      edit.importantForAutofill=IMPORTANT_FOR_AUTOFILL_NO
      edit.maxLines=if(compact)1 else 2
      edit.setHorizontallyScrolling(compact)
      edit.isSaveEnabled=false
      edit.imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
      val footer=root.put(column().apply{gravity=Gravity.CENTER_VERTICAL})
      footer.put(edit,top=8)
      val buttons=row()
      footer.put(buttons,top=if(compact)10 else 16)
      var tight=false
      fun hideKeyboard(){
        edit.clearFocus()
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
          ?.hideSoftInputFromWindow(edit.windowToken,0)
      }
      fun resolve(index:Int,words:String?=null,parsed:String?=null){
        if(bound!==spec || resolving)return
        val profile=spec.contactProfile
        if(index==ReviewSpec.DECLINE)cancelInterpretation()
        if(interpreting!=null)return
        if(index==ReviewSpec.SUPPLEMENT && words!=null && parsed==null && profile.isNotBlank() && profile!=OFFLINE){
          val request=ContactAnswer.request(words)
          if(request!=null){
            if(!ReviewHub.canAnswer(root,spec,index,words))return
            val task=TaskResearch.Online{host.executionConfiguration(profile)}
            interpreting=task
            note.text=t("正在核对补充的姓名…","Checking the name…")
            note.visibility=VISIBLE
            val timeout=Runnable{
              if(interpreting===task && bound===spec){
                cancelInterpretation()
                note.text=t("核对超时。请用引号标出完整备注名。","Timed out. Enter the exact name in quotes.")
              }
            }
            root.postDelayed(timeout,6000L)
            kotlin.concurrent.thread(name="kivio-contact-reply"){
              val result=runCatching{task.interpret(request,ContactAnswer.RULE)}.getOrDefault("")
              root.post{
                root.removeCallbacks(timeout)
                if(interpreting!==task || bound!==spec)return@post
                interpreting=null
                if(input.answer()==(index to words) && capture==null)
                  resolve(index,words,result.takeIf{host.executionConfiguration(profile)!=null}.orEmpty())
              }
            }
            return
          }
        }
        resolving=true
        val ok=try{ReviewHub.answer(root,spec,index,words,parsed)}finally{resolving=false}
        if(!ok && bound===spec){
          note.visibility=VISIBLE
          note.text=if(profile.isNotBlank() && words!=null)
            t("请只补充一位好友的完整备注名，可用引号标出。","Enter one exact saved name. You can use quotation marks.")
            else t("未能核对，请检查内容或取消。","Check the details or cancel.")
        }else if(ok && index!=ReviewSpec.DECLINE && returnToApp!=null &&
          (spec.offer && words==null || spec.onScreen && (spec.contact || spec.spelling))){
          // A full assistant sheet keeps the input focus even when an
          // activity behind it resumes. Give focus back after this choice.
          returnToApp?.invoke()
        }else onChange?.invoke()
      }
      val direct=when{
        help?.retry==true->t("重试","Retry")
        help!=null && friend!=null->t("是，继续","Yes, continue")
        help!=null->t("继续","Continue")
        lookup && friend!=null->t("是，查看","Yes, view")
        lookup->t("继续","Continue")
        spec.controls->t("开启操控并继续","Enable & continue")
        spec.offer->t("在主屏继续","Continue on screen")
        spec.recheck->t("继续","Continue")
        spec.chooseOnly->t("选择写法","Choose text")
        spec.spelling->t("确认发送","Send")
        spec.onScreen && !spec.contact->t("打开并发送","Open & send")
        spec.contact && !alternatives->t("查找","Find")
        channel && (!spec.contact || spec.choices.isNotEmpty())->t("确认发送","Send")
        else->t("确认","Confirm")
      }
      val follow=when {
        help!=null->t("继续","Continue")
        spec.contact || lookup->t("查找","Find")
        spec.spelling->t("发送此正文","Send this text")
        host.approvalLevel()=="always"->t("提交给模型","Ask model")
        else->t("提交补充","Update")
      }
      val yes=chip(direct,true){
        if(capture!=null || bound!==spec)return@chip
        if(tight && input.draft.isBlank()){hideKeyboard();return@chip}
        val (index,words)=input.answer()?:return@chip
        resolve(index,words)
      }
      fun ready(ok:Boolean){yes.isEnabled=ok;yes.alpha=if(ok)1f else .48f}
      val marks=mutableListOf<View>()
      fun refreshAction(notify:Boolean=true){
        val hasText=input.draft.isNotBlank()
        val revising=edit.visibility==VISIBLE && !spec.showEditor
        val fold=tight && !hasText
        yes.text=if(fold)t("收起","Hide") else if(hasText || capture!=null || revising || (select && !alternatives))follow else direct
        ready(capture==null && (fold || (!revising || hasText) && input.answer()!=null))
        options.forEachIndexed{j,v->
          val chosen=j==input.selected
          if(v.isSelected!=chosen || marks[j].background==null){
            v.isSelected=chosen
            v.background=if(chosen)fill(tint,Corners.INSET)else null
            marks[j].background=if(chosen)fill(blue,Corners.PILL).apply{setStroke(px(5),blue);setColor(onBlue)}
              else fill(android.graphics.Color.TRANSPARENT,Corners.PILL).apply{setStroke(px(2),faint);alpha=132}
          }
        }
        if(notify)onUpdate?.invoke()
      }
      // A remembered match may be highlighted, but never preselects one of several people.
      if(select && (spec.choices.size>1 || spec.contact && alternatives)){
        val list=details.put(column(),top=8)
        spec.choices.forEachIndexed{i,choice->
          val option=list.put(row(),top=2)
          val optionName=listOf(choice.name,choice.detail).filter{it.isNotBlank()}.joinToString(" · ")
          val last=i==spec.previous
          option.apply{
            minimumHeight=px(49)
            isFocusable=true
            contentDescription=optionName+if(last)t("，上次选择",", previous choice")else ""
            setPadding(px(10),px(6),px(12),px(6))
            setKivioClickListener{
              if(bound!==spec || resolving || !input.choose(i))return@setKivioClickListener
              stopVoice()
              note.visibility=GONE
              if(edit.text.isNotEmpty())edit.text.clear()
              if(edit.hasFocus())hideKeyboard()
              refreshAction()
              if(android.animation.ValueAnimator.areAnimatorsEnabled()){
                val mark=marks[i]
                mark.scaleX=.64f;mark.scaleY=.64f
                mark.animate().scaleX(1f).scaleY(1f).setDuration(215)
                  .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
              }
            }
          }
          val badge=label(choice.name.take(Character.charCount(choice.name.codePointAt(0))),15,ink,true)
          badge.apply{gravity=Gravity.CENTER;background=fill(soft,Corners.PILL);clean()}
          option.put(badge,34,34)
          val text=option.put(column(),-2,0,1f,start=11)
          text.put(label(choice.name,16,ink,true).apply{clean()})
          if(choice.detail.isNotBlank())text.put(label(choice.detail,14,faint).apply{clean()},top=1)
          if(last)option.put(label(t("上次选择","Last pick"),13,blue,true).apply{clean()},-2,-2,start=6)
          marks.add(option.put(View(context),19,19,start=10))
          options.add(option)
        }
      }
      val buttonHeight=if(compact)44 else 48
      yes.apply{
        includeFontPadding=false
        minHeight=px(buttonHeight)
      }
      buttons.put(yes,-2,0,1.19f)
      val dismissLabel=if(help!=null || lookup || select)t("取消","Cancel") else t("拒绝","Decline")
      buttons.put(chip(dismissLabel){resolve(ReviewSpec.DECLINE)}.apply{
        minHeight=px(buttonHeight)
        includeFontPadding=false
      },-2,0,1f,start=9)
      val mic=VoiceButton(context,"mic",this)
      mic.update("mic",t("补充，语音或文字","Add details by voice or text"))
      mic.background=fill(soft,Corners.PILL)
      buttons.put(mic,buttonHeight,buttonHeight,start=9)
      // The system session can keep a portrait view during rotation. Use the
      // actual remaining space, including the IME, without replacing the editor.
      val originalTop=root.paddingTop
      val originalBottom=root.paddingBottom
      var sideBySide=false
      fit={width,height->
        val short=height<px(226)
        val inline=edit.visibility==VISIBLE && (short && width>=px(280) || height<px(360) && width>=px(500))
        val editing=inline && short && edit.hasFocus()
        if(sideBySide!=inline || tight!=editing){
          sideBySide=inline
          tight=editing
          heading.visibility=if(inline)GONE else VISIBLE
          footer.orientation=if(inline)HORIZONTAL else VERTICAL
          root.setPadding(root.paddingLeft,if(inline)px(3) else originalTop,
            root.paddingRight,if(inline)px(4) else originalBottom)
          edit.maxLines=if(inline || compact)1 else 2
          edit.setHorizontallyScrolling(inline || compact)
          buttons.setPaddingRelative(if(inline)px(9) else 0,0,0,0)
          (edit.layoutParams as LayoutParams).apply{
            this.width=if(inline)0 else -1
            weight=if(inline)1f else 0f
            topMargin=if(inline)0 else px(8)
          }
          (buttons.layoutParams as LayoutParams).apply{
            this.width=if(inline)0 else -1
            weight=if(inline)1.1f else 0f
            topMargin=if(inline)0 else px(if(compact)10 else 16)
          }
          refreshAction(notify=false)
        }
        mic.visibility=if(spec.offer && spec.explanation.isNotBlank() ||
          inline && width<px(440) && capture==null)GONE else VISIBLE
        scroll.visibility=if(editing && height<px(125))GONE else VISIBLE
      }
      fun keyboard(){
        stopVoice()
        mic.update("mic",t("补充","Add details"))
        note.visibility=GONE
        onFocus?.invoke()
        // The top session deliberately starts non-focusable. Wait for the
        // updated window to own the input connection before showing the IME.
        val until=android.os.SystemClock.uptimeMillis()+900
        fun showInput(){
          if(bound!==spec || !edit.isAttachedToWindow || edit.visibility!=VISIBLE)return
          if(!edit.hasWindowFocus() || !edit.isLaidOut){
            if(android.os.SystemClock.uptimeMillis()<until)edit.postOnAnimation{showInput()}
            return
          }
          if(!edit.requestFocus())return
          val ime=context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?:return
          // A VoiceInteractionSession can own focus one traversal before
          // InputMethodManager binds its editor. Don't lose this first tap.
          fun requestKeyboard(){
            if(bound!==spec || !edit.isAttachedToWindow || !edit.isFocused || !edit.hasWindowFocus())return
            if(android.os.Build.VERSION.SDK_INT>=30 && edit.rootWindowInsets?.isVisible(android.view.WindowInsets.Type.ime())==true)return
            if(ime.isActive(edit) && ime.showSoftInput(edit,0))return
            if(android.os.SystemClock.uptimeMillis()<until)edit.postDelayed({requestKeyboard()},50L)
          }
          edit.postOnAnimation{requestKeyboard()}
        }
        edit.post{showInput()}
      }
      onVoiceEnd={mic.update("mic",t("补充","Add details"));refreshAction()}
      edit.setOnEditorActionListener{_,action,_->
        if(action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE){
          // Enter on an empty editor must never approve an external action.
          if(edit.text.isNotBlank() && yes.isEnabled)yes.performClick()
          else hideKeyboard()
          true
        }else false
      }
      edit.addTextChangedListener(object:android.text.TextWatcher{
        override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int)=Unit
        override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int)=Unit
        override fun afterTextChanged(s:android.text.Editable?){
          if(bound!==spec)return
          cancelInterpretation()
          if(capture==null)note.visibility=GONE
          input.edit(s?.toString().orEmpty())
          refreshAction()
        }
      })
      fun revise(){
        edit.visibility=VISIBLE
        refreshAction()
      }
      if(input.draft.isNotBlank()){
        edit.setText(input.draft)
        edit.setSelection(edit.length())
      }
      mic.setOnLongClickListener{revise();keyboard();true}
      mic.setKivioClickListener{
        if(capture!=null){capture?.finish();return@setKivioClickListener}
        cancelInterpretation()
        revise()
        val route=runCatching{speechEngine(context)}.getOrDefault(VoicePolicy.Engine.NONE)
        if(route==VoicePolicy.Engine.NONE || context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
          keyboard()
          return@setKivioClickListener
        }
        onFocus?.invoke()
        val prefix=if(select)"" else edit.text.toString().trim()
        note.text=t("正在听…","Listening…")
        note.visibility=VISIBLE
        mic.update("stop",t("结束听写","Finish dictation"),true)
        runCatching{
          val recognizer=WakeRecognizer(context.applicationContext,route)
          capture=recognizer
          refreshAction()
          speaker?.active=true
          recognizer.setRecognitionListener(object:RecognitionListener{
            fun live()=capture===recognizer && bound===spec
            override fun onReadyForSpeech(p:Bundle?)=Unit
            override fun onBeginningOfSpeech(){if(live())speaker?.sample(recognized=true)}
            override fun onRmsChanged(v:Float){if(live())speaker?.sample(v)}
            override fun onBufferReceived(b:ByteArray?)=Unit
            override fun onEndOfSpeech(){if(live())speaker?.active=false}
            override fun onError(error:Int){if(live()){keyboard()}}
            private fun put(data:Bundle?){
              if(!live())return
              val value=data?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?:return
              val line=if(prefix.isEmpty())value else "$prefix $value"
              edit.setText(line.take(1200));edit.setSelection(edit.length())
            }
            override fun onPartialResults(p:Bundle?){
              if(live() && p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.any{it.isNotBlank()}==true)
                speaker?.sample(recognized=true)
              put(p)
            }
            override fun onResults(p:Bundle?){
              if(!live())return
              put(p)
              refreshAction()
              if(edit.text.isNullOrBlank())keyboard() else {
                stopVoice()
                note.visibility=GONE
                mic.update("mic",t("补充","Add details"))
              }
            }
            override fun onEvent(type:Int,p:Bundle?)=Unit
          })
          postDelayed(end,30000)
          recognizer.startListening(listenIntent(route==VoicePolicy.Engine.LOCAL,preferredSpeech(context)))
        }.onFailure{keyboard()}
      }
      edit.setOnTouchListener{_,e->
        if(e.actionMasked==MotionEvent.ACTION_DOWN && bound===spec){
          if(!edit.hasWindowFocus())keyboard() else {
            stopVoice()
            note.visibility=GONE
            onFocus?.invoke()
          }
        }
        false
      }
      refreshAction(notify=false)
      root.alpha=1f
      root.scaleY=1f
      root.scaleX=1f
      root.translationY=0f
      if(android.animation.ValueAnimator.areAnimatorsEnabled()){
        root.alpha=0f
        root.translationY=px(if(top)-26 else 10).toFloat()
        root.scaleX=.963f
        root.scaleY=.971f
        root.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f).setDuration(if(top)305L else 235L)
          .setInterpolator(android.view.animation.PathInterpolator(.2f,.78f,.28f,1f)).start()
      }
    }
    onUpdate?.invoke()
  }
  private fun stopVoice(){
    removeCallbacks(end)
    speaker?.active=false
    val old=capture
    capture=null
    runCatching{old?.cancel();old?.destroy()}
    if(old!=null)onVoiceEnd?.invoke()
  }
}

internal interface MiniDisplay {
  fun inAssistant(allowed:()->Boolean)
  fun includeRegion(region:android.graphics.Region)
  fun same(id:String):Boolean
  fun close(animated:Boolean=false)
}

class PhoneReviewView(context:Context,private val runtime:AppContext):ExpoView(context,runtime){
  // Yoga owns the wrapper size. Re-measure when native options or the
  // supplement field change, including the first transition from height zero.
  override val shouldUseAndroidLayout=true
  private val onReview by EventDispatcher()
  private val card=ReviewCard(context,2)
  var owner:String=""
    set(value){field=value;card.chat=value;card.active=value.isNotBlank();if(isAttachedToWindow)ReviewHub.refresh()}
  private var mini:MiniDisplay?=null
  var displayKey=""
    set(value){
      field=value
      if(isAttachedToWindow)post{syncMini()}
    }
  private fun syncMini(){
    val activity=runtime.currentActivity
    val key=displayKey
    val visible=activity!=null && isShown && isAttachedToWindow && hasWindowFocus()
    if(visible && mini?.same(key)==true)return
    mini?.close()
    mini=null
    if(!visible || key.isBlank())return
    val root=activity.window.decorView as? FrameLayout?:return
    mini=AssistantTasks.mini(root,key,owner){
      if(hasWindowFocus() && displayKey==key && key==PhoneActions.taskKey){
        runCatching{
          activity.startActivity(android.content.Intent().setClassName(activity,"app.kivio.agent.BackgroundActivity").putExtra("previewKey",key))
        }
      }
    }
  }
  override fun onDetachedFromWindow(){
    mini?.close();mini=null
    super.onDetachedFromWindow()
  }
  override fun onWindowFocusChanged(focus:Boolean){
    super.onWindowFocusChanged(focus)
    // The mini is a sibling on the decor. Mutating the decor's child list
    // synchronously while Android dispatches focus loss can crash ViewGroup.
    // Recheck visibility after the traversal, including rapid focus changes.
    post{syncMini()}
  }
  private var reported=-1
  private fun height(value:Int,changed:Boolean=false){
    if(reported==value && !changed)return
    reported=value
    onReview(mapOf("height" to value/resources.displayMetrics.density,"changed" to changed))
  }
  init{
    addView(card)
    card.ownerResumed={
      val host=runtime.currentActivity
      host!=null && !host.isFinishing && !host.isDestroyed &&
        (host as? androidx.lifecycle.LifecycleOwner)?.lifecycle?.currentState==
          androidx.lifecycle.Lifecycle.State.RESUMED
    }
    card.onChange={height(if(card.visibility==GONE)0 else card.height,true)}
    card.onUpdate={
      if(card.bound==null)height(0)
      requestLayout()
    }
  }
  override fun onAttachedToWindow(){super.onAttachedToWindow();card.active=owner.isNotBlank();post{syncMini()}}
  override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int){
    if(card.bound==null || width<=0)return
    // Let Yoga shrink the slot. Keep reporting the preferred height so it
    // expands again after the keyboard closes, without a resize loop.
    val constrained=height>0 && height<reported
    card.measure(MeasureSpec.makeMeasureSpec(width,MeasureSpec.EXACTLY),
      if(constrained)MeasureSpec.makeMeasureSpec(height,MeasureSpec.AT_MOST)
      else MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED))
    card.layout(0,0,width,card.measuredHeight)
    if(!constrained)height(card.measuredHeight)
  }
}
