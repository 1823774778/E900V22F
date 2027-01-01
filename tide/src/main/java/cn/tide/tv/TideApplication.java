package cn.tide.tv;

import android.app.Application;

public final class TideApplication extends Application {
    @Override public void onCreate() {
        super.onCreate();
        Microphone.warm(this);
    }
}
