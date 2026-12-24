package app.kivio.qa62.fixture;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Synthetic controls only. No send button, account, transport or persistence. */
public final class FixtureActivity extends Activity {
    static final String ORIGINAL="青河", CORRECTED="清禾", DRAFT="保留草稿";
    int backClicks, fakeClicks, contactClicks, groupClicks;
    EditText field;
    LinearLayout list;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        chat(CORRECTED, true);
    }
    int dp(int d) { return Math.round(d * getResources().getDisplayMetrics().density); }
    LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }
    private LinearLayout screen() {
        LinearLayout v = column();
        v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        v.setFocusableInTouchMode(true);
        setContentView(v);
        v.requestFocus();
        return v;
    }
    private TextView label(String value) {
        TextView t=new TextView(this);
        t.setText(value);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTextSize(16);
        t.setSingleLine(true);
        t.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return t;
    }
    private EditText edit(String hint) {
        field=new EditText(this);
        field.setSingleLine(true);
        field.setShowSoftInputOnFocus(false);
        field.setHint(hint);
        field.setSaveEnabled(false);
        return field;
    }
    private FrameLayout nav(boolean real) {
        FrameLayout button=new FrameLayout(this);
        button.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        button.setOnClickListener(v -> {
            if (real) { backClicks++; search(); }
            else fakeClicks++;
        });
        ImageView glyph=new ImageView(this);
        glyph.setImageResource(android.R.drawable.ic_media_previous);
        glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        glyph.setContentDescription("返回（3）");
        button.addView(glyph,new FrameLayout.LayoutParams(dp(32),dp(32),Gravity.CENTER));
        return button;
    }
    void chat(String name, boolean genuineBack) {
        LinearLayout page=screen();
        LinearLayout toolbar=new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        if (genuineBack) toolbar.addView(nav(true),dp(52),dp(56));
        else {
            // Same screen coordinates and semantics, but inside message history.
            ScrollView bubble=new ScrollView(this);
            bubble.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            bubble.addView(nav(false),new FrameLayout.LayoutParams(dp(52),dp(56)));
            toolbar.addView(bubble,dp(52),dp(56));
        }
        LinearLayout title=column();
        TextView heading=label(name);
        heading.setAccessibilityHeading(true);
        title.addView(heading,-1,dp(30));
        title.addView(label("在线 - 5G"),-1,dp(26));
        toolbar.addView(title,new LinearLayout.LayoutParams(0,dp(56),1));
        page.addView(toolbar,-1,dp(56));
        ScrollView body=new ScrollView(this);
        body.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        LinearLayout bubbles=column();
        bubbles.addView(label(ORIGINAL),-1,dp(40));
        bubbles.addView(nav(false),dp(52),dp(56));
        body.addView(bubbles);
        page.addView(body,new LinearLayout.LayoutParams(-1,0,1));
        page.addView(edit("输入消息"),-1,dp(56));
    }
    void search() {
        LinearLayout page=screen();
        page.addView(edit("搜索联系人"),-1,dp(56));
        list=column();
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));
    }
    void nameIsBack() {
        LinearLayout page=screen();
        int width=getWindowManager().getCurrentWindowMetrics().getBounds().width();
        TextView name=label("返回");
        name.setAccessibilityHeading(true);
        name.setOnClickListener(v -> fakeClicks++);
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(width/8,dp(48));
        p.leftMargin=width/5;
        page.addView(name,p);
        page.addView(new View(this),new LinearLayout.LayoutParams(-1,0,1));
        page.addView(edit("输入消息"),-1,dp(56));
    }
    void clearRows() { list.removeAllViews(); }
    void loading() {
        clearRows();
        list.addView(label("正在搜索…"),-1,dp(44));
    }
    private void section(String caption) {
        TextView v=label(caption);
        v.setAccessibilityHeading(true);
        list.addView(v,-1,dp(32));
    }
    private void row(String name, String detail, boolean friend) {
        LinearLayout item=column();
        item.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        item.addView(label(name),-1,dp(30));
        item.addView(label(detail),-1,dp(24));
        item.setOnClickListener(v -> {
            if (friend) { contactClicks++; chat(name,true); }
            else groupClicks++;
        });
        list.addView(item,-1,dp(54));
    }
    void results(String who, boolean includeFriend) {
        clearRows();
        if (includeFriend) {
            section("联系人（1）");
            row(who, ORIGINAL.equals(who) ? "旧组" : "同事", true);
        }
        section("群聊（1）");
        row(who,"同名群",false);
    }
}
