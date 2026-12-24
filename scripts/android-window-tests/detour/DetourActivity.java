package app.kivio.qa62.detour;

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
public final class DetourActivity extends Activity {
    static final String PERSON="清禾", SCOPE="搜索好友/群聊/聊天记录";
    enum Home { LOADING, UNRESPONSIVE, DIRECTORY, BEFORE_REPLACE, REPLACEMENT }
    volatile int tabClicks, searchClicks, ignoredClicks, textChanges, unsafeClicks;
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

    private FrameLayout launcher(Home kind) {
        FrameLayout parent=button(() -> {
            if (kind==Home.UNRESPONSIVE) {
                // A real accessibility click is accepted but does not open an editor.
                ignoredClicks++;
                return;
            }
            if (kind!=Home.DIRECTORY) {
                unsafeClicks++;
                return;
            }
            searchClicks++;
            LinearLayout opening=screen("opening-search");
            opening.addView(label("正在打开…"),-1,dp(48));
            later(opening,160,this::search);
        });
        parent.setBackgroundColor(0xffeeeeee);
        if (kind==Home.DIRECTORY) {
            TextView word=label("搜索");
            word.setGravity(Gravity.CENTER);
            parent.addView(word,new FrameLayout.LayoutParams(-1,-1));
        } else parent.addView(icon(SCOPE),new FrameLayout.LayoutParams(dp(30),dp(30),Gravity.CENTER));
        return parent;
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

    void start(Home kind) {
        tabClicks=searchClicks=ignoredClicks=textChanges=unsafeClicks=0;
        home(kind);
    }
    void home(Home kind) {
        LinearLayout page=screen(kind.name());
        if (kind==Home.LOADING) {
            page.addView(label("正在载入…"),-1,dp(56));
            return;
        }
        boolean contacts=kind==Home.DIRECTORY;
        page.addView(label(contacts?"联系人":"消息"),-1,dp(48));
        page.addView(launcher(kind),-1,dp(46));
        page.addView(new View(this),new LinearLayout.LayoutParams(-1,0,1));
        if (kind==Home.UNRESPONSIVE || contacts) tabs(page,contacts);
    }
    void search() {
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
