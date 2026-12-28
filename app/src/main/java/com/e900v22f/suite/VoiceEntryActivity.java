package com.e900v22f.suite;

import android.app.Activity;
import android.os.Bundle;

/** An exported system intent may open the UI. It cannot authorize recording or supply extras. */
public final class VoiceEntryActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (RemoteKeys.inspector == null && !VoiceAssistantActivity.visible) RemoteKeys.launch(this, false);
        finish();
    }
}
