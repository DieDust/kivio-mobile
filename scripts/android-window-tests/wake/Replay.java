package app.kivio.qa62.wake;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Insets;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Layout;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import dalvik.system.PathClassLoader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.concurrent.FutureTask;

/** Exercise the release panel on an attached native view hierarchy, never start the assistant. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.wake", APP="app.kivio.mobile.local";
    private static final String SHORT="现在是下午 2 点 27 分。", FRESH="这是一条新回答。", DRAFT="继续核对";
    private final StringBuilder report=new StringBuilder("\n");
    private WakeActivity screen;
    private ClassLoader release;
    private Object panel,open,copy;
    private FrameLayout root;
    private View sheet,inputBar,actions,queue;
    private EditText editor;
    private TextView message;
    private ScrollView output;
    private ViewGroup list;
    private int checks,failures;
    private float density;
    private interface Action { void run() throws Exception; }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        boolean ok=false;
        try {
            check("ranchu".equals(Build.HARDWARE),"use the dedicated QA emulator");
            check(SELF.equals(getTargetContext().getPackageName()),"self-instrumentation only");
            PackageInfo info=getTargetContext().getPackageManager().getPackageInfo(APP,0);
            check(APP.equals(info.packageName),"release package");
            release=new PathClassLoader(info.applicationInfo.sourceDir,ClassLoader.getSystemClassLoader());
            report.append(APP).append(" installed build ").append(info.getLongVersionCode()).append('\n');
            screen=(WakeActivity)startActivitySync(new Intent(getTargetContext(),WakeActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            waitForIdleSync();
            main(this::attach);
            settle();
            main(() -> report.append("host=").append(screen.host.getWidth()).append("x")
                .append(screen.host.getHeight()).append(" density=").append(density).append('\n'));
            test("short answer with receipt and skill button",this::shortAnswer);
            test("send unconfirmed and failed are distinct",this::outcomes);
            test("long answer scrolls to last line",this::longAnswer);
            int beforeKeyboard=failures;
            test("IME, pinned actions, queue and focused draft",this::keyboard);
            if (failures>beforeKeyboard) {
                // Keep the original assertion failure. Observe the unchanged tree
                // again after the UI thread has delivered the entrance animation.
                settle();
                main(() -> {
                    trace("settled, before remeasure");
                    measure(380);
                    trace("settled, after remeasure");
                });
            }
            test("expand short answer and scroll a second answer",this::expand);
            main(() -> {
                call(panel,"clearReply");
                call(panel,"actionRow","",false,false);
                editor.setText("");
                call(panel,"show");
            });
            settle();
            test("clear, reopen and render a fresh turn",this::reopen);
            check(failures==0,"failed cases "+failures);
            report.append("QA62 WAKE PASS: ").append(checks).append(" layout checks\n");
            ok=true;
        } catch (Throwable t) {
            report.append("QA62 WAKE FAIL\n").append(Log.getStackTraceString(t));
        } finally {
            if (screen!=null) runOnMainSync(() -> screen.finishAndRemoveTask());
            result.putString("stream",report.toString());
            finish(ok?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
        }
    }
    private void settle() {
        waitForIdleSync();
        SystemClock.sleep(400);
        waitForIdleSync();
    }
    private void main(Action work) throws Exception {
        FutureTask<Void> task=new FutureTask<>(() -> { work.run(); return null; });
        runOnMainSync(task);
        task.get();
    }
    private void test(String name,Action run) {
        try {
            main(run);
            report.append("OK ").append(name).append('\n');
        } catch (Throwable t) {
            failures++;
            Throwable detail=t;
            while (detail.getCause()!=null) detail=detail.getCause();
            report.append("FAIL ").append(name).append(" ").append(detail).append('\n');
            if (!(detail instanceof AssertionError)) report.append(Log.getStackTraceString(t));
        }
    }
    private void check(boolean value,String issue) { if (!value) throw new AssertionError(issue); checks++; }
    private int dp(int n) { return Math.round(n*density); }
    private Class<?> agent(String name) throws Exception {
        Class<?> c=Class.forName("app.kivio.agent."+name,true,release);
        check(c.getClassLoader()==release,"unexpected class origin for "+name);
        return c;
    }
    private Constructor<?> constructor(String type,int count) throws Exception {
        for (Constructor<?> c : agent(type).getConstructors()) if (c.getParameterCount()==count) return c;
        throw new NoSuchMethodException(type+" constructor/"+count);
    }
    private Method find(Object receiver,String name,int count) throws Exception {
        for (Method m : receiver.getClass().getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount()==count) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new NoSuchMethodException(receiver.getClass().getName()+"."+name+"/"+count);
    }
    private Object call(Object receiver,String name,Object... args) throws Exception {
        return find(receiver,name,args.length).invoke(receiver,args);
    }
    private Object disabled(Class<?> fn) {
        return Proxy.newProxyInstance(release,new Class<?>[]{fn},
            (p,m,args) -> { throw new AssertionError("unexpected external action"); });
    }
    private void attach() throws Exception {
        density=screen.getResources().getDisplayMetrics().density;
        Constructor<?> create=constructor("AssistantPanel",2);
        panel=create.newInstance(screen,disabled(create.getParameterTypes()[1]));
        Method render=find(panel,"showReply",3);
        open=disabled(render.getParameterTypes()[1]);
        copy=disabled(render.getParameterTypes()[2]);
        root=(FrameLayout)call(panel,"getRoot");
        sheet=(View)call(panel,"getSheet");
        output=(ScrollView)call(panel,"getOutput");
        check(output.getClass()==agent("VoiceReplyView"),"actual release reply view");
        list=(ViewGroup)output.getChildAt(0);
        message=(TextView)call(output,"getMessage");
        editor=(EditText)call(panel,"getEditor");
        editor.setShowSoftInputOnFocus(false);
        inputBar=(View)editor.getParent();
        actions=(View)call(panel,"getActions");
        queue=(View)call(panel,"getQueue");
        check(root.getContext()==screen && SELF.equals(output.getContext().getPackageName()),"fixture context");
        screen.host.addView(root,new FrameLayout.LayoutParams(-1,-1));
        call(panel,"role","Kivio",true);
        call(panel,"clearReply");
        call(panel,"show");
    }
    private void answer(String raw,boolean completed) throws Exception {
        answer(raw,completed,null);
    }
    private void outcomes() throws Exception {
        for(String outcome:new String[]{"unverified","failed"}){
            boolean pending=outcome.equals("unverified");
            String raw=pending?"尚未看到新消息，没有重发。":"应用提示发送失败，没有重发。";
            answer(raw,false,outcome);
            measure(0);
            record(outcome);
            visibleAnswer(raw);
            TextView status=pending?label(output,"Send unconfirmed","发送结果待核实"):label(output,"App reported a send failure","应用提示发送失败");
            check(status!=null && full(status),"missing send outcome "+outcome);
            check(label(output,"Save skill","存为技能")==null && label(output,"Completed","任务完成")==null,"stale success");
            check(label(output,"Incomplete","有步骤未完成")==null,"stale generic status");
        }
    }
    private void answer(String raw,boolean completed,String outcome) throws Exception {
        Object state=constructor("OverlayReply$DisplayState",0).newInstance();
        Object owner=constructor("OverlayReply$Owner",2).newInstance("test","response");
        Object ticket=constructor("SkillTicket",8).newInstance(owner,"qa",1,"time",
            "{\"id\":\"fixture\",\"name\":\"Test\"}",false,false,false);
        Object entry=constructor("OverlayReply$Entry",8).newInstance(
            "time","读取时间","本机时间","done","已完成","",0,Collections.emptyList());
        Object reply=constructor("OverlayReply",14).newInstance(raw,Collections.emptyMap(),null,"",state,
            owner,completed||outcome!=null?Collections.singletonList(entry):Collections.emptyList(),"",
            completed?Boolean.TRUE:outcome!=null?Boolean.FALSE:null,completed?ticket:null,"fixture",completed?"1.2 s":"",
            Collections.emptyList(),outcome);
        call(panel,"showReply",reply,open,copy);
    }
    private String longText() {
        StringBuilder longText=new StringBuilder();
        for (int i=1;i<=64;i++) longText.append("第 ").append(i).append(" 行，检查回答区域能否正常滚动。\n");
        return longText.append("最后一行，完整显示。").toString();
    }
    private Rect box(View v) {
        int[] pos=new int[2];
        v.getLocationInWindow(pos);
        return new Rect(pos[0],pos[1],pos[0]+v.getWidth(),pos[1]+v.getHeight());
    }
    private boolean full(View v) {
        Rect r=new Rect();
        return v.isShown() && v.getWidth()>0 && v.getHeight()>0 && v.getLocalVisibleRect(r) &&
            r.left<=0 && r.top<=0 && r.bottom>=v.getHeight() && r.right>=v.getWidth();
    }
    private void measure(int freeDp) {
        int w=screen.host.getWidth(), h=screen.host.getHeight();
        int keyboard=freeDp>0?Math.max(0,h-dp(freeDp)):0;
        WindowInsets insets=new WindowInsets.Builder()
            .setInsets(WindowInsets.Type.ime(),Insets.of(0,0,0,keyboard))
            .setVisible(WindowInsets.Type.ime(),keyboard>0).build();
        root.dispatchApplyWindowInsets(insets);
        root.requestLayout();
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));
        root.layout(0,0,w,h);
        check(root.isAttachedToWindow() && root.getWidth()==w && root.getHeight()==h,"attached host size");
        check(root.getPaddingBottom()==keyboard,"IME insets applied");
        check(full(editor) && full(inputBar),"composer clipped, freeDp="+freeDp);
        check(editor.getHeight()>=dp(44),"editor below minimum height");
        check(box(inputBar).bottom<=box(root).bottom-keyboard,"keyboard covers composer");
        check(box(sheet).bottom<=box(root).bottom-keyboard,"keyboard covers sheet");
    }
    private void record(String name) {
        int gap=box(inputBar).top-box(output).bottom;
        Rect area=new Rect();
        if (!message.getLocalVisibleRect(area)) area.setEmpty();
        report.append(name).append(" reply=").append(output.getHeight())
            .append("px content=").append(list.getHeight()+output.getPaddingTop())
            .append("px message=").append(area.height()).append('/').append(message.getHeight())
            .append("px inputGap=").append(gap).append("px editor=").append(editor.getHeight())
            .append("px ime=").append(root.getPaddingBottom()).append("px\n");
    }
    private void trace(String point) {
        report.append("TRACE ").append(point).append(" uptime=").append(SystemClock.uptimeMillis())
            .append(" ime=").append(root.getPaddingBottom()).append("px\n");
        geometry("sheet",sheet);
        geometry("normal",(View)inputBar.getParent());
        geometry("details",(View)output.getParent());
        geometry("queue",queue);
        geometry("actions",actions);
        geometry("inputBar",inputBar);
        geometry("output",output);
    }
    private void geometry(String name,View v) {
        int[] pos=new int[2];
        v.getLocationOnScreen(pos);
        Rect bounds=new Rect(pos[0],pos[1],pos[0]+v.getWidth(),pos[1]+v.getHeight());
        Rect visible=new Rect(), local=new Rect();
        if (!v.getGlobalVisibleRect(visible)) visible.setEmpty();
        if (!v.getLocalVisibleRect(local)) local.setEmpty();
        ViewGroup.MarginLayoutParams p=(ViewGroup.MarginLayoutParams)v.getLayoutParams();
        report.append(name).append(" screen=").append(bounds.toShortString())
            .append(" window=").append(box(v).toShortString())
            .append(" visible=").append(visible.toShortString())
            .append(" local=").append(local.toShortString())
            .append(" measuredH=").append(v.getMeasuredHeight())
            .append(" layoutY=").append(v.getTop()).append("..").append(v.getBottom())
            .append(" margin=").append(p.leftMargin).append(',').append(p.topMargin)
            .append(',').append(p.rightMargin).append(',').append(p.bottomMargin)
            .append(" padY=").append(v.getPaddingTop()).append(',').append(v.getPaddingBottom())
            .append(" dy=").append(v.getTranslationY()).append(" alpha=").append(v.getAlpha())
            .append(" full=").append(full(v));
        if (v instanceof ViewGroup) report.append(" clip=").append(((ViewGroup)v).getClipChildren());
        report.append('\n');
    }
    private TextView label(View v,String a,String b) {
        if (v instanceof TextView && (a.contentEquals(((TextView)v).getText()) ||
            b.contentEquals(((TextView)v).getText()))) return (TextView)v;
        if (v instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)v;
            for (int i=0;i<group.getChildCount();i++) {
                TextView found=label(group.getChildAt(i),a,b);
                if (found!=null) return found;
            }
        }
        return null;
    }
    private void visibleAnswer(String answer) {
        check(answer.contentEquals(message.getText()),"unexpected reply text");
        check(full(output),"answer viewport clipped");
        check(full(message),"answer body is clipped");
        Layout lines=message.getLayout();
        check(lines!=null && lines.getLineCount()>0,"missing text layout");
        int last=lines.getLineCount()-1;
        check(lines.getLineEnd(last)==message.length() && lines.getEllipsisCount(last)==0,"text ellipsized");
        check(!output.canScrollVertically(1) && !output.canScrollVertically(-1),"short answer requires scrolling");
        check(output.getHeight()>=list.getHeight()+output.getPaddingTop(),"short list exceeds viewport");
        int gap=box(inputBar).top-box(output).bottom;
        check(gap>=0 && gap<=dp(10),"unallocated reply space "+gap+"px");
    }
    private void shortAnswer() throws Exception {
        answer(SHORT,true);
        measure(0);
        record("short");
        visibleAnswer(SHORT);
        TextView status=label(output,"Completed","任务完成");
        TextView skill=label(output,"Save skill","存为技能");
        check(status!=null && full(status),"missing completion label");
        check(skill!=null && full(skill),"missing skill button");
        check(box(skill).bottom<=box(message).top,"skill overlaps message");
    }
    private void longAnswer() throws Exception {
        answer(longText(),true);
        measure(0);
        record("long");
        check(full(output) && output.canScrollVertically(1),"long answer cannot scroll");
        Rect composer=box(inputBar);
        output.scrollTo(0,1_000_000);
        check(output.getScrollY()>0 && !output.canScrollVertically(1) &&
            output.canScrollVertically(-1),"scroll did not reach bottom");
        Rect visible=new Rect();
        check(message.getLocalVisibleRect(visible) && visible.bottom>=message.getHeight(),"last line clipped");
        check(composer.equals(box(inputBar)) && full(editor),"composer moved when scrolling");
        output.scrollTo(0,0);
    }
    private void keyboard() throws Exception {
        answer(longText(),true);
        call(panel,"actionRow","继续",true,true);
        Object item=constructor("FollowUp",5).newInstance("test","请补充说明","qa","",false);
        call(panel,"showWaiting",constructor("FollowUps",1).newInstance(Collections.singletonList(item)));
        editor.setText(DRAFT);
        editor.setSelection(2);
        check(editor.requestFocus(),"editor focus");
        measure(380);
        record("ime+actions");
        trace("first layout");
        check(full(output) && output.getHeight()>=dp(45) && output.canScrollVertically(1),"no scroll room above IME");
        check(full(actions) && actions.getHeight()>=dp(46),"action row clipped");
        check(full(queue) && queue.getHeight()>=dp(44),"queue clipped");
        check(box(output).bottom<=box(actions).top && box(actions).bottom<=box(queue).top &&
            box(queue).bottom<=box(inputBar).top,"answer/actions/queue overlap");
        measure(180);
        check(!output.isShown() && !actions.isShown(),"compact input layout failed");
        check(editor.hasFocus() && editor.getSelectionStart()==2 && DRAFT.contentEquals(editor.getText()),"lost compact draft");
        measure(0);
        check(full(output) && full(actions) && editor.hasFocus() && editor.getSelectionStart()==2 &&
            DRAFT.contentEquals(editor.getText()),"lost draft or reply on IME dismissal");
        call(panel,"showWaiting",(Object)null);
        call(panel,"actionRow","",false,false);
        editor.setText("");
        sheet.requestFocus();
    }
    private void expand() throws Exception {
        call(panel,"showWaiting",(Object)null);
        call(panel,"actionRow","",false,false);
        answer(SHORT,true);
        measure(0);
        int natural=output.getHeight();
        call(panel,"resizeTo",dp(72));
        measure(0);
        record("expanded");
        visibleAnswer(SHORT);
        check(output.getHeight()>=natural+dp(71),"expand did not grow answer area");
        answer(longText(),true);
        measure(0);
        output.scrollTo(0,1_000_000);
        check(output.getScrollY()>0,"no scroll before clear");
    }
    private void reopen() throws Exception {
        measure(0);
        check(output.getVisibility()==View.GONE && list.getChildCount()==0,"stale reply children");
        check(output.getScrollY()==0 && message.length()==0 && !message.isLongClickable(),"stale reply interaction");
        check(editor.length()==0 && !actions.isShown() && !queue.isShown(),"stale control state");
        check(((Integer)call(output,"getExtraSpace"))==0,"expansion persisted");
        answer(FRESH,false);
        measure(0);
        record("reopen");
        visibleAnswer(FRESH);
        check(list.getChildCount()==1 && label(output,"Save skill","存为技能")==null,"previous skill row returned");
    }
}
