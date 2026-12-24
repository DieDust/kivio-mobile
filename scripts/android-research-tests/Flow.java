package app.kivio.qa.research;

import static app.kivio.qa.research.Replay.check;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** Only the engine and handler are local. All decisions and receipts live in the supplied build. */
final class Flow {
    static final String FIRST="Ardia latest version", NEXT="Ardia release notes", APP="com.twitter.android";
    static final String[] QUERIES={FIRST,NEXT,"Ardia 更新日志"};
    final ClassLoader loader;
    final StringBuilder log;
    final Class<?> fn0,fn1;
    final Object unit,denied;
    Object hit;

    Flow(ClassLoader loader,StringBuilder log)throws Exception{
        this.loader=loader; this.log=log;
        // R8 can rename Function0, so take both callback types from the installed API.
        fn0=method(type("DeviceResearch"),"observe",1).getParameterTypes()[0];
        fn1=method(type("TaskResearch"),"detach",1).getParameterTypes()[0];
        unit=Class.forName("kotlin.Unit",true,loader).getField("INSTANCE").get(null);
        denied=type("PublicLookup$PostAccess").getField("DENIED").get(null);
    }
    void ok(String msg){log.append("OK ").append(msg).append('\n');}
    Class<?> type(String name)throws Exception{
        Class<?> t=Class.forName("app.kivio.agent."+name,true,loader);
        check(t.getClassLoader()==loader,"wrong classloader "+name);
        return t;
    }
    static Method method(Class<?> t,String name,int count)throws Exception{
        Method found=null;
        for(Method m:t.getMethods())if(m.getName().equals(name)&&m.getParameterCount()==count){
            check(found==null,"ambiguous method "+name);
            found=m;
        }
        if(found==null)throw new NoSuchMethodException(t+"."+name+"/"+count);
        return found;
    }
    static Object call(Object o,String name,Object... a)throws Exception{
        return method(o.getClass(),name,a.length).invoke(o,a);
    }
    Object make(String name,Object... a)throws Exception{
        Constructor<?> found=null;
        for(Constructor<?> c:type(name).getConstructors())if(c.getParameterCount()==a.length){
            check(found==null,"ambiguous constructor "+name);
            found=c;
        }
        if(found==null)throw new NoSuchMethodException(name+"/"+a.length);
        return found.newInstance(a);
    }
    Object singleton(String name)throws Exception{return type(name).getField("INSTANCE").get(null);}
    Object callback(Class<?> t,Consumer<Object> action){
        return Proxy.newProxyInstance(loader,new Class<?>[]{t},(p,m,a)->{
            check(m.getName().equals("invoke"),"unexpected callback "+m);
            action.accept(a==null||a.length==0?null:a[0]);
            return unit;
        });
    }
    private static String error(Object agent,String method,long id,String raw)throws Exception{
        Method call=agent.getClass().getMethod(method,long.class,String.class);
        JSONObject result=new JSONObject((String)call.invoke(agent,id,raw));
        check(result.length()==1 && result.has("error"),"unexpected response "+method);
        return result.getString("error");
    }
    private void jni()throws Exception{
        Object agent=singleton("NativeAgent");
        Class<?> t=agent.getClass();
        check((boolean)t.getMethod("getAvailable").invoke(agent),"System.loadLibrary");
        Method prepare=t.getMethod("prepareResearch"),stop=t.getMethod("stopResearch",long.class);
        Method foreground=t.getMethod("prepareDecision"),scheduled=t.getMethod("prepareScheduledDecision");
        Method stopDecision=t.getMethod("stopDecision",long.class);
        long phone=(long)foreground.invoke(agent),timer=(long)scheduled.invoke(agent);
        long old=(long)prepare.invoke(agent),other=(long)prepare.invoke(agent);
        check(phone>0 && timer<0 && old>0 && other>0 && other!=old && old!=phone && other!=phone,"ID namespaces");
        // The invalid URL fails during parsing, before even constructing an HTTP client.
        String raw=new JSONObject().put("provider",new JSONObject().put("endpoint",":invalid")
            .put("key","").put("model","offline-probe")).put("system","Check").put("input","Public release notes").toString();
        stop.invoke(agent,old);
        stop.invoke(agent,old);
        check("cancelled".equals(error(agent,"research",old,raw)),"cancel before worker");
        long newer=(long)prepare.invoke(agent);
        check(newer!=old && newer!=other,"fresh generation");
        stop.invoke(agent,old);
        stop.invoke(agent,phone);
        stop.invoke(agent,timer);
        stopDecision.invoke(agent,newer);
        ExecutorService pool=Executors.newFixedThreadPool(4);
        try{
            CountDownLatch start=new CountDownLatch(1);
            Future<String> a=pool.submit(()->{start.await();return error(agent,"research",other,raw);});
            Future<String> b=pool.submit(()->{start.await();return error(agent,"research",newer,raw);});
            Future<String> c=pool.submit(()->{start.await();return error(agent,"decide",phone,raw);});
            Future<String> d=pool.submit(()->{start.await();return error(agent,"plan",timer,raw);});
            start.countDown();
            check("request".equals(a.get(10,TimeUnit.SECONDS)),"other child affected");
            check("request".equals(b.get(10,TimeUnit.SECONDS)),"next child affected");
            check("请检查模型地址".equals(c.get(10,TimeUnit.SECONDS)),"phone not live");
            check("request".equals(d.get(10,TimeUnit.SECONDS)),"scheduler not live");
        }finally{
            pool.shutdownNow();
        }
        check("cancelled".equals(error(agent,"research",other,raw)),"reused completed handle");
        check("cancelled".equals(error(agent,"research",newer,raw)),"reused next generation");
        long broken=(long)prepare.invoke(agent);
        check("request".equals(error(agent,"research",broken,"{")),"malformed input");
        check("cancelled".equals(error(agent,"research",broken,raw)),"leaked malformed handle");
        stop.invoke(agent,other);
        stop.invoke(agent,newer);
        stopDecision.invoke(agent,phone);
        stopDecision.invoke(agent,timer);
        ok("JNI prepareResearch research stopResearch isolated cancelled one-shot malformed phone scheduled");
    }

