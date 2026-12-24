package app.kivio.qa67.hybridvisual;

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
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** Entirely synthetic content. No sender, composer, network, clipboard or account. */
public final class VisualActivity extends Activity {
    static final String SCOPE="搜索好友/群聊/聊天记录";
    enum Scene {
        HEADER_ONLY, NATIVE_OTHER, BAR_SECOND, DARK_NEIGHBOUR, DARK_SIDE, PARENT_SECOND,
        GROUP_TRAP, HISTORY_TRAP;
        boolean dark(){return this==DARK_NEIGHBOUR || this==DARK_SIDE;}
        boolean clickable(){return this==PARENT_SECOND;}
        boolean friend(){return this!=GROUP_TRAP && this!=HISTORY_TRAP;}
        boolean nativeHeader(){return this!=BAR_SECOND;}
    }
    static final String OTHER="青禾", PEER="泉水";
    static String searchFor(Scene scene){return scene.dark()?"晴川":"松石";}
    static String prefix(Scene scene){return scene.dark()?"Ne₇":"A₃";}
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
        Band(String word,String detail,int offset,int height,boolean heading,boolean friend){
            this.word=word; this.detail=detail; this.offset=offset; this.height=height;
            this.heading=heading; this.friend=friend;
        }
        boolean friend(){return friend;}
        boolean nativePerson(Scene s){return s==Scene.NATIVE_OTHER&&word.equals(OTHER);}
        boolean nativeParent(Scene s){
            if(heading)return false;
            return nativePerson(s)||friend&&s.clickable()||
                s==Scene.DARK_NEIGHBOUR&&(word.equals(OTHER)||word.equals(PEER))||
                !s.friend()&&word.equals("云雀");
        }
        boolean nativeHeading(Scene s){return heading&&(word.equals("筛选")||word.equals("最常使用")&&s.nativeHeader());}
        boolean decoy(){return word.equals(OTHER)||word.equals(PEER);}
        boolean probe(Scene s){return friend||!s.friend()&&!heading&&detail.equals("联系人");}
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        start(Scene.HEADER_ONLY);
    }
    private int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private void add(String title,String detail,boolean heading,boolean friend){
        Band prior=bands.isEmpty()?null:bands.get(bands.size()-1);
        bands.add(new Band(title,detail,prior==null?0:prior.offset+prior.height,
            dp(current.dark()?(heading?44:78):(heading?38:70)),heading,friend));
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
        content.setBackgroundColor(scene.dark()?0xff14171c:Color.WHITE);
        content.setFocusableInTouchMode(true);
        setContentView(content);
        input=new EditText(this);
        input.setHint(SCOPE);
        input.setSingleLine(true);
        input.setTextSize(20);
        if(scene.dark())input.setTextColor(Color.WHITE);
        input.setSaveEnabled(false);
        input.setCursorVisible(false);
        input.setShowSoftInputOnFocus(false);
        content.addView(input,-1,dp(scene.dark()?64:56));
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int length,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                if(++queries!=1 || !searchFor(scene).equals(s.toString())){unsafe++; return;}
                String term=searchFor(scene),name=prefix(scene)+term;
                if(scene==Scene.BAR_SECOND)header("筛选");
                header("最常使用");
                if(scene==Scene.NATIVE_OTHER || scene==Scene.DARK_NEIGHBOUR ||
                    scene==Scene.BAR_SECOND || scene==Scene.PARENT_SECOND)row(OTHER,"联系人");
                if(scene.friend()){
                    add(name,"联系人",false,true);
                    if(scene==Scene.DARK_NEIGHBOUR)row(PEER,"联系人");
                    header("群聊");
                    row(name+"花园 (32人)","包含："+term);
                    header("聊天记录");
                    row(name,"相关聊天记录");
                }else{
                    header(scene==Scene.GROUP_TRAP?"群聊":"聊天记录");
                    row(name,"联系人");
                    // An accessible owner BELOW the decoy keeps the deceptive
                    // name and tag inside the observed pixels on older builds.
                    row("云雀",scene==Scene.GROUP_TRAP?"包含："+term:"相关聊天记录");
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
        if(current.dark())params.setMargins(dp(13),dp(9),dp(13),0);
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
    // The nickname is only on the canvas. Each optional Android parent has
    // its own avatar child. No touch listener can leave this test screen.
    final class Board extends FrameLayout {
        final Scene scene;
        Board(Scene scene){
            super(VisualActivity.this);
            this.scene=scene;
            setWillNotDraw(false);
            setBackgroundColor(scene.dark()?0xff14171c:Color.WHITE);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            for(Band band:bands){
                if(band.heading){
                    if(band.nativeHeading(scene)){
                        TextView name=label(band.word,16,scene.dark()?0xffb9c2cc:0xff555963);
                        name.setPadding(dp(17),0,0,0);
                        name.setAccessibilityHeading(band.word.equals("最常使用"));
                        name.setOnClickListener(v->open(band,Board.this));
                        addView(name,position(0,band.offset,-1,band.height));
                    }
                    continue;
                }
                if(scene==Scene.DARK_SIDE&&band.friend()){
                    TextView side=label("标记",14,0xffb8c9da);
                    side.setGravity(Gravity.CENTER);
                    side.setOnClickListener(v->{touches++;unsafe++;});
                    FrameLayout.LayoutParams params=position(0,band.offset+dp(4),dp(67),dp(36));
                    params.gravity=Gravity.END;
                    params.rightMargin=dp(10);
                    addView(side,params);
                }
                if(!band.nativeParent(scene))continue;
                FrameLayout parent=new FrameLayout(VisualActivity.this);
                parent.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                parent.setOnClickListener(v->open(band,Board.this));
                addView(parent,position(0,band.offset,-1,band.height));
                ImageView avatar=new ImageView(VisualActivity.this);
                avatar.setContentDescription("头像");
                avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                parent.addView(avatar,position(dp(15),dp(scene.dark()?17:13),dp(44),dp(44)));
                if(band.nativePerson(scene)){
                    parent.addView(label(band.word,20,0xff17202a),position(dp(76),dp(4),-2,dp(30)));
                    parent.addView(label(band.detail,15,0xff697483),position(dp(76),dp(36),-2,dp(27)));
                }
            }
        }
        // This canvas consumes local MotionEvents without an accessibility
        // click action. The test never injects events into Android globally.
        @Override public boolean onTouchEvent(MotionEvent event){
            if(scene.clickable())return super.onTouchEvent(event);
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
        private void highlight(Canvas c,Paint p,String text,int x,int y,int color){
            String needle=searchFor(scene);
            int hit=text.indexOf(needle);
            p.setColor(color);
            if(hit<0){c.drawText(text,x,y,p);return;}
            String left=text.substring(0,hit),right=text.substring(hit+needle.length());
            c.drawText(left,x,y,p);
            float at=x+p.measureText(left);
            p.setColor(scene.dark()?0xff58acff:0xff006ddc);
            c.drawText(needle,at,y,p);
            p.setColor(color);
            c.drawText(right,at+p.measureText(needle),y,p);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
            boolean dark=scene.dark();
            int x=dp(dark?68:76);
            for(Band b:bands){
                if(b.heading){
                    p.setColor(dark?0xff282d37:0xfff2f4f7);
                    c.drawRect(0,b.offset,getWidth(),b.offset+b.height,p);
                    if(!b.nativeHeading(scene)){
                        p.setTextSize(dp(dark?16:17));
                        p.setColor(dark?0xffc6cddd:0xff555963);
                        c.drawText(b.word,dp(16),b.offset+dp(dark?28:25),p);
                    }
                }else{
                    p.setColor(dark?0xff3c5c70:0xffc0d9ed);
                    int cy=b.offset+b.height/2;
                    c.drawCircle(dp(37),cy,dp(22),p);
                    p.setColor(dark?0xff86abcb:0xff6885a5);
                    c.drawCircle(dp(37),cy-dp(7),dp(6),p);
                    c.drawOval(dp(25),cy+dp(1),dp(49),cy+dp(15),p);
                    if(b.nativePerson(scene))continue;
                    p.setTextSize(dp(dark?18:20));
                    String shown=swapped && b.friend()?"虚构替换":b.word;
                    highlight(c,p,shown,x,b.offset+dp(dark?32:29),dark?Color.WHITE:0xff17202a);
                    {
                        p.setTextSize(dp(dark?14:15));
                        highlight(c,p,b.detail,x,b.offset+dp(dark?58:55),dark?0xffa7b4c1:0xff697483);
                    }
                    p.setColor(dark?0xff2d343e:0xffe0e5e9);
                    c.drawLine(x,b.offset+b.height-1,getWidth(),b.offset+b.height-1,p);
                }
            }
        }
    }
}
