package app.kivio.qa62.entry;

import android.app.Activity;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** All controls and contacts are synthetic. No composer, transport or send capability. */
public final class EntryActivity extends Activity {
    static final String PERSON="清禾", SCOPE="搜索好友/群聊/聊天记录";
    enum Home { LOADING, FIXED, SCROLL, TABS, DIRECTORY, GROUP, ADD, SHARED, CHAT }
    volatile int tabClicks, searchClicks, textChanges, unsafeClicks;
    volatile String stage="";
    private int generation;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        start(Home.LOADING);
    }
    private int dp(int n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout column() {
        LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }
    private LinearLayout screen(String name) {
        generation++;
        stage=name;
        LinearLayout page=column();
        page.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        page.setFocusableInTouchMode(true);
        setContentView(page);
        page.requestFocus();
        return page;
    }
    private void later(View anchor,int delay,Runnable change) {
        int stamp=generation;
        anchor.postDelayed(() -> { if (stamp==generation) change.run(); },delay);
    }
    private TextView label(String text) {
        TextView v=new TextView(this);
        v.setText(text);
        v.setTextSize(16);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setSingleLine(true);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return v;
    }
    private FrameLayout button(Runnable listener) {
        FrameLayout parent=new FrameLayout(this);
        parent.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        parent.setOnClickListener(v -> listener.run());
        return parent;
    }
    private ImageView icon(String description) {
        ImageView glyph=new ImageView(this);
        glyph.setImageResource(android.R.drawable.ic_menu_search);
        glyph.setContentDescription(description);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return glyph;
    }
    private FrameLayout searchBar(boolean words) {
        FrameLayout bar=button(() -> {
            searchClicks++;
            LinearLayout next=screen("opening-search");
            next.addView(label("正在打开…"),-1,dp(40));
            later(next,160,this::search);
        });
        bar.setBackgroundColor(0xffeeeeee);
        if (words) {
            TextView word=label("搜索");
            word.setGravity(Gravity.CENTER);
            bar.addView(word,new FrameLayout.LayoutParams(-1,-1));
        } else bar.addView(icon(SCOPE),new FrameLayout.LayoutParams(dp(30),dp(30),Gravity.CENTER));
        return bar;
    }
    private void tabs(LinearLayout page,boolean contacts) {
        LinearLayout row=new LinearLayout(this);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        for (String title : new String[]{"消息","联系人","动态"}) {
            boolean selected=title.equals(contacts?"联系人":"消息");
            FrameLayout cell=button(() -> {
                if (contacts || !title.equals("联系人")) { unsafeClicks++; return; }
                tabClicks++;
                LinearLayout next=screen("switching-tab");
                next.addView(label("正在载入…"),-1,dp(48));
                later(next,165,() -> home(Home.DIRECTORY));
            });
            TextView caption=label(title);
            caption.setGravity(Gravity.CENTER);
            cell.addView(caption,new FrameLayout.LayoutParams(-1,-1));
            cell.setSelected(selected);
            caption.setSelected(selected);
            row.addView(cell,new LinearLayout.LayoutParams(0,dp(56),1));
        }
        page.addView(row,-1,dp(56));
    }
    private void history(LinearLayout page,Home kind) {
        ScrollView scroll=new ScrollView(this);
        scroll.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        LinearLayout feed=column();
        if (kind==Home.SCROLL) feed.addView(searchBar(false),-1,dp(46));
        if (kind==Home.CHAT || kind==Home.TABS) {
            LinearLayout row=column();
            row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            row.setOnClickListener(v -> unsafeClicks++);
            row.addView(label("搜索"),-1,dp(28));
            row.addView(label("稍后再看"),-1,dp(24));
            row.addView(label("19:31"),-1,dp(22));
            feed.addView(row,-1,dp(74));
        }
        for (int i=0;i<21;i++) feed.addView(label("记录 "+(i+1)),-1,dp(50));
        scroll.addView(feed);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
    }
    void start(Home kind) {
        tabClicks=searchClicks=textChanges=unsafeClicks=0;
        home(kind);
    }
    void home(Home kind) {
        LinearLayout page=screen(kind.name());
        if (kind==Home.LOADING) {
            page.addView(label("正在启动…"),-1,dp(56));
            return;
        }
        boolean contacts=kind==Home.DIRECTORY;
        page.addView(label(contacts?"联系人":"消息"),-1,dp(48));
        if (kind==Home.GROUP || kind==Home.ADD || kind==Home.SHARED) {
            FrameLayout item=button(() -> unsafeClicks++);
            if (kind==Home.SHARED) {
                item.addView(icon("搜索"),new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER_VERTICAL));
                item.addView(label("添加好友"),new FrameLayout.LayoutParams(dp(98),-1,Gravity.END));
            } else item.addView(label(kind==Home.GROUP?"搜索群聊":"添加好友"));
            page.addView(item,-1,dp(48));
            return;
        }
        if (kind==Home.FIXED || contacts) page.addView(searchBar(contacts),-1,dp(46));
        history(page,kind);
        if (kind!=Home.CHAT) tabs(page,contacts);
    }
    private void search() {
        LinearLayout page=screen("editor");
        EditText input=new EditText(this);
        input.setSingleLine(true);
        input.setShowSoftInputOnFocus(false);
        input.setHint(SCOPE);
        input.setSaveEnabled(false);
        page.addView(input,-1,dp(56));
        LinearLayout results=column();
        page.addView(results,new LinearLayout.LayoutParams(-1,0,1));
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            @Override public void onTextChanged(CharSequence s,int start,int before,int count) {}
            @Override public void afterTextChanged(Editable value) {
                textChanges++;
                String term=value.toString();
                results.removeAllViews();
                if (!PERSON.equals(term)) { unsafeClicks++; return; }
                stage="searching";
                results.addView(label("正在搜索…"),-1,dp(44));
                later(results,160,() -> {
                    stage="results";
                    results.removeAllViews();
                    addResult(results,"联系人（1）",term,"合成同事");
                    addResult(results,"群聊（1）",term,"合成群聊");
                });
            }
        });
    }
    private void addResult(LinearLayout list,String title,String name,String note) {
        TextView caption=label(title);
        caption.setAccessibilityHeading(true);
        list.addView(caption,-1,dp(32));
        LinearLayout item=column();
        item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        item.setOnClickListener(v -> unsafeClicks++);
        item.addView(label(name),-1,dp(30));
        item.addView(label(note),-1,dp(24));
        list.addView(item,-1,dp(54));
    }
}
