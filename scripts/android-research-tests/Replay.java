package app.kivio.qa.research;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import dalvik.system.PathClassLoader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.zip.ZipFile;

/** No activities, no network permission, no account, no model, no product
 * sources. The resource path and the installed code must match the release. */
public final class Replay extends Instrumentation {
    private static final String APP="app.kivio.mobile.local", SELF="app.kivio.qa.research";
    private static final String LIB="lib/x86_64/libkivio_phone.so";
    private final StringBuilder report=new StringBuilder("\n");
    private PathClassLoader release;
    private String apkSha, soSha;
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private void ok(String msg){report.append("OK ").append(msg).append('\n');}
    private static String sha(InputStream stream)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        try(InputStream input=stream){
            byte[] buffer=new byte[65536];
            for(int n;(n=input.read(buffer))!=-1;)md.update(buffer,0,n);
        }
        StringBuilder out=new StringBuilder();
        for(byte b:md.digest())out.append(String.format(Locale.ROOT,"%02x",b&255));
        return out.toString();
    }
    @Override public void onCreate(Bundle args){
        super.onCreate(args);
        apkSha=args.getString("apkSha");
        soSha=args.getString("soSha");
        start();
    }
    @Override public void onStart(){
        boolean passed=false;
        try {
            loadRelease();
            new Flow(release,report).run();
            passed=true;
        }catch(Throwable e){
            report.append("FAIL ").append(Log.getStackTraceString(e));
        }
        Bundle result=new Bundle();
        report.append(passed?"RESEARCH PASS\n":"RESEARCH FAIL\n");
        result.putString("stream",report.toString());
        finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
    }
    @SuppressWarnings("deprecation")
    private void loadRelease()throws Exception{
        check(SELF.equals(getContext().getPackageName()) && SELF.equals(getTargetContext().getPackageName()),"self only");
        check("ranchu".equals(Build.HARDWARE) && "x86_64".equals(Build.SUPPORTED_ABIS[0]),"emulator only");
        check(getContext().checkSelfPermission("android.permission.INTERNET")==PackageManager.PERMISSION_DENIED,"network permission");
        PackageInfo info=getContext().getPackageManager().getPackageInfo(APP,0);
        ApplicationInfo app=info.applicationInfo;
        check(APP.equals(app.packageName) && (app.flags&ApplicationInfo.FLAG_DEBUGGABLE)==0,"release required");
        String file=app.sourceDir;
        check(file.startsWith("/data/app/") && file.endsWith("/base.apk") && !file.contains(".."),"APK path");
        check(sha(new FileInputStream(file)).equals(apkSha),"wrong release");
        ok("installed APK "+apkSha);
        String libs=app.nativeLibraryDir+File.pathSeparator+file+"!/lib/x86_64";
        release=new PathClassLoader(file,libs,ClassLoader.getSystemClassLoader());
        String actual=release.findLibrary("kivio_phone");
        if((file+"!/"+LIB).equals(actual)){
            try(ZipFile zip=new ZipFile(file)){check(sha(zip.getInputStream(zip.getEntry(LIB))).equals(soSha),"APK so digest");}
        }else{
            check((app.nativeLibraryDir+"/libkivio_phone.so").equals(actual),"installed library not found: "+actual);
            check(sha(new FileInputStream(actual)).equals(soSha),"extracted so digest");
        }
        ok("installed x86_64 library "+soSha);
    }
}
