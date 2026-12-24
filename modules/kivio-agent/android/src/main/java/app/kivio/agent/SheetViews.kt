package app.kivio.agent

import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*

internal fun Context.uiText(zh:String,en:String) =
  if(englishUi())en else zh

/** Both Android surfaces follow the current Kivio palette, including custom themes. */
internal class SheetViews(val context:Context) {
  private val prefs=context.getSharedPreferences("workspace-style",0)
  fun t(zh:String,en:String)=context.uiText(zh,en)
  val bg=prefs.getInt("bg",0xfffdfefe.toInt())
  val ink=prefs.getInt("ink",0xff202328.toInt())
  val faint=prefs.getInt("faint",0xff636a72.toInt())
  val line=prefs.getInt("line",0xffe2e5e8.toInt())
  val blue=prefs.getInt("blue",0xff2b60ce.toInt())
  val onBlue=prefs.getInt("onBlue",Color.WHITE)
  val soft=prefs.getInt("soft",0xfff5f6f7.toInt())
  val success=prefs.getInt("success",if(Color.luminance(bg)>.5)0xff116c51.toInt() else 0xff6fdfbc.toInt())
  val warning=prefs.getInt("warning",if(Color.luminance(bg)>.5)0xffb45309.toInt() else 0xfff59e0b.toInt())
  val card=prefs.getInt("card",bg)
  val strong=prefs.getInt("strong",faint)
  val secondary=prefs.getInt("secondary",faint)
  fun outline(radius:Int)=fill(card,radius).apply{setStroke(1,line)}
  val danger=if(Color.luminance(bg)>.5)0xffb5373c.toInt() else 0xffff9389.toInt()
  fun px(n:Int)=(n*context.resources.displayMetrics.density+.5f).toInt()
  fun fill(color:Int,radius:Int=Corners.FIELD,stroke:Int?=null)=GradientDrawable().apply {
    setColor(color); cornerRadius=px(radius).toFloat()
    if(stroke!=null)setStroke(px(1),stroke)
  }
  fun label(value:String,size:Int=14,color:Int=ink,bold:Boolean=false)=TextView(context).apply{
    text=value;textSize=size.toFloat();setTextColor(color)
    if(bold)typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    setLineSpacing(px(2).toFloat(),1f)
    gravity=Gravity.CENTER_VERTICAL
  }
  fun row()=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
  fun column()=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL}
  fun <T:View> LinearLayout.put(child:T,h:Int=-2,w:Int=-1,weight:Float=0f,top:Int=0,start:Int=0):T{
    addView(child,LinearLayout.LayoutParams(if(w>0)px(w) else w,if(h>0)px(h) else h,weight)
      .apply{topMargin=px(top);marginStart=px(start)})
    return child
  }
  fun chip(text:String,primary:Boolean=false,click:()->Unit)=label(text,15,if(primary)onBlue else ink,true).apply{
    gravity=Gravity.CENTER
    background=fill(if(primary)blue else soft,Corners.FIELD)
    isFocusable=true
    setKivioClickListener{click()}
  }
  fun icon(d:android.graphics.drawable.Drawable?)=ImageView(context).apply{setImageDrawable(d)}
  fun header(parent:LinearLayout,title:String,back:()->Unit):TextView {
    val bar=parent.put(row())
    bar.put(icon(VoiceIcon("back",px(21),ink)).apply {
      scaleType=ImageView.ScaleType.CENTER
      isFocusable=true
      contentDescription=t("返回","Back")
      setKivioClickListener{back()}
    },48,44)
    return bar.put(label(title,19,ink,true).apply {
      minHeight=px(52)
      maxLines=1
      ellipsize=android.text.TextUtils.TruncateAt.MIDDLE
      if(android.os.Build.VERSION.SDK_INT>=28)isAccessibilityHeading=true
    },-2,0,1f,start=4)
  }
  fun swipeSheet(close:()->Unit) = object:LinearLayout(context){
    private var down=0f
    private var left=0f
    init {orientation=VERTICAL;isClickable=true}
    override fun onInterceptTouchEvent(m:MotionEvent):Boolean {
      when(m.actionMasked){
        MotionEvent.ACTION_DOWN->{down=m.rawY;left=m.rawX}
        MotionEvent.ACTION_MOVE->if(m.rawY-down>px(14) && m.rawY-down>kotlin.math.abs(m.rawX-left)*1.4f)return true
      }
      return super.onInterceptTouchEvent(m)
    }
    override fun onTouchEvent(m:MotionEvent):Boolean {
      val distance=(m.rawY-down).coerceAtLeast(0f)
      when(m.actionMasked){
        MotionEvent.ACTION_MOVE->translationY=distance
        MotionEvent.ACTION_UP->if(distance>px(42)){close()}else animate().translationY(0f).setDuration(130).start()
        MotionEvent.ACTION_CANCEL->translationY=0f
      }
      return true
    }
  }
  fun handle(sheet:LinearLayout,close:()->Unit) {
    val bar=sheet.put(FrameLayout(context),30)
    bar.addView(View(context).apply{background=fill(faint,Corners.PILL);alpha=.34f},
      FrameLayout.LayoutParams(px(36),px(4),Gravity.CENTER))
    bar.contentDescription=t("下滑收起","Dismiss panel")
    bar.setOnClickListener{close()}
    var from=0f
    bar.setOnTouchListener{v,m->
      when(m.actionMasked){
        MotionEvent.ACTION_DOWN->{sheet.animate().cancel();sheet.alpha=1f;from=m.rawY-sheet.translationY;v.parent.requestDisallowInterceptTouchEvent(true)}
        MotionEvent.ACTION_MOVE->sheet.translationY=(m.rawY-from).coerceAtLeast(0f)
        MotionEvent.ACTION_UP->when{
          m.rawY-from>px(42)->close()
          kotlin.math.abs(m.rawY-from)<android.view.ViewConfiguration.get(context).scaledTouchSlop->v.performClick()
          else->sheet.animate().translationY(0f).setDuration(166).start()
        }
        MotionEvent.ACTION_CANCEL->sheet.translationY=0f
      }
      true
    }
  }
  fun field(hintText:String)=EditText(context).apply{
    hint=hintText;setTextColor(ink);setHintTextColor(faint)
    textSize=16f;minLines=1;maxLines=4;gravity=Gravity.CENTER_VERTICAL
    setPadding(px(16),px(12),px(16),px(12))
    // Keep the stroke inside a constant padded rectangle so focus never moves text.
    val shape=fill(soft,Corners.FIELD)
    background=shape
    var outlineMotion:android.animation.ValueAnimator?=null
    var amount=0f
    fun drawFocus(fraction:Float){
      amount=fraction
      shape.setStroke(px(1).coerceAtLeast(1),Color.argb((fraction*170).toInt(),Color.red(blue),Color.green(blue),Color.blue(blue)))
    }
    drawFocus(0f)
    onFocusChangeListener=View.OnFocusChangeListener{_,focused->
      outlineMotion?.cancel()
      val target=if(focused)1f else 0f
      if(!isLaidOut || !android.animation.ValueAnimator.areAnimatorsEnabled())drawFocus(target)
      else outlineMotion=android.animation.ValueAnimator.ofFloat(amount,target).apply{
        duration=if(focused)132L else 170L
        addUpdateListener{drawFocus(it.animatedValue as Float)}
        start()
      }
    }
    imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
    filters=arrayOf(android.text.InputFilter.LengthFilter(2000))
  }
}
