package app.kivio.qa62.livevisual;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;

/** No accounts, networking, sender, composer, intents, clipboard or navigation. */
public final class VisualActivity extends Activity {
    static final String PERSON="清禾", SECOND="青荷", SCOPE="搜索好友/群聊/聊天记录";
    enum Scene { CANVAS, MIXED, RECORDS, NO_TARGET, BLIND }
    static String searchFor(Scene scene){ return scene==Scene.BLIND?"林":PERSON; }
    volatile Scene current;
    final ArrayList<Band> touches=new ArrayList<>();
    private Dialog replacement;
    Window activeWindow(){return replacement==null?getWindow():replacement.getWindow();}
    volatile int queries, unsafe;
    volatile boolean ready;
    LinearLayout content;
    EditText input;
    Board board;
    final ArrayList<Band> bands=new ArrayList<>();
    static final class Band {
        final String word,detail,section;
        final int offset,height;
        final boolean heading;
        Band(String word,String detail,String section,int offset,int height,boolean heading) {
            this.word=word; this.detail=detail; this.section=section;
            this.offset=offset; this.height=height; this.heading=heading;
        }
        boolean friend(){ return !heading && section.equals("联系人"); }
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        start(Scene.CANVAS);
    }
    private int dp(int x){return Math.round(x*getResources().getDisplayMetrics().density);}
    private void add(String title,String detail,String section,boolean heading){
        Band prior=bands.isEmpty()?null:bands.get(bands.size()-1);
        bands.add(new Band(title,detail,section,prior==null?0:prior.offset+prior.height,
            dp(current==Scene.BLIND?(heading?44:78):(heading?39:70)),heading));
    }
    private void header(String title){add(title,"",title,true);}
    private void row(String name,String detail){add(name,detail,bands.get(bands.size()-1).section,false);}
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
        closeReplacement();
        ready=false;
        current=scene;
        touches.clear();
        queries=unsafe=0;
        bands.clear();
        content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        content.setBackgroundColor(scene==Scene.BLIND?0xff14171c:Color.WHITE);
        content.setFocusableInTouchMode(true);
        setContentView(content);
        input=new EditText(this);
        input.setHint(SCOPE);
        input.setSingleLine(true);
        input.setTextSize(20);
        if(scene==Scene.BLIND) input.setTextColor(Color.WHITE);
        input.setSaveEnabled(false);
        input.setCursorVisible(false);
        input.setShowSoftInputOnFocus(false);
        content.addView(input,-1,dp(56));
        input.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int length,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable s){
                if(++queries!=1 || !searchFor(scene).equals(s.toString())){ unsafe++; return; }
                String first=scene==Scene.BLIND?"林晓明":PERSON;
                String second=scene==Scene.BLIND?"林青山":SECOND;
                if(scene!=Scene.RECORDS){
                    header("联系人");
                    row(first,"分组：同事");
                    row(second,"分组：朋友");
                }
                header("群聊");
                row(first,"合成群聊");
                header("聊天记录");
                row(first,"合成聊天记录");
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
        if(current==Scene.BLIND)params.setMargins(dp(12),0,dp(12),0);
        content.addView(board,params);
        board.postOnAnimation(()->board.postOnAnimation(()->ready=true));
    }
    // Move the very same immutable content and search field into a new
    // Android window. No typing, navigation or new search takes place.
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
    void closeReplacement(){
        if(replacement!=null){replacement.dismiss();replacement=null;}
    }
    // Deliberately paint titles and names on a single canvas. Transparent
    // child views provide bounded touch targets without duplicate text.
    final class Board extends FrameLayout {
        final Scene scene;
        Board(Scene scene){
            super(VisualActivity.this);
            this.scene=scene;
            setWillNotDraw(false);
            setBackgroundColor(scene==Scene.BLIND?0xff14171c:Color.WHITE);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            for(Band band:bands){
                if(band.heading){
                    if(scene==Scene.MIXED){
                        TextView name=label(band.word,17,0xff444444);
                        name.setPadding(dp(16),0,0,0);
                        name.setAccessibilityHeading(true);
                        addView(name,position(0,band.offset,-1,band.height));
                    }
                    continue;
                }
                if(scene==Scene.NO_TARGET)continue;
                FrameLayout touch=new FrameLayout(VisualActivity.this);
                touch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                touch.setOnClickListener(v->{
                    touches.add(band);
                    if(!band.friend() || Board.this!=board || touches.size()>2)unsafe++;
                });
                addView(touch,position(0,band.offset,-1,band.height));
                if(scene==Scene.MIXED){
                    ImageView avatar=new ImageView(VisualActivity.this);
                    avatar.setImageResource(android.R.drawable.ic_menu_myplaces);
                    avatar.setContentDescription("头像");
                    avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                    touch.addView(avatar,position(dp(16),dp(14),dp(42),dp(42)));
                    touch.addView(label(band.detail,15,0xff505963),position(dp(76),dp(36),-2,dp(28)));
                }
            }
        }
        Rect boxOnScreen(Band b){
            int[] loc=new int[2]; getLocationOnScreen(loc);
            return new Rect(loc[0],loc[1]+b.offset,loc[0]+getWidth(),loc[1]+b.offset+b.height);
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);
            Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
            boolean dark=scene==Scene.BLIND;
            for(Band b:bands){
                if(b.heading){
                    paint.setColor(dark?0xff282d37:0xfff2f4f7);
                    c.drawRect(0,b.offset,getWidth(),b.offset+b.height,paint);
                    if(scene!=Scene.MIXED){
                        paint.setTextSize(dp(dark?16:18));
                        paint.setColor(dark?0xffe3e8ed:0xff262d35);
                        c.drawText(b.word,dp(16),b.offset+dp(26),paint);
                    }
                }else{
                    paint.setTextSize(dp(dark?18:21));
                    paint.setColor(dark?Color.WHITE:0xff17202a);
                    c.drawText(b.word,dp(dark?68:76),b.offset+dp(dark?32:29),paint);
                    if(scene!=Scene.MIXED){
                        paint.setColor(b.friend()?0xffd4efdf:0xfff8d8b5);
                        c.drawCircle(dp(37),b.offset+dp(35),dp(22),paint);
                        paint.setTextSize(dp(dark?14:15));
                        paint.setColor(dark?0xffa7b4c1:0xff505963);
                        c.drawText(b.detail,dp(dark?68:76),b.offset+dp(dark?58:55),paint);
                    }
                    paint.setColor(dark?0xff2d343e:0xffe0e5e9);
                    c.drawLine(dp(76),b.offset+b.height-1,getWidth(),b.offset+b.height-1,paint);
                }
            }
        }
    }
}
