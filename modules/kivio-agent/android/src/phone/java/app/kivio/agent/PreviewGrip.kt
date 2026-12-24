package app.kivio.agent

import android.animation.ValueAnimator
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.abs

/** One grip for the in-session sheet and the activity sheet. The frame
 * follows the finger. Only travel left over after shrinking moves the sheet. */
@Suppress("ClickableViewAccessibility")
internal fun SheetViews.previewGrip(
  sheet:LinearLayout, shade:View?, current:()->TaskPreview?, closed:()->Boolean, close:()->Unit
){
  val bar=sheet.put(FrameLayout(context),34)
  val handle=View(context).apply{background=fill(faint,Corners.PILL);alpha=.38f}
  bar.addView(handle,FrameLayout.LayoutParams(px(38),px(4),Gravity.CENTER))
  bar.contentDescription=t("上拉放大，下拉收起","Drag up to enlarge, down to collapse")
  bar.setOnClickListener{current()?.back()?:close()}
  val slop=ViewConfiguration.get(context).scaledTouchSlop
  var origin=0f
  var offset=0f
  var dragged=false
  var single=false
  var owner:TaskPreview?=null
  var range=0
  var expanded=false
  bar.setOnTouchListener{v,e->
    if(closed())return@setOnTouchListener true
    when(e.actionMasked){
      MotionEvent.ACTION_DOWN->{
        sheet.animate().cancel()
        sheet.alpha=1f
        sheet.scaleX=1f
        sheet.scaleY=1f
        shade?.animate()?.cancel()
        origin=e.rawY
        offset=sheet.translationY
        dragged=false
        single=true
        owner=current()
        expanded=owner?.large==true
        range=owner?.gripRange()?:0
        v.parent.requestDisallowInterceptTouchEvent(true)
      }
      MotionEvent.ACTION_POINTER_DOWN->single=false
      MotionEvent.ACTION_MOVE->if(single){
        val dy=e.rawY-origin
        dragged=dragged||abs(dy)>slop
        if(dragged){
          val travel=dy+offset
          val shrink=if(expanded)range else 0
          if(range>0 && owner===current())owner?.dragGrip((shrink-travel).toInt().coerceIn(0,range))
          handle.scaleX=1f+(.24f*abs(dy)/px(116)).coerceAtMost(.24f)
          sheet.translationY=(travel-shrink).coerceAtLeast(0f)
          shade?.alpha=(1f-sheet.translationY/sheet.height.coerceAtLeast(1)).coerceIn(0f,1f)
        }
      }
      MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{
        val released=single && e.actionMasked==MotionEvent.ACTION_UP && owner===current()
        val dy=e.rawY-origin
        val shrink=if(expanded)range else 0
        val away=dy-shrink
        val fast=away>px(26) && away/(e.eventTime-e.downTime).coerceAtLeast(1L)>.88f*context.resources.displayMetrics.density
        val threshold=minOf(px(55).toFloat(),range*.34f).coerceAtLeast(slop.toFloat())
        handle.scaleX=1f
        when {
          released && !dragged && abs(dy)<slop->v.performClick()
          released && (fast || away>minOf(px(82).toFloat(),sheet.height*.17f))->close()
          else->{
            if(range>0 && dragged && owner===current()){
              val zoom=if(!released || abs(dy)<=threshold)expanded else dy<0
              owner?.finishGrip(zoom)
            }
            if(ValueAnimator.areAnimatorsEnabled()){
              sheet.animate().translationY(0f).alpha(1f).setDuration(192)
                .setInterpolator(DecelerateInterpolator(1.9f)).start()
              shade?.animate()?.alpha(1f)?.setDuration(160)?.start()
            }else{sheet.translationY=0f;sheet.alpha=1f;shade?.alpha=1f}
          }
        }
        owner=null
      }
    }
    true
  }
}
