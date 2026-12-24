package app.kivio.qa72.receipts;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.widget.ImageView;

/** No editor, sending controls, user data, accessibility service or input events.
 * A single ImageView displays the very same in-memory pixels that OCR receives. */
public final class ReceiptActivity extends Activity {
    static final int WIDTH=1080, HEIGHT=1920, TOP=180, BOTTOM=1644;
    private static final String TEXT="周六下午三点见。";
    private static final String WRAPPED="明天带上 PDF，\n下午三点见。";
    private static final String KIVIO="你好！这是用 Kivio 发的消息。";
    private static final String ENGLISH="Meet at noon!";
    private static final String QQ="你好，这是用Kivio发的";
    private static final String MIXED="周五上午请带上 PDF 和两支铅笔";

    enum Scene {
        BEFORE(0), UNCHANGED(0), CLEARED(0), INCOMING(0), LEFT_AND_OTHER(0), GROUP_TITLE(0),
        RIGHT(1), STABLE(1), WRAPPED_TEXT(1,WRAPPED), DARK(1), LATIN(1,ENGLISH),
        SOFT_WRAP(1,KIVIO), OLD_DRAFT(1), OLD_STILL(1), OLD_NEW(2), FAILED(0),
        QQ_OLD_DRAFT(1,QQ), QQ_CLEARED(1,QQ), QQ_CLEARED_AGAIN(1,QQ),
        QQ_NEW(2,QQ), QQ_STABLE(2,QQ), QQ_ICON_FAILED(0,QQ),
        MIXED_DRAFT(0,MIXED), MIXED_INCOMING(0,MIXED), MIXED_UNKNOWN(0,MIXED),
        MIXED_RIGHT(1,MIXED), MIXED_STABLE(1,MIXED), MIXED_ICON_FAILED(0,MIXED);

        final int count;
        final String expected;
        Scene(int count){this(count,TEXT);}
        Scene(int count,String expected){this.count=count;this.expected=expected;}
        boolean wide(){return MIXED.equals(expected);}
        boolean blocked(){return this==FAILED || this==QQ_ICON_FAILED || this==MIXED_ICON_FAILED;}
    }

    ImageView display;
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        display=new ImageView(this);
        display.setScaleType(ImageView.ScaleType.FIT_CENTER);
        display.setImportantForAutofill(ImageView.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        setContentView(display);
    }

    static Bitmap paint(Scene scene){
        final boolean dark=scene==Scene.DARK;
        final Bitmap bitmap=Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
        bitmap.setDensity(Bitmap.DENSITY_NONE);
        final Canvas canvas=new Canvas(bitmap);
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        final int panel=dark?0xff202327:0xfffdfdfd, ink=dark?0xffeeeeee:0xff15191f;
        canvas.drawColor(dark?0xff15171b:0xffeff2f6);
        pen.setColor(panel);
        canvas.drawRect(0,0,WIDTH,TOP,pen);
        canvas.drawRect(0,BOTTOM,WIDTH,HEIGHT,pen);
        pen.setColor(ink);
        pen.setTextSize(52);
        boolean qq=QQ.equals(scene.expected);
        String title=qq?"测试会话":scene==Scene.GROUP_TITLE?TEXT+" (18)":"小荷";
        canvas.drawText(title,(WIDTH-pen.measureText(title))/2,119,pen);
        // A painted entry box, deliberately outside the conversation region.
        pen.setColor(dark?0xff333940:0xfff0f2f5);
        canvas.drawRoundRect(42,1680,WIDTH-42,1824,42,42,pen);
        if(scene==Scene.BEFORE || scene==Scene.UNCHANGED || scene==Scene.OLD_DRAFT || scene==Scene.QQ_OLD_DRAFT ||
            scene==Scene.MIXED_DRAFT){
            pen.setColor(ink);
            canvas.drawText(scene.expected,82,1770,pen);
        }
        pen.setColor(dark?0xff9097a4:0xff7d8591);
        pen.setTextSize(36);
        canvas.drawText("14:28",495,308,pen);
        bubble(canvas,pen,false,375,"明天见吗？",dark);
        if(scene==Scene.INCOMING || scene==Scene.LEFT_AND_OTHER)
            bubble(canvas,pen,false,820,TEXT,dark);
        if(scene==Scene.LEFT_AND_OTHER)bubble(canvas,pen,true,1260,"周六下午五点见。",dark);
        if(qq || scene==Scene.OLD_DRAFT || scene==Scene.OLD_STILL || scene==Scene.OLD_NEW)
            bubble(canvas,pen,true,762,scene.expected,dark);
        if(scene==Scene.RIGHT || scene==Scene.STABLE || scene==Scene.OLD_NEW ||
           scene==Scene.WRAPPED_TEXT || scene==Scene.DARK || scene==Scene.LATIN ||
           scene==Scene.SOFT_WRAP || scene==Scene.FAILED ||
           scene==Scene.QQ_NEW || scene==Scene.QQ_STABLE || scene==Scene.QQ_ICON_FAILED ||
           scene.wide() && scene!=Scene.MIXED_DRAFT){
            // The soft wrap is purely visual. No newline is added to expected.
            String drawn=scene==Scene.SOFT_WRAP?"你好！这是用 Kivio\n发的消息。":scene.expected;
            if(scene.wide())drawn="周五上午请带上 PDF 和两支\n铅笔";
            float left=bubble(canvas,pen,scene!=Scene.MIXED_INCOMING,1260,drawn,dark);
            if(scene==Scene.MIXED_UNKNOWN){
                pen.setColor(0xffeff2f6);
                canvas.drawRect(WIDTH-140,1259,WIDTH,1358,pen);
            }
            if(scene.blocked()){
                float x=left-53, y=1321;
                pen.setColor(0xffdc3737);
                canvas.drawCircle(x,y,30,pen);
                pen.setColor(Color.WHITE);
                // The icon-only case must work without a font glyph or failure caption.
                canvas.drawRoundRect(x-4.5f,y-18,x+4.5f,y+4,4.5f,4.5f,pen);
                canvas.drawCircle(x,y+14,4.5f,pen);
            }
            if(scene==Scene.FAILED){
                pen.setColor(0xffb22222);
                pen.setTextSize(46);
                canvas.drawText("发送失败",700,1490,pen);
            }
        }
        return bitmap;
    }

    private static float bubble(Canvas c,Paint p,boolean out,int top,String message,boolean dark){
        String[] lines=message.split("\n");
        p.setTextSize(50);
        float span=0;
        for(String line:lines)span=Math.max(span,p.measureText(line));
        float left=out?WIDTH-168-span-66:168, right=left+span+66;
        if(left<160 || right>WIDTH-160 || top+58+lines.length*68>=BOTTOM)
            throw new AssertionError("synthetic bubble outside conversation");
        p.setColor(out?0xffae8acf:0xff5ca6a0);
        c.drawCircle(out?WIDTH-84:84,top+48,48,p);
        p.setColor(out?(dark?0xff2561b3:0xff2478d0):(dark?0xff30343a:Color.WHITE));
        c.drawRoundRect(left,top,right,top+58+lines.length*68,36,36,p);
        p.setColor(out || dark?Color.WHITE:0xff202026);
        for(int i=0;i<lines.length;i++)c.drawText(lines[i],left+33,top+80+i*68,p);
        return left;
    }
}
