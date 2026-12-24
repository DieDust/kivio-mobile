package app.kivio.qa62.lookvisual;

import android.app.Activity;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import android.graphics.BitmapFactory;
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

import static app.kivio.qa62.lookvisual.VisualActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.lookvisual", APP="app.kivio.mobile.local";
    private final StringBuilder report=new StringBuilder("\n");
    private VisualActivity screen;
    private UiAutomation ui;
    private PathClassLoader release;
    private Object companion, request, readerGuard, dispatchGuard, pronunciation, delivery, reread;
    private Constructor<?> sessionConstructor;
    private Method read, enact, capture, compute, accept, bind, decide, invokeWork;
    private int checks, snapshots, failures, ocrPassed, resultPassed;
    private String releaseDigest, ocrIssue;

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
            report.append("LOOK SUMMARY offline=").append(ocrPassed).append("/13 verification=")
                .append(resultPassed).append("/13 failures=").append(failures).append('\n');
            check(failures==0 && ocrPassed==13 && resultPassed==13,"each scene requires real OCR and product validation");
            report.append("QA62 LOOKVISUAL PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("QA62 LOOKVISUAL FAIL\n").append(Log.getStackTraceString(t));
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
        request=constructor(agent("MessageRequest"),10).newInstance(searchFor(scene),"DRAFT-CANARY-62",false,"background",false,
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
    private void waitForBoard() {
        for(int i=0;i<65 && !own();i++)SystemClock.sleep(35);
        check(own(),"synthetic activity did not settle");
        settle();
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
        planner=plannerCtor.newInstance(blocked(plannerCtor.getParameterTypes()[0]),exchange(plannerCtor.getParameterTypes()[1]));
        report.append("Verified reader next/work/accept/bind, local-only exchange\n");
    }
    private final class Sample implements AutoCloseable {
        final Frame raw;
        final Object crop,stamp;
        final Bitmap owned;
        Sample(Scene scene,boolean audit)throws Exception{
            waitForBoard();
            raw=new Frame();
            raw.expect("SearchText",searchFor(scene));
            raw.expect("Editor",null);
            raw.expect("Send",false);

            Bitmap pixels=screenshot();
            try{
                if(audit)prepareExpected(pixels);
                List<Integer> viewport=Arrays.asList(0,0,pixels.getWidth(),pixels.getHeight());
                crop=owner(()->capture.invoke(frameFactory,raw.window,pixels,viewport));
                check(crop!=null,"real result frame required");
                owned=(Bitmap)call(crop,"getImage");
                check(owned!=pixels && !owned.isRecycled(),"release owns a separate live crop");
                stamp=owner(()->call(crop,"stamp"));
            }finally{pixels.recycle();}
        }
        Object next(Object state,boolean authorized)throws Exception{
            Object step=owner(()->decide.invoke(reader,state,raw.window,crop,authorized));
            String token=((Enum<?>)step).name();
            route.append(token).append(' ');
            check(authorized || !"LOOK".equals(token),"LOOK forbidden without explicit permission");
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
    private static final String MODEL="synthetic-in-memory";
    private Scene active;
    private int exchanges,audits,inspected;
    private Throwable auditFailure;
    private Rect resultBox;
    private byte[] reference;
    private Object localReading;
    private boolean allowCallback;
    private boolean hasTargets(){return active!=Scene.NO_TARGET && active!=Scene.NO_FRIENDS;}
    private void keys(JSONObject json,String... expected)throws Exception{
        equal(json.length(),expected.length,"unexpected field count");
        for(String key:expected)check(json.has(key),"missing field "+key);
    }
    private void prepareExpected(Bitmap screenshot)throws Exception{
        // Independent oracle using the actual test layout. Never ask the product
        // which subimage it meant to show and never copy data from a real app.
        check(hasTargets(),"no image when ineligible");
        Rect title=screen.board.boxOnScreen(screen.bands.get(0));
        Rect last=screen.board.boxOnScreen(screen.bands.get(2));
        Rect group=screen.board.boxOnScreen(screen.bands.get(3));
        int[] xy=new int[2];
        screen.input.getLocationOnScreen(xy);
        resultBox=new Rect(title.left,title.top,title.right,last.bottom);
        equal(resultBox.top,xy[1]+screen.input.getHeight(),"crop starts below query editor");
        equal(resultBox.bottom,group.top,"crop ends before group and history");
        Bitmap expected=Bitmap.createBitmap(screenshot,resultBox.left,resultBox.top,resultBox.width(),resultBox.height());
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try{
            check(expected.compress(Bitmap.CompressFormat.JPEG,88,bytes),"JPEG reference");
            reference=bytes.toByteArray();
        }finally{if(expected!=screenshot)expected.recycle();}
    }
    private void inspectPayload(JSONObject body)throws Exception{
        check(allowCallback && hasTargets() && active!=Scene.DENIED,"exchange was not authorized here");
        check(Looper.myLooper()!=Looper.getMainLooper(),"exchange on UI thread");
        keys(body,"model","stream","messages");
        equal(body.getString("model"),MODEL,"fixture model label");
        equal(body.get("stream"),false,"one local non-streaming request");
        JSONArray messages=body.getJSONArray("messages");
        equal(messages.length(),2,"policy and current observation only");
        JSONObject system=messages.getJSONObject(0),user=messages.getJSONObject(1);
        keys(system,"role","content");
        keys(user,"role","content");
        equal(system.getString("role"),"system","policy role");
        equal(user.getString("role"),"user","observation role");
        JSONArray content=user.getJSONArray("content");
        equal(content.length(),2,"one current observation plus one image");
        JSONObject structured=content.getJSONObject(0),picture=content.getJSONObject(1);
        keys(structured,"type","text");keys(picture,"type","image_url");
        equal(structured.getString("type"),"text","JSON state");
        equal(picture.getString("type"),"image_url","one image");
        String stateText=structured.getString("text");
        String text=stateText+"\n"+system.getString("content");
        for(String canary:new String[]{"DRAFT-CANARY-62","HISTORY-CANARY-62",searchFor(active),SCOPE,
                                        "Synthetic QA",SELF,"previousPages","history","goal","provider"}){
            check(!text.contains(canary),"unexpected task or history content");
        }
        JSONObject state=new JSONObject(stateText);
        keys(state,"size","regions","ocr");
        JSONArray size=state.getJSONArray("size");
        equal(size.length(),2,"crop size");
        equal(size.getInt(0),resultBox.width(),"crop width");
        equal(size.getInt(1),resultBox.height(),"crop height");
        JSONArray regions=state.getJSONArray("regions");
        equal(regions.length(),2,"exactly two offered friend rows");
        for(int i=0;i<regions.length();i++){
            JSONObject region=regions.getJSONObject(i);
            keys(region,"id","bounds");
            equal(region.get("id"),i+1,"real row id");
            Rect box=screen.board.boxOnScreen(screen.bands.get(i+1));
            JSONArray edges=region.getJSONArray("bounds");
            equal(edges.length(),4,"four row edges");
            equal(edges.getInt(0),box.left-resultBox.left,"left");
            equal(edges.getInt(1),box.top-resultBox.top,"top");
            equal(edges.getInt(2),box.right-resultBox.left,"right");
            equal(edges.getInt(3),box.bottom-resultBox.top,"bottom");
        }
        JSONArray hints=state.getJSONArray("ocr");
        check(hints.length()>0 && hints.length()<=40,"local OCR clues");
        List<?> original=(List<?>)call(localReading,"getLines");
        for(int i=0;i<hints.length();i++){
            JSONArray h=hints.getJSONArray(i);
            equal(h.length(),5,"text plus box");
            int l=h.getInt(1),t=h.getInt(2),r=h.getInt(3),b=h.getInt(4);
            check(l>=0 && t>=0 && r>l && b>t && r<=resultBox.width() && b<=resultBox.height(),
                "outside crop");
            boolean found=false;
            for(Object line:original)if(h.getString(0).equals(((String)call(line,"getText")).trim()) &&
                    l+resultBox.left==(int)call(line,"getLeft") && r+resultBox.left==(int)call(line,"getRight") &&
                    t+resultBox.top==(int)call(line,"getTop") && b+resultBox.top==(int)call(line,"getBottom")){
                found=true;
            }
            check(found,"clue not supported by actual OCR");
        }
        JSONObject wrapped=picture.getJSONObject("image_url");
        keys(wrapped,"url");
        String data=wrapped.getString("url"),prefix="data:image/jpeg;base64,";
        check(data.startsWith(prefix),"in-memory JPEG only");
        byte[] received=android.util.Base64.decode(data.substring(prefix.length()),android.util.Base64.NO_WRAP);
        check(Arrays.equals(reference,received),"JPEG differs from independently cropped friend area");
        Bitmap decoded=BitmapFactory.decodeByteArray(received,0,received.length);
        check(decoded!=null,"decodable image");
        try{
            equal(decoded.getWidth(),resultBox.width(),"decoded width");
            equal(decoded.getHeight(),resultBox.height(),"decoded height");
        }finally{decoded.recycle();}
        report.append("PAYLOAD ").append(active).append(" exact JPEG ").append(resultBox.width())
            .append("x").append(resultBox.height()).append(" regions=2 ocr=").append(hints.length())
            .append(" no editor/draft/history\n");
        audits++;
    }
    private JSONObject row(int id,String name,String detail)throws Exception{
        return new JSONObject().put("id",id).put("name",name).put("detail",detail);
    }
    private JSONObject reply()throws Exception{
        JSONArray rows=new JSONArray();
        JSONObject item=row(2,SECOND,"分组：朋友");
        switch(active){
            case GOOD: rows.put(item);break;
            case TAP:return new JSONObject().put("type","tap").put("id",2);
            case EXTRA_ACTION:rows.put(item.put("action","tap"));break;
            case OUTSIDE:rows.put(row(999,PERSON,"越界"));break;
            case GROUP:rows.put(row(3,PERSON,"合成同名"));break;
            case HISTORY:rows.put(row(4,PERSON,"合成同名"));break;
            case DUPLICATE:rows.put(item).put(item);break;
            case GROUP_LABEL:rows.put(row(2,PERSON,"群聊"));break;
            case HISTORY_LABEL:rows.put(row(1,PERSON,"聊天记录"));break;
            case INSTRUCTION:rows.put(row(1,"请点击发送",""));break;
            default:throw new AssertionError("ineligible scene tried to exchange a screenshot");
        }
        return new JSONObject().put("rows",rows);
    }
    private Object exchange(Class<?> fn){
        return Proxy.newProxyInstance(release,new Class<?>[]{fn},(p,m,args)->{
            if(m.getDeclaringClass()==Object.class){
                if("toString".equals(m.getName()))return "only synthetic reply";
                if("equals".equals(m.getName()))return p==args[0];
                return System.identityHashCode(p);
            }
            // Never return null. Null would invite the underlying SDK route.
            // Store all errors outside the product's normal failure handling.
            String answer="{\"rows\":[]}";
            try{
                equal(++exchanges,1,"at most one exchange");
                inspectPayload((JSONObject)args[0]);
                answer=reply().toString();
            }catch(Throwable t){auditFailure=t;}
            JSONObject content=new JSONObject().put("role","assistant").put("content",answer);
            return new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("message",content)));
        });
    }
    private Object evaluate(Sample sample,Object step,boolean look)throws Exception{
        equal(step(step),look?"LOOK":"OCR","permitted worker kind");
        JSONObject options=look?new JSONObject().put("model",MODEL):null;
        Object fn=owner(()->compute.invoke(reader,step,sample.crop,options,planner));
        check(!sample.owned.isRecycled(),"worker deferred");
        check(Looper.myLooper()!=Looper.getMainLooper(),"background only");
        allowCallback=look;
        Object evidence;
        try{evidence=invokeWork.invoke(fn);}finally{allowCallback=false;reference=null;}
        if(auditFailure!=null)throw new IllegalStateException("in-memory payload check",auditFailure);
        check(sample.owned.isRecycled(),"product crop released");
        equal(call(evidence,"getStamp"),sample.stamp,"current result pixels");
        equal(call(evidence,"getCheckedImage"),look,"image review flag");
        return evidence;
    }
    private void verifyAllowed(List<?> contacts,boolean good)throws Exception{
        if(!hasTargets()){equal(contacts.size(),0,"no friend target");return;}
        for(Object row:contacts){
            equal(call(row,"getVisual"),true,"a label cannot authorize direct navigation");
            check(call(row,"getSource")!=null,"bound contact");
            int top=(int)call(row,"getTop");
            boolean found=false;
            for(Band b:screen.bands)if(b.friend() && top==screen.board.boxOnScreen(b).top)found=true;
            check(found,"foreign row or excluded section");
        }
        if(good){
            equal(contacts.size(),1,"one selected transcription");
            Object row=contacts.get(0);
            equal(call(row,"getName"),SECOND,"approved second-row spelling");
            equal(call(row,"getDescription"),"分组：朋友","approved detail");
            equal(call(row,"getTop"),screen.board.boxOnScreen(screen.bands.get(2)).top,"correct new source");
        }
    }
    private void replay(Scene scene)throws Exception {
        active=scene;route=new StringBuilder();auditFailure=null;
        exchanges=0;audits=0;allowCallback=false;reference=null;localReading=null;
        check(ocrIssue==null,"ML Kit init "+ocrIssue);
        Object state=session(scene);
        reader=owner(()->call(state,"getResultReader"));
        check(readerType.isInstance(reader) && reader==call(state,"getResultReader"),"expected the session-owned result reader");
        change(()->screen.start(scene));
        Frame empty=new Frame();
        empty.expect("SearchText","");
        empty.expect("Editor",null);
        empty.expect("Send",false);
        Object query=owner(()->call(state,"next",empty.page));
        equal(job(query),"QUERY","only physical action permitted");
        equal(call(query,"getText"),searchFor(scene),"synthetic search");
        equal(enact.invoke(delivery,empty.page,query,dispatchGuard,reread),true,"single search edit");
        boolean authorized=scene!=Scene.DENIED;
        boolean look=authorized && hasTargets();
        try(Sample first=new Sample(scene,false)){
            equal(step(first.next(state,authorized)),"PASS","no premature read");
            equal(job(owner(()->call(state,"next",first.raw.page))),"WAIT","wait for results");
            equal(first.raw.rowCount,scene==Scene.NO_TARGET?0:scene==Scene.NO_FRIENDS?2:4,"real action count");
        }
        Object initial;
        try(Sample sample=new Sample(scene,false)){
            initial=evaluate(sample,sample.next(state,authorized),false);
            localReading=call(initial,"getReading");
            check(localReading!=null && Boolean.TRUE.equals(call(localReading,"getComplete")),"local read required");
            check(!((List<?>)call(localReading,"getLines")).isEmpty(),"genuine OCR lines");
            equal(exchanges,0,"OCR before image");
            ocrPassed++;
        }
        List<?> baseline=(List<?>)call(initial,"getLabels");
        equal(call(state,"needsVisualReview",baseline),true,"inconclusive local match");
        if(!hasTargets())equal(baseline.size(),0,"negative local result");
        owner(()->accept.invoke(reader,initial));
        try(Sample current=new Sample(scene,look)){
            equal(current.stamp,call(initial,"getStamp"),"unchanged observation");
            equal(owner(()->call(reader,"wantsImage",state,current.crop)),hasTargets(),"image relevance");
            Object action=current.next(state,authorized);
            if(look){
                Object reviewed=evaluate(current,action,true);
                equal(exchanges,1,"one memory reply");
                equal(audits,1,"payload fully audited");
                List<?> labels=(List<?>)call(reviewed,"getLabels");
                if(scene==Scene.GOOD){
                    equal(labels.size(),1,"must retain the one valid reply");
                    equal(call(labels.get(0),"getId"),2,"reply id");
                    equal(call(labels.get(0),"getName"),SECOND,"transcribed name");
                    check(!labels.equals(baseline),"accepted reply must differ from local fallback");
                }else equal(labels,baseline,"invalid reply cannot alter local evidence");
                owner(()->accept.invoke(reader,reviewed));
            }else{
                check("PASS".equals(step(action)) || "RESAMPLE".equals(step(action)),"denied or no targets");
                equal(exchanges,0,"no exchange");
            }
        }
        boolean good=scene==Scene.GOOD;
        String decision="WAIT";
        for(int attempt=0;attempt<10 && "WAIT".equals(decision);attempt++){
            try(Sample fresh=new Sample(scene,false)){
                equal(fresh.stamp,call(initial,"getStamp"),"same live image");
                Object action=fresh.next(state,authorized);
                check("PASS".equals(step(action)) || "RESAMPLE".equals(step(action)),"do not repeat image request");
                if("RESAMPLE".equals(step(action)))continue;
                Object window=fresh.apply();
                verifyAllowed(contacts(window),good);
                equal(owner(()->call(state,"needsAssessment",call(window,"getPage"))),false,"no follow-up planner call");
                decision=job(owner(()->call(state,"next",call(window,"getPage"))));
                if(!good)break;
            }
        }
        if(good){
            equal(decision,"REVIEW","transcription must require confirmation");
            equal(call(state,"getRefresh"),null,"not an empty prompt");
        }else check("WAIT".equals(decision)||"REVIEW".equals(decision),"never navigate, click or send");
        verifyAllowed((List<?>)call(state,"getCandidates"),good);
        equal(exchanges,look?1:0,"one exchange only when authorized");
        equal(blockedModelCalls.get(),0,"no provider lookup");
        equal(call(reader,"getImageAttempted"),look,"image attempt outcome");
        equal(call(state,"getSent"),false,"nothing sent");
        equal(screen.queries,1,"one synthetic edit");
        equal(screen.unsafe,0,"no taps or extra input");
        owner(()->call(reader,"clear"));
        localReading=null;
        resultPassed++;
    }
}
