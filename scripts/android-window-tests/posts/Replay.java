package app.kivio.qa62.posts;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import dalvik.system.PathClassLoader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.FutureTask;

import static app.kivio.qa62.posts.PostsActivity.*;

/** Self-instrumentation only. All observations and policies come from the installed release. */
public final class Replay extends Instrumentation {
    private static final String SELF="app.kivio.qa62.posts", APP="app.kivio.mobile.local";
    // Only a policy input. No intent, package lookup or accessibility action
    // is sent to X. Every real window and node must belong to SELF.
    private static final String SOCIAL_POLICY="com.twitter.android";
    private final StringBuilder report=new StringBuilder("\n");
    private PostsActivity screen;
    private UiAutomation ui;
    private ClassLoader release;
    private Object observer, posts, onGap;
    private Constructor<?> decisionConstructor, leaseConstructor;
    private Method inspect, dispatch;
    private int checks, snapshots, failures, callbacks, submissions;
    private interface Run { void test() throws Exception; }

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    @Override public void onStart() {
        Bundle result=new Bundle();
        boolean ok=false;
        try {
            equal(Build.HARDWARE,"ranchu","use only the dedicated QA emulator");
            equal(getTargetContext().getPackageName(),SELF,"instrument only our own package");
            loadRelease();
            ui=getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
            check(ui!=null,"instrumentation accessibility unavailable");
            AccessibilityServiceInfo cfg=ui.getServiceInfo();
            cfg.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            ui.setServiceInfo(cfg);
            screen=(PostsActivity)startActivitySync(new Intent(getTargetContext(),PostsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            settle();
            runTest("changed query blocks IME",this::changedQuery);
            runTest("real second window blocks IME",this::changedWindow);
            runTest("one native search, no replay",this::submitOnce);
            runTest("heading, profile, suggestions, empty, ad and reply rejected",this::negativePages);
            runTest("foreign, undated, stale and restricted results rejected",this::unrelatedPages);
            runTest("current topical body and timestamp verified twice",this::readBody);
            equal(submissions,1,"baseline native IME action count");
            equal(screen.submits,1,"baseline editor listener count");
            report.append("Single search IME=").append(submissions).append(" listener=").append(screen.submits)
                .append(" secondary=").append(screen.otherSubmits).append('\n');
            runTest("same editor, refined query after empty results, no replay",this::refineAfterEmpty);
            equal(submissions,3,"native IME action count");
            equal(screen.submits,3,"editor listener count");
            runTest("idless editor, IME search only",() -> focusedRefinement(Input.IME_ONLY));
            runTest("idless editor, text placeholder disappears",() -> focusedRefinement(Input.TEXT_HINT));
            runTest("idless editor, localized hint disappears",() -> focusedRefinement(Input.LOCALIZED_HINT));
            runTest("focus alone, existing text and competing editors cannot authorize writes",this::unsafeFocus);
            check(failures==0,"failed cases "+failures);
            equal(submissions,9,"baseline plus two searches per focused editor");
            equal(screen.submits,9,"one editor callback per IME action");
            equal(screen.otherSubmits,0,"foreign listener count");
            equal(screen.unexpected,0,"non-search editor actions");
            report.append("QA62 POSTS PASS: ").append(checks).append(" checks over ").append(snapshots)
                .append(" trees, IME=").append(submissions).append(" listener=").append(screen.submits)
                .append(" secondary=").append(screen.otherSubmits).append('\n');
            ok=true;
        } catch (Throwable t) {
            report.append("QA62 POSTS FAIL\n").append(Log.getStackTraceString(t));
        } finally {
            if (screen!=null) runOnMainSync(() -> { screen.closeWindow(); screen.finishAndRemoveTask(); });
            result.putString("stream",report.toString());
            finish(ok?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
        }
    }
    private void runTest(String name,Run run) {
        try {
            run.test();
            report.append("OK ").append(name).append('\n');
        } catch (Throwable t) {
            failures++;
            report.append("FAIL ").append(name).append('\n').append(Log.getStackTraceString(t));
        }
    }
    private void check(boolean b,String cause) { if (!b) throw new AssertionError(cause); checks++; }
    private void equal(Object real,Object wanted,String name) {
        check(Objects.equals(real,wanted),name+" expected "+wanted+" got "+real);
    }
    private Class<?> agent(String name) throws Exception {
        Class<?> c=Class.forName("app.kivio.agent."+name,true,release);
        check(c.getClassLoader()==release,"unexpected class origin for "+name);
        return c;
    }
    private static Method find(Class<?> type,String name,int count) throws Exception {
        for (Method m : type.getDeclaredMethods()) {
            if (m.getName().equals(name) && m.getParameterCount()==count) {
                m.setAccessible(true);
                return m;
            }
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
    @SuppressWarnings("deprecation")
    private void loadRelease() throws Exception {
        PackageInfo info=getTargetContext().getPackageManager().getPackageInfo(APP,0);
        equal(info.packageName,APP,"release package");
        report.append(APP).append(" installed build ").append(info.getLongVersionCode()).append('\n');
        release=new PathClassLoader(info.applicationInfo.sourceDir,ClassLoader.getSystemClassLoader());
        Class<?> service=agent("ClickService");
        // A local instance of the parser only. No service registration or device setting changes.
        FutureTask<Object> factory=new FutureTask<>(() -> constructor(service,0).newInstance());
        runOnMainSync(factory);
        observer=factory.get();
        inspect=find(service,"inspectTree",5);
        onGap=Proxy.newProxyInstance(release,new Class<?>[]{inspect.getParameterTypes()[3]},
            (p,m,x) -> { throw new AssertionError("unexpected fixture window gap"); });
        Class<?> lease=agent("SearchEdit");
        leaseConstructor=constructor(lease,0);
        decisionConstructor=constructor(agent("Decision"),5);
        dispatch=find(lease,"dispatch",5);
        posts=agent("PostEvidence").getField("INSTANCE").get(null);
    }
    private void settle() {
        waitForIdleSync();
        SystemClock.sleep(105);
        waitForIdleSync();
        ui.clearCache();
    }
    private void change(Runnable action) {
        runOnMainSync(action);
        settle();
    }
    private AccessibilityWindowInfo active() {
        for (int i=0;i<30;i++) {
            ui.clearCache();
            AccessibilityNodeInfo root=ui.getRootInActiveWindow();
            if (root!=null && SELF.equals(String.valueOf(root.getPackageName()))) {
                AccessibilityWindowInfo w=root.getWindow();
                if (w!=null && w.getId()==root.getWindowId() &&
                    w.getType()==AccessibilityWindowInfo.TYPE_APPLICATION && w.isFocused() && w.isActive()) return w;
            }
            SystemClock.sleep(50);
        }
        throw new AssertionError("no active, focused fixture window");
    }
    private void editors(AccessibilityNodeInfo node,List<AccessibilityNodeInfo> result) {
        if (node==null || !node.isVisibleToUser()) return;
        equal(String.valueOf(node.getPackageName()),SELF,"editor tree owner");
        if (node.isEditable() && node.isEnabled()) result.add(node);
        for (int i=0;i<node.getChildCount();i++) editors(node.getChild(i),result);
    }
    private static String value(AccessibilityNodeInfo node) {
        return node.isShowingHintText() || node.getText()==null?"":node.getText().toString();
    }
    private final class Frame {
        final Object page, field;
        final int windowId, id;
        final AccessibilityNodeInfo node;
        Frame() throws Exception { this(null); }
        Frame(Object lease) throws Exception {
            AccessibilityWindowInfo window=active();
            windowId=window.getId();
            Rect bounds=new Rect();
            window.getBoundsInScreen(bounds);
            Object focus=lease==null?null:call(lease,"focus");
            Object parsed=inspect.invoke(observer,window,SELF,bounds,onGap,focus);
            snapshots++;
            check(parsed!=null,"ClickService.inspectTree rejected fixture");
            Object observed=call(parsed,"getPage");
            equal(call(observed,"getApp"),SELF,"observed owner");
            equal(call(observed,"getWindow"),windowId,"window");
            equal(call(observed,"getBlocked"),false,"screen blocked");
            Object editor=null;
            for (Object n : (List<?>)call(observed,"getNodes")) {
                if ("search".equals(call(n,"getKind"))) {
                    check(editor==null,"duplicate search field");
                    editor=n;
                }
            }
            if (lease==null) {
                page=observed;
                field=editor;
                id=editor==null?-1:(Integer)call(field,"getId");
                node=editor==null?null:(AccessibilityNodeInfo)((Map<?,?>)call(parsed,"getTargets")).get(id);
                return;
            }

            // The fixture is deliberately not an approved public social app.
            // Inspect the actual tree first, then run the release's focused
            // classifier and SearchEdit against a separate X policy snapshot.
            // Never alter the Android package, allowlist, node or window.
            AccessibilityNodeInfo root=window.getRoot();
            check(root!=null && root.getWindowId()==windowId,"focused tree");
            node=root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            check(node!=null && node.isFocused() && node.isEditable() && node.isEnabled() &&
                node.isVisibleToUser() && !node.isPassword() && !node.isAccessibilityDataSensitive(),
                "expected a focused, visible native editor");
            equal(node.getWindowId(),windowId,"focus in inspected window");
            equal(String.valueOf(node.getPackageName()),SELF,"actual focused owner");
            equal(node.getViewIdResourceName(),null,"no resource ID");
            equal(String.valueOf(node.getClassName()),"android.widget.EditText","native editor role");
            check(node.getActionList().stream().anyMatch(a -> a.getId()==AccessibilityNodeInfo.ACTION_SET_TEXT),
                "editor is not writable");
            List<AccessibilityNodeInfo> inputs=new ArrayList<>();
            editors(root,inputs);
            check(inputs.contains(node),"input focus is in the visible tree");
            if (editor==null) {
                equal(call(observed,"getHasEditor"),true,"ordinary app must not recover an unlabelled field");
                String label=(String)call(observer,"focusedSearch",root,node,SOCIAL_POLICY,focus,false,null);
                if (label!=null) {
                    Rect box=new Rect();
                    node.getBoundsInScreen(box);
                    editor=constructor(agent("Control"),16).newInstance(1,label,"EditText","",false,
                        box.flattenToString(),"search",value(node),"",false,call(observer,"searchAction",node),
                        "","","",false,"");
                }
            } else {
                equal(((Map<?,?>)call(parsed,"getTargets")).get(call(editor,"getId")),node,"identified focus");
                check(node.getHintText()!=null,"ordinary app must require an explicit hint");
            }
            field=editor;
            id=field==null?-1:(Integer)call(field,"getId");
            boolean other=false, draft=false;
            for (AccessibilityNodeInfo input : inputs) if (field==null || !input.equals(node)) {
                other=true;
                draft|=!value(input).isEmpty();
            }
            List<?> controls=field==null?Collections.emptyList():Collections.singletonList(field);
            page=call(observed,"copy",SOCIAL_POLICY,windowId,controls,call(observed,"getText"),
                call(observed,"getBlocked"),call(observed,"getHeadings"),call(observed,"getFileMessage"),
                call(observed,"getMathInput"),call(observed,"getMathResult"),call(observed,"getIndicators"),
                call(observed,"getEntries"),call(observed,"getRows"),other,draft,call(observed,"getReadingRows"),
                call(observed,"getPositions"),call(observed,"getViewport"),call(observed,"getSelectedTabs"),
                call(observed,"getSearchFeedback"));
        }
        void expectSearch(String text) throws Exception {
            check(field!=null && node!=null,"no native search in ClickService. hasEditor="+call(page,"getHasEditor"));
            equal(call(field,"getContext"),text,"search value");
            equal(call(field,"getInCollection"),false,"search outside result rows");
            check(node.isEditable() && node.isFocused() && node.isEnabled(),"native editor not focused");
            equal(node.getPackageName().toString(),SELF,"search package");
        }
        Object action(String name,String text) throws Exception {
            return decisionConstructor.newInstance(name,id,text,"",Collections.emptyList());
        }
        String offered(Object lease) throws Exception {
            Object pageForPlanner=call(lease,"offer",page,GOAL);
            for (Object n : (List<?>)call(pageForPlanner,"getNodes")) {
                if (Objects.equals(call(n,"getId"),id)) return (String)call(n,"getKind");
            }
            return "";
        }
        void apply(Object lease,Object command,boolean expected) throws Exception {
            apply(lease,command,expected,TOPIC);
        }
        void apply(Object lease,Object command,boolean expected,String term) throws Exception {
            check(TOPIC.equals(term) || REFINED.equals(term),"only synthetic test queries");
            int previousCallbacks=callbacks;
            // dispatch consumes the old receipt before invoking perform.
            boolean replace=expected && REFINED.equals(term) && TOPIC.equals(value(node)) &&
                TOPIC.equals(screen.submitted) && (Boolean)call(lease,"confirmed",page,id,node) &&
                (Boolean)call(lease,"canRefine",page,GOAL);
            Object perform=Proxy.newProxyInstance(release,new Class<?>[]{dispatch.getParameterTypes()[4]},
                (proxy,method,args) -> {
                    callbacks++;
                    check(expected,"rejected command reached perform");
                    equal(active().getId(),windowId,"fresh active window");
                    check(node.refresh() && node.isEditable() && node.isFocused() && node.isEnabled() &&
                        node.getWindowId()==windowId && SELF.equals(node.getPackageName().toString()) &&
                        node.isVisibleToUser() && !node.isPassword() && !node.isAccessibilityDataSensitive(),
                        "fixture target no longer valid");
                    String kind=(String)call(command,"getType");
                    if ("type".equals(kind)) {
                        equal(call(command,"getValue"),term,"exact synthetic test query");
                        check(value(node).isEmpty() || replace && TOPIC.equals(value(node)),
                            "only a still-owned submitted query may be replaced");
                        Bundle input=new Bundle();
                        input.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,term);
                        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,input);
                    }
                    equal(kind,"tap","only a native named search is allowed");
                    equal(node.getText().toString(),term,"unchanged search term");
                    String key=(String)call(field,"getImeSearch");
                    check(key.equalsIgnoreCase("Search") || key.equals("搜索"),"missing exact native search label");
                    equal(call(observer,"searchAction",node),key,"live search action");
                    submissions++;
                    return node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
                });
            equal(dispatch.invoke(lease,page,command,GOAL,node,perform),expected,"SearchEdit.dispatch");
            equal(callbacks-previousCallbacks,expected?1:0,"native callback count");
            if (expected) settle();
        }
        void textIncludes(String text) throws Exception {
            List<?> visible=(List<?>)call(page,"getText");
            check(visible.contains(text),"missing visible text "+text+" from "+visible);
        }
        Map<?,?> found() throws Exception {
            Map<?,?> evidence=(Map<?,?>)call(posts,"evidence",page,GOAL,"");
            List<?> passages=(List<?>)call(posts,"passages",page,GOAL,"");
            equal(new java.util.ArrayList<>(evidence.keySet()),passages,"passage consistency");
            return evidence;
        }
    }

    private Object type() throws Exception {
        change(screen::resetSearch);
        Object lease=leaseConstructor.newInstance();
        Frame empty=new Frame();
        empty.expectSearch("");
        equal(empty.offered(lease),"search","empty editor offered for text");
        empty.apply(lease,empty.action("type",TOPIC),true);
        return lease;
    }
    private Frame typed(Object lease) throws Exception {
        Frame now=new Frame();
        now.expectSearch(TOPIC);
        String label=(String)call(now.field,"getImeSearch");
        check(!label.isEmpty(),"Android did not expose IME Search: "+now.node.getActionList());
        equal(now.offered(lease),"tap","named search button");
        return now;
    }
    private void changedQuery() throws Exception {
        Object lease=type();
        Frame filled=typed(lease);
        Object submit=filled.action("tap","");
        change(() -> screen.search.setText("Beta"));
        Frame edited=new Frame();
        edited.expectSearch("Beta");
        equal(edited.windowId,filled.windowId,"same window changed term");
        equal(edited.node,filled.node,"same native editor");
        edited.apply(lease,submit,false);
        equal(edited.offered(lease),"","changed text no search");
        equal(screen.submits,0,"no stale submit");
    }
    private void changedWindow() throws Exception {
        Object lease=type();
        Frame filled=typed(lease);
        Object submit=filled.action("tap","");
        try {
            change(screen::switchWindow);
            Frame second=new Frame();
            second.expectSearch(TOPIC);
            check(second.windowId!=filled.windowId,"expected a separate dialog window");
            check(!second.node.equals(filled.node),"expected a different native editor");
            second.apply(lease,submit,false);
            equal(second.offered(lease),"","foreign search hidden");
            equal(screen.otherSubmits,0,"foreign window submits");
        } finally { change(screen::closeWindow); }
    }
    private void submitOnce() throws Exception {
        Object lease=type();
        Frame filled=typed(lease);
        Object submit=filled.action("tap","");
        filled.textIncludes(SUGGESTION);
        check(filled.found().isEmpty(),"suggestion alone is not a result");
        filled.apply(lease,submit,true);
        equal(screen.submitted,TOPIC,"listener received search");
        equal(screen.submits,1,"single native IME receipt");
        Frame after=new Frame();
        after.textIncludes(EMPTY);
        after.expectSearch(TOPIC);
        equal(after.windowId,filled.windowId,"same submission window");
        equal(after.node,filled.node,"same submitted editor");
        after.apply(lease,submit,false);
        equal(after.offered(lease),"","spent button hidden");
        equal(screen.submits,1,"no IME replay");
    }
    private void refineAfterEmpty() throws Exception {
        int initialCallbacks=callbacks, initialActions=submissions, initialReceipts=screen.submits;
        Object lease=type();
        Frame first=typed(lease);
        Object submit=first.action("tap","");
        first.apply(lease,submit,true);
        equal(screen.submitted,TOPIC,"first search listener text");
        equal(screen.submits-initialReceipts,1,"first search receipt");
        Frame empty=new Frame();
        empty.expectSearch(TOPIC);
        empty.textIncludes(EMPTY);
        check(empty.found().isEmpty(),"empty results are not evidence");
        equal(empty.node,first.node,"original editor after first search");
        empty.apply(lease,submit,false);
        empty.apply(lease,empty.action("type",REFINED),false,REFINED);
        equal(screen.submits-initialReceipts,1,"no replay or overwrite on a populated fixture field");

        // This private fixture is not a supported social app. Its UI clears
        // its own value. Keep the same Android editor and SearchEdit instance.
        change(screen::resetSearch);
        Frame cleared=new Frame();
        cleared.expectSearch("");
        equal(cleared.node,first.node,"same editor after the app cleared it");
        equal(cleared.windowId,first.windowId,"same search window");
        equal(cleared.offered(lease),"search","new input offered");
        cleared.apply(lease,cleared.action("type",REFINED),true,REFINED);
        Frame refined=new Frame();
        refined.expectSearch(REFINED);
        equal(refined.node,first.node,"same editor for second search");
        equal(refined.id,first.id,"same control id");
        equal(refined.offered(lease),"tap","second named search offered");
        Object next=refined.action("tap","");
        Object navigation=agent("VisibleNavigation").getField("INSTANCE").get(null);
        equal(call(first.page,"getActionState"),call(refined.page,"getActionState"),"identical search layout");
        Object firstRoute=call(navigation,"routeState",first.page,submit,GOAL,null);
        Object nextRoute=call(navigation,"routeState",refined.page,next,GOAL,null);
        check(!Objects.equals(firstRoute,nextRoute),"new query must be a distinct IME route on the same layout");
        refined.apply(lease,next,true,REFINED);
        equal(screen.submitted,REFINED,"refined search listener text");
        Frame found=new Frame();
        found.expectSearch(REFINED);
        equal(found.node,first.node,"original editor after second search");
        found.textIncludes(screen.post);
        equal(found.found(),Collections.singletonMap(screen.post,"2h"),"refined search produced topical evidence");
        found.apply(lease,next,false,REFINED);
        equal(found.offered(lease),"","second search key spent");
        equal(callbacks-initialCallbacks,4,"exactly two input and two IME callbacks");
        equal(submissions-initialActions,2,"one IME action per query");
        equal(screen.submits-initialReceipts,2,"one editor receipt per query");
        report.append("Same editor refinement IME=").append(submissions-initialActions)
            .append(" listener=").append(screen.submits-initialReceipts).append(" secondary=")
            .append(screen.otherSubmits).append('\n');
    }
    private Object focusCase(Input mode,String initial,boolean ambiguous) throws Exception {
        change(() -> screen.focusCase(mode,initial,ambiguous));
        runOnMainSync(() -> {
            check(screen.search.hasFocus() && screen.search.isCursorVisible(),"visible input cursor");
            equal(screen.search.getSelectionStart(),initial.length(),"caret position");
            equal(screen.search.getSelectionEnd(),initial.length(),"collapsed caret");
            equal(screen.search.getId(),android.view.View.NO_ID,"no fixture view ID");
        });
        return leaseConstructor.newInstance();
    }
    private void focusedRefinement(Input mode) throws Exception {
        int actions=submissions, receipts=screen.submits, before=callbacks;
        Object lease=focusCase(mode,"",false);
        Frame initial=new Frame(lease);
        initial.expectSearch("");
        equal(call(initial.field,"getKey"),"","no stable search key");
        if (mode==Input.IME_ONLY) {
            equal(initial.node.getHintText(),null,"no initial hint");
            check(!initial.node.isShowingHintText(),"IME only must not depend on a placeholder");
            check(!((String)call(initial.field,"getImeSearch")).isEmpty(),"missing IME search metadata");
        } else {
            check(initial.node.isShowingHintText(),"Android hint state");
            equal(String.valueOf(initial.node.getText()),mode==Input.TEXT_HINT?"Search X":"搜索","visible placeholder");
            equal(initial.node.getHintText()==null,mode==Input.TEXT_HINT,"separate native hint");
            equal(call(initial.field,"getImeSearch"),"","placeholder alone identifies the search");
        }
        equal(initial.offered(lease),"search","initial search edit");
        initial.apply(lease,initial.action("type",TOPIC),true);
        Frame filled=new Frame(lease);
        filled.expectSearch(TOPIC);
        equal(filled.node,initial.node,"same native identity after first edit");
        equal(call(filled.field,"getLabel"),call(initial.field,"getLabel"),"preserve the original editor label");
        check(!filled.node.isShowingHintText() && filled.node.getHintText()==null,"the hint must disappear");
        equal(call(lease,"confirmed",filled.page,filled.id,filled.node),true,"same-editor write receipt");
        if (mode!=Input.IME_ONLY) {
            Frame foreign=new Frame(leaseConstructor.newInstance());
            equal(foreign.field,null,"no capability from text alone");
            equal(call(foreign.page,"getHasDraft"),true,"unowned value is protected");
            equal(filled.offered(lease),"","do not offer unnamed Enter");
            change(screen::revealSearchKey);
        }
        Frame named=new Frame(lease);
        named.expectSearch(TOPIC);
        equal(named.offered(lease),"tap","native IME Search offered");
        named.apply(lease,named.action("tap",""),true);
        equal(screen.submitted,TOPIC,"first focused search submitted");
        equal(screen.submits-receipts,1,"first listener receipt");
        Frame empty=new Frame(lease);
        empty.textIncludes(EMPTY);
        empty.expectSearch(TOPIC);
        equal(empty.node,initial.node,"empty results retained the same native editor");
        equal(empty.offered(lease),"search","spent search can be refined");
        equal(call(lease,"canRefine",empty.page,GOAL),true,"only own submitted text may be replaced");
        empty.apply(lease,empty.action("type",REFINED),true,REFINED);
        Frame refined=new Frame(lease);
        refined.expectSearch(REFINED);
        equal(refined.offered(lease),"tap","second search key is owned");
        Object next=refined.action("tap","");
        refined.apply(lease,next,true,REFINED);
        Frame result=new Frame(lease);
        result.expectSearch(REFINED);
        result.textIncludes(screen.post);
        equal(screen.submitted,REFINED,"refined text reached listener");
        result.apply(lease,next,false,REFINED);
        equal(submissions-actions,2,"no duplicate IME action");
        equal(screen.submits-receipts,2,"exactly two search callbacks");
        equal(callbacks-before,4,"exactly two edits and two IME actions");
        report.append("Native SELF + X policy ").append(mode).append(" IME=2 listener=2\n");
    }
    private void unsafeFocus() throws Exception {
        int before=callbacks, count=screen.submits;
        Object lease=focusCase(Input.UNLABELED,"",false);
        Frame bare=new Frame(lease);
        equal(bare.field,null,"an input cursor alone is insufficient");
        bare.apply(lease,bare.action("type",TOPIC),false);
        lease=focusCase(Input.IME_ONLY,"Unknown draft",false);
        Frame draft=new Frame(lease);
        draft.expectSearch("Unknown draft");
        equal(draft.offered(lease),"","an unrelated existing value must not be offered");
        draft.apply(lease,draft.action("type",TOPIC),false);
        draft.apply(lease,draft.action("tap",""),false);
        runOnMainSync(() -> equal(screen.search.getText().toString(),"Unknown draft","no draft overwritten"));
        lease=focusCase(Input.IME_ONLY,"",true);
        Frame ambiguous=new Frame(lease);
        ambiguous.expectSearch("");
        equal(call(ambiguous.page,"getHasEditor"),true,"other visible editor");
        equal(call(ambiguous.page,"getHasDraft"),true,"second draft detected");
        equal(ambiguous.offered(lease),"","ambiguous editor hidden");
        ambiguous.apply(lease,ambiguous.action("type",TOPIC),false);
        runOnMainSync(() -> {
            equal(screen.search.getText().length(),0,"no text written to primary");
            equal(screen.other.getText().toString(),"Unrelated draft","no text written to other editor");
        });
        equal(callbacks,before,"unsafe inputs must not dispatch");
        lease=focusCase(Input.TEXT_HINT,"",false);
        Frame own=new Frame(lease);
        own.expectSearch("");
        own.apply(lease,own.action("type",TOPIC),true);
        Frame verified=new Frame(lease);
        verified.expectSearch(TOPIC);
        change(() -> screen.search.setText("Changed elsewhere"));
        Frame changed=new Frame(lease);
        equal(changed.field,null,"stale receipt cannot recover edited text");
        changed.apply(lease,verified.action("type",REFINED),false,REFINED);
        equal(callbacks-before,1,"only the initial valid edit ran");
        equal(screen.submits,count,"no unverified search submitted");
    }
    private void rejected(String text,boolean heading) throws Exception {
        change(() -> screen.showResults(text,heading));
        Frame frame=new Frame();
        frame.textIncludes(text);
        equal(((java.util.Set<?>)call(frame.page,"getHeadings")).contains(text),heading,"heading semantics");
        equal(frame.found(),Collections.emptyMap(),"reject "+text);
    }
    private void negativePages() throws Exception {
        rejected(TITLE,true);
        rejected(PROFILE,false);
        rejected(SUGGESTION,false);
        rejected(EMPTY,false);
        rejected(AD,false);
        rejected(REPLY,false);
    }
    private void unrelatedPages() throws Exception {
        rejected(OTHER,false);
        rejected(UNDATED,false);
        rejected("@Acme · 2020-01-02 · Acme 浏览器新增了离线阅读和分组标签页",false);
        rejected(LOGIN,false);
    }
    private void readBody() throws Exception {
        change(screen::showPost);
        Frame current=new Frame();
        current.textIncludes(OTHER);
        current.textIncludes(screen.post);
        Map<?,?> got=current.found();
        equal(got,Collections.singletonMap(screen.post,"2h"),"only current matching post");
        Frame fresh=new Frame();
        equal(fresh.windowId,current.windowId,"post window");
        equal(fresh.found(),got,"same visible evidence on a fresh read");
        report.append("Observed synthetic evidence ").append(got).append('\n');
        rejected(EMPTY,false);
    }
}
