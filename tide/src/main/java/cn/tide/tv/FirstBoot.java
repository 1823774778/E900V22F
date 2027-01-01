package cn.tide.tv;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class FirstBoot extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        new Shortcuts(context).provision();
    }
}
