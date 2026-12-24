package app.kivio.qa62.livevisual;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.ContentProvider;
import android.content.pm.ProviderInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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

import static app.kivio.qa62.livevisual.VisualActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.livevisual", APP="app.kivio.mobile.local";
    private final StringBuilder report=new StringBuilder("\n");
    private VisualActivity screen;
    private UiAutomation ui;
    private PathClassLoader release;
    private Object companion, request, readerGuard, dispatchGuard, pronunciation, delivery, reread;
    private Constructor<?> sessionConstructor;
    private Method read, enact, withReading;
    private int checks, snapshots, failures, ocrPassed, resultPassed;
    private String releaseDigest, ocrIssue;
    private boolean exportPng;
    private Resources models;
    private Object nameSounds;
    private Method readImage;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        releaseDigest=args==null?null:args.getString("releaseSha256");
        exportPng=args!=null && "true".equals(args.getString("exportPng"));
        start();
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        boolean passed=false;
        try {
            check("ranchu".equals(Build.HARDWARE),"expected isolated ranchu emulator");
            check(SELF.equals(getTargetContext().getPackageName()),"fixture can only target itself");
            check(releaseDigest!=null,"releaseSha256 is required");
            loadRelease();
            ui=getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            check(ui!=null,"instrumentation accessibility unavailable");
            screen=(VisualActivity)startActivitySync(new Intent(getTargetContext(),VisualActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            settle();
            for(Scene scene:Scene.values()){
                long begin=SystemClock.uptimeMillis();
                try {
                    replay(scene);
                    report.append("OK ").append(scene);
                } catch (Throwable t){
                    failures++;
                    report.append("FAIL ").append(scene).append(" ").append(cause(t));
                    if (!(t instanceof AssertionError)) report.append('\n').append(Log.getStackTraceString(t));
                }
                report.append(" (").append(SystemClock.uptimeMillis()-begin).append("ms) query=")
                    .append(screen.queries).append(" unsafe=").append(screen.unsafe).append('\n');
            }
            report.append("LIVE VISUAL SUMMARY friends=").append(ocrPassed).append("/3 verification=")
                .append(resultPassed).append("/5 failures=").append(failures).append('\n');
            check(failures==0 && ocrPassed==3 && resultPassed==5,"each scene requires real OCR and product validation");
            report.append("QA62 LIVEVISUAL PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("QA62 LIVEVISUAL FAIL\n").append(Log.getStackTraceString(t));
        } finally {
            if (screen!=null) runOnMainSync(() -> {screen.closeReplacement();screen.finishAndRemoveTask();});
            result.putString("stream",report.toString());
            finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
        }
    }
    private static String cause(Throwable t) {
        while(t.getCause()!=null && t.getCause()!=t)t=t.getCause();
        return t.toString();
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
                !screen.isFinishing() && !screen.isDestroyed() && screen.content.hasWindowFocus();
            if("phonetic".equals(mode))return call(nameSounds,"romanize",args[0]);
            throw new AssertionError("unknown callback");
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
        // Resolve the bundled native OCR engine from the exact verified release.
        String libs=info.applicationInfo.nativeLibraryDir+File.pathSeparator+file+"!/lib/x86_64";
        release=new PathClassLoader(file,libs,ClassLoader.getSystemClassLoader());
        models=getTargetContext().getPackageManager().getResourcesForApplication(info.applicationInfo);
        Class<?> window=agent("ContactWindow");
        companion=window.getField("Companion").get(null);
        read=find(companion.getClass(),"read",3);

        delivery=agent("ContactDelivery").getField("INSTANCE").get(null);
        enact=find(delivery.getClass(),"enact",4);
        sessionConstructor=constructor(agent("ContactTransfer"),2);
        readerGuard=callback(read.getParameterTypes()[2],"unsafe");
        dispatchGuard=callback(enact.getParameterTypes()[2],"allowed");
        reread=Proxy.newProxyInstance(release,new Class<?>[]{enact.getParameterTypes()[3]},(p,m,x)->new Frame().window);
        nameSounds=agent("NameSounds").getField("INSTANCE").get(null);
        pronunciation=callback(sessionConstructor.getParameterTypes()[1],"phonetic");
        withReading=window.getMethod("withReading",agent("ScreenReading"));
        readImage=window.getMethod("readResultPixels",Bitmap.class,List.class);
        report.append("ContactWindow.readResultPixels and withReading available\n");
        try { initOcr(); }
        catch (Throwable error) {
            ocrIssue=cause(error);
            report.append("ML Kit init unavailable ").append(ocrIssue).append('\n');
        }
    }
    private Class<?> library(String name) throws Exception {
        Class<?> type=Class.forName(name,true,release);
        check(type.getClassLoader()==release,"OCR must use the release loader");
        return type;
    }
    private void initOcr() throws Exception {
        // Use only this test package's storage and identity. Expose verified
        // product assets and classes, never its app data, services or UID.
        Context ctx=new ContextWrapper(getTargetContext().getApplicationContext()){
            @Override public Context getApplicationContext(){return this;}
            @Override public AssetManager getAssets(){return models.getAssets();}
            @Override public Resources getResources(){return models;}
            @Override public ClassLoader getClassLoader(){return release;}
        };
        // R8 inlines ML Kit's internal initializer into the release manifest
        // provider. Let Android attach that provider once, in this own process.
        // It is not registered with the system or exported across packages.
        String name="com.google.mlkit.common.internal.MlKitInitProvider";
        Class<?> init=library(name);
        ProviderInfo local=new ProviderInfo();
        local.applicationInfo=ctx.getApplicationInfo();
        local.packageName=SELF;
        local.name=name;
        local.exported=false;
        local.authority=SELF+".mlkitinitprovider";
        Throwable[] failed={null};
        runOnMainSync(()->{
            try{
                ContentProvider provider=(ContentProvider)init.getConstructor().newInstance();
                provider.attachInfo(ctx,local);
            }catch(Throwable t){failed[0]=t;}
        });
        if(failed[0]!=null)throw new IllegalStateException("ML Kit provider initialization",failed[0]);
        report.append("Release MlKitInitProvider attached, native=")
            .append(release.findLibrary("mlkit_google_ocr_pipeline")!=null).append('\n');
    }
    private Object session(Scene scene) throws Exception {
        Object channel=constructor(agent("MessageChannel"),2).newInstance("Synthetic QA",SELF);
        request=constructor(agent("MessageRequest"),10).newInstance(searchFor(scene),"合成测试",false,"background",false,
            channel,null,"",Collections.emptyList(),false);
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
        int rowCount,exposedNames,headers;
        final Set<Integer> tops=new HashSet<>();
        void countRows(AccessibilityNodeInfo n) {
            if(n==null || !SELF.equals(String.valueOf(n.getPackageName())))return;
            if(!n.isEditable()){
                String words=String.valueOf(n.getText())+" "+String.valueOf(n.getContentDescription());
                for(Band band:screen.bands)if(band.friend() && words.contains(band.word))exposedNames++;
                if(words.contains("联系人"))headers++;
                if(n.isClickable()){
                    Rect r=new Rect();
                    n.getBoundsInScreen(r);
                    if(r.width()>=screen.content.getWidth()/2){
                        rowCount++;
                        tops.add(r.top);
                    }
                }
            }
            for(int i=0;i<n.getChildCount();i++)countRows(n.getChild(i));
        }
        Frame() throws Exception {
            AccessibilityNodeInfo root=null;
            for (int attempt=0; attempt<30; attempt++) {
                ui.clearCache();
                root=ui.getRootInActiveWindow();
                if (root!=null && SELF.equals(String.valueOf(root.getPackageName())) && screen.content.hasWindowFocus()) break;
                root=null;
                SystemClock.sleep(60);
            }
            check(root!=null,"fixture did not receive window focus");
            snapshots++;
            countRows(root);
            window=read.invoke(companion,root,request,readerGuard);
            page=window==null?null:call(window,"getPage");
        }
        Object get(String key) throws Exception { return call(page,"get"+key); }
        void expect(String key,Object value) throws Exception { equal(get(key),value,key); }

    }
    private static String job(Object command) throws Exception {
        return ((Enum<?>)call(command,"getJob")).name();
    }
    private boolean own(){
        return screen!=null && screen.content.hasWindowFocus() && screen.ready && !screen.isFinishing()
            && !screen.isDestroyed() && SELF.equals(screen.getPackageName());
    }
    private Bitmap screenshot() throws Exception {
        check(own(),"missing foreground fixture");
        // PixelCopy is explicitly limited to our own Activity content, never a
        // screen capture, status bar, notification, keyboard or other app.
        int[] inWindow=new int[2],at=new int[2];
        Rect size=new Rect();
        View v=screen.content;
        runOnMainSync(()->{
            v.getLocationInWindow(inWindow);
            v.getLocationOnScreen(at);
            size.set(screen.getWindowManager().getCurrentWindowMetrics().getBounds());
        });
        Rect source=new Rect(inWindow[0],inWindow[1],inWindow[0]+v.getWidth(),inWindow[1]+v.getHeight());
        check(size.left==0 && size.top==0 && size.contains(at[0],at[1],at[0]+v.getWidth(),at[1]+v.getHeight()),
            "unexpected content bounds");
        Bitmap inner=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
        CountDownLatch ready=new CountDownLatch(1);
        AtomicInteger status=new AtomicInteger(-1);
        PixelCopy.request(screen.activeWindow(),source,inner,code->{status.set(code);ready.countDown();},
            new Handler(Looper.getMainLooper()));
        check(ready.await(3,TimeUnit.SECONDS) && status.get()==PixelCopy.SUCCESS && own(),"own-window PixelCopy failed");
        Bitmap bitmap=Bitmap.createBitmap(size.width(),size.height(),Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(Color.WHITE);
        new Canvas(bitmap).drawBitmap(inner,at[0],at[1],null);
        inner.recycle();
        return bitmap;
    }
    private void save(Scene scene,Bitmap bitmap) throws Exception {
        if(!exportPng)return;
        check(own(),"export allowed only while synthetic UI is active");
        File directory=getTargetContext().getExternalFilesDir(null);
        check(directory!=null && directory.getAbsolutePath().endsWith("/Android/data/"+SELF+"/files"),"fixture-only export");
        File png=new File(directory,scene.name()+".png");
        try(FileOutputStream file=new FileOutputStream(png)){
            check(bitmap.compress(Bitmap.CompressFormat.PNG,100,file),"PNG encoding");
        }
        report.append("SAVED ").append(png.getName()).append(" ").append(bitmap.getWidth()).append("x")
            .append(bitmap.getHeight()).append('\n');
    }
    private void waitForBoard() {
        for(int i=0;i<65 && !own();i++)SystemClock.sleep(35);
        check(own(),"synthetic activity did not settle");
        settle();
    }
    private boolean positive(Scene scene){
        return scene==Scene.CANVAS || scene==Scene.MIXED || scene==Scene.BLIND;
    }
    private List<Band> friends(){
        ArrayList<Band> rows=new ArrayList<>();
        for(Band b:screen.bands)if(b.friend())rows.add(b);
        return rows;
    }
    private void inspectRaw(Scene scene,Frame frame) throws Exception {
        report.append("RAW ").append(scene).append(" targets=").append(frame.rowCount)
            .append(" namesInTree=").append(frame.exposedNames).append(" headers=").append(frame.headers)
            .append(" contacts=").append(((List<?>)frame.get("Contacts")).size())
            .append(" unreadable=").append(frame.get("UnreadableContacts")).append('\n');
        equal(frame.exposedNames,0,"a drawn name leaked into the accessibility tree");
        equal(frame.rowCount,scene==Scene.NO_TARGET?0:scene==Scene.RECORDS?2:4,"real clickable rows");
        equal(frame.headers>0,scene==Scene.MIXED,"accessible header");
        for(Band b:screen.bands)if(!b.heading && scene!=Scene.NO_TARGET){
            check(frame.tops.contains(screen.board.boxOnScreen(b).top),"row has real accessibility bounds");
        }
        equal(((List<?>)frame.get("Contacts")).size(),0,"no pre-filled contacts");
    }
    private void verifyNames(Object reading) throws Exception {
        check(reading!=null,"no product result pixels");
        equal(call(reading,"getComplete"),true,"complete product reading");
        List<?> lines=(List<?>)call(reading,"getLines");
        for(Band b:friends()){
            Rect box=screen.board.boxOnScreen(b);
            boolean seen=false;
            for(Object line:lines) {
                int x=((int)call(line,"getLeft")+(int)call(line,"getRight"))/2;
                int y=((int)call(line,"getTop")+(int)call(line,"getBottom"))/2;
                if(box.contains(x,y) && b.word.equals(call(line,"getText")))seen=true;
            }
            check(seen,"missing exact OCR name "+b.word+" in clickable friend band @"+box.top);
        }
    }
    private void verifyRows(List<?> rows,boolean eligible)throws Exception{
        if(!eligible){equal(rows.size(),0,"cannot create a candidate without a friend target");return;}
        equal(rows.size(),2,"two actual friend rows only");
        Set<Object> sources=new HashSet<>();
        Set<String> names=new HashSet<>();
        for(Object row:rows){
            String name=(String)call(row,"getName");
            int top=(int)call(row,"getTop");
            check(names.add(name),"duplicate name in candidate list");
            boolean bound=false;
            for(Band b:friends())if(b.word.equals(name) && top==screen.board.boxOnScreen(b).top)bound=true;
            check(bound,"wrong name or group/record row "+name+"@"+top);
            equal(call(row,"getVisual"),true,"OCR origin required");
            Object source=call(row,"getSource");
            check(source!=null && sources.add(source),"two distinct bound action sources");
        }
    }
    private final class Observation {
        final Frame raw;
        final Object reading,window,page;
        final List<?> contacts;
        Observation(Scene scene,boolean verbose) throws Exception {
            waitForBoard();
            Frame first=new Frame();
            first.expect("SearchText",searchFor(scene));
            first.expect("Editor",null);
            first.expect("Send",false);
            if(verbose)inspectRaw(scene,first);
            check(ocrIssue==null,"OCR init "+ocrIssue);
            check(Looper.myLooper()!=Looper.getMainLooper(),"worker required");
            Bitmap bitmap=screenshot();
            long started=SystemClock.uptimeMillis();
            try{
                if(verbose)save(scene,bitmap);
                // Only the full Activity pixels and absolute viewport are sent.
                // There is no crop, synthetic OCR line or alias supplied here.
                reading=readImage.invoke(first.window,bitmap,Arrays.asList(0,0,bitmap.getWidth(),bitmap.getHeight()));
                Bitmap latest=screenshot();
                try{check(bitmap.sameAs(latest),"pixels changed during OCR");}finally{latest.recycle();}
            }finally{bitmap.recycle();}
            raw=new Frame();
            equal(raw.page,first.page,"tree changed during OCR");
            window=reading==null?raw.window:withReading.invoke(raw.window,reading);
            check(window!=null,"withReading returned null");
            page=call(window,"getPage");
            equal(call(page,"getWindow"),raw.get("Window"),"window retained");
            equal(call(page,"getField"),raw.get("Field"),"actual field retained");
            equal(call(page,"getSearchText"),searchFor(scene),"query retained");
            equal(call(page,"getEditor"),null,"no composer");
            equal(call(page,"getSend"),false,"no send button");
            contacts=(List<?>)call(page,"getContacts");
            if(verbose){
                report.append("PIXELS ").append(scene).append(" ").append(SystemClock.uptimeMillis()-started)
                    .append("ms ");
                if(reading==null)report.append("no readable bound regions");
                else for(Object line:(List<?>)call(reading,"getLines")){
                    report.append(call(line,"getText")).append("@").append(call(line,"getLeft"))
                        .append(",").append(call(line,"getTop")).append(" ");
                }
                report.append("\nMERGED ").append(scene).append(" contacts=").append(contacts.size());
                for(Object row:contacts)report.append(" ").append(call(row,"getName")).append("@").append(call(row,"getTop"));
                report.append('\n');
            }
            if(positive(scene))verifyNames(reading);
            verifyRows(contacts,positive(scene));
        }
        Object currentPage() throws Exception {
            Frame now=new Frame();
            equal(now.page,raw.page,"same UI tree during confirmation");
            Object current=call(withReading.invoke(now.window,reading),"getPage");
            equal(current,page,"changed visual candidate binding");
            return current;
        }
    }
    private Object confirmed(Object state,Observation seen,Band expected)throws Exception {
        String decision="WAIT";
        for(int i=0;i<12 && decision.equals("WAIT");i++){
            decision=job(call(state,"next",seen.currentPage()));
        }
        equal(decision,"REVIEW","visual candidate requires confirmation");
        equal(call(state,"getRefresh"),null,"blank or unreadable card cannot pass");
        List<?> candidates=(List<?>)call(state,"getCandidates");
        verifyRows(candidates,true);
        int selected=-1;
        for(int i=0;i<candidates.size();i++)
            if(expected.word.equals(call(candidates.get(i),"getName")))selected=i;
        check(selected>=0,"review did not offer the expected synthetic row");
        // Exercise the production choice path, never construct a CONTACT
        // command or use the expected row number as an action.
        equal(call(state,"select",selected),true,"synthetic choice");
        Object action=call(state,"next",seen.currentPage());
        equal(job(action),"CONTACT","only the harmless test row is permitted");
        int id=(int)call(action,"getIndex");
        equal(call(seen.contacts.get(id),"getName"),expected.word,"production choice binding");
        equal(call(state,"getSent"),false,"no submission");
        return action;
    }
    private Observation dispatch(Scene scene,Observation seen,Object command,Band expected,boolean stale)throws Exception{
        equal(job(command),"CONTACT","only a synthetic row click");
        int before=screen.touches.size();
        Observation[] checked={null};
        Throwable[] failed={null};
        Object current=Proxy.newProxyInstance(release,new Class<?>[]{enact.getParameterTypes()[3]},(p,m,x)->{
            try{
                checked[0]=new Observation(scene,false);
                return checked[0].window;
            }catch(Throwable t){failed[0]=t;return null;}
        });
        Object triggered=enact.invoke(delivery,seen.page,command,dispatchGuard,current);
        settle();
        if(failed[0]!=null)throw new IllegalStateException("actual second observation",failed[0]);
        check(checked[0]!=null,"fresh product read required");
        equal(triggered,!stale,"dispatch verdict");
        equal(screen.touches.size(),before+(stale?0:1),"actual touch listener count");
        if(!stale)equal(screen.touches.get(before),expected,"clicked the exact synthetic node");
        equal(screen.unsafe,0,"no foreign target");
        return checked[0];
    }
    private void replay(Scene scene)throws Exception {
        Object first=session(scene);
        boolean eligible=positive(scene);
        // Independent decisions share a single actual search edit. They only
        // exercise each result binding in the inert mock and two stale guards.
        Object[] sessions=new Object[eligible?4:1];
        sessions[0]=first;
        for(int i=1;i<sessions.length;i++)sessions[i]=sessionConstructor.newInstance(request,pronunciation);
        change(()->screen.start(scene));
        Frame empty=new Frame();
        empty.expect("SearchText","");
        empty.expect("Editor",null);
        empty.expect("Send",false);
        Object query=null;
        for(Object state:sessions){
            Object command=call(state,"next",empty.page);
            equal(job(command),"QUERY","only input allowed");
            equal(call(command,"getText"),searchFor(scene),"fixture search term only");
            if(state==first)query=command;
        }
        equal(enact.invoke(delivery,empty.page,query,dispatchGuard,reread),true,"single query dispatch");
        Observation seen=new Observation(scene,true);
        if(eligible){
            ocrPassed++;
            List<Band> names=friends();
            for(int i=0;i<2;i++){
                Object command=confirmed(sessions[i],seen,names.get(i));
                dispatch(scene,seen,command,names.get(i),false);
            }
            Object stale=confirmed(sessions[2],seen,names.get(0));
            change(screen::replaceBoard);
            Observation changed=dispatch(scene,seen,stale,names.get(0),true);
            equal(changed.raw.get("Window"),seen.raw.get("Window"),"same window after rebind");
            check(!changed.page.equals(seen.page),"replaced row nodes must have new identity");
            Object oldWindow=confirmed(sessions[3],changed,names.get(1));
            change(screen::swapWindow);
            Observation moved=dispatch(scene,changed,oldWindow,names.get(1),true);
            check(!moved.raw.get("Window").equals(changed.raw.get("Window")),"new Android window required");
            report.append("BOUND ").append(scene).append(" 2/2 rows, stale targets rejected, windows ")
                .append(changed.raw.get("Window")).append(" -> ").append(moved.raw.get("Window")).append('\n');
            change(screen::closeReplacement);
        }else{
            equal(screen.touches.size(),0,"negative case may never dispatch");
            equal(((List<?>)call(first,"getCandidates")).size(),0,"no review rows before evaluation");
            for(int i=0;i<20;i++){
                String decision=job(call(first,"next",seen.page));
                if("WAIT".equals(decision))continue;
                check("REVIEW".equals(decision)||"STOP".equals(decision)||"QUERY".equals(decision),
                    "negative case unexpectedly allowed "+decision);
                report.append("NEGATIVE ").append(scene).append(" decision=").append(decision)
                    .append(" no action executed\n");
                break;
            }
            equal(((List<?>)call(first,"getCandidates")).size(),0,"no bogus candidate after evaluation");
        }
        equal(screen.queries,1,"one actual query");
        equal(screen.unsafe,0,"no accidental clicks");
        equal(screen.touches.size(),eligible?2:0,"exact final click count");
        for(Object state:sessions)equal(call(state,"getSent"),false,"no send");
        resultPassed++;
    }
}
