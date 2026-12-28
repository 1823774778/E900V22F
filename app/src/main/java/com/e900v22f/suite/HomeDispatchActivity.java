package com.e900v22f.suite;

import android.app.Activity;
import android.os.Bundle;

/** Explicit target of FHStartHome and the two vendor HOME key policies. Never a HOME candidate. */
public final class HomeDispatchActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        BootReceiver.openHome(this);
        finish();
    }
}
