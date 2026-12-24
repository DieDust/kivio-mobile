package app.kivio.agent

import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast

/** A notification tap must not launch an Activity on top of the app being
 * read. Use the live accessibility service's window token, like ETA's
 * compact overlay. Only our own short status is displayed, never app text. */
internal class VisiblePeek(private val service:ClickService) {
  private val main=Handler(Looper.getMainLooper())
  private val close=Runnable{dismiss()}
  private var card:TextView?=null
  private var toast:Toast?=null
  val showing get()=card!=null || toast!=null

  fun show(label:String){
    if(showing){dismiss();return}
    val density=service.resources.displayMetrics.density
    fun dp(value:Int)=(density*value+0.5f).toInt()
    runCatching{
      val view=TextView(service).apply{
        text=label
        textSize=15f
        maxLines=3
        maxWidth=(resources.displayMetrics.widthPixels-dp(32)).coerceAtLeast(dp(120))
        gravity=Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(18),dp(13),dp(18),dp(13))
        background=GradientDrawable().apply{
          setColor(0xF51B1C20.toInt())
          cornerRadius=dp(16).toFloat()
        }
        elevation=dp(5).toFloat()
        // Consume taps on the card itself. Nothing is forwarded to the app.
        setOnClickListener{dismiss()}
      }
      val params=WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
          WindowManager.LayoutParams.FLAG_SECURE,PixelFormat.TRANSLUCENT
      ).apply{
        gravity=Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y=dp(12)
        windowAnimations=0
      }
      service.getSystemService(WindowManager::class.java).addView(view,params)
      card=view
    }.onFailure{
      // Some OEMs disable accessibility windows. Never launch the app
      // or request an overlay permission as a fallback.
      toast=runCatching{Toast.makeText(service,label,Toast.LENGTH_SHORT).also{it.show()}}.getOrNull()
    }
    if(showing)main.postDelayed(close,2200L)
  }
  fun dismiss(){
    main.removeCallbacks(close)
    toast?.cancel()
    toast=null
    card?.let{view->runCatching{service.getSystemService(WindowManager::class.java).removeViewImmediate(view)}}
    card=null
  }
}

/** A system surface may temporarily own accessibility focus. This grants
 * no action on the covered app. On return, require another fresh tree and
 * check any in-flight reply against the page it was planned on. */
internal class VisibleReadFocus {
  private var acquired=false
  val initial get()=!acquired
  private var gapAt:Long?=null
  private var covered=false
  private var recheck=false
  fun leftDuringPreview(owner:String?,app:String)=acquired && owner!=null &&
    owner!="com.android.systemui" && owner!=app
  fun cover(){
    covered=true
    gapAt=null
  }
  fun waitForFocus(owner:String?,app:String,now:Long):Boolean {
    if(owner=="com.android.systemui"){
      cover()
      return true
    }
    if(owner!=null && owner!=app)return false
    if(!acquired)return false
    val start=gapAt?:now.also{gapAt=it}
    covered=true
    return now-start in 0L..800L
  }
  fun settling(pending:Boolean):Boolean{
    acquired=true
    gapAt=null
    if(!covered)return false
    covered=false
    recheck=pending
    return true
  }
  fun takeRecheck()=recheck.also{recheck=false}
}
