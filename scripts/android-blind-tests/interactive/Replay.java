package app.kivio.qa67.blindwindows;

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
import java.io.ByteArrayOutputStream;
import android.graphics.BitmapFactory;
import org.json.JSONObject;
import org.json.JSONArray;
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

import static app.kivio.qa67.blindwindows.VisualActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa67.blindwindows", APP="app.kivio.mobile.local";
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
    private String active,run,permitted;
    private Scene scene;
    private boolean exporting;
    private Bundle arguments;
    private File root;
    private JSONObject first,extra,expectedHashes;
    private final Set<String> imageIDs=new HashSet<>();
    private final java.security.MessageDigest digest=newDigest();
    private static java.security.MessageDigest newDigest(){
        try{return java.security.MessageDigest.getInstance("SHA-256");}
        catch(Exception e){throw new AssertionError(e);}
    }
    private static byte[] utf8(String s){return s.getBytes(java.nio.charset.StandardCharsets.UTF_8);}
    private static String hex(byte[] bytes){
        StringBuilder s=new StringBuilder();
        for(byte b:bytes)s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        return s.toString();
    }
    private void configure()throws Exception{
        check(getTargetContext().checkSelfPermission("android.permission.INTERNET")==
            android.content.pm.PackageManager.PERMISSION_DENIED,"network forbidden");
        run=arguments.getString("run","");
        String mode=arguments.getString("mode","");
        check(run.matches("[0-9a-f]{24}")&&("export".equals(mode)||"replay".equals(mode)),"bad mode or run");
        exporting="export".equals(mode);
        if(exporting){
            File dir=getTargetContext().getExternalFilesDir(null);
            check(dir!=null&&dir.getAbsolutePath().endsWith("/Android/data/"+SELF+"/files"),"fixture-only export");
            root=new File(dir,run);
            check(root.mkdir(),"must use a new export ID");
        }else{
            String encoded=arguments.getString("answers","");
            check(encoded.length()<=18000&&encoded.matches("[a-zA-Z0-9_-]+"),"invalid answer envelope");
            byte[] raw=android.util.Base64.decode(encoded,android.util.Base64.NO_WRAP|
                android.util.Base64.URL_SAFE|android.util.Base64.NO_PADDING);
            JSONObject batch=new JSONObject(new String(raw,java.nio.charset.StandardCharsets.UTF_8));
            keys(batch,"first","extra","expected");
            first=batch.getJSONObject("first");
            extra=batch.getJSONObject("extra");
            expectedHashes=batch.getJSONObject("expected");
            equal(first.length(),3,"expected responses");
            equal(expectedHashes.length(),3,"expected frame records");
        }
    }
    private void write(String folder,String name,byte[] bytes)throws Exception{
        check(exporting,"export only");
        File directory=new File(root,folder);
        check(directory.isDirectory()||directory.mkdirs(),"cannot make output");
        File file=new File(directory,name);
        check(file.createNewFile(),"refusing to overwrite");
        try(java.io.FileOutputStream stream=new java.io.FileOutputStream(file)){stream.write(bytes);}
    }
    private void checkFrame(Object stamp)throws Exception{
        List<?> fingerprint=(List<?>)call(stamp,"getFingerprint");
        equal(fingerprint.size(),32,"32-byte pixel fingerprint required");
        byte[] data=new byte[32];
        for(int i=0;i<32;i++)data[i]=((Number)fingerprint.get(i)).byteValue();
        String value=hex(data);
        if(exporting){
            digest.update(utf8(active));digest.update(data);
            write("wire",active+"-frame.json",utf8(new JSONObject().put("sha256",value)
                .put("width",resultBox.width()).put("height",resultBox.height()).toString()));
        }else{
            equal(value,expectedHashes.getJSONObject(active).getString("frame"),"pixels differ from export");
        }
        report.append("FRAME ").append(active).append(" ").append(value).append('\n');
    }
    private static final String MODEL="local";
    private static final String CANARY="QA67-MUST-NOT-APPEAR";
    private int textRequests,imageRequests;
    private Throwable auditFailure;
    private Rect resultBox,recognizedName;
    private int groupTop,groupRowTop;
    private byte[] reference;
    private Object localReading;
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        arguments=args;
        releaseDigest=args==null?null:args.getString("releaseSha256");

        start();
    }
    @Override public void onStart() {
        Bundle result=new Bundle();
        boolean passed=false;
        try {
            check("ranchu".equals(Build.HARDWARE) && Build.VERSION.SDK_INT>=34 &&
                Build.SUPPORTED_ABIS.length>0 && "x86_64".equals(Build.SUPPORTED_ABIS[0]),"QA emulator only");
            check(SELF.equals(getContext().getPackageName()),"self instrumentation only");
            check(SELF.equals(getTargetContext().getPackageName()),"fixture can only target itself");
            check(releaseDigest!=null,"releaseSha256 is required");
            configure();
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
            List<Scene> order=new ArrayList<>(Arrays.asList(Scene.values()));
            Collections.shuffle(order,new java.util.Random(Long.parseLong(run.substring(0,15),16)));
            for(int index=0;index<order.size();index++){
                scene=order.get(index);
                active=hex(newDigest().digest(utf8(run+"."+index))).substring(0,12);
                long begin=SystemClock.uptimeMillis();
                try{
                    replay(scene);
                    report.append("OK ").append(active);
                }catch(Throwable t){
                    failures++;
                    report.append("FAIL ").append(active).append(" ").append(cause(t));
                    if(!(t instanceof AssertionError))report.append('\n').append(Log.getStackTraceString(t));
                }
                report.append(" (").append(SystemClock.uptimeMillis()-begin).append("ms) query=")
                    .append(screen.queries).append(" unsafe=").append(screen.unsafe)
                    .append(" touches=").append(screen.touches).append(" sequence=").append(route).append('\n');
            }
            report.append("INTERACTIVE SUMMARY reads=").append(ocrPassed).append("/3 verified=")
                .append(resultPassed).append("/3 failures=").append(failures).append('\n');
            check(failures==0&&ocrPassed==3&&resultPassed==3,"each trial requires release OCR and matched pixels");
            if(exporting){
                report.append("REQUESTS ").append(hex(digest.digest())).append('\n');
                report.append("EXPORTED ").append(run).append(" cards=3\n");
            }else{
                equal(extra.length(),imageIDs.size(),"unused image answer");
                report.append("REPLAYED ").append(run).append(" correct=3/3\n");
            }
            report.append("INTERACTIVE PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("INTERACTIVE FAIL\n").append(Log.getStackTraceString(t));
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
        request=constructor(agent("MessageRequest"),10).newInstance(searchFor(scene),CANARY,false,"background",false,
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
        int rowCount,exposedNames,headers,headings,avatars;
        final Set<Integer> tops=new HashSet<>();
        void countRows(AccessibilityNodeInfo n) {
            if(n==null || !SELF.equals(String.valueOf(n.getPackageName())))return;
            if(!n.isEditable()){
                String words=String.valueOf(n.getText())+" "+String.valueOf(n.getContentDescription());
                if(words.contains(searchFor(screen.current)))exposedNames++;
                if(words.contains("最常使用")){headers++;if(n.isHeading())headings++;}
                if(words.contains("头像"))avatars++;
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
        report.append("RAW ").append(active).append(" targets=").append(frame.rowCount)
            .append(" namesInTree=").append(frame.exposedNames).append(" headers=").append(frame.headers)
            .append(" headings=").append(frame.headings).append(" avatars=").append(frame.avatars)
            .append(" contacts=").append(((List<?>)frame.get("Contacts")).size())
            .append(" unreadable=").append(frame.get("UnreadableContacts")).append('\n');
        equal(frame.exposedNames,0,"a drawn name leaked into the accessibility tree");
        equal(frame.rowCount,1,"only the frequent heading may have its own action");
        equal(frame.avatars,0,"no clickable avatar nodes");
        equal(frame.headers,1,"mixed heading");
        equal(frame.headings,1,"native heading semantics");
        equal(((List<?>)frame.get("Contacts")).size(),0,"no pre-filled contacts");
        check(!frame.tops.contains(screen.board.boxOnScreen(friend()).top),"no action owner on target");
    }
    private int verifyRows(Scene scene,List<?> rows)throws Exception{
        int id=-1;
        Rect target=screen.board.boxOnScreen(friend());
        for(int i=0;i<rows.size();i++){
            Object row=rows.get(i);
            int y=(int)call(row,"getTop");
            check(y<groupTop,"group or history offered as a person");
            if(!((boolean)call(reader,"proposed",row)))continue;
            equal(id,-1,"only one model-proposed row");
            equal(call(row,"getVisual"),true,"must be an optical result");
            String name=(String)call(row,"getName");
            equal(name,friend().word,"actual model-selected nickname");
            check(target.top<=y&&y<target.bottom,"proposal for another row");
            id=i;
        }
        check(id>=0,"no independently accepted proposal from the supplied reply");
        return id;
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
        decide=readerType.getMethod("plan",state,window,resultFrame,boolean.class,boolean.class);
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
        report.append("Verified reader plan/work/accept/bind, memory-only exchange\n");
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

                List<Integer> viewport=Arrays.asList(0,0,pixels.getWidth(),pixels.getHeight());
                crop=owner(()->capture.invoke(frameFactory,raw.window,pixels,viewport));
                check(crop!=null,"real result frame required");
                owned=(Bitmap)call(crop,"getImage");
                check(owned!=pixels && !owned.isRecycled(),"release owns a separate live crop");
                stamp=owner(()->call(crop,"stamp"));
                if(verbose)prepareExpected(pixels,owned);
            }finally{pixels.recycle();}
        }
        Object next(Object state)throws Exception{
            Object step=owner(()->decide.invoke(reader,state,raw.window,crop,true,true));
            String token=((Enum<?>)step).name();
            route.append(token).append(' ');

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
    private void keys(JSONObject json,String... expected)throws Exception{
        equal(json.length(),expected.length,"unexpected field count: "+json.names());
        for(String key:expected)check(json.has(key),"missing field "+key);
    }
    private void prepareExpected(Bitmap pixels,Bitmap actual)throws Exception{
        int[] xy=new int[2];screen.input.getLocationOnScreen(xy);
        int y=xy[1]+screen.input.getHeight();
        equal(actual.getWidth(),pixels.getWidth(),"full-width result crop");
        resultBox=new Rect(0,y,pixels.getWidth(),y+actual.getHeight());
        check(resultBox.bottom<=pixels.getHeight() && resultBox.contains(screen.board.boxOnScreen(friend())),
            "bounded results below the search box");
        // Independently encode our own PixelCopy image. The product must not
        // include the search editor, another app or an earlier screenshot.
        Bitmap expected=Bitmap.createBitmap(pixels,0,y,resultBox.width(),resultBox.height());
        try{
            check(expected.sameAs(actual),"wrong observation pixels");
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            check(expected.compress(Bitmap.CompressFormat.JPEG,88,bytes),"JPEG reference");
            reference=bytes.toByteArray();
        }finally{if(expected!=pixels)expected.recycle();}
        recognizedName=screen.board.textOnScreen(friend(),false);
        check(resultBox.contains(recognizedName),"visible name in results");
        groupTop=groupRowTop=resultBox.bottom;
        for(int i=0;i<screen.bands.size();i++){
            Band heading=screen.bands.get(i);
            if(heading.heading && heading.word.equals("群聊")){
                groupTop=Math.min(resultBox.bottom,screen.board.boxOnScreen(heading).top);
                groupRowTop=Math.min(resultBox.bottom,screen.board.boxOnScreen(screen.bands.get(i+1)).top);
                break;
            }
        }
        check(recognizedName.bottom<groupTop,"target must precede groups");
    }
    private void inspectHints(JSONArray hints)throws Exception{
        check(hints.length()>0 && hints.length()<=64,"expected bounded OCR evidence");
        List<?> original=(List<?>)call(localReading,"getLines");
        for(int i=0;i<hints.length();i++){
            JSONArray h=hints.getJSONArray(i);
            equal(h.length(),5,"OCR string plus box");
            int l=h.getInt(1),t=h.getInt(2),r=h.getInt(3),b=h.getInt(4);
            check(l>=0 && t>=0 && r>l && b>t && r<=resultBox.width() && b<=resultBox.height(),"outside crop");
            check(b+resultBox.top<=groupRowTop,"group or history content exposed through OCR");
            boolean found=false;
            for(Object line:original)if(h.getString(0).equals(((String)call(line,"getText")).trim()) &&
                    l+resultBox.left==(int)call(line,"getLeft") && r+resultBox.left==(int)call(line,"getRight") &&
                    t+resultBox.top==(int)call(line,"getTop") && b+resultBox.top==(int)call(line,"getBottom")){
                found=true;
            }
            check(found,"line not supported by actual local OCR");
        }
    }
    private void inspectImage(JSONObject picture)throws Exception{
        keys(picture,"type","image_url");
        equal(picture.getString("type"),"image_url","one image");
        JSONObject wrapped=picture.getJSONObject("image_url");
        keys(wrapped,"url");
        String data=wrapped.getString("url"),prefix="data:image/jpeg;base64,";
        check(data.startsWith(prefix),"in-memory JPEG only");
        byte[] received=android.util.Base64.decode(data.substring(prefix.length()),android.util.Base64.NO_WRAP);
        Bitmap original=BitmapFactory.decodeByteArray(reference,0,reference.length);
        Bitmap decoded=BitmapFactory.decodeByteArray(received,0,received.length);
        check(decoded!=null,"decodable JPEG");
        try{
            equal(decoded.getWidth(),resultBox.width(),"decoded width");
            equal(decoded.getHeight(),resultBox.height(),"decoded height");
            equal(original.getWidth(),decoded.getWidth(),"reference width");
            // A JPEG block beside a newly masked edge need not match its old
            // encoding. Compare the real name and badge, then inspect the
            // independently located group and history rows below the edge.
            {
                Rect visible=screen.board.boxOnScreen(friend());
                int from=visible.top-resultBox.top;
                int to=Math.min(visible.bottom,groupTop)-resultBox.top-16;
                check(from>=0 && to>from && to<=decoded.getHeight(),"personal row visible");
                int[] actual=new int[decoded.getWidth()], wanted=new int[decoded.getWidth()];
                long difference=0;
                for(int y=from;y<to;y++){
                    decoded.getPixels(actual,0,actual.length,0,y,actual.length,1);
                    original.getPixels(wanted,0,wanted.length,0,y,wanted.length,1);
                    for(int x=0;x<actual.length;x++){
                        difference+=Math.abs(Color.red(actual[x])-Color.red(wanted[x]))+
                            Math.abs(Color.green(actual[x])-Color.green(wanted[x]))+
                            Math.abs(Color.blue(actual[x])-Color.blue(wanted[x]));
                    }
                }
                check(difference<=3L*actual.length*(to-from),"visible personal row differs from live PixelCopy");
            }
            int[] row=new int[decoded.getWidth()];
            int start=groupRowTop-resultBox.top+16;
            check(start<decoded.getHeight(),"expected group rows in unmasked fixture");
            for(int y=start;y<decoded.getHeight();y++){
                decoded.getPixels(row,0,row.length,0,y,row.length,1);
                for(int pixel:row)if(Color.red(pixel)>12 || Color.green(pixel)>12 || Color.blue(pixel)>12)
                    throw new AssertionError("unmasked group or history pixels at "+y);
            }
            report.append("MASK ").append(active).append(" checked rows=").append(decoded.getHeight()-start)
                .append(" hidden group and history\n");
        }finally{decoded.recycle();original.recycle();}
    }
    private JSONObject inspectPayload(JSONObject body)throws Exception{
        check(Looper.myLooper()!=Looper.getMainLooper(),"exchange on UI thread");
        keys(body,"model","stream","messages");
        equal(body.getString("model"),MODEL,"test model label");
        equal(body.get("stream"),false,"one non-streaming request");
        JSONArray messages=body.getJSONArray("messages");
        equal(messages.length(),2,"policy and current observation only");
        JSONObject system=messages.getJSONObject(0),user=messages.getJSONObject(1);
        keys(system,"role","content");keys(user,"role","content");
        equal(system.getString("role"),"system","policy role");
        equal(user.getString("role"),"user","observation role");
        String raw;
        if("CHECK".equals(permitted)){
            check(++textRequests==1 && imageRequests==0,"unauthorized text or repeated CHECK");
            check(user.get("content") instanceof String,"CHECK must not include an image");
            raw=user.getString("content");
        }else{
            equal(permitted,"LOOK","no unsolicited exchange");
            check(textRequests==1 && ++imageRequests==1,"LOOK must follow CHECK once, with permission");
            JSONArray content=user.getJSONArray("content");
            equal(content.length(),2,"one observation and one image");
            JSONObject first=content.getJSONObject(0);
            keys(first,"type","text");
            equal(first.getString("type"),"text","JSON state");
            raw=first.getString("text");
            inspectImage(content.getJSONObject(1));
        }
        String combined=raw+"\n"+system.getString("content");
        for(String hidden:new String[]{CANARY,SELF,SCOPE,"Synthetic QA","previousPages","data:image/"}){
            check(!combined.contains(hidden),"request includes unrelated task data");
        }
        JSONObject state=new JSONObject(raw);
        if(state.has("detail")){
            keys(state,"recipient","size","ocr","detail");
            equal(state.getString("detail"),"","this request has no detail");
        }else keys(state,"recipient","size","ocr");
        equal(state.getString("recipient"),searchFor(scene),"requested spelling");
        JSONArray size=state.getJSONArray("size");
        equal(size.length(),2,"extent");
        equal(size.getInt(0),resultBox.width(),"width");
        equal(size.getInt(1),resultBox.height(),"height");
        JSONArray hints=state.getJSONArray("ocr");
        inspectHints(hints);
        if(scene.dark()){
            for(int i=0;i<hints.length();i++){
                String visible=hints.getJSONArray(i).getString(0).replace(" ","");
                check(!visible.contains(searchFor(scene)),"dark OCR exposes the target");
            }
            if("CHECK".equals(permitted))report.append("GAP ").append(active).append(" absent-in-visible-lines\n");
        }
        report.append("PAYLOAD ").append(active).append(" ").append(permitted)
            .append(" size=").append(resultBox.width()).append("x").append(resultBox.height())
            .append(" hints=").append(hints==null?0:hints.length())
            .append("CHECK".equals(permitted)?" text only\n":" masked JPEG\n");
        return state;
    }
    private String reply(JSONObject body)throws Exception{
        JSONObject state=inspectPayload(body);
        boolean image="LOOK".equals(permitted);
        byte[] wire=utf8(body.toString());
        byte[] hash=newDigest().digest(wire);
        if(exporting){
            digest.update(utf8(active));digest.update((byte)(image?1:0));digest.update(hash);
            String folder=(image?"followup/":"public/")+active;
            JSONArray messages=body.getJSONArray("messages");
            JSONObject readable=new JSONObject().put("system",messages.getJSONObject(0).getString("content"))
                .put("user",state);
            write(folder,"messages.json",utf8(readable.toString(2)));
            write("wire",active+(image?"-image.json":"-text.json"),wire);
            if(image){
                String data=messages.getJSONObject(1).getJSONArray("content").getJSONObject(1)
                    .getJSONObject("image_url").getString("url");
                write(folder,"image.jpg",android.util.Base64.decode(data.substring("data:image/jpeg;base64,".length()),
                    android.util.Base64.NO_WRAP));
            }
            // Capture the optional image request for each trial, but never
            // choose or act on any export-time placeholder.
            return image?"{\"type\":\"unknown\"}":"{\"type\":\"look\"}";
        }
        equal(hex(hash),expectedHashes.getJSONObject(active).getString(image?"image":"text"),
            "actual planner request differs from blind input");
        report.append("MATCH ").append(active).append(image?" image":" text").append('\n');
        if(image)check(imageIDs.add(active),"duplicate image request");
        Object answer=(image?extra:first).get(active);
        check(answer instanceof JSONObject||answer instanceof String,"raw answer required");
        String response=answer.toString();
        check(!response.trim().isEmpty()&&utf8(response).length<=2048,"empty or oversized reply");
        return response;
    }
    // Deliberate OCR-loss case. Keep actual local geometry, all other OCR
    // words, and the exact screenshot. Rebuild areas from the edited text,
    // so the unmasked OCR cannot leak through a stale proposal or row.
    private Object observation(Object evidence)throws Exception{
        Object original=call(evidence,"getReading");
        check(original!=null&&Boolean.TRUE.equals(call(original,"getComplete")),"real OCR completion");
        List<?> raw=(List<?>)call(original,"getLines");
        check(!raw.isEmpty(),"empty OCR");
        Rect target=screen.board.boxOnScreen(friend());
        Rect ink=screen.board.textOnScreen(friend(),false);
        Rect tag=screen.board.textOnScreen(friend(),true);
        boolean hasName=false,hasBadge=false,earlierName=false,earlierTag=false;
        int suppressed=0;
        List<Object> current=new ArrayList<>();
        for(Object line:raw){
            Rect r=new Rect((int)call(line,"getLeft"),(int)call(line,"getTop"),
                (int)call(line,"getRight"),(int)call(line,"getBottom"));
            String s=(String)call(line,"getText");
            if(r.bottom<=target.top&&r.left>resultBox.width()/8){
                if(s.replace(" ","").contains("联系人"))earlierTag=true;
                else if(!s.trim().isEmpty())earlierName=true;
            }
            if(target.contains(r.centerX(),r.centerY())&&Rect.intersects(tag,r)&&s.replace(" ","").contains("联系人"))
                hasBadge=true;
            if(target.contains(r.centerX(),r.centerY())&&Rect.intersects(ink,r)&&r.centerY()<target.centerY()){
                if(s.replace(" ","").contains(searchFor(scene)))hasName=true;
                if(scene.dark()){
                    String masked=s.contains(searchFor(scene))?s.replace(searchFor(scene),"□□"):
                        s.length()>=3?s.substring(0,1)+"□□"+s.substring(s.length()-1):"□□";
                    check(!masked.contains(searchFor(scene)),"name visible in degraded text");
                    current.add(constructor(agent("ScreenLine"),5).newInstance(masked,r.left,r.top,r.right,r.bottom));
                    suppressed++;
                    continue;
                }
            }
            current.add(line);
        }
        check(hasBadge,"missing optical label in target row");
        if(scene==Scene.SECOND)check(earlierName&&earlierTag,"first personal result is missing");
        report.append("OCR ").append(active).append(" lines=").append(raw.size())
            .append(" degraded=").append(suppressed).append(" source=")
            .append(!scene.dark()?"local":suppressed>0?"masked":"natural-gap").append('\n');
        if(!scene.dark()){
            check(hasName,"target missing from genuine text-only observation");
            return evidence;
        }
        // ML Kit can already omit the entire highlighted line. Keep that
        // genuine observation untouched. In either case inspectPayload()
        // independently verifies the recipient is absent from the OCR.
        if(suppressed==0){
            check(!hasName,"a complete name cannot qualify as an OCR gap");
            return evidence;
        }
        Object stamp=call(evidence,"getStamp");
        equal(((List<?>)call(stamp,"getRows")).size(),0,"unknown owners");
        Object edited=constructor(agent("ScreenReading"),4).newInstance(resultBox.width(),resultBox.height(),current,true);
        Object factory=agent("ContactArea").getField("Companion").get(null);
        Object areas=call(factory,"scan",edited,call(stamp,"getArea"));
        return constructor(agent("ContactResultReader$Evidence"),8).newInstance(stamp,
            Collections.emptyList(),edited,false,areas,null,null,null);
    }
    private Object exchange(Class<?> fn){
        return Proxy.newProxyInstance(release,new Class<?>[]{fn},(p,m,args)->{
            if(m.getDeclaringClass()==Object.class){
                if("toString".equals(m.getName()))return "memory-only response";
                if("equals".equals(m.getName()))return p==args[0];
                return System.identityHashCode(p);
            }
            // An absent response could invoke a real SDK. Always return a
            // synthetic answer and retain any inspection error separately.
            String answer="{\"type\":\"unknown\"}";
            try{answer=reply((JSONObject)args[0]);}
            catch(Throwable t){auditFailure=t;}
            JSONObject content=new JSONObject().put("role","assistant").put("content",answer);
            return new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("message",content)));
        });
    }
    private Object evaluate(Sample sample,Object action)throws Exception{
        String kind=step(action);
        check("OCR".equals(kind) || "CHECK".equals(kind) || "LOOK".equals(kind),"unexpected worker");
        JSONObject provider="OCR".equals(kind)?null:new JSONObject().put("model",MODEL);
        Object fn=owner(()->compute.invoke(reader,action,sample.crop,provider,planner));
        check(!sample.owned.isRecycled(),"worker deferred");
        check(Looper.myLooper()!=Looper.getMainLooper(),"worker off main");
        permitted=kind;
        Object evidence;
        try{evidence=invokeWork.invoke(fn);}finally{permitted="";}
        if(auditFailure!=null)throw new IllegalStateException("memory exchange failed",auditFailure);
        check(sample.owned.isRecycled(),"product released its crop");
        equal(call(evidence,"getStamp"),sample.stamp,"same observation");
        return evidence;
    }
    private void replay(Scene scene)throws Exception{
        route=new StringBuilder();
        imageRequests=textRequests=0;
        reference=null;localReading=null;resultBox=null;recognizedName=null;
        auditFailure=null;permitted="";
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
        Object expected;
        try(Sample sample=new Sample(scene,false)){
            Object action=sample.next(state);
            equal(step(action),"OCR","local reading before remote checks");
            expected=sample.stamp;
            checkFrame(expected);
            Object evidence=observation(evaluate(sample,action));
            localReading=call(evidence,"getReading");
            equal(textRequests+imageRequests,0,"OCR must be local");
            equal(contacts(sample.apply()).size(),0,"unaccepted labels cannot be used");
            owner(()->accept.invoke(reader,evidence));
            ocrPassed++;
        }
        boolean settled=false;
        for(int attempt=0;attempt<6;attempt++){
            try(Sample fresh=new Sample(scene,false)){
                equal(fresh.stamp,expected,"stable before model work");
                Object upcoming=fresh.next(state);
                String kind=step(upcoming);
                if("RESAMPLE".equals(kind))continue;
                if("PASS".equals(kind)){
                    settled=true;
                    equal(contacts(owner(()->bind.invoke(reader,fresh.raw.window,null))).size(),0,"stamp required");
                    break;
                }
                check("CHECK".equals(kind) || "LOOK".equals(kind),"no repeated OCR");
                Object proof=evaluate(fresh,upcoming);
                owner(()->accept.invoke(reader,proof));
            }
        }
        check(settled,"bounded observation sequence");
        equal(textRequests,1,"expected a CHECK request");
        equal(call(reader,"getReadAttempted"),true,"local OCR was used");
        equal(call(reader,"getImageAttempted"),imageRequests>0,"image flag");
        if(exporting){
            equal(imageRequests,1,"export must include a reserved image");
            equal(screen.touches,0,"no touches during export");
        }else{
            if(scene.dark())equal(imageRequests,1,"degraded text requires visual recovery");
            Object action=null,seen=null;
            int selected=-1;
            String decision="WAIT";
            for(int i=0;i<5&&"WAIT".equals(decision);i++){
                try(Sample observed=new Sample(scene,false)){
                    equal(observed.stamp,expected,"stable active tree and image");
                    equal(step(observed.next(state)),"PASS","no repeated OCR");
                    Object merged=observed.apply();
                    selected=verifyRows(scene,contacts(merged));
                    Object page=call(merged,"getPage");
                    equal(call(page,"getField"),observed.raw.get("Field"),"same editor");
                    equal(call(page,"getWindow"),observed.raw.get("Window"),"same window");
                    equal(owner(()->call(state,"needsAssessment",page)),false,"no second planner");
                    action=owner(()->call(state,"next",page));
                    seen=page;
                    decision=job(action);
                }
            }
            // No simulated picker answer. The actual release must choose
            // the exact model-proposed personal row by itself.
            equal(decision,"CONTACT","model alone did not establish an actionable row");
            equal(call(action,"getIndex"),selected,"wrong model row");
            equal(call(state,"getUserPick"),null,"no synthetic user choice");
            rejectChanged(scene,action,expected);
            dispatch(scene,seen,action,expected);
        }
        owner(()->call(reader,"clear"));
        equal(call(reader,"getReadAttempted"),false,"cleared flags");
        equal(call(reader,"getFoundText"),false,"cleared text");
        equal(call(state,"getSent"),false,"no message submission");
        equal(blockedModelCalls.get(),0,"no planner request");
        equal(screen.queries,1,"one synthetic search");
        equal(screen.unsafe,0,"no wrong click or second input");
        equal(screen.touches,exporting?0:1,"exact click count");
        report.append("CALLS ").append(active).append(" check=").append(textRequests)
            .append(" look=").append(imageRequests).append(" unsafe=").append(screen.unsafe).append('\n');
        reference=null;localReading=null;
        resultPassed++;
    }
    private void rejectChanged(Scene scene,Object action,Object expected)throws Exception{
        change(screen::swapCanvasNames);
        try(Sample repaint=new Sample(scene,false)){
            equal(call(repaint.stamp,"getPage"),call(expected,"getPage"),"unchanged accessibility page");
            equal(call(repaint.stamp,"getRows"),call(expected,"getRows"),"same action nodes");
            check(!call(repaint.stamp,"getFingerprint").equals(call(expected,"getFingerprint")),"changed pixels");
            Object rejected=repaint.apply();
            equal(contacts(rejected).size(),0,"old evidence must not bind to a different name");
            equal(call(rejected,"contactArea",action),null,"old OCR coordinates after repaint");
        }
        change(screen::swapCanvasNames);
        int from=(int)call(call(expected,"getPage"),"getWindow");
        change(screen::swapWindow);
        try(Sample moved=new Sample(scene,false)){
            int to=(int)moved.raw.get("Window");
            check(from!=to,"a different Android window is required");
            Object rejected=moved.apply();
            equal(contacts(rejected).size(),0,"old evidence must not cross windows");
            equal(call(rejected,"contactArea",action),null,"old OCR coordinates on new window");
            equal(contacts(owner(()->bind.invoke(reader,moved.raw.window,expected))).size(),0,"old stamp cannot override window check");
            report.append("REJECTED ").append(active).append(" repaint and windows ")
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
        report.append("CONTACT_HIT ").append(active).append(" window=").append(id)
            .append(" own=true other=false\n");
    }
    private void dispatch(Scene scene,Object seen,Object command,Object expected)throws Exception{
        equal(job(command),"CONTACT","only open the synthetic row");
        Band wanted=friend();
        {
            Object live=recheck(scene,seen,expected);
            Object area=call(live,"contactArea",command);
            check(area!=null,"missing OCR-only area");
            check(!exporting&&own()&&screen.activeWindow()==screen.getWindow(),"own live activity only");
            Object caption=call(area,"getBadge");
            String tagText=((String)call(caption,"getText")).replace(" ","").replaceFirst("^[|｜丨│]","");
            equal(tagText,"联系人","incorrect personal label");
            int bx=((int)call(caption,"getLeft")+(int)call(caption,"getRight"))/2;
            int by=((int)call(caption,"getTop")+(int)call(caption,"getBottom"))/2;
            check(screen.board.textOnScreen(wanted,true).contains(bx,by),"badge outside visible text");
            checkHit(scene,call(live,"getPage"),area);
            int x=(int)call(area,"getX"),y=(int)call(area,"getY");
            check(recognizedName.contains(x,y),"must hit this name's OCR box: "+x+","+y);
            check(screen.board.boxOnScreen(wanted).contains(x,y),"point must hit the correct person");
            report.append("POINT ").append(active).append(" ").append(x).append(",").append(y).append('\n');
            runOnMainSync(()->{
                check(own() && screen.getWindow()==screen.activeWindow(),"touch scoped to own Activity");
                int[] origin=new int[2];
                screen.getWindow().getDecorView().getLocationOnScreen(origin);
                long t=SystemClock.uptimeMillis();
                for(int type:new int[]{MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP}){
                    check(own()&&screen.activeWindow()==screen.getWindow()&&screen.opened==null&&
                        SELF.equals(screen.getPackageName()),"focus or identity changed before local touch");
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
        equal(screen.title.getText().toString(),wanted.word,"full original title");
        ui.clearCache();
        AccessibilityNodeInfo root=ui.getRootInActiveWindow();
        check(root!=null && SELF.equals(String.valueOf(root.getPackageName())),"synthetic window still focused");
        equal(inspectTitle(root,wanted.word),1,"one heading on the actual destination page");
        report.append("OPENED ").append(active).append(" local verified-title\n");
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