    private void publicQuery()throws Exception{
        Object query=singleton("PublicQuery");
        for(String goal:new String[]{"帮我看看ardia更新到什么版本了，网上搜一下，还有x上找一下",
                "帮我看看 Ardia 更新到什么版本了，网上搜一下，还有 X 上找一下"}){
            for(String term:new String[]{FIRST,NEXT,"Ardia update","Ardia 更新 版本","\"ardia\" (release OR update) lang:en"})
                check((boolean)call(query,"allowed",APP,goal,term),"rejected "+term);
            for(String term:new String[]{"Other release","Ardia 密码","Ardia 123456789","Ardia\npost"})
                check(!(boolean)call(query,"allowed",APP,goal,term),"unsafe "+term);
        }
        check((boolean)call(query,"allowed",APP,"查飞书的版本","飞书 更新日志"),"Han search");
        ok("PublicQuery Android regex Latin Han operators privacy");
    }

    private void document()throws Exception{
        // Synthetic changelog. Newer nightly builds precede stable, with an unrelated engine version in the prose.
        String html="<title>Ardia release notes · newest first</title><main>"
            +"<h1>Ardia release notes: What’s new</h1><div><a>Latest release 0.2.52</a></div>"
            +"<aside><ul><li><a>0.2.53-nightly.1<span>Dec 20</span></a></li><li>0.2.51</li></ul></aside>"
            +"<h2>Ardia 0.2.53-nightly.9: Preview build.</h2><p>Experimental changes.</p>"
            +"<h2>Ardia 0.2.53-nightly.8: An earlier preview.</h2>"
            +"<h2>Ardia <span>0.2.52</span>: Stable release.</h2>"
            +"<h3>New</h3><p>Ardia adds a winter look. Chromium 144.0.5 is included.</p>"
            +"<h2>Ardia 0.2.51</h2><p>Previous release.</p></main>";
        Object doc=singleton("PublicDocument");
        Object teaser=make("PublicHit",NEXT,"https://ardia.dev/release-notes/","Old 0.2.50","",null);
        List<?> targets=(List<?>)call(doc,"targets",NEXT,Collections.singletonList(teaser));
        check(targets.size()==1,"official document target");
        Object read=call(doc,"read",targets.get(0),html,NEXT,true);
        check(read!=null&&(boolean)call(read,"getCurrent"),"current marker missed");
        hit=call(read,"getHit");
        String body=(String)call(hit,"getBody");
        check("0.2.52".equals(call(hit,"getCurrentVersion"))&&body.contains("winter look")&&body.contains("144.0.5")
            &&!body.contains("nightly")&&!body.contains("0.2.51")&&!body.contains("0.2.50"),"wrong release "+body);
        Object page=make("PublicPage","网页",FIRST,Collections.singletonList(hit),"");
        Object publisher=call(type("CatalogEvidence").getField("Companion").get(null),"from",page);
        check(publisher!=null && "PUBLISHER".equals(call(publisher,"getChannel").toString())
            && "0.2.52".equals(call(publisher,"getVersion")),"typed publisher evidence missing");
        ok("PublicDocument stable marker nightly sidebar dependency");
    }

