package app.kivio.qa62.wake;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;

/** Host only. All views below host are from the installed release. */
public final class WakeActivity extends Activity {
    FrameLayout host;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        host=new FrameLayout(this);
        host.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        setContentView(host);
    }
}
