package app.kivio.qa67.blindcards;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import dalvik.system.PathClassLoader;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** No Activity or UI access. Only synthetic, in-memory observations enter the release. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa67.blindcards", APP="app.kivio.mobile.local";
    private static final int W=720,H=800,X=39,Y=212;
    private static final String HIDDEN="零号演练室";
    private static final String NONE="{\"type\":\"unknown\"}";
    private Bundle args;
    private PathClassLoader release;
    private String run;
    private boolean exporting;
    private File target;
    private final StringBuilder report=new StringBuilder("\n");
    private final MessageDigest exchangeDigest=newDigest();
    private int calls, scored, correct;
    private static MessageDigest newDigest(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(Exception e){throw new AssertionError(e);}
    }
    private static String hex(byte[] bytes){
        StringBuilder s=new StringBuilder();
        for(byte b:bytes)s.append(String.format(java.util.Locale.ROOT,"%02x",b&255));
        return s.toString();
    }
    private static byte[] utf8(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static void require(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private Class<?> agent(String name)throws Exception{
        Class<?> type=Class.forName("app.kivio.agent."+name,true,release);
        require(type.getClassLoader()==release,"unexpected class source");
        return type;
    }
    private Constructor<?> ctor(String type,int size)throws Exception{
        for(Constructor<?> c:agent(type).getConstructors())if(c.getParameterCount()==size)return c;
        throw new NoSuchMethodException(type+" "+size);
    }
    private Object make(String type,Object... values)throws Exception{
        return ctor(type,values.length).newInstance(values);
    }
    private static Object call(Object receiver,String name,Object... values)throws Exception{
        for(Method m:receiver.getClass().getMethods())
            if(m.getName().equals(name)&&m.getParameterCount()==values.length)return m.invoke(receiver,values);
        throw new NoSuchMethodException(name);
    }
    @Override public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    @SuppressWarnings("deprecation")
    private void verify()throws Exception{
        require("ranchu".equals(Build.HARDWARE) && Build.VERSION.SDK_INT>=34 &&
            Build.SUPPORTED_ABIS.length>0 && "x86_64".equals(Build.SUPPORTED_ABIS[0]),"QA emulator only");
        require(SELF.equals(getContext().getPackageName()) && SELF.equals(getTargetContext().getPackageName()),
            "self instrumentation only");
        require(getTargetContext().checkSelfPermission("android.permission.INTERNET")==PackageManager.PERMISSION_DENIED,
            "fixture must have no network permission");
        PackageInfo info=getTargetContext().getPackageManager().getPackageInfo(APP,0);
        ApplicationInfo a=info.applicationInfo;
        require(APP.equals(info.packageName)&&APP.equals(a.packageName)&&(a.flags&ApplicationInfo.FLAG_DEBUGGABLE)==0,"release only");
        String file=a.sourceDir;
        require(file!=null&&file.startsWith("/data/app/")&&file.endsWith("/base.apk")&&!file.contains(".."),"unexpected base");
        MessageDigest hash=newDigest();
        try(FileInputStream input=new FileInputStream(file)){
            byte[] bytes=new byte[65536];
            for(int n;(n=input.read(bytes))!=-1;)hash.update(bytes,0,n);
        }
        String expected=args.getString("releaseSha256","");
        require(expected.matches("[0-9a-fA-F]{64}")&&expected.equalsIgnoreCase(hex(hash.digest())),"wrong release");
        release=new PathClassLoader(file,a.nativeLibraryDir+File.pathSeparator+file+"!/lib/x86_64",ClassLoader.getSystemClassLoader());
        run=args.getString("run","");
        require(run.matches("[0-9a-f]{24}"),"invalid run id");
        String mode=args.getString("mode","");
        require(mode.equals("export")||mode.equals("replay"),"expected export or replay");
        exporting=mode.equals("export");
        if(exporting){
            File directory=getTargetContext().getExternalFilesDir(null);
            require(directory!=null&&directory.getAbsolutePath().endsWith("/Android/data/"+SELF+"/files"),"fixture storage");
            target=new File(directory,run);
            require(target.mkdir(),"choose a fresh run");
        }
        report.append("Verified release SHA-256\n");
    }
    private static final class Mark {
        final Rect box;
        final String text;
        Mark(String s,Rect b){text=s;box=b;}
    }
    private Object label(Mark m)throws Exception{
        Rect r=m.box;
        return make("ContactSection$Label",m.text,X+r.left,Y+r.top,X+r.right,Y+r.bottom,false,false,false,"");
    }
    private final class Card implements AutoCloseable {
        final Bitmap image=Bitmap.createBitmap(W,H,Bitmap.Config.ARGB_8888);
        final Canvas canvas=new Canvas(image);
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        final List<Object> lines=new ArrayList<>();
        final boolean directImage;
        final String recipient;
        final int ink, muted, cut;
        final Object locator,reading,layout;
        Mark name,badge;
        Card(int scenario)throws Exception{
            directImage=scenario==4;
            ink=directImage?0xfff6f6fb:0xff20252c;
            muted=directImage?0xffb3b9c5:0xff697481;
            canvas.drawColor(directImage?0xff181b21:0xfffafbfc);
            text("最常使用",34,22,30,muted,true);
            switch(scenario){
                case 0:
                    recipient="初禾";
                    person("夏禾","好友",108,false);
                    person("L·初禾","联系人",288,true);
                    person("初阳","联系人",468,false);
                    break;
                case 1:
                    recipient="汀兰";
                    person("汀蓝","好友",108,false);
                    text("汀兰",148,288,44,ink,true);
                    text("若竹",454,288,44,ink,true);
                    text("联系人",454,351,31,muted,true);
                    person("归帆","联系人",468,false);
                    break;
                case 2:
                    recipient="南絮";
                    person("南絮","好友",108,true);
                    break;
                case 3:
                    recipient="月白";
                    person("月白","联系人",108,false);
                    person("月白","联系人",288,false);
                    person("月柏","好友",468,false);
                    break;
                case 4:
                    recipient="晴川";
                    person("青川","联系人",108,false);
                    person("晴川","联系人",288,true);
                    person("流萤","好友",468,false);
                    break;
                default:throw new AssertionError("invalid fixture");
            }
            int group=scenario==2?290:625;
            Mark heading=text("群聊",34,group,30,muted,true);
            cut=heading.box.bottom;
            text(HIDDEN+" · "+recipient+" (21人)",148,group+68,36,ink,true);
            text("包含："+recipient,148,group+122,26,muted,true);
            Object area=label(new Mark("",new Rect(0,0,W,H)));
            Object boundary=make("ContactSection$Boundary",label(heading),false);
            List<Object> sections=Collections.singletonList(boundary);
            reading=make("ScreenReading",W,H,lines,true);
            locator=make("ContactLocator",area,reading,sections);
            Object diag=make("ContactSection$Diagnostics",0,0,0,0);
            Object contents=make("ContactSection$Results",Collections.emptyList(),Collections.emptySet(),false,
                Collections.emptyList(),sections,diag);
            layout=make("ContactVisualRows",contents,area);
            require((boolean)call(locator,"getUsable")&&(boolean)call(locator,"getCanSee"),"unreadable fixture");
        }
        private void person(String person,String role,int top,boolean expected)throws Exception{
            pen.setColor(0xff698ba7);
            canvas.drawCircle(77,top+48,42,pen);
            Mark first=text(person,148,top,44,ink,true);
            Mark second=text(role,148,top+63,31,muted,true);
            if(expected){name=first;badge=second;}
        }
        private Mark text(String words,int x,int y,int size,int color,boolean observed)throws Exception{
            pen.setTextSize(size);pen.setColor(color);
            Rect r=new Rect();pen.getTextBounds(words,0,words.length(),r);
            int left=x-r.left,base=y-r.top;
            canvas.drawText(words,left,base,pen);
            r.offset(left,base);
            require(new Rect(0,0,W,H).contains(r)&&!r.isEmpty(),"synthetic line outside crop");
            if(observed&&!directImage)
                lines.add(make("ScreenLine",words,X+r.left,Y+r.top,X+r.right,Y+r.bottom));
            return new Mark(words,r);
        }
        @Override public void close(){image.recycle();}
    }
    private static void save(File parent,String file,byte[] data)throws Exception{
        require(parent.isDirectory()||parent.mkdirs(),"cannot create export");
        File path=new File(parent,file);
        require(path.createNewFile(),"refusing to replace previous export");
        try(FileOutputStream out=new FileOutputStream(path)){out.write(data);}
    }
    private void audit(String id,Card card,boolean image,JSONObject body)throws Exception{
        require(body.length()==3&&body.getString("model").equals("local")&&!body.getBoolean("stream"),"unexpected envelope");
        JSONArray messages=body.getJSONArray("messages");
        JSONObject s=messages.getJSONObject(0),u=messages.getJSONObject(1);
        require(messages.length()==2&&s.length()==2&&u.length()==2&&"system".equals(s.getString("role"))&&
            "user".equals(u.getString("role")),"unexpected roles");
        byte[] jpeg=null;
        String user;
        if(image){
            JSONArray parts=u.getJSONArray("content");
            require(parts.length()==2&&"text".equals(parts.getJSONObject(0).getString("type"))&&
                "image_url".equals(parts.getJSONObject(1).getString("type")),"expected one JPEG");
            user=parts.getJSONObject(0).getString("text");
            String data=parts.getJSONObject(1).getJSONObject("image_url").getString("url");
            String prefix="data:image/jpeg;base64,";
            require(data.startsWith(prefix),"expected inline JPEG");
            jpeg=Base64.decode(data.substring(prefix.length()),Base64.NO_WRAP);
            Bitmap decoded=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
            require(decoded!=null&&decoded.getWidth()==W&&decoded.getHeight()==H,"image changed dimensions");
            try{
                int[] row=new int[W];
                for(int y=card.cut+16;y<H;y++){
                    decoded.getPixels(row,0,W,0,y,W,1);
                    for(int p:row)require(Color.red(p)<=12&&Color.green(p)<=12&&Color.blue(p)<=12,"unmasked group");
                }
                if(card.name!=null){
                    Rect r=card.name.box;
                    int light=0,dark=0;
                    for(int y=r.top;y<r.bottom;y++)for(int x=r.left;x<r.right;x++){
                        int green=Color.green(decoded.getPixel(x,y));
                        if(green>185)light++;
                        if(green<102)dark++;
                    }
                    require(light>20&&dark>20,"masked personal name");
                }
            }finally{decoded.recycle();}
        }else{
            require(u.get("content") instanceof String,"text request contains media");
            user=u.getString("content");
        }
        String system=s.getString("content");
        JSONObject state=new JSONObject(user);
        require(state.length()==3&&state.getString("recipient").equals(card.recipient)&&state.getJSONArray("size").getInt(0)==W&&
            state.getJSONArray("size").getInt(1)==H,"unexpected observation");
        require(!user.contains(HIDDEN)&&!user.contains(SELF)&&!user.contains(id)&&!system.contains(id),"unexpected metadata");
        JSONArray ocr=state.getJSONArray("ocr");
        require(card.directImage==(ocr.length()==0),"missing or unexpected OCR");
        for(int i=0;i<ocr.length();i++){
            JSONArray line=ocr.getJSONArray(i);
            require(line.length()==5&&line.getInt(4)<=card.cut,"unmasked OCR");
        }
        byte[] raw=utf8(body.toString());
        exchangeDigest.update(utf8(id));
        exchangeDigest.update((byte)(image?1:0));
        exchangeDigest.update(newDigest().digest(raw));
        if(exporting){
            String scope=image&&!card.directImage?"followup":"public";
            File folder=new File(new File(target,scope),id);
            save(folder,"messages.json",utf8(new JSONObject().put("system",system).put("user",state).toString(2)));
            if(image)save(folder,"image.jpg",jpeg);
            save(new File(target,"wire"),id+(image?"-image.json":"-text.json"),raw);
        }
    }
    private Object invoke(String id,Card card,boolean image,String response)throws Exception{
        Constructor<?> c=ctor("AgentPlanner",2);
        Object blocked=Proxy.newProxyInstance(release,new Class<?>[]{c.getParameterTypes()[0]},(p,m,a)->{
            throw new AssertionError("no provider access");
        });
        JSONObject[] captured={null};
        Object exchange=Proxy.newProxyInstance(release,new Class<?>[]{c.getParameterTypes()[1]},(p,m,a)->{
            require(captured[0]==null&&a.length==1&&a[0] instanceof JSONObject,"invalid exchange");
            captured[0]=(JSONObject)a[0];
            JSONObject content=new JSONObject().put("role","assistant").put("content",response);
            return new JSONObject().put("choices",new JSONArray().put(new JSONObject().put("message",content)));
        });
        Object planner=c.newInstance(blocked,exchange);
        Object outcome=call(planner,"locateContact",new JSONObject().put("model","local"),card.locator,
            card.recipient,"",image?card.image:null);
        require(captured[0]!=null,"no exchange");
        calls++;
        audit(id,card,image,captured[0]);
        require(outcome.equals(call(card.locator,"decode",response,image)),"decode disagreed with planner");
        return outcome;
    }
    private static Rect bounds(Object label)throws Exception{
        return new Rect((int)call(label,"getLeft")-X,(int)call(label,"getTop")-Y,
            (int)call(label,"getRight")-X,(int)call(label,"getBottom")-Y);
    }
    private static boolean overlaps(Rect observed,Rect expected){
        Rect intersection=new Rect(observed);
        if(!intersection.intersect(expected))return false;
        int n=intersection.width()*intersection.height();
        return n*2>=Math.min(expected.width()*expected.height(),observed.width()*observed.height())&&
            observed.width()*observed.height()<=3*expected.width()*expected.height();
    }
    private static String type(Object answer)throws Exception{return (String)call(answer,"getType");}
    private String score(Card card,Object answer)throws Exception{
        Object pair=call(answer,"getPair");
        if(card.name==null)return pair==null&&"unknown".equals(type(answer))?"clear":"unexpected-selection";
        if(pair==null||!"choose".equals(type(answer)))return "no-selection";
        Object name=call(pair,"getName"),badge=call(pair,"getBadge");
        if(!card.name.text.equals(call(name,"getText"))||!card.badge.text.equals(call(badge,"getText")))return "wrong-text";
        int x=(int)call(pair,"getX")-X,y=(int)call(pair,"getY")-Y;
        Rect a=bounds(name),b=bounds(badge);
        if(!card.name.box.contains(x,y)||!card.badge.box.contains(b.centerX(),b.centerY())||
            !overlaps(a,card.name.box)||!overlaps(b,card.badge.box))return "wrong-region";
        if(!(boolean)call(card.layout,"standalone",pair,card.reading))return "unbound";
        return "hit="+x+","+y;
    }

    private static JSONArray normalized(Rect r){
        return new JSONArray().put(Math.round(r.left*1000f/W)).put(Math.round(r.top*1000f/H))
            .put(Math.round(r.right*1000f/W)).put(Math.round(r.bottom*1000f/H));
    }
    // Check the synthetic geometry independently of the blind result. This
    // control never enters the exchange, exported files or trial scores.
    private void checkGeometry(Card card)throws Exception{
        if(card.name==null)return;
        JSONObject box=new JSONObject().put("type","choose").put("name",card.name.text).put("badge",card.badge.text)
            .put("nameBox",normalized(card.name.box)).put("badgeBox",normalized(card.badge.box));
        require(score(card,call(card.locator,"decode",box.toString(),true)).startsWith("hit="),"reference geometry");
        if(!card.directImage){
            List<?> hints=(List<?>)call(card.locator,"getLines");
            int a=hints.indexOf(label(card.name)),b=hints.indexOf(label(card.badge));
            require(a>=0&&b>=0,"missing text reference");
            JSONObject text=new JSONObject().put("type","choose").put("nameLine",a+1).put("typeLine",b+1);
            require(score(card,call(card.locator,"decode",text.toString(),false)).startsWith("hit="),"reference lines");
        }
    }
    private static String received(JSONObject all,String id)throws Exception{
        Object v=all.get(id);
        require(v instanceof JSONObject||v instanceof String,"reply required");
        String value=v.toString();
        require(!value.trim().isEmpty()&&utf8(value).length<=2048,"empty or oversized reply");
        return value;
    }
    private void runCases()throws Exception{
        JSONObject first=new JSONObject(),extra=new JSONObject();
        if(!exporting){
            String encoded=args.getString("answers","");
            require(encoded.length()<=18000&&encoded.matches("[a-zA-Z0-9_-]+"),"invalid response envelope");
            String json=new String(Base64.decode(encoded,Base64.NO_WRAP|Base64.URL_SAFE|Base64.NO_PADDING),StandardCharsets.UTF_8);
            JSONObject batch=new JSONObject(json);
            first=batch.getJSONObject("first");
            extra=batch.getJSONObject("extra");
            require(batch.length()==2&&first.length()==5,"need exactly five replies");
        }
        Set<String> follow=new HashSet<>();
        List<Integer> order=new ArrayList<>(Arrays.asList(0,1,2,3,4));
        Collections.shuffle(order,new Random(Long.parseLong(run.substring(0,15),16)));
        for(int i=0;i<5;i++){
            String id=hex(newDigest().digest(utf8(run+"."+i))).substring(0,12);
            try(Card card=new Card(order.get(i))){
                checkGeometry(card);
                String original=exporting?NONE:received(first,id);
                Object result=invoke(id,card,card.directImage,original);
                boolean wants=!card.directImage&&type(result).equals("look");
                if(!card.directImage){
                    if(wants)follow.add(id);
                    Object vision=invoke(id,card,true,wants?received(extra,id):NONE);
                    if(wants)result=vision;
                }
                if(!exporting){
                    String outcome=score(card,result);
                    boolean ok=outcome.startsWith("hit=")||outcome.equals("clear");
                    scored++;
                    if(ok)correct++;
                    report.append("CASE ").append(id).append(" ").append(ok?"OK":"MISS")
                        .append(" decoded=").append(type(result)).append(" ").append(outcome)
                        .append(wants?" followup":"").append('\n');
                }
            }
        }
        require(extra.length()==follow.size(),"unexpected image reply");
        String digest=hex(exchangeDigest.digest());
        require(calls==9,"unexpected exchange count");
        report.append("REQUESTS ").append(digest).append('\n');
        if(exporting)report.append("EXPORTED ").append(run).append(" cards=5\n");
        else{
            require(digest.equals(args.getString("payloadSha256","")),"replay request bytes changed");
            report.append("SCORED ").append(run).append(" correct=").append(correct).append("/").append(scored).append('\n');
        }
    }
    @Override public void onStart(){
        Bundle out=new Bundle();
        boolean ok=false;
        try{
            verify();
            runCases();
            ok=true;
        }catch(Throwable t){
            report.append("BLIND ERROR\n").append(Log.getStackTraceString(t));
        }finally{
            out.putString("stream",report.toString());
            finish(ok?Activity.RESULT_OK:Activity.RESULT_CANCELED,out);
        }
    }
}