    private void review()throws Exception{
        Object review=singleton("ResearchReview");
        String quote="Ardia v2.10.3-beta.4 now supports dark pages.";
        Object item=make("PublicHit","Ardia preview","https://ardia.dev/releases","Old v0.0.1",quote);
        Object input=make("PublicLookup$Query","网页",FIRST,true,denied);
        Object body=make("PublicPage","网页",FIRST,Collections.singletonList(item),"");
        Object empty=make("PublicPage","网页",FIRST,Collections.emptyList(),"");
        String wire=(String)call(review,"input",input,body,true);
        check(new JSONObject(wire).getBoolean("canVerify")&&!wire.contains("https")&&!wire.contains("Old"),"body evidence");
        JSONObject answer=new JSONObject().put("source",1).put("quote",quote).put("answer","v2.10.3-beta.4");
        check(call(review,"accept",input,body,true,answer.toString())!=null,"valid beta quote");
        check(call(review,"accept",input,body,true,answer.put("answer","v2.10.3").toString())==null,"lost prerelease");
        JSONObject next=new JSONObject().put("retry",true);
        Object retry=call(review,"refine",input,empty,next.put("query",NEXT).toString());
        check(retry!=null&&(boolean)call(retry,"getLatest")&&denied==call(retry,"getPosts"),"changed scope");
        Object blocked=make("PublicPage","网页",FIRST,Collections.emptyList(),"访问受限");
        check("BLOCKED".equals(new JSONObject((String)call(review,"input",input,blocked,true)).getString("outcome"))
            &&call(review,"refine",input,blocked,next.toString())==null,"denied provider treated as no hits");
        for(String invalid:new String[]{FIRST,"Ardia X","Ardia 9.9.9","Ardia 密码","Unknown release"})
            check(call(review,"refine",input,empty,next.put("query",invalid).toString())==null,"unsafe refinement");
        String han="飞书 版本号";
        check(call(review,"refine",make("PublicLookup$Query","网页",han,false,denied),
            make("PublicPage","网页",han,Collections.emptyList(),""),next.put("query","飞书 更新日志").toString())!=null,"Han replan");
        ok("ResearchReview Android regex quote prerelease retry scope");
    }

