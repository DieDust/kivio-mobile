package app.kivio.qa67.framevisual;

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
import android.graphics.PixelFormat;
import android.hardware.HardwareBuffer;
import android.media.Image;
import android.media.ImageReader;
import android.media.ImageWriter;
import java.nio.ByteBuffer;
import java.util.ArrayList;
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

import static app.kivio.qa67.framevisual.VisualActivity.*;

/** Instrument our own synthetic app. Only the installed release contributes agent classes. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa67.framevisual", APP="app.kivio.mobile.local";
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
    private Object planner;
    private Method readFrame, clearFrame;
    private Constructor<?> frameConstructor;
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
            for(Scene scene:new Scene[]{Scene.CANVAS,Scene.MIXED,Scene.BLIND}){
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
            report.append("FRAME VISUAL SUMMARY second=").append(ocrPassed).append("/3 verification=")
                .append(resultPassed).append("/3 failures=").append(failures).append('\n');
            check(failures==0 && ocrPassed==3 && resultPassed==3,"each scene requires real OCR and product validation");
            report.append("QA67 FRAMEVISUAL PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees. No composer or send action.\n");
            passed=true;
        } catch(Throwable t) {
            report.append("QA67 FRAMEVISUAL FAIL\n").append(Log.getStackTraceString(t));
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
    private void waitForBoard() {
        for(int i=0;i<65 && !own();i++)SystemClock.sleep(35);
        check(own(),"synthetic activity did not settle");
        settle();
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
    private void verifyRows(List<?> rows)throws Exception{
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
        Class<?> frames=agent("FrameReader");
        frameConstructor=frames.getConstructor(agent("DisplaySpec"));
        readFrame=frames.getMethod("read",Image.class);
        clearFrame=frames.getMethod("clear");
        capture=frames.getMethod("captureResult",window,Bitmap.class);
        equal(capture.getReturnType(),resultFrame,"release frame reader contract");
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
        report.append("Verified FrameReader.read/captureResult/clear and local OCR, model access disabled\n");
    }

    // The real transport between the display surface and the release frame reader.
    // Only pixels from our private, synthetic Activity enter this queue.
    private final class Pipe implements AutoCloseable {
        final int w,h,sw,sh;
        final Object frames;
        final ImageReader source;
        final ImageWriter writer;
        final ByteBuffer pixels;
        final Scene scene;
        int frameCount;
        Pipe(Scene scene,Bitmap original)throws Exception {
            this.scene=scene;
            int width=original.getWidth();
            // An odd frame width exercises devices that align rows. The three
            // extra off-window columns must never appear in the contact crop.
            if(scene==Scene.MIXED)width+=3;
            Object factory=agent("DisplaySpec").getField("Companion").get(null);
            Object spec=call(factory,"virtual",width,original.getHeight(),
                screen.getResources().getDisplayMetrics().densityDpi);
            w=(int)call(spec,"getWidth"); h=(int)call(spec,"getHeight");
            sw=(int)call(spec,"getImageWidth"); sh=(int)call(spec,"getImageHeight");
            check(w==width && h<=original.getHeight() && sw<original.getWidth() && sh<h,
                "a scaled QA preview is required");
            frames=frameConstructor.newInstance(spec);
            pixels=ByteBuffer.allocateDirect(w*h*4);
            source=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,3);
            try {
                writer=new ImageWriter.Builder(source.getSurface())
                    .setWidthAndHeight(w,h).setMaxImages(2)
                    .setHardwareBufferFormat(HardwareBuffer.RGBA_8888)
                    .setUsage(HardwareBuffer.USAGE_CPU_WRITE_OFTEN).build();
            } catch(Throwable error){source.close();throw error;}
        }
        private int checkPlane(Image image,String tag) {
            equal(image.getWidth(),w,tag+" width");
            equal(image.getHeight(),h,tag+" height");
            equal(image.getFormat(),PixelFormat.RGBA_8888,tag+" RGBA_8888");
            equal(image.getPlanes().length,1,tag+" planes");
            Image.Plane p=image.getPlanes()[0];
            equal(p.getPixelStride(),4,tag+" pixel stride");
            int stride=p.getRowStride();
            // The last row need not expose any trailing alignment bytes.
            check(stride>=4*w && p.getBuffer().remaining()>=(h-1L)*stride+w*4L,tag+" storage");
            return stride;
        }
        Bitmap publish(Bitmap original)throws Exception {
            check(own(),"lost test window");
            Bitmap image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            try {
                image.eraseColor(Color.MAGENTA);
                Rect r=new Rect(0,0,original.getWidth(),h);
                new Canvas(image).drawBitmap(original,r,r,null);
                equal(image.getRowBytes(),w*4,"packed synthetic bitmap stride");
                pixels.clear();
                image.copyPixelsToBuffer(pixels);
                pixels.flip();
            }finally{image.recycle();}
            Image input=writer.dequeueInputImage();
            int writeStride;
            try {
                writeStride=checkPlane(input,"writer");
                ByteBuffer dst=input.getPlanes()[0].getBuffer().duplicate();
                int base=dst.position(),n=w*4;
                for(int row=0;row<h;row++){
                    int offset=base+row*writeStride;
                    pixels.limit((row+1)*n).position(row*n);
                    dst.position(offset);
                    dst.put(pixels);
                    // Any accidental copy of alignment bytes into a subsequent
                    // row will make the exact-pixel comparison fail.
                    int end=Math.min(offset+writeStride,dst.limit());
                    while(dst.position()<end)dst.put((byte)0xa5);
                }
                input.setTimestamp(SystemClock.elapsedRealtimeNanos());
                writer.queueInputImage(input);
                input=null; // Ownership transferred to the reader.
            }finally{if(input!=null)input.close();}
            long end=SystemClock.uptimeMillis()+3000;
            Image received=source.acquireNextImage();
            while(received==null && SystemClock.uptimeMillis()<end){
                SystemClock.sleep(8);
                received=source.acquireNextImage();
            }
            check(received!=null,"no queued RGBA image");
            try(Image fresh=received){
                int readStride=checkPlane(fresh,"reader");
                Bitmap preview=(Bitmap)owner(()->readFrame.invoke(frames,fresh));
                equal(preview.getWidth(),sw,"release preview width");
                equal(preview.getHeight(),sh,"release preview height");
                if(frameCount++==0)report.append("TRANSPORT ").append(scene).append(" RGBA_8888 ")
                    .append(w).append("x").append(h).append(" preview=").append(sw).append("x").append(sh)
                    .append(" rowBytes=").append(4*w).append(" writerStride=").append(writeStride)
                    .append(" readerStride=").append(readStride).append('\n');
                return preview;
            }
        }
        Object crop(Frame frame,Bitmap preview)throws Exception {
            return owner(()->capture.invoke(frames,frame.window,preview));
        }
        void clear()throws Exception{owner(()->clearFrame.invoke(frames));}
        public void close()throws Exception {
            try{clear();}finally{try{writer.close();}finally{source.close();}}
        }
    }

    // Check every pixel against the source independently of whether OCR
    // happens to give the same answer on this particular resized image.
    private void verifyCrop(Object crop,Bitmap original,Bitmap preview)throws Exception {
        check(crop!=null,"release rejected the current preview");
        Bitmap result=(Bitmap)call(crop,"getImage");
        List<?> v=(List<?>)call(crop,"getViewport");
        equal(v.size(),4,"display bounds");
        Rect box=new Rect((int)v.get(0),(int)v.get(1),(int)v.get(2),(int)v.get(3));
        equal(box.left,0,"crop left");
        equal(box.right,original.getWidth(),"exclude padding and extra columns");
        check(box.top>0 && box.bottom<=original.getHeight(),"crop bounds");
        for(Band b:friends())check(box.contains(screen.board.boxOnScreen(b)),"both friend bands fully visible");
        check(result!=preview && !result.isRecycled() && result.getWidth()>preview.getWidth(),
            "independent full-resolution result required");
        Bitmap expected=Bitmap.createBitmap(original,box.left,box.top,box.width(),box.height());
        try{check(result.sameAs(expected),"contact crop is not identical to the original pixels");}
        finally{expected.recycle();}
    }
    private Object step(Object state,Frame now,Object crop)throws Exception {
        Object value=owner(()->decide.invoke(reader,state,now.window,crop,false));
        String token=((Enum<?>)value).name();
        route.append(token).append(" ");
        check(!token.equals("LOOK"),"no external model");
        return value;
    }
    private static String token(Object step){return ((Enum<?>)step).name();}
    private void replay(Scene scene)throws Exception {
        route=new StringBuilder();
        check(ocrIssue==null,"ML Kit initialization: "+ocrIssue);
        Object state=session(scene);
        reader=owner(()->call(state,"getResultReader"));
        change(()->screen.start(scene));
        Frame empty=new Frame();
        empty.expect("SearchText","");
        Object query=owner(()->call(state,"next",empty.page));
        equal(job(query),"QUERY","only search input allowed");
        equal(call(query,"getText"),searchFor(scene),"synthetic search");
        equal(enact.invoke(delivery,empty.page,query,dispatchGuard,reread),true,"one synthetic query");
        waitForBoard();
        Frame raw=new Frame();
        raw.expect("SearchText",searchFor(scene));
        raw.expect("Editor",null);
        raw.expect("Send",false);
        inspectRaw(scene,raw);
        equal(job(owner(()->call(state,"next",raw.page))),"WAIT","query echo must settle");
        Bitmap original=screenshot();
        try(Pipe pipe=new Pipe(scene,original)){
            Bitmap first=pipe.publish(original);
            Object crop=pipe.crop(raw,first);
            try{
                verifyCrop(crop,original,first);
                Bitmap copy=first.copy(Bitmap.Config.ARGB_8888,false);
                try{check(pipe.crop(raw,copy)==null,"copied preview accepted");}
                finally{copy.recycle();}
                Object stamp=owner(()->call(crop,"stamp"));
                Object action=step(state,raw,crop);
                equal(token(action),"OCR","local release OCR");
                Object work=owner(()->compute.invoke(reader,action,crop,null,planner));
                // Change only pixels, keeping every accessibility node intact.
                // In-flight OCR must own a stable crop, not mutable staging.
                Rect second=screen.board.boxOnScreen(friends().get(1));
                int x=second.right-12,y=second.centerY();
                int old=original.getPixel(x,y);
                original.setPixel(x,y,old^0x00ffffff);
                Bitmap next=pipe.publish(original);
                try{
                    check(pipe.crop(raw,first)==null,"old preview survived a replacement frame");
                    Object replacement=pipe.crop(raw,next);
                    try{
                        verifyCrop(replacement,original,next);
                        Object changed=owner(()->call(replacement,"stamp"));
                        check(!call(stamp,"getFingerprint").equals(call(changed,"getFingerprint")),
                            "one pixel change was not detected");
                    }finally{if(replacement!=null)call(replacement,"close");}
                    pipe.clear();
                    check(pipe.crop(raw,next)==null && pipe.crop(raw,first)==null,"clear retained a source");
                    check(!next.isRecycled() && !first.isRecycled(),"externally held preview was recycled");
                }finally{next.recycle();original.setPixel(x,y,old);}
                verifyCrop(crop,original,first);
                report.append("INVALIDATION ").append(scene)
                    .append(" copied=blocked replaced=blocked cleared=blocked inFlight=exact\n");
                check(Looper.myLooper()!=Looper.getMainLooper(),"OCR must run off main");
                Object evidence=invokeWork.invoke(work);
                check(((Bitmap)call(crop,"getImage")).isRecycled(),"release must recycle the worker crop");
                equal(call(evidence,"getStamp"),stamp,"worker frame identity");
                equal(call(evidence,"getCheckedImage"),false,"local only");
                Object reading=call(evidence,"getReading");
                check(reading!=null,"missing ML Kit result");
                report.append("OCR ").append(scene);
                for(Object line:(List<?>)call(reading,"getLines"))
                    report.append(" ").append(call(line,"getText")).append("@").append(call(line,"getTop"));
                report.append('\n');
                verifyNames(reading);
                List<?> labels=(List<?>)call(evidence,"getLabels");
                equal(labels.size(),2,"only the two friend rows may be recognized");
                Band target=friends().get(1);
                equal(call(labels.get(1),"getName"),target.word,"second friend spelling");
                equal(call(labels.get(1),"getId"),2,"second row number");
                ocrPassed++;
                owner(()->accept.invoke(reader,evidence));
                // Read another real frame after clear. No old preview may
                // retrieve the new staging image, even for identical pixels.
                Frame fresh=new Frame();
                Bitmap restored=pipe.publish(original);
                try {
                    check(pipe.crop(fresh,first)==null,"old preview accepted after republishing identical pixels");
                    Object checkCrop=pipe.crop(fresh,restored);
                    try{
                        verifyCrop(checkCrop,original,restored);
                        Object now=owner(()->call(checkCrop,"stamp"));
                        equal(now,stamp,"restored crop identity");
                        String nextStep=token(step(state,fresh,checkCrop));
                        if(nextStep.equals("RESAMPLE"))nextStep=token(step(state,fresh,checkCrop));
                        equal(nextStep,"PASS","no repeated OCR");
                        Object merged=owner(()->bind.invoke(reader,fresh.window,now));
                        Object page=call(merged,"getPage");
                        verifyRows((List<?>)call(page,"getContacts"));
                        equal(job(owner(()->call(state,"next",page))),"REVIEW","confirmation before contact action");
                        verifyRows((List<?>)call(state,"getCandidates"));
                    }finally{if(checkCrop!=null)call(checkCrop,"close");}
                }finally{restored.recycle();}
                equal(pipe.frameCount,3,"expected original, modified and restored frames");
                report.append("EXACT ").append(scene).append(" row=2 name=").append(target.word)
                    .append(" original=verified frames=3 review=required\n");
            }finally{if(crop!=null)call(crop,"close");first.recycle();}
        }finally{original.recycle();}
        owner(()->call(reader,"clear"));
        equal(screen.queries,1,"one query");
        equal(screen.unsafe,0,"no clicks or second input");
        equal(call(state,"getSent"),false,"no message");
        equal(blockedModelCalls.get(),0,"no planner");
        resultPassed++;
    }
}
