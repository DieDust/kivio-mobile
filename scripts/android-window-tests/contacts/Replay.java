package app.kivio.qa62.fixture;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import dalvik.system.PathClassLoader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import static app.kivio.qa62.fixture.FixtureActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.fixture", APP="app.kivio.mobile.local";
    private final StringBuilder report=new StringBuilder("\n");
    private FixtureActivity screen;
    private UiAutomation ui;
    private ClassLoader release;
    private Object companion, request, readerGuard, dispatchGuard, pronunciation;
    private Constructor<?> sessionConstructor;
    private Method read, enact;
    private int checks, snapshots;
    private String scenario="startup";

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); start(); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        boolean passed=false;
        try {
            check("ranchu".equals(Build.HARDWARE),"use the dedicated Android QA emulator");
            check(SELF.equals(getTargetContext().getPackageName()),"fixture can only target itself");
            loadRelease();
            ui=getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            check(ui!=null,"instrumentation accessibility unavailable");
            screen=(FixtureActivity)startActivitySync(new Intent(getTargetContext(),FixtureActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            settle();
            runTests();
            report.append("QA62 PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" UI trees. RETURN=").append(screen.backClicks)
                .append(" CONTACT=").append(screen.contactClicks)
                .append(" FAKE=").append(screen.fakeClicks).append(" GROUP=").append(screen.groupClicks)
                .append(" WRITE=0 SEND=0\n");
            passed=true;
        } catch (Throwable t) {
            report.append("QA62 FAIL at ").append(scenario).append('\n').append(Log.getStackTraceString(t));
        } finally {
            if (screen!=null) runOnMainSync(() -> screen.finishAndRemoveTask());
            result.putString("stream",report.toString());
            finish(passed ? Activity.RESULT_OK : Activity.RESULT_CANCELED,result);
        }
    }

    private void check(boolean b,String cause) { if (!b) throw new AssertionError(cause); checks++; }
    private void equal(Object real,Object wanted,String name) {
        check(Objects.equals(real,wanted),name+" expected "+wanted+" got "+real);
    }
    private void mark(String next) {
        report.append("OK ").append(scenario).append('\n');
        scenario=next;
    }
    private Class<?> agent(String name) throws Exception {
        Class<?> c=Class.forName("app.kivio.agent."+name,true,release);
        check(c.getClassLoader()==release,"unexpected class source for "+name);
        return c;
    }
    private static Method find(Class<?> type,String name,int count) throws Exception {
        for (Method m : type.getMethods()) {
            if (m.getName().equals(name) && m.getParameterCount()==count) return m;
        }
        throw new NoSuchMethodException(type.getName()+"."+name+"/"+count);
    }
    private static Object call(Object receiver,String name,Object... args) throws Exception {
        return find(receiver.getClass(),name,args.length).invoke(receiver,args);
    }
    private static Constructor<?> constructor(Class<?> type,int count) throws Exception {
        for (Constructor<?> c : type.getConstructors()) if (c.getParameterCount()==count) return c;
        throw new NoSuchMethodException(type.getName()+" constructor/"+count);
    }
    private Object callback(Class<?> fn,String mode) {
        return Proxy.newProxyInstance(release,new Class<?>[]{fn},(p,m,args) -> {
            if (m.getDeclaringClass()==Object.class) {
                if ("toString".equals(m.getName())) return "synthetic "+mode;
                if ("equals".equals(m.getName())) return p==args[0];
                return System.identityHashCode(p);
            }
            if ("unsafe".equals(mode)) return false;
            if ("allowed".equals(mode)) return screen!=null && SELF.equals(screen.getPackageName()) &&
                !screen.isFinishing() && !screen.isDestroyed() && screen.hasWindowFocus();
            String text=(String)args[0];
            if (ORIGINAL.equals(text) || CORRECTED.equals(text)) return "qinghe";
            if ("青".equals(text) || "清".equals(text)) return "qing";
            if ("河".equals(text) || "禾".equals(text)) return "he";
            return text;
        });
    }
    @SuppressWarnings("deprecation")
    private void loadRelease() throws Exception {
        PackageInfo info=getTargetContext().getPackageManager().getPackageInfo(APP,0);
        equal(info.packageName,APP,"release package");
        report.append(APP).append(" installed build ").append(info.getLongVersionCode()).append('\n');
        release=new PathClassLoader(info.applicationInfo.sourceDir,ClassLoader.getSystemClassLoader());
        Class<?> window=agent("ContactWindow");
        companion=window.getField("Companion").get(null);
        read=find(companion.getClass(),"read",3);
        enact=find(window,"enact",2);
        Object channel=constructor(agent("MessageChannel"),2).newInstance("Synthetic QA",SELF);
        request=constructor(agent("MessageRequest"),10).newInstance(ORIGINAL,"合成测试",false,"visible",true,
            channel,null,"旧组",Collections.emptyList(),true);
        equal(call(request,"getPackageId"),SELF,"scoped request");
        sessionConstructor=constructor(agent("ContactTransfer"),2);
        readerGuard=callback(read.getParameterTypes()[2],"unsafe");
        dispatchGuard=callback(enact.getParameterTypes()[1],"allowed");
        pronunciation=callback(sessionConstructor.getParameterTypes()[1],"phonetic");
    }
    private Object session() throws Exception { return sessionConstructor.newInstance(request,pronunciation); }
    private void settle() {
        waitForIdleSync();
        SystemClock.sleep(80);
        waitForIdleSync();
        ui.clearCache();
    }
    private void change(Runnable action) {
        runOnMainSync(action);
        settle();
    }
    private final class Frame {
        final Object window, page;
        Frame() throws Exception {
            AccessibilityNodeInfo root=null;
            for (int attempt=0; attempt<30; attempt++) {
                ui.clearCache();
                root=ui.getRootInActiveWindow();
                if (root!=null && SELF.contentEquals(root.getPackageName()) && screen.hasWindowFocus()) break;
                root=null;
                SystemClock.sleep(60);
            }
            check(root!=null,"fixture did not receive window focus");
            snapshots++;
            window=read.invoke(companion,root,request,readerGuard);
            check(window!=null,"ContactWindow rejected fixture root");
            page=call(window,"getPage");
        }
        Object get(String key) throws Exception { return call(page,"get"+key); }
        void expect(String key,Object value) throws Exception { equal(get(key),value,key); }
        void chatState(String name,String editor,boolean canReturn) throws Exception {
            expect("Title",name);
            expect("Editor",editor);
            expect("SearchText",null);
            expect("BackToList",canReturn);
            expect("Send",false);
            check((get("ReturnSource")!=null)==canReturn,"return target provenance");
        }
        void listState(String query,String contact,String feedback) throws Exception {
            expect("SearchText",query);
            expect("Editor",null);
            expect("BackToList",false);
            expect("UnreadableContacts",false);
            equal(((Enum<?>)get("SearchFeedback")).name(),feedback,"search feedback");
            List<?> names=(List<?>)get("Contacts");
            equal(names.size(),contact==null?0:1,"friend-only rows");
            if (contact!=null) {
                equal(call(names.get(0),"getName"),contact,"name");
                equal(call(names.get(0),"getDescription"),ORIGINAL.equals(contact)?"旧组":"同事","detail");
            }
        }
        Object next(Object state,String wanted) throws Exception {
            Object c=call(state,"next",page);
            equal(job(c),wanted,"command");
            return c;
        }
        void apply(Object command,boolean expected) throws Exception {
            String kind=job(command);
            check("RETURN".equals(kind) || "QUERY".equals(kind) || "CONTACT".equals(kind),
                "disallowed action "+kind);
            if ("QUERY".equals(kind)) {
                Object word=call(command,"getText");
                check(ORIGINAL.equals(word) || CORRECTED.equals(word),"unexpected query");
            }
            equal(enact.invoke(window,command,dispatchGuard),expected,"enact "+kind);
            settle();
        }
    }
    private static String job(Object command) throws Exception {
        return ((Enum<?>)call(command,"getJob")).name();
    }
    private Frame review(Object state,String name) throws Exception {
        for (int i=0;i<12;i++) {
            Frame f=new Frame();
            f.listState(name,name,"UNKNOWN");
            String action=job(call(state,"next",f.page));
            if ("WAIT".equals(action)) { SystemClock.sleep(30); continue; }
            equal(action,"REVIEW","review fresh row");
            return f;
        }
        throw new AssertionError("results never stabilized");
    }
    private void runTests() throws Exception {
        mark("nested return glyph, empty editor hint and network subtitle");
        Frame initial=new Frame();
        initial.chatState(CORRECTED,"",true);
        Object pending=session();
        initial.next(pending,"WAIT");
        Frame ready=new Frame();
        Object leave=ready.next(pending,"RETURN");

        mark("changed draft blocks stale RETURN and fresh session");
        change(() -> screen.field.setText(DRAFT));
        ready.apply(leave,false);
        Frame protectedChat=new Frame();
        protectedChat.chatState(CORRECTED,DRAFT,false);
        protectedChat.next(session(),"STOP");
        equal(screen.backClicks,0,"draft navigation");

        mark("message history return glyph at same coordinates rejected");
        change(() -> screen.chat(CORRECTED,false));
        Frame fake=new Frame();
        fake.chatState(CORRECTED,"",false);
        Object fakeState=session();
        fake.next(fakeState,"WAIT");
        new Frame().next(fakeState,"WAIT");
        equal(screen.fakeClicks,0,"message history");

        mark("clickable contact named Back is a heading only");
        change(() -> screen.nameIsBack());
        Frame name=new Frame();
        name.chatState("返回","",false);
        Object named=session();
        name.next(named,"WAIT");
        new Frame().next(named,"WAIT");

        mark("verified RETURN enters fixture search once");
        change(() -> screen.chat(CORRECTED,true));
        Object state=session();
        new Frame().next(state,"WAIT");
        Frame restored=new Frame();
        restored.apply(restored.next(state,"RETURN"),true);
        equal(screen.backClicks,1,"back click");
        Frame search=new Frame();
        search.listState("",null,"UNKNOWN");
        Object original=search.next(state,"QUERY");
        equal(call(original,"getText"),ORIGINAL,"original query");
        search.apply(original,true);
        new Frame().listState(ORIGINAL,null,"UNKNOWN");

        mark("group-only and duplicate group excluded");
        change(() -> screen.results(ORIGINAL,false));
        new Frame().listState(ORIGINAL,null,"UNKNOWN");
        change(() -> screen.results(ORIGINAL,true));
        Frame originalReview=review(state,ORIGINAL);

        mark("spoken field label is not part of the contact name");
        String correction="备注叫"+CORRECTED;
        equal(call(state,"correct",correction),true,"correction");
        equal(call(state,"select",0),false,"stale selection");
        Frame edited=new Frame();
        equal(edited.get("Field"),originalReview.get("Field"),"same field");
        Object replace=edited.next(state,"QUERY");
        Object draft=call(state,"getDraft");
        equal(call(draft,"getContent"),"合成测试","original body");
        equal(call(draft,"getPackageId"),SELF,"same app");
        equal(call(replace,"getText"),CORRECTED,"replacement query");
        edited.apply(replace,true);
        Frame recycled=new Frame();
        recycled.listState(CORRECTED,ORIGINAL,"UNKNOWN");
        String[] actual={null};
        runOnMainSync(() -> actual[0]=screen.field.getText().toString());
        equal(actual[0],CORRECTED,"actual EditText after correction");
        report.append("OK reply=").append(correction).append(" query=").append(CORRECTED)
            .append(" EditText=").append(actual[0]).append(" sameBody=true sameApp=true\n");
        mark("correction invalidates selection, updates the same field and rejects recycled rows");
        recycled.next(state,"WAIT");

        mark("missing field, loading, hit, blank frame and recovery");
        change(() -> { screen.clearRows(); screen.field.setVisibility(android.view.View.INVISIBLE); });
        Frame missing=new Frame();
        missing.expect("SearchText",null);
        missing.next(state,"WAIT");
        change(() -> { screen.field.setVisibility(android.view.View.VISIBLE); screen.loading(); });
        Frame loading=new Frame();
        loading.listState(CORRECTED,null,"LOADING");
        loading.next(state,"WAIT");
        change(() -> screen.results(CORRECTED,true));
        Frame hit=new Frame();
        hit.listState(CORRECTED,CORRECTED,"UNKNOWN");
        hit.next(state,"WAIT");
        change(() -> screen.clearRows());
        Frame gap=new Frame();
        gap.listState(CORRECTED,null,"UNKNOWN");
        gap.next(state,"WAIT");
        change(() -> screen.results(CORRECTED,true));
        Frame recovered=review(state,CORRECTED);
        equal(recovered.get("Field"),originalReview.get("Field"),"restored field");
        equal(recovered.get("Window"),originalReview.get("Window"),"same window");

        mark("explicit selection opens only the current synthetic friend");
        List<?> choices=(List<?>)call(state,"getCandidates");
        equal(choices.size(),1,"candidate count");
        equal(call(choices.get(0),"getName"),CORRECTED,"fresh candidate");
        equal(call(state,"select",0),true,"fresh selection");
        Frame live=new Frame();
        live.apply(live.next(state,"CONTACT"),true);
        new Frame().chatState(CORRECTED,"",true);
        equal(screen.contactClicks,1,"selected contact");
        equal(screen.groupClicks,0,"group clicks");
        equal(screen.fakeClicks,0,"fake return clicks");
        equal(call(state,"getSent"),false,"no send");
        mark("done");
    }
}
