package app.kivio.qa62.posts;

import android.app.Activity;
import android.app.Dialog;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Native controls only. The editor listener updates this Activity's own labels. */
public final class PostsActivity extends Activity {
    static final String TOPIC="Acme";
    static final String REFINED="Acme 浏览器";
    static final String GOAL="帮我查 Acme 浏览器最近更新了什么";
    static final String EMPTY="未找到与 Acme 相关的帖子";
    static final String SUGGESTION="Search for Acme";
    static final String TITLE="@Acme · 2h · Acme 浏览器新版增加了标签管理和侧边栏搜索";
    static final String AD="广告 · @Acme · 2h · Acme 浏览器新版增加了分组标签页，点击体验";
    static final String OTHER="@Beta · 2h · Beta 浏览器新增离线阅读和侧边栏";
    static final String UNDATED="@Acme · Acme 浏览器新增离线阅读和分组标签页";
    static final String PROFILE="Acme Team · 200 followers";
    static final String LOGIN="@Acme · 2h · 请登录后查看 Acme 浏览器更新内容";
    static final String REPLY="Replying to @Acme · 2h · 新版浏览器新增了书签导入功能";
    enum Input { IME_ONLY, TEXT_HINT, LOCALIZED_HINT, UNLABELED }
    String post;
    EditText search, other;
    Dialog alternate;
    LinearLayout content;
    volatile int submits, otherSubmits, unexpected;
    volatile String submitted="";
    private boolean showSearchKey;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String version=String.valueOf(10+SystemClock.elapsedRealtime()%90);
        post="@Acme · 2h · Acme 浏览器 "+version+" 版新增了侧边栏搜索和分组标签页。";
        LinearLayout root=new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        search=field(false);
        root.addView(search,-1,dp(56));
        TextView banner=label("合成搜索结果");
        banner.setAccessibilityHeading(true);
        root.addView(banner,-1,Math.max(170-dp(56),dp(40)));
        content=new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content,-1,-2);
        setContentView(root);
        search.requestFocus();
        showResults(SUGGESTION,false);
    }
    private int dp(int size) { return Math.round(getResources().getDisplayMetrics().density*size); }
    private TextView label(String line) {
        TextView label=new TextView(this);
        label.setText(line);
        label.setTextSize(16);
        label.setPadding(dp(10),dp(6),dp(10),dp(6));
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return label;
    }
    private EditText field(boolean secondary) {
        EditText input=new EditText(this);
        input.setHint("Search");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setShowSoftInputOnFocus(false);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI |
            EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setImeActionLabel("Search",EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((v,action,event) -> {
            if (action!=EditorInfo.IME_ACTION_SEARCH) { unexpected++; return true; }
            if (secondary) { otherSubmits++; return true; }
            submitted=v.getText().toString();
            submits++;
            if (REFINED.equals(submitted)) showPost();
            else showResults(EMPTY,false);
            return true;
        });
        return input;
    }
    void resetSearch() {
        search.setText("");
        search.requestFocus();
        showResults(SUGGESTION,false);
    }
    // Android controls remain owned by this private activity. Vary only
    // the metadata exposed by the editor, as different search UIs do.
    void focusCase(Input mode,String initial,boolean ambiguous) {
        closeWindow();
        showSearchKey=mode==Input.IME_ONLY;
        search.setHint(mode==Input.LOCALIZED_HINT?"搜索":mode==Input.TEXT_HINT?"Search X":null);
        search.setCursorVisible(true);
        search.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host,info);
                // Some views expose their placeholder only via text and
                // isShowingHintText. Both disappear as soon as typing starts.
                if (mode==Input.TEXT_HINT || search.getText().length()>0) info.setHintText(null);
                if (!showSearchKey) info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER);
            }
        });
        search.setText(initial);
        search.setSelection(initial.length());
        showResults(SUGGESTION,false);
        if (ambiguous) {
            other=field(true);
            other.setHint(null);
            other.setText("Unrelated draft");
            content.addView(other,-1,dp(56));
        }
        search.requestFocus();
    }
    void revealSearchKey() {
        showSearchKey=true;
        search.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }
    void showResults(String line,boolean heading) {
        content.removeAllViews();
        TextView result=label(line);
        result.setAccessibilityHeading(heading);
        content.addView(result,-1,-2);
    }
    void showPost() {
        showResults(OTHER,false);
        content.addView(label(post),-1,-2);
    }
    void switchWindow() {
        alternate=new Dialog(this);
        alternate.requestWindowFeature(Window.FEATURE_NO_TITLE);
        other=field(true);
        other.setText(search.getText().toString());
        alternate.setContentView(other);
        Window window=alternate.getWindow();
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        alternate.show();
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT,dp(80));
        other.requestFocus();
    }
    void closeWindow() {
        if (alternate!=null) alternate.dismiss();
        alternate=null;
        search.requestFocus();
    }
    @Override protected void onDestroy() {
        if (alternate!=null) alternate.dismiss();
        super.onDestroy();
    }
}
