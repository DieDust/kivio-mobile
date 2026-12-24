package app.kivio.qa62.readervisual;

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

import static app.kivio.qa62.readervisual.VisualActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.readervisual", APP="app.kivio.mobile.local";
    private final StringBuilder report=new StringBuilder("\n");
    private VisualActivity screen;
    private UiAutomation ui;
    private PathClassLoader release;
    private Object companion, request, readerGuard, dispatchGuard, pronunciation, delivery, reread;
    private Constructor<?> sessionConstructor;
    private Method read, enact, capture, compute, accept, bind, decide, invokeWork;
    private int checks, snapshots, failures, ocrPassed, resultPassed;
    private String releaseDigest, ocrIssue;
    private boolean exportPng;
    private Resources models;
    private Object nameSounds;
    private Class<?> readerType;
    private Object frameFactory,planner;
    private final AtomicInteger blockedModelCalls=new AtomicInteger();
    private Object reader;
    private StringBuilder route;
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
                    .append(screen.queries).append(" unsafe=").append(screen.unsafe)
                    .append(" sequence=").append(route).append('\n');
            }
            report.append("READER VISUAL SUMMARY friends=").append(ocrPassed).append("/3 verification=")
                .append(resultPassed).append("/5 failures=").append(failures).append('\n');
            check(failures==0 && ocrPassed==3 && resultPassed==5,"each scene requires real OCR and product validation");
            report.append("QA62 READERVISUAL PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("QA62 READERVISUAL FAIL\n").append(Log.getStackTraceString(t));
        } finally {
            if (screen!=null) runOnMainSync(() -> {screen.finishAndRemoveTask();});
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
        initContract(window);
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
        PixelCopy.request(screen.getWindow(),source,inner,code->{status.set(code);ready.countDown();},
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
    private interface Action {Object run() throws Exception;}
    private Object owner(Action code)throws Exception{
        Object[] result={null}; Throwable[] failure={null};
        runOnMainSync(()->{
            try{result[0]=code.run();}catch(Throwable t){failure[0]=t;}
        });
        if(failure[0]!=null)throw new IllegalStateException("reader owner",failure[0]);
        return result[0];
    }
    private Object blocked(Class<?> fn){
        return Proxy.newProxyInstance(release,new Class<?>[]{fn},(p,m,args)->{
            if(m.getDeclaringClass()==Object.class){
                if("toString".equals(m.getName()))return "no provider";
                if("equals".equals(m.getName()))return p==args[0];
                return System.identityHashCode(p);
            }
            blockedModelCalls.incrementAndGet();
            throw new AssertionError("a model exchange is not allowed");
        });
    }
    private void initContract(Class<?> window)throws Exception{
        readerType=agent("ContactResultReader");
        Class<?> resultFrame=agent("ContactResultFrame");
        Class<?> step=agent("ContactResultRecovery$Step");
        Class<?> state=agent("ContactTransfer");
        Class<?> client=agent("AgentPlanner");
        Class<?> answer=agent("ContactResultReader$Evidence");
        Class<?> stamp=agent("ContactResultFrame$Stamp");
        frameFactory=resultFrame.getField("Companion").get(null);
        capture=frameFactory.getClass().getMethod("capture",window,Bitmap.class,List.class);
        decide=readerType.getMethod("next",state,window,resultFrame,boolean.class);
        compute=readerType.getMethod("work",step,resultFrame,org.json.JSONObject.class,client);
        accept=readerType.getMethod("accept",answer);
        bind=readerType.getMethod("bind",window,stamp);
        // Only Kotlin Function0's own abstract method may be obfuscated. Every
        // product entry point above must be present under its exact signature.
        for(Method m:compute.getReturnType().getMethods()){
            if(m.getParameterCount()==0 && m.getReturnType()!=void.class &&
                java.lang.reflect.Modifier.isAbstract(m.getModifiers())){
                check(invokeWork==null,"ambiguous zero-argument worker");invokeWork=m;
            }
        }
        check(invokeWork!=null,"missing worker interface");
        Constructor<?> plannerCtor=constructor(client,2);
        planner=plannerCtor.newInstance(blocked(plannerCtor.getParameterTypes()[0]),blocked(plannerCtor.getParameterTypes()[1]));
        report.append("Verified reader next/work/accept/bind, model access disabled\n");
    }
    private final class Sample implements AutoCloseable {
        final Frame raw;
        final Object crop,stamp;
        final Bitmap owned;
        Sample(Scene scene,boolean verbose)throws Exception{
            waitForBoard();
            raw=new Frame();
            raw.expect("SearchText",searchFor(scene));
            raw.expect("Editor",null);
            raw.expect("Send",false);
            if(verbose)inspectRaw(scene,raw);
            Bitmap pixels=screenshot();
            try{
                if(verbose)save(scene,pixels);
                List<Integer> viewport=Arrays.asList(0,0,pixels.getWidth(),pixels.getHeight());
                crop=owner(()->capture.invoke(frameFactory,raw.window,pixels,viewport));
                check(crop!=null,"real result frame required");
                owned=(Bitmap)call(crop,"getImage");
                check(owned!=pixels && !owned.isRecycled(),"release owns a separate live crop");
                stamp=owner(()->call(crop,"stamp"));
            }finally{pixels.recycle();}
        }
        Object next(Object state)throws Exception{
            Object step=owner(()->decide.invoke(reader,state,raw.window,crop,false));
            String token=((Enum<?>)step).name();
            route.append(token).append(' ');
            check(!"LOOK".equals(token),"LOOK forbidden");
            return step;
        }
        Object apply()throws Exception{return owner(()->bind.invoke(reader,raw.window,stamp));}
        @Override public void close()throws Exception{
            if(!owned.isRecycled())call(crop,"close");
            check(owned.isRecycled(),"crop must be recycled");
        }
    }
    private static String step(Object e){return ((Enum<?>)e).name();}
    private List<?> contacts(Object window)throws Exception{return (List<?>)call(call(window,"getPage"),"getContacts");}
    private void verifyRead(Scene scene,Object evidence)throws Exception{
        Object reading=call(evidence,"getReading");
        check(reading!=null,"local OCR returned no reading");
        equal(call(reading,"getComplete"),true,"full reading required");
        equal(call(evidence,"getCheckedImage"),false,"no remote image check");
        List<?> names=(List<?>)call(evidence,"getLabels");
        report.append("OCR ").append(scene).append(" ");
        for(Object line:(List<?>)call(reading,"getLines")){
            report.append(call(line,"getText")).append("@").append(call(line,"getLeft"))
                .append(",").append(call(line,"getTop")).append(" ");
        }
        report.append("\nLABELS ").append(scene).append(" ").append(names.size());
        for(Object label:names)report.append(" ").append(call(label,"getName")).append("#").append(call(label,"getId"));
        report.append('\n');
        if(positive(scene)){verifyNames(reading);ocrPassed++;}
        equal(names.size(),positive(scene)?2:0,"OCR must not classify a group or record as a friend");
    }
    private void replay(Scene scene)throws Exception{
        route=new StringBuilder();
        check(ocrIssue==null,"missing provider "+ocrIssue);
        Object state=session(scene);
        reader=owner(()->call(state,"getResultReader"));
        check(readerType.isInstance(reader) && reader==call(state,"getResultReader"),"expected the session-owned result reader");
        change(()->screen.start(scene));
        Frame empty=new Frame();
        empty.expect("SearchText","");
        empty.expect("Editor",null);
        empty.expect("Send",false);
        Object query=owner(()->call(state,"next",empty.page));
        equal(job(query),"QUERY","only query dispatch allowed");
        equal(call(query,"getText"),searchFor(scene),"synthetic query only");
        equal(enact.invoke(delivery,empty.page,query,dispatchGuard,reread),true,"one real search");
        try(Sample initial=new Sample(scene,true)){
            equal(step(initial.next(state)),"PASS","no premature OCR");
            equal(job(owner(()->call(state,"next",initial.raw.page))),"WAIT","first observation must settle");
            equal(call(reader,"getReadAttempted"),false,"no previous evidence");
        }
        final Object evidence,expected;
        try(Sample sample=new Sample(scene,false)){
            Object action=sample.next(state);
            equal(step(action),"OCR","local OCR on stable result");
            expected=sample.stamp;
            Object deferred=owner(()->compute.invoke(reader,action,sample.crop,null,planner));
            check(!sample.owned.isRecycled(),"work must be deferred");
            check(Looper.myLooper()!=Looper.getMainLooper(),"OCR must run off main");
            long started=SystemClock.uptimeMillis();
            evidence=invokeWork.invoke(deferred);
            report.append("WORK ").append(scene).append(" ").append(SystemClock.uptimeMillis()-started).append("ms\n");
            check(sample.owned.isRecycled(),"worker did not release its crop");
            equal(call(evidence,"getStamp"),expected,"evidence has original frame identity");
            verifyRead(scene,evidence);
            equal(contacts(sample.apply()).size(),0,"unaccepted evidence must not bind");
        }
        owner(()->accept.invoke(reader,evidence));
        equal(call(reader,"getReadAttempted"),true,"accepted read");
        equal(call(reader,"getImageAttempted"),false,"no model fallback");
        equal(call(reader,"getFoundText"),true,"found real OCR text");
        String after;
        try(Sample fresh=new Sample(scene,false)){
            equal(fresh.stamp,expected,"fresh pixels and nodes match prior capture");
            after=step(fresh.next(state));
            check("PASS".equals(after) || "RESAMPLE".equals(after),"no extra OCR or model on same image");
            if(positive(scene) && scene!=Scene.BLIND)equal(after,"PASS","verified literal should proceed");
            equal(contacts(owner(()->bind.invoke(reader,fresh.raw.window,null))).size(),0,"stamp required");
        }
        String decision="WAIT";
        for(int i=0;i<12 && "WAIT".equals(decision);i++){
            try(Sample observed=new Sample(scene,false)){
                equal(observed.stamp,expected,"stable active tree and image");
                equal(step(observed.next(state)),"PASS","never repeat OCR on unchanged pixels");
                Object merged=observed.apply();
                verifyRows(contacts(merged),positive(scene));
                Object page=call(merged,"getPage");
                equal(call(page,"getField"),observed.raw.get("Field"),"same editor");
                equal(call(page,"getWindow"),observed.raw.get("Window"),"same window");
                equal(owner(()->call(state,"needsAssessment",page)),false,"must not ask another planner after this read");
                decision=job(owner(()->call(state,"next",page)));
                if(!positive(scene))break;
            }
        }
        if(positive(scene)){
            equal(decision,"REVIEW","visual evidence may only reach review");
            equal(call(state,"getRefresh"),null,"nonempty review");
            verifyRows((List<?>)call(state,"getCandidates"),true);
        }else{
            check("WAIT".equals(decision) || "REVIEW".equals(decision),"negative case must not perform an action");
            verifyRows((List<?>)call(state,"getCandidates"),false);
            String explanation=(String)call(reader,"explanation",false);
            check(!explanation.isBlank(),"explain unverified image");
            if(scene==Scene.NO_TARGET)equal(call(reader,"getNoTargets"),true,"readable text but no real target");
            report.append("NEGATIVE ").append(scene).append(" ").append(explanation).append('\n');
        }
        if(scene==Scene.CANVAS){
            // Deliberately keep the same search and action nodes but change
            // only the words painted on the Canvas. A tree-only check fails.
            change(screen::swapCanvasNames);
            try(Sample repaint=new Sample(scene,false)){
                equal(call(repaint.stamp,"getPage"),call(expected,"getPage"),"unchanged raw accessibility page");
                equal(call(repaint.stamp,"getRows"),call(expected,"getRows"),"same action nodes");
                check(!call(repaint.stamp,"getFingerprint").equals(call(expected,"getFingerprint")),"different live pixels");
                equal(contacts(repaint.apply()).size(),0,"mismatched pixels must reject prior evidence");
            }
            change(screen::swapCanvasNames);
            change(screen::replaceBoard);
            try(Sample rebound=new Sample(scene,false)){
                equal(call(rebound.stamp,"getFingerprint"),call(expected,"getFingerprint"),"identical pixels after rebinding");
                check(!call(rebound.stamp,"getRows").equals(call(expected,"getRows")),"replaced action nodes");
                equal(contacts(rebound.apply()).size(),0,"new controls must reject prior evidence");
                equal(contacts(owner(()->bind.invoke(reader,rebound.raw.window,expected))).size(),0,"stale stamp must not bypass row recheck");
            }
            report.append("INVALIDATION changed pixels and changed nodes both rejected\n");
        }
        owner(()->call(reader,"clear"));
        try(Sample afterClear=new Sample(scene,false)){
            equal(contacts(afterClear.apply()).size(),0,"cleared evidence cannot bind");
        }
        equal(call(reader,"getReadAttempted"),false,"cleared flags");
        equal(call(reader,"getFoundText"),false,"cleared text");
        equal(call(state,"getSent"),false,"no message submission");
        equal(blockedModelCalls.get(),0,"no planner request");
        equal(screen.queries,1,"one synthetic search");
        equal(screen.unsafe,0,"no row click or second input");
        resultPassed++;
    }
}
