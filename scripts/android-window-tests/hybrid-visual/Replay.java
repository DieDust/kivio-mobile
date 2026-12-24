package app.kivio.qa67.hybridvisual;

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
import android.view.MotionEvent;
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
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.accessibility.AccessibilityWindowInfo;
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

import static app.kivio.qa67.hybridvisual.VisualActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa67.hybridvisual", APP="app.kivio.mobile.local";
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
            AccessibilityServiceInfo settings=ui.getServiceInfo();
            check(settings!=null,"missing instrumentation service info");
            if((settings.flags & AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS)==0){
                settings.flags|=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
                ui.setServiceInfo(settings);
            }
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
            report.append("HYBRID VISUAL SUMMARY friends=").append(ocrPassed).append("/6 verification=")
                .append(resultPassed).append("/8 failures=").append(failures).append('\n');
            check(failures==0 && ocrPassed==6 && resultPassed==8,"each scene requires real OCR and product validation");
            report.append("QA67 HYBRIDVISUAL PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("QA67 HYBRIDVISUAL FAIL\n").append(Log.getStackTraceString(t));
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
        request=constructor(agent("MessageRequest"),10).newInstance(searchFor(scene),"QA67",false,"background",false,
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
        int rowCount,exposedNames,headers,headings,avatars,side,typed,otherTitles;
        final Set<Integer> tops=new HashSet<>();
        void countRows(AccessibilityNodeInfo n) {
            if(n==null || !SELF.equals(String.valueOf(n.getPackageName())))return;
            if(!n.isEditable()){
                String words=String.valueOf(n.getText())+" "+String.valueOf(n.getContentDescription());
                if(words.contains(searchFor(screen.current)))exposedNames++;
                if(words.contains("最常使用")){headers++;if(n.isHeading())headings++;}
                if(words.contains("头像"))avatars++;
                if(words.contains("标记")&&n.isClickable())side++;
                if(words.contains("联系人"))typed++;
                if(words.contains(OTHER))otherTitles++;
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
    private Band friend(){
        for(Band b:screen.bands)if(b.friend())return b;
        throw new AssertionError("no synthetic friend");
    }
    private void inspectRaw(Scene scene,Frame frame) throws Exception {
        report.append("RAW ").append(scene).append(" targets=").append(frame.rowCount)
            .append(" namesInTree=").append(frame.exposedNames).append(" headers=").append(frame.headers)
            .append(" headings=").append(frame.headings).append(" avatars=").append(frame.avatars)
            .append(" contacts=").append(((List<?>)frame.get("Contacts")).size())
            .append(" unreadable=").append(frame.get("UnreadableContacts")).append('\n');
        equal(frame.exposedNames,0,"a drawn name leaked into the accessibility tree");
        int required=0,avatars=0;
        for(Band b:screen.bands)if(b.nativeHeading(scene)||b.nativeParent(scene)){
            required++;
            if(!b.heading)avatars++;
            check(frame.tops.contains(screen.board.boxOnScreen(b).top),"missing actual native owner for "+b.word);
        }
        check(required>0,"fixture must expose at least one action");
        if(!scene.clickable())check(!frame.tops.contains(screen.board.boxOnScreen(subject(scene)).top),
            "drawn subject unexpectedly exposes an action");
        equal(frame.rowCount,required,"full-width native actions");
        equal(frame.avatars,avatars,"real avatar children");
        equal(frame.headers,scene.nativeHeader()?1:0,"native title");
        equal(frame.headings,scene.nativeHeader()?1:0,"heading semantics");
        equal(frame.side,scene==Scene.DARK_SIDE?1:0,"side button count");
        equal(frame.typed,scene==Scene.NATIVE_OTHER?1:0,"typed native rows");
        equal(frame.otherTitles,scene==Scene.NATIVE_OTHER?1:0,"real unrelated native name");
        List<?> actual=(List<?>)frame.get("Contacts");
        equal(actual.size(),scene==Scene.NATIVE_OTHER?1:0,"unexpected native contact count");
        if(!actual.isEmpty()){
            equal(call(actual.get(0),"getName"),OTHER,"native unrelated person must be readable");
            equal(call(actual.get(0),"getVisual"),false,"native identity cannot be synthetic OCR");
        }
        report.append("OWNERS ").append(scene).append(" full=").append(required).append(" side=")
            .append(frame.side).append(" readable=").append(actual.size()).append('\n');
    }
    private Band subject(Scene scene){
        for(Band b:screen.bands)if(b.probe(scene))return b;
        throw new AssertionError("subject not drawn");
    }
    private final Rect recognizedName=new Rect(),recognizedBadge=new Rect();
    private void verifyNames(Scene scene,Object reading) throws Exception {
        Rect row=screen.board.boxOnScreen(subject(scene));
        recognizedName.setEmpty();recognizedBadge.setEmpty();
        boolean earlierPerson=false,earlierBadge=false,section=false;
        for(Object line:(List<?>)call(reading,"getLines")){
            Rect box=new Rect((int)call(line,"getLeft"),(int)call(line,"getTop"),
                (int)call(line,"getRight"),(int)call(line,"getBottom"));
            String value=((String)call(line,"getText")).replace(" ","").replaceFirst("^[|｜丨│]","");
            if(box.bottom<=row.top&&value.equals(scene==Scene.GROUP_TRAP?"群聊":"聊天记录"))section=true;
            for(Band b:screen.bands){
                if(b.word.equals(OTHER)){
                    Rect other=screen.board.boxOnScreen(b);
                    if(other.bottom<=row.top&&other.contains(box.centerX(),box.centerY())){
                        if(box.centerY()<other.centerY()&&!value.isEmpty())earlierPerson=true;
                        if(box.centerY()>=other.centerY()&&value.equals("联系人"))earlierBadge=true;
                    }
                }
            }
            if(!row.contains(box.centerX(),box.centerY()))continue;
            if(box.centerY()<row.centerY()&&value.endsWith(searchFor(scene))){
                check(recognizedName.isEmpty(),"ambiguous subject OCR");
                recognizedName.set(box);
            }
            if(box.centerY()>=row.centerY()&&value.equals("联系人")){
                check(recognizedBadge.isEmpty(),"two competing contact badges");
                recognizedBadge.set(box);
            }
        }
        check(!recognizedName.isEmpty(),"missing queried suffix in subject row");
        check(!recognizedBadge.isEmpty()&&recognizedBadge.centerY()>recognizedName.centerY()&&
            recognizedBadge.left<recognizedName.right&&recognizedName.left<recognizedBadge.right,
            "missing aligned personal badge on the same row");
        if(scene==Scene.BAR_SECOND||scene==Scene.PARENT_SECOND||scene==Scene.DARK_NEIGHBOUR)
            check(earlierPerson&&earlierBadge,"earlier personal result must also be observable");
        if(!scene.friend())check(section,"missing real negative section heading");
        report.append("SEEN ").append(scene).append(" row=").append(row.flattenToString())
            .append(" name=").append(recognizedName.flattenToString())
            .append(" badge=").append(recognizedBadge.flattenToString()).append('\n');
    }
    // Validate the semantic choice independently of both the page and picker
    // order. Other visible personal results may remain available to the user.
    private int verifyRows(Scene scene,List<?> rows)throws Exception{
        int sought=-1;
        Set<Band> used=new HashSet<>();
        for(int i=0;i<rows.size();i++){
            Object contact=rows.get(i);
            String name=((String)call(contact,"getName")).replace(" ","");
            int top=(int)call(contact,"getTop");
            Band owner=null;
            for(Band band:screen.bands){
                Rect visible=screen.board.boxOnScreen(band);
                if(top>=visible.top&&top<visible.bottom){owner=band;break;}
            }
            check(owner!=null&&used.add(owner),"repeated or unmatched personal result at "+top);
            if(owner.friend()){
                check(scene.friend()&&sought<0&&name.endsWith(searchFor(scene)),"wrong subject name "+name);
                equal(call(contact,"getVisual"),true,"subject must be obtained optically");
                if(scene.clickable())equal(top,screen.board.boxOnScreen(owner).top,"real parent required");
                sought=i;
            }else{
                check(owner.decoy()&&!name.contains(searchFor(scene)),"wrong group, history or unrelated candidate "+name);
            }
        }
        if(scene.friend())check(sought>=0,"no bound contact for the visible target");
        else equal(rows.size(),0,"fake personal badge was offered");
        return sought;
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
                if(verbose){
                    Object area=call(stamp,"getArea");
                    Rect bounds=screen.board.boxOnScreen(subject(scene));
                    int bottom=(int)call(area,"getBottom");
                    report.append("CROP ").append(scene).append(" top=").append(call(area,"getTop"))
                        .append(" bottom=").append(bottom).append(" subject=").append(bounds.top).append("..")
                        .append(bounds.bottom).append(" rows=").append(((List<?>)call(stamp,"getRows")).size()).append('\n');
                    check(bottom>=bounds.bottom,"crop clipped a painted row below an unrelated native action");
                }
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
        check(!((List<?>)call(reading,"getLines")).isEmpty(),"blank OCR cannot qualify as a negative");
        verifyNames(scene,reading);
        if(scene.friend())ocrPassed++;
        if(scene.clickable())equal(names.size(),1,"only one eligible clickable friend");
        if(!scene.friend())equal(names.size(),0,"no false positives in group or history");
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
            report.append("PROBE ").append(scene).append(" step=").append(step(action))
                .append(" native=").append(contacts(sample.raw.window).size()).append('\n');
            equal(step(action),"OCR","no OCR for unresolved target in stable mixed search");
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
            equal(contacts(sample.apply()),contacts(sample.raw.window),"unaccepted evidence must not bind");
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
            equal(contacts(owner(()->bind.invoke(reader,fresh.raw.window,null))),contacts(fresh.raw.window),"stamp required");
        }
        Object action=null,seen=null;
        String decision="WAIT";
        for(int i=0;i<12 && "WAIT".equals(decision);i++){
            try(Sample observed=new Sample(scene,false)){
                equal(observed.stamp,expected,"stable active tree and image");
                equal(step(observed.next(state)),"PASS","no repeated OCR");
                Object merged=observed.apply();
                verifyRows(scene,contacts(merged));
                Object page=call(merged,"getPage");
                equal(call(page,"getField"),observed.raw.get("Field"),"same editor");
                equal(call(page,"getWindow"),observed.raw.get("Window"),"same window");
                equal(owner(()->call(state,"needsAssessment",page)),false,"no second planner after visual check");
                action=owner(()->call(state,"next",page));
                seen=page;
                decision=job(action);
                // Keep observing a negative until the product settles. A late
                // QUERY or CONTACT must not be counted as a safe first WAIT.
            }
        }
        if(scene.friend()){
            if("REVIEW".equals(decision)){
                equal(call(state,"getRefresh"),null,"no empty review");
                List<?> options=(List<?>)call(state,"getCandidates");
                int pick=verifyRows(scene,options);
                report.append("PICK ").append(scene).append(" index=").append(pick)
                    .append(" options=").append(options.size()).append('\n');
                equal(owner(()->call(state,"select",pick)),true,"choose the actual target");
                try(Sample observed=new Sample(scene,false)){
                    equal(observed.stamp,expected,"fresh confirmation sample");
                    Object page=call(observed.apply(),"getPage");
                    equal(page,seen,"same selected row");
                    action=owner(()->call(state,"next",page));
                    decision=job(action);
                }
            }
            equal(decision,"CONTACT","only enter the selected synthetic contact");
            int index=verifyRows(scene,(List<?>)call(seen,"getContacts"));
            equal(call(action,"getIndex"),index,"command must point to the right contact in original page order");
            report.append("INDEX ").append(scene).append(" ").append(index).append('\n');
            rejectChanged(scene,action,expected);
            dispatch(scene,seen,action,expected);
        }else{
            check("REVIEW".equals(decision) || "STOP".equals(decision),
                "negative case must not perform an action: "+decision);
            verifyRows(scene,(List<?>)call(state,"getCandidates"));
            equal(screen.touches,0,"no negative click");
            equal(screen.opened,null,"no false title");
            report.append("NEGATIVE ").append(scene).append(" no contact or tap\n");
        }
        owner(()->call(reader,"clear"));
        equal(call(reader,"getReadAttempted"),false,"cleared flags");
        equal(call(reader,"getFoundText"),false,"cleared text");
        equal(call(state,"getSent"),false,"no message submission");
        equal(blockedModelCalls.get(),0,"no planner request");
        equal(screen.queries,1,"one synthetic search");
        equal(screen.unsafe,0,"no wrong click or second input");
        equal(screen.touches,scene.friend()?1:0,"exact click count");
        resultPassed++;
    }
    private void rejectChanged(Scene scene,Object action,Object expected)throws Exception{
        change(screen::swapCanvasNames);
        try(Sample repaint=new Sample(scene,false)){
            equal(call(repaint.stamp,"getPage"),call(expected,"getPage"),"unchanged accessibility page");
            equal(call(repaint.stamp,"getRows"),call(expected,"getRows"),"same action nodes");
            check(!call(repaint.stamp,"getFingerprint").equals(call(expected,"getFingerprint")),"changed pixels");
            Object rejected=repaint.apply();
            equal(contacts(rejected),contacts(repaint.raw.window),"old evidence must not bind to a different name");
            equal(call(rejected,"contactArea",action),null,"old OCR coordinates after repaint");
        }
        change(screen::swapCanvasNames);
        int from=(int)call(call(expected,"getPage"),"getWindow");
        change(screen::swapWindow);
        try(Sample moved=new Sample(scene,false)){
            int to=(int)moved.raw.get("Window");
            check(from!=to,"a different Android window is required");
            Object rejected=moved.apply();
            equal(contacts(rejected),contacts(moved.raw.window),"old evidence must not cross windows");
            equal(call(rejected,"contactArea",action),null,"old OCR coordinates on new window");
            equal(contacts(owner(()->bind.invoke(reader,moved.raw.window,expected))),contacts(moved.raw.window),"old stamp cannot override window check");
            report.append("REJECTED ").append(scene).append(" repaint and windows ")
                .append(from).append(" -> ").append(to).append('\n');
        }finally{change(screen::restoreWindow);}
        equal(screen.touches,0,"no stale action");
    }
    private Object recheck(Scene scene,Object seen,Object expected)throws Exception{
        try(Sample latest=new Sample(scene,false)){
            equal(latest.stamp,expected,"original page, pixels and nodes must be current");
            Object live=latest.apply();
            equal(call(live,"getPage"),seen,"bound page changed before dispatch");
            verifyRows(scene,contacts(live));
            return live;
        }
    }
    // Ask the verified release to check this actual window and area. Only
    // our synthetic Activity receives the subsequent in-process touch.
    private void checkHit(Scene scene,Object page,Object pair)throws Exception{
        check(own(),"synthetic app must still own focus");
        int id=(int)call(page,"getWindow");
        ui.clearCache();
        List<AccessibilityWindowInfo> windows=ui.getWindows();
        AccessibilityWindowInfo owner=null;
        for(AccessibilityWindowInfo candidate:windows){
            if(candidate.getType()!=AccessibilityWindowInfo.TYPE_APPLICATION || candidate.getId()!=id)continue;
            AccessibilityNodeInfo root=candidate.getRoot();
            check(owner==null && root!=null && root.getWindowId()==id &&
                SELF.equals(String.valueOf(root.getPackageName())),"invalid synthetic window owner");
            owner=candidate;
        }
        check(owner!=null,"missing synthetic application window "+id+" in "+windows.size()+" windows");
        Object hit=agent("ContactHit").getField("INSTANCE").get(null);
        equal(call(hit,"accepts",owner,windows,APP,page,pair),false,"different application must be rejected");
        equal(call(hit,"accepts",owner,windows,SELF,page,pair),true,"own verified contact area must be accepted");
        equal(screen.touches,0,"window checks must never dispatch a touch");
        report.append("CONTACT_HIT ").append(scene).append(" window=").append(id)
            .append(" own=true other=false\n");
    }
    private void dispatch(Scene scene,Object seen,Object command,Object expected)throws Exception{
        equal(job(command),"CONTACT","only open the synthetic row");
        Band wanted=friend();
        if(scene.clickable()){
            Throwable[] failure={null};
            int[] reads={0};
            Object current=Proxy.newProxyInstance(release,new Class<?>[]{enact.getParameterTypes()[3]},(p,m,x)->{
                try{
                    Object live=recheck(scene,seen,expected);
                    equal(call(live,"contactArea",command),null,"an accessible parent must use its original node");
                    reads[0]++;
                    return live;
                }catch(Throwable bad){failure[0]=bad;return null;}
            });
            Object result=enact.invoke(delivery,seen,command,dispatchGuard,current);
            if(failure[0]!=null)throw new IllegalStateException("recheck failed",failure[0]);
            equal(reads[0],1,"one recheck before enact");
            equal(result,true,"parent node click");
        }else{
            Object live=recheck(scene,seen,expected);
            Object area=call(live,"contactArea",command);
            check(area!=null,"missing OCR-only area");
            Object tag=call(area,"getBadge");
            equal(((String)call(tag,"getText")).replace(" ","").replaceFirst("^[|｜丨│]",""),"联系人","actual contact tag");
            equal(call(tag,"getTop"),recognizedBadge.top,"different label used as type");
            equal(call(tag,"getBottom"),recognizedBadge.bottom,"type not grounded in current row");
            checkHit(scene,call(live,"getPage"),area);
            int x=(int)call(area,"getX"),y=(int)call(area,"getY");
            check(recognizedName.contains(x,y),"must hit this name's OCR box: "+x+","+y);
            check(screen.board.boxOnScreen(wanted).contains(x,y),"point must hit the correct person");
            report.append("POINT ").append(scene).append(" ").append(x).append(",").append(y).append('\n');
            runOnMainSync(()->{
                check(own() && screen.getWindow()==screen.activeWindow(),"touch scoped to own Activity");
                int[] origin=new int[2];
                screen.getWindow().getDecorView().getLocationOnScreen(origin);
                long t=SystemClock.uptimeMillis();
                for(int type:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                    MotionEvent event=MotionEvent.obtain(t,SystemClock.uptimeMillis(),type,x-origin[0],y-origin[1],0);
                    try{check(screen.dispatchTouchEvent(event),"local Activity did not receive touch");}
                    finally{event.recycle();}
                }
            });
        }
        settle();
        equal(screen.touches,1,"exactly one actual row callback");
        equal(screen.opened,wanted,"opened the correct synthetic friend");
        equal(screen.unsafe,0,"no unrelated row callback");
        check(screen.title!=null && screen.title.isShown() && screen.input.getParent()==null,"title-only screen");
        equal(screen.title.getText().toString(),wanted.word,"full original title including subscript");
        ui.clearCache();
        AccessibilityNodeInfo root=ui.getRootInActiveWindow();
        check(root!=null && SELF.equals(String.valueOf(root.getPackageName())),"synthetic window still focused");
        equal(inspectTitle(root,wanted.word),1,"one heading on the actual destination page");
        report.append("OPENED ").append(scene).append(scene.clickable()?" parent ":" pixels ")
            .append(wanted.word).append(" title-only\n");
    }
    private int inspectTitle(AccessibilityNodeInfo node,String wanted){
        if(node==null)return 0;
        check(SELF.equals(String.valueOf(node.getPackageName())) && !node.isEditable() && !node.isClickable(),
            "title-only screen must not expose editing or actions");
        int count=node.isVisibleToUser() && node.isHeading() && wanted.equals(String.valueOf(node.getText()))?1:0;
        for(int i=0;i<node.getChildCount();i++)count+=inspectTitle(node.getChild(i),wanted);
        return count;
    }
}
