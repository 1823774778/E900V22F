package cn.tide.tv;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.ResultReceiver;

/** The OS permission prompt is the only activity needed by the global assistant. */
public final class VoiceGrantActivity extends Activity {
    private static final String CALLBACK = "voice-grant";

    static boolean ask(Context context, ResultReceiver reply) {
        return Device.start(context, new Intent(context, VoiceGrantActivity.class)
                .putExtra(CALLBACK, reply).addFlags(Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null) requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 17);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request != 17) return;
        ResultReceiver reply = getIntent().getParcelableExtra(CALLBACK);
        boolean granted = grants.length == 1 && grants[0] == PackageManager.PERMISSION_GRANTED;
        finish();
        if (reply != null) reply.send(granted ? RESULT_OK : RESULT_CANCELED, null);
    }
}
