package app.kivio.qa62.detour;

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

import static app.kivio.qa62.detour.DetourActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.detour", APP="app.kivio.mobile.local";
    private final StringBuilder report=new StringBuilder("\n");
    private DetourActivity screen;
    private UiAutomation ui;
    private ClassLoader release;
    private Object companion, request, readerGuard, dispatchGuard, pronunciation;
    private Constructor<?> sessionConstructor;
    private Method read, enact;
    private int checks, snapshots;
    private int failures;
    private String releaseDigest;
    private Object delivery, reread;
    private StringBuilder path;
    private interface Case { void test() throws Exception; }

    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); releaseDigest=arguments==null?null:arguments.getString("releaseSha256"); start(); }
    @Override public void onStart() {
        Bundle result=new Bundle();
        boolean passed=false;
        try {
            check("ranchu".equals(Build.HARDWARE),"use the dedicated Android QA emulator");
            check(SELF.equals(getTargetContext().getPackageName()),"fixture can only target itself");
            loadRelease();
            ui=getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            check(ui!=null,"instrumentation accessibility unavailable");
            screen=(DetourActivity)startActivitySync(new Intent(getTargetContext(),DetourActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            settle();

            test("accepted search without editor, tab fallback",this::detour);
            test("GUIDE, manual reveal, visible",() -> guided("visible"));
            test("GUIDE, manual reveal and resume, background",() -> guided("background"));
            test("stale search reread rejected and observation only",this::replaced);
            check(failures==0,"failures "+failures);
            report.append("QA62 DETOUR PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("QA62 DETOUR FAIL\n").append(Log.getStackTraceString(t));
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
            .append(" ignored=").append(screen.ignoredClicks).append(" search=").append(screen.searchClicks).append(" query=").append(screen.textChanges)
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
        equal(info.applicationInfo.packageName,APP,"release application id");
        check((info.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE)==0,
            "expected a release APK");
        String file=info.applicationInfo.sourceDir;
        check(file!=null && file.startsWith("/data/app/") && file.endsWith("/base.apk")
            && !file.contains("..") && new java.io.File(file).isFile(),"not the installed release path");
        if (releaseDigest!=null) {
            check(releaseDigest.matches("[0-9A-Fa-f]{64}"),"bad expected release digest");
            java.security.MessageDigest hash=java.security.MessageDigest.getInstance("SHA-256");
            try (java.io.InputStream input=new java.io.FileInputStream(file)) {
                byte[] buffer=new byte[65536];
                for(int n;(n=input.read(buffer))!=-1;) hash.update(buffer,0,n);
            }
            StringBuilder actual=new StringBuilder();
            for(byte b:hash.digest()) actual.append(String.format(java.util.Locale.ROOT,"%02x",b & 255));
            check(actual.toString().equalsIgnoreCase(releaseDigest),"installed release digest mismatch");
            report.append("Verified release SHA-256\n");
        }
        release=new PathClassLoader(file,ClassLoader.getSystemClassLoader());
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
    private Object session(String surface,boolean fromMemory) throws Exception {
        Object channel=constructor(agent("MessageChannel"),2).newInstance("Synthetic QA",SELF);
        request=constructor(agent("MessageRequest"),10).newInstance(PERSON,"合成测试",false,surface,true,
            channel,null,"合成同事",Collections.emptyList(),fromMemory);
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
    private void verifyNoWrites(Object state) throws Exception {
        equal(screen.unsafeClicks,0,"unexpected target");
        equal(screen.textChanges,0,"unexpected editor mutation");
        equal(call(state,"getSent"),false,"no send");
        equal(call(call(state,"getDraft"),"getPackageId"),SELF,"retained app binding");
        equal(call(call(state,"getDraft"),"getContent"),"合成测试","retained draft only in memory");
    }
    private void candidate(Object state,int expectedTabs,int expectedSearches,int ignored) throws Exception {
        int typed=0;
        for (int i=0;i<20;i++) {
            Frame frame=new Frame();
            Object command=frame.next(state);
            String action=job(command);
            equal(screen.unsafeClicks,0,"no row or foreign click");
            if ("WAIT".equals(action)) { SystemClock.sleep(100); continue; }
            if ("QUERY".equals(action)) {
                equal(++typed,1,"only one query");
                frame.expect("SearchText","");
                frame.expect("Editor",null);
                frame.apply(command,true);
                continue;
            }
            equal(action,"REVIEW","must confirm candidate after recovery");
            equal(typed,1,"query count");
            frame.expect("SearchText",PERSON);
            frame.expect("Editor",null);
            frame.expect("Send",false);
            equal(((List<?>)frame.get("Contacts")).size(),1,"exclude duplicate group");
            List<?> choices=(List<?>)call(state,"getCandidates");
            equal(choices.size(),1,"one current candidate");
            equal(call(choices.get(0),"getName"),PERSON,"candidate");
            equal(call(choices.get(0),"getDescription"),"合成同事","candidate detail");
            equal(call(state,"getSent"),false,"submission forbidden");
            equal(call(call(state,"getDraft"),"getPackageId"),SELF,"app binding");
            equal(call(call(state,"getDraft"),"getContent"),"合成测试","draft retained");
            equal(screen.textChanges,1,"one native EditText mutation");
            equal(screen.tabClicks,expectedTabs,"tab clicks");
            equal(screen.searchClicks,expectedSearches,"new searches");
            equal(screen.ignoredClicks,ignored,"no replay of stalled search");
            return;
        }
        throw new AssertionError("missing fresh review");
    }
    private void detour() throws Exception {
        Object state=session("background",true);
        change(() -> screen.start(Home.UNRESPONSIVE));
        Frame home=new Frame();
        Object stalled=home.get("EntrySource");
        Object directory=home.get("DirectorySource");
        check(stalled!=null && directory!=null,"both live entry points required");
        Object first=home.next(state);
        equal(job(first),"SEARCH","initial action");
        home.apply(first,true);
        equal(screen.ignoredClicks,1,"accepted click with no effect");
        int waits=0;
        for (int i=0;i<16;i++) {
            Frame unchanged=new Frame();
            equal(unchanged.get("EntrySource"),stalled,"same unresponsive launcher");
            equal(unchanged.get("DirectorySource"),directory,"same tab");
            unchanged.expect("SearchText",null);
            Object command=unchanged.next(state);
            verifyNoWrites(state);
            if ("WAIT".equals(job(command))) { waits++; SystemClock.sleep(120); continue; }
            equal(job(command),"DIRECTORY","use another route");
            check(waits>0,"must allow original page to settle");
            unchanged.apply(command,true);
            break;
        }
        equal(screen.tabClicks,1,"exactly one tab switch");
        for (int i=0;i<16;i++) {
            Frame now=new Frame();
            Object command=now.next(state);
            if ("WAIT".equals(job(command))) { SystemClock.sleep(100); continue; }
            equal(job(command),"SEARCH","new tab launcher");
            check(now.get("EntrySource")!=null && !now.get("EntrySource").equals(stalled),"fresh source required");
            equal(screen.stage,"DIRECTORY","contacts tab selected");
            now.apply(command,true);
            break;
        }
        equal(screen.searchClicks,1,"open new search");
        candidate(state,1,1,1);
    }
    private void guided(String surface) throws Exception {
        // With no learned choice, this single literal match normally qualifies for
        // automatic navigation. The manual hand-off itself must force a review.
        Object state=session(surface,false);
        change(() -> screen.start(Home.LOADING));
        int waits=0;
        boolean guided=false;
        for (int i=0;i<30;i++) {
            Frame missing=new Frame();
            missing.expect("SearchButton",false);
            missing.expect("SearchText",null);
            Object command=missing.next(state);
            if ("WAIT".equals(job(command))) { waits++; SystemClock.sleep(80); continue; }
            equal(job(command),"GUIDE","explain missing entry without aborting");
            guided=true;
            break;
        }
        check(guided && waits>0,"expected a bounded wait followed by guidance");
        equal(call(state,"getCanGuideEntry"),true,"manual entry allowed");
        equal(call(state,"getAwaitingEntry"),true,"pending guidance");
        verifyNoWrites(state);
        change(screen::search);
        Frame exposed=new Frame();
        exposed.expect("SearchText","");
        exposed.expect("Editor",null);
        if ("background".equals(surface)) {
            call(state,"resumeEntry");
            equal(call(state,"getAwaitingEntry"),false,"background resume");
            path.append("RESUME ");
        }
        candidate(state,0,0,0);
    }
    private void replaced() throws Exception {
        Object state=session("visible",true);
        change(() -> screen.start(Home.BEFORE_REPLACE));
        Frame old=new Frame();
        Object previous=old.get("EntrySource");
        check(previous!=null,"initial control");
        Object command=old.next(state);
        equal(job(command),"SEARCH","initial decision");
        change(() -> screen.home(Home.REPLACEMENT));
        Frame updated=new Frame();
        equal(updated.get("Window"),old.get("Window"),"same window");
        check(updated.get("EntrySource")!=null && !previous.equals(updated.get("EntrySource")),"different control");
        old.apply(command,false);
        Object action=call(command,"getJob");
        equal(call(state,"navigationMiss",action),true,"recover failed navigation");
        equal(call(state,"navigationMiss",action),false,"failed command consumed");
        path.append("MISS ");
        for (int i=0;i<2;i++) {
            Frame live=new Frame();
            equal(live.get("EntrySource"),updated.get("EntrySource"),"fresh observation");
            equal(job(live.next(state)),"WAIT","observe first, never replay");
            verifyNoWrites(state);
            SystemClock.sleep(80);
        }
        equal(screen.tabClicks+screen.ignoredClicks+screen.searchClicks,0,"no navigation clicked");
    }
}
