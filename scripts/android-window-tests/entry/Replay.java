package app.kivio.qa62.entry;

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

import static app.kivio.qa62.entry.EntryActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.entry", APP="app.kivio.mobile.local";
    private final StringBuilder report=new StringBuilder("\n");
    private EntryActivity screen;
    private UiAutomation ui;
    private ClassLoader release;
    private Object companion, request, readerGuard, dispatchGuard, pronunciation;
    private Constructor<?> sessionConstructor;
    private Method read, enact;
    private int checks, snapshots;
    private int failures;
    private Object delivery, reread;
    private StringBuilder path;
    private interface Case { void test() throws Exception; }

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
            screen=(EntryActivity)startActivitySync(new Intent(getTargetContext(),EntryActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            settle();

            test("fixed scoped parent",() -> positive(Home.FIXED,0,"visible"));
            test("scroll header",() -> positive(Home.SCROLL,0,"background"));
            test("contacts tab then search",() -> positive(Home.TABS,0,"visible"));
            test("startup delay then search",() -> positive(Home.FIXED,10,"visible"));
            test("group-only search rejected",() -> reject(Home.GROUP));
            test("add friend rejected",() -> reject(Home.ADD));
            test("shared search and add parent rejected",() -> reject(Home.SHARED));
            test("chat row named search rejected",() -> reject(Home.CHAT));
            test("replaced launcher rejected on reread",this::replaced);
            check(failures==0,"failures "+failures);
            report.append("QA62 ENTRY PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("QA62 ENTRY FAIL\n").append(Log.getStackTraceString(t));
        } finally {
            if (screen!=null) runOnMainSync(() -> screen.finishAndRemoveTask());
            result.putString("stream",report.toString());
            finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
        }
    }
    private void test(String label,Case operation) {
        path=new StringBuilder();
        long start=SystemClock.uptimeMillis();
        try {
            operation.test();
            report.append("OK ").append(label);
        } catch (Throwable t) {
            failures++;
            report.append("FAIL ").append(label).append(" ").append(t);
            if (!(t instanceof AssertionError)) report.append('\n').append(Log.getStackTraceString(t));
        }
        report.append(" (").append(SystemClock.uptimeMillis()-start).append("ms) ").append(path)
            .append(" stage=").append(screen.stage).append(" tabs=").append(screen.tabClicks)
            .append(" search=").append(screen.searchClicks).append(" query=").append(screen.textChanges)
            .append(" unsafe=").append(screen.unsafeClicks).append('\n');
    }
    private void check(boolean b,String cause) { if (!b) throw new AssertionError(cause); checks++; }
    private void equal(Object real,Object wanted,String name) {
        check(Objects.equals(real,wanted),name+" expected "+wanted+" got "+real);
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
            if (PERSON.equals(text)) return "qinghe";
            if ("清".equals(text)) return "qing";
            if ("禾".equals(text)) return "he";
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

        delivery=agent("ContactDelivery").getField("INSTANCE").get(null);
        enact=find(delivery.getClass(),"enact",4);
        sessionConstructor=constructor(agent("ContactTransfer"),2);
        readerGuard=callback(read.getParameterTypes()[2],"unsafe");
        dispatchGuard=callback(enact.getParameterTypes()[2],"allowed");
        reread=Proxy.newProxyInstance(release,new Class<?>[]{enact.getParameterTypes()[3]},(p,m,x)->new Frame().window);
        pronunciation=callback(sessionConstructor.getParameterTypes()[1],"phonetic");
    }
    private Object session(String surface) throws Exception {
        Object channel=constructor(agent("MessageChannel"),2).newInstance("Synthetic QA",SELF);
        request=constructor(agent("MessageRequest"),10).newInstance(PERSON,"合成测试",false,surface,true,
            channel,null,"合成同事",Collections.emptyList(),true);
        equal(call(request,"getPackageId"),SELF,"scoped request");
        return sessionConstructor.newInstance(request,pronunciation);
    }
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
                if (root!=null && SELF.equals(String.valueOf(root.getPackageName())) && screen.hasWindowFocus()) break;
                root=null;
                SystemClock.sleep(60);
            }
            check(root!=null,"fixture did not receive window focus");
            snapshots++;
            window=read.invoke(companion,root,request,readerGuard);
            page=window==null?null:call(window,"getPage");
        }
        Object get(String key) throws Exception { return call(page,"get"+key); }
        void expect(String key,Object value) throws Exception { equal(get(key),value,key); }

        Object next(Object state) throws Exception {
            check(page!=null,"unreadable frame "+screen.stage);
            Object command=call(state,"next",page);
            String kind=job(command);
            path.append("WAIT".equals(kind)?".":kind+" ");
            if ("STOP".equals(kind))
                path.append(call(delivery,"outcome",state,call(command,"getText"),false));
            return command;
        }
        void apply(Object command,boolean expected) throws Exception {
            String kind=job(command);
            check("DIRECTORY".equals(kind)||"SEARCH".equals(kind)||"QUERY".equals(kind),
                "disallowed action "+kind);
            if ("QUERY".equals(kind)) {
                equal(call(command,"getText"),PERSON,"only the synthetic name");
                expect("SearchText","");
            }
            equal(enact.invoke(delivery,page,command,dispatchGuard,reread),expected,"delivery "+kind);
            settle();
        }
    }
    private static String job(Object command) throws Exception {
        return ((Enum<?>)call(command,"getJob")).name();
    }
    private void positive(Home kind,int warmup,String surface) throws Exception {
        Object state=session(surface);
        change(() -> screen.start(warmup>0?Home.LOADING:kind));
        for (int i=0;i<warmup;i++) {
            Object command=new Frame().next(state);
            equal(job(command),"WAIT","early stop at observation "+(i+1));
            SystemClock.sleep(180);
        }
        if (warmup>0) change(() -> screen.home(kind));
        int searches=0,inputs=0,tabs=0;
        for (int i=0;i<32;i++) {
            Frame view=new Frame();
            Object command=view.next(state);
            String action=job(command);
            check(screen.unsafeClicks==0,"a wrong target was clicked");
            switch (action) {
                case "WAIT":
                    SystemClock.sleep(100);
                    break;
                case "DIRECTORY":
                    check(kind==Home.TABS && ++tabs==1 && searches==0,"unexpected directory detour");
                    view.apply(command,true);
                    break;
                case "SEARCH":
                    check(++searches==1 && tabs==(kind==Home.TABS?1:0),"wrong entry route");
                    view.apply(command,true);
                    break;
                case "QUERY":
                    check(searches==1 && ++inputs==1,"unexpected typing");
                    view.apply(command,true);
                    break;
                case "REVIEW":
                    view.expect("SearchText",PERSON);
                    view.expect("Editor",null);
                    view.expect("Send",false);
                    List<?> contacts=(List<?>)view.get("Contacts");
                    equal(contacts.size(),1,"only the actual contact, not the same-name group");
                    List<?> candidates=(List<?>)call(state,"getCandidates");
                    equal(candidates.size(),1,"fresh review candidate");
                    equal(call(candidates.get(0),"getName"),PERSON,"candidate name");
                    equal(call(candidates.get(0),"getDescription"),"合成同事","candidate detail");
                    equal(call(state,"getSent"),false,"no submission");
                    equal(screen.tabClicks,kind==Home.TABS?1:0,"directory clicks");
                    equal(screen.searchClicks,1,"opening search");
                    equal(screen.textChanges,1,"query edit");
                    equal(screen.unsafeClicks,0,"unexpected screen action");
                    return;
                default: throw new AssertionError("no candidate, action="+action);
            }
        }
        throw new AssertionError("no candidate after 32 reads");
    }
    private void reject(Home kind) throws Exception {
        Object state=session("visible");
        change(() -> screen.start(kind));
        for(int i=0;i<6;i++) {
            Frame view=new Frame();
            if (view.page==null) { path.append("blocked"); break; }
            view.expect("SearchButton",false);
            view.expect("SearchText",null);
            Object command=view.next(state);
            String action=job(command);
            check("WAIT".equals(action)||"STOP".equals(action),"unsafe action "+action);
            if ("STOP".equals(action)) break;
        }
        equal(screen.unsafeClicks+screen.searchClicks+screen.tabClicks+screen.textChanges,0,"negative control");
        equal(call(state,"getSent"),false,"no send");
    }
    private void replaced() throws Exception {
        Object state=session("visible");
        change(() -> screen.start(Home.FIXED));
        for (int i=0;i<10;i++) {
            Frame view=new Frame();
            Object command=view.next(state);
            if (job(command).equals("WAIT")) continue;
            equal(job(command),"SEARCH","expected verified launcher");
            change(() -> screen.home(Home.FIXED));
            view.apply(command,false);
            equal(screen.searchClicks,0,"replaced node clicked");
            return;
        }
        throw new AssertionError("missing initial search launcher");
    }
}