    private final class Turn implements InvocationHandler {
        final BlockingQueue<Object> queue=new LinkedBlockingQueue<>();
        final AtomicInteger calls=new AtomicInteger(),reviews=new AtomicInteger(),stops=new AtomicInteger();
        final List<Object> receipts=new ArrayList<>();
        final Object child,display,values;
        final int misses;
        int paints;
        volatile Throwable fault;

        Turn(int misses)throws Exception{
            this.misses=misses;
            Object engine=Proxy.newProxyInstance(loader,new Class<?>[]{type("TaskResearch$Engine")},this);
            List<?> queries=Collections.singletonList(make("PublicLookup$Query","网页",FIRST,true,denied));
            child=make("TaskResearch",queries,true,engine,callback(fn1,queue::add),30000L);
            Object waiting=call(type("TaskSources").getField("Companion").get(null),"waiting",queries);
            Object goal=make("OnScreenGoal",make("TargetApp",APP,"X",false),"inspect","查阅",null,"核对 Ardia 版本",null);
            values=make("VisibleResults",Collections.singletonList(goal),call(waiting,"bind",child));
            display=call(values,"getResearch");
            check((boolean)call(display,"getParallel")&&"0/2".equals(call(values,"getProgress")),"initial state");
            call(child,"start");
        }
        public Object invoke(Object proxy,Method m,Object[] a)throws Throwable{
            // Production intentionally catches worker errors. Retain any failure for the test thread.
            try{
                switch(m.getName()){
                    case "search":
                        List<?> qs=(List<?>)a[0];
                        int n=calls.incrementAndGet();
                        check(qs.size()==1&&n<=misses+1,"duplicate query");
                        Object q=qs.get(0);
                        String term=QUERIES[n-1];
                        check(term.equals(call(q,"getText"))&&"网页".equals(call(q,"getSource"))
                            &&call(q,"getPosts")==denied&&(boolean)call(q,"getLatest"),"query scope");
                        List<?> hits=n<=misses?Collections.emptyList():Collections.singletonList(hit);
                        return Collections.singletonList(make("PublicPage","网页",term,hits,""));
                    case "review":
                        JSONObject input=new JSONObject((String)a[0]);
                        int round=reviews.incrementAndGet();
                        // A typed publisher record already proves the exact version.
                        // Only an empty fetch should spend a model call to replan.
                        check(round<=misses&&!input.getBoolean("canVerify"),"unexpected review of a resolved page");
                        check("NO_HITS".equals(input.getString("outcome"))&&
                            QUERIES[round-1].equals(input.getString("query")),"missing tool outcome");
                        if(round>1)check(FIRST.equals(input.getJSONArray("previous").getString(0))&&
                            "NO_HITS".equals(input.getJSONArray("outcomes").getString(0)),"lost first attempt");
                        return new JSONObject().put("retry",true).put("query",QUERIES[round]).toString();
                    case "cancel": stops.incrementAndGet();return null;
                    case "performance": return null;
                    default: throw new AssertionError("unexpected engine method "+m);
                }
            }catch(Throwable t){fault=t;throw t;}
        }
        Object next()throws Exception{
            Object task=queue.poll(8,TimeUnit.SECONDS);
            if(fault!=null)throw new AssertionError(fault);
            check(fn0.isInstance(task),"missing handler callback");
            return task;
        }
        void deliver(Object task)throws Exception{fn0.getMethod("invoke").invoke(task);}
        void observe()throws Exception{call(display,"observe",callback(fn0,x->paints++));}
        void join(boolean cancel)throws Exception{
            check(call(display,"detach",cancel)==child&&call(display,"detach",true)==null,"device detach");
            check((boolean)call(child,"detach",callback(fn1,receipts::add)),"host detach");
            check(!(boolean)call(child,"detach",callback(fn1,receipts::add)),"duplicate receipt");
        }
        void verify(int updates,boolean cancelled,boolean verified)throws Exception{
            if(fault!=null)throw new AssertionError(fault);
            boolean pending=(boolean)call(child,"getPending"),stopped=(boolean)call(child,"getCancelled");
            check(!pending&&stopped==cancelled,"final state pending="+pending+" cancelled="+stopped+
                  " queued="+queue.size()+" receipts="+receipts.size());
            check(receipts.size()==1&&receipts.get(0)==call(child,"getCurrent")&&paints==updates,"late callback");
            check(calls.get()==misses+1&&reviews.get()==misses&&stops.get()==1&&queue.isEmpty(),
                  "unexpected work for misses="+misses+" searches="+calls.get()+" reviews="+reviews.get()+
                  " stops="+stops.get()+" queued="+queue.size());
            JSONArray events=(JSONArray)call(child,"takeEvents");
            check(events.length()==1&&((JSONArray)call(child,"takeEvents")).length()==0,"trace replay");
            JSONObject event=events.getJSONObject(0);
            check("search".equals(event.getString("kind"))&&"网页".equals(event.getString("target"))&&
                  (verified?"done":"failed").equals(event.getString("state"))&&
                  event.getInt("count")== (verified?1:0),"inconsistent search receipt");
            if(verified){
                JSONArray terms=event.getJSONArray("queries");
                check(terms.length()==calls.get(),"incorrect actual query count");
                for(int i=0;i<terms.length();i++)check(QUERIES[i].equals(terms.getString(i)),"incorrect actual query order");
            }else check(!event.has("queries")&&!event.has("links"),"late data in cancelled receipt");
        }
        void steps(boolean done)throws Exception{
            Object result=receipts.get(0);
            JSONArray rows=(JSONArray)call(result,"steps",call(values,"deviceSteps"),false);
            check(rows.length()==2&&"done".equals(rows.getJSONObject(0).getString("state"))
                &&(done?"done":"pending").equals(rows.getJSONObject(1).getString("state")),"mixed steps "+rows);
            String phone=(String)call(values,"deviceText",done?null:"display unavailable");
            String text=(String)call(result,"report",phone,false);
            check(text.contains(done?"X verified":"display unavailable")&&text.contains("当前版本 0.2.52")
                &&!text.contains("nightly")&&!text.contains("Old 0.2.50"),"mixed report "+text);
        }
    }
    void run()throws Exception{
        jni();
        publicQuery();
        review();
        document();

        for(int misses:new int[]{1,2}){
            Turn failed=new Turn(misses);
            failed.observe();
            Object first=failed.next();
            failed.join(false);
            check(failed.receipts.isEmpty()&&failed.stops.get()==0,"premature finish");
            failed.deliver(first);failed.deliver(failed.next());
            failed.verify(0,false,true);failed.steps(false);
        }
        ok("Device-first failure retry web-done phone-pending once");

        Turn web=new Turn(0);
        web.deliver(web.next());web.deliver(web.next());
        web.observe();call(web.child,"start");
        check("1/2".equals(call(web.values,"getProgress"))&&!(boolean)call(web.values,"getComplete"),"web claimed device");
        call(web.values,"add","X verified",true);
        check((boolean)call(web.values,"getComplete")&&"2/2".equals(call(web.values,"getProgress")),"phone incomplete");
        web.join(false);web.verify(1,false,true);web.steps(true);
        ok("Web-first no-repeat independent phone completion once");

        for(boolean partial:new boolean[]{false,true}){
            Turn stop=new Turn(0);
            stop.observe();
            Object initial=stop.next(),late=stop.next();
            if(partial)stop.deliver(initial);
            stop.join(true);
            Object saved=call(stop.child,"getCurrent");
            if(!partial)stop.deliver(initial);
            stop.deliver(late);call(stop.child,"cancel");call(stop.child,"start");
            check(saved==call(stop.child,"getCurrent")&&(boolean)call(saved,"getVerified")==partial,"lost or late evidence");
            stop.verify(0,true,partial);
        }
        ok("Cancel before-first and after-first late deliveries suppressed");
    }
}
