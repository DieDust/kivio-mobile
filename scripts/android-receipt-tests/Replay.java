package app.kivio.qa72.receipts;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ContentProvider;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.ProviderInfo;
import android.content.res.AssetManager;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import dalvik.system.PathClassLoader;
import java.io.File;
import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import static app.kivio.qa72.receipts.ReceiptActivity.*;

/** The harness supplies only synthetic pixels, an expected body and geometry.
 * All text recognition and counting must be performed by the installed release. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa72.receipts", APP="app.kivio.mobile.local";
    private final StringBuilder report=new StringBuilder("\n");
    private final EnumMap<Scene,Integer> counts=new EnumMap<>(Scene.class);
    private final EnumMap<Scene,Object> samples=new EnumMap<>(Scene.class);
    private int comparisons,sequences,wideReads,wideSequences;
    private ReceiptActivity screen;
    private PathClassLoader release;
    private String digest;
    private Object reader;
    private Method read,getMatches,getBlocked;

    @Override public void onCreate(Bundle args){
        super.onCreate(args);
        digest=args==null?null:args.getString("releaseSha256");
        start();
    }
    @Override public void onStart(){
        Bundle result=new Bundle();
        boolean passed=false;
        try{
            require(SELF.equals(getTargetContext().getPackageName()) && SELF.equals(getContext().getPackageName()),
                "self-instrumentation only");
            require("ranchu".equals(Build.HARDWARE) && "x86_64".equals(Build.SUPPORTED_ABIS[0]),"emulator only");
            require(Looper.myLooper()!=Looper.getMainLooper(),"OCR requires worker thread");
            loadRelease();
            screen=(ReceiptActivity)startActivitySync(new Intent(getTargetContext(),ReceiptActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            waitForIdleSync();
            for(int i=0;i<60 && !ownsScreen();i++)SystemClock.sleep(45);
            int failed=0;
            for(Scene scene:Scene.values()){
                try{observe(scene);}
                catch(Throwable error){
                    failed++;
                    report.append("FAIL ").append(scene).append(" ").append(cause(error)).append('\n');
                }
            }
            require(counts.size()==Scene.values().length,"missing receipt observations");
            delta(Scene.BEFORE,Scene.UNCHANGED,0);
            delta(Scene.BEFORE,Scene.CLEARED,0);
            delta(Scene.BEFORE,Scene.INCOMING,0);
            delta(Scene.BEFORE,Scene.RIGHT,1);
            delta(Scene.RIGHT,Scene.STABLE,0);
            delta(Scene.OLD_DRAFT,Scene.OLD_STILL,0);
            delta(Scene.OLD_DRAFT,Scene.OLD_NEW,1);
            delta(Scene.QQ_OLD_DRAFT,Scene.QQ_CLEARED,0);
            delta(Scene.QQ_CLEARED,Scene.QQ_CLEARED_AGAIN,0);
            delta(Scene.QQ_OLD_DRAFT,Scene.QQ_NEW,1);
            delta(Scene.QQ_NEW,Scene.QQ_STABLE,0);
            verifyState(Scene.BEFORE,Scene.UNCHANGED,Scene.CLEARED,false,false);
            verifyState(Scene.BEFORE,Scene.INCOMING,Scene.LEFT_AND_OTHER,false,false);
            verifyState(Scene.OLD_DRAFT,Scene.OLD_STILL,Scene.OLD_NEW,false,false);
            verifyState(Scene.BEFORE,Scene.RIGHT,Scene.FAILED,false,true);
            verifyState(Scene.BEFORE,Scene.RIGHT,Scene.STABLE,true,false);
            verifyState(Scene.QQ_OLD_DRAFT,Scene.QQ_CLEARED,Scene.QQ_CLEARED_AGAIN,false,false);
            verifyState(Scene.QQ_OLD_DRAFT,Scene.QQ_NEW,Scene.QQ_STABLE,true,false);
            verifyState(Scene.QQ_OLD_DRAFT,Scene.QQ_NEW,Scene.QQ_ICON_FAILED,false,true);
            verifyState(new Scene[]{Scene.QQ_OLD_DRAFT,Scene.QQ_CLEARED,Scene.QQ_NEW,Scene.QQ_STABLE},true,false);
            verifyState(Scene.MIXED_DRAFT,Scene.MIXED_INCOMING,Scene.MIXED_UNKNOWN,false,false);
            verifyState(Scene.MIXED_UNKNOWN,Scene.MIXED_RIGHT,Scene.MIXED_STABLE,false,false);
            verifyState(Scene.MIXED_DRAFT,Scene.MIXED_RIGHT,Scene.MIXED_STABLE,true,false);
            verifyState(Scene.MIXED_DRAFT,Scene.MIXED_RIGHT,Scene.MIXED_ICON_FAILED,false,true);
            require(failed==0,"one or more receipt observations failed");
            report.append("WIDE PASS reads=").append(wideReads).append(" sequences=").append(wideSequences).append('\n');
            report.append("QA72 RECEIPTS PASS reads=").append(counts.size()-wideReads)
                .append(" deltas=").append(comparisons).append(" sequences=").append(sequences)
                .append(" touches=0 sends=0\n");
            passed=true;
        }catch(Throwable error){
            report.append("QA72 RECEIPTS FAIL\n").append(Log.getStackTraceString(error));
        }finally{
            if(screen!=null)runOnMainSync(()->screen.finishAndRemoveTask());
            result.putString("stream",report.toString());
            finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
        }
    }
    private void observe(Scene scene) throws Exception {
        require(ownsScreen(),"test screen lost focus");
        Bitmap image=paint(scene);
        try{
            runOnMainSync(()->screen.display.setImageBitmap(image));
            waitForIdleSync();
            int generation=image.getGenerationId();
            List<Integer> viewport=Arrays.asList(0,0,WIDTH,HEIGHT);
            List<Integer> region=Arrays.asList(0,TOP,WIDTH,BOTTOM);
            long start=SystemClock.elapsedRealtime();
            Object sample=read.invoke(reader,image,viewport,region,scene.expected);
            require(sample!=null && sample.getClass()==getMatches.getDeclaringClass(),"missing product sample");
            int matches=(int)getMatches.invoke(sample);
            boolean blocked=(boolean)getBlocked.invoke(sample);
            long elapsed=SystemClock.elapsedRealtime()-start;
            require(ownsScreen() && !image.isRecycled() && generation==image.getGenerationId(),
                "source or fixture changed");
            String actual="matches="+matches+" blocked="+blocked;
            // Keep the installed version's actual sample for diagnostic replay
            // even if it failed an expectation. Any mismatch still fails the run.
            counts.put(scene,matches);
            samples.put(scene,sample);
            require(matches==scene.count && blocked==scene.blocked(),
                actual+" expected="+scene.count+"/"+scene.blocked());
            if(scene.wide()){wideReads++;report.append("WIDE ");}
            report.append("OK ").append(scene).append(" ").append(actual).append(" ms=").append(elapsed).append('\n');
        }finally{
            runOnMainSync(()->screen.display.setImageDrawable(null));
            image.recycle();
        }
    }
    private void delta(Scene before,Scene after,int expected){
        int delta=counts.get(after)-counts.get(before);
        require(delta==expected,"unexpected change "+before+" to "+after);
        comparisons++;
        report.append("DELTA ").append(before).append(" ").append(after).append(" ").append(delta).append('\n');
    }
    // Feed independent OCR observations back through the installed state
    // machine, not a copy of its algorithm. No bitmap is retained.
    private void verifyState(Scene first,Scene second,Scene third,boolean confirmed,boolean blocked) throws Exception{
        verifyState(new Scene[]{first,second,third},confirmed,blocked);
    }
    private void verifyState(Scene[] frames,boolean confirmed,boolean blocked) throws Exception{
        Class<?> type=installed("app.kivio.agent.ContactReceipt");
        Class<?> stage=installed("app.kivio.agent.ContactReceipt$Read");
        Object receipt=type.getConstructor().newInstance();
        Method plan=type.getMethod("plan",boolean.class,List.class,int.class);
        Method accept=type.getMethod("accept",stage,read.getReturnType());
        Method done=type.getMethod("getConfirmed");
        List<Integer> region=Arrays.asList(0,TOP,WIDTH,BOTTOM);
        // Allow a delayed bubble after an initial empty editor. Only observe again.
        int[] attempts={0,1,3,4};
        for(int i=0;i<frames.length;i++){
            Object next=plan.invoke(receipt,i>0,region,attempts[i]);
            require(next==stage.getField(i==0?"BEFORE":"AFTER").get(null),"unexpected read stage "+frames[i]);
            accept.invoke(receipt,next,samples.get(frames[i]));
            require((boolean)done.invoke(receipt)==(confirmed && i==frames.length-1),"confirmation mismatch "+frames[i]);
        }
        require((boolean)type.getMethod("getBlocked").invoke(receipt)==blocked,"blocking mismatch "+frames[frames.length-1]);
        if(frames[0].wide()){wideSequences++;report.append("WIDE ");}
        else sequences++;
        report.append("STATE");
        for(Scene frame:frames)report.append(" ").append(frame);
        report.append(" confirmed=").append(confirmed).append(" blocked=").append(blocked).append('\n');
    }
    private boolean ownsScreen(){
        return screen!=null && !screen.isFinishing() && !screen.isDestroyed() &&
            screen.hasWindowFocus() && SELF.equals(screen.getPackageName());
    }
    private static void require(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static String cause(Throwable error){
        while(error.getCause()!=null && error.getCause()!=error)error=error.getCause();
        return error.toString();
    }
    private Class<?> installed(String name) throws Exception {
        Class<?> type=Class.forName(name,true,release);
        require(type.getClassLoader()==release,"unexpected source "+name);
        return type;
    }

    @SuppressWarnings("deprecation")
    private void loadRelease() throws Exception {
        PackageInfo info=getTargetContext().getPackageManager().getPackageInfo(APP,0);
        require(APP.equals(info.packageName) && APP.equals(info.applicationInfo.packageName) &&
            (info.applicationInfo.flags & ApplicationInfo.FLAG_DEBUGGABLE)==0,"expected installed release");
        String file=info.applicationInfo.sourceDir;
        require(file!=null && file.startsWith("/data/app/") && file.endsWith("/base.apk") &&
            !file.contains("..") && new File(file).isFile(),"unexpected APK path");
        require(digest!=null && digest.matches("[0-9a-fA-F]{64}"),"release digest required");
        MessageDigest sha=MessageDigest.getInstance("SHA-256");
        try(FileInputStream input=new FileInputStream(file)){
            byte[] buffer=new byte[65536];
            for(int n;(n=input.read(buffer))!=-1;)sha.update(buffer,0,n);
        }
        StringBuilder actual=new StringBuilder();
        for(byte b:sha.digest())actual.append(String.format(Locale.ROOT,"%02x",b&255));
        require(actual.toString().equalsIgnoreCase(digest),"installed APK digest mismatch");
        report.append(APP).append(" installed build ").append(info.getLongVersionCode()).append('\n');
        report.append("Verified release SHA-256 ").append(actual).append('\n');

        String libs=info.applicationInfo.nativeLibraryDir+File.pathSeparator+file+"!/lib/x86_64";
        release=new PathClassLoader(file,libs,ClassLoader.getSystemClassLoader());
        Resources models=getTargetContext().getPackageManager().getResourcesForApplication(info.applicationInfo);
        Class<?> frame=installed("app.kivio.agent.ContactReceiptFrame");
        reader=frame.getField("INSTANCE").get(null);
        read=frame.getMethod("read",Bitmap.class,List.class,List.class,String.class);
        Class<?> sample=installed("app.kivio.agent.ContactReceipt$Sample");
        require(read.getReturnType()==sample,"unexpected receipt return type");
        getMatches=sample.getMethod("getMatches");
        getBlocked=sample.getMethod("getBlocked");
        require(release.findLibrary("mlkit_google_ocr_pipeline")!=null,"missing release-native OCR");
        // Keep only the fixture's UID, storage and package identity. The verified
        // release supplies code and model assets, never its user data.
        Context local=new ContextWrapper(getTargetContext().getApplicationContext()){
            @Override public Context getApplicationContext(){return this;}
            @Override public Resources getResources(){return models;}
            @Override public AssetManager getAssets(){return models.getAssets();}
            @Override public ClassLoader getClassLoader(){return release;}
        };
        String name="com.google.mlkit.common.internal.MlKitInitProvider";
        Class<?> init=installed(name);
        ProviderInfo provider=new ProviderInfo();
        provider.applicationInfo=local.getApplicationInfo();
        provider.packageName=SELF;
        provider.name=name;
        provider.exported=false;
        provider.authority=SELF+".mlkitinitprovider";
        Throwable[] failed={null};
        runOnMainSync(()->{
            try{((ContentProvider)init.getConstructor().newInstance()).attachInfo(local,provider);}
            catch(Throwable error){failed[0]=error;}
        });
        if(failed[0]!=null)throw new IllegalStateException("ML Kit initialization",failed[0]);
        report.append("Release MlKitInitProvider attached, native=true\n");
    }
}
