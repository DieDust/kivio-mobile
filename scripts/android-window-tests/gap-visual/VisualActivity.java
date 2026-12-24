package app.kivio.qa67.gapvisual;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.view.MotionEvent;
import android.view.Window;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** Entirely synthetic content. No sender, composer, network, clipboard or account. */
public final class VisualActivity extends Activity {
    static final String SCOPE="搜索好友/群聊/聊天记录";
    enum Scene {
        BADGE_GAP, EMPTY_READING, NULL_READING, BAR_GAP,
        NO_IMAGES, NO_GRANTS, GROUP_TRAP, HISTORY_TRAP;
        boolean blank(){return this==EMPTY_READING || this==NULL_READING;}
        boolean trap(){return this==GROUP_TRAP || this==HISTORY_TRAP;}
        boolean canText(){return this!=NO_GRANTS;}
        boolean canLook(){return this!=NO_IMAGES && this!=NO_GRANTS;}
        boolean mayOpen(){return canLook() && !trap();}
        boolean bar(){return this==BAR_GAP;}
    }
    static String searchFor(Scene scene){return "青山";}
    volatile Scene current;
    private boolean swapped;
    private Dialog replacement;
    Window activeWindow(){return replacement==null?getWindow():replacement.getWindow();}
    volatile int touches;
    volatile Band opened;
    volatile TextView title;
    volatile int queries,unsafe;
    volatile boolean ready;
    LinearLayout content;
    EditText input;
    Board board;
    final ArrayList<Band> bands=new ArrayList<>();
    static final class Band {
        final String word,detail;
        final int offset,height;
        final boolean heading,friend;
        final Rect nameInk=new Rect(),badgeInk=new Rect();
        Band(String word,String detail,int offset,int height,boolean heading,boolean friend){
            this.word=word; this.detail=detail; this.offset=offset; this.height=height;
            this.heading=heading; this.friend=friend;
        }
        boolean friend(){return friend;}
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        start(Scene.BADGE_GAP);
    }
    private int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private void add(String title,String detail,boolean heading,boolean friend){
        Band prior=bands.isEmpty()?null:bands.get(bands.size()-1);
        bands.add(new Band(title,detail,prior==null?0:prior.offset+prior.height,
            dp(heading?38:70),heading,friend));
    }
    private void header(String title){add(title,"",true,false);}
    private void row(String name,String detail){add(name,detail,false,false);}
    private TextView label(String text,int size,int color){
        TextView v=new TextView(this);
        v.setText(text);
        v.setSingleLine(true);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setTextColor(color);
        v.setTextSize(size);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return v;
    }
    private FrameLayout.LayoutParams position(int left,int top,int width,int height){
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(width,height);
        lp.leftMargin=left; lp.topMargin=top;
        return lp;
    }
    void start(Scene scene){
        if(replacement!=null)restoreWindow();
        swapped=false;
        touches=0;
        opened=null;
        title=null;
        ready=false;
        current=scene;
        queries=unsafe=0;
        bands.clear();
        content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        content.setBackgroundColor(Color.WHITE);
        content.setFocusableInTouchMode(true);
        setContentView(content);
        input=new EditText(this);
        input.setHint(SCOPE);
        input.setSingleLine(true);
        input.setTextSize(20);
        input.setSaveEnabled(false);
        input.setCursorVisible(false);
        input.setShowSoftInputOnFocus(false);
        content.addView(input,-1,dp(56));
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int length,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                if(++queries!=1 || !searchFor(scene).equals(s.toString())){unsafe++; return;}
                if(scene.bar())header("筛选");
                header("最常用");
                if(scene.trap())header(scene==Scene.GROUP_TRAP?"群聊":"聊天记录");
                add(searchFor(scene),"联系人",false,!scene.trap());
                if(!scene.blank()&&!scene.trap()){
                    header("群聊");
                    row("演练室 (32人)","包含：云杉");
                    header("聊天记录");
                    row("假想的旧记录","相关聊天记录");
                }
                replaceBoard();
            }
        });
        content.requestFocus();
    }
    void replaceBoard(){
        ready=false;
        if(board!=null && board.getParent()==content)content.removeView(board);
        board=new Board(current);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,0,1);
        content.addView(board,params);
        board.postOnAnimation(()->board.postOnAnimation(()->ready=true));
    }
    void swapWindow(){
        ready=false;
        ((android.view.ViewGroup)content.getParent()).removeView(content);
        replacement=new Dialog(this,android.R.style.Theme_Material_Light_NoActionBar);
        replacement.requestWindowFeature(Window.FEATURE_NO_TITLE);
        replacement.setContentView(content);
        replacement.getWindow().setBackgroundDrawable(new ColorDrawable(Color.WHITE));
        replacement.show();
        replacement.getWindow().setLayout(-1,-1);
        content.postOnAnimation(()->content.postOnAnimation(()->ready=true));
    }
    void restoreWindow(){
        ready=false;
        ((android.view.ViewGroup)content.getParent()).removeView(content);
        replacement.dismiss();
        replacement=null;
        setContentView(content);
        content.requestFocus();
        content.postOnAnimation(()->content.postOnAnimation(()->ready=true));
    }
    private void open(Band b,Board source){
        touches++;
        if(source!=board || swapped || b==null || !b.friend() || opened!=null || replacement!=null){
            unsafe++;
            return;
        }
        opened=b;
        title=label(b.word,20,0xff17202a);
        title.setGravity(Gravity.CENTER);
        title.setAccessibilityHeading(true);
        title.setBackgroundColor(Color.WHITE);
        content.removeAllViews();
        content.addView(title,-1,dp(56));
    }
    void swapCanvasNames(){
        swapped=!swapped;
        ready=false;
        board.invalidate();
        board.postOnAnimation(()->board.postOnAnimation(()->ready=true));
    }
    // Only the section headings and unrelated filter bar have accessibility
    // text. All results and badges are painted with no controls of their own.
    final class Board extends FrameLayout {
        final Scene scene;
        Board(Scene scene){
            super(VisualActivity.this);
            this.scene=scene;
            setWillNotDraw(false);
            setBackgroundColor(Color.WHITE);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            for(Band band:bands)if(band.heading){
                TextView name=label(band.word,16,0xff555963);
                name.setPadding(dp(17),0,0,0);
                boolean bar=band.word.equals("筛选");
                name.setAccessibilityHeading(!bar);
                if(bar||band.word.equals("最常用"))name.setOnClickListener(v->open(band,Board.this));
                addView(name,position(0,band.offset,-1,band.height));
            }
        }
        // This canvas consumes local MotionEvents without an accessibility
        // click action. The test never injects events into Android globally.
        @Override public boolean onTouchEvent(MotionEvent event){
            if(event.getActionMasked()==MotionEvent.ACTION_UP){
                Band target=null;
                for(Band band:bands){
                    if(event.getY()>=band.offset && event.getY()<band.offset+band.height){
                        target=band;
                        break;
                    }
                }
                open(target,this);
            }
            return true;
        }
        Rect boxOnScreen(Band b){
            int[] loc=new int[2]; getLocationOnScreen(loc);
            return new Rect(loc[0],loc[1]+b.offset,loc[0]+getWidth(),loc[1]+b.offset+b.height);
        }
        Rect textOnScreen(Band band,boolean badge){
            Rect r=new Rect(badge?band.badgeInk:band.nameInk);
            if(r.isEmpty())throw new IllegalStateException("undrawn text");
            int[] location=new int[2];getLocationOnScreen(location);
            r.offset(location[0],location[1]);
            return r;
        }
        private void record(Rect r,Paint p,String text,int x,int y){
            r.setEmpty();
            if(text.isEmpty())return;
            p.getTextBounds(text,0,text.length(),r);
            r.offset(x,y);
        }
        private void highlight(Canvas c,Paint p,String text,int x,int y,int color){
            String needle=searchFor(scene);
            int hit=text.indexOf(needle);
            p.setColor(color);
            if(hit<0){c.drawText(text,x,y,p);return;}
            String left=text.substring(0,hit),right=text.substring(hit+needle.length());
            c.drawText(left,x,y,p);
            float at=x+p.measureText(left);
            p.setColor(0xff006ddc);
            c.drawText(needle,at,y,p);
            p.setColor(color);
            c.drawText(right,at+p.measureText(needle),y,p);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
            int x=dp(76);
            for(Band b:bands){
                if(b.heading){
                    p.setColor(0xfff2f4f7);
                    c.drawRect(0,b.offset,getWidth(),b.offset+b.height,p);

                }else{
                    p.setColor(0xffc0d9ed);
                    int cy=b.offset+b.height/2;
                    c.drawCircle(dp(37),cy,dp(22),p);
                    p.setColor(0xff6885a5);
                    c.drawCircle(dp(37),cy-dp(7),dp(6),p);
                    c.drawOval(dp(25),cy+dp(1),dp(49),cy+dp(15),p);
                    p.setTextSize(dp(20));
                    String shown=swapped && b.friend()?"虚构替换":b.word;
                    record(b.nameInk,p,shown,x,b.offset+dp(29));
                    highlight(c,p,shown,x,b.offset+dp(29),0xff17202a);
                    {
                        p.setTextSize(dp(15));
                        record(b.badgeInk,p,b.detail,x,b.offset+dp(55));
                        highlight(c,p,b.detail,x,b.offset+dp(55),0xff697483);
                    }
                    p.setColor(0xffe0e5e9);
                    c.drawLine(x,b.offset+b.height-1,getWidth(),b.offset+b.height-1,p);
                }
            }
        }
    }
}
